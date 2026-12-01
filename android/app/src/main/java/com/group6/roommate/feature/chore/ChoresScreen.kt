package com.group6.roommate.feature.chore

import androidx.compose.runtime.Composable
import com.group6.roommate.R
import com.group6.roommate.ui.navigation.FeatureLinks
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.navigation.RmRoutes

@Composable
internal fun ChoresScreen(open: (RmRoutes.Feature) -> Unit) {
    RoomPageColumn {
        FeatureLinks(
            open,
            R.string.nav_chore_swap to RmRoutes.ChoreSwap,
        )
    }
}
