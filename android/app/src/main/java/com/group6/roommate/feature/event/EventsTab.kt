package com.group6.roommate.feature.event

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val DayCellHeight = 46.dp
private val shortDateFormat = DateTimeFormatter.ofPattern("dd/MM")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EventsTab(
    roomId: String,
    onDetail: (String) -> Unit,
    onSelectedDateChanged: (LocalDate) -> Unit = {},
    model: EventsViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.selectedDate) {
        onSelectedDateChanged(state.selectedDate)
    }
    LaunchedEffect(model, lifecycle, roomId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.open(roomId)
            model.listen(roomId)
        }
    }
    LaunchedEffect(model) {
        model.notices.collect { messageRes ->
            snackbar.showSnackbar(context.getString(messageRes))
        }
    }

    val dayCounts = remember(state.month, state.items) {
        val counts = mutableMapOf<Int, Int>()
        for (item in state.items) {
            for (day in eventDaysInMonth(item.startsAt, item.endsAt, state.month)) {
                counts[day] = (counts[day] ?: 0) + 1
            }
        }
        counts
    }
    val dayEvents = remember(state.selectedDate, state.items) {
        eventsForDate(state.items, state.selectedDate)
    }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = model::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "calendar") {
                    EventMonthCalendar(
                        month = state.month,
                        selectedDate = state.selectedDate,
                        dayCounts = dayCounts,
                        onMonth = model::showMonth,
                        onSelectDate = model::selectDate,
                    )
                }

                item(key = "day-heading") {
                    Text(
                        text = formatSelectedDayHeading(state.selectedDate),
                        modifier = Modifier
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .semantics { heading() },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = RoomMateTheme.colors.textSecondary,
                    )
                }

                when {
                    state.loading -> item(key = "loading") {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(28.dp))
                        }
                    }
                    state.error != null -> item(key = "error") {
                        RmCard(Modifier.fillMaxWidth()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    stringResource(state.error!!),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                RmButton(
                                    stringResource(R.string.event_retry),
                                    onClick = model::retry,
                                    variant = RmButtonVariant.Text,
                                )
                            }
                        }
                    }
                    dayEvents.isEmpty() -> item(key = "empty") {
                        RmCard(Modifier.fillMaxWidth()) {
                            Text(
                                text = stringResource(R.string.event_empty_day),
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodyMedium,
                                color = RoomMateTheme.colors.textSecondary,
                            )
                        }
                    }
                    else -> items(dayEvents, key = EventSummary::id) { event ->
                        EventCard(
                            event = event,
                            joinBusy = event.id in state.busyJoinIds,
                            onOpen = { onDetail(event.id) },
                            onToggleJoin = { model.toggleJoin(event) },
                        )
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun EventMonthCalendar(
    month: YearMonth,
    selectedDate: LocalDate,
    dayCounts: Map<Int, Int>,
    onMonth: (YearMonth) -> Unit,
    onSelectDate: (LocalDate) -> Unit,
) {
    val today = LocalDate.now(EventZone)
    val leading = month.atDay(1).dayOfWeek.value - 1
    val cells = List(leading) { 0 } + (1..month.lengthOfMonth()).toList()
    val rows = (cells.size + 6) / 7

    RmCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CalendarArrow(R.string.event_previous_month, flipped = false) {
                onMonth(month.minusMonths(1))
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.event_month_title, month.monthValue, month.year),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (month == YearMonth.from(today)) {
                    Text(
                        stringResource(R.string.event_today, today.format(shortDateFormat)),
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            CalendarArrow(R.string.event_next_month, flipped = true) {
                onMonth(month.plusMonths(1))
            }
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
        Spacer(Modifier.height(4.dp))
        LazyVerticalGrid(
            columns = GridCells.Fixed(7),
            modifier = Modifier.fillMaxWidth().height(DayCellHeight * rows),
            userScrollEnabled = false,
        ) {
            items(cells) { day ->
                if (day == 0) {
                    Spacer(Modifier.height(DayCellHeight))
                } else {
                    val date = month.atDay(day)
                    EventDayCell(
                        day = day,
                        date = date,
                        today = today,
                        isSelected = date == selectedDate,
                        eventCount = dayCounts[day] ?: 0,
                        onClick = { onSelectDate(date) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CalendarArrow(@StringRes label: Int, flipped: Boolean, onClick: () -> Unit) {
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
private fun EventDayCell(
    day: Int,
    date: LocalDate,
    today: LocalDate,
    isSelected: Boolean,
    eventCount: Int,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val isToday = date == today
    val description = stringResource(R.string.event_day_description, day, eventCount)
    val todayBg = scheme.primary.copy(alpha = if (colors.isDark) 0.24f else 0.14f)

    Column(
        modifier = Modifier
            .height(DayCellHeight)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                selected = isSelected
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .then(
                    when {
                        isSelected -> Modifier.background(ButtonBlue, CircleShape)
                        isToday -> Modifier.background(todayBg, CircleShape)
                        else -> Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = day.toString(),
                color = when {
                    isSelected -> Color.White
                    isToday -> scheme.primary
                    date.isBefore(today) -> colors.textSecondary
                    else -> scheme.onSurface
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium,
            )
        }
        Row(
            modifier = Modifier.height(8.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(eventCount.coerceAtMost(3)) {
                Box(
                    Modifier
                        .size(5.dp)
                        .background(scheme.primary, CircleShape),
                )
            }
        }
    }
}

@Composable
private fun EventCard(
    event: EventSummary,
    joinBusy: Boolean,
    onOpen: () -> Unit,
    onToggleJoin: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f
    val elevation = if (colors.isDark) 0.dp else 2.dp

    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onOpen),
        shape = RoundedCornerShape(18.dp),
        color = scheme.surface,
        shadowElevation = elevation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(scheme.primary.copy(alpha = softAlpha), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_calendar),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = scheme.primary,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = event.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val timeText = formatEventCardTime(event.startsAt, event.endsAt)
                val timeAndLocation = if (!event.location.isNullOrBlank()) {
                    "$timeText · ${event.location}"
                } else {
                    timeText
                }
                Text(
                    text = timeAndLocation,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.event_participants_count, event.participantCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            JoinPillButton(
                joined = event.isJoined,
                busy = joinBusy,
                onClick = onToggleJoin,
            )
        }
    }
}

@Composable
private fun JoinPillButton(
    joined: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
) {
    val colors = RoomMateTheme.colors
    val greenAlpha = if (colors.isDark) 0.22f else 0.14f
    val bg = if (joined) colors.success.copy(alpha = greenAlpha) else ButtonBlue
    val fg = if (joined) colors.success else Color.White

    Surface(
        onClick = onClick,
        enabled = !busy,
        shape = CircleShape,
        color = bg,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = fg,
                    strokeWidth = 2.dp,
                )
            } else {
                Text(
                    text = stringResource(if (joined) R.string.event_joined else R.string.event_join),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fg,
                )
            }
        }
    }
}
