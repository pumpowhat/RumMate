package com.group6.roommate.feature.announcement

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.readChatPhoto
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class BoardNotice { Gone, Failed, UploadFailed }

internal data class AnnouncementDraft(
    val id: String? = null,
    val title: String = "",
    val body: String = "",
    val imageFileId: String? = null,
    val pickedImage: Uri? = null,
)

internal data class ReadersPanel(
    val postId: String,
    val people: List<AnnouncementReader>? = null,
    val failed: Boolean = false,
)

internal data class AnnouncementsState(
    val items: List<Announcement> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val feedFailed: Boolean = false,
    val busy: Boolean = false,
    val detail: Announcement? = null,
    val readers: ReadersPanel? = null,
    val draft: AnnouncementDraft? = null,
    val draftError: BoardNotice? = null,
    val notice: BoardNotice? = null,
)

@HiltViewModel
internal class AnnouncementsViewModel @Inject constructor(
    private val repository: AnnouncementsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val mutableState = MutableStateFlow(AnnouncementsState())
    val state = mutableState.asStateFlow()
    private lateinit var roomId: String
    private var feedJob: Job? = null
    private var detailJob: Job? = null
    private var readersJob: Job? = null

    fun open(id: String) {
        if (::roomId.isInitialized) return
        roomId = id
        refresh()
    }

    fun refresh() {
        if (!::roomId.isInitialized) return
        feedJob?.cancel()
        loadPage(null)
    }

    fun more() {
        if (state.value.loading || state.value.busy) return
        state.value.nextCursor?.let(::loadPage)
    }

    private fun loadPage(cursor: String?) {
        mutableState.update { it.copy(loading = true, refreshing = cursor == null && it.items.isNotEmpty(), feedFailed = false) }
        feedJob = viewModelScope.launch {
            when (val result = repository.list(roomId, cursor)) {
                is ApiResult.Success -> mutableState.update { current ->
                    val page = result.value
                    current.copy(
                        items = if (cursor == null) page.items else (current.items + page.items).distinctBy(Announcement::id),
                        nextCursor = page.nextCursor,
                        loading = false,
                        refreshing = false,
                    )
                }
                else -> mutableState.update { it.copy(loading = false, refreshing = false, feedFailed = true) }
            }
        }
    }

    fun show(post: Announcement) {
        detailJob?.cancel()
        mutableState.update { it.copy(detail = post) }
        detailJob = viewModelScope.launch {
            if (!post.readByMe && !post.canEdit) {
                val result = repository.markRead(roomId, post.id)
                if (reportGone(result, post.id)) return@launch
                if (result !is ApiResult.Success) notice(BoardNotice.Failed)
            }
            when (val result = repository.get(roomId, post.id)) {
                is ApiResult.Success -> mutableState.update { current ->
                    val latest = result.value
                    current.copy(
                        detail = if (current.detail?.id == latest.id) latest else current.detail,
                        items = current.items.map { if (it.id == latest.id) latest else it },
                    )
                }
                else -> if (!reportGone(result, post.id)) notice(BoardNotice.Failed)
            }
        }
    }

    fun dismissDetail() {
        // Let an already-started read finish when the detail closes.
        mutableState.update { it.copy(detail = null) }
    }

    fun readers(id: String) {
        readersJob?.cancel()
        mutableState.update { it.copy(readers = ReadersPanel(id)) }
        readersJob = viewModelScope.launch {
            when (val result = repository.readers(roomId, id)) {
                is ApiResult.Success -> mutableState.update { it.copy(readers = ReadersPanel(id, result.value)) }
                else -> if (!reportGone(result, id)) {
                    mutableState.update { it.copy(readers = ReadersPanel(id, failed = true)) }
                }
            }
        }
    }

    fun dismissReaders() {
        readersJob?.cancel()
        mutableState.update { it.copy(readers = null) }
    }

    fun edit(post: Announcement?) {
        if (state.value.busy) return
        val draft = post?.let { AnnouncementDraft(it.id, it.title.orEmpty(), it.body, it.imageFileId) }
            ?: AnnouncementDraft()
        mutableState.update { it.copy(draft = draft, draftError = null) }
    }

    fun changeDraft(change: (AnnouncementDraft) -> AnnouncementDraft) {
        mutableState.update { current ->
            if (current.busy) current else current.copy(draft = current.draft?.let(change), draftError = null)
        }
    }

    fun dismissDraft() {
        if (!state.value.busy) mutableState.update { it.copy(draft = null, draftError = null) }
    }

    fun save() {
        val draft = state.value.draft ?: return
        if (draft.body.isBlank()) return
        mutate {
            val imageId = if (draft.pickedImage != null && draft.imageFileId == null) {
                upload(draft.pickedImage) ?: return@mutate
            } else {
                draft.imageFileId
            }
            val result = repository.save(
                roomId, draft.id, AnnouncementInput(draft.title.trim().ifEmpty { null }, draft.body.trim(), imageId),
            )
            if (result is ApiResult.Success) {
                mutableState.update { it.copy(draft = null) }
                refresh()
            } else if (draft.id == null || !reportGone(result, draft.id)) {
                mutableState.update { it.copy(draftError = BoardNotice.Failed) }
            }
        }
    }

    fun setPinned(post: Announcement) = mutate {
        finishMutation(repository.setPinned(roomId, post.id, post.pinnedAt == null), post.id)
    }

    fun delete(id: String) = mutate { finishMutation(repository.delete(roomId, id), id) }

    suspend fun photoUrl(id: String) = repository.photoUrl(id)

    fun clearNotice() = mutableState.update { it.copy(notice = null) }

    private suspend fun upload(uri: Uri): String? {
        val photo = try {
            readChatPhoto(context.contentResolver, uri)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        val result = photo?.let { repository.upload(roomId, it) }
        val id = (result as? ApiResult.Success)?.value?.id
        mutableState.update { current ->
            if (id == null) current.copy(draftError = BoardNotice.UploadFailed)
            else current.copy(draft = current.draft?.copy(imageFileId = id))
        }
        return id
    }

    private fun mutate(work: suspend () -> Unit) {
        if (state.value.busy || !::roomId.isInitialized) return
        mutableState.update { it.copy(busy = true, draftError = null) }
        viewModelScope.launch {
            try {
                work()
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    private fun finishMutation(result: ApiResult<*>, id: String) {
        if (result is ApiResult.Success) refresh()
        else if (!reportGone(result, id)) notice(BoardNotice.Failed)
    }

    private fun reportGone(result: ApiResult<*>, id: String): Boolean {
        if (result !is ApiResult.HttpError || result.statusCode != 404) return false
        mutableState.update { current ->
            current.copy(
                items = current.items.filterNot { it.id == id },
                detail = current.detail?.takeUnless { it.id == id },
                readers = current.readers?.takeUnless { it.postId == id },
                draft = current.draft?.takeUnless { it.id == id },
                notice = BoardNotice.Gone,
            )
        }
        refresh()
        return true
    }

    private fun notice(message: BoardNotice) = mutableState.update { it.copy(notice = message) }
}
