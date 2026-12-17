package com.group6.roommate.feature.receipt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptHelpersTest {
    @Test
    fun marksConfidenceStrictlyBelowPointSixAsLow() {
        assertTrue(isLowConfidence(0.0))
        assertTrue(isLowConfidence(0.59))
        assertFalse(isLowConfidence(0.60))
        assertFalse(isLowConfidence(1.0))
    }
}
