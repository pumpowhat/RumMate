package com.group6.roommate.feature.invite

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class InvitesRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val repository by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType())).build()
        InvitesRepository(retrofit, ApiCall(json))
    }

    @Test
    fun loadsInviteAndPagedReviewQueueAndSendsDecisions() = runBlocking<Unit> {
        val code = "RUM-ABCD-EFGH-JKMN"
        val invite = """{"code":"$code","expiresAt":"2026-12-09T00:00:00Z","maxUses":null,"link":"roommate://join?code=$code"}"""
        response(invite)
        response(invite, 201)
        response("""{"items":[{"id":"j1","applicant":{"displayName":"Lan","email":"lan@example.test"},"source":"QR","requestedAt":"2026-12-08T00:00:00Z"}],"nextCursor":"page-2"}""")
        response("""{"id":"j1","status":"APPROVED"}""")
        response("""{"id":"j2","status":"REJECTED"}""")

        val current = (repository.current("r1") as ApiResult.Success).value
        assertEquals(code, current.code)
        assertEquals(current, (repository.refresh("r1") as ApiResult.Success).value)
        assertEquals(server.url("/api/v1/invites/$code/qr").toString(), repository.qrUrl(code))
        val queue = (repository.pending("r1", "page-1") as ApiResult.Success).value
        assertEquals("lan@example.test", queue.items.single().applicant.email)
        assertEquals("page-2", queue.nextCursor)
        assertEquals(ApiResult.Success(JoinReceipt("j1")), repository.approve("r1", "j1"))
        assertEquals(ApiResult.Success(JoinReceipt("j2")), repository.reject("r1", "j2", "  No space  "))

        next("GET", "/api/v1/rooms/r1/invites/current")
        next("POST", "/api/v1/rooms/r1/invites")
        next("GET", "/api/v1/rooms/r1/join-requests?status=PENDING&cursor=page-1")
        next("POST", "/api/v1/rooms/r1/join-requests/j1/approve")
        assertEquals(RejectInput("No space"), json.decodeFromString<RejectInput>(
            next("POST", "/api/v1/rooms/r1/join-requests/j2/reject").body.readUtf8(),
        ))
    }

    @Test
    fun normalizesManualCodeAndDistinguishesJoinErrors() = runBlocking<Unit> {
        val code = "RUM-ABCD-EFGH-JKMN"
        val cases = listOf(
            Triple(404, "Invite code not found", R.string.invite_not_found),
            Triple(410, "Invite code is no longer valid", R.string.invite_expired_badge),
            Triple(409, "Room is full", R.string.invite_room_full),
            Triple(409, "Already a member of this room", R.string.invite_already_member),
        )
        for ((status, message, expected) in cases) {
            response("""{"statusCode":$status,"error":"HTTP error","message":"$message"}""", status)
            val error = repository.join("  rum-abcd-efgh-jkmn  ") as ApiResult.HttpError
            assertEquals(expected, inviteError(error, joining = true))
            val request = next("POST", "/api/v1/invites/$code/join")
            assertEquals(JoinInput("CODE"), json.decodeFromString<JoinInput>(request.body.readUtf8()))
        }
    }

    @Test
    fun marksCodesFromTheInviteQr() = runBlocking<Unit> {
        response("""{"id":"j3","status":"PENDING"}""", 201)

        assertEquals(ApiResult.Success(JoinReceipt("j3")), repository.join("RUM-ABCD-EFGH-JKMN", fromQr = true))

        val request = next("POST", "/api/v1/invites/RUM-ABCD-EFGH-JKMN/join")
        assertEquals(JoinInput("QR"), json.decodeFromString<JoinInput>(request.body.readUtf8()))
    }

    private fun response(body: String, status: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body))
    }

    private fun next(method: String, path: String): RecordedRequest {
        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals(method, request.method)
        assertEquals(path, request.path)
        return request
    }
}
