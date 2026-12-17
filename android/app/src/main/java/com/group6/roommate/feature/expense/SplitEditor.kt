package com.group6.roommate.feature.expense

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.room.RoomInitial
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
internal fun ExpenseFieldLabel(@StringRes text: Int) {
    Text(stringResource(text), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.labelLarge)
}

@Composable
internal fun ExpenseFieldButton(
    text: String,
    enabled: Boolean,
    warning: String? = null,
    onClick: () -> Unit,
) {
    val shape = MaterialTheme.shapes.small
    val warningColor = RoomMateTheme.colors.warning
    val border = if (warning != null) Modifier.border(1.dp, warningColor, shape) else Modifier
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().then(border),
            shape = shape,
            // White on the grey page, like the text fields above it.
            color = MaterialTheme.colorScheme.surface,
        ) {
            Text(
                text,
                Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        if (warning != null) {
            Text(warning, color = warningColor, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun ExpenseCategoryChips(
    selected: ExpenseCategory,
    enabled: Boolean,
    warning: String? = null,
    onSelect: (ExpenseCategory) -> Unit,
) {
    val warningColor = RoomMateTheme.colors.warning
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ExpenseFieldLabel(R.string.expense_category)
        val containerModifier = if (warning != null) {
            Modifier.fillMaxWidth()
                .border(1.dp, warningColor, MaterialTheme.shapes.small)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        } else {
            Modifier.fillMaxWidth()
        }
        Row(
            containerModifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExpenseCategory.entries.forEach { category ->
                FilterChip(
                    selected = selected == category,
                    onClick = { onSelect(category) },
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
        if (warning != null) {
            Text(warning, color = warningColor, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The payer/member is marked as "(bạn)" when it is the signed-in user, as on the design. */
@Composable
internal fun expenseMemberName(myMemberId: String?, member: ExpenseRoomMember): String =
    if (member.id == myMemberId) stringResource(R.string.expense_you, member.displayName) else member.displayName

/** Shared F12 split selector, per-member rows, and live server preview status. */
@Composable
internal fun SplitEditorSection(
    members: List<ExpenseRoomMember>,
    myMemberId: String?,
    draft: SplitDraft,
    shares: Map<String, PreviewShare>,
    status: UiText?,
    splitOk: Boolean,
    previewing: Boolean,
    enabled: Boolean,
    onMode: (SplitMode) -> Unit,
    onToggleMember: (String) -> Unit,
    onPercent: (String, String) -> Unit,
    onFixed: (String, String) -> Unit,
    onStep: (String, Boolean) -> Unit,
    onShiftMonth: (Long) -> Unit,
) {
    ExpenseSectionLabel(R.string.expense_split)
    RmSegmented(
        options = SplitMode.entries.map { stringResource(it.shortLabel) },
        selectedIndex = draft.mode.ordinal,
        onSelect = { if (enabled) onMode(SplitMode.entries[it]) },
    )
    Text(stringResource(draft.mode.hint), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
    if (draft.mode == SplitMode.Days) {
        // The range gets its own line: squeezed between the buttons it broke inside a date.
        Text(
            stringResource(R.string.expense_days_range, draft.stayFrom.format(expenseDate), draft.stayTo.format(expenseDate)),
            Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ onShiftMonth(-1) }, enabled = enabled) { Text(stringResource(R.string.expense_prev_month)) }
            TextButton({ onShiftMonth(1) }, enabled = enabled) { Text(stringResource(R.string.expense_next_month)) }
        }
    }
    RmListGroup {
        members.forEachIndexed { index, member ->
            SplitMemberRow(
                member = member,
                myMemberId = myMemberId,
                draft = draft,
                share = shares[member.id],
                enabled = enabled,
                onToggleMember = { onToggleMember(member.id) },
                onPercent = { onPercent(member.id, it) },
                onFixed = { onFixed(member.id, it) },
                onStep = { onStep(member.id, it) },
            )
            if (index < members.lastIndex) HorizontalDivider(color = RoomMateTheme.colors.separator)
        }
    }
    SplitPreviewStatus(previewing = previewing, splitOk = splitOk, status = status)
}

@Composable
private fun SplitMemberRow(
    member: ExpenseRoomMember,
    myMemberId: String?,
    draft: SplitDraft,
    share: PreviewShare?,
    enabled: Boolean,
    onToggleMember: () -> Unit,
    onPercent: (String) -> Unit,
    onFixed: (String) -> Unit,
    onStep: (Boolean) -> Unit,
) {
    val mode = draft.mode
    val name = expenseMemberName(myMemberId, member)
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
                    checked = member.id in draft.included,
                    onCheckedChange = { onToggleMember() },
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
            if (mode == SplitMode.Percent) MemberStepper(draft, member, enabled, onPercent, onFixed, onStep)
        }
        if (mode == SplitMode.Fixed) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                MemberStepper(draft, member, enabled, onPercent, onFixed, onStep)
            }
        }
    }
}

@Composable
private fun MemberStepper(
    draft: SplitDraft,
    member: ExpenseRoomMember,
    enabled: Boolean,
    onPercent: (String) -> Unit,
    onFixed: (String) -> Unit,
    onStep: (Boolean) -> Unit,
) {
    val percent = draft.mode == SplitMode.Percent
    Stepper(
        value = (if (percent) draft.percents[member.id] else draft.fixed[member.id]).orEmpty(),
        suffix = if (percent) "%" else "₫",
        wide = !percent,
        enabled = enabled,
        name = member.displayName,
        onChange = { if (percent) onPercent(it) else onFixed(it) },
        onStep = onStep,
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
private fun SplitPreviewStatus(previewing: Boolean, splitOk: Boolean, status: UiText?) {
    val colors = RoomMateTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            previewing -> {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.expense_checking), color = colors.textSecondary)
            }
            status != null -> Text(
                (if (splitOk) "✓ " else "") + status.text(),
                color = if (splitOk) colors.success else colors.warning,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
