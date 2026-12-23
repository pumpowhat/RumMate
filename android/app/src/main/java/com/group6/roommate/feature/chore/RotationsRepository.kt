package com.group6.roommate.feature.chore

import com.group6.roommate.core.network.ApiCall
import javax.inject.Inject
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
internal data class RotationMember(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
    val position: Int,
)

@Serializable
internal data class ChoreRotation(
    val id: String,
    val title: String,
    val description: String? = null,
    val priority: ChorePriority,
    val dueWeekday: Int,
    val dueTime: String,
    val enabled: Boolean,
    val members: List<RotationMember> = emptyList(),
)

@Serializable
internal data class RotationList(
    val items: List<ChoreRotation>,
    val canAssign: Boolean,
)

@Serializable
internal data class RosterEntry(
    val periodStart: String,
    val rotationId: String,
    val title: String,
    val assignee: ChoreAssignee? = null,
    val dueAt: String,
    val projected: Boolean,
)

@Serializable
internal data class CreateRotationInput(
    val title: String,
    val description: String? = null,
    val priority: ChorePriority,
    val dueWeekday: Int,
    val dueTime: String,
    val memberIds: List<String>,
)

@Serializable
internal data class UpdateRotationInput(
    val title: String? = null,
    val description: String? = null,
    val priority: ChorePriority? = null,
    val dueWeekday: Int? = null,
    val dueTime: String? = null,
    val memberIds: List<String>? = null,
    val enabled: Boolean? = null,
)

@Serializable
internal data class ToggleRotationInput(val enabled: Boolean)

private interface RotationsApi {
    @GET("rooms/{roomId}/rotations")
    suspend fun list(@Path("roomId") roomId: String): Response<RotationList>

    @GET("rooms/{roomId}/rotations/roster")
    suspend fun roster(
        @Path("roomId") roomId: String,
        @Query("weeks") weeks: Int,
    ): Response<List<RosterEntry>>

    @POST("rooms/{roomId}/rotations")
    suspend fun create(
        @Path("roomId") roomId: String,
        @Body input: CreateRotationInput,
    ): Response<ChoreRotation>

    @PATCH("rooms/{roomId}/rotations/{id}")
    suspend fun update(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: UpdateRotationInput,
    ): Response<ChoreRotation>

    @PATCH("rooms/{roomId}/rotations/{id}")
    suspend fun toggle(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: ToggleRotationInput,
    ): Response<ChoreRotation>
}

internal class RotationsRepository @Inject constructor(retrofit: Retrofit, private val call: ApiCall) {
    private val api = retrofit.create(RotationsApi::class.java)

    suspend fun list(roomId: String) = call { api.list(roomId) }

    suspend fun roster(roomId: String, weeks: Int = 4) = call { api.roster(roomId, weeks) }

    suspend fun create(roomId: String, input: CreateRotationInput) = call { api.create(roomId, input) }

    suspend fun update(roomId: String, id: String, input: UpdateRotationInput) =
        call { api.update(roomId, id, input) }

    suspend fun toggle(roomId: String, id: String, enabled: Boolean) =
        call { api.toggle(roomId, id, ToggleRotationInput(enabled)) }
}
