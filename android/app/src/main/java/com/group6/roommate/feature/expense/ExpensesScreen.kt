package com.group6.roommate.feature.expense

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.balance.MyBalanceCard
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.navigation.DEMO_PAYMENT_ID
import com.group6.roommate.ui.navigation.FeatureLinks
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme

/** The "Chi tiêu" tab (F12): add and settle buttons, then the room's expenses, latest first. */
@Composable
internal fun ExpensesScreen(roomId: String, open: (RmRoutes.Feature) -> Unit, model: ExpenseListViewModel = hiltViewModel()) {
    val state by model.state.collectAsState()
    // Runs each time the tab comes back into view, so an expense saved meanwhile shows up.
    LaunchedEffect(roomId) { model.refresh(roomId) }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            MyBalanceCard(roomId)
            // Equal heights even when the longer label wraps at large font sizes.
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(stringResource(R.string.expense_add), { open(RmRoutes.NewExpense) }, Modifier.weight(1f).fillMaxHeight())
                RmButton(
                    stringResource(R.string.expense_settle),
                    { open(RmRoutes.SettleUp) },
                    Modifier.weight(1f).fillMaxHeight(),
                    variant = RmButtonVariant.Secondary,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExpenseSectionLabel(R.string.expense_recent)
                val items = state.items
                when {
                    items == null && state.error == null -> ExpenseLoading()
                    items == null -> Unit
                    items.isEmpty() -> Text(stringResource(R.string.expense_empty), color = RoomMateTheme.colors.textSecondary)
                    else -> RmListGroup {
                        items.forEachIndexed { index, expense ->
                            ExpenseRow(expense, showDivider = index < items.lastIndex) {
                                open(RmRoutes.ExpenseDetail(expense.id))
                            }
                        }
                    }
                }
                state.error?.let { error ->
                    ExpenseErrorText(expenseError(error))
                    RmButton(
                        stringResource(R.string.expense_retry),
                        { if (state.items == null) model.refresh(roomId) else model.loadMore() },
                        variant = RmButtonVariant.Link,
                    )
                }
                if (state.nextCursor != null && state.error == null) {
                    RmButton(
                        stringResource(R.string.expense_load_more),
                        model::loadMore,
                        Modifier.fillMaxWidth(),
                        variant = RmButtonVariant.Link,
                        loading = state.loadingMore,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExpenseSectionLabel(R.string.expense_other)
                FeatureLinks(
                    open,
                    R.string.nav_payment to RmRoutes.Payment,
                    R.string.nav_confirm_payment to RmRoutes.ConfirmPayment(DEMO_PAYMENT_ID),
                    R.string.nav_recurring_and_fund to RmRoutes.RecurringAndFund,
                    R.string.nav_utilities to RmRoutes.Utilities,
                    R.string.nav_reports to RmRoutes.Reports,
                )
            }
        }
    }
}

@Composable
private fun ExpenseRow(expense: ExpenseSummary, showDivider: Boolean, onClick: () -> Unit) {
    val share = if (expense.myShare > 0) {
        stringResource(R.string.expense_my_share, formatVnd(expense.myShare))
    } else {
        stringResource(R.string.expense_not_in_split)
    }
    // Only the amount sits on the right, so the title keeps the row's width on narrow phones.
    RmListRow(
        title = expense.title,
        subtitle = stringResource(
            R.string.expense_row_subtitle,
            expense.payer.displayName,
            expense.spentOn.shortDate(),
            stringResource(expense.splitMode.longLabel),
        ) + "\n" + share,
        leading = { CategoryBadge(expense.category) },
        trailing = { Text(formatVnd(expense.amount), style = MaterialTheme.typography.bodyLarge) },
        onClick = onClick,
        showDivider = showDivider,
    )
}
