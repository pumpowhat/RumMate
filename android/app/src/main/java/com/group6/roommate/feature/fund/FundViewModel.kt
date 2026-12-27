package com.group6.roommate.feature.fund

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.chat.readChatPhoto
import com.group6.roommate.feature.expense.UiText
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class FundState(
    val fund: Fund? = null,
    val filter: FundFilter = FundFilter.All,
    /** Null until the history of [filter] has loaded. */
    val items: List<FundTransaction>? = null,
    val nextCursor: String? = null,
    val loadingMore: Boolean = false,
    val error: UiText? = null,
    /** Said once under the balance after something was saved. */
    val done: UiText? = null,
    /** The open contribute or spend sheet. */
    val form: FundForm? = null,
    /** The open target sheet: digits only. */
    val target: String? = null,
    /** The open transaction sheet. */
    val selected: FundTransaction? = null,
    val photoUrl: String? = null,
    val photoFailed: Boolean = false,
    /** A sheet waits for the server. */
    val busy: Boolean = false,
    val sheetError: UiText? = null,
)

/** F18: the "Quỹ chung" half of "Định kỳ & quỹ". */
@HiltViewModel
internal class FundViewModel @Inject constructor(
    private val repository: FundRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val mutable = MutableStateFlow(FundState())
    val state: StateFlow<FundState> = mutable.asStateFlow()
    private var roomId: String? = null
    private var job: Job? = null

    fun open(roomId: String) {
        if (this.roomId == roomId) return
        this.roomId = roomId
        mutable.value = FundState()
        refresh()
    }

    fun select(filter: FundFilter) {
        if (filter == state.value.filter) return
        mutable.update { it.copy(filter = filter, items = null, nextCursor = null) }
        refresh()
    }

    /** Loads the fund and as much history as is on screen; only the latest call may write it. */
    fun refresh() {
        val room = roomId ?: return
        val before = state.value
        val limit = (before.items?.size ?: 0).coerceIn(FUND_PAGE_SIZE, FUND_MAX_PAGE_SIZE)
        job?.cancel()
        mutable.update { it.copy(error = null, loadingMore = false) }
        job = viewModelScope.launch {
            val (fund, page) = coroutineScope {
                val fund = async { repository.fund(room) }
                val page = async { repository.transactions(room, before.filter, limit = limit) }
                fund.await() to page.await()
            }
            mutable.update { current ->
                if (fund is ApiResult.Success && page is ApiResult.Success) {
                    val shown = current.selected
                    current.copy(
                        fund = fund.value,
                        items = page.value.items,
                        nextCursor = page.value.nextCursor,
                        selected = shown?.let { open -> page.value.items.find { it.id == open.id } ?: open },
                    )
                } else {
                    current.copy(error = fundError(if (fund is ApiResult.Success) page else fund))
                }
            }
        }
    }

    fun loadMore() {
        val room = roomId ?: return
        val before = state.value
        val cursor = before.nextCursor ?: return
        if (before.loadingMore || job?.isActive == true) return
        mutable.update { it.copy(loadingMore = true, error = null) }
        job = viewModelScope.launch {
            val result = repository.transactions(room, before.filter, cursor)
            mutable.update {
                if (result is ApiResult.Success) {
                    it.copy(
                        items = (it.items.orEmpty() + result.value.items).distinctBy(FundTransaction::id),
                        nextCursor = result.value.nextCursor,
                        loadingMore = false,
                    )
                } else {
                    it.copy(loadingMore = false, error = fundError(result))
                }
            }
        }
    }

    // --- Sheets ---

    fun startContributing() = mutable.update {
        val fund = it.fund ?: return@update it
        it.copy(form = formFor(fund, FundKind.Contribute, fund.myMemberId), sheetError = null, done = null)
    }

    fun startSpending() = mutable.update {
        val fund = it.fund ?: return@update it
        it.copy(form = formFor(fund, FundKind.Spend, fund.myMemberId), sheetError = null, done = null)
    }

    fun startTarget() = mutable.update {
        val fund = it.fund ?: return@update it
        it.copy(target = digitsOf(fund.monthlyContribution.toString()), sheetError = null, done = null)
    }

    fun show(transaction: FundTransaction) {
        mutable.update {
            it.copy(selected = transaction, photoUrl = null, photoFailed = false, sheetError = null, done = null)
        }
        val fileId = transaction.fileId ?: return
        viewModelScope.launch {
            val url = repository.photoUrl(fileId)
            mutable.update {
                if (it.selected?.id == transaction.id) it.copy(photoUrl = url, photoFailed = url == null) else it
            }
        }
    }

    fun closeSheet() = mutable.update { if (it.busy) it else it.closed() }

    fun setAmount(text: String) = editForm { it.copy(amount = digitsOf(text)) }

    fun setReason(text: String) = editForm { it.copy(reason = text.take(500)) }

    /** A contribution starts at what that member still has to give, so picking someone refills it. */
    fun setMember(memberId: String) = mutable.update {
        val form = it.form
        val fund = it.fund
        if (it.busy || form == null || fund == null) return@update it
        val amount = if (form.kind == FundKind.Contribute) formFor(fund, form.kind, memberId).amount else form.amount
        it.copy(form = form.copy(memberId = memberId, amount = amount), sheetError = null)
    }

    fun setTarget(text: String) = mutable.update {
        if (it.busy || it.target == null) it else it.copy(target = digitsOf(text), sheetError = null)
    }

    fun pickPhoto(uri: Uri) {
        val room = roomId ?: return
        val photo = uri.toString()
        if (state.value.busy || state.value.form == null) return
        editForm { it.copy(photo = photo, fileId = null, uploading = true) }
        viewModelScope.launch {
            val bytes = try {
                readChatPhoto(context.contentResolver, uri)
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            val uploaded = bytes?.let { repository.uploadPhoto(room, it) }
            val id = (uploaded as? ApiResult.Success)?.value?.id
            mutable.update {
                val form = it.form
                when {
                    // The sheet was closed or another photo was picked meanwhile.
                    form?.photo != photo || !form.uploading -> it
                    id == null -> it.copy(
                        form = form.copy(photo = null, uploading = false),
                        sheetError = UiText(R.string.fund_error_upload),
                    )
                    else -> it.copy(form = form.copy(fileId = id, uploading = false))
                }
            }
        }
    }

    fun send() {
        val room = roomId ?: return
        val form = state.value.form ?: return
        if (state.value.busy || !form.canSend(state.value.fund?.balance ?: 0)) return
        submit(
            conflict = R.string.fund_error_not_enough,
            call = { repository.record(room, form.toInput()) },
            done = { saved ->
                when {
                    saved.status == FundStatus.Pending -> R.string.fund_done_pending
                    saved.kind == FundKind.Spend -> R.string.fund_done_spent
                    else -> R.string.fund_done_contributed
                }
            },
        )
    }

    fun saveTarget() {
        val room = roomId ?: return
        val amount = state.value.target ?: return
        if (state.value.busy) return
        submit(
            call = { repository.setTarget(room, amount.toLongOrNull() ?: 0) },
            done = { R.string.fund_done_target },
        )
    }

    fun act(action: FundAction) {
        val room = roomId ?: return
        val id = state.value.selected?.id ?: return
        if (state.value.busy) return
        submit(
            call = { repository.act(room, id, action) },
            done = {
                when (action) {
                    FundAction.Confirm -> R.string.fund_done_confirmed
                    FundAction.Reject -> R.string.fund_done_rejected
                    FundAction.Cancel -> R.string.fund_done_cancelled
                }
            },
        )
    }

    /** Runs a sheet's action: closes the sheet and reloads when it worked, keeps it open with the error otherwise. */
    private fun <T : Any> submit(
        conflict: Int = R.string.fund_error_resolved,
        call: suspend () -> ApiResult<T>,
        done: (T) -> Int,
    ) {
        mutable.update { it.copy(busy = true, sheetError = null) }
        viewModelScope.launch {
            val result = call()
            mutable.update {
                if (result is ApiResult.Success) {
                    it.copy(busy = false, done = UiText(done(result.value))).closed()
                } else {
                    it.copy(busy = false, sheetError = fundError(result, conflict))
                }
            }
            // After a conflict or a lost permission the fund on screen is stale too.
            if (result is ApiResult.Success || result is ApiResult.HttpError) refresh()
        }
    }

    private fun editForm(change: (FundForm) -> FundForm) = mutable.update {
        val form = it.form
        if (it.busy || form == null) it else it.copy(form = change(form), sheetError = null)
    }

    private fun formFor(fund: Fund, kind: FundKind, memberId: String): FundForm {
        val amount = if (kind == FundKind.Contribute) fund.remainingFor(memberId) else 0
        return FundForm(kind, memberId, amount = digitsOf(amount.toString()))
    }

    private fun FundState.closed() =
        copy(form = null, target = null, selected = null, photoUrl = null, photoFailed = false, sheetError = null)

    /** Reloads when the fund changes on another phone; reconnects with backoff while the screen is shown. */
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
                    is ChatEvent.FundChanged -> refresh()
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
