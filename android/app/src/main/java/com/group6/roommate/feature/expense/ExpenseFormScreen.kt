package com.group6.roommate.feature.expense

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.stay.DateDialog
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate

/** "Thêm khoản chi" ([expenseId] null) and "Sửa khoản chi". [onDone] leaves the screen after saving. */
@Composable
internal fun ExpenseFormScreen(
    roomId: String,
    expenseId: String?,
    onDone: () -> Unit,
    receiptFileId: String? = null,
    model: ExpenseFormViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(roomId, expenseId, receiptFileId) { model.open(roomId, expenseId, receiptFileId) }
    LaunchedEffect(model) {
        model.events.collect { event ->
            when (event) {
                is ExpenseFormEvent.Saved -> {
                    val text = if (event.created) R.string.expense_saved else R.string.expense_updated
                    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                    onDone()
                }
            }
        }
    }

    RoomPageColumn {
        when {
            state.loading -> ExpenseLoading()
            state.loadError != null -> {
                ExpenseErrorText(expenseError(state.loadError!!))
                RmButton(stringResource(R.string.expense_retry), model::load, variant = RmButtonVariant.Link)
            }
            else -> ExpenseForm(state, model)
        }
    }
}

@Composable
private fun ExpenseForm(state: ExpenseFormState, model: ExpenseFormViewModel) {
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val enabled = !state.saving
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (state.receiptFileId != null) {
            RmCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpenseFieldLabel(R.string.expense_receipt_attached)
                    state.receiptPhotoUrl?.let { url ->
                        AsyncImage(
                            model = url,
                            contentDescription = stringResource(R.string.expense_receipt_image),
                            modifier = Modifier.fillMaxWidth().aspectRatio(1.6f).clip(MaterialTheme.shapes.small),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
        }

        RmTextField(
            state.amountText,
            model::setAmount,
            stringResource(R.string.expense_amount),
            Modifier.fillMaxWidth(),
            enabled = enabled && !state.amountFromMeter,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            containerColor = MaterialTheme.colorScheme.surface,
            trailingContent = { Text("₫", color = RoomMateTheme.colors.textSecondary) },
        )
        state.amount?.let {
            Text(formatVnd(it), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (state.amountFromMeter) {
            Text(
                stringResource(R.string.expense_amount_from_meter),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        // Save sits at the bottom of a long form, so a missing title scrolls back up to its error.
        val titleView = remember { BringIntoViewRequester() }
        LaunchedEffect(state.titleMissing) { if (state.titleMissing) titleView.bringIntoView() }
        RmTextField(
            state.title,
            model::setTitle,
            stringResource(R.string.expense_title),
            Modifier.fillMaxWidth().bringIntoViewRequester(titleView),
            error = if (state.titleMissing) stringResource(R.string.expense_title_required) else null,
            enabled = enabled,
            placeholder = stringResource(R.string.expense_title_hint),
            containerColor = MaterialTheme.colorScheme.surface,
        )
        PayerPicker(state, enabled, model::setPayer)

        ExpenseCategoryChips(state.category, enabled, onSelect = model::setCategory)

        ExpenseFieldLabel(R.string.expense_spent_on)
        ExpenseFieldButton(state.spentOn.format(expenseDate), enabled) { pickingDate = true }

        RmTextField(
            state.note,
            model::setNote,
            stringResource(R.string.expense_note),
            Modifier.fillMaxWidth(),
            enabled = enabled,
            containerColor = MaterialTheme.colorScheme.surface,
        )

        SplitEditorSection(
            members = state.members,
            myMemberId = state.myMemberId,
            draft = state.draft,
            shares = state.shares,
            status = state.status,
            splitOk = state.splitOk,
            previewing = state.previewing,
            enabled = enabled,
            onMode = model::setMode,
            onToggleMember = model::toggleMember,
            onPercent = model::setPercent,
            onFixed = model::setFixed,
            onStep = model::step,
            onShiftMonth = model::shiftMonth,
        )

        state.saveError?.let { ExpenseErrorText(it) }
        RmButton(
            stringResource(R.string.expense_save),
            model::save,
            Modifier.fillMaxWidth(),
            enabled = state.canSave,
            loading = state.saving,
        )
    }

    if (pickingDate) {
        DateDialog(
            initial = state.spentOn,
            latest = LocalDate.now(RoomZone),
            onDismiss = { pickingDate = false },
        ) {
            pickingDate = false
            model.setSpentOn(it)
        }
    }
}

@Composable
private fun PayerPicker(state: ExpenseFormState, enabled: Boolean, onPick: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    ExpenseFieldLabel(R.string.expense_payer)
    Box {
        val payer = state.members.firstOrNull { it.id == state.payerId }
        ExpenseFieldButton(payer?.let { expenseMemberName(state.myMemberId, it) }.orEmpty(), enabled) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            state.members.forEach { member ->
                DropdownMenuItem(
                    text = { Text(expenseMemberName(state.myMemberId, member)) },
                    onClick = {
                        open = false
                        onPick(member.id)
                    },
                )
            }
        }
    }
}
