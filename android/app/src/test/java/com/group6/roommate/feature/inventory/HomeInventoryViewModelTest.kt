package com.group6.roommate.feature.inventory

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class HomeInventoryViewModelTest {
    @get:Rule val server = MockWebServer()
    private val fakeApi = FakeInventoryServer()

    @Before
    fun setup() {
        server.dispatcher = fakeApi
    }

    @Test
    fun loadsConsumablesAssetsAndLoansInParallel() = runBlocking<Unit> {
        val model = viewModel(this)
        model.open("r1")
        val state = model.await { !it.loading }

        assertFalse(state.loadFailed)
        assertFalse(state.consumablesFailed)
        assertFalse(state.assetsFailed)
        assertEquals("m1", state.myMemberId)
        assertEquals(2, state.consumables.size)
        assertEquals("Giấy vệ sinh", state.consumables.first().name)
        assertEquals(2, state.assets.size)
        assertEquals(1, state.loans.pendingApproval.size)
        assertEquals(1, state.loans.returnConfirmation.size)
        assertEquals(1, state.loans.myLoans.size)
        assertEquals(
            listOf(
                LoanSummaryPart.PendingApprovalSingle("Huy", "Bàn ủi"),
                LoanSummaryPart.ReturnConfirmSingle("Lan", "Nồi cơm điện"),
                LoanSummaryPart.BorrowingSingle("Máy sấy tóc"),
            ),
            state.loanSummary,
        )
        assertTrue(fakeApi.requestedPaths.any { it.endsWith("/rooms/r1/inventory") })
        assertTrue(fakeApi.requestedPaths.any { it.endsWith("/rooms/r1/assets") })
        assertTrue(fakeApi.requestedPaths.any { it.endsWith("/rooms/r1/asset-loans") })
    }

    @Test
    fun buildHomeLoanSummaryHandlesSingleCountsSecondaryStatusesAndEmpty() {
        assertTrue(buildHomeLoanSummary(AssetLoansResponse()).isEmpty())

        val pendingAndBorrow = AssetLoansResponse(
            pendingApproval = listOf(loan("l1", "Bàn ủi", "Huy", AssetLoanStatus.PENDING)),
            myLoans = listOf(loan("l2", "Máy sấy tóc", "Minh", AssetLoanStatus.BORROWED)),
        )
        assertEquals(
            listOf(
                LoanSummaryPart.PendingApprovalSingle("Huy", "Bàn ủi"),
                LoanSummaryPart.BorrowingSingle("Máy sấy tóc"),
            ),
            buildHomeLoanSummary(pendingAndBorrow),
        )

        val returnConfirmOnly = AssetLoansResponse(
            returnConfirmation = listOf(loan("l3", "Bàn ủi", "Huy", AssetLoanStatus.RETURN_PENDING)),
        )
        assertEquals(
            listOf(LoanSummaryPart.ReturnConfirmSingle("Huy", "Bàn ủi")),
            buildHomeLoanSummary(returnConfirmOnly),
        )

        val multipleCounts = AssetLoansResponse(
            pendingApproval = listOf(
                loan("l1", "Bàn ủi", "Huy", AssetLoanStatus.PENDING),
                loan("l2", "Quạt", "Lan", AssetLoanStatus.PENDING),
            ),
            returnConfirmation = listOf(
                loan("l3", "Nồi cơm", "Huy", AssetLoanStatus.RETURN_PENDING),
                loan("l4", "Ấm đun", "Lan", AssetLoanStatus.RETURN_PENDING),
            ),
            myLoans = listOf(
                loan("l5", "Máy sấy", "Minh", AssetLoanStatus.BORROWED),
                loan("l6", "Sạc dự phòng", "Minh", AssetLoanStatus.BORROWED),
            ),
        )
        assertEquals(
            listOf(
                LoanSummaryPart.PendingApprovalCount(2),
                LoanSummaryPart.ReturnConfirmCount(2),
                LoanSummaryPart.BorrowingCount(2),
            ),
            buildHomeLoanSummary(multipleCounts),
        )

        val myReturnPending = AssetLoansResponse(
            myLoans = listOf(loan("l7", "Máy sấy tóc", "Minh", AssetLoanStatus.RETURN_PENDING)),
        )
        assertEquals(
            listOf(LoanSummaryPart.MyReturnPendingSingle("Máy sấy tóc")),
            buildHomeLoanSummary(myReturnPending),
        )

        val myPendingRequest = AssetLoansResponse(
            myLoans = listOf(loan("l8", "Bàn ủi", "Minh", AssetLoanStatus.PENDING)),
        )
        assertEquals(
            listOf(LoanSummaryPart.MyPendingSingle("Bàn ủi")),
            buildHomeLoanSummary(myPendingRequest),
        )
    }

    @Test
    fun handlesNetworkFailureGracefullyAndRecoversOnRetry() = runBlocking<Unit> {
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
        val recovered = model.await { !it.loading && !it.loadFailed && it.consumables.isNotEmpty() }

        assertEquals(2, recovered.consumables.size)
        assertEquals(2, recovered.assets.size)
        assertFalse(recovered.consumablesFailed)
        assertFalse(recovered.assetsFailed)
    }

    @Test
    fun partialFailureKeepsSuccessfulSectionVisibleAndRefreshesKeepSelectedSegment() = runBlocking<Unit> {
        fakeApi.failInventory = true
        val model = viewModel(this)
        model.open("r1")
        val state = model.await { !it.loading }

        assertTrue(state.consumablesFailed)
        assertFalse(state.assetsFailed)
        assertTrue(state.loadFailed)
        assertEquals(2, state.assets.size)

        model.selectSegment(1)
        assertEquals(1, model.state.value.selectedSegment)

        fakeApi.failInventory = false
        model.refresh()
        val refreshed = model.await { !it.refreshing && it.consumables.size == 2 }
        assertEquals(1, refreshed.selectedSegment)
        assertFalse(refreshed.loadFailed)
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
    fun listenReloadsOnInventoryAndAssetChangedEvents() = runBlocking<Unit> {
        val events = Channel<ChatEvent>(Channel.UNLIMITED)
        val tokens = TokenStore(InMemoryPreferences()).apply { save("access-1", "refresh-1") }
        val model = viewModel(this, tokens = tokens, eventSource = { _, _ -> events.receiveAsFlow() })
        model.open("r1")
        model.await { !it.loading && it.consumables.first().quantity == 2.0 }

        val listenJob = launch { model.listen("r1") }

        fakeApi.firstConsumableQty = 5.0
        events.send(ChatEvent.InventoryChanged("r1", "i1"))
        model.await { it.consumables.first().quantity == 5.0 }

        fakeApi.includePendingLoan = false
        events.send(ChatEvent.AssetChanged("r1", "a1", "l1"))
        val afterAssetChange = model.await { it.loans.pendingApproval.isEmpty() }
        assertEquals(2, afterAssetChange.loanSummary.size)

        events.send(ChatEvent.Disconnected(forbidden = true))
        events.close()
        withTimeout(5_000) { listenJob.join() }
    }

    @Test
    fun consumableFillFractionUsesApiRatioOrFallbackFormula() {
        val withRatio = InventoryItem("i1", "Giấy", "cuộn", 2.0, 3.0, 10.0, true, fillRatio = 0.2, createdAt = "t")
        assertEquals(0.2f, consumableFillFraction(withRatio), 0.0001f)

        val fallbackCapacity = InventoryItem("i5", "Dầu ăn", "lít", 0.5, 0.2, 2.0, false, fillRatio = null, createdAt = "t")
        assertEquals(0.25f, consumableFillFraction(fallbackCapacity), 0.0001f)

        val fallbackMin = InventoryItem("i2", "Nước", "bình", 3.0, 3.0, null, false, fillRatio = null, createdAt = "t")
        assertEquals(0.5f, consumableFillFraction(fallbackMin), 0.0001f)

        val fallbackSmallMin = InventoryItem("i6", "Gia vị", "kg", 0.25, 0.25, null, false, fillRatio = null, createdAt = "t")
        assertEquals(0.5f, consumableFillFraction(fallbackSmallMin), 0.0001f)

        val fallbackZeroMinPositive = InventoryItem("i3", "Muối", "gói", 1.0, 0.0, null, false, fillRatio = null, createdAt = "t")
        assertEquals(1f, consumableFillFraction(fallbackZeroMinPositive), 0.0001f)

        val fallbackZeroMinZero = InventoryItem("i4", "Muối", "gói", 0.0, 0.0, null, false, fillRatio = null, createdAt = "t")
        assertEquals(0f, consumableFillFraction(fallbackZeroMinZero), 0.0001f)
    }

    private suspend fun HomeInventoryViewModel.await(ready: (HomeInventoryState) -> Boolean) =
        withTimeout(5_000) { state.first(ready) }

    private fun viewModel(
        test: CoroutineScope,
        tokens: TokenStore = TokenStore(InMemoryPreferences()),
        eventSource: ((String, String) -> Flow<ChatEvent>)? = null,
    ): HomeInventoryViewModel {
        val json = Json { ignoreUnknownKeys = true }
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val call = ApiCall(json)
        val chat = ChatRepository(retrofit, call, json)
        return HomeInventoryViewModel(
            InventoryRepository(retrofit, call, chat),
            chat,
            tokens,
            CoroutineScope(test.coroutineContext + SupervisorJob()),
            eventSource ?: chat::events,
        )
    }

    private fun loan(
        id: String,
        assetName: String,
        borrowerName: String,
        status: AssetLoanStatus,
    ) = AssetLoan(
        id = id,
        assetId = "a-$id",
        assetName = assetName,
        borrower = AssetMember("m-$borrowerName", borrowerName),
        status = status,
        dueOn = "2026-12-31",
        requestedAt = "2026-12-26T10:00:00.000Z",
    )

    private class InMemoryPreferences : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    private class FakeInventoryServer : Dispatcher() {
        @Volatile var failAll = false
        @Volatile var failInventory = false
        @Volatile var firstConsumableQty = 2.0
        @Volatile var includePendingLoan = true
        val requestedPaths = java.util.concurrent.CopyOnWriteArrayList<String>()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.requestUrl?.encodedPath.orEmpty()
            requestedPaths += path
            if (failAll) return MockResponse().setResponseCode(500)

            return when {
                path.endsWith("/inventory") -> {
                    if (failInventory) return MockResponse().setResponseCode(500)
                    MockResponse().setBody(
                        """
                        {
                          "items": [
                            {"id":"i1","name":"Giấy vệ sinh","unit":"cuộn","quantity":$firstConsumableQty,"minQuantity":3,"capacity":10,"isLowStock":${firstConsumableQty < 3.0},"fillRatio":${firstConsumableQty / 10.0},"createdAt":"2026-12-26T10:00:00.000Z"},
                            {"id":"i2","name":"Gas","unit":"%","quantity":70,"minQuantity":20,"capacity":100,"isLowStock":false,"fillRatio":0.7,"createdAt":"2026-12-26T10:00:00.000Z"}
                          ],
                          "lowStockCount": ${if (firstConsumableQty < 3.0) 1 else 0},
                          "canManage": true,
                          "myMemberId": "m1"
                        }
                        """.trimIndent(),
                    )
                }
                path.endsWith("/assets") -> MockResponse().setBody(
                    """
                    {
                      "items": [
                        {"id":"a1","name":"Nồi cơm điện","location":"kệ bếp","condition":"GOOD","owner":null,"canEdit":true,"canBorrow":true,"createdAt":"2026-12-26T10:00:00.000Z"},
                        {"id":"a2","name":"Bàn ủi","location":"tủ đồ","condition":"NEEDS_REPAIR","owner":{"id":"m1","name":"Minh"},"canEdit":true,"canBorrow":false,"createdAt":"2026-12-26T10:00:00.000Z"}
                      ],
                      "canManage": true,
                      "myMemberId": "m1"
                    }
                    """.trimIndent(),
                )
                path.endsWith("/asset-loans") -> {
                    val pending = if (includePendingLoan) {
                        """[{"id":"l1","assetId":"a2","assetName":"Bàn ủi","borrower":{"id":"m2","name":"Huy"},"status":"PENDING","dueOn":"2026-12-31","requestedAt":"2026-12-26T10:00:00.000Z","canDecide":true}]"""
                    } else {
                        "[]"
                    }
                    MockResponse().setBody(
                        """
                        {
                          "pendingApproval": $pending,
                          "returnConfirmation": [
                            {"id":"l2","assetId":"a1","assetName":"Nồi cơm điện","borrower":{"id":"m3","name":"Lan"},"status":"RETURN_PENDING","dueOn":"2026-12-30","requestedAt":"2026-12-25T10:00:00.000Z","canConfirmReturn":true}
                          ],
                          "myLoans": [
                            {"id":"l3","assetId":"a3","assetName":"Máy sấy tóc","borrower":{"id":"m1","name":"Minh"},"status":"BORROWED","dueOn":"2026-12-31","requestedAt":"2026-12-24T10:00:00.000Z","canReturn":true}
                          ],
                          "myMemberId": "m1",
                          "canManage": true
                        }
                        """.trimIndent(),
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
    }
}
