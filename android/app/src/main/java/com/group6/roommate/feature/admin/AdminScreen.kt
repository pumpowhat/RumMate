package com.group6.roommate.feature.admin

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.feature.expense.ExpenseLoading
import com.group6.roommate.feature.expense.text
import com.group6.roommate.feature.issue.formatIssueDateTime
import com.group6.roommate.feature.room.joinedDateFormat
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.components.resolveAvatarUrl
import com.group6.roommate.ui.theme.RoomMateTheme
import java.text.NumberFormat
import java.time.Instant
import java.util.Locale

/** F25: numbers, accounts and content reports. Opened from the profile of an administrator. */
@Composable
internal fun AdminScreen(model: AdminViewModel = hiltViewModel()) {
    val state by model.state.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RmSegmented(
                listOf(
                    stringResource(R.string.admin_tab_stats),
                    stringResource(R.string.admin_tab_users),
                    stringResource(R.string.admin_tab_reports),
                ),
                tab,
                {
                    tab = it
                    model.clearNotice()
                },
            )
            state.notice?.let {
                Text(
                    it.text(),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (state.failed) MaterialTheme.colorScheme.error else RoomMateTheme.colors.success,
                )
            }
            if (tab == 1) {
                RmTextField(
                    state.query,
                    model::search,
                    stringResource(R.string.admin_search),
                    Modifier.fillMaxWidth(),
                    placeholder = stringResource(R.string.admin_search_hint),
                    containerColor = MaterialTheme.colorScheme.surface,
                )
            }
            if (tab == 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.openOnly,
                        onClick = { model.showOpenOnly(true) },
                        label = { Text(stringResource(R.string.admin_reports_open)) },
                    )
                    FilterChip(
                        selected = !state.openOnly,
                        onClick = { model.showOpenOnly(false) },
                        label = { Text(stringResource(R.string.admin_reports_all)) },
                    )
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (tab) {
                0 -> statsItems(state, model::loadStats)
                1 -> pagedItems(
                    state.users, R.string.admin_users_empty, AdminUser::id, { model.loadUsers() }, model::moreUsers,
                ) { UserCard(it, state.busy, model::askAccount) }
                else -> pagedItems(
                    state.reports, R.string.admin_reports_empty, ContentReport::id, model::loadReports, model::moreReports,
                ) { ReportCard(it, state.busy, model::askDecision) }
            }
        }
    }

    state.account?.let { AccountDialog(it, model::changeAccount, model::dismiss) }
    state.deciding?.let { (report, decision) -> DecisionDialog(report, decision, model::decide, model::dismiss) }
}

private fun LazyListScope.statsItems(state: AdminState, onRetry: () -> Unit) {
    state.statsError?.let { error -> item { Failure(error.text(), onRetry) } }
    val stats = state.stats
    if (stats == null) {
        if (state.statsError == null) item { ExpenseLoading() }
        return
    }
    item {
        StatRow(
            { StatCard(R.string.admin_stat_users, stats.users, it, R.string.admin_stat_users_sub, stats.newUsers) },
            { StatCard(R.string.admin_stat_rooms, stats.activeRooms, it, R.string.admin_stat_rooms_sub, stats.archivedRooms) },
        )
    }
    item {
        StatRow(
            { StatCard(R.string.admin_stat_expenses, stats.expenses, it) },
            { StatCard(R.string.admin_stat_payments, stats.payments, it) },
        )
    }
    item {
        StatRow(
            { StatCard(R.string.admin_stat_fund, stats.fundTransactions, it) },
            { StatCard(R.string.admin_stat_reports, stats.openReports, it, R.string.admin_stat_reports_sub, stats.lockedUsers) },
        )
    }
}

@Composable
private fun StatRow(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        first(Modifier.weight(1f).fillMaxHeight())
        second(Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun StatCard(label: Int, value: Int, modifier: Modifier, sub: Int? = null, subValue: Int = 0) {
    val numbers = NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN"))
    RmCard(modifier) {
        Text(
            stringResource(label),
            color = RoomMateTheme.colors.textSecondary,
            style = MaterialTheme.typography.labelMedium,
        )
        Text(numbers.format(value), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (sub != null) SecondaryLine(stringResource(sub, numbers.format(subValue)))
    }
}

private fun <T> LazyListScope.pagedItems(
    list: AdminList<T>,
    empty: Int,
    key: (T) -> Any,
    onRetry: () -> Unit,
    onMore: () -> Unit,
    card: @Composable (T) -> Unit,
) {
    val rows = list.items
    list.error?.let { error -> item { Failure(error.text(), onRetry) } }
    when {
        rows == null -> if (list.error == null) item { ExpenseLoading() }
        rows.isEmpty() -> item { SecondaryLine(stringResource(empty)) }
        else -> items(rows, key = key) { card(it) }
    }
    if (list.nextCursor != null) {
        item {
            RmButton(
                stringResource(R.string.admin_more),
                onMore,
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Link,
                loading = list.loadingMore,
            )
        }
    }
}

@Composable
private fun Failure(message: String, onRetry: () -> Unit) {
    Column {
        Text(message, color = MaterialTheme.colorScheme.error)
        RmButton(stringResource(R.string.admin_retry), onRetry, variant = RmButtonVariant.Link)
    }
}

@Composable
private fun UserCard(user: AdminUser, busy: Boolean, onChange: (AdminUser) -> Unit) {
    val locked = user.status == AccountStatus.Locked
    RmCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MemberAvatar(user.displayName, avatarUrl = user.avatarUrl, size = 40.dp)
            Column(Modifier.weight(1f)) {
                Text(user.displayName, style = MaterialTheme.typography.titleSmall)
                SecondaryLine(user.email)
                SecondaryLine(stringResource(R.string.admin_user_rooms, user.roomCount))
                val joined = runCatching { joinedDateFormat.format(Instant.parse(user.createdAt)) }.getOrNull()
                joined?.let { SecondaryLine(stringResource(R.string.admin_user_joined, it)) }
                when {
                    user.isAdmin -> Label(R.string.admin_user_admin, MaterialTheme.colorScheme.primary)
                    locked -> Label(R.string.admin_user_locked, MaterialTheme.colorScheme.error)
                }
            }
            if (!user.isAdmin) {
                RmButton(
                    stringResource(if (locked) R.string.admin_unlock else R.string.admin_lock),
                    { onChange(user) },
                    variant = if (locked) RmButtonVariant.Secondary else RmButtonVariant.Destructive,
                    enabled = !busy,
                )
            }
        }
    }
}

@Composable
private fun ReportCard(
    report: ContentReport,
    busy: Boolean,
    onDecide: (ContentReport, ReportDecision) -> Unit,
) {
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column {
                Text(
                    "${stringResource(report.targetType.label)} · ${stringResource(report.reason.label)}",
                    style = MaterialTheme.typography.titleSmall,
                )
                SecondaryLine(
                    stringResource(
                        R.string.admin_report_by, report.reporter.displayName, formatIssueDateTime(report.createdAt),
                    ),
                )
                report.room?.let { SecondaryLine(stringResource(R.string.admin_report_room, it.name)) }
            }
            report.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            report.target.author?.let { author ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MemberAvatar(author.displayName, avatarUrl = author.avatarUrl, size = 28.dp)
                    Text(author.displayName, style = MaterialTheme.typography.titleSmall)
                    if (author.status == AccountStatus.Locked) {
                        Label(R.string.admin_user_locked, MaterialTheme.colorScheme.error)
                    }
                }
            }
            report.target.text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 8) }
            if (report.target.photoUrls.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    report.target.photoUrls.forEach { url ->
                        AsyncImage(
                            resolveAvatarUrl(url),
                            stringResource(R.string.admin_report_photo),
                            Modifier.size(120.dp).clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
            if (report.target.hidden) Label(R.string.admin_report_hidden, RoomMateTheme.colors.warning)
            report.outcome?.let { Label(it, RoomMateTheme.colors.success) }
            report.resolutionNote?.let { SecondaryLine(it) }
            report.decisions.forEach { decision ->
                val strong = decision.action != ReportAction.None
                RmButton(
                    stringResource(decision.label),
                    { onDecide(report, decision) },
                    Modifier.fillMaxWidth(),
                    variant = if (strong) RmButtonVariant.Destructive else RmButtonVariant.Secondary,
                    enabled = !busy,
                )
            }
        }
    }
}

@Composable
private fun AccountDialog(user: AdminUser, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val locking = user.status == AccountStatus.Active
    ConfirmDialog(
        title = stringResource(if (locking) R.string.admin_lock_title else R.string.admin_unlock_title, user.displayName),
        text = stringResource(if (locking) R.string.admin_lock_text else R.string.admin_unlock_text),
        noteLabel = if (locking) stringResource(R.string.admin_lock_reason) else null,
        noteMax = LOCK_REASON_MAX,
        action = stringResource(if (locking) R.string.admin_lock else R.string.admin_unlock),
        destructive = locking,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Composable
private fun DecisionDialog(
    report: ContentReport,
    decision: ReportDecision,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val author = report.target.author?.displayName.orEmpty()
    ConfirmDialog(
        title = stringResource(decision.label),
        text = when {
            decision.action == ReportAction.UserLocked -> stringResource(R.string.admin_decide_lock_text, author)
            decision.action == ReportAction.ContentHidden -> stringResource(R.string.admin_decide_hide_text)
            decision.status == ReportStatus.Dismissed -> stringResource(R.string.admin_decide_dismiss_text)
            else -> stringResource(R.string.admin_decide_resolve_text)
        },
        noteLabel = stringResource(R.string.admin_note),
        noteMax = REPORT_DETAIL_MAX,
        action = stringResource(R.string.admin_confirm),
        destructive = decision.action != ReportAction.None,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String,
    noteLabel: String?,
    noteMax: Int,
    action: String,
    destructive: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var note by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text)
                if (noteLabel != null) {
                    RmTextField(note, { note = it.take(noteMax) }, noteLabel, Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            RmButton(
                action,
                { onConfirm(note) },
                variant = if (destructive) RmButtonVariant.Destructive else RmButtonVariant.Primary,
            )
        },
        dismissButton = { RmButton(stringResource(R.string.admin_back), onDismiss, variant = RmButtonVariant.Link) },
    )
}

@Composable
private fun Label(text: Int, color: Color) {
    Text(stringResource(text), color = color, style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun SecondaryLine(text: String) {
    Text(text, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
}
