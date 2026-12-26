package com.group6.roommate.feature.shopping

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.SplitMode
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

class ShoppingRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val shopping by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        ShoppingRepository(retrofit, ApiCall(json))
    }

    @Test
    fun listsCreatesClaimsMarksBoughtAndDeletes() = runBlocking<Unit> {
        val itemJson = """{"id":"s1","name":"Túi rác","origin":"MANUAL","status":"NEEDED","addedBy":{"id":"m1","name":"An"},"claimedBy":null,"boughtBy":null,"boughtAt":null,"price":null,"expenseId":null,"createdAt":"2026-12-25T10:00:00.000Z","canDelete":true,"canCreateExpense":false}"""
        val claimedJson = """{"id":"s1","name":"Túi rác","origin":"MANUAL","status":"CLAIMED","addedBy":{"id":"m1","name":"An"},"claimedBy":{"id":"m2","name":"Bình"},"boughtBy":null,"boughtAt":null,"price":null,"expenseId":null,"createdAt":"2026-12-25T10:00:00.000Z","canDelete":true,"canCreateExpense":false}"""
        val boughtJson = """{"id":"s1","name":"Túi rác","origin":"MANUAL","status":"BOUGHT","addedBy":{"id":"m1","name":"An"},"claimedBy":{"id":"m2","name":"Bình"},"boughtBy":{"id":"m2","name":"Bình"},"boughtAt":"2026-12-25T11:00:00.000Z","price":45000,"expenseId":null,"createdAt":"2026-12-25T10:00:00.000Z","canDelete":false,"canCreateExpense":true}"""

        server.enqueue(MockResponse().setBody("""{"items":[$itemJson],"nextCursor":null,"unboughtCount":1,"myMemberId":"m1","isOwner":true,"canCreateExpense":true}"""))
        server.enqueue(MockResponse().setResponseCode(201).setBody(itemJson))
        server.enqueue(MockResponse().setBody(claimedJson))
        server.enqueue(MockResponse().setBody(itemJson))
        server.enqueue(MockResponse().setBody(boughtJson))
        server.enqueue(MockResponse().setResponseCode(204))

        val listResult = shopping.list("r1", ShoppingStatus.NEEDED) as ApiResult.Success
        val listPage = checkNotNull(listResult.value)
        assertEquals(1, listPage.unboughtCount)
        assertEquals("Túi rác", listPage.items.single().name)
        assertTrue(listPage.items.single().canDelete)

        shopping.create("r1", "Túi rác")
        val claimed = checkNotNull((shopping.claim("r1", "s1") as ApiResult.Success).value)
        assertEquals(ShoppingStatus.CLAIMED, claimed.status)
        assertEquals("Bình", claimed.claimedBy?.name)

        shopping.unclaim("r1", "s1")
        val bought = checkNotNull((shopping.markBought("r1", "s1", 45_000) as ApiResult.Success).value)
        assertEquals(ShoppingStatus.BOUGHT, bought.status)
        assertEquals(45_000L, bought.price)
        assertTrue(bought.canCreateExpense)

        assertTrue(shopping.delete("r1", "s1") is ApiResult.Success)

        assertEquals("/api/v1/rooms/r1/shopping-items?status=NEEDED&limit=20", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        val postReq = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", postReq.method)
        assertEquals("""{"name":"Túi rác"}""", postReq.body.readUtf8())
        assertEquals("/api/v1/rooms/r1/shopping-items/s1/claim", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        val unclaimReq = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("DELETE", unclaimReq.method)
        assertEquals("/api/v1/rooms/r1/shopping-items/s1/claim", unclaimReq.path)
        val boughtReq = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", boughtReq.method)
        assertEquals("""{"price":45000}""", boughtReq.body.readUtf8())
        val deleteReq = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("DELETE", deleteReq.method)
        assertEquals("/api/v1/rooms/r1/shopping-items/s1", deleteReq.path)
    }

    @Test
    fun surfacesClaimConflictAndCreatesExpense() = runBlocking<Unit> {
        server.enqueue(
            MockResponse().setResponseCode(409)
                .setBody("""{"statusCode":409,"error":"Conflict","message":"Item is already claimed by another member"}"""),
        )
        server.enqueue(
            MockResponse().setResponseCode(201).setBody(
                """{"id":"e1","title":"Túi rác","amount":45000,"category":"HOUSEHOLD","spentOn":"2026-12-25","splitMode":"EQUAL","payer":{"memberId":"m2","displayName":"Bình"},"myShare":15000,"createdByMemberId":"m1","splits":[{"memberId":"m1","displayName":"An","share":15000}],"source":"SHOPPING"}""",
            ),
        )

        val conflict = shopping.claim("r1", "s1") as ApiResult.HttpError
        assertEquals(409, conflict.statusCode)
        assertEquals("Item is already claimed by another member", conflict.error?.message)

        val exp = checkNotNull(
            (
                shopping.createExpense(
                    "r1",
                    "s1",
                    ShoppingExpenseInput(splitMode = SplitMode.Equal, title = "Túi rác"),
                ) as ApiResult.Success
                ).value,
        )
        assertEquals("e1", exp.id)
        assertEquals("SHOPPING", exp.source)
        assertEquals(45_000L, exp.amount)
        assertFalse(exp.splits.isEmpty())

        server.takeRequest(2, TimeUnit.SECONDS)
        val expReq = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", expReq.method)
        assertEquals("/api/v1/rooms/r1/shopping-items/s1/expense", expReq.path)
        assertTrue("\"splitMode\":\"EQUAL\"" in expReq.body.readUtf8())
    }
}
