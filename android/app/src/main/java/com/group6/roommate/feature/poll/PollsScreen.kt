package com.group6.roommate.feature.poll

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

internal val PollZone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
private val deadlineFormat = DateTimeFormatter.ofPattern("HH:mm · dd/MM/yyyy", Locale.forLanguageTag("vi-VN"))
    .withZone(PollZone)

@Composable
internal fun PollsBoardScreen(roomId: String, onCreate: () -> Unit, onDetail: (String) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(1) }
    Column(Modifier.fillMaxWidth()) {
        RmSegmented(
            listOf(stringResource(R.string.poll_board_announcements), stringResource(R.string.poll_tab)),
            tab,
            { tab = it },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (tab == 1) PollsTab(roomId, onCreate, onDetail)
        else Text(
            stringResource(R.string.poll_board_pending),
            Modifier.padding(16.dp),
            color = RoomMateTheme.colors.textSecondary,
        )
    }
}

@Composable
internal fun PollsTab(
    roomId: String,
    onCreate: () -> Unit,
    onDetail: (String) -> Unit,
    model: PollsViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle, roomId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.loadList(roomId)
            model.listen(roomId)
        }
    }

    LazyColumn(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            TextButton(onClick = onCreate, enabled = state.notice != PollNotice.NoAccess) {
                Icon(painterResource(R.drawable.ic_room_add), contentDescription = null)
                Text(stringResource(R.string.poll_new), Modifier.padding(start = 8.dp))
            }
        }
        items(state.items, key = PollSummary::id) { poll ->
            val expired by pollExpired(poll.deadline)
            Card(onClick = { onDetail(poll.id) }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(poll.question, style = MaterialTheme.typography.titleMedium)
                    PollMetadata(poll.deadline, poll.status == "CLOSED" || expired)
                }
            }
        }
        if (state.loading || state.notice != null || state.items.isEmpty() || state.next != null) {
            item {
                when {
                    state.loading -> CircularProgressIndicator(Modifier.padding(8.dp))
                    state.notice != null -> PollError(state.notice) { model.loadList(roomId) }
                    state.items.isEmpty() -> Text(stringResource(R.string.poll_empty))
                    state.next != null -> TextButton(onClick = { model.loadList(roomId, more = true) }) {
                        Text(stringResource(R.string.poll_more))
                    }
                }
            }
        }
    }
}

@Composable
internal fun PollDetailScreen(roomId: String, id: String, model: PollsViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var confirmClose by rememberSaveable(id) { mutableStateOf(false) }
    LaunchedEffect(model, lifecycle, roomId, id) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.loadDetail(roomId, id)
            model.listen(roomId, id)
        }
    }

    RoomPageColumn {
        val poll = state.detail
        if (poll == null) {
            if (state.notice != null) PollError(state.notice) { model.loadDetail(roomId, id) }
            else CircularProgressIndicator()
            return@RoomPageColumn
        }
        val expired by pollExpired(poll.deadline)
        val closed = expired || poll.status == "CLOSED"
        val enabled = !closed && !state.working
        Text(poll.question, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.headlineSmall)
        PollMetadata(poll.deadline, closed)
        PollError(state.notice)
        poll.options.forEach { option ->
            PollChoice(option, poll, option.id in state.selection, enabled) { model.select(option.id) }
        }
        Text(stringResource(R.string.poll_participation, poll.voterCount, poll.memberCount), Modifier.padding(vertical = 12.dp))
        if (!closed) {
            RmButton(
                text = stringResource(R.string.poll_vote),
                onClick = { model.vote(roomId, id) },
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled && state.selection.isNotEmpty(),
            )
            if (poll.myOptionIds.isNotEmpty()) {
                RmButton(
                    stringResource(R.string.poll_withdraw), { model.withdraw(roomId, id) },
                    Modifier.fillMaxWidth(), variant = RmButtonVariant.Secondary, enabled = enabled,
                )
            }
            if (poll.canClose) {
                RmButton(
                    stringResource(R.string.poll_close), { confirmClose = true },
                    Modifier.fillMaxWidth(), variant = RmButtonVariant.Destructive, enabled = enabled,
                )
            }
        }
        if (confirmClose && !closed) {
            AlertDialog(
                onDismissRequest = { confirmClose = false },
                title = { Text(stringResource(R.string.poll_close_confirm)) },
                text = { Text(stringResource(R.string.poll_close_message)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmClose = false
                        model.close(roomId, id)
                    }, enabled = enabled) { Text(stringResource(R.string.poll_close)) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClose = false }) { Text(stringResource(R.string.poll_cancel)) }
                },
            )
        }
    }
}

@Composable
private fun PollChoice(option: PollOption, poll: PollDetail, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val semantics = if (poll.multiple) {
        Modifier.toggleable(selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onSelect() })
    } else {
        Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
    }
    Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.then(semantics).padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (poll.multiple) Checkbox(selected, onCheckedChange = null, enabled = enabled)
                else RadioButton(selected, onClick = null, enabled = enabled)
                Text(option.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.poll_votes, option.votes), style = MaterialTheme.typography.labelLarge)
            }
            LinearProgressIndicator(
                progress = { if (poll.voterCount == 0) 0f else (option.votes.toFloat() / poll.voterCount).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PollMetadata(deadline: String, closed: Boolean) {
    Text(
        stringResource(if (closed) R.string.poll_closed else R.string.poll_open),
        color = if (closed) RoomMateTheme.colors.textSecondary else MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
    )
    Text(
        stringResource(R.string.poll_deadline_value, deadlineFormat.format(Instant.parse(deadline))),
        color = RoomMateTheme.colors.textSecondary,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun pollExpired(deadline: String) = produceState(
    initialValue = !Instant.parse(deadline).isAfter(Instant.now()),
    key1 = deadline,
) {
    val remaining = Duration.between(Instant.now(), Instant.parse(deadline)).toMillis()
    value = remaining <= 0
    if (remaining > 0) delay(remaining)
    value = true
}

@Composable
internal fun PollError(notice: PollNotice?, retry: (() -> Unit)? = null) {
    if (notice == null) return
    val text = when (notice) {
        PollNotice.Failed -> R.string.poll_failed
        PollNotice.Closed -> R.string.poll_already_closed
        PollNotice.NoAccess -> R.string.poll_no_access
    }
    Text(stringResource(text), color = MaterialTheme.colorScheme.error)
    if (retry != null) TextButton(onClick = retry) { Text(stringResource(R.string.poll_retry)) }
}
