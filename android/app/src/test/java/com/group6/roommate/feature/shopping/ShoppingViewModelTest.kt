package com.group6.roommate.feature.shopping

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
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

    @Test
    fun markBoughtInputOmitsNullQuantityAndEncodesPresentQuantity() {
        val json = Json { ignoreUnknownKeys = true }
        val manual = json.parseToJsonElement(json.encodeToString(MarkBoughtInput(price = 45_000L))).jsonObject
        assertEquals(45_000L, manual["price"]?.jsonPrimitive?.long)
        assertFalse(manual.containsKey("quantity"))

        val explicitNull = json.parseToJsonElement(
            json.encodeToString(MarkBoughtInput(price = 45_000L, quantity = null)),
        ).jsonObject
        assertFalse(explicitNull.containsKey("quantity"))

        val lowStock = json.parseToJsonElement(
            json.encodeToString(MarkBoughtInput(price = 80_000L, quantity = 6.5)),
        ).jsonObject
        assertEquals(80_000L, lowStock["price"]?.jsonPrimitive?.long)
        assertEquals(6.5, lowStock["quantity"]!!.jsonPrimitive.double, 0.0)
    }

    @Test
    fun shoppingItemDecodesOptionalInventoryInfo() {
        val json = Json { ignoreUnknownKeys = true }
        val manual = json.decodeFromString<ShoppingItem>(
            """{"id":"s1","name":"Túi rác","status":"NEEDED","createdAt":"2026-12-26T10:00:00.000Z"}""",
        )
        assertEquals(ShoppingOrigin.MANUAL, manual.origin)
        assertNull(manual.inventory)

        val lowStock = json.decodeFromString<ShoppingItem>(
            """{"id":"s2","name":"Giấy vệ sinh","origin":"LOW_STOCK","status":"NEEDED","inventory":{"itemId":"i1","unit":"cuộn","quantity":2,"minQuantity":3,"capacity":10,"archived":false},"createdAt":"2026-12-26T10:00:00.000Z"}""",
        )
        assertEquals(ShoppingOrigin.LOW_STOCK, lowStock.origin)
        assertEquals("cuộn", lowStock.inventory?.unit)
        assertEquals(10.0, lowStock.inventory?.capacity)
        assertFalse(lowStock.inventory?.archived ?: true)
    }

    @Test
    fun markBoughtPassesQuantityWhenProvidedAndOmitsWhenNull() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { it.items.size == 20 && !it.loading }

        var closed = false
        model.markBought("s2", price = 50_000L, quantity = 8.0) { closed = true }
        model.await { !it.busy && closed }
        val lowStockBody = Json.parseToJsonElement(room.lastPostBody!!).jsonObject
        assertEquals(50_000L, lowStockBody["price"]?.jsonPrimitive?.long)
        assertEquals(8.0, lowStockBody["quantity"]!!.jsonPrimitive.double, 0.0)

        closed = false
        model.markBought("s3", price = 20_000L, quantity = null) { closed = true }
        model.await { !it.busy && closed }
        val manualBody = Json.parseToJsonElement(room.lastPostBody!!).jsonObject
        assertEquals(20_000L, manualBody["price"]?.jsonPrimitive?.long)
        assertFalse(manualBody.containsKey("quantity"))
    }

    @Test
    fun markBoughtRejectsNonPositiveQuantityAndMapsErrors() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { it.items.size == 20 && !it.loading }

        room.lastPostBody = null
        var closed = false
        model.markBought("s2", price = 50_000L, quantity = 0.0) { closed = true }
        model.markBought("s2", price = 50_000L, quantity = -2.0) { closed = true }
        delay(50)
        assertNull(room.lastPostBody)
        assertFalse(closed)

        room.postErrorCode = 400
        room.postErrorMessage = "Quantity is required for inventory items"
        model.markBought("s2", price = 50_000L, quantity = null) { closed = true }
        model.await { it.sheetError == ShoppingNotice.InvalidInput && !it.busy }
        assertFalse(closed)

        room.postErrorCode = 409
        room.postErrorMessage = "Item has already been bought"
        model.markBought("s2", price = 50_000L, quantity = 4.0) { closed = true }
        val notice = withTimeout(5_000) { model.notices.first() }
        assertEquals(ShoppingNotice.AlreadyBought, notice)
        assertTrue(closed)
    }

    @Test
    fun quantityInputHelpersHandleDecimalsAndRejectInvalidValues() {
        assertEquals("2.5", sanitizeQuantityInput("2,5"))
        assertEquals("12.345", sanitizeQuantityInput("12.3456.7"))
        assertEquals("123456789", sanitizeQuantityInput("1234567890"))
        assertEquals(2.5, parsePositiveQuantity("2,5"))
        assertNull(parsePositiveQuantity(""))
        assertNull(parsePositiveQuantity("."))
        assertNull(parsePositiveQuantity("0"))
        assertNull(parsePositiveQuantity("0.000"))
        assertNull(parsePositiveQuantity("-1"))
        assertNull(parsePositiveQuantity("1.2345"))
        assertNull(parsePositiveQuantity("1000000000"))
    }

    @Test
    fun listenReloadsWhenInventoryChangedEventArrives() = runBlocking<Unit> {
        val events = Channel<ChatEvent>(Channel.UNLIMITED)
        val tokens = TokenStore(InMemoryPreferences()).apply { save("access-1", "refresh-1") }
        room.size = 1
        room.lowStockQuantity = 2.0
        val model = viewModel(this, tokens = tokens, eventSource = { _, _ -> events.receiveAsFlow() })
        model.open("r1")
        model.await { it.items.singleOrNull()?.inventory?.quantity == 2.0 }

        val listenJob = launch { model.listen("r1") }

        room.lowStockQuantity = 1.0
        events.send(ChatEvent.InventoryChanged("r1", "i1"))
        val updated = model.await { it.items.singleOrNull()?.inventory?.quantity == 1.0 }
        assertEquals(1.0, updated.items.single().inventory?.quantity)

        events.send(ChatEvent.Disconnected(forbidden = true))
        events.close()
        withTimeout(5_000) { listenJob.join() }
    }

    private suspend fun ShoppingViewModel.await(ready: (ShoppingState) -> Boolean) =
        withTimeout(5_000) { state.first(ready) }

    /** Runs the model on the test's own thread, like the main thread in the app. */
    private fun viewModel(
        test: CoroutineScope,
        tokens: TokenStore = TokenStore(object : DataStore<Preferences> {
            override val data: Flow<Preferences> = emptyFlow()
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = error("Not used")
        }),
        eventSource: ((String, String) -> Flow<ChatEvent>)? = null,
    ): ShoppingViewModel {
        val json = Json { ignoreUnknownKeys = true }
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val call = ApiCall(json)
        val chat = ChatRepository(retrofit, call, json)
        return ShoppingViewModel(
            ShoppingRepository(retrofit, call),
            chat,
            tokens,
            CoroutineScope(test.coroutineContext + SupervisorJob()),
            eventSource ?: chat::events,
        )
    }

    private class InMemoryPreferences : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    /** Pages like the server: `s0` is the newest item, every fifth one is bought, and the cursor is an offset. */
    private class FakeRoom : Dispatcher() {
        @Volatile var size = 45
        @Volatile var unfilteredDelayMs = 0L
        @Volatile var failWrites = false
        @Volatile var postErrorCode: Int? = null
        @Volatile var postErrorMessage: String = "error"
        @Volatile var lastPostBody: String? = null
        @Volatile var lowStockQuantity: Double? = null
        @Volatile private var claimed: Int? = null

        override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.method != "GET") {
                if (request.path?.endsWith("/bought") == true) {
                    lastPostBody = request.body.readUtf8()
                }
                postErrorCode?.let { code ->
                    return MockResponse()
                        .setResponseCode(code)
                        .setBody("""{"statusCode":$code,"error":"Error","message":"$postErrorMessage"}""")
                }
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

        private fun item(index: Int): String {
            val inv = lowStockQuantity?.let {
                ""","origin":"LOW_STOCK","inventory":{"itemId":"i1","unit":"cuộn","quantity":$it,"minQuantity":3,"capacity":10,"archived":false}"""
            }.orEmpty()
            return """{"id":"s$index","name":"Món $index","status":"${status(index)}"$inv,"createdAt":"2026-12-26T10:00:00.000Z"}"""
        }
    }
}
