package com.group6.roommate.feature.chore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.feature.room.RoomMember
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private enum class DeadlinePicker { Date, Time }

@Composable
internal fun ChoreEditor(
    draft: ChoreDraft,
    members: List<RoomMember>,
    error: String?,
    busy: Boolean,
    model: ChoresViewModel,
) = ChoreEditor(
    draft = draft,
    members = members,
    error = error,
    busy = busy,
    onChange = model::change,
    onDismiss = model::dismissEditor,
    onSave = model::save,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChoreEditor(
    draft: ChoreDraft,
    members: List<RoomMember>,
    error: String?,
    busy: Boolean,
    onChange: ((ChoreDraft) -> ChoreDraft) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    var picker by remember { mutableStateOf<DeadlinePicker?>(null) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fieldColor = MaterialTheme.colorScheme.surface
    val secondary = RoomMateTheme.colors.textSecondary

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(if (draft.source == null) R.string.chore_create else R.string.chore_edit),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            RmTextField(
                draft.title,
                { value -> if (value.length <= 120) onChange { it.copy(title = value) } },
                stringResource(R.string.chore_title),
                enabled = !busy,
                containerColor = fieldColor,
            )
            RmTextField(
                draft.description,
                { value -> if (value.length <= 2000) onChange { it.copy(description = value) } },
                stringResource(R.string.chore_description),
                enabled = !busy,
                containerColor = fieldColor,
                singleLine = false,
                minLines = 3,
                maxLines = 5,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.chore_deadline), color = secondary, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        onClick = { picker = DeadlinePicker.Date },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.small,
                        color = fieldColor,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_calendar),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                draft.date?.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                                    ?: stringResource(R.string.chore_pick_date),
                                color = if (draft.date != null) MaterialTheme.colorScheme.onSurface else secondary,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Surface(
                        onClick = { picker = DeadlinePicker.Time },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.small,
                        color = fieldColor,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                draft.time?.format(DateTimeFormatter.ofPattern("HH:mm"))
                                    ?: stringResource(R.string.chore_pick_time),
                                color = if (draft.time != null) MaterialTheme.colorScheme.onSurface else secondary,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.chore_priority), color = secondary, style = MaterialTheme.typography.bodySmall)
                RmSegmented(
                    options = ChorePriority.entries.map { stringResource(it.label()) },
                    selectedIndex = ChorePriority.entries.indexOf(draft.priority).coerceAtLeast(0),
                    onSelect = { index ->
                        if (!busy) onChange { it.copy(priority = ChorePriority.entries[index]) }
                    },
                )
            }
            AssigneePicker(draft, members, busy, fieldColor) { id -> onChange { it.copy(assigneeId = id) } }
            if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    stringResource(R.string.room_cancel), onDismiss,
                    modifier = Modifier.weight(1f), variant = RmButtonVariant.Text, enabled = !busy,
                )
                RmButton(
                    stringResource(R.string.chore_save), onSave,
                    modifier = Modifier.weight(1f), enabled = draft.valid && !busy, loading = busy,
                )
            }
        }
    }
    when (picker) {
        DeadlinePicker.Date -> ChooseDate(draft.date, close = { picker = null }) { value ->
            onChange { it.copy(date = value, deadlineChanged = it.deadlineChanged || it.date != value) }
        }
        DeadlinePicker.Time -> ChooseTime(draft.time, close = { picker = null }) { value ->
            onChange { it.copy(time = value, deadlineChanged = it.deadlineChanged || it.time != value) }
        }
        null -> Unit
    }
}

@Composable
private fun AssigneePicker(
    draft: ChoreDraft,
    members: List<RoomMember>,
    busy: Boolean,
    fieldColor: androidx.compose.ui.graphics.Color,
    select: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val member = members.firstOrNull { it.id == draft.assigneeId }
    val name = member?.displayName
        ?: draft.source?.assignee?.takeIf { it.id == draft.assigneeId }?.name
        ?: stringResource(R.string.chore_unassigned)
    val avatarUrl = draft.source?.assignee?.takeIf { it.id == draft.assigneeId }?.avatarUrl
    val hasAssignee = draft.assigneeId != null
    val secondary = RoomMateTheme.colors.textSecondary
    val enabled = !busy && draft.source?.rotationId == null

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth()) {
            Surface(
                onClick = { expanded = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = fieldColor,
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (hasAssignee) {
                        MemberAvatar(name = name, avatarUrl = avatarUrl, size = 24.dp)
                    }
                    Text(
                        stringResource(R.string.chore_assignee_value, name),
                        modifier = Modifier.weight(1f),
                        color = if (enabled) MaterialTheme.colorScheme.onSurface else secondary,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        painterResource(R.drawable.ic_chevron_down),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = secondary,
                    )
                }
            }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.chore_unassigned)) }, onClick = {
                    expanded = false
                    select(null)
                })
                members.forEach { item ->
                    DropdownMenuItem(
                        leadingIcon = { MemberAvatar(name = item.displayName, size = 24.dp) },
                        text = { Text(item.displayName) },
                        onClick = {
                            expanded = false
                            select(item.id)
                        },
                    )
                }
            }
        }
        if (draft.source?.rotationId != null) {
            Text(stringResource(R.string.chore_fixed_assignee), color = secondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChooseDate(initial: LocalDate?, close: () -> Unit, select: (LocalDate) -> Unit) {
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
