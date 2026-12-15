package com.group6.roommate.feature.chore

import androidx.annotation.StringRes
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.navigation.FeatureLinks
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.navigation.RmRoutes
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
                    item {
                        TextButton(onClick = { open(RmRoutes.ChoreSwap) }) {
                            Text(stringResource(R.string.nav_chore_swap))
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
private fun ChoreCard(chore: Chore, now: Instant, select: () -> Unit) {
    RmCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().clickable(onClick = select), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(chore.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(chore.priority.label()), style = MaterialTheme.typography.labelMedium,
                    color = if (chore.priority == ChorePriority.HIGH) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
            Text(chore.assignee?.name ?: stringResource(R.string.chore_unassigned), style = MaterialTheme.typography.bodyMedium)
            Text(formatDue(chore.dueAt), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            ChoreStatusText(chore, now)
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
