package com.group6.roommate.feature.charge

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.CategoryBadge
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.ExpenseLoading
import com.group6.roommate.feature.expense.ExpenseSectionLabel
import com.group6.roommate.feature.expense.longLabel
import com.group6.roommate.feature.expense.shortDate
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme

/** F14: recurring charges with their pause switch, and the periods created so far. */
@Composable
internal fun ChargesScreen(roomId: String, open: (RmRoutes.Feature) -> Unit, model: ChargesViewModel = hiltViewModel()) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId) { model.refresh(roomId) }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val charges = state.charges
            if (state.canManage) {
                RmButton(stringResource(R.string.charge_add), { open(RmRoutes.NewCharge) }, Modifier.fillMaxWidth())
            }
            state.error?.let { ExpenseErrorText(it) }
            if (charges == null) {
                if (state.error == null) {
                    ExpenseLoading()
                } else {
                    RmButton(stringResource(R.string.expense_retry), { model.refresh(roomId) }, variant = RmButtonVariant.Link)
                }
                return@Column
            }
            if (charges.isEmpty()) {
                Text(
                    stringResource(if (state.canManage) R.string.charge_empty_owner else R.string.charge_empty),
                    color = RoomMateTheme.colors.textSecondary,
                )
            }
            charges.forEach { charge ->
                ChargeCard(
                    charge,
                    canManage = state.canManage,
                    toggling = state.togglingId != null,
                    onEdit = { open(RmRoutes.EditCharge(charge.id)) },
                    onToggle = { model.setActive(roomId, charge, it) },
                )
            }
            if (state.periods.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpenseSectionLabel(R.string.charge_periods)
                    RmListGroup {
                        state.periods.forEachIndexed { index, period ->
                            RmListRow(
                                title = period.title,
                                subtitle = "${formatVnd(period.amount)} · ${period.dueOn.shortDate()}",
                                trailing = { PeriodChip(period) },
                                onClick = period.expenseId?.let { { open(RmRoutes.ExpenseDetail(it)) } },
                                showDivider = index < state.periods.lastIndex,
                            )
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.charge_note),
                Modifier.padding(horizontal = 4.dp),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun ChargeCard(
    charge: RecurringCharge,
    canManage: Boolean,
    toggling: Boolean,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val colors = RoomMateTheme.colors
    val active = charge.status == ChargeStatus.Active
    val editable = canManage && charge.status != ChargeStatus.Ended
    Surface(
        Modifier.fillMaxWidth().alpha(if (active) 1f else 0.7f),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier.then(if (editable) Modifier.clickable(onClick = onEdit) else Modifier).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CategoryBadge(charge.category)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            charge.name,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            formatVnd(charge.amount),
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        "${dueText(charge.cycle, charge.dueDay)} · ${stringResource(charge.splitMode.longLabel)}",
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        stringResource(R.string.charge_paid_by, charge.payer.displayName),
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            HorizontalDivider(color = colors.separator, thickness = 0.5.dp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    nextText(charge),
                    Modifier.weight(1f),
                    color = if (charge.status == ChargeStatus.Paused) colors.warning else colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (editable) {
                    val label = stringResource(if (active) R.string.charge_pause else R.string.charge_resume, charge.name)
                    Switch(
                        checked = active,
                        onCheckedChange = onToggle,
                        enabled = !toggling,
                        modifier = Modifier.semantics { contentDescription = label },
                    )
                }
            }
        }
    }
}

/** "Hằng tháng · ngày 5" or "Hằng tuần · Thứ Sáu". */
@Composable
internal fun dueText(cycle: ChargeCycle, dueDay: Int): String = when (cycle) {
    ChargeCycle.Monthly -> stringResource(R.string.charge_due_monthly, dueDay)
    ChargeCycle.Weekly -> stringResource(R.string.charge_due_weekly, weekdayName(dueDay))
}

/** [day] is 1 (Monday) to 7 (Sunday), as the server counts. */
@Composable
internal fun weekdayName(day: Int): String = stringArrayResource(R.array.charge_weekdays)[(day - 1).coerceIn(0, 6)]

@Composable
private fun nextText(charge: RecurringCharge): String {
    val next = charge.nextDueOn
    return when {
        charge.status == ChargeStatus.Ended -> stringResource(R.string.charge_ended)
        charge.status == ChargeStatus.Paused -> stringResource(R.string.charge_paused)
        next == null -> stringResource(R.string.charge_no_next)
        charge.remindDaysBefore == 0 -> stringResource(R.string.charge_next, next.shortDate())
        else -> stringResource(R.string.charge_next_remind, next.shortDate(), charge.remindDaysBefore)
    }
}

@Composable
private fun PeriodChip(period: ChargePeriod) {
    val colors = RoomMateTheme.colors
    val (text, color) = when (period.status) {
        PeriodStatus.Upcoming -> stringResource(R.string.charge_period_upcoming) to MaterialTheme.colorScheme.primary
        PeriodStatus.Collecting -> stringResource(R.string.charge_period_collecting, period.outstandingCount) to colors.warning
        PeriodStatus.Collected -> stringResource(R.string.charge_period_collected) to colors.success
        PeriodStatus.Deleted -> stringResource(R.string.charge_period_deleted) to colors.textSecondary
    }
    Chip(text, color)
}

@Composable
private fun Chip(text: String, color: Color) {
    Surface(shape = CircleShape, color = color.copy(alpha = if (RoomMateTheme.colors.isDark) 0.18f else 0.12f)) {
        Text(
            text,
            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
