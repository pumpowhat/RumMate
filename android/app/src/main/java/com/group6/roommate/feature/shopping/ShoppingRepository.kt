package com.group6.roommate.feature.shopping

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.ExpenseDetail
import com.group6.roommate.feature.expense.SplitMemberInput
import com.group6.roommate.feature.expense.SplitMode
import javax.inject.Inject
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

internal const val ShoppingPageSize = 20

/** The largest `limit` the server accepts. */
private const val ShoppingMaxPageSize = 100

@Serializable
internal enum class ShoppingStatus { NEEDED, CLAIMED, BOUGHT }

@Serializable
internal enum class ShoppingOrigin { MANUAL, LOW_STOCK }

@Serializable
internal data class ShoppingMember(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
)

@Serializable
internal data class ShoppingInventoryInfo(
    val itemId: String,
    val unit: String,
    val quantity: Double,
    val minQuantity: Double,
    val capacity: Double? = null,
    val archived: Boolean = false,
)

@Serializable
internal data class ShoppingItem(
    val id: String,
    val name: String,
    val origin: ShoppingOrigin = ShoppingOrigin.MANUAL,
    val status: ShoppingStatus,
    val addedBy: ShoppingMember? = null,
    val claimedBy: ShoppingMember? = null,
    val boughtBy: ShoppingMember? = null,
    val boughtAt: String? = null,
    val price: Long? = null,
    val expenseId: String? = null,
    val inventory: ShoppingInventoryInfo? = null,
    val createdAt: String,
    val canDelete: Boolean = false,
    val canCreateExpense: Boolean = false,
)

@Serializable
internal data class ShoppingListPage(
    val items: List<ShoppingItem>,
    val nextCursor: String? = null,
    val unboughtCount: Int = 0,
    val myMemberId: String = "",
    val isOwner: Boolean = false,
    val canCreateExpense: Boolean = false,
)

@Serializable
internal data class CreateShoppingItemInput(val name: String)

@Serializable
internal data class MarkBoughtInput(
    val price: Long,
    val quantity: Double? = null,
)

@Serializable
internal data class ShoppingExpenseInput(
    val splitMode: SplitMode,
    val splits: List<SplitMemberInput>? = null,
    val stayFrom: String? = null,
    val stayTo: String? = null,
    val spentOn: String? = null,
    val title: String? = null,
    val note: String? = null,
)

private interface ShoppingApi {
    @GET("rooms/{roomId}/shopping-items")
    suspend fun list(
        @Path("roomId") roomId: String,
        @Query("status") status: String? = null,
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int = ShoppingPageSize,
    ): Response<ShoppingListPage>

    @POST("rooms/{roomId}/shopping-items")
    suspend fun create(
        @Path("roomId") roomId: String,
        @Body input: CreateShoppingItemInput,
    ): Response<ShoppingItem>

    @DELETE("rooms/{roomId}/shopping-items/{id}")
    suspend fun delete(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<Unit>

    @POST("rooms/{roomId}/shopping-items/{id}/claim")
    suspend fun claim(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<ShoppingItem>

    @DELETE("rooms/{roomId}/shopping-items/{id}/claim")
    suspend fun unclaim(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<ShoppingItem>

    @POST("rooms/{roomId}/shopping-items/{id}/bought")
    suspend fun markBought(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: MarkBoughtInput,
    ): Response<ShoppingItem>

    @POST("rooms/{roomId}/shopping-items/{id}/expense")
    suspend fun createExpense(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: ShoppingExpenseInput,
    ): Response<ExpenseDetail>
}

internal class ShoppingRepository @Inject constructor(
    retrofit: Retrofit,
    private val call: ApiCall,
) {
    private val api = retrofit.create(ShoppingApi::class.java)

    suspend fun list(
        roomId: String,
        status: ShoppingStatus? = null,
        cursor: String? = null,
        limit: Int = ShoppingPageSize,
    ) = call { api.list(roomId, status?.name, cursor, limit) }

    /** The newest [count] items as one page, over several requests when [count] is above the server's limit. */
    suspend fun listNewest(roomId: String, status: ShoppingStatus?, count: Int): ApiResult<ShoppingListPage?> {
        val items = mutableListOf<ShoppingItem>()
        var cursor: String? = null
        while (true) {
            val limit = (count - items.size).coerceIn(1, ShoppingMaxPageSize)
            val result = list(roomId, status, cursor, limit)
            val page = (result as? ApiResult.Success)?.value ?: return result
            items += page.items
            cursor = page.nextCursor
            if (cursor == null || items.size >= count) {
                return ApiResult.Success(page.copy(items = items.distinctBy(ShoppingItem::id)))
            }
        }
    }

    suspend fun create(roomId: String, name: String) =
        call { api.create(roomId, CreateShoppingItemInput(name)) }

    suspend fun delete(roomId: String, id: String) =
        call { api.delete(roomId, id) }

    suspend fun claim(roomId: String, id: String) =
        call { api.claim(roomId, id) }

    suspend fun unclaim(roomId: String, id: String) =
        call { api.unclaim(roomId, id) }

    suspend fun markBought(roomId: String, id: String, price: Long, quantity: Double? = null) =
        call { api.markBought(roomId, id, MarkBoughtInput(price, quantity)) }

    suspend fun createExpense(roomId: String, id: String, input: ShoppingExpenseInput) =
        call { api.createExpense(roomId, id, input) }
}
