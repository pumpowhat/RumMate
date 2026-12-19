package com.group6.roommate.feature.notification

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Tab badges of the room shell. They reload when the shell comes back to the foreground, when
 * the room's socket reports a message or a notification, and when a push for this room arrives.
 * Opening a tab marks its notifications read; the Chat badge follows the chat read marker.
 */
@HiltViewModel
internal class RoomBadgesViewModel @Inject constructor(
    private val repository: NotificationsRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
    @ApplicationContext private val context: Context,
    val hub: PushHub,
) : ViewModel() {
    private val mutable = MutableStateFlow(RoomBadges())
    val badges: StateFlow<RoomBadges> = mutable.asStateFlow()

    private lateinit var roomId: String
    private var selected: NotificationCategory? = null
    private val reloads = Channel<Unit>(Channel.CONFLATED)

    fun open(id: String) {
        if (::roomId.isInitialized) return
        roomId = id
        viewModelScope.launch {
            // A burst of socket events becomes one request.
            reloads.receiveAsFlow().collect {
                load()
                delay(400)
            }
        }
        viewModelScope.launch { hub.syncToken() }
    }

    fun syncToken() {
        viewModelScope.launch { hub.syncToken() }
    }

    /** Android 13+ asks before showing notifications; ask once per app run, from a room. */
    fun shouldAskPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hub.permissionAsked) return false
        hub.permissionAsked = true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
    }

    fun markRead(notificationId: String) {
        viewModelScope.launch {
            repository.markRead(listOf(notificationId))
            reload()
        }
    }

    fun reload() {
        if (::roomId.isInitialized) reloads.trySend(Unit)
    }

    /** The user is now on [category]'s tab: its unread notifications count as seen. */
    fun select(category: NotificationCategory?) {
        selected = category
        markSelectedRead()
    }

    /** Runs while the shell is visible: realtime from the socket and from pushes. */
    suspend fun listen() = coroutineScope {
        if (!::roomId.isInitialized) return@coroutineScope
        reload()
        launch {
            hub.pushes.collect { if (it.roomId == roomId) reload() }
        }
        val sessionId = tokens.current()?.id ?: return@coroutineScope
        var retry = 1_000L
        while (true) {
            val session = tokens.current()?.takeIf { it.id == sessionId } ?: break
            var forbidden = false
            chat.events(roomId, session.accessToken).collect { event ->
                when (event) {
                    ChatEvent.Joined -> {
                        retry = 1_000L
                        reload()
                    }
                    is ChatEvent.NewMessage, is ChatEvent.Read, is ChatEvent.NotificationNew -> reload()
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            // Reloading over REST also renews an expired access token for the next socket.
            reload()
            if (forbidden) break
            delay(retry)
            retry = (retry * 2).coerceAtMost(8_000L)
        }
    }

    private suspend fun load() {
        val result = repository.badges(roomId)
        if (result is ApiResult.Success) {
            mutable.value = result.value
            markSelectedRead()
        }
    }

    private fun markSelectedRead() {
        val category = selected?.takeIf { it != NotificationCategory.Chat } ?: return
        if (mutable.value.count(category) == 0) return
        mutable.value = mutable.value.cleared(category)
        viewModelScope.launch { repository.markRoomRead(roomId, category) }
    }
}

internal fun RoomBadges.count(category: NotificationCategory) = when (category) {
    NotificationCategory.Chat -> chat
    NotificationCategory.Expenses -> expenses
    NotificationCategory.Chores -> chores
    NotificationCategory.Home -> home
    NotificationCategory.Room -> room
}

private fun RoomBadges.cleared(category: NotificationCategory) = when (category) {
    NotificationCategory.Chat -> copy(chat = 0)
    NotificationCategory.Expenses -> copy(expenses = 0)
    NotificationCategory.Chores -> copy(chores = 0)
    NotificationCategory.Home -> copy(home = 0)
    NotificationCategory.Room -> copy(room = 0)
}
