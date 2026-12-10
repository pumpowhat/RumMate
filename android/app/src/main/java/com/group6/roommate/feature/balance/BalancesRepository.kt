package com.group6.roommate.feature.balance

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import javax.inject.Inject
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
internal data class BalanceMember(val memberId: String, val displayName: String, val avatarUrl: String? = null)

@Serializable
internal data class MemberBalance(
    val memberId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    /** Whole VND: positive when the room owes the member, negative when they owe. */
    val net: Long,
    /** False for a former member who still has a balance. */
    val active: Boolean = true,
)

@Serializable
internal data class Balances(val myMemberId: String, val myNet: Long, val items: List<MemberBalance>)

@Serializable
internal data class SuggestedTransfer(val from: BalanceMember, val to: BalanceMember, val amount: Long)

@Serializable
internal data class SettleUp(val transfers: List<SuggestedTransfer>)

@Serializable
internal enum class BalanceEntryKind {
    @SerialName("EXPENSE") Expense,
    @SerialName("PAYMENT") Payment,
}

@Serializable
internal data class BalanceEntry(
    val kind: BalanceEntryKind,
    val id: String,
    /** The expense title, or for a payment the other member's name. */
    val title: String,
    /** Local date, `YYYY-MM-DD`. */
    val date: String,
    /** How this entry moved the member's balance, whole VND. */
    val effect: Long,
    val amount: Long,
    val paidByMember: Boolean = false,
)

@Serializable
internal data class BalanceEntryPage(val items: List<BalanceEntry>, val nextCursor: String? = null)

private interface BalancesApi {
    @GET("rooms/{roomId}/balances")
    suspend fun balances(@Path("roomId") roomId: String): Response<Balances>

    @GET("rooms/{roomId}/balances/settle-up")
    suspend fun settleUp(@Path("roomId") roomId: String): Response<SettleUp>

    @GET("rooms/{roomId}/balances/{memberId}/details")
    suspend fun details(
        @Path("roomId") roomId: String,
        @Path("memberId") memberId: String,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): Response<BalanceEntryPage>
}

/** F16: balances, the server's settle-up suggestion and the entries behind a balance. */
internal class BalancesRepository @Inject constructor(retrofit: Retrofit, private val apiCall: ApiCall) {
    private val api = retrofit.create(BalancesApi::class.java)

    suspend fun balances(roomId: String): ApiResult<Balances> = required { api.balances(roomId) }

    suspend fun settleUp(roomId: String): ApiResult<SettleUp> = required { api.settleUp(roomId) }

    suspend fun details(roomId: String, memberId: String, cursor: String? = null): ApiResult<BalanceEntryPage> =
        required { api.details(roomId, memberId, cursor, PAGE_SIZE) }

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty balance API response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }

    private companion object {
        const val PAGE_SIZE = 20
    }
}
