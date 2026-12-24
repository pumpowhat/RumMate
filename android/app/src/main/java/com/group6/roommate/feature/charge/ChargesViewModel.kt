package com.group6.roommate.feature.charge

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.expense.expenseError
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How a failed recurring charge call reads to the user. */
internal fun chargeError(result: ApiResult<*>): UiText {
    val http = result as? ApiResult.HttpError
    return when (http?.statusCode) {
        404 -> UiText(R.string.charge_error_not_found)
        409 -> UiText(
            if (http.error?.message.orEmpty().startsWith("The cycle")) R.string.charge_error_cycle else R.string.charge_error_ended,
        )
        422 -> UiText(R.string.charge_error_invalid)
        else -> expenseError(result)
    }
}

internal data class ChargesState(
    val charges: List<RecurringCharge>? = null,
    val periods: List<ChargePeriod> = emptyList(),
    val canManage: Boolean = false,
    /** The charge whose switch waits for the server. */
    val togglingId: String? = null,
    val error: UiText? = null,
)

/** "Định kỳ & quỹ": the room's recurring charges and the periods created so far. */
@HiltViewModel
internal class ChargesViewModel @Inject constructor(private val repository: ChargesRepository) : ViewModel() {
    private val _state = MutableStateFlow(ChargesState())
    val state: StateFlow<ChargesState> = _state.asStateFlow()
    private var job: Job? = null

    /** Called each time the screen is shown, so a saved charge appears. */
    fun refresh(roomId: String) {
        job?.cancel()
        _state.update { it.copy(error = null) }
        job = viewModelScope.launch { load(roomId) }
    }

    private suspend fun load(roomId: String) {
        val (charges, periods) = coroutineScope {
            val charges = async { repository.list(roomId) }
            val periods = async { repository.periods(roomId) }
            charges.await() to periods.await()
        }
        _state.update {
            if (charges is ApiResult.Success && periods is ApiResult.Success) {
                it.copy(charges = charges.value.items, canManage = charges.value.canManage, periods = periods.value)
            } else {
                it.copy(error = chargeError(if (charges is ApiResult.Success) periods else charges))
            }
        }
    }

    fun setActive(roomId: String, charge: RecurringCharge, active: Boolean) {
        if (_state.value.togglingId != null) return
        _state.update { it.copy(togglingId = charge.id, error = null) }
        viewModelScope.launch {
            val result = repository.setActive(roomId, charge.id, active)
            if (result is ApiResult.Success) {
                // Resuming may post a period at once, so the period list changes too.
                load(roomId)
            } else {
                _state.update {
                    val stale = active && (result as? ApiResult.HttpError)?.statusCode == 422
                    it.copy(error = if (stale) UiText(R.string.charge_error_resume, listOf(charge.name)) else chargeError(result))
                }
            }
            _state.update { it.copy(togglingId = null) }
        }
    }
}
