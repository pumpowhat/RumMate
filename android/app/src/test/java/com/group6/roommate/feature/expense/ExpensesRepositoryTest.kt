package com.group6.roommate.feature.expense

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class ExpensesRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val repository by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType())).build()
        ExpensesRepository(retrofit, ApiCall(json))
    }

    private val detail = """
        {"id":"e1","roomId":"r1","title":"Tiền điện T11","amount":900000,"category":"UTILITIES",
         "spentOn":"2026-11-30","splitMode":"DAYS","source":"MANUAL",
         "payer":{"memberId":"m1","displayName":"Nghĩa","avatarUrl":null},"myShare":300000,
         "receiptFileId":null,"createdAt":"2026-12-01T00:00:00Z","createdByMemberId":"m1",
         "stayFrom":"2026-11-01","stayTo":"2026-11-30","note":null,"updatedAt":"2026-12-01T00:00:00Z",
         "splits":[{"memberId":"m1","displayName":"Nghĩa","avatarUrl":null,"share":300000,"weight":30}]}
    """.trimIndent()

    @Test
    fun findsTheSignedInMemberInTheRoster() = runBlocking<Unit> {
        // `me` and `members` run at the same time, so answer by path, not by order.
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.path) {
                "/api/v1/me" -> jsonResponse("""{"id":"u2","email":"b@example.test"}""")
                "/api/v1/rooms/r1/members" -> jsonResponse(
                    """[{"id":"m1","userId":"u1","displayName":"A","role":"OWNER","permissions":[]},
                        {"id":"m2","userId":"u2","displayName":"B","role":"MEMBER","permissions":["expense.create"]}]""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        val roster = (repository.roster("r1") as ApiResult.Success).value
        assertEquals("m2", roster.myMemberId)
        assertEquals("B", roster.me?.displayName)
    }

    @Test
    fun pagesTheListAndReadsTheDetail() = runBlocking<Unit> {
        enqueue("""{"items":[{"id":"e1","title":"Bách Hóa Xanh","amount":312000,"category":"FOOD","spentOn":"2026-12-08",
            "splitMode":"EQUAL","source":"MANUAL","payer":{"memberId":"m1","displayName":"Huy","avatarUrl":null},
            "myShare":78000,"receiptFileId":null,"createdAt":"2026-12-08T03:00:00Z"}],"nextCursor":"next"}""")
        enqueue(detail)

        val page = (repository.list("r1", "c1") as ApiResult.Success).value
        assertEquals("next", page.nextCursor)
        assertEquals(78_000L, page.items.single().myShare)
        val expense = (repository.get("r1", "e1") as ApiResult.Success).value
        assertEquals(30.0, expense.splits.single().weight)
        assertEquals("2026-11-01", expense.stayFrom)

        next("GET", "/api/v1/rooms/r1/expenses?cursor=c1&limit=20")
        next("GET", "/api/v1/rooms/r1/expenses/e1")
    }

    @Test
    fun sendsTheWholeExpenseAndClearsTheNoteWithNull() = runBlocking<Unit> {
        enqueue(detail, 201)
        enqueue(detail)
        val input = ExpenseInput(
            title = "Bách Hóa Xanh",
            amount = 300_000,
            category = ExpenseCategory.Food,
            spentOn = "2026-12-08",
            payerMemberId = "m1",
            splitMode = SplitMode.Percent,
            members = listOf(SplitMemberInput("m1", 50.0), SplitMemberInput("m2", 50.0)),
            note = null,
        )
        repository.create("r1", input)
        repository.update("r1", "e1", input)

        val created = body(next("POST", "/api/v1/rooms/r1/expenses"))
        assertEquals("PERCENT", created["splitMode"]?.jsonPrimitive?.content)
        assertEquals("FOOD", created["category"]?.jsonPrimitive?.content)
        // Only DAYS sends a stay range; the server rejects stayFrom: null.
        assertFalse("stayFrom" in created)
        assertFalse("receiptFileId" in created)
        val updated = body(next("PATCH", "/api/v1/rooms/r1/expenses/e1"))
        assertEquals(JsonNull, updated["note"])
        assertTrue("members" in updated && "amount" in updated)
    }

    @Test
    fun previewsTheSplitAndDeletes() = runBlocking<Unit> {
        enqueue("""{"amount":100,"splitMode":"EQUAL","shares":[{"memberId":"m1","share":34,"weight":null},
            {"memberId":"m2","share":33,"weight":null},{"memberId":"m3","share":33,"weight":null}]}""")
        server.enqueue(MockResponse().setResponseCode(204))
        enqueue("""{"statusCode":409,"error":"Conflict","message":"The expense involves a member who has left the room"}""", 409)

        val preview = repository.preview("r1", PreviewInput(100, SplitMode.Equal, listOf(SplitMemberInput("m1"))))
        assertEquals(listOf(34L, 33L, 33L), (preview as ApiResult.Success).value.shares.map { it.share })
        assertTrue(repository.delete("r1", "e1") is ApiResult.Success)
        val conflict = repository.delete("r1", "e2")
        assertEquals(R.string.expense_error_member_left, expenseError(conflict).id)

        next("POST", "/api/v1/rooms/r1/expenses/preview-split")
        next("DELETE", "/api/v1/rooms/r1/expenses/e1")
    }

    private fun jsonResponse(body: String, status: Int = 200) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private fun enqueue(body: String, status: Int = 200) = server.enqueue(jsonResponse(body, status))

    private fun next(method: String, path: String): RecordedRequest {
        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals(method, request.method)
        assertEquals(path, request.path)
        return request
    }

    private fun body(request: RecordedRequest): JsonObject = json.parseToJsonElement(request.body.readUtf8()).jsonObject
}
