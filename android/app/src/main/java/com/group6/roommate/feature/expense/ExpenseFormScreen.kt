package com.group6.roommate.feature.expense

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.stay.DateDialog
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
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
    shoppingItemId: String? = null,
    prefillTitle: String? = null,
    prefillAmount: Long? = null,
    prefillPayerId: String? = null,
    model: ExpenseFormViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(roomId, expenseId, receiptFileId, shoppingItemId) {
        model.open(roomId, expenseId, receiptFileId, shoppingItemId, prefillTitle, prefillAmount, prefillPayerId)
    }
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
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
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

        AmountInput(
            text = state.amountText,
            amount = state.amount,
            enabled = enabled && !state.amountFromMeter && !state.fromShopping,
            note = when {
                state.amountFromMeter -> stringResource(R.string.expense_amount_from_meter)
                state.fromShopping -> stringResource(R.string.expense_from_shopping)
                else -> null
            },
            onChange = model::setAmount,
        )

        // Grouped card matching the design's white inset-grouped details section.
        val titleView = remember { BringIntoViewRequester() }
        LaunchedEffect(state.titleMissing) { if (state.titleMissing) titleView.bringIntoView() }
        RmListGroup {
            RmTextField(
                state.title,
                model::setTitle,
                stringResource(R.string.expense_title),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).bringIntoViewRequester(titleView),
                error = if (state.titleMissing) stringResource(R.string.expense_title_required) else null,
                enabled = enabled,
                placeholder = stringResource(R.string.expense_title_hint),
                containerColor = scheme.surface,
                grouped = true,
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.separator, thickness = 0.5.dp)
            PayerPickerRow(state.members, state.myMemberId, state.payerId, enabled && !state.fromShopping, model::setPayer)
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.separator, thickness = 0.5.dp)
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                ExpenseCategoryChips(state.category, enabled && !state.fromShopping, onSelect = model::setCategory)
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.separator, thickness = 0.5.dp)
            ExpenseFieldButton(
                text = "${stringResource(R.string.expense_spent_on)}: ${state.spentOn.format(expenseDate)}",
                enabled = enabled,
                trailingChevron = true,
            ) { pickingDate = true }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.separator, thickness = 0.5.dp)
            RmTextField(
                state.note,
                model::setNote,
                stringResource(R.string.expense_note),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                enabled = enabled,
                containerColor = scheme.surface,
                grouped = true,
            )
        }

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

/** The design's hero amount input: a large centered number with ₫. */
@Composable
internal fun AmountInput(text: String, amount: Long?, enabled: Boolean, note: String? = null, onChange: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val amountLabel = stringResource(R.string.expense_amount)
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(amountLabel, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicTextField(
                value = text,
                onValueChange = onChange,
                enabled = enabled,
                singleLine = true,
                modifier = Modifier.widthIn(min = 120.dp, max = 260.dp).semantics { contentDescription = amountLabel },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                cursorBrush = SolidColor(scheme.primary),
                textStyle = MaterialTheme.typography.displayLarge.copy(
                    fontSize = 42.sp,
                    lineHeight = 48.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.03f).em,
                    fontFeatureSettings = "tnum",
                    textAlign = TextAlign.Center,
                    color = scheme.onSurface.copy(alpha = if (enabled) 1f else 0.55f),
                ),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.Center) {
                        if (text.isEmpty()) {
                            Text(
                                "0",
                                style = MaterialTheme.typography.displayLarge.copy(
                                    fontSize = 42.sp,
                                    lineHeight = 48.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textSecondary.copy(alpha = 0.45f),
                                ),
                            )
                        }
                        inner()
                    }
                },
            )
            Text(
                "₫",
                modifier = Modifier.padding(bottom = 5.dp),
                color = colors.textSecondary,
                fontSize = 28.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        amount?.let {
            Text(formatVnd(it), color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (note != null) {
            Text(
                note,
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
internal fun PayerPickerRow(
    members: List<ExpenseRoomMember>,
    myMemberId: String?,
    payerId: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val payer = members.firstOrNull { it.id == payerId }
    val value = payer?.let { expenseMemberName(myMemberId, it) }.orEmpty()
    Box {
        ExpenseFieldButton(
            text = "${stringResource(R.string.expense_payer)}: $value",
            enabled = enabled,
            trailingChevron = true,
        ) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            members.forEach { member ->
                DropdownMenuItem(
                    text = { Text(expenseMemberName(myMemberId, member)) },
                    onClick = {
                        open = false
                        onPick(member.id)
                    },
                )
            }
        }
    }
}
