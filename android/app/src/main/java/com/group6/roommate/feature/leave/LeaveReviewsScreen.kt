package com.group6.roommate.feature.leave

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.ExpenseLoading
import com.group6.roommate.feature.expense.text
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme

/** Shown in the Room tab only while someone's request waits for this user. */
@Composable
internal fun LeaveReviewsRow(roomId: String, onOpen: () -> Unit, model: LeaveReviewsViewModel = hiltViewModel()) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(roomId) { model.listen(roomId) }
    val count = state.items?.size ?: 0
    if (count == 0) return
    RmListGroup(Modifier.padding(bottom = 16.dp)) {
        RmListRow(
            title = pluralStringResource(R.plurals.leave_reviews_row, count, count),
            leading = {
                Icon(
                    painterResource(R.drawable.ic_room_leave),
                    contentDescription = null,
                    Modifier.size(22.dp),
                    tint = RoomMateTheme.colors.warning,
                )
            },
            trailing = {
                Icon(
                    painterResource(R.drawable.ic_room_chevron),
                    contentDescription = null,
                    Modifier.size(16.dp),
                    tint = RoomMateTheme.colors.textSecondary,
                )
            },
            onClick = onOpen,
        )
    }
}

/** F6: approve or reject the people who want to leave. */
@Composable
internal fun LeaveReviewsScreen(
    roomId: String,
    onBecameOwner: () -> Unit,
    model: LeaveReviewsViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(roomId) { model.listen(roomId) }
    LaunchedEffect(state.becameOwner) { if (state.becameOwner) onBecameOwner() }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            state.done?.let {
                Text(
                    it.text(),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = RoomMateTheme.colors.success,
                )
            }
            state.error?.let {
                ExpenseErrorText(it)
                RmButton(stringResource(R.string.leave_retry), model::refresh, variant = RmButtonVariant.Link)
            }
            val items = state.items
            when {
                items == null -> if (state.error == null) ExpenseLoading()
                items.isEmpty() -> SecondaryText(stringResource(R.string.leave_reviews_empty))
                else -> items.forEach { request ->
                    ReviewCard(request, state.busy, model::startApproving, model::startRejecting)
                }
            }
        }
    }
    state.approving?.let { ApproveDialog(it, model::approve, model::dismiss) }
    state.rejecting?.let { RejectDialog(it, model::reject, model::dismiss) }
}

@Composable
private fun ReviewCard(
    request: LeaveRequest,
    busy: Boolean,
    onApprove: (LeaveRequest) -> Unit,
    onReject: (LeaveRequest) -> Unit,
) {
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MemberAvatar(request.member.displayName, avatarUrl = request.member.avatarUrl, size = 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.leave_review_title, request.member.displayName),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (request.successor != null) {
                        Text(
                            stringResource(R.string.leave_review_successor),
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            request.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (request.fundRefund > 0) {
                SecondaryText(stringResource(R.string.leave_review_refund, formatVnd(request.fundRefund)))
            }
            if (request.paidDeposit > 0) {
                val answer = when (request.depositReturned) {
                    true -> R.string.leave_review_deposit_returned
                    false -> R.string.leave_review_deposit_waiting
                    null -> R.string.leave_review_deposit_unknown
                }
                SecondaryText(stringResource(answer, formatVnd(request.paidDeposit)))
            }
            if (request.blockers.isNotEmpty()) {
                SecondaryText(stringResource(R.string.leave_review_blocked))
                Blockers(request.blockers)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RmButton(
                    stringResource(R.string.leave_reject),
                    { onReject(request) },
                    Modifier.weight(1f),
                    variant = RmButtonVariant.Destructive,
                    enabled = !busy,
                )
                RmButton(
                    stringResource(R.string.leave_approve),
                    { onApprove(request) },
                    Modifier.weight(1f),
                    enabled = request.blockers.isEmpty(),
                    loading = busy,
                )
            }
        }
    }
}

@Composable
private fun ApproveDialog(request: LeaveRequest, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val name = request.member.displayName
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.leave_approve_title, name)) },
        text = {
            Text(
                stringResource(
                    if (request.successor != null) R.string.leave_approve_owner_text else R.string.leave_approve_text,
                    name,
                ),
            )
        },
        confirmButton = { RmButton(stringResource(R.string.leave_approve), onConfirm) },
        dismissButton = { RmButton(stringResource(R.string.leave_back), onDismiss, variant = RmButtonVariant.Link) },
    )
}

@Composable
private fun RejectDialog(request: LeaveRequest, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    var showError by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.leave_reject_title, request.member.displayName)) },
        text = {
            RmTextField(
                reason,
                {
                    reason = it.take(LEAVE_NOTE_MAX)
                    showError = false
                },
                stringResource(R.string.leave_reject_reason),
                Modifier.fillMaxWidth(),
                error = if (showError) stringResource(R.string.leave_reject_required) else null,
            )
        },
        confirmButton = {
            RmButton(
                stringResource(R.string.leave_reject),
                { if (reason.isBlank()) showError = true else onConfirm(reason) },
                variant = RmButtonVariant.Destructive,
            )
        },
        dismissButton = { RmButton(stringResource(R.string.leave_back), onDismiss, variant = RmButtonVariant.Link) },
    )
}
