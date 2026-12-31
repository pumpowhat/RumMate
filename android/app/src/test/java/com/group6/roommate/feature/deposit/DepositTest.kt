package com.group6.roommate.feature.deposit

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.expense.UiText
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class DepositTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val repository by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val call = ApiCall(json)
        DepositRepository(retrofit, call, ChatRepository(retrofit, call, json))
    }

    private val pageJson =
        """{"defaultAmount":1500000,"myMemberId":"b","canManage":false,"ownerMemberId":"a","members":[""" +
            """{"memberId":"a","displayName":"An","avatarUrl":null,"isOwner":true,"amount":0,"status":null,"proofFileId":null,"rejectReason":null,"paidAt":null,"canEdit":false,"canReview":false},""" +
            """{"memberId":"b","displayName":"Bình","avatarUrl":null,"isOwner":false,"amount":1500000,"status":"PENDING","proofFileId":"f1","rejectReason":null,"paidAt":null,"canEdit":false,"canReview":false}]}"""

    private val an = MemberDeposit("a", "An", isOwner = true)
    private fun binh(status: DepositStatus?, amount: Long = 1_500_000, proof: String? = null) =
        MemberDeposit("b", "Bình", amount = amount, status = status, proofFileId = proof)

    private fun page(member: MemberDeposit, me: String = "b") =
        RoomDeposits(0, myMemberId = me, ownerMemberId = "a", canManage = me == "a", members = listOf(an, member))

    @Test
    fun readsTheList() = runBlocking<Unit> {
        server.enqueue(MockResponse().setBody(pageJson))
        val page = (repository.deposits("r1") as ApiResult.Success).value
        assertEquals("/api/v1/rooms/r1/deposits", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        assertEquals(1_500_000L, page.defaultAmount)
        assertEquals(DepositStatus.Pending, page.mine?.status)
        assertEquals("An", page.owner?.displayName)
        assertNull(page.owner?.status)
    }

    @Test
    fun sendsEveryAction() = runBlocking<Unit> {
        repeat(6) { server.enqueue(MockResponse().setBody(pageJson)) }
        repository.setDefault("r1", 0)
        repository.setForMember("r1", "b", 1_500_000, paid = false)
        repository.submit("r1", 1_500_000, "f1")
        repository.withdraw("r1")
        repository.confirm("r1", "b")
        repository.reject("r1", "b", "  Chưa nhận được ")

        val sent = List(6) { checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
        val base = "/api/v1/rooms/r1/deposits"
        assertEquals(
            listOf(
                "PATCH $base", "PUT $base/b", "POST $base/me/submit", "POST $base/me/withdraw",
                "POST $base/b/confirm", "POST $base/b/reject",
            ),
            sent.map { "${it.method} ${it.path}" },
        )
        val bodies = sent.map { it.body.readUtf8() }
        assertEquals("""{"defaultAmount":0}""", bodies[0])
        assertEquals("""{"amount":1500000,"paid":false}""", bodies[1])
        assertEquals("""{"amount":1500000,"proofFileId":"f1"}""", bodies[2])
        assertEquals("""{"reason":"Chưa nhận được"}""", bodies[5])
    }

    @Test
    fun onlyAMemberWithAnUnpaidDepositPays() {
        assertTrue(page(binh(DepositStatus.Unpaid)).canPay)
        assertFalse(page(binh(DepositStatus.Pending)).canPay)
        assertFalse(page(binh(DepositStatus.Paid)).canPay)
        assertFalse(page(binh(null, amount = 0)).canPay)
        // The owner would transfer to themselves.
        assertFalse(page(binh(DepositStatus.Unpaid), me = "a").copy(members = listOf(an.copy(status = DepositStatus.Unpaid))).canPay)
    }

    @Test
    fun aReloadKeepsWhatTheOwnerTyped() {
        val unpaid = binh(DepositStatus.Unpaid)
        val typing = DepositState(
            page = page(unpaid, me = "a"),
            sheet = unpaid.toSheet().copy(amount = "2000000"),
            sheetError = UiText(R.string.deposit_error_network),
        )
        val reloaded = typing.withPage(page(unpaid, me = "a"))
        assertEquals("2000000", (reloaded.sheet as DepositSheet.Member).amount)
        assertEquals(R.string.deposit_error_network, reloaded.sheetError?.id)

        // The member sent a proof meanwhile: the sheet turns into the review.
        val review = typing.withPage(page(binh(DepositStatus.Pending, proof = "f1"), me = "a")).sheet as DepositSheet.Member
        assertEquals("f1", review.member.proofFileId)
        assertEquals("1500000", review.amount)
        // The member left meanwhile.
        assertNull(typing.withPage(page(unpaid, me = "a").copy(members = listOf(an))).sheet)
    }

    @Test
    fun thePaySheetClosesWhenThereIsNothingLeftToPay() {
        val paying = DepositState(sheet = DepositSheet.Pay(1_500_000, an, fileId = "f1"))
        val open = paying.withPage(page(binh(DepositStatus.Unpaid, amount = 2_000_000))).sheet as DepositSheet.Pay
        // It keeps the amount the member saw, so the server can refuse a changed one.
        assertEquals(1_500_000L, open.amount)
        assertTrue(open.canSend)
        assertFalse(open.copy(uploading = true).canSend)
        assertNull(paying.withPage(page(binh(DepositStatus.Paid))).sheet)
        // Someone else owns the room now, so the QR on screen is wrong.
        assertNull(paying.withPage(page(binh(DepositStatus.Unpaid)).copy(ownerMemberId = "c")).sheet)
    }

    @Test
    fun theDoneLineGoesOnceTheOwnerAnswered() {
        val sent = DepositState(page = page(binh(DepositStatus.Pending)), done = UiText(R.string.deposit_done_sent, listOf("An")))
        // The reload that follows the member's own action changes nothing.
        assertEquals(sent.done, sent.withPage(page(binh(DepositStatus.Pending))).done)
        assertNull(sent.withPage(page(binh(DepositStatus.Unpaid))).done)
    }

    @Test
    fun aPaidDepositNeedsAnAmount() {
        val sheet = binh(null, amount = 0).toSheet()
        assertEquals("", sheet.amount)
        // Saving nothing exempts the member.
        assertTrue(sheet.canSave)
        assertFalse(sheet.copy(paid = true).canSave)
        assertTrue(sheet.copy(paid = true, amount = "500000").canSave)
    }

    @Test
    fun explainsFailuresAndOpensFromANotification() {
        assertEquals(R.string.deposit_error_network, depositError(ApiResult.NetworkError(IOException())).id)
        assertEquals(R.string.deposit_error_forbidden, depositError(ApiResult.HttpError(403, null)).id)
        assertEquals(R.string.deposit_error_changed, depositError(ApiResult.HttpError(409, null)).id)
        assertEquals(R.string.deposit_error_generic, depositError(ApiResult.HttpError(500, null)).id)
        assertEquals(RmRoutes.Deposit, notificationRoute("deposit.requested", mapOf("memberId" to "b")))
    }
}
