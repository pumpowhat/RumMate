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
import retrofit2.http.Query

@Serializable
internal enum class ChorePriority { LOW, NORMAL, HIGH }

@Serializable
internal enum class ChoreStatus { TODO, SUBMITTED, DONE }

@Serializable
internal data class ChoreAssignee(val id: String, val name: String, val avatarUrl: String? = null)

@Serializable
internal data class Chore(
    val id: String,
    val title: String,
    val description: String? = null,
    val dueAt: String,
    val priority: ChorePriority,
    val status: ChoreStatus,
    val rotationId: String? = null,
    val assignee: ChoreAssignee? = null,
)

@Serializable
internal data class ChorePage(
    val items: List<Chore>,
    val nextCursor: String? = null,
    val myMemberId: String,
    val canAssign: Boolean,
)

internal data class ChoreFilter(val assigneeId: String? = null, val status: ChoreStatus? = null)

@Serializable
internal data class ChoreInput(
    val title: String,
    val description: String?,
    val priority: ChorePriority,
    val assigneeMemberId: String?,
    val dueAt: String? = null,
)

private interface ChoresApi {
    @GET("rooms/{roomId}/chores")
    suspend fun list(
        @Path("roomId") roomId: String,
        @Query("assigneeId") assigneeId: String?,
        @Query("status") status: String?,
        @Query("cursor") cursor: String?,
    ): Response<ChorePage>

    @POST("rooms/{roomId}/chores")
    suspend fun create(@Path("roomId") roomId: String, @Body input: ChoreInput): Response<Chore>

    @PATCH("rooms/{roomId}/chores/{id}")
    suspend fun update(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: ChoreInput,
    ): Response<Chore>

    @DELETE("rooms/{roomId}/chores/{id}")
    suspend fun delete(@Path("roomId") roomId: String, @Path("id") id: String): Response<Unit>
}

internal class ChoresRepository @Inject constructor(retrofit: Retrofit, private val call: ApiCall) {
    private val api = retrofit.create(ChoresApi::class.java)

    suspend fun list(roomId: String, filter: ChoreFilter, cursor: String?) =
        call { api.list(roomId, filter.assigneeId, filter.status?.name, cursor) }

    suspend fun save(roomId: String, id: String?, input: ChoreInput) =
        call { if (id == null) api.create(roomId, input) else api.update(roomId, id, input) }

    suspend fun delete(roomId: String, id: String) = call { api.delete(roomId, id) }
}
