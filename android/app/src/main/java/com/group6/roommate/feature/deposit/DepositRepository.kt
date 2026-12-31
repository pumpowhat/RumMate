package com.group6.roommate.feature.deposit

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
import retrofit2.http.PUT
import retrofit2.http.Path

@Serializable
internal enum class DepositStatus {
    @SerialName("UNPAID") Unpaid,
    @SerialName("PENDING") Pending,
    @SerialName("PAID") Paid,
}

/** An active member and what they put down for the room. */
@Serializable
internal data class MemberDeposit(
    val memberId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val isOwner: Boolean = false,
    /** Whole VND; 0 when nothing is asked from them. */
    val amount: Long = 0,
    /** Null when nothing is asked from them. */
    val status: DepositStatus? = null,
    val proofFileId: String? = null,
    /** Why the owner refused the last proof. */
    val rejectReason: String? = null,
    val paidAt: String? = null,
    val canEdit: Boolean = false,
    val canReview: Boolean = false,
)

@Serializable
internal data class RoomDeposits(
    /** Whole VND asked from each new member; 0 asks for nothing. */
    val defaultAmount: Long,
    val myMemberId: String,
    /** The owner receives the transfers. */
    val ownerMemberId: String,
    val canManage: Boolean = false,
    /** The owner comes first. */
    val members: List<MemberDeposit>,
)

@Serializable
internal data class DepositDefaultInput(val defaultAmount: Long)

@Serializable
internal data class MemberDepositInput(val amount: Long, val paid: Boolean)

@Serializable
internal data class DepositProofInput(val amount: Long, val proofFileId: String)

@Serializable
internal data class DepositRejection(val reason: String)

private interface DepositsApi {
    @GET("rooms/{roomId}/deposits")
    suspend fun deposits(@Path("roomId") roomId: String): Response<RoomDeposits>

    @PATCH("rooms/{roomId}/deposits")
    suspend fun setDefault(@Path("roomId") roomId: String, @Body input: DepositDefaultInput): Response<RoomDeposits>

    @PUT("rooms/{roomId}/deposits/{memberId}")
    suspend fun setForMember(
        @Path("roomId") roomId: String,
        @Path("memberId") memberId: String,
        @Body input: MemberDepositInput,
    ): Response<RoomDeposits>

    @POST("rooms/{roomId}/deposits/me/submit")
    suspend fun submit(@Path("roomId") roomId: String, @Body input: DepositProofInput): Response<RoomDeposits>

    @POST("rooms/{roomId}/deposits/me/withdraw")
    suspend fun withdraw(@Path("roomId") roomId: String): Response<RoomDeposits>

    @POST("rooms/{roomId}/deposits/{memberId}/confirm")
    suspend fun confirm(@Path("roomId") roomId: String, @Path("memberId") memberId: String): Response<RoomDeposits>

    @POST("rooms/{roomId}/deposits/{memberId}/reject")
    suspend fun reject(
        @Path("roomId") roomId: String,
        @Path("memberId") memberId: String,
        @Body input: DepositRejection,
    ): Response<RoomDeposits>
}

/** F26 room deposit: apart from expenses, debts and the fund, because the landlord holds the money. */
internal class DepositRepository @Inject constructor(
    retrofit: Retrofit,
    private val apiCall: ApiCall,
    private val roomPhotos: ChatRepository,
) {
    private val api = retrofit.create(DepositsApi::class.java)

    suspend fun deposits(roomId: String) = required { api.deposits(roomId) }

    suspend fun setDefault(roomId: String, amount: Long) = required { api.setDefault(roomId, DepositDefaultInput(amount)) }

    suspend fun setForMember(roomId: String, memberId: String, amount: Long, paid: Boolean) =
        required { api.setForMember(roomId, memberId, MemberDepositInput(amount, paid)) }

    suspend fun submit(roomId: String, amount: Long, proofFileId: String) =
        required { api.submit(roomId, DepositProofInput(amount, proofFileId)) }

    suspend fun withdraw(roomId: String) = required { api.withdraw(roomId) }

    suspend fun confirm(roomId: String, memberId: String) = required { api.confirm(roomId, memberId) }

    suspend fun reject(roomId: String, memberId: String, reason: String) =
        required { api.reject(roomId, memberId, DepositRejection(reason.trim())) }

    suspend fun uploadProof(roomId: String, bytes: ByteArray) = roomPhotos.upload(roomId, bytes) {}

    suspend fun proofUrl(fileId: String) = roomPhotos.photoUrl(fileId)

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty deposit response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
