package com.group6.roommate.feature.stay

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/** Longest absence one request may cover (`MAX_ABSENCE_DAYS` on the server). */
internal const val MAX_ABSENCE_DAYS = 366

/** How far ahead a move-in date may be set (`MAX_MOVE_IN_DAYS_AHEAD` on the server). */
internal const val MAX_MOVE_IN_DAYS_AHEAD = 366L

/** The field of the first validation detail (`details: [{ field, message }]`), if the server sent one. */
internal val ApiResult.HttpError.field: String?
    get() = (((error?.details as? JsonArray)?.firstOrNull() as? JsonObject)?.get("field") as? JsonPrimitive)
        ?.takeIf { it.isString }?.content

@Serializable
internal enum class AbsenceReason {
    @SerialName("HOMETOWN") Hometown,
    @SerialName("BUSINESS_TRIP") BusinessTrip,
    @SerialName("TRAVEL") Travel,
    @SerialName("OTHER") Other,
}

@Serializable
internal enum class AbsenceStatus {
    @SerialName("PENDING") Pending,
    @SerialName("APPROVED") Approved,
    @SerialName("REJECTED") Rejected,
    @SerialName("CANCELLED") Cancelled,
    @SerialName("EXPIRED") Expired,
}

@Serializable
internal data class StayMember(
    val id: String,
    val userId: String,
    val displayName: String,
    val avatarUrl: String? = null,
)

/** A pending or approved absence that overlaps the calendar month. */
@Serializable
internal data class CalendarAbsence(
    val id: String,
    val startDate: String,
    val endDate: String,
    val reason: AbsenceReason,
    val status: AbsenceStatus,
)

@Serializable
internal data class MemberStay(
    val member: StayMember,
    /** Move-in date, or the local join date when it is not set (`YYYY-MM-DD`). */
    val stayStart: String,
    val presentDays: Int,
    val absences: List<CalendarAbsence>,
)

@Serializable
internal data class StayCalendar(
    val month: String,
    val from: String,
    val to: String,
    val members: List<MemberStay>,
)

@Serializable
internal data class Absence(
    val id: String,
    val member: StayMember,
    val startDate: String,
    val endDate: String,
    val reason: AbsenceReason,
    val note: String? = null,
    val status: AbsenceStatus,
    val rejectReason: String? = null,
    /** Only on a new request: your unfinished chores due while you are away. */
    val choreConflicts: List<AbsenceChore> = emptyList(),
)

@Serializable
internal data class AbsenceChore(val id: String, val title: String, val dueAt: String)

@Serializable
internal data class AbsencePage(val items: List<Absence>, val nextCursor: String? = null)

@Serializable
internal data class AbsenceInput(
    val startDate: String,
    val endDate: String,
    val reason: AbsenceReason,
    val note: String?,
)

@Serializable
private data class RejectInput(val rejectReason: String)

/** `moveInOn = null` clears the date, so the server falls back to the join date. */
@Serializable
private data class MoveInInput(val moveInOn: String?)

@Serializable
internal data class MoveInResult(val memberId: String, val moveInOn: String?, val stayStart: String)

@Serializable
private data class Me(val id: String)

private interface StayApi {
    @GET("me")
    suspend fun me(): Response<Me>

    @GET("rooms/{roomId}/stays")
    suspend fun calendar(@Path("roomId") roomId: String, @Query("month") month: String): Response<StayCalendar>

    @GET("rooms/{roomId}/absences")
    suspend fun absences(@Path("roomId") roomId: String, @Query("limit") limit: Int): Response<AbsencePage>

    @POST("rooms/{roomId}/absences")
    suspend fun create(@Path("roomId") roomId: String, @Body input: AbsenceInput): Response<Absence>

    @POST("rooms/{roomId}/absences/{absenceId}/approve")
    suspend fun approve(@Path("roomId") roomId: String, @Path("absenceId") absenceId: String): Response<Absence>

    @POST("rooms/{roomId}/absences/{absenceId}/reject")
    suspend fun reject(
        @Path("roomId") roomId: String,
        @Path("absenceId") absenceId: String,
        @Body input: RejectInput,
    ): Response<Absence>

    @POST("rooms/{roomId}/absences/{absenceId}/cancel")
    suspend fun cancel(@Path("roomId") roomId: String, @Path("absenceId") absenceId: String): Response<Absence>

    @PATCH("rooms/{roomId}/members/me/move-in")
    suspend fun moveIn(@Path("roomId") roomId: String, @Body input: MoveInInput): Response<MoveInResult>
}

/** F5 stay calendar, absence requests and the move-in date. */
internal class StayRepository @Inject constructor(retrofit: Retrofit, private val apiCall: ApiCall) {
    private val api = retrofit.create(StayApi::class.java)

    /** The signed-in user's ID, to tell which members and requests are yours. */
    suspend fun myUserId(): ApiResult<String> = when (val result = required { api.me() }) {
        is ApiResult.Success -> ApiResult.Success(result.value.id)
        is ApiResult.HttpError -> result
        is ApiResult.NetworkError -> result
    }

    suspend fun calendar(roomId: String, month: YearMonth): ApiResult<StayCalendar> =
        required { api.calendar(roomId, month.toString()) }

    /** The newest absence requests of the room, every status. */
    suspend fun absences(roomId: String): ApiResult<List<Absence>> =
        when (val result = required { api.absences(roomId, REQUEST_LIMIT) }) {
            is ApiResult.Success -> ApiResult.Success(result.value.items)
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }

    suspend fun request(roomId: String, input: AbsenceInput): ApiResult<Absence> =
        required { api.create(roomId, input) }

    suspend fun approve(roomId: String, absenceId: String): ApiResult<Absence> =
        required { api.approve(roomId, absenceId) }

    suspend fun reject(roomId: String, absenceId: String, reason: String): ApiResult<Absence> =
        required { api.reject(roomId, absenceId, RejectInput(reason.trim())) }

    suspend fun cancel(roomId: String, absenceId: String): ApiResult<Absence> =
        required { api.cancel(roomId, absenceId) }

    suspend fun setMoveIn(roomId: String, date: String?): ApiResult<MoveInResult> =
        required { api.moveIn(roomId, MoveInInput(date)) }

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty stay API response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }

    private companion object {
        /** The review list shows one page; the server allows at most 100. */
        const val REQUEST_LIMIT = 50
    }
}
