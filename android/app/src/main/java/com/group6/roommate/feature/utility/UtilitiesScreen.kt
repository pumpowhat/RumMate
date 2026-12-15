package com.group6.roommate.feature.utility

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
    var reload by remember { mutableIntStateOf(0) }
    var result by remember(kind) { mutableStateOf<ApiResult<MeterHistory?>?>(null) }
    var createExpense by remember { mutableStateOf<MeterReading?>(null) }
    var showAll by rememberSaveable(kind) { mutableStateOf(false) }
    LaunchedEffect(roomId, kind, reload) {
        result = null
        result = model.history(roomId, kind)
    }
    val history = (result as? ApiResult.Success)?.value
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
                UtilityRetry(result?.utilityError() ?: UiText(R.string.utility_request_error)) { reload++ }
            }
            else -> {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RmButton(stringResource(R.string.utility_new_reading), { onReading(kind) }, Modifier.weight(1f))
                        if (history.canManageTariffs) {
                            RmButton(
                                stringResource(R.string.utility_tariff), { onTariff(kind) }, Modifier.weight(1f),
                                variant = RmButtonVariant.Secondary,
                            )
                        }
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
                    HistoryCard(reading, kind, history.canCreateExpense, model, onExpense) {
                        model.clearError()
                        createExpense = reading
                    }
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
    createExpense?.let { reading ->
        UtilityExpenseDialog(roomId, reading, model, onDismiss = { createExpense = null }) { id ->
            createExpense = null
            reload++
            onExpense(id)
        }
    }
}

@Composable
private fun HistoryCard(
    reading: MeterReading,
    kind: UtilityKind,
    canCreateExpense: Boolean,
    model: UtilitiesViewModel,
    onExpense: (String) -> Unit,
    onCreate: () -> Unit,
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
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
