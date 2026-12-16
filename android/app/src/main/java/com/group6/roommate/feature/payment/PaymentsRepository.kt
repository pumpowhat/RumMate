package com.group6.roommate.feature.payment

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
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
internal enum class PaymentStatus {
    @SerialName("PENDING") Pending,
    @SerialName("CONFIRMED") Confirmed,
    @SerialName("REJECTED") Rejected,
    @SerialName("CANCELLED") Cancelled,
}

@Serializable
internal enum class PaymentDirection {
    @SerialName("SENT") Sent,
    @SerialName("RECEIVED") Received,
    @SerialName("OTHER") Other,
}

@Serializable
internal enum class RejectReason {
    @SerialName("NOT_RECEIVED") NotReceived,
    @SerialName("WRONG_AMOUNT") WrongAmount,
    @SerialName("UNCLEAR_PROOF") UnclearProof,
    @SerialName("OTHER") Other,
}

@Serializable
internal data class PaymentMember(val memberId: String, val displayName: String, val avatarUrl: String? = null)

@Serializable
internal data class Payment(
    val id: String,
    val roomId: String,
    val from: PaymentMember,
    val to: PaymentMember,
    /** Whole VND. */
    val amount: Long,
    val status: PaymentStatus,
    val proofFileId: String,
    val expenseId: String? = null,
    val note: String? = null,
    val rejectReason: RejectReason? = null,
    val rejectNote: String? = null,
    val resendOfPaymentId: String? = null,
    val direction: PaymentDirection = PaymentDirection.Other,
    /** I received it and it is still pending: show confirm and reject. */
    val canRespond: Boolean = false,
    /** I sent it and it is still pending. */
    val canCancel: Boolean = false,
    /** I sent it, it was rejected and I have not resent it. */
    val canResend: Boolean = false,
    val createdAt: String,
    val resolvedAt: String? = null,
)

@Serializable
internal data class PaymentPage(
    val items: List<Payment>,
    val nextCursor: String? = null,
    val myMemberId: String,
    val pendingForMe: Int = 0,
)

@Serializable
internal data class Bank(val bin: String, val code: String, val name: String)

@Serializable
internal data class BankAccount(
    val bankBin: String,
    val bankName: String,
    val accountNumber: String,
    val accountName: String,
)

@Serializable
internal data class PayeeBankAccount(
    val bankBin: String,
    val bankName: String,
    val accountNumber: String,
    val accountName: String,
    /** The message the VietQR carries, for typing the transfer by hand. */
    val transferMessage: String,
)

/** `account` is null until the user adds one. */
@Serializable
internal data class MyBankAccount(val account: BankAccount? = null)

@Serializable
internal data class BankAccountInput(val bankBin: String, val accountNumber: String, val accountName: String)

@Serializable
internal data class NewPayment(
    val toMemberId: String,
    val amount: Long,
    val proofFileId: String,
    val note: String? = null,
    val resendOfPaymentId: String? = null,
)

@Serializable
internal data class RejectPayment(val reason: RejectReason, val note: String? = null)

internal enum class PaymentBox(val query: String) { Inbox("inbox"), Sent("sent"), All("all") }

private interface PaymentsApi {
    @GET("rooms/{roomId}/payments")
    suspend fun list(
        @Path("roomId") roomId: String,
        @Query("box") box: String,
        @Query("status") status: String?,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): Response<PaymentPage>

    @POST("rooms/{roomId}/payments")
    suspend fun create(@Path("roomId") roomId: String, @Body payment: NewPayment): Response<Payment>

    @GET("payments/{id}")
    suspend fun get(@Path("id") id: String): Response<Payment>

    @POST("payments/{id}/confirm")
    suspend fun confirm(@Path("id") id: String): Response<Payment>

    @POST("payments/{id}/reject")
    suspend fun reject(@Path("id") id: String, @Body reject: RejectPayment): Response<Payment>

    @POST("payments/{id}/cancel")
    suspend fun cancel(@Path("id") id: String): Response<Payment>

    @GET("rooms/{roomId}/members/{memberId}/bank-account")
    suspend fun payee(@Path("roomId") roomId: String, @Path("memberId") memberId: String): Response<PayeeBankAccount>

    @GET("banks")
    suspend fun banks(): Response<List<Bank>>

    @GET("me/bank-account")
    suspend fun myBankAccount(): Response<MyBankAccount>

    @PUT("me/bank-account")
    suspend fun saveBankAccount(@Body input: BankAccountInput): Response<BankAccount>

    @DELETE("me/bank-account")
    suspend fun removeBankAccount(): Response<Unit>
}

/** F17: payments with a transfer screenshot, and the bank account behind each member's VietQR. */
internal class PaymentsRepository @Inject constructor(
    private val retrofit: Retrofit,
    private val apiCall: ApiCall,
    private val roomPhotos: ChatRepository,
) {
    private val api = retrofit.create(PaymentsApi::class.java)

    suspend fun list(roomId: String, box: PaymentBox, cursor: String? = null, status: PaymentStatus? = null) =
        required { api.list(roomId, box.query, status?.wire, cursor, PAGE_SIZE) }

    suspend fun create(roomId: String, payment: NewPayment) = required { api.create(roomId, payment) }

    suspend fun get(id: String) = required { api.get(id) }

    suspend fun confirm(id: String) = required { api.confirm(id) }

    suspend fun reject(id: String, reason: RejectReason, note: String?) =
        required { api.reject(id, RejectPayment(reason, note?.trim()?.ifEmpty { null })) }

    suspend fun cancel(id: String) = required { api.cancel(id) }

    suspend fun payee(roomId: String, memberId: String) = required { api.payee(roomId, memberId) }

    suspend fun banks() = required { api.banks() }

    suspend fun myBankAccount() = required { api.myBankAccount() }

    suspend fun saveBankAccount(input: BankAccountInput) = required { api.saveBankAccount(input) }

    suspend fun removeBankAccount() = apiCall { api.removeBankAccount() }

    suspend fun uploadProof(roomId: String, bytes: ByteArray) = roomPhotos.upload(roomId, bytes) {}

    suspend fun proofUrl(fileId: String) = roomPhotos.photoUrl(fileId)

    /** The VietQR PNG; load it with the authenticated image loader. */
    fun vietQrUrl(roomId: String, memberId: String, amount: Long?): String =
        retrofit.baseUrl().newBuilder()
            .addPathSegment("rooms").addPathSegment(roomId)
            .addPathSegment("members").addPathSegment(memberId).addPathSegment("vietqr")
            .apply { if (amount != null && amount > 0) addQueryParameter("amount", amount.toString()) }
            .build().toString()

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty payment API response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }

    private val PaymentStatus.wire: String
        get() = when (this) {
            PaymentStatus.Pending -> "PENDING"
            PaymentStatus.Confirmed -> "CONFIRMED"
            PaymentStatus.Rejected -> "REJECTED"
            PaymentStatus.Cancelled -> "CANCELLED"
        }

    private companion object {
        const val PAGE_SIZE = 20
    }
}
