package com.group6.roommate.feature.report

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.feature.expense.ExpenseCategory
import com.group6.roommate.feature.expense.label
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.navigation.DEMO_ROOM_ID
import com.group6.roommate.ui.navigation.RoomPage
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.navigation.ThemeControls
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate
import kotlin.math.abs

/** F19 entry route wrapping [RoomPage] so the "Xuất" pill sits in the top bar per UI Design. */
@Composable
internal fun ReportsRoute(
    roomId: String,
    roomName: String,
    theme: ThemeControls,
    onBack: () -> Unit,
) {
    if (roomId == DEMO_ROOM_ID) {
        RoomPage(R.string.nav_reports, theme, onBack, {
            RoomPageColumn {
                Text(stringResource(R.string.report_demo), color = RoomMateTheme.colors.textSecondary)
            }
        })
        return
    }

    val model: ReportsViewModel = hiltViewModel()
    val state by model.state.collectAsState()
    val context = LocalContext.current
    val categoryLabel: (ExpenseCategory) -> String = remember(context) {
        { category -> context.getString(category.label) }
    }

    LaunchedEffect(roomId) { model.open(roomId) }

    RoomPage(
        title = R.string.nav_reports,
        theme = theme,
        onBack = onBack,
        extraActions = {
            ExportMenuButton(
                enabled = state.canExport,
                onExportPdf = {
                    val summary = state.summary ?: return@ExportMenuButton
                    if (!printReportPdf(context, roomName, summary, categoryLabel)) {
                        Toast.makeText(context, R.string.report_export_failed, Toast.LENGTH_SHORT).show()
                    }
                },
                onExportCsv = {
                    val summary = state.summary ?: return@ExportMenuButton
                    if (!shareReportCsv(context, roomName, summary, categoryLabel)) {
                        Toast.makeText(context, R.string.report_export_failed, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        },
        content = {
            ReportsContent(
                state = state,
                onSelectPeriod = model::selectPeriod,
                onStepPrevious = model::stepPrevious,
                onStepNext = model::stepNext,
                onRetry = model::retry,
            )
        },
    )
}

@Composable
private fun ExportMenuButton(
    enabled: Boolean,
    onExportPdf: () -> Unit,
    onExportCsv: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val isDark = RoomMateTheme.colors.isDark
    val containerColor = scheme.primary.copy(alpha = if (isDark) 0.22f else 0.12f)
        .compositeOver(scheme.background)

    Box {
        Surface(
            onClick = { if (enabled) expanded = true },
            enabled = enabled,
            shape = CircleShape,
            color = containerColor,
            contentColor = scheme.primary,
            modifier = Modifier
                .padding(end = 4.dp)
                .alpha(if (enabled) 1f else 0.38f),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_share),
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    stringResource(R.string.report_export),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.report_export_pdf)) },
                leadingIcon = {
                    Icon(painterResource(R.drawable.ic_receipt), contentDescription = null, modifier = Modifier.size(18.dp))
                },
                onClick = {
                    expanded = false
                    onExportPdf()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.report_export_csv)) },
                leadingIcon = {
                    Icon(painterResource(R.drawable.ic_share), contentDescription = null, modifier = Modifier.size(18.dp))
                },
                onClick = {
                    expanded = false
                    onExportCsv()
                },
            )
        }
    }
}

@Composable
private fun ReportsContent(
    state: ReportsUiState,
    onSelectPeriod: (ReportPeriod) -> Unit,
    onStepPrevious: () -> Unit,
    onStepNext: () -> Unit,
    onRetry: () -> Unit,
) {
    val periods = listOf(ReportPeriod.WEEK, ReportPeriod.MONTH, ReportPeriod.YEAR)
    val periodLabels = listOf(
        stringResource(R.string.report_period_week),
        stringResource(R.string.report_period_month),
        stringResource(R.string.report_period_year),
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "controls") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RmSegmented(
                    options = periodLabels,
                    selectedIndex = periods.indexOf(state.period),
                    onSelect = { idx -> onSelectPeriod(periods[idx]) },
                )
                PeriodNavigator(
                    period = state.period,
                    anchorDate = state.anchorDate,
                    summary = state.summary,
                    canStepNext = state.canStepNext,
                    onPrevious = onStepPrevious,
                    onNext = onStepNext,
                )
            }
        }

        val summary = state.summary
        val error = state.error
        when {
            state.loading && summary == null -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                }
            }
            error != null -> item(key = "error") {
                ReportErrorCard(error = stringResource(error), onRetry = onRetry)
            }
            summary == null -> Unit
            summary.total == 0L -> item(key = "empty") {
                ReportEmptyCard(loading = state.loading)
            }
            else -> {
                item(key = "category") {
                    CategoryBreakdownCard(summary)
                }
                item(key = "trend") {
                    TrendComparisonCard(summary, state.anchorDate)
                }
                item(key = "member") {
                    MemberBreakdownCard(summary)
                }
            }
        }
    }
}

@Composable
private fun PeriodNavigator(
    period: ReportPeriod,
    anchorDate: LocalDate,
    summary: ReportSummary?,
    canStepNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val label = if (summary != null && summary.period == period) {
        formatPeriodTitle(period, summary.from, summary.to)
    } else {
        when (period) {
            ReportPeriod.WEEK -> formatPeriodTitle(
                period,
                anchorDate.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).toString(),
                anchorDate.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY)).toString(),
            )
            ReportPeriod.MONTH -> "Tháng ${anchorDate.monthValue}, ${anchorDate.year}"
            ReportPeriod.YEAR -> "Năm ${anchorDate.year}"
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevious) {
                Icon(
                    painterResource(R.drawable.ic_nav_back),
                    contentDescription = stringResource(R.string.report_prev_period),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = label,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(
                onClick = onNext,
                enabled = canStepNext,
                modifier = Modifier.alpha(if (canStepNext) 1f else 0.30f),
            ) {
                Icon(
                    painterResource(R.drawable.ic_nav_back),
                    contentDescription = stringResource(R.string.report_next_period),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp).rotate(180f),
                )
            }
        }
    }
}

@Composable
private fun CategoryBreakdownCard(summary: ReportSummary) {
    val isDark = RoomMateTheme.colors.isDark
    val colors = RoomMateTheme.colors

    RmCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.report_by_category),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                formatRangeShort(summary.period, summary.from, summary.to),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CategoryDonutChart(
                categories = summary.byCategory,
                total = summary.total,
                modifier = Modifier.size(144.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (item in summary.byCategory) {
                    val dotColor = reportCategoryColor(item.category, isDark)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(dotColor),
                        )
                        Text(
                            text = stringResource(item.category.label),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = formatShortVnd(item.amount),
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrendComparisonCard(summary: ReportSummary, anchorDate: LocalDate) {
    val colors = RoomMateTheme.colors
    val maxTrend = summary.trend.maxOfOrNull { it.total } ?: 0L
    val inMillions = maxTrend >= 1_000_000L

    val title = when (summary.period) {
        ReportPeriod.WEEK -> stringResource(R.string.report_compare_weeks)
        ReportPeriod.MONTH -> stringResource(R.string.report_compare_months)
        ReportPeriod.YEAR -> stringResource(R.string.report_compare_quarters)
    }
    val unitBase = stringResource(
        if (inMillions) R.string.report_unit_millions else R.string.report_unit_thousands,
    )
    val unitText = if (summary.period == ReportPeriod.YEAR && isCurrentPeriod(ReportPeriod.YEAR, anchorDate)) {
        stringResource(R.string.report_year_in_progress, unitBase)
    } else {
        unitBase
    }

    RmCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    unitText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            val pct = summary.changePercent
            if (pct != null && summary.previousTotal > 0L) {
                DeltaChip(summary.period, summary.from, pct)
            }
        }
        Spacer(Modifier.height(10.dp))
        TrendBarChart(
            summary = summary,
            anchorDate = anchorDate,
            inMillions = inMillions,
            modifier = Modifier.fillMaxWidth().height(172.dp),
        )
    }
}

@Composable
private fun DeltaChip(period: ReportPeriod, from: String, changePercent: Int) {
    val colors = RoomMateTheme.colors
    val surface = MaterialTheme.colorScheme.surface
    val startDate = runCatching { LocalDate.parse(from) }.getOrNull()
    val prevLabel = when (period) {
        ReportPeriod.WEEK -> stringResource(R.string.report_prev_week_label)
        ReportPeriod.MONTH -> {
            val prevMonth = startDate?.minusMonths(1)?.monthValue ?: 1
            stringResource(R.string.report_prev_month_label, prevMonth)
        }
        ReportPeriod.YEAR -> {
            val prevYear = (startDate?.year ?: currentReportDate().year) - 1
            stringResource(R.string.report_prev_year_label, prevYear)
        }
    }
    val text = when {
        changePercent > 0 -> stringResource(R.string.report_delta_up, changePercent, prevLabel)
        changePercent < 0 -> stringResource(R.string.report_delta_down, abs(changePercent), prevLabel)
        else -> stringResource(R.string.report_delta_flat, prevLabel)
    }
    val fg = when {
        changePercent > 0 -> colors.warning
        changePercent < 0 -> colors.success
        else -> colors.textSecondary
    }
    val alpha = if (colors.isDark) 0.22f else 0.12f
    val bg = fg.copy(alpha = alpha).compositeOver(surface)

    Surface(shape = CircleShape, color = bg) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            color = fg,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun MemberBreakdownCard(summary: ReportSummary) {
    val colors = RoomMateTheme.colors
    val scheme = MaterialTheme.colorScheme
    val maxAmount = summary.byMember.maxOfOrNull { maxOf(it.paid, it.share) }?.coerceAtLeast(1L) ?: 1L
    val shareBarColor = colors.textSecondary.copy(alpha = if (colors.isDark) 0.65f else 0.55f)
    val trackColor = colors.controlFill

    RmCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.report_by_member),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                formatRangeShort(summary.period, summary.from, summary.to),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            MemberLegendItem(scheme.primary, stringResource(R.string.report_member_paid))
            MemberLegendItem(shareBarColor, stringResource(R.string.report_member_share))
        }
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            for (row in summary.byMember) {
                MemberComparisonRow(
                    row = row,
                    maxAmount = maxAmount,
                    paidColor = scheme.primary,
                    shareColor = shareBarColor,
                    trackColor = trackColor,
                )
            }
        }
    }
}

@Composable
private fun MemberLegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Text(label, style = MaterialTheme.typography.bodySmall, color = RoomMateTheme.colors.textSecondary)
    }
}

@Composable
private fun MemberComparisonRow(
    row: ReportMemberSummary,
    maxAmount: Long,
    paidColor: Color,
    shareColor: Color,
    trackColor: Color,
) {
    val colors = RoomMateTheme.colors
    val paidFraction = (row.paid.toFloat() / maxAmount).coerceIn(0f, 1f)
    val shareFraction = (row.share.toFloat() / maxAmount).coerceIn(0f, 1f)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MemberAvatar(
            name = row.member.displayName,
            avatarUrl = row.member.avatarUrl,
            size = 34.dp,
            announceName = true,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = row.member.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!row.member.active) {
                    Text(
                        text = stringResource(R.string.report_member_left),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
            HorizontalRatioBar(paidFraction, paidColor, trackColor)
            HorizontalRatioBar(shareFraction, shareColor, trackColor)
        }
        Column(
            modifier = Modifier.widthIn(min = 66.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = formatShortVnd(row.paid),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = formatShortVnd(row.share),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun HorizontalRatioBar(fraction: Float, fillColor: Color, trackColor: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(7.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(trackColor),
    ) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceAtLeast(0.03f))
                    .height(7.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(fillColor),
            )
        }
    }
}

@Composable
private fun ReportEmptyCard(loading: Boolean) {
    val colors = RoomMateTheme.colors
    val scheme = MaterialTheme.colorScheme
    RmCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(28.dp))
            } else {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(scheme.primary.copy(alpha = if (colors.isDark) 0.18f else 0.10f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_chart),
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Text(
                text = stringResource(R.string.report_empty),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.report_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ReportErrorCard(error: String, onRetry: () -> Unit) {
    RmCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            RmButton(
                text = stringResource(R.string.report_retry),
                onClick = onRetry,
                modifier = Modifier.width(160.dp),
            )
        }
    }
}
