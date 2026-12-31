package com.group6.roommate.feature.payment

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.balance.MemberInitial
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmMascot
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.components.RumMood
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

private val paymentTime = DateTimeFormatter.ofPattern("HH:mm · dd/MM/yyyy").withZone(ZoneId.of("Asia/Ho_Chi_Minh"))

private fun paymentTime(value: String?): String? =
    value?.let { runCatching { paymentTime.format(Instant.parse(it)) }.getOrDefault(it) }

@Composable
private fun ErrorText(message: Int?) {
    if (message == null) return
    Text(
        stringResource(message),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp))
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun PaymentChip(payment: Payment, mine: Boolean) {
    val theme = RoomMateTheme.colors
    val (label, color) = when (payment.status) {
        PaymentStatus.Pending ->
            (if (mine) R.string.payment_status_pending_mine else R.string.payment_status_pending) to theme.warning
        PaymentStatus.Confirmed -> R.string.payment_status_confirmed to theme.success
        PaymentStatus.Rejected -> R.string.payment_status_rejected to MaterialTheme.colorScheme.error
        PaymentStatus.Cancelled -> R.string.payment_status_cancelled to theme.textSecondary
    }
    Surface(shape = CircleShape, color = color.copy(alpha = 0.12f).compositeOver(MaterialTheme.colorScheme.surface)) {
        Text(
            stringResource(label),
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            color = color,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun CopyRow(label: String, value: String, showDivider: Boolean = true, mono: Boolean = false) {
    val context = LocalContext.current
    var copied by remember(value) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }
    val scheme = MaterialTheme.colorScheme
    val alpha = if (RoomMateTheme.colors.isDark) 0.18f else 0.12f
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                Text(
                    value,
                    style = if (mono) {
                        MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
                    } else {
                        MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                    },
                )
            }
            Surface(
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText(label, value))
                    copied = true
                },
                shape = RoundedCornerShape(8.dp),
                color = scheme.primary.copy(alpha = alpha),
                contentColor = scheme.primary,
            ) {
                Text(
                    stringResource(if (copied) R.string.payment_copied else R.string.payment_copy),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(Modifier.padding(start = 16.dp), color = RoomMateTheme.colors.separator, thickness = 0.5.dp)
        }
    }
}

@Composable
private fun ProofViewer(url: String, onClose: () -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onClose)) {
            AsyncImage(
                url,
                stringResource(R.string.payment_proof_description),
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            RmButton(
                stringResource(R.string.payment_close),
                onClose,
                Modifier.align(Alignment.TopEnd).padding(16.dp),
                variant = RmButtonVariant.Secondary,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------

/** The room's payments: waiting for me to confirm, sent by me, or all of them. */
@Composable
internal fun PaymentsScreen(
    roomId: String,
    onOpen: (paymentId: String) -> Unit,
    onBankAccount: () -> Unit,
    model: PaymentsViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(roomId) { model.listen(roomId) }
    val boxes = PaymentBox.entries
    val inboxLabel = if (state.pendingForMe > 0) {
        stringResource(R.string.payment_box_inbox_count, state.pendingForMe)
    } else {
        stringResource(R.string.payment_box_inbox)
    }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            RmSegmented(
                listOf(inboxLabel, stringResource(R.string.payment_box_sent), stringResource(R.string.payment_box_all)),
                boxes.indexOf(state.box),
                { model.select(boxes[it]) },
            )
            val items = state.items
            when {
                items == null && state.error == null -> Loading()
                items != null && items.isEmpty() -> Note(
                    stringResource(if (state.box == PaymentBox.Inbox) R.string.payment_empty_inbox else R.string.payment_empty),
                )
                items != null -> RmListGroup {
                    items.forEachIndexed { index, payment ->
                        PaymentRow(payment, state.myMemberId, index < items.lastIndex) { onOpen(payment.id) }
                    }
                }
            }
            if (state.nextCursor != null) {
                RmButton(
                    stringResource(R.string.payment_load_more),
                    model::loadMore,
                    Modifier.fillMaxWidth(),
                    variant = RmButtonVariant.Link,
                    loading = state.loadingMore,
                )
            }
            if (state.error != null) {
                ErrorText(state.error)
                RmButton(stringResource(R.string.payment_retry), { model.refresh() }, variant = RmButtonVariant.Link)
            }
            RmListGroup {
                RmListRow(stringResource(R.string.nav_bank_account), onClick = onBankAccount, subtitle = stringResource(R.string.bank_intro))
            }
        }
    }
}

@Composable
private fun PaymentRow(payment: Payment, myMemberId: String?, divider: Boolean, onClick: () -> Unit) {
    val you = stringResource(R.string.payment_you)
    val from = if (payment.from.memberId == myMemberId) you else payment.from.displayName
    val to = if (payment.to.memberId == myMemberId) you else payment.to.displayName
    // The chip sits under the text, so long names never get squeezed at large font sizes.
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MemberInitial(payment.from.displayName)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.payment_row_title, from, to),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    formatVnd(payment.amount),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                paymentTime(payment.createdAt)?.let { Note(it) }
                PaymentChip(payment, mine = payment.canRespond)
            }
        }
        if (divider) {
            Box(Modifier.fillMaxWidth().padding(start = 64.dp).height(0.5.dp).background(RoomMateTheme.colors.separator))
        }
    }
}

// ---------------------------------------------------------------------------------------------

/** Pay [toName]: their VietQR and bank account, then the transfer screenshot for them to confirm. */
@Composable
internal fun PayScreen(
    roomId: String,
    toMemberId: String,
    toName: String,
    amount: Long,
    resendOf: String?,
    onSent: (paymentId: String) -> Unit,
    model: PayViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId, toMemberId) { model.open(roomId, toMemberId, amount, resendOf) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.pickProof(uri)
    }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                stringResource(R.string.payment_pay_title, toName),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            if (resendOf != null) Note(stringResource(R.string.payment_resending))
            RmTextField(
                value = state.amount,
                onValueChange = model::setAmount,
                label = stringResource(R.string.payment_amount),
                modifier = Modifier.fillMaxWidth(),
                placeholder = stringResource(R.string.payment_amount_placeholder),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                enabled = state.sent == null,
                trailingContent = { Text("₫", color = RoomMateTheme.colors.textSecondary) },
            )
            if (state.amountValue > 0) Note(formatVnd(state.amountValue))

            when {
                state.loadingPayee -> Loading()
                state.payee != null -> PayeeCard(state.payee!!, toName, model.qrUrl(), state.amountValue, model.imageLoader)
                state.payeeMissing -> Note(stringResource(R.string.payment_no_bank, toName))
            }

            ProofPicker(
                photo = state.proof,
                uploading = state.uploading,
                enabled = state.sent == null && !state.sending,
                label = stringResource(R.string.payment_attach_proof),
                onPick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            )
            RmTextField(
                value = state.note,
                onValueChange = model::setNote,
                label = stringResource(R.string.payment_note),
                modifier = Modifier.fillMaxWidth(),
                enabled = state.sent == null,
            )
            ErrorText(state.error)
            val sent = state.sent
            if (sent == null) {
                RmButton(
                    stringResource(R.string.payment_send, toName),
                    model::send,
                    Modifier.fillMaxWidth(),
                    enabled = state.canSend,
                    loading = state.sending,
                )
                Note(stringResource(R.string.payment_send_note, toName))
            } else {
                Text(
                    stringResource(R.string.payment_sent, toName),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = RoomMateTheme.colors.success,
                )
                RmButton(stringResource(R.string.payment_view_sent), { onSent(sent.id) }, Modifier.fillMaxWidth())
            }
        }
    }
}

/** Where to transfer to: the receiver's VietQR and their account to copy. */
@Composable
internal fun PayeeCard(payee: PayeeBankAccount, toName: String, qrUrl: String?, amount: Long, loader: ImageLoader) {
    // Typing an amount should not fetch a new QR for every digit.
    var qrShown by remember { mutableStateOf(qrUrl) }
    LaunchedEffect(qrUrl) {
        if (qrShown != null) delay(600)
        qrShown = qrUrl
    }
    RmCard {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            qrShown?.let { VietQr(it, toName, loader) }
            Spacer8()
            Note(stringResource(R.string.payment_qr_hint))
        }
    }
    RmListGroup {
        RmListRow(title = payee.bankName, subtitle = stringResource(R.string.payment_bank), showDivider = true)
        CopyRow(stringResource(R.string.payment_account_number), payee.accountNumber, mono = true)
        RmListRow(title = payee.accountName, subtitle = stringResource(R.string.payment_account_name), showDivider = true)
        if (amount > 0) CopyRow(stringResource(R.string.payment_amount), amount.toString())
        CopyRow(stringResource(R.string.payment_transfer_message), payee.transferMessage, showDivider = false)
    }
}

@Composable
private fun Spacer8() = Box(Modifier.height(8.dp))

@Composable
private fun VietQr(url: String, toName: String, loader: ImageLoader) {
    val context = LocalContext.current
    var attempt by remember(url) { mutableIntStateOf(0) }
    var failed by remember(url, attempt) { mutableStateOf(false) }
    if (failed) {
        Text(stringResource(R.string.payment_qr_failed), color = MaterialTheme.colorScheme.error)
        RmButton(stringResource(R.string.payment_retry), { attempt++ }, variant = RmButtonVariant.Link)
    } else {
        val request = remember(context, url, attempt) {
            ImageRequest.Builder(context).data(url).diskCachePolicy(CachePolicy.DISABLED).build()
        }
        AsyncImage(
            model = request,
            imageLoader = loader,
            contentDescription = stringResource(R.string.payment_qr_description, toName),
            onError = { failed = true },
            modifier = Modifier.size(220.dp).clip(RoundedCornerShape(12.dp)).background(Color.White),
        )
    }
}

@Composable
internal fun ProofPicker(photo: Uri?, uploading: Boolean, enabled: Boolean, label: String, onPick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    if (photo == null) {
        val dashColor = scheme.primary
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(scheme.primary.copy(alpha = if (colors.isDark) 0.16f else 0.08f))
                .clickable(enabled = enabled, onClick = onPick),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = Stroke(
                    width = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
                )
                drawRoundRect(
                    color = dashColor.copy(alpha = if (enabled) 1f else 0.4f),
                    cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                    style = stroke,
                )
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_image),
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                    tint = scheme.primary.copy(alpha = if (enabled) 1f else 0.4f),
                )
                Text(
                    label,
                    color = scheme.primary.copy(alpha = if (enabled) 1f else 0.4f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(contentAlignment = Alignment.Center) {
            AsyncImage(
                photo,
                stringResource(R.string.payment_proof_description),
                Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)),
                contentScale = ContentScale.Crop,
            )
            if (uploading) CircularProgressIndicator(Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f)) {
            if (uploading) Note(stringResource(R.string.payment_proof_uploading))
            if (enabled) {
                RmButton(
                    stringResource(R.string.payment_change_proof),
                    onPick,
                    variant = RmButtonVariant.Link,
                    enabled = !uploading,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------

/** One payment. The receiver confirms or rejects it; the sender cancels or resends it. */
@Composable
internal fun PaymentDetailScreen(
    paymentId: String,
    onResend: (Payment) -> Unit,
    model: PaymentDetailViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    LaunchedEffect(paymentId) { model.open(paymentId) }
    var viewing by remember { mutableStateOf(false) }
    val payment = state.payment

    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (payment == null) {
                if (state.loading) Loading()
                ErrorText(state.error)
                if (state.error != null) RmButton(stringResource(R.string.payment_retry), model::load, variant = RmButtonVariant.Link)
                return@Column
            }
            PaymentHeader(payment)
            RmListGroup {
                payment.note?.let { RmListRow(title = it, subtitle = stringResource(R.string.payment_content), showDivider = true) }
                RmListRow(
                    title = stringResource(R.string.payment_method_bank),
                    subtitle = stringResource(R.string.payment_method),
                    showDivider = true,
                )
                RmListRow(
                    title = stringResource(R.string.payment_proof),
                    subtitle = stringResource(R.string.payment_proof_open),
                    trailing = {
                        state.proofUrl?.let {
                            AsyncImage(
                                it,
                                stringResource(R.string.payment_proof_description),
                                Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    },
                    onClick = { if (state.proofUrl != null) viewing = true },
                )
            }
            Timeline(payment)
            state.done?.let { done ->
                RmCard(Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val mood = if (payment.status == PaymentStatus.Confirmed) RumMood.Settled else RumMood.Debt
                        RmMascot(mood = mood, size = 60.dp)
                        Text(
                            stringResource(done, payment.from.displayName),
                            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            ErrorText(state.error)
            if (!payment.canRespond) {
                PaymentActions(payment, state.busy, model, onResend)
            }
        }
        if (payment != null && payment.canRespond) {
            Surface(color = MaterialTheme.colorScheme.background) {
                Column {
                    HorizontalDivider(color = RoomMateTheme.colors.separator, thickness = 0.5.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = { model.startReject(true) },
                            modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                            enabled = !state.busy,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.error),
                        ) {
                            Text(
                                stringResource(R.string.payment_reject),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        RmButton(
                            stringResource(R.string.payment_confirm),
                            model::confirm,
                            Modifier.weight(2f),
                            loading = state.busy,
                        )
                    }
                }
            }
        }
    }

    if (viewing) state.proofUrl?.let { ProofViewer(it) { viewing = false } }
    if (state.rejecting && payment != null) {
        RejectDialog(busy = state.busy, onDismiss = { model.startReject(false) }, onReject = model::reject)
    }
}

@Composable
private fun PaymentHeader(payment: Payment) {
    val heading = when (payment.direction) {
        PaymentDirection.Received -> stringResource(R.string.payment_heading_to_me, payment.from.displayName)
        PaymentDirection.Sent -> stringResource(R.string.payment_heading_from_me, payment.to.displayName)
        PaymentDirection.Other ->
            stringResource(R.string.payment_heading_other, payment.from.displayName, payment.to.displayName)
    }
    val elevation = if (RoomMateTheme.colors.isDark) 0.dp else 2.dp
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), shadowElevation = elevation) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MemberInitial(payment.from.displayName, size = 46.dp)
                Icon(
                    painterResource(R.drawable.ic_room_chevron),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = RoomMateTheme.colors.textSecondary,
                )
                MemberInitial(payment.to.displayName, size = 46.dp)
            }
            Text(heading, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            // A payment is neither income nor debt, so no sign or colour.
            Text(
                formatVnd(payment.amount),
                style = RoomMateTheme.amount.copy(
                    fontSize = 36.sp,
                    lineHeight = 42.sp,
                    letterSpacing = (-0.03f).em,
                    fontFeatureSettings = "tnum",
                ),
            )
            PaymentChip(payment, mine = payment.canRespond)
            paymentTime(payment.createdAt)?.let { Note(it) }
        }
    }
}

@Composable
private fun Timeline(payment: Payment) {
    val received = payment.direction == PaymentDirection.Received
    val toName = payment.to.displayName
    val steps = buildList {
        add(TimelineStep(stringResource(R.string.payment_step_sent), paymentTime(payment.createdAt), done = true))
        when (payment.status) {
            PaymentStatus.Pending -> add(
                TimelineStep(
                    if (received) stringResource(R.string.payment_step_waiting_me) else stringResource(R.string.payment_step_waiting, toName),
                    stringResource(R.string.payment_step_waiting_note),
                    done = false,
                    current = true,
                ),
            )
            PaymentStatus.Confirmed -> add(
                TimelineStep(
                    if (received) stringResource(R.string.payment_step_confirmed_me)
                    else stringResource(R.string.payment_step_confirmed, toName),
                    paymentTime(payment.resolvedAt),
                    done = true,
                ),
            )
            PaymentStatus.Rejected -> add(
                TimelineStep(
                    if (received) stringResource(R.string.payment_step_rejected_me)
                    else stringResource(R.string.payment_step_rejected, toName),
                    payment.rejectReason?.let { reason ->
                        stringResource(R.string.payment_reason_line, payment.rejectNote ?: stringResource(reason.label))
                    },
                    done = true,
                    failed = true,
                ),
            )
            PaymentStatus.Cancelled -> add(
                TimelineStep(stringResource(R.string.payment_step_cancelled), paymentTime(payment.resolvedAt), done = true, failed = true),
            )
        }
        add(TimelineStep(stringResource(R.string.payment_step_done), null, done = payment.status == PaymentStatus.Confirmed))
    }
    RmCard {
        val colors = RoomMateTheme.colors
        val errorColor = MaterialTheme.colorScheme.error
        steps.forEachIndexed { index, step ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val dotModifier = when {
                        step.failed -> Modifier.size(22.dp).clip(CircleShape).background(errorColor)
                        step.done -> Modifier.size(22.dp).clip(CircleShape).background(colors.success)
                        step.current -> Modifier.size(22.dp).border(6.dp, colors.warning, CircleShape)
                        else -> Modifier.size(22.dp).border(1.5.dp, colors.textSecondary, CircleShape)
                    }
                    Box(dotModifier, contentAlignment = Alignment.Center) {
                        if (step.done && !step.failed) {
                            Icon(
                                painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = Color.White,
                            )
                        }
                    }
                    if (index < steps.lastIndex) {
                        val lineColor = if (step.done && !step.failed) colors.success else colors.separator
                        Box(Modifier.width(2.dp).height(26.dp).background(lineColor))
                    }
                }
                Column(Modifier.padding(bottom = if (index < steps.lastIndex) 12.dp else 0.dp)) {
                    Text(
                        step.title,
                        color = when {
                            step.failed -> errorColor
                            !step.done && !step.current -> colors.textSecondary
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    step.detail?.let { Note(it) }
                }
            }
        }
    }
}

private data class TimelineStep(
    val title: String,
    val detail: String?,
    val done: Boolean,
    val failed: Boolean = false,
    val current: Boolean = false,
)

private val RejectReason.label: Int
    get() = when (this) {
        RejectReason.NotReceived -> R.string.payment_reason_not_received
        RejectReason.WrongAmount -> R.string.payment_reason_wrong_amount
        RejectReason.UnclearProof -> R.string.payment_reason_unclear_proof
        RejectReason.Other -> R.string.payment_reason_other
    }

@Composable
private fun PaymentActions(payment: Payment, busy: Boolean, model: PaymentDetailViewModel, onResend: (Payment) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (payment.canRespond) {
            RmButton(stringResource(R.string.payment_confirm), model::confirm, Modifier.fillMaxWidth(), loading = busy)
            RmButton(
                stringResource(R.string.payment_reject),
                { model.startReject(true) },
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Destructive,
                enabled = !busy,
            )
        }
        if (payment.canCancel) {
            RmButton(
                stringResource(R.string.payment_cancel),
                model::cancel,
                Modifier.fillMaxWidth(),
                variant = RmButtonVariant.Destructive,
                loading = busy,
            )
        }
        if (payment.canResend) {
            RmButton(stringResource(R.string.payment_resend), { onResend(payment) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun RejectDialog(busy: Boolean, onDismiss: () -> Unit, onReject: (RejectReason, String) -> Unit) {
    var reason by rememberSaveable { mutableStateOf(RejectReason.NotReceived) }
    var note by rememberSaveable { mutableStateOf("") }
    val needsNote = reason == RejectReason.Other && note.isBlank()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.payment_reject_title)) },
        text = {
            Column {
                RejectReason.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { reason = option },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(reason == option, onClick = null)
                        Text(stringResource(option.label), Modifier.padding(start = 8.dp))
                    }
                }
                RmTextField(
                    note,
                    { note = it.take(500) },
                    stringResource(R.string.payment_reject_note),
                    Modifier.fillMaxWidth(),
                    error = if (needsNote) stringResource(R.string.payment_reject_note_required) else null,
                )
            }
        },
        confirmButton = {
            RmButton(
                stringResource(R.string.payment_reject),
                { onReject(reason, note) },
                variant = RmButtonVariant.Destructive,
                enabled = !needsNote,
                loading = busy,
            )
        },
        dismissButton = {
            RmButton(stringResource(R.string.payment_dialog_cancel), onDismiss, variant = RmButtonVariant.Link, enabled = !busy)
        },
    )
}

// ---------------------------------------------------------------------------------------------

/** The account roommates pay me into; it feeds my VietQR. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BankAccountScreen(model: BankAccountViewModel = hiltViewModel()) {
    val state by model.state.collectAsState()
    var expanded by remember { mutableStateOf(false) }

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Note(stringResource(R.string.bank_intro))
            if (state.loading) {
                Loading()
                return@Column
            }
            if (state.banks.isEmpty()) {
                ErrorText(state.error)
                RmButton(stringResource(R.string.payment_retry), model::load, variant = RmButtonVariant.Link)
                return@Column
            }
            val selected = state.banks.firstOrNull { it.bin == state.bankBin }
            ExposedDropdownMenuBox(expanded, { expanded = it && !state.busy }) {
                TextField(
                    value = selected?.let { "${it.code} · ${it.name}" }.orEmpty(),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.payment_bank)) },
                    placeholder = { Text(stringResource(R.string.bank_pick)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                )
                ExposedDropdownMenu(expanded, { expanded = false }) {
                    state.banks.forEach { bank ->
                        DropdownMenuItem(
                            text = { Text("${bank.code} · ${bank.name}") },
                            onClick = {
                                model.setBank(bank.bin)
                                expanded = false
                            },
                        )
                    }
                }
            }
            RmTextField(
                state.accountNumber,
                model::setAccountNumber,
                stringResource(R.string.payment_account_number),
                Modifier.fillMaxWidth(),
                placeholder = stringResource(R.string.bank_account_number_hint),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                enabled = !state.busy,
            )
            RmTextField(
                state.accountName,
                model::setAccountName,
                stringResource(R.string.payment_account_name),
                Modifier.fillMaxWidth(),
                placeholder = stringResource(R.string.bank_account_name_hint),
                enabled = !state.busy,
            )
            ErrorText(state.error)
            state.done?.let {
                Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = RoomMateTheme.colors.success)
            }
            RmButton(
                stringResource(R.string.bank_save),
                model::save,
                Modifier.fillMaxWidth(),
                enabled = state.valid && state.changed,
                loading = state.busy,
            )
            if (state.saved != null) {
                RmButton(
                    stringResource(R.string.bank_remove),
                    model::remove,
                    Modifier.fillMaxWidth(),
                    variant = RmButtonVariant.Destructive,
                    enabled = !state.busy,
                )
            }
        }
    }
}
