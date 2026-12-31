package com.group6.roommate.feature.inventory

import android.content.ContentResolver
import android.net.Uri
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.chat.InvalidChatPhoto
import com.group6.roommate.feature.chat.readChatPhoto
import com.group6.roommate.feature.room.RoomMember
import com.group6.roommate.feature.room.RoomsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class AssetFilter(
    val owner: AssetOwnerFilter,
    val condition: AssetConditionFilter,
) {
    ALL(AssetOwnerFilter.ALL, AssetConditionFilter.ALL),
    SHARED(AssetOwnerFilter.SHARED, AssetConditionFilter.ALL),
    MINE(AssetOwnerFilter.ME, AssetConditionFilter.ALL),
    REPAIR(AssetOwnerFilter.ALL, AssetConditionFilter.REPAIR),
}

internal enum class MovementMode { USE, RESTOCK }

internal enum class InventoryNotice(@param:StringRes val message: Int) {
    InsufficientStock(R.string.inventory_error_insufficient_stock),
    AssetOnLoan(R.string.asset_error_on_loan),
    AlreadyLoaned(R.string.asset_error_already_loaned),
    AlreadyRequested(R.string.asset_error_already_requested),
    OwnerChangeOnLoan(R.string.asset_error_owner_change_on_loan),
    CannotBorrowOwn(R.string.inventory_error_cannot_borrow_own),
    PastDueDate(R.string.inventory_error_past_due_date),
    BorrowerInactive(R.string.inventory_error_borrower_inactive),
    LowStockAdded(R.string.inventory_low_stock_added_shopping),
    Forbidden(R.string.inventory_error_forbidden),
    NotFound(R.string.inventory_error_not_found),
    Conflict(R.string.inventory_error_conflict),
    InvalidInput(R.string.inventory_error_invalid_input),
    PhotoUploadFailed(R.string.inventory_error_photo_upload),
    LoadFailed(R.string.inventory_load_failed),
    Offline(R.string.inventory_offline),
    Generic(R.string.inventory_error_generic),
}

internal data class InventoryState(
    val selectedTab: Int = 0,
    val consumables: List<InventoryItem> = emptyList(),
    val lowStockCount: Int = 0,
    val assets: List<AssetItem> = emptyList(),
    val assetFilter: AssetFilter = AssetFilter.ALL,
    val loans: AssetLoansResponse = AssetLoansResponse(),
    val members: List<RoomMember> = emptyList(),
    val canManage: Boolean = false,
    val myMemberId: String = "",
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val assetsLoading: Boolean = false,
    val consumablesFailed: Boolean = false,
    val assetsFailed: Boolean = false,
    val loadFailed: Boolean = false,
    val busy: Boolean = false,
    val busyId: String? = null,
    /** Shown inside an open modal sheet, which would cover a snackbar. */
    val sheetError: InventoryNotice? = null,
    val historyItem: InventoryItem? = null,
    val movements: List<StockMovement> = emptyList(),
    val movementsCursor: String? = null,
    val historyLoading: Boolean = false,
    val historyLoadingMore: Boolean = false,
    val historyFailed: Boolean = false,
) {
    val pendingLoanActionsCount: Int
        get() = loans.pendingApproval.size + loans.returnConfirmation.size
}

private enum class ErrorContext {
    Default,
    RecordMovement,
    UpdateAsset,
    DeleteAsset,
    RequestLoan,
    ApproveLoan,
}

private val MaxQuantity = BigDecimal("999999999.999")

/** Parses a non-negative decimal quantity (`0 <= value <= 999_999_999.999`, at most 3 decimals). */
internal fun parseNonNegativeQuantity(raw: String): Double? {
    val normalized = raw.trim().replace(',', '.')
    if (normalized.isEmpty() || normalized == ".") return null
    val decimal = normalized.toBigDecimalOrNull() ?: return null
    if (decimal.compareTo(BigDecimal.ZERO) < 0 || decimal > MaxQuantity || decimal.scale() > 3) {
        return null
    }
    return decimal.toDouble().takeIf { it.isFinite() && it >= 0.0 }
}

@HiltViewModel
internal class InventoryViewModel(
    private val inventory: InventoryRepository,
    private val rooms: RoomsRepository,
    chat: ChatRepository,
    private val tokens: TokenStore,
    scope: CoroutineScope,
    private val eventSource: (String, String) -> Flow<ChatEvent> = chat::events,
    private val photoReader: suspend (ContentResolver, Uri) -> ByteArray = ::readChatPhoto,
) : ViewModel(scope) {
    @Inject constructor(
        inventory: InventoryRepository,
        rooms: RoomsRepository,
        chat: ChatRepository,
        tokens: TokenStore,
    ) : this(
        inventory,
        rooms,
        chat,
        tokens,
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

    private val mutable = MutableStateFlow(InventoryState())
    val state: StateFlow<InventoryState> = mutable.asStateFlow()

    private val _notices = Channel<InventoryNotice>(Channel.BUFFERED)
    val notices = _notices.receiveAsFlow()

    private var roomId: String? = null
    private var loadJob: Job? = null
    private var consumablesJob: Job? = null
    private var assetsJob: Job? = null
    private var loansJob: Job? = null
    private var historyJob: Job? = null

    fun open(room: String, initialTab: Int = 0) {
        if (roomId == room) {
            reloadAll(background = true)
            return
        }
        roomId = room
        mutable.value = InventoryState(
            selectedTab = initialTab.coerceIn(0, 1),
            loading = true,
        )
        reloadAll(background = false)
    }

    fun selectTab(tab: Int) {
        mutable.update { it.copy(selectedTab = tab.coerceIn(0, 1)) }
    }

    fun refresh() {
        if (roomId == null) return
        mutable.update { it.copy(refreshing = true, loadFailed = false) }
        reloadAll(background = true)
    }

    fun retry() = reloadAll(background = false)

    fun clearSheetError() = mutable.update { it.copy(sheetError = null) }

    fun createConsumable(
        rawName: String,
        rawUnit: String,
        quantity: Double,
        minQuantity: Double,
        capacity: Double?,
        onDone: () -> Unit,
    ) {
        val room = roomId ?: return
        val name = rawName.trim()
        val unit = rawUnit.trim()
        if (name.isEmpty() || unit.isEmpty() || mutable.value.busy) return
        if (!quantity.isFinite() || quantity < 0.0 || !minQuantity.isFinite() || minQuantity < 0.0) return
        if (capacity != null && (!capacity.isFinite() || capacity <= 0.0)) return

        mutable.update { it.copy(busy = true, sheetError = null) }
        viewModelScope.launch {
            when (val result = inventory.createInventory(room, name, unit, quantity, minQuantity, capacity)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false) }
                    onDone()
                    reloadConsumables()
                }
                else -> mutable.update {
                    it.copy(busy = false, sheetError = noticeFor(result, ErrorContext.Default))
                }
            }
        }
    }

    fun updateConsumable(
        id: String,
        rawName: String,
        rawUnit: String,
        minQuantity: Double,
        capacity: PatchField<Double>,
        onDone: () -> Unit,
    ) {
        val room = roomId ?: return
        val name = rawName.trim()
        val unit = rawUnit.trim()
        if (name.isEmpty() || unit.isEmpty() || mutable.value.busy) return
        if (!minQuantity.isFinite() || minQuantity < 0.0) return
        if (capacity is PatchField.Set && (!capacity.value.isFinite() || capacity.value <= 0.0)) return

        mutable.update { it.copy(busy = true, busyId = id, sheetError = null) }
        viewModelScope.launch {
            when (val result = inventory.updateInventory(room, id, name, unit, minQuantity, capacity)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyId = null) }
                    onDone()
                    reloadConsumables()
                }
                else -> {
                    val notice = noticeFor(result, ErrorContext.Default)
                    if (result is ApiResult.HttpError && result.statusCode == 404) {
                        mutable.update { it.copy(busy = false, busyId = null) }
                        onDone()
                        _notices.send(notice)
                        reloadConsumables()
                    } else {
                        mutable.update { it.copy(busy = false, busyId = null, sheetError = notice) }
                    }
                }
            }
        }
    }

    fun deleteConsumable(id: String, onDone: () -> Unit) {
        val room = roomId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, busyId = id) }
        viewModelScope.launch {
            when (val result = inventory.deleteInventory(room, id)) {
                is ApiResult.Success -> {
                    mutable.update { current ->
                        current.copy(
                            busy = false,
                            busyId = null,
                            historyItem = current.historyItem?.takeUnless { it.id == id },
                        )
                    }
                    onDone()
                    reloadConsumables()
                }
                else -> {
                    mutable.update { it.copy(busy = false, busyId = null) }
                    onDone()
                    _notices.send(noticeFor(result, ErrorContext.Default))
                    if (result is ApiResult.HttpError && result.statusCode == 404) {
                        reloadConsumables()
                    }
                }
            }
        }
    }

    fun recordMovement(
        itemId: String,
        mode: MovementMode,
        amount: Double,
        rawNote: String?,
        onDone: () -> Unit,
    ) {
        val room = roomId ?: return
        if (mutable.value.busy || !amount.isFinite() || amount <= 0.0) return
        val delta = if (mode == MovementMode.USE) -amount else amount
        val note = rawNote?.trim()?.takeIf { it.isNotEmpty() }

        mutable.update { it.copy(busy = true, busyId = itemId, sheetError = null) }
        viewModelScope.launch {
            when (val result = inventory.recordMovement(room, itemId, delta, note)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyId = null) }
                    onDone()
                    if (result.value.shoppingItemCreated) {
                        _notices.send(InventoryNotice.LowStockAdded)
                    }
                    reloadConsumables()
                    if (mutable.value.historyItem?.id == itemId) {
                        reloadHistory(itemId)
                    }
                }
                else -> {
                    val notice = noticeFor(result, ErrorContext.RecordMovement)
                    if (result is ApiResult.HttpError && result.statusCode == 404) {
                        mutable.update { it.copy(busy = false, busyId = null) }
                        onDone()
                        _notices.send(notice)
                        reloadConsumables()
                    } else {
                        mutable.update { it.copy(busy = false, busyId = null, sheetError = notice) }
                    }
                }
            }
        }
    }

    fun openHistory(item: InventoryItem) {
        val room = roomId ?: return
        historyJob?.cancel()
        mutable.update {
            it.copy(
                historyItem = item,
                movements = emptyList(),
                movementsCursor = null,
                historyLoading = true,
                historyLoadingMore = false,
                historyFailed = false,
            )
        }
        historyJob = viewModelScope.launch {
            when (val result = inventory.listMovements(room, item.id, cursor = null)) {
                is ApiResult.Success -> mutable.update {
                    it.copy(
                        movements = result.value.items,
                        movementsCursor = result.value.nextCursor,
                        historyLoading = false,
                        historyFailed = false,
                    )
                }
                else -> mutable.update {
                    it.copy(historyLoading = false, historyFailed = true)
                }
            }
        }
    }

    fun retryHistory() {
        mutable.value.historyItem?.let(::openHistory)
    }

    fun closeHistory() {
        historyJob?.cancel()
        mutable.update {
            it.copy(
                historyItem = null,
                movements = emptyList(),
                movementsCursor = null,
                historyLoading = false,
                historyLoadingMore = false,
                historyFailed = false,
            )
        }
    }

    fun loadMoreHistory() {
        val room = roomId ?: return
        val current = mutable.value
        val item = current.historyItem ?: return
        val cursor = current.movementsCursor ?: return
        if (current.historyLoading || current.historyLoadingMore) return

        historyJob?.cancel()
        mutable.update { it.copy(historyLoadingMore = true) }
        historyJob = viewModelScope.launch {
            when (val result = inventory.listMovements(room, item.id, cursor = cursor)) {
                is ApiResult.Success -> mutable.update { state ->
                    state.copy(
                        movements = (state.movements + result.value.items).distinctBy(StockMovement::id),
                        movementsCursor = result.value.nextCursor,
                        historyLoadingMore = false,
                        historyFailed = false,
                    )
                }
                else -> {
                    mutable.update { it.copy(historyLoadingMore = false) }
                    _notices.send(noticeFor(result, ErrorContext.Default))
                }
            }
        }
    }

    fun setAssetFilter(filter: AssetFilter) {
        if (mutable.value.assetFilter == filter) return
        mutable.update {
            it.copy(
                assetFilter = filter,
                assets = emptyList(),
                assetsLoading = true,
                assetsFailed = false,
            )
        }
        reloadAssets(showSpinner = true)
    }

    fun createAsset(
        rawName: String,
        ownerMemberId: String?,
        rawLocation: String?,
        condition: AssetCondition,
        photoUri: String?,
        resolver: ContentResolver?,
        onDone: () -> Unit,
    ) {
        val room = roomId ?: return
        val name = rawName.trim()
        if (name.isEmpty() || mutable.value.busy) return
        val location = rawLocation?.trim()?.takeIf { it.isNotEmpty() }

        mutable.update { it.copy(busy = true, sheetError = null) }
        viewModelScope.launch {
            val uploadedPhotoId = if (photoUri != null) {
                val uploaded = resolver?.let { uploadPhoto(room, it, photoUri.toUri()) }
                if (uploaded == null) {
                    mutable.update { it.copy(busy = false, sheetError = InventoryNotice.PhotoUploadFailed) }
                    return@launch
                }
                uploaded
            } else {
                null
            }

            when (
                val result = inventory.createAsset(
                    roomId = room,
                    name = name,
                    ownerMemberId = ownerMemberId,
                    photoFileId = uploadedPhotoId,
                    location = location,
                    condition = condition,
                )
            ) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false) }
                    onDone()
                    reloadAssetsAndLoans()
                }
                else -> mutable.update {
                    it.copy(busy = false, sheetError = noticeFor(result, ErrorContext.Default))
                }
            }
        }
    }

    fun updateAsset(
        id: String,
        rawName: String,
        ownerMemberId: PatchField<String>,
        location: PatchField<String>,
        condition: AssetCondition,
        photoUri: String?,
        removePhoto: Boolean,
        resolver: ContentResolver?,
        onDone: () -> Unit,
    ) {
        val room = roomId ?: return
        val name = rawName.trim()
        if (name.isEmpty() || mutable.value.busy) return

        mutable.update { it.copy(busy = true, busyId = id, sheetError = null) }
        viewModelScope.launch {
            val photoPatch = when {
                photoUri != null -> {
                    val uploaded = resolver?.let { uploadPhoto(room, it, photoUri.toUri()) }
                    if (uploaded == null) {
                        mutable.update {
                            it.copy(busy = false, busyId = null, sheetError = InventoryNotice.PhotoUploadFailed)
                        }
                        return@launch
                    }
                    PatchField.Set(uploaded)
                }
                removePhoto -> PatchField.Clear
                else -> PatchField.Unchanged
            }

            when (
                val result = inventory.updateAsset(
                    roomId = room,
                    id = id,
                    name = name,
                    ownerMemberId = ownerMemberId,
                    photoFileId = photoPatch,
                    location = location,
                    condition = condition,
                )
            ) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyId = null) }
                    onDone()
                    reloadAssetsAndLoans()
                }
                else -> {
                    val notice = noticeFor(result, ErrorContext.UpdateAsset)
                    if (result is ApiResult.HttpError && result.statusCode == 404) {
                        mutable.update { it.copy(busy = false, busyId = null) }
                        onDone()
                        _notices.send(notice)
                        reloadAssetsAndLoans()
                    } else {
                        mutable.update { it.copy(busy = false, busyId = null, sheetError = notice) }
                    }
                }
            }
        }
    }

    fun deleteAsset(id: String, onDone: () -> Unit) {
        val room = roomId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, busyId = id) }
        viewModelScope.launch {
            when (val result = inventory.deleteAsset(room, id)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyId = null) }
                    onDone()
                    reloadAssetsAndLoans()
                }
                else -> {
                    mutable.update { it.copy(busy = false, busyId = null) }
                    onDone()
                    _notices.send(noticeFor(result, ErrorContext.DeleteAsset))
                    if (result is ApiResult.HttpError && result.statusCode in setOf(404, 409)) {
                        reloadAssetsAndLoans()
                    }
                }
            }
        }
    }

    fun updateAssetCondition(assetId: String, condition: AssetCondition, onDone: () -> Unit) {
        val room = roomId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, busyId = assetId, sheetError = null) }
        viewModelScope.launch {
            when (val result = inventory.updateCondition(room, assetId, condition)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyId = null) }
                    onDone()
                    reloadAssets(showSpinner = false)
                }
                else -> {
                    val notice = noticeFor(result, ErrorContext.Default)
                    if (result is ApiResult.HttpError && result.statusCode == 404) {
                        mutable.update { it.copy(busy = false, busyId = null) }
                        onDone()
                        _notices.send(notice)
                        reloadAssetsAndLoans()
                    } else {
                        mutable.update { it.copy(busy = false, busyId = null, sheetError = notice) }
                    }
                }
            }
        }
    }

    fun requestLoan(assetId: String, dueOn: String, onDone: () -> Unit) {
        val room = roomId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, busyId = assetId, sheetError = null) }
        viewModelScope.launch {
            when (val result = inventory.requestLoan(room, assetId, dueOn)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyId = null) }
                    onDone()
                    reloadAssetsAndLoans()
                }
                else -> {
                    val notice = noticeFor(result, ErrorContext.RequestLoan)
                    if (result is ApiResult.HttpError && result.statusCode in setOf(404, 409)) {
                        mutable.update { it.copy(busy = false, busyId = null) }
                        onDone()
                        _notices.send(notice)
                        reloadAssetsAndLoans()
                    } else {
                        mutable.update { it.copy(busy = false, busyId = null, sheetError = notice) }
                    }
                }
            }
        }
    }

    fun approveLoan(loanId: String) = performLoanAction(loanId, ErrorContext.ApproveLoan) { room ->
        inventory.approveLoan(room, loanId)
    }

    fun declineLoan(loanId: String) = performLoanAction(loanId, ErrorContext.Default) { room ->
        inventory.declineLoan(room, loanId)
    }

    fun returnLoan(loanId: String) = performLoanAction(loanId, ErrorContext.Default) { room ->
        inventory.returnLoan(room, loanId)
    }

    fun confirmReturnLoan(loanId: String) = performLoanAction(loanId, ErrorContext.Default) { room ->
        inventory.confirmReturnLoan(room, loanId)
    }

    suspend fun listen(room: String) {
        val sessionId = tokens.current()?.id ?: return
        var retry = 1_000L
        while (true) {
            val session = tokens.current()?.takeIf { it.id == sessionId } ?: return
            var forbidden = false
            eventSource(room, session.accessToken).collect { event ->
                when (event) {
                    ChatEvent.Joined -> {
                        retry = 1_000L
                        reloadAll(background = true)
                    }
                    is ChatEvent.InventoryChanged -> {
                        reloadConsumables()
                        mutable.value.historyItem?.id?.takeIf { it == event.itemId }?.let(::reloadHistory)
                    }
                    is ChatEvent.AssetChanged -> {
                        reloadAssetsAndLoans()
                    }
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            if (forbidden) return
            delay(retry)
            retry = (retry * 2).coerceAtMost(16_000L)
        }
    }

    private fun performLoanAction(
        loanId: String,
        context: ErrorContext,
        call: suspend (String) -> ApiResult<AssetLoan>,
    ) {
        val room = roomId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, busyId = loanId) }
        viewModelScope.launch {
            when (val result = call(room)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyId = null) }
                    reloadAssetsAndLoans()
                }
                else -> {
                    mutable.update { it.copy(busy = false, busyId = null) }
                    _notices.send(noticeFor(result, context))
                    if (result is ApiResult.HttpError && result.statusCode in setOf(403, 404, 409, 422)) {
                        reloadAssetsAndLoans()
                    }
                }
            }
        }
    }

    private fun reloadAll(background: Boolean) {
        val room = roomId ?: return
        val filter = mutable.value.assetFilter
        if (!background) {
            mutable.update {
                it.copy(
                    loading = true,
                    consumablesFailed = false,
                    assetsFailed = false,
                    loadFailed = false,
                )
            }
        }
        loadJob?.cancel()
        consumablesJob?.cancel()
        assetsJob?.cancel()
        loansJob?.cancel()
        loadJob = viewModelScope.launch {
            val (invResult, assetsResult, loansResult, membersResult) = coroutineScope {
                val inv = async { inventory.listInventory(room) }
                val assets = async { inventory.listAssets(room, filter.owner, filter.condition) }
                val loans = async { inventory.listLoans(room) }
                val members = async { rooms.members(room) }
                LoadBundle(inv.await(), assets.await(), loans.await(), members.await())
            }
            val pulled = mutable.value.refreshing

            mutable.update { current ->
                val invBody = (invResult as? ApiResult.Success)?.value
                val assetsBody = (assetsResult as? ApiResult.Success)?.value
                val loansBody = (loansResult as? ApiResult.Success)?.value
                val membersBody = (membersResult as? ApiResult.Success)?.value

                val nextConsumables = invBody?.items ?: current.consumables
                val nextLowStock = invBody?.lowStockCount ?: current.lowStockCount
                // The filter may have changed while this was loading; its own reload owns the asset list then.
                val sameFilter = current.assetFilter == filter
                val nextAssets = assetsBody?.items?.takeIf { sameFilter } ?: current.assets
                val nextLoans = loansBody ?: current.loans
                val nextMembers = membersBody ?: current.members
                val nextCanManage = invBody?.canManage
                    ?: assetsBody?.canManage
                    ?: loansBody?.canManage
                    ?: current.canManage
                val nextMemberId = listOfNotNull(
                    invBody?.myMemberId,
                    assetsBody?.myMemberId,
                    loansBody?.myMemberId,
                ).firstOrNull { it.isNotEmpty() } ?: current.myMemberId

                val nextConsumablesFailed = invBody == null && nextConsumables.isEmpty()
                val nextAssetsFailed = if (sameFilter) {
                    assetsBody == null && nextAssets.isEmpty()
                } else {
                    current.assetsFailed
                }
                val updatedHistoryItem = current.historyItem?.let { open ->
                    nextConsumables.find { it.id == open.id } ?: open
                }

                current.copy(
                    consumables = nextConsumables,
                    lowStockCount = nextLowStock,
                    assets = nextAssets,
                    loans = nextLoans,
                    members = nextMembers,
                    canManage = nextCanManage,
                    myMemberId = nextMemberId,
                    historyItem = updatedHistoryItem,
                    loading = false,
                    refreshing = false,
                    assetsLoading = current.assetsLoading && !sameFilter,
                    consumablesFailed = nextConsumablesFailed,
                    assetsFailed = nextAssetsFailed,
                    loadFailed = nextConsumablesFailed || nextAssetsFailed,
                )
            }
            // Old data stays on screen, so a failed pull-to-refresh has to say so.
            if (pulled && listOf(invResult, assetsResult, loansResult).any { it !is ApiResult.Success }) {
                _notices.send(InventoryNotice.LoadFailed)
            }
        }
    }

    private fun reloadConsumables() {
        val room = roomId ?: return
        consumablesJob?.cancel()
        consumablesJob = viewModelScope.launch {
            val result = inventory.listInventory(room)
            val body = (result as? ApiResult.Success)?.value ?: return@launch
            mutable.update { current ->
                val updatedHistoryItem = current.historyItem?.let { open ->
                    body.items.find { it.id == open.id } ?: open
                }
                current.copy(
                    consumables = body.items,
                    lowStockCount = body.lowStockCount,
                    canManage = body.canManage,
                    myMemberId = body.myMemberId.ifEmpty { current.myMemberId },
                    historyItem = updatedHistoryItem,
                    consumablesFailed = false,
                )
            }
        }
    }

    private fun reloadAssetsAndLoans() {
        reloadAssets(showSpinner = false)
        reloadLoans()
    }

    private fun reloadAssets(showSpinner: Boolean) {
        val room = roomId ?: return
        val filter = mutable.value.assetFilter
        assetsJob?.cancel()
        assetsJob = viewModelScope.launch {
            val body = (inventory.listAssets(room, filter.owner, filter.condition) as? ApiResult.Success)?.value
            mutable.update { current ->
                val nextAssets = body?.items ?: current.assets
                current.copy(
                    assets = nextAssets,
                    canManage = body?.canManage ?: current.canManage,
                    myMemberId = body?.myMemberId?.ifEmpty { null } ?: current.myMemberId,
                    assetsLoading = false,
                    assetsFailed = body == null && (showSpinner || nextAssets.isEmpty()),
                )
            }
        }
    }

    /** Separate from [reloadAssets] so changing the filter never cancels a loan refresh. */
    private fun reloadLoans() {
        val room = roomId ?: return
        loansJob?.cancel()
        loansJob = viewModelScope.launch {
            val body = (inventory.listLoans(room) as? ApiResult.Success)?.value ?: return@launch
            mutable.update { current ->
                current.copy(
                    loans = body,
                    canManage = body.canManage,
                    myMemberId = body.myMemberId.ifEmpty { current.myMemberId },
                )
            }
        }
    }

    private fun reloadHistory(itemId: String) {
        val room = roomId ?: return
        historyJob?.cancel()
        historyJob = viewModelScope.launch {
            when (val result = inventory.listMovements(room, itemId, cursor = null)) {
                is ApiResult.Success -> mutable.update { current ->
                    if (current.historyItem?.id != itemId) return@update current
                    current.copy(
                        movements = result.value.items,
                        movementsCursor = result.value.nextCursor,
                        historyLoading = false,
                        historyLoadingMore = false,
                        historyFailed = false,
                    )
                }
                else -> mutable.update { current ->
                    if (current.historyItem?.id != itemId) return@update current
                    // This reload replaced any load in flight, so its spinners end here too.
                    current.copy(
                        historyLoading = false,
                        historyLoadingMore = false,
                        historyFailed = current.movements.isEmpty(),
                    )
                }
            }
        }
    }

    private suspend fun uploadPhoto(roomId: String, resolver: ContentResolver, uri: Uri): String? {
        val bytes = try {
            photoReader(resolver, uri)
        } catch (_: InvalidChatPhoto) {
            return null
        } catch (_: IOException) {
            return null
        }
        return when (val result = inventory.uploadPhoto(roomId, bytes)) {
            is ApiResult.Success -> result.value?.id
            else -> null
        }
    }

    private fun noticeFor(result: ApiResult<*>, context: ErrorContext): InventoryNotice =
        when (result) {
            is ApiResult.NetworkError -> InventoryNotice.Offline
            is ApiResult.HttpError -> {
                val msg = result.error?.message.orEmpty()
                when (result.statusCode) {
                    400 -> if (
                        context == ErrorContext.RequestLoan &&
                        (msg.contains("due", ignoreCase = true) ||
                            msg.contains("past", ignoreCase = true) ||
                            msg.contains("date", ignoreCase = true))
                    ) {
                        InventoryNotice.PastDueDate
                    } else {
                        InventoryNotice.InvalidInput
                    }
                    403 -> InventoryNotice.Forbidden
                    404 -> InventoryNotice.NotFound
                    409 -> when (context) {
                        ErrorContext.RecordMovement -> if (
                            msg.contains("exceeds", ignoreCase = true) || msg.contains("maximum", ignoreCase = true)
                        ) {
                            InventoryNotice.InvalidInput
                        } else {
                            InventoryNotice.InsufficientStock
                        }
                        ErrorContext.DeleteAsset -> InventoryNotice.AssetOnLoan
                        ErrorContext.UpdateAsset -> if (
                            msg.contains("owner", ignoreCase = true) || msg.contains("loan", ignoreCase = true)
                        ) {
                            InventoryNotice.OwnerChangeOnLoan
                        } else {
                            InventoryNotice.Conflict
                        }
                        ErrorContext.RequestLoan -> if (
                            msg.contains("pending", ignoreCase = true) ||
                            msg.contains("already requested", ignoreCase = true)
                        ) {
                            InventoryNotice.AlreadyRequested
                        } else {
                            InventoryNotice.AlreadyLoaned
                        }
                        ErrorContext.ApproveLoan -> when {
                            msg.contains("active", ignoreCase = true) && msg.contains("borrower", ignoreCase = true) ->
                                InventoryNotice.BorrowerInactive
                            msg.contains("no longer pending", ignoreCase = true) ->
                                InventoryNotice.Conflict
                            msg.contains("already", ignoreCase = true) ||
                                msg.contains("on loan", ignoreCase = true) ||
                                msg.contains("borrowed", ignoreCase = true) ->
                                InventoryNotice.AlreadyLoaned
                            else -> InventoryNotice.Conflict
                        }
                        ErrorContext.Default -> InventoryNotice.Conflict
                    }
                    422 -> when (context) {
                        ErrorContext.RequestLoan -> InventoryNotice.CannotBorrowOwn
                        ErrorContext.ApproveLoan -> when {
                            msg.contains("due", ignoreCase = true) ||
                                msg.contains("past", ignoreCase = true) ||
                                msg.contains("date", ignoreCase = true) -> InventoryNotice.PastDueDate
                            msg.contains("own", ignoreCase = true) -> InventoryNotice.CannotBorrowOwn
                            else -> InventoryNotice.InvalidInput
                        }
                        else -> InventoryNotice.InvalidInput
                    }
                    else -> InventoryNotice.Generic
                }
            }
            is ApiResult.Success -> InventoryNotice.Generic
        }

    private data class LoadBundle(
        val inventory: ApiResult<InventoryListResponse>,
        val assets: ApiResult<AssetListResponse>,
        val loans: ApiResult<AssetLoansResponse>,
        val members: ApiResult<List<RoomMember>>,
    )
}
