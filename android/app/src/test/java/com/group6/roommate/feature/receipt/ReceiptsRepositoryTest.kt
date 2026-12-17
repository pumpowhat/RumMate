package com.group6.roommate.feature.receipt

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.ExpenseCategory
import com.group6.roommate.feature.expense.SplitMemberInput
import com.group6.roommate.feature.expense.SplitMode
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class ReceiptsRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val repository by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType())).build()
        ReceiptsRepository(retrofit, ApiCall(json))
    }

    private val draftJson = """
        {"id":"rc1","roomId":"r1","messageId":"msg1","fileId":"f1","status":"DRAFT",
         "total":245000,"date":"2026-12-15","time":"18:30","store":"WinMart","category":"FOOD",
         "confidence":{"total":0.95,"date":0.85,"store":0.5,"category":0.9},
         "defaultSplitMode":"EQUAL","senderMemberId":"m1","canEdit":true,
         "duplicateOf":{"expenseId":"e0","amount":245000,"date":"2026-12-15"},
         "expenseId":null,"resolvedAt":null}
    """.trimIndent()

    private val expenseDetailJson = """
        {"id":"e1","roomId":"r1","title":"WinMart","amount":245000,"category":"FOOD",
         "spentOn":"2026-12-15","splitMode":"EQUAL","source":"RECEIPT",
         "payer":{"memberId":"m1","displayName":"Nhật","avatarUrl":null},"myShare":122500,
         "receiptFileId":"f1","createdAt":"2026-12-15T12:00:00Z","createdByMemberId":"m1",
         "stayFrom":null,"stayTo":null,"note":null,"updatedAt":"2026-12-15T12:00:00Z",
         "splits":[{"memberId":"m1","displayName":"Nhật","avatarUrl":null,"share":122500,"weight":null},
                   {"memberId":"m2","displayName":"An","avatarUrl":null,"share":122500,"weight":null}]}
    """.trimIndent()

    @Test
    fun scansReceiptWithDuplicateAndHandlesUnreadableOrRateLimited() = runBlocking<Unit> {
        enqueue(draftJson, 201)
        enqueue("""{"statusCode":422,"error":"Unprocessable Entity","message":"Receipt not readable"}""", 422)
        enqueue("""{"statusCode":429,"error":"Too Many Requests","message":"ThrottlerException: Too Many Requests"}""", 429)

        val scanned = (repository.scan("r1", "f1") as ApiResult.Success).value
        assertEquals("rc1", scanned.id)
        assertEquals(245_000L, scanned.total)
        assertEquals(ExpenseCategory.Food, scanned.category)
        assertEquals(SplitMode.Equal, scanned.defaultSplitMode)
        assertTrue(scanned.canEdit)
        assertNotNull(scanned.duplicateOf)
        assertEquals("e0", scanned.duplicateOf?.expenseId)
        assertTrue(isLowConfidence(scanned.confidence.store))
        assertFalse(isLowConfidence(scanned.confidence.total))

        val scanReq = body(next("POST", "/api/v1/rooms/r1/receipts"))
        assertEquals("f1", scanReq["fileId"]?.jsonPrimitive?.content)

        val unreadable = repository.scan("r1", "f2") as ApiResult.HttpError
        assertEquals(422, unreadable.statusCode)
        assertEquals("Receipt not readable", unreadable.error?.message)

        val limited = repository.scan("r1", "f3") as ApiResult.HttpError
        assertEquals(429, limited.statusCode)
    }

    @Test
    fun getsReceiptDraftWithNonSenderReadOnlyFlag() = runBlocking<Unit> {
        val readOnlyJson = draftJson.replace("\"canEdit\":true", "\"canEdit\":false")
        enqueue(readOnlyJson)

        val fetched = (repository.get("rc1") as ApiResult.Success).value
        assertFalse(fetched.canEdit)
        assertEquals(ReceiptStatus.Draft, fetched.status)
        next("GET", "/api/v1/receipts/rc1")
    }

    @Test
    fun confirmsReceiptAndHandlesConflictOrForbidden() = runBlocking<Unit> {
        enqueue("""{"receiptId":"rc1","status":"CONFIRMED","expense":$expenseDetailJson}""")
        enqueue("""{"statusCode":409,"error":"Conflict","message":"Receipt already resolved"}""", 409)
        enqueue("""{"statusCode":403,"error":"Forbidden","message":"Only the sender can confirm this receipt"}""", 403)

        val input = ConfirmReceiptInput(
            amount = 245_000L,
            date = "2026-12-15",
            category = ExpenseCategory.Food,
            store = "WinMart",
            title = "WinMart",
            splitMode = SplitMode.Equal,
            splits = listOf(SplitMemberInput("m1"), SplitMemberInput("m2")),
        )
        val confirmed = (repository.confirm("rc1", input) as ApiResult.Success).value
        assertEquals(ReceiptStatus.Confirmed, confirmed.status)
        assertEquals("e1", confirmed.expense.id)

        val confirmBody = body(next("POST", "/api/v1/receipts/rc1/confirm"))
        assertEquals("245000", confirmBody["amount"]?.jsonPrimitive?.content)
        assertEquals("EQUAL", confirmBody["splitMode"]?.jsonPrimitive?.content)
        assertFalse("stayFrom" in confirmBody)

        val conflict = repository.confirm("rc1", input) as ApiResult.HttpError
        assertEquals(409, conflict.statusCode)
        assertEquals("Receipt already resolved", conflict.error?.message)

        val forbidden = repository.confirm("rc1", input) as ApiResult.HttpError
        assertEquals(403, forbidden.statusCode)
    }

    @Test
    fun cancelsReceiptAndHandlesConflict() = runBlocking<Unit> {
        enqueue("""{"id":"rc1","status":"CANCELLED","resolvedAt":"2026-12-15T12:05:00Z"}""")
        enqueue("""{"statusCode":409,"error":"Conflict","message":"Receipt already resolved"}""", 409)

        val cancelled = (repository.cancel("rc1") as ApiResult.Success).value
        assertEquals(ReceiptStatus.Cancelled, cancelled.status)
        assertNull((repository.cancel("rc1") as ApiResult.HttpError).error?.details)

        next("POST", "/api/v1/receipts/rc1/cancel")
        next("POST", "/api/v1/receipts/rc1/cancel")
    }

    private fun enqueue(body: String, status: Int = 200) = server.enqueue(
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body),
    )

    private fun next(method: String, path: String): RecordedRequest {
        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals(method, request.method)
        assertEquals(path, request.path)
        return request
    }

    private fun body(request: RecordedRequest): JsonObject = json.parseToJsonElement(request.body.readUtf8()).jsonObject
}
