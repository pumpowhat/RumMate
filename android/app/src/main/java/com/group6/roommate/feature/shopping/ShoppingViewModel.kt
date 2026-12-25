package com.group6.roommate.feature.shopping

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class ShoppingNotice {
    AlreadyClaimed,
    AlreadyBought,
    NoPermission,
    InvalidInput,
    NotFound,
    Failed,
}

internal data class ShoppingState(
    val items: List<ShoppingItem> = emptyList(),
    val nextCursor: String? = null,
    val unboughtCount: Int = 0,
    val statusFilter: ShoppingStatus? = null,
    val myMemberId: String = "",
    val isOwner: Boolean = false,
    val canCreateExpense: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val loadFailed: Boolean = false,
    val busy: Boolean = false,
    val busyItemId: String? = null,
)

@HiltViewModel
internal class ShoppingViewModel @Inject constructor(
    private val shopping: ShoppingRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
) : ViewModel() {
    private val mutable = MutableStateFlow(ShoppingState())
    val state: StateFlow<ShoppingState> = mutable.asStateFlow()

    private val _notices = Channel<ShoppingNotice>(Channel.BUFFERED)
    val notices = _notices.receiveAsFlow()

    private var roomId: String? = null

    fun open(room: String) {
        if (roomId == room) {
            reload(background = true)
            return
        }
        roomId = room
        mutable.value = ShoppingState(loading = true)
        reload(background = false)
    }

    fun refresh() {
        if (roomId == null) return
        mutable.update { it.copy(refreshing = true, loadFailed = false) }
        reload(background = true)
    }

    fun retry() = reload(background = false)

    fun setFilter(status: ShoppingStatus?) {
        if (mutable.value.statusFilter == status) return
        mutable.update { it.copy(statusFilter = status, items = emptyList(), nextCursor = null) }
        reload(background = false)
    }

    fun loadMore() {
        val room = roomId ?: return
        val current = mutable.value
        val cursor = current.nextCursor ?: return
        if (current.loading || current.loadingMore) return
        mutable.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            val result = shopping.list(room, current.statusFilter, cursor)
            if (result is ApiResult.Success && result.value != null) {
                val page = result.value
                mutable.update { state ->
                    state.copy(
                        items = (state.items + page.items).distinctBy(ShoppingItem::id),
                        nextCursor = page.nextCursor,
                        unboughtCount = page.unboughtCount,
                        loadingMore = false,
                    )
                }
            } else {
                mutable.update { it.copy(loadingMore = false) }
                _notices.send(ShoppingNotice.Failed)
            }
        }
    }

    fun addItem(rawName: String, onDone: () -> Unit) {
        val room = roomId ?: return
        val name = rawName.trim()
        if (name.isEmpty() || mutable.value.busy) return
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            when (val result = shopping.create(room, name)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false) }
                    onDone()
                    reload(background = true)
                }
                else -> {
                    mutable.update { it.copy(busy = false) }
                    _notices.send(noticeFor(result, claiming = false))
                }
            }
        }
    }

    fun deleteItem(itemId: String, onDone: () -> Unit) {
        val room = roomId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, busyItemId = itemId) }
        viewModelScope.launch {
            when (val result = shopping.delete(room, itemId)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyItemId = null) }
                    onDone()
                    reload(background = true)
                }
                else -> {
                    mutable.update { it.copy(busy = false, busyItemId = null) }
                    _notices.send(noticeFor(result, claiming = false))
                    if (result is ApiResult.HttpError && result.statusCode in setOf(404, 409)) {
                        reload(background = true)
                    }
                }
            }
        }
    }

    fun claim(itemId: String) {
        val room = roomId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, busyItemId = itemId) }
        viewModelScope.launch {
            when (val result = shopping.claim(room, itemId)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyItemId = null) }
                    reload(background = true)
                }
                else -> {
                    mutable.update { it.copy(busy = false, busyItemId = null) }
                    val notice = noticeFor(result, claiming = true)
                    _notices.send(notice)
                    if (result is ApiResult.HttpError && result.statusCode in setOf(404, 409)) {
                        reload(background = true)
                    }
                }
            }
        }
    }

    fun unclaim(itemId: String) {
        val room = roomId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, busyItemId = itemId) }
        viewModelScope.launch {
            when (val result = shopping.unclaim(room, itemId)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyItemId = null) }
                    reload(background = true)
                }
                else -> {
                    mutable.update { it.copy(busy = false, busyItemId = null) }
                    _notices.send(noticeFor(result, claiming = false))
                    if (result is ApiResult.HttpError && result.statusCode in setOf(404, 409)) {
                        reload(background = true)
                    }
                }
            }
        }
    }

    fun markBought(itemId: String, price: Long, onDone: () -> Unit) {
        val room = roomId ?: return
        if (mutable.value.busy || price < 0) return
        mutable.update { it.copy(busy = true, busyItemId = itemId) }
        viewModelScope.launch {
            when (val result = shopping.markBought(room, itemId, price)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyItemId = null) }
                    onDone()
                    reload(background = true)
                }
                else -> {
                    mutable.update { it.copy(busy = false, busyItemId = null) }
                    _notices.send(noticeFor(result, claiming = true))
                    if (result is ApiResult.HttpError && result.statusCode in setOf(404, 409)) {
                        onDone()
                        reload(background = true)
                    }
                }
            }
        }
    }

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
                        reload(background = true)
                    }
                    is ChatEvent.ShoppingChanged -> reload(background = true)
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            if (forbidden) return
            delay(retry)
            retry = (retry * 2).coerceAtMost(16_000L)
        }
    }

    private fun reload(background: Boolean) {
        val room = roomId ?: return
        val filter = mutable.value.statusFilter
        if (!background) {
            mutable.update { it.copy(loading = true, loadFailed = false) }
        }
        viewModelScope.launch {
            when (val result = shopping.list(room, filter)) {
                is ApiResult.Success -> {
                    val page = result.value ?: return@launch
                    if (mutable.value.statusFilter != filter) return@launch
                    mutable.update { state ->
                        state.copy(
                            items = page.items,
                            nextCursor = page.nextCursor,
                            unboughtCount = page.unboughtCount,
                            myMemberId = page.myMemberId,
                            isOwner = page.isOwner,
                            canCreateExpense = page.canCreateExpense,
                            loading = false,
                            refreshing = false,
                            loadFailed = false,
                        )
                    }
                }
                else -> mutable.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        loadFailed = it.items.isEmpty(),
                    )
                }
            }
        }
    }

    private fun noticeFor(result: ApiResult<*>, claiming: Boolean): ShoppingNotice =
        when (result) {
            is ApiResult.HttpError -> when (result.statusCode) {
                400 -> ShoppingNotice.InvalidInput
                403 -> ShoppingNotice.NoPermission
                404 -> ShoppingNotice.NotFound
                409 -> {
                    val msg = result.error?.message.orEmpty()
                    if (claiming && msg.contains("claimed", ignoreCase = true)) {
                        ShoppingNotice.AlreadyClaimed
                    } else if (msg.contains("bought", ignoreCase = true)) {
                        ShoppingNotice.AlreadyBought
                    } else {
                        ShoppingNotice.AlreadyClaimed
                    }
                }
                else -> ShoppingNotice.Failed
            }
            else -> ShoppingNotice.Failed
        }
}
