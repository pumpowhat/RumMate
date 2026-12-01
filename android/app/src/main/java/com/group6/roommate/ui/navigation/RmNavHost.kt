package com.group6.roommate.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.group6.roommate.R
import com.group6.roommate.core.preferences.ThemeMode
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.theme.rmScreenEnter
import com.group6.roommate.ui.theme.rmScreenExit

/** Placeholder IDs until the room picker and payment list load real data. */
internal const val DEMO_ROOM_ID = "demo-room"
internal const val DEMO_PAYMENT_ID = "demo-payment"

internal class ThemeControls(
    val mode: State<ThemeMode>,
    val dark: State<Boolean>,
    private val onModeChange: State<(ThemeMode) -> Unit>,
) {
    fun setMode(mode: ThemeMode) = onModeChange.value(mode)

    fun toggle() = setMode(if (dark.value) ThemeMode.Light else ThemeMode.Dark)
}

@Composable
internal fun RmNavHost(themeMode: ThemeMode, darkTheme: Boolean, onModeChange: (ThemeMode) -> Unit) {
    val nav = rememberNavController()
    val latestMode = rememberUpdatedState(themeMode)
    val latestDark = rememberUpdatedState(darkTheme)
    val latestOnModeChange = rememberUpdatedState(onModeChange)
    val theme = remember(latestMode, latestDark, latestOnModeChange) {
        ThemeControls(latestMode, latestDark, latestOnModeChange)
    }

    NavHost(
        navController = nav,
        startDestination = RmRoutes.Auth,
        enterTransition = { rmScreenEnter() },
        exitTransition = { rmScreenExit() },
        popEnterTransition = { rmScreenEnter(popping = true) },
        popExitTransition = { rmScreenExit(popping = true) },
    ) {
        navigation<RmRoutes.Auth>(startDestination = RmRoutes.Welcome) {
            composable<RmRoutes.Welcome> {
                EntryScreen(R.string.nav_welcome) {
                    RmButton(
                        stringResource(R.string.nav_start),
                        { nav.navigate(RmRoutes.Register) { launchSingleTop = true } },
                        Modifier.fillMaxWidth(),
                    )
                    RmButton(
                        stringResource(R.string.nav_already_registered),
                        { nav.navigate(RmRoutes.Login) { launchSingleTop = true } },
                        Modifier.fillMaxWidth(),
                        variant = RmButtonVariant.Text,
                    )
                }
            }
            composable<RmRoutes.Login> {
                EntryScreen(R.string.nav_login, onBack = { nav.popBackStack() }) {
                    RmButton(
                        stringResource(R.string.nav_login),
                        { nav.navigate(RmRoutes.RoomPicker) { launchSingleTop = true } },
                        Modifier.fillMaxWidth(),
                    )
                    RmButton(
                        stringResource(R.string.nav_register),
                        { nav.navigate(RmRoutes.Register) { launchSingleTop = true } },
                        Modifier.fillMaxWidth(),
                        variant = RmButtonVariant.Text,
                    )
                }
            }
            composable<RmRoutes.Register> {
                EntryScreen(R.string.nav_register, onBack = { nav.popBackStack() }) {
                    RmButton(
                        stringResource(R.string.nav_register),
                        { nav.navigate(RmRoutes.RoomPicker) { launchSingleTop = true } },
                        Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        composable<RmRoutes.RoomPicker> {
            EntryScreen(R.string.nav_pick_room, onBack = { nav.popBackStack() }) {
                RmListGroup {
                    RmListRow(
                        title = stringResource(R.string.nav_demo_room),
                        subtitle = stringResource(R.string.nav_demo_room_summary),
                        onClick = {
                            nav.navigate(RmRoutes.Main(DEMO_ROOM_ID)) {
                                popUpTo<RmRoutes.Auth> { inclusive = true }
                                launchSingleTop = true
                            }
                        },
                    )
                }
            }
        }
        composable<RmRoutes.Main> { entry ->
            RoomShell(entry.toRoute<RmRoutes.Main>().roomId, theme)
        }
    }
}

@Composable
private fun EntryScreen(
    @StringRes title: Int,
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (onBack != null) NavBackButton(onBack)
            Text(stringResource(title), style = MaterialTheme.typography.displaySmall)
            content()
        }
    }
}
