package com.group6.roommate.feature.home

import androidx.compose.runtime.Composable
import com.group6.roommate.R
import com.group6.roommate.ui.navigation.FeatureLinks
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.navigation.RmRoutes

@Composable
internal fun HomeScreen(open: (RmRoutes.Feature) -> Unit) {
    RoomPageColumn {
        FeatureLinks(
            open,
            R.string.nav_board_and_polls to RmRoutes.BoardAndPolls,
            R.string.nav_asset_loans to RmRoutes.AssetLoans,
            R.string.nav_issues to RmRoutes.Issues,
        )
    }
}
