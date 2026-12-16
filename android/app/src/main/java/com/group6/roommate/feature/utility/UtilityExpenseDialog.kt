package com.group6.roommate.feature.utility

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.SplitCheck
import com.group6.roommate.feature.expense.SplitMode
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.expense.checkSplit
import com.group6.roommate.feature.expense.longLabel
import com.group6.roommate.ui.components.RmTextField

@Composable
internal fun UtilityExpenseDialog(
    roomId: String,
    reading: MeterReading,
    model: UtilitiesViewModel,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val write by model.write.collectAsStateWithLifecycle()
    val rosterState by model.roster.collectAsStateWithLifecycle()
    val draftState by model.expenseDraft.collectAsStateWithLifecycle()
    val result = rosterState?.takeIf { it.first == roomId }?.second
    val roster = (result as? ApiResult.Success)?.value
    val draft = draftState?.takeIf { it.readingId == reading.id }?.split
    LaunchedEffect(roomId) { model.loadRoster(roomId) }
    LaunchedEffect(reading.id, roster) {
        if (roster != null) model.prepareExpenseDraft(reading, roster)
    }

    val members = roster?.members
    val input = if (members != null && draft != null) checkSplit(reading.amount, draft, members.map { it.id }) else null
    AlertDialog(
        onDismissRequest = { if (!write.busy) onDismiss() },
        title = { Text(stringResource(R.string.utility_create_expense)) },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.utility_expense_amount, formatVnd(reading.amount), monthLabel(reading.periodStart)))
                when {
                    result == null -> UtilityLoading()
                    members == null -> UtilityRetry(result.utilityError()) { model.loadRoster(roomId, force = true) }
                    draft == null -> UtilityLoading()
                    else -> {
                        SplitMode.entries.chunked(2).forEach { options ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                options.forEach { mode ->
                                    FilterChip(
                                        selected = draft.mode == mode,
                                        onClick = { model.changeExpenseDraft(draft.copy(mode = mode)) },
                                        label = { Text(stringResource(mode.longLabel)) },
                                        enabled = !write.busy,
                                    )
                                }
                            }
                        }
                        members.forEach { member ->
                            when (draft.mode) {
                                SplitMode.Days, SplitMode.Equal -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        member.id in draft.included,
                                        onCheckedChange = { checked ->
                                            model.changeExpenseDraft(
                                                draft.copy(included = if (checked) draft.included + member.id else draft.included - member.id),
                                            )
                                        },
                                        enabled = !write.busy,
                                    )
                                    Text(member.displayName)
                                }
                                SplitMode.Percent, SplitMode.Fixed -> {
                                    val percent = draft.mode == SplitMode.Percent
                                    RmTextField(
                                        (if (percent) draft.percents else draft.fixed)[member.id].orEmpty(),
                                        { value ->
                                            model.changeExpenseDraft(
                                                if (percent) draft.copy(percents = draft.percents + (member.id to value))
                                                else draft.copy(fixed = draft.fixed + (member.id to value)),
                                            )
                                        },
                                        stringResource(
                                            if (percent) R.string.utility_split_percent else R.string.utility_split_fixed,
                                            member.displayName,
                                        ),
                                        Modifier.fillMaxWidth(),
                                        enabled = !write.busy,
                                        keyboardOptions = KeyboardOptions(keyboardType = if (percent) KeyboardType.Decimal else KeyboardType.Number),
                                    )
                                }
                            }
                        }
                        (input as? SplitCheck.Invalid)?.let { UtilityError(it.reason) }
                    }
                }
                write.error?.let { UtilityError(it) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    (input as? SplitCheck.Ready)?.input?.let {
                        model.createExpense(roomId, reading.id, MeterExpenseInput(it.splitMode, it.members), onSaved)
                    }
                },
                enabled = input is SplitCheck.Ready && !write.busy,
            ) { Text(stringResource(R.string.utility_create_expense)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !write.busy) { Text(stringResource(R.string.utility_cancel)) }
        },
    )
}
