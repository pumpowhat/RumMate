package com.group6.roommate.feature.receipt

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.ExpenseCategory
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
import retrofit2.http.POST
import retrofit2.http.Path

internal const val LOW_CONFIDENCE_THRESHOLD = 0.6

internal fun isLowConfidence(confidence: Double): Boolean = confidence < LOW_CONFIDENCE_THRESHOLD

@Serializable
internal enum class ReceiptStatus {
    @SerialName("DRAFT") Draft,
    @SerialName("CONFIRMED") Confirmed,
    @SerialName("CANCELLED") Cancelled,
}

@Serializable
internal data class ReceiptConfidence(
    val total: Double = 0.0,
    val date: Double = 0.0,
    val store: Double = 0.0,
    val category: Double = 0.0,
)

@Serializable
internal data class ReceiptDuplicate(
    val expenseId: String,
    val amount: Long,
    val date: String,
)

@Serializable
internal data class ReceiptDraft(
    val id: String,
    val roomId: String,
    val messageId: String,
    val fileId: String,
    val status: ReceiptStatus,
    val total: Long,
    val date: String? = null,
    val time: String? = null,
    val store: String? = null,
    val category: ExpenseCategory,
    val confidence: ReceiptConfidence,
    val defaultSplitMode: SplitMode,
    val senderMemberId: String,
    val canEdit: Boolean,
    val duplicateOf: ReceiptDuplicate? = null,
    val expenseId: String? = null,
    val resolvedAt: String? = null,
)

@Serializable
internal data class ScanReceiptInput(val fileId: String)

@Serializable
internal data class ConfirmReceiptInput(
    val amount: Long,
    val date: String,
    val category: ExpenseCategory,
    val store: String? = null,
    val title: String? = null,
    val splitMode: SplitMode,
    val splits: List<SplitMemberInput>? = null,
    val stayFrom: String? = null,
    val stayTo: String? = null,
    val note: String? = null,
)

@Serializable
internal data class ConfirmReceiptResponse(
    val receiptId: String,
    val status: ReceiptStatus,
    val expense: ExpenseDetail,
)

@Serializable
internal data class CancelReceiptResponse(
    val id: String,
    val status: ReceiptStatus,
    val resolvedAt: String,
)

private interface ReceiptsApi {
    @POST("rooms/{roomId}/receipts")
    suspend fun scan(@Path("roomId") roomId: String, @Body body: ScanReceiptInput): Response<ReceiptDraft>

    @GET("receipts/{id}")
    suspend fun get(@Path("id") id: String): Response<ReceiptDraft>

    @POST("receipts/{id}/confirm")
    suspend fun confirm(@Path("id") id: String, @Body body: ConfirmReceiptInput): Response<ConfirmReceiptResponse>

    @POST("receipts/{id}/cancel")
    suspend fun cancel(@Path("id") id: String): Response<CancelReceiptResponse>
}

/** F13 receipt OCR scan, draft review, confirmation and cancellation. */
internal class ReceiptsRepository @Inject constructor(
    retrofit: Retrofit,
    private val call: ApiCall,
) {
    private val api = retrofit.create(ReceiptsApi::class.java)

    suspend fun scan(roomId: String, fileId: String): ApiResult<ReceiptDraft> =
        required { api.scan(roomId, ScanReceiptInput(fileId)) }

    suspend fun get(id: String): ApiResult<ReceiptDraft> =
        required { api.get(id) }

    suspend fun confirm(id: String, input: ConfirmReceiptInput): ApiResult<ConfirmReceiptResponse> =
        required { api.confirm(id, input) }

    suspend fun cancel(id: String): ApiResult<CancelReceiptResponse> =
        required { api.cancel(id) }

    private suspend fun <T : Any> required(block: suspend () -> Response<T>): ApiResult<T> =
        when (val result = call(block)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty receipt API response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
