package com.group6.roommate.feature.report

import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.mikephil.charting.charts.BarChart
import com.github.mikephil.charting.charts.PieChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.data.PieData
import com.github.mikephil.charting.data.PieDataSet
import com.github.mikephil.charting.data.PieEntry
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.github.mikephil.charting.formatter.ValueFormatter
import com.group6.roommate.R
import com.group6.roommate.feature.expense.ExpenseCategory
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate

/** Distinct light/dark slice colors for all 6 DB expense categories. */
internal fun reportCategoryColor(category: ExpenseCategory, isDark: Boolean): Color = when (category) {
    ExpenseCategory.Rent -> if (isDark) Color(0xFF3395FF) else Color(0xFF0071E3)
    ExpenseCategory.Utilities -> if (isDark) Color(0xFF9C9AFF) else Color(0xFF5E5CE6)
    ExpenseCategory.Food -> if (isDark) Color(0xFFFF9F0A) else Color(0xFFC93400)
    ExpenseCategory.Household -> if (isDark) Color(0xFF30D158) else Color(0xFF248A3D)
    ExpenseCategory.Repair -> if (isDark) Color(0xFFFF375F) else Color(0xFFD6336C)
    ExpenseCategory.Other -> if (isDark) Color(0xFF8E8E93) else Color(0xFF6E6E73)
}

/** Donut chart (MPAndroidChart `PieChart`) with centered total, theme-aware for light & dark mode. */
@Composable
internal fun CategoryDonutChart(
    categories: List<ReportCategoryItem>,
    total: Long,
    modifier: Modifier = Modifier,
) {
    val isDark = RoomMateTheme.colors.isDark
    val surfaceColor = MaterialTheme.colorScheme.surface.toArgb()
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val secondaryColor = RoomMateTheme.colors.textSecondary.toArgb()
    val totalCaption = stringResource(R.string.report_total_label)
    val totalShort = formatShortVnd(total)
    val sliceColors = categories.map { reportCategoryColor(it.category, isDark).toArgb() }
    val density = LocalDensity.current
    val captionPx = with(density) { 12.sp.roundToPx() }
    val totalPx = with(density) { (if (totalShort.length <= 6) 18.sp else 16.sp).roundToPx() }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            PieChart(context).apply {
                description.isEnabled = false
                legend.isEnabled = false
                setDrawEntryLabels(false)
                isDrawHoleEnabled = true
                holeRadius = 66f
                transparentCircleRadius = 0f
                setDrawCenterText(true)
                setCenterTextRadiusPercent(95f)
                isRotationEnabled = false
                isHighlightPerTapEnabled = false
                setTouchEnabled(false)
                setExtraOffsets(2f, 2f, 2f, 2f)
                minOffset = 0f
                setBackgroundColor(AndroidColor.TRANSPARENT)
            }
        },
        update = { chart ->
            chart.setHoleColor(surfaceColor)
            val text = "$totalCaption\n$totalShort"
            val span = SpannableString(text).apply {
                val split = totalCaption.length
                setSpan(ForegroundColorSpan(secondaryColor), 0, split, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(AbsoluteSizeSpan(captionPx, false), 0, split, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(onSurfaceColor), split + 1, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(AbsoluteSizeSpan(totalPx, false), split + 1, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(Typeface.BOLD), split + 1, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            chart.centerText = span

            val entries = categories.map { PieEntry(it.amount.toFloat()) }
            val dataSet = PieDataSet(entries, "").apply {
                colors = sliceColors
                sliceSpace = if (entries.size > 1) 2.5f else 0f
                setDrawValues(false)
            }
            chart.data = PieData(dataSet)
            chart.invalidate()
        },
    )
}

/** Period trend bar chart (MPAndroidChart `BarChart`), theme-aware for light & dark mode. */
@Composable
internal fun TrendBarChart(
    summary: ReportSummary,
    anchorDate: LocalDate,
    inMillions: Boolean,
    modifier: Modifier = Modifier,
) {
    val isDark = RoomMateTheme.colors.isDark
    val primary = MaterialTheme.colorScheme.primary
    val secondaryText = RoomMateTheme.colors.textSecondary.toArgb()
    val highlightColor = primary.toArgb()
    val mutedColor = primary.copy(alpha = if (isDark) 0.34f else 0.22f).toArgb()

    val labels = summary.trend.mapIndexed { index, point ->
        formatTrendAxisLabel(summary.period, point, index)
    }
    val highlightIdx = highlightedTrendIndex(summary, anchorDate)
    val barColors = summary.trend.indices.map { idx ->
        if (idx == highlightIdx) highlightColor else mutedColor
    }
    val divisor = if (inMillions) 1_000_000f else 1_000f

    AndroidView(
        modifier = modifier,
        factory = { context ->
            BarChart(context).apply {
                description.isEnabled = false
                legend.isEnabled = false
                setDrawGridBackground(false)
                setDrawBarShadow(false)
                setDrawValueAboveBar(true)
                setScaleEnabled(false)
                setPinchZoom(false)
                isDoubleTapToZoomEnabled = false
                isHighlightPerTapEnabled = false
                isHighlightPerDragEnabled = false
                setTouchEnabled(false)
                setFitBars(true)
                setExtraOffsets(4f, 12f, 4f, 6f)
                setBackgroundColor(AndroidColor.TRANSPARENT)

                axisRight.isEnabled = false
                axisLeft.apply {
                    isEnabled = false
                    axisMinimum = 0f
                    spaceTop = 24f
                }
                xAxis.apply {
                    position = XAxis.XAxisPosition.BOTTOM
                    setDrawGridLines(false)
                    setDrawAxisLine(false)
                    granularity = 1f
                    textSize = 11f
                }
            }
        },
        update = { chart ->
            chart.xAxis.apply {
                textColor = secondaryText
                valueFormatter = IndexAxisValueFormatter(labels)
                labelCount = labels.size
            }
            val entries = summary.trend.mapIndexed { index, point ->
                BarEntry(index.toFloat(), point.total / divisor)
            }
            val dataSet = BarDataSet(entries, "").apply {
                colors = barColors
                valueTextColor = secondaryText
                valueTextSize = 11f
                setDrawValues(true)
                valueFormatter = object : ValueFormatter() {
                    override fun getBarLabel(barEntry: BarEntry?): String {
                        val idx = barEntry?.x?.toInt() ?: return ""
                        val amount = summary.trend.getOrNull(idx)?.total ?: return ""
                        return formatBarValue(amount, inMillions)
                    }
                }
            }
            chart.data = BarData(dataSet).apply {
                barWidth = if (summary.trend.size <= 4) 0.46f else 0.56f
            }
            chart.invalidate()
        },
    )
}
