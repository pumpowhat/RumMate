package com.group6.roommate.feature.expense

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.room.RoomInitial
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.theme.ButtonBlue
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
    trailingChevron: Boolean = false,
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
            color = MaterialTheme.colorScheme.surface,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text,
                    Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (trailingChevron) {
                    Icon(
                        painterResource(R.drawable.ic_room_chevron),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = RoomMateTheme.colors.textSecondary,
                    )
                }
            }
        }
        if (warning != null) {
            Text(warning, color = warningColor, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpenseCategoryChips(
    selected: ExpenseCategory,
    enabled: Boolean,
    warning: String? = null,
    onSelect: (ExpenseCategory) -> Unit,
) {
    val colors = RoomMateTheme.colors
    val warningColor = colors.warning
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExpenseFieldLabel(R.string.expense_category)
        val containerModifier = if (warning != null) {
            Modifier.fillMaxWidth()
                .border(1.dp, warningColor, MaterialTheme.shapes.small)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        } else {
            Modifier.fillMaxWidth()
        }
        FlowRow(
            containerModifier,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ExpenseCategory.entries.forEach { category ->
                val isSelected = selected == category
                val visual = categoryVisual(category)
                val bg = if (isSelected) visual.fg else Color.Transparent
                val fg = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface
                Surface(
                    onClick = { onSelect(category) },
                    enabled = enabled,
                    shape = CircleShape,
                    color = bg,
                    contentColor = fg,
                    border = if (isSelected) null else BorderStroke(1.dp, colors.separator),
                    modifier = Modifier.semantics { this.selected = isSelected },
                ) {
                    Row(
                        modifier = Modifier.heightIn(min = 34.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            painterResource(visual.icon),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = if (isSelected) Color.White else visual.fg,
                        )
                        Text(
                            stringResource(category.label),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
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
    /** Null hides the stay range, for a caller whose range the server decides. */
    onShiftMonth: ((Long) -> Unit)?,
) {
    ExpenseSectionLabel(R.string.expense_split)
    RmSegmented(
        options = SplitMode.entries.map { stringResource(it.shortLabel) },
        selectedIndex = draft.mode.ordinal,
        onSelect = { if (enabled) onMode(SplitMode.entries[it]) },
    )
    Text(stringResource(draft.mode.hint), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
    if (draft.mode == SplitMode.Days && onShiftMonth != null) {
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
            if (index < members.lastIndex) {
                HorizontalDivider(Modifier.padding(start = 16.dp), color = RoomMateTheme.colors.separator, thickness = 0.5.dp)
            }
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
    val included = member.id in draft.included
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (mode == SplitMode.Equal || mode == SplitMode.Days) {
                val label = stringResource(R.string.expense_include, member.displayName)
                RoundCheckButton(
                    checked = included,
                    enabled = enabled,
                    label = label,
                    onClick = onToggleMember,
                )
            }
            RoomInitial(member.displayName)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                val days = share?.weight?.toInt()
                if (mode == SplitMode.Days && days != null) {
                    Text(
                        stringResource(R.string.expense_member_days, days),
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else if (mode == SplitMode.Percent) {
                    Text(
                        share?.let { formatVnd(it.share) } ?: "—",
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (mode == SplitMode.Percent) {
                MemberStepper(draft, member, enabled, onPercent, onFixed, onStep)
            } else if (mode == SplitMode.Equal || mode == SplitMode.Days) {
                Text(
                    text = if (!included) formatVnd(0) else share?.let { formatVnd(it.share) } ?: "—",
                    modifier = Modifier.widthIn(min = 74.dp).alpha(if (included) 1f else 0.35f),
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                )
            }
        }
        if (mode == SplitMode.Fixed) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                MemberStepper(draft, member, enabled, onPercent, onFixed, onStep)
            }
        }
    }
}

@Composable
private fun RoundCheckButton(checked: Boolean, enabled: Boolean, label: String, onClick: () -> Unit) {
    val bg = if (checked) ButtonBlue else Color.Transparent
    val borderColor = if (checked) Color.Transparent else RoomMateTheme.colors.textSecondary
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(bg, CircleShape)
            .then(if (checked) Modifier else Modifier.border(1.5.dp, borderColor, CircleShape))
            .clickable(enabled = enabled, role = Role.Checkbox, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = Color.White,
            )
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

/** The design's −/+ pill stepper with a typable value in between. */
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
    Row(
        modifier = Modifier
            .background(RoomMateTheme.colors.controlFill, RoundedCornerShape(10.dp))
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val less = stringResource(R.string.expense_decrease, name)
        val more = stringResource(R.string.expense_increase, name)
        IconButton({ onStep(false) }, Modifier.size(32.dp).semantics { contentDescription = less }, enabled = enabled) {
            Text("−", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        }
        Row(
            Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.width(if (wide) 82.dp else 36.dp),
                enabled = enabled,
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                    fontSize = MaterialTheme.typography.bodySmall.fontSize,
                    fontWeight = FontWeight.SemiBold,
                ),
                keyboardOptions = KeyboardOptions(keyboardType = if (wide) KeyboardType.Number else KeyboardType.Decimal),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            )
            Text(suffix, Modifier.padding(start = 2.dp), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        IconButton({ onStep(true) }, Modifier.size(32.dp).semantics { contentDescription = more }, enabled = enabled) {
            Text("+", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Soft-colored validation banner matching the design's green/orange status strip. */
@Composable
private fun SplitPreviewStatus(previewing: Boolean, splitOk: Boolean, status: UiText?) {
    val colors = RoomMateTheme.colors
    val alpha = if (colors.isDark) 0.18f else 0.12f
    when {
        previewing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.expense_checking), color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        status != null -> {
            val fg = if (splitOk) colors.success else colors.warning
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = fg.copy(alpha = alpha),
                contentColor = fg,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painterResource(if (splitOk) R.drawable.ic_check else R.drawable.ic_alert),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        status.text(),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
