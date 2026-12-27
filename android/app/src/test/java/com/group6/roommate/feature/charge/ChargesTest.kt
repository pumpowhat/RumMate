package com.group6.roommate.feature.charge

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.ExpenseCategory
import com.group6.roommate.feature.expense.ExpenseMember
import com.group6.roommate.feature.expense.ExpenseRoomMember
import com.group6.roommate.feature.expense.SplitDraft
import com.group6.roommate.feature.expense.SplitMemberInput
import com.group6.roommate.feature.expense.SplitMode
import com.group6.roommate.feature.notification.notificationRoute
import com.group6.roommate.ui.navigation.RmRoutes
import java.time.LocalDate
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

class ChargesTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val charges by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        ChargesRepository(retrofit, ApiCall(json))
    }

    private val chargeJson =
        """{"id":"c1","name":"Tiền phòng","amount":6000000,"category":"RENT","cycle":"MONTHLY","dueDay":5,"remindDaysBefore":3,"splitMode":"EQUAL","allMembers":true,"members":[],"payer":{"memberId":"a","displayName":"An","avatarUrl":null},"startsOn":"2026-12-24","endsOn":null,"status":"ACTIVE","nextDueOn":"2027-01-05"}"""

    private val form = ChargeFormState(
        loading = false,
        members = listOf(
            ExpenseRoomMember(id = "a", userId = "ua", role = "OWNER", displayName = "An"),
            ExpenseRoomMember(id = "b", userId = "ub", role = "MEMBER", displayName = "Bình"),
        ),
        name = "  Tiền phòng ",
        amountText = "6000000",
        payerId = "a",
        startsOn = LocalDate.of(2026, 12, 24),
        draft = SplitDraft(included = setOf("a", "b")),
    )

    @Test
    fun readsChargesAndPeriods() = runBlocking<Unit> {
        server.enqueue(MockResponse().setBody("""{"items":[$chargeJson],"canManage":true}"""))
        server.enqueue(
            MockResponse().setBody(
                """[{"id":"p1","chargeId":"c1","title":"Tiền phòng · T12/2026","periodStart":"2026-12-01","dueOn":"2026-12-05","amount":6000000,"status":"COLLECTING","outstandingCount":1,"expenseId":"e1"}]""",
            ),
        )

        val list = (charges.list("r1") as ApiResult.Success).value
        assertTrue(list.canManage)
        assertEquals("2027-01-05", list.items.single().nextDueOn)
        val period = (charges.periods("r1") as ApiResult.Success).value.single()
        assertEquals(PeriodStatus.Collecting, period.status)
        assertEquals(1, period.outstandingCount)
        assertEquals("/api/v1/rooms/r1/recurring-charges", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        assertEquals("/api/v1/rooms/r1/recurring-charges/periods", server.takeRequest(2, TimeUnit.SECONDS)?.path)
    }

    @Test
    fun sendsEveryFieldAndClearsTheEndDate() = runBlocking<Unit> {
        repeat(4) { server.enqueue(MockResponse().setBody(chargeJson)) }
        charges.update("r1", "c1", checkNotNull(form.toInput()))
        charges.setActive("r1", "c1", active = false)
        charges.setActive("r1", "c1", active = true)
        charges.end("r1", "c1")

        val update = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PATCH", update.method)
        assertEquals("/api/v1/rooms/r1/recurring-charges/c1", update.path)
        assertEquals(
            json.parseToJsonElement(
                """{"name":"Tiền phòng","amount":6000000,"category":"RENT","cycle":"MONTHLY","dueDay":5,"remindDaysBefore":3,"payerMemberId":"a","splitMode":"EQUAL","allMembers":true,"members":[],"startsOn":"2026-12-24","endsOn":null}""",
            ),
            json.parseToJsonElement(update.body.readUtf8()),
        )
        val actions = List(3) { server.takeRequest(2, TimeUnit.SECONDS)?.path?.substringAfterLast('/') }
        assertEquals(listOf("pause", "resume", "end"), actions)
    }

    @Test
    fun onlyEqualAndDaysFollowTheRoom() {
        val percent = form.copy(draft = SplitDraft(SplitMode.Percent, setOf("a", "b"), percents = mapOf("a" to "60", "b" to "40")))
        val input = checkNotNull(percent.toInput())
        assertFalse(input.allMembers)
        assertEquals(listOf(SplitMemberInput("a", 60.0), SplitMemberInput("b", 40.0)), input.members)

        val some = checkNotNull(form.copy(allMembers = false, draft = SplitDraft(included = setOf("b"))).toInput())
        assertEquals(listOf(SplitMemberInput("b")), some.members)
        assertNull(form.copy(name = " ").toInput())
        assertNull(form.copy(payerId = null).toInput())
        assertFalse(form.copy(splitOk = true, endsOn = LocalDate.of(2026, 12, 23)).canSave)
    }

    @Test
    fun editKeepsTheSavedSplitAndAsksForAPayerWhoLeft() {
        val saved = RecurringCharge(
            id = "c1", name = "Internet", amount = 200_000, category = ExpenseCategory.Utilities, cycle = ChargeCycle.Weekly,
            dueDay = 5, remindDaysBefore = 1, splitMode = SplitMode.Fixed, allMembers = false,
            members = listOf(ChargeMember("a", "An", 150_000.0), ChargeMember("b", "Bình", 50_000.0)),
            payer = ExpenseMember("gone", "Lan"), startsOn = "2026-12-01", status = ChargeStatus.Active,
        )
        val edited = form.filledFrom(saved)
        assertEquals(mapOf("a" to "150000", "b" to "50000"), edited.draft.fixed)
        assertNull(edited.payerId)
        assertEquals(LocalDate.of(2026, 12, 1), edited.startsOn)
        assertEquals(saved.members.map { it.weight }, checkNotNull(edited.copy(payerId = "a").toInput()).members.map { it.weight })
    }

    @Test
    fun explainsConflictsAndOpensFromANotification() {
        fun conflict(message: String) = runBlocking {
            server.enqueue(MockResponse().setResponseCode(409).setBody("""{"statusCode":409,"error":"Conflict","message":"$message"}"""))
            chargeError(charges.end("r1", "c1")).id
        }
        assertEquals(R.string.charge_error_ended, conflict("This charge has ended"))
        assertEquals(R.string.charge_error_cycle, conflict("The cycle cannot change"))
        assertEquals(RmRoutes.RecurringAndFund(), notificationRoute("charge.due", mapOf("chargeId" to "c1")))
        assertEquals(RmRoutes.ExpenseDetail("e1"), notificationRoute("expense.created", mapOf("expenseId" to "e1")))
    }
}
