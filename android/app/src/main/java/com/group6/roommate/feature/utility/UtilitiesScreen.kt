package com.group6.roommate.feature.utility

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.expense.text
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
internal fun UtilitiesScreen(
    roomId: String,
    onTariff: (UtilityKind) -> Unit,
    onReading: (UtilityKind) -> Unit,
    onExpense: (String) -> Unit,
    model: UtilitiesViewModel = hiltViewModel(),
) {
    var kind by rememberSaveable { mutableStateOf(UtilityKind.ELECTRIC) }
    var expenseReadingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteReadingId by rememberSaveable { mutableStateOf<String?>(null) }
    var showAll by rememberSaveable(kind) { mutableStateOf(false) }
    val key = UtilityRoomKind(roomId, kind)
    val historyState by model.history.collectAsStateWithLifecycle()
    val rosterState by model.roster.collectAsStateWithLifecycle()
    val result = historyState?.takeIf { it.first == key }?.second
    val history = (result as? ApiResult.Success)?.value
    val roster = rosterState?.takeIf { it.first == roomId }?.second
    val myMemberId = (roster as? ApiResult.Success)?.value?.myMemberId
    LaunchedEffect(key) { model.loadHistory(key) }
    LaunchedEffect(roomId, history?.canManageTariffs) {
        if (history?.canManageTariffs == false) model.loadRoster(roomId)
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            RmSegmented(
                UtilityKind.entries.map { stringResource(it.label()) },
                kind.ordinal,
                { kind = UtilityKind.entries[it] },
            )
        }
        when {
            result == null -> item { UtilityLoading() }
            history == null -> item {
                UtilityRetry(result.utilityError()) { model.loadHistory(key, force = true) }
            }
            else -> {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RmButton(stringResource(R.string.utility_new_reading), {
                            model.invalidateHistory()
                            onReading(kind)
                        }, Modifier.weight(1f))
                        if (history.canManageTariffs) {
                            RmButton(
                                stringResource(R.string.utility_tariff), { onTariff(kind) }, Modifier.weight(1f),
                                variant = RmButtonVariant.Secondary,
                            )
                        }
                    }
                }
                if (history.items.isNotEmpty()) {
                    item(key = "usage-chart") {
                        UtilityBarChartCard(history.items.take(6).reversed(), kind)
                    }
                }
                item {
                    Text(
                        stringResource(if (showAll) R.string.utility_all_history else R.string.utility_latest),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (history.items.isEmpty()) item {
                    Text(stringResource(R.string.utility_no_readings), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(if (showAll) history.items else history.items.take(6), key = { it.id }) { reading ->
                    HistoryCard(
                        reading, kind, history.canCreateExpense, model,
                        onExpense = { id ->
                            model.invalidateHistory()
                            onExpense(id)
                        },
                        onCreate = {
                            model.clearExpenseDraft()
                            expenseReadingId = reading.id
                        },
                        onDelete = if (history.canDelete(reading, myMemberId)) {
                            {
                                model.clearError()
                                deleteReadingId = reading.id
                            }
                        } else null,
                    )
                }
                if (history.items.size > 6) item {
                    RmButton(
                        stringResource(if (showAll) R.string.utility_show_recent else R.string.utility_show_all),
                        { showAll = !showAll }, variant = RmButtonVariant.Link,
                    )
                }
            }
        }
    }
    history?.items?.firstOrNull { it.id == expenseReadingId }?.let { reading ->
        UtilityExpenseDialog(roomId, reading, model, onDismiss = {
            expenseReadingId = null
            model.clearExpenseDraft()
        }) { id ->
            expenseReadingId = null
            model.clearExpenseDraft()
            model.invalidateHistory()
            onExpense(id)
        }
    }
    history?.items?.firstOrNull { it.id == deleteReadingId }?.let { reading ->
        DeleteReadingDialog(
            reading, model,
            onDismiss = { stale ->
                deleteReadingId = null
                model.clearError()
                if (stale) model.loadHistory(key, force = true)
            },
            onConfirm = { model.deleteReading(key, reading.id) { deleteReadingId = null } },
        )
    }
}

@Composable
private fun DeleteReadingDialog(
    reading: MeterReading,
    model: UtilitiesViewModel,
    onDismiss: (Boolean) -> Unit,
    onConfirm: () -> Unit,
) {
    val write by model.write.collectAsStateWithLifecycle()
    val dismiss = {
        if (!write.busy) {
            val stale = when (write.error?.id) {
                R.string.utility_delete_expense_first, R.string.utility_delete_latest_only,
                R.string.utility_reading_not_found -> true
                else -> false
            }
            onDismiss(stale)
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.utility_delete_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.utility_delete_message, monthLabel(reading.periodStart)))
                write.error?.let { UtilityError(it) }
            }
        },
        confirmButton = {
            RmButton(
                stringResource(R.string.utility_delete_reading), onConfirm,
                variant = RmButtonVariant.Destructive, loading = write.busy,
            )
        },
        dismissButton = {
            TextButton(onClick = dismiss, enabled = !write.busy) { Text(stringResource(R.string.utility_cancel)) }
        },
    )
}

@Composable
private fun HistoryCard(
    reading: MeterReading,
    kind: UtilityKind,
    canCreateExpense: Boolean,
    model: UtilitiesViewModel,
    onExpense: (String) -> Unit,
    onCreate: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    var photoOpen by rememberSaveable(reading.id) { mutableStateOf(false) }
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.utility_month_label, monthLabel(reading.periodStart)),
                    Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                )
                Text(formatVnd(reading.amount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Text(
                stringResource(
                    R.string.utility_index_range,
                    displayQuantity(reading.startIndex),
                    displayQuantity(reading.endIndex),
                    stringResource(kind.unit()),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.utility_usage, displayQuantity(reading.usage), stringResource(kind.unit())),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(if (reading.expenseId == null) R.string.utility_expense_pending else R.string.utility_expense_created),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    stringResource(if (photoOpen) R.string.utility_hide_photo else R.string.utility_view_photo),
                    { photoOpen = !photoOpen }, variant = RmButtonVariant.Link,
                )
                if (reading.expenseId != null) {
                    RmButton(
                        stringResource(R.string.utility_view_expense), { onExpense(reading.expenseId) },
                        variant = RmButtonVariant.Link,
                    )
                } else if (canCreateExpense && reading.amount > 0 && reading.usage > 0) {
                    RmButton(stringResource(R.string.utility_create_expense), onCreate, variant = RmButtonVariant.Secondary)
                }
                if (onDelete != null) {
                    RmButton(
                        stringResource(R.string.utility_delete_reading), onDelete, variant = RmButtonVariant.Destructive,
                    )
                }
            }
            if (photoOpen) ReadingPhoto(model, reading.photoFileId)
        }
    }
}

@Composable
private fun ReadingPhoto(model: UtilitiesViewModel, fileId: String) {
    var photoUrl by remember(fileId) { mutableStateOf<String?>(null) }
    var loading by remember(fileId) { mutableStateOf(true) }
    LaunchedEffect(fileId) {
        photoUrl = model.photoUrl(fileId)
        loading = false
    }
    when {
        loading -> UtilityLoading()
        photoUrl == null -> UtilityError(UiText(R.string.utility_photo_error))
        else -> AsyncImage(
            photoUrl, stringResource(R.string.utility_meter_photo), Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun UtilityLoading() {
    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
internal fun UtilityError(message: UiText) {
    Text(message.text(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun UtilityRetry(message: UiText, retry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        UtilityError(message)
        RmButton(stringResource(R.string.utility_retry), retry, variant = RmButtonVariant.Secondary)
    }
}

internal fun monthLabel(period: String): String = LocalDate.parse(period).format(DateTimeFormatter.ofPattern("MM/yyyy"))

@Composable
private fun UtilityBarChartCard(readings: List<MeterReading>, kind: UtilityKind) {
    val maxUsage = readings.maxOfOrNull { it.usage }?.takeIf { it > 0.0 } ?: 1.0
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softPrimary = scheme.primary.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
    val unit = stringResource(kind.unit())
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.utility_latest), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(unit, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(132.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                readings.forEachIndexed { index, reading ->
                    val isLatest = index == readings.lastIndex
                    val barHeight = ((reading.usage / maxUsage).coerceIn(0.0, 1.0) * 86.0).coerceAtLeast(4.0).dp
                    val shortMonth = runCatching { "T${LocalDate.parse(reading.periodStart).monthValue}" }.getOrDefault(reading.periodStart)
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom),
                    ) {
                        Text(
                            displayQuantity(reading.usage),
                            color = colors.textSecondary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(barHeight)
                                .background(
                                    color = if (isLatest) scheme.primary else softPrimary,
                                    shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 4.dp, bottomEnd = 4.dp),
                                ),
                        )
                        Text(shortMonth, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
