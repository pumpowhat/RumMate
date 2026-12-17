package com.group6.roommate.feature.receipt

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.chat.InvalidChatPhoto
import com.group6.roommate.feature.chat.readChatPhoto
import com.group6.roommate.feature.expense.ExpenseCategory
import com.group6.roommate.feature.expense.ExpenseRoomMember
import com.group6.roommate.feature.expense.ExpenseRoster
import com.group6.roommate.feature.expense.ExpensesRepository
import com.group6.roommate.feature.expense.PREVIEW_DEBOUNCE_MS
import com.group6.roommate.feature.expense.PreviewShare
import com.group6.roommate.feature.expense.SplitCheck
import com.group6.roommate.feature.expense.SplitDraft
import com.group6.roommate.feature.expense.SplitMode
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.expense.checkSplit
import com.group6.roommate.feature.expense.expenseError
import com.group6.roommate.feature.expense.previewSplitResult
import com.group6.roommate.feature.expense.shiftedMonth
import com.group6.roommate.feature.expense.stepped
import com.group6.roommate.feature.expense.vndOrNull
import com.group6.roommate.feature.expense.withFixed
import com.group6.roommate.feature.expense.withMode
import com.group6.roommate.feature.expense.withPercent
import com.group6.roommate.feature.expense.withToggledMember
import com.group6.roommate.feature.stay.RoomZone
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

internal sealed interface ReceiptStage {
    data class PickPhoto(val error: UiText? = null) : ReceiptStage

    data class Scanning(val uploading: Boolean, val uploadProgress: Float = 0f) : ReceiptStage

    data class Loading(val error: UiText? = null) : ReceiptStage

    data class Draft(
        val draft: ReceiptDraft,
        val photoUrl: String? = null,
        val members: List<ExpenseRoomMember> = emptyList(),
        val myMemberId: String? = null,
        val amountText: String = "",
        val store: String = "",
        val category: ExpenseCategory = ExpenseCategory.Other,
        val spentOn: LocalDate = LocalDate.now(RoomZone),
        val dateWasMissing: Boolean = false,
        val splitDraft: SplitDraft = SplitDraft(),
        val shares: Map<String, PreviewShare> = emptyMap(),
        val splitStatus: UiText? = null,
        val splitOk: Boolean = false,
        val previewing: Boolean = false,
        val submitting: Boolean = false,
        val duplicateWarning: ReceiptDuplicate? = null,
        val actionError: UiText? = null,
    ) : ReceiptStage {
        val amount: Long? get() = amountText.vndOrNull()
        val editable: Boolean get() = draft.status == ReceiptStatus.Draft && draft.canEdit
        val canConfirm: Boolean get() = editable && splitOk && !submitting && (amount ?: 0L) > 0L
        val amountLowConfidence: Boolean get() = isLowConfidence(draft.confidence.total)
        val dateLowConfidence: Boolean get() = dateWasMissing || isLowConfidence(draft.confidence.date)
        val storeLowConfidence: Boolean get() = isLowConfidence(draft.confidence.store)
        val categoryLowConfidence: Boolean get() = isLowConfidence(draft.confidence.category)
    }
}

internal sealed interface ReceiptEvent {
    data class FallbackToManual(val fileId: String) : ReceiptEvent
    data object Confirmed : ReceiptEvent
    data object Cancelled : ReceiptEvent
    data object AlreadyResolved : ReceiptEvent
}

@HiltViewModel
internal class ReceiptViewModel @Inject constructor(
    private val receipts: ReceiptsRepository,
    private val expenses: ExpensesRepository,
    private val chat: ChatRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow<ReceiptStage>(ReceiptStage.PickPhoto())
    val state: StateFlow<ReceiptStage> = _state.asStateFlow()

    private val _events = Channel<ReceiptEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var roomId: String? = null
    private var targetReceiptId: String? = null
    private var duplicatePromptShown = false
    private var previewJob: Job? = null
    private var activeCaptureFile: File? = null

    fun open(roomId: String, receiptId: String?) {
        if (this.roomId != null) return
        this.roomId = roomId
        this.targetReceiptId = receiptId
        if (receiptId != null) {
            loadExisting(receiptId)
        }
    }

    fun reload() {
        val id = targetReceiptId ?: return
        loadExisting(id)
    }

    fun cameraUnavailable() {
        if (_state.value is ReceiptStage.PickPhoto) {
            _state.value = ReceiptStage.PickPhoto(error = UiText(R.string.chat_photo_unavailable))
        }
    }

    fun processPhoto(uri: Uri, captureFile: File?) {
        val room = roomId ?: run {
            captureFile?.delete()
            return
        }
        if (_state.value is ReceiptStage.Scanning) {
            captureFile?.delete()
            return
        }
        activeCaptureFile = captureFile
        _state.value = ReceiptStage.Scanning(uploading = true, uploadProgress = 0f)
        viewModelScope.launch {
            val bytes = try {
                readChatPhoto(context.contentResolver, uri)
            } catch (_: InvalidChatPhoto) {
                _state.value = ReceiptStage.PickPhoto(error = UiText(R.string.chat_invalid_photo))
                return@launch
            } catch (_: IOException) {
                _state.value = ReceiptStage.PickPhoto(error = UiText(R.string.chat_photo_unavailable))
                return@launch
            } catch (_: SecurityException) {
                _state.value = ReceiptStage.PickPhoto(error = UiText(R.string.chat_photo_unavailable))
                return@launch
            } finally {
                captureFile?.delete()
                if (activeCaptureFile === captureFile) activeCaptureFile = null
            }

            val uploadResult = chat.upload(room, bytes) { progress ->
                val current = _state.value
                if (current is ReceiptStage.Scanning && current.uploading) {
                    _state.value = current.copy(uploadProgress = progress)
                }
            }
            val fileId = (uploadResult as? ApiResult.Success)?.value?.id
            if (fileId == null) {
                _state.value = ReceiptStage.PickPhoto(error = uploadError(uploadResult))
                return@launch
            }

            _state.value = ReceiptStage.Scanning(uploading = false, uploadProgress = 1f)
            when (val scanResult = receipts.scan(room, fileId)) {
                is ApiResult.Success -> {
                    val draft = scanResult.value
                    targetReceiptId = draft.id
                    val (roster, photoUrl) = coroutineScope {
                        val rosterTask = async { expenses.roster(room) }
                        val photoTask = async { chat.photoUrl(draft.fileId) }
                        rosterTask.await() to photoTask.await()
                    }
                    if (draft.canEdit && roster !is ApiResult.Success) {
                        _state.value = ReceiptStage.Loading(error = expenseError(roster))
                        return@launch
                    }
                    enterDraft(draft, (roster as? ApiResult.Success)?.value, photoUrl)
                }
                is ApiResult.HttpError -> {
                    when (scanResult.statusCode) {
                        422 -> _events.send(ReceiptEvent.FallbackToManual(fileId))
                        429 -> _state.value = ReceiptStage.PickPhoto(error = UiText(R.string.receipt_error_rate_limit))
                        403 -> _state.value = ReceiptStage.PickPhoto(error = UiText(R.string.receipt_error_forbidden))
                        404 -> _state.value = ReceiptStage.PickPhoto(error = UiText(R.string.receipt_error_not_found))
                        else -> _state.value = ReceiptStage.PickPhoto(error = UiText(R.string.receipt_error_generic))
                    }
                }
                is ApiResult.NetworkError -> {
                    _state.value = ReceiptStage.PickPhoto(error = UiText(R.string.receipt_error_network))
                }
            }
        }
    }

    fun dismissDuplicateWarning() {
        val current = _state.value as? ReceiptStage.Draft ?: return
        _state.value = current.copy(duplicateWarning = null)
    }

    fun setAmount(text: String) = editDraft(split = true) {
        it.copy(amountText = text.filter(Char::isDigit).take(13))
    }

    fun setStore(text: String) = editDraft {
        it.copy(store = text.take(120))
    }

    fun setCategory(category: ExpenseCategory) = editDraft {
        it.copy(category = category)
    }

    fun setSpentOn(date: LocalDate) = editDraft {
        it.copy(spentOn = date)
    }

    fun setMode(mode: SplitMode) = editDraft(split = true) { state ->
        state.copy(splitDraft = state.splitDraft.withMode(mode, state.amount, state.members.map(ExpenseRoomMember::id)))
    }

    fun toggleMember(memberId: String) = editDraft(split = true) { state ->
        state.copy(splitDraft = state.splitDraft.withToggledMember(memberId))
    }

    fun setPercent(memberId: String, text: String) = editDraft(split = true) {
        it.copy(splitDraft = it.splitDraft.withPercent(memberId, text))
    }

    fun setFixed(memberId: String, text: String) = editDraft(split = true) {
        it.copy(splitDraft = it.splitDraft.withFixed(memberId, text))
    }

    fun step(memberId: String, up: Boolean) = editDraft(split = true) { state ->
        state.copy(splitDraft = state.splitDraft.stepped(memberId, up))
    }

    fun shiftMonth(months: Long) = editDraft(split = true) { state ->
        state.copy(splitDraft = state.splitDraft.shiftedMonth(months))
    }

    fun confirm() {
        val current = _state.value as? ReceiptStage.Draft ?: return
        if (!current.canConfirm) return
        val check = checkSplit(current.amount, current.splitDraft, current.members.map(ExpenseRoomMember::id))
        if (check !is SplitCheck.Ready) return
        val split = check.input
        val cleanStore = current.store.trim().ifEmpty { null }
        val input = ConfirmReceiptInput(
            amount = split.amount,
            date = current.spentOn.toString(),
            category = current.category,
            store = cleanStore,
            title = cleanStore,
            splitMode = split.splitMode,
            splits = split.members,
            stayFrom = split.stayFrom,
            stayTo = split.stayTo,
        )
        _state.value = current.copy(submitting = true, actionError = null)
        viewModelScope.launch {
            when (val result = receipts.confirm(current.draft.id, input)) {
                is ApiResult.Success -> _events.send(ReceiptEvent.Confirmed)
                is ApiResult.HttpError -> handleResolveHttpError(
                    receiptId = current.draft.id,
                    statusCode = result.statusCode,
                    unprocessable = expenseError(result, days = split.splitMode == SplitMode.Days),
                )
                is ApiResult.NetworkError -> updateDraftIfSame(current.draft.id) {
                    it.copy(submitting = false, actionError = UiText(R.string.receipt_error_network))
                }
            }
        }
    }

    fun cancel() {
        val current = _state.value as? ReceiptStage.Draft ?: return
        if (!current.editable || current.submitting) return
        _state.value = current.copy(submitting = true, actionError = null)
        viewModelScope.launch {
            when (val result = receipts.cancel(current.draft.id)) {
                is ApiResult.Success -> _events.send(ReceiptEvent.Cancelled)
                is ApiResult.HttpError -> handleResolveHttpError(
                    receiptId = current.draft.id,
                    statusCode = result.statusCode,
                    unprocessable = UiText(R.string.receipt_error_generic),
                )
                is ApiResult.NetworkError -> updateDraftIfSame(current.draft.id) {
                    it.copy(submitting = false, actionError = UiText(R.string.receipt_error_network))
                }
            }
        }
    }

    private suspend fun handleResolveHttpError(
        receiptId: String,
        statusCode: Int,
        unprocessable: UiText,
    ) {
        when (statusCode) {
            409 -> {
                _events.send(ReceiptEvent.AlreadyResolved)
                loadExisting(receiptId)
            }
            403 -> updateDraftIfSame(receiptId) {
                it.copy(submitting = false, actionError = UiText(R.string.receipt_error_forbidden))
            }
            404 -> updateDraftIfSame(receiptId) {
                it.copy(submitting = false, actionError = UiText(R.string.receipt_error_not_found))
            }
            422 -> updateDraftIfSame(receiptId) {
                it.copy(submitting = false, actionError = unprocessable)
            }
            else -> updateDraftIfSame(receiptId) {
                it.copy(submitting = false, actionError = UiText(R.string.receipt_error_generic))
            }
        }
    }

    private fun loadExisting(receiptId: String) {
        val room = roomId ?: return
        previewJob?.cancel()
        _state.value = ReceiptStage.Loading()
        viewModelScope.launch {
            val (draftResult, rosterResult) = coroutineScope {
                val draftTask = async { receipts.get(receiptId) }
                val rosterTask = async { expenses.roster(room) }
                draftTask.await() to rosterTask.await()
            }
            if (draftResult !is ApiResult.Success) {
                _state.value = ReceiptStage.Loading(error = receiptHttpOrNetworkError(draftResult))
                return@launch
            }
            val draft = draftResult.value
            if (draft.status == ReceiptStatus.Draft && draft.canEdit && rosterResult !is ApiResult.Success) {
                _state.value = ReceiptStage.Loading(error = expenseError(rosterResult))
                return@launch
            }
            val photoUrl = chat.photoUrl(draft.fileId)
            enterDraft(draft, (rosterResult as? ApiResult.Success)?.value, photoUrl)
        }
    }

    private fun enterDraft(draft: ReceiptDraft, roster: ExpenseRoster?, photoUrl: String?) {
        val today = LocalDate.now(RoomZone)
        val parsedDate = draft.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val dateMissingOrFuture = parsedDate == null || parsedDate.isAfter(today)
        val spentOn = if (parsedDate != null && !parsedDate.isAfter(today)) parsedDate else today
        val members = roster?.members.orEmpty()
        val editable = draft.status == ReceiptStatus.Draft && draft.canEdit
        val duplicate = if (editable && !duplicatePromptShown) draft.duplicateOf else null
        if (duplicate != null) duplicatePromptShown = true

        _state.value = ReceiptStage.Draft(
            draft = draft,
            photoUrl = photoUrl,
            members = members,
            myMemberId = roster?.myMemberId,
            amountText = draft.total.toString(),
            store = draft.store.orEmpty(),
            category = draft.category,
            spentOn = spentOn,
            dateWasMissing = dateMissingOrFuture,
            splitDraft = SplitDraft(
                mode = draft.defaultSplitMode,
                included = members.map(ExpenseRoomMember::id).toSet(),
            ),
            duplicateWarning = duplicate,
        )
        if (editable) recheck()
    }

    private fun editDraft(split: Boolean = false, change: (ReceiptStage.Draft) -> ReceiptStage.Draft) {
        val current = _state.value as? ReceiptStage.Draft ?: return
        if (!current.editable || current.submitting) return
        _state.value = change(current).copy(actionError = null)
        if (split) recheck()
    }

    private fun recheck() {
        val room = roomId ?: return
        previewJob?.cancel()
        val current = _state.value as? ReceiptStage.Draft ?: return
        if (!current.editable) return
        when (val check = checkSplit(current.amount, current.splitDraft, current.members.map(ExpenseRoomMember::id))) {
            is SplitCheck.Invalid -> _state.value = current.copy(
                splitStatus = check.reason,
                splitOk = false,
                previewing = false,
                shares = emptyMap(),
            )
            is SplitCheck.Ready -> {
                _state.value = current.copy(splitOk = false, previewing = true)
                previewJob = viewModelScope.launch {
                    delay(PREVIEW_DEBOUNCE_MS)
                    val validation = expenses.previewSplitResult(room, check.input)
                    updateDraftIfSame(current.draft.id) {
                        it.copy(
                            previewing = false,
                            splitOk = validation.splitOk,
                            splitStatus = validation.status,
                            shares = validation.shares,
                        )
                    }
                }
            }
        }
    }

    private inline fun updateDraftIfSame(receiptId: String, transform: (ReceiptStage.Draft) -> ReceiptStage.Draft) {
        val current = _state.value as? ReceiptStage.Draft ?: return
        if (current.draft.id == receiptId) {
            _state.value = transform(current)
        }
    }

    private fun uploadError(result: ApiResult<*>): UiText = when {
        result is ApiResult.NetworkError -> UiText(R.string.receipt_error_network)
        result is ApiResult.HttpError && result.statusCode == 400 -> UiText(R.string.chat_invalid_photo)
        result is ApiResult.HttpError && result.statusCode == 403 -> UiText(R.string.receipt_error_forbidden)
        else -> UiText(R.string.chat_upload_failed)
    }

    private fun receiptHttpOrNetworkError(result: ApiResult<*>): UiText = when {
        result is ApiResult.NetworkError -> UiText(R.string.receipt_error_network)
        result is ApiResult.HttpError && result.statusCode == 403 -> UiText(R.string.receipt_error_forbidden)
        result is ApiResult.HttpError && result.statusCode == 404 -> UiText(R.string.receipt_error_not_found)
        else -> UiText(R.string.receipt_error_generic)
    }

    override fun onCleared() {
        activeCaptureFile?.delete()
        activeCaptureFile = null
    }
}
