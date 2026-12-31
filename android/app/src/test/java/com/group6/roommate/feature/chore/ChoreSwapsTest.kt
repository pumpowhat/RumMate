package com.group6.roommate.feature.chore

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.notification.notificationRoute
import com.group6.roommate.ui.navigation.RmRoutes
import java.io.IOException
import java.time.Instant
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

class ChoreSwapsTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val repository by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        ChoreSwapsRepository(retrofit, ApiCall(json))
    }

    private val swapJson =
        """{"id":"s1","status":"PENDING","message":null,"requester":{"id":"b","name":"Bình","avatarUrl":null},""" +
            """"recipient":{"id":"c","name":"Chi","avatarUrl":null},""" +
            """"offered":{"id":"c1","title":"Quét nhà","dueAt":"2027-01-02T05:00:00.000Z","status":"TODO"},""" +
            """"requested":{"id":"c2","title":"Đổ rác","dueAt":"2027-01-04T05:00:00.000Z","status":"TODO"},""" +
            """"requestedAt":"2026-12-31T05:00:00.000Z","expiresAt":"2027-01-02T05:00:00.000Z","resolvedAt":null,""" +
            """"canReview":true,"canCancel":false}"""

    private fun chore(id: String, owner: String) = Chore(
        id, "Việc $id", dueAt = "2027-01-02T05:00:00Z", priority = ChorePriority.NORMAL,
        status = ChoreStatus.TODO, assignee = ChoreAssignee(owner, owner),
    )

    private val options = SwapOptions(mine = listOf(chore("c1", "b")), others = listOf(chore("c2", "c")))

    @Test
    fun splitsTheListByWhoHasToAct() = runBlocking<Unit> {
        server.enqueue(MockResponse().setBody("""{"items":[$swapJson],"myMemberId":"c"}"""))
        val page = (repository.list("r1") as ApiResult.Success).value
        assertEquals("/api/v1/rooms/r1/chore-swaps", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        val swap = page.items.single()
        val state = ChoreSwapsState(
            page.copy(
                items = listOf(
                    swap,
                    swap.copy(id = "s2", canReview = false, canCancel = true),
                    swap.copy(id = "s3", status = SwapStatus.Expired, canReview = false),
                ),
            ),
        )
        assertEquals(listOf("s1"), state.toReview.map { it.id })
        assertEquals(listOf("s2"), state.waiting.map { it.id })
        assertEquals(listOf("s3"), state.closed.map { it.id })
    }

    @Test
    fun sendsEveryAction() = runBlocking<Unit> {
        repeat(4) { server.enqueue(MockResponse().setBody(swapJson)) }
        repository.create("r1", ChoreSwapInput("c1", "c2", null))
        repository.approve("r1", "s1")
        repository.reject("r1", "s1")
        repository.cancel("r1", "s1")
        val sent = List(4) { checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
        val base = "/api/v1/rooms/r1/chore-swaps"
        assertEquals(
            listOf("POST $base", "POST $base/s1/approve", "POST $base/s1/reject", "POST $base/s1/cancel"),
            sent.map { "${it.method} ${it.path}" },
        )
        assertEquals("""{"offeredChoreId":"c1","requestedChoreId":"c2","message":null}""", sent[0].body.readUtf8())
    }

    @Test
    fun aRequestStartsFromTheChoreTheUserCameFrom() {
        // Until the options arrive nobody knows whose chore it is.
        assertNull(SwapDraft.about("c1").toInput())
        val mine = SwapDraft.about("c1").withOptions(options)
        assertEquals("c1", mine.offered?.id)
        assertNull(mine.requestedId)
        val theirs = SwapDraft.about("c2").withOptions(options)
        assertNull(theirs.offeredId)
        assertEquals("c2", theirs.requested?.id)
        assertNull(theirs.toInput())
        assertEquals(
            ChoreSwapInput("c1", "c2", "Giúp mình"),
            theirs.copy(offeredId = "c1", message = " Giúp mình ").toInput(),
        )
        assertNull(theirs.copy(offeredId = "c1", message = "  ").toInput()?.message)
    }

    @Test
    fun aReloadDropsAPickThatIsNoLongerPossible() {
        val draft = SwapDraft(options, "c1", "c2", "Giúp mình")
        val reloaded = draft.withOptions(options.copy(others = emptyList()))
        assertEquals("c1", reloaded.offeredId)
        assertNull(reloaded.requestedId)
        assertEquals("Giúp mình", reloaded.message)
        assertNull(reloaded.toInput())
    }

    @Test
    fun onlyAnUpcomingAssignedChoreCanBeSwapped() {
        val now = Instant.parse("2027-01-01T00:00:00Z")
        val detail = ChoreDetail(
            "c1", "Quét nhà", dueAt = "2027-01-02T05:00:00Z", priority = ChorePriority.NORMAL, status = ChoreStatus.TODO,
            assignee = ChoreAssignee("b", "Bình"), myMemberId = "b", canAssign = false, canEdit = false,
            canSubmit = true, canReview = false,
        )
        assertTrue(detail.canSwap(now))
        assertFalse(detail.canSwap(Instant.parse("2027-01-03T00:00:00Z")))
        assertFalse(detail.copy(assignee = null).canSwap(now))
        assertFalse(detail.copy(status = ChoreStatus.SUBMITTED).canSwap(now))
    }

    @Test
    fun explainsWhatWentWrong() {
        assertEquals(R.string.chore_swap_error_changed, swapError(ApiResult.HttpError(409, null)).id)
        assertEquals(R.string.chore_swap_error_away, swapError(ApiResult.HttpError(422, null)).id)
        assertEquals(R.string.chore_swap_error_access, swapError(ApiResult.HttpError(403, null)).id)
        assertEquals(R.string.chore_swap_error_network, swapError(ApiResult.NetworkError(IOException())).id)
    }

    @Test
    fun aSwapNotificationOpensTheRequests() {
        assertEquals(RmRoutes.ChoreSwap(), notificationRoute("chore.swap_requested", mapOf("swapId" to "s1")))
        assertEquals(RmRoutes.ChoreDetail("c1"), notificationRoute("chore.assigned", mapOf("choreId" to "c1")))
    }
}
