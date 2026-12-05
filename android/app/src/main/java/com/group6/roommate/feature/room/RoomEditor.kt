package com.group6.roommate.feature.room

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.RoomMateTheme
import kotlinx.coroutines.launch

internal class RoomEditorModel(private val rooms: RoomsRepository) : ViewModel() {
    var saving by mutableStateOf(false)
        private set
    var result by mutableStateOf<ApiResult<SavedRoom>?>(null)
        private set

    fun save(roomId: String?, input: RoomInput) {
        if (saving || result is ApiResult.Success) return
        saving = true
        result = null
        viewModelScope.launch {
            try {
                result = rooms.save(roomId, input)
            } finally {
                saving = false
            }
        }
    }

    fun clearResult() {
        result = null
    }
}

@Composable
internal fun RoomEditor(
    rooms: RoomsRepository,
    room: RoomDetails?,
    onCancel: (() -> Unit)? = null,
    onSaved: (SavedRoom) -> Unit,
) {
    val model: RoomEditorModel = viewModel(
        factory = viewModelFactory { initializer { RoomEditorModel(rooms) } },
    )
    var name by rememberSaveable(room?.id) { mutableStateOf(room?.name.orEmpty()) }
    var address by rememberSaveable(room?.id) { mutableStateOf(room?.address.orEmpty()) }
    var maxMembers by rememberSaveable(room?.id) { mutableStateOf((room?.maxMembers ?: 4).toString()) }
    val capacity = maxMembers.toIntOrNull()
    val nameError = if (name.isNotEmpty() && name.isBlank()) stringResource(R.string.room_name_required) else null
    val capacityError = if (capacity == null || capacity < 1) stringResource(R.string.room_capacity_invalid) else null
    val result = model.result
    val fieldColor = MaterialTheme.colorScheme.surface

    LaunchedEffect(result) {
        if (result is ApiResult.Success) {
            model.clearResult()
            onSaved(result.value)
        }
    }
    val cancel = if (onCancel != null) {
        {
            model.clearResult()
            onCancel()
        }
    } else {
        null
    }
    BackHandler(enabled = model.saving || cancel != null) {
        if (!model.saving) cancel?.invoke()
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        RmListGroup {
            val fieldPadding = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            RmTextField(
                value = name,
                onValueChange = {
                    name = it
                    model.clearResult()
                },
                label = stringResource(R.string.room_name),
                modifier = fieldPadding,
                placeholder = stringResource(R.string.room_name_example),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                error = nameError,
                enabled = !model.saving,
                containerColor = fieldColor,
                grouped = true,
            )
            RoomEditorDivider()
            RmTextField(
                value = address,
                onValueChange = {
                    address = it
                    model.clearResult()
                },
                label = stringResource(R.string.room_address_optional),
                modifier = fieldPadding,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                enabled = !model.saving,
                containerColor = fieldColor,
                grouped = true,
            )
            RoomEditorDivider()
            RmTextField(
                value = maxMembers,
                onValueChange = {
                    maxMembers = it.filter(Char::isDigit)
                    model.clearResult()
                },
                label = stringResource(R.string.room_capacity),
                modifier = fieldPadding,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                error = capacityError,
                enabled = !model.saving,
                containerColor = fieldColor,
                grouped = true,
            )
        }
        if (result is ApiResult.HttpError || result is ApiResult.NetworkError) {
            RoomError(result, fallback = R.string.room_save_failed)
        }
        RmButton(
            text = stringResource(if (room == null) R.string.room_create else R.string.room_save),
            onClick = {
                val max = capacity ?: return@RmButton
                model.save(room?.id, RoomInput(name.trim(), address.trim().ifBlank { null }, max))
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = name.isNotBlank() && capacityError == null,
            loading = model.saving,
        )
        if (cancel != null) {
            RmButton(
                text = stringResource(R.string.room_cancel),
                onClick = cancel,
                modifier = Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Link,
                enabled = !model.saving,
            )
        }
    }
}

@Composable
private fun RoomEditorDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = RoomMateTheme.colors.separator)
}

@Composable
internal fun RoomInitial(name: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
        contentColor = MaterialTheme.colorScheme.primary,
    ) {
        Box(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(name.trim().take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
internal fun RoomLoading() {
    Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
internal fun RoomFailure(result: ApiResult<*>, onRetry: () -> Unit) {
    RoomError(result, fallback = R.string.room_load_failed)
    RmButton(stringResource(R.string.room_retry), onRetry, variant = RmButtonVariant.Text)
}

@Composable
internal fun RoomError(result: ApiResult<*>, @StringRes fallback: Int) {
    val message = when ((result as? ApiResult.HttpError)?.statusCode) {
        401 -> R.string.room_sign_in
        403, 404 -> R.string.room_access_denied
        409 -> R.string.room_archive_blocked
        422 -> R.string.room_capacity_below_members
        else -> fallback
    }
    Text(stringResource(message), color = MaterialTheme.colorScheme.error)
}
