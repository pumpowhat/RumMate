package com.group6.roommate.feature.chore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.feature.room.RoomMember
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private enum class DeadlinePicker { Date, Time }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChoreEditor(
    draft: ChoreDraft,
    members: List<RoomMember>,
    error: String?,
    busy: Boolean,
    model: ChoresViewModel,
) {
    var picker by remember { mutableStateOf<DeadlinePicker?>(null) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = model::dismissEditor, sheetState = sheet) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (draft.source == null) R.string.chore_create else R.string.chore_edit),
                style = MaterialTheme.typography.titleLarge,
            )
            RmTextField(
                draft.title,
                { value -> if (value.length <= 120) model.change { it.copy(title = value) } },
                stringResource(R.string.chore_title),
                enabled = !busy,
            )
            OutlinedTextField(
                draft.description,
                { value -> if (value.length <= 2000) model.change { it.copy(description = value) } },
                label = { Text(stringResource(R.string.chore_description)) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                maxLines = 4,
            )
            Text(stringResource(R.string.chore_deadline), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    draft.date?.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) ?: stringResource(R.string.chore_pick_date),
                    onClick = { picker = DeadlinePicker.Date }, modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Secondary, enabled = !busy,
                )
                RmButton(
                    draft.time?.format(DateTimeFormatter.ofPattern("HH:mm")) ?: stringResource(R.string.chore_pick_time),
                    onClick = { picker = DeadlinePicker.Time }, modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Secondary, enabled = !busy,
                )
            }
            Text(stringResource(R.string.chore_priority), style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ChorePriority.entries.forEachIndexed { index, priority ->
                    SegmentedButton(
                        selected = draft.priority == priority,
                        onClick = { model.change { it.copy(priority = priority) } },
                        enabled = !busy,
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = ChorePriority.entries.size),
                        label = {
                            Text(
                                stringResource(priority.label()),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
            AssigneePicker(draft, members, busy) { id -> model.change { it.copy(assigneeId = id) } }
            if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    stringResource(R.string.room_cancel), model::dismissEditor,
                    modifier = Modifier.weight(1f), variant = RmButtonVariant.Secondary, enabled = !busy,
                )
                RmButton(
                    stringResource(R.string.chore_save), model::save,
                    modifier = Modifier.weight(1f), enabled = draft.valid && !busy, loading = busy,
                )
            }
        }
    }
    when (picker) {
        DeadlinePicker.Date -> ChooseDate(draft.date, close = { picker = null }) { value ->
            model.change { it.copy(date = value, deadlineChanged = it.deadlineChanged || it.date != value) }
        }
        DeadlinePicker.Time -> ChooseTime(draft.time, close = { picker = null }) { value ->
            model.change { it.copy(time = value, deadlineChanged = it.deadlineChanged || it.time != value) }
        }
        null -> Unit
    }
}

@Composable
private fun AssigneePicker(draft: ChoreDraft, members: List<RoomMember>, busy: Boolean, select: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val name = members.firstOrNull { it.id == draft.assigneeId }?.displayName
        ?: draft.source?.assignee?.takeIf { it.id == draft.assigneeId }?.name
        ?: stringResource(R.string.chore_unassigned)
    Box(Modifier.fillMaxWidth()) {
        RmButton(
            stringResource(R.string.chore_assignee_value, name), { expanded = true },
            modifier = Modifier.fillMaxWidth(), variant = RmButtonVariant.Secondary,
            enabled = !busy && draft.source?.rotationId == null,
        )
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.chore_unassigned)) }, onClick = {
                expanded = false
                select(null)
            })
            members.forEach { member ->
                DropdownMenuItem(text = { Text(member.displayName) }, onClick = {
                    expanded = false
                    select(member.id)
                })
            }
        }
    }
    if (draft.source?.rotationId != null) {
        Text(stringResource(R.string.chore_fixed_assignee), style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChooseDate(initial: LocalDate?, close: () -> Unit, select: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli())
    DatePickerDialog(
        onDismissRequest = close,
        confirmButton = {
            TextButton(enabled = state.selectedDateMillis != null, onClick = {
                state.selectedDateMillis?.let { select(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                close()
            }) { Text(stringResource(R.string.chore_confirm)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.room_cancel)) } },
    ) { DatePicker(state) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChooseTime(initial: LocalTime?, close: () -> Unit, select: (LocalTime) -> Unit) {
    val suggested = remember { initial ?: LocalTime.now().plusHours(1) }
    val state = rememberTimePickerState(suggested.hour, suggested.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.chore_pick_time)) },
        text = {
            Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                TimePicker(state)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                select(LocalTime.of(state.hour, state.minute))
                close()
            }) { Text(stringResource(R.string.chore_confirm)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.room_cancel)) } },
    )
}
