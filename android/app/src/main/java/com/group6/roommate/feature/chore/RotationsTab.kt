package com.group6.roommate.feature.chore

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.group6.roommate.R
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields

internal fun LazyListScope.rotationsContent(
    state: RotationsState,
    onRetry: () -> Unit,
    onEdit: (ChoreRotation) -> Unit,
    onToggle: (ChoreRotation, Boolean) -> Unit,
) {
    if (state.loading) {
        item(key = "rotations-loading") {
            Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        return
    }
    if (state.loadFailed && state.rotations.isEmpty()) {
        item(key = "rotations-failed") {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(stringResource(R.string.rotation_load_failed))
                TextButton(onClick = onRetry) { Text(stringResource(R.string.room_retry)) }
            }
        }
        return
    }
    if (state.rotations.isEmpty()) {
        item(key = "rotations-empty") {
            Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.rotation_empty),
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        return
    }
    val rosterByRotation = state.roster.groupBy(RosterEntry::rotationId)
    items(state.rotations, key = { "rotation-${it.id}" }) { rotation ->
        RotationCard(
            rotation = rotation,
            entries = rosterByRotation[rotation.id].orEmpty(),
            canAssign = state.canAssign,
            toggling = state.togglingId == rotation.id || state.busy,
            onEdit = { onEdit(rotation) },
            onToggle = { enabled -> onToggle(rotation, enabled) },
        )
    }
}

@Composable
private fun RotationCard(
    rotation: ChoreRotation,
    entries: List<RosterEntry>,
    canAssign: Boolean,
    toggling: Boolean,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.18f else 0.12f
    val queueSummary = rotation.members.sortedBy(RotationMember::position).joinToString(" → ") { it.name }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = scheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (canAssign) Modifier.clickable(enabled = !toggling, onClick = onEdit) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        rotation.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${stringResource(weekdayLongLabel(rotation.dueWeekday))} · ${rotation.dueTime} · ${stringResource(rotation.priority.label())}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (queueSummary.isNotEmpty()) {
                        Text(
                            stringResource(R.string.rotation_queue_order, queueSummary),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (canAssign) {
                    Switch(
                        checked = rotation.enabled,
                        onCheckedChange = onToggle,
                        enabled = !toggling,
                    )
                } else if (!rotation.enabled) {
                    Surface(shape = CircleShape, color = colors.controlFill) {
                        Text(
                            stringResource(R.string.rotation_paused),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            color = colors.textSecondary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            if (entries.isNotEmpty()) {
                HorizontalDivider(color = colors.separator)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    entries.forEach { entry ->
                        RosterRow(entry, softAlpha)
                    }
                }
            } else if (!rotation.enabled) {
                Text(
                    stringResource(R.string.rotation_paused_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun RosterRow(entry: RosterEntry, softAlpha: Float) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val start = LocalDate.parse(entry.periodStart)
    val end = start.plusDays(6)
    val weekNum = start.get(WeekFields.ISO.weekOfWeekBasedYear())
    val rangeText = "${start.dayOfMonth}–${end.format(dayMonthFormat)}"
    val assignee = entry.assignee

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.width(70.dp)) {
            Text(
                stringResource(R.string.rotation_week_number, weekNum),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                lineHeight = 15.sp,
                maxLines = 1,
            )
            Text(
                rangeText,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                lineHeight = 15.sp,
                maxLines = 1,
            )
        }

        if (assignee != null) {
            MemberAvatar(name = assignee.name, avatarUrl = assignee.avatarUrl, size = 30.dp)
        } else {
            Box(
                modifier = Modifier.size(30.dp).background(scheme.error.copy(alpha = softAlpha), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_alert),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = scheme.error,
                )
            }
        }

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                assignee?.name ?: stringResource(R.string.rotation_unassigned),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (assignee != null) scheme.onSurface else scheme.error,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                formatRosterDue(entry.dueAt),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        val (chipBg, chipFg, chipText) = when {
            entry.projected -> Triple(colors.controlFill, colors.textSecondary, R.string.rotation_projected)
            else -> Triple(scheme.primary.copy(alpha = softAlpha), scheme.primary, R.string.rotation_this_week)
        }
        Surface(shape = CircleShape, color = chipBg) {
            Text(
                stringResource(chipText),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                color = chipFg,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

private val dayMonthFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM")
private val rosterDueFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm · dd/MM")
private val vietnamZone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")

private fun formatRosterDue(dueAt: String): String =
    Instant.parse(dueAt).atZone(vietnamZone).format(rosterDueFormat)

@StringRes
internal fun weekdayShortLabel(weekday: Int): Int = when (weekday) {
    1 -> R.string.rotation_mon_short
    2 -> R.string.rotation_tue_short
    3 -> R.string.rotation_wed_short
    4 -> R.string.rotation_thu_short
    5 -> R.string.rotation_fri_short
    6 -> R.string.rotation_sat_short
    else -> R.string.rotation_sun_short
}

@StringRes
internal fun weekdayLongLabel(weekday: Int): Int = when (weekday) {
    1 -> R.string.rotation_mon
    2 -> R.string.rotation_tue
    3 -> R.string.rotation_wed
    4 -> R.string.rotation_thu
    5 -> R.string.rotation_fri
    6 -> R.string.rotation_sat
    else -> R.string.rotation_sun
}

@StringRes
internal fun RotationNotice.label(): Int = when (this) {
    RotationNotice.NoAccess -> R.string.chore_no_permission
    RotationNotice.InvalidInput -> R.string.rotation_invalid_input
    RotationNotice.InvalidMember -> R.string.chore_invalid_assignee
    RotationNotice.Missing -> R.string.rotation_missing
    RotationNotice.Failed -> R.string.chore_failed
}
