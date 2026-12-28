package com.group6.roommate.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.feature.profile.ProfileButton
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.RoomMateTheme

/**
 * [onProfile] and [onNotifications] are null in the signed-out demo room. [unread] is read
 * only by the bell, so a new notification recomposes the bell and not the whole page.
 */
internal data class RoomToolbar(
    val name: String,
    val onPickRoom: () -> Unit,
    val onProfile: (() -> Unit)? = null,
    val onNotifications: (() -> Unit)? = null,
    val unread: () -> Int = { 0 },
)

internal val LocalRoomToolbar = staticCompositionLocalOf<RoomToolbar> {
    error("RoomPage must be shown inside RoomShell")
}

/**
 * A room screen with a collapsing large title. The page does not scroll by itself: put plain
 * content in [RoomPageColumn], or use a `LazyColumn` for lists (chat, ledger, history). Both
 * dispatch nested scroll, so the title still collapses.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoomPage(
    @StringRes title: Int,
    theme: ThemeControls,
    onBack: (() -> Unit)?,
    content: @Composable () -> Unit,
    compact: Boolean = false,
    extraActions: (@Composable RowScope.() -> Unit)? = null,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val scheme = MaterialTheme.colorScheme
    val room = LocalRoomToolbar.current
    val titleContent: @Composable () -> Unit = {
        Text(stringResource(title), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val navigationIcon: @Composable () -> Unit = {
        if (onBack == null) {
            Surface(
                onClick = room.onPickRoom,
                modifier = Modifier.padding(horizontal = 8.dp),
                shape = CircleShape,
                color = RoomMateTheme.colors.controlFill,
            ) {
                Row(
                    modifier = Modifier.padding(start = 5.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(7.dp),
                        color = ButtonBlue,
                        contentColor = Color.White,
                    ) {
                        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                painterResource(R.drawable.ic_nav_home),
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    Text(
                        room.name,
                        Modifier.widthIn(max = if (compact) 110.dp else 180.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        painterResource(R.drawable.ic_chevron_down),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        } else {
            NavBackButton(onBack)
        }
    }
    val actions: @Composable RowScope.() -> Unit = {
        extraActions?.invoke(this)
        val bell = if (onBack == null) room.onNotifications else null
        bell?.let { NotificationsButton(room.unread(), it) }
        // The room pill leaves no room for both on a phone; signed-in users switch themes in Profile.
        if (bell == null) {
            val dark = theme.dark.value
            IconButton(onClick = theme::toggle) {
                Icon(
                    painterResource(if (dark) R.drawable.ic_nav_sun else R.drawable.ic_nav_moon),
                    contentDescription = stringResource(
                        if (dark) R.string.nav_light_mode else R.string.nav_dark_mode,
                    ),
                    tint = scheme.primary,
                )
            }
        }
        room.onProfile?.let { ProfileButton(it) }
    }
    val colors = TopAppBarDefaults.topAppBarColors(
        containerColor = scheme.background,
        scrolledContainerColor = scheme.surface,
    )
    Scaffold(
        modifier = if (compact) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = scheme.background,
        topBar = {
            if (compact) {
                TopAppBar(titleContent, navigationIcon = navigationIcon, actions = actions, colors = colors)
            } else {
                LargeTopAppBar(
                    title = titleContent,
                    navigationIcon = navigationIcon,
                    actions = actions,
                    scrollBehavior = scrollBehavior,
                    colors = colors,
                )
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) {
            content()
        }
    }
}

@Composable
private fun NotificationsButton(unread: Int, onClick: () -> Unit) {
    val description = if (unread > 0) {
        stringResource(R.string.notification_open_count, unread)
    } else {
        stringResource(R.string.notification_open)
    }
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = description }) {
        BadgedBox(badge = {
            if (unread > 0) Badge { Text(if (unread > 99) "99+" else unread.toString()) }
        }) {
            Icon(painterResource(R.drawable.ic_notification), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Scrolling content for a [RoomPage] that is not a lazy list. */
@Composable
internal fun RoomPageColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), content = content)
}

@Composable
internal fun NavBackButton(onBack: () -> Unit, enabled: Boolean = true) {
    IconButton(onClick = onBack, enabled = enabled) {
        Icon(
            painterResource(R.drawable.ic_nav_back),
            contentDescription = stringResource(R.string.nav_back),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun FeatureLinks(open: (RmRoutes.Feature) -> Unit, vararg links: Pair<Int, RmRoutes.Feature>) {
    RmListGroup {
        links.forEachIndexed { index, (label, route) ->
            RmListRow(
                title = stringResource(label),
                onClick = { open(route) },
                showDivider = index < links.lastIndex,
            )
        }
    }
}
