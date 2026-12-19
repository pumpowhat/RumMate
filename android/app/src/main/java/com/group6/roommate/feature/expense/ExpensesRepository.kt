package com.group6.roommate.feature.expense

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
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

/** Largest expense the server accepts (`MAX_EXPENSE_AMOUNT`). */
internal const val MAX_EXPENSE_AMOUNT = 1_000_000_000_000L

@Serializable
internal enum class SplitMode {
    @SerialName("EQUAL") Equal,
    @SerialName("PERCENT") Percent,
    @SerialName("FIXED") Fixed,
    @SerialName("DAYS") Days,
}

@Serializable
internal enum class ExpenseCategory {
    @SerialName("FOOD") Food,
    @SerialName("UTILITIES") Utilities,
    @SerialName("RENT") Rent,
    @SerialName("HOUSEHOLD") Household,
    @SerialName("REPAIR") Repair,
    @SerialName("OTHER") Other,
}

@Serializable
internal data class ExpenseMember(val memberId: String, val displayName: String, val avatarUrl: String? = null)

@Serializable
internal data class ExpenseSummary(
    val id: String,
    val title: String,
    val amount: Long,
    val category: ExpenseCategory,
    /** Local purchase date, `YYYY-MM-DD`. */
    val spentOn: String,
    val splitMode: SplitMode,
    val payer: ExpenseMember,
    /** The signed-in member's share, 0 when they are not in the split. */
    val myShare: Long,
)

@Serializable
internal data class ExpensePage(val items: List<ExpenseSummary>, val nextCursor: String? = null)

@Serializable
internal data class ExpenseSplit(
    val memberId: String,
    val displayName: String,
    val share: Long,
    /** Percent for PERCENT, days present for DAYS, null otherwise. */
    val weight: Double? = null,
    val avatarUrl: String? = null,
)

@Serializable
internal data class ExpenseDetail(
    val id: String,
    val title: String,
    val amount: Long,
    val category: ExpenseCategory,
    val spentOn: String,
    val splitMode: SplitMode,
    val payer: ExpenseMember,
    val myShare: Long,
    val createdByMemberId: String,
    val stayFrom: String? = null,
    val stayTo: String? = null,
    val note: String? = null,
    val splits: List<ExpenseSplit>,
    val source: String = "MANUAL",
)

/** One member of the split; [weight] is the percent (PERCENT) or the VND amount (FIXED). */
@Serializable
internal data class SplitMemberInput(val memberId: String, val weight: Double? = null)

@Serializable
internal data class PreviewInput(
    val amount: Long,
    val splitMode: SplitMode,
    val members: List<SplitMemberInput>,
    val stayFrom: String? = null,
    val stayTo: String? = null,
)

@Serializable
internal data class PreviewShare(val memberId: String, val share: Long, val weight: Double? = null)

@Serializable
internal data class SplitPreview(val amount: Long, val splitMode: SplitMode, val shares: List<PreviewShare>)

/**
 * The body of both create and edit. Edit sends every field, so the split (amount, mode,
 * members, stay range) always goes together; [note] is sent as null to clear it.
 */
@Serializable
internal data class ExpenseInput(
    val title: String,
    val amount: Long,
    val category: ExpenseCategory,
    val spentOn: String,
    val payerMemberId: String,
    val splitMode: SplitMode,
    val members: List<SplitMemberInput>,
    val note: String?,
    val stayFrom: String? = null,
    val stayTo: String? = null,
    val receiptFileId: String? = null,
)

/** An active member of the room, as `GET /rooms/:roomId/members` returns it. */
@Serializable
internal data class ExpenseRoomMember(
    val id: String,
    val userId: String,
    val displayName: String,
    val role: String,
)

/** The room's active members and which of them is the signed-in user. */
internal data class ExpenseRoster(val members: List<ExpenseRoomMember>, val myMemberId: String?) {
    val me: ExpenseRoomMember? get() = members.firstOrNull { it.id == myMemberId }
}

@Serializable
private data class Me(val id: String)

private interface ExpensesApi {
    @GET("me")
    suspend fun me(): Response<Me>

    @GET("rooms/{roomId}/members")
    suspend fun members(@Path("roomId") roomId: String): Response<List<ExpenseRoomMember>>

    @GET("rooms/{roomId}/expenses")
    suspend fun list(
        @Path("roomId") roomId: String,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): Response<ExpensePage>

    @GET("rooms/{roomId}/expenses/{expenseId}")
    suspend fun get(@Path("roomId") roomId: String, @Path("expenseId") expenseId: String): Response<ExpenseDetail>

    @POST("rooms/{roomId}/expenses")
    suspend fun create(@Path("roomId") roomId: String, @Body input: ExpenseInput): Response<ExpenseDetail>

    @PATCH("rooms/{roomId}/expenses/{expenseId}")
    suspend fun update(
        @Path("roomId") roomId: String,
        @Path("expenseId") expenseId: String,
        @Body input: ExpenseInput,
    ): Response<ExpenseDetail>

    @DELETE("rooms/{roomId}/expenses/{expenseId}")
    suspend fun delete(@Path("roomId") roomId: String, @Path("expenseId") expenseId: String): Response<Unit>

    @POST("rooms/{roomId}/expenses/preview-split")
    suspend fun preview(@Path("roomId") roomId: String, @Body input: PreviewInput): Response<SplitPreview>
}

/** F12 expenses: list, detail, create, edit, delete and the server-side split preview. */
internal class ExpensesRepository @Inject constructor(retrofit: Retrofit, private val apiCall: ApiCall) {
    private val api = retrofit.create(ExpensesApi::class.java)

    /** The room's members and the signed-in user's member ID, loaded together. */
    suspend fun roster(roomId: String): ApiResult<ExpenseRoster> = coroutineScope {
        val me = async { required { api.me() } }
        val members = async { required { api.members(roomId) } }
        val meResult = me.await()
        when (val membersResult = members.await()) {
            is ApiResult.Success -> when (meResult) {
                is ApiResult.Success -> ApiResult.Success(
                    ExpenseRoster(membersResult.value, membersResult.value.firstOrNull { it.userId == meResult.value.id }?.id),
                )
                is ApiResult.HttpError -> meResult
                is ApiResult.NetworkError -> meResult
            }
            is ApiResult.HttpError -> membersResult
            is ApiResult.NetworkError -> membersResult
        }
    }

    suspend fun list(roomId: String, cursor: String? = null): ApiResult<ExpensePage> =
        required { api.list(roomId, cursor, PAGE_SIZE) }

    suspend fun get(roomId: String, expenseId: String): ApiResult<ExpenseDetail> =
        required { api.get(roomId, expenseId) }

    suspend fun create(roomId: String, input: ExpenseInput): ApiResult<ExpenseDetail> =
        required { api.create(roomId, input) }

    suspend fun update(roomId: String, expenseId: String, input: ExpenseInput): ApiResult<ExpenseDetail> =
        required { api.update(roomId, expenseId, input) }

    suspend fun delete(roomId: String, expenseId: String): ApiResult<Unit?> =
        apiCall { api.delete(roomId, expenseId) }

    suspend fun preview(roomId: String, input: PreviewInput): ApiResult<SplitPreview> =
        required { api.preview(roomId, input) }

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty expense API response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }

    private companion object {
        const val PAGE_SIZE = 20
    }
}
