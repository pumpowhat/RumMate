package com.group6.roommate.feature.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
internal fun HomeScreen(open: (RmRoutes.Feature) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.20f else 0.12f
    val items = listOf(
        Triple(R.string.nav_board_and_polls, RmRoutes.BoardAndPolls, Triple(R.drawable.ic_megaphone, scheme.primary.copy(alpha = softAlpha), scheme.primary)),
        Triple(R.string.nav_asset_loans, RmRoutes.AssetLoans, Triple(R.drawable.ic_box, colors.accent.copy(alpha = softAlpha), colors.accent)),
        Triple(R.string.nav_issues, RmRoutes.Issues, Triple(R.drawable.ic_wrench, colors.warning.copy(alpha = softAlpha), colors.warning)),
    )
    RoomPageColumn {
        RmListGroup {
            items.forEachIndexed { index, (label, route, visual) ->
                val (icon, bg, fg) = visual
                RmListRow(
                    title = stringResource(label),
                    leading = { HomeFeatureIcon(icon, bg, fg) },
                    trailing = {
                        Icon(
                            painterResource(R.drawable.ic_room_chevron),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = colors.textSecondary,
                        )
                    },
                    onClick = { open(route) },
                    showDivider = index < items.lastIndex,
                )
            }
        }
    }
}

@Composable
private fun HomeFeatureIcon(@DrawableRes icon: Int, background: Color, foreground: Color) {
    Box(
        Modifier.size(38.dp).background(background, RoundedCornerShape(11.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp), tint = foreground)
    }
}
