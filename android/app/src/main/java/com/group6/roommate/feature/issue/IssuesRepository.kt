package com.group6.roommate.feature.issue

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.expense.ExpenseDetail
import com.group6.roommate.feature.expense.SplitMemberInput
import com.group6.roommate.feature.expense.SplitMode
import java.io.IOException
import javax.inject.Inject
import kotlinx.serialization.SerialName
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
internal enum class IssueStatus(val apiValue: String) {
    @SerialName("NEW") New("NEW"),
    @SerialName("IN_PROGRESS") InProgress("IN_PROGRESS"),
    @SerialName("DONE") Done("DONE"),
}

@Serializable
internal enum class IssuePriority(val apiValue: String) {
    @SerialName("NORMAL") Normal("NORMAL"),
    @SerialName("URGENT") Urgent("URGENT"),
}

@Serializable
internal data class IssueMember(
    val memberId: String,
    val userId: String,
    val displayName: String,
    val avatarUrl: String? = null,
)

@Serializable
internal data class IssuePhoto(
    val fileId: String,
    val position: Int,
    val url: String,
)

@Serializable
internal data class IssueUpdateItem(
    val id: String,
    val author: IssueMember,
    val body: String? = null,
    val statusAfter: IssueStatus? = null,
    val photos: List<IssuePhoto> = emptyList(),
    val createdAt: String,
)

@Serializable
internal data class IssueExpenseRef(
    val id: String,
    val title: String,
    val amount: Long,
    val spentOn: String,
)

@Serializable
internal data class IssueSummary(
    val id: String,
    val title: String,
    val description: String,
    val location: String,
    val priority: IssuePriority,
    val status: IssueStatus,
    val reporter: IssueMember,
    val assignee: IssueMember? = null,
    val scheduledRepairAt: String? = null,
    val estimatedCost: Long? = null,
    val repairExpenseId: String? = null,
    val photoCount: Int = 0,
    val thumbnailUrl: String? = null,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
internal data class IssueDetail(
    val id: String,
    val title: String,
    val description: String,
    val location: String,
    val priority: IssuePriority,
    val status: IssueStatus,
    val reporter: IssueMember,
    val assignee: IssueMember? = null,
    val scheduledRepairAt: String? = null,
    val estimatedCost: Long? = null,
    val repairExpenseId: String? = null,
    val photoCount: Int = 0,
    val thumbnailUrl: String? = null,
    val createdAt: String,
    val updatedAt: String,
    val photos: List<IssuePhoto> = emptyList(),
    val updates: List<IssueUpdateItem> = emptyList(),
    val repairExpense: IssueExpenseRef? = null,
    val canManage: Boolean = false,
    val canRecordExpense: Boolean = false,
)

@Serializable
internal data class IssuePage(
    val items: List<IssueSummary>,
    val nextCursor: String? = null,
)

@Serializable
internal data class CreateIssueInput(
    val title: String,
    val description: String,
    val location: String,
    val priority: IssuePriority = IssuePriority.Normal,
    val photoFileIds: List<String> = emptyList(),
)

@Serializable
internal data class PatchIssueInput(
    val assigneeMemberId: String?,
    val scheduledRepairAt: String?,
    val estimatedCost: Long?,
)

@Serializable
internal data class CreateIssueUpdateInput(
    val body: String? = null,
    val status: IssueStatus? = null,
    val photoFileIds: List<String>? = null,
)

@Serializable
internal data class CreateIssueExpenseInput(
    val amount: Long,
    val payerMemberId: String? = null,
    val splitMode: SplitMode,
    val splits: List<SplitMemberInput>? = null,
    val stayFrom: String? = null,
    val stayTo: String? = null,
)

private const val IssuesRoute = "rooms/{roomId}/issues"
private const val IssueItemRoute = "$IssuesRoute/{id}"

private interface IssuesApi {
    @GET(IssuesRoute)
    suspend fun list(
        @Path("roomId") roomId: String,
        @Query("status") status: String?,
        @Query("cursor") cursor: String?,
    ): Response<IssuePage>

    @GET(IssueItemRoute)
    suspend fun get(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<IssueDetail>

    @POST(IssuesRoute)
    suspend fun create(
        @Path("roomId") roomId: String,
        @Body input: CreateIssueInput,
    ): Response<IssueDetail>

    @PATCH(IssueItemRoute)
    suspend fun patch(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: PatchIssueInput,
    ): Response<IssueDetail>

    @POST("$IssueItemRoute/updates")
    suspend fun addUpdate(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: CreateIssueUpdateInput,
    ): Response<IssueDetail>

    @POST("$IssueItemRoute/expense")
    suspend fun createExpense(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: CreateIssueExpenseInput,
    ): Response<ExpenseDetail>
}

internal class IssuesRepository @Inject constructor(
    retrofit: Retrofit,
    private val call: ApiCall,
    private val roomPhotos: ChatRepository,
) {
    private val api = retrofit.create(IssuesApi::class.java)

    suspend fun list(roomId: String, status: IssueStatus? = null, cursor: String? = null): ApiResult<IssuePage> =
        required { api.list(roomId, status?.apiValue, cursor) }

    suspend fun get(roomId: String, id: String): ApiResult<IssueDetail> =
        required { api.get(roomId, id) }

    suspend fun create(roomId: String, input: CreateIssueInput): ApiResult<IssueDetail> =
        required { api.create(roomId, input) }

    suspend fun patch(roomId: String, id: String, input: PatchIssueInput): ApiResult<IssueDetail> =
        required { api.patch(roomId, id, input) }

    suspend fun addUpdate(roomId: String, id: String, input: CreateIssueUpdateInput): ApiResult<IssueDetail> =
        required { api.addUpdate(roomId, id, input) }

    suspend fun createExpense(
        roomId: String,
        id: String,
        input: CreateIssueExpenseInput,
    ): ApiResult<ExpenseDetail> = required { api.createExpense(roomId, id, input) }

    suspend fun upload(roomId: String, bytes: ByteArray) = roomPhotos.upload(roomId, bytes) {}

    private suspend fun <T : Any> required(request: suspend () -> Response<T>): ApiResult<T> =
        when (val result = call(request)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty issues API response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
