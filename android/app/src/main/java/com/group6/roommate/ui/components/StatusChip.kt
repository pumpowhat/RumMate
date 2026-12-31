package com.group6.roommate.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.ui.theme.RoomMateTheme

enum class RmStatus(@StringRes internal val label: Int) {
    Owner(R.string.status_owner),
    Pending(R.string.status_pending),
    Done(R.string.status_done),
    Overdue(R.string.status_overdue),
    Confirmed(R.string.status_confirmed),
    IssueNew(R.string.status_issue_new),
    IssueInProgress(R.string.status_issue_in_progress),
    DepositUnpaid(R.string.status_deposit_unpaid),
    DepositPending(R.string.status_deposit_pending),
    DepositPaid(R.string.status_deposit_paid),
}

@Composable
fun StatusChip(status: RmStatus, modifier: Modifier = Modifier) {
    val theme = RoomMateTheme.colors
    val colors = MaterialTheme.colorScheme
    val foreground = when (status) {
        RmStatus.Owner, RmStatus.IssueNew -> colors.primary
        RmStatus.Pending, RmStatus.IssueInProgress, RmStatus.DepositPending -> theme.warning
        RmStatus.Done, RmStatus.Confirmed, RmStatus.DepositPaid -> theme.success
        RmStatus.Overdue, RmStatus.DepositUnpaid -> colors.error
    }
    val tint = when (status) {
        RmStatus.Overdue -> 0.10f
        RmStatus.Confirmed -> if (theme.isDark) 0.18f else 0.12f
        else -> 0.12f
    }
    Surface(modifier, shape = CircleShape, color = foreground.copy(alpha = tint).compositeOver(colors.surface)) {
        Text(
            stringResource(status.label),
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            color = foreground,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
