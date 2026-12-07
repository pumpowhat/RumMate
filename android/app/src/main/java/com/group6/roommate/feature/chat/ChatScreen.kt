package com.group6.roommate.feature.chat

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.group6.roommate.R
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.theme.RoomMateTheme
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

class ChatCaptureProvider : FileProvider(R.xml.chat_capture_paths)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatScreen(roomId: String, open: (RmRoutes.Feature) -> Unit, model: ChatViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val state by model.state.collectAsState()
    var draft by rememberSaveable(roomId) { mutableStateOf("") }
    var captureName by rememberSaveable(roomId) { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    var handledSend by rememberSaveable(roomId) { mutableIntStateOf(0) }

    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(state.sentCount) {
        if (state.sentCount != handledSend) {
            handledSend = state.sentCount
            if (state.sentText == draft) draft = ""
            model.draftCleared()
            if (list.layoutInfo.totalItemsCount > 0) list.scrollToItem(0)
        }
    }
    LaunchedEffect(state.messages.size, state.endReached, state.loadError) {
        if (state.messages.isEmpty() || state.endReached || state.loadError != null) return@LaunchedEffect
        val lastMessage = state.messages.lastIndex
        snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.index >= lastMessage } }
            .collect { oldestVisible -> if (oldestVisible) model.loadOlder() }
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.sendPhoto(uri, capture = null)
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val capture = captureName?.let { File(captureDirectory(context), it) }
        captureName = null
        if (capture != null) {
            if (success) model.sendPhoto(captureUri(context, capture), capture)
            else capture.delete()
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        PullToRefreshBox(
            isRefreshing = state.loading == ChatPage.Latest && state.messages.isNotEmpty(),
            onRefresh = model::refresh,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            if (state.messages.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                    when {
                        state.loadError != null -> ChatNotice(stringResource(R.string.chat_load_failed), model::refresh)
                        state.loading != null -> CircularProgressIndicator()
                        else -> Text(
                            stringResource(R.string.chat_empty),
                            color = RoomMateTheme.colors.textSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = list,
                    reverseLayout = true,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(state.messages, key = ChatMessage::id) { message ->
                        ChatBubble(message, model::photoUrl)
                    }
                    if (state.loading == ChatPage.Older || state.loadError == ChatPage.Older) {
                        item(key = "history-status") {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                if (state.loadError == ChatPage.Older) {
                                    ChatNotice(stringResource(R.string.chat_history_failed), model::loadOlder)
                                } else {
                                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.messages.isNotEmpty() && state.loadError == ChatPage.Latest) {
            Box(Modifier.padding(horizontal = 12.dp)) {
                ChatNotice(stringResource(R.string.chat_load_failed), model::refresh)
            }
        }
        ChatComposer(
            draft = draft,
            onDraftChanged = { draft = it },
            state = state,
            send = { model.sendText(draft) },
            retryPhoto = model::retryPhoto,
            pick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            capture = {
                try {
                    val directory = captureDirectory(context).apply { mkdirs() }
                    val file = File.createTempFile("chat-", ".jpg", directory)
                    captureName = file.name
                    takePhoto.launch(captureUri(context, file))
                } catch (_: ActivityNotFoundException) {
                    captureName?.let { File(captureDirectory(context), it).delete() }
                    captureName = null
                    model.cameraUnavailable()
                } catch (_: IOException) {
                    captureName = null
                    model.cameraUnavailable()
                }
            },
            receipt = { open(RmRoutes.Receipt) },
        )
    }
}

@Composable
private fun ChatComposer(
    draft: String,
    onDraftChanged: (String) -> Unit,
    state: ChatState,
    send: () -> Unit,
    retryPhoto: () -> Unit,
    pick: () -> Unit,
    capture: () -> Unit,
    receipt: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.background) {
        Column {
            HorizontalDivider(color = RoomMateTheme.colors.separator)
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.uploadProgress?.let { progress ->
                    Text(stringResource(R.string.chat_uploading), style = MaterialTheme.typography.labelMedium)
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
                when (state.sendError) {
                    ChatSendError.Text -> ChatNotice(
                        stringResource(R.string.chat_send_failed),
                        send.takeIf { draft.isNotBlank() },
                    )
                    ChatSendError.Photo -> ChatNotice(stringResource(R.string.chat_upload_failed), retryPhoto)
                    ChatSendError.InvalidPhoto -> ChatNotice(stringResource(R.string.chat_invalid_photo))
                    ChatSendError.PhotoUnavailable -> ChatNotice(stringResource(R.string.chat_photo_unavailable))
                    null -> Unit
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val photoChipColors = AssistChipDefaults.assistChipColors(containerColor = scheme.surface)
                    AssistChip(
                        onClick = pick,
                        label = { Text(stringResource(R.string.chat_pick_photo)) },
                        enabled = !state.sending,
                        shape = CircleShape,
                        border = null,
                        colors = photoChipColors,
                    )
                    AssistChip(
                        onClick = capture,
                        label = { Text(stringResource(R.string.chat_take_photo)) },
                        enabled = !state.sending,
                        shape = CircleShape,
                        border = null,
                        colors = photoChipColors,
                    )
                    AssistChip(
                        onClick = receipt,
                        label = { Text(stringResource(R.string.chat_receipt)) },
                        shape = CircleShape,
                        border = null,
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = scheme.primary,
                            labelColor = scheme.onPrimary,
                        ),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val inputLabel = stringResource(R.string.chat_input_label)
                    TextField(
                        value = draft,
                        onValueChange = onDraftChanged,
                        modifier = Modifier.weight(1f).semantics { contentDescription = inputLabel },
                        placeholder = { Text(stringResource(R.string.chat_hint)) },
                        maxLines = 4,
                        shape = RoundedCornerShape(28.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = scheme.surface,
                            unfocusedContainerColor = scheme.surface,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                    val sendLabel = stringResource(R.string.chat_send)
                    FilledIconButton(
                        onClick = send,
                        enabled = draft.isNotBlank() && !state.sending,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = sendLabel },
                    ) {
                        Text("↑", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage, loadPhoto: suspend (String) -> String?) {
    val theme = MaterialTheme.colorScheme
    val content = message.content
    if (message.type == "SYSTEM") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (!content.isNullOrBlank()) {
                Text(
                    content,
                    Modifier.background(theme.surface, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        return
    }

    val mine = message.isMine
    val radius = 18.dp
    val shape = RoundedCornerShape(
        topStart = radius,
        topEnd = radius,
        bottomStart = if (mine) radius else 5.dp,
        bottomEnd = if (mine) 5.dp else radius,
    )
    val senderName = message.sender?.displayName.orEmpty()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) {
            Box(
                Modifier.size(28.dp).background(theme.primary.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(senderName.take(1).uppercase(), color = theme.primary, style = MaterialTheme.typography.labelMedium)
            }
        }
        Column(
            Modifier.fillMaxWidth(0.80f),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (!mine && senderName.isNotBlank()) {
                Text(senderName, Modifier.padding(horizontal = 6.dp), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.labelMedium)
            }
            if (!content.isNullOrBlank()) {
                Text(
                    content,
                    Modifier.background(if (mine) theme.primary else theme.surface, shape).padding(horizontal = 14.dp, vertical = 9.dp),
                    color = if (mine) theme.onPrimary else theme.onSurface,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            message.attachments.forEach { attachment ->
                ChatPhoto(attachment.fileId, loadPhoto, Modifier.width(232.dp).aspectRatio(1.45f).clip(shape))
            }
            val time = remember(message.createdAt) { chatTime(message.createdAt) }
            if (time != null) {
                Text(time, Modifier.padding(horizontal = 6.dp), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ChatPhoto(id: String, fetchUrl: suspend (String) -> String?, modifier: Modifier) {
    val context = LocalContext.current
    var attempt by remember(id) { mutableIntStateOf(0) }
    var url by remember(id) { mutableStateOf<String?>(null) }
    var failed by remember(id) { mutableStateOf(false) }
    var loaded by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id, attempt) {
        failed = false
        loaded = false
        url = null
        url = fetchUrl(id)
        failed = url == null
    }

    Box(modifier.background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
        if (failed) {
            ChatNotice(stringResource(R.string.chat_image_failed)) { attempt++ }
        } else {
            val image = url
            if (image != null) {
                AsyncImage(
                    model = remember(image) {
                        // Signed links change on every fetch, so cache by file ID instead:
                        // scrolling back to a photo then reuses it without a download.
                        ImageRequest.Builder(context).data(image).memoryCacheKey(id).diskCacheKey(id).build()
                    },
                    contentDescription = stringResource(R.string.chat_image),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    onSuccess = { loaded = true },
                    onError = { failed = true },
                )
            }
            if (!loaded) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun ChatNotice(message: String, retry: (() -> Unit)? = null) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        if (retry != null) TextButton(onClick = retry) { Text(stringResource(R.string.chat_retry)) }
    }
}

private fun captureDirectory(context: Context) = context.cacheDir.resolve("chat-captures")

private fun captureUri(context: Context, file: File) =
    FileProvider.getUriForFile(context, "${context.packageName}.chat-capture", file)

private fun chatTime(timestamp: String): String? = try {
    DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()).format(Instant.parse(timestamp))
} catch (_: DateTimeParseException) {
    null
}
