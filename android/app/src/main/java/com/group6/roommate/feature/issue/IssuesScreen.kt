package com.group6.roommate.feature.issue

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.ui.components.RumMood
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmMascot
import com.group6.roommate.ui.components.StatusChip
import com.group6.roommate.ui.components.resolveAvatarUrl
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
internal fun IssuesScreen(
    roomId: String,
    onCreate: () -> Unit,
    onDetail: (String) -> Unit,
    model: IssuesListViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle, roomId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.open(roomId)
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "filters") {
                IssueFilterBar(
                    selected = state.filter,
                    onSelect = model::selectFilter,
                )
            }

            when {
                state.items == null && state.loading -> item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                state.items == null && state.error != null -> item(key = "error") {
                    IssueErrorCard(state.error!!, onRetry = model::refresh)
                }
                state.items != null && state.items!!.isEmpty() -> item(key = "empty") {
                    IssueEmptyCard(filtered = state.filter != null)
                }
                state.items != null -> {
                    val allItems = state.items!!
                    val splitByDone = state.filter == null &&
                        allItems.any { it.status != IssueStatus.Done } &&
                        allItems.any { it.status == IssueStatus.Done }
                    if (splitByDone) {
                        val active = allItems.filter { it.status != IssueStatus.Done }
                        val completed = allItems.filter { it.status == IssueStatus.Done }
                        items(active, key = IssueSummary::id) { issue ->
                            ActiveIssueCard(issue = issue, onClick = { onDetail(issue.id) })
                        }
                        item(key = "previous-header") {
                            Text(
                                stringResource(R.string.issue_previous_section),
                                modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                                color = RoomMateTheme.colors.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        item(key = "previous-group") {
                            CompletedIssuesGroup(completed, onDetail)
                        }
                    } else {
                        items(allItems, key = IssueSummary::id) { issue ->
                            if (issue.status == IssueStatus.Done) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                ) {
                                    CompletedIssueRow(issue, showDivider = false) { onDetail(issue.id) }
                                }
                            } else {
                                ActiveIssueCard(issue = issue, onClick = { onDetail(issue.id) })
                            }
                        }
                    }
                }
            }

            if (state.nextCursor != null) {
                item(key = "more") {
                    RmButton(
                        text = stringResource(R.string.issue_load_more),
                        onClick = model::loadMore,
                        modifier = Modifier.fillMaxWidth(),
                        variant = RmButtonVariant.Link,
                        loading = state.loadingMore,
                    )
                }
            }
        }

        FloatingActionButton(
            onClick = onCreate,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            containerColor = ButtonBlue,
            contentColor = Color.White,
            shape = CircleShape,
        ) {
            Icon(
                painterResource(R.drawable.ic_room_add),
                contentDescription = stringResource(R.string.issue_fab_report),
            )
        }
    }
}

@Composable
private fun IssueFilterBar(
    selected: IssueStatus?,
    onSelect: (IssueStatus?) -> Unit,
) {
    val options = listOf(
        null to R.string.issue_filter_all,
        IssueStatus.New to R.string.issue_filter_new,
        IssueStatus.InProgress to R.string.issue_filter_in_progress,
        IssueStatus.Done to R.string.issue_filter_done,
    )
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f

    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (status, labelRes) ->
            val isSelected = selected == status
            Surface(
                onClick = { onSelect(status) },
                shape = CircleShape,
                color = if (isSelected) scheme.primary.copy(alpha = softAlpha) else colors.controlFill,
                modifier = Modifier.semantics {
                    role = Role.RadioButton
                    this.selected = isSelected
                },
            ) {
                Text(
                    text = stringResource(labelRes),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    color = if (isSelected) scheme.primary else colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun ActiveIssueCard(
    issue: IssueSummary,
    onClick: () -> Unit,
) {
    val colors = RoomMateTheme.colors
    val elevation = if (colors.isDark) 0.dp else 2.dp
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = elevation,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                IssueThumbnail(thumbnailUrl = issue.thumbnailUrl, size = 64.dp)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = issue.title,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.01).sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = buildList {
                        add(stringResource(R.string.issue_reported_by, issue.reporter.displayName))
                        add(formatIssueShortDate(issue.createdAt))
                        add(issue.location)
                        if (issue.photoCount > 0) {
                            add(stringResource(R.string.issue_photos_count, issue.photoCount))
                        }
                    }.joinToString(" · ")
                    Text(
                        text = subtitle,
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (issue.priority == IssuePriority.Urgent) {
                            UrgentBadge()
                        }
                        StatusChip(issueStatusChip(issue.status))
                    }
                }
            }

            IssueProgressStepper(status = issue.status)

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.input,
                modifier = Modifier.fillMaxWidth(),
            ) {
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
                    if (issue.assignee != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MemberAvatar(
                                name = issue.assignee.displayName,
                                avatarUrl = issue.assignee.avatarUrl,
                                size = 22.dp,
                            )
                            Text(
                                text = issue.assignee.displayName,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.issue_unassigned),
                            color = colors.textSecondary,
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompletedIssuesGroup(
    items: List<IssueSummary>,
    onDetail: (String) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column {
            items.forEachIndexed { index, issue ->
                CompletedIssueRow(
                    issue = issue,
                    showDivider = index < items.lastIndex,
                    onClick = { onDetail(issue.id) },
                )
            }
        }
    }
}

@Composable
private fun CompletedIssueRow(
    issue: IssueSummary,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    val colors = RoomMateTheme.colors
    val greenSoft = colors.success.copy(alpha = if (colors.isDark) 0.20f else 0.12f)
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (issue.thumbnailUrl != null) {
                IssueThumbnail(thumbnailUrl = issue.thumbnailUrl, size = 36.dp, cornerRadius = 11.dp)
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(greenSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_wrench),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = colors.success,
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = issue.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (issue.priority == IssuePriority.Urgent) {
                        UrgentBadge()
                    }
                }
                val sub = buildList {
                    add(issue.assignee?.displayName ?: issue.location)
                    if (issue.assignee != null) add(issue.location)
                    issue.estimatedCost?.takeIf { it > 0 }?.let { add(formatVnd(it)) }
                    add(formatIssueShortDate(issue.createdAt))
                }.joinToString(" · ")
                Text(
                    text = sub,
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusChip(issueStatusChip(issue.status))
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 62.dp),
                color = colors.separator,
                thickness = 0.5.dp,
            )
        }
    }
}

/**
 * 3-step horizontal progress indicator matching RumMate UI Design.html:
 * Mới — Đang xử lý — Đã xong.
 */
@Composable
internal fun IssueProgressStepper(
    status: IssueStatus,
    modifier: Modifier = Modifier,
) {
    val colors = RoomMateTheme.colors
    val step = issueStepIndex(status)
    val labels = listOf(
        stringResource(R.string.status_issue_new),
        stringResource(R.string.status_issue_in_progress),
        stringResource(R.string.status_done),
    )

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        labels.forEachIndexed { index, label ->
            val done = index < step || (index == 2 && status == IssueStatus.Done)
            val current = index == step && status != IssueStatus.Done
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.dp)
                                .background(
                                    when {
                                        index == 0 -> Color.Transparent
                                        index <= step -> colors.success
                                        else -> colors.separator
                                    },
                                ),
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.dp)
                                .background(
                                    when {
                                        index == labels.lastIndex -> Color.Transparent
                                        index < step -> colors.success
                                        else -> colors.separator
                                    },
                                ),
                        )
                    }
                    when {
                        done -> Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(colors.success),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = Color.White,
                            )
                        }
                        current -> Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surface)
                                .border(6.dp, colors.warning, CircleShape),
                        )
                        else -> Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surface)
                                .border(2.dp, colors.separator, CircleShape),
                        )
                    }
                }
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (done || current) MaterialTheme.colorScheme.onSurface else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun UrgentBadge(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val dark = RoomMateTheme.colors.isDark
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = scheme.error.copy(alpha = if (dark) 0.22f else 0.12f),
    ) {
        Text(
            text = stringResource(R.string.issue_priority_urgent),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            color = scheme.error,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun IssueThumbnail(
    thumbnailUrl: String?,
    size: Dp,
    cornerRadius: Dp = 14.dp,
    onClick: (() -> Unit)? = null,
) {
    val resolved = resolveAvatarUrl(thumbnailUrl)
    val shape = RoundedCornerShape(cornerRadius)
    val clickModifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    val placeholderBg = if (RoomMateTheme.colors.isDark) Color(0xFF2C2C2E) else Color(0xFF1C1C1E)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(placeholderBg)
            .then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_wrench),
            contentDescription = null,
            modifier = Modifier.size(size * 0.44f),
            tint = Color(0xFF5AC8FA),
        )
        if (resolved != null) {
            AsyncImage(
                model = resolved,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun IssueEmptyCard(filtered: Boolean) {
    val colors = RoomMateTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RmMascot(mood = RumMood.Empty, size = 72.dp)
            Text(
                text = stringResource(if (filtered) R.string.issue_empty_filtered else R.string.issue_empty),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun IssueErrorCard(
    errorRes: Int,
    onRetry: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(errorRes),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            RmButton(
                text = stringResource(R.string.issue_retry),
                onClick = onRetry,
                variant = RmButtonVariant.Link,
            )
        }
    }
}

@Composable
internal fun IssuePhotoDialog(
    url: String,
    onDismiss: () -> Unit,
) {
    val resolved = resolveAvatarUrl(url) ?: url
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .safeDrawingPadding(),
        ) {
            AsyncImage(
                model = resolved,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(16.dp),
                contentScale = ContentScale.Fit,
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape),
            ) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.issue_close_photo),
                    tint = Color.White,
                )
            }
            Spacer(Modifier.height(1.dp))
        }
    }
}
