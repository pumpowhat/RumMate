package com.group6.roommate.feature.event

import android.widget.Toast
import androidx.annotation.StringRes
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.NeutralControlTint
import com.group6.roommate.ui.theme.RoomMateTheme
import com.group6.roommate.ui.theme.SwitchOnGreen
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private enum class EventPickerTarget { StartDate, StartTime, EndDate, EndTime }

private val formDateFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val formTimeFormat = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EventFormScreen(
    roomId: String,
    eventId: String?,
    initialDate: String?,
    onDone: () -> Unit,
    onGone: () -> Unit,
    model: EventFormViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val defaultStart = remember(initialDate) {
        val now = ZonedDateTime.now(EventZone)
        val baseDate = initialDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: now.toLocalDate()
        val nextHour = now.plusHours(1).withMinute(0).withSecond(0).withNano(0)
        val defaultTime = if (baseDate == now.toLocalDate() && nextHour.toLocalDate() == baseDate) {
            nextHour.toLocalTime()
        } else {
            LocalTime.of(19, 0)
        }
        ZonedDateTime.of(baseDate, defaultTime, EventZone)
    }
    val defaultEnd = remember(defaultStart) { defaultStart.plusHours(1) }

    var initialized by rememberSaveable(roomId, eventId) { mutableStateOf(false) }
    var title by rememberSaveable(roomId, eventId) { mutableStateOf("") }
    var location by rememberSaveable(roomId, eventId) { mutableStateOf("") }
    var description by rememberSaveable(roomId, eventId) { mutableStateOf("") }
    var startDateIso by rememberSaveable(roomId, eventId) { mutableStateOf(defaultStart.toLocalDate().toString()) }
    var startHour by rememberSaveable(roomId, eventId) { mutableIntStateOf(defaultStart.hour) }
    var startMinute by rememberSaveable(roomId, eventId) { mutableIntStateOf(defaultStart.minute) }
    var hasEnd by rememberSaveable(roomId, eventId) { mutableStateOf(false) }
    var endDateIso by rememberSaveable(roomId, eventId) { mutableStateOf(defaultEnd.toLocalDate().toString()) }
    var endHour by rememberSaveable(roomId, eventId) { mutableIntStateOf(defaultEnd.hour) }
    var endMinute by rememberSaveable(roomId, eventId) { mutableIntStateOf(defaultEnd.minute) }
    var reminderOptionName by rememberSaveable(roomId, eventId) { mutableStateOf(ReminderOption.Min30.name) }
    var customReminderText by rememberSaveable(roomId, eventId) { mutableStateOf("") }
    var selectedMemberIds by rememberSaveable(roomId, eventId) { mutableStateOf(arrayListOf<String>()) }
    var loadedMemberIds by rememberSaveable(roomId, eventId) { mutableStateOf(arrayListOf<String>()) }
    var activePicker by rememberSaveable { mutableStateOf<EventPickerTarget?>(null) }

    LaunchedEffect(roomId, eventId) {
        model.load(roomId, eventId)
    }

    LaunchedEffect(state.gone) {
        if (state.gone) {
            Toast.makeText(context, R.string.event_gone, Toast.LENGTH_SHORT).show()
            onGone()
        }
    }

    LaunchedEffect(state.loading, state.existing, state.myMemberId, state.members) {
        if (state.loading || initialized) return@LaunchedEffect
        val existing = state.existing
        if (existing != null) {
            title = existing.title
            location = existing.location.orEmpty()
            description = existing.description.orEmpty()
            val start = runCatching { Instant.parse(existing.startsAt).atZone(EventZone) }.getOrNull() ?: defaultStart
            startDateIso = start.toLocalDate().toString()
            startHour = start.hour
            startMinute = start.minute
            val end = existing.endsAt?.let { runCatching { Instant.parse(it).atZone(EventZone) }.getOrNull() }
            if (end != null) {
                hasEnd = true
                endDateIso = end.toLocalDate().toString()
                endHour = end.hour
                endMinute = end.minute
            } else {
                hasEnd = false
                val fallbackEnd = start.plusHours(1)
                endDateIso = fallbackEnd.toLocalDate().toString()
                endHour = fallbackEnd.hour
                endMinute = fallbackEnd.minute
            }
            val (option, custom) = reminderOptionFor(existing.remindBeforeMin)
            reminderOptionName = option.name
            customReminderText = custom
            loadedMemberIds = ArrayList(existing.participants.map(EventMember::memberId))
            selectedMemberIds = ArrayList(loadedMemberIds)
            initialized = true
        } else if (eventId == null && state.loadError == null) {
            state.myMemberId?.let { myId ->
                selectedMemberIds = arrayListOf(myId)
            }
            initialized = true
        }
    }

    val startDate = LocalDate.parse(startDateIso)
    val startTime = LocalTime.of(startHour, startMinute)
    val startZoned = ZonedDateTime.of(startDate, startTime, EventZone)

    val endDate = LocalDate.parse(endDateIso)
    val endTime = LocalTime.of(endHour, endMinute)
    val endZoned = ZonedDateTime.of(endDate, endTime, EventZone)

    val reminderOption = ReminderOption.entries.firstOrNull { it.name == reminderOptionName } ?: ReminderOption.None
    val endInvalid = hasEnd && !endZoned.isAfter(startZoned)
    val customReminderInvalid = reminderOption == ReminderOption.Custom && !isValidReminderInput(reminderOption, customReminderText)
    val canSubmit = !state.loading && !state.submitting &&
        canSubmitEvent(title, startZoned, hasEnd, endZoned, reminderOption, customReminderText)

    RoomPageColumn {
        when {
            state.loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            state.loadError != null -> RmCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(state.loadError!!), color = MaterialTheme.colorScheme.error)
                    RmButton(
                        stringResource(R.string.event_retry),
                        onClick = { model.load(roomId, eventId) },
                        variant = RmButtonVariant.Text,
                    )
                }
            }
            else -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                RmCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        RmTextField(
                            value = title,
                            onValueChange = { title = it.take(MAX_EVENT_TITLE); model.clearSubmitError() },
                            label = stringResource(R.string.event_form_title),
                            placeholder = stringResource(R.string.event_form_title_placeholder),
                            enabled = !state.submitting,
                        )
                        RmTextField(
                            value = location,
                            onValueChange = { location = it.take(MAX_EVENT_LOCATION); model.clearSubmitError() },
                            label = stringResource(R.string.event_form_location),
                            placeholder = stringResource(R.string.event_form_location_placeholder),
                            enabled = !state.submitting,
                        )
                        RmTextField(
                            value = description,
                            onValueChange = { description = it.take(MAX_EVENT_DESCRIPTION); model.clearSubmitError() },
                            label = stringResource(R.string.event_form_description),
                            placeholder = stringResource(R.string.event_form_description_placeholder),
                            singleLine = false,
                            minLines = 3,
                            maxLines = 5,
                            enabled = !state.submitting,
                        )
                    }
                }

                RmCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        DateTimeRow(
                            label = stringResource(R.string.event_form_start),
                            date = startDate,
                            time = startTime,
                            enabled = !state.submitting,
                            onPickDate = { activePicker = EventPickerTarget.StartDate },
                            onPickTime = { activePicker = EventPickerTarget.StartTime },
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = hasEnd,
                                    enabled = !state.submitting,
                                    role = Role.Switch,
                                    onValueChange = { checked ->
                                        hasEnd = checked
                                        if (checked && !endZoned.isAfter(startZoned)) {
                                            val suggested = startZoned.plusHours(1)
                                            endDateIso = suggested.toLocalDate().toString()
                                            endHour = suggested.hour
                                            endMinute = suggested.minute
                                        }
                                        model.clearSubmitError()
                                    },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.event_form_has_end),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Switch(
                                checked = hasEnd,
                                onCheckedChange = null,
                                enabled = !state.submitting,
                                colors = SwitchDefaults.colors(
                                    checkedTrackColor = SwitchOnGreen,
                                    checkedThumbColor = Color.White,
                                    uncheckedTrackColor = NeutralControlTint,
                                    uncheckedThumbColor = Color.White,
                                    uncheckedBorderColor = Color.Transparent,
                                ),
                            )
                        }
                        if (hasEnd) {
                            DateTimeRow(
                                label = stringResource(R.string.event_form_end),
                                date = endDate,
                                time = endTime,
                                enabled = !state.submitting,
                                onPickDate = { activePicker = EventPickerTarget.EndDate },
                                onPickTime = { activePicker = EventPickerTarget.EndTime },
                            )
                            if (endInvalid) {
                                Text(
                                    text = stringResource(R.string.event_form_end_error),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }

                RmCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(R.string.event_form_reminder),
                            color = RoomMateTheme.colors.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ReminderOption.entries.forEach { option ->
                                val selected = option == reminderOption
                                Surface(
                                    onClick = {
                                        reminderOptionName = option.name
                                        model.clearSubmitError()
                                    },
                                    enabled = !state.submitting,
                                    shape = CircleShape,
                                    color = if (selected) ButtonBlue else RoomMateTheme.colors.controlFill,
                                ) {
                                    Text(
                                        text = stringResource(option.labelRes()),
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                        if (reminderOption == ReminderOption.Custom) {
                            RmTextField(
                                value = customReminderText,
                                onValueChange = { raw ->
                                    customReminderText = raw.filter(Char::isDigit).take(5)
                                    model.clearSubmitError()
                                },
                                label = stringResource(R.string.event_remind_custom_label),
                                placeholder = stringResource(R.string.event_remind_custom_placeholder),
                                error = if (customReminderInvalid && customReminderText.isNotEmpty()) {
                                    stringResource(R.string.event_remind_custom_error)
                                } else null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                enabled = !state.submitting,
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.event_form_participants),
                        modifier = Modifier.padding(horizontal = 4.dp),
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (state.members.isEmpty()) {
                        RmCard(Modifier.fillMaxWidth()) {
                            Text(
                                stringResource(R.string.event_form_members_empty),
                                color = RoomMateTheme.colors.textSecondary,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    } else {
                        RmListGroup {
                            state.members.forEachIndexed { index, member ->
                                val checked = member.id in selectedMemberIds
                                val label = if (member.id == state.myMemberId) {
                                    stringResource(R.string.event_form_you_suffix, member.displayName)
                                } else {
                                    member.displayName
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .toggleable(
                                            value = checked,
                                            enabled = !state.submitting,
                                            role = Role.Checkbox,
                                            onValueChange = { nowChecked ->
                                                val updated = ArrayList(selectedMemberIds)
                                                if (nowChecked) {
                                                    if (member.id !in updated) updated.add(member.id)
                                                } else {
                                                    updated.remove(member.id)
                                                }
                                                selectedMemberIds = updated
                                                model.clearSubmitError()
                                            },
                                        )
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    MemberAvatar(
                                        name = member.displayName,
                                        avatarUrl = member.avatarUrl,
                                        size = 34.dp,
                                    )
                                    Text(
                                        text = label,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = null,
                                        enabled = !state.submitting,
                                    )
                                }
                                if (index < state.members.lastIndex) {
                                    HorizontalDivider(
                                        Modifier.padding(start = 60.dp),
                                        color = RoomMateTheme.colors.separator,
                                        thickness = 0.5.dp,
                                    )
                                }
                            }
                        }
                    }
                }

                state.submitError?.let { errorRes ->
                    Text(
                        text = stringResource(errorRes),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                RmButton(
                    text = stringResource(R.string.event_form_save),
                    onClick = {
                        model.save(
                            roomId = roomId,
                            eventId = eventId,
                            title = title,
                            description = description,
                            location = location,
                            startsAtIso = startZoned.toOffsetDateTime().toString(),
                            endsAtIso = if (hasEnd) endZoned.toOffsetDateTime().toString() else null,
                            remindBeforeMin = resolveReminderMinutes(reminderOption, customReminderText),
                            participantMemberIds = if (eventId == null) {
                                selectedMemberIds
                            } else {
                                changedParticipants(loadedMemberIds, selectedMemberIds)
                            },
                            onSaved = onDone,
                        )
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp),
                    enabled = canSubmit,
                    loading = state.submitting,
                )
            }
        }
    }

    when (activePicker) {
        EventPickerTarget.StartDate -> EventDateDialog(startDate, { activePicker = null }) { picked ->
            startDateIso = picked.toString()
            model.clearSubmitError()
        }
        EventPickerTarget.StartTime -> EventTimeDialog(startTime, { activePicker = null }) { picked ->
            startHour = picked.hour
            startMinute = picked.minute
            model.clearSubmitError()
        }
        EventPickerTarget.EndDate -> EventDateDialog(endDate, { activePicker = null }) { picked ->
            endDateIso = picked.toString()
            model.clearSubmitError()
        }
        EventPickerTarget.EndTime -> EventTimeDialog(endTime, { activePicker = null }) { picked ->
            endHour = picked.hour
            endMinute = picked.minute
            model.clearSubmitError()
        }
        null -> Unit
    }
}

@Composable
private fun DateTimeRow(
    label: String,
    date: LocalDate,
    time: LocalTime,
    enabled: Boolean,
    onPickDate: () -> Unit,
    onPickTime: () -> Unit,
) {
    val colors = RoomMateTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                onClick = onPickDate,
                enabled = enabled,
                modifier = Modifier.weight(1.2f),
                shape = MaterialTheme.shapes.small,
                color = colors.input,
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_calendar),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        date.format(formDateFormat),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Surface(
                onClick = onPickTime,
                enabled = enabled,
                modifier = Modifier.weight(0.9f),
                shape = MaterialTheme.shapes.small,
                color = colors.input,
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_clock),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        time.format(formTimeFormat),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventDateDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onSelect: (LocalDate) -> Unit,
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = {
                    state.selectedDateMillis?.let {
                        onSelect(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate())
                    }
                    onDismiss()
                },
            ) { Text(stringResource(R.string.event_form_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.event_form_cancel)) }
        },
    ) {
        DatePicker(state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventTimeDialog(
    initial: LocalTime,
    onDismiss: () -> Unit,
    onSelect: (LocalTime) -> Unit,
) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.event_form_pick_time)) },
        text = {
            Box(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center,
            ) {
                TimePicker(state)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSelect(LocalTime.of(state.hour, state.minute))
                onDismiss()
            }) { Text(stringResource(R.string.event_form_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.event_form_cancel)) }
        },
    )
}

@StringRes
private fun ReminderOption.labelRes(): Int = when (this) {
    ReminderOption.None -> R.string.event_remind_none
    ReminderOption.Min15 -> R.string.event_remind_15m
    ReminderOption.Min30 -> R.string.event_remind_30m
    ReminderOption.Hour1 -> R.string.event_remind_1h
    ReminderOption.Day1 -> R.string.event_remind_1d
    ReminderOption.Custom -> R.string.event_remind_custom
}
