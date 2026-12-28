package com.group6.roommate.feature.report

import com.group6.roommate.feature.expense.ExpenseCategory
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportLogicTest {
    private val today = LocalDate.of(2026, 12, 29)

    @Test
    fun detectsCurrentPeriodAcrossWeekMonthAndYear() {
        // 2026-12-28 (Mon) .. 2027-01-03 (Sun) is the week containing 2026-12-29
        assertTrue(isCurrentPeriod(ReportPeriod.WEEK, LocalDate.of(2026, 12, 28), today))
        assertTrue(isCurrentPeriod(ReportPeriod.WEEK, LocalDate.of(2026, 12, 29), today))
        assertFalse(isCurrentPeriod(ReportPeriod.WEEK, LocalDate.of(2026, 12, 27), today))

        assertTrue(isCurrentPeriod(ReportPeriod.MONTH, LocalDate.of(2026, 12, 1), today))
        assertFalse(isCurrentPeriod(ReportPeriod.MONTH, LocalDate.of(2026, 11, 30), today))

        assertTrue(isCurrentPeriod(ReportPeriod.YEAR, LocalDate.of(2026, 1, 1), today))
        assertFalse(isCurrentPeriod(ReportPeriod.YEAR, LocalDate.of(2025, 12, 31), today))
    }

    @Test
    fun stepsPeriodBackwardsAndClampsForwardAtToday() {
        val prevMonth = stepPeriod(ReportPeriod.MONTH, today, -1, today)
        assertEquals(LocalDate.of(2026, 11, 29), prevMonth)

        val backToCurrent = stepPeriod(ReportPeriod.MONTH, prevMonth, +1, today)
        assertEquals(today, backToCurrent)

        // Cannot step into the future
        assertEquals(today, stepPeriod(ReportPeriod.MONTH, today, +1, today))
        assertEquals(today, stepPeriod(ReportPeriod.WEEK, today, +1, today))
        assertEquals(today, stepPeriod(ReportPeriod.YEAR, today, +1, today))

        // Stepping back by week & year
        assertEquals(LocalDate.of(2026, 12, 22), stepPeriod(ReportPeriod.WEEK, today, -1, today))
        assertEquals(LocalDate.of(2025, 12, 29), stepPeriod(ReportPeriod.YEAR, today, -1, today))
    }

    @Test
    fun formatsShortVietnameseMoneyValues() {
        assertEquals("0đ", formatShortVnd(0))
        assertEquals("500đ", formatShortVnd(500))
        assertEquals("113k", formatShortVnd(113_000))
        assertEquals("1,26tr", formatShortVnd(1_260_000))
        assertEquals("5tr", formatShortVnd(5_000_000))
        assertEquals("7,71tr", formatShortVnd(7_710_000))
        assertEquals("55,2tr", formatShortVnd(55_200_000))
    }

    @Test
    fun formatsPeriodTitlesRangeLabelsTrendAxesAndExportFileNames() {
        assertEquals(
            "09–15/11/2026",
            formatPeriodTitle(ReportPeriod.WEEK, "2026-11-09", "2026-11-15"),
        )
        assertEquals(
            "28/12/2026 – 03/01/2027",
            formatPeriodTitle(ReportPeriod.WEEK, "2026-12-28", "2027-01-03"),
        )
        assertEquals(
            "Tháng 12, 2026",
            formatPeriodTitle(ReportPeriod.MONTH, "2026-12-01", "2026-12-31"),
        )
        assertEquals(
            "Năm 2026",
            formatPeriodTitle(ReportPeriod.YEAR, "2026-01-01", "2026-12-31"),
        )

        assertEquals(
            "T11",
            formatTrendAxisLabel(
                ReportPeriod.MONTH,
                ReportTrendPoint("2026-11-01", "2026-11-30", 7_710_000),
                5,
            ),
        )
        assertEquals(
            "Q4",
            formatTrendAxisLabel(
                ReportPeriod.YEAR,
                ReportTrendPoint("2026-10-01", "2026-12-31", 20_000_000),
                3,
            ),
        )
        assertEquals(
            "T46",
            formatTrendAxisLabel(
                ReportPeriod.WEEK,
                ReportTrendPoint("2026-11-09", "2026-11-15", 910_000),
                5,
            ),
        )

        assertEquals(
            "bao-cao-T12-2026",
            exportBaseFileName(ReportPeriod.MONTH, "2026-12-01", "2026-12-31"),
        )
        assertEquals(
            "bao-cao-2026",
            exportBaseFileName(ReportPeriod.YEAR, "2026-01-01", "2026-12-31"),
        )
        assertEquals(
            "bao-cao-tuan-2026-12-28",
            exportBaseFileName(ReportPeriod.WEEK, "2026-12-28", "2027-01-03"),
        )
    }

    @Test
    fun buildsUtf8BomCsvWithVietnameseTextAndSafeEscaping() {
        val summary = ReportSummary(
            period = ReportPeriod.MONTH,
            from = "2026-12-01",
            to = "2026-12-31",
            total = 1_500_000,
            previousTotal = 1_000_000,
            changePercent = 50,
            byCategory = listOf(
                ReportCategoryItem(ExpenseCategory.Rent, 900_000),
                ReportCategoryItem(ExpenseCategory.Food, 600_000),
            ),
            byMember = listOf(
                ReportMemberSummary(
                    member = ReportMember("m1", "Nguyễn Văn An", null, active = true),
                    paid = 900_000,
                    share = 750_000,
                ),
                ReportMemberSummary(
                    member = ReportMember("m2", "=Cường, \"Cũ\"", null, active = false),
                    paid = 600_000,
                    share = 750_000,
                ),
            ),
            trend = listOf(
                ReportTrendPoint("2026-11-01", "2026-11-30", 1_000_000),
                ReportTrendPoint("2026-12-01", "2026-12-31", 1_500_000),
            ),
        )

        val csv = buildReportCsv(
            roomName = "Phòng 302, Tầng 3",
            summary = summary,
            categoryLabel = { cat ->
                when (cat) {
                    ExpenseCategory.Rent -> "Tiền phòng"
                    ExpenseCategory.Food -> "Ăn uống"
                    else -> cat.name
                }
            },
        )

        assertTrue("CSV must start with UTF-8 BOM for Excel/Sheets", csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("\"Phòng 302, Tầng 3\""))
        assertTrue(csv.contains("Thay đổi (%),50%"))
        assertTrue(csv.contains("Tiền phòng,900000"))
        assertTrue(csv.contains("Ăn uống,600000"))
        assertTrue(csv.contains("Nguyễn Văn An,Đang ở,900000,750000"))
        // Leading '=' neutralized + quotes escaped per RFC 4180
        assertTrue(csv.contains("\"'=Cường, \"\"Cũ\"\"\",Đã rời phòng,600000,750000"))
        assertTrue(csv.contains("T12,2026-12-01,2026-12-31,1500000"))
    }
}
