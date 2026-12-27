package com.group6.roommate.feature.expense

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.balance.MyBalanceCard
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme

/** The "Chi tiêu" tab (F12): balance hero with Rum mascot, feature tiles, and recent expenses. */
@Composable
internal fun ExpensesScreen(roomId: String, open: (RmRoutes.Feature) -> Unit, model: ExpenseListViewModel = hiltViewModel()) {
    val state by model.state.collectAsState()
    // Runs each time the tab comes back into view, so an expense saved meanwhile shows up.
    LaunchedEffect(roomId) { model.refresh(roomId) }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            MyBalanceCard(
                roomId = roomId,
                onSettle = { open(RmRoutes.SettleUp) },
                onAddExpense = { open(RmRoutes.NewExpense()) },
            )

            ExpenseFeatureGrid(open)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.expense_recent),
                    Modifier.padding(horizontal = 4.dp),
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.labelLarge,
                )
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
        }
    }
}

@Composable
private fun ExpenseFeatureGrid(open: (RmRoutes.Feature) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val alpha = if (colors.isDark) 0.18f else 0.12f
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ExpenseTile(
                title = R.string.nav_payment,
                subtitle = R.string.expense_tile_payment_sub,
                icon = R.drawable.ic_coin,
                fg = colors.success,
                bg = colors.success.copy(alpha = alpha),
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onClick = { open(RmRoutes.Payment) },
            )
            ExpenseTile(
                title = R.string.nav_utilities,
                subtitle = R.string.expense_tile_utility_sub,
                icon = R.drawable.ic_bolt,
                fg = colors.accent,
                bg = colors.accent.copy(alpha = alpha),
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onClick = { open(RmRoutes.Utilities) },
            )
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ExpenseTile(
                title = R.string.nav_recurring_and_fund,
                subtitle = R.string.expense_tile_recurring_sub,
                icon = R.drawable.ic_calendar,
                fg = scheme.primary,
                bg = scheme.primary.copy(alpha = alpha),
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onClick = { open(RmRoutes.RecurringAndFund()) },
            )
            ExpenseTile(
                title = R.string.nav_reports,
                subtitle = R.string.expense_tile_report_sub,
                icon = R.drawable.ic_chart,
                fg = colors.warning,
                bg = colors.warning.copy(alpha = alpha),
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onClick = { open(RmRoutes.Reports) },
            )
        }
    }
}

@Composable
private fun ExpenseTile(
    @StringRes title: Int,
    @StringRes subtitle: Int,
    @DrawableRes icon: Int,
    fg: Color,
    bg: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(34.dp).background(bg, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(19.dp), tint = fg)
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    stringResource(subtitle),
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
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
    RmListRow(
        title = expense.title,
        subtitle = stringResource(
            R.string.expense_row_subtitle,
            expense.payer.displayName,
            expense.spentOn.shortDate(),
            stringResource(expense.splitMode.longLabel),
        ),
        leading = { CategoryBadge(expense.category) },
        trailing = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    formatVnd(expense.amount),
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    share,
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        onClick = onClick,
        showDivider = showDivider,
    )
}
