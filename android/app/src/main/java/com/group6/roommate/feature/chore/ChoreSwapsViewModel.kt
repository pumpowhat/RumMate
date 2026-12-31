package com.group6.roommate.feature.chore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.expense.UiText
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal const val SWAP_MESSAGE_MAX = 500

/** A request being written: first pick my chore, then the one I want instead. */
internal data class SwapDraft(
    val options: SwapOptions? = null,
    val offeredId: String? = null,
    val requestedId: String? = null,
    val message: String = "",
) {
    val offered: Chore? get() = options?.mine?.find { it.id == offeredId }
    val requested: Chore? get() = options?.others?.find { it.id == requestedId }

    /** Keeps the picks that are still possible, e.g. the chore the user came from. */
    fun withOptions(options: SwapOptions): SwapDraft {
        val next = copy(options = options)
        return next.copy(offeredId = next.offered?.id, requestedId = next.requested?.id)
    }

    fun toInput(): ChoreSwapInput? {
        val offered = offered ?: return null
        val requested = requested ?: return null
        return ChoreSwapInput(offered.id, requested.id, message.trim().ifEmpty { null })
    }

    companion object {
        /** [choreId] can be mine or somebody else's; the options tell which. */
        fun about(choreId: String?) = SwapDraft(offeredId = choreId, requestedId = choreId)
    }
}

internal data class ChoreSwapsState(
    val page: ChoreSwapPage? = null,
    val draft: SwapDraft? = null,
    val busy: Boolean = false,
    val error: UiText? = null,
    val draftError: UiText? = null,
    val done: UiText? = null,
) {
    val toReview: List<ChoreSwap> get() = page?.items.orEmpty().filter { it.canReview }
    val waiting: List<ChoreSwap> get() = page?.items.orEmpty().filter { it.canCancel }
    val closed: List<ChoreSwap> get() = page?.items.orEmpty().filterNot { it.canReview || it.canCancel }
}

internal fun swapError(result: ApiResult<*>): UiText = UiText(
    when {
        result is ApiResult.NetworkError -> R.string.chore_swap_error_network
        result !is ApiResult.HttpError -> R.string.chore_swap_error
        result.statusCode == 403 -> R.string.chore_swap_error_access
        result.statusCode == 404 || result.statusCode == 409 -> R.string.chore_swap_error_changed
        result.statusCode == 422 -> R.string.chore_swap_error_away
        else -> R.string.chore_swap_error
    },
)

@HiltViewModel
internal class ChoreSwapsViewModel @Inject constructor(
    private val repository: ChoreSwapsRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
) : ViewModel() {
    private val mutable = MutableStateFlow(ChoreSwapsState())
    val state: StateFlow<ChoreSwapsState> = mutable.asStateFlow()
    private var roomId: String? = null
    private var listJob: Job? = null
    private var optionsJob: Job? = null

    /** Opened from a chore, the page starts with a request about it. */
    fun open(roomId: String, choreId: String?) {
        if (this.roomId == roomId) return
        this.roomId = roomId
        mutable.value = ChoreSwapsState()
        refresh()
        if (choreId != null) ask(choreId)
    }

    /** Only the latest call may write the list. */
    fun refresh() {
        val room = roomId ?: return
        listJob?.cancel()
        listJob = viewModelScope.launch {
            val result = repository.list(room)
            mutable.update {
                if (result is ApiResult.Success) it.copy(page = result.value, error = null)
                else it.copy(error = swapError(result))
            }
        }
    }

    fun ask(choreId: String? = null) {
        if (state.value.busy) return
        mutable.update { it.copy(draft = SwapDraft.about(choreId), draftError = null, done = null) }
        loadOptions()
    }

    fun loadOptions() {
        val room = roomId ?: return
        optionsJob?.cancel()
        mutable.update { it.copy(draftError = null) }
        optionsJob = viewModelScope.launch {
            val result = repository.options(room)
            mutable.update {
                if (result is ApiResult.Success) it.copy(draft = it.draft?.withOptions(result.value))
                else it.copy(draftError = swapError(result))
            }
        }
    }

    fun offer(choreId: String?) = editDraft { it.copy(offeredId = choreId) }

    fun request(choreId: String) = editDraft { it.copy(requestedId = choreId) }

    fun setMessage(text: String) = editDraft { it.copy(message = text.take(SWAP_MESSAGE_MAX)) }

    private fun editDraft(change: (SwapDraft) -> SwapDraft) = mutable.update {
        if (it.busy) it else it.copy(draft = it.draft?.let(change), draftError = null)
    }

    fun closeDraft() {
        if (state.value.busy) return
        optionsJob?.cancel()
        mutable.update { it.copy(draft = null, draftError = null) }
    }

    fun send() {
        val draft = state.value.draft ?: return
        val input = draft.toInput() ?: return
        val name = draft.requested?.assignee?.name.orEmpty()
        perform(UiText(R.string.chore_swap_done_sent, listOf(name))) { repository.create(it, input) }
    }

    fun approve(swap: ChoreSwap) =
        perform(UiText(R.string.chore_swap_done_approved, listOf(swap.offered.title))) { repository.approve(it, swap.id) }

    fun reject(swap: ChoreSwap) =
        perform(UiText(R.string.chore_swap_done_rejected, listOf(swap.requester.name))) { repository.reject(it, swap.id) }

    fun cancel(swap: ChoreSwap) =
        perform(UiText(R.string.chore_swap_done_cancelled)) { repository.cancel(it, swap.id) }

    private fun perform(done: UiText, call: suspend (roomId: String) -> ApiResult<ChoreSwap>) {
        val room = roomId ?: return
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, error = null, draftError = null, done = null) }
        viewModelScope.launch {
            val result = call(room)
            if (result is ApiResult.Success) {
                refresh()
                listJob?.join()
                mutable.update { it.copy(busy = false, draft = null, done = done) }
                return@launch
            }
            // Whatever was refused, the lists on screen are stale; the reload clears an old error.
            if (result is ApiResult.HttpError) {
                refresh()
                if (state.value.draft != null) loadOptions()
                listJob?.join()
                optionsJob?.join()
            }
            val message = swapError(result)
            mutable.update {
                if (it.draft == null) it.copy(busy = false, error = message)
                else it.copy(busy = false, draftError = message)
            }
        }
    }

    /** Reloads when a chore or a request changes; reconnects with backoff while the page is shown. */
    suspend fun listen(room: String) {
        val sessionId = tokens.current()?.id ?: return
        var retry = 1_000L
        while (true) {
            val session = tokens.current()?.takeIf { it.id == sessionId } ?: return
            var forbidden = false
            chat.events(room, session.accessToken).collect { event ->
                when (event) {
                    ChatEvent.Joined -> {
                        retry = 1_000L
                        refresh()
                    }
                    is ChatEvent.ChoreChanged -> refresh()
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            if (forbidden) return
            delay(retry)
            retry = (retry * 2).coerceAtMost(8_000L)
        }
    }
}
