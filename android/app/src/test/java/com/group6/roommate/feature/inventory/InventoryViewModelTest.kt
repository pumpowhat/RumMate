package com.group6.roommate.feature.inventory

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.room.RoomDirectoryCache
import com.group6.roommate.feature.room.RoomsRepository
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

class InventoryViewModelTest {
    @get:Rule val server = MockWebServer()
    private val fakeApi = FakeRoomServer()

    @Before
    fun setup() {
        server.dispatcher = fakeApi
    }

    @Test
    fun openLoadsInitialTabDataAndPreservesSelectedTabOnReopen() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1", initialTab = 1)
        val state = model.await { !it.loading }

        assertEquals(1, state.selectedTab)
        assertTrue(state.canManage)
        assertEquals("m1", state.myMemberId)
        assertEquals(1, state.lowStockCount)
        assertEquals(2, state.consumables.size)
        assertEquals(2, state.assets.size)
        assertEquals(1, state.loans.pendingApproval.size)
        assertEquals(1, state.loans.returnConfirmation.size)
        assertEquals(2, state.members.size)
        assertFalse(state.loadFailed)

        model.selectTab(0)
        model.open("r1", initialTab = 1)
        assertEquals(0, model.state.value.selectedTab)
    }

    @Test
    fun networkFailureSetsLoadFailedAndRetryRecovers() = runBlocking<Unit> {
        fakeApi.failAll = true
        val model = viewModel(this)
        model.open("r1")
        val failed = model.await { !it.loading }

        assertTrue(failed.loadFailed)
        assertTrue(failed.consumablesFailed)
        assertTrue(failed.assetsFailed)
        assertTrue(failed.consumables.isEmpty())
        assertTrue(failed.assets.isEmpty())

        fakeApi.failAll = false
        model.retry()
        val recovered = model.await { !it.loading && !it.loadFailed && it.consumables.size == 2 }
        assertEquals(2, recovered.assets.size)
        assertFalse(recovered.consumablesFailed)
        assertFalse(recovered.assetsFailed)
    }

    @Test
    fun recordMovementSendsSignedDeltaMaps409ToInsufficientStockAndEmitsLowStockNotice() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { !it.loading }

        // 409 maps to InsufficientStock ("Không đủ số lượng trong kho") and keeps sheet open
        fakeApi.overrideMovementError = 409 to "Not enough stock available"
        var closed = false
        model.recordMovement("i1", MovementMode.USE, 5.0, "dùng thử") { closed = true }
        val errState = model.await { !it.busy && it.sheetError != null }
        assertFalse(closed)
        assertEquals(InventoryNotice.InsufficientStock, errState.sheetError)
        assertEquals(R.string.inventory_error_insufficient_stock, errState.sheetError?.message)
        val errBody = Json.parseToJsonElement(fakeApi.lastBody!!).jsonObject
        assertEquals(-5.0, errBody["delta"]!!.jsonPrimitive.double, 0.0)
        assertEquals("dùng thử", errBody["note"]!!.jsonPrimitive.content)

        // 409 restock overflow maps to InvalidInput instead of InsufficientStock
        model.clearSheetError()
        fakeApi.overrideMovementError = 409 to "Stock quantity exceeds maximum limit"
        model.recordMovement("i1", MovementMode.RESTOCK, 999_999_999.0, null) { closed = true }
        val overflowState = model.await { !it.busy && it.sheetError != null }
        assertFalse(closed)
        assertEquals(InventoryNotice.InvalidInput, overflowState.sheetError)

        // Success with shoppingItemCreated emits LowStockAdded notice
        fakeApi.overrideMovementError = null
        fakeApi.movementShoppingItemCreated = true
        fakeApi.firstConsumableQty = 1.0
        model.recordMovement("i1", MovementMode.USE, 1.0, null) { closed = true }
        val notice = withTimeout(5_000) { model.notices.first() }
        assertEquals(InventoryNotice.LowStockAdded, notice)
        model.await { !it.busy && closed && it.consumables.first().quantity == 1.0 }

        // Restock sends positive delta
        closed = false
        fakeApi.movementShoppingItemCreated = false
        fakeApi.firstConsumableQty = 4.0
        model.recordMovement("i1", MovementMode.RESTOCK, 3.0, null) { closed = true }
        model.await { !it.busy && closed && it.consumables.first().quantity == 4.0 }
        val restockBody = Json.parseToJsonElement(fakeApi.lastBody!!).jsonObject
        assertEquals(3.0, restockBody["delta"]!!.jsonPrimitive.double, 0.0)
    }

    @Test
    fun consumableCrudAndHistoryPaginationWorkCorrectly() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { !it.loading }

        // Blank name/unit rejected without sending request
        fakeApi.requests.clear()
        var closed = false
        model.createConsumable("   ", "cuộn", 2.0, 1.0, null) { closed = true }
        model.createConsumable("Nước", " ", 2.0, 1.0, null) { closed = true }
        assertFalse(closed)
        assertTrue(fakeApi.requests.isEmpty())

        // Update sends explicit capacity: null and never sends quantity
        model.updateConsumable("i1", "Giấy lụa", "cuộn", 2.0, PatchField.Clear) { closed = true }
        model.await { !it.busy && closed }
        val patchBody = Json.parseToJsonElement(fakeApi.lastBody!!).jsonObject
        assertFalse(patchBody.containsKey("quantity"))
        assertEquals(JsonNull, patchBody["capacity"])
        assertEquals("Giấy lụa", patchBody["name"]!!.jsonPrimitive.content)

        // History pagination appends next page
        val item = model.state.value.consumables.first()
        model.openHistory(item)
        val page1 = model.await { !it.historyLoading && it.movements.size == 1 }
        assertEquals("c2", page1.movementsCursor)

        model.loadMoreHistory()
        val page2 = model.await { !it.historyLoadingMore && it.movements.size == 2 }
        assertNull(page2.movementsCursor)
        assertEquals(listOf("mv1", "mv2"), page2.movements.map(StockMovement::id))

        model.closeHistory()
        assertNull(model.state.value.historyItem)
    }

    @Test
    fun assetFilterCallsListAssetsWithExpectedOwnerAndConditionParams() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { !it.loading }

        model.setAssetFilter(AssetFilter.SHARED)
        model.await { !it.assetsLoading && it.assetFilter == AssetFilter.SHARED }
        assertTrue(fakeApi.requests.any { it.contains("/assets?owner=shared") })

        model.setAssetFilter(AssetFilter.MINE)
        model.await { !it.assetsLoading && it.assetFilter == AssetFilter.MINE }
        assertTrue(fakeApi.requests.any { it.contains("/assets?owner=me") })

        model.setAssetFilter(AssetFilter.REPAIR)
        model.await { !it.assetsLoading && it.assetFilter == AssetFilter.REPAIR }
        assertTrue(fakeApi.requests.any { it.contains("/assets?condition=REPAIR") })

        model.setAssetFilter(AssetFilter.ALL)
        model.await { !it.assetsLoading && it.assetFilter == AssetFilter.ALL }
        assertEquals("/api/v1/rooms/r1/assets", fakeApi.requests.last())
    }

    @Test
    fun slowReloadDoesNotOverwriteAssetsOfNewlySelectedFilter() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { !it.loading }

        val gate = CountDownLatch(1)
        fakeApi.held = Regex("/inventory$") to gate
        try {
            model.refresh()
            model.setAssetFilter(AssetFilter.SHARED)
            val filtered = model.await { !it.assetsLoading }
            assertTrue(filtered.refreshing)
            assertEquals(listOf("a1"), filtered.assets.map { it.id })
        } finally {
            gate.countDown()
        }

        val settled = model.await { !it.refreshing }
        assertEquals(AssetFilter.SHARED, settled.assetFilter)
        assertEquals(listOf("a1"), settled.assets.map { it.id })
    }

    @Test
    fun changingFilterDoesNotCancelLoanReload() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { !it.loading }

        val gate = CountDownLatch(1)
        fakeApi.held = Regex("/asset-loans$") to gate
        try {
            model.approveLoan("l1")
            model.await { !it.busy }
            model.setAssetFilter(AssetFilter.SHARED)
            model.await { !it.assetsLoading }
            assertEquals(1, model.state.value.loans.pendingApproval.size)
        } finally {
            gate.countDown()
        }
        model.await { it.loans.pendingApproval.isEmpty() }
    }

    @Test
    fun failedPullToRefreshKeepsDataAndSendsNotice() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { !it.loading }

        fakeApi.failAll = true
        model.refresh()
        assertEquals(InventoryNotice.LoadFailed, withTimeout(5_000) { model.notices.first() })
        assertFalse(model.state.value.refreshing)
        assertEquals(2, model.state.value.consumables.size)
    }

    @Test
    fun failedHistoryReloadStopsLoadMoreSpinner() = runBlocking<Unit> {
        val events = Channel<ChatEvent>(Channel.UNLIMITED)
        val tokens = TokenStore(InMemoryPreferences()).apply { save("access-1", "refresh-1") }
        val model = viewModel(this, tokens = tokens, eventSource = { _, _ -> events.receiveAsFlow() })
        model.open("r1")
        model.openHistory(model.await { !it.loading }.consumables.first())
        model.await { !it.historyLoading && it.movements.size == 1 }
        val listenJob = launch { model.listen("r1") }

        val gate = CountDownLatch(1)
        fakeApi.held = Regex("cursor=c2") to gate
        fakeApi.failFirstHistoryPage = true
        try {
            model.loadMoreHistory()
            assertTrue(model.state.value.historyLoadingMore)
            events.send(ChatEvent.InventoryChanged("r1", "i1"))
            val stopped = model.await { !it.historyLoadingMore }
            assertEquals(1, stopped.movements.size)
            assertFalse(stopped.historyFailed)
        } finally {
            gate.countDown()
        }

        events.send(ChatEvent.Disconnected(forbidden = true))
        events.close()
        withTimeout(5_000) { listenJob.join() }
    }

    @Test
    fun deleteAssetMaps409ToAssetOnLoanAndUpdateAssetHandlesOwnerConflict() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { !it.loading }

        fakeApi.overrideDeleteAssetError = 409 to "Cannot delete an asset currently on loan"
        var closed = false
        model.deleteAsset("a1") { closed = true }
        val deleteNotice = withTimeout(5_000) { model.notices.first() }
        assertTrue(closed)
        assertEquals(InventoryNotice.AssetOnLoan, deleteNotice)

        fakeApi.overridePatchAssetError = 409 to "Cannot change owner while asset is on loan"
        closed = false
        model.updateAsset(
            id = "a1",
            rawName = "Nồi cơm điện",
            ownerMemberId = PatchField.Set("m2"),
            location = PatchField.Clear,
            condition = AssetCondition.GOOD,
            photoUri = null,
            removePhoto = true,
            resolver = null,
        ) { closed = true }
        val errState = model.await { !it.busy && it.sheetError != null }
        assertFalse(closed)
        assertEquals(InventoryNotice.OwnerChangeOnLoan, errState.sheetError)
        val body = Json.parseToJsonElement(fakeApi.lastBody!!).jsonObject
        assertEquals(JsonNull, body["photoFileId"])
        assertEquals(JsonNull, body["location"])
        assertEquals("m2", body["ownerMemberId"]!!.jsonPrimitive.content)
    }

    @Test
    fun loanTransitionsReloadAndMap409422403Errors() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        model.await { !it.loading }

        // 422 on requestLoan -> CannotBorrowOwn (sheet stays open)
        fakeApi.overrideLoanError = 422 to "Cannot borrow your own asset"
        var closed = false
        model.requestLoan("a2", "2026-12-31") { closed = true }
        val ownErr = model.await { !it.busy && it.sheetError != null }
        assertFalse(closed)
        assertEquals(InventoryNotice.CannotBorrowOwn, ownErr.sheetError)

        // 409 "no longer pending" on approveLoan -> Conflict notice (not AlreadyLoaned)
        fakeApi.overrideLoanError = 409 to "Loan request is no longer pending"
        model.approveLoan("l1")
        assertEquals(InventoryNotice.Conflict, withTimeout(5_000) { model.notices.first() })

        // 409 "already on loan" on approveLoan -> AlreadyLoaned notice
        fakeApi.overrideLoanError = 409 to "Asset is already on loan"
        model.approveLoan("l1")
        assertEquals(InventoryNotice.AlreadyLoaned, withTimeout(5_000) { model.notices.first() })

        // 403 on declineLoan -> Forbidden notice
        fakeApi.overrideLoanError = 403 to "Forbidden"
        model.declineLoan("l1")
        assertEquals(InventoryNotice.Forbidden, withTimeout(5_000) { model.notices.first() })

        // Happy-path transitions hit every endpoint and reload loans
        fakeApi.overrideLoanError = null
        model.approveLoan("l1")
        model.await { !it.busy && it.loans.pendingApproval.isEmpty() }
        assertTrue(fakeApi.requests.any { it.endsWith("/asset-loans/l1/approve") })

        model.declineLoan("l4")
        model.await { !it.busy }
        assertTrue(fakeApi.requests.any { it.endsWith("/asset-loans/l4/decline") })

        model.returnLoan("l3")
        model.await { !it.busy && it.loans.myLoans.isEmpty() }
        assertTrue(fakeApi.requests.any { it.endsWith("/asset-loans/l3/return") })

        model.confirmReturnLoan("l2")
        model.await { !it.busy && it.loans.returnConfirmation.isEmpty() }
        assertTrue(fakeApi.requests.any { it.endsWith("/asset-loans/l2/confirm-return") })
    }

    @Test
    fun canManageFalseIsReflectedAndRealtimeEventsReloadInBackground() = runBlocking<Unit> {
        fakeApi.canManage = false
        val events = Channel<ChatEvent>(Channel.UNLIMITED)
        val tokens = TokenStore(InMemoryPreferences()).apply { save("access-1", "refresh-1") }
        val model = viewModel(this, tokens = tokens, eventSource = { _, _ -> events.receiveAsFlow() })
        model.open("r1")
        val initial = model.await { !it.loading }
        assertFalse(initial.canManage)

        model.openHistory(initial.consumables.first())
        model.await { !it.historyLoading && it.movements.size == 1 }

        val listenJob = launch { model.listen("r1") }

        fakeApi.firstConsumableQty = 8.0
        fakeApi.movementDeltaOnReload = 6.0
        events.send(ChatEvent.InventoryChanged("r1", "i1"))
        val afterInventory = model.await {
            it.consumables.first().quantity == 8.0 && it.movements.firstOrNull()?.delta == 6.0
        }
        assertEquals(8.0, afterInventory.consumables.first().quantity, 0.0)

        fakeApi.includePendingLoan = false
        events.send(ChatEvent.AssetChanged("r1", "a2", "l1"))
        model.await { it.loans.pendingApproval.isEmpty() }

        events.send(ChatEvent.Disconnected(forbidden = true))
        events.close()
        withTimeout(5_000) { listenJob.join() }
    }

    @Test
    fun parseNonNegativeQuantityHandlesValidAndInvalidInputs() {
        assertEquals(0.0, parseNonNegativeQuantity("0")!!, 0.0)
        assertEquals(2.5, parseNonNegativeQuantity("2,5")!!, 0.0)
        assertNull(parseNonNegativeQuantity(""))
        assertNull(parseNonNegativeQuantity("-1"))
        assertNull(parseNonNegativeQuantity("1.2345"))
        assertNull(parseNonNegativeQuantity("1000000000"))
    }

    private suspend fun InventoryViewModel.await(ready: (InventoryState) -> Boolean) =
        withTimeout(5_000) { state.first(ready) }

    private fun viewModel(
        test: CoroutineScope,
        tokens: TokenStore = TokenStore(InMemoryPreferences()),
        eventSource: ((String, String) -> Flow<ChatEvent>)? = null,
    ): InventoryViewModel {
        val json = Json { ignoreUnknownKeys = true }
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val call = ApiCall(json)
        val chat = ChatRepository(retrofit, call, json)
        val cache = RoomDirectoryCache(InMemoryPreferences(), tokens, json)
        return InventoryViewModel(
            inventory = InventoryRepository(retrofit, call, chat),
            rooms = RoomsRepository(retrofit, call, cache),
            chat = chat,
            tokens = tokens,
            scope = CoroutineScope(test.coroutineContext + SupervisorJob()),
            eventSource = eventSource ?: chat::events,
        )
    }

    private class InMemoryPreferences : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    private class FakeRoomServer : Dispatcher() {
        @Volatile var failAll = false
        @Volatile var canManage = true
        @Volatile var firstConsumableQty = 2.0
        @Volatile var movementDeltaOnReload = -1.0
        @Volatile var movementShoppingItemCreated = false
        @Volatile var includePendingLoan = true
        @Volatile var includeReturnConfirm = true
        @Volatile var includeMyLoan = true
        @Volatile var overrideMovementError: Pair<Int, String>? = null
        @Volatile var overrideDeleteAssetError: Pair<Int, String>? = null
        @Volatile var overridePatchAssetError: Pair<Int, String>? = null
        @Volatile var overrideLoanError: Pair<Int, String>? = null
        @Volatile var lastBody: String? = null
        @Volatile var failFirstHistoryPage = false
        /** Holds back GETs whose path and query match until the latch is released. */
        @Volatile var held: Pair<Regex, CountDownLatch>? = null
        val requests = CopyOnWriteArrayList<String>()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val url = request.requestUrl!!
            val pathWithQuery = url.encodedPath + (url.encodedQuery?.let { "?$it" }.orEmpty())
            requests += pathWithQuery
            if (request.method != "GET" && request.method != "DELETE") {
                lastBody = request.body.readUtf8()
            }
            if (failAll) return MockResponse().setResponseCode(500)

            val path = url.encodedPath
            held?.let { (pattern, latch) ->
                if (request.method == "GET" && pattern.containsMatchIn(pathWithQuery)) latch.await(5, TimeUnit.SECONDS)
            }
            return when {
                request.method == "GET" && path.endsWith("/inventory") -> MockResponse().setBody(
                    """
                    {
                      "items": [
                        {"id":"i1","name":"Giấy vệ sinh","unit":"cuộn","quantity":$firstConsumableQty,"minQuantity":3,"capacity":10,"isLowStock":${firstConsumableQty < 3.0},"fillRatio":${firstConsumableQty / 10.0},"createdAt":"2026-12-26T10:00:00.000Z"},
                        {"id":"i2","name":"Gas","unit":"%","quantity":70,"minQuantity":20,"capacity":100,"isLowStock":false,"fillRatio":0.7,"createdAt":"2026-12-26T10:00:00.000Z"}
                      ],
                      "lowStockCount": ${if (firstConsumableQty < 3.0) 1 else 0},
                      "canManage": $canManage,
                      "myMemberId": "m1"
                    }
                    """.trimIndent(),
                )
                request.method == "PATCH" && path.contains("/inventory/") -> MockResponse().setBody(
                    """{"id":"i1","name":"Giấy lụa","unit":"cuộn","quantity":$firstConsumableQty,"minQuantity":2,"capacity":null,"isLowStock":false,"fillRatio":null,"createdAt":"2026-12-26T10:00:00.000Z"}""",
                )
                request.method == "POST" && path.endsWith("/movements") -> {
                    overrideMovementError?.let { (code, msg) ->
                        return errorJson(code, msg)
                    }
                    MockResponse().setResponseCode(201).setBody(
                        """
                        {
                          "item": {"id":"i1","name":"Giấy vệ sinh","unit":"cuộn","quantity":$firstConsumableQty,"minQuantity":3,"capacity":10,"isLowStock":${firstConsumableQty < 3.0},"fillRatio":${firstConsumableQty / 10.0},"createdAt":"2026-12-26T10:00:00.000Z"},
                          "movement": {"id":"mv-new","itemId":"i1","delta":-1,"note":null,"shoppingItemId":null,"member":{"id":"m1","name":"Minh"},"createdAt":"2026-12-26T11:00:00.000Z"},
                          "shoppingItemCreated": $movementShoppingItemCreated
                        }
                        """.trimIndent(),
                    )
                }
                request.method == "GET" && path.endsWith("/movements") -> {
                    val cursor = url.queryParameter("cursor")
                    if (cursor == null && failFirstHistoryPage) return MockResponse().setResponseCode(500)
                    if (cursor == null) {
                        MockResponse().setBody(
                            """
                            {
                              "items": [{"id":"mv1","itemId":"i1","delta":$movementDeltaOnReload,"note":"Dùng","shoppingItemId":null,"member":{"id":"m1","name":"Minh"},"createdAt":"2026-12-26T11:00:00.000Z"}],
                              "nextCursor": "c2"
                            }
                            """.trimIndent(),
                        )
                    } else {
                        MockResponse().setBody(
                            """
                            {
                              "items": [{"id":"mv2","itemId":"i1","delta":6,"note":null,"shoppingItemId":"s1","member":{"id":"m2","name":"Huy"},"createdAt":"2026-12-25T11:00:00.000Z"}],
                              "nextCursor": null
                            }
                            """.trimIndent(),
                        )
                    }
                }
                request.method == "GET" && path.endsWith("/assets") && url.queryParameter("owner") == "shared" ->
                    MockResponse().setBody(
                        """
                        {
                          "items": [
                            {"id":"a1","name":"Nồi cơm điện","location":"kệ bếp","condition":"GOOD","owner":null,"canEdit":$canManage,"canBorrow":true,"createdAt":"2026-12-26T10:00:00.000Z"}
                          ],
                          "canManage": $canManage,
                          "myMemberId": "m1"
                        }
                        """.trimIndent(),
                    )
                request.method == "GET" && path.endsWith("/assets") -> MockResponse().setBody(
                    """
                    {
                      "items": [
                        {"id":"a1","name":"Nồi cơm điện","location":"kệ bếp","condition":"GOOD","owner":null,"canEdit":$canManage,"canBorrow":true,"createdAt":"2026-12-26T10:00:00.000Z"},
                        {"id":"a2","name":"Bàn ủi","location":"tủ đồ","condition":"NEEDS_REPAIR","owner":{"id":"m1","name":"Minh"},"canEdit":$canManage,"canBorrow":false,"createdAt":"2026-12-26T10:00:00.000Z"}
                      ],
                      "canManage": $canManage,
                      "myMemberId": "m1"
                    }
                    """.trimIndent(),
                )
                request.method == "DELETE" && path.contains("/assets/") -> {
                    overrideDeleteAssetError?.let { (code, msg) -> return errorJson(code, msg) }
                    MockResponse().setResponseCode(204)
                }
                request.method == "PATCH" && path.contains("/assets/") -> {
                    overridePatchAssetError?.let { (code, msg) -> return errorJson(code, msg) }
                    MockResponse().setBody(
                        """{"id":"a1","name":"Nồi cơm điện","location":null,"condition":"GOOD","owner":{"id":"m2","name":"Huy"},"canEdit":$canManage,"canBorrow":true,"createdAt":"2026-12-26T10:00:00.000Z"}""",
                    )
                }
                request.method == "POST" && path.endsWith("/loans") -> {
                    overrideLoanError?.let { (code, msg) -> return errorJson(code, msg) }
                    loanResponse("l-new", "PENDING")
                }
                request.method == "POST" && path.endsWith("/approve") -> {
                    overrideLoanError?.let { (code, msg) -> return errorJson(code, msg) }
                    includePendingLoan = false
                    loanResponse("l1", "BORROWED")
                }
                request.method == "POST" && path.endsWith("/decline") -> {
                    overrideLoanError?.let { (code, msg) -> return errorJson(code, msg) }
                    loanResponse("l4", "DECLINED")
                }
                request.method == "POST" && path.endsWith("/return") -> {
                    overrideLoanError?.let { (code, msg) -> return errorJson(code, msg) }
                    includeMyLoan = false
                    loanResponse("l3", "RETURN_PENDING")
                }
                request.method == "POST" && path.endsWith("/confirm-return") -> {
                    overrideLoanError?.let { (code, msg) -> return errorJson(code, msg) }
                    includeReturnConfirm = false
                    loanResponse("l2", "RETURNED")
                }
                request.method == "GET" && path.endsWith("/asset-loans") -> {
                    val pending = if (includePendingLoan) {
                        """[{"id":"l1","assetId":"a2","assetName":"Bàn ủi","borrower":{"id":"m2","name":"Huy"},"status":"PENDING","dueOn":"2026-12-31","requestedAt":"2026-12-26T10:00:00.000Z","canDecide":true}]"""
                    } else "[]"
                    val returns = if (includeReturnConfirm) {
                        """[{"id":"l2","assetId":"a1","assetName":"Nồi cơm điện","borrower":{"id":"m3","name":"Lan"},"status":"RETURN_PENDING","dueOn":"2026-12-30","requestedAt":"2026-12-25T10:00:00.000Z","canConfirmReturn":true}]"""
                    } else "[]"
                    val mine = if (includeMyLoan) {
                        """[{"id":"l3","assetId":"a3","assetName":"Máy sấy tóc","borrower":{"id":"m1","name":"Minh"},"status":"BORROWED","dueOn":"2026-12-31","requestedAt":"2026-12-24T10:00:00.000Z","canReturn":true}]"""
                    } else "[]"
                    MockResponse().setBody(
                        """{"pendingApproval":$pending,"returnConfirmation":$returns,"myLoans":$mine,"myMemberId":"m1","canManage":$canManage}""",
                    )
                }
                request.method == "GET" && path.endsWith("/members") -> MockResponse().setBody(
                    """
                    [
                      {"id":"m1","displayName":"Minh","role":"OWNER","joinedAt":"2026-12-01T00:00:00.000Z"},
                      {"id":"m2","displayName":"Huy","role":"MEMBER","joinedAt":"2026-12-02T00:00:00.000Z"}
                    ]
                    """.trimIndent(),
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        private fun loanResponse(id: String, status: String) = MockResponse().setBody(
            """{"id":"$id","assetId":"a1","assetName":"Nồi cơm điện","borrower":{"id":"m2","name":"Huy"},"status":"$status","dueOn":"2026-12-31","requestedAt":"2026-12-26T10:00:00.000Z"}""",
        )

        private fun errorJson(code: Int, message: String) = MockResponse()
            .setResponseCode(code)
            .setBody("""{"statusCode":$code,"error":"Error","message":"$message"}""")
    }
}
