package com.group6.roommate.feature.chat

import androidx.compose.runtime.Composable
import com.group6.roommate.R
import com.group6.roommate.ui.navigation.FeatureLinks
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.navigation.RmRoutes

@Composable
internal fun ChatScreen(open: (RmRoutes.Feature) -> Unit) {
    RoomPageColumn {
        FeatureLinks(
            open,
            R.string.nav_receipt to RmRoutes.Receipt,
        )
    }
}
