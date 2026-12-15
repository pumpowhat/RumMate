package com.group6.roommate.feature.utility

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.chat.readChatPhoto
import com.group6.roommate.feature.expense.ExpensesRepository
import com.group6.roommate.feature.expense.UiText
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class UtilityWrite(val busy: Boolean = false, val error: UiText? = null)

@HiltViewModel
internal class UtilitiesViewModel @Inject constructor(
    private val utilities: UtilitiesRepository,
    private val photos: ChatRepository,
    private val expenses: ExpensesRepository,
) : ViewModel() {
    private val _write = MutableStateFlow(UtilityWrite())
    val write = _write.asStateFlow()

    suspend fun history(roomId: String, kind: UtilityKind) = utilities.history(roomId, kind)
    suspend fun tariff(roomId: String, kind: UtilityKind) = utilities.tariff(roomId, kind)
    suspend fun preview(roomId: String, input: MeterPreviewInput) = utilities.preview(roomId, input)
    suspend fun roster(roomId: String) = expenses.roster(roomId)
    suspend fun photoUrl(id: String) = photos.photoUrl(id)

    fun clearError() { if (!_write.value.busy) _write.value = UtilityWrite() }

    fun saveTariff(roomId: String, kind: UtilityKind, input: TariffInput, onSaved: () -> Unit) =
        mutate({ utilities.saveTariff(roomId, kind, input) }) { onSaved() }

    fun saveReading(
        roomId: String,
        resolver: ContentResolver,
        photo: Uri,
        input: MeterPreviewInput,
        onSaved: () -> Unit,
    ) = mutate({
        val bytes = try {
            readChatPhoto(resolver, photo)
        } catch (_: IOException) {
            return@mutate ApiResult.HttpError(READ_PHOTO_ERROR, null)
        } catch (_: SecurityException) {
            return@mutate ApiResult.HttpError(READ_PHOTO_ERROR, null)
        }
        when (val upload = photos.upload(roomId, bytes) {}) {
            is ApiResult.Success -> upload.value?.let {
                utilities.saveReading(
                    roomId, MeterInput(input.kind, input.periodStart, input.startIndex, input.endIndex, it.id),
                )
            } ?: ApiResult.HttpError(READ_PHOTO_ERROR, null)
            is ApiResult.HttpError -> upload
            is ApiResult.NetworkError -> upload
        }
    }) { onSaved() }

    fun createExpense(roomId: String, readingId: String, input: MeterExpenseInput, onSaved: (String) -> Unit) =
        mutate({ utilities.createExpense(roomId, readingId, input) }) { onSaved(it.id) }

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

private const val READ_PHOTO_ERROR = -1

internal fun ApiResult<*>.tariffMissing(): Boolean =
    this is ApiResult.HttpError && statusCode == 422 && error?.message == "Tariff not set"

internal fun ApiResult<*>.utilityError(): UiText = UiText(
    when (this) {
        is ApiResult.HttpError -> when {
            tariffMissing() -> R.string.utility_tariff_missing
            statusCode == READ_PHOTO_ERROR -> R.string.utility_photo_error
            statusCode == 403 -> R.string.utility_forbidden
            statusCode == 409 && error?.message == "Reading already exists" -> R.string.utility_reading_exists
            statusCode == 409 && error?.message == "A tariff version already exists on this date" -> R.string.utility_tariff_exists
            statusCode == 409 -> R.string.utility_expense_exists
            statusCode == 422 -> R.string.utility_cannot_process
            else -> R.string.utility_request_error
        }
        else -> R.string.utility_request_error
    },
)
