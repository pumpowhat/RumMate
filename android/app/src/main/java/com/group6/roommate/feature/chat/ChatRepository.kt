package com.group6.roommate.feature.chat

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query

internal const val ChatPageSize = 20
private val PhotoUrlMargin = Duration.ofSeconds(30)
private const val ChunkSize = 64 * 1024

@Serializable
internal data class ChatSender(
    val displayName: String,
    val memberId: String? = null,
    val avatarUrl: String? = null,
)

@Serializable
internal data class ChatAttachment(val fileId: String)

@Serializable
internal data class ChatMessage(
    val id: String,
    val type: String,
    val content: String? = null,
    val sender: ChatSender? = null,
    val isMine: Boolean = false,
    val createdAt: String,
    val attachments: List<ChatAttachment> = emptyList(),
    val roomId: String? = null,
    val reactions: List<ChatReaction> = emptyList(),
    val pin: ChatPin? = null,
    val expense: ChatExpense? = null,
    val poll: ChatPoll? = null,
    val receipt: ChatReceipt? = null,
)

@Serializable
internal data class ChatReaction(val memberId: String, val emoji: String)

@Serializable
internal data class ChatPin(val pinnedByMemberId: String, val pinnedAt: String)

@Serializable
internal data class ChatExpense(val id: String, val title: String, val amount: Long, val payerName: String)

@Serializable
internal data class ChatPoll(val id: String, val question: String, val voterCount: Int)

@Serializable
internal data class ChatReceipt(
    val id: String,
    val status: String,
    val total: Long,
    val store: String? = null,
    val fileId: String,
    val senderMemberId: String,
)

@Serializable
internal data class PinnedChatMessage(
    val id: String,
    val type: String,
    val content: String? = null,
    val expenseTitle: String? = null,
)

@Serializable
internal data class ChatReader(
    val memberId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val lastReadMessageId: String,
    val updatedAt: String,
)

@Serializable
internal data class ChatRoomState(
    val memberId: String,
    val canPin: Boolean,
    val pinnedMessage: PinnedChatMessage? = null,
    val readers: List<ChatReader> = emptyList(),
)

@Serializable internal data class ReactToChatMessage(val emoji: String)
@Serializable internal data class ChatReactionResult(val reaction: ChatReaction? = null)
@Serializable internal data class MarkChatRead(val lastReadMessageId: String)

@Serializable
internal data class NewChatMessage(
    val type: String,
    val content: String? = null,
    val fileIds: List<String>? = null,
)

@Serializable
internal data class UploadedChatPhoto(val id: String)

@Serializable
internal data class ChatPhotoUrl(val url: String, val expiresAt: String? = null)

internal interface ChatApi {
    @GET("rooms/{roomId}/messages")
    suspend fun messages(
        @Path("roomId") roomId: String,
        @Query("before") before: String?,
        @Query("limit") limit: Int,
    ): Response<List<ChatMessage>>

    @GET("rooms/{roomId}/messages/state")
    suspend fun state(@Path("roomId") roomId: String): Response<ChatRoomState>

    @POST("messages/{id}/reactions")
    suspend fun react(@Path("id") id: String, @Body reaction: ReactToChatMessage): Response<ChatReactionResult>

    @POST("messages/{id}/pin")
    suspend fun pin(@Path("id") id: String): Response<Unit>

    @POST("rooms/{roomId}/messages/read")
    suspend fun read(@Path("roomId") roomId: String, @Body read: MarkChatRead): Response<Unit>

    @POST("rooms/{roomId}/messages")
    suspend fun send(
        @Path("roomId") roomId: String,
        @Body message: NewChatMessage,
    ): Response<ChatMessage>

    @Multipart
    @POST("files")
    suspend fun upload(
        @Part("roomId") roomId: RequestBody,
        @Part file: MultipartBody.Part,
    ): Response<UploadedChatPhoto>

    @GET("files/{id}/url")
    suspend fun photoUrl(@Path("id") id: String): Response<ChatPhotoUrl>
}

internal class ChatRepository @Inject constructor(
    private val retrofit: Retrofit,
    private val call: ApiCall,
    private val json: Json,
) {
    private val api = retrofit.create(ChatApi::class.java)
    private val photoUrls = ConcurrentHashMap<String, Pair<String, Instant>>()

    suspend fun messages(roomId: String, before: String? = null) =
        call { api.messages(roomId, before, ChatPageSize) }

    suspend fun state(roomId: String) = call { api.state(roomId) }

    suspend fun react(id: String, emoji: String) = call { api.react(id, ReactToChatMessage(emoji)) }

    suspend fun pin(id: String) = call { api.pin(id) }

    suspend fun markRead(roomId: String, id: String) = call { api.read(roomId, MarkChatRead(id)) }

    fun events(roomId: String, token: String) = chatEvents(retrofit.baseUrl().resolve("/chat")!!, roomId, token, json)

    suspend fun sendText(roomId: String, content: String) =
        call { api.send(roomId, NewChatMessage(type = "TEXT", content = content)) }

    suspend fun sendImage(roomId: String, fileId: String) =
        call { api.send(roomId, NewChatMessage(type = "IMAGE", fileIds = listOf(fileId))) }

    suspend fun upload(roomId: String, bytes: ByteArray, progress: (Float) -> Unit): ApiResult<UploadedChatPhoto?> {
        val photo = object : RequestBody() {
            override fun contentType() = "image/jpeg".toMediaType()
            override fun contentLength() = bytes.size.toLong()

            override fun writeTo(sink: BufferedSink) {
                var offset = 0
                while (offset < bytes.size) {
                    val count = minOf(ChunkSize, bytes.size - offset)
                    sink.write(bytes, offset, count)
                    offset += count
                    progress(offset.toFloat() / bytes.size)
                }
            }
        }
        return call {
            api.upload(roomId.toRequestBody(), MultipartBody.Part.createFormData("file", "photo.jpg", photo))
        }
    }

    /**
     * A signed link for a photo. Reuses the last link while it has more than
     * [PhotoUrlMargin] left, so a photo scrolled back into view does not ask
     * the server again.
     */
    suspend fun photoUrl(id: String, now: () -> Instant = Instant::now): String? {
        photoUrls[id]?.let { (url, expiresAt) -> if (now().plus(PhotoUrlMargin) < expiresAt) return url }
        val response = call { api.photoUrl(id) }
        val photo = (response as? ApiResult.Success)?.value ?: return null
        val url = retrofit.baseUrl().resolve(photo.url)?.toString() ?: return null
        val expiresAt = photo.expiresAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
        if (expiresAt != null) photoUrls[id] = url to expiresAt
        return url
    }

}
