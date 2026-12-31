package com.group6.roommate.feature.leave

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.UiText
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal const val LEAVE_NOTE_MAX = 500

/** What the user is asked to confirm on [LeaveRoomScreen]. */
internal enum class LeaveConfirm { Submit, Cancel, Archive }

internal data class LeaveState(
    val preview: LeavePreview? = null,
    val pickedId: String? = null,
    val note: String = "",
    /** The answer to "did you get your deposit back?"; null until picked. */
    val depositReturned: Boolean? = null,
    val confirm: LeaveConfirm? = null,
    val busy: Boolean = false,
    val error: UiText? = null,
    /** The user is not in the room anymore; the screen closes the room. */
    val left: Boolean = false,
)

/** F6: the caller's own departure. */
@HiltViewModel
internal class LeaveViewModel @Inject constructor(private val repository: LeaveRepository) : ViewModel() {
    private val mutable = MutableStateFlow(LeaveState())
    val state: StateFlow<LeaveState> = mutable.asStateFlow()
    private var roomId: String? = null
    private var job: Job? = null

    fun open(roomId: String) {
        this.roomId = roomId
        refresh()
    }

    suspend fun listen(roomId: String) = repository.changes(roomId).collect { refresh() }

    fun refresh() {
        val room = roomId ?: return
        job?.cancel()
        job = viewModelScope.launch {
            val result = repository.preview(room)
            mutable.update {
                when {
                    result is ApiResult.Success -> it.copy(preview = result.value, error = null)
                    // Approved on another phone: the room is closed to this user now.
                    result is ApiResult.HttpError && result.statusCode == 403 -> it.copy(left = true)
                    else -> it.copy(error = leaveError(result))
                }
            }
        }
    }

    fun pick(memberId: String) = mutable.update { it.copy(pickedId = memberId) }

    fun setNote(text: String) = mutable.update { it.copy(note = text.take(LEAVE_NOTE_MAX)) }

    fun answerDeposit(returned: Boolean) = mutable.update { it.copy(depositReturned = returned) }

    fun ask(confirm: LeaveConfirm) = mutable.update { it.copy(confirm = confirm, error = null) }

    fun dismiss() = mutable.update { it.copy(confirm = null) }

    fun confirm() {
        val room = roomId ?: return
        val before = state.value
        val preview = before.preview ?: return
        val action = before.confirm ?: return
        if (before.busy) return
        mutable.update { it.copy(busy = true, confirm = null, error = null) }
        viewModelScope.launch {
            val result = when (action) {
                LeaveConfirm.Submit -> repository.submit(
                    room,
                    NewLeaveRequest(
                        preview.successorFor(before.pickedId)?.memberId,
                        before.note.trim().ifEmpty { null },
                        before.depositReturned.takeIf { preview.paidDeposit > 0 },
                    ),
                )
                LeaveConfirm.Cancel -> repository.cancel(room, preview.pendingRequest?.id.orEmpty())
                LeaveConfirm.Archive -> repository.approve(room, preview.pendingRequest?.id.orEmpty())
            }
            val worked = result is ApiResult.Success
            mutable.update {
                it.copy(
                    busy = false,
                    note = if (worked) "" else it.note,
                    left = it.left || (worked && action == LeaveConfirm.Archive),
                )
            }
            if (state.value.left) return@launch
            refresh()
            // The reload clears an old error, so this one is set once it is done.
            job?.join()
            if (!worked) mutable.update { it.copy(error = leaveError(result)) }
        }
    }
}

internal data class LeaveReviewsState(
    /** Null until loaded. */
    val items: List<LeaveRequest>? = null,
    val approving: LeaveRequest? = null,
    val rejecting: LeaveRequest? = null,
    val busy: Boolean = false,
    val error: UiText? = null,
    val done: UiText? = null,
    /** The caller took over the room by approving the owner's request. */
    val becameOwner: Boolean = false,
)

/** F6: the requests that wait for the owner, or for the owner's successor. */
@HiltViewModel
internal class LeaveReviewsViewModel @Inject constructor(private val repository: LeaveRepository) : ViewModel() {
    private val mutable = MutableStateFlow(LeaveReviewsState())
    val state: StateFlow<LeaveReviewsState> = mutable.asStateFlow()
    private var roomId: String? = null
    private var job: Job? = null

    fun open(roomId: String) {
        this.roomId = roomId
        refresh()
    }

    suspend fun listen(roomId: String) = repository.changes(roomId).collect { refresh() }

    fun refresh() {
        val room = roomId ?: return
        job?.cancel()
        job = viewModelScope.launch {
            val result = repository.toReview(room)
            mutable.update {
                if (result is ApiResult.Success) it.copy(items = result.value, error = null)
                else it.copy(error = leaveError(result))
            }
        }
    }

    fun startApproving(request: LeaveRequest) = mutable.update { it.copy(approving = request, done = null) }

    fun startRejecting(request: LeaveRequest) = mutable.update { it.copy(rejecting = request, done = null) }

    fun dismiss() = mutable.update { it.copy(approving = null, rejecting = null) }

    fun approve() {
        val request = state.value.approving ?: return
        resolve(request, UiText(R.string.leave_review_approved, listOf(request.member.displayName))) { room ->
            repository.approve(room, request.id)
        }
    }

    fun reject(reason: String) {
        val request = state.value.rejecting ?: return
        resolve(request, UiText(R.string.leave_review_rejected, listOf(request.member.displayName))) { room ->
            repository.reject(room, request.id, reason.trim())
        }
    }

    private fun resolve(
        request: LeaveRequest,
        done: UiText,
        call: suspend (String) -> ApiResult<LeaveRequest>,
    ) {
        val room = roomId ?: return
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, approving = null, rejecting = null, error = null, done = null) }
        viewModelScope.launch {
            val result = call(room)
            mutable.update {
                if (result is ApiResult.Success) {
                    it.copy(
                        busy = false,
                        items = it.items?.filterNot { item -> item.id == request.id },
                        done = done,
                        becameOwner = it.becameOwner ||
                            (result.value.status == LeaveStatus.Approved && request.successor != null),
                    )
                } else {
                    it.copy(busy = false)
                }
            }
            refresh()
            job?.join()
            if (result !is ApiResult.Success) mutable.update { it.copy(error = leaveError(result)) }
        }
    }
}
