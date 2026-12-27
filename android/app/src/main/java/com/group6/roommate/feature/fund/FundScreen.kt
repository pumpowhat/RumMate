package com.group6.roommate.feature.fund

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.charge.ChargesSection
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.ExpenseLoading
import com.group6.roommate.feature.expense.ExpenseSectionLabel
import com.group6.roommate.feature.expense.text
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant
import java.time.format.DateTimeFormatter

/** "Định kỳ & quỹ": the recurring charges (F14) and the shared fund (F18) side by side. */
@Composable
internal fun RecurringAndFundScreen(roomId: String, showFund: Boolean, open: (RmRoutes.Feature) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(if (showFund) 1 else 0) }
    RoomPageColumn {
        RmSegmented(
            listOf(stringResource(R.string.fund_tab_recurring), stringResource(R.string.fund_tab_fund)),
            tab,
            { tab = it },
            Modifier.padding(bottom = 16.dp),
        )
        if (tab == 0) ChargesSection(roomId, open) else FundSection(roomId)
    }
}

@Composable
private fun FundSection(roomId: String, model: FundViewModel = hiltViewModel()) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(roomId) { model.listen(roomId) }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val fund = state.fund
        state.error?.let {
            ExpenseErrorText(it)
            RmButton(stringResource(R.string.expense_retry), model::refresh, variant = RmButtonVariant.Link)
        }
        if (fund == null) {
            if (state.error == null) ExpenseLoading()
            return@Column
        }
        // Above the card, so it shows without scrolling when a sheet closes.
        state.done?.let {
            Text(
                it.text(),
                Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = RoomMateTheme.colors.success,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        FundCard(fund, onContribute = model::startContributing, onSpend = model::startSpending, onTarget = model::startTarget)
        if (fund.canApprove && fund.pendingCount > 0 && state.filter != FundFilter.Pending) {
            PendingBanner(fund.pendingCount) { model.select(FundFilter.Pending) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ExpenseSectionLabel(R.string.fund_history)
            Filters(state.filter, model::select)
            val items = state.items
            when {
                items == null -> if (state.error == null) ExpenseLoading()
                items.isEmpty() -> Text(
                    stringResource(if (state.filter == FundFilter.All) R.string.fund_empty else R.string.fund_empty_filter),
                    Modifier.padding(4.dp),
                    color = RoomMateTheme.colors.textSecondary,
                )
                else -> RmListGroup {
                    items.forEachIndexed { index, item ->
                        TransactionRow(item, divider = index < items.lastIndex) { model.show(item) }
                    }
                }
            }
            if (state.nextCursor != null) {
                RmButton(
                    stringResource(R.string.fund_more),
                    model::loadMore,
                    Modifier.fillMaxWidth(),
                    variant = RmButtonVariant.Link,
                    loading = state.loadingMore,
                )
            }
        }
        FundSheets(state, fund, model)
    }
}

@Composable
private fun FundCard(fund: Fund, onContribute: () -> Unit, onSpend: () -> Unit, onTarget: () -> Unit) {
    val colors = RoomMateTheme.colors
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.fund_balance), color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                Text(
                    formatVnd(fund.balance),
                    style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                )
                val target = if (fund.monthlyContribution > 0) {
                    stringResource(R.string.fund_target, formatVnd(fund.monthlyContribution))
                } else {
                    stringResource(R.string.fund_no_target)
                }
                Text(
                    "$target · ${stringResource(R.string.fund_keeper, fund.keepers().joinToString())}",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            // Up to four members share the width, as in the design; more of them scroll.
            val scrolls = fund.members.size > 4
            Row(
                if (scrolls) Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                fund.members.forEach { member ->
                    Contributor(
                        member,
                        mine = member.memberId == fund.myMemberId,
                        modifier = if (scrolls) Modifier.width(80.dp) else Modifier.weight(1f),
                    )
                }
            }
            val button = fund.contributeButton()
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RmButton(button.text(), onContribute, Modifier.weight(1f).fillMaxHeight(), enabled = button.enabled)
                if (fund.canManage) {
                    RmButton(
                        stringResource(R.string.fund_spend),
                        onSpend,
                        Modifier.weight(1f).fillMaxHeight(),
                        variant = RmButtonVariant.Secondary,
                        enabled = fund.balance > 0,
                    )
                }
            }
            if (fund.canManage) {
                RmButton(
                    stringResource(R.string.fund_set_target),
                    onTarget,
                    Modifier.fillMaxWidth(),
                    variant = RmButtonVariant.Link,
                )
            }
        }
    }
}

@Composable
private fun ContributeButton.text(): String = when (kind) {
    ContributeButton.Kind.Amount -> stringResource(R.string.fund_contribute_amount, formatVnd(amount))
    ContributeButton.Kind.More -> stringResource(R.string.fund_contribute_more, formatVnd(amount))
    ContributeButton.Kind.Open -> stringResource(R.string.fund_contribute)
    ContributeButton.Kind.Waiting -> stringResource(R.string.fund_contribute_waiting)
    ContributeButton.Kind.Done -> stringResource(R.string.fund_contribute_done)
}

@Composable
private fun Contributor(member: FundContributor, mine: Boolean, modifier: Modifier) {
    val colors = RoomMateTheme.colors
    val paid = member.status == ContributionStatus.Paid
    val color = if (paid) colors.success else colors.warning
    Column(
        modifier.background(colors.input, RoundedCornerShape(12.dp)).padding(horizontal = 2.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            MemberAvatar(member.displayName, avatarUrl = member.avatarUrl, size = 32.dp)
            Box(
                Modifier.offset(x = 3.dp, y = 3.dp).size(16.dp)
                    .background(if (paid) colors.success else colors.textSecondary, CircleShape)
                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (paid) {
                    Icon(painterResource(R.drawable.ic_check), contentDescription = null, Modifier.size(9.dp), tint = Color.White)
                }
            }
        }
        Text(
            if (mine) stringResource(R.string.fund_you) else member.displayName,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(
                when (member.status) {
                    ContributionStatus.Paid -> R.string.fund_status_paid
                    ContributionStatus.Pending -> R.string.fund_status_pending
                    ContributionStatus.Partial -> R.string.fund_status_partial
                    ContributionStatus.Unpaid -> R.string.fund_status_unpaid
                },
            ),
            color = color,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 15.sp),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PendingBanner(count: Int, onClick: () -> Unit) {
    val warning = RoomMateTheme.colors.warning
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = warning.copy(alpha = if (RoomMateTheme.colors.isDark) 0.18f else 0.12f),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(painterResource(R.drawable.ic_clock), contentDescription = null, Modifier.size(20.dp), tint = warning)
            Text(
                pluralStringResource(R.plurals.fund_pending_banner, count, count),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(stringResource(R.string.fund_pending_view), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Filters(selected: FundFilter, onSelect: (FundFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FundFilter.entries.forEach { filter ->
            val label = when (filter) {
                FundFilter.All -> R.string.fund_filter_all
                FundFilter.In -> R.string.fund_filter_in
                FundFilter.Out -> R.string.fund_filter_out
                FundFilter.Pending -> R.string.fund_filter_pending
            }
            FilterChip(selected == filter, { onSelect(filter) }, { Text(stringResource(label)) })
        }
    }
}

@Composable
private fun TransactionRow(item: FundTransaction, divider: Boolean, onClick: () -> Unit) {
    val colors = RoomMateTheme.colors
    val incoming = item.kind == FundKind.Contribute
    val counted = item.status == FundStatus.Confirmed
    val color = when {
        !counted -> colors.textSecondary
        incoming -> colors.success
        else -> colors.warning
    }
    RmListRow(
        title = item.title(),
        subtitle = item.subtitle(),
        leading = {
            Box(
                Modifier.size(34.dp).background(color.copy(alpha = if (colors.isDark) 0.18f else 0.12f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(if (incoming) R.drawable.ic_coin else R.drawable.ic_arrow_up),
                    contentDescription = null,
                    Modifier.size(17.dp),
                    tint = color,
                )
            }
        },
        trailing = {
            val dropped = item.status == FundStatus.Rejected || item.status == FundStatus.Cancelled
            Text(
                formatVnd(item.signedAmount, showPositiveSign = true),
                color = color,
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                textDecoration = if (dropped) TextDecoration.LineThrough else null,
            )
        },
        onClick = onClick,
        showDivider = divider,
    )
}

/** "Bình góp quỹ T12", the reason of a spending, or "Hoàn quỹ cho Bình". */
@Composable
internal fun FundTransaction.title(): String = when (kind) {
    FundKind.Contribute -> stringResource(R.string.fund_row_in, member.displayName, periodMonth?.fundMonth().orEmpty()).trim()
    FundKind.Spend -> reason.orEmpty()
    FundKind.Refund -> stringResource(R.string.fund_row_refund, member.displayName)
}

@Composable
private fun FundTransaction.subtitle(): String = listOfNotNull(
    if (kind == FundKind.Spend) stringResource(R.string.fund_row_spender, member.displayName) else null,
    createdAt.fundDay(),
    if (kind == FundKind.Spend && fileId != null) stringResource(R.string.fund_row_receipt) else null,
    if (status == FundStatus.Confirmed) null else stringResource(status.label),
).joinToString(" · ")

internal val FundStatus.label: Int
    get() = when (this) {
        FundStatus.Pending -> R.string.fund_state_pending
        FundStatus.Confirmed -> R.string.fund_state_confirmed
        FundStatus.Rejected -> R.string.fund_state_rejected
        FundStatus.Cancelled -> R.string.fund_state_cancelled
    }

private val dayFormat = DateTimeFormatter.ofPattern("dd/MM").withZone(RoomZone)
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm · dd/MM/yyyy").withZone(RoomZone)

private fun String.fundDay(): String = runCatching { dayFormat.format(Instant.parse(this)) }.getOrDefault(this)

internal fun String.fundTime(): String = runCatching { timeFormat.format(Instant.parse(this)) }.getOrDefault(this)
