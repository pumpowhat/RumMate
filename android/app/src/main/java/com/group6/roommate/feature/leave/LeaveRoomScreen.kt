package com.group6.roommate.feature.leave

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.ExpenseLoading
import com.group6.roommate.feature.expense.ExpenseSectionLabel
import com.group6.roommate.feature.expense.shortDate
import com.group6.roommate.feature.room.joinedDateFormat
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmMascot
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.components.RumMood
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant

/** F6: what is left to settle, who takes over, and the request to leave. */
@Composable
internal fun LeaveRoomScreen(
    roomId: String,
    open: (RmRoutes.Feature) -> Unit,
    onLeft: () -> Unit,
    model: LeaveViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(roomId) { model.listen(roomId) }
    LaunchedEffect(state.left) { if (state.left) onLeft() }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            state.error?.let {
                ExpenseErrorText(it)
                RmButton(stringResource(R.string.leave_retry), model::refresh, variant = RmButtonVariant.Link)
            }
            val preview = state.preview
            if (preview == null) {
                if (state.error == null) ExpenseLoading()
                return@Column
            }
            val pending = preview.pendingRequest
            Header(preview)
            if (pending != null) {
                PendingCard(pending, state.busy, model::ask)
            } else {
                preview.request?.let { RejectedCard(it) }
            }
            Checklist(preview, open)
            if (pending == null) {
                if (preview.needsSuccessor) SuccessorPicker(preview, state.pickedId, model::pick)
                if (preview.paidDeposit > 0) DepositQuestion(preview.paidDeposit, state.depositReturned, model::answerDeposit)
                if (preview.willArchive) SecondaryText(stringResource(R.string.leave_archive_hint), Modifier.padding(horizontal = 4.dp))
                RmTextField(
                    state.note,
                    model::setNote,
                    stringResource(R.string.leave_note),
                    Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                    placeholder = stringResource(R.string.leave_note_hint),
                    containerColor = MaterialTheme.colorScheme.surface,
                    singleLine = false,
                    maxLines = 4,
                )
                val asksDeposit = preview.awaitsDepositAnswer(state.depositReturned)
                RmButton(
                    stringResource(
                        when {
                            !preview.canSubmit -> R.string.leave_submit_blocked
                            asksDeposit -> R.string.leave_submit_deposit
                            else -> R.string.leave_submit
                        },
                    ),
                    { model.ask(LeaveConfirm.Submit) },
                    Modifier.fillMaxWidth(),
                    enabled = preview.canSubmit && !asksDeposit,
                    loading = state.busy,
                )
            }
            state.confirm?.let {
                ConfirmDialog(it, preview, state.pickedId, state.depositReturned, model::confirm, model::dismiss)
            }
        }
    }
}

@Composable
private fun Header(preview: LeavePreview) {
    val mood = when {
        preview.pendingRequest != null -> RumMood.Done
        preview.blockers.isEmpty() -> RumMood.Hello
        else -> RumMood.Debt
    }
    RmCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            RmMascot(mood, size = 72.dp)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.leave_header), style = MaterialTheme.typography.titleMedium)
                SecondaryText(stringResource(R.string.leave_progress, preview.doneSteps, LEAVE_STEPS))
            }
        }
    }
}

@Composable
private fun PendingCard(request: LeaveRequest, busy: Boolean, ask: (LeaveConfirm) -> Unit) {
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.leave_sent), style = MaterialTheme.typography.titleMedium)
            val reviewer = request.reviewer
            SecondaryText(
                when {
                    request.canReview -> stringResource(R.string.leave_sent_archive)
                    reviewer == null -> stringResource(R.string.leave_blocker_successor)
                    else -> stringResource(R.string.leave_sent_reviewer, reviewer.displayName)
                },
            )
            if (request.paidDeposit > 0 && request.depositReturned != true) {
                SecondaryText(stringResource(R.string.leave_deposit_reminder, formatVnd(request.paidDeposit)))
            }
            Blockers(request.blockers)
            if (request.canReview) {
                RmButton(
                    stringResource(R.string.leave_archive),
                    { ask(LeaveConfirm.Archive) },
                    Modifier.fillMaxWidth(),
                    enabled = request.blockers.isEmpty(),
                    loading = busy,
                )
            }
            RmButton(
                stringResource(R.string.leave_withdraw),
                { ask(LeaveConfirm.Cancel) },
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Destructive,
                loading = busy && !request.canReview,
            )
        }
    }
}

@Composable
private fun RejectedCard(request: LeaveRequest) {
    RmCard(Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.leave_rejected, request.reviewer?.displayName.orEmpty()),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(request.rejectReason.orEmpty(), style = MaterialTheme.typography.bodyMedium)
    }
}

/** What still blocks an approval, one line each. */
@Composable
internal fun Blockers(blockers: List<LeaveBlocker>) {
    if (blockers.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        blockers.forEach {
            Text(
                "• ${stringResource(it.label)}",
                color = RoomMateTheme.colors.warning,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Checklist(preview: LeavePreview, open: (RmRoutes.Feature) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExpenseSectionLabel(R.string.leave_checklist)
        RmListGroup {
            BalanceRow(preview, open)
            CheckRow(
                stringResource(R.string.leave_loans),
                if (preview.loans.isEmpty()) {
                    stringResource(R.string.leave_loans_none)
                } else {
                    preview.loans.map { loan ->
                        when {
                            !loan.borrowed -> stringResource(R.string.leave_loan_lent, loan.assetName, loan.otherName.orEmpty())
                            loan.otherName == null -> stringResource(R.string.leave_loan_shared, loan.assetName)
                            else -> stringResource(R.string.leave_loan_borrowed, loan.assetName, loan.otherName)
                        }
                    }.joinToString("\n")
                },
                done = LeaveBlocker.Loans !in preview.blockers,
            )
            CheckRow(
                stringResource(R.string.leave_chores),
                if (preview.openChores == 0) {
                    stringResource(R.string.leave_chores_none)
                } else {
                    pluralStringResource(R.plurals.leave_chores_open, preview.openChores, preview.openChores)
                },
            )
            CheckRow(
                stringResource(R.string.leave_fund),
                when {
                    preview.pendingContributions > 0 -> stringResource(R.string.leave_blocker_contributions)
                    preview.fundRefund > 0 -> stringResource(R.string.leave_fund_refund)
                    else -> stringResource(R.string.leave_fund_none)
                },
                done = preview.pendingContributions == 0,
                trailing = if (preview.fundRefund > 0) {
                    {
                        Text(
                            formatVnd(preview.fundRefund, showPositiveSign = true),
                            color = RoomMateTheme.colors.success,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                } else {
                    null
                },
                divider = false,
            )
        }
        if (preview.ownAssets.isNotEmpty()) {
            SecondaryText(stringResource(R.string.leave_own_assets, preview.ownAssets.joinToString()), Modifier.padding(horizontal = 4.dp))
        }
        if (preview.pausedCharges.isNotEmpty()) {
            SecondaryText(stringResource(R.string.leave_paused_charges, preview.pausedCharges.joinToString()), Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun BalanceRow(preview: LeavePreview, open: (RmRoutes.Feature) -> Unit) {
    val step = preview.balanceStep
    val transfer = preview.transfers.singleOrNull()
    val subtitle = when (step) {
        BalanceStep.Settled -> stringResource(R.string.leave_balance_settled)
        BalanceStep.Waiting ->
            pluralStringResource(R.plurals.leave_balance_waiting, preview.pendingPayments, preview.pendingPayments)
        BalanceStep.Owes ->
            transfer?.let { stringResource(R.string.leave_balance_owes, it.to.displayName, formatVnd(it.amount)) }
                ?: stringResource(R.string.leave_balance_owes_many, formatVnd(-preview.expectedNet))
        BalanceStep.IsOwed ->
            transfer?.let { stringResource(R.string.leave_balance_owed, it.from.displayName, formatVnd(it.amount)) }
                ?: stringResource(R.string.leave_balance_owed_many, formatVnd(preview.expectedNet))
    }
    CheckRow(
        stringResource(R.string.leave_balance),
        subtitle,
        done = step == BalanceStep.Settled || step == BalanceStep.Waiting,
        trailing = when (step) {
            BalanceStep.Settled -> null
            // A payment is already on its way: another one from here could pay twice.
            BalanceStep.Owes -> if (transfer != null && preview.pendingPayments == 0) {
                {
                    RowAction(R.string.leave_balance_pay) {
                        open(RmRoutes.PayMember(transfer.to.memberId, transfer.to.displayName, transfer.amount))
                    }
                }
            } else {
                { RowAction(R.string.leave_balance_view) { open(RmRoutes.SettleUp) } }
            }
            BalanceStep.Waiting -> ({ RowAction(R.string.leave_balance_view) { open(RmRoutes.Payment) } })
            BalanceStep.IsOwed -> ({ RowAction(R.string.leave_balance_view) { open(RmRoutes.SettleUp) } })
        },
    )
}

@Composable
private fun RowAction(label: Int, onClick: () -> Unit) =
    RmButton(stringResource(label), onClick, variant = RmButtonVariant.Link)

@Composable
private fun CheckRow(
    title: String,
    subtitle: String,
    done: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    divider: Boolean = true,
) {
    RmListRow(
        title = title,
        subtitle = subtitle,
        leading = {
            Icon(
                painterResource(if (done) R.drawable.ic_check else R.drawable.ic_alert),
                contentDescription = stringResource(if (done) R.string.leave_step_done else R.string.leave_step_todo),
                Modifier.size(22.dp),
                tint = if (done) RoomMateTheme.colors.success else RoomMateTheme.colors.warning,
            )
        },
        trailing = trailing,
        showDivider = divider,
    )
}

@Composable
private fun SuccessorPicker(preview: LeavePreview, pickedId: String?, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExpenseSectionLabel(R.string.leave_successor)
        if (preview.successors.isEmpty()) {
            Text(
                stringResource(R.string.leave_blocker_successor),
                Modifier.padding(horizontal = 4.dp),
                color = MaterialTheme.colorScheme.error,
            )
            return@Column
        }
        val selected = preview.successorFor(pickedId)?.memberId
        RmListGroup(Modifier.selectableGroup()) {
            preview.successors.forEachIndexed { index, member ->
                val joined = runCatching { joinedDateFormat.format(Instant.parse(member.joinedAt)) }.getOrDefault("")
                RmListRow(
                    title = member.displayName,
                    modifier = Modifier.selectable(
                        selected = member.memberId == selected,
                        role = Role.RadioButton,
                        onClick = { onPick(member.memberId) },
                    ),
                    subtitle = when {
                        member.awayUntil != null -> stringResource(R.string.leave_successor_away, member.awayUntil.shortDate())
                        index == 0 -> stringResource(R.string.leave_successor_suggested)
                        else -> stringResource(R.string.leave_successor_since, joined)
                    },
                    leading = { MemberAvatar(member.displayName, avatarUrl = member.avatarUrl, size = 36.dp) },
                    trailing = { RadioButton(selected = member.memberId == selected, onClick = null) },
                    showDivider = index < preview.successors.lastIndex,
                )
            }
        }
        SecondaryText(stringResource(R.string.leave_successor_hint), Modifier.padding(horizontal = 4.dp))
    }
}

/** F26: a reminder, not a check. Either answer lets the member go. */
@Composable
private fun DepositQuestion(amount: Long, returned: Boolean?, onAnswer: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExpenseSectionLabel(R.string.leave_deposit)
        SecondaryText(stringResource(R.string.leave_deposit_question, formatVnd(amount)), Modifier.padding(horizontal = 4.dp))
        RmListGroup(Modifier.selectableGroup()) {
            listOf(true to R.string.leave_deposit_returned, false to R.string.leave_deposit_waiting)
                .forEachIndexed { index, (answer, label) ->
                    RmListRow(
                        title = stringResource(label),
                        modifier = Modifier.selectable(
                            selected = returned == answer,
                            role = Role.RadioButton,
                            onClick = { onAnswer(answer) },
                        ),
                        trailing = { RadioButton(selected = returned == answer, onClick = null) },
                        showDivider = index == 0,
                    )
                }
        }
    }
}

@Composable
private fun ConfirmDialog(
    confirm: LeaveConfirm,
    preview: LeavePreview,
    pickedId: String?,
    depositReturned: Boolean?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val successor = preview.successorFor(pickedId)
    val (title, text, action) = when (confirm) {
        LeaveConfirm.Submit -> Triple(
            stringResource(R.string.leave_confirm_title),
            when {
                successor != null -> stringResource(R.string.leave_confirm_owner, successor.displayName)
                preview.willArchive -> stringResource(R.string.leave_archive_hint)
                else -> stringResource(R.string.leave_confirm_member)
            },
            stringResource(R.string.leave_confirm_send),
        )
        LeaveConfirm.Cancel -> Triple(
            stringResource(R.string.leave_withdraw_title),
            stringResource(R.string.leave_withdraw_text),
            stringResource(R.string.leave_withdraw),
        )
        LeaveConfirm.Archive -> Triple(
            stringResource(R.string.leave_archive_title),
            stringResource(R.string.leave_archive_text),
            stringResource(R.string.leave_archive),
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            val reminder = if (confirm == LeaveConfirm.Submit && preview.paidDeposit > 0 && depositReturned == false) {
                "\n\n" + stringResource(R.string.leave_deposit_reminder, formatVnd(preview.paidDeposit))
            } else {
                ""
            }
            Text(text + reminder)
        },
        confirmButton = { RmButton(action, onConfirm, variant = RmButtonVariant.Destructive) },
        dismissButton = { RmButton(stringResource(R.string.leave_back), onDismiss, variant = RmButtonVariant.Link) },
    )
}

@Composable
internal fun SecondaryText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier,
        color = RoomMateTheme.colors.textSecondary,
        style = MaterialTheme.typography.bodySmall,
    )
}
