package com.group6.roommate.feature.deposit

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.ExpenseLoading
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.payment.PayeeCard
import com.group6.roommate.feature.payment.ProofPicker
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.RoomMateTheme

private const val REASON_MAX = 500

@Composable
internal fun DepositSheets(state: DepositState, model: DepositViewModel) {
    when (val sheet = state.sheet) {
        is DepositSheet.Default -> DefaultSheet(sheet, state.busy, state.sheetError, model)
        is DepositSheet.Member -> MemberSheet(sheet, state.busy, state.sheetError, model)
        is DepositSheet.Pay -> PaySheet(sheet, state.busy, state.sheetError, model)
        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun AmountField(amount: String, busy: Boolean, onChange: (String) -> Unit) {
    RmTextField(
        value = amount,
        onValueChange = onChange,
        label = stringResource(R.string.deposit_amount),
        placeholder = "0",
        enabled = !busy,
        containerColor = MaterialTheme.colorScheme.surface,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        trailingContent = { Text("₫", color = RoomMateTheme.colors.textSecondary) },
    )
    amount.toLongOrNull()?.let {
        Text(
            formatVnd(it),
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun Amount(amount: Long) {
    Text(formatVnd(amount), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun DefaultSheet(sheet: DepositSheet.Default, busy: Boolean, error: UiText?, model: DepositViewModel) {
    Sheet(stringResource(R.string.deposit_default), model::closeSheet) {
        AmountField(sheet.amount, busy, model::setAmount)
        DepositNote(stringResource(R.string.deposit_default_note))
        error?.let { ExpenseErrorText(it) }
        RmButton(stringResource(R.string.deposit_save), model::saveDefault, Modifier.fillMaxWidth(), loading = busy)
    }
}

/** The owner edits or reviews one member; anyone else only sees the proof. */
@Composable
private fun MemberSheet(sheet: DepositSheet.Member, busy: Boolean, error: UiText?, model: DepositViewModel) {
    val member = sheet.member
    var rejecting by rememberSaveable(member.memberId) { mutableStateOf(false) }
    Sheet(stringResource(R.string.deposit_member_title, member.displayName), model::closeSheet) {
        if (member.canEdit) {
            AmountField(sheet.amount, busy, model::setAmount)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(sheet.paid, enabled = !busy, role = Role.Checkbox, onValueChange = model::setPaid),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(checked = sheet.paid, onCheckedChange = null, enabled = !busy)
                Text(stringResource(R.string.deposit_already_paid), style = MaterialTheme.typography.bodyMedium)
            }
            DepositNote(stringResource(if (member.isOwner) R.string.deposit_own_note else R.string.deposit_member_note))
        } else {
            Amount(member.amount)
            Row { DepositChip(member.status) }
        }
        if (member.proofFileId != null) {
            val url = sheet.photoUrl
            when {
                url != null -> AsyncImage(
                    url,
                    stringResource(R.string.deposit_proof),
                    Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp).clip(RoundedCornerShape(14.dp)),
                    contentScale = ContentScale.Fit,
                )
                sheet.photoFailed -> DepositNote(stringResource(R.string.deposit_proof_failed))
                else -> ExpenseLoading()
            }
        }
        error?.let { ExpenseErrorText(it) }
        if (member.canEdit) {
            RmButton(
                stringResource(R.string.deposit_save),
                model::saveMember,
                Modifier.fillMaxWidth(),
                enabled = sheet.canSave,
                loading = busy,
            )
        }
        if (member.canReview) {
            RmButton(stringResource(R.string.deposit_confirm), model::confirm, Modifier.fillMaxWidth(), loading = busy)
            RmButton(
                stringResource(R.string.deposit_reject),
                { rejecting = true },
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Destructive,
                enabled = !busy,
            )
        }
    }
    if (rejecting && member.canReview) {
        RejectDialog(
            member.displayName,
            onConfirm = {
                rejecting = false
                model.reject(it)
            },
            onDismiss = { rejecting = false },
        )
    }
}

@Composable
private fun RejectDialog(name: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    var showError by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.deposit_reject_title, name)) },
        text = {
            RmTextField(
                reason,
                {
                    reason = it.take(REASON_MAX)
                    showError = false
                },
                stringResource(R.string.deposit_reject_reason),
                Modifier.fillMaxWidth(),
                error = if (showError) stringResource(R.string.deposit_reject_required) else null,
            )
        },
        confirmButton = {
            RmButton(
                stringResource(R.string.deposit_reject),
                { if (reason.isBlank()) showError = true else onConfirm(reason) },
                variant = RmButtonVariant.Destructive,
            )
        },
        dismissButton = { RmButton(stringResource(R.string.deposit_back), onDismiss, variant = RmButtonVariant.Link) },
    )
}

/** The owner's VietQR for exactly the deposit, then the transfer screenshot. */
@Composable
private fun PaySheet(sheet: DepositSheet.Pay, busy: Boolean, error: UiText?, model: DepositViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.pickProof(uri)
    }
    val name = sheet.owner.displayName
    Sheet(stringResource(R.string.deposit_pay), model::closeSheet) {
        Amount(sheet.amount)
        DepositNote(stringResource(R.string.deposit_pay_note, name))
        when {
            sheet.loadingPayee -> ExpenseLoading()
            sheet.payee != null -> PayeeCard(sheet.payee, name, model.qrUrl(sheet), sheet.amount, model.imageLoader)
            sheet.payeeMissing -> DepositNote(stringResource(R.string.payment_no_bank, name))
        }
        ProofPicker(
            photo = sheet.photo?.toUri(),
            uploading = sheet.uploading,
            enabled = !busy,
            label = stringResource(R.string.payment_attach_proof),
            onPick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        )
        error?.let { ExpenseErrorText(it) }
        RmButton(
            stringResource(R.string.deposit_send),
            model::send,
            Modifier.fillMaxWidth(),
            enabled = sheet.canSend,
            loading = busy,
        )
    }
}
