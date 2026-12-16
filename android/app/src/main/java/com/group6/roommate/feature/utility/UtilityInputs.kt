package com.group6.roommate.feature.utility

import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

private val MeterPattern = Regex("[0-9]{1,12}([.,][0-9]{1,3})?")
private val PricePattern = Regex("([0-9]+|[0-9]{1,3}(\\.[0-9]{3})+)")
private const val MaxTariffPrice = 9_007_199_254_740_991L

internal fun meterValue(text: String): Double? =
    text.trim().takeIf(MeterPattern::matches)?.replace(',', '.')?.toDoubleOrNull()

internal fun tariffPrice(text: String): Long? =
    text.trim().takeIf(PricePattern::matches)?.replace(".", "")?.toLongOrNull()?.takeIf { it <= MaxTariffPrice }

internal fun inputValue(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

internal fun displayQuantity(value: Double): String = NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN"))
    .apply { maximumFractionDigits = 3 }.format(value)

internal fun previousReading(readings: List<MeterReading>, period: LocalDate): MeterReading? =
    readings.firstOrNull { it.periodStart < period.toString() }

internal fun readingPeriodError(latest: MeterReading?, period: String): Int? {
    if (latest == null) return null
    return when {
        period < latest.periodStart -> com.group6.roommate.R.string.utility_later_reading_exists
        period == latest.periodStart -> com.group6.roommate.R.string.utility_reading_exists
        else -> null
    }
}

internal fun MeterHistory.canDelete(reading: MeterReading, myMemberId: String?): Boolean =
    items.firstOrNull()?.id == reading.id && reading.expenseId == null &&
        (canManageTariffs || (myMemberId != null && reading.recordedByMemberId == myMemberId))

internal fun UtilityKind.label() = when (this) {
    UtilityKind.ELECTRIC -> com.group6.roommate.R.string.utility_electricity
    UtilityKind.WATER -> com.group6.roommate.R.string.utility_water
}

internal fun UtilityKind.unit() = when (this) {
    UtilityKind.ELECTRIC -> com.group6.roommate.R.string.utility_kwh
    UtilityKind.WATER -> com.group6.roommate.R.string.utility_cubic_meter
}
