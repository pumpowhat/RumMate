package com.group6.roommate.feature.stay

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.di.createApiRetrofit
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.time.YearMonth
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StayRepositoryTest {
    @get:Rule val server = MockWebServer()
    @get:Rule val folder = TemporaryFolder()

    private val storageScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val json = Json { ignoreUnknownKeys = true }
    private val tokens by lazy {
        TokenStore(PreferenceDataStoreFactory.create(scope = storageScope) {
            folder.root.resolve("test-stay-session.preferences_pb")
        })
    }
    private val stays by lazy { StayRepository(createApiRetrofit(server.url("/api/v1/"), tokens, json), ApiCall(json)) }

    private val binh = StayMember("m2", "u2", "Bình")

    @After
    fun stopStorage() = storageScope.cancel()

    @Test
    fun loadsUserCalendarAndRequests() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse("""{"id":"u2","email":"binh@example.com","displayName":"Bình"}""")
        jsonResponse(
            """{"month":"2026-11","from":"2026-11-01","to":"2026-11-30","members":[{"member":{"id":"m2","userId":"u2",
            |"displayName":"Bình","avatarUrl":null},"stayStart":"2026-09-01","presentDays":20,"absences":[{"id":"a1",
            |"startDate":"2026-11-11","endDate":"2026-11-20","reason":"HOMETOWN","status":"APPROVED"}]}]}""".trimMargin(),
        )
        jsonResponse(
            """{"items":[{"id":"a1","member":{"id":"m2","userId":"u2","displayName":"Bình","avatarUrl":null},
            |"startDate":"2026-11-11","endDate":"2026-11-20","reason":"HOMETOWN","note":"Về quê","status":"APPROVED",
            |"requestedAt":"2026-11-01T00:00:00.000Z","reviewedByMemberId":"m1","resolvedAt":null,"rejectReason":null}],
            |"nextCursor":null}""".trimMargin(),
        )

        assertEquals(ApiResult.Success("u2"), stays.myUserId())
        val absence = CalendarAbsence("a1", "2026-11-11", "2026-11-20", AbsenceReason.Hometown, AbsenceStatus.Approved)
        assertEquals(
            ApiResult.Success(StayCalendar("2026-11", "2026-11-01", "2026-11-30", listOf(MemberStay(binh, "2026-09-01", 20, listOf(absence))))),
            stays.calendar("r1", YearMonth.of(2026, 11)),
        )
        assertEquals(
            ApiResult.Success(listOf(Absence("a1", binh, "2026-11-11", "2026-11-20", AbsenceReason.Hometown, "Về quê", AbsenceStatus.Approved))),
            stays.absences("r1"),
        )
        nextRequest("GET", "/api/v1/me")
        nextRequest("GET", "/api/v1/rooms/r1/stays?month=2026-11")
        nextRequest("GET", "/api/v1/rooms/r1/absences?limit=50")
    }

    @Test
    fun sendsRequestsReviewsAndMoveIn() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        val pending = """{"id":"a2","member":{"id":"m2","userId":"u2","displayName":"Bình"},"startDate":"2026-12-24",
            |"endDate":"2026-12-26","reason":"OTHER","note":"Đám cưới","status":"PENDING"}""".trimMargin()
        jsonResponse(pending, 201)
        server.enqueue(MockResponse().setResponseCode(409).setBody(
            """{"statusCode":409,"error":"Conflict","message":"These dates overlap another pending or approved absence"}""",
        ))
        jsonResponse(pending.replace("PENDING", "REJECTED"))
        jsonResponse("""{"memberId":"m2","moveInOn":null,"stayStart":"2026-12-06"}""")

        val input = AbsenceInput("2026-12-24", "2026-12-26", AbsenceReason.Other, "Đám cưới")
        assertEquals(AbsenceStatus.Pending, (stays.request("r1", input) as ApiResult.Success).value.status)
        assertEquals(409, (stays.approve("r1", "a2") as ApiResult.HttpError).statusCode)
        assertEquals(AbsenceStatus.Rejected, (stays.reject("r1", "a2", "  Tuần đó trực  ") as ApiResult.Success).value.status)
        assertEquals(ApiResult.Success(MoveInResult("m2", null, "2026-12-06")), stays.setMoveIn("r1", null))

        val sent = json.parseToJsonElement(nextRequest("POST", "/api/v1/rooms/r1/absences").body.readUtf8()).jsonObject
        assertEquals(JsonPrimitive("OTHER"), sent["reason"])
        assertEquals(JsonPrimitive("Đám cưới"), sent["note"])
        nextRequest("POST", "/api/v1/rooms/r1/absences/a2/approve")
        val reject = json.parseToJsonElement(nextRequest("POST", "/api/v1/rooms/r1/absences/a2/reject").body.readUtf8()).jsonObject
        assertEquals(JsonPrimitive("Tuần đó trực"), reject["rejectReason"])
        // A null move-in date is sent explicitly, so the server clears it.
        val moveIn = json.parseToJsonElement(nextRequest("PATCH", "/api/v1/rooms/r1/members/me/move-in").body.readUtf8()).jsonObject
        assertEquals(JsonNull, moveIn["moveInOn"])
    }

    @Test
    fun readsTheFieldOfAValidationError() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse(
            """{"statusCode":422,"error":"Unprocessable Entity","message":"startDate must be on or after your move-in date,
            | 2026-12-06","details":[{"field":"startDate","message":"startDate must be on or after your move-in date, 2026-12-06"}]}"""
                .trimMargin(),
            422,
        )
        jsonResponse("""{"statusCode":409,"error":"Conflict","message":"These dates overlap another pending or approved absence"}""", 409)

        val input = AbsenceInput("2026-12-01", "2026-12-02", AbsenceReason.Travel, null)
        val invalid = stays.request("r1", input) as ApiResult.HttpError
        assertEquals(422, invalid.statusCode)
        assertEquals("startDate", invalid.field)
        assertNull((stays.request("r1", input) as ApiResult.HttpError).field)
    }

    private fun jsonResponse(body: String, statusCode: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(statusCode).setHeader("Content-Type", "application/json").setBody(body))
    }

    private fun nextRequest(method: String, path: String): RecordedRequest {
        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals(method, request.method)
        assertEquals(path, request.path)
        assertEquals("Bearer test-access", request.getHeader("Authorization"))
        return request
    }
}
