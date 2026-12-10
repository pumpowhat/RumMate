package com.group6.roommate.feature.chat

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Entity(tableName = "recent_chat", primaryKeys = ["sessionId", "roomId"])
internal data class CachedChat(val sessionId: String, val roomId: String, val payload: String)

@Dao
internal interface ChatCacheDao {
    @Query("SELECT * FROM recent_chat WHERE sessionId = :sessionId AND roomId = :roomId")
    suspend fun get(sessionId: String, roomId: String): CachedChat?

    @Upsert
    suspend fun save(chat: CachedChat)

    @Query("DELETE FROM recent_chat WHERE sessionId = :sessionId AND roomId = :roomId")
    suspend fun delete(sessionId: String, roomId: String)

    @Query("DELETE FROM recent_chat WHERE sessionId != :sessionId")
    suspend fun deleteOtherSessions(sessionId: String)
}

@Database(entities = [CachedChat::class], version = 1, exportSchema = false)
internal abstract class ChatDatabase : RoomDatabase() {
    abstract fun chatCache(): ChatCacheDao
}

@Serializable
internal data class ChatSnapshot(val messages: List<ChatMessage>, val room: ChatRoomState? = null)

@Singleton
internal class ChatCache @Inject constructor(
    @ApplicationContext context: Context,
    private val json: Json,
) {
    private val dao by lazy {
        val path = context.noBackupFilesDir.resolve("chat-cache.db").absolutePath
        Room.databaseBuilder(context, ChatDatabase::class.java, path).build().chatCache()
    }

    suspend fun latest(sessionId: String, roomId: String): ChatSnapshot? {
        dao.deleteOtherSessions(sessionId)
        val cached = dao.get(sessionId, roomId) ?: return null
        return try {
            json.decodeFromString<ChatSnapshot>(cached.payload)
        } catch (_: SerializationException) {
            dao.delete(sessionId, roomId)
            null
        }
    }

    suspend fun save(sessionId: String, roomId: String, snapshot: ChatSnapshot) {
        dao.save(CachedChat(sessionId, roomId, json.encodeToString(snapshot.copy(messages = snapshot.messages.take(50)))))
    }

    suspend fun delete(sessionId: String, roomId: String) = dao.delete(sessionId, roomId)
}
