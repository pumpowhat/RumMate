package com.group6.roommate.feature.invite

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.room.RoomInitial
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

@Composable
internal fun InviteScreen(roomId: String, model: InviteViewModel = hiltViewModel()) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId) { model.open(roomId) }
    var rejecting by rememberSaveable { mutableStateOf<String?>(null) }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val invite = state.invite
            if (invite != null) {
                InviteCard(
                    invite = invite,
                    qrUrl = model.qrUrl(invite.code),
                    loader = model.qrImageLoader,
                    busy = state.loadingInvite,
                    usable = state.inviteError == null,
                    onRefresh = if (state.canReview) ({ model.loadInvite(rotate = true) }) else null,
                    onExpired = { model.loadInvite() },
                )
            } else if (state.inviteError == null) {
                InviteLoading()
            }
            if (state.inviteMissing) {
                InviteMissing(
                    // Until the queue answers, the user's review right is unknown: say nothing about the owner.
                    askOwner = !state.canReview && (state.queue != null || state.queueError != null),
                    loading = state.loadingInvite,
                    onRecreate = if (state.canReview) ({ model.loadInvite(rotate = true) }) else null,
                )
            } else {
                state.inviteError?.let { error ->
                    InviteFailure(error, retry = if (error is ApiResult.NetworkError) ({ model.loadInvite() }) else null)
                }
            }
            PendingRequests(
                state,
                onApprove = { model.review(it) },
                onReject = { rejecting = it },
                onMore = { model.loadQueue(nextPage = true) },
                onReload = { model.loadQueue() },
                onRetryReview = model::retryReview,
            )
            InviteShieldNote()
        }
    }

    rejecting?.let { id ->
        RejectDialog(
            onClose = { rejecting = null },
            onReject = { reason ->
                rejecting = null
                model.review(id, reason)
            },
        )
    }
}

@Composable
private fun InviteCard(
    invite: RoomInvite,
    qrUrl: String,
    loader: ImageLoader,
    busy: Boolean,
    usable: Boolean,
    onRefresh: (() -> Unit)?,
    onExpired: () -> Unit,
) {
    val context = LocalContext.current
    // Accept both `…Z` and `…+07:00`; a date that still cannot be read leaves the expiry unknown, not expired.
    val expires = remember(invite.expiresAt) {
        runCatching { OffsetDateTime.parse(invite.expiresAt).toInstant() }.getOrNull()
    }
    val now by produceState(Instant.now(), expires) {
        while (true) {
            value = Instant.now()
            delay(1_000)
        }
    }
    val seconds = expires?.let { Duration.between(now, it).seconds }
    val expired = seconds != null && seconds <= 0
    // Ask the server once the countdown ends: it answers 404 and the screen offers "Tạo lại mã mời".
    LaunchedEffect(invite, expired) { if (expired) onExpired() }
    val live = !expired
    val minutes = ((seconds ?: 0).coerceAtLeast(0) + 59) / 60
    val expiryText = when {
        seconds == null -> null
        expired -> stringResource(R.string.invite_expired_badge)
        minutes >= 60 -> stringResource(R.string.invite_expiry_hours, minutes / 60, minutes % 60)
        else -> stringResource(R.string.invite_expiry_mins, minutes)
    }
    val uses = invite.maxUses?.let { stringResource(R.string.invite_max_uses, it) }
        ?: stringResource(R.string.invite_unlimited)
    val shareTitle = stringResource(R.string.invite_share)
    val shareText = stringResource(R.string.invite_share_text, invite.code, invite.link)
    val enabled = usable && live && !busy
    RmCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (live) InviteQr(qrUrl, loader)
            Text(stringResource(R.string.invite_card_title), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            Text(invite.code, style = RoomMateTheme.monoCode, textAlign = TextAlign.Center)
            Text(
                when {
                    expired -> expiryText.orEmpty()
                    expiryText == null -> uses
                    else -> "$expiryText · $uses"
                },
                color = if (live) RoomMateTheme.colors.textSecondary else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RmButton(
                    shareTitle,
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, shareText)
                        context.startActivity(Intent.createChooser(intent, shareTitle))
                    },
                    modifier = Modifier.weight(1f),
                    enabled = enabled,
                    leadingIcon = { Icon(painterResource(R.drawable.ic_share), contentDescription = null, modifier = Modifier.size(17.dp)) },
                )
                RmButton(
                    stringResource(R.string.invite_copy),
                    onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText(shareTitle, invite.code))
                    },
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Secondary,
                    enabled = enabled,
                    leadingIcon = { Icon(painterResource(R.drawable.ic_copy), contentDescription = null, modifier = Modifier.size(17.dp)) },
                )
                if (onRefresh != null) {
                    val refreshLabel = stringResource(R.string.invite_refresh_code)
                    Surface(
                        onClick = onRefresh,
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp),
                        color = RoomMateTheme.colors.controlFill,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        Box(Modifier.size(50.dp), contentAlignment = Alignment.Center) {
                            if (busy) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(painterResource(R.drawable.ic_refresh), contentDescription = refreshLabel, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InviteQr(url: String, loader: ImageLoader) {
    val context = LocalContext.current
    var attempt by remember(url) { mutableIntStateOf(0) }
    var failed by remember(url, attempt) { mutableStateOf(false) }
    if (failed) {
        Text(stringResource(R.string.invite_qr_failed), color = MaterialTheme.colorScheme.error)
        RmButton(stringResource(R.string.room_retry), { attempt++ }, variant = RmButtonVariant.Link)
    } else {
        val image = remember(context, url, attempt) {
            ImageRequest.Builder(context).data(url)
                .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
        }
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color.White,
            border = BorderStroke(1.dp, RoomMateTheme.colors.separator),
        ) {
            AsyncImage(
                model = image,
                imageLoader = loader,
                contentDescription = stringResource(R.string.invite_qr_description),
                onError = { failed = true },
                modifier = Modifier.padding(12.dp).size(172.dp).background(Color.White),
            )
        }
    }
}

@Composable
private fun PendingRequests(
    state: InviteUiState,
    onApprove: (String) -> Unit,
    onReject: (String) -> Unit,
    onMore: () -> Unit,
    onReload: () -> Unit,
    onRetryReview: () -> Unit,
) {
    // Hidden until the first queue page answers, so a member without `member.approve` never sees it flash.
    if (!state.canReview) return
    val queue = state.queue
    val pendingHeader = if (queue != null && queue.items.isNotEmpty()) {
        stringResource(R.string.invite_pending_header_count, queue.items.size)
    } else {
        stringResource(R.string.invite_pending_header)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(pendingHeader, Modifier.padding(horizontal = 4.dp), color = RoomMateTheme.colors.textSecondary,
            style = MaterialTheme.typography.labelLarge)
        if (queue != null) {
            if (queue.items.isEmpty()) {
                // While the next page loads after the last loaded row was reviewed, show the spinner only.
                if (queue.nextCursor == null) {
                    Text(stringResource(R.string.invite_empty_queue), color = RoomMateTheme.colors.textSecondary)
                }
            } else {
                RmListGroup {
                    queue.items.forEachIndexed { index, request ->
                        PendingRequestRow(
                            request,
                            enabled = state.reviewingId == null && !state.loadingQueue,
                            { onApprove(request.id) },
                            { onReject(request.id) },
                        )
                        if (index < queue.items.lastIndex) HorizontalDivider(color = RoomMateTheme.colors.separator)
                    }
                }
            }
            if (queue.nextCursor != null && state.queueError == null) {
                RmButton(
                    stringResource(R.string.invite_load_more),
                    onMore,
                    variant = RmButtonVariant.Link,
                    enabled = state.reviewingId == null && !state.loadingQueue,
                )
            }
        }
        if (state.loadingQueue || state.reviewingId != null) InviteLoading()
        state.queueError?.let { InviteFailure(it, retry = onReload) }
        state.reviewError?.let {
            InviteFailure(it, retry = if (it is ApiResult.NetworkError) onRetryReview else null)
        }
    }
}

private val requestTimeFormat = DateTimeFormatter.ofPattern("HH:mm · dd/MM")

@Composable
private fun PendingRequestRow(request: PendingJoinRequest, enabled: Boolean, approve: () -> Unit, reject: () -> Unit) {
    val source = stringResource(if (request.source == "QR") R.string.invite_source_qr else R.string.invite_source_code)
    val time = remember(request.requestedAt) {
        runCatching { requestTimeFormat.withZone(ZoneId.systemDefault()).format(Instant.parse(request.requestedAt)) }
            .getOrNull()
    }
    RmListRow(
        title = request.applicant.displayName,
        subtitle = request.applicant.email,
        leading = { RoomInitial(request.applicant.displayName) },
    )
    Text(
        if (time == null) source else "$source · $time",
        color = RoomMateTheme.colors.textSecondary,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RmButton(stringResource(R.string.invite_reject), reject, Modifier.weight(1f), enabled = enabled, variant = RmButtonVariant.Text)
        RmButton(stringResource(R.string.invite_approve), approve, Modifier.weight(1f), enabled = enabled, variant = RmButtonVariant.Primary)
    }
}

@Composable
private fun RejectDialog(onClose: () -> Unit, onReject: (String) -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.invite_reject_title)) },
        text = {
            RmTextField(
                value = reason,
                onValueChange = { reason = it; invalid = false },
                label = stringResource(R.string.invite_reject_reason),
                error = if (invalid) stringResource(R.string.invite_reason_required) else null,
            )
        },
        confirmButton = {
            RmButton(
                stringResource(R.string.invite_reject),
                { if (reason.isBlank()) invalid = true else onReject(reason) },
                variant = RmButtonVariant.Destructive,
            )
        },
        dismissButton = { RmButton(stringResource(R.string.room_cancel), onClose, variant = RmButtonVariant.Link) },
    )
}

@Composable
internal fun JoinRoomForm(
    initialCode: String?,
    onFinished: () -> Unit,
    model: JoinRoomViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    var code by rememberSaveable(initialCode) { mutableStateOf(initialCode.orEmpty()) }
    val focus = LocalFocusManager.current
    // The code came from the invite QR as long as the user has not edited it.
    val fromQr = initialCode != null && code.trim().equals(initialCode.trim(), ignoreCase = true)
    val submit = { focus.clearFocus(); model.send(code, fromQr) }
    if (state.sent) {
        RmCard(Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.invite_request_sent),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium,
            )
        }
        RmButton(stringResource(R.string.invite_return_to_picker), onFinished, Modifier.fillMaxWidth())
        return
    }
    Text(
        stringResource(if (fromQr) R.string.invite_join_subtitle_qr else R.string.invite_join_subtitle),
        color = RoomMateTheme.colors.textSecondary,
    )
    RmListGroup {
        RmTextField(
            value = code,
            onValueChange = { code = it; model.clearError() },
            label = stringResource(R.string.invite_code_label),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            enabled = !state.sending,
            grouped = true,
            placeholder = stringResource(R.string.invite_code_hint),
            containerColor = MaterialTheme.colorScheme.surface,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
    }
    state.error?.let { InviteFailure(it, joining = true) }
    RmButton(
        stringResource(if (state.error is ApiResult.NetworkError) R.string.room_retry else R.string.invite_send_request),
        submit,
        Modifier.fillMaxWidth(),
        enabled = code.isNotBlank(),
        loading = state.sending,
    )
}

@Composable
private fun InviteLoading() {
    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(24.dp))
    }
}

@Composable
private fun InviteMissing(askOwner: Boolean, loading: Boolean, onRecreate: (() -> Unit)?) {
    Text(
        stringResource(if (askOwner) R.string.invite_missing_ask_owner else R.string.invite_missing),
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (onRecreate != null) {
        RmButton(stringResource(R.string.invite_recreate), onRecreate, Modifier.fillMaxWidth(), loading = loading)
    }
}

@Composable
private fun InviteFailure(error: ApiResult<Nothing>, joining: Boolean = false, retry: (() -> Unit)? = null) {
    Text(
        stringResource(inviteError(error, joining)),
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (retry != null) RmButton(stringResource(R.string.room_retry), retry, variant = RmButtonVariant.Link)
}

@Composable
private fun InviteShieldNote() {
    val scheme = MaterialTheme.colorScheme
    val tintAlpha = if (RoomMateTheme.colors.isDark) 0.18f else 0.10f
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = scheme.primary.copy(alpha = tintAlpha),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                painterResource(R.drawable.ic_shield),
                contentDescription = null,
                modifier = Modifier.padding(top = 1.dp).size(18.dp),
                tint = scheme.primary,
            )
            Text(
                stringResource(R.string.invite_shield_note),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurface,
            )
        }
    }
}
