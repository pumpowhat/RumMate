package com.group6.roommate.feature.utility

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.navigation.RoomPageColumn
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.delay

private data class CurrentPreview(val input: MeterPreviewInput, val result: ApiResult<MeterPreview?>)

@Composable
internal fun UtilityReadingScreen(
    roomId: String,
    kind: UtilityKind,
    onTariff: () -> Unit,
    onSaved: () -> Unit,
    model: UtilitiesViewModel = hiltViewModel(),
) {
    val resolver = LocalContext.current.contentResolver
    val write by model.write.collectAsStateWithLifecycle()
    var period by rememberSaveable { mutableStateOf(YearMonth.now(RoomZone).atDay(1).toString()) }
    var startOverride by rememberSaveable(period) { mutableStateOf<String?>(null) }
    var end by rememberSaveable { mutableStateOf("") }
    var photo by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { photo = uri.toString(); model.clearError() }
    }
    var history by remember { mutableStateOf<ApiResult<MeterHistory?>?>(null) }
    var historyRetry by remember { mutableIntStateOf(0) }
    LaunchedEffect(roomId, kind, historyRetry) {
        history = null
        history = model.history(roomId, kind)
    }

    val date = LocalDate.parse(period)
    val loaded = (history as? ApiResult.Success)?.value
    val previous = loaded?.let { previousReading(it.items, date) }
    val start = startOverride ?: previous?.endIndex?.let(::inputValue).orEmpty()
    val startValue = meterValue(start)
    val endValue = meterValue(end)
    val reversed = startValue != null && endValue != null && endValue < startValue
    val input = if (startValue != null && endValue != null && !reversed) {
        MeterPreviewInput(kind, period, startValue, endValue)
    } else null
    var preview by remember { mutableStateOf<CurrentPreview?>(null) }
    var previewRetry by remember { mutableIntStateOf(0) }
    LaunchedEffect(roomId, input, previewRetry) {
        preview = null
        if (input != null) {
            delay(300)
            preview = CurrentPreview(input, model.preview(roomId, input))
        }
    }
    val previewResult = preview?.takeIf { it.input == input }?.result
    val quote = (previewResult as? ApiResult.Success)?.value
    val missing = previewResult?.tariffMissing() == true || write.error?.id == R.string.utility_tariff_missing
    val unit = stringResource(kind.unit())

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(kind.label()), style = MaterialTheme.typography.titleMedium)
            UtilityDateControl(
                date, stringResource(R.string.utility_billing_month),
                monthOnly = true, enabled = !write.busy,
            ) { period = it.toString(); model.clearError() }

            if (history == null) UtilityLoading()
            else if (loaded == null) UtilityRetry(history?.utilityError() ?: UiText(R.string.utility_request_error)) { historyRetry++ }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                UtilityNumberField(
                    start, { startOverride = it; model.clearError() },
                    stringResource(R.string.utility_start_index), Modifier.weight(1f),
                    enabled = !write.busy,
                    error = if (start.isNotBlank() && startValue == null) stringResource(R.string.utility_bad_index) else null,
                )
                UtilityNumberField(
                    end, { end = it; model.clearError() }, stringResource(R.string.utility_end_index), Modifier.weight(1f),
                    enabled = !write.busy,
                    error = if (end.isNotBlank() && endValue == null) stringResource(R.string.utility_bad_index) else null,
                )
            }
            if (previous != null && startOverride == null) {
                Text(
                    stringResource(R.string.utility_inferred_index, monthLabel(previous.periodStart)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (reversed) UtilityError(UiText(R.string.utility_index_order))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                RmButton(
                    stringResource(if (photo == null) R.string.utility_choose_photo else R.string.utility_replace_photo),
                    { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    variant = RmButtonVariant.Secondary, enabled = !write.busy,
                )
                photo?.let {
                    AsyncImage(
                        Uri.parse(it), stringResource(R.string.utility_meter_photo),
                        Modifier.size(54.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop,
                    )
                }
            }
            if (input != null && previewResult == null) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
            if (quote != null) MeterQuote(quote, unit)
            if (missing) {
                UtilityError(UiText(R.string.utility_tariff_missing))
                if (loaded?.canManageTariffs == true) {
                    RmButton(stringResource(R.string.utility_tariff), onTariff, variant = RmButtonVariant.Link)
                }
            } else {
                if (previewResult is ApiResult.HttpError || previewResult is ApiResult.NetworkError) {
                    UtilityRetry(previewResult.utilityError()) { previewRetry++ }
                }
                write.error?.let { UtilityError(it) }
            }
            RmButton(
                stringResource(R.string.utility_save_reading),
                {
                    val uri = photo
                    if (input != null && uri != null) model.saveReading(roomId, resolver, Uri.parse(uri), input, onSaved)
                },
                Modifier.fillMaxWidth(),
                enabled = input != null && quote != null && photo != null,
                loading = write.busy,
            )
        }
    }
}

@Composable
private fun MeterQuote(quote: MeterPreview, unit: String) {
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.utility_usage, displayQuantity(quote.usage), unit), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(formatVnd(quote.amount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            quote.breakdown.forEach { band ->
                val label = if (band.upperUsage == null && band.lowerUsage == 0.0) {
                    stringResource(R.string.utility_flat)
                } else {
                    tierLabel(band.tierNumber, band.lowerUsage, band.upperUsage, unit)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.labelMedium)
                        Text(
                            stringResource(R.string.utility_tier_detail, displayQuantity(band.usage), unit, formatVnd(band.unitPrice)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(stringResource(R.string.utility_vnd, displayQuantity(band.subtotal)), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
