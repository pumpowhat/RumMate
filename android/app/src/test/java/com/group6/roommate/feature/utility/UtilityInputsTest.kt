package com.group6.roommate.feature.utility

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
