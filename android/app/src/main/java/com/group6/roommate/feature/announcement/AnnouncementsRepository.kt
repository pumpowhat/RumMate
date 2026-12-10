package com.group6.roommate.feature.announcement

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import java.io.IOException
import javax.inject.Inject
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
internal data class AnnouncementAuthor(val displayName: String, val avatarUrl: String? = null)

@Serializable
internal data class Announcement(
    val id: String,
    val title: String?,
    val body: String,
    val imageFileId: String?,
    val author: AnnouncementAuthor,
    val pinnedAt: String?,
    val createdAt: String,
    val readCount: Int,
    val readerTotal: Int,
    val readByMe: Boolean,
    val canEdit: Boolean,
    val canDelete: Boolean,
    val canPin: Boolean,
)

@Serializable
internal data class AnnouncementPage(val items: List<Announcement>, val nextCursor: String?)

@Serializable
internal data class AnnouncementInput(val title: String?, val body: String, val imageFileId: String?)

@Serializable
internal data class AnnouncementReader(val displayName: String, val avatarUrl: String?, val readAt: String)

private const val Feed = "rooms/{roomId}/announcements"
private const val Item = "$Feed/{id}"

private interface AnnouncementsApi {
    @GET(Feed)
    suspend fun list(@Path("roomId") roomId: String, @Query("cursor") cursor: String?): Response<AnnouncementPage>

    @GET(Item)
    suspend fun get(@Path("roomId") roomId: String, @Path("id") id: String): Response<Announcement>

    @POST(Feed)
    suspend fun create(@Path("roomId") roomId: String, @Body input: AnnouncementInput): Response<Announcement>

    @PATCH(Item)
    suspend fun update(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: AnnouncementInput,
    ): Response<Announcement>

    @DELETE(Item)
    suspend fun delete(@Path("roomId") roomId: String, @Path("id") id: String): Response<Unit>

    @POST("$Item/pin")
    suspend fun pin(@Path("roomId") roomId: String, @Path("id") id: String): Response<Unit>

    @DELETE("$Item/pin")
    suspend fun unpin(@Path("roomId") roomId: String, @Path("id") id: String): Response<Unit>

    @POST("$Item/read")
    suspend fun read(@Path("roomId") roomId: String, @Path("id") id: String): Response<Unit>

    @GET("$Item/readers")
    suspend fun readers(@Path("roomId") roomId: String, @Path("id") id: String): Response<List<AnnouncementReader>>
}

internal class AnnouncementsRepository @Inject constructor(
    retrofit: Retrofit,
    private val call: ApiCall,
    private val roomPhotos: ChatRepository,
) {
    private val api = retrofit.create(AnnouncementsApi::class.java)

    suspend fun list(roomId: String, cursor: String?) = required { api.list(roomId, cursor) }

    suspend fun get(roomId: String, id: String) = required { api.get(roomId, id) }

    suspend fun save(roomId: String, id: String?, input: AnnouncementInput) =
        required { if (id == null) api.create(roomId, input) else api.update(roomId, id, input) }

    suspend fun delete(roomId: String, id: String) = call { api.delete(roomId, id) }

    suspend fun setPinned(roomId: String, id: String, pinned: Boolean) =
        call { if (pinned) api.pin(roomId, id) else api.unpin(roomId, id) }

    suspend fun markRead(roomId: String, id: String) = call { api.read(roomId, id) }

    suspend fun readers(roomId: String, id: String) = required { api.readers(roomId, id) }

    suspend fun upload(roomId: String, bytes: ByteArray) = roomPhotos.upload(roomId, bytes) {}

    suspend fun photoUrl(id: String) = roomPhotos.photoUrl(id)

    private suspend fun <T : Any> required(request: suspend () -> Response<T>): ApiResult<T> =
        when (val result = call(request)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty announcements response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
