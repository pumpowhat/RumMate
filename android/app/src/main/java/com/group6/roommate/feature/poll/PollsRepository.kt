package com.group6.roommate.feature.poll

import com.group6.roommate.core.network.ApiCall
import javax.inject.Inject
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
internal data class PollSummary(
    val id: String,
    val question: String,
    val deadline: String,
    val status: String,
)

@Serializable
internal data class PollPage(val items: List<PollSummary>, val nextCursor: String? = null)

@Serializable
internal data class PollOption(val id: String, val label: String, val votes: Int)

@Serializable
internal data class PollDetail(
    val id: String,
    val question: String,
    val multiple: Boolean,
    val deadline: String,
    val status: String,
    val options: List<PollOption>,
    val myOptionIds: List<String>,
    val voterCount: Int,
    val memberCount: Int,
    val canClose: Boolean,
)

@Serializable
internal data class NewPoll(
    val question: String,
    val options: List<String>,
    val multiple: Boolean,
    val deadline: String,
    val postToChat: Boolean,
)

@Serializable
internal data class PollBallot(val optionIds: List<String>)

internal interface PollsApi {
    @GET("rooms/{roomId}/polls")
    suspend fun list(@Path("roomId") room: String, @Query("cursor") cursor: String?): Response<PollPage>

    @POST("rooms/{roomId}/polls")
    suspend fun create(@Path("roomId") room: String, @Body poll: NewPoll): Response<PollDetail>

    @GET("rooms/{roomId}/polls/{id}")
    suspend fun detail(@Path("roomId") room: String, @Path("id") poll: String): Response<PollDetail>

    @PUT("rooms/{roomId}/polls/{id}/votes")
    suspend fun vote(@Path("roomId") room: String, @Path("id") poll: String, @Body ballot: PollBallot): Response<PollDetail>

    @DELETE("rooms/{roomId}/polls/{id}/votes")
    suspend fun withdraw(@Path("roomId") room: String, @Path("id") poll: String): Response<PollDetail>

    @POST("rooms/{roomId}/polls/{id}/close")
    suspend fun close(@Path("roomId") room: String, @Path("id") poll: String): Response<PollDetail>
}

internal class PollsRepository @Inject constructor(retrofit: Retrofit, private val call: ApiCall) {
    private val api = retrofit.create(PollsApi::class.java)

    suspend fun list(room: String, cursor: String? = null) = call { api.list(room, cursor) }
    suspend fun create(room: String, draft: NewPoll) = call { api.create(room, draft) }
    suspend fun detail(room: String, poll: String) = call { api.detail(room, poll) }
    suspend fun vote(room: String, poll: String, options: Set<String>) = call { api.vote(room, poll, PollBallot(options.toList())) }
    suspend fun withdraw(room: String, poll: String) = call { api.withdraw(room, poll) }
    suspend fun close(room: String, poll: String) = call { api.close(room, poll) }
}
