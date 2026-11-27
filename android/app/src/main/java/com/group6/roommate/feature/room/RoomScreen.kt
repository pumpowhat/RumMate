package com.group6.roommate.feature.room

import androidx.compose.runtime.Composable
import com.group6.roommate.R
import com.group6.roommate.ui.navigation.FeatureLinks
import com.group6.roommate.ui.navigation.RmRoutes

@Composable
internal fun RoomScreen(open: (RmRoutes.Feature) -> Unit) {
    FeatureLinks(
        open,
        R.string.nav_invite to RmRoutes.Invite,
        R.string.nav_member_permissions to RmRoutes.MemberPermissions,
        R.string.nav_stay_calendar to RmRoutes.StayCalendar,
        R.string.nav_leave_room to RmRoutes.LeaveRoom,
    )
}
