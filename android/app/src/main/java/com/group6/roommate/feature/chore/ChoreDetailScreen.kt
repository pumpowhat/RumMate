package com.group6.roommate.feature.chore

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChoreDetailScreen(
    roomId: String,
    choreId: String,
    onDeleted: () -> Unit,
    onSwap: () -> Unit,
    model: ChoreDetailViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    var showSubmitSheet by rememberSaveable(choreId) { mutableStateOf(false) }
    var redoSubmissionId by rememberSaveable(choreId) { mutableStateOf<String?>(null) }
    var viewingPhotoUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(roomId, choreId, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.open(roomId, choreId)
            model.listen(roomId, choreId)
        }
    }
    LaunchedEffect(model) {
        model.notices.collect { notice ->
            val res = when (notice) {
                ChoreDetailNotice.Submitted -> R.string.chore_notice_submitted
                ChoreDetailNotice.AutoApproved -> R.string.chore_notice_auto_approved
                ChoreDetailNotice.Approved -> R.string.chore_notice_approved
                ChoreDetailNotice.RedoRequested -> R.string.chore_notice_redo_sent
                ChoreDetailNotice.AlreadyProcessed -> R.string.chore_already_processed
                ChoreDetailNotice.NoAccess -> R.string.chore_no_permission
                ChoreDetailNotice.InvalidPhoto -> R.string.chore_invalid_photo
                ChoreDetailNotice.InvalidInput -> R.string.chore_invalid_input
                ChoreDetailNotice.Deadline -> R.string.chore_future_deadline
                ChoreDetailNotice.Rotation -> R.string.chore_fixed_assignee
                ChoreDetailNotice.Assignee -> R.string.chore_invalid_assignee
                ChoreDetailNotice.Missing -> R.string.chore_missing
                ChoreDetailNotice.Failed -> R.string.chore_failed
            }
            snackbar.showSnackbar(context.getString(res))
        }
    }

    val now = remember(state.detail) { Instant.now() }
    val detail = state.detail
    val latest = detail?.latestSubmission

    Box(Modifier.fillMaxSize()) {
        when {
            state.loading && detail == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            state.loadFailed && detail == null -> {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.chore_list_failed))
                    TextButton(onClick = model::retry) { Text(stringResource(R.string.room_retry)) }
                }
            }
            detail != null -> {
                PullToRefreshBox(
                    isRefreshing = state.refreshing,
                    onRefresh = model::refresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "chore-info") {
                            ChoreInfoCard(
                                detail = detail,
                                now = now,
                                busy = state.busy,
                                onEdit = model::openEdit,
                                onDelete = { model.confirmDelete(true) },
                            )
                        }

                        // Redo feedback banner when returned to TODO
                        if (detail.status == ChoreStatus.TODO && latest?.status == SubmissionStatus.REJECTED) {
                            item(key = "chore-redo-banner") {
                                RedoCalloutCard(
                                    submission = latest,
                                    canSubmit = detail.canSubmit,
                                    busy = state.busy,
                                    onResubmit = {
                                        model.prepareSubmitSheet()
                                        showSubmitSheet = true
                                    },
                                )
                            }
                        } else if (detail.canSubmit) {
                            item(key = "chore-submit-cta") {
                                RmButton(
                                    text = stringResource(R.string.chore_submit_photo),
                                    onClick = {
                                        model.prepareSubmitSheet()
                                        showSubmitSheet = true
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !state.busy,
                                )
                            }
                        }

                        if (detail.canSwap(now)) {
                            item(key = "chore-swap") {
                                RmButton(
                                    text = stringResource(R.string.chore_swap_ask),
                                    onClick = onSwap,
                                    modifier = Modifier.fillMaxWidth(),
                                    variant = RmButtonVariant.Secondary,
                                    enabled = !state.busy,
                                )
                            }
                        }

                        // Pending submission card (reviewer sees Duyệt/Làm lại; submitter/viewer sees status only)
                        if (detail.status == ChoreStatus.SUBMITTED && latest != null) {
                            item(key = "chore-pending-review") {
                                PendingSubmissionCard(
                                    submission = latest,
                                    canReview = detail.canReview,
                                    busy = state.busy,
                                    onViewPhoto = { viewingPhotoUrl = latest.photoUrl },
                                    onApprove = { model.approve(latest.id) },
                                    onRedo = { redoSubmissionId = latest.id },
                                )
                            }
                        }

                        item(key = "chore-history-header") {
                            Text(
                                text = stringResource(R.string.chore_history_title),
                                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = RoomMateTheme.colors.textSecondary,
                            )
                        }

                        if (state.submissions.isEmpty()) {
                            item(key = "chore-history-empty") {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                ) {
                                    Box(
                                        Modifier.fillMaxWidth().padding(vertical = 22.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            stringResource(R.string.chore_history_empty),
                                            color = RoomMateTheme.colors.textSecondary,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        } else {
                            items(state.submissions, key = ChoreSubmission::id) { sub ->
                                SubmissionHistoryRow(
                                    submission = sub,
                                    onViewPhoto = { viewingPhotoUrl = sub.photoUrl },
                                )
                            }
                        }
                    }
                }
            }
        }

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
    }

    if (showSubmitSheet) {
        SubmitChoreSheet(
            photoUri = state.selectedPhotoUri,
            uploading = state.uploadingPhoto,
            uploaded = state.uploadedFileId != null,
            uploadError = state.uploadError,
            busy = state.busy,
            onPhotoPicked = { uri -> model.selectAndUploadPhoto(context.contentResolver, uri) },
            onDismiss = { showSubmitSheet = false },
            onSubmit = { note -> model.submit(note) { showSubmitSheet = false } },
        )
    }

    redoSubmissionId?.let { subId ->
        RedoChoreSheet(
            busy = state.busy,
            onDismiss = { redoSubmissionId = null },
            onConfirm = { note -> model.redo(subId, note) { redoSubmissionId = null } },
        )
    }

    state.editDraft?.let { draft ->
        ChoreEditor(
            draft = draft,
            members = state.members,
            error = state.editError?.let { stringResource(it.label()) },
            busy = state.busy,
            onChange = model::changeEdit,
            onDismiss = model::dismissEdit,
            onSave = model::saveEdit,
        )
    }

    if (state.confirmingDelete && detail != null) {
        AlertDialog(
            onDismissRequest = { if (!state.busy) model.confirmDelete(false) },
            title = { Text(stringResource(R.string.chore_delete_prompt)) },
            text = { Text(detail.title) },
            dismissButton = {
                TextButton(onClick = { model.confirmDelete(false) }, enabled = !state.busy) {
                    Text(stringResource(R.string.room_cancel))
                }
            },
            confirmButton = {
                TextButton(onClick = { model.deleteChore(onDeleted) }, enabled = !state.busy) {
                    Text(stringResource(R.string.chore_delete), color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }

    viewingPhotoUrl?.let { url ->
        Dialog(
            onDismissRequest = { viewingPhotoUrl = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                Modifier.fillMaxSize().background(Color.Black).clickable { viewingPhotoUrl = null },
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = url,
                    contentDescription = stringResource(R.string.chore_proof_photo),
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    contentScale = ContentScale.Fit,
                )
            }
        }
    }
}

@Composable
private fun ChoreInfoCard(
    detail: ChoreDetail,
    now: Instant,
    busy: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val overdue = detail.status == ChoreStatus.TODO && !Instant.parse(detail.dueAt).isAfter(now)
    val softAlpha = if (colors.isDark) 0.20f else 0.12f
    val (chipBg, chipFg) = when {
        detail.status == ChoreStatus.DONE -> colors.success.copy(alpha = softAlpha) to colors.success
        overdue -> scheme.error.copy(alpha = softAlpha) to scheme.error
        detail.status == ChoreStatus.SUBMITTED -> scheme.primary.copy(alpha = softAlpha) to scheme.primary
        else -> colors.controlFill to colors.textSecondary
    }

    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = scheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = chipBg) {
                    Text(
                        stringResource(if (overdue) R.string.chore_overdue else detail.status.label()),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = chipFg,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Surface(shape = CircleShape, color = colors.controlFill) {
                    Text(
                        stringResource(detail.priority.label()),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Text(detail.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            detail.description?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                detail.assignee?.let {
                    MemberAvatar(name = it.name, avatarUrl = it.avatarUrl, size = 24.dp)
                }
                Text(
                    stringResource(
                        R.string.chore_assignee_value,
                        detail.assignee?.name ?: stringResource(R.string.chore_unassigned),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }

            Text(
                stringResource(R.string.chore_due_value, formatDetailTime(detail.dueAt)),
                style = MaterialTheme.typography.bodyMedium,
                color = if (overdue) scheme.error else colors.textSecondary,
            )

            if (detail.canEdit) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RmButton(
                        stringResource(R.string.chore_delete),
                        onDelete,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        variant = RmButtonVariant.Destructive,
                        enabled = !busy,
                    )
                    RmButton(
                        stringResource(R.string.chore_edit_short),
                        onEdit,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        variant = RmButtonVariant.Secondary,
                        enabled = !busy,
                    )
                }
            }
        }
    }
}

@Composable
private fun RedoCalloutCard(
    submission: ChoreSubmission,
    canSubmit: Boolean,
    busy: Boolean,
    onResubmit: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.warning.copy(alpha = softAlpha),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    painterResource(R.drawable.ic_alert),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = colors.warning,
                )
                Text(
                    stringResource(R.string.chore_redo_banner_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.warning,
                )
            }
            submission.reviewer?.let {
                Text(
                    stringResource(R.string.chore_reviewed_by, it.name),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            submission.reviewNote?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
            }
            if (canSubmit) {
                RmButton(
                    text = stringResource(R.string.chore_submit_photo),
                    onClick = onResubmit,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                )
            }
        }
    }
}

@Composable
private fun PendingSubmissionCard(
    submission: ChoreSubmission,
    canReview: Boolean,
    busy: Boolean,
    onViewPhoto: () -> Unit,
    onApprove: () -> Unit,
    onRedo: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.20f else 0.12f

    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = scheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MemberAvatar(name = submission.submitter.name, avatarUrl = submission.submitter.avatarUrl, size = 28.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.chore_submitted_by, submission.submitter.name),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        formatDetailTime(submission.submittedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                }
                Surface(shape = CircleShape, color = scheme.primary.copy(alpha = softAlpha)) {
                    Text(
                        stringResource(R.string.chore_submitted),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        color = scheme.primary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            AsyncImage(
                model = submission.photoUrl,
                contentDescription = stringResource(R.string.chore_proof_photo),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.controlFill)
                    .clickable(onClick = onViewPhoto),
                contentScale = ContentScale.Crop,
            )

            submission.note?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
            }

            if (canReview) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RmButton(
                        text = stringResource(R.string.chore_redo_action),
                        onClick = onRedo,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        variant = RmButtonVariant.Destructive,
                        enabled = !busy,
                    )
                    RmButton(
                        text = stringResource(R.string.chore_approve_action),
                        onClick = onApprove,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        enabled = !busy,
                        loading = busy,
                    )
                }
            }
        }
    }
}

@Composable
private fun SubmissionHistoryRow(
    submission: ChoreSubmission,
    onViewPhoto: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.20f else 0.12f
    val (chipBg, chipFg, chipLabel) = when (submission.status) {
        SubmissionStatus.APPROVED -> Triple(colors.success.copy(alpha = softAlpha), colors.success, R.string.chore_status_approved)
        SubmissionStatus.REJECTED -> Triple(colors.warning.copy(alpha = softAlpha), colors.warning, R.string.chore_redo_action)
        SubmissionStatus.PENDING -> Triple(scheme.primary.copy(alpha = softAlpha), scheme.primary, R.string.chore_submitted)
        else -> Triple(colors.controlFill, colors.textSecondary, R.string.chore_done)
    }

    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = scheme.surface) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AsyncImage(
                model = submission.photoUrl,
                contentDescription = stringResource(R.string.chore_proof_photo),
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.controlFill)
                    .clickable(onClick = onViewPhoto),
                contentScale = ContentScale.Crop,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        submission.submitter.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Surface(shape = CircleShape, color = chipBg) {
                        Text(
                            stringResource(chipLabel),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            color = chipFg,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Text(
                    formatDetailTime(submission.submittedAt),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = colors.textSecondary,
                )
                submission.note?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurface)
                }
                submission.reviewNote?.let {
                    Text(
                        "${submission.reviewer?.name.orEmpty()}: $it",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warning,
                    )
                }
            }
        }
    }
}

private val detailTimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm · dd/MM/yyyy")
private val vnZone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
private fun formatDetailTime(value: String): String =
    Instant.parse(value).atZone(vnZone).format(detailTimeFormat)
