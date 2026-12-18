package com.group6.roommate.feature.poll

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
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
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            TextButton(onClick = onCreate, enabled = state.notice != PollNotice.NoAccess) {
                Icon(painterResource(R.drawable.ic_room_add), contentDescription = null)
                Text(stringResource(R.string.poll_new), Modifier.padding(start = 8.dp))
            }
        }
        items(state.items, key = PollSummary::id) { poll ->
            val expired by pollExpired(poll.deadline)
            val closed = poll.status == "CLOSED" || expired
            RmCard(Modifier.fillMaxWidth().clickable { onDetail(poll.id) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_chat_poll),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = RoomMateTheme.colors.accent,
                            )
                            PollStatusPill(closed)
                        }
                        Text(
                            deadlineFormat.format(Instant.parse(poll.deadline)),
                            color = RoomMateTheme.colors.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(poll.question, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (state.loading || state.notice != null || state.items.isEmpty() || state.next != null) {
            item {
                when {
                    state.loading -> CircularProgressIndicator(Modifier.padding(8.dp))
                    state.notice != null -> PollError(state.notice) { model.loadList(roomId) }
                    state.items.isEmpty() -> Text(stringResource(R.string.poll_empty), color = RoomMateTheme.colors.textSecondary)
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
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            RmCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PollStatusPill(closed)
                        Icon(
                            painterResource(R.drawable.ic_chat_poll),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = RoomMateTheme.colors.accent,
                        )
                    }
                    Text(poll.question, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        stringResource(R.string.poll_deadline_value, deadlineFormat.format(Instant.parse(poll.deadline))),
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    PollError(state.notice)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        poll.options.forEach { option ->
                            PollChoice(option, poll, option.id in state.selection, enabled) { model.select(option.id) }
                        }
                    }
                    Text(
                        stringResource(R.string.poll_participation, poll.voterCount, poll.memberCount),
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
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
private fun PollStatusPill(closed: Boolean) {
    val colors = RoomMateTheme.colors
    val fg = if (closed) colors.success else colors.accent
    val alpha = if (colors.isDark) 0.20f else 0.12f
    Surface(shape = CircleShape, color = fg.copy(alpha = alpha)) {
        Text(
            stringResource(if (closed) R.string.poll_closed else R.string.poll_open),
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun PollChoice(option: PollOption, poll: PollDetail, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val colors = RoomMateTheme.colors
    val accent = colors.accent
    val fillFraction = if (poll.voterCount == 0) 0f else (option.votes.toFloat() / poll.voterCount).coerceIn(0f, 1f)
    val fillAlpha = if (colors.isDark) 0.24f else 0.14f
    val shape = RoundedCornerShape(12.dp)
    val semantics = if (poll.multiple) {
        Modifier.toggleable(selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onSelect() })
    } else {
        Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .border(BorderStroke(1.5.dp, if (selected) accent else colors.separator), shape)
            .then(semantics),
    ) {
        if (fillFraction > 0f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .fillMaxWidth(fillFraction)
                    .background(accent.copy(alpha = fillAlpha)),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val indicatorShape = if (poll.multiple) RoundedCornerShape(6.dp) else CircleShape
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(indicatorShape)
                    .background(if (selected) accent else Color.Transparent, indicatorShape)
                    .then(if (selected) Modifier else Modifier.border(1.5.dp, colors.textSecondary, indicatorShape)),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = Color.White,
                    )
                }
            }
            Text(option.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Text(
                stringResource(R.string.poll_votes, option.votes),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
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
