package com.group6.roommate.feature.fund

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.notification.notificationRoute
import com.group6.roommate.ui.navigation.RmRoutes
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class FundTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val repository by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val call = ApiCall(json)
        FundRepository(retrofit, call, ChatRepository(retrofit, call, json))
    }

    private val transactionJson =
        """{"id":"t1","kind":"CONTRIBUTE","status":"PENDING","amount":100000,"periodMonth":"2026-12","reason":null,"fileId":null,"member":{"memberId":"b","displayName":"Bình","avatarUrl":null},"recordedBy":{"memberId":"b","displayName":"Bình","avatarUrl":null},"resolvedBy":null,"createdAt":"2026-12-27T03:00:00.000Z","resolvedAt":null,"canReview":true,"canCancel":false}"""

    private fun member(id: String, status: ContributionStatus, given: Long = 0, pending: Long = 0, keeps: Boolean = false) =
        FundContributor(id, id.uppercase(), managesFund = keeps, contributed = given, pending = pending, status = status)

    private fun fund(
        mine: ContributionStatus,
        given: Long = 0,
        target: Long = 100_000,
        canManage: Boolean = false,
    ) = Fund(
        balance = 50_000,
        monthlyContribution = target,
        month = "2026-12",
        members = listOf(member("a", ContributionStatus.Paid, 100_000, keeps = true), member("me", mine, given)),
        myMemberId = "me",
        canManage = canManage,
    )

    @Test
    fun readsTheFundAndItsHistory() = runBlocking<Unit> {
        server.enqueue(
            MockResponse().setBody(
                """{"balance":250000,"monthlyContribution":100000,"month":"2026-12","members":[{"memberId":"a","displayName":"An","avatarUrl":null,"managesFund":true,"contributed":100000,"pending":0,"status":"PAID"}],"myMemberId":"a","pendingCount":1,"canManage":true,"canApprove":true}""",
            ),
        )
        server.enqueue(MockResponse().setBody("""{"items":[$transactionJson],"nextCursor":"next"}"""))

        val fund = (repository.fund("r1") as ApiResult.Success).value
        assertEquals(250_000L, fund.balance)
        assertEquals(ContributionStatus.Paid, fund.members.single().status)
        val page = (repository.transactions("r1", FundFilter.Pending, "c", 40) as ApiResult.Success).value
        assertEquals("next", page.nextCursor)
        assertTrue(page.items.single().canReview)

        assertEquals("/api/v1/rooms/r1/fund", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        assertEquals(
            "/api/v1/rooms/r1/fund/transactions?status=PENDING&cursor=c&limit=40",
            server.takeRequest(2, TimeUnit.SECONDS)?.path,
        )
    }

    @Test
    fun sendsEntriesActionsAndTheTarget() = runBlocking<Unit> {
        repeat(4) { server.enqueue(MockResponse().setBody(transactionJson)) }
        server.enqueue(MockResponse().setBody("""{"balance":0,"monthlyContribution":0,"month":"2026-12","members":[],"myMemberId":"a"}"""))
        val form = FundForm(FundKind.Spend, "a", amount = "45000", reason = "  Bóng đèn ", fileId = "f1")
        repository.record("r1", form.toInput())
        FundAction.entries.forEach { repository.act("r1", "t1", it) }
        repository.setTarget("r1", 0)

        val record = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", record.method)
        assertEquals("/api/v1/rooms/r1/fund/transactions", record.path)
        assertEquals(
            json.parseToJsonElement("""{"kind":"SPEND","amount":45000,"memberId":"a","reason":"Bóng đèn","fileId":"f1"}"""),
            json.parseToJsonElement(record.body.readUtf8()),
        )
        val actions = List(3) { server.takeRequest(2, TimeUnit.SECONDS)?.path }
        assertEquals(listOf("confirm", "reject", "cancel").map { "/api/v1/rooms/r1/fund/transactions/t1/$it" }, actions)
        val target = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PATCH", target.method)
        assertEquals("""{"monthlyContribution":0}""", target.body.readUtf8())
    }

    @Test
    fun theContributeButtonFollowsMyMonth() {
        fun button(fund: Fund) = fund.contributeButton()
        assertEquals(ContributeButton(ContributeButton.Kind.Amount, 100_000), button(fund(ContributionStatus.Unpaid)))
        assertEquals(ContributeButton(ContributeButton.Kind.More, 60_000), button(fund(ContributionStatus.Partial, given = 40_000)))
        assertFalse(button(fund(ContributionStatus.Pending)).enabled)
        assertEquals(ContributeButton(ContributeButton.Kind.Done, enabled = false), button(fund(ContributionStatus.Paid, 100_000)))
        // Without a target anyone can give again, and whoever keeps the fund records for others.
        assertTrue(button(fund(ContributionStatus.Paid, 20_000, target = 0)).enabled)
        assertTrue(button(fund(ContributionStatus.Paid, 100_000, canManage = true)).enabled)
    }

    @Test
    fun fillsInWhatAMemberStillOwesAndNamesTheKeeper() {
        val fund = fund(ContributionStatus.Pending).copy(
            members = listOf(
                member("a", ContributionStatus.Paid, 150_000, keeps = true),
                member("b", ContributionStatus.Pending, 20_000, pending = 30_000),
                member("c", ContributionStatus.Unpaid, keeps = true),
            ),
        )
        assertEquals(0L, fund.remainingFor("a"))
        assertEquals(50_000L, fund.remainingFor("b"))
        assertEquals(100_000L, fund.remainingFor("c"))
        assertEquals(listOf("C"), fund.keepers())
        assertEquals(listOf("A"), fund.copy(members = fund.members.take(2)).keepers())
    }

    @Test
    fun spendingNeedsAReasonAReceiptAndEnoughMoney() {
        val form = FundForm(FundKind.Spend, "a", amount = "50000", reason = "Bóng đèn", fileId = "f1")
        assertTrue(form.canSend(50_000))
        assertFalse(form.canSend(49_999))
        assertFalse(form.copy(reason = " ").canSend(50_000))
        assertFalse(form.copy(fileId = null).canSend(50_000))
        assertFalse(form.copy(amount = "").canSend(50_000))
        val contribution = FundForm(FundKind.Contribute, "a", amount = "50000")
        assertTrue(contribution.canSend(0))
        assertFalse(contribution.copy(uploading = true).canSend(0))
        assertEquals("120000", digitsOf("0120.000 ₫"))
    }

    @Test
    fun readsServerErrorsAndOpensTheFundFromANotification() {
        val conflict = ApiResult.HttpError(409, null)
        assertEquals(R.string.fund_error_resolved, fundError(conflict).id)
        assertEquals(R.string.fund_error_not_enough, fundError(conflict, R.string.fund_error_not_enough).id)
        assertEquals(R.string.fund_error_forbidden, fundError(ApiResult.HttpError(403, null)).id)
        assertEquals(R.string.fund_error_network, fundError(ApiResult.NetworkError(IOException())).id)
        assertEquals(RmRoutes.RecurringAndFund(fund = true), notificationRoute("fund.pending", mapOf("fundTransactionId" to "t1")))
        assertEquals("T12", "2026-12".fundMonth())
    }
}
