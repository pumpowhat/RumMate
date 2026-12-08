package com.group6.roommate.feature.expense

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal val expenseDate: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val shortDate = DateTimeFormatter.ofPattern("dd/MM")

/** `YYYY-MM-DD` as "dd/MM", or as given when it does not parse. */
internal fun String.shortDate(): String = runCatching { LocalDate.parse(this).format(shortDate) }.getOrDefault(this)

@Composable
internal fun UiText.text(): String = stringResource(id, *args.toTypedArray())

@get:StringRes
internal val ExpenseCategory.label: Int
    get() = when (this) {
        ExpenseCategory.Food -> R.string.expense_category_food
        ExpenseCategory.Utilities -> R.string.expense_category_utilities
        ExpenseCategory.Rent -> R.string.expense_category_rent
        ExpenseCategory.Household -> R.string.expense_category_household
        ExpenseCategory.Repair -> R.string.expense_category_repair
        ExpenseCategory.Other -> R.string.expense_category_other
    }

private val ExpenseCategory.emoji: String
    get() = when (this) {
        ExpenseCategory.Food -> "🛒"
        ExpenseCategory.Utilities -> "⚡"
        ExpenseCategory.Rent -> "🏠"
        ExpenseCategory.Household -> "📦"
        ExpenseCategory.Repair -> "🔧"
        ExpenseCategory.Other -> "🧾"
    }

@get:StringRes
internal val SplitMode.shortLabel: Int
    get() = when (this) {
        SplitMode.Equal -> R.string.expense_mode_equal
        SplitMode.Percent -> R.string.expense_mode_percent
        SplitMode.Fixed -> R.string.expense_mode_fixed
        SplitMode.Days -> R.string.expense_mode_days
    }

@get:StringRes
internal val SplitMode.longLabel: Int
    get() = when (this) {
        SplitMode.Equal -> R.string.expense_mode_equal_long
        SplitMode.Percent -> R.string.expense_mode_percent_long
        SplitMode.Fixed -> R.string.expense_mode_fixed_long
        SplitMode.Days -> R.string.expense_mode_days_long
    }

@get:StringRes
internal val SplitMode.hint: Int
    get() = when (this) {
        SplitMode.Equal -> R.string.expense_hint_equal
        SplitMode.Percent -> R.string.expense_hint_percent
        SplitMode.Fixed -> R.string.expense_hint_fixed
        SplitMode.Days -> R.string.expense_hint_days
    }

/** The round category mark in front of an expense. */
@Composable
internal fun CategoryBadge(category: ExpenseCategory) {
    Box(
        Modifier.size(36.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(category.emoji, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun ExpenseSectionLabel(@StringRes text: Int) {
    Text(
        stringResource(text),
        Modifier.padding(horizontal = 4.dp),
        color = RoomMateTheme.colors.textSecondary,
        style = MaterialTheme.typography.labelLarge,
    )
}

@Composable
internal fun ExpenseLoading() {
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp))
    }
}

@Composable
internal fun ExpenseErrorText(message: UiText) {
    Text(
        message.text(),
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}
