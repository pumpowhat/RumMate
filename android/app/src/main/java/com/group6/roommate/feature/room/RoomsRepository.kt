package com.group6.roommate.feature.room

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import javax.inject.Inject
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path

@Serializable
internal enum class RoomRole {
    @SerialName("OWNER") Owner,
    @SerialName("MEMBER") Member,
}

@Serializable
internal data class RoomSummary(
    val id: String,
    val name: String,
    val role: RoomRole,
    val memberCount: Int,
    val maxMembers: Int,
)

@Serializable
internal data class RoomInput(val name: String, val address: String?, val maxMembers: Int)

@Serializable
internal data class SavedRoom(val id: String, val name: String)

@Serializable
internal data class RoomDetails(
    val id: String,
    val name: String,
    val address: String?,
    val maxMembers: Int,
    val memberCount: Int,
)

@Serializable
internal data class RoomMember(
    val id: String,
    val displayName: String,
    val role: RoomRole,
    val joinedAt: String,
)

internal data class RoomOverview(val room: RoomDetails, val members: List<RoomMember>)

internal interface RoomsApi {
    @GET("me/rooms")
    suspend fun list(): Response<List<RoomSummary>>

    @POST("rooms")
    suspend fun create(@Body input: RoomInput): Response<SavedRoom>

    @GET("rooms/{roomId}")
    suspend fun get(@Path("roomId") roomId: String): Response<RoomDetails>

    @GET("rooms/{roomId}/members")
    suspend fun members(@Path("roomId") roomId: String): Response<List<RoomMember>>

    @PATCH("rooms/{roomId}")
    suspend fun update(@Path("roomId") roomId: String, @Body input: RoomInput): Response<SavedRoom>

    @DELETE("rooms/{roomId}")
    suspend fun archive(@Path("roomId") roomId: String): Response<Unit>
}

internal class RoomsRepository @Inject constructor(
    retrofit: Retrofit,
    private val apiCall: ApiCall,
    private val directory: RoomDirectoryCache,
) {
    private val api = retrofit.create(RoomsApi::class.java)

    suspend fun list(): ApiResult<List<RoomSummary>> {
        val session = directory.sessionId()
        val result = required { api.list() }
        if (session == null || session != directory.sessionId()) return result
        if (result is ApiResult.Success) directory.update(session) { result.value }
        if (result is ApiResult.NetworkError) {
            directory.rooms(session)?.let { return ApiResult.Success(it) }
        }
        return result
    }

    suspend fun overview(roomId: String): ApiResult<RoomOverview> {
        val room = when (val result = required { api.get(roomId) }) {
            is ApiResult.Success -> result.value
            is ApiResult.HttpError -> return result
            is ApiResult.NetworkError -> return result
        }
        return when (val result = required { api.members(roomId) }) {
            is ApiResult.Success -> ApiResult.Success(RoomOverview(room, result.value))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
    }

    suspend fun save(roomId: String?, input: RoomInput): ApiResult<SavedRoom> {
        val session = directory.sessionId()
        val result = required { if (roomId == null) api.create(input) else api.update(roomId, input) }
        if (session != null && result is ApiResult.Success) directory.update(session) { rooms ->
            val saved = result.value
            if (roomId == null) listOf(RoomSummary(saved.id, saved.name, RoomRole.Owner, 1, input.maxMembers)) + rooms
            else rooms.map { if (it.id == roomId) it.copy(name = saved.name, maxMembers = input.maxMembers) else it }
        }
        return result
    }

    suspend fun archive(roomId: String): ApiResult<Unit?> {
        val session = directory.sessionId()
        val result = apiCall { api.archive(roomId) }
        if (session != null && result is ApiResult.Success) directory.update(session) { rooms ->
            rooms.filterNot { it.id == roomId }
        }
        return result
    }

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty room API response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
