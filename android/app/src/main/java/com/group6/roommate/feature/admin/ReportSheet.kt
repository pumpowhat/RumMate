package com.group6.roommate.feature.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.RoomMateTheme

/**
 * Reports [subject] to the administrators. With [choose] the form also offers the other members,
 * and [subject] (the room) is only the first choice.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReportSheet(
    roomId: String,
    subject: ReportSubject,
    onDismiss: () -> Unit,
    choose: Boolean = false,
    model: ReportFormViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    var chosenId by rememberSaveable(subject.id) { mutableStateOf(subject.id) }
    var reason by rememberSaveable(subject.id) { mutableStateOf(ReportReason.Spam) }
    var detail by rememberSaveable(subject.id) { mutableStateOf("") }
    var showError by rememberSaveable(subject.id) { mutableStateOf(false) }
    LaunchedEffect(roomId, subject.id) { model.start(roomId, subject.takeIf { choose }) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState()).imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.sent) {
                Text(stringResource(R.string.report_sent), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.report_sent_text), color = RoomMateTheme.colors.textSecondary)
                RmButton(stringResource(R.string.report_close), onDismiss, Modifier.fillMaxWidth())
                return@Column
            }
            Text(stringResource(R.string.report_title), style = MaterialTheme.typography.titleLarge)
            if (choose) {
                Text(stringResource(R.string.report_about), style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    state.choices.forEach { choice ->
                        val name = if (choice.type == ReportTarget.Room) {
                            stringResource(R.string.report_whole_room)
                        } else {
                            choice.name
                        }
                        RadioRow(name, choice.id == chosenId) { chosenId = choice.id }
                    }
                }
            } else {
                Text(
                    "${stringResource(subject.type.label)} · ${subject.name}",
                    color = RoomMateTheme.colors.textSecondary,
                    maxLines = 3,
                )
            }
            Text(stringResource(R.string.report_reason), style = MaterialTheme.typography.titleSmall)
            Column(Modifier.selectableGroup()) {
                ReportReason.entries.forEach { option ->
                    RadioRow(stringResource(option.label), option == reason) {
                        reason = option
                        showError = false
                    }
                }
            }
            RmTextField(
                detail,
                {
                    detail = it.take(REPORT_DETAIL_MAX)
                    showError = false
                },
                stringResource(if (reason == ReportReason.Other) R.string.report_detail_required else R.string.report_detail),
                Modifier.fillMaxWidth(),
                error = if (showError) stringResource(R.string.report_detail_missing) else null,
                enabled = !state.sending,
                containerColor = MaterialTheme.colorScheme.surface,
                singleLine = false,
                maxLines = 4,
            )
            state.error?.let { ExpenseErrorText(it) }
            RmButton(
                stringResource(R.string.report_send),
                {
                    val target = if (choose) state.choices.find { it.id == chosenId } ?: subject else subject
                    if (reportNeedsDetail(reason, detail)) showError = true
                    else model.send(roomId, target, reason, detail)
                },
                Modifier.fillMaxWidth(),
                loading = state.sending,
            )
        }
    }
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
