package com.group6.roommate.feature.fund

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.ExpenseLoading
import com.group6.roommate.feature.expense.ExpenseSectionLabel
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.payment.ProofPicker
import com.group6.roommate.ui.components.MoneyText
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.RoomMateTheme

/** Whichever sheet the state has open. */
@Composable
internal fun FundSheets(state: FundState, fund: Fund, model: FundViewModel) {
    val form = state.form
    val target = state.target
    val selected = state.selected
    when {
        form != null -> FormSheet(form, fund, state.busy, state.sheetError, model)
        target != null -> TargetSheet(target, state.busy, state.sheetError, model)
        selected != null -> TransactionSheet(selected, state, model)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FundSheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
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
private fun SheetButtons(action: String, enabled: Boolean, busy: Boolean, onClose: () -> Unit, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RmButton(
            stringResource(R.string.room_cancel),
            onClose,
            Modifier.weight(1f),
            variant = RmButtonVariant.Text,
            enabled = !busy,
        )
        RmButton(action, onAction, Modifier.weight(1f), enabled = enabled, loading = busy)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
}

/** Contribute or spend. */
@Composable
private fun FormSheet(form: FundForm, fund: Fund, busy: Boolean, error: UiText?, model: FundViewModel) {
    val spending = form.kind == FundKind.Spend
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.pickPhoto(uri)
    }
    FundSheet(stringResource(if (spending) R.string.fund_spend else R.string.fund_contribute), model::closeSheet) {
        if (fund.canManage && fund.members.size > 1) {
            Column {
                ExpenseSectionLabel(if (spending) R.string.fund_form_spender else R.string.fund_form_contributor)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    fund.members.forEach { member ->
                        val name = if (member.memberId == fund.myMemberId) stringResource(R.string.fund_you) else member.displayName
                        FilterChip(form.memberId == member.memberId, { model.setMember(member.memberId) }, { Text(name) })
                    }
                }
            }
        }
        RmTextField(
            value = form.amount,
            onValueChange = model::setAmount,
            label = stringResource(R.string.fund_form_amount),
            placeholder = "0",
            containerColor = MaterialTheme.colorScheme.surface,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            error = if (form.overspends(fund.balance)) {
                stringResource(R.string.fund_form_overspends, formatVnd(fund.balance))
            } else {
                null
            },
            trailingContent = { Text("₫", color = RoomMateTheme.colors.textSecondary) },
        )
        if (form.amountValue > 0) {
            Text(
                formatVnd(form.amountValue),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        RmTextField(
            value = form.reason,
            onValueChange = model::setReason,
            label = stringResource(if (spending) R.string.fund_form_reason else R.string.fund_form_note),
            placeholder = if (spending) stringResource(R.string.fund_form_reason_hint) else null,
            containerColor = MaterialTheme.colorScheme.surface,
        )
        ProofPicker(
            photo = form.photo?.toUri(),
            uploading = form.uploading,
            enabled = !busy,
            label = stringResource(if (spending) R.string.fund_form_receipt else R.string.fund_form_proof),
            onPick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        )
        Note(
            stringResource(
                when {
                    spending -> R.string.fund_form_spend_note
                    fund.canManage -> R.string.fund_form_direct_note
                    else -> R.string.fund_form_pending_note
                },
            ),
        )
        error?.let { ExpenseErrorText(it) }
        SheetButtons(
            stringResource(if (spending) R.string.fund_form_spend_action else R.string.fund_form_contribute_action),
            enabled = form.canSend(fund.balance),
            busy = busy,
            onClose = model::closeSheet,
            onAction = model::send,
        )
    }
}

@Composable
private fun TargetSheet(target: String, busy: Boolean, error: UiText?, model: FundViewModel) {
    FundSheet(stringResource(R.string.fund_set_target), model::closeSheet) {
        RmTextField(
            value = target,
            onValueChange = model::setTarget,
            label = stringResource(R.string.fund_target_label),
            placeholder = "0",
            containerColor = MaterialTheme.colorScheme.surface,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            trailingContent = { Text("₫", color = RoomMateTheme.colors.textSecondary) },
        )
        target.toLongOrNull()?.let {
            Text(
                formatVnd(it),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Note(stringResource(R.string.fund_target_note))
        error?.let { ExpenseErrorText(it) }
        SheetButtons(stringResource(R.string.fund_target_save), true, busy, model::closeSheet, model::saveTarget)
    }
}

/** One entry with its photo; the reviewer confirms or rejects it, the contributor can cancel it. */
@Composable
private fun TransactionSheet(item: FundTransaction, state: FundState, model: FundViewModel) {
    var asking by remember(item.id) { mutableStateOf<FundAction?>(null) }
    FundSheet(item.title(), model::closeSheet) {
        MoneyText(item.signedAmount)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val who = when (item.kind) {
                FundKind.Contribute -> R.string.fund_detail_contributor
                FundKind.Spend -> R.string.fund_detail_spender
                FundKind.Refund -> R.string.fund_detail_refunded
            }
            Note(stringResource(who, item.member.displayName))
            if (item.recordedBy.memberId != item.member.memberId) {
                Note(stringResource(R.string.fund_detail_recorder, item.recordedBy.displayName))
            }
            Note(item.createdAt.fundTime())
            // A spending already shows its reason as the title.
            if (item.kind != FundKind.Spend) item.reason?.let { Note(stringResource(R.string.fund_detail_note, it)) }
            Text(
                stringResource(item.status.label),
                color = when (item.status) {
                    FundStatus.Confirmed -> RoomMateTheme.colors.success
                    FundStatus.Pending -> RoomMateTheme.colors.warning
                    FundStatus.Rejected -> MaterialTheme.colorScheme.error
                    FundStatus.Cancelled -> RoomMateTheme.colors.textSecondary
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (item.fileId != null) {
            val url = state.photoUrl
            when {
                url != null -> AsyncImage(
                    url,
                    stringResource(R.string.fund_detail_photo),
                    Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp).clip(RoundedCornerShape(14.dp)),
                    contentScale = ContentScale.Fit,
                )
                state.photoFailed -> Note(stringResource(R.string.fund_detail_photo_failed))
                else -> ExpenseLoading()
            }
        }
        state.sheetError?.let { ExpenseErrorText(it) }
        if (item.canReview) {
            RmButton(
                stringResource(R.string.fund_confirm),
                { model.act(FundAction.Confirm) },
                Modifier.fillMaxWidth(),
                loading = state.busy,
            )
            RmButton(
                stringResource(R.string.fund_reject),
                { asking = FundAction.Reject },
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Destructive,
                enabled = !state.busy,
            )
        }
        if (item.canCancel) {
            RmButton(
                stringResource(R.string.fund_cancel),
                { asking = FundAction.Cancel },
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Destructive,
                enabled = !state.busy,
            )
        }
    }
    asking?.let { action ->
        val rejecting = action == FundAction.Reject
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(if (rejecting) R.string.fund_reject_title else R.string.fund_cancel_title)) },
            text = {
                Text(stringResource(if (rejecting) R.string.fund_reject_body else R.string.fund_cancel_body, formatVnd(item.amount)))
            },
            confirmButton = {
                TextButton({
                    asking = null
                    model.act(action)
                }) { Text(stringResource(if (rejecting) R.string.fund_reject else R.string.fund_cancel)) }
            },
            dismissButton = { TextButton({ asking = null }) { Text(stringResource(R.string.fund_keep)) } },
        )
    }
}
