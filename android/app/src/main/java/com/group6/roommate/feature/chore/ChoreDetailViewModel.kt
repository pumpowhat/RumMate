package com.group6.roommate.feature.chore

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.chat.readChatPhoto
import com.group6.roommate.feature.room.RoomMember
import com.group6.roommate.feature.room.RoomsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class ChoreDetailNotice {
    Submitted,
    AutoApproved,
    Approved,
    RedoRequested,
    AlreadyProcessed,
    NoAccess,
    InvalidPhoto,
    InvalidInput,
    Deadline,
    Rotation,
    Assignee,
    Missing,
    Failed,
}

internal data class ChoreDetailState(
    val detail: ChoreDetail? = null,
    val submissions: List<ChoreSubmission> = emptyList(),
    val members: List<RoomMember> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val loadFailed: Boolean = false,
    val busy: Boolean = false,
    val uploadingPhoto: Boolean = false,
    val selectedPhotoUri: String? = null,
    val uploadedFileId: String? = null,
    val uploadError: Boolean = false,
    val editDraft: ChoreDraft? = null,
    val editError: ChoreNotice? = null,
    val confirmingDelete: Boolean = false,
)

@HiltViewModel
internal class ChoreDetailViewModel @Inject constructor(
    private val submissionsRepo: ChoreSubmissionsRepository,
    private val choresRepo: ChoresRepository,
    private val rooms: RoomsRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
) : ViewModel() {
    private val mutable = MutableStateFlow(ChoreDetailState())
    val state = mutable.asStateFlow()

    private val _notices = Channel<ChoreDetailNotice>(Channel.BUFFERED)
    val notices = _notices.receiveAsFlow()

    private var roomId: String? = null
    private var choreId: String? = null
    private var uploadJob: Job? = null

    fun open(room: String, chore: String) {
        if (roomId == room && choreId == chore) {
            reload(background = true)
            return
        }
        roomId = room
        choreId = chore
        mutable.value = ChoreDetailState(loading = true)
        reload(background = false)
    }

    fun refresh() {
        mutable.update { it.copy(refreshing = true, loadFailed = false) }
        reload(background = true)
    }

    fun retry() = reload(background = false)

    suspend fun listen(room: String, chore: String) {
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
                    is ChatEvent.ChoreChanged -> if (event.choreId == chore) {
                        reload(background = true)
                    }
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            if (forbidden) return
            delay(retry)
            retry = (retry * 2).coerceAtMost(8_000L)
        }
    }

    private fun reload(background: Boolean) {
        val room = roomId ?: return
        val chore = choreId ?: return
        if (!background) {
            mutable.update { it.copy(loading = true, loadFailed = false) }
        }
        viewModelScope.launch {
            val (detailRes, historyRes, membersRes) = coroutineScope {
                val d = async { submissionsRepo.detail(room, chore) }
                val h = async { submissionsRepo.submissions(room, chore) }
                val m = async { rooms.members(room) }
                Triple(d.await(), h.await(), m.await())
            }
            val detail = (detailRes as? ApiResult.Success)?.value
            if (detail == null) {
                mutable.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        loadFailed = it.detail == null,
                    )
                }
                return@launch
            }
            val resolve = submissionsRepo::resolvePhotoUrl
            val resolvedDetail = detail.copy(
                latestSubmission = detail.latestSubmission?.resolvedPhoto(resolve),
            )
            val resolvedHistory = (historyRes as? ApiResult.Success)?.value
                ?.map { it.resolvedPhoto(resolve) }
                ?: mutable.value.submissions
            val members = (membersRes as? ApiResult.Success)?.value ?: mutable.value.members
            mutable.update {
                it.copy(
                    detail = resolvedDetail,
                    submissions = resolvedHistory,
                    members = members,
                    loading = false,
                    refreshing = false,
                    loadFailed = false,
                )
            }
        }
    }

    /** Starts a new submission; a photo still uploading for the last one must not end up in it. */
    fun prepareSubmitSheet() {
        uploadJob?.cancel()
        mutable.update {
            it.copy(
                selectedPhotoUri = null,
                uploadedFileId = null,
                uploadingPhoto = false,
                uploadError = false,
            )
        }
    }

    fun selectAndUploadPhoto(resolver: ContentResolver, uri: Uri) {
        val room = roomId ?: return
        uploadJob?.cancel()
        mutable.update {
            it.copy(
                selectedPhotoUri = uri.toString(),
                uploadedFileId = null,
                uploadingPhoto = true,
                uploadError = false,
            )
        }
        uploadJob = viewModelScope.launch {
            val bytes = try {
                readChatPhoto(resolver, uri)
            } catch (_: IOException) {
                mutable.update { it.copy(uploadingPhoto = false, uploadError = true) }
                _notices.send(ChoreDetailNotice.InvalidPhoto)
                return@launch
            }
            val result = submissionsRepo.uploadPhoto(room, bytes)
            val uploadedId = (result as? ApiResult.Success)?.value?.id
            if (uploadedId != null) {
                mutable.update {
                    it.copy(uploadingPhoto = false, uploadedFileId = uploadedId, uploadError = false)
                }
            } else {
                mutable.update { it.copy(uploadingPhoto = false, uploadError = true) }
                _notices.send(ChoreDetailNotice.Failed)
            }
        }
    }

    fun submit(rawNote: String, onDone: () -> Unit) {
        val room = roomId ?: return
        val chore = choreId ?: return
        val current = mutable.value
        val fileId = current.uploadedFileId ?: return
        if (current.busy || current.uploadingPhoto) return
        val note = rawNote.trim().ifEmpty { null }
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = submissionsRepo.submit(room, chore, SubmitChoreInput(fileId, note))
            val saved = (result as? ApiResult.Success)?.value
            if (saved != null) {
                mutable.update {
                    it.copy(
                        busy = false,
                        selectedPhotoUri = null,
                        uploadedFileId = null,
                    )
                }
                onDone()
                _notices.send(
                    if (saved.status == SubmissionStatus.APPROVED) ChoreDetailNotice.AutoApproved
                    else ChoreDetailNotice.Submitted,
                )
                reload(background = true)
            } else {
                mutable.update { it.copy(busy = false) }
                val notice = noticeFor(result, reviewing = false)
                _notices.send(notice)
                if (result.isProcessedConflict()) {
                    onDone()
                    reload(background = true)
                }
            }
        }
    }

    fun approve(submissionId: String) {
        val room = roomId ?: return
        val chore = choreId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = submissionsRepo.approve(room, chore, submissionId)
            mutable.update { it.copy(busy = false) }
            if (result is ApiResult.Success && result.value != null) {
                _notices.send(ChoreDetailNotice.Approved)
                reload(background = true)
            } else {
                _notices.send(noticeFor(result, reviewing = true))
                if (result.isProcessedConflict()) reload(background = true)
            }
        }
    }

    fun redo(submissionId: String, rawNote: String, onDone: () -> Unit) {
        val room = roomId ?: return
        val chore = choreId ?: return
        val reviewNote = rawNote.trim()
        if (reviewNote.isEmpty() || mutable.value.busy) return
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = submissionsRepo.redo(room, chore, submissionId, reviewNote)
            mutable.update { it.copy(busy = false) }
            if (result is ApiResult.Success && result.value != null) {
                onDone()
                _notices.send(ChoreDetailNotice.RedoRequested)
                reload(background = true)
            } else {
                _notices.send(noticeFor(result, reviewing = true))
                if (result.isProcessedConflict()) {
                    onDone()
                    reload(background = true)
                }
            }
        }
    }

    // F20 edit/delete preserved on the detail screen
    fun openEdit() {
        val detail = mutable.value.detail ?: return
        if (!detail.canEdit) return
        val due = Instant.parse(detail.dueAt).atZone(ZoneId.systemDefault())
        mutable.update {
            it.copy(
                editError = null,
                editDraft = ChoreDraft(
                    source = detail.toChore(),
                    title = detail.title,
                    description = detail.description.orEmpty(),
                    date = due.toLocalDate(),
                    time = due.toLocalTime(),
                    priority = detail.priority,
                    assigneeId = detail.assignee?.id,
                ),
            )
        }
    }

    fun changeEdit(transform: (ChoreDraft) -> ChoreDraft) = mutable.update {
        if (it.busy) it else it.copy(editDraft = it.editDraft?.let(transform), editError = null)
    }

    fun dismissEdit() = mutable.update { if (it.busy) it else it.copy(editDraft = null, editError = null) }

    fun saveEdit() {
        val room = roomId ?: return
        val draft = mutable.value.editDraft ?: return
        val input = draft.input()
        if (input == null) {
            if (draft.valid) mutable.update { it.copy(editError = ChoreNotice.Deadline) }
            return
        }
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, editError = null) }
        viewModelScope.launch {
            val result = choresRepo.save(room, draft.source?.id, input)
            if (result is ApiResult.Success && result.value != null) {
                mutable.update { it.copy(busy = false, editDraft = null) }
                reload(background = true)
            } else {
                val error = result as? ApiResult.HttpError
                val notice = when (error?.statusCode) {
                    403 -> ChoreNotice.NoAccess
                    404 -> ChoreNotice.Missing
                    409 -> if (error.error?.message?.contains("rotated", true) == true) ChoreNotice.Rotation else ChoreNotice.Submitted
                    422 -> ChoreNotice.Assignee
                    400 -> ChoreNotice.Deadline
                    else -> ChoreNotice.Failed
                }
                mutable.update { it.copy(busy = false, editError = notice) }
            }
        }
    }

    fun confirmDelete(show: Boolean) = mutable.update {
        if (it.busy) it else it.copy(confirmingDelete = show)
    }

    fun deleteChore(onDeleted: () -> Unit) {
        val room = roomId ?: return
        val chore = choreId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = choresRepo.delete(room, chore)
            mutable.update { it.copy(busy = false, confirmingDelete = false) }
            if (result is ApiResult.Success) {
                onDeleted()
            } else {
                _notices.send(noticeFor(result, reviewing = false))
            }
        }
    }

    private fun noticeFor(result: ApiResult<*>, reviewing: Boolean): ChoreDetailNotice =
        when (result) {
            is ApiResult.HttpError -> when (result.statusCode) {
                400 -> ChoreDetailNotice.InvalidInput
                403 -> ChoreDetailNotice.NoAccess
                404 -> ChoreDetailNotice.Missing
                409 -> ChoreDetailNotice.AlreadyProcessed
                422 -> ChoreDetailNotice.InvalidPhoto
                else -> if (reviewing) ChoreDetailNotice.Failed else ChoreDetailNotice.Failed
            }
            else -> ChoreDetailNotice.Failed
        }
}
