package com.group6.roommate.feature.payment

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.di.createApiRetrofit
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PaymentsRepositoryTest {
    @get:Rule val server = MockWebServer()
    @get:Rule val folder = TemporaryFolder()

    private val storageScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val json = Json { ignoreUnknownKeys = true }
    private val tokens by lazy {
        TokenStore(PreferenceDataStoreFactory.create(scope = storageScope) {
            folder.root.resolve("test-payment-session.preferences_pb")
        })
    }
    private val payments by lazy {
        val retrofit = createApiRetrofit(server.url("/api/v1/"), tokens, json)
        PaymentsRepository(retrofit, ApiCall(json), ChatRepository(retrofit, ApiCall(json), json))
    }

    @After
    fun stopStorage() = storageScope.cancel()

    @Test
    fun readsAPageOfPaymentsWithTheViewersActions() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse(
            """{"items":[{"id":"p1","roomId":"r1",
              "from":{"memberId":"m2","displayName":"Bình","avatarUrl":null},
              "to":{"memberId":"m1","displayName":"An","avatarUrl":null},
              "amount":120000,"status":"PENDING","proofFileId":"f1","expenseId":null,"note":"Tiền điện",
              "rejectReason":null,"rejectNote":null,"resendOfPaymentId":null,"direction":"RECEIVED",
              "canRespond":true,"canCancel":false,"canResend":false,
              "createdAt":"2026-12-15T10:00:00.000Z","resolvedAt":null}],
              "nextCursor":"c2","myMemberId":"m1","pendingForMe":1}""",
        )

        val page = (payments.list("r1", PaymentBox.Inbox, status = PaymentStatus.Pending) as ApiResult.Success).value
        val payment = page.items.single()
        assertEquals(PaymentStatus.Pending, payment.status)
        assertEquals(PaymentDirection.Received, payment.direction)
        assertEquals(120_000L, payment.amount)
        assertTrue(payment.canRespond)
        assertEquals("c2", page.nextCursor)
        assertEquals(1, page.pendingForMe)
        assertEquals(
            "/api/v1/rooms/r1/payments?box=inbox&status=PENDING&limit=20",
            server.takeRequest(5, TimeUnit.SECONDS)?.path,
        )
    }

    @Test
    fun sendsARejectionWithItsReasonAndTrimmedNote() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse(payment("REJECTED", """"rejectReason":"OTHER","rejectNote":"Thiếu 5k""""))

        val result = payments.reject("p1", RejectReason.Other, "  Thiếu 5k  ")

        assertEquals(RejectReason.Other, (result as ApiResult.Success).value.rejectReason)
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/payments/p1/reject", request.path)
        assertEquals("""{"reason":"OTHER","note":"Thiếu 5k"}""", request.body.readUtf8())
    }

    @Test
    fun aBlankRejectNoteIsLeftOut() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse(payment("REJECTED", """"rejectReason":"NOT_RECEIVED""""))

        payments.reject("p1", RejectReason.NotReceived, "   ")

        assertEquals("""{"reason":"NOT_RECEIVED"}""", server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8())
    }

    @Test
    fun readsMyBankAccountWhenNoneIsSet() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse("""{"account":null}""")

        assertNull((payments.myBankAccount() as ApiResult.Success).value.account)
        assertEquals("/api/v1/me/bank-account", server.takeRequest(5, TimeUnit.SECONDS)?.path)
    }

    @Test
    fun aMemberWithoutABankAccountIsA404() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"No bank account"}"""))

        val result = payments.payee("r1", "m1")

        assertEquals(404, (result as ApiResult.HttpError).statusCode)
        assertEquals("/api/v1/rooms/r1/members/m1/bank-account", server.takeRequest(5, TimeUnit.SECONDS)?.path)
    }

    @Test
    fun buildsTheVietQrUrlWithTheAmountOnlyWhenPositive() {
        assertEquals(
            server.url("/api/v1/rooms/r1/members/m1/vietqr?amount=50000").toString(),
            payments.vietQrUrl("r1", "m1", 50_000),
        )
        assertEquals(server.url("/api/v1/rooms/r1/members/m1/vietqr").toString(), payments.vietQrUrl("r1", "m1", 0))
    }

    @Test
    fun mapsFailuresToMessages() {
        assertEquals(R.string.payment_error_network, paymentError(ApiResult.NetworkError(IOException())))
        assertEquals(R.string.payment_error_resolved, paymentError(ApiResult.HttpError(409, null)))
        assertEquals(R.string.payment_error_forbidden, paymentError(ApiResult.HttpError(403, null)))
        assertEquals(R.string.payment_error_generic, paymentError(ApiResult.HttpError(500, null)))
    }

    @Test
    fun aPaymentNeedsAnAmountAndAnUploadedProof() {
        assertFalse(PayState(amount = "50000").canSend)
        assertFalse(PayState(amount = "", proofFileId = "f1").canSend)
        assertFalse(PayState(amount = "50000", proofFileId = "f1", uploading = true).canSend)
        assertTrue(PayState(amount = "50000", proofFileId = "f1").canSend)
    }

    @Test
    fun aBankAccountNeedsABankANumberAndAName() {
        assertFalse(BankAccountState(bankBin = null, accountNumber = "0123456789", accountName = "AN").valid)
        assertFalse(BankAccountState(bankBin = "970436", accountNumber = "012", accountName = "AN").valid)
        assertFalse(BankAccountState(bankBin = "970436", accountNumber = "0123456789", accountName = " ").valid)
        assertTrue(BankAccountState(bankBin = "970436", accountNumber = "0123456789", accountName = "AN").valid)
        val saved = BankAccount("970436", "Vietcombank", "0123456789", "AN")
        assertFalse(BankAccountState(saved = saved, bankBin = "970436", accountNumber = "0123456789", accountName = "AN ").changed)
    }

    private fun payment(status: String, extra: String) =
        """{"id":"p1","roomId":"r1",
          "from":{"memberId":"m2","displayName":"Bình"},"to":{"memberId":"m1","displayName":"An"},
          "amount":120000,"status":"$status","proofFileId":"f1",$extra,
          "createdAt":"2026-12-15T10:00:00.000Z"}"""

    private fun jsonResponse(body: String) =
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
}
