package com.group6.roommate.feature.poll

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class PollNotice { Failed, Closed, NoAccess }

internal data class PollsState(
    val items: List<PollSummary> = emptyList(),
    val next: String? = null,
    val detail: PollDetail? = null,
    val selection: Set<String> = emptySet(),
    val loading: Boolean = false,
    val working: Boolean = false,
    val notice: PollNotice? = null,
    val createdId: String? = null,
)

@HiltViewModel
internal class PollsViewModel @Inject constructor(
    private val polls: PollsRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
) : ViewModel() {
    private val mutable = MutableStateFlow(PollsState())
    val state = mutable.asStateFlow()
    private val requests = Mutex()

    fun loadList(room: String, more: Boolean = false) {
        if (mutable.value.loading || (more && mutable.value.next == null)) return
        mutable.update { it.copy(loading = true, notice = null) }
        viewModelScope.launch {
            try {
                requests.withLock {
                    val result = polls.list(room, if (more) mutable.value.next else null)
                    val page = (result as? ApiResult.Success)?.value
                    if (page == null) showFailure(result)
                    else mutable.update {
                        val items = if (more) it.items + page.items else page.items
                        it.copy(items = items.distinctBy(PollSummary::id), next = page.nextCursor)
                    }
                }
            } finally {
                mutable.update { it.copy(loading = false) }
            }
        }
    }

    fun create(room: String, draft: NewPoll) {
        action {
            val result = polls.create(room, draft)
            val poll = (result as? ApiResult.Success)?.value
            if (poll == null) showFailure(result)
            else mutable.update { it.copy(createdId = poll.id) }
        }
    }

    fun consumeCreated() = mutable.update { it.copy(createdId = null) }

    fun loadDetail(room: String, id: String) {
        viewModelScope.launch { requests.withLock { refreshDetail(room, id, visible = true) } }
    }

    fun select(optionId: String) = mutable.update { current ->
        val poll = current.detail ?: return@update current
        val selected = when {
            !poll.multiple -> setOf(optionId)
            optionId in current.selection -> current.selection - optionId
            else -> current.selection + optionId
        }
        current.copy(selection = selected)
    }

    fun vote(room: String, id: String) {
        val selection = mutable.value.selection
        if (selection.isNotEmpty()) mutateDetail(room, id) { polls.vote(room, id, selection) }
    }

    fun withdraw(room: String, id: String) = mutateDetail(room, id) { polls.withdraw(room, id) }

    fun close(room: String, id: String) = mutateDetail(room, id) { polls.close(room, id) }

    suspend fun listen(room: String, id: String? = null) {
        val sessionId = tokens.current()?.id ?: return
        var retry = 1_000L
        while (mutable.value.notice != PollNotice.NoAccess) {
            val session = tokens.current()?.takeIf { it.id == sessionId } ?: return
            chat.events(room, session.accessToken).collect { event ->
                when (event) {
                    ChatEvent.Joined -> {
                        retry = 1_000L
                        if (id != null) requests.withLock { refreshDetail(room, id) }
                        else loadList(room)
                    }
                    is ChatEvent.PollUpdated -> {
                        if (id == event.pollId) requests.withLock { refreshDetail(room, id) }
                        if (id == null) mutable.update { current ->
                            current.copy(items = current.items.map { poll ->
                                if (poll.id == event.pollId) poll.copy(status = event.status) else poll
                            })
                        }
                    }
                    is ChatEvent.Disconnected -> {
                        if (event.forbidden) showFailure(ApiResult.HttpError(403, null))
                    }
                    else -> Unit
                }
            }
            if (id != null && mutable.value.notice != PollNotice.NoAccess) {
                requests.withLock { refreshDetail(room, id) }
            } else if (id == null && mutable.value.notice != PollNotice.NoAccess) {
                loadList(room)
            }
            delay(retry)
            retry = (retry * 2).coerceAtMost(8_000L)
        }
    }

    private fun action(run: suspend () -> Unit) {
        if (mutable.value.working) return
        mutable.update { it.copy(working = true, notice = null) }
        viewModelScope.launch {
            try {
                requests.withLock { run() }
            } finally {
                mutable.update { it.copy(working = false) }
            }
        }
    }

    private fun mutateDetail(room: String, id: String, call: suspend () -> ApiResult<PollDetail?>) {
        action {
            val result = call()
            val poll = (result as? ApiResult.Success)?.value
            if (poll != null) setDetail(poll, keepSelection = false)
            else {
                showFailure(result)
                if (result is ApiResult.HttpError && result.statusCode == 409) {
                    mutable.update { it.copy(detail = it.detail?.copy(status = "CLOSED")) }
                    refreshDetail(room, id)
                }
            }
        }
    }

    private suspend fun refreshDetail(room: String, id: String, visible: Boolean = false) {
        if (visible) mutable.update { it.copy(loading = true, notice = null) }
        try {
            val result = polls.detail(room, id)
            val poll = (result as? ApiResult.Success)?.value
            if (poll != null) setDetail(poll, keepSelection = true)
            else if (visible || (result is ApiResult.HttpError && result.statusCode == 403)) showFailure(result)
        } finally {
            if (visible) mutable.update { it.copy(loading = false) }
        }
    }

    private fun setDetail(poll: PollDetail, keepSelection: Boolean) = mutable.update { current ->
        val previous = current.detail
        val hasLocalChoice = previous?.id == poll.id && current.selection != previous.myOptionIds.toSet()
        current.copy(
            detail = poll,
            selection = if (keepSelection && hasLocalChoice && poll.status == "OPEN") current.selection else poll.myOptionIds.toSet(),
            notice = current.notice.takeIf { it == PollNotice.Closed },
        )
    }

    private fun showFailure(result: ApiResult<*>) = mutable.update { current ->
        when ((result as? ApiResult.HttpError)?.statusCode) {
            403 -> current.copy(items = emptyList(), next = null, detail = null, selection = emptySet(), notice = PollNotice.NoAccess)
            409 -> current.copy(notice = PollNotice.Closed)
            else -> current.copy(notice = PollNotice.Failed)
        }
    }
}
