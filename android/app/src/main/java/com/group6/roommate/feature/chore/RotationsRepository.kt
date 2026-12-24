package com.group6.roommate.feature.chore

import com.group6.roommate.core.network.ApiCall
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

internal enum class RotationCadence { DAILY, WEEKLY, MONTHLY }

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
    val cadence: RotationCadence,
    /** A turn every [interval] days, weeks or months from [startDate]. */
    val interval: Int,
    val startDate: String,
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
    val choreId: String,
    val rotationId: String,
    val title: String,
    val dueAt: String,
    val status: ChoreStatus,
    val assignee: ChoreAssignee? = null,
)

/** Every field is sent, so `description = null` clears the description. */
@Serializable
internal data class RotationInput(
    val title: String,
    val description: String?,
    val priority: ChorePriority,
    val cadence: RotationCadence,
    val interval: Int,
    val startDate: String,
    val dueTime: String,
    val memberIds: List<String>,
)

@Serializable
internal data class ToggleRotationInput(val enabled: Boolean)

private interface RotationsApi {
    @GET("rooms/{roomId}/rotations")
    suspend fun list(@Path("roomId") roomId: String): Response<RotationList>

    @GET("rooms/{roomId}/rotations/roster")
    suspend fun roster(@Path("roomId") roomId: String): Response<List<RosterEntry>>

    @POST("rooms/{roomId}/rotations")
    suspend fun create(
        @Path("roomId") roomId: String,
        @Body input: RotationInput,
    ): Response<ChoreRotation>

    @PATCH("rooms/{roomId}/rotations/{id}")
    suspend fun update(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: RotationInput,
    ): Response<ChoreRotation>

    @PATCH("rooms/{roomId}/rotations/{id}")
    suspend fun toggle(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: ToggleRotationInput,
    ): Response<ChoreRotation>

    @DELETE("rooms/{roomId}/rotations/{id}")
    suspend fun delete(@Path("roomId") roomId: String, @Path("id") id: String): Response<Unit>
}

internal class RotationsRepository @Inject constructor(retrofit: Retrofit, private val call: ApiCall) {
    private val api = retrofit.create(RotationsApi::class.java)

    suspend fun list(roomId: String) = call { api.list(roomId) }

    suspend fun roster(roomId: String) = call { api.roster(roomId) }

    suspend fun create(roomId: String, input: RotationInput) = call { api.create(roomId, input) }

    suspend fun update(roomId: String, id: String, input: RotationInput) =
        call { api.update(roomId, id, input) }

    suspend fun toggle(roomId: String, id: String, enabled: Boolean) =
        call { api.toggle(roomId, id, ToggleRotationInput(enabled)) }

    suspend fun delete(roomId: String, id: String) = call { api.delete(roomId, id) }
}
