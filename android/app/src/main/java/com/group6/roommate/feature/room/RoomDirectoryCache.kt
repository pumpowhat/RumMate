package com.group6.roommate.feature.room

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.group6.roommate.core.auth.TokenStore
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Keeps the room picker usable after an offline cold start. */
internal class RoomDirectoryCache(
    private val store: DataStore<Preferences>,
    private val tokens: TokenStore,
    private val json: Json,
) {
    private val sessionKey = stringPreferencesKey("session_id")
    private val roomsKey = stringPreferencesKey("rooms")

    suspend fun sessionId() = tokens.current()?.id

    suspend fun rooms(sessionId: String): List<RoomSummary>? = try {
        store.data.first().read(sessionId)
    } catch (_: IOException) {
        null
    }

    suspend fun update(sessionId: String, change: (List<RoomSummary>) -> List<RoomSummary>) {
        if (sessionId() != sessionId) return
        try {
            store.edit { preferences ->
                preferences[roomsKey] = json.encodeToString(change(preferences.read(sessionId).orEmpty()))
                preferences[sessionKey] = sessionId
            }
        } catch (_: IOException) {
            // A local cache error does not invalidate a successful server response.
        }
    }

    private fun Preferences.read(sessionId: String): List<RoomSummary>? {
        val encoded = this[roomsKey]?.takeIf { this[sessionKey] == sessionId } ?: return null
        return try {
            json.decodeFromString<List<RoomSummary>>(encoded)
        } catch (_: SerializationException) {
            null
        }
    }
}
