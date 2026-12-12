package com.group6.roommate.feature.poll

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.RoomPageColumn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Composable
internal fun PollFormScreen(
    roomId: String,
    fromChat: Boolean,
    onDone: () -> Unit,
    model: PollsViewModel = hiltViewModel(),
) {
    var question by rememberSaveable { mutableStateOf("") }
    var options by rememberSaveable { mutableStateOf(arrayListOf("", "")) }
    var multiple by rememberSaveable { mutableStateOf(false) }
    var day by rememberSaveable { mutableStateOf<Long?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val state by model.state.collectAsStateWithLifecycle()
    val date = day?.let(::pickerDate)
    val deadline = date?.plusDays(1)?.atStartOfDay(PollZone)?.toInstant()?.minusSeconds(1)
    val enabled = !state.working && state.notice != PollNotice.NoAccess

    LaunchedEffect(state.createdId) {
        if (state.createdId != null) {
            model.consumeCreated()
            onDone()
        }
    }

    RoomPageColumn {
        RmTextField(
            question, { question = it.take(200) }, stringResource(R.string.poll_question),
            enabled = enabled,
            containerColor = MaterialTheme.colorScheme.surface,
        )
        options.forEachIndexed { index, value ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
                RmTextField(
                    value,
                    { text -> options = ArrayList(options).apply { set(index, text.take(120)) } },
                    stringResource(R.string.poll_option, index + 1),
                    Modifier.weight(1f),
                    enabled = enabled,
                    containerColor = MaterialTheme.colorScheme.surface,
                )
                if (options.size > 2) {
                    TextButton(
                        onClick = { options = ArrayList(options).apply { removeAt(index) } }, enabled = enabled,
                    ) { Text(stringResource(R.string.poll_remove_option, index + 1)) }
                }
            }
        }
        TextButton(onClick = { options = ArrayList(options).apply { add("") } }, enabled = enabled && options.size < 10) {
            Text(stringResource(R.string.poll_add_option))
        }
        Row(
            Modifier.fillMaxWidth().toggleable(multiple, enabled = enabled, role = Role.Switch, onValueChange = { multiple = it }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.poll_multiple), Modifier.weight(1f))
            Switch(multiple, onCheckedChange = null, enabled = enabled)
        }
        TextButton(onClick = { picking = true }, enabled = enabled) {
            Text(
                if (date == null) stringResource(R.string.poll_choose_deadline)
                else stringResource(R.string.poll_deadline_value, date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))),
            )
        }
        Text(stringResource(R.string.poll_deadline_note), style = MaterialTheme.typography.bodySmall)
        if (fromChat) Text(stringResource(R.string.poll_post_to_chat), style = MaterialTheme.typography.bodySmall)
        PollError(state.notice)
        RmButton(
            stringResource(R.string.poll_create),
            onClick = {
                val expires = checkNotNull(deadline)
                model.create(roomId, NewPoll(question.trim(), options.map(String::trim), multiple, expires.toString(), fromChat))
            },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            enabled = enabled && validPollDraft(question, options, deadline, Instant.now()),
        )
    }
    if (picking) {
        PollDeadlinePicker(day, onDismiss = { picking = false }) {
            day = it
            picking = false
        }
    }
}

internal fun validPollDraft(question: String, options: List<String>, deadline: Instant?, now: Instant) =
    question.isNotBlank() && options.size in 2..10 && options.all(String::isNotBlank) && deadline?.isAfter(now) == true

private fun pickerDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC).toLocalDate()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PollDeadlinePicker(day: Long?, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val today = LocalDate.now(PollZone)
    val state = rememberDatePickerState(
        initialSelectedDateMillis = day,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = !pickerDate(utcTimeMillis).isBefore(today)
            override fun isSelectableYear(year: Int) = year >= today.year
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { state.selectedDateMillis?.let(onPick) },
                enabled = state.selectedDateMillis != null,
            ) { Text(stringResource(R.string.poll_confirm_date)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.poll_cancel)) }
        },
    ) {
        DatePicker(state)
    }
}
