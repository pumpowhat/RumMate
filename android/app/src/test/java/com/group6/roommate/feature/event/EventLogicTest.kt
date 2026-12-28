package com.group6.roommate.feature.event

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.notification.notificationRoute
import com.group6.roommate.ui.navigation.RmRoutes
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventLogicTest {
    private val baseStart = ZonedDateTime.of(2026, 12, 28, 19, 30, 0, 0, EventZone)

    @Test
    fun canSubmitRejectsBlankTitleOrInvalidEndOrBadCustomReminder() {
        assertFalse(canSubmitEvent("", baseStart, false, baseStart.plusHours(1), ReminderOption.Min30, ""))
        assertFalse(canSubmitEvent("   ", baseStart, false, baseStart.plusHours(1), ReminderOption.None, ""))
        // End equal to or before start
        assertFalse(canSubmitEvent("Họp phòng", baseStart, true, baseStart, ReminderOption.None, ""))
        assertFalse(canSubmitEvent("Họp phòng", baseStart, true, baseStart.minusMinutes(1), ReminderOption.None, ""))
        // Invalid custom reminder
        assertFalse(canSubmitEvent("Họp phòng", baseStart, false, baseStart.plusHours(1), ReminderOption.Custom, ""))
        assertFalse(canSubmitEvent("Họp phòng", baseStart, false, baseStart.plusHours(1), ReminderOption.Custom, "0"))
        assertFalse(canSubmitEvent("Họp phòng", baseStart, false, baseStart.plusHours(1), ReminderOption.Custom, "50000"))

        // Valid without end time
        assertTrue(canSubmitEvent("Họp phòng", baseStart, false, baseStart, ReminderOption.Min30, ""))
        // Valid with end after start and custom reminder
        assertTrue(canSubmitEvent("Họp phòng", baseStart, true, baseStart.plusHours(2), ReminderOption.Custom, "45"))
    }

    @Test
    fun eventDaysInMonthHandlesVietnamTimezoneAndMultiDaySpans() {
        val dec = YearMonth.of(2026, 12)
        val jan = YearMonth.of(2027, 1)

        // 23:30 on Dec 31 Vietnam time stays in Dec 31 only
        assertEquals(setOf(31), eventDaysInMonth("2026-12-31T16:30:00Z", null, dec))
        assertEquals(emptySet<Int>(), eventDaysInMonth("2026-12-31T16:30:00Z", null, jan))

        // Multi-day event from Nov 30 22:00 to Dec 1 02:00 VN time marks Dec 1
        assertEquals(
            setOf(1),
            eventDaysInMonth("2026-11-30T22:00:00+07:00", "2026-12-01T02:00:00+07:00", dec),
        )
        // Event ending right at Dec 1 00:00 VN time does NOT mark Dec 1
        assertEquals(
            emptySet<Int>(),
            eventDaysInMonth("2026-11-30T20:00:00+07:00", "2026-12-01T00:00:00+07:00", dec),
        )
        // Multi-day span inside December
        assertEquals(
            setOf(10, 11, 12),
            eventDaysInMonth("2026-12-10T09:00:00+07:00", "2026-12-12T18:00:00+07:00", dec),
        )
    }

    @Test
    fun defaultSelectedDatePicksTodayInCurrentMonthAndFirstOtherwise() {
        val today = LocalDate.of(2026, 12, 27)
        assertEquals(today, defaultSelectedDate(YearMonth.of(2026, 12), today))
        assertEquals(LocalDate.of(2027, 1, 1), defaultSelectedDate(YearMonth.of(2027, 1), today))
    }

    @Test
    fun reminderOptionsAndLabelsRoundTrip() {
        assertEquals(ReminderOption.None to "", reminderOptionFor(null))
        assertEquals(ReminderOption.Min30 to "", reminderOptionFor(30))
        assertEquals(ReminderOption.Custom to "45", reminderOptionFor(45))
        assertNull(resolveReminderMinutes(ReminderOption.None, ""))
        assertEquals(60, resolveReminderMinutes(ReminderOption.Hour1, ""))
        assertEquals(45, resolveReminderMinutes(ReminderOption.Custom, "45"))
        assertEquals(ReminderLabel.None, reminderLabelOf(null))
        assertEquals(ReminderLabel.Minutes(45), reminderLabelOf(45))
        assertEquals(ReminderLabel.Hours(2), reminderLabelOf(120))
        assertEquals(ReminderLabel.Days(1), reminderLabelOf(1440))
    }

    @Test
    fun editSendsParticipantsOnlyWhenTheListChanged() {
        assertNull(changedParticipants(listOf("a", "b"), listOf("b", "a")))
        assertEquals(listOf("a"), changedParticipants(listOf("a", "b"), listOf("a")))
        assertEquals(emptyList<String>(), changedParticipants(listOf("a"), emptyList()))

        fun encode(participants: List<String>?) = Json.encodeToJsonElement(
            UpdateEventRequest.serializer(),
            UpdateEventRequest("Họp phòng", null, null, "2026-12-28T19:30+07:00", null, null, participants),
        ).jsonObject

        // Left out keeps the server's participants; the other nulls are still sent to clear fields.
        assertFalse("participantMemberIds" in encode(null))
        assertEquals(JsonNull, encode(null)["endsAt"])
        assertTrue("participantMemberIds" in encode(emptyList()))
    }

    @Test
    fun mapsErrorsAndNotificationRoutes() {
        assertEquals(R.string.event_gone, eventErrorMessage(ApiResult.HttpError(404, null)))
        assertEquals(R.string.event_error_forbidden, eventErrorMessage(ApiResult.HttpError(403, null)))
        assertEquals(R.string.event_error_invalid_participants, eventErrorMessage(ApiResult.HttpError(422, null)))
        assertEquals(R.string.event_error_offline, eventErrorMessage(ApiResult.NetworkError(IOException("offline"))))

        assertEquals(
            RmRoutes.EventDetail("ev-1"),
            notificationRoute("event.reminder", mapOf("eventId" to "ev-1")),
        )
        assertEquals(
            RmRoutes.EventDetail("ev-2"),
            notificationRoute("event.created", mapOf("eventId" to "ev-2")),
        )
        assertEquals(
            RmRoutes.BoardAndPolls(initialTab = 2),
            notificationRoute("event.reminder", emptyMap()),
        )
    }
}
