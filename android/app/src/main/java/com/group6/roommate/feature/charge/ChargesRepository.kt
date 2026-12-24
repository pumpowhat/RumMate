package com.group6.roommate.feature.charge

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.ExpenseCategory
import com.group6.roommate.feature.expense.ExpenseMember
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

@Serializable
internal enum class ChargeCycle {
    @SerialName("MONTHLY") Monthly,
    @SerialName("WEEKLY") Weekly,
}

@Serializable
internal enum class ChargeStatus {
    @SerialName("ACTIVE") Active,
    @SerialName("PAUSED") Paused,
    @SerialName("ENDED") Ended,
}

@Serializable
internal enum class PeriodStatus {
    /** Created ahead of time, without an expense yet. */
    @SerialName("UPCOMING") Upcoming,
    @SerialName("COLLECTING") Collecting,
    @SerialName("COLLECTED") Collected,
    @SerialName("DELETED") Deleted,
}

@Serializable
internal data class RecurringCharge(
    val id: String,
    val name: String,
    val amount: Long,
    val category: ExpenseCategory,
    val cycle: ChargeCycle,
    /** Day of the month, or 1 (Monday) to 7 (Sunday). */
    val dueDay: Int,
    val remindDaysBefore: Int,
    val splitMode: SplitMode,
    /** Shared by everyone in the room when the period is due; [members] is empty then. */
    val allMembers: Boolean,
    val members: List<ChargeMember> = emptyList(),
    val payer: ExpenseMember,
    val startsOn: String,
    val endsOn: String? = null,
    val status: ChargeStatus,
    val nextDueOn: String? = null,
)

/** [weight] is the percent (PERCENT) or the VND amount (FIXED), null otherwise. */
@Serializable
internal data class ChargeMember(val memberId: String, val displayName: String, val weight: Double? = null)

@Serializable
internal data class ChargeList(val items: List<RecurringCharge>, val canManage: Boolean)

@Serializable
internal data class ChargePeriod(
    val id: String,
    val title: String,
    val dueOn: String,
    val amount: Long,
    val status: PeriodStatus,
    /** Members who have not paid their share back to the payer. */
    val outstandingCount: Int,
    val expenseId: String? = null,
)

/** The body of both create and edit: every field is sent, so a null [endsOn] clears the end date. */
@Serializable
internal data class ChargeInput(
    val name: String,
    val amount: Long,
    val category: ExpenseCategory,
    val cycle: ChargeCycle,
    val dueDay: Int,
    val remindDaysBefore: Int,
    val payerMemberId: String,
    val splitMode: SplitMode,
    val allMembers: Boolean,
    val members: List<SplitMemberInput>,
    val startsOn: String,
    val endsOn: String?,
)

private interface ChargesApi {
    @GET("rooms/{roomId}/recurring-charges")
    suspend fun list(@Path("roomId") roomId: String): Response<ChargeList>

    @GET("rooms/{roomId}/recurring-charges/periods")
    suspend fun periods(@Path("roomId") roomId: String): Response<List<ChargePeriod>>

    @POST("rooms/{roomId}/recurring-charges")
    suspend fun create(@Path("roomId") roomId: String, @Body input: ChargeInput): Response<RecurringCharge>

    @PATCH("rooms/{roomId}/recurring-charges/{chargeId}")
    suspend fun update(
        @Path("roomId") roomId: String,
        @Path("chargeId") chargeId: String,
        @Body input: ChargeInput,
    ): Response<RecurringCharge>

    /** [action] is `pause`, `resume` or `end`. */
    @POST("rooms/{roomId}/recurring-charges/{chargeId}/{action}")
    suspend fun act(
        @Path("roomId") roomId: String,
        @Path("chargeId") chargeId: String,
        @Path("action") action: String,
    ): Response<RecurringCharge>
}

/** F14 recurring charges. The server creates the periods and posts their expenses. */
internal class ChargesRepository @Inject constructor(retrofit: Retrofit, private val apiCall: ApiCall) {
    private val api = retrofit.create(ChargesApi::class.java)

    suspend fun list(roomId: String): ApiResult<ChargeList> = required { api.list(roomId) }

    suspend fun periods(roomId: String): ApiResult<List<ChargePeriod>> = required { api.periods(roomId) }

    suspend fun create(roomId: String, input: ChargeInput): ApiResult<RecurringCharge> =
        required { api.create(roomId, input) }

    suspend fun update(roomId: String, chargeId: String, input: ChargeInput): ApiResult<RecurringCharge> =
        required { api.update(roomId, chargeId, input) }

    suspend fun setActive(roomId: String, chargeId: String, active: Boolean): ApiResult<RecurringCharge> =
        required { api.act(roomId, chargeId, if (active) "resume" else "pause") }

    suspend fun end(roomId: String, chargeId: String): ApiResult<RecurringCharge> =
        required { api.act(roomId, chargeId, "end") }

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty recurring charge response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
