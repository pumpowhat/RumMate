package com.group6.roommate.feature.charge

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.feature.expense.AmountInput
import com.group6.roommate.feature.expense.ExpenseCategoryChips
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.ExpenseFieldButton
import com.group6.roommate.feature.expense.ExpenseLoading
import com.group6.roommate.feature.expense.PayerPickerRow
import com.group6.roommate.feature.expense.SplitEditorSection
import com.group6.roommate.feature.expense.SplitMode
import com.group6.roommate.feature.expense.expenseDate
import com.group6.roommate.feature.stay.DateDialog
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate

private val remindChoices = listOf(0, 1, 2, 3, 5, 7, 14)

/** "Thêm khoản thu" ([chargeId] null) and "Sửa khoản thu". [onDone] leaves the screen. */
@Composable
internal fun ChargeFormScreen(
    roomId: String,
    chargeId: String?,
    onDone: () -> Unit,
    model: ChargeFormViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(roomId, chargeId) { model.open(roomId, chargeId) }
    LaunchedEffect(model) {
        model.done.collect { event ->
            Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
            onDone()
        }
    }

    RoomPageColumn {
        val loadError = state.loadError
        when {
            state.loading -> ExpenseLoading()
            loadError != null -> {
                ExpenseErrorText(loadError)
                RmButton(stringResource(R.string.expense_retry), model::load, variant = RmButtonVariant.Link)
            }
            else -> ChargeForm(state, model)
        }
    }
}

private enum class PickingDate { Start, End }

@Composable
private fun ChargeForm(state: ChargeFormState, model: ChargeFormViewModel) {
    var picking by rememberSaveable { mutableStateOf<PickingDate?>(null) }
    var ending by rememberSaveable { mutableStateOf(false) }
    val enabled = !state.saving
    val today = LocalDate.now(RoomZone)

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AmountInput(state.amountText, state.amount, enabled, onChange = model::setAmount)

        val nameView = remember { BringIntoViewRequester() }
        LaunchedEffect(state.nameMissing) { if (state.nameMissing) nameView.bringIntoView() }
        RmListGroup {
            RmTextField(
                state.name,
                model::setName,
                stringResource(R.string.charge_name),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).bringIntoViewRequester(nameView),
                error = if (state.nameMissing) stringResource(R.string.charge_name_required) else null,
                enabled = enabled,
                placeholder = stringResource(R.string.charge_name_hint),
                containerColor = MaterialTheme.colorScheme.surface,
                grouped = true,
            )
            FormDivider()
            PayerPickerRow(state.members, state.myMemberId, state.payerId, enabled, model::setPayer)
            FormDivider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                ExpenseCategoryChips(state.category, enabled, onSelect = model::setCategory)
            }
        }

        RmSegmented(
            options = listOf(stringResource(R.string.charge_monthly), stringResource(R.string.charge_weekly)),
            selectedIndex = state.cycle.ordinal,
            onSelect = { if (enabled) model.setCycle(ChargeCycle.entries[it]) },
        )
        RmListGroup {
            val monthly = state.cycle == ChargeCycle.Monthly
            MenuRow(
                label = R.string.charge_due_day,
                options = if (monthly) (1..31).toList() else (1..7).toList(),
                selected = state.dueDay,
                enabled = enabled,
                name = { if (monthly) stringResource(R.string.charge_day, it) else weekdayName(it) },
                onSelect = model::setDueDay,
            )
            if (monthly && state.dueDay > 28) {
                Text(
                    stringResource(R.string.charge_short_month),
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            FormDivider()
            MenuRow(
                label = R.string.charge_remind,
                options = (remindChoices + state.remindDaysBefore).distinct().sorted(),
                selected = state.remindDaysBefore,
                enabled = enabled,
                name = { if (it == 0) stringResource(R.string.charge_remind_none) else stringResource(R.string.charge_remind_days, it) },
                onSelect = model::setRemindDays,
            )
            FormDivider()
            ExpenseFieldButton(
                text = "${stringResource(R.string.charge_starts_on)}: ${state.startsOn.format(expenseDate)}",
                enabled = enabled,
                trailingChevron = true,
            ) { picking = PickingDate.Start }
            FormDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ExpenseFieldButton(
                        text = "${stringResource(R.string.charge_ends_on)}: ${state.endsOn?.format(expenseDate) ?: stringResource(R.string.charge_no_end)}",
                        enabled = enabled,
                        trailingChevron = state.endsOn == null,
                    ) { picking = PickingDate.End }
                }
                if (state.endsOn != null) {
                    TextButton({ model.setEndsOn(null) }, enabled = enabled) { Text(stringResource(R.string.charge_clear_end)) }
                }
            }
        }
        if (!state.datesOk) {
            Text(
                stringResource(R.string.charge_bad_end),
                color = RoomMateTheme.colors.warning,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (state.canFollowRoom) {
            RmListGroup {
                RmListRow(
                    title = stringResource(R.string.charge_all_members),
                    subtitle = stringResource(R.string.charge_all_members_hint),
                    trailing = { Switch(state.allMembers, model::setAllMembers, enabled = enabled) },
                )
            }
        }
        SplitEditorSection(
            members = state.members,
            myMemberId = state.myMemberId,
            draft = state.draft,
            shares = state.shares,
            status = state.status,
            splitOk = state.splitOk,
            previewing = state.previewing,
            enabled = enabled,
            onMode = model::setMode,
            onToggleMember = model::toggleMember,
            onPercent = model::setPercent,
            onFixed = model::setFixed,
            onStep = model::step,
            // The server counts the days of each period itself.
            onShiftMonth = null,
        )

        if (state.draft.mode == SplitMode.Days && state.shares.isNotEmpty()) {
            Text(
                stringResource(R.string.charge_days_hint),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        state.saveError?.let { ExpenseErrorText(it) }
        if (state.payerId == null) {
            Text(
                stringResource(R.string.charge_pick_payer),
                color = RoomMateTheme.colors.warning,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        RmButton(
            stringResource(R.string.charge_save),
            model::save,
            Modifier.fillMaxWidth(),
            enabled = state.canSave,
            loading = state.saving,
        )
        if (state.editing) {
            RmButton(
                stringResource(R.string.charge_end),
                { ending = true },
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Destructive,
                enabled = enabled,
            )
        }
    }

    picking?.let { which ->
        DateDialog(
            initial = if (which == PickingDate.Start) state.startsOn else state.endsOn ?: maxOf(state.startsOn, today),
            latest = if (which == PickingDate.Start) today.plusDays(366) else LocalDate.of(2100, 12, 31),
            earliest = if (which == PickingDate.Start) today else maxOf(state.startsOn, today),
            onDismiss = { picking = null },
        ) {
            picking = null
            if (which == PickingDate.Start) model.setStartsOn(it) else model.setEndsOn(it)
        }
    }
    if (ending) {
        AlertDialog(
            onDismissRequest = { ending = false },
            title = { Text(stringResource(R.string.charge_end_title, state.name)) },
            text = { Text(stringResource(R.string.charge_end_body)) },
            confirmButton = {
                TextButton({
                    ending = false
                    model.end()
                }) { Text(stringResource(R.string.charge_end), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ ending = false }) { Text(stringResource(R.string.expense_cancel)) } },
        )
    }
}

@Composable
private fun FormDivider() =
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = RoomMateTheme.colors.separator, thickness = 0.5.dp)

/** A form row that opens a menu of numbers, each shown as [name]. */
@Composable
private fun MenuRow(
    label: Int,
    options: List<Int>,
    selected: Int,
    enabled: Boolean,
    name: @Composable (Int) -> String,
    onSelect: (Int) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        ExpenseFieldButton("${stringResource(label)}: ${name(selected)}", enabled, trailingChevron = true) { open = true }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 320.dp)) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(name(option), fontWeight = if (option == selected) FontWeight.Bold else null) },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}
