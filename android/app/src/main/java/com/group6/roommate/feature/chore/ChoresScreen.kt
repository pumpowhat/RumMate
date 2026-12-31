package com.group6.roommate.feature.chore

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmMascot
import com.group6.roommate.ui.components.RmSegmented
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
    val rotationsModel: RotationsViewModel = hiltViewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val rotationState by rotationsModel.state.collectAsStateWithLifecycle()
    var showRoster by rememberSaveable(roomId) { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    val snackbar = remember { SnackbarHostState() }
    val alert = state.notice?.let { stringResource(it.label()) }
    val rotationAlert = rotationState.notice?.let { stringResource(it.label()) }
    val now by produceState(Instant.now()) {
        while (true) {
            delay(30_000)
            value = Instant.now()
        }
    }

    LaunchedEffect(roomId, owner) {
        rotationsModel.open(roomId)
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.open(roomId)
            model.listen(roomId)
        }
    }
    LaunchedEffect(showRoster, state.chores, state.revision) {
        if (showRoster) rotationsModel.refresh(background = true)
    }
    LaunchedEffect(alert, state.draft) {
        if (alert != null && state.draft == null) {
            snackbar.showSnackbar(alert)
            model.clearNotice()
        }
    }
    LaunchedEffect(rotationAlert, rotationState.draft) {
        if (rotationAlert != null && rotationState.draft == null) {
            snackbar.showSnackbar(rotationAlert)
            rotationsModel.clearNotice()
        }
    }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = if (showRoster) rotationState.refreshing else state.refreshing,
            onRefresh = {
                model.refresh()
                rotationsModel.refresh()
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!state.loading && !state.listFailed) {
                    item(key = "chore-hero") { ChoreHeroCard(state.chores, now) }
                }
                item(key = "chore-controls") {
                    ChoreControls(
                        state = state,
                        showRoster = showRoster,
                        canAssignRotation = rotationState.canAssign || state.canAssign,
                        rotationBusy = rotationState.busy,
                        onShowRoster = { showRoster = it },
                        filter = model::filter,
                        onCreateChore = { model.edit(null) },
                        onCreateRotation = { rotationsModel.edit(null) },
                    )
                }
                if (state.memberLoadFailed) {
                    item {
                        TextButton(onClick = model::refresh) {
                            Text(stringResource(R.string.chore_members_retry))
                        }
                    }
                }
                if (showRoster) {
                    rotationsContent(
                        state = rotationState,
                        onRetry = { rotationsModel.refresh() },
                        onEdit = { rotationsModel.edit(it) },
                        onToggle = { rotation, enabled -> rotationsModel.toggle(rotation, enabled) },
                    )
                } else {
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
                        item {
                            Centered {
                                Text(
                                    stringResource(R.string.chore_empty),
                                    color = RoomMateTheme.colors.textSecondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                    items(state.chores, key = Chore::id) { chore ->
                        ChoreCard(chore, now) { open(RmRoutes.ChoreDetail(chore.id)) }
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
                        ChoreSwapCard { open(RmRoutes.ChoreSwap()) }
                    }
                    state.stats?.let { stats ->
                        item(key = "chore-stats-card") {
                            ChoreStatsCard(stats)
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
    rotationState.draft?.let { draft ->
        RotationEditor(draft, state.members, rotationAlert, rotationState.busy, rotationsModel)
        if (rotationState.confirmingDelete) {
            AlertDialog(
                onDismissRequest = { rotationsModel.confirmDelete(false) },
                title = { Text(stringResource(R.string.rotation_delete_title)) },
                text = { Text(stringResource(R.string.rotation_delete_message, draft.source?.title.orEmpty())) },
                confirmButton = {
                    TextButton(onClick = rotationsModel::delete, enabled = !rotationState.busy) {
                        Text(stringResource(R.string.rotation_delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { rotationsModel.confirmDelete(false) }, enabled = !rotationState.busy) {
                        Text(stringResource(R.string.room_cancel))
                    }
                },
            )
        }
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
    RoomPageColumn { FeatureLinks(open, R.string.nav_chore_swap to RmRoutes.ChoreSwap()) }
}

@Composable
private fun ChoreControls(
    state: ChoresState,
    showRoster: Boolean,
    canAssignRotation: Boolean,
    rotationBusy: Boolean,
    onShowRoster: (Boolean) -> Unit,
    filter: (ChoreFilter) -> Unit,
    onCreateChore: () -> Unit,
    onCreateRotation: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.20f else 0.12f
    val otherMembers = remember(state.members, state.myMemberId) {
        state.members.filterNot { it.id == state.myMemberId }
    }
    val canCreate = if (showRoster) canAssignRotation else state.canAssign

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val selectedTab = when {
                showRoster -> 2
                state.myMemberId != null && state.filter.assigneeId == state.myMemberId -> 1
                else -> 0
            }
            RmSegmented(
                options = listOf(
                    stringResource(R.string.chore_all),
                    stringResource(R.string.chore_mine),
                    stringResource(R.string.rotation_tab),
                ),
                selectedIndex = selectedTab,
                onSelect = { index ->
                    when (index) {
                        0 -> {
                            onShowRoster(false)
                            filter(state.filter.copy(assigneeId = null))
                        }
                        1 -> {
                            onShowRoster(false)
                            state.myMemberId?.let { filter(state.filter.copy(assigneeId = it)) }
                        }
                        2 -> onShowRoster(true)
                    }
                },
                modifier = Modifier.weight(1f),
            )
            if (canCreate) {
                val createLabel = stringResource(if (showRoster) R.string.rotation_create else R.string.chore_create)
                Surface(
                    onClick = if (showRoster) onCreateRotation else onCreateChore,
                    enabled = if (showRoster) !rotationBusy else !state.busy,
                    shape = CircleShape,
                    color = scheme.primary.copy(alpha = softAlpha),
                    modifier = Modifier.size(36.dp).semantics { contentDescription = createLabel },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painterResource(R.drawable.ic_room_add),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = scheme.primary,
                        )
                    }
                }
            }
        }

        if (!showRoster) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChoreStatus.entries.forEach { status ->
                    val active = state.filter.status == status
                    ChoreFilterPill(
                        label = stringResource(status.label()),
                        selected = active,
                        onClick = {
                            filter(state.filter.copy(status = status.takeUnless { active }))
                        },
                    )
                }
                if (otherMembers.isNotEmpty()) {
                    Box(Modifier.width(1.dp).height(16.dp).background(colors.separator))
                    otherMembers.forEach { member ->
                        val active = state.filter.assigneeId == member.id
                        ChoreFilterPill(
                            label = member.displayName,
                            selected = active,
                            onClick = {
                                filter(state.filter.copy(assigneeId = member.id.takeUnless { active }))
                            },
                            leading = {
                                MemberAvatar(name = member.displayName, size = 18.dp)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoreFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leading: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.13f
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) scheme.primary.copy(alpha = softAlpha) else colors.controlFill,
        modifier = Modifier.semantics {
            this.role = Role.Checkbox
            this.selected = selected
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (leading != null) 10.dp else 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            leading?.invoke()
            Text(
                label,
                color = if (selected) scheme.primary else colors.textSecondary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
    Surface(
        onClick = select,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = scheme.surface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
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
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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
                        Surface(shape = CircleShape, color = colors.warning.copy(alpha = softAlpha)) {
                            Text(
                                stringResource(chore.priority.label()),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                color = colors.warning,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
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

@Composable
private fun ChoreSwapCard(onClick: () -> Unit) {
    val colors = RoomMateTheme.colors
    val indigoAlpha = if (colors.isDark) 0.22f else 0.14f
    Surface(
        onClick = onClick,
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

@Composable
private fun ChoreDetail(
    chore: Chore, editable: Boolean, now: Instant, dismiss: () -> Unit, edit: () -> Unit, remove: () -> Unit,
) {
    val colors = RoomMateTheme.colors
    val scheme = MaterialTheme.colorScheme
    val overdue = chore.status == ChoreStatus.TODO && !Instant.parse(chore.dueAt).isAfter(now)
    val softAlpha = if (colors.isDark) 0.18f else 0.12f
    val (chipBg, chipFg) = when {
        chore.status == ChoreStatus.DONE -> colors.success.copy(alpha = softAlpha) to colors.success
        overdue -> scheme.error.copy(alpha = softAlpha) to scheme.error
        chore.status == ChoreStatus.SUBMITTED -> scheme.primary.copy(alpha = softAlpha) to scheme.primary
        else -> colors.controlFill to colors.textSecondary
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(chore.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Surface(shape = CircleShape, color = chipBg) {
                    Text(
                        stringResource(if (overdue) R.string.chore_overdue else chore.status.label()),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        color = chipFg,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                chore.description?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    chore.assignee?.let {
                        MemberAvatar(name = it.name, avatarUrl = it.avatarUrl, size = 24.dp)
                    }
                    Text(
                        stringResource(R.string.chore_assignee_value, chore.assignee?.name ?: stringResource(R.string.chore_unassigned)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
                Text(
                    stringResource(R.string.chore_due_value, formatDue(chore.dueAt)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (overdue) scheme.error else colors.textSecondary,
                )
                Text(
                    "${stringResource(R.string.chore_priority)} · ${stringResource(chore.priority.label())}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        },
        dismissButton = if (editable) {
            {
                RmButton(
                    stringResource(R.string.chore_delete),
                    remove,
                    variant = RmButtonVariant.Destructive,
                )
            }
        } else null,
        confirmButton = {
            RmButton(
                stringResource(if (editable) R.string.chore_edit else R.string.announcement_close),
                if (editable) edit else dismiss,
                variant = if (editable) RmButtonVariant.Primary else RmButtonVariant.Secondary,
            )
        },
    )
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) { content() }
}

private val dueFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm · dd/MM/yyyy")
internal fun formatDue(value: String): String = Instant.parse(value).atZone(ZoneId.systemDefault()).format(dueFormat)

@StringRes
internal fun ChorePriority.label(): Int = when (this) {
    ChorePriority.LOW -> R.string.chore_low
    ChorePriority.NORMAL -> R.string.chore_normal
    ChorePriority.HIGH -> R.string.chore_high
}

@StringRes
internal fun ChoreStatus.label(): Int = when (this) {
    ChoreStatus.TODO -> R.string.chore_todo
    ChoreStatus.SUBMITTED -> R.string.chore_submitted
    ChoreStatus.DONE -> R.string.chore_done
}

@StringRes
internal fun ChoreNotice.label(): Int = when (this) {
    ChoreNotice.NoAccess -> R.string.chore_no_permission
    ChoreNotice.Submitted -> R.string.chore_already_submitted
    ChoreNotice.Rotation -> R.string.chore_fixed_assignee
    ChoreNotice.Assignee -> R.string.chore_invalid_assignee
    ChoreNotice.Deadline -> R.string.chore_future_deadline
    ChoreNotice.Missing -> R.string.chore_missing
    ChoreNotice.Failed -> R.string.chore_failed
}
