package com.group6.roommate.feature.event

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class EventsCalendarState(
    val month: YearMonth = YearMonth.now(EventZone),
    val selectedDate: LocalDate = LocalDate.now(EventZone),
    val loadedMonth: YearMonth? = null,
    val items: List<EventSummary> = emptyList(),
    val myMemberId: String? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    @param:StringRes val error: Int? = null,
    val busyJoinIds: Set<String> = emptySet(),
)

@HiltViewModel
internal class EventsViewModel internal constructor(
    private val repository: EventsRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
    private val scopeOverride: CoroutineScope? = null,
) : ViewModel() {
    @Inject
    constructor(
        repository: EventsRepository,
        chat: ChatRepository,
        tokens: TokenStore,
    ) : this(repository, chat, tokens, null)

    private val scope: CoroutineScope get() = scopeOverride ?: viewModelScope

    private val _state = MutableStateFlow(EventsCalendarState())
    val state: StateFlow<EventsCalendarState> = _state.asStateFlow()

    private val _notices = Channel<Int>(Channel.BUFFERED)
    val notices = _notices.receiveAsFlow()

    private var roomId: String? = null
    private var loadJob: Job? = null

    fun open(roomId: String) {
        val changed = this.roomId != roomId
        this.roomId = roomId
        load(silent = !changed && _state.value.loadedMonth == _state.value.month)
    }

    fun showMonth(month: YearMonth) {
        if (month == _state.value.month) return
        _state.update {
            it.copy(
                month = month,
                selectedDate = defaultSelectedDate(month),
                error = null,
            )
        }
        load(silent = false)
    }

    fun selectDate(date: LocalDate) {
        _state.update { it.copy(selectedDate = date) }
    }

    fun refresh() {
        load(silent = false, pullToRefresh = true)
    }

    fun retry() {
        load(silent = false)
    }

    fun toggleJoin(event: EventSummary) {
        val room = roomId ?: return
        if (event.id in _state.value.busyJoinIds) return
        _state.update { it.copy(busyJoinIds = it.busyJoinIds + event.id) }
        scope.launch {
            val result = if (event.isJoined) {
                repository.leave(room, event.id)
            } else {
                repository.join(room, event.id)
            }
            _state.update { it.copy(busyJoinIds = it.busyJoinIds - event.id) }
            when (result) {
                is ApiResult.Success -> {
                    val updated = result.value.toSummary()
                    _state.update { state ->
                        state.copy(items = state.items.map { if (it.id == updated.id) updated else it })
                    }
                }
                is ApiResult.HttpError -> {
                    if (result.statusCode == 404) {
                        _notices.send(R.string.event_gone)
                        load(silent = true)
                    } else {
                        _notices.send(eventErrorMessage(result))
                    }
                }
                is ApiResult.NetworkError -> {
                    _notices.send(R.string.event_error_offline)
                }
            }
        }
    }

    suspend fun listen(roomId: String) {
        val sessionId = tokens.current()?.id ?: return
        var retryDelay = 1_000L
        while (true) {
            val session = tokens.current()?.takeIf { it.id == sessionId } ?: break
            var forbidden = false
            chat.events(roomId, session.accessToken).collect { event ->
                when (event) {
                    ChatEvent.Joined -> {
                        retryDelay = 1_000L
                        load(silent = true)
                    }
                    is ChatEvent.EventChanged -> load(silent = true)
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            if (forbidden) break
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(8_000L)
        }
    }

    private fun load(silent: Boolean, pullToRefresh: Boolean = false) {
        val room = roomId ?: return
        val targetMonth = _state.value.month
        loadJob?.cancel()
        loadJob = scope.launch {
            _state.update { state ->
                state.copy(
                    loading = !silent && !pullToRefresh && state.loadedMonth != targetMonth,
                    refreshing = pullToRefresh,
                    error = if (silent) state.error else null,
                )
            }
            when (val result = repository.list(room, targetMonth)) {
                is ApiResult.Success -> {
                    if (_state.value.month != targetMonth) return@launch
                    _state.update {
                        it.copy(
                            loadedMonth = targetMonth,
                            items = result.value.items,
                            myMemberId = result.value.myMemberId,
                            loading = false,
                            refreshing = false,
                            error = null,
                        )
                    }
                }
                else -> {
                    if (_state.value.month != targetMonth) return@launch
                    _state.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            error = if (it.loadedMonth == targetMonth) null else eventErrorMessage(result),
                        )
                    }
                    if (_state.value.loadedMonth == targetMonth && pullToRefresh) {
                        _notices.send(eventErrorMessage(result))
                    }
                }
            }
        }
    }
}

internal data class EventDetailState(
    val detail: EventDetail? = null,
    val loading: Boolean = true,
    @param:StringRes val error: Int? = null,
    val busy: Boolean = false,
    @param:StringRes val actionError: Int? = null,
    val gone: Boolean = false,
)

@HiltViewModel
internal class EventDetailViewModel @Inject constructor(
    private val repository: EventsRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
) : ViewModel() {
    private val _state = MutableStateFlow(EventDetailState())
    val state: StateFlow<EventDetailState> = _state.asStateFlow()

    private var roomId: String? = null
    private var eventId: String? = null
    private var loadJob: Job? = null

    fun open(roomId: String, eventId: String) {
        val same = this.roomId == roomId && this.eventId == eventId
        this.roomId = roomId
        this.eventId = eventId
        load(silent = same && _state.value.detail != null)
    }

    fun refresh() = load(silent = false)

    fun toggleJoin() {
        val room = roomId ?: return
        val id = eventId ?: return
        val current = _state.value.detail ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, actionError = null) }
        viewModelScope.launch {
            val result = if (current.isJoined) repository.leave(room, id) else repository.join(room, id)
            when (result) {
                is ApiResult.Success -> _state.update { it.copy(detail = result.value, busy = false, actionError = null) }
                is ApiResult.HttpError -> {
                    if (result.statusCode == 404) {
                        _state.update { it.copy(busy = false, gone = true) }
                    } else {
                        _state.update { it.copy(busy = false, actionError = eventErrorMessage(result)) }
                    }
                }
                is ApiResult.NetworkError -> _state.update { it.copy(busy = false, actionError = R.string.event_error_offline) }
            }
        }
    }

    fun delete(onDeleted: () -> Unit) {
        val room = roomId ?: return
        val id = eventId ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, actionError = null) }
        viewModelScope.launch {
            when (val result = repository.delete(room, id)) {
                is ApiResult.Success -> {
                    _state.update { it.copy(busy = false) }
                    onDeleted()
                }
                is ApiResult.HttpError -> {
                    if (result.statusCode == 404) {
                        _state.update { it.copy(busy = false, gone = true) }
                    } else {
                        _state.update { it.copy(busy = false, actionError = eventErrorMessage(result)) }
                    }
                }
                is ApiResult.NetworkError -> _state.update { it.copy(busy = false, actionError = R.string.event_error_offline) }
            }
        }
    }

    suspend fun listen(roomId: String, eventId: String) {
        val sessionId = tokens.current()?.id ?: return
        var retryDelay = 1_000L
        while (true) {
            val session = tokens.current()?.takeIf { it.id == sessionId } ?: break
            var forbidden = false
            chat.events(roomId, session.accessToken).collect { event ->
                when (event) {
                    ChatEvent.Joined -> {
                        retryDelay = 1_000L
                        load(silent = true)
                    }
                    is ChatEvent.EventChanged -> if (event.eventId == eventId) load(silent = true)
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            if (forbidden) break
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(8_000L)
        }
    }

    private fun load(silent: Boolean) {
        val room = roomId ?: return
        val id = eventId ?: return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (!silent) _state.update { it.copy(loading = it.detail == null, error = null) }
            when (val result = repository.get(room, id)) {
                is ApiResult.Success -> _state.update {
                    it.copy(detail = result.value, loading = false, error = null)
                }
                is ApiResult.HttpError -> {
                    if (result.statusCode == 404) {
                        _state.update { it.copy(loading = false, gone = true) }
                    } else {
                        _state.update {
                            it.copy(
                                loading = false,
                                error = if (it.detail == null) eventErrorMessage(result) else null,
                            )
                        }
                    }
                }
                is ApiResult.NetworkError -> _state.update {
                    it.copy(
                        loading = false,
                        error = if (it.detail == null) R.string.event_error_offline else null,
                    )
                }
            }
        }
    }
}

internal data class EventFormState(
    val loading: Boolean = true,
    val members: List<EventRoomMember> = emptyList(),
    val myMemberId: String? = null,
    val existing: EventDetail? = null,
    val submitting: Boolean = false,
    @param:StringRes val loadError: Int? = null,
    @param:StringRes val submitError: Int? = null,
    val gone: Boolean = false,
)

@HiltViewModel
internal class EventFormViewModel @Inject constructor(
    private val repository: EventsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(EventFormState())
    val state: StateFlow<EventFormState> = _state.asStateFlow()

    private var loadedKey: String? = null

    fun load(roomId: String, eventId: String?) {
        val key = "$roomId:${eventId.orEmpty()}"
        if (loadedKey == key && _state.value.loadError == null && !_state.value.loading) return
        loadedKey = key
        _state.update { it.copy(loading = true, loadError = null) }
        viewModelScope.launch {
            val membersJob = async { repository.members(roomId) }
            val meJob = async { repository.myUserId() }
            val detailJob = eventId?.let { id -> async { repository.get(roomId, id) } }

            val membersRes = membersJob.await()
            val meRes = meJob.await()
            val detailRes = detailJob?.await()

            if (detailRes is ApiResult.HttpError && detailRes.statusCode == 404) {
                _state.update { it.copy(loading = false, gone = true) }
                return@launch
            }
            if (detailRes != null && detailRes !is ApiResult.Success) {
                _state.update { it.copy(loading = false, loadError = eventErrorMessage(detailRes)) }
                return@launch
            }
            if (membersRes !is ApiResult.Success) {
                _state.update { it.copy(loading = false, loadError = eventErrorMessage(membersRes)) }
                return@launch
            }

            val myUserId = (meRes as? ApiResult.Success)?.value
            val myMemberId = membersRes.value.firstOrNull { it.userId == myUserId }?.id
            _state.update {
                it.copy(
                    loading = false,
                    members = membersRes.value,
                    myMemberId = myMemberId,
                    existing = (detailRes as? ApiResult.Success)?.value,
                    loadError = null,
                )
            }
        }
    }

    fun clearSubmitError() {
        _state.update { it.copy(submitError = null) }
    }

    fun save(
        roomId: String,
        eventId: String?,
        title: String,
        description: String?,
        location: String?,
        startsAtIso: String,
        endsAtIso: String?,
        remindBeforeMin: Int?,
        participantMemberIds: List<String>?,
        onSaved: () -> Unit,
    ) {
        if (_state.value.submitting) return
        _state.update { it.copy(submitting = true, submitError = null) }
        viewModelScope.launch {
            val result = if (eventId == null) {
                repository.create(
                    roomId,
                    CreateEventRequest(
                        title = title.trim(),
                        description = description?.trim()?.ifEmpty { null },
                        location = location?.trim()?.ifEmpty { null },
                        startsAt = startsAtIso,
                        endsAt = endsAtIso,
                        remindBeforeMin = remindBeforeMin,
                        participantMemberIds = participantMemberIds.orEmpty(),
                    ),
                )
            } else {
                repository.update(
                    roomId,
                    eventId,
                    UpdateEventRequest(
                        title = title.trim(),
                        description = description?.trim()?.ifEmpty { null },
                        location = location?.trim()?.ifEmpty { null },
                        startsAt = startsAtIso,
                        endsAt = endsAtIso,
                        remindBeforeMin = remindBeforeMin,
                        participantMemberIds = participantMemberIds,
                    ),
                )
            }
            when (result) {
                is ApiResult.Success -> {
                    _state.update { it.copy(submitting = false) }
                    onSaved()
                }
                is ApiResult.HttpError -> {
                    if (result.statusCode == 404) {
                        _state.update { it.copy(submitting = false, gone = true) }
                    } else {
                        _state.update { it.copy(submitting = false, submitError = eventErrorMessage(result)) }
                    }
                }
                is ApiResult.NetworkError -> {
                    _state.update { it.copy(submitting = false, submitError = R.string.event_error_offline) }
                }
            }
        }
    }
}
