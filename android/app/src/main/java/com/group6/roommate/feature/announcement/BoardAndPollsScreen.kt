package com.group6.roommate.feature.announcement

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.feature.admin.ReportSheet
import com.group6.roommate.feature.admin.ReportSubject
import com.group6.roommate.feature.admin.ReportTarget
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BoardAndPollsScreen(
    roomId: String,
    initialTab: Int = 0,
    onCreateEvent: () -> Unit,
    pollsTab: @Composable () -> Unit,
    eventsTab: @Composable () -> Unit,
) {
    val model: AnnouncementsViewModel = hiltViewModel()
    val state by model.state.collectAsState()
    var tab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    var deletion by rememberSaveable { mutableStateOf<String?>(null) }
    var reportedId by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val message = state.notice?.let { stringResource(it.label()) }

    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            model.clearNotice()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RmSegmented(
                    listOf(
                        stringResource(R.string.board_announcements),
                        stringResource(R.string.board_polls),
                        stringResource(R.string.board_events),
                    ),
                    tab,
                    { tab = it },
                    Modifier.weight(1f),
                )
                if (tab == 0) {
                    IconButton(onClick = { model.edit(null) }, enabled = !state.busy) {
                        Icon(
                            painterResource(R.drawable.ic_room_add),
                            stringResource(R.string.announcement_create),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else if (tab == 2) {
                    IconButton(onClick = onCreateEvent) {
                        Icon(
                            painterResource(R.drawable.ic_room_add),
                            stringResource(R.string.event_create),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            when (tab) {
                0 -> PullToRefreshBox(
                    isRefreshing = state.refreshing,
                    onRefresh = { if (!state.busy) model.refresh() },
                    modifier = Modifier.weight(1f),
                ) {
                    AnnouncementFeed(state, model, onReport = { reportedId = it }) { deletion = it }
                }
                1 -> pollsTab()
                else -> eventsTab()
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    val draft = state.draft
    val readers = state.readers
    val detail = state.detail
    when {
        draft != null -> AnnouncementEditor(draft, state.draftError, state.busy, model)
        readers != null -> AnnouncementReaders(readers, { model.readers(readers.postId) }, model::dismissReaders)
        detail != null -> AnnouncementDetail(detail, model::photoUrl, { model.readers(detail.id) }, model::dismissDetail)
    }
    reportedId?.let { id ->
        // Kept while the form is open, even if the post is deleted meanwhile.
        val text = remember(id) { state.items.find { it.id == id }?.let { it.title ?: it.body }.orEmpty() }
        ReportSheet(roomId, ReportSubject(ReportTarget.Announcement, id, text), onDismiss = { reportedId = null })
    }
    deletion?.let { id ->
        AlertDialog(
            onDismissRequest = { deletion = null },
            title = { Text(stringResource(R.string.announcement_delete_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletion = null
                        model.delete(id)
                    },
                    enabled = !state.busy,
                ) {
                    Text(stringResource(R.string.announcement_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletion = null }) { Text(stringResource(R.string.room_cancel)) }
            },
        )
    }
}

@Composable
private fun AnnouncementFeed(
    state: AnnouncementsState,
    model: AnnouncementsViewModel,
    onReport: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.items.isEmpty() && !state.loading && !state.feedFailed) {
            item {
                Text(
                    stringResource(R.string.announcement_empty),
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = RoomMateTheme.colors.textSecondary,
                )
            }
        }
        items(state.items, key = Announcement::id) { post ->
            AnnouncementCard(
                post,
                state.busy,
                fetchPhoto = model::photoUrl,
                onOpen = { model.show(post) },
                onReaders = { model.readers(post.id) },
                onEdit = { model.edit(post) },
                onPin = { model.setPinned(post) },
                onReport = { onReport(post.id) },
                onDelete = { onDelete(post.id) },
            )
        }
        item {
            when {
                state.loading && !state.refreshing -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                }
                state.feedFailed -> Column {
                    Text(stringResource(R.string.announcement_feed_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = model::refresh) { Text(stringResource(R.string.room_retry)) }
                }
                state.nextCursor != null -> TextButton(onClick = model::more, enabled = !state.busy) {
                    Text(stringResource(R.string.announcement_more))
                }
            }
        }
    }
}

@Composable
private fun AnnouncementCard(
    post: Announcement,
    busy: Boolean,
    fetchPhoto: suspend (String) -> String?,
    onOpen: () -> Unit,
    onReaders: () -> Unit,
    onEdit: () -> Unit,
    onPin: () -> Unit,
    onReport: () -> Unit,
    onDelete: () -> Unit,
) {
    RmCard(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        val scheme = MaterialTheme.colorScheme
        val pinTintAlpha = if (RoomMateTheme.colors.isDark) 0.18f else 0.10f
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AnnouncementAvatar(post.author.displayName, post.author.avatarUrl)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(post.author.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    boardDate(post.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = RoomMateTheme.colors.textSecondary,
                )
            }
            if (post.pinnedAt != null) {
                Surface(shape = CircleShape, color = scheme.primary.copy(alpha = pinTintAlpha)) {
                    Text(
                        stringResource(R.string.announcement_pinned),
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.primary,
                    )
                }
            }
            AnnouncementMenu(post, busy, onEdit, onPin, onReport, onDelete)
        }
        post.title?.let {
            Text(it, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium)
        }
        Text(
            post.body,
            Modifier.padding(top = if (post.title == null) 10.dp else 4.dp),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        post.imageFileId?.let {
            AnnouncementPhoto(it, fetchPhoto, Modifier.padding(top = 12.dp))
        }
        TextButton(onClick = onReaders) { Text(announcementReadLabel(post)) }
    }
}

@Composable
private fun AnnouncementMenu(
    post: Announcement,
    busy: Boolean,
    onEdit: () -> Unit,
    onPin: () -> Unit,
    onReport: () -> Unit,
    onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = !busy) {
            Icon(painterResource(R.drawable.ic_announcement_more), stringResource(R.string.announcement_actions))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (post.canEdit) {
                DropdownMenuItem(text = { Text(stringResource(R.string.announcement_edit)) }, onClick = { open = false; onEdit() })
            }
            if (post.canPin) {
                val label = if (post.pinnedAt == null) R.string.announcement_pin else R.string.announcement_unpin
                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { open = false; onPin() })
            }
            // Only the author can edit, so this is someone else's post.
            if (!post.canEdit) {
                DropdownMenuItem(text = { Text(stringResource(R.string.report_action)) }, onClick = { open = false; onReport() })
            }
            if (post.canDelete) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.announcement_delete), color = MaterialTheme.colorScheme.error) },
                    onClick = { open = false; onDelete() },
                )
            }
        }
    }
}

@Composable
internal fun announcementReadLabel(post: Announcement): String =
    stringResource(R.string.announcement_read_count, post.readCount, post.readerTotal)

@StringRes
internal fun BoardNotice.label(): Int = when (this) {
    BoardNotice.Gone -> R.string.announcement_gone
    BoardNotice.Failed -> R.string.announcement_action_failed
    BoardNotice.UploadFailed -> R.string.announcement_upload_failed
}

private val boardDateFormat =
    DateTimeFormatter.ofPattern("HH:mm · dd/MM/yyyy").withZone(ZoneId.of("Asia/Ho_Chi_Minh"))

internal fun boardDate(value: String): String =
    runCatching { boardDateFormat.format(Instant.parse(value)) }.getOrDefault(value)
