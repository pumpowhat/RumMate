package com.group6.roommate.ui.navigation

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import androidx.navigation.navOptions
import androidx.navigation.toRoute
import com.group6.roommate.BuildConfig
import com.group6.roommate.R
import com.group6.roommate.core.preferences.ThemeMode
import com.group6.roommate.feature.auth.AuthRepository
import com.group6.roommate.feature.auth.AuthScreen
import com.group6.roommate.feature.invite.JoinRoomForm
import com.group6.roommate.feature.room.RoomEditor
import com.group6.roommate.feature.room.RoomPicker
import com.group6.roommate.feature.room.RoomRole
import com.group6.roommate.feature.room.RoomsRepository
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.theme.rmScreenEnter
import com.group6.roommate.ui.theme.rmScreenExit

/** Invite QR codes encode `roommate://join?code=…` (see the intent-filter in AndroidManifest.xml). */
private const val INVITE_LINK_BASE = "roommate://join"

/** The debug sample room never makes room-scoped API calls. */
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
internal fun RmNavHost(
    themeMode: ThemeMode,
    darkTheme: Boolean,
    signedIn: Boolean?,
    rooms: dagger.Lazy<RoomsRepository>,
    auth: dagger.Lazy<AuthRepository>,
    inviteLink: Uri?,
    onInviteLinkHandled: () -> Unit,
    onModeChange: (ThemeMode) -> Unit,
) {
    if (signedIn == null) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        return
    }
    key(signedIn) {
        RoomNavigation(themeMode, darkTheme, signedIn, rooms, auth, inviteLink, onInviteLinkHandled, onModeChange)
    }
}

@Composable
private fun RoomNavigation(
    themeMode: ThemeMode,
    darkTheme: Boolean,
    signedIn: Boolean,
    rooms: dagger.Lazy<RoomsRepository>,
    auth: dagger.Lazy<AuthRepository>,
    inviteLink: Uri?,
    onInviteLinkHandled: () -> Unit,
    onModeChange: (ThemeMode) -> Unit,
) {
    val nav = rememberNavController()
    val latestMode = rememberUpdatedState(themeMode)
    val latestDark = rememberUpdatedState(darkTheme)
    val latestOnModeChange = rememberUpdatedState(onModeChange)
    val theme = remember(latestMode, latestDark, latestOnModeChange) {
        ThemeControls(latestMode, latestDark, latestOnModeChange)
    }
    fun openRoom(id: String, name: String, canManage: Boolean) {
        nav.navigate(RmRoutes.Main(id, name, canManage)) {
            popUpTo<RmRoutes.RoomPicker>()
            launchSingleTop = true
        }
    }

    NavHost(
        navController = nav,
        startDestination = if (signedIn) RmRoutes.RoomPicker else RmRoutes.Auth,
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
                    if (BuildConfig.DEBUG) {
                        RmButton(
                            stringResource(R.string.auth_try_demo),
                            { nav.navigate(RmRoutes.RoomPicker) { launchSingleTop = true } },
                            Modifier.fillMaxWidth(), variant = RmButtonVariant.Link,
                        )
                    }
                }
            }
            composable<RmRoutes.Login> {
                AuthScreen(auth.get(), register = false, onBack = { nav.popBackStack() }) {
                    nav.navigate(RmRoutes.Register) {
                        popUpTo<RmRoutes.Welcome>()
                        launchSingleTop = true
                    }
                }
            }
            composable<RmRoutes.Register> {
                AuthScreen(auth.get(), register = true, onBack = { nav.popBackStack() }) {
                    nav.navigate(RmRoutes.Login) {
                        popUpTo<RmRoutes.Welcome>()
                        launchSingleTop = true
                    }
                }
            }
        }
        composable<RmRoutes.RoomPicker> {
            EntryScreen(R.string.nav_pick_room, onBack = if (signedIn) null else ({ nav.popBackStack() })) {
                val demoName = stringResource(R.string.nav_demo_room)
                RoomPicker(
                    rooms = if (signedIn) rooms.get() else null,
                    onCreate = { nav.navigate(RmRoutes.CreateRoom) { launchSingleTop = true } },
                    onJoin = { nav.navigate(RmRoutes.JoinRoom()) { launchSingleTop = true } },
                    onChoose = { openRoom(it.id, it.name, it.role == RoomRole.Owner) },
                    onDemoRoom = if (BuildConfig.DEBUG && !signedIn) ({ openRoom(DEMO_ROOM_ID, demoName, false) }) else null,
                )
            }
        }
        composable<RmRoutes.JoinRoom>(
            deepLinks = listOf(navDeepLink<RmRoutes.JoinRoom>(basePath = INVITE_LINK_BASE)),
        ) { entry ->
            if (signedIn) {
                val back: () -> Unit = { nav.popBackStack() }
                EntryScreen(R.string.invite_join_title, onBack = back) {
                    JoinRoomForm(initialCode = entry.toRoute<RmRoutes.JoinRoom>().code, onFinished = back)
                }
            }
        }
        composable<RmRoutes.CreateRoom> {
            if (signedIn) {
                EntryScreen(R.string.room_create, onBack = { nav.popBackStack() }) {
                    RoomEditor(room = null) { openRoom(it.id, it.name, true) }
                }
            }
        }
        composable<RmRoutes.Main> { entry ->
            val room = entry.toRoute<RmRoutes.Main>()
            RoomShell(
                room = room,
                theme = theme,
                rooms = if (signedIn && room.roomId != DEMO_ROOM_ID) rooms.get() else null,
                onPickRoom = { nav.popBackStack<RmRoutes.RoomPicker>(inclusive = false) },
            )
        }
    }

    // A signed-out user keeps the link until sign-in recreates this graph with signedIn = true.
    if (signedIn && inviteLink != null) {
        LaunchedEffect(inviteLink) {
            // navigate(Uri) stacks the join screen on the current one, so Back returns there;
            // handleDeepLink would clear the back stack and Back would close the app.
            // A second QR scanned on the join screen replaces it with a fresh entry, so its
            // JoinRoomViewModel does not keep the previous code's "request sent" state.
            if (nav.graph.hasDeepLink(inviteLink)) {
                nav.navigate(inviteLink, navOptions { popUpTo<RmRoutes.JoinRoom> { inclusive = true } })
            }
            onInviteLinkHandled()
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
            Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (onBack != null) NavBackButton(onBack)
            Text(stringResource(title), style = MaterialTheme.typography.displaySmall)
            content()
        }
    }
}
