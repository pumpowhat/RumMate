package com.group6.roommate.feature.report

import com.group6.roommate.feature.expense.ExpenseCategory
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.roundToLong

internal val ReportZone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")

internal fun currentReportDate(): LocalDate = LocalDate.now(ReportZone)

private fun isoWeekStart(date: LocalDate): LocalDate =
    date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** Whether [anchorDate] falls in (or after) the period containing [today]. */
internal fun isCurrentPeriod(
    period: ReportPeriod,
    anchorDate: LocalDate,
    today: LocalDate = currentReportDate(),
): Boolean = when (period) {
    ReportPeriod.WEEK -> !isoWeekStart(anchorDate).isBefore(isoWeekStart(today))
    ReportPeriod.MONTH -> !YearMonth.from(anchorDate).isBefore(YearMonth.from(today))
    ReportPeriod.YEAR -> anchorDate.year >= today.year
}

/** Shifts [anchorDate] by [delta] periods and clamps to at most [today]. */
internal fun stepPeriod(
    period: ReportPeriod,
    anchorDate: LocalDate,
    delta: Int,
    today: LocalDate = currentReportDate(),
): LocalDate {
    val shifted = when (period) {
        ReportPeriod.WEEK -> anchorDate.plusWeeks(delta.toLong())
        ReportPeriod.MONTH -> anchorDate.plusMonths(delta.toLong())
        ReportPeriod.YEAR -> anchorDate.plusYears(delta.toLong())
    }
    return if (shifted.isAfter(today)) today else shifted
}

/** Compact Vietnamese currency formatting matching RumMate UI Design (e.g. `5tr`, `7,71tr`, `310k`). */
internal fun formatShortVnd(amount: Long): String {
    if (amount >= 1_000_000L) {
        val raw = String.format(Locale.US, "%.2f", amount / 1_000_000.0)
            .trimEnd('0')
            .trimEnd('.')
            .replace('.', ',')
        return "${raw}tr"
    }
    if (amount >= 1_000L) {
        val thousands = (amount / 1_000.0).roundToLong()
        return "${thousands}k"
    }
    return "${amount}đ"
}

/** Formats a trend bar value in millions or thousands (Vietnamese comma decimal). */
internal fun formatBarValue(amount: Long, inMillions: Boolean): String {
    if (amount <= 0L) return "0"
    val scaled = if (inMillions) amount / 1_000_000.0 else amount / 1_000.0
    val pattern = if (inMillions) "%.2f" else "%.0f"
    return String.format(Locale.US, pattern, scaled)
        .let { if (inMillions) it.trimEnd('0').trimEnd('.') else it }
        .replace('.', ',')
}

/** Full period heading shown in the navigation bar and exported documents. */
internal fun formatPeriodTitle(period: ReportPeriod, from: String, to: String): String {
    val start = runCatching { LocalDate.parse(from) }.getOrNull() ?: return "$from – $to"
    val end = runCatching { LocalDate.parse(to) }.getOrNull() ?: return "$from – $to"
    return when (period) {
        ReportPeriod.WEEK -> when {
            start.year == end.year && start.monthValue == end.monthValue ->
                String.format(Locale.US, "%02d–%02d/%02d/%04d", start.dayOfMonth, end.dayOfMonth, start.monthValue, start.year)
            start.year == end.year ->
                String.format(
                    Locale.US,
                    "%02d/%02d – %02d/%02d/%04d",
                    start.dayOfMonth,
                    start.monthValue,
                    end.dayOfMonth,
                    end.monthValue,
                    start.year,
                )
            else ->
                String.format(
                    Locale.US,
                    "%02d/%02d/%04d – %02d/%02d/%04d",
                    start.dayOfMonth,
                    start.monthValue,
                    start.year,
                    end.dayOfMonth,
                    end.monthValue,
                    end.year,
                )
        }
        ReportPeriod.MONTH -> "Tháng ${start.monthValue}, ${start.year}"
        ReportPeriod.YEAR -> "Năm ${start.year}"
    }
}

/** Short period caption shown on the top-right of section cards. */
internal fun formatRangeShort(period: ReportPeriod, from: String, to: String): String {
    val start = runCatching { LocalDate.parse(from) }.getOrNull() ?: return from
    val end = runCatching { LocalDate.parse(to) }.getOrNull() ?: return to
    return when (period) {
        ReportPeriod.WEEK -> if (start.monthValue == end.monthValue) {
            String.format(Locale.US, "%02d–%02d/%02d", start.dayOfMonth, end.dayOfMonth, start.monthValue)
        } else {
            String.format(
                Locale.US,
                "%02d/%02d–%02d/%02d",
                start.dayOfMonth,
                start.monthValue,
                end.dayOfMonth,
                end.monthValue,
            )
        }
        ReportPeriod.MONTH -> "Tháng ${start.monthValue}/${start.year}"
        ReportPeriod.YEAR -> "Năm ${start.year}"
    }
}

/** Axis label for each bar in the trend chart (`T46`, `T11`, `Q4`). */
internal fun formatTrendAxisLabel(
    period: ReportPeriod,
    point: ReportTrendPoint,
    index: Int,
): String {
    val start = runCatching { LocalDate.parse(point.from) }.getOrNull()
    return when (period) {
        ReportPeriod.WEEK -> {
            val week = start?.get(WeekFields.ISO.weekOfWeekBasedYear()) ?: (index + 1)
            "T$week"
        }
        ReportPeriod.MONTH -> {
            val month = start?.monthValue ?: (index + 1)
            "T$month"
        }
        ReportPeriod.YEAR -> "Q${index + 1}"
    }
}

/** Which bar index in [summary.trend] should receive the accent highlight color. */
internal fun highlightedTrendIndex(summary: ReportSummary, anchorDate: LocalDate): Int {
    if (summary.trend.isEmpty()) return -1
    return when (summary.period) {
        ReportPeriod.WEEK, ReportPeriod.MONTH -> summary.trend.lastIndex
        ReportPeriod.YEAR -> ((anchorDate.monthValue - 1) / 3).coerceIn(0, summary.trend.lastIndex)
    }
}

/** Base filename (without extension) for exported PDF and CSV files. */
internal fun exportBaseFileName(period: ReportPeriod, from: String, to: String): String {
    val start = runCatching { LocalDate.parse(from) }.getOrNull() ?: return "bao-cao-$from"
    return when (period) {
        ReportPeriod.MONTH -> "bao-cao-T${start.monthValue}-${start.year}"
        ReportPeriod.YEAR -> "bao-cao-${start.year}"
        ReportPeriod.WEEK -> "bao-cao-tuan-${start}"
    }
}

/**
 * Builds a UTF-8 CSV (prefixed with BOM `\uFEFF` so Excel and Google Sheets render Vietnamese
 * diacritics cleanly) from the aggregated [ReportSummary].
 */
internal fun buildReportCsv(
    roomName: String,
    summary: ReportSummary,
    categoryLabel: (ExpenseCategory) -> String,
): String = buildString {
    append('\uFEFF')
    appendLine(csvRow("Báo cáo tài chính", roomName))
    appendLine(csvRow("Kỳ báo cáo", formatPeriodTitle(summary.period, summary.from, summary.to)))
    appendLine(csvRow("Từ ngày", summary.from))
    appendLine(csvRow("Đến ngày", summary.to))
    appendLine(csvRow("Tổng chi (VND)", summary.total))
    appendLine(csvRow("Kỳ trước (VND)", summary.previousTotal))
    appendLine(csvRow("Thay đổi (%)", summary.changePercent?.let { CsvPlain("$it%") } ?: ""))
    appendLine()

    appendLine(csvRow("Theo danh mục"))
    appendLine(csvRow("Danh mục", "Số tiền (VND)"))
    for (item in summary.byCategory) {
        appendLine(csvRow(categoryLabel(item.category), item.amount))
    }
    appendLine()

    appendLine(csvRow("Theo thành viên"))
    appendLine(csvRow("Thành viên", "Trạng thái", "Đã trả hộ (VND)", "Phần phải chịu (VND)"))
    for (row in summary.byMember) {
        val status = if (row.member.active) "Đang ở" else "Đã rời phòng"
        appendLine(csvRow(row.member.displayName, status, row.paid, row.share))
    }
    appendLine()

    appendLine(csvRow("Xu hướng các kỳ"))
    appendLine(csvRow("Kỳ", "Từ ngày", "Đến ngày", "Tổng chi (VND)"))
    summary.trend.forEachIndexed { index, point ->
        appendLine(
            csvRow(
                formatTrendAxisLabel(summary.period, point, index),
                point.from,
                point.to,
                point.total,
            ),
        )
    }
}

private class CsvPlain(val value: String)

private fun csvRow(vararg values: Any): String = values.joinToString(",") { value ->
    when (value) {
        is Number -> value.toString()
        is CsvPlain -> csvQuoteIfNeeded(value.value)
        else -> csvTextCell(value.toString())
    }
}

private fun csvTextCell(raw: String): String {
    val safe = if (raw.isNotEmpty() && raw[0] in charArrayOf('=', '+', '-', '@', '\t', '\r')) {
        "'$raw"
    } else {
        raw
    }
    return csvQuoteIfNeeded(safe)
}

private fun csvQuoteIfNeeded(value: String): String {
    val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
    return if (needsQuotes) "\"${value.replace("\"", "\"\"")}\"" else value
}
