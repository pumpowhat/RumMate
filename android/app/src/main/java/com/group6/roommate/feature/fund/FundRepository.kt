package com.group6.roommate.feature.fund

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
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
internal enum class FundKind {
    @SerialName("CONTRIBUTE") Contribute,
    @SerialName("SPEND") Spend,

    /** Money given back to a member who left; only the server writes it. */
    @SerialName("REFUND") Refund,
}

@Serializable
internal enum class FundStatus {
    @SerialName("PENDING") Pending,
    @SerialName("CONFIRMED") Confirmed,
    @SerialName("REJECTED") Rejected,
    @SerialName("CANCELLED") Cancelled,
}

@Serializable
internal enum class ContributionStatus {
    @SerialName("PAID") Paid,
    @SerialName("PENDING") Pending,
    @SerialName("PARTIAL") Partial,
    @SerialName("UNPAID") Unpaid,
}

/** An active member and what they gave in [Fund.month]. */
@Serializable
internal data class FundContributor(
    val memberId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val managesFund: Boolean = false,
    val contributed: Long = 0,
    val pending: Long = 0,
    val status: ContributionStatus = ContributionStatus.Unpaid,
)

@Serializable
internal data class Fund(
    val balance: Long,
    /** VND per member per month; 0 when the room has no target. */
    val monthlyContribution: Long,
    /** `YYYY-MM`. */
    val month: String,
    /** The owner comes first. */
    val members: List<FundContributor>,
    val myMemberId: String,
    val pendingCount: Int = 0,
    val canManage: Boolean = false,
    val canApprove: Boolean = false,
)

@Serializable
internal data class FundMember(val memberId: String, val displayName: String, val avatarUrl: String? = null)

@Serializable
internal data class FundTransaction(
    val id: String,
    val kind: FundKind,
    val status: FundStatus,
    /** Always positive; [kind] gives the direction. */
    val amount: Long,
    val periodMonth: String? = null,
    val reason: String? = null,
    val fileId: String? = null,
    val member: FundMember,
    val recordedBy: FundMember,
    val resolvedBy: FundMember? = null,
    val createdAt: String,
    val resolvedAt: String? = null,
    val canReview: Boolean = false,
    val canCancel: Boolean = false,
)

@Serializable
internal data class FundTransactionPage(val items: List<FundTransaction>, val nextCursor: String? = null)

@Serializable
internal data class NewFundTransaction(
    val kind: FundKind,
    val amount: Long,
    val memberId: String? = null,
    val reason: String? = null,
    val fileId: String? = null,
)

@Serializable
internal data class FundTargetInput(val monthlyContribution: Long)

internal enum class FundFilter(val kind: String? = null, val status: String? = null) {
    All,
    In(kind = "CONTRIBUTE"),
    Out(kind = "SPEND"),
    Pending(status = "PENDING"),
}

internal enum class FundAction(val path: String) { Confirm("confirm"), Reject("reject"), Cancel("cancel") }

internal const val FUND_PAGE_SIZE = 20

/** The most the server returns at once. */
internal const val FUND_MAX_PAGE_SIZE = 100

private interface FundApi {
    @GET("rooms/{roomId}/fund")
    suspend fun fund(@Path("roomId") roomId: String): Response<Fund>

    @PATCH("rooms/{roomId}/fund")
    suspend fun setTarget(@Path("roomId") roomId: String, @Body input: FundTargetInput): Response<Fund>

    @GET("rooms/{roomId}/fund/transactions")
    suspend fun transactions(
        @Path("roomId") roomId: String,
        @Query("kind") kind: String?,
        @Query("status") status: String?,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): Response<FundTransactionPage>

    @POST("rooms/{roomId}/fund/transactions")
    suspend fun record(@Path("roomId") roomId: String, @Body input: NewFundTransaction): Response<FundTransaction>

    @POST("rooms/{roomId}/fund/transactions/{id}/{action}")
    suspend fun act(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Path("action") action: String,
    ): Response<FundTransaction>
}

/** F18 shared fund: a pool of cash apart from what members owe each other. */
internal class FundRepository @Inject constructor(
    retrofit: Retrofit,
    private val apiCall: ApiCall,
    private val roomPhotos: ChatRepository,
) {
    private val api = retrofit.create(FundApi::class.java)

    suspend fun fund(roomId: String) = required { api.fund(roomId) }

    suspend fun setTarget(roomId: String, amount: Long) = required { api.setTarget(roomId, FundTargetInput(amount)) }

    suspend fun transactions(roomId: String, filter: FundFilter, cursor: String? = null, limit: Int = FUND_PAGE_SIZE) =
        required { api.transactions(roomId, filter.kind, filter.status, cursor, limit) }

    suspend fun record(roomId: String, input: NewFundTransaction) = required { api.record(roomId, input) }

    suspend fun act(roomId: String, id: String, action: FundAction) = required { api.act(roomId, id, action.path) }

    suspend fun uploadPhoto(roomId: String, bytes: ByteArray) = roomPhotos.upload(roomId, bytes) {}

    suspend fun photoUrl(fileId: String) = roomPhotos.photoUrl(fileId)

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty fund response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
