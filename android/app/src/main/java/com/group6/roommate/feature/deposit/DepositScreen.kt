package com.group6.roommate.feature.deposit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.ExpenseLoading
import com.group6.roommate.feature.expense.ExpenseSectionLabel
import com.group6.roommate.feature.expense.text
import com.group6.roommate.feature.room.joinedDateFormat
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmStatus
import com.group6.roommate.ui.components.StatusChip
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant

/** F26 "Tiền cọc": the default for new members, my own deposit, and everyone's. */
@Composable
internal fun DepositScreen(roomId: String, model: DepositViewModel = hiltViewModel()) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(roomId) { model.listen(roomId) }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            state.done?.let {
                Text(
                    it.text(),
                    Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = RoomMateTheme.colors.success,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            state.error?.let {
                ExpenseErrorText(it)
                RmButton(stringResource(R.string.deposit_retry), model::refresh, variant = RmButtonVariant.Link)
            }
            val page = state.page
            if (page == null) {
                if (state.error == null) ExpenseLoading()
                return@Column
            }
            if (page.canManage) {
                DefaultCard(page.defaultAmount, model::editDefault)
            } else {
                page.mine?.takeIf { it.status != null }?.let { MyDepositCard(it, state.busy, model::startPaying, model::withdraw) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExpenseSectionLabel(R.string.deposit_members)
                RmListGroup {
                    page.members.forEachIndexed { index, member ->
                        MemberRow(
                            member,
                            mine = member.memberId == page.myMemberId,
                            divider = index < page.members.lastIndex,
                            onClick = if (page.canManage || member.proofFileId != null) {
                                { model.openMember(member) }
                            } else {
                                null
                            },
                        )
                    }
                }
                DepositNote(stringResource(if (page.canManage) R.string.deposit_owner_hint else R.string.deposit_hint))
            }
            DepositSheets(state, model)
        }
    }
}

@Composable
private fun DefaultCard(amount: Long, onEdit: () -> Unit) {
    RmCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DepositNote(stringResource(R.string.deposit_default))
                Text(
                    if (amount > 0) formatVnd(amount) else stringResource(R.string.deposit_default_none),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            RmButton(stringResource(R.string.deposit_edit), onEdit, variant = RmButtonVariant.Secondary)
        }
    }
}

@Composable
private fun MyDepositCard(deposit: MemberDeposit, busy: Boolean, onPay: () -> Unit, onWithdraw: () -> Unit) {
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DepositNote(stringResource(R.string.deposit_mine))
                    Text(
                        formatVnd(deposit.amount),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                DepositChip(deposit.status)
            }
            when (deposit.status) {
                DepositStatus.Unpaid -> {
                    deposit.rejectReason?.let {
                        Text(
                            stringResource(R.string.deposit_rejected, it),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    RmButton(stringResource(R.string.deposit_pay), onPay, Modifier.fillMaxWidth(), enabled = !busy)
                }
                DepositStatus.Pending -> {
                    DepositNote(stringResource(R.string.deposit_waiting))
                    RmButton(
                        stringResource(R.string.deposit_withdraw),
                        onWithdraw,
                        Modifier.fillMaxWidth(),
                        variant = RmButtonVariant.Link,
                        loading = busy,
                    )
                }
                DepositStatus.Paid -> DepositNote(stringResource(R.string.deposit_paid_hint))
                null -> Unit
            }
        }
    }
}

@Composable
private fun MemberRow(member: MemberDeposit, mine: Boolean, divider: Boolean, onClick: (() -> Unit)?) {
    RmListRow(
        title = if (mine) stringResource(R.string.deposit_you, member.displayName) else member.displayName,
        subtitle = member.summary(),
        leading = { MemberAvatar(member.displayName, avatarUrl = member.avatarUrl, size = 36.dp) },
        trailing = { DepositChip(member.status) },
        onClick = onClick,
        showDivider = divider,
    )
}

@Composable
private fun MemberDeposit.summary(): String {
    if (status == null) return stringResource(R.string.deposit_none)
    val date = paidAt?.let { runCatching { joinedDateFormat.format(Instant.parse(it)) }.getOrNull() }
    return if (date == null) formatVnd(amount) else stringResource(R.string.deposit_paid_on, formatVnd(amount), date)
}

@Composable
internal fun DepositChip(status: DepositStatus?) {
    when (status) {
        DepositStatus.Unpaid -> StatusChip(RmStatus.DepositUnpaid)
        DepositStatus.Pending -> StatusChip(RmStatus.DepositPending)
        DepositStatus.Paid -> StatusChip(RmStatus.DepositPaid)
        null -> Unit
    }
}

@Composable
internal fun DepositNote(text: String) {
    Text(text, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
}
