package com.group6.roommate.feature.chore

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmMascot
import com.group6.roommate.ui.components.RumMood
import com.group6.roommate.ui.navigation.FeatureLinks
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChoresScreen(roomId: String, open: (RmRoutes.Feature) -> Unit) {
    val model: ChoresViewModel = hiltViewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val snackbar = remember { SnackbarHostState() }
    val alert = state.notice?.let { stringResource(it.label()) }
    val now by produceState(Instant.now()) {
        while (true) {
            delay(30_000)
            value = Instant.now()
        }
    }

    LaunchedEffect(roomId, owner) {
        model.open(roomId)
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.listen(roomId) }
    }
    LaunchedEffect(alert, state.draft) {
        if (alert != null && state.draft == null) {
            snackbar.showSnackbar(alert)
            model.clearNotice()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            ChoreFilters(state, model::filter, onCreate = { model.edit(null) })
            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = model::refresh,
                modifier = Modifier.weight(1f),
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!state.loading && !state.listFailed) {
                        item(key = "chore-hero") { ChoreHeroCard(state.chores, now) }
                    }
                    if (state.memberLoadFailed) {
                        item {
                            TextButton(onClick = model::refresh) {
                                Text(stringResource(R.string.chore_members_retry))
                            }
                        }
                    }
                    if (state.loading) {
                        item { Centered { CircularProgressIndicator() } }
                    } else if (state.listFailed && state.chores.isEmpty()) {
                        item {
                            Centered {
                                Text(stringResource(R.string.chore_list_failed))
                                TextButton(onClick = model::refresh) { Text(stringResource(R.string.room_retry)) }
                            }
                        }
                    } else if (state.chores.isEmpty()) {
                        item { Centered { Text(stringResource(R.string.chore_empty)) } }
                    }
                    items(state.chores, key = Chore::id) { chore ->
                        ChoreCard(chore, now) { model.view(chore) }
                    }
                    if (state.next != null) {
                        item {
                            Centered {
                                TextButton(onClick = model::more, enabled = !state.fetchingMore) {
                                    Text(stringResource(if (state.fetchingMore) R.string.chore_loading_more else R.string.chore_more))
                                }
                            }
                        }
                    }
                    item(key = "chore-swap-card") {
                        val colors = RoomMateTheme.colors
                        val indigoAlpha = if (colors.isDark) 0.22f else 0.14f
                        Surface(
                            onClick = { open(RmRoutes.ChoreSwap) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    Modifier.size(36.dp).background(colors.accent.copy(alpha = indigoAlpha), RoundedCornerShape(11.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_swap),
                                        contentDescription = null,
                                        modifier = Modifier.size(19.dp),
                                        tint = colors.accent,
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        stringResource(R.string.nav_chore_swap),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        stringResource(R.string.chore_swap_subtitle),
                                        color = colors.textSecondary,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Icon(
                                    painterResource(R.drawable.ic_room_chevron),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = colors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    state.viewed?.let { chore ->
        ChoreDetail(
            chore, state.canAssign && chore.status == ChoreStatus.TODO, now,
            dismiss = { model.view(null) }, edit = { model.edit(chore) }, remove = { model.confirmDelete(chore) },
        )
    }
    state.draft?.let { draft ->
        ChoreEditor(draft, state.members, alert, state.busy, model)
    }
    state.deleting?.let { chore ->
        AlertDialog(
            onDismissRequest = { model.confirmDelete(null) },
            title = { Text(stringResource(R.string.chore_delete_prompt)) },
            text = { Text(chore.title) },
            dismissButton = {
                TextButton(onClick = { model.confirmDelete(null) }, enabled = !state.busy) {
                    Text(stringResource(R.string.room_cancel))
                }
            },
            confirmButton = {
                TextButton(onClick = model::delete, enabled = !state.busy) {
                    Text(stringResource(R.string.chore_delete), color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}

@Composable
internal fun ChoresDemo(open: (RmRoutes.Feature) -> Unit) {
    RoomPageColumn { FeatureLinks(open, R.string.nav_chore_swap to RmRoutes.ChoreSwap) }
}

@Composable
private fun ChoreFilters(state: ChoresState, filter: (ChoreFilter) -> Unit, onCreate: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(state.filter.assigneeId == null, { filter(state.filter.copy(assigneeId = null)) },
                    label = { Text(stringResource(R.string.chore_all)) })
                state.myMemberId?.let { self ->
                    FilterChip(state.filter.assigneeId == self, { filter(state.filter.copy(assigneeId = self)) },
                        label = { Text(stringResource(R.string.chore_mine)) })
                }
                state.members.filterNot { it.id == state.myMemberId }.forEach { member ->
                    FilterChip(state.filter.assigneeId == member.id, { filter(state.filter.copy(assigneeId = member.id)) },
                        label = { Text(member.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
            if (state.canAssign) {
                IconButton(onClick = onCreate, enabled = !state.busy) {
                    Icon(
                        painterResource(R.drawable.ic_room_add), stringResource(R.string.chore_create),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoreStatus.entries.forEach { status ->
                FilterChip(state.filter.status == status, {
                    filter(state.filter.copy(status = status.takeUnless { state.filter.status == it }))
                }, label = { Text(stringResource(status.label())) })
            }
        }
    }
}

@Composable
private fun ChoreHeroCard(chores: List<Chore>, now: Instant) {
    val overdueCount = chores.count { it.status == ChoreStatus.TODO && !Instant.parse(it.dueAt).isAfter(now) }
    val pendingCount = chores.count { it.status == ChoreStatus.TODO }
    val (mood, title, subtitle) = when {
        overdueCount > 0 -> Triple(
            RumMood.Late,
            stringResource(R.string.chore_hero_overdue_title, overdueCount),
            stringResource(R.string.chore_hero_overdue_sub),
        )
        pendingCount > 0 -> Triple(
            RumMood.Chore,
            stringResource(R.string.chore_hero_pending_title, pendingCount),
            stringResource(R.string.chore_hero_pending_sub),
        )
        chores.isNotEmpty() -> Triple(
            RumMood.Done,
            stringResource(R.string.chore_hero_done_title),
            stringResource(R.string.chore_hero_done_sub),
        )
        else -> Triple(
            RumMood.Empty,
            stringResource(R.string.chore_hero_empty_title),
            stringResource(R.string.chore_hero_empty_sub),
        )
    }
    val elevation = if (RoomMateTheme.colors.isDark) 0.dp else 2.dp
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), shadowElevation = elevation) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RmMascot(mood = mood, size = 76.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(subtitle, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ChoreCard(chore: Chore, now: Instant, select: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val overdue = chore.status == ChoreStatus.TODO && !Instant.parse(chore.dueAt).isAfter(now)
    val done = chore.status == ChoreStatus.DONE
    val submitted = chore.status == ChoreStatus.SUBMITTED
    val softAlpha = if (colors.isDark) 0.18f else 0.12f
    val (iconRes, iconBg, iconFg) = when {
        done -> Triple(R.drawable.ic_check, colors.success, Color.White)
        overdue -> Triple(R.drawable.ic_alert, scheme.error.copy(alpha = softAlpha), scheme.error)
        submitted -> Triple(R.drawable.ic_check, scheme.primary.copy(alpha = softAlpha), scheme.primary)
        chore.priority == ChorePriority.HIGH -> Triple(R.drawable.ic_nav_chores, colors.warning.copy(alpha = softAlpha), colors.warning)
        else -> Triple(R.drawable.ic_nav_chores, colors.controlFill, colors.textSecondary)
    }
    val (chipBg, chipFg) = when {
        done -> colors.success.copy(alpha = softAlpha) to colors.success
        overdue -> scheme.error.copy(alpha = softAlpha) to scheme.error
        submitted -> scheme.primary.copy(alpha = softAlpha) to scheme.primary
        chore.priority == ChorePriority.HIGH -> colors.warning.copy(alpha = softAlpha) to colors.warning
        else -> colors.controlFill to colors.textSecondary
    }
    RmCard(Modifier.fillMaxWidth().clickable(onClick = select)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(40.dp).background(iconBg, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(20.dp), tint = iconFg)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(chore.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "${chore.assignee?.name ?: stringResource(R.string.chore_unassigned)} · ${formatDue(chore.dueAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = CircleShape, color = chipBg) {
                        Text(
                            stringResource(if (overdue) R.string.chore_overdue else chore.status.label()),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            color = chipFg,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (chore.priority == ChorePriority.HIGH && !done) {
                        Text(
                            stringResource(chore.priority.label()),
                            color = colors.warning,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoreDetail(
    chore: Chore, editable: Boolean, now: Instant, dismiss: () -> Unit, edit: () -> Unit, remove: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(chore.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                chore.description?.let { Text(it) }
                Text(stringResource(R.string.chore_assignee_value, chore.assignee?.name ?: stringResource(R.string.chore_unassigned)))
                Text(stringResource(R.string.chore_due_value, formatDue(chore.dueAt)))
                Text(stringResource(chore.priority.label()))
                ChoreStatusText(chore, now)
            }
        },
        dismissButton = if (editable) {
            { TextButton(onClick = remove) { Text(stringResource(R.string.chore_delete), color = MaterialTheme.colorScheme.error) } }
        } else null,
        confirmButton = {
            TextButton(onClick = if (editable) edit else dismiss) {
                Text(stringResource(if (editable) R.string.chore_edit else R.string.announcement_close))
            }
        },
    )
}

@Composable
private fun ChoreStatusText(chore: Chore, now: Instant) {
    val overdue = chore.status == ChoreStatus.TODO && !Instant.parse(chore.dueAt).isAfter(now)
    Text(
        stringResource(if (overdue) R.string.chore_overdue else chore.status.label()),
        color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) { content() }
}

private val dueFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm · dd/MM/yyyy")
private fun formatDue(value: String): String = Instant.parse(value).atZone(ZoneId.systemDefault()).format(dueFormat)

@StringRes
internal fun ChorePriority.label(): Int = when (this) {
    ChorePriority.LOW -> R.string.chore_low
    ChorePriority.NORMAL -> R.string.chore_normal
    ChorePriority.HIGH -> R.string.chore_high
}

@StringRes
private fun ChoreStatus.label(): Int = when (this) {
    ChoreStatus.TODO -> R.string.chore_todo
    ChoreStatus.SUBMITTED -> R.string.chore_submitted
    ChoreStatus.DONE -> R.string.chore_done
}

@StringRes
private fun ChoreNotice.label(): Int = when (this) {
    ChoreNotice.NoAccess -> R.string.chore_no_permission
    ChoreNotice.Submitted -> R.string.chore_already_submitted
    ChoreNotice.Rotation -> R.string.chore_fixed_assignee
    ChoreNotice.Assignee -> R.string.chore_invalid_assignee
    ChoreNotice.Deadline -> R.string.chore_future_deadline
    ChoreNotice.Missing -> R.string.chore_missing
    ChoreNotice.Failed -> R.string.chore_failed
}
