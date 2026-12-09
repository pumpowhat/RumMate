package com.group6.roommate.feature.invite

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class InviteUiState(
    val invite: RoomInvite? = null,
    val loadingInvite: Boolean = false,
    val inviteError: ApiResult<Nothing>? = null,
    val queue: JoinQueue? = null,
    val loadingQueue: Boolean = false,
    val queueError: ApiResult<Nothing>? = null,
    val reviewingId: String? = null,
    val reviewError: ApiResult<Nothing>? = null,
) {
    /**
     * Only a 403 on the queue proves the user lacks `member.approve`. A network error must not hide
     * "Làm mới mã"; the button only waits while the first queue page is still loading.
     */
    val canReview: Boolean
        get() = (queue != null || queueError != null) && (queueError as? ApiResult.HttpError)?.statusCode != 403

    /** `GET invites/current` found no usable invite: expired, used up, or creating it failed. */
    val inviteMissing: Boolean
        get() = (inviteError as? ApiResult.HttpError)?.statusCode == 404
}

@HiltViewModel
internal class InviteViewModel @Inject constructor(
    private val repository: InvitesRepository,
    val qrImageLoader: ImageLoader,
) : ViewModel() {
    private val mutableState = MutableStateFlow(InviteUiState())
    val state = mutableState.asStateFlow()
    private var roomId: String? = null
    private var lastReview: Review? = null

    private data class Review(val id: String, val reason: String?)

    fun open(id: String) {
        if (roomId != null) return
        roomId = id
        loadInvite()
        loadQueue()
    }

    fun qrUrl(code: String) = repository.qrUrl(code)

    fun loadInvite(rotate: Boolean = false) {
        val room = roomId ?: return
        if (state.value.loadingInvite) return
        mutableState.update { it.copy(loadingInvite = true, inviteError = null) }
        viewModelScope.launch {
            // A 404 from `current` (expired, used up or never created) is shown as is: only a user
            // with `member.approve` may create a new invite, and only when they tap "Tạo lại mã mời".
            val result = if (rotate) repository.refresh(room) else repository.current(room)
            mutableState.update {
                when (result) {
                    is ApiResult.Success -> it.copy(loadingInvite = false, invite = result.value)
                    is ApiResult.HttpError -> it.copy(
                        loadingInvite = false,
                        inviteError = result,
                        invite = if (result.statusCode == 404) null else it.invite,
                    )
                    is ApiResult.NetworkError -> it.copy(loadingInvite = false, inviteError = result)
                }
            }
        }
    }

    fun loadQueue(nextPage: Boolean = false) {
        val room = roomId ?: return
        val snapshot = state.value
        if (snapshot.loadingQueue || snapshot.reviewingId != null) return
        val cursor = if (nextPage) snapshot.queue?.nextCursor ?: return else null
        mutableState.update { it.copy(loadingQueue = true, queueError = null) }
        viewModelScope.launch {
            val result = repository.pending(room, cursor)
            mutableState.update {
                when (result) {
                    is ApiResult.Success -> {
                        val page = result.value
                        val items = if (cursor == null) page.items
                        else (it.queue?.items.orEmpty() + page.items).distinctBy(PendingJoinRequest::id)
                        it.copy(loadingQueue = false, queue = page.copy(items = items))
                    }
                    is ApiResult.HttpError -> it.copy(
                        loadingQueue = false,
                        queueError = result,
                        queue = if (result.statusCode == 403) null else it.queue,
                    )
                    is ApiResult.NetworkError -> it.copy(loadingQueue = false, queueError = result)
                }
            }
        }
    }

    fun review(id: String, reason: String? = null) {
        val room = roomId ?: return
        if (!state.value.canReview || state.value.reviewingId != null || state.value.loadingQueue ||
            (reason != null && reason.isBlank())
        ) return
        lastReview = Review(id, reason)
        mutableState.update { it.copy(reviewingId = id, reviewError = null) }
        viewModelScope.launch {
            val result = if (reason == null) repository.approve(room, id) else repository.reject(room, id, reason)
            mutableState.update {
                when (result) {
                    is ApiResult.Success -> it.copy(
                        reviewingId = null,
                        queue = it.queue?.let { queue -> queue.copy(items = queue.items.filterNot { row -> row.id == id }) },
                    )
                    is ApiResult.HttpError -> it.copy(reviewingId = null, reviewError = result)
                    is ApiResult.NetworkError -> it.copy(reviewingId = null, reviewError = result)
                }
            }
            if (result is ApiResult.HttpError && result.statusCode in listOf(403, 404, 409)) {
                loadQueue()
            } else {
                // The last loaded row is gone but more pages exist: fetch the next one instead of an empty list.
                val queue = state.value.queue
                if (queue != null && queue.items.isEmpty() && queue.nextCursor != null) loadQueue(nextPage = true)
            }
        }
    }

    fun retryReview() {
        lastReview?.let { review(it.id, it.reason) }
    }
}

internal data class JoinUiState(
    val sending: Boolean = false,
    val sent: Boolean = false,
    val error: ApiResult<Nothing>? = null,
)

@HiltViewModel
internal class JoinRoomViewModel @Inject constructor(private val repository: InvitesRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(JoinUiState())
    val state = mutableState.asStateFlow()

    fun send(code: String, fromQr: Boolean = false) {
        if (code.isBlank() || state.value.sending || state.value.sent) return
        mutableState.value = JoinUiState(sending = true)
        viewModelScope.launch {
            mutableState.value = when (val result = repository.join(code, fromQr)) {
                is ApiResult.Success -> JoinUiState(sent = true)
                is ApiResult.HttpError -> JoinUiState(error = result)
                is ApiResult.NetworkError -> JoinUiState(error = result)
            }
        }
    }

    fun clearError() {
        if (!state.value.sending) mutableState.update { it.copy(error = null) }
    }
}

@StringRes
internal fun inviteError(error: ApiResult<Nothing>, joining: Boolean = false): Int = when (error) {
    is ApiResult.NetworkError -> R.string.invite_network_error
    is ApiResult.HttpError -> when {
        error.statusCode == 401 -> R.string.room_sign_in
        error.statusCode == 403 -> R.string.invite_forbidden
        error.statusCode == 410 -> R.string.invite_expired_badge
        joining && error.statusCode == 404 -> R.string.invite_not_found
        error.statusCode == 409 && error.error?.message == "Room is full" -> R.string.invite_room_full
        error.statusCode == 409 && error.error?.message == "Already a member of this room" -> R.string.invite_already_member
        !joining && error.statusCode in listOf(404, 409) -> R.string.invite_request_resolved
        else -> R.string.invite_error
    }
    is ApiResult.Success -> R.string.invite_error
}
