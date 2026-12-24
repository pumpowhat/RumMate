package com.group6.roommate.feature.stay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val MillisPerDay = 86_400_000L
private val formDate = DateTimeFormatter.ofPattern("dd/MM/yyyy")

/** Material date pickers work in UTC midnight milliseconds. */
private fun LocalDate.toPickerMillis(): Long = toEpochDay() * MillisPerDay

private fun Long.toLocalDate(): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(this, MillisPerDay))

/** Lets the pickers offer only the days in [range], so the server limits are met before sending. */
@OptIn(ExperimentalMaterial3Api::class)
private class DaysIn(private val range: ClosedRange<LocalDate>) : SelectableDates {
    override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis.toLocalDate() in range

    override fun isSelectableYear(year: Int) = year in range.start.year..range.endInclusive.year
}

/** The "Đăng ký vắng mặt" sheet: reason, dates and an optional note; no day before [stayStart] can be picked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AbsenceForm(
    stayStart: LocalDate,
    submitting: Boolean,
    error: Int?,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (start: LocalDate?, end: LocalDate?, reason: AbsenceReason, note: String) -> Unit,
) {
    val reasons = AbsenceReason.entries
    var reason by rememberSaveable { mutableIntStateOf(0) }
    var start by rememberSaveable { mutableStateOf<Long?>(null) }
    var end by rememberSaveable { mutableStateOf<Long?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var picking by rememberSaveable { mutableStateOf(false) }
    val fieldColor = MaterialTheme.colorScheme.surface

    ModalBottomSheet(
        onDismissRequest = { if (!submitting) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).imePadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(R.string.stay_form_title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
            )
            FormLabel(R.string.stay_form_reason)
            RmSegmented(
                options = reasons.map { stringResource(it.label) },
                selectedIndex = reason,
                onSelect = {
                    reason = it
                    onEdit()
                },
            )
            FormLabel(R.string.stay_form_dates)
            val from = start
            val to = end
            Surface(
                onClick = { picking = true },
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = fieldColor,
            ) {
                Text(
                    if (from != null && to != null) {
                        stringResource(R.string.stay_form_range, from.toLocalDate().format(formDate), to.toLocalDate().format(formDate))
                    } else {
                        stringResource(R.string.stay_form_pick_dates)
                    },
                    Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                    color = if (from != null) MaterialTheme.colorScheme.onSurface else RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            RmTextField(
                note,
                {
                    note = it
                    onEdit()
                },
                stringResource(if (reasons[reason] == AbsenceReason.Other) R.string.stay_form_note_other else R.string.stay_form_note),
                Modifier.fillMaxWidth(),
                containerColor = fieldColor,
            )
            Text(
                stringResource(R.string.stay_form_hint),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            if (error != null) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
            RmButton(
                stringResource(R.string.stay_form_submit),
                onClick = { onSubmit(start?.toLocalDate(), end?.toLocalDate(), reasons[reason], note) },
                modifier = Modifier.fillMaxWidth(),
                loading = submitting,
            )
        }
    }

    if (picking) {
        RangeDialog(start, end, stayStart, onDismiss = { picking = false }) { from, to ->
            start = from
            end = to
            picking = false
            onEdit()
        }
    }
}

@Composable
private fun FormLabel(text: Int) {
    Text(stringResource(text), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.labelLarge)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangeDialog(
    start: Long?,
    end: Long?,
    earliest: LocalDate,
    onDismiss: () -> Unit,
    onPick: (Long, Long) -> Unit,
) {
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = start,
        initialSelectedEndDateMillis = end,
        selectableDates = DaysIn(earliest..LocalDate.MAX),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            val from = state.selectedStartDateMillis
            val to = state.selectedEndDateMillis
            TextButton(onClick = { if (from != null && to != null) onPick(from, to) }, enabled = from != null && to != null) {
                Text(stringResource(R.string.stay_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.stay_close)) } },
    ) {
        val from = state.selectedStartDateMillis
        val to = state.selectedEndDateMillis
        // The default headline wraps letter by letter in Vietnamese at large font sizes.
        DateRangePicker(
            state = state,
            modifier = Modifier.weight(1f),
            title = {
                Text(
                    stringResource(R.string.stay_form_dates),
                    Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            },
            headline = {
                Text(
                    when {
                        from != null && to != null -> stringResource(
                            R.string.stay_form_range,
                            from.toLocalDate().format(formDate),
                            to.toLocalDate().format(formDate),
                        )
                        from != null -> from.toLocalDate().format(formDate)
                        else -> stringResource(R.string.stay_form_pick_dates)
                    },
                    Modifier.padding(start = 24.dp, end = 12.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            showModeToggle = false,
        )
    }
}

/** Picks one date on or before [latest], starting at [initial]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateDialog(
    initial: LocalDate,
    latest: LocalDate,
    onDismiss: () -> Unit,
    earliest: LocalDate = LocalDate.MIN,
    onPick: (LocalDate) -> Unit,
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.toPickerMillis(),
        selectableDates = DaysIn(earliest..latest),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            val selected = state.selectedDateMillis
            TextButton(onClick = { if (selected != null) onPick(selected.toLocalDate()) }, enabled = selected != null) {
                Text(stringResource(R.string.stay_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.stay_close)) } },
    ) {
        DatePicker(state = state)
    }
}
