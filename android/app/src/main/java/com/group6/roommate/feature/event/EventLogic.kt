package com.group6.roommate.feature.event

import androidx.annotation.StringRes
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal val EventZone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")

internal const val MAX_EVENT_TITLE = 150
internal const val MAX_EVENT_LOCATION = 150
internal const val MAX_EVENT_DESCRIPTION = 2000
internal const val MAX_REMIND_BEFORE_MIN = 43_200

internal enum class ReminderOption(val presetMinutes: Int?) {
    None(null),
    Min15(15),
    Min30(30),
    Hour1(60),
    Day1(1440),
    Custom(null),
}

internal fun reminderOptionFor(minutes: Int?): Pair<ReminderOption, String> = when (minutes) {
    null -> ReminderOption.None to ""
    15 -> ReminderOption.Min15 to ""
    30 -> ReminderOption.Min30 to ""
    60 -> ReminderOption.Hour1 to ""
    1440 -> ReminderOption.Day1 to ""
    else -> ReminderOption.Custom to minutes.toString()
}

internal fun resolveReminderMinutes(option: ReminderOption, customText: String): Int? = when (option) {
    ReminderOption.None -> null
    ReminderOption.Custom -> customText.trim().toIntOrNull()?.takeIf { it in 1..MAX_REMIND_BEFORE_MIN }
    else -> option.presetMinutes
}

internal fun isValidReminderInput(option: ReminderOption, customText: String): Boolean = when (option) {
    ReminderOption.Custom -> resolveReminderMinutes(option, customText) != null
    else -> true
}

internal fun canSubmitEvent(
    title: String,
    start: ZonedDateTime,
    hasEnd: Boolean,
    end: ZonedDateTime,
    reminderOption: ReminderOption,
    customReminderText: String,
): Boolean {
    if (title.isBlank()) return false
    if (hasEnd && !end.isAfter(start)) return false
    if (!isValidReminderInput(reminderOption, customReminderText)) return false
    return true
}

/**
 * Participants to send when saving an edit, or `null` when the user left the list alone. The server
 * replaces the whole list, so resending the loaded one would drop anyone who joined meanwhile.
 */
internal fun changedParticipants(loaded: List<String>, selected: List<String>): List<String>? =
    selected.takeIf { it.toSet() != loaded.toSet() }

/**
 * Day-of-month numbers within [month] that an event spans in `Asia/Ho_Chi_Minh`.
 * An event ending at exact `00:00` on a later day does not spill into that day.
 */
internal fun eventDaysInMonth(
    startsAtIso: String,
    endsAtIso: String?,
    month: YearMonth,
): Set<Int> {
    val startZoned = runCatching { Instant.parse(startsAtIso).atZone(EventZone) }.getOrNull() ?: return emptySet()
    val startDate = startZoned.toLocalDate()
    val endDate = if (endsAtIso == null) {
        startDate
    } else {
        val endZoned = runCatching { Instant.parse(endsAtIso).atZone(EventZone) }.getOrNull() ?: startZoned
        val rawEndDate = endZoned.toLocalDate()
        if (endZoned.toLocalTime() == LocalTime.MIDNIGHT && rawEndDate.isAfter(startDate)) {
            rawEndDate.minusDays(1)
        } else {
            rawEndDate
        }
    }
    val monthStart = month.atDay(1)
    val monthEnd = month.atEndOfMonth()
    if (endDate.isBefore(monthStart) || startDate.isAfter(monthEnd)) return emptySet()
    val from = maxOf(startDate, monthStart)
    val to = minOf(endDate, monthEnd)
    val result = linkedSetOf<Int>()
    var day = from
    while (!day.isAfter(to)) {
        result.add(day.dayOfMonth)
        day = day.plusDays(1)
    }
    return result
}

internal fun eventsForDate(items: List<EventSummary>, date: LocalDate): List<EventSummary> {
    val month = YearMonth.from(date)
    return items.filter { date.dayOfMonth in eventDaysInMonth(it.startsAt, it.endsAt, month) }
}

internal fun defaultSelectedDate(
    month: YearMonth,
    today: LocalDate = LocalDate.now(EventZone),
): LocalDate = if (YearMonth.from(today) == month) today else month.atDay(1)

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val shortDateFormat = DateTimeFormatter.ofPattern("dd/MM")
private val fullDateFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy")

internal fun vietnameseWeekday(dayOfWeek: DayOfWeek): String = when (dayOfWeek) {
    DayOfWeek.MONDAY -> "Thứ 2"
    DayOfWeek.TUESDAY -> "Thứ 3"
    DayOfWeek.WEDNESDAY -> "Thứ 4"
    DayOfWeek.THURSDAY -> "Thứ 5"
    DayOfWeek.FRIDAY -> "Thứ 6"
    DayOfWeek.SATURDAY -> "Thứ 7"
    DayOfWeek.SUNDAY -> "Chủ nhật"
}

internal fun formatSelectedDayHeading(date: LocalDate): String =
    "${vietnameseWeekday(date.dayOfWeek)}, ${date.format(fullDateFormat)}"

internal fun formatEventCardTime(startsAtIso: String, endsAtIso: String?): String {
    val start = runCatching { Instant.parse(startsAtIso).atZone(EventZone) }.getOrNull() ?: return startsAtIso
    val startTime = start.format(timeFormat)
    val end = endsAtIso?.let { runCatching { Instant.parse(it).atZone(EventZone) }.getOrNull() }
    if (end == null) return startTime
    return if (start.toLocalDate() == end.toLocalDate()) {
        "$startTime – ${end.format(timeFormat)}"
    } else {
        "$startTime (${start.format(shortDateFormat)}) – ${end.format(timeFormat)} (${end.format(shortDateFormat)})"
    }
}

internal fun formatEventDetailRange(startsAtIso: String, endsAtIso: String?): String {
    val start = runCatching { Instant.parse(startsAtIso).atZone(EventZone) }.getOrNull() ?: return startsAtIso
    val end = endsAtIso?.let { runCatching { Instant.parse(it).atZone(EventZone) }.getOrNull() }
    val startDay = "${vietnameseWeekday(start.dayOfWeek)}, ${start.format(fullDateFormat)}"
    return when {
        end == null -> "${start.format(timeFormat)} · $startDay"
        start.toLocalDate() == end.toLocalDate() ->
            "${start.format(timeFormat)} – ${end.format(timeFormat)} · $startDay"
        else -> {
            val endDay = "${vietnameseWeekday(end.dayOfWeek)}, ${end.format(fullDateFormat)}"
            "${start.format(timeFormat)} · $startDay\nđến ${end.format(timeFormat)} · $endDay"
        }
    }
}

internal sealed interface ReminderLabel {
    data object None : ReminderLabel
    data class Minutes(val value: Int) : ReminderLabel
    data class Hours(val value: Int) : ReminderLabel
    data class Days(val value: Int) : ReminderLabel
}

internal fun reminderLabelOf(minutes: Int?): ReminderLabel = when {
    minutes == null || minutes <= 0 -> ReminderLabel.None
    minutes % 1440 == 0 -> ReminderLabel.Days(minutes / 1440)
    minutes % 60 == 0 -> ReminderLabel.Hours(minutes / 60)
    else -> ReminderLabel.Minutes(minutes)
}

@StringRes
internal fun eventErrorMessage(result: ApiResult<*>): Int = when {
    result is ApiResult.NetworkError -> R.string.event_error_offline
    result is ApiResult.HttpError && result.statusCode == 404 -> R.string.event_gone
    result is ApiResult.HttpError && result.statusCode == 403 -> R.string.event_error_forbidden
    result is ApiResult.HttpError && result.statusCode == 422 -> R.string.event_error_invalid_participants
    result is ApiResult.HttpError && result.statusCode == 400 -> R.string.event_error_invalid_input
    else -> R.string.event_error_generic
}
