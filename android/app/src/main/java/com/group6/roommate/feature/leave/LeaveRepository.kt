package com.group6.roommate.feature.leave

import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

@Serializable
internal enum class LeaveStatus {
    @SerialName("PENDING") Pending,
    @SerialName("APPROVED") Approved,
    @SerialName("REJECTED") Rejected,
    @SerialName("CANCELLED") Cancelled,
}

/** What stops a request from being sent, or from being approved yet. */
@Serializable
internal enum class LeaveBlocker {
    @SerialName("BALANCE") Balance,
    @SerialName("PAYMENTS") Payments,
    @SerialName("CONTRIBUTIONS") Contributions,
    @SerialName("LOANS") Loans,
    @SerialName("NO_SUCCESSOR") NoSuccessor,
}

@Serializable
internal data class LeaveMember(val memberId: String, val displayName: String, val avatarUrl: String? = null)

@Serializable
internal data class LeaveRequest(
    val id: String,
    val status: LeaveStatus,
    val member: LeaveMember,
    /** Who becomes the owner; null unless the owner is leaving. */
    val successor: LeaveMember? = null,
    /** Who has to review it now, or who did. */
    val reviewer: LeaveMember? = null,
    val note: String? = null,
    /** An estimate while pending. */
    val fundRefund: Long = 0,
    /** What the landlord holds for them (F26); 0 when they paid no deposit. */
    val paidDeposit: Long = 0,
    /** Whether they already got it back; null when they did not say. */
    val depositReturned: Boolean? = null,
    /** The last member is leaving. */
    val willArchive: Boolean = false,
    val blockers: List<LeaveBlocker> = emptyList(),
    val requestedAt: String,
    val rejectReason: String? = null,
    val canReview: Boolean = false,
)

@Serializable
internal data class LeaveTransfer(val from: LeaveMember, val to: LeaveMember, val amount: Long)

@Serializable
internal data class LeaveLoan(
    val loanId: String,
    val assetName: String,
    /** False when the caller lent it to someone. */
    val borrowed: Boolean,
    val otherName: String? = null,
)

@Serializable
internal data class Successor(
    val memberId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val joinedAt: String,
    /** `YYYY-MM-DD`; set while they are on an approved absence. */
    val awayUntil: String? = null,
)

@Serializable
internal data class LeavePreview(
    val isOwner: Boolean,
    val willArchive: Boolean,
    /** The balance once every pending payment is confirmed; negative when the caller owes. */
    val expectedNet: Long,
    val transfers: List<LeaveTransfer> = emptyList(),
    val pendingPayments: Int = 0,
    val pendingContributions: Int = 0,
    val loans: List<LeaveLoan> = emptyList(),
    val ownAssets: List<String> = emptyList(),
    val openChores: Int = 0,
    val pausedCharges: List<String> = emptyList(),
    val fundRefund: Long = 0,
    /** What the landlord holds for the caller (F26); 0 when they paid no deposit. */
    val paidDeposit: Long = 0,
    /** Longest-staying first. */
    val successors: List<Successor> = emptyList(),
    val blockers: List<LeaveBlocker> = emptyList(),
    /** The pending request, or the last one if it was rejected. */
    val request: LeaveRequest? = null,
)

@Serializable
internal data class NewLeaveRequest(
    val successorMemberId: String? = null,
    val note: String? = null,
    val depositReturned: Boolean? = null,
)

@Serializable
internal data class LeaveRejection(val rejectReason: String)

private interface LeaveApi {
    @GET("rooms/{roomId}/leave/preview")
    suspend fun preview(@Path("roomId") roomId: String): Response<LeavePreview>

    @GET("rooms/{roomId}/leave-requests")
    suspend fun toReview(@Path("roomId") roomId: String): Response<List<LeaveRequest>>

    @POST("rooms/{roomId}/leave-requests")
    suspend fun submit(@Path("roomId") roomId: String, @Body input: NewLeaveRequest): Response<LeaveRequest>

    @POST("rooms/{roomId}/leave-requests/{id}/approve")
    suspend fun approve(@Path("roomId") roomId: String, @Path("id") id: String): Response<LeaveRequest>

    @POST("rooms/{roomId}/leave-requests/{id}/cancel")
    suspend fun cancel(@Path("roomId") roomId: String, @Path("id") id: String): Response<LeaveRequest>

    @POST("rooms/{roomId}/leave-requests/{id}/reject")
    suspend fun reject(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: LeaveRejection,
    ): Response<LeaveRequest>
}

/** F6 leaving a room: the settlement summary, the request and its review. */
internal class LeaveRepository @Inject constructor(
    retrofit: Retrofit,
    private val apiCall: ApiCall,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
) {
    private val api = retrofit.create(LeaveApi::class.java)

    suspend fun preview(roomId: String) = required { api.preview(roomId) }

    /** The pending requests the caller has to review; empty for everyone else. */
    suspend fun toReview(roomId: String) = required { api.toReview(roomId) }

    suspend fun submit(roomId: String, input: NewLeaveRequest) = required { api.submit(roomId, input) }

    suspend fun approve(roomId: String, id: String) = required { api.approve(roomId, id) }

    suspend fun cancel(roomId: String, id: String) = required { api.cancel(roomId, id) }

    suspend fun reject(roomId: String, id: String, reason: String) =
        required { api.reject(roomId, id, LeaveRejection(reason)) }

    /**
     * Emits when something a leave screen shows may have changed on another phone. Reconnects with
     * backoff while collected, and ends after a last emission once the user is out of the room.
     */
    fun changes(roomId: String): Flow<Unit> = flow {
        val sessionId = tokens.current()?.id ?: return@flow
        var retry = 1_000L
        while (true) {
            val session = tokens.current()?.takeIf { it.id == sessionId } ?: return@flow
            var forbidden = false
            chat.events(roomId, session.accessToken).collect { event ->
                when (event) {
                    ChatEvent.Joined -> {
                        retry = 1_000L
                        emit(Unit)
                    }
                    is ChatEvent.RequestChanged, is ChatEvent.PaymentChanged, is ChatEvent.FundChanged,
                    is ChatEvent.DepositChanged -> emit(Unit)
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            if (forbidden) {
                emit(Unit)
                return@flow
            }
            delay(retry)
            retry = (retry * 2).coerceAtMost(8_000L)
        }
    }

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty leave response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
