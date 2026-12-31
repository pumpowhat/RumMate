package com.group6.roommate.feature.inventory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import dagger.hilt.android.lifecycle.HiltViewModel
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

internal sealed interface LoanSummaryPart {
    data class PendingApprovalSingle(val borrowerName: String, val assetName: String) : LoanSummaryPart
    data class PendingApprovalCount(val count: Int) : LoanSummaryPart
    data class ReturnConfirmSingle(val borrowerName: String, val assetName: String) : LoanSummaryPart
    data class ReturnConfirmCount(val count: Int) : LoanSummaryPart
    data class BorrowingSingle(val assetName: String) : LoanSummaryPart
    data class BorrowingCount(val count: Int) : LoanSummaryPart
    data class MyReturnPendingSingle(val assetName: String) : LoanSummaryPart
    data class MyReturnPendingCount(val count: Int) : LoanSummaryPart
    data class MyPendingSingle(val assetName: String) : LoanSummaryPart
    data class MyPendingCount(val count: Int) : LoanSummaryPart
}

internal data class HomeInventoryState(
    val consumables: List<InventoryItem> = emptyList(),
    val assets: List<AssetItem> = emptyList(),
    val loans: AssetLoansResponse = AssetLoansResponse(),
    val loanSummary: List<LoanSummaryPart> = emptyList(),
    val myMemberId: String = "",
    val selectedSegment: Int = 0,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val consumablesFailed: Boolean = false,
    val assetsFailed: Boolean = false,
    val loadFailed: Boolean = false,
)

/** Derives concise summary items for the Home tab "Tài sản & mượn đồ" entry row. */
internal fun buildHomeLoanSummary(loans: AssetLoansResponse): List<LoanSummaryPart> = buildList {
    when (loans.pendingApproval.size) {
        0 -> Unit
        1 -> {
            val request = loans.pendingApproval.first()
            add(LoanSummaryPart.PendingApprovalSingle(request.borrower.name, request.assetName))
        }
        else -> add(LoanSummaryPart.PendingApprovalCount(loans.pendingApproval.size))
    }

    when (loans.returnConfirmation.size) {
        0 -> Unit
        1 -> {
            val returning = loans.returnConfirmation.first()
            add(LoanSummaryPart.ReturnConfirmSingle(returning.borrower.name, returning.assetName))
        }
        else -> add(LoanSummaryPart.ReturnConfirmCount(loans.returnConfirmation.size))
    }

    val borrowed = loans.myLoans.filter { it.status == AssetLoanStatus.BORROWED }
    val myReturning = loans.myLoans.filter { it.status == AssetLoanStatus.RETURN_PENDING }
    val myPending = loans.myLoans.filter { it.status == AssetLoanStatus.PENDING }
    when {
        borrowed.size == 1 -> add(LoanSummaryPart.BorrowingSingle(borrowed.first().assetName))
        borrowed.size > 1 -> add(LoanSummaryPart.BorrowingCount(borrowed.size))
        myReturning.size == 1 -> add(LoanSummaryPart.MyReturnPendingSingle(myReturning.first().assetName))
        myReturning.size > 1 -> add(LoanSummaryPart.MyReturnPendingCount(myReturning.size))
        myPending.size == 1 -> add(LoanSummaryPart.MyPendingSingle(myPending.first().assetName))
        myPending.size > 1 -> add(LoanSummaryPart.MyPendingCount(myPending.size))
    }
}

/** Computes the 0..1 bar fill fraction for a consumable preview card. */
internal fun consumableFillFraction(item: InventoryItem): Float {
    item.fillRatio?.let { return it.toFloat().coerceIn(0f, 1f) }
    val capacity = item.capacity
    if (capacity != null && capacity > 0.0) {
        return (item.quantity / capacity).toFloat().coerceIn(0f, 1f)
    }
    if (item.minQuantity > 0.0) {
        val denominator = maxOf(item.minQuantity * 2.0, item.quantity)
        return (item.quantity / denominator).toFloat().coerceIn(0f, 1f)
    }
    return if (item.quantity > 0.0) 1f else 0f
}

@HiltViewModel
internal class HomeInventoryViewModel(
    private val inventory: InventoryRepository,
    chat: ChatRepository,
    private val tokens: TokenStore,
    scope: CoroutineScope,
    private val eventSource: (String, String) -> Flow<ChatEvent> = chat::events,
) : ViewModel(scope) {
    @Inject constructor(inventory: InventoryRepository, chat: ChatRepository, tokens: TokenStore) :
        this(inventory, chat, tokens, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))

    private val mutable = MutableStateFlow(HomeInventoryState())
    val state: StateFlow<HomeInventoryState> = mutable.asStateFlow()

    private val _notices = Channel<InventoryNotice>(Channel.BUFFERED)
    val notices = _notices.receiveAsFlow()

    private var roomId: String? = null
    private var loadJob: Job? = null

    fun open(room: String) {
        if (roomId == room) {
            reload(background = true)
            return
        }
        roomId = room
        mutable.value = HomeInventoryState(loading = true)
        reload(background = false)
    }

    fun refresh() {
        if (roomId == null) return
        mutable.update { it.copy(refreshing = true, loadFailed = false) }
        reload(background = true)
    }

    fun retry() = reload(background = false)

    fun selectSegment(index: Int) {
        mutable.update { it.copy(selectedSegment = index.coerceIn(0, 1)) }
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
                        reload(background = true)
                    }
                    is ChatEvent.InventoryChanged, is ChatEvent.AssetChanged -> reload(background = true)
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            if (forbidden) return
            delay(retry)
            retry = (retry * 2).coerceAtMost(16_000L)
        }
    }

    private fun reload(background: Boolean) {
        val room = roomId ?: return
        if (!background) {
            mutable.update {
                it.copy(loading = true, consumablesFailed = false, assetsFailed = false, loadFailed = false)
            }
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val (invResult, assetsResult, loansResult) = coroutineScope {
                val inv = async { inventory.listInventory(room) }
                val assets = async { inventory.listAssets(room) }
                val loans = async { inventory.listLoans(room) }
                Triple(inv.await(), assets.await(), loans.await())
            }
            val pulled = mutable.value.refreshing

            mutable.update { current ->
                val invBody = (invResult as? ApiResult.Success)?.value
                val assetsBody = (assetsResult as? ApiResult.Success)?.value
                val loansBody = (loansResult as? ApiResult.Success)?.value

                val nextConsumables = invBody?.items ?: current.consumables
                val nextAssets = assetsBody?.items ?: current.assets
                val nextLoans = loansBody ?: current.loans
                val nextMemberId = listOfNotNull(
                    invBody?.myMemberId,
                    assetsBody?.myMemberId,
                    loansBody?.myMemberId,
                ).firstOrNull { it.isNotEmpty() } ?: current.myMemberId

                val nextConsumablesFailed = invBody == null && nextConsumables.isEmpty()
                val nextAssetsFailed = assetsBody == null && nextAssets.isEmpty()

                current.copy(
                    consumables = nextConsumables,
                    assets = nextAssets,
                    loans = nextLoans,
                    loanSummary = buildHomeLoanSummary(nextLoans),
                    myMemberId = nextMemberId,
                    loading = false,
                    refreshing = false,
                    consumablesFailed = nextConsumablesFailed,
                    assetsFailed = nextAssetsFailed,
                    loadFailed = nextConsumablesFailed || nextAssetsFailed,
                )
            }
            if (pulled && listOf(invResult, assetsResult, loansResult).any { it !is ApiResult.Success }) {
                _notices.send(InventoryNotice.LoadFailed)
            }
        }
    }
}
