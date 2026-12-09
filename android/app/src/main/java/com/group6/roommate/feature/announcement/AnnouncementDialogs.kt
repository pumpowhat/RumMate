package com.group6.roommate.feature.announcement

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.RoomMateTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnnouncementEditor(
    draft: AnnouncementDraft,
    error: BoardNotice?,
    busy: Boolean,
    model: AnnouncementsViewModel,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.changeDraft { it.copy(pickedImage = uri, imageFileId = null) }
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = model::dismissDraft,
        sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (draft.id == null) R.string.announcement_create else R.string.announcement_edit),
                style = MaterialTheme.typography.titleLarge,
            )
            RmTextField(
                draft.title,
                { value -> model.changeDraft { it.copy(title = value) } },
                stringResource(R.string.announcement_title),
                enabled = !busy,
            )
            OutlinedTextField(
                value = draft.body,
                onValueChange = { value -> model.changeDraft { it.copy(body = value) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.announcement_content)) },
                enabled = !busy,
                minLines = 3,
                maxLines = 6,
                shape = MaterialTheme.shapes.small,
            )
            when {
                draft.pickedImage != null -> AsyncImage(
                    draft.pickedImage,
                    stringResource(R.string.announcement_photo),
                    Modifier.fillMaxWidth().aspectRatio(2.35f).clip(MaterialTheme.shapes.medium),
                    contentScale = ContentScale.Crop,
                )
                draft.imageFileId != null -> AnnouncementPhoto(draft.imageFileId, model::photoUrl)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    enabled = !busy,
                ) { Text(stringResource(R.string.announcement_pick_photo)) }
                if (draft.pickedImage != null || draft.imageFileId != null) {
                    TextButton(
                        onClick = { model.changeDraft { it.copy(pickedImage = null, imageFileId = null) } },
                        enabled = !busy,
                    ) { Text(stringResource(R.string.announcement_remove_photo)) }
                }
            }
            error?.let { Text(stringResource(it.label()), color = MaterialTheme.colorScheme.error) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    stringResource(R.string.room_cancel), model::dismissDraft,
                    modifier = Modifier.weight(1f), variant = RmButtonVariant.Secondary, enabled = !busy,
                )
                RmButton(
                    stringResource(if (draft.id == null) R.string.announcement_submit else R.string.announcement_save),
                    model::save,
                    modifier = Modifier.weight(1f),
                    enabled = draft.body.isNotBlank() && !busy,
                    loading = busy,
                )
            }
        }
    }
}

@Composable
internal fun AnnouncementDetail(
    post: Announcement,
    fetchPhoto: suspend (String) -> String?,
    readBy: () -> Unit,
    dismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(post.title ?: stringResource(R.string.board_announcements)) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AnnouncementAvatar(post.author.displayName, post.author.avatarUrl)
                    Column {
                        Text(post.author.displayName, style = MaterialTheme.typography.labelLarge)
                        Text(boardDate(post.createdAt), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(post.body, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                post.imageFileId?.let { AnnouncementPhoto(it, fetchPhoto) }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.announcement_close)) } },
        dismissButton = { TextButton(onClick = readBy) { Text(announcementReadLabel(post)) } },
    )
}

@Composable
internal fun AnnouncementReaders(panel: ReadersPanel, retry: () -> Unit, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.announcement_readers)) },
        text = {
            val people = panel.people
            when {
                panel.failed -> Column {
                    Text(stringResource(R.string.announcement_readers_failed))
                    TextButton(onClick = retry) { Text(stringResource(R.string.room_retry)) }
                }
                people == null -> Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                }
                people.isEmpty() -> Text(stringResource(R.string.announcement_no_readers))
                else -> LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 350.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(people) { reader ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AnnouncementAvatar(reader.displayName, reader.avatarUrl)
                            Column {
                                Text(reader.displayName, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    boardDate(reader.readAt),
                                    color = RoomMateTheme.colors.textSecondary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.announcement_close)) } },
    )
}

@Composable
internal fun AnnouncementPhoto(id: String, fetch: suspend (String) -> String?, modifier: Modifier = Modifier) {
    var retry by remember(id) { mutableIntStateOf(0) }
    var failed by remember(id, retry) { mutableStateOf(false) }
    val url by produceState<String?>(null, id, retry) {
        value = null
        value = fetch(id)
        failed = value == null
    }
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier.fillMaxWidth().aspectRatio(2.35f).clip(shape).background(RoomMateTheme.colors.input),
        contentAlignment = Alignment.Center,
    ) {
        if (failed) {
            TextButton(onClick = { retry++ }) {
                Text(stringResource(R.string.announcement_photo_failed) + " " + stringResource(R.string.room_retry))
            }
        } else if (url != null) {
            AsyncImage(
                url,
                stringResource(R.string.announcement_photo),
                Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                onError = { failed = true },
            )
        } else {
            CircularProgressIndicator(Modifier.size(22.dp))
        }
    }
}

@Composable
internal fun AnnouncementAvatar(name: String, url: String?) {
    Box(
        Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(name.trim().take(1).uppercase(), color = MaterialTheme.colorScheme.primary)
        if (!url.isNullOrBlank()) AsyncImage(url, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
    }
}
