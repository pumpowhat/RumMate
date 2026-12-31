package com.group6.roommate.feature.leave

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.notification.notificationRoute
import com.group6.roommate.ui.navigation.RmRoutes
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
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

class LeaveTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val repository by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val call = ApiCall(json)
        val noTokens = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = emptyFlow()
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = error("unused")
        }
        LeaveRepository(retrofit, call, ChatRepository(retrofit, call, json), TokenStore(noTokens))
    }

    private val requestJson =
        """{"id":"q1","status":"PENDING","member":{"memberId":"a","displayName":"An","avatarUrl":null},"successor":{"memberId":"b","displayName":"Bình","avatarUrl":null},"reviewer":{"memberId":"b","displayName":"Bình","avatarUrl":null},"note":null,"fundRefund":62500,"willArchive":false,"blockers":["PAYMENTS"],"requestedAt":"2026-12-28T03:00:00.000Z","resolvedAt":null,"rejectReason":null,"canReview":true}"""

    private val early = Successor("b", "Bình", joinedAt = "2026-02-01T00:00:00.000Z")
    private val late = Successor("c", "Chi", joinedAt = "2026-03-01T00:00:00.000Z")

    private fun preview(
        expectedNet: Long = 0,
        pendingPayments: Int = 0,
        isOwner: Boolean = false,
        willArchive: Boolean = false,
        successors: List<Successor> = emptyList(),
        blockers: List<LeaveBlocker> = emptyList(),
        request: LeaveRequest? = null,
    ) = LeavePreview(
        isOwner = isOwner,
        willArchive = willArchive,
        expectedNet = expectedNet,
        pendingPayments = pendingPayments,
        successors = successors,
        blockers = blockers,
        request = request,
    )

    private fun request(status: LeaveStatus) =
        LeaveRequest("q1", status, LeaveMember("a", "An"), requestedAt = "2026-12-28T03:00:00.000Z")

    @Test
    fun readsThePreviewAndTheRequestsToReview() = runBlocking<Unit> {
        server.enqueue(
            MockResponse().setBody(
                """{"isOwner":true,"willArchive":false,"net":-120000,"expectedNet":-120000,"transfers":[{"from":{"memberId":"a","displayName":"An","avatarUrl":null},"to":{"memberId":"b","displayName":"Bình","avatarUrl":null},"amount":120000}],"pendingPayments":0,"pendingContributions":0,"loans":[{"loanId":"l1","assetName":"Máy sấy","borrowed":true,"otherName":null}],"ownAssets":["Bàn ủi"],"openChores":2,"pausedCharges":["Internet"],"fundRefund":62500,"successors":[{"memberId":"b","displayName":"Bình","avatarUrl":null,"joinedAt":"2026-02-01T00:00:00.000Z","awayUntil":"2027-01-02"}],"blockers":["BALANCE","LOANS"],"request":$requestJson}""",
            ),
        )
        server.enqueue(MockResponse().setBody("[$requestJson]"))

        val preview = (repository.preview("r1") as ApiResult.Success).value
        assertEquals(BalanceStep.Owes, preview.balanceStep)
        assertEquals(120_000L, preview.transfers.single().amount)
        assertEquals("2027-01-02", preview.successors.single().awayUntil)
        assertEquals(2, preview.doneSteps)
        assertEquals("q1", preview.pendingRequest?.id)
        val review = (repository.toReview("r1") as ApiResult.Success).value.single()
        assertTrue(review.canReview)
        assertEquals(listOf(LeaveBlocker.Payments), review.blockers)

        assertEquals("/api/v1/rooms/r1/leave/preview", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        assertEquals("/api/v1/rooms/r1/leave-requests", server.takeRequest(2, TimeUnit.SECONDS)?.path)
    }

    @Test
    fun sendsTheRequestAndEachDecision() = runBlocking<Unit> {
        repeat(5) { server.enqueue(MockResponse().setBody(requestJson)) }
        repository.submit("r1", NewLeaveRequest("b", "Chuyển nhà"))
        repository.submit("r1", NewLeaveRequest())
        repository.approve("r1", "q1")
        repository.cancel("r1", "q1")
        repository.reject("r1", "q1", "Chưa trả chìa khóa")

        val sent = List(5) { checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
        assertTrue(sent.all { it.method == "POST" })
        val path = "/api/v1/rooms/r1/leave-requests"
        assertEquals(
            listOf(path, path, "$path/q1/approve", "$path/q1/cancel", "$path/q1/reject"),
            sent.map { it.path },
        )
        assertEquals("""{"successorMemberId":"b","note":"Chuyển nhà"}""", sent[0].body.readUtf8())
        // A plain member must not name a successor, not even as null.
        assertEquals("{}", sent[1].body.readUtf8())
        assertEquals("""{"rejectReason":"Chưa trả chìa khóa"}""", sent[4].body.readUtf8())
    }

    @Test
    fun followsTheBalance() {
        assertEquals(BalanceStep.Settled, preview().balanceStep)
        assertEquals(BalanceStep.Waiting, preview(pendingPayments = 1).balanceStep)
        assertEquals(BalanceStep.Owes, preview(expectedNet = -1, pendingPayments = 1).balanceStep)
        assertEquals(BalanceStep.IsOwed, preview(expectedNet = 1).balanceStep)
    }

    @Test
    fun suggestsTheLongestStayingSuccessor() {
        val owner = preview(isOwner = true, successors = listOf(early, late))
        assertEquals("b", owner.successorFor(null)?.memberId)
        assertEquals("c", owner.successorFor("c")?.memberId)
        // The picked member left meanwhile.
        assertEquals("b", owner.successorFor("gone")?.memberId)
        assertNull(preview(successors = listOf(early)).successorFor("b"))
        assertNull(preview(isOwner = true, willArchive = true).successorFor(null))
    }

    @Test
    fun sendsOnlyWhenEverythingIsSettled() {
        assertTrue(preview().canSubmit)
        assertTrue(preview(isOwner = true, willArchive = true).canSubmit)
        assertTrue(preview(isOwner = true, successors = listOf(early)).canSubmit)
        assertFalse(preview(isOwner = true).canSubmit)
        assertFalse(preview(blockers = listOf(LeaveBlocker.Loans)).canSubmit)
        assertFalse(preview(request = request(LeaveStatus.Pending)).canSubmit)
        // A rejected request can be sent again.
        assertTrue(preview(request = request(LeaveStatus.Rejected)).canSubmit)
    }

    @Test
    fun asksAboutAPaidDepositButTakesEitherAnswer() {
        assertFalse(preview().awaitsDepositAnswer(null))
        val paid = preview().copy(paidDeposit = 1_500_000)
        assertTrue(paid.awaitsDepositAnswer(null))
        assertFalse(paid.awaitsDepositAnswer(false))
        assertFalse(paid.awaitsDepositAnswer(true))
        // It is no blocker: the request itself can still be sent.
        assertTrue(paid.canSubmit)
    }

    @Test
    fun explainsFailures() {
        assertEquals(R.string.leave_error_network, leaveError(ApiResult.NetworkError(IOException())).id)
        assertEquals(R.string.leave_error_conflict, leaveError(ApiResult.HttpError(409, null)).id)
        assertEquals(R.string.leave_error_successor, leaveError(ApiResult.HttpError(422, null)).id)
        assertEquals(R.string.leave_error_generic, leaveError(ApiResult.HttpError(500, null)).id)
    }

    @Test
    fun notificationsOpenTheRightSide() {
        val data = mapOf("leaveRequestId" to "q1")
        assertEquals(RmRoutes.LeaveRequests, notificationRoute("leave.requested", data))
        assertEquals(RmRoutes.LeaveRequests, notificationRoute("leave.cancelled", data))
        assertEquals(RmRoutes.LeaveRoom, notificationRoute("leave.rejected", data))
        assertEquals(RmRoutes.Room, notificationRoute("member.left", mapOf("memberId" to "a")))
    }
}
