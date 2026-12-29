package com.group6.roommate.feature.admin

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatMessage
import com.group6.roommate.feature.chat.ChatRoomState
import com.group6.roommate.feature.chat.ChatState
import com.group6.roommate.feature.chat.PinnedChatMessage
import com.group6.roommate.feature.chat.applyEvent
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class AdminTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val repository by lazy {
        AdminRepository(
            Retrofit.Builder().baseUrl(server.url("/api/v1/"))
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build(),
            ApiCall(json),
        )
    }

    private val userJson =
        """{"id":"u1","email":"an@example.com","displayName":"An","avatarUrl":null,"systemRole":"USER","status":"LOCKED","createdAt":"2026-12-01T00:00:00.000Z","roomCount":2}"""
    private val reportJson =
        """{"id":"p1","targetType":"MESSAGE","targetId":"m1","reason":"SPAM","detail":null,"status":"OPEN","action":null,"resolutionNote":null,"createdAt":"2026-12-28T03:00:00.000Z","resolvedAt":null,"reporter":{"userId":"u2","displayName":"Bình"},"room":{"id":"r1","name":"Phòng 302"},"target":{"author":{"userId":"u1","displayName":"An","avatarUrl":null,"status":"ACTIVE"},"text":"Mua ngay","messageType":"TEXT","photoUrls":["/api/v1/files/f1/content"],"hidden":false}}"""

    private fun report(
        type: ReportTarget = ReportTarget.Message,
        status: ReportStatus = ReportStatus.Open,
        action: ReportAction? = null,
        author: AccountStatus? = AccountStatus.Active,
        hidden: Boolean = false,
    ) = json.decodeFromString<ContentReport>(reportJson).copy(
        targetType = type,
        status = status,
        action = action,
        target = ReportedContent(author?.let { ReportedPerson("u1", "An", status = it) }, "Mua ngay", hidden = hidden),
    )

    @Test
    fun readsStatsUsersAndReports() = runBlocking<Unit> {
        server.enqueue(
            MockResponse().setBody(
                """{"users":12,"lockedUsers":1,"newUsers":3,"activeRooms":4,"archivedRooms":2,"expenses":50,"payments":9,"fundTransactions":7,"openReports":1}""",
            ),
        )
        server.enqueue(MockResponse().setBody("""{"items":[$userJson],"nextCursor":"c1"}"""))
        server.enqueue(MockResponse().setBody("""{"items":[],"nextCursor":null}"""))
        server.enqueue(MockResponse().setBody("""{"items":[$reportJson],"nextCursor":null}"""))
        server.enqueue(MockResponse().setBody("""{"items":[],"nextCursor":null}"""))

        assertEquals(12, (repository.stats() as ApiResult.Success).value.users)
        val users = (repository.users(" an ") as ApiResult.Success).value
        assertEquals(AccountStatus.Locked, users.items.single().status)
        assertFalse(users.items.single().isAdmin)
        repository.users("", users.nextCursor)
        val report = (repository.reports(openOnly = true) as ApiResult.Success).value.items.single()
        assertEquals(ReportReason.Spam, report.reason)
        assertEquals(1, report.target.photoUrls.size)
        repository.reports(openOnly = false)

        val paths = List(5) { server.takeRequest(2, TimeUnit.SECONDS)?.path }
        assertEquals(
            listOf(
                "/api/v1/admin/stats",
                "/api/v1/admin/users?q=an",
                "/api/v1/admin/users?cursor=c1",
                "/api/v1/admin/content-reports?status=OPEN",
                "/api/v1/admin/content-reports",
            ),
            paths,
        )
    }

    @Test
    fun sendsEachAction() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"p1","status":"OPEN","createdAt":"2026-12-28T03:00:00.000Z"}"""))
        repeat(3) { server.enqueue(MockResponse().setBody(userJson)) }
        server.enqueue(MockResponse().setBody(reportJson))

        repository.report(NewContentReport(ReportTarget.User, "u1", "r1", ReportReason.Other, "Đe dọa"))
        repository.lock("u1", "  ")
        repository.lock("u1", "Lừa đảo")
        repository.unlock("u1")
        repository.resolve("p1", ReportDecision(ReportStatus.Dismissed, ReportAction.None))

        val sent = List(5) { checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
        assertTrue(sent.all { it.method == "POST" })
        assertEquals(
            listOf(
                "/api/v1/content-reports",
                "/api/v1/admin/users/u1/lock",
                "/api/v1/admin/users/u1/lock",
                "/api/v1/admin/users/u1/unlock",
                "/api/v1/admin/content-reports/p1/resolve",
            ),
            sent.map { it.path },
        )
        assertEquals(
            """{"targetType":"USER","targetId":"u1","roomId":"r1","reason":"OTHER","detail":"Đe dọa"}""",
            sent[0].body.readUtf8(),
        )
        assertEquals("{}", sent[1].body.readUtf8())
        assertEquals("""{"reason":"Lừa đảo"}""", sent[2].body.readUtf8())
        assertEquals("""{"status":"DISMISSED","action":"NONE"}""", sent[4].body.readUtf8())
    }

    @Test
    fun offersOnlyDecisionsThatFit() {
        fun actions(report: ContentReport) = report.decisions.map { it.action }
        val close = listOf(ReportAction.None, ReportAction.None)
        assertEquals(listOf(ReportAction.ContentHidden, ReportAction.UserLocked) + close, actions(report()))
        assertEquals(listOf(ReportAction.UserLocked) + close, actions(report(hidden = true)))
        assertEquals(listOf(ReportAction.UserLocked) + close, actions(report(ReportTarget.User)))
        assertEquals(close, actions(report(ReportTarget.Room, author = null)))
        assertEquals(close, actions(report(ReportTarget.User, author = AccountStatus.Locked)))
        assertEquals(emptyList<ReportAction>(), actions(report(status = ReportStatus.Dismissed)))
    }

    @Test
    fun describesClosedReports() {
        assertNull(report().outcome)
        assertEquals(
            R.string.admin_outcome_hidden,
            report(status = ReportStatus.Resolved, action = ReportAction.ContentHidden).outcome,
        )
        assertEquals(
            R.string.admin_outcome_dismissed,
            report(status = ReportStatus.Dismissed, action = ReportAction.None).outcome,
        )
    }

    @Test
    fun checksTheFormAndExplainsFailures() {
        assertTrue(reportNeedsDetail(ReportReason.Other, "  "))
        assertFalse(reportNeedsDetail(ReportReason.Spam, ""))
        assertEquals(R.string.admin_error_network, adminError(ApiResult.NetworkError(IOException())).id)
        assertEquals(
            R.string.report_error_again,
            adminError(ApiResult.HttpError(409, null), R.string.report_error_again).id,
        )
    }

    @Test
    fun removesAHiddenMessageFromTheChat() {
        val kept = ChatMessage(id = "m1", type = "TEXT", content = "Chào", createdAt = "2026-12-28T03:00:00.000Z")
        val state = ChatState(
            messages = listOf(kept.copy(id = "m2"), kept),
            room = ChatRoomState("a", canPin = true, pinnedMessage = PinnedChatMessage("m2", "TEXT", "Chào")),
        ).applyEvent(ChatEvent.MessageDeleted("r1", "m2"))
        assertEquals(listOf(kept), state.messages)
        assertNull(state.room?.pinnedMessage)
    }
}
