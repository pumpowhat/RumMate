package com.group6.roommate.feature.utility

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.chat.chatCaptureDirectory
import com.group6.roommate.feature.chat.chatCaptureUri
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.navigation.RoomPageColumn
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt

@Composable
internal fun UtilityReadingScreen(
    roomId: String,
    kind: UtilityKind,
    onTariff: () -> Unit,
    onSaved: () -> Unit,
    model: UtilitiesViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val write by model.write.collectAsStateWithLifecycle()
    val scanState by model.scan.collectAsStateWithLifecycle()
    var period by rememberSaveable { mutableStateOf(YearMonth.now(RoomZone).atDay(1).toString()) }
    var startOverride by rememberSaveable(period) { mutableStateOf<String?>(null) }
    var end by rememberSaveable { mutableStateOf("") }
    var photo by rememberSaveable { mutableStateOf<String?>(null) }
    var captureName by rememberSaveable { mutableStateOf<String?>(null) }
    var scanApplied by rememberSaveable { mutableStateOf(false) }
    var cameraUnavailable by rememberSaveable { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            photo = uri.toString()
            scanApplied = false
            cameraUnavailable = false
            model.clearScan()
            model.clearError()
        }
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val capture = captureName?.let { File(chatCaptureDirectory(context), it) }
        captureName = null
        if (capture != null) {
            if (success) {
                photo = chatCaptureUri(context, capture).toString()
                scanApplied = false
                cameraUnavailable = false
                model.clearScan()
                model.clearError()
            } else {
                capture.delete()
            }
        }
    }

    fun launchCamera() {
        try {
            val directory = chatCaptureDirectory(context).apply { mkdirs() }
            val file = File.createTempFile("meter-", ".jpg", directory)
            captureName = file.name
            cameraUnavailable = false
            takePhoto.launch(chatCaptureUri(context, file))
        } catch (_: ActivityNotFoundException) {
            captureName?.let { File(chatCaptureDirectory(context), it).delete() }
            captureName = null
            cameraUnavailable = true
        } catch (_: IOException) {
            captureName = null
            cameraUnavailable = true
        }
    }

    val doneScan = (scanState as? MeterScanState.Done)?.takeIf { it.uri == photo }
    LaunchedEffect(doneScan) {
        if (doneScan != null && !scanApplied) {
            end = inputValue(doneScan.scan.reading)
            scanApplied = true
            model.clearError()
        }
    }
    val key = UtilityRoomKind(roomId, kind)
    val historyState by model.history.collectAsStateWithLifecycle()
    val history = historyState?.takeIf { it.first == key }?.second
    LaunchedEffect(key) { model.loadHistory(key) }

    val date = LocalDate.parse(period)
    val loaded = (history as? ApiResult.Success)?.value
    val periodError = readingPeriodError(loaded?.items?.firstOrNull(), period)
    val previous = loaded?.let { previousReading(it.items, date) }
    val start = startOverride ?: previous?.endIndex?.let(::inputValue).orEmpty()
    val startValue = meterValue(start)
    val endValue = meterValue(end)
    val reversed = startValue != null && endValue != null && endValue < startValue
    val input = if (loaded != null && periodError == null && startValue != null && endValue != null && !reversed) {
        MeterPreviewInput(kind, period, startValue, endValue)
    } else null
    val previewKey = input?.let { roomId to it }
    val previewState by model.preview.collectAsStateWithLifecycle()
    LaunchedEffect(previewKey) { model.loadPreview(previewKey) }
    val previewResult = previewState?.takeIf { it.first == previewKey }?.second
    val quote = (previewResult as? ApiResult.Success)?.value
    val missing = previewResult?.tariffMissing() == true || write.error?.id == R.string.utility_tariff_missing
    val unit = stringResource(kind.unit())

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(kind.label()), style = MaterialTheme.typography.titleMedium)
            UtilityMonthControl(
                date, stringResource(R.string.utility_billing_month),
                enabled = !write.busy,
            ) { period = it.toString(); model.clearError() }

            if (history == null) UtilityLoading()
            else if (loaded == null) UtilityRetry(history.utilityError()) { model.loadHistory(key, force = true) }
            periodError?.let { UtilityError(UiText(it)) }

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
                RmButton(
                    stringResource(R.string.utility_take_photo),
                    ::launchCamera,
                    variant = RmButtonVariant.Secondary, enabled = !write.busy,
                )
            }
            if (cameraUnavailable) UtilityError(UiText(R.string.utility_camera_unavailable))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                RmButton(
                    stringResource(R.string.utility_scan_meter),
                    {
                        val uri = photo
                        if (uri != null) {
                            scanApplied = false
                            model.clearError()
                            model.scanReading(roomId, resolver, uri.toUri(), kind, period)
                        }
                    },
                    variant = RmButtonVariant.Secondary,
                    enabled = photo != null && !write.busy && scanState !is MeterScanState.Scanning,
                    loading = scanState is MeterScanState.Scanning,
                )
                photo?.let {
                    AsyncImage(
                        it.toUri(), stringResource(R.string.utility_meter_photo),
                        Modifier.size(54.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop,
                    )
                }
            }
            if (doneScan != null) MeterOcrCard(doneScan.scan)
            else if (scanState is MeterScanState.Failed) UtilityError((scanState as MeterScanState.Failed).message)
            if (input != null && previewResult == null) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
            if (quote != null) MeterQuote(quote, unit)
            if (missing) {
                UtilityError(UiText(R.string.utility_tariff_missing))
                if (loaded?.canManageTariffs == true) {
                    RmButton(stringResource(R.string.utility_tariff), {
                        model.invalidatePreview()
                        onTariff()
                    }, variant = RmButtonVariant.Link)
                }
            } else {
                if (previewResult is ApiResult.HttpError || previewResult is ApiResult.NetworkError) {
                    UtilityRetry(previewResult.utilityError()) { model.loadPreview(previewKey, force = true) }
                }
                write.error?.takeUnless { it.id == periodError }?.let { UtilityError(it) }
            }
            RmButton(
                stringResource(R.string.utility_save_reading),
                {
                    val uri = photo
                    if (input != null && uri != null) model.saveReading(roomId, resolver, uri.toUri(), input, onSaved)
                },
                Modifier.fillMaxWidth(),
                enabled = input != null && quote != null && photo != null,
                loading = write.busy,
            )
        }
    }
}

@Composable
private fun MeterOcrCard(scan: MeterScan) {
    val confidencePercent = (scan.confidence * 100.0).roundToInt().coerceIn(0, 100)
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.utility_ocr_result, inputValue(scan.reading), confidencePercent),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            scan.warnings.forEach { warning ->
                val textId = when (warning) {
                    "LOW_CONFIDENCE" -> R.string.utility_ocr_low_confidence
                    "KIND_MISMATCH" -> R.string.utility_ocr_kind_mismatch
                    "BELOW_PREVIOUS" -> R.string.utility_ocr_below_previous
                    "UNUSUAL_SPIKE" -> R.string.utility_ocr_unusual_spike
                    else -> null
                }
                if (textId != null) {
                    Text(
                        stringResource(textId),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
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
