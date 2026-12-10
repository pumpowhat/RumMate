package com.group6.roommate.feature.poll

import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PollDraftTest {
    private val now = Instant.parse("2026-12-10T09:00:00Z")

    @Test
    fun requiresEnoughNonBlankOptionsAndAFutureDeadline() {
        assertFalse(validPollDraft("Question", listOf("One"), now.plusSeconds(60), now))
        assertFalse(validPollDraft("Question", listOf("One", " "), now.plusSeconds(60), now))
        assertFalse(validPollDraft("Question", listOf("One", "Two"), null, now))
        assertFalse(validPollDraft("Question", listOf("One", "Two"), now, now))
        assertTrue(validPollDraft("Question", listOf("One", "Two"), now.plusSeconds(60), now))
    }
}
