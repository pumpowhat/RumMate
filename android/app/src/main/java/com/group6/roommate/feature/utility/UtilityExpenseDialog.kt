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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.ExpenseRoster
import com.group6.roommate.feature.expense.SplitCheck
import com.group6.roommate.feature.expense.SplitDraft
import com.group6.roommate.feature.expense.SplitMode
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.expense.checkSplit
import com.group6.roommate.feature.expense.evenSplit
import com.group6.roommate.feature.expense.longLabel
import com.group6.roommate.ui.components.RmTextField
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun UtilityExpenseDialog(
    roomId: String,
    reading: MeterReading,
    model: UtilitiesViewModel,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val write by model.write.collectAsStateWithLifecycle()
    var retry by remember { mutableStateOf(0) }
    var roster by remember { mutableStateOf<ApiResult<ExpenseRoster>?>(null) }
    val month = YearMonth.from(LocalDate.parse(reading.periodStart))
    var draft by remember(reading.id) {
        mutableStateOf(SplitDraft(mode = SplitMode.Days, stayFrom = month.atDay(1), stayTo = month.atEndOfMonth()))
    }
    LaunchedEffect(roomId, retry) {
        roster = null
        val response = model.roster(roomId)
        roster = response
        if (response is ApiResult.Success) {
            val ids = response.value.members.map { it.id }
            draft = draft.copy(included = ids.toSet(), percents = evenSplit(100, ids), fixed = evenSplit(reading.amount, ids))
        }
    }

    val members = (roster as? ApiResult.Success)?.value?.members
    val input = members?.let { checkSplit(reading.amount, draft, members.map { it.id }) }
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
                    roster == null -> UtilityLoading()
                    members == null -> UtilityRetry(roster?.utilityError() ?: UiText(R.string.utility_request_error)) { retry++ }
                    else -> {
                        SplitMode.entries.chunked(2).forEach { options ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                options.forEach { mode ->
                                    FilterChip(
                                        selected = draft.mode == mode,
                                        onClick = { draft = draft.copy(mode = mode); model.clearError() },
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
                                            draft = draft.copy(included = if (checked) draft.included + member.id else draft.included - member.id)
                                            model.clearError()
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
                                            draft = if (percent) draft.copy(percents = draft.percents + (member.id to value))
                                            else draft.copy(fixed = draft.fixed + (member.id to value))
                                            model.clearError()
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
