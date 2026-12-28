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

private class ReportPdfDocumentAdapter(
    private val context: Context,
    private val fileName: String,
    private val roomName: String,
    private val summary: ReportSummary,
    private val categoryLabel: (ExpenseCategory) -> String,
) : PrintDocumentAdapter() {
    private var pdfDocument: PrintedPdfDocument? = null

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?,
    ) {
        pdfDocument?.close()
        pdfDocument = PrintedPdfDocument(context, newAttributes)
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }
        val info = PrintDocumentInfo.Builder(fileName)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(1)
            .build()
        callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
        pages: Array<out PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback,
    ) {
        val doc = pdfDocument
        if (doc == null) {
            callback.onWriteFailed("PDF document unavailable")
            return
        }
        val page = doc.startPage(0)
        if (cancellationSignal?.isCanceled == true) {
            doc.finishPage(page)
            callback.onWriteCancelled()
            return
        }
        drawReportPage(page.canvas, page.info.pageWidth.toFloat(), page.info.pageHeight.toFloat())
        doc.finishPage(page)

        try {
            FileOutputStream(destination.fileDescriptor).use { out -> doc.writeTo(out) }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (error: IOException) {
            callback.onWriteFailed(error.message ?: "Write error")
        }
    }

    override fun onFinish() {
        pdfDocument?.close()
        pdfDocument = null
    }

    private fun drawReportPage(canvas: Canvas, pageWidth: Float, pageHeight: Float) {
        val margin = 36f
        val contentWidth = pageWidth - margin * 2
        val rightEdge = pageWidth - margin

        val brandBlue = Color.rgb(0, 113, 227)
        val textPrimary = Color.rgb(29, 29, 31)
        val textSecondary = Color.rgb(110, 110, 115)
        val trackGray = Color.rgb(235, 235, 240)
        val cardFill = Color.rgb(245, 245, 247)
        val dividerColor = Color.rgb(210, 210, 215)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textSecondary
            textSize = 11f
        }
        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            textSize = 11f
        }
        val bodyBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val rightBoldPaint = Paint(bodyBoldPaint).apply { textAlign = Paint.Align.RIGHT }
        val rightSecondaryPaint = Paint(subtitlePaint).apply { textAlign = Paint.Align.RIGHT }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = dividerColor
            strokeWidth = 0.8f
        }

        var y = margin + 18f
        canvas.drawText(context.getString(R.string.report_doc_title), margin, y, titlePaint)
        y += 18f
        val periodTitle = formatPeriodTitle(summary.period, summary.from, summary.to)
        canvas.drawText("$roomName  ·  $periodTitle  (${summary.from} → ${summary.to})", margin, y, subtitlePaint)
        y += 16f

        // Summary KPI strip
        val summaryCard = RectF(margin, y, rightEdge, y + 62f)
        fillPaint.color = cardFill
        canvas.drawRoundRect(summaryCard, 10f, 10f, fillPaint)

        val colW = contentWidth / 3f
        val kpiValuePaint = Paint(titlePaint).apply { textSize = 14f }
        canvas.drawText(context.getString(R.string.report_total_label), margin + 14f, y + 20f, subtitlePaint)
        canvas.drawText(formatVnd(summary.total), margin + 14f, y + 42f, kpiValuePaint)

        canvas.drawText(context.getString(R.string.report_doc_previous_total), margin + colW + 14f, y + 20f, subtitlePaint)
        canvas.drawText(formatVnd(summary.previousTotal), margin + colW + 14f, y + 42f, kpiValuePaint)

        canvas.drawText(context.getString(R.string.report_doc_change), margin + colW * 2 + 14f, y + 20f, subtitlePaint)
        val deltaText = summary.changePercent?.let { pct ->
            when {
                pct > 0 -> "+$pct%"
                pct < 0 -> "$pct%"
                else -> "0%"
            }
        } ?: "—"
        canvas.drawText(deltaText, margin + colW * 2 + 14f, y + 42f, kpiValuePaint)
        y += 82f

        // Section 1: By category
        canvas.drawText(context.getString(R.string.report_by_category), margin, y, sectionPaint)
        y += 8f
        canvas.drawLine(margin, y, rightEdge, y, linePaint)
        y += 18f

        val maxCategory = summary.byCategory.maxOfOrNull { it.amount }?.coerceAtLeast(1L) ?: 1L
        val barLeft = margin + 120f
        val barMaxW = (contentWidth - 230f).coerceAtLeast(80f)
        for (item in summary.byCategory) {
            fillPaint.color = categoryPdfColor(item.category)
            canvas.drawCircle(margin + 5f, y - 4f, 4.5f, fillPaint)
            canvas.drawText(categoryLabel(item.category), margin + 16f, y, bodyPaint)

            fillPaint.color = trackGray
            canvas.drawRoundRect(RectF(barLeft, y - 8f, barLeft + barMaxW, y - 1f), 3.5f, 3.5f, fillPaint)
            val width = (item.amount.toFloat() / maxCategory * barMaxW).coerceAtLeast(4f)
            fillPaint.color = categoryPdfColor(item.category)
            canvas.drawRoundRect(RectF(barLeft, y - 8f, barLeft + width, y - 1f), 3.5f, 3.5f, fillPaint)

            canvas.drawText(formatVnd(item.amount), rightEdge, y, rightBoldPaint)
            y += 22f
        }
        y += 12f

        // Section 2: By member
        canvas.drawText(context.getString(R.string.report_by_member), margin, y, sectionPaint)
        y += 8f
        canvas.drawLine(margin, y, rightEdge, y, linePaint)
        y += 16f

        val paidColX = rightEdge - 105f
        canvas.drawText(context.getString(R.string.report_doc_member_col), margin, y, subtitlePaint)
        canvas.drawText(context.getString(R.string.report_member_paid), paidColX, y, rightSecondaryPaint)
        canvas.drawText(context.getString(R.string.report_member_share), rightEdge, y, rightSecondaryPaint)
        y += 18f

        val maxMember = summary.byMember.maxOfOrNull { maxOf(it.paid, it.share) }?.coerceAtLeast(1L) ?: 1L
        val memberBarLeft = margin + 135f
        val memberBarW = (paidColX - 85f - memberBarLeft).coerceAtLeast(60f)
        for (row in summary.byMember) {
            if (y > pageHeight - 170f) break
            val label = if (row.member.active) {
                row.member.displayName
            } else {
                "${row.member.displayName} ${context.getString(R.string.report_member_left)}"
            }
            canvas.drawText(truncateText(label, bodyPaint, 128f), margin, y, bodyPaint)

            // Dual mini bars
            fillPaint.color = trackGray
            canvas.drawRoundRect(RectF(memberBarLeft, y - 10f, memberBarLeft + memberBarW, y - 5f), 2.5f, 2.5f, fillPaint)
            canvas.drawRoundRect(RectF(memberBarLeft, y - 3f, memberBarLeft + memberBarW, y + 2f), 2.5f, 2.5f, fillPaint)
            if (row.paid > 0L) {
                fillPaint.color = brandBlue
                val w = (row.paid.toFloat() / maxMember * memberBarW).coerceAtLeast(3f)
                canvas.drawRoundRect(RectF(memberBarLeft, y - 10f, memberBarLeft + w, y - 5f), 2.5f, 2.5f, fillPaint)
            }
            if (row.share > 0L) {
                fillPaint.color = textSecondary
                val w = (row.share.toFloat() / maxMember * memberBarW).coerceAtLeast(3f)
                canvas.drawRoundRect(RectF(memberBarLeft, y - 3f, memberBarLeft + w, y + 2f), 2.5f, 2.5f, fillPaint)
            }

            canvas.drawText(formatVnd(row.paid), paidColX, y, rightBoldPaint)
            canvas.drawText(formatVnd(row.share), rightEdge, y, rightSecondaryPaint)
            y += 24f
        }
        y += 12f

        // Section 3: Trend
        if (y < pageHeight - 120f && summary.trend.isNotEmpty()) {
            canvas.drawText(context.getString(R.string.report_doc_trend_header), margin, y, sectionPaint)
            y += 8f
            canvas.drawLine(margin, y, rightEdge, y, linePaint)
            y += 18f

            val maxTrend = summary.trend.maxOfOrNull { it.total }?.coerceAtLeast(1L) ?: 1L
            summary.trend.forEachIndexed { index, point ->
                if (y > pageHeight - 54f) return@forEachIndexed
                val axis = formatTrendAxisLabel(summary.period, point, index)
                canvas.drawText("$axis  (${point.from} → ${point.to})", margin, y, bodyPaint)
                val tBarLeft = margin + 205f
                val tBarW = (rightEdge - 100f - tBarLeft).coerceAtLeast(50f)
                fillPaint.color = trackGray
                canvas.drawRoundRect(RectF(tBarLeft, y - 8f, tBarLeft + tBarW, y - 1f), 3.5f, 3.5f, fillPaint)
                if (point.total > 0L) {
                    fillPaint.color = if (index == summary.trend.lastIndex) brandBlue else Color.rgb(153, 198, 245)
                    val w = (point.total.toFloat() / maxTrend * tBarW).coerceAtLeast(4f)
                    canvas.drawRoundRect(RectF(tBarLeft, y - 8f, tBarLeft + w, y - 1f), 3.5f, 3.5f, fillPaint)
                }
                canvas.drawText(formatVnd(point.total), rightEdge, y, rightBoldPaint)
                y += 20f
            }
        }

        // Footer
        val todayStr = currentReportDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
        val footer = context.getString(R.string.report_doc_footer, todayStr)
        canvas.drawLine(margin, pageHeight - margin - 18f, rightEdge, pageHeight - margin - 18f, linePaint)
        canvas.drawText(footer, margin, pageHeight - margin - 4f, subtitlePaint)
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
