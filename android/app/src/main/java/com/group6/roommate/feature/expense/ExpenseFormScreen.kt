package com.group6.roommate.feature.expense

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.room.RoomInitial
import com.group6.roommate.feature.stay.DateDialog
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate

/** "Thêm khoản chi" ([expenseId] null) and "Sửa khoản chi". [onDone] leaves the screen after saving. */
@Composable
internal fun ExpenseFormScreen(
    roomId: String,
    expenseId: String?,
    onDone: () -> Unit,
    model: ExpenseFormViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(roomId, expenseId) { model.open(roomId, expenseId) }
    LaunchedEffect(model) {
        model.events.collect { event ->
            when (event) {
                is ExpenseFormEvent.Saved -> {
                    val text = if (event.created) R.string.expense_saved else R.string.expense_updated
                    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                    onDone()
                }
            }
        }
    }

    RoomPageColumn {
        when {
            state.loading -> ExpenseLoading()
            state.loadError != null -> {
                ExpenseErrorText(expenseError(state.loadError!!))
                RmButton(stringResource(R.string.expense_retry), model::load, variant = RmButtonVariant.Link)
            }
            else -> ExpenseForm(state, model)
        }
    }
}

@Composable
private fun ExpenseForm(state: ExpenseFormState, model: ExpenseFormViewModel) {
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val enabled = !state.saving
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        RmTextField(
            state.amountText,
            model::setAmount,
            stringResource(R.string.expense_amount),
            Modifier.fillMaxWidth(),
            enabled = enabled && !state.amountFromMeter,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            containerColor = MaterialTheme.colorScheme.surface,
            trailingContent = { Text("₫", color = RoomMateTheme.colors.textSecondary) },
        )
        state.amount?.let {
            Text(formatVnd(it), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (state.amountFromMeter) {
            Text(
                stringResource(R.string.expense_amount_from_meter),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        // Save sits at the bottom of a long form, so a missing title scrolls back up to its error.
        val titleView = remember { BringIntoViewRequester() }
        LaunchedEffect(state.titleMissing) { if (state.titleMissing) titleView.bringIntoView() }
        RmTextField(
            state.title,
            model::setTitle,
            stringResource(R.string.expense_title),
            Modifier.fillMaxWidth().bringIntoViewRequester(titleView),
            error = if (state.titleMissing) stringResource(R.string.expense_title_required) else null,
            enabled = enabled,
            placeholder = stringResource(R.string.expense_title_hint),
            containerColor = MaterialTheme.colorScheme.surface,
        )
        PayerPicker(state, enabled, model::setPayer)

        FieldLabel(R.string.expense_category)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExpenseCategory.entries.forEach { category ->
                FilterChip(
                    selected = state.category == category,
                    onClick = { model.setCategory(category) },
                    label = { Text(stringResource(category.label)) },
                    enabled = enabled,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                )
            }
        }

        FieldLabel(R.string.expense_spent_on)
        FieldButton(state.spentOn.format(expenseDate), enabled) { pickingDate = true }

        RmTextField(
            state.note,
            model::setNote,
            stringResource(R.string.expense_note),
            Modifier.fillMaxWidth(),
            enabled = enabled,
            containerColor = MaterialTheme.colorScheme.surface,
        )

        ExpenseSectionLabel(R.string.expense_split)
        RmSegmented(
            options = SplitMode.entries.map { stringResource(it.shortLabel) },
            selectedIndex = state.draft.mode.ordinal,
            onSelect = { model.setMode(SplitMode.entries[it]) },
        )
        Text(stringResource(state.draft.mode.hint), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        if (state.draft.mode == SplitMode.Days) {
            // The range gets its own line: squeezed between the buttons it broke inside a date.
            Text(
                stringResource(R.string.expense_days_range, state.draft.stayFrom.format(expenseDate), state.draft.stayTo.format(expenseDate)),
                Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ model.shiftMonth(-1) }, enabled = enabled) { Text(stringResource(R.string.expense_prev_month)) }
                TextButton({ model.shiftMonth(1) }, enabled = enabled) { Text(stringResource(R.string.expense_next_month)) }
            }
        }
        RmListGroup {
            state.members.forEachIndexed { index, member ->
                SplitRow(state, member, enabled, model)
                if (index < state.members.lastIndex) HorizontalDivider(color = RoomMateTheme.colors.separator)
            }
        }
        SplitStatus(state)

        state.saveError?.let { ExpenseErrorText(it) }
        RmButton(
            stringResource(R.string.expense_save),
            model::save,
            Modifier.fillMaxWidth(),
            enabled = state.canSave,
            loading = state.saving,
        )
    }

    if (pickingDate) {
        DateDialog(
            initial = state.spentOn,
            latest = LocalDate.now(RoomZone),
            onDismiss = { pickingDate = false },
        ) {
            pickingDate = false
            model.setSpentOn(it)
        }
    }
}

@Composable
private fun FieldLabel(text: Int) {
    Text(stringResource(text), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun FieldButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        // White on the grey page, like the text fields above it.
        color = MaterialTheme.colorScheme.surface,
    ) {
        Text(text, Modifier.padding(horizontal = 14.dp, vertical = 13.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun PayerPicker(state: ExpenseFormState, enabled: Boolean, onPick: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    FieldLabel(R.string.expense_payer)
    Box {
        val payer = state.members.firstOrNull { it.id == state.payerId }
        FieldButton(payer?.let { memberName(state, it) }.orEmpty(), enabled) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            state.members.forEach { member ->
                DropdownMenuItem(
                    text = { Text(memberName(state, member)) },
                    onClick = {
                        open = false
                        onPick(member.id)
                    },
                )
            }
        }
    }
}

/** The payer is marked as "(bạn)" when it is the signed-in user, as on the design. */
@Composable
private fun memberName(state: ExpenseFormState, member: ExpenseRoomMember): String =
    if (member.id == state.myMemberId) stringResource(R.string.expense_you, member.displayName) else member.displayName

@Composable
private fun SplitRow(state: ExpenseFormState, member: ExpenseRoomMember, enabled: Boolean, model: ExpenseFormViewModel) {
    val mode = state.draft.mode
    val share = state.shares[member.id]
    val name = memberName(state, member)
    // The VND input is too wide to share a line with the name on a phone, so it goes below.
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (mode == SplitMode.Equal || mode == SplitMode.Days) {
                val label = stringResource(R.string.expense_include, member.displayName)
                Checkbox(
                    checked = member.id in state.draft.included,
                    onCheckedChange = { model.toggleMember(member.id) },
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = label },
                )
            }
            RoomInitial(member.displayName)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                val days = share?.weight?.toInt()
                if (mode == SplitMode.Days && days != null) {
                    Text(stringResource(R.string.expense_member_days, days), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    share?.let { formatVnd(it.share) } ?: "—",
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (mode == SplitMode.Percent) MemberStepper(state, member, enabled, model)
        }
        if (mode == SplitMode.Fixed) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                MemberStepper(state, member, enabled, model)
            }
        }
    }
}

@Composable
private fun MemberStepper(state: ExpenseFormState, member: ExpenseRoomMember, enabled: Boolean, model: ExpenseFormViewModel) {
    val percent = state.draft.mode == SplitMode.Percent
    Stepper(
        value = (if (percent) state.draft.percents[member.id] else state.draft.fixed[member.id]).orEmpty(),
        suffix = if (percent) "%" else "₫",
        wide = !percent,
        enabled = enabled,
        name = member.displayName,
        onChange = { if (percent) model.setPercent(member.id, it) else model.setFixed(member.id, it) },
        onStep = { up -> model.step(member.id, up) },
    )
}

/** The design's −/+ control, with the number in between still typable. */
@Composable
private fun Stepper(
    value: String,
    suffix: String,
    wide: Boolean,
    enabled: Boolean,
    name: String,
    onChange: (String) -> Unit,
    onStep: (up: Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val less = stringResource(R.string.expense_decrease, name)
        val more = stringResource(R.string.expense_increase, name)
        IconButton({ onStep(false) }, Modifier.size(36.dp).semantics { contentDescription = less }, enabled = enabled) {
            Text("−", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        }
        Row(
            Modifier.background(RoomMateTheme.colors.input, MaterialTheme.shapes.small).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.width(if (wide) 84.dp else 40.dp),
                enabled = enabled,
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                ),
                keyboardOptions = KeyboardOptions(keyboardType = if (wide) KeyboardType.Number else KeyboardType.Decimal),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            )
            Text(suffix, Modifier.padding(start = 2.dp), color = RoomMateTheme.colors.textSecondary)
        }
        IconButton({ onStep(true) }, Modifier.size(36.dp).semantics { contentDescription = more }, enabled = enabled) {
            Text("+", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Green once the server preview matches the amount, orange while something needs fixing. */
@Composable
private fun SplitStatus(state: ExpenseFormState) {
    val colors = RoomMateTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            state.previewing -> {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.expense_checking), color = colors.textSecondary)
            }
            state.status != null -> Text(
                (if (state.splitOk) "✓ " else "") + state.status.text(),
                color = if (state.splitOk) colors.success else colors.warning,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
