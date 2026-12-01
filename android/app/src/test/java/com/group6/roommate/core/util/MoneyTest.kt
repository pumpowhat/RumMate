package com.group6.roommate.core.util

import org.junit.Assert.assertEquals
import org.junit.Test

class MoneyTest {
    @Test
    fun groupsVietnameseDongWithPeriods() {
        assertEquals("1.250.000 ₫", formatVnd(1_250_000))
    }

    @Test
    fun usesUnicodeMinusIncludingForMinimumLong() {
        assertEquals("−120.000 ₫", formatVnd(-120_000))
        assertEquals("−9.223.372.036.854.775.808 ₫", formatVnd(Long.MIN_VALUE))
    }

    @Test
    fun includesSignForPositiveBalancesWhenRequested() {
        assertEquals("+245.000 ₫", formatVnd(245_000, showPositiveSign = true))
    }

    @Test
    fun leavesZeroUnsignedLikeTheDesign() {
        assertEquals("0 ₫", formatVnd(0, showPositiveSign = true))
    }
}
