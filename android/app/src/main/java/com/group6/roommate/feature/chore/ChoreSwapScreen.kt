package com.group6.roommate.feature.chore

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.group6.roommate.R
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.ExpenseLoading
import com.group6.roommate.feature.expense.ExpenseSectionLabel
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.expense.text
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme

/** "Đổi ca trực": requests to answer, my own open ones, and the past ones. */
@Composable
internal fun ChoreSwapScreen(roomId: String, choreId: String?, model: ChoreSwapsViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(roomId, lifecycle) {
        model.open(roomId, choreId)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.listen(roomId) }
    }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            state.done?.let {
                Text(
                    it.text(),
                    Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = RoomMateTheme.colors.success,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            state.error?.let {
                ExpenseErrorText(it)
                RmButton(stringResource(R.string.room_retry), model::refresh, variant = RmButtonVariant.Link)
            }
            if (state.page == null) {
                if (state.error == null) ExpenseLoading()
                return@Column
            }
            RmButton(
                stringResource(R.string.chore_swap_ask),
                { model.ask() },
                Modifier.fillMaxWidth(),
                enabled = !state.busy,
            )
            if (state.page?.items.isNullOrEmpty()) SwapNote(stringResource(R.string.chore_swap_empty))
            SwapSection(R.string.chore_swap_to_review, state.toReview) { swap ->
                SwapCard(swap, mine = false) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RmButton(
                            stringResource(R.string.chore_swap_reject),
                            { model.reject(swap) },
                            Modifier.weight(1f),
                            variant = RmButtonVariant.Secondary,
                            enabled = !state.busy,
                        )
                        RmButton(
                            stringResource(R.string.chore_swap_approve),
                            { model.approve(swap) },
                            Modifier.weight(1f),
                            enabled = !state.busy,
                        )
                    }
                }
            }
            SwapSection(R.string.chore_swap_waiting, state.waiting) { swap ->
                SwapCard(swap, mine = true) {
                    RmButton(
                        stringResource(R.string.chore_swap_cancel),
                        { model.cancel(swap) },
                        Modifier.fillMaxWidth(),
                        variant = RmButtonVariant.Link,
                        enabled = !state.busy,
                    )
                }
            }
            if (state.closed.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpenseSectionLabel(R.string.chore_swap_history)
                    RmListGroup {
                        state.closed.forEachIndexed { index, swap ->
                            ClosedSwapRow(swap, state.page?.myMemberId, divider = index < state.closed.lastIndex)
                        }
                    }
                }
            }
        }
    }
    state.draft?.let { AskSheet(it, state.busy, state.draftError, model) }
}

@Composable
private fun SwapSection(@StringRes title: Int, swaps: List<ChoreSwap>, card: @Composable (ChoreSwap) -> Unit) {
    if (swaps.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExpenseSectionLabel(title)
        swaps.forEach { card(it) }
    }
}

@Composable
private fun SwapCard(swap: ChoreSwap, mine: Boolean, actions: @Composable () -> Unit) {
    val other = if (mine) swap.recipient else swap.requester
    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MemberAvatar(other.name, avatarUrl = other.avatarUrl, size = 36.dp)
                Text(
                    stringResource(if (mine) R.string.chore_swap_sent_to else R.string.chore_swap_from, other.name),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            SwapSide(R.string.chore_swap_you_give, if (mine) swap.offered else swap.requested)
            SwapSide(R.string.chore_swap_you_take, if (mine) swap.requested else swap.offered)
            swap.message?.let { Text("“$it”", style = MaterialTheme.typography.bodyMedium) }
            SwapNote(stringResource(R.string.chore_swap_expires, formatDue(swap.expiresAt)))
            actions()
        }
    }
}

@Composable
private fun SwapSide(@StringRes label: Int, chore: SwapChore) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SwapNote(stringResource(label))
        Text(chore.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        SwapNote(stringResource(R.string.chore_due_value, formatDue(chore.dueAt)))
    }
}

@Composable
private fun ClosedSwapRow(swap: ChoreSwap, myMemberId: String?, divider: Boolean) {
    val other = if (swap.requester.id == myMemberId) swap.recipient else swap.requester
    RmListRow(
        title = stringResource(R.string.chore_swap_pair, swap.offered.title, swap.requested.title),
        subtitle = other.name,
        leading = { MemberAvatar(other.name, avatarUrl = other.avatarUrl, size = 36.dp) },
        trailing = {
            Text(
                stringResource(swap.status.label()),
                color = if (swap.status == SwapStatus.Approved) RoomMateTheme.colors.success else RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
            )
        },
        showDivider = divider,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AskSheet(draft: SwapDraft, busy: Boolean, error: UiText?, model: ChoreSwapsViewModel) {
    ModalBottomSheet(
        onDismissRequest = model::closeDraft,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(R.string.chore_swap_ask),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            error?.let { ExpenseErrorText(it) }
            val options = draft.options
            val offered = draft.offered
            when {
                options == null && error == null -> ExpenseLoading()
                options == null ->
                    RmButton(stringResource(R.string.room_retry), model::loadOptions, variant = RmButtonVariant.Link)
                offered == null -> {
                    ExpenseSectionLabel(R.string.chore_swap_pick_mine)
                    ChoreOptions(options.mine, null, R.string.chore_swap_no_mine) { model.offer(it) }
                }
                else -> {
                    ExpenseSectionLabel(R.string.chore_swap_you_give)
                    RmListGroup {
                        RmListRow(
                            title = offered.title,
                            subtitle = formatDue(offered.dueAt),
                            trailing = {
                                RmButton(
                                    stringResource(R.string.chore_swap_change),
                                    { model.offer(null) },
                                    variant = RmButtonVariant.Link,
                                    enabled = !busy,
                                )
                            },
                        )
                    }
                    ExpenseSectionLabel(R.string.chore_swap_pick_other)
                    ChoreOptions(options.others, draft.requestedId, R.string.chore_swap_no_others, model::request)
                    if (options.others.isNotEmpty()) {
                        RmTextField(
                            value = draft.message,
                            onValueChange = model::setMessage,
                            label = stringResource(R.string.chore_swap_message),
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            containerColor = MaterialTheme.colorScheme.surface,
                            singleLine = false,
                            maxLines = 4,
                        )
                        RmButton(
                            stringResource(R.string.chore_swap_send),
                            model::send,
                            Modifier.fillMaxWidth(),
                            enabled = draft.requested != null,
                            loading = busy,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoreOptions(chores: List<Chore>, pickedId: String?, @StringRes empty: Int, onPick: (String) -> Unit) {
    if (chores.isEmpty()) {
        SwapNote(stringResource(empty))
        return
    }
    RmListGroup {
        chores.forEachIndexed { index, chore ->
            val picked = chore.id == pickedId
            RmListRow(
                title = chore.title,
                modifier = Modifier.semantics(mergeDescendants = true) { selected = picked },
                subtitle = listOfNotNull(chore.assignee?.name, formatDue(chore.dueAt)).joinToString(" · "),
                leading = chore.assignee?.let {
                    { MemberAvatar(it.name, avatarUrl = it.avatarUrl, size = 36.dp) }
                },
                trailing = { RadioButton(selected = picked, onClick = null) },
                onClick = { onPick(chore.id) },
                showDivider = index < chores.lastIndex,
            )
        }
    }
}

@Composable
private fun SwapNote(text: String) {
    Text(text, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
}

@StringRes
private fun SwapStatus.label(): Int = when (this) {
    SwapStatus.Pending -> R.string.chore_swap_status_pending
    SwapStatus.Approved -> R.string.chore_swap_status_approved
    SwapStatus.Rejected -> R.string.chore_swap_status_rejected
    SwapStatus.Cancelled -> R.string.chore_swap_status_cancelled
    SwapStatus.Expired -> R.string.chore_swap_status_expired
}
