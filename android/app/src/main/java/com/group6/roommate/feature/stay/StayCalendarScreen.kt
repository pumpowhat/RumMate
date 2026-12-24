package com.group6.roommate.feature.stay

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.room.RoomInitial
import com.group6.roommate.feature.room.RoomLoading
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.DEMO_ROOM_ID
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val fullDate = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val shortDate = DateTimeFormatter.ofPattern("dd/MM")
private val choreDue = DateTimeFormatter.ofPattern("HH:mm dd/MM")
private val CellHeight = 46.dp

/** F5: the month stay calendar, absence requests and the move-in date of one room. */
@Composable
internal fun StayCalendarScreen(roomId: String, isOwner: Boolean) {
    if (roomId == DEMO_ROOM_ID) {
        RoomPageColumn { Text(stringResource(R.string.stay_demo), color = RoomMateTheme.colors.textSecondary) }
        return
    }
    val model: StayViewModel = hiltViewModel()
    val state by model.state.collectAsState()
    val context = LocalContext.current
    var formOpen by rememberSaveable { mutableStateOf(false) }
    var rejecting by rememberSaveable { mutableStateOf<String?>(null) }
    var pickingMoveIn by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(model) {
        model.events.collect { event ->
            val text = when (event) {
                is StayEvent.Message -> event.text
                is StayEvent.AbsenceSent -> {
                    formOpen = false
                    event.text
                }
            }
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "calendar") {
                MonthCalendar(state.month, state.calendar, state.myUserId, model::showMonth)
            }
            val calendar = state.calendar
            when {
                calendar == null && state.loading -> item(key = "loading") { RoomLoading() }
                calendar == null -> item(key = "error") { LoadFailure(state.loadError, model::refresh) }
                else -> {
                    // The calendar loaded but the user or the requests did not.
                    if (state.loadError != null && !state.loading) {
                        item(key = "partial-error") { LoadFailure(state.loadError, model::refresh, R.string.stay_partial_failed) }
                    }
                    item(key = "members") {
                        MembersSection(calendar, state.myUserId, state.myStay, enabled = !state.savingMoveIn) {
                            pickingMoveIn = true
                        }
                    }
                    item(key = "requests") {
                        RequestsSection(
                            requests = state.requests,
                            myUserId = state.myUserId,
                            isOwner = isOwner,
                            busy = state.busyRequests,
                            onApprove = model::approve,
                            onReject = { rejecting = it },
                            onCancel = model::cancel,
                        )
                    }
                    item(key = "footer") {
                        Text(
                            stringResource(R.string.stay_footer),
                            Modifier.padding(horizontal = 4.dp),
                            color = RoomMateTheme.colors.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), color = MaterialTheme.colorScheme.background) {
            RmButton(
                stringResource(R.string.stay_new_absence),
                onClick = {
                    model.clearFormError()
                    formOpen = true
                },
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                // The form needs your move-in date, the earliest day an absence may start.
                enabled = state.myStay != null,
            )
        }
    }

    val myStay = state.myStay
    if (formOpen && myStay != null) {
        AbsenceForm(
            stayStart = LocalDate.parse(myStay.stayStart),
            submitting = state.submitting,
            error = state.formError,
            onEdit = model::clearFormError,
            onDismiss = { formOpen = false },
            onSubmit = model::requestAbsence,
        )
    }
    if (state.choreConflicts.isNotEmpty()) {
        ChoreConflictsDialog(state.choreConflicts, model::dismissChoreConflicts)
    }
    rejecting?.let { id ->
        RejectDialog(onDismiss = { rejecting = null }) { reason ->
            rejecting = null
            model.reject(id, reason)
        }
    }
    if (pickingMoveIn) {
        val today = LocalDate.now(RoomZone)
        val current = myStay?.stayStart?.let(LocalDate::parse) ?: today
        DateDialog(current, latest = today.plusDays(MAX_MOVE_IN_DAYS_AHEAD), onDismiss = { pickingMoveIn = false }) { date ->
            pickingMoveIn = false
            model.setMoveIn(date)
        }
    }
}

/** Tells the user which chores fall in the absence they just requested. */
@Composable
private fun ChoreConflictsDialog(chores: List<AbsenceChore>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stay_chores_title, chores.size)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                chores.forEach { chore ->
                    val due = Instant.parse(chore.dueAt).atZone(RoomZone).format(choreDue)
                    Text(stringResource(R.string.stay_chores_item, chore.title, due))
                }
                Text(stringResource(R.string.stay_chores_hint), color = RoomMateTheme.colors.textSecondary)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.stay_chores_ok)) } },
    )
}

@Composable
private fun LoadFailure(error: ApiResult<*>?, onRetry: () -> Unit, @StringRes fallback: Int = R.string.stay_load_failed) {
    val message = when {
        error is ApiResult.NetworkError -> R.string.stay_error_network
        error is ApiResult.HttpError && error.statusCode in setOf(403, 404) -> R.string.stay_error_forbidden
        else -> fallback
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(message), color = MaterialTheme.colorScheme.error)
        RmButton(stringResource(R.string.stay_retry), onRetry, variant = RmButtonVariant.Text)
    }
}

private data class DayMark(val color: Int, val approved: Boolean)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthCalendar(
    month: YearMonth,
    calendar: StayCalendar?,
    myUserId: String?,
    onMonth: (YearMonth) -> Unit,
) {
    val today = LocalDate.now(RoomZone)
    val shown = calendar?.takeIf { it.month == month.toString() }
    // Each member keeps one colour; a filled dot is an approved absence, a ring a pending one.
    val marks = remember(shown) {
        val byDay = mutableMapOf<Int, MutableList<DayMark>>()
        shown?.members?.forEachIndexed { index, stay ->
            for (absence in stay.absences) {
                val from = maxOf(LocalDate.parse(absence.startDate), month.atDay(1))
                val to = minOf(LocalDate.parse(absence.endDate), month.atEndOfMonth())
                var day = from
                while (!day.isAfter(to)) {
                    byDay.getOrPut(day.dayOfMonth) { mutableListOf() }
                        .add(DayMark(index, absence.status == AbsenceStatus.Approved))
                    day = day.plusDays(1)
                }
            }
        }
        byDay
    }
    val leading = month.atDay(1).dayOfWeek.value - 1
    val cells = List(leading) { 0 } + (1..month.lengthOfMonth()).toList()
    val rows = (cells.size + 6) / 7

    RmCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MonthArrow(R.string.stay_previous_month, flipped = false) { onMonth(month.minusMonths(1)) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.stay_month_title, month.monthValue, month.year),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (month == YearMonth.from(today)) {
                    Text(
                        stringResource(R.string.stay_today, today.format(shortDate)),
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            MonthArrow(R.string.stay_next_month, flipped = true) { onMonth(month.plusMonths(1)) }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf(
                R.string.stay_weekday_mon, R.string.stay_weekday_tue, R.string.stay_weekday_wed,
                R.string.stay_weekday_thu, R.string.stay_weekday_fri, R.string.stay_weekday_sat,
                R.string.stay_weekday_sun,
            ).forEach {
                Text(
                    stringResource(it),
                    Modifier.weight(1f),
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                )
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(7),
            modifier = Modifier.fillMaxWidth().height(CellHeight * rows),
            userScrollEnabled = false,
        ) {
            items(cells) { day ->
                if (day == 0) {
                    Spacer(Modifier.height(CellHeight))
                } else {
                    DayCell(day, month.atDay(day), today, marks[day].orEmpty())
                }
            }
        }
        val legend = shown?.members.orEmpty().mapIndexedNotNull { index, stay ->
            if (stay.absences.isEmpty()) return@mapIndexedNotNull null
            val name = if (stay.member.userId == myUserId) stringResource(R.string.stay_you) else stay.member.displayName
            val approved = stay.absences.any { it.status == AbsenceStatus.Approved }
            Triple(index, approved, stringResource(if (approved) R.string.stay_legend_away else R.string.stay_legend_requested, name))
        }
        if (legend.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                legend.forEach { (index, approved, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MarkDot(memberColor(index), approved, size = 9)
                        Text(label, style = MaterialTheme.typography.bodySmall, color = RoomMateTheme.colors.textSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthArrow(@StringRes label: Int, flipped: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            painterResource(R.drawable.ic_nav_back),
            contentDescription = stringResource(label),
            modifier = if (flipped) Modifier.rotate(180f) else Modifier,
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun DayCell(day: Int, date: LocalDate, today: LocalDate, marks: List<DayMark>) {
    val isToday = date == today
    val description = stringResource(R.string.stay_day_absences, day, marks.size)
    Column(
        Modifier.height(CellHeight).clearAndSetSemantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(28.dp).then(
                if (isToday) Modifier.background(MaterialTheme.colorScheme.primary, CircleShape) else Modifier,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                day.toString(),
                color = when {
                    isToday -> Color.White
                    date.isBefore(today) -> RoomMateTheme.colors.textSecondary
                    else -> MaterialTheme.colorScheme.onSurface
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
            )
        }
        Row(Modifier.height(8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            marks.take(3).forEach { MarkDot(memberColor(it.color), it.approved, size = 6) }
        }
    }
}

@Composable
private fun MarkDot(color: Color, filled: Boolean, size: Int) {
    val shape = RoundedCornerShape(2.dp)
    val barWidth = (size + 4).dp
    val barHeight = 4.dp
    Box(
        Modifier.width(barWidth).height(barHeight).then(
            if (filled) Modifier.background(color, shape) else Modifier.border(BorderStroke(1.5.dp, color), shape),
        ),
    )
}

@Composable
private fun memberColor(index: Int): Color {
    val palette = listOf(
        RoomMateTheme.colors.warning,
        RoomMateTheme.colors.success,
        MaterialTheme.colorScheme.primary,
        Color(0xFF5856D6),
        Color(0xFFAF52DE),
        Color(0xFFFF2D55),
    )
    return palette[index % palette.size]
}

@Composable
private fun SectionHeading(@StringRes text: Int) {
    Text(
        stringResource(text),
        Modifier.padding(horizontal = 4.dp, vertical = 4.dp).semantics { heading() },
        color = RoomMateTheme.colors.textSecondary,
        style = MaterialTheme.typography.labelLarge,
    )
}

@Composable
private fun MembersSection(
    calendar: StayCalendar,
    myUserId: String?,
    myStay: MemberStay?,
    enabled: Boolean,
    onEditMoveIn: () -> Unit,
) {
    Column {
        SectionHeading(R.string.stay_members_heading)
        RmListGroup {
            calendar.members.forEachIndexed { index, stay ->
                val mine = stay.member.userId == myUserId
                RmListRow(
                    title = if (mine) "${stay.member.displayName} (${stringResource(R.string.stay_you)})" else stay.member.displayName,
                    subtitle = stringResource(
                        R.string.stay_member_days,
                        LocalDate.parse(stay.stayStart).format(fullDate),
                        stay.presentDays,
                    ),
                    leading = { RoomInitial(stay.member.displayName, stay.member.avatarUrl) },
                    trailing = { MarkDot(memberColor(index), filled = true, size = 10) },
                    showDivider = index < calendar.members.lastIndex || myStay != null,
                )
            }
            if (myStay != null) {
                RmListRow(
                    title = stringResource(R.string.stay_move_in_title),
                    subtitle = LocalDate.parse(myStay.stayStart).format(fullDate),
                    trailing = {
                        Text(stringResource(R.string.stay_move_in_edit), color = MaterialTheme.colorScheme.primary)
                    },
                    onClick = if (enabled) onEditMoveIn else null,
                )
            }
        }
    }
}

@Composable
private fun RequestsSection(
    requests: List<Absence>?,
    myUserId: String?,
    isOwner: Boolean,
    busy: Set<String>,
    onApprove: (String) -> Unit,
    onReject: (String) -> Unit,
    onCancel: (String) -> Unit,
) {
    Column {
        SectionHeading(R.string.stay_requests_heading)
        if (requests.isNullOrEmpty()) {
            Text(
                stringResource(if (requests == null) R.string.stay_requests_failed else R.string.stay_requests_empty),
                Modifier.padding(horizontal = 4.dp),
                color = RoomMateTheme.colors.textSecondary,
            )
            return@Column
        }
        RmListGroup {
            requests.forEachIndexed { index, request ->
                val mine = request.member.userId == myUserId
                RequestRow(
                    request = request,
                    mine = mine,
                    canReview = isOwner && !mine,
                    busy = request.id in busy,
                    onApprove = { onApprove(request.id) },
                    onReject = { onReject(request.id) },
                    onCancel = { onCancel(request.id) },
                )
                if (index < requests.lastIndex) {
                    HorizontalDivider(Modifier.padding(start = 64.dp), color = RoomMateTheme.colors.separator, thickness = 0.5.dp)
                }
            }
        }
    }
}

@Composable
private fun RequestRow(
    request: Absence,
    mine: Boolean,
    canReview: Boolean,
    busy: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onCancel: () -> Unit,
) {
    val start = LocalDate.parse(request.startDate)
    val end = LocalDate.parse(request.endDate)
    val name = if (mine) stringResource(R.string.stay_you) else request.member.displayName
    val details = buildList {
        add(stringResource(R.string.stay_request_range, start.format(shortDate), end.format(fullDate), ChronoUnit.DAYS.between(start, end).toInt() + 1))
        request.note?.let(::add)
        request.rejectReason?.let { add(stringResource(R.string.stay_request_rejected_reason, it)) }
    }
    Column {
        RmListRow(
            title = stringResource(R.string.stay_request_title, name, stringResource(request.reason.label)),
            subtitle = details.joinToString("\n"),
            leading = { RoomInitial(request.member.displayName, request.member.avatarUrl) },
            trailing = { AbsenceChip(request.status) },
        )
        if (request.status == AbsenceStatus.Pending && (canReview || mine)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 64.dp, end = 16.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (canReview) {
                    RmButton(stringResource(R.string.stay_reject), onReject, Modifier.weight(1f), RmButtonVariant.Text, enabled = !busy)
                    RmButton(stringResource(R.string.stay_approve), onApprove, Modifier.weight(1f), RmButtonVariant.Primary, loading = busy)
                } else {
                    RmButton(stringResource(R.string.stay_cancel_request), onCancel, Modifier.weight(1f), RmButtonVariant.Destructive, loading = busy)
                }
            }
        }
    }
}

@get:StringRes
internal val AbsenceReason.label: Int
    get() = when (this) {
        AbsenceReason.Hometown -> R.string.stay_reason_hometown
        AbsenceReason.BusinessTrip -> R.string.stay_reason_business_trip
        AbsenceReason.Travel -> R.string.stay_reason_travel
        AbsenceReason.Other -> R.string.stay_reason_other
    }

@Composable
private fun AbsenceChip(status: AbsenceStatus) {
    val theme = RoomMateTheme.colors
    val (label, color) = when (status) {
        AbsenceStatus.Pending -> R.string.stay_status_pending to theme.warning
        AbsenceStatus.Approved -> R.string.stay_status_approved to theme.success
        AbsenceStatus.Rejected -> R.string.stay_status_rejected to theme.textSecondary
        AbsenceStatus.Cancelled -> R.string.stay_status_cancelled to theme.textSecondary
        AbsenceStatus.Expired -> R.string.stay_status_expired to theme.textSecondary
    }
    val surface = MaterialTheme.colorScheme.surface
    Surface(shape = CircleShape, color = color.copy(alpha = 0.12f).compositeOver(surface)) {
        Text(
            stringResource(label),
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            color = color,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun RejectDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    var showError by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stay_reject_title)) },
        text = {
            RmTextField(
                reason,
                {
                    reason = it
                    showError = false
                },
                stringResource(R.string.stay_reject_reason),
                Modifier.fillMaxWidth(),
                error = if (showError) stringResource(R.string.stay_reject_reason_required) else null,
            )
        },
        confirmButton = {
            RmButton(
                stringResource(R.string.stay_reject),
                onClick = { if (reason.isBlank()) showError = true else onConfirm(reason) },
                variant = RmButtonVariant.Destructive,
            )
        },
        dismissButton = {
            RmButton(stringResource(R.string.stay_close), onDismiss, variant = RmButtonVariant.Link)
        },
    )
}
