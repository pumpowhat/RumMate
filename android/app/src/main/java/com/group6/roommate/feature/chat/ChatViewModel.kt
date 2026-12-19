package com.group6.roommate.feature.chat

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.notification.PushHub
import com.group6.roommate.feature.notification.PushNotifier
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class ChatPage { Latest, Older }

internal enum class ChatSendError { Text, Photo, InvalidPhoto, PhotoUnavailable }

internal data class ChatState(
    val messages: List<ChatMessage> = emptyList(),
    val loading: ChatPage? = ChatPage.Latest,
    val loadError: ChatPage? = null,
    val endReached: Boolean = false,
    val sending: Boolean = false,
    val uploadProgress: Float? = null,
    val sendError: ChatSendError? = null,
    val sentText: String? = null,
    val sentCount: Int = 0,
    val room: ChatRoomState? = null,
    /** The last REST call failed for lack of network. Realtime being down alone is not offline. */
    val offline: Boolean = false,
    val actionFailed: Boolean = false,
    /** The user is no longer an active member of this room. */
    val denied: Boolean = false,
)

private sealed interface PendingPhoto {
    data class Source(val uri: Uri, val capture: File?) : PendingPhoto
    data class Bytes(val bytes: ByteArray) : PendingPhoto
    data class Uploaded(val id: String) : PendingPhoto
}

@HiltViewModel
internal class ChatViewModel @Inject constructor(
    private val repository: ChatRepository,
    private val cache: ChatCache,
    private val tokens: TokenStore,
    @ApplicationContext private val context: Context,
    private val pushes: PushHub,
) : ViewModel() {
    private val mutable = MutableStateFlow(ChatState())
    val state = mutable.asStateFlow()
    private lateinit var roomId: String
    private var sessionId: String? = null
    private val sync = Mutex()
    private var loadJob: Job? = null
    private var olderJob: Job? = null
    private val opened = CompletableDeferred<Unit>()
    private var connected = false
    private var accessDenied = false
    private var readJob: Job? = null
    private var pendingReadId: String? = null
    private var lastReadId: String? = null
    private var actionJob: Job? = null
    private var pendingPhoto: PendingPhoto? = null

    fun open(id: String) {
        if (::roomId.isInitialized) return
        roomId = id
        viewModelScope.launch {
            sessionId = tokens.current()?.id ?: return@launch
            cache.latest(checkNotNull(sessionId), roomId)?.let { snapshot ->
                mutable.update { it.copy(messages = snapshot.messages, room = snapshot.room) }
            }
            refresh()
            opened.complete(Unit)
        }
    }

    fun refresh() {
        if (sessionId == null || accessDenied) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch { sync.withLock { loadLatest() } }
    }

    fun loadOlder() {
        val current = mutable.value
        if (sessionId == null || accessDenied || current.loading != null || current.endReached || olderJob?.isActive == true) return
        // Claimed before launching, so scroll triggers and retries cannot queue a second page.
        mutable.update { it.copy(loading = ChatPage.Older, loadError = null) }
        olderJob = viewModelScope.launch {
            try {
                sync.withLock { loadOlderPage() }
            } finally {
                mutable.update { if (it.loading == ChatPage.Older) it.copy(loading = null) else it }
            }
        }
    }

    /** [quiet] skips the refresh spinner, for background reloads while realtime is down. */
    private suspend fun loadLatest(quiet: Boolean = false) {
        if (!quiet) mutable.update { it.copy(loading = ChatPage.Latest, loadError = null) }
        val response = repository.messages(roomId)
        if (response is ApiResult.HttpError && response.statusCode == 403) {
            denyRoom()
            return
        }
        val page = (response as? ApiResult.Success)?.value
        if (page == null) {
            mutable.update {
                it.copy(
                    loading = if (it.loading == ChatPage.Latest) null else it.loading,
                    loadError = ChatPage.Latest,
                    offline = response is ApiResult.NetworkError,
                )
            }
            return
        }
        val roomResponse = repository.state(roomId)
        if (roomResponse is ApiResult.HttpError && roomResponse.statusCode == 403) {
            denyRoom()
            return
        }
        val room = (roomResponse as? ApiResult.Success)?.value
        mutable.update { current ->
            val boundary = current.messages.indexOfFirst { it.id == page.lastOrNull()?.id }
            val older = if (boundary >= 0) current.messages.drop(boundary + 1) else emptyList()
            current.copy(
                messages = page + older,
                room = room ?: current.room,
                loading = if (current.loading == ChatPage.Latest) null else current.loading,
                loadError = null,
                offline = roomResponse is ApiResult.NetworkError,
                endReached = page.size < ChatPageSize || (boundary >= 0 && current.endReached),
            )
        }
        saveCache()
    }

    private suspend fun loadOlderPage(): Boolean {
        val current = mutable.value
        if (accessDenied || current.endReached) return false
        val before = current.messages.lastOrNull()?.id ?: return false
        mutable.update { it.copy(loading = ChatPage.Older, loadError = null) }
        val response = repository.messages(roomId, before)
        if (response is ApiResult.HttpError && response.statusCode == 403) {
            denyRoom()
            return false
        }
        val history = (response as? ApiResult.Success)?.value
        mutable.update { state ->
            if (history == null) state.copy(loading = null, loadError = ChatPage.Older)
            else state.copy(
                messages = (state.messages + history).distinctBy(ChatMessage::id),
                loading = null,
                endReached = history.size < ChatPageSize,
            )
        }
        return !history.isNullOrEmpty()
    }

    suspend fun revealPinned(id: String): Boolean = sync.withLock {
        try {
            while (mutable.value.messages.none { it.id == id }) {
                if (!loadOlderPage()) return@withLock false
            }
            true
        } finally {
            mutable.update { if (it.loading == ChatPage.Older) it.copy(loading = null) else it }
        }
    }

    /** Keeps realtime connected; the screen runs it only while visible, so a backgrounded app holds no socket. */
    suspend fun listen() {
        opened.await()
        var retryDelay = 1_000L
        // While the chat is on screen its messages are not also shown as notifications.
        pushes.setChatOnScreen(roomId)
        PushNotifier.cancelChat(context, roomId)
        try {
            while (!accessDenied) {
                val session = tokens.current()?.takeIf { it.id == sessionId } ?: return
                collectEvents(session.accessToken) { retryDelay = 1_000L }
                connected = false
                if (accessDenied) return
                // Realtime is down: reload over REST, which also tells whether the network is.
                sync.withLock { if (!accessDenied) loadLatest(quiet = true) }
                delay(retryDelay)
                retryDelay = (retryDelay * 2).coerceAtMost(8_000L)
            }
        } finally {
            connected = false
            if (pushes.activeChatRoom.value == roomId) pushes.setChatOnScreen(null)
        }
    }

    private suspend fun collectEvents(token: String, onJoined: () -> Unit) {
        repository.events(roomId, token).collect { event ->
            when (event) {
                ChatEvent.Joined -> {
                    connected = true
                    onJoined()
                    loadJob?.cancelAndJoin()
                    sync.withLock { if (!accessDenied) loadLatest() }
                }
                is ChatEvent.Disconnected -> {
                    connected = false
                    if (event.forbidden) sync.withLock { denyRoom() }
                    else if (event.refreshToken) repository.state(roomId)
                }
                else -> sync.withLock {
                    if (!accessDenied) {
                        mutable.update { it.applyEvent(event) }
                        saveCache()
                    }
                }
            }
        }
    }

    private suspend fun saveCache() {
        val current = mutable.value
        sessionId?.let { cache.save(it, roomId, ChatSnapshot(current.messages, current.room)) }
    }

    private suspend fun denyRoom() {
        accessDenied = true
        mutable.update { it.copy(messages = emptyList(), room = null, loading = null, loadError = null, offline = false, denied = true) }
        sessionId?.let { cache.delete(it, roomId) }
    }

    fun markRead(id: String) {
        if (sessionId == null || mutable.value.offline || id == lastReadId || id == pendingReadId) return
        pendingReadId = id
        readJob?.cancel()
        readJob = viewModelScope.launch {
            try {
                // The screen asks once per newest message, so retry here while that message is still the newest.
                var wait = 2_000L
                while (true) {
                    val result = repository.markRead(roomId, id)
                    if (result is ApiResult.Success) {
                        lastReadId = id
                        break
                    }
                    if (result is ApiResult.HttpError && result.statusCode in 400..499) break
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(30_000L)
                    if (accessDenied || mutable.value.messages.firstOrNull()?.id != id) break
                }
            } finally {
                if (pendingReadId == id) pendingReadId = null
            }
        }
    }

    fun react(id: String, emoji: String) = action {
        val result = repository.react(id, emoji)
        val change = (result as? ApiResult.Success)?.value
        if (!connected && change != null) {
            sync.withLock {
                val memberId = mutable.value.room?.memberId ?: return@withLock
                mutable.update { it.applyEvent(ChatEvent.Reaction(roomId, id, memberId, change.reaction)) }
                saveCache()
            }
        }
        result is ApiResult.Success
    }

    fun pin(id: String) = action {
        val result = repository.pin(id)
        if (!connected && result is ApiResult.Success) sync.withLock { loadLatest() }
        result is ApiResult.Success
    }

    private fun action(request: suspend () -> Boolean) {
        if (sessionId == null || accessDenied || actionJob?.isActive == true) return
        mutable.update { it.copy(actionFailed = false) }
        actionJob = viewModelScope.launch {
            if (!request()) mutable.update { it.copy(actionFailed = true) }
        }
    }

    fun sendText(draft: String) {
        if (!::roomId.isInitialized || draft.isBlank() || mutable.value.sending) return
        mutable.update { it.copy(sending = true, sendError = null) }
        viewModelScope.launch {
            val result = repository.sendText(roomId, draft.trim())
            finishSend(result, if (result is ApiResult.Success) draft else null, ChatSendError.Text)
        }
    }

    fun sendPhoto(uri: Uri, capture: File?) {
        if (!::roomId.isInitialized || mutable.value.sending) {
            capture?.delete()
            return
        }
        discardPhoto()
        pendingPhoto = PendingPhoto.Source(uri, capture)
        retryPhoto()
    }

    fun retryPhoto() {
        val photo = pendingPhoto ?: return
        if (mutable.value.sending) return
        mutable.update { it.copy(sending = true, uploadProgress = if (photo is PendingPhoto.Uploaded) null else 0f, sendError = null) }
        viewModelScope.launch {
            val fileId = if (photo is PendingPhoto.Uploaded) photo.id else uploadPhoto(photo) ?: return@launch
            val result = repository.sendImage(roomId, fileId)
            if (result is ApiResult.Success && result.value != null) pendingPhoto = null
            finishSend(result, null, ChatSendError.Photo)
        }
    }

    private suspend fun uploadPhoto(photo: PendingPhoto): String? {
        val bytes = when (photo) {
            is PendingPhoto.Bytes -> photo.bytes
            is PendingPhoto.Source -> try {
                readChatPhoto(context.contentResolver, photo.uri).also { bytes ->
                    photo.capture?.delete()
                    pendingPhoto = PendingPhoto.Bytes(bytes)
                }
            } catch (_: InvalidChatPhoto) {
                discardPhoto()
                failPhoto(ChatSendError.InvalidPhoto)
                return null
            } catch (_: IOException) {
                failPhoto(ChatSendError.Photo)
                return null
            } catch (_: SecurityException) {
                discardPhoto()
                failPhoto(ChatSendError.PhotoUnavailable)
                return null
            }
            is PendingPhoto.Uploaded -> return photo.id
        }
        val result = repository.upload(roomId, bytes) { progress ->
            mutable.update { it.copy(uploadProgress = progress) }
        }
        val fileId = (result as? ApiResult.Success)?.value?.id
        if (fileId == null) {
            if (result is ApiResult.HttpError && result.statusCode == 400) {
                discardPhoto()
                failPhoto(ChatSendError.InvalidPhoto)
            } else {
                failPhoto(ChatSendError.Photo)
            }
            return null
        }
        pendingPhoto = PendingPhoto.Uploaded(fileId)
        mutable.update { it.copy(uploadProgress = null) }
        return fileId
    }

    private suspend fun finishSend(result: ApiResult<ChatMessage?>, sentText: String?, error: ChatSendError) = sync.withLock {
        val message = (result as? ApiResult.Success)?.value
        mutable.update { current ->
            if (message == null) {
                current.copy(sending = false, uploadProgress = null, sendError = error)
            } else {
                current.copy(
                    // The server's copy knows isMine, even if the socket echo arrived first.
                    messages = current.messages.withMessage(message, fromRest = true),
                    sending = false,
                    uploadProgress = null,
                    sentText = sentText,
                    sentCount = current.sentCount + 1,
                )
            }
        }
        if (message != null && !accessDenied) {
            saveCache()
            // Without realtime, others' messages since the last load arrive only by reloading.
            if (!connected) loadLatest(quiet = true)
        }
    }

    fun draftCleared() {
        mutable.update { it.copy(sentText = null) }
    }

    fun cameraUnavailable() {
        failPhoto(ChatSendError.PhotoUnavailable)
    }

    suspend fun photoUrl(id: String) = repository.photoUrl(id)

    private fun failPhoto(error: ChatSendError) {
        mutable.update { it.copy(sending = false, uploadProgress = null, sendError = error) }
    }

    private fun discardPhoto() {
        (pendingPhoto as? PendingPhoto.Source)?.capture?.delete()
        pendingPhoto = null
    }

    override fun onCleared() {
        discardPhoto()
    }
}
