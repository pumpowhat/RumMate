package com.group6.roommate.feature.report

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.ExpenseCategory
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.format.DateTimeFormatter

class ReportExportProvider : FileProvider(R.xml.report_export_paths)

/** Writes a UTF-8 BOM CSV to app cache and opens Android's share sheet (`ACTION_SEND`). */
internal fun shareReportCsv(
    context: Context,
    roomName: String,
    summary: ReportSummary,
    categoryLabel: (ExpenseCategory) -> String,
): Boolean = runCatching {
    val dir = File(context.cacheDir, "report-exports").apply { mkdirs() }
    dir.listFiles()?.forEach { old -> if (old.isFile) old.delete() }

    val baseName = exportBaseFileName(summary.period, summary.from, summary.to)
    val file = File(dir, "$baseName.csv")
    val csv = buildReportCsv(roomName, summary, categoryLabel)
    file.writeText(csv, Charsets.UTF_8)

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.report-export", file)
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "$baseName.csv")
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(shareIntent, context.getString(R.string.report_share_csv_title))
    context.startActivity(chooser)
    true
}.getOrDefault(false)

/** Opens the Android system Print / Save as PDF preview rendered with `PrintedPdfDocument` (`PdfDocument`). */
internal fun printReportPdf(
    context: Context,
    roomName: String,
    summary: ReportSummary,
    categoryLabel: (ExpenseCategory) -> String,
): Boolean = runCatching {
    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return false
    val baseName = exportBaseFileName(summary.period, summary.from, summary.to)
    val adapter = ReportPdfDocumentAdapter(
        context = context,
        fileName = "$baseName.pdf",
        roomName = roomName,
        summary = summary,
        categoryLabel = categoryLabel,
    )
    val attributes = PrintAttributes.Builder()
        .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
        .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
        .build()
    printManager.print(baseName, adapter, attributes)
    true
}.getOrDefault(false)

private const val PAGE_MARGIN = 36f
private const val FOOTER_HEIGHT = 24f
private const val TITLE_HEIGHT = 114f

private class ReportPdfDocumentAdapter(
    private val context: Context,
    private val fileName: String,
    private val roomName: String,
    private val summary: ReportSummary,
    private val categoryLabel: (ExpenseCategory) -> String,
) : PrintDocumentAdapter() {
    private var attributes: PrintAttributes? = null
    private var pages: List<List<PdfSlot>> = emptyList()

    private val categories = PdfSection(headerHeight = 40f, rowHeight = 22f, rows = summary.byCategory.size)
    private val members = PdfSection(headerHeight = 56f, rowHeight = 24f, rows = summary.byMember.size)
    private val trend = PdfSection(headerHeight = 40f, rowHeight = 20f, rows = summary.trend.size)

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?,
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }
        val paper = newAttributes.mediaSize ?: PrintAttributes.MediaSize.ISO_A4
        val pageHeight = paper.heightMils * 72f / 1000f
        attributes = newAttributes
        pages = paginateReport(
            titleHeight = TITLE_HEIGHT,
            sections = listOf(categories, members, trend),
            bodyHeight = pageHeight - PAGE_MARGIN * 2 - FOOTER_HEIGHT,
        )
        val info = PrintDocumentInfo.Builder(fileName)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(pages.size)
            .build()
        callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
        pages: Array<out PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback,
    ) {
        val layout = attributes
        if (layout == null) {
            callback.onWriteFailed("PDF layout unavailable")
            return
        }
        // A new document each time: one layout can be written more than once.
        val doc = PrintedPdfDocument(context, layout)
        try {
            this.pages.forEachIndexed { index, slots ->
                if (cancellationSignal?.isCanceled == true) {
                    callback.onWriteCancelled()
                    return
                }
                val page = doc.startPage(index)
                val info = page.info
                // The canvas starts inside the printer's own margins; the report is laid out on the whole page.
                page.canvas.translate(-info.contentRect.left.toFloat(), -info.contentRect.top.toFloat())
                ReportPagePainter(page.canvas, info.pageWidth.toFloat(), info.pageHeight.toFloat()).draw(index, slots)
                doc.finishPage(page)
            }
            FileOutputStream(destination.fileDescriptor).use { out -> doc.writeTo(out) }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (error: IOException) {
            callback.onWriteFailed(error.message ?: "Write error")
        } finally {
            doc.close()
        }
    }

    private inner class ReportPagePainter(
        private val canvas: Canvas,
        pageWidth: Float,
        private val pageHeight: Float,
    ) {
        private val left = PAGE_MARGIN
        private val right = pageWidth - PAGE_MARGIN
        private val contentWidth = right - left

        private val brandBlue = Color.rgb(0, 113, 227)
        private val textPrimary = Color.rgb(29, 29, 31)
        private val textSecondary = Color.rgb(110, 110, 115)
        private val trackGray = Color.rgb(235, 235, 240)

        private val titlePaint = textPaint(textPrimary, 20f, bold = true)
        private val kpiPaint = textPaint(textPrimary, 14f, bold = true)
        private val sectionPaint = textPaint(textPrimary, 13f, bold = true)
        private val bodyPaint = textPaint(textPrimary, 11f)
        private val subtitlePaint = textPaint(textSecondary, 11f)
        private val rightBoldPaint = textPaint(textPrimary, 11f, bold = true).apply { textAlign = Paint.Align.RIGHT }
        private val rightSecondaryPaint = textPaint(textSecondary, 11f).apply { textAlign = Paint.Align.RIGHT }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(210, 210, 215)
            strokeWidth = 0.8f
        }

        private val maxCategory = summary.byCategory.maxOfOrNull { it.amount }?.coerceAtLeast(1L) ?: 1L
        private val maxMember = summary.byMember.maxOfOrNull { maxOf(it.paid, it.share) }?.coerceAtLeast(1L) ?: 1L
        private val maxTrend = summary.trend.maxOfOrNull { it.total }?.coerceAtLeast(1L) ?: 1L
        private val paidColX = right - 105f

        fun draw(pageIndex: Int, slots: List<PdfSlot>) {
            if (pageIndex == 0) drawTitle(PAGE_MARGIN)
            for (slot in slots) {
                val top = PAGE_MARGIN + slot.top
                when (slot.section) {
                    0 -> if (slot.row == null) drawHeader(R.string.report_by_category, top) else drawCategory(slot.row, top)
                    1 -> if (slot.row == null) drawMemberHeader(top) else drawMember(slot.row, top)
                    else -> if (slot.row == null) drawHeader(R.string.report_doc_trend_header, top) else drawTrend(slot.row, top)
                }
            }
            drawFooter(pageIndex)
        }

        private fun drawTitle(top: Float) {
            canvas.drawText(context.getString(R.string.report_doc_title), left, top + 18f, titlePaint)
            val period = formatPeriodTitle(summary.period, summary.from, summary.to)
            val subtitle = "$roomName  ·  $period  (${summary.from} → ${summary.to})"
            canvas.drawText(truncateText(subtitle, subtitlePaint, contentWidth), left, top + 36f, subtitlePaint)

            val cardTop = top + 52f
            fillPaint.color = Color.rgb(245, 245, 247)
            canvas.drawRoundRect(RectF(left, cardTop, right, cardTop + 62f), 10f, 10f, fillPaint)
            val change = summary.changePercent?.let { if (it > 0) "+$it%" else "$it%" } ?: "—"
            listOf(
                R.string.report_total_label to formatVnd(summary.total),
                R.string.report_doc_previous_total to formatVnd(summary.previousTotal),
                R.string.report_doc_change to change,
            ).forEachIndexed { index, (label, value) ->
                val x = left + contentWidth / 3f * index + 14f
                canvas.drawText(context.getString(label), x, cardTop + 20f, subtitlePaint)
                canvas.drawText(value, x, cardTop + 42f, kpiPaint)
            }
        }

        private fun drawHeader(@StringRes title: Int, top: Float) {
            canvas.drawText(context.getString(title), left, top + 26f, sectionPaint)
            canvas.drawLine(left, top + 34f, right, top + 34f, linePaint)
        }

        private fun drawCategory(row: Int, top: Float) {
            val item = summary.byCategory[row]
            val y = top + 12f
            val color = categoryPdfColor(item.category)
            fillPaint.color = color
            canvas.drawCircle(left + 5f, y - 4f, 4.5f, fillPaint)
            canvas.drawText(truncateText(categoryLabel(item.category), bodyPaint, 100f), left + 16f, y, bodyPaint)
            drawBar(left + 120f, y - 8f, contentWidth - 230f, 7f, item.amount, maxCategory, color)
            canvas.drawText(formatVnd(item.amount), right, y, rightBoldPaint)
        }

        private fun drawMemberHeader(top: Float) {
            drawHeader(R.string.report_by_member, top)
            val y = top + 50f
            canvas.drawText(context.getString(R.string.report_doc_member_col), left, y, subtitlePaint)
            canvas.drawText(context.getString(R.string.report_member_paid), paidColX, y, rightSecondaryPaint)
            canvas.drawText(context.getString(R.string.report_member_share), right, y, rightSecondaryPaint)
        }

        private fun drawMember(row: Int, top: Float) {
            val item = summary.byMember[row]
            val y = top + 14f
            val name = if (item.member.active) {
                item.member.displayName
            } else {
                "${item.member.displayName} ${context.getString(R.string.report_member_left)}"
            }
            canvas.drawText(truncateText(name, bodyPaint, 128f), left, y, bodyPaint)
            val barLeft = left + 135f
            val barWidth = paidColX - 85f - barLeft
            // Narrow paper has no room for the bars next to the amounts.
            if (barWidth >= 40f) {
                drawBar(barLeft, y - 10f, barWidth, 5f, item.paid, maxMember, brandBlue)
                drawBar(barLeft, y - 3f, barWidth, 5f, item.share, maxMember, textSecondary)
            }
            canvas.drawText(formatVnd(item.paid), paidColX, y, rightBoldPaint)
            canvas.drawText(formatVnd(item.share), right, y, rightSecondaryPaint)
        }

        private fun drawTrend(row: Int, top: Float) {
            val point = summary.trend[row]
            val y = top + 12f
            val axis = formatTrendAxisLabel(summary.period, point, row)
            canvas.drawText("$axis  (${point.from} → ${point.to})", left, y, bodyPaint)
            val barLeft = left + 205f
            val color = if (row == summary.trend.lastIndex) brandBlue else Color.rgb(153, 198, 245)
            drawBar(barLeft, y - 8f, right - 100f - barLeft, 7f, point.total, maxTrend, color)
            canvas.drawText(formatVnd(point.total), right, y, rightBoldPaint)
        }

        private fun drawFooter(pageIndex: Int) {
            val today = currentReportDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
            val y = pageHeight - PAGE_MARGIN - 4f
            canvas.drawLine(left, y - 14f, right, y - 14f, linePaint)
            var width = contentWidth
            if (pages.size > 1) {
                canvas.drawText(context.getString(R.string.report_doc_page, pageIndex + 1, pages.size), right, y, rightSecondaryPaint)
                width -= 70f
            }
            canvas.drawText(truncateText(context.getString(R.string.report_doc_footer, today), subtitlePaint, width), left, y, subtitlePaint)
        }

        private fun drawBar(x: Float, top: Float, width: Float, height: Float, value: Long, max: Long, color: Int) {
            if (width <= 0f) return
            val radius = height / 2
            fillPaint.color = trackGray
            canvas.drawRoundRect(RectF(x, top, x + width, top + height), radius, radius, fillPaint)
            if (value <= 0L) return
            val filled = (value.toFloat() / max * width).coerceAtLeast(4f)
            fillPaint.color = color
            canvas.drawRoundRect(RectF(x, top, x + filled, top + height), radius, radius, fillPaint)
        }

        private fun textPaint(color: Int, size: Float, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }

    private fun truncateText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }

    private fun categoryPdfColor(category: ExpenseCategory): Int = when (category) {
        ExpenseCategory.Rent -> Color.rgb(0, 113, 227)
        ExpenseCategory.Utilities -> Color.rgb(94, 92, 230)
        ExpenseCategory.Food -> Color.rgb(201, 52, 0)
        ExpenseCategory.Household -> Color.rgb(36, 138, 61)
        ExpenseCategory.Repair -> Color.rgb(214, 51, 108)
        ExpenseCategory.Other -> Color.rgb(110, 110, 115)
    }
}
