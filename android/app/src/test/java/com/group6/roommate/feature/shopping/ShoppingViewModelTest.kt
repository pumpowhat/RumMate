package com.group6.roommate.feature.shopping

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.feature.chat.ChatRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class ShoppingViewModelTest {
    @get:Rule val server = MockWebServer()
    private val room = FakeRoom()

    @Before
    fun serveRoom() {
        server.dispatcher = room
    }

    @Test
    fun reloadAfterAnActionKeepsEveryLoadedPage() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { it.items.size == 20 && !it.loading }

        model.loadMore()
        model.await { it.items.size == 40 && !it.loadingMore }

        model.claim("s30")
        val state = model.await { state -> state.items.any { it.status == ShoppingStatus.CLAIMED } }

        assertEquals(40, state.items.size)
        assertEquals("s30", state.items.single { it.status == ShoppingStatus.CLAIMED }.id)
    }

    @Test
    fun loadsMoreThanTheServerLimitOverSeveralRequests() = runBlocking<Unit> {
        room.size = 130
        val model = viewModel(this)
        model.open("r1")
        for (expected in listOf(20, 40, 60, 80, 100, 120, 130)) {
            model.await { it.items.size == expected && !it.loading && !it.loadingMore }
            model.loadMore()
        }
        val state = model.await { it.items.size == 130 }

        assertNull(state.nextCursor)
        assertEquals(130, state.items.distinctBy(ShoppingItem::id).size)
    }

    @Test
    fun changingTheFilterDropsAPageThatIsStillLoading() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { it.items.size == 20 && !it.loading }

        room.unfilteredDelayMs = 400
        model.loadMore()
        delay(100)
        model.setFilter(ShoppingStatus.BOUGHT)
        model.await { it.items.isNotEmpty() && !it.loading }
        delay(600)

        val state = model.state.value
        assertTrue(state.items.all { it.status == ShoppingStatus.BOUGHT })
        assertFalse(state.loadingMore)
    }

    @Test
    fun aFailedAddKeepsTheSheetOpenWithItsError() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { it.items.size == 20 && !it.loading }

        room.failWrites = true
        var closed = false
        model.addItem("Túi rác") { closed = true }
        model.await { it.sheetError == ShoppingNotice.Failed && !it.busy }
        assertFalse(closed)

        model.clearSheetError()
        assertNull(model.state.value.sheetError)
    }

    private suspend fun ShoppingViewModel.await(ready: (ShoppingState) -> Boolean) =
        withTimeout(5_000) { state.first(ready) }

    /** Runs the model on the test's own thread, like the main thread in the app. */
    private fun viewModel(test: CoroutineScope): ShoppingViewModel {
        val json = Json { ignoreUnknownKeys = true }
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val call = ApiCall(json)
        val noTokens = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = emptyFlow()
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = error("Not used")
        }
        return ShoppingViewModel(
            ShoppingRepository(retrofit, call),
            ChatRepository(retrofit, call, json),
            TokenStore(noTokens),
            CoroutineScope(test.coroutineContext + SupervisorJob()),
        )
    }

    /** Pages like the server: `s0` is the newest item, every fifth one is bought, and the cursor is an offset. */
    private class FakeRoom : Dispatcher() {
        @Volatile var size = 45
        @Volatile var unfilteredDelayMs = 0L
        @Volatile var failWrites = false
        @Volatile private var claimed: Int? = null

        override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.method != "GET") {
                if (failWrites) return MockResponse().setResponseCode(500)
                val index = request.requestUrl!!.pathSegments.dropLast(1).last().drop(1).toInt()
                claimed = index
                return MockResponse().setBody(item(index))
            }
            val url = request.requestUrl!!
            val limit = url.queryParameter("limit")!!.toInt()
            if (limit > 100) return MockResponse().setResponseCode(400)
            val status = url.queryParameter("status")
            val from = url.queryParameter("cursor")?.toInt() ?: 0
            val matching = (0 until size).filter { status == null || status(it) == status }
            val page = matching.drop(from).take(limit)
            val next = (from + limit).takeIf { it < matching.size }?.let { "\"$it\"" }
            return MockResponse()
                .setBody("""{"items":[${page.joinToString(",", transform = ::item)}],"nextCursor":$next,"unboughtCount":1}""")
                .setHeadersDelay(if (status == null) unfilteredDelayMs else 0L, TimeUnit.MILLISECONDS)
        }

        private fun status(index: Int) = when {
            index == claimed -> "CLAIMED"
            index % 5 == 1 -> "BOUGHT"
            else -> "NEEDED"
        }

        private fun item(index: Int) =
            """{"id":"s$index","name":"Món $index","status":"${status(index)}","createdAt":"2026-12-26T10:00:00.000Z"}"""
    }
}
