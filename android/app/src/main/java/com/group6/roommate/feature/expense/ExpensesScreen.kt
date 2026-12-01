package com.group6.roommate.feature.expense

import androidx.compose.runtime.Composable
import com.group6.roommate.R
import com.group6.roommate.ui.navigation.DEMO_PAYMENT_ID
import com.group6.roommate.ui.navigation.FeatureLinks
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.navigation.RmRoutes

@Composable
internal fun ExpensesScreen(open: (RmRoutes.Feature) -> Unit) {
    RoomPageColumn {
        FeatureLinks(
            open,
            R.string.nav_new_expense to RmRoutes.NewExpense,
            R.string.nav_settle_up to RmRoutes.SettleUp,
            R.string.nav_payment to RmRoutes.Payment,
            R.string.nav_confirm_payment to RmRoutes.ConfirmPayment(DEMO_PAYMENT_ID),
            R.string.nav_recurring_and_fund to RmRoutes.RecurringAndFund,
            R.string.nav_utilities to RmRoutes.Utilities,
            R.string.nav_reports to RmRoutes.Reports,
        )
    }
}
