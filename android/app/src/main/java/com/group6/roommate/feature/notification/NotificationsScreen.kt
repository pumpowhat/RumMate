package com.group6.roommate.feature.notification

import android.text.format.DateUtils
import androidx.compose.foundation.background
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.Instant

/** The room's notifications, newest first. A tap opens what it is about and marks it read. */
@Composable
internal fun NotificationsScreen(
    roomId: String,
    open: (RmRoutes.Feature) -> Unit,
    model: NotificationsViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId) { model.open(roomId) }
    val items = state.items

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        if (items != null && items.any { it.readAt == null }) {
            item(key = "read-all") {
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
                    RmButton(
                        stringResource(R.string.notification_mark_all_read),
                        model::markAllRead,
                        variant = RmButtonVariant.Link,
                    )
                }
            }
        }
        when {
            items == null && state.error == null -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            items != null && items.isEmpty() -> item(key = "empty") {
                Text(
                    stringResource(R.string.notification_empty),
                    Modifier.fillMaxWidth().padding(32.dp),
                    color = RoomMateTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            items != null -> items(items, key = AppNotification::id) { item ->
                NotificationRow(item) { open(model.open(item)) }
            }
        }
        if (state.nextCursor != null) {
            item(key = "more") {
                RmButton(
                    stringResource(R.string.notification_load_more),
                    model::loadMore,
                    Modifier.fillMaxWidth(),
                    variant = RmButtonVariant.Link,
                    loading = state.loadingMore,
                )
            }
        }
        state.error?.let { error ->
            item(key = "error") {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(error),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    RmButton(stringResource(R.string.notification_retry), model::refresh, variant = RmButtonVariant.Link)
                }
            }
        }
    }
}

@Composable
private fun NotificationRow(item: AppNotification, onClick: () -> Unit) {
    val unread = item.readAt == null
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .background(if (unread) scheme.primary.copy(alpha = 0.06f) else scheme.background)
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(36.dp).background(scheme.primary.copy(alpha = 0.12f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(categoryIcon(NotificationCategory.of(item.category))),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    item.body,
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    relativeTime(item.createdAt),
                    color = if (unread) scheme.primary else RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (unread) {
                val label = stringResource(R.string.notification_unread)
                Box(
                    Modifier.padding(top = 6.dp).size(8.dp).background(scheme.primary, CircleShape)
                        .semantics { this.contentDescription = label },
                )
            }
        }
        HorizontalDivider(Modifier.padding(start = 64.dp), color = RoomMateTheme.colors.separator, thickness = 0.5.dp)
    }
}

internal fun categoryIcon(category: NotificationCategory?) = when (category) {
    NotificationCategory.Chat -> R.drawable.ic_nav_chat
    NotificationCategory.Expenses -> R.drawable.ic_nav_wallet
    NotificationCategory.Chores -> R.drawable.ic_nav_chores
    NotificationCategory.Room -> R.drawable.ic_nav_members
    NotificationCategory.Home, null -> R.drawable.ic_nav_home
}

/** "Vừa xong", then "5 phút trước" in the phone's language. */
@Composable
private fun relativeTime(timestamp: String): String {
    val time = try {
        Instant.parse(timestamp).toEpochMilli()
    } catch (_: Exception) {
        return timestamp
    }
    val now = System.currentTimeMillis()
    return if (now - time < DateUtils.MINUTE_IN_MILLIS) {
        stringResource(R.string.notification_just_now)
    } else {
        DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS).toString()
    }
}
