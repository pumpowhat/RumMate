package com.group6.roommate.feature.chat

import android.content.ContentResolver
import android.net.Uri
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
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
private const val MaxPhotoBytes = 10 * 1024 * 1024
private const val ChunkSize = 64 * 1024

@Serializable
internal data class ChatSender(val displayName: String)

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
)

@Serializable
internal data class NewChatMessage(
    val type: String,
    val content: String? = null,
    val fileIds: List<String>? = null,
)

@Serializable
internal data class UploadedChatPhoto(val id: String)

@Serializable
internal data class ChatPhotoUrl(val url: String)

internal interface ChatApi {
    @GET("rooms/{roomId}/messages")
    suspend fun messages(
        @Path("roomId") roomId: String,
        @Query("before") before: String?,
        @Query("limit") limit: Int,
    ): Response<List<ChatMessage>>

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

internal class PhotoTooLarge : IOException()

internal suspend fun readChatPhoto(resolver: ContentResolver, uri: Uri): ByteArray =
    withContext(Dispatchers.IO) {
        val input = resolver.openInputStream(uri) ?: throw IOException("Cannot read selected photo")
        input.use { source ->
            val output = ByteArrayOutputStream()
            val chunk = ByteArray(ChunkSize)
            while (true) {
                val count = source.read(chunk)
                if (count == -1) break
                if (output.size() + count > MaxPhotoBytes) throw PhotoTooLarge()
                output.write(chunk, 0, count)
            }
            output.toByteArray()
        }
    }

internal class ChatRepository @Inject constructor(
    private val retrofit: Retrofit,
    private val call: ApiCall,
) {
    private val api = retrofit.create(ChatApi::class.java)

    suspend fun messages(roomId: String, before: String? = null) =
        call { api.messages(roomId, before, ChatPageSize) }

    suspend fun sendText(roomId: String, content: String) =
        call { api.send(roomId, NewChatMessage(type = "TEXT", content = content)) }

    suspend fun sendImage(roomId: String, fileId: String) =
        call { api.send(roomId, NewChatMessage(type = "IMAGE", fileIds = listOf(fileId))) }

    suspend fun upload(roomId: String, bytes: ByteArray, progress: (Float) -> Unit): ApiResult<UploadedChatPhoto?> {
        val photo = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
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
            api.upload(roomId.toRequestBody(), MultipartBody.Part.createFormData("file", "photo", photo))
        }
    }

    suspend fun photoUrl(id: String): String? {
        val response = call { api.photoUrl(id) }
        val path = (response as? ApiResult.Success)?.value?.url ?: return null
        return retrofit.baseUrl().resolve(path)?.toString()
    }
}
