package com.group6.roommate.feature.chore

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import java.time.Instant
import javax.inject.Inject
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

@Serializable
internal enum class SubmissionStatus {
    PENDING,
    APPROVED,
    REJECTED,
    CANCELLED,
    EXPIRED,
}

@Serializable
internal data class ChoreSubmission(
    val id: String,
    val choreId: String,
    val status: SubmissionStatus,
    val choreStatus: ChoreStatus,
    val photoFileId: String,
    val photoUrl: String,
    val note: String? = null,
    val reviewNote: String? = null,
    val submittedAt: String,
    val resolvedAt: String? = null,
    val submitter: ChoreAssignee,
    val reviewer: ChoreAssignee? = null,
)

@Serializable
internal data class ChoreDetail(
    val id: String,
    val title: String,
    val description: String? = null,
    val dueAt: String,
    val priority: ChorePriority,
    val status: ChoreStatus,
    val rotationId: String? = null,
    val assignee: ChoreAssignee? = null,
    val myMemberId: String,
    val canAssign: Boolean,
    val canEdit: Boolean,
    val canSubmit: Boolean,
    val canReview: Boolean,
    val latestSubmission: ChoreSubmission? = null,
) {
    /** Only a chore somebody still has to do in time can be exchanged. */
    fun canSwap(now: Instant): Boolean =
        status == ChoreStatus.TODO && assignee != null && Instant.parse(dueAt).isAfter(now)

    fun toChore() = Chore(
        id = id,
        title = title,
        description = description,
        dueAt = dueAt,
        priority = priority,
        status = status,
        rotationId = rotationId,
        assignee = assignee,
    )
}

@Serializable
internal data class ChoreMemberStat(
    val member: ChoreAssignee,
    val approved: Int,
    val onTime: Int,
    val rate: Double? = null,
)

@Serializable
internal data class ChoreStats(
    val windowDays: Int = 30,
    val items: List<ChoreMemberStat> = emptyList(),
)

@Serializable
internal data class SubmitChoreInput(
    val photoFileId: String,
    val note: String? = null,
)

@Serializable
internal data class RedoChoreInput(val reviewNote: String)

private interface ChoreSubmissionsApi {
    @GET("rooms/{roomId}/chores/stats")
    suspend fun stats(@Path("roomId") roomId: String): Response<ChoreStats>

    @GET("rooms/{roomId}/chores/{id}")
    suspend fun detail(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<ChoreDetail>

    @GET("rooms/{roomId}/chores/{id}/submissions")
    suspend fun submissions(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<List<ChoreSubmission>>

    @POST("rooms/{roomId}/chores/{id}/submissions")
    suspend fun submit(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: SubmitChoreInput,
    ): Response<ChoreSubmission>

    @POST("rooms/{roomId}/chores/{id}/submissions/{submissionId}/approve")
    suspend fun approve(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Path("submissionId") submissionId: String,
    ): Response<ChoreSubmission>

    @POST("rooms/{roomId}/chores/{id}/submissions/{submissionId}/redo")
    suspend fun redo(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Path("submissionId") submissionId: String,
        @Body input: RedoChoreInput,
    ): Response<ChoreSubmission>
}

internal class ChoreSubmissionsRepository @Inject constructor(
    private val retrofit: Retrofit,
    private val call: ApiCall,
    private val chat: ChatRepository,
) {
    private val api = retrofit.create(ChoreSubmissionsApi::class.java)

    suspend fun stats(roomId: String) = call { api.stats(roomId) }

    suspend fun detail(roomId: String, choreId: String) = call { api.detail(roomId, choreId) }

    suspend fun submissions(roomId: String, choreId: String) =
        call { api.submissions(roomId, choreId) }

    suspend fun submit(roomId: String, choreId: String, input: SubmitChoreInput) =
        call { api.submit(roomId, choreId, input) }

    suspend fun approve(roomId: String, choreId: String, submissionId: String) =
        call { api.approve(roomId, choreId, submissionId) }

    suspend fun redo(roomId: String, choreId: String, submissionId: String, reviewNote: String) =
        call { api.redo(roomId, choreId, submissionId, RedoChoreInput(reviewNote)) }

    suspend fun uploadPhoto(roomId: String, bytes: ByteArray) = chat.upload(roomId, bytes) {}

    /** Resolves a relative `/api/v1/files/...` signed URL against the API base URL. */
    fun resolvePhotoUrl(rawUrl: String): String =
        retrofit.baseUrl().resolve(rawUrl)?.toString() ?: rawUrl

    suspend fun freshPhotoUrl(fileId: String, fallbackUrl: String): String =
        chat.photoUrl(fileId) ?: resolvePhotoUrl(fallbackUrl)
}

internal fun ChoreSubmission.resolvedPhoto(resolve: (String) -> String): ChoreSubmission =
    copy(photoUrl = resolve(photoUrl))

internal fun ApiResult<*>.isProcessedConflict(): Boolean =
    this is ApiResult.HttpError && statusCode == 409
