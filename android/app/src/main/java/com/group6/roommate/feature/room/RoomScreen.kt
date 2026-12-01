package com.group6.roommate.feature.room

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.core.preferences.ThemeMode
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.navigation.FeatureLinks
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.navigation.RmRoutes

@Composable
internal fun RoomScreen(
    open: (RmRoutes.Feature) -> Unit,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
) {
    RoomPageColumn {
        FeatureLinks(
            open,
            R.string.nav_invite to RmRoutes.Invite,
            R.string.nav_member_permissions to RmRoutes.MemberPermissions,
            R.string.nav_stay_calendar to RmRoutes.StayCalendar,
            R.string.nav_leave_room to RmRoutes.LeaveRoom,
        )
        Spacer(Modifier.height(16.dp))
        RmCard(Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.nav_theme),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(8.dp))
            val modes = listOf(
                ThemeMode.System to R.string.nav_theme_system,
                ThemeMode.Light to R.string.nav_theme_light,
                ThemeMode.Dark to R.string.nav_theme_dark,
            )
            RmSegmented(
                options = modes.map { (_, label) -> stringResource(label) },
                selectedIndex = modes.indexOfFirst { (mode, _) -> mode == themeMode },
                onSelect = { onThemeModeChange(modes[it].first) },
            )
        }
    }
}
