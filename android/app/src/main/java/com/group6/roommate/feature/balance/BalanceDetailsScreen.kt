package com.group6.roommate.feature.balance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import com.group6.roommate.feature.expense.shortDate
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmMascot
import com.group6.roommate.ui.components.RumMood
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme

/** F16 drill-down: the expenses and payments that make up one member's balance. */
@Composable
internal fun BalanceDetailsScreen(
    roomId: String,
    memberId: String,
    name: String,
    onExpense: (expenseId: String) -> Unit,
    model: BalanceDetailsViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId, memberId) { model.refresh(roomId, memberId) }
    val items = state.items

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.balance_details_intro, name),
                Modifier.padding(horizontal = 4.dp),
                color = RoomMateTheme.colors.textSecondary,
            )
            when {
                items == null && state.error == null ->
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                items == null -> Unit
                items.isEmpty() -> Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Text(stringResource(R.string.balance_details_empty), Modifier.padding(16.dp))
                }
                else -> RmListGroup {
                    items.forEachIndexed { index, entry ->
                        EntryRow(entry, showDivider = index < items.lastIndex) {
                            if (entry.kind == BalanceEntryKind.Expense) onExpense(entry.id)
                        }
                    }
                }
            }
            state.error?.let { error ->
                Text(
                    stringResource(error),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                RmButton(stringResource(R.string.balance_retry), model::retry, variant = RmButtonVariant.Link)
            }
            if (state.nextCursor != null && state.error == null) {
                RmButton(
                    stringResource(R.string.balance_load_more),
                    model::loadMore,
                    Modifier.fillMaxWidth(),
                    variant = RmButtonVariant.Link,
                    loading = state.loadingMore,
                )
            }
        }
    }
}

@Composable
private fun EntryRow(entry: BalanceEntry, showDivider: Boolean, onClick: () -> Unit) {
    val title = when {
        entry.kind == BalanceEntryKind.Expense -> entry.title
        entry.effect > 0 -> stringResource(R.string.balance_entry_sent, entry.title)
        else -> stringResource(R.string.balance_entry_received, entry.title)
    }
    val detail = when {
        entry.kind == BalanceEntryKind.Payment -> stringResource(R.string.balance_entry_payment)
        entry.paidByMember -> stringResource(R.string.balance_entry_paid, formatVnd(entry.amount))
        else -> stringResource(R.string.balance_entry_total, formatVnd(entry.amount))
    }
    RmListRow(
        title = title,
        subtitle = "${entry.date.shortDate()} · $detail",
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatVnd(entry.effect, showPositiveSign = true),
                    color = balanceColor(entry.effect),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        onClick = if (entry.kind == BalanceEntryKind.Expense) onClick else null,
        showDivider = showDivider,
    )
}

/** The "Số dư của bạn" hero card at the top of the Chi tiêu tab, with Rum mascot and primary actions. */
@Composable
internal fun MyBalanceCard(
    roomId: String,
    onSettle: (() -> Unit)? = null,
    onAddExpense: (() -> Unit)? = null,
    model: MyBalanceViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    // Runs each time the tab comes back into view, so a new expense is reflected.
    LaunchedEffect(roomId) { model.refresh(roomId) }
    val net = state.net
    val mood = when {
        net == null -> RumMood.Hello
        net < 0 -> RumMood.Debt
        net > 0 -> RumMood.Hello
        else -> RumMood.Settled
    }
    val elevation = if (RoomMateTheme.colors.isDark) 0.dp else 2.dp
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), shadowElevation = elevation) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.balance_hero_mine),
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        if (net == null) "—" else formatVnd(net, showPositiveSign = true),
                        color = if (net == null) RoomMateTheme.colors.textSecondary else balanceColor(net),
                        style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                    )
                    val caption = when {
                        net == null && state.failed -> stringResource(R.string.balance_error_network_short)
                        net == null -> null
                        net < 0 -> stringResource(R.string.balance_caption_owe)
                        net > 0 -> stringResource(R.string.balance_caption_owed)
                        else -> stringResource(R.string.balance_caption_settled)
                    }
                    caption?.let {
                        Text(it, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                }
                RmMascot(mood = mood, size = 78.dp)
            }
            if (onSettle != null && onAddExpense != null) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RmButton(
                        stringResource(R.string.expense_settle),
                        onSettle,
                        Modifier.weight(1f).fillMaxHeight(),
                        variant = RmButtonVariant.Primary,
                    )
                    RmButton(
                        stringResource(R.string.expense_add),
                        onAddExpense,
                        Modifier.weight(1f).fillMaxHeight(),
                        variant = RmButtonVariant.Secondary,
                    )
                }
            }
        }
    }
}
