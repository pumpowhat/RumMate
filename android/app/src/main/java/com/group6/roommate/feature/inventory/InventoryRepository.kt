package com.group6.roommate.feature.inventory

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.chat.UploadedChatPhoto
import java.io.IOException
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

internal const val InventoryMovementsPageSize = 20

/** Three-state wrapper for nullable PATCH fields so callers distinguish omit vs explicit JSON `null`. */
internal sealed interface PatchField<out T> {
    data object Unchanged : PatchField<Nothing>
    data class Set<T>(val value: T) : PatchField<T>
    data object Clear : PatchField<Nothing>
}

@Serializable
internal data class InventoryItem(
    val id: String,
    val name: String,
    val unit: String,
    val quantity: Double,
    val minQuantity: Double,
    val capacity: Double? = null,
    val isLowStock: Boolean = false,
    val fillRatio: Double? = null,
    val createdAt: String,
)

@Serializable
internal data class InventoryListResponse(
    val items: List<InventoryItem>,
    val lowStockCount: Int = 0,
    val canManage: Boolean = false,
    val myMemberId: String = "",
)

@Serializable
internal data class StockMovementMember(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
)

@Serializable
internal data class StockMovement(
    val id: String,
    val itemId: String,
    val delta: Double,
    val note: String? = null,
    val shoppingItemId: String? = null,
    val member: StockMovementMember,
    val createdAt: String,
)

@Serializable
internal data class StockMovementPage(
    val items: List<StockMovement>,
    val nextCursor: String? = null,
)

@Serializable
internal data class RecordMovementResponse(
    val item: InventoryItem,
    val movement: StockMovement,
    val shoppingItemCreated: Boolean = false,
)

@Serializable
internal enum class AssetCondition { GOOD, WORN, NEEDS_REPAIR, BROKEN }

internal enum class AssetOwnerFilter(val apiValue: String?) {
    ALL(null),
    SHARED("shared"),
    ME("me"),
}

internal enum class AssetConditionFilter(val apiValue: String?) {
    ALL(null),
    GOOD("GOOD"),
    WORN("WORN"),
    NEEDS_REPAIR("NEEDS_REPAIR"),
    BROKEN("BROKEN"),
    REPAIR("REPAIR"),
}

@Serializable
internal data class AssetMember(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
)

@Serializable
internal enum class AssetLoanStatus { PENDING, BORROWED, DECLINED, RETURN_PENDING, RETURNED }

@Serializable
internal data class AssetActiveLoan(
    val id: String,
    val status: AssetLoanStatus,
    val dueOn: String,
    val isOverdue: Boolean = false,
    val borrower: AssetMember,
)

@Serializable
internal data class AssetItem(
    val id: String,
    val name: String,
    val location: String? = null,
    val condition: AssetCondition = AssetCondition.GOOD,
    val photoFileId: String? = null,
    val photoUrl: String? = null,
    val owner: AssetMember? = null,
    val activeLoan: AssetActiveLoan? = null,
    val myPendingLoanId: String? = null,
    val canEdit: Boolean = false,
    val canBorrow: Boolean = false,
    val createdAt: String,
)

@Serializable
internal data class AssetListResponse(
    val items: List<AssetItem>,
    val canManage: Boolean = false,
    val myMemberId: String = "",
)

@Serializable
internal data class AssetLoan(
    val id: String,
    val assetId: String,
    val assetName: String,
    val assetPhotoUrl: String? = null,
    val assetLocation: String? = null,
    val assetOwner: AssetMember? = null,
    val borrower: AssetMember,
    val status: AssetLoanStatus,
    val dueOn: String,
    val isOverdue: Boolean = false,
    val requestedAt: String,
    val decidedAt: String? = null,
    val returnRequestedAt: String? = null,
    val returnedAt: String? = null,
    val canDecide: Boolean = false,
    val canReturn: Boolean = false,
    val canConfirmReturn: Boolean = false,
)

@Serializable
internal data class AssetLoansResponse(
    val pendingApproval: List<AssetLoan> = emptyList(),
    val returnConfirmation: List<AssetLoan> = emptyList(),
    val myLoans: List<AssetLoan> = emptyList(),
    val myMemberId: String = "",
    val canManage: Boolean = false,
)

@Serializable
private data class CreateInventoryInput(
    val name: String,
    val unit: String,
    val quantity: Double,
    val minQuantity: Double,
    val capacity: Double? = null,
)

@Serializable
private data class RecordMovementInput(
    val delta: Double,
    val note: String? = null,
)

@Serializable
private data class CreateAssetInput(
    val name: String,
    val ownerMemberId: String? = null,
    val photoFileId: String? = null,
    val location: String? = null,
    val condition: AssetCondition = AssetCondition.GOOD,
)

@Serializable
private data class UpdateConditionInput(val condition: AssetCondition)

@Serializable
private data class RequestLoanInput(val dueOn: String)

/** Builds an explicit PATCH payload for `/inventory/{id}` so `capacity: null` is sent and `quantity` never is. */
internal fun buildUpdateInventoryBody(
    name: String? = null,
    unit: String? = null,
    minQuantity: Double? = null,
    capacity: PatchField<Double> = PatchField.Unchanged,
): JsonObject = buildJsonObject {
    name?.let { put("name", JsonPrimitive(it)) }
    unit?.let { put("unit", JsonPrimitive(it)) }
    minQuantity?.let { put("minQuantity", JsonPrimitive(it)) }
    when (capacity) {
        PatchField.Unchanged -> Unit
        PatchField.Clear -> put("capacity", JsonNull)
        is PatchField.Set -> put("capacity", JsonPrimitive(capacity.value))
    }
}

/** Builds an explicit PATCH payload for `/assets/{id}` so cleared nullable fields encode as JSON `null`. */
internal fun buildUpdateAssetBody(
    name: String? = null,
    ownerMemberId: PatchField<String> = PatchField.Unchanged,
    photoFileId: PatchField<String> = PatchField.Unchanged,
    location: PatchField<String> = PatchField.Unchanged,
    condition: AssetCondition? = null,
): JsonObject = buildJsonObject {
    name?.let { put("name", JsonPrimitive(it)) }
    when (ownerMemberId) {
        PatchField.Unchanged -> Unit
        PatchField.Clear -> put("ownerMemberId", JsonNull)
        is PatchField.Set -> put("ownerMemberId", JsonPrimitive(ownerMemberId.value))
    }
    when (photoFileId) {
        PatchField.Unchanged -> Unit
        PatchField.Clear -> put("photoFileId", JsonNull)
        is PatchField.Set -> put("photoFileId", JsonPrimitive(photoFileId.value))
    }
    when (location) {
        PatchField.Unchanged -> Unit
        PatchField.Clear -> put("location", JsonNull)
        is PatchField.Set -> put("location", JsonPrimitive(location.value))
    }
    condition?.let { put("condition", JsonPrimitive(it.name)) }
}

/** Formats stock quantities without trailing `.0` (e.g. `2.0` -> `"2"`, `2.5` -> `"2.5"`). */
internal fun formatQuantity(value: Double): String {
    if (!value.isFinite() || value == 0.0) return "0"
    return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
}

private const val InventoryRoute = "rooms/{roomId}/inventory"
private const val InventoryItemRoute = "$InventoryRoute/{id}"
private const val AssetsRoute = "rooms/{roomId}/assets"
private const val AssetItemRoute = "$AssetsRoute/{id}"
private const val AssetLoansRoute = "rooms/{roomId}/asset-loans"
private const val AssetLoanItemRoute = "$AssetLoansRoute/{id}"

private interface InventoryApi {
    @GET(InventoryRoute)
    suspend fun listInventory(@Path("roomId") roomId: String): Response<InventoryListResponse>

    @POST(InventoryRoute)
    suspend fun createInventory(
        @Path("roomId") roomId: String,
        @Body input: CreateInventoryInput,
    ): Response<InventoryItem>

    @PATCH(InventoryItemRoute)
    suspend fun updateInventory(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body body: JsonObject,
    ): Response<InventoryItem>

    @DELETE(InventoryItemRoute)
    suspend fun deleteInventory(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<Unit>

    @GET("$InventoryItemRoute/movements")
    suspend fun listMovements(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Query("cursor") cursor: String?,
        @Query("limit") limit: Int,
    ): Response<StockMovementPage>

    @POST("$InventoryItemRoute/movements")
    suspend fun recordMovement(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: RecordMovementInput,
    ): Response<RecordMovementResponse>

    @GET(AssetsRoute)
    suspend fun listAssets(
        @Path("roomId") roomId: String,
        @Query("owner") owner: String?,
        @Query("condition") condition: String?,
    ): Response<AssetListResponse>

    @POST(AssetsRoute)
    suspend fun createAsset(
        @Path("roomId") roomId: String,
        @Body input: CreateAssetInput,
    ): Response<AssetItem>

    @PATCH(AssetItemRoute)
    suspend fun updateAsset(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body body: JsonObject,
    ): Response<AssetItem>

    @DELETE(AssetItemRoute)
    suspend fun deleteAsset(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<Unit>

    @PATCH("$AssetItemRoute/condition")
    suspend fun updateCondition(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: UpdateConditionInput,
    ): Response<AssetItem>

    @POST("$AssetItemRoute/loans")
    suspend fun requestLoan(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
        @Body input: RequestLoanInput,
    ): Response<AssetLoan>

    @GET(AssetLoansRoute)
    suspend fun listLoans(@Path("roomId") roomId: String): Response<AssetLoansResponse>

    @POST("$AssetLoanItemRoute/approve")
    suspend fun approveLoan(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<AssetLoan>

    @POST("$AssetLoanItemRoute/decline")
    suspend fun declineLoan(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<AssetLoan>

    @POST("$AssetLoanItemRoute/return")
    suspend fun returnLoan(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<AssetLoan>

    @POST("$AssetLoanItemRoute/confirm-return")
    suspend fun confirmReturnLoan(
        @Path("roomId") roomId: String,
        @Path("id") id: String,
    ): Response<AssetLoan>
}

internal class InventoryRepository @Inject constructor(
    retrofit: Retrofit,
    private val call: ApiCall,
    private val roomPhotos: ChatRepository,
) {
    private val api = retrofit.create(InventoryApi::class.java)

    suspend fun listInventory(roomId: String): ApiResult<InventoryListResponse> =
        required { api.listInventory(roomId) }

    suspend fun createInventory(
        roomId: String,
        name: String,
        unit: String,
        quantity: Double,
        minQuantity: Double,
        capacity: Double? = null,
    ): ApiResult<InventoryItem> = required {
        api.createInventory(roomId, CreateInventoryInput(name, unit, quantity, minQuantity, capacity))
    }

    suspend fun updateInventory(
        roomId: String,
        id: String,
        name: String? = null,
        unit: String? = null,
        minQuantity: Double? = null,
        capacity: PatchField<Double> = PatchField.Unchanged,
    ): ApiResult<InventoryItem> = required {
        api.updateInventory(roomId, id, buildUpdateInventoryBody(name, unit, minQuantity, capacity))
    }

    suspend fun deleteInventory(roomId: String, id: String): ApiResult<Unit?> =
        call { api.deleteInventory(roomId, id) }

    suspend fun listMovements(
        roomId: String,
        itemId: String,
        cursor: String? = null,
        limit: Int = InventoryMovementsPageSize,
    ): ApiResult<StockMovementPage> = required { api.listMovements(roomId, itemId, cursor, limit) }

    suspend fun recordMovement(
        roomId: String,
        itemId: String,
        delta: Double,
        note: String? = null,
    ): ApiResult<RecordMovementResponse> = required {
        api.recordMovement(roomId, itemId, RecordMovementInput(delta, note))
    }

    suspend fun listAssets(
        roomId: String,
        owner: AssetOwnerFilter = AssetOwnerFilter.ALL,
        condition: AssetConditionFilter = AssetConditionFilter.ALL,
    ): ApiResult<AssetListResponse> = required {
        api.listAssets(roomId, owner.apiValue, condition.apiValue)
    }

    suspend fun createAsset(
        roomId: String,
        name: String,
        ownerMemberId: String? = null,
        photoFileId: String? = null,
        location: String? = null,
        condition: AssetCondition = AssetCondition.GOOD,
    ): ApiResult<AssetItem> = required {
        api.createAsset(roomId, CreateAssetInput(name, ownerMemberId, photoFileId, location, condition))
    }

    suspend fun updateAsset(
        roomId: String,
        id: String,
        name: String? = null,
        ownerMemberId: PatchField<String> = PatchField.Unchanged,
        photoFileId: PatchField<String> = PatchField.Unchanged,
        location: PatchField<String> = PatchField.Unchanged,
        condition: AssetCondition? = null,
    ): ApiResult<AssetItem> = required {
        api.updateAsset(roomId, id, buildUpdateAssetBody(name, ownerMemberId, photoFileId, location, condition))
    }

    suspend fun deleteAsset(roomId: String, id: String): ApiResult<Unit?> =
        call { api.deleteAsset(roomId, id) }

    suspend fun updateCondition(
        roomId: String,
        assetId: String,
        condition: AssetCondition,
    ): ApiResult<AssetItem> = required {
        api.updateCondition(roomId, assetId, UpdateConditionInput(condition))
    }

    suspend fun requestLoan(
        roomId: String,
        assetId: String,
        dueOn: String,
    ): ApiResult<AssetLoan> = required { api.requestLoan(roomId, assetId, RequestLoanInput(dueOn)) }

    suspend fun listLoans(roomId: String): ApiResult<AssetLoansResponse> =
        required { api.listLoans(roomId) }

    suspend fun approveLoan(roomId: String, loanId: String): ApiResult<AssetLoan> =
        required { api.approveLoan(roomId, loanId) }

    suspend fun declineLoan(roomId: String, loanId: String): ApiResult<AssetLoan> =
        required { api.declineLoan(roomId, loanId) }

    suspend fun returnLoan(roomId: String, loanId: String): ApiResult<AssetLoan> =
        required { api.returnLoan(roomId, loanId) }

    suspend fun confirmReturnLoan(roomId: String, loanId: String): ApiResult<AssetLoan> =
        required { api.confirmReturnLoan(roomId, loanId) }

    suspend fun uploadPhoto(roomId: String, bytes: ByteArray): ApiResult<UploadedChatPhoto?> =
        roomPhotos.upload(roomId, bytes) {}

    private suspend fun <T : Any> required(request: suspend () -> Response<T>): ApiResult<T> =
        when (val result = call(request)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty inventory API response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
