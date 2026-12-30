package com.group6.roommate.feature.shopping

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class ShoppingNotice(@param:StringRes val message: Int) {
    AlreadyClaimed(R.string.shopping_already_claimed),
    AlreadyBought(R.string.shopping_already_bought),
    NoPermission(R.string.shopping_no_permission),
    InvalidInput(R.string.shopping_invalid_input),
    NotFound(R.string.shopping_not_found),
    LoadFailed(R.string.shopping_load_failed),
    Failed(R.string.shopping_failed),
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
    /** Shown inside the open sheet, which would cover a snackbar. */
    val sheetError: ShoppingNotice? = null,
)

@HiltViewModel
internal class ShoppingViewModel(
    private val shopping: ShoppingRepository,
    chat: ChatRepository,
    private val tokens: TokenStore,
    scope: CoroutineScope,
    private val eventSource: (String, String) -> Flow<ChatEvent> = chat::events,
) : ViewModel(scope) {
    @Inject constructor(shopping: ShoppingRepository, chat: ChatRepository, tokens: TokenStore) :
        this(shopping, chat, tokens, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))

    private val mutable = MutableStateFlow(ShoppingState())
    val state: StateFlow<ShoppingState> = mutable.asStateFlow()

    private val _notices = Channel<ShoppingNotice>(Channel.BUFFERED)
    val notices = _notices.receiveAsFlow()

    private var roomId: String? = null
    private var listJob: Job? = null

    /** How many items the user has paged to. Reloads fetch this many, so the list never shrinks back. */
    private var wanted = ShoppingPageSize

    fun open(room: String) {
        if (roomId == room) {
            reload(background = true)
            return
        }
        roomId = room
        wanted = ShoppingPageSize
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
        wanted = ShoppingPageSize
        mutable.update {
            it.copy(statusFilter = status, items = emptyList(), nextCursor = null, loadingMore = false)
        }
        reload(background = false)
    }

    fun loadMore() {
        val current = mutable.value
        if (current.nextCursor == null || current.loading || current.loadingMore) return
        wanted = current.items.size + ShoppingPageSize
        mutable.update { it.copy(loadingMore = true) }
        reload(background = true)
    }

    fun clearSheetError() = mutable.update { it.copy(sheetError = null) }

    fun addItem(rawName: String, onDone: () -> Unit) {
        val room = roomId ?: return
        val name = rawName.trim()
        if (name.isEmpty() || mutable.value.busy) return
        mutable.update { it.copy(busy = true, sheetError = null) }
        viewModelScope.launch {
            when (val result = shopping.create(room, name)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false) }
                    onDone()
                    reload(background = true)
                }
                else -> mutable.update {
                    it.copy(busy = false, sheetError = noticeFor(result, claiming = false))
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
                    onDone()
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

    fun markBought(itemId: String, price: Long, quantity: Double? = null, onDone: () -> Unit) {
        val room = roomId ?: return
        if (mutable.value.busy || price < 0) return
        if (quantity != null && (!quantity.isFinite() || quantity <= 0.0)) return
        mutable.update { it.copy(busy = true, busyItemId = itemId, sheetError = null) }
        viewModelScope.launch {
            when (val result = shopping.markBought(room, itemId, price, quantity)) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(busy = false, busyItemId = null) }
                    onDone()
                    reload(background = true)
                }
                else -> {
                    val notice = noticeFor(result, claiming = true)
                    if (result is ApiResult.HttpError && result.statusCode in setOf(404, 409)) {
                        mutable.update { it.copy(busy = false, busyItemId = null) }
                        onDone()
                        _notices.send(notice)
                        reload(background = true)
                    } else {
                        mutable.update { it.copy(busy = false, busyItemId = null, sheetError = notice) }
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
            eventSource(room, session.accessToken).collect { event ->
                when (event) {
                    ChatEvent.Joined -> {
                        retry = 1_000L
                        reload(background = true)
                    }
                    is ChatEvent.ShoppingChanged, is ChatEvent.InventoryChanged -> reload(background = true)
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            if (forbidden) return
            delay(retry)
            retry = (retry * 2).coerceAtMost(16_000L)
        }
    }

    /** Loads the newest [wanted] items. Only the latest call may write the list, so it cancels the one before. */
    private fun reload(background: Boolean) {
        val room = roomId ?: return
        val filter = mutable.value.statusFilter
        if (!background) {
            mutable.update { it.copy(loading = true, loadFailed = false) }
        }
        listJob?.cancel()
        listJob = viewModelScope.launch {
            val result = shopping.listNewest(room, filter, wanted)
            val page = (result as? ApiResult.Success)?.value
            if (page != null) {
                mutable.update {
                    it.copy(
                        items = page.items,
                        nextCursor = page.nextCursor,
                        unboughtCount = page.unboughtCount,
                        myMemberId = page.myMemberId,
                        isOwner = page.isOwner,
                        canCreateExpense = page.canCreateExpense,
                        loading = false,
                        refreshing = false,
                        loadingMore = false,
                        loadFailed = false,
                    )
                }
            } else {
                val before = mutable.value
                wanted = before.items.size.coerceAtLeast(ShoppingPageSize)
                mutable.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        loadingMore = false,
                        loadFailed = it.items.isEmpty(),
                    )
                }
                if (before.loadingMore) _notices.send(ShoppingNotice.LoadFailed)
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
