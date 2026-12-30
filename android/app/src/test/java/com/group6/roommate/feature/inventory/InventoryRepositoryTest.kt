package com.group6.roommate.feature.inventory

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.chat.ChatState
import com.group6.roommate.feature.chat.applyEvent
import com.group6.roommate.feature.notification.notificationRoute
import com.group6.roommate.ui.navigation.RmRoutes
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class InventoryRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }

    private fun repository(): InventoryRepository {
        val retrofit = Retrofit.Builder()
            .baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val call = ApiCall(json)
        return InventoryRepository(retrofit, call, ChatRepository(retrofit, call, json))
    }

    @Test
    fun updateInventoryBodyEncodesExplicitNullAndOmitsUntouchedAndQuantity() {
        val clearCapacity = buildUpdateInventoryBody(
            name = "Giấy vệ sinh",
            capacity = PatchField.Clear,
        )
        assertEquals("Giấy vệ sinh", clearCapacity["name"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, clearCapacity["capacity"])
        assertFalse(clearCapacity.containsKey("unit"))
        assertFalse(clearCapacity.containsKey("minQuantity"))
        assertFalse(clearCapacity.containsKey("quantity"))

        val setCapacity = buildUpdateInventoryBody(
            minQuantity = 3.0,
            capacity = PatchField.Set(12.5),
        )
        assertEquals(3.0, setCapacity["minQuantity"]!!.jsonPrimitive.double, 0.0)
        assertEquals(12.5, setCapacity["capacity"]!!.jsonPrimitive.double, 0.0)
        assertFalse(setCapacity.containsKey("name"))
        assertFalse(setCapacity.containsKey("quantity"))

        val untouched = buildUpdateInventoryBody(unit = "cuộn")
        assertEquals("cuộn", untouched["unit"]?.jsonPrimitive?.content)
        assertFalse(untouched.containsKey("capacity"))
        assertFalse(untouched.containsKey("quantity"))
    }

    @Test
    fun updateAssetBodyEncodesExplicitNullForClearedFieldsAndOmitsUntouched() {
        val cleared = buildUpdateAssetBody(
            ownerMemberId = PatchField.Clear,
            photoFileId = PatchField.Clear,
            location = PatchField.Clear,
        )
        assertEquals(JsonNull, cleared["ownerMemberId"])
        assertEquals(JsonNull, cleared["photoFileId"])
        assertEquals(JsonNull, cleared["location"])
        assertFalse(cleared.containsKey("name"))
        assertFalse(cleared.containsKey("condition"))

        val updated = buildUpdateAssetBody(
            name = "Bàn ủi",
            location = PatchField.Set("Tủ đồ"),
            condition = AssetCondition.WORN,
        )
        assertEquals("Bàn ủi", updated["name"]?.jsonPrimitive?.content)
        assertEquals("Tủ đồ", updated["location"]?.jsonPrimitive?.content)
        assertEquals("WORN", updated["condition"]?.jsonPrimitive?.content)
        assertFalse(updated.containsKey("ownerMemberId"))
        assertFalse(updated.containsKey("photoFileId"))
    }

    @Test
    fun patchInventoryAndAssetRequestsSerializeNullsOverHttp() = runBlocking {
        val repo = repository()
        server.enqueue(MockResponse().setBody(inventoryItemJson()))
        server.enqueue(MockResponse().setBody(assetItemJson()))

        val invResult = repo.updateInventory("r1", "i1", capacity = PatchField.Clear)
        assertTrue(invResult is ApiResult.Success)
        val invReq = server.takeRequest()
        assertEquals("PATCH", invReq.method)
        assertEquals("/api/v1/rooms/r1/inventory/i1", invReq.path)
        val invBody = json.parseToJsonElement(invReq.body.readUtf8()).jsonObject
        assertEquals(JsonNull, invBody["capacity"])
        assertFalse(invBody.containsKey("name"))
        assertFalse(invBody.containsKey("quantity"))

        val assetResult = repo.updateAsset(
            "r1",
            "a1",
            ownerMemberId = PatchField.Clear,
            location = PatchField.Set("Kệ bếp"),
        )
        assertTrue(assetResult is ApiResult.Success)
        val assetReq = server.takeRequest()
        assertEquals("PATCH", assetReq.method)
        assertEquals("/api/v1/rooms/r1/assets/a1", assetReq.path)
        val assetBody = json.parseToJsonElement(assetReq.body.readUtf8()).jsonObject
        assertEquals(JsonNull, assetBody["ownerMemberId"])
        assertEquals("Kệ bếp", assetBody["location"]?.jsonPrimitive?.content)
        assertFalse(assetBody.containsKey("photoFileId"))
    }

    @Test
    fun decodesInventoryMovementsAssetsAndLoansResponses() = runBlocking {
        val repo = repository()
        server.enqueue(
            MockResponse().setBody(
                """{"items":[${inventoryItemJson()}],"lowStockCount":1,"canManage":true,"myMemberId":"m1"}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"items":[{"id":"mv1","itemId":"i1","delta":6.0,"note":"Mua thêm","shoppingItemId":"s1","member":{"id":"m1","name":"Lan","avatarUrl":null},"createdAt":"2026-12-30T01:00:00.000Z"}],"nextCursor":"c2"}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"item":${inventoryItemJson()},"movement":{"id":"mv2","itemId":"i1","delta":-1.5,"note":null,"shoppingItemId":null,"member":{"id":"m1","name":"Lan"},"createdAt":"2026-12-30T02:00:00.000Z"},"shoppingItemCreated":true}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"items":[${assetItemJson()}],"canManage":false,"myMemberId":"m2"}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"pendingApproval":[${loanJson("PENDING")}],"returnConfirmation":[${loanJson("RETURN_PENDING")}],"myLoans":[${loanJson("BORROWED")}],"myMemberId":"m2","canManage":false}""",
            ),
        )

        val list = (repo.listInventory("r1") as ApiResult.Success).value
        assertEquals(1, list.lowStockCount)
        assertTrue(list.canManage)
        assertEquals("m1", list.myMemberId)
        assertTrue(list.items.single().isLowStock)
        assertEquals("/api/v1/rooms/r1/inventory", server.takeRequest().path)

        val movements = (repo.listMovements("r1", "i1", cursor = "c1", limit = 10) as ApiResult.Success).value
        assertEquals("s1", movements.items.single().shoppingItemId)
        assertEquals("c2", movements.nextCursor)
        val movReq = server.takeRequest()
        assertEquals("/api/v1/rooms/r1/inventory/i1/movements?cursor=c1&limit=10", movReq.path)

        val recorded = (repo.recordMovement("r1", "i1", delta = -1.5, note = null) as ApiResult.Success).value
        assertTrue(recorded.shoppingItemCreated)
        val recReq = server.takeRequest()
        assertEquals("POST", recReq.method)
        assertFalse(json.parseToJsonElement(recReq.body.readUtf8()).jsonObject.containsKey("note"))

        val assets = (repo.listAssets("r1", AssetOwnerFilter.SHARED, AssetConditionFilter.REPAIR) as ApiResult.Success).value
        assertEquals(AssetCondition.WORN, assets.items.single().condition)
        assertEquals("l1", assets.items.single().activeLoan?.id)
        assertEquals("/api/v1/rooms/r1/assets?owner=shared&condition=REPAIR", server.takeRequest().path)

        val loans = (repo.listLoans("r1") as ApiResult.Success).value
        assertEquals(AssetLoanStatus.PENDING, loans.pendingApproval.single().status)
        assertEquals(AssetLoanStatus.RETURN_PENDING, loans.returnConfirmation.single().status)
        assertEquals(AssetLoanStatus.BORROWED, loans.myLoans.single().status)
        assertEquals("/api/v1/rooms/r1/asset-loans", server.takeRequest().path)
    }

    @Test
    fun loanAndConditionMutationsHitExpectedPaths() = runBlocking {
        val repo = repository()
        server.enqueue(MockResponse().setBody(assetItemJson()))
        server.enqueue(MockResponse().setBody(loanJson("PENDING")))
        server.enqueue(MockResponse().setBody(loanJson("BORROWED")))
        server.enqueue(MockResponse().setBody(loanJson("DECLINED")))
        server.enqueue(MockResponse().setBody(loanJson("RETURN_PENDING")))
        server.enqueue(MockResponse().setBody(loanJson("RETURNED")))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(204))

        repo.updateCondition("r1", "a1", AssetCondition.BROKEN)
        val condReq = server.takeRequest()
        assertEquals("PATCH", condReq.method)
        assertEquals("/api/v1/rooms/r1/assets/a1/condition", condReq.path)
        assertEquals("BROKEN", json.parseToJsonElement(condReq.body.readUtf8()).jsonObject["condition"]?.jsonPrimitive?.content)

        repo.requestLoan("r1", "a1", "2027-01-05")
        val loanReq = server.takeRequest()
        assertEquals("POST", loanReq.method)
        assertEquals("/api/v1/rooms/r1/assets/a1/loans", loanReq.path)
        assertEquals("2027-01-05", json.parseToJsonElement(loanReq.body.readUtf8()).jsonObject["dueOn"]?.jsonPrimitive?.content)

        assertEquals(AssetLoanStatus.BORROWED, (repo.approveLoan("r1", "l1") as ApiResult.Success).value.status)
        assertEquals("/api/v1/rooms/r1/asset-loans/l1/approve", server.takeRequest().path)

        assertEquals(AssetLoanStatus.DECLINED, (repo.declineLoan("r1", "l1") as ApiResult.Success).value.status)
        assertEquals("/api/v1/rooms/r1/asset-loans/l1/decline", server.takeRequest().path)

        assertEquals(AssetLoanStatus.RETURN_PENDING, (repo.returnLoan("r1", "l1") as ApiResult.Success).value.status)
        assertEquals("/api/v1/rooms/r1/asset-loans/l1/return", server.takeRequest().path)

        assertEquals(AssetLoanStatus.RETURNED, (repo.confirmReturnLoan("r1", "l1") as ApiResult.Success).value.status)
        assertEquals("/api/v1/rooms/r1/asset-loans/l1/confirm-return", server.takeRequest().path)

        assertTrue(repo.deleteInventory("r1", "i1") is ApiResult.Success)
        val delInv = server.takeRequest()
        assertEquals("DELETE", delInv.method)
        assertEquals("/api/v1/rooms/r1/inventory/i1", delInv.path)

        assertTrue(repo.deleteAsset("r1", "a1") is ApiResult.Success)
        val delAsset = server.takeRequest()
        assertEquals("DELETE", delAsset.method)
        assertEquals("/api/v1/rooms/r1/assets/a1", delAsset.path)
    }

    @Test
    fun formatQuantityDropsTrailingZeros() {
        assertEquals("0", formatQuantity(0.0))
        assertEquals("0", formatQuantity(-0.0))
        assertEquals("2", formatQuantity(2.0))
        assertEquals("2.5", formatQuantity(2.5))
        assertEquals("1.25", formatQuantity(1.250))
    }

    @Test
    fun notificationRoutingAndChatEventsMapInventoryAndAssets() {
        assertEquals(RmRoutes.AssetLoans(initialTab = 0), notificationRoute("inventory.low_stock", emptyMap()))
        assertEquals(RmRoutes.AssetLoans(initialTab = 1), notificationRoute("asset.loan_requested", mapOf("assetId" to "a1")))
        assertEquals(RmRoutes.AssetLoans(initialTab = 1), notificationRoute("asset.loan_approved", emptyMap()))
        assertEquals(RmRoutes.AssetLoans(initialTab = 1), notificationRoute("asset.loan_declined", emptyMap()))
        assertEquals(RmRoutes.AssetLoans(initialTab = 1), notificationRoute("asset.return_requested", emptyMap()))
        assertEquals(RmRoutes.AssetLoans(initialTab = 1), notificationRoute("asset.return_confirmed", emptyMap()))

        val invEvent = json.decodeFromString<ChatEvent.InventoryChanged>("""{"roomId":"r1","itemId":"i1"}""")
        assertEquals(ChatEvent.InventoryChanged("r1", "i1"), invEvent)
        val assetEvent = json.decodeFromString<ChatEvent.AssetChanged>("""{"roomId":"r1","assetId":"a1","loanId":"l1"}""")
        assertEquals(ChatEvent.AssetChanged("r1", "a1", "l1"), assetEvent)
        val assetNoLoan = json.decodeFromString<ChatEvent.AssetChanged>("""{"roomId":"r1","assetId":"a1"}""")
        assertNull(assetNoLoan.loanId)

        val state = ChatState()
        assertSame(state, state.applyEvent(invEvent))
        assertSame(state, state.applyEvent(assetEvent))
    }

    private fun inventoryItemJson() =
        """{"id":"i1","name":"Giấy vệ sinh","unit":"cuộn","quantity":2.0,"minQuantity":3.0,"capacity":10.0,"isLowStock":true,"fillRatio":0.2,"createdAt":"2026-12-30T00:00:00.000Z"}"""

    private fun assetItemJson() =
        """{"id":"a1","name":"Bàn ủi","location":"Kệ bếp","condition":"WORN","photoFileId":null,"photoUrl":null,"owner":null,"activeLoan":{"id":"l1","status":"BORROWED","dueOn":"2027-01-05","isOverdue":false,"borrower":{"id":"m2","name":"Huy"}},"myPendingLoanId":null,"canEdit":true,"canBorrow":false,"createdAt":"2026-12-30T00:00:00.000Z"}"""

    private fun loanJson(status: String) =
        """{"id":"l1","assetId":"a1","assetName":"Bàn ủi","assetPhotoUrl":null,"assetLocation":"Kệ bếp","assetOwner":null,"borrower":{"id":"m2","name":"Huy"},"status":"$status","dueOn":"2027-01-05","isOverdue":false,"requestedAt":"2026-12-30T00:00:00.000Z","decidedAt":null,"returnRequestedAt":null,"returnedAt":null,"canDecide":true,"canReturn":false,"canConfirmReturn":false}"""
}
