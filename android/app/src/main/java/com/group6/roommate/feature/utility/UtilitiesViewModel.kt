package com.group6.roommate.feature.utility

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.chat.readChatPhoto
import com.group6.roommate.feature.expense.ExpenseRoster
import com.group6.roommate.feature.expense.ExpensesRepository
import com.group6.roommate.feature.expense.SplitDraft
import com.group6.roommate.feature.expense.SplitMode
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.expense.evenSplit
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class UtilityWrite(val busy: Boolean = false, val error: UiText? = null)

internal data class UtilityRoomKind(val roomId: String, val kind: UtilityKind)

internal data class UtilityExpenseDraft(val readingId: String, val split: SplitDraft)

internal sealed interface MeterScanState {
    data object Idle : MeterScanState
    data object Scanning : MeterScanState
    data class Done(val uri: String, val scan: MeterScan) : MeterScanState
    data class Failed(val message: UiText) : MeterScanState
}

@HiltViewModel
internal class UtilitiesViewModel @Inject constructor(
    private val utilities: UtilitiesRepository,
    private val photos: ChatRepository,
    private val expenses: ExpensesRepository,
) : ViewModel() {
    private val _write = MutableStateFlow(UtilityWrite())
    val write = _write.asStateFlow()

    private val historyQuery = UtilityQuery<UtilityRoomKind, MeterHistory?>(viewModelScope) {
        utilities.history(it.roomId, it.kind)
    }
    val history = historyQuery.state

    private val tariffQuery = UtilityQuery<UtilityRoomKind, UtilityTariff?>(viewModelScope) {
        utilities.tariff(it.roomId, it.kind)
    }
    val tariff = tariffQuery.state

    private val previewQuery = UtilityQuery<Pair<String, MeterPreviewInput>, MeterPreview?>(viewModelScope) { (roomId, input) ->
        delay(300)
        utilities.preview(roomId, input)
    }
    val preview = previewQuery.state

    private val rosterQuery = UtilityQuery(viewModelScope, expenses::roster)
    val roster = rosterQuery.state

    private val _expenseDraft = MutableStateFlow<UtilityExpenseDraft?>(null)
    val expenseDraft = _expenseDraft.asStateFlow()

    private val _scan = MutableStateFlow<MeterScanState>(MeterScanState.Idle)
    val scan = _scan.asStateFlow()

    private var uploaded: Pair<String, String>? = null
    private var scanJob: Job? = null

    fun loadHistory(key: UtilityRoomKind, force: Boolean = false) = historyQuery.load(key, force)
    fun loadTariff(key: UtilityRoomKind, force: Boolean = false) = tariffQuery.load(key, force)
    fun loadRoster(roomId: String, force: Boolean = false) = rosterQuery.load(roomId, force)
    fun loadPreview(key: Pair<String, MeterPreviewInput>?, force: Boolean = false) {
        if (key == null) previewQuery.invalidate() else previewQuery.load(key, force)
    }

    fun invalidateHistory() = historyQuery.invalidate()
    fun invalidatePreview() = previewQuery.invalidate()

    fun prepareExpenseDraft(reading: MeterReading, roster: ExpenseRoster) {
        if (_expenseDraft.value?.readingId == reading.id) return
        val month = YearMonth.parse(reading.periodStart.take(7))
        val ids = roster.members.map { it.id }
        _expenseDraft.value = UtilityExpenseDraft(
            reading.id,
            SplitDraft(
                mode = SplitMode.Days,
                included = ids.toSet(),
                percents = evenSplit(100, ids),
                fixed = evenSplit(reading.amount, ids),
                stayFrom = month.atDay(1),
                stayTo = month.atEndOfMonth(),
            ),
        )
    }

    fun changeExpenseDraft(split: SplitDraft) {
        _expenseDraft.value = _expenseDraft.value?.copy(split = split)
        clearError()
    }

    fun clearExpenseDraft() {
        _expenseDraft.value = null
        clearError()
    }

    suspend fun photoUrl(id: String) = photos.photoUrl(id)

    fun clearError() { if (!_write.value.busy) _write.value = UtilityWrite() }

    fun clearScan() {
        scanJob?.cancel()
        _scan.value = MeterScanState.Idle
    }

    fun scanReading(
        roomId: String,
        resolver: ContentResolver,
        uri: Uri,
        kind: UtilityKind,
        periodStart: String,
    ) {
        if (_scan.value is MeterScanState.Scanning) return
        _scan.value = MeterScanState.Scanning
        scanJob = viewModelScope.launch {
            val fileId = when (val upload = uploadPhoto(roomId, resolver, uri)) {
                is ApiResult.Success -> upload.value
                is ApiResult.HttpError -> {
                    _scan.value = MeterScanState.Failed(upload.scanError())
                    return@launch
                }
                is ApiResult.NetworkError -> {
                    _scan.value = MeterScanState.Failed(upload.scanError())
                    return@launch
                }
            }
            val result = utilities.scanReading(roomId, MeterScanInput(kind, fileId, periodStart))
            val scan = (result as? ApiResult.Success)?.value
            _scan.value = if (scan != null) {
                MeterScanState.Done(uri.toString(), scan)
            } else {
                MeterScanState.Failed(result.scanError())
            }
        }
    }

    fun saveTariff(roomId: String, kind: UtilityKind, input: TariffInput, onSaved: () -> Unit) =
        mutate({ utilities.saveTariff(roomId, kind, input) }) { onSaved() }

    fun saveReading(
        roomId: String,
        resolver: ContentResolver,
        photo: Uri,
        input: MeterPreviewInput,
        onSaved: () -> Unit,
    ) = mutate({
        when (val upload = uploadPhoto(roomId, resolver, photo)) {
            is ApiResult.Success -> {
                val result = utilities.saveReading(
                    roomId, MeterInput(input.kind, input.periodStart, input.startIndex, input.endIndex, upload.value),
                )
                if (result is ApiResult.HttpError && result.statusCode == 409) {
                    loadHistory(UtilityRoomKind(roomId, input.kind), force = true)
                }
                result
            }
            is ApiResult.HttpError -> upload
            is ApiResult.NetworkError -> upload
        }
    }) { onSaved() }

    private suspend fun uploadPhoto(roomId: String, resolver: ContentResolver, uri: Uri): ApiResult<String> {
        val uriKey = uri.toString()
        uploaded?.takeIf { it.first == uriKey }?.let { return ApiResult.Success(it.second) }
        val bytes = try {
            readChatPhoto(resolver, uri)
        } catch (_: IOException) {
            return ApiResult.HttpError(READ_PHOTO_ERROR, null)
        } catch (_: SecurityException) {
            return ApiResult.HttpError(READ_PHOTO_ERROR, null)
        }
        return when (val upload = photos.upload(roomId, bytes) {}) {
            is ApiResult.Success -> upload.value?.let {
                uploaded = uriKey to it.id
                ApiResult.Success(it.id)
            } ?: ApiResult.HttpError(READ_PHOTO_ERROR, null)
            is ApiResult.HttpError -> upload
            is ApiResult.NetworkError -> upload
        }
    }

    fun createExpense(roomId: String, readingId: String, input: MeterExpenseInput, onSaved: (String) -> Unit) =
        mutate({ utilities.createExpense(roomId, readingId, input) }) { onSaved(it.id) }

    fun deleteReading(key: UtilityRoomKind, readingId: String, onDeleted: () -> Unit) = mutate({
        when (val response = utilities.deleteReading(key.roomId, readingId)) {
            is ApiResult.Success -> ApiResult.Success(Unit)
            is ApiResult.HttpError -> response
            is ApiResult.NetworkError -> response
        }
    }) {
        loadHistory(key, force = true)
        onDeleted()
    }

    private fun <T : Any> mutate(action: suspend () -> ApiResult<T?>, onSaved: (T) -> Unit) {
        if (_write.value.busy) return
        _write.value = UtilityWrite(busy = true)
        viewModelScope.launch {
            val result = action()
            val value = (result as? ApiResult.Success)?.value
            _write.value = UtilityWrite(error = if (value == null) result.utilityError() else null)
            if (value != null) onSaved(value)
        }
    }
}

/** Retains the current response across configuration changes and cancels obsolete requests. */
private class UtilityQuery<K : Any, T>(
    private val scope: CoroutineScope,
    private val fetch: suspend (K) -> ApiResult<T>,
) {
    private val _state = MutableStateFlow<Pair<K, ApiResult<T>>?>(null)
    val state = _state.asStateFlow()
    private var key: K? = null
    private var job: Job? = null

    fun load(key: K, force: Boolean) {
        if (!force && this.key == key) return
        invalidate()
        this.key = key
        job = scope.launch { _state.value = key to fetch(key) }
    }

    fun invalidate() {
        job?.cancel()
        key = null
        _state.value = null
    }
}

private const val READ_PHOTO_ERROR = -1

internal fun ApiResult<*>.tariffMissing(): Boolean =
    this is ApiResult.HttpError && statusCode == 422 && error?.message == "Tariff not set"

private fun ApiResult<*>.scanError(): UiText = UiText(
    when (this) {
        is ApiResult.HttpError -> when (statusCode) {
            429 -> R.string.utility_ocr_rate_limited
            422 -> R.string.utility_ocr_unreadable
            READ_PHOTO_ERROR -> R.string.utility_photo_error
            else -> R.string.utility_ocr_failed
        }
        else -> R.string.utility_ocr_failed
    },
)

internal fun ApiResult<*>.utilityError(): UiText = UiText(
    when (this) {
        is ApiResult.HttpError -> when {
            tariffMissing() -> R.string.utility_tariff_missing
            statusCode == READ_PHOTO_ERROR -> R.string.utility_photo_error
            statusCode == 403 -> R.string.utility_forbidden
            statusCode == 409 -> when (error?.message) {
                "Reading already exists" -> R.string.utility_reading_exists
                "A later reading already exists" -> R.string.utility_later_reading_exists
                "A tariff version already exists on this date" -> R.string.utility_tariff_exists
                "Expense already exists for this reading" -> R.string.utility_expense_exists
                "Delete the expense of this reading first" -> R.string.utility_delete_expense_first
                "Only the latest reading can be deleted" -> R.string.utility_delete_latest_only
                else -> R.string.utility_request_error
            }
            statusCode == 404 && error?.message == "Meter reading not found" -> R.string.utility_reading_not_found
            statusCode == 422 -> R.string.utility_cannot_process
            else -> R.string.utility_request_error
        }
        else -> R.string.utility_request_error
    },
)
