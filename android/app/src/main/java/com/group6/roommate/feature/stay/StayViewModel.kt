package com.group6.roommate.feature.stay

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal val RoomZone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")

internal data class StayUiState(
    val month: YearMonth = YearMonth.now(RoomZone),
    val loading: Boolean = true,
    /** The last load failure, shown with a retry button when nothing is loaded yet. */
    val loadError: ApiResult<*>? = null,
    val calendar: StayCalendar? = null,
    /** The room's absence requests, or null while they have never loaded. */
    val requests: List<Absence>? = null,
    val myUserId: String? = null,
    /** Requests with an approve, reject or cancel call in flight. */
    val busyRequests: Set<String> = emptySet(),
    val submitting: Boolean = false,
    val savingMoveIn: Boolean = false,
    /** Chores due during the absence just requested, shown until dismissed. */
    val choreConflicts: List<AbsenceChore> = emptyList(),
    @param:StringRes val formError: Int? = null,
) {
    val myStay: MemberStay? get() = calendar?.members?.firstOrNull { it.member.userId == myUserId }
}

internal sealed interface StayEvent {
    /** A short confirmation or failure to show as a toast. */
    data class Message(@param:StringRes val text: Int) : StayEvent

    /** The absence form was accepted and can close. */
    data class AbsenceSent(@param:StringRes val text: Int) : StayEvent
}

/** State of the F5 "Lịch ở & vắng mặt" screen for one room. */
@HiltViewModel
internal class StayViewModel @Inject constructor(private val stays: StayRepository) : ViewModel() {
    private val _state = MutableStateFlow(StayUiState())
    val state: StateFlow<StayUiState> = _state.asStateFlow()

    private val _events = Channel<StayEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var roomId: String? = null
    private var loadJob: Job? = null

    /** Starts loading [roomId]; later calls for the same room keep the loaded data. */
    fun open(roomId: String) {
        if (this.roomId == roomId) return
        this.roomId = roomId
        refresh()
    }

    fun showMonth(month: YearMonth) {
        if (month == _state.value.month) return
        _state.update { it.copy(month = month) }
        refresh()
    }

    /** Loads the user, the month calendar and the requests at the same time. */
    fun refresh() {
        val room = roomId ?: return
        val month = _state.value.month
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val me = if (_state.value.myUserId == null) async { stays.myUserId() } else null
            val calendar = async { stays.calendar(room, month) }
            val requests = async { stays.absences(room) }

            val meResult = me?.await()
            val calendarResult = calendar.await()
            val requestsResult = requests.await()
            _state.update { state ->
                state.copy(
                    loading = false,
                    loadError = listOf(meResult, calendarResult, requestsResult)
                        .firstOrNull { it != null && it !is ApiResult.Success },
                    myUserId = (meResult as? ApiResult.Success)?.value ?: state.myUserId,
                    calendar = (calendarResult as? ApiResult.Success)?.value ?: state.calendar,
                    requests = (requestsResult as? ApiResult.Success)?.value ?: state.requests,
                )
            }
        }
    }

    fun requestAbsence(start: LocalDate?, end: LocalDate?, reason: AbsenceReason, note: String) {
        val room = roomId ?: return
        if (_state.value.submitting) return
        val trimmed = note.trim()
        val error = when {
            start == null || end == null -> R.string.stay_form_dates_required
            ChronoUnit.DAYS.between(start, end) + 1 > MAX_ABSENCE_DAYS -> R.string.stay_error_too_long
            reason == AbsenceReason.Other && trimmed.isEmpty() -> R.string.stay_form_note_required
            else -> null
        }
        if (error != null) {
            _state.update { it.copy(formError = error) }
            return
        }
        _state.update { it.copy(submitting = true, formError = null) }
        viewModelScope.launch {
            val input = AbsenceInput(start.toString(), end.toString(), reason, trimmed.ifEmpty { null })
            when (val result = stays.request(room, input)) {
                is ApiResult.Success -> {
                    _state.update { it.copy(submitting = false, choreConflicts = result.value.choreConflicts) }
                    val approved = result.value.status == AbsenceStatus.Approved
                    _events.send(StayEvent.AbsenceSent(if (approved) R.string.stay_recorded else R.string.stay_sent))
                    refresh()
                }
                else -> _state.update { it.copy(submitting = false, formError = absenceError(result)) }
            }
        }
    }

    fun dismissChoreConflicts() = _state.update { it.copy(choreConflicts = emptyList()) }

    fun clearFormError() = _state.update { it.copy(formError = null) }

    fun approve(absenceId: String) = review(absenceId, R.string.stay_approved) { room ->
        stays.approve(room, absenceId)
    }

    fun reject(absenceId: String, reason: String) = review(absenceId, R.string.stay_rejected) { room ->
        stays.reject(room, absenceId, reason)
    }

    fun cancel(absenceId: String) = review(absenceId, R.string.stay_cancelled) { room ->
        stays.cancel(room, absenceId)
    }

    fun setMoveIn(date: LocalDate) {
        val room = roomId ?: return
        if (_state.value.savingMoveIn) return
        _state.update { it.copy(savingMoveIn = true) }
        viewModelScope.launch {
            val result = stays.setMoveIn(room, date.toString())
            _state.update { it.copy(savingMoveIn = false) }
            val message = when {
                result is ApiResult.Success -> R.string.stay_move_in_saved
                // The picker stops dates too far ahead, so the date is after the user's first absence.
                result is ApiResult.HttpError && result.statusCode == 422 -> R.string.stay_error_move_in_after_absence
                else -> commonError(result)
            }
            _events.send(StayEvent.Message(message))
            if (result is ApiResult.Success) refresh()
        }
    }

    private fun review(
        absenceId: String,
        @StringRes done: Int,
        call: suspend (roomId: String) -> ApiResult<Absence>,
    ) {
        val room = roomId ?: return
        if (absenceId in _state.value.busyRequests) return
        _state.update { it.copy(busyRequests = it.busyRequests + absenceId) }
        viewModelScope.launch {
            val result = call(room)
            _state.update { it.copy(busyRequests = it.busyRequests - absenceId) }
            val message = when {
                result is ApiResult.Success -> done
                result is ApiResult.HttpError && result.statusCode == 409 -> R.string.stay_error_already_handled
                else -> commonError(result)
            }
            _events.send(StayEvent.Message(message))
            refresh()
        }
    }

    @StringRes
    private fun absenceError(result: ApiResult<*>): Int {
        if (result !is ApiResult.HttpError) return commonError(result)
        return when (result.statusCode) {
            409 -> R.string.stay_error_overlap
            // The range picker keeps endDate on or after startDate, so an endDate error is the length limit.
            422 -> if (result.field == "startDate") R.string.stay_error_before_move_in else R.string.stay_error_too_long
            else -> commonError(result)
        }
    }

    @StringRes
    private fun commonError(result: ApiResult<*>): Int = when {
        result is ApiResult.NetworkError -> R.string.stay_error_network
        result is ApiResult.HttpError && (result.statusCode == 403 || result.statusCode == 404) ->
            R.string.stay_error_forbidden
        else -> R.string.stay_error_generic
    }
}
