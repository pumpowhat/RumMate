package com.group6.roommate.feature.chat

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.admin.ReportSheet
import com.group6.roommate.feature.admin.ReportSubject
import com.group6.roommate.feature.admin.ReportTarget
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.RoomMateTheme
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class ChatCaptureProvider : FileProvider(R.xml.chat_capture_paths)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatScreen(roomId: String, open: (RmRoutes.Feature) -> Unit, model: ChatViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val state by model.state.collectAsState()
    var draft by rememberSaveable(roomId) { mutableStateOf("") }
    var captureName by rememberSaveable(roomId) { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var selectedMessageId by rememberSaveable(roomId) { mutableStateOf<String?>(null) }
    var reportedMessageId by rememberSaveable(roomId) { mutableStateOf<String?>(null) }
    var viewingPhotoId by rememberSaveable(roomId) { mutableStateOf<String?>(null) }
    val photoSizes = remember(roomId) { mutableStateMapOf<String, Pair<Int, Int>>() }
    var jumpingToPin by remember(roomId) { mutableStateOf(false) }
    var handledSend by rememberSaveable(roomId) { mutableIntStateOf(0) }
    val latestId = state.messages.firstOrNull()?.id
    val renderedMessages by rememberUpdatedState(state.messages)

    LaunchedEffect(roomId) { model.open(roomId) }
    // Realtime only while the chat is on screen: Home or another app closes the socket.
    LaunchedEffect(roomId, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.listen() }
    }
    LaunchedEffect(state.sentCount) {
        if (state.sentCount != handledSend) {
            handledSend = state.sentCount
            if (state.sentText == draft) draft = ""
            model.draftCleared()
            if (list.layoutInfo.totalItemsCount > 0) list.scrollToItem(0)
        }
    }
    LaunchedEffect(latestId) {
        if (latestId != null && list.firstVisibleItemIndex <= 1 && !list.isScrollInProgress) {
            list.scrollToItem(0)
        }
    }
    LaunchedEffect(latestId, state.offline, state.room?.memberId, lifecycle) {
        if (latestId == null || state.offline || state.room == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == latestId } }
                .collect { atLatest -> if (atLatest) model.markRead(latestId) }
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
        val capture = captureName?.let { File(chatCaptureDirectory(context), it) }
        captureName = null
        if (capture != null) {
            if (success) model.sendPhoto(chatCaptureUri(context, capture), capture)
            else capture.delete()
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        if (state.offline) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                Text(
                    stringResource(R.string.chat_offline),
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        state.room?.pinnedMessage?.let { pinned ->
            PinnedMessageBar(pinned, !jumpingToPin) {
                scope.launch {
                    jumpingToPin = true
                    try {
                        if (model.revealPinned(pinned.id)) {
                            // A reload can drop the older page again; give up rather than wait forever.
                            val position = withTimeoutOrNull(2_000) {
                                snapshotFlow { renderedMessages.indexOfFirst { it.id == pinned.id } }
                                    .first { it >= 0 }
                            }
                            if (position != null) list.scrollToItem(position)
                        }
                    } finally {
                        jumpingToPin = false
                    }
                }
            }
        }
        PullToRefreshBox(
            isRefreshing = state.loading == ChatPage.Latest && state.messages.isNotEmpty(),
            onRefresh = model::refresh,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            if (state.messages.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                    when {
                        state.denied -> ChatNotice(stringResource(R.string.chat_denied))
                        state.loadError != null && !state.offline -> ChatNotice(stringResource(R.string.chat_load_failed), model::refresh)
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
                        Column {
                            ChatBubble(
                                message,
                                model::photoUrl,
                                photoSizes = photoSizes,
                                onPhotoMeasured = { id, size -> photoSizes[id] = size },
                                onOpenPhoto = { viewingPhotoId = it },
                                onLongPress = { selectedMessageId = message.id },
                                openCard = { route -> open(route) },
                            )
                            if (message.id == latestId) {
                                val readers = state.room?.readers.orEmpty().filter {
                                    it.memberId != state.room?.memberId && it.lastReadMessageId == message.id
                                }
                                if (readers.isNotEmpty()) ChatSeen(readers)
                            }
                        }
                    }
                    if (state.loading == ChatPage.Older || state.loadError == ChatPage.Older) {
                        item(key = "history-status") {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                if (state.loadError == ChatPage.Older) {
                                    ChatNotice(stringResource(R.string.chat_history_failed)) { model.loadOlder() }
                                } else {
                                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.messages.isNotEmpty() && state.loadError == ChatPage.Latest && !state.offline) {
            Box(Modifier.padding(horizontal = 12.dp)) {
                ChatNotice(stringResource(R.string.chat_load_failed), model::refresh)
            }
        }
        if (state.actionFailed) {
            Box(Modifier.padding(horizontal = 12.dp)) { ChatNotice(stringResource(R.string.chat_action_failed)) }
        }
        // A former member can no longer post here.
        if (!state.denied) {
            ChatComposer(
                draft = draft,
                onDraftChanged = { draft = it },
                state = state,
                send = { model.sendText(draft) },
                retryPhoto = model::retryPhoto,
                pick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                capture = {
                    try {
                        val directory = chatCaptureDirectory(context).apply { mkdirs() }
                        val file = File.createTempFile("chat-", ".jpg", directory)
                        captureName = file.name
                        takePhoto.launch(chatCaptureUri(context, file))
                    } catch (_: ActivityNotFoundException) {
                        captureName?.let { File(chatCaptureDirectory(context), it).delete() }
                        captureName = null
                        model.cameraUnavailable()
                    } catch (_: IOException) {
                        captureName = null
                        model.cameraUnavailable()
                    }
                },
                receipt = { open(RmRoutes.Receipt()) },
                newExpense = { open(RmRoutes.NewExpense()) },
                poll = { open(RmRoutes.NewPoll(fromChat = true)) },
            )
        }
    }

    state.messages.find { it.id == selectedMessageId }?.let { message ->
        ChatActions(
            message = message,
            canPin = state.room?.canPin == true,
            myReaction = message.reactions.find { it.memberId == state.room?.memberId }?.emoji,
            dismiss = { selectedMessageId = null },
            react = { emoji -> model.react(message.id, emoji) },
            pin = { model.pin(message.id) },
            report = { reportedMessageId = message.id }.takeIf { !message.isMine && message.sender != null },
        )
    }

    reportedMessageId?.let { id ->
        // Kept while the form is open, even if the message is deleted meanwhile.
        val text = remember(id) { state.messages.find { it.id == id }?.content }
        ReportSheet(
            roomId = roomId,
            subject = ReportSubject(ReportTarget.Message, id, text ?: stringResource(R.string.report_photo_message)),
            onDismiss = { reportedMessageId = null },
        )
    }

    viewingPhotoId?.let { fileId ->
        ChatPhotoViewer(
            fileId = fileId,
            fetchUrl = model::photoUrl,
            onClose = { viewingPhotoId = null },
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
    newExpense: () -> Unit,
    poll: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var showAttachments by remember { mutableStateOf(false) }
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
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChatQuickAction(R.string.chat_receipt, R.drawable.ic_camera, receipt, primary = true)
                    ChatQuickAction(R.string.chat_new_expense, R.drawable.ic_room_add, newExpense)
                    ChatQuickAction(R.string.chat_create_poll, R.drawable.ic_chat_poll, poll)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        val attachLabel = stringResource(R.string.chat_attach)
                        IconButton(
                            onClick = { showAttachments = true },
                            enabled = !state.sending,
                            modifier = Modifier.semantics { contentDescription = attachLabel },
                        ) {
                            Text("+", style = MaterialTheme.typography.headlineSmall, color = scheme.primary)
                        }
                        DropdownMenu(expanded = showAttachments, onDismissRequest = { showAttachments = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.chat_pick_photo)) }, onClick = {
                                showAttachments = false
                                pick()
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.chat_take_photo)) }, onClick = {
                                showAttachments = false
                                capture()
                            })
                        }
                    }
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
                        modifier = Modifier.size(44.dp).semantics { contentDescription = sendLabel },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = ButtonBlue,
                            contentColor = Color.White,
                            disabledContainerColor = RoomMateTheme.colors.textSecondary.copy(alpha = 0.35f),
                            disabledContentColor = Color.White.copy(alpha = 0.8f),
                        ),
                    ) {
                        Icon(painterResource(R.drawable.ic_arrow_up), contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatQuickAction(label: Int, icon: Int, onClick: () -> Unit, primary: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    AssistChip(
        onClick = onClick,
        leadingIcon = {
            Icon(
                painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        },
        label = { Text(stringResource(label), maxLines = 1, fontWeight = FontWeight.SemiBold) },
        shape = CircleShape,
        border = null,
        colors = AssistChipDefaults.assistChipColors(
            containerColor = if (primary) ButtonBlue else colors.surface,
            labelColor = if (primary) Color.White else colors.onSurface,
            leadingIconContentColor = if (primary) Color.White else colors.onSurface,
        ),
    )
}

@Composable
private fun PinnedMessageBar(message: PinnedChatMessage, enabled: Boolean, onClick: () -> Unit) {
    val text = message.expenseTitle ?: message.content ?: when (message.type) {
        "IMAGE" -> stringResource(R.string.chat_image)
        "RECEIPT" -> stringResource(R.string.chat_receipt_message)
        "EXPENSE_CARD" -> stringResource(R.string.chat_expense_deleted)
        else -> stringResource(R.string.chat_pinned_message)
    }
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(14.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_announcement_pin),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colors.primary,
            )
            Text(
                stringResource(R.string.chat_pin_banner, text),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatActions(
    message: ChatMessage,
    canPin: Boolean,
    myReaction: String?,
    dismiss: () -> Unit,
    react: (String) -> Unit,
    pin: () -> Unit,
    report: (() -> Unit)?,
) {
    ModalBottomSheet(onDismissRequest = dismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Text(stringResource(R.string.chat_react), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf("👍", "❤️", "😂", "🎉", "😮").forEach { emoji ->
                    TextButton(onClick = { dismiss(); react(emoji) }) {
                        Text(
                            emoji,
                            Modifier.background(
                                if (emoji == myReaction) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else Color.Transparent,
                                CircleShape,
                            ).padding(4.dp),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                }
            }
            if (canPin) {
                TextButton(onClick = { dismiss(); pin() }) {
                    Text(stringResource(if (message.pin == null) R.string.chat_pin else R.string.chat_unpin))
                }
            }
            if (report != null) {
                TextButton(onClick = { dismiss(); report() }) {
                    Text(stringResource(R.string.report_action), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun ChatSeen(readers: List<ChatReader>) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.chat_seen),
            color = RoomMateTheme.colors.textSecondary,
            style = MaterialTheme.typography.labelSmall,
        )
        readers.forEach { ChatAvatar(it.displayName, it.avatarUrl, Modifier.size(20.dp), announceName = true) }
    }
}

@Composable
private fun ChatAvatar(name: String, url: String?, modifier: Modifier, announceName: Boolean = false) {
    MemberAvatar(name = name, modifier = modifier, avatarUrl = url, size = 28.dp, announceName = announceName)
}

@Composable
private fun ChatExpenseCard(expense: ChatExpense, shape: RoundedCornerShape) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val greenAlpha = if (colors.isDark) 0.18f else 0.12f
    Surface(
        modifier = Modifier.width(252.dp),
        shape = shape,
        color = scheme.surface,
        border = BorderStroke(1.dp, colors.separator),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_receipt),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = scheme.primary,
                )
                Text(
                    stringResource(R.string.chat_expense_badge),
                    color = scheme.primary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(expense.title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface, fontWeight = FontWeight.SemiBold)
            Text(
                formatVnd(expense.amount),
                style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                color = scheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.chat_expense_payer, expense.payerName),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            HorizontalDivider(color = colors.separator, thickness = 0.5.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(shape = CircleShape, color = colors.success.copy(alpha = greenAlpha)) {
                    Text(
                        stringResource(R.string.chat_receipt_confirmed),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        color = colors.success,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatPollCard(poll: ChatPoll, shape: RoundedCornerShape) {
    val theme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    Surface(
        modifier = Modifier.width(252.dp),
        shape = shape,
        color = theme.surface,
        border = BorderStroke(1.dp, colors.separator),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_chat_poll),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.accent,
                )
                Text(
                    stringResource(R.string.poll_tab).uppercase(),
                    color = colors.accent,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(poll.question, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.poll_votes, poll.voterCount),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun ChatReceiptCard(
    receipt: ChatReceipt,
    loadPhoto: suspend (String) -> String?,
    shape: RoundedCornerShape,
) {
    val theme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val (statusText, statusColor) = when (receipt.status) {
        "DRAFT" -> R.string.chat_receipt_pending to colors.warning
        "CANCELLED" -> R.string.chat_receipt_cancelled to colors.textSecondary
        else -> R.string.chat_receipt_confirmed to colors.success
    }
    Surface(
        modifier = Modifier.width(240.dp),
        shape = shape,
        color = theme.surface,
        border = BorderStroke(1.dp, colors.separator),
    ) {
        Column {
            ChatPhoto(receipt.fileId, loadPhoto, Modifier.fillMaxWidth().aspectRatio(1.6f))
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    receipt.store?.takeIf { it.isNotBlank() } ?: stringResource(R.string.chat_receipt_message),
                    style = MaterialTheme.typography.titleMedium,
                    color = theme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    formatVnd(receipt.total),
                    style = MaterialTheme.typography.titleLarge,
                    color = theme.primary,
                )
                Text(
                    stringResource(statusText),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = statusColor,
                )
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessage,
    loadPhoto: suspend (String) -> String?,
    photoSizes: Map<String, Pair<Int, Int>>,
    onPhotoMeasured: (String, Pair<Int, Int>) -> Unit,
    onOpenPhoto: (String) -> Unit,
    onLongPress: () -> Unit,
    openCard: (RmRoutes.Feature) -> Unit,
) {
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
    val isCard = message.expense != null || message.poll != null || message.receipt != null
    val radius = 18.dp
    val shape = RoundedCornerShape(
        topStart = radius,
        topEnd = radius,
        bottomStart = if (mine || isCard) radius else 5.dp,
        bottomEnd = if (mine && !isCard) 5.dp else radius,
    )
    val senderName = message.sender?.displayName.orEmpty()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) {
            ChatAvatar(senderName, message.sender?.avatarUrl, Modifier.size(28.dp))
        }
        Column(
            Modifier.fillMaxWidth(0.80f),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (!mine && senderName.isNotBlank()) {
                Text(senderName, Modifier.padding(horizontal = 6.dp), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.labelMedium)
            }
            val actionsLabel = stringResource(R.string.chat_message_actions)
            val currentLongPress by rememberUpdatedState(onLongPress)
            val card = message.poll?.let { RmRoutes.PollDetail(it.id) }
                ?: message.expense?.let { RmRoutes.ExpenseDetail(it.id) }
                ?: message.receipt?.let { RmRoutes.Receipt(it.id) }
            val gestures = if (card != null) {
                Modifier.combinedClickable(onClick = { openCard(card) }, onLongClickLabel = actionsLabel, onLongClick = onLongPress)
            } else {
                Modifier.pointerInput(message.id) { detectTapGestures(onLongPress = { currentLongPress() }) }
                    .semantics { onLongClick(actionsLabel) { currentLongPress(); true } }
            }
            Column(
                Modifier.clip(shape).then(gestures),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (!content.isNullOrBlank()) {
                    Text(
                        content,
                        Modifier.background(if (mine) ButtonBlue else theme.surface, shape).padding(horizontal = 14.dp, vertical = 9.dp),
                        color = if (mine) Color.White else theme.onSurface,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                message.expense?.let { ChatExpenseCard(it, shape) }
                message.poll?.let { ChatPollCard(it, shape) }
                message.receipt?.let { ChatReceiptCard(it, loadPhoto, shape) }
                if (message.type == "EXPENSE_CARD" && message.expense == null) {
                    // The server drops the details of a deleted expense.
                    Text(
                        stringResource(R.string.chat_expense_deleted),
                        Modifier.background(theme.surface, shape).padding(horizontal = 14.dp, vertical = 9.dp),
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (message.receipt == null) {
                    val openImageLabel = stringResource(R.string.chat_open_image)
                    message.attachments.forEach { attachment ->
                        val (previewWidth, previewHeight) = photoSizes[attachment.fileId]
                            ?.let { (width, height) -> chatPhotoPreviewSize(width, height) }
                            ?: chatPhotoPreviewSize(0, 0)
                        ChatPhoto(
                            id = attachment.fileId,
                            fetchUrl = loadPhoto,
                            modifier = Modifier
                                .width(previewWidth.dp)
                                .height(previewHeight.dp)
                                .clip(shape),
                            onMeasured = { width, height -> onPhotoMeasured(attachment.fileId, width to height) },
                            onClickLabel = openImageLabel,
                            onClick = { onOpenPhoto(attachment.fileId) },
                            onLongClickLabel = actionsLabel,
                            onLongClick = onLongPress,
                        )
                    }
                }
            }
            if (message.reactions.isNotEmpty()) {
                val reactions = message.reactions.groupingBy(ChatReaction::emoji).eachCount()
                Text(
                    reactions.entries.joinToString("  ") { (emoji, count) -> if (count == 1) emoji else "$emoji $count" },
                    Modifier.background(theme.surface, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            val time = remember(message.createdAt) { chatTime(message.createdAt) }
            if (time != null) {
                Text(time, Modifier.padding(horizontal = 6.dp), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ChatPhoto(
    id: String,
    fetchUrl: suspend (String) -> String?,
    modifier: Modifier,
    onMeasured: ((Int, Int) -> Unit)? = null,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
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

    val interactive = if (!failed && onClick != null) {
        Modifier.combinedClickable(
            onClickLabel = onClickLabel,
            onClick = onClick,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
        )
    } else {
        Modifier
    }

    Box(modifier.then(interactive).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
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
                    onSuccess = { success ->
                        loaded = true
                        val drawable = success.result.drawable
                        if (drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
                            onMeasured?.invoke(drawable.intrinsicWidth, drawable.intrinsicHeight)
                        }
                    },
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

private fun chatTime(timestamp: String): String? = try {
    DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()).format(Instant.parse(timestamp))
} catch (_: DateTimeParseException) {
    null
}
