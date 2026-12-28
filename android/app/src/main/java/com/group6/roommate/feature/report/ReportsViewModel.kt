package com.group6.roommate.feature.report

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ReportsUiState(
    val period: ReportPeriod = ReportPeriod.MONTH,
    val anchorDate: LocalDate = currentReportDate(),
    val summary: ReportSummary? = null,
    val loading: Boolean = false,
    @param:StringRes val error: Int? = null,
    val canStepNext: Boolean = false,
) {
    val canExport: Boolean
        get() = summary != null && summary.total > 0L && !loading && error == null
}

@HiltViewModel
internal class ReportsViewModel internal constructor(
    private val repo: ReportsRepository,
    private val scopeOverride: CoroutineScope? = null,
    private val todayProvider: () -> LocalDate = ::currentReportDate,
) : ViewModel() {
    @Inject
    constructor(repo: ReportsRepository) : this(repo, null, ::currentReportDate)

    private val scope: CoroutineScope get() = scopeOverride ?: viewModelScope

    private val _state = MutableStateFlow(
        todayProvider().let { today ->
            ReportsUiState(
                period = ReportPeriod.MONTH,
                anchorDate = today,
                canStepNext = false,
            )
        },
    )
    val state: StateFlow<ReportsUiState> = _state.asStateFlow()

    private var activeRoomId: String? = null
    private var loadJob: Job? = null

    fun open(roomId: String) {
        if (activeRoomId == roomId && (_state.value.summary != null || _state.value.loading)) return
        activeRoomId = roomId
        load()
    }

    fun selectPeriod(period: ReportPeriod) {
        if (_state.value.period == period && _state.value.error == null) return
        val today = todayProvider()
        val clamped = _state.value.anchorDate.let { if (it.isAfter(today)) today else it }
        _state.update {
            it.copy(
                period = period,
                anchorDate = clamped,
                canStepNext = !isCurrentPeriod(period, clamped, today),
            )
        }
        load()
    }

    fun stepPrevious() {
        val current = _state.value
        val today = todayProvider()
        val nextDate = stepPeriod(current.period, current.anchorDate, -1, today)
        _state.update {
            it.copy(
                anchorDate = nextDate,
                canStepNext = !isCurrentPeriod(current.period, nextDate, today),
            )
        }
        load()
    }

    fun stepNext() {
        val current = _state.value
        val today = todayProvider()
        if (isCurrentPeriod(current.period, current.anchorDate, today)) return
        val nextDate = stepPeriod(current.period, current.anchorDate, +1, today)
        _state.update {
            it.copy(
                anchorDate = nextDate,
                canStepNext = !isCurrentPeriod(current.period, nextDate, today),
            )
        }
        load()
    }

    fun retry() {
        if (activeRoomId != null) load()
    }

    private fun load() {
        val roomId = activeRoomId ?: return
        val period = _state.value.period
        val anchorDate = _state.value.anchorDate
        val today = todayProvider()

        loadJob?.cancel()
        _state.update {
            it.copy(
                loading = true,
                error = null,
                canStepNext = !isCurrentPeriod(period, anchorDate, today),
            )
        }
        loadJob = scope.launch {
            when (val result = repo.summary(roomId, period, anchorDate)) {
                is ApiResult.Success -> _state.update {
                    it.copy(
                        summary = result.value,
                        loading = false,
                        error = null,
                        canStepNext = !isCurrentPeriod(it.period, it.anchorDate, todayProvider()),
                    )
                }
                is ApiResult.NetworkError -> _state.update {
                    it.copy(loading = false, error = R.string.report_error_network)
                }
                is ApiResult.HttpError -> _state.update {
                    it.copy(
                        loading = false,
                        error = if (result.statusCode == 403) {
                            R.string.report_error_forbidden
                        } else {
                            R.string.report_error_generic
                        },
                    )
                }
            }
        }
    }
}
