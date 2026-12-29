package com.group6.roommate.feature.report

/** Heights of one table of the PDF report, in points. */
internal data class PdfSection(val headerHeight: Float, val rowHeight: Float, val rows: Int)

/** Something to draw at [top], measured from the top margin. [row] is null for the section header. */
internal data class PdfSlot(val section: Int, val row: Int?, val top: Float)

/**
 * Spreads the sections over as many pages as they need, so no paper size or room size loses rows.
 * The first page starts below the report title. A section that continues on the next page repeats
 * its header there, and a header never stands alone at the bottom of a page.
 */
internal fun paginateReport(titleHeight: Float, sections: List<PdfSection>, bodyHeight: Float): List<List<PdfSlot>> {
    val pages = mutableListOf(mutableListOf<PdfSlot>())
    var y = titleHeight
    sections.forEachIndexed { index, section ->
        repeat(section.rows) { row ->
            var needsHeader = row == 0
            val height = section.rowHeight + if (needsHeader) section.headerHeight else 0f
            if (y > 0f && y + height > bodyHeight) {
                pages += mutableListOf<PdfSlot>()
                y = 0f
                needsHeader = true
            }
            if (needsHeader) {
                pages.last() += PdfSlot(index, null, y)
                y += section.headerHeight
            }
            pages.last() += PdfSlot(index, row, y)
            y += section.rowHeight
        }
    }
    return pages
}
