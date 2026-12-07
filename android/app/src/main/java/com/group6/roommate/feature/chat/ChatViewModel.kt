package com.group6.roommate.feature.chat

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
)

private sealed interface PendingPhoto {
    data class Source(val uri: Uri, val capture: File?) : PendingPhoto
    data class Bytes(val bytes: ByteArray) : PendingPhoto
    data class Uploaded(val id: String) : PendingPhoto
}

@HiltViewModel
internal class ChatViewModel @Inject constructor(
    private val repository: ChatRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val mutable = MutableStateFlow(ChatState())
    val state = mutable.asStateFlow()
    private lateinit var roomId: String
    private var loadJob: Job? = null
    private var pendingPhoto: PendingPhoto? = null

    fun open(id: String) {
        if (::roomId.isInitialized) return
        roomId = id
        refresh()
    }

    fun refresh() {
        if (!::roomId.isInitialized) return
        loadJob?.cancel()
        load(ChatPage.Latest, null)
    }

    fun loadOlder() {
        val current = mutable.value
        if (current.loading != null || current.endReached) return
        val before = current.messages.lastOrNull()?.id ?: return
        load(ChatPage.Older, before)
    }

    private fun load(page: ChatPage, before: String?) {
        mutable.update { it.copy(loading = page, loadError = null) }
        loadJob = viewModelScope.launch {
            val response = repository.messages(roomId, before)
            val messages = (response as? ApiResult.Success)?.value
            mutable.update { current ->
                if (messages == null) {
                    current.copy(loading = null, loadError = page)
                } else if (page == ChatPage.Older) {
                    val merged = (current.messages + messages).distinctBy(ChatMessage::id)
                    current.copy(messages = merged, loading = null, endReached = messages.size < ChatPageSize)
                } else {
                    val boundary = current.messages.indexOfFirst { it.id == messages.lastOrNull()?.id }
                    val older = if (boundary >= 0) current.messages.drop(boundary + 1) else emptyList()
                    current.copy(
                        messages = messages + older,
                        loading = null,
                        endReached = messages.size < ChatPageSize || (boundary >= 0 && current.endReached),
                    )
                }
            }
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

    private fun finishSend(result: ApiResult<ChatMessage?>, sentText: String?, error: ChatSendError) {
        val message = (result as? ApiResult.Success)?.value
        mutable.update { current ->
            if (message == null) {
                current.copy(sending = false, uploadProgress = null, sendError = error)
            } else {
                current.copy(
                    messages = (listOf(message) + current.messages).distinctBy(ChatMessage::id),
                    sending = false,
                    uploadProgress = null,
                    sentText = sentText,
                    sentCount = current.sentCount + 1,
                )
            }
        }
        if (message != null) refresh()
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
