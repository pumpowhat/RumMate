package com.group6.roommate.feature.chore

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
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

@Serializable
internal enum class SwapStatus {
    @SerialName("PENDING") Pending,
    @SerialName("APPROVED") Approved,
    @SerialName("REJECTED") Rejected,
    @SerialName("CANCELLED") Cancelled,
    @SerialName("EXPIRED") Expired,
}

@Serializable
internal data class SwapChore(val id: String, val title: String, val dueAt: String, val status: ChoreStatus)

/** The requester gives [offered] to the recipient and takes [requested] in return. */
@Serializable
internal data class ChoreSwap(
    val id: String,
    val status: SwapStatus,
    val message: String? = null,
    val requester: ChoreAssignee,
    val recipient: ChoreAssignee,
    val offered: SwapChore,
    val requested: SwapChore,
    val requestedAt: String,
    val expiresAt: String,
    val resolvedAt: String? = null,
    val canReview: Boolean = false,
    val canCancel: Boolean = false,
)

/** My own requests, sent and received; open ones come first. */
@Serializable
internal data class ChoreSwapPage(val items: List<ChoreSwap>, val myMemberId: String)

@Serializable
internal data class SwapOptions(val mine: List<Chore>, val others: List<Chore>)

@Serializable
internal data class ChoreSwapInput(val offeredChoreId: String, val requestedChoreId: String, val message: String?)

private interface ChoreSwapsApi {
    @GET("rooms/{roomId}/chore-swaps")
    suspend fun list(@Path("roomId") roomId: String): Response<ChoreSwapPage>

    @GET("rooms/{roomId}/chore-swaps/options")
    suspend fun options(@Path("roomId") roomId: String): Response<SwapOptions>

    @POST("rooms/{roomId}/chore-swaps")
    suspend fun create(@Path("roomId") roomId: String, @Body input: ChoreSwapInput): Response<ChoreSwap>

    @POST("rooms/{roomId}/chore-swaps/{id}/{action}")
    suspend fun act(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Path("action") action: String,
    ): Response<ChoreSwap>
}

internal class ChoreSwapsRepository @Inject constructor(retrofit: Retrofit, private val apiCall: ApiCall) {
    private val api = retrofit.create(ChoreSwapsApi::class.java)

    suspend fun list(roomId: String) = required { api.list(roomId) }

    suspend fun options(roomId: String) = required { api.options(roomId) }

    suspend fun create(roomId: String, input: ChoreSwapInput) = required { api.create(roomId, input) }

    suspend fun approve(roomId: String, id: String) = required { api.act(roomId, id, "approve") }

    suspend fun reject(roomId: String, id: String) = required { api.act(roomId, id, "reject") }

    suspend fun cancel(roomId: String, id: String) = required { api.act(roomId, id, "cancel") }

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty chore swap response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
