package com.group6.roommate.feature.balance

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@StringRes
internal fun balanceError(result: ApiResult<*>): Int = when {
    result is ApiResult.NetworkError -> R.string.balance_error_network
    result is ApiResult.HttpError && result.statusCode == 403 -> R.string.balance_error_forbidden
    result is ApiResult.HttpError && result.statusCode == 404 -> R.string.balance_error_not_found
    else -> R.string.balance_error_generic
}

// ---------------------------------------------------------------------------------------------
// Settle up: balances and the suggested transfers, both computed by the server.

internal data class SettleUpState(
    val balances: Balances? = null,
    val transfers: List<SuggestedTransfer>? = null,
    val loading: Boolean = false,
    @get:StringRes val error: Int? = null,
)

@HiltViewModel
internal class SettleUpViewModel @Inject constructor(private val repository: BalancesRepository) : ViewModel() {
    private val _state = MutableStateFlow(SettleUpState())
    val state: StateFlow<SettleUpState> = _state.asStateFlow()
    private var job: Job? = null

    /** Called each time the page is shown, so a new expense or payment is reflected. */
    fun refresh(roomId: String) {
        job?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            val balances = async { repository.balances(roomId) }
            val settleUp = async { repository.settleUp(roomId) }
            val b = balances.await()
            val s = settleUp.await()
            _state.update {
                if (b is ApiResult.Success && s is ApiResult.Success) {
                    SettleUpState(balances = b.value, transfers = s.value.transfers)
                } else {
                    // Keep what was shown before, with the reason it could not be refreshed.
                    it.copy(loading = false, error = balanceError(if (b !is ApiResult.Success) b else s))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The "Số dư của bạn" card on the Chi tiêu tab.

internal data class MyBalanceState(val net: Long? = null, val failed: Boolean = false)

@HiltViewModel
internal class MyBalanceViewModel @Inject constructor(private val repository: BalancesRepository) : ViewModel() {
    private val _state = MutableStateFlow(MyBalanceState())
    val state: StateFlow<MyBalanceState> = _state.asStateFlow()
    private var job: Job? = null

    fun refresh(roomId: String) {
        job?.cancel()
        job = viewModelScope.launch {
            val result = repository.balances(roomId)
            _state.update {
                if (result is ApiResult.Success) MyBalanceState(net = result.value.myNet) else it.copy(failed = true)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The entries behind one member's balance.

internal data class BalanceDetailsState(
    val items: List<BalanceEntry>? = null,
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    @get:StringRes val error: Int? = null,
)

@HiltViewModel
internal class BalanceDetailsViewModel @Inject constructor(private val repository: BalancesRepository) : ViewModel() {
    private val _state = MutableStateFlow(BalanceDetailsState())
    val state: StateFlow<BalanceDetailsState> = _state.asStateFlow()
    private var job: Job? = null
    private var roomId: String? = null
    private var memberId: String? = null

    fun refresh(roomId: String, memberId: String) {
        this.roomId = roomId
        this.memberId = memberId
        job?.cancel()
        _state.update { it.copy(loading = true, loadingMore = false, error = null) }
        job = viewModelScope.launch {
            val result = repository.details(roomId, memberId)
            _state.update {
                when (result) {
                    is ApiResult.Success -> BalanceDetailsState(items = result.value.items, nextCursor = result.value.nextCursor)
                    else -> it.copy(loading = false, error = balanceError(result))
                }
            }
        }
    }

    fun loadMore() {
        val room = roomId ?: return
        val member = memberId ?: return
        val snapshot = _state.value
        val cursor = snapshot.nextCursor ?: return
        if (snapshot.loading || snapshot.loadingMore) return
        _state.update { it.copy(loadingMore = true, error = null) }
        job = viewModelScope.launch {
            val result = repository.details(room, member, cursor)
            _state.update {
                when (result) {
                    is ApiResult.Success -> it.copy(
                        loadingMore = false,
                        items = (it.items.orEmpty() + result.value.items).distinctBy { entry -> entry.kind to entry.id },
                        nextCursor = result.value.nextCursor,
                    )
                    else -> it.copy(loadingMore = false, error = balanceError(result))
                }
            }
        }
    }

    /** Retry the part that failed: the first page, or the next one. */
    fun retry() {
        val room = roomId ?: return
        val member = memberId ?: return
        if (_state.value.items == null) refresh(room, member) else loadMore()
    }
}
