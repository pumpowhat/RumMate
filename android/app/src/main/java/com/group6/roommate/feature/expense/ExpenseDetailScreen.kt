package com.group6.roommate.feature.expense

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.room.RoomInitial
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.math.BigDecimal
import java.time.LocalDate

/** One expense with every member's share; the recorder or the owner can edit or delete it. */
@Composable
internal fun ExpenseDetailScreen(
    roomId: String,
    expenseId: String,
    onEdit: () -> Unit,
    onDeleted: () -> Unit,
    model: ExpenseDetailViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    val context = LocalContext.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    // Reloads when coming back from the edit screen.
    LaunchedEffect(roomId, expenseId) { model.refresh(roomId, expenseId) }
    LaunchedEffect(model) {
        model.events.collect { event ->
            when (event) {
                ExpenseDetailEvent.Deleted -> {
                    Toast.makeText(context, R.string.expense_deleted, Toast.LENGTH_SHORT).show()
                    onDeleted()
                }
            }
        }
    }

    RoomPageColumn {
        val expense = state.expense
        when {
            expense != null -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ExpenseHeader(expense)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpenseSectionLabel(R.string.expense_detail_shares)
                    RmListGroup {
                        expense.splits.forEachIndexed { index, split ->
                            RmListRow(
                                title = split.displayName,
                                subtitle = weightText(expense.splitMode, split.weight),
                                leading = { RoomInitial(split.displayName, split.avatarUrl) },
                                trailing = { Text(formatVnd(split.share), style = MaterialTheme.typography.bodyLarge) },
                                showDivider = index < expense.splits.lastIndex,
                            )
                        }
                    }
                }
                state.deleteError?.let { ExpenseErrorText(it) }
                if (state.canChange) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RmButton(
                            stringResource(R.string.expense_edit),
                            onEdit,
                            Modifier.weight(1f).fillMaxHeight(),
                            variant = RmButtonVariant.Secondary,
                            enabled = !state.deleting,
                        )
                        RmButton(
                            stringResource(R.string.expense_delete),
                            { confirming = true },
                            Modifier.weight(1f).fillMaxHeight(),
                            variant = RmButtonVariant.Destructive,
                            loading = state.deleting,
                        )
                    }
                }
            }
            state.loading -> ExpenseLoading()
            state.error != null -> {
                ExpenseErrorText(expenseError(state.error!!))
                RmButton(stringResource(R.string.expense_retry), { model.refresh(roomId, expenseId) }, variant = RmButtonVariant.Link)
            }
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.expense_delete_title)) },
            text = { Text(stringResource(R.string.expense_delete_body)) },
            confirmButton = {
                RmButton(
                    stringResource(R.string.expense_delete),
                    {
                        confirming = false
                        model.delete()
                    },
                    variant = RmButtonVariant.Destructive,
                )
            },
            dismissButton = {
                RmButton(stringResource(R.string.expense_cancel), { confirming = false }, variant = RmButtonVariant.Link)
            },
        )
    }
}

@Composable
private fun ExpenseHeader(expense: ExpenseDetail) {
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CategoryBadge(expense.category)
                Text(stringResource(expense.category.label), color = RoomMateTheme.colors.textSecondary)
            }
            Text(expense.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Text(formatVnd(expense.amount), style = RoomMateTheme.amount)
            DetailLine(R.string.expense_payer, expense.payer.displayName)
            DetailLine(
                R.string.expense_detail_date,
                runCatching { LocalDate.parse(expense.spentOn).format(expenseDate) }.getOrDefault(expense.spentOn),
            )
            val mode = stringResource(expense.splitMode.longLabel)
            val range = if (expense.splitMode == SplitMode.Days && expense.stayFrom != null && expense.stayTo != null) {
                " · " + stringResource(R.string.expense_days_range, expense.stayFrom.shortDate(), expense.stayTo.shortDate())
            } else {
                ""
            }
            DetailLine(R.string.expense_detail_mode, mode + range)
            expense.note?.let { DetailLine(R.string.expense_detail_note, it) }
        }
    }
}

@Composable
private fun DetailLine(label: Int, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), color = RoomMateTheme.colors.textSecondary)
        Text(value, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
private fun weightText(mode: SplitMode, weight: Double?): String? = when {
    weight == null -> null
    mode == SplitMode.Percent -> stringResource(R.string.expense_weight_percent, BigDecimal.valueOf(weight).stripTrailingZeros().toPlainString())
    mode == SplitMode.Days -> stringResource(R.string.expense_member_days, weight.toInt())
    else -> null
}
