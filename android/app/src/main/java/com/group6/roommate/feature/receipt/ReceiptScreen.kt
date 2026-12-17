package com.group6.roommate.feature.receipt

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.chat.chatCaptureDirectory
import com.group6.roommate.feature.chat.chatCaptureUri
import com.group6.roommate.feature.expense.ExpenseCategoryChips
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.ExpenseFieldButton
import com.group6.roommate.feature.expense.ExpenseFieldLabel
import com.group6.roommate.feature.expense.ExpenseSectionLabel
import com.group6.roommate.feature.expense.SplitEditorSection
import com.group6.roommate.feature.expense.expenseDate
import com.group6.roommate.feature.expense.longLabel
import com.group6.roommate.feature.expense.shortDate
import com.group6.roommate.feature.expense.text
import com.group6.roommate.feature.stay.DateDialog
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.io.File
import java.io.IOException
import java.time.LocalDate

/**
 * F13 Receipt OCR screen: capture or pick a receipt image, wait for server Gemini OCR,
 * review/edit the draft (highlighting fields with confidence < 0.6), warn on duplicates,
 * and confirm as an expense or cancel.
 */
@Composable
internal fun ReceiptScreen(
    roomId: String,
    receiptId: String?,
    onDone: () -> Unit,
    onOpenExpense: (String) -> Unit,
    onManualFallback: (String) -> Unit,
    model: ReceiptViewModel = hiltViewModel(),
) {
    val stage by model.state.collectAsState()
    val context = LocalContext.current
    var captureName by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(roomId, receiptId) { model.open(roomId, receiptId) }
    LaunchedEffect(model) {
        model.events.collect { event ->
            when (event) {
                is ReceiptEvent.FallbackToManual -> {
                    Toast.makeText(context, R.string.receipt_not_readable, Toast.LENGTH_LONG).show()
                    onManualFallback(event.fileId)
                }
                ReceiptEvent.Confirmed -> {
                    Toast.makeText(context, R.string.receipt_confirmed_toast, Toast.LENGTH_SHORT).show()
                    onDone()
                }
                ReceiptEvent.Cancelled -> {
                    Toast.makeText(context, R.string.receipt_cancelled_toast, Toast.LENGTH_SHORT).show()
                    onDone()
                }
                ReceiptEvent.AlreadyResolved -> {
                    Toast.makeText(context, R.string.receipt_already_resolved, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.processPhoto(uri, captureFile = null)
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val capture = captureName?.let { File(chatCaptureDirectory(context), it) }
        captureName = null
        if (capture != null) {
            if (success) model.processPhoto(chatCaptureUri(context, capture), capture)
            else capture.delete()
        }
    }

    fun launchCamera() {
        try {
            val directory = chatCaptureDirectory(context).apply { mkdirs() }
            val file = File.createTempFile("receipt-", ".jpg", directory)
            captureName = file.name
            takePhoto.launch(chatCaptureUri(context, file))
        } catch (_: ActivityNotFoundException) {
            captureName?.let { File(chatCaptureDirectory(context), it).delete() }
            captureName = null
            model.cameraUnavailable()
        } catch (_: IOException) {
            captureName = null
            model.cameraUnavailable()
        }
    }

    RoomPageColumn {
        when (val current = stage) {
            is ReceiptStage.PickPhoto -> ReceiptPickPhotoCard(
                error = current.error,
                onTakePhoto = ::launchCamera,
                onPickPhoto = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            )
            is ReceiptStage.Scanning -> ReceiptScanningCard(current)
            is ReceiptStage.Loading -> ReceiptLoadingCard(current, onRetry = model::reload)
            is ReceiptStage.Draft -> ReceiptDraftContent(
                state = current,
                model = model,
                onOpenExpense = onOpenExpense,
            )
        }
    }
}

@Composable
private fun ReceiptPickPhotoCard(
    error: com.group6.roommate.feature.expense.UiText?,
    onTakePhoto: () -> Unit,
    onPickPhoto: () -> Unit,
) {
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.receipt_pick_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.receipt_pick_subtitle),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            error?.let { ExpenseErrorText(it) }
            RmButton(stringResource(R.string.receipt_take_photo), onTakePhoto, Modifier.fillMaxWidth())
            RmButton(
                stringResource(R.string.receipt_pick_photo),
                onPickPhoto,
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Secondary,
            )
        }
    }
}

@Composable
private fun ReceiptScanningCard(state: ReceiptStage.Scanning) {
    RmCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(Modifier.size(36.dp))
            Text(
                text = if (state.uploading) {
                    val pct = (state.uploadProgress * 100).toInt().coerceIn(0, 100)
                    stringResource(R.string.receipt_uploading, pct)
                } else {
                    stringResource(R.string.receipt_reading)
                },
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            if (!state.uploading) {
                Text(
                    stringResource(R.string.receipt_reading_hint),
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ReceiptLoadingCard(state: ReceiptStage.Loading, onRetry: () -> Unit) {
    if (state.error != null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ExpenseErrorText(state.error)
            RmButton(stringResource(R.string.receipt_retry), onRetry, variant = RmButtonVariant.Link)
        }
    } else {
        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(32.dp))
                Text(stringResource(R.string.receipt_loading), color = RoomMateTheme.colors.textSecondary)
            }
        }
    }
}

@Composable
private fun ReceiptDraftContent(
    state: ReceiptStage.Draft,
    model: ReceiptViewModel,
    onOpenExpense: (String) -> Unit,
) {
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var confirmingCancel by rememberSaveable { mutableStateOf(false) }
    val editable = state.editable
    val inputsEnabled = editable && !state.submitting
    val checkAgain = stringResource(R.string.receipt_check_again)

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReceiptStatusPill(state.draft.status)
        }

        if (state.draft.status == ReceiptStatus.Draft && !state.draft.canEdit) {
            RmCard(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.receipt_readonly_sender),
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        if (state.draft.status == ReceiptStatus.Confirmed && state.draft.expenseId != null) {
            RmButton(
                stringResource(R.string.receipt_view_expense),
                { onOpenExpense(state.draft.expenseId) },
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Secondary,
            )
        }

        state.photoUrl?.let { url ->
            Box(
                Modifier.fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = url,
                    contentDescription = stringResource(R.string.receipt_photo),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                    contentScale = ContentScale.Fit,
                )
            }
        }

        RmTextField(
            value = state.amountText,
            onValueChange = model::setAmount,
            label = stringResource(R.string.expense_amount),
            modifier = Modifier.fillMaxWidth(),
            warning = if (editable && state.amountLowConfidence) checkAgain else null,
            enabled = inputsEnabled,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            containerColor = MaterialTheme.colorScheme.surface,
            trailingContent = { Text("₫", color = RoomMateTheme.colors.textSecondary) },
        )
        state.amount?.let {
            Text(formatVnd(it), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }

        RmTextField(
            value = state.store,
            onValueChange = model::setStore,
            label = stringResource(R.string.receipt_store),
            modifier = Modifier.fillMaxWidth(),
            warning = if (editable && state.storeLowConfidence) checkAgain else null,
            enabled = inputsEnabled,
            placeholder = stringResource(R.string.receipt_store_hint),
            containerColor = MaterialTheme.colorScheme.surface,
        )

        ExpenseFieldLabel(R.string.receipt_date)
        ExpenseFieldButton(
            text = state.spentOn.format(expenseDate),
            enabled = inputsEnabled,
            warning = if (editable && state.dateLowConfidence) checkAgain else null,
            onClick = { pickingDate = true },
        )

        ExpenseCategoryChips(
            selected = state.category,
            enabled = inputsEnabled,
            warning = if (editable && state.categoryLowConfidence) checkAgain else null,
            onSelect = model::setCategory,
        )

        if (editable) {
            SplitEditorSection(
                members = state.members,
                myMemberId = state.myMemberId,
                draft = state.splitDraft,
                shares = state.shares,
                status = state.splitStatus,
                splitOk = state.splitOk,
                previewing = state.previewing,
                enabled = inputsEnabled,
                onMode = model::setMode,
                onToggleMember = model::toggleMember,
                onPercent = model::setPercent,
                onFixed = model::setFixed,
                onStep = model::step,
                onShiftMonth = model::shiftMonth,
            )
        } else {
            ExpenseSectionLabel(R.string.expense_split)
            Text(
                stringResource(R.string.receipt_default_split, stringResource(state.draft.defaultSplitMode.longLabel)),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        state.actionError?.let { ExpenseErrorText(it) }

        if (editable) {
            RmButton(
                stringResource(R.string.receipt_confirm),
                model::confirm,
                Modifier.fillMaxWidth(),
                enabled = state.canConfirm,
                loading = state.submitting,
            )
            RmButton(
                stringResource(R.string.receipt_cancel),
                { confirmingCancel = true },
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Destructive,
                enabled = !state.submitting,
            )
        }
    }

    if (pickingDate && editable) {
        DateDialog(
            initial = state.spentOn,
            latest = LocalDate.now(RoomZone),
            onDismiss = { pickingDate = false },
        ) {
            pickingDate = false
            model.setSpentOn(it)
        }
    }

    if (confirmingCancel && editable) {
        AlertDialog(
            onDismissRequest = { confirmingCancel = false },
            title = { Text(stringResource(R.string.receipt_cancel_title)) },
            text = { Text(stringResource(R.string.receipt_cancel_body)) },
            confirmButton = {
                RmButton(
                    stringResource(R.string.receipt_cancel),
                    {
                        confirmingCancel = false
                        model.cancel()
                    },
                    variant = RmButtonVariant.Destructive,
                )
            },
            dismissButton = {
                RmButton(stringResource(R.string.receipt_cancel_keep), { confirmingCancel = false }, variant = RmButtonVariant.Link)
            },
        )
    }

    state.duplicateWarning?.let { duplicate ->
        AlertDialog(
            onDismissRequest = model::dismissDuplicateWarning,
            title = { Text(stringResource(R.string.receipt_duplicate_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.receipt_duplicate_message,
                        duplicate.date.shortDate(),
                        formatVnd(duplicate.amount),
                    ),
                )
            },
            confirmButton = {
                RmButton(stringResource(R.string.receipt_continue_anyway), model::dismissDuplicateWarning)
            },
            dismissButton = {
                RmButton(
                    stringResource(R.string.receipt_view_expense),
                    {
                        model.dismissDuplicateWarning()
                        onOpenExpense(duplicate.expenseId)
                    },
                    variant = RmButtonVariant.Link,
                )
            },
        )
    }
}

@Composable
private fun ReceiptStatusPill(status: ReceiptStatus) {
    val theme = RoomMateTheme.colors
    val colors = MaterialTheme.colorScheme
    val (labelRes, foreground) = when (status) {
        ReceiptStatus.Draft -> R.string.receipt_status_pending to theme.warning
        ReceiptStatus.Confirmed -> R.string.receipt_status_confirmed to theme.success
        ReceiptStatus.Cancelled -> R.string.receipt_status_cancelled to theme.textSecondary
    }
    val tint = if (status == ReceiptStatus.Confirmed && theme.isDark) 0.18f else 0.12f
    Surface(shape = CircleShape, color = foreground.copy(alpha = tint).compositeOver(colors.surface)) {
        Text(
            stringResource(labelRes),
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            color = foreground,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
