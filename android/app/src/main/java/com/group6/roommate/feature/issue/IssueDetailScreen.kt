package com.group6.roommate.feature.issue

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.StatusChip
import com.group6.roommate.ui.components.resolveAvatarUrl
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
internal fun IssueDetailScreen(
    roomId: String,
    issueId: String,
    onOpenExpense: (String) -> Unit,
    model: IssueDetailViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle, roomId, issueId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.open(roomId, issueId)
        }
    }

    // Saved, so turning the phone or coming back from the camera keeps the open sheet.
    var showPlanSheet by rememberSaveable { mutableStateOf(false) }
    var showUpdateSheet by rememberSaveable { mutableStateOf(false) }
    var showExpenseSheet by rememberSaveable { mutableStateOf(false) }
    var confirmingDone by rememberSaveable { mutableStateOf(false) }
    var viewingPhotoUrl by remember { mutableStateOf<String?>(null) }

    val detail = state.detail

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when {
            detail == null && state.loading -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            detail == null && state.error != null -> item(key = "error") {
                IssueErrorCard(state.error!!, onRetry = model::refresh)
            }
            detail != null -> {
                item(key = "hero") {
                    IssueHeroCard(
                        detail = detail,
                        busy = state.busy,
                        actionError = state.actionError,
                        onViewPhoto = { viewingPhotoUrl = it },
                        onEditPlan = {
                            model.clearActionError()
                            showPlanSheet = true
                        },
                        onAddUpdate = {
                            model.clearActionError()
                            showUpdateSheet = true
                        },
                        onMarkDone = { confirmingDone = true },
                        onRecordExpense = {
                            model.prepareExpenseForm()
                            showExpenseSheet = true
                        },
                        onOpenExpense = onOpenExpense,
                    )
                }

                item(key = "history-header") {
                    Text(
                        text = stringResource(R.string.issue_history_section),
                        modifier = Modifier.padding(horizontal = 4.dp),
                        color = RoomMateTheme.colors.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                item(key = "history-list") {
                    IssueHistoryCard(
                        updates = detail.updates,
                        onViewPhoto = { viewingPhotoUrl = it },
                    )
                }
            }
        }
    }

    if (showPlanSheet && detail != null) {
        AssignPlanSheet(
            detail = detail,
            members = state.roster?.members.orEmpty(),
            myMemberId = state.roster?.myMemberId,
            busy = state.busy,
            errorRes = state.actionError,
            onDismiss = { showPlanSheet = false },
            onSave = { assigneeId, scheduleIso, estimate ->
                model.patchPlan(assigneeId, scheduleIso, estimate) {
                    showPlanSheet = false
                }
            },
        )
    }

    if (showUpdateSheet && detail != null) {
        AddIssueUpdateSheet(
            currentStatus = detail.status,
            busy = state.busy,
            errorRes = state.actionError,
            onDismiss = { showUpdateSheet = false },
            onSubmit = { body, nextStatus, uris, resolver ->
                model.addUpdate(body, nextStatus, uris, resolver) {
                    showUpdateSheet = false
                }
            },
        )
    }

    if (showExpenseSheet && detail != null) {
        RecordIssueExpenseSheet(
            roster = state.roster,
            form = state.expenseForm,
            busy = state.busy,
            errorRes = state.actionError,
            onDismiss = { showExpenseSheet = false },
            onAmountChange = model::updateExpenseAmount,
            onSelectPayer = model::selectExpensePayer,
            onMode = model::updateSplitMode,
            onToggleMember = model::toggleSplitMember,
            onPercent = model::updateSplitPercent,
            onFixed = model::updateSplitFixed,
            onStep = model::stepSplitValue,
            onShiftMonth = model::shiftDaysMonth,
            onSubmit = {
                model.submitExpense {
                    showExpenseSheet = false
                }
            },
        )
    }

    if (confirmingDone) {
        AlertDialog(
            onDismissRequest = { confirmingDone = false },
            title = { Text(stringResource(R.string.issue_done_confirm_title)) },
            text = { Text(stringResource(R.string.issue_done_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDone = false
                        model.markDoneQuickly()
                    },
                ) { Text(stringResource(R.string.issue_action_mark_done)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDone = false }) { Text(stringResource(R.string.issue_cancel)) }
            },
        )
    }

    viewingPhotoUrl?.let { url ->
        IssuePhotoDialog(url = url, onDismiss = { viewingPhotoUrl = null })
    }
}

@Composable
private fun IssueHeroCard(
    detail: IssueDetail,
    busy: Boolean,
    actionError: Int?,
    onViewPhoto: (String) -> Unit,
    onEditPlan: () -> Unit,
    onAddUpdate: () -> Unit,
    onMarkDone: () -> Unit,
    onRecordExpense: () -> Unit,
    onOpenExpense: (String) -> Unit,
) {
    val colors = RoomMateTheme.colors
    val scheme = MaterialTheme.colorScheme
    val softAlpha = if (colors.isDark) 0.20f else 0.12f
    val elevation = if (colors.isDark) 0.dp else 2.dp

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = scheme.surface,
        shadowElevation = elevation,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header row matching RumMate UI Design.html
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                IssueThumbnail(
                    thumbnailUrl = detail.photos.firstOrNull()?.url ?: detail.thumbnailUrl,
                    size = 64.dp,
                    onClick = detail.photos.firstOrNull()?.url?.let { firstUrl -> { onViewPhoto(firstUrl) } },
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = detail.title,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.01).sp,
                    )
                    val subtitle = buildList {
                        add(stringResource(R.string.issue_reported_by, detail.reporter.displayName))
                        add(formatIssueShortDate(detail.createdAt))
                        add(detail.location)
                        if (detail.photos.isNotEmpty()) {
                            add(stringResource(R.string.issue_photos_count, detail.photos.size))
                        }
                    }.joinToString(" · ")
                    Text(
                        text = subtitle,
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                    )
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (detail.priority == IssuePriority.Urgent) {
                            UrgentBadge()
                        }
                        StatusChip(issueStatusChip(detail.status))
                    }
                }
            }

            if (detail.description.isNotBlank()) {
                Text(
                    text = detail.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurface,
                )
            }

            if (detail.photos.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(detail.photos, key = IssuePhoto::fileId) { photo ->
                        val resolved = resolveAvatarUrl(photo.url) ?: photo.url
                        AsyncImage(
                            model = resolved,
                            contentDescription = null,
                            modifier = Modifier
                                .size(84.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.input)
                                .clickable { onViewPhoto(photo.url) },
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }

            // 3-step horizontal progress bar: Mới — Đang xử lý — Đã xong
            IssueProgressStepper(status = detail.status)

            // 3-row metadata table matching --rm-field in RumMate UI Design.html
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.input,
                modifier = Modifier.fillMaxWidth().clickable(enabled = detail.canManage && !busy, onClick = onEditPlan),
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.issue_field_assignee),
                            color = colors.textSecondary,
                            fontSize = 14.sp,
                        )
                        if (detail.assignee != null) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MemberAvatar(
                                    name = detail.assignee.displayName,
                                    avatarUrl = detail.assignee.avatarUrl,
                                    size = 22.dp,
                                )
                                Text(detail.assignee.displayName, fontSize = 14.sp)
                            }
                        } else {
                            Text(
                                text = stringResource(R.string.issue_unassigned),
                                color = colors.textSecondary,
                                fontSize = 14.sp,
                            )
                        }
                    }

                    HorizontalDivider(color = colors.separator, thickness = 0.5.dp)

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.issue_field_schedule),
                            color = colors.textSecondary,
                            fontSize = 14.sp,
                        )
                        Text(
                            text = detail.scheduledRepairAt?.let(::formatIssueSchedule)
                                ?: stringResource(R.string.issue_no_schedule),
                            color = if (detail.scheduledRepairAt != null) scheme.onSurface else colors.textSecondary,
                            fontSize = 14.sp,
                        )
                    }

                    HorizontalDivider(color = colors.separator, thickness = 0.5.dp)

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.issue_field_estimate),
                            color = colors.textSecondary,
                            fontSize = 14.sp,
                        )
                        Text(
                            text = detail.estimatedCost?.let { formatVnd(it) }
                                ?: stringResource(R.string.issue_no_estimate),
                            color = if (detail.estimatedCost != null) scheme.onSurface else colors.textSecondary,
                            fontSize = 14.sp,
                            fontWeight = if (detail.estimatedCost != null) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }

                    if (detail.canManage) {
                        HorizontalDivider(color = colors.separator, thickness = 0.5.dp)

                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.issue_action_edit_plan),
                                color = scheme.primary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Icon(
                                painterResource(R.drawable.ic_room_chevron),
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = scheme.primary,
                            )
                        }
                    }
                }
            }

            // Linked expense card when repair expense already exists (hides Record Expense button)
            if (detail.repairExpense != null) {
                val expense = detail.repairExpense
                Surface(
                    onClick = { onOpenExpense(expense.id) },
                    shape = RoundedCornerShape(12.dp),
                    color = colors.success.copy(alpha = softAlpha),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_receipt),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = colors.success,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = expense.title,
                                color = scheme.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${formatVnd(expense.amount)} · ${stringResource(R.string.issue_expense_linked_action)}",
                                color = colors.success,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Icon(
                            painterResource(R.drawable.ic_room_chevron),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = colors.success,
                        )
                    }
                }
            }

            // Primary action buttons matching RumMate UI Design.html
            if (detail.status != IssueStatus.Done) {
                if (detail.canManage) Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onAddUpdate,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.primary.copy(alpha = softAlpha),
                            contentColor = scheme.primary,
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.issue_action_add_update),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Button(
                        onClick = onMarkDone,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ButtonBlue,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.issue_action_mark_done),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (detail.canRecordExpense) {
                    Button(
                        onClick = onRecordExpense,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.controlFill,
                            contentColor = scheme.onSurface,
                        ),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_coin),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.issue_action_record_expense),
                            modifier = Modifier.padding(start = 6.dp),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            } else {
                if (detail.canRecordExpense) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.issue_done_expense_prompt),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                        )
                        val costLabel = detail.estimatedCost?.takeIf { it > 0 }?.let {
                            stringResource(R.string.issue_action_record_expense_amount, formatVnd(it))
                        } ?: stringResource(R.string.issue_action_record_expense)
                        Button(
                            onClick = onRecordExpense,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ButtonBlue,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(costLabel, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                if (detail.canManage) Button(
                    onClick = onAddUpdate,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(42.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = scheme.primary.copy(alpha = softAlpha),
                        contentColor = scheme.primary,
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.issue_action_add_update),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (!detail.canManage) {
                Text(
                    text = stringResource(R.string.issue_view_only),
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (actionError != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = scheme.error.copy(alpha = if (colors.isDark) 0.20f else 0.10f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(actionError),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        color = scheme.error,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun IssueHistoryCard(
    updates: List<IssueUpdateItem>,
    onViewPhoto: (String) -> Unit,
) {
    val colors = RoomMateTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column {
            updates.forEachIndexed { index, item ->
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MemberAvatar(
                            name = item.author.displayName,
                            avatarUrl = item.author.avatarUrl,
                            size = 30.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.author.displayName,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = formatIssueDateTime(item.createdAt),
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        item.statusAfter?.let { status ->
                            StatusChip(issueStatusChip(status))
                        }
                    }

                    val bodyText = item.body?.takeIf { it.isNotBlank() }
                        ?: when (item.statusAfter) {
                            IssueStatus.New -> stringResource(R.string.issue_update_created_log)
                            IssueStatus.InProgress, IssueStatus.Done -> stringResource(
                                R.string.issue_update_status_changed,
                                stringResource(issueStatusLabel(item.statusAfter)),
                            )
                            null -> null
                        }
                    if (bodyText != null) {
                        Text(
                            text = bodyText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    if (item.photos.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(item.photos, key = IssuePhoto::fileId) { photo ->
                                val resolved = resolveAvatarUrl(photo.url) ?: photo.url
                                AsyncImage(
                                    model = resolved,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(colors.input)
                                        .clickable { onViewPhoto(photo.url) },
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                    }
                }
                if (index < updates.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 54.dp),
                        color = colors.separator,
                        thickness = 0.5.dp,
                    )
                }
            }
        }
    }
}
