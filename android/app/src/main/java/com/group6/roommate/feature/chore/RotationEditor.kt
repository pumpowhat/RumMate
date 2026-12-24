package com.group6.roommate.feature.chore

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RotationEditor(
    draft: RotationDraft,
    members: List<RoomMember>,
    error: String?,
    busy: Boolean,
    model: RotationsViewModel,
) {
    var pickingTime by remember { mutableStateOf(false) }
    var pickingDate by remember { mutableStateOf(false) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val fieldColor = scheme.surface
    val secondary = colors.textSecondary
    val softAlpha = if (colors.isDark) 0.22f else 0.13f

    val membersById = remember(members) { members.associateBy(RoomMember::id) }
    val sourceMembersById = remember(draft.source) {
        draft.source?.members.orEmpty().associateBy(RotationMember::id)
    }
    val unselected = remember(members, draft.memberIds) {
        val picked = draft.memberIds.toSet()
        members.filterNot { it.id in picked }
    }

    ModalBottomSheet(
        onDismissRequest = model::dismissEditor,
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (draft.source == null) R.string.rotation_create else R.string.rotation_edit),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            RmTextField(
                draft.title,
                { value -> if (value.length <= 120) model.change { it.copy(title = value) } },
                stringResource(R.string.chore_title),
                enabled = !busy,
                containerColor = fieldColor,
            )
            RmTextField(
                draft.description,
                { value -> if (value.length <= 2000) model.change { it.copy(description = value) } },
                stringResource(R.string.chore_description),
                enabled = !busy,
                containerColor = fieldColor,
                singleLine = false,
                minLines = 1,
                maxLines = 3,
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.chore_priority), color = secondary, style = MaterialTheme.typography.bodySmall)
                RmSegmented(
                    options = ChorePriority.entries.map { stringResource(it.label()) },
                    selectedIndex = ChorePriority.entries.indexOf(draft.priority).coerceAtLeast(0),
                    onSelect = { index ->
                        if (!busy) model.change { it.copy(priority = ChorePriority.entries[index]) }
                    },
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.rotation_repeat), color = secondary, style = MaterialTheme.typography.bodySmall)
                RmSegmented(
                    options = listOf(
                        stringResource(R.string.rotation_unit_day),
                        stringResource(R.string.rotation_unit_week),
                        stringResource(R.string.rotation_unit_month),
                    ),
                    selectedIndex = draft.cadence.ordinal,
                    onSelect = { index ->
                        if (!busy) model.change { it.copy(cadence = RotationCadence.entries[index]) }
                    },
                )
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = fieldColor) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            recurrenceText(draft.cadence, draft.interval),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        OrderButton(
                            label = stringResource(R.string.rotation_interval_less),
                            symbol = "−",
                            enabled = !busy && draft.interval > 1,
                            onClick = { model.change { it.copy(interval = it.interval - 1) } },
                        )
                        OrderButton(
                            label = stringResource(R.string.rotation_interval_more),
                            symbol = "+",
                            enabled = !busy && draft.interval < MAX_ROTATION_INTERVAL,
                            onClick = { model.change { it.copy(interval = it.interval + 1) } },
                        )
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PickerField(
                    label = stringResource(R.string.rotation_start_date),
                    value = draft.startDate.format(startDateFormat),
                    icon = R.drawable.ic_calendar,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = { pickingDate = true },
                )
                PickerField(
                    label = stringResource(R.string.rotation_due_time),
                    value = draft.formattedTime(),
                    icon = R.drawable.ic_clock,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = { pickingTime = true },
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.rotation_members), color = secondary, style = MaterialTheme.typography.bodySmall)
                if (draft.memberIds.isEmpty()) {
                    Text(
                        stringResource(R.string.rotation_pick_members_hint),
                        color = secondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    draft.memberIds.forEachIndexed { index, memberId ->
                        val name = membersById[memberId]?.displayName
                            ?: sourceMembersById[memberId]?.name
                            ?: memberId
                        val avatar = membersById[memberId]?.avatarUrl
                            ?: sourceMembersById[memberId]?.avatarUrl
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = fieldColor,
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "${index + 1}.",
                                    color = scheme.primary,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                                MemberAvatar(name = name, avatarUrl = avatar, size = 28.dp)
                                Text(
                                    name,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                OrderButton(
                                    label = stringResource(R.string.rotation_move_up),
                                    symbol = "↑",
                                    enabled = !busy && index > 0,
                                    onClick = { model.change { it.moveMemberUp(index) } },
                                )
                                OrderButton(
                                    label = stringResource(R.string.rotation_move_down),
                                    symbol = "↓",
                                    enabled = !busy && index < draft.memberIds.lastIndex,
                                    onClick = { model.change { it.moveMemberDown(index) } },
                                )
                                OrderButton(
                                    label = stringResource(R.string.rotation_remove_member),
                                    symbol = "✕",
                                    enabled = !busy,
                                    onClick = { model.change { it.toggleMember(memberId) } },
                                )
                            }
                        }
                    }
                }

                if (unselected.isNotEmpty()) {
                    Text(
                        stringResource(R.string.rotation_add_member),
                        color = secondary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    unselected.forEach { member ->
                        Surface(
                            onClick = { if (!busy) model.change { it.toggleMember(member.id) } },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = colors.controlFill,
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                MemberAvatar(name = member.displayName, avatarUrl = member.avatarUrl, size = 26.dp)
                                Text(
                                    member.displayName,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "+",
                                    color = scheme.primary,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            if (error != null) {
                Text(error, color = scheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    stringResource(R.string.room_cancel),
                    model::dismissEditor,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Text,
                    enabled = !busy,
                )
                RmButton(
                    stringResource(R.string.chore_save),
                    model::save,
                    modifier = Modifier.weight(1f),
                    enabled = draft.valid && !busy,
                    loading = busy,
                )
            }
            if (draft.source != null) {
                TextButton(
                    onClick = { model.confirmDelete(true) },
                    enabled = !busy,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text(stringResource(R.string.rotation_delete), color = scheme.error)
                }
            }
        }
    }

    if (pickingDate) {
        ChooseDate(draft.startDate, close = { pickingDate = false }) { date ->
            model.change { it.copy(startDate = date) }
        }
    }

    if (pickingTime) {
        RotationTimeDialog(
            initial = draft.dueTime,
            onDismiss = { pickingTime = false },
            onSelect = { time ->
                model.change { it.copy(dueTime = time) }
                pickingTime = false
            },
        )
    }
}

private val startDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

@Composable
private fun PickerField(
    label: String,
    value: String,
    @DrawableRes icon: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

@Composable
private fun OrderButton(label: String, symbol: String, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (enabled) colors.controlFill else colors.controlFill.copy(alpha = 0.4f),
        modifier = Modifier.size(32.dp).semantics { contentDescription = label },
    ) {
        androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
            Text(
                symbol,
                color = if (enabled) scheme.onSurface else colors.textSecondary.copy(alpha = 0.45f),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RotationTimeDialog(
    initial: LocalTime,
    onDismiss: () -> Unit,
    onSelect: (LocalTime) -> Unit,
) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chore_pick_time)) },
        text = { TimePicker(state) },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.room_cancel)) }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(LocalTime.of(state.hour, state.minute)) }) {
                Text(stringResource(R.string.chore_confirm))
            }
        },
    )
}
