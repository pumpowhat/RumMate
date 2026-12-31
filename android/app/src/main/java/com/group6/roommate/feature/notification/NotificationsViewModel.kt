package com.group6.roommate.feature.notification

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.ui.navigation.RmRoutes
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class NotificationsState(
    val items: List<AppNotification>? = null,
    val nextCursor: String? = null,
    val loadingMore: Boolean = false,
    @StringRes val error: Int? = null,
)

/** The room's notification list (chat messages are not in it; they live in the chat). */
@HiltViewModel
internal class NotificationsViewModel @Inject constructor(
    private val repository: NotificationsRepository,
    private val hub: PushHub,
) : ViewModel() {
    private val mutable = MutableStateFlow(NotificationsState())
    val state = mutable.asStateFlow()
    private lateinit var roomId: String
    private var loadJob: Job? = null

    fun open(id: String) {
        if (::roomId.isInitialized) return
        roomId = id
        refresh()
        viewModelScope.launch {
            hub.pushes.collect { if (it.roomId == roomId && it.notificationId != null) refresh() }
        }
    }

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            when (val result = repository.list(roomId, cursor = null)) {
                is ApiResult.Success -> mutable.update {
                    it.copy(items = result.value.items, nextCursor = result.value.nextCursor, error = null)
                }
                else -> mutable.update { it.copy(error = errorOf(result)) }
            }
        }
    }

    fun loadMore() {
        val current = mutable.value
        val cursor = current.nextCursor ?: return
        if (current.loadingMore) return
        mutable.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            val result = repository.list(roomId, cursor)
            mutable.update { state ->
                if (result is ApiResult.Success) {
                    state.copy(
                        items = ((state.items ?: emptyList()) + result.value.items).distinctBy(AppNotification::id),
                        nextCursor = result.value.nextCursor,
                        loadingMore = false,
                        error = null,
                    )
                } else {
                    state.copy(loadingMore = false, error = errorOf(result))
                }
            }
        }
    }

    /** Marks the item read and returns the screen it is about. */
    fun open(item: AppNotification): RmRoutes.Feature {
        if (item.readAt == null) {
            markLocally { if (it.id == item.id) it.copy(readAt = Instant.now().toString()) else it }
            viewModelScope.launch { repository.markRead(listOf(item.id)) }
        }
        return notificationRoute(item.type, item.data)
    }

    fun markAllRead() {
        if (mutable.value.items.orEmpty().none { it.readAt == null }) return
        val now = Instant.now().toString()
        markLocally { if (it.readAt == null) it.copy(readAt = now) else it }
        viewModelScope.launch { repository.markRoomRead(roomId) }
    }

    private fun markLocally(change: (AppNotification) -> AppNotification) =
        mutable.update { state -> state.copy(items = state.items?.map(change)) }

    private fun errorOf(result: ApiResult<*>) =
        if (result is ApiResult.NetworkError) R.string.notification_offline else R.string.notification_load_failed
}

/** The screen a notification is about, from its type and the ids the server attached. */
internal fun notificationRoute(type: String, data: Map<String, String>): RmRoutes.Feature {
    data["expenseId"]?.let { return RmRoutes.ExpenseDetail(it) }
    data["paymentId"]?.let { return RmRoutes.ConfirmPayment(it) }
    data["pollId"]?.let { return RmRoutes.PollDetail(it) }
    data["eventId"]?.let { return RmRoutes.EventDetail(it) }
    data["issueId"]?.let { return RmRoutes.IssueDetail(it) }
    data["swapId"]?.let { return RmRoutes.ChoreSwap() }
    data["choreId"]?.let { return RmRoutes.ChoreDetail(it) }
    return when (type.substringBefore('.')) {
        "message" -> RmRoutes.Chat
        "announcement" -> RmRoutes.BoardAndPolls()
        "event" -> RmRoutes.BoardAndPolls(initialTab = 2)
        "issue" -> RmRoutes.Issues
        "inventory" -> RmRoutes.AssetLoans(initialTab = 0)
        "asset" -> RmRoutes.AssetLoans(initialTab = 1)
        "chore", "shopping" -> RmRoutes.Chores
        "absence" -> RmRoutes.StayCalendar
        "leave" -> if (type == "leave.requested" || type == "leave.cancelled") RmRoutes.LeaveRequests else RmRoutes.LeaveRoom
        "deposit" -> RmRoutes.Deposit
        "join", "member", "room" -> RmRoutes.Room
        "charge" -> RmRoutes.RecurringAndFund()
        "fund" -> RmRoutes.RecurringAndFund(fund = true)
        else -> RmRoutes.Home
    }
}
