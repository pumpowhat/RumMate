package com.group6.roommate.feature.utility

import com.group6.roommate.R
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UtilityInputsTest {
    @Test
    fun meterValuesAcceptUpToThreeDecimalsAndZero() {
        assertEquals(124.25, meterValue("124,25"))
        assertEquals(0.0, meterValue("0"))
        listOf("-1", "1.0001", "1e3", "1000000000000").forEach { assertNull(meterValue(it)) }
    }

    @Test
    fun tariffDraftBuildsContiguousTiersAndAnUnlimitedEnd() {
        val result = tariffDraft(PricingMode.TIERED, "2026-12-01", "", listOf("100", "200"), listOf("2.000", "2.500", "3000"))
        assertEquals(listOf(
            TariffTier(0.0, 100.0, 2000),
            TariffTier(100.0, 200.0, 2500),
            TariffTier(200.0, null, 3000),
        ), result?.tiers)
        assertNull(tariffDraft(PricingMode.TIERED, "2026-12-01", "", listOf("100", "90"), listOf("2", "3", "4")))
    }

    @Test
    fun defaultIndexComesFromTheNearestEarlierMonth() {
        fun reading(month: String, end: Double) = MeterReading(month, month, 0.0, end, end, 0, "photo")
        val readings = listOf(reading("2027-01-01", 210.0), reading("2026-12-01", 124.0), reading("2026-10-01", 99.0))
        assertEquals(99.0, previousReading(readings, LocalDate.parse("2026-12-01"))?.endIndex)
        assertNull(previousReading(readings, LocalDate.parse("2026-10-01")))
    }

    @Test
    fun readingPeriodDistinguishesEarlierDuplicateAndLaterMonths() {
        val latest = MeterReading("new", "2026-12-01", 0.0, 2.0, 2.0, 100, "photo")
        assertEquals(R.string.utility_later_reading_exists, readingPeriodError(latest, "2026-11-01"))
        assertEquals(R.string.utility_reading_exists, readingPeriodError(latest, latest.periodStart))
        assertNull(readingPeriodError(latest, "2027-01-01"))
        assertNull(readingPeriodError(null, "2026-11-01"))
    }

    @Test
    fun onlyTheRecorderOrOwnerCanRemoveTheLatestReadingWithoutAnExpense() {
        val latest = MeterReading(
            "new", "2026-12-01", 0.0, 2.0, 2.0, 100, "photo", recordedByMemberId = "recorder",
        )
        val previous = latest.copy(id = "old", periodStart = "2026-11-01")
        val history = MeterHistory(listOf(latest, previous), canCreateExpense = true, canManageTariffs = false)
        val ownerHistory = history.copy(canManageTariffs = true)
        assertTrue(history.canDelete(latest, "recorder"))
        assertTrue(ownerHistory.canDelete(latest, "other"))
        assertFalse(history.canDelete(latest, "other"))
        assertFalse(history.canDelete(latest, null))
        assertFalse(ownerHistory.canDelete(previous, "other"))
        assertFalse(ownerHistory.canDelete(latest.copy(expenseId = "expense"), "other"))
    }
}
