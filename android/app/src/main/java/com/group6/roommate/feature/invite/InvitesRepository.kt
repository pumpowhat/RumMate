package com.group6.roommate.feature.invite

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import javax.inject.Inject
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
internal data class RoomInvite(val code: String, val expiresAt: String, val maxUses: Int?, val link: String)

@Serializable
internal data class PendingApplicant(val displayName: String, val email: String)

@Serializable
internal data class PendingJoinRequest(
    val id: String,
    val applicant: PendingApplicant,
    val source: String,
    val requestedAt: String,
)

@Serializable
internal data class JoinQueue(val items: List<PendingJoinRequest>, val nextCursor: String?)

@Serializable
internal data class JoinReceipt(val id: String)

@Serializable
internal data class JoinInput(val source: String)

@Serializable
internal data class RejectInput(val reason: String)

internal interface InvitesApi {
    @GET("rooms/{roomId}/invites/current")
    suspend fun current(@Path("roomId") roomId: String): Response<RoomInvite>

    @POST("rooms/{roomId}/invites")
    suspend fun refresh(@Path("roomId") roomId: String): Response<RoomInvite>

    @POST("invites/{code}/join")
    suspend fun join(@Path("code") code: String, @Body input: JoinInput): Response<JoinReceipt>

    @GET("rooms/{roomId}/join-requests?status=PENDING")
    suspend fun pending(@Path("roomId") roomId: String, @Query("cursor") cursor: String?): Response<JoinQueue>

    @POST("rooms/{roomId}/join-requests/{id}/approve")
    suspend fun approve(@Path("roomId") roomId: String, @Path("id") id: String): Response<JoinReceipt>

    @POST("rooms/{roomId}/join-requests/{id}/reject")
    suspend fun reject(@Path("roomId") roomId: String, @Path("id") id: String, @Body input: RejectInput): Response<JoinReceipt>
}

internal class InvitesRepository @Inject constructor(
    private val retrofit: Retrofit,
    private val apiCall: ApiCall,
) {
    private val api = retrofit.create(InvitesApi::class.java)

    suspend fun current(roomId: String) = required { api.current(roomId) }
    suspend fun refresh(roomId: String) = required { api.refresh(roomId) }
    suspend fun join(code: String, fromQr: Boolean = false) =
        required { api.join(code.trim().uppercase(), JoinInput(if (fromQr) "QR" else "CODE")) }
    suspend fun pending(roomId: String, cursor: String?) = required { api.pending(roomId, cursor) }
    suspend fun approve(roomId: String, id: String) = required { api.approve(roomId, id) }
    suspend fun reject(roomId: String, id: String, reason: String) =
        required { api.reject(roomId, id, RejectInput(reason.trim())) }

    fun qrUrl(code: String): String = retrofit.baseUrl().newBuilder()
        .addPathSegment("invites").addPathSegment(code).addPathSegment("qr").build().toString()

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val response = apiCall(call)) {
            is ApiResult.Success -> response.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty invite API response"))
            is ApiResult.HttpError -> response
            is ApiResult.NetworkError -> response
        }
}
