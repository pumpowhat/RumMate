package com.group6.roommate.feature.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportPdfLayoutTest {
    private fun sections(members: Int) = listOf(
        PdfSection(headerHeight = 40f, rowHeight = 22f, rows = 6),
        PdfSection(headerHeight = 56f, rowHeight = 24f, rows = members),
        PdfSection(headerHeight = 40f, rowHeight = 20f, rows = 6),
    )

    private fun check(pages: List<List<PdfSlot>>, sections: List<PdfSection>, body: Float) {
        // Every row is there once, in order.
        val rows = pages.flatten().filter { it.row != null }.map { it.section to it.row }
        assertEquals(sections.flatMapIndexed { s, section -> List(section.rows) { s to it } }, rows)
        pages.drop(1).forEach { page ->
            assertEquals(0f, page.first().top)
            assertEquals(null, page.first().row)
        }
        pages.filter { it.isNotEmpty() }.forEach { page ->
            assertTrue("a header stands alone", page.last().row != null)
            page.forEach { slot ->
                val section = sections[slot.section]
                val height = if (slot.row == null) section.headerHeight else section.rowHeight
                assertTrue("$slot is cut off", slot.top + height <= body)
            }
        }
    }

    @Test
    fun usualRoomFitsOnOneA4Page() {
        val sections = sections(members = 4)
        val pages = paginateReport(114f, sections, bodyHeight = 746f)
        assertEquals(1, pages.size)
        check(pages, sections, 746f)
    }

    @Test
    fun landscapeSmallPaperAndLargeRoomsKeepEveryRow() {
        // A4 landscape and A5 portrait are 595 points high, A5 landscape is 420.
        for (body in listOf(499f, 324f)) {
            val sections = sections(members = 5)
            val pages = paginateReport(114f, sections, body)
            assertTrue(pages.size > 1)
            check(pages, sections, body)
        }
        val large = sections(members = 40)
        check(paginateReport(114f, large, 746f), large, 746f)
    }

    @Test
    fun skipsEmptySections() {
        val pages = paginateReport(114f, listOf(PdfSection(40f, 22f, 0), PdfSection(40f, 20f, 1)), 746f)
        assertEquals(listOf(PdfSlot(1, null, 114f), PdfSlot(1, 0, 154f)), pages.single())
    }
}
