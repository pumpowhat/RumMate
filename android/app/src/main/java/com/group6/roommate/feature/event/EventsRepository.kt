package com.group6.roommate.feature.event

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import java.time.YearMonth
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
internal data class EventMember(
    val memberId: String,
    val userId: String,
    val displayName: String,
    val avatarUrl: String? = null,
)

@Serializable
internal data class EventSummary(
    val id: String,
    val title: String,
    val description: String? = null,
    val location: String? = null,
    val startsAt: String,
    val endsAt: String? = null,
    val remindBeforeMin: Int? = null,
    val creator: EventMember,
    val participantCount: Int,
    val isJoined: Boolean,
    val canManage: Boolean,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
internal data class EventDetail(
    val id: String,
    val title: String,
    val description: String? = null,
    val location: String? = null,
    val startsAt: String,
    val endsAt: String? = null,
    val remindBeforeMin: Int? = null,
    val creator: EventMember,
    val participantCount: Int,
    val isJoined: Boolean,
    val canManage: Boolean,
    val createdAt: String,
    val updatedAt: String,
    val participants: List<EventMember> = emptyList(),
) {
    fun toSummary() = EventSummary(
        id = id,
        title = title,
        description = description,
        location = location,
        startsAt = startsAt,
        endsAt = endsAt,
        remindBeforeMin = remindBeforeMin,
        creator = creator,
        participantCount = participantCount,
        isJoined = isJoined,
        canManage = canManage,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}

@Serializable
internal data class EventListResponse(
    val month: String,
    val myMemberId: String,
    val items: List<EventSummary>,
)

@Serializable
internal data class CreateEventRequest(
    val title: String,
    val description: String? = null,
    val location: String? = null,
    val startsAt: String,
    val endsAt: String? = null,
    val remindBeforeMin: Int? = null,
    val participantMemberIds: List<String>,
)

/**
 * No default values so `null` fields are explicitly encoded and clear optional values on PATCH.
 * [participantMemberIds] is the exception: its default is left out of the JSON, which keeps the
 * server's current participants.
 */
@Serializable
internal data class UpdateEventRequest(
    val title: String,
    val description: String?,
    val location: String?,
    val startsAt: String,
    val endsAt: String?,
    val remindBeforeMin: Int?,
    val participantMemberIds: List<String>? = null,
)

@Serializable
internal data class EventRoomMember(
    val id: String,
    val userId: String,
    val displayName: String,
    val avatarUrl: String? = null,
)

@Serializable
internal data class EventMeProfile(val id: String)

internal interface EventsApi {
    @GET("rooms/{roomId}/events")
    suspend fun list(
        @Path("roomId") roomId: String,
        @Query("month") month: String,
    ): Response<EventListResponse>

    @GET("rooms/{roomId}/events/{id}")
    suspend fun get(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<EventDetail>

    @POST("rooms/{roomId}/events")
    suspend fun create(
        @Path("roomId") roomId: String,
        @Body body: CreateEventRequest,
    ): Response<EventDetail>

    @PATCH("rooms/{roomId}/events/{id}")
    suspend fun update(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body body: UpdateEventRequest,
    ): Response<EventDetail>

    @DELETE("rooms/{roomId}/events/{id}")
    suspend fun delete(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<Unit>

    @POST("rooms/{roomId}/events/{id}/join")
    suspend fun join(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<EventDetail>

    @DELETE("rooms/{roomId}/events/{id}/join")
    suspend fun leave(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<EventDetail>

    @GET("rooms/{roomId}/members")
    suspend fun members(@Path("roomId") roomId: String): Response<List<EventRoomMember>>

    @GET("me")
    suspend fun me(): Response<EventMeProfile>
}

internal class EventsRepository @Inject constructor(
    retrofit: Retrofit,
    private val apiCall: ApiCall,
) {
    private val api = retrofit.create(EventsApi::class.java)

    suspend fun list(roomId: String, month: YearMonth): ApiResult<EventListResponse> =
        required { api.list(roomId, month.toString()) }

    suspend fun get(roomId: String, eventId: String): ApiResult<EventDetail> =
        required { api.get(roomId, eventId) }

    suspend fun create(roomId: String, body: CreateEventRequest): ApiResult<EventDetail> =
        required { api.create(roomId, body) }

    suspend fun update(roomId: String, eventId: String, body: UpdateEventRequest): ApiResult<EventDetail> =
        required { api.update(roomId, eventId, body) }

    suspend fun delete(roomId: String, eventId: String): ApiResult<Unit?> =
        apiCall { api.delete(roomId, eventId) }

    suspend fun join(roomId: String, eventId: String): ApiResult<EventDetail> =
        required { api.join(roomId, eventId) }

    suspend fun leave(roomId: String, eventId: String): ApiResult<EventDetail> =
        required { api.leave(roomId, eventId) }

    suspend fun members(roomId: String): ApiResult<List<EventRoomMember>> =
        required { api.members(roomId) }

    suspend fun myUserId(): ApiResult<String> = when (val res = required { api.me() }) {
        is ApiResult.Success -> ApiResult.Success(res.value.id)
        is ApiResult.HttpError -> res
        is ApiResult.NetworkError -> res
    }

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty events API response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
