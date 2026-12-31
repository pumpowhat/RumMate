package com.group6.roommate.ui.navigation

import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import androidx.navigation.navOptions
import androidx.navigation.toRoute
import com.group6.roommate.BuildConfig
import com.group6.roommate.R
import com.group6.roommate.core.preferences.ThemeMode
import com.group6.roommate.feature.admin.AdminScreen
import com.group6.roommate.feature.auth.AuthRepository
import com.group6.roommate.feature.auth.AuthScreen
import com.group6.roommate.feature.auth.ForgotPasswordScreen
import com.group6.roommate.feature.invite.JoinRoomForm
import com.group6.roommate.feature.notification.NotificationRoomLink
import com.group6.roommate.feature.payment.BankAccountScreen
import com.group6.roommate.feature.profile.EditProfileScreen
import com.group6.roommate.feature.profile.ProfileButton
import com.group6.roommate.feature.profile.ProfileScreen
import com.group6.roommate.feature.room.RoomEditor
import com.group6.roommate.feature.room.RoomPicker
import com.group6.roommate.feature.room.RoomRole
import com.group6.roommate.feature.room.RoomsRepository
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmMascot
import com.group6.roommate.ui.components.RumMood
import com.group6.roommate.ui.theme.RoomMateTheme
import com.group6.roommate.ui.theme.rmScreenEnter
import com.group6.roommate.ui.theme.rmScreenExit

/** Invite QR codes encode `roommate://join?code=…` (see the intent-filter in AndroidManifest.xml). */
private const val INVITE_LINK_BASE = "roommate://join"

/** The debug sample room never makes room-scoped API calls. */
internal const val DEMO_ROOM_ID = "demo-room"

private const val PROFILE_UPDATED_KEY = "profile_updated"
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
    val openProfile: () -> Unit = { nav.navigate(RmRoutes.Profile) { launchSingleTop = true } }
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
                WelcomeScreen(
                    onStart = { nav.navigate(RmRoutes.Register) { launchSingleTop = true } },
                    onLogin = { nav.navigate(RmRoutes.Login) { launchSingleTop = true } },
                    onDemo = if (BuildConfig.DEBUG) ({ nav.navigate(RmRoutes.RoomPicker) { launchSingleTop = true } }) else null,
                )
            }
            composable<RmRoutes.Login> {
                AuthScreen(
                    auth.get(), register = false,
                    onBack = { nav.popBackStack() },
                    onForgot = { nav.navigate(RmRoutes.ForgotPassword(it)) { launchSingleTop = true } },
                ) {
                    nav.navigate(RmRoutes.Register) {
                        popUpTo<RmRoutes.Welcome>()
                        launchSingleTop = true
                    }
                }
            }
            composable<RmRoutes.ForgotPassword> {
                ForgotPasswordScreen(onBack = { nav.popBackStack() })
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
            EntryScreen(
                R.string.nav_pick_room,
                onBack = if (signedIn) null else ({ nav.popBackStack() }),
                action = if (signedIn) ({ ProfileButton(openProfile) }) else null,
            ) {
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
        composable<RmRoutes.Profile> { entry ->
            if (signedIn) {
                val snackbar = remember { SnackbarHostState() }
                val updatedMessage = stringResource(R.string.profile_edit_updated)
                LaunchedEffect(entry, updatedMessage) {
                    entry.savedStateHandle.getStateFlow(PROFILE_UPDATED_KEY, false).collect { updated ->
                        if (updated) {
                            entry.savedStateHandle[PROFILE_UPDATED_KEY] = false
                            snackbar.showSnackbar(updatedMessage)
                        }
                    }
                }
                EntryScreen(R.string.nav_profile, onBack = { nav.popBackStack() }, snackbarHostState = snackbar) {
                    ProfileScreen(
                        theme = theme,
                        onEditProfile = {
                            nav.navigate(RmRoutes.EditProfile) { launchSingleTop = true }
                        },
                        onBankAccount = {
                            nav.navigate(RmRoutes.ProfileBankAccount) { launchSingleTop = true }
                        },
                        onAdmin = { nav.navigate(RmRoutes.Admin) { launchSingleTop = true } },
                    )
                }
            }
        }
        composable<RmRoutes.EditProfile> {
            if (signedIn) {
                EntryScreen(R.string.profile_edit_title, onBack = { nav.popBackStack() }) {
                    EditProfileScreen(onSaved = {
                        nav.previousBackStackEntry?.savedStateHandle?.set(PROFILE_UPDATED_KEY, true)
                        nav.popBackStack()
                    })
                }
            }
        }
        composable<RmRoutes.ProfileBankAccount> {
            if (signedIn) {
                // BankAccountScreen scrolls by itself, so it gets a page without EntryScreen's scroll.
                EntryPage(R.string.nav_bank_account, onBack = { nav.popBackStack() }) { BankAccountScreen() }
            }
        }
        composable<RmRoutes.Admin> {
            if (signedIn) {
                EntryPage(R.string.nav_admin, onBack = { nav.popBackStack() }) { AdminScreen() }
            }
        }
        composable<RmRoutes.Main> { entry ->
            val room = entry.toRoute<RmRoutes.Main>()
            RoomShell(
                room = room,
                theme = theme,
                rooms = if (signedIn && room.roomId != DEMO_ROOM_ID) rooms.get() else null,
                onPickRoom = { nav.popBackStack<RmRoutes.RoomPicker>(inclusive = false) },
                onProfile = if (signedIn) openProfile else null,
            )
        }
    }

    // A tapped push opens its room; the room shell then opens the screen it is about.
    if (signedIn) {
        val entry by nav.currentBackStackEntryAsState()
        val roomId = entry?.takeIf { it.destination.hasRoute<RmRoutes.Main>() }?.toRoute<RmRoutes.Main>()?.roomId
        NotificationRoomLink(roomId, ::openRoom)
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
    action: (@Composable () -> Unit)? = null,
    snackbarHostState: SnackbarHostState? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EntryHeader(title, onBack, action)
                content()
            }
            if (snackbarHostState != null) {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 8.dp),
                )
            }
        }
    }
}

/** Like [EntryScreen], for content that scrolls by itself. */
@Composable
private fun EntryPage(
    @StringRes title: Int,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().imePadding()) {
            Column(Modifier.padding(start = 20.dp, top = 20.dp, end = 20.dp)) { EntryHeader(title, onBack, null) }
            Box(Modifier.weight(1f)) { content() }
        }
    }
}

@Composable
private fun EntryHeader(@StringRes title: Int, onBack: (() -> Unit)?, action: (@Composable () -> Unit)?) {
    if (onBack != null || action != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) NavBackButton(onBack)
            Spacer(Modifier.weight(1f))
            action?.invoke()
        }
    }
    Text(stringResource(title), style = MaterialTheme.typography.displaySmall)
}

@Composable
private fun WelcomeScreen(
    onStart: () -> Unit,
    onLogin: () -> Unit,
    onDemo: (() -> Unit)?,
) {
    val welcomeDesc = stringResource(R.string.nav_welcome)
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    Surface(Modifier.fillMaxSize(), color = scheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            Box(Modifier.semantics { contentDescription = welcomeDesc }) {
                RmMascot(mood = RumMood.Hello, size = 196.dp)
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.welcome_wordmark),
                style = MaterialTheme.typography.displayLarge.copy(
                    fontSize = 40.sp,
                    lineHeight = 44.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.035f).em,
                ),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.welcome_tagline),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                WelcomeFeatureRow(R.drawable.ic_receipt, R.string.welcome_feat_receipt_title, R.string.welcome_feat_receipt_sub)
                WelcomeFeatureRow(R.drawable.ic_nav_chores, R.string.welcome_feat_chores_title, R.string.welcome_feat_chores_sub)
                WelcomeFeatureRow(R.drawable.ic_nav_wallet, R.string.welcome_feat_balance_title, R.string.welcome_feat_balance_sub)
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(24.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(stringResource(R.string.nav_start), onStart, Modifier.fillMaxWidth())
                RmButton(
                    stringResource(R.string.nav_already_registered),
                    onLogin,
                    Modifier.fillMaxWidth(),
                    variant = RmButtonVariant.Link,
                )
                if (onDemo != null) {
                    RmButton(
                        stringResource(R.string.auth_try_demo),
                        onDemo,
                        Modifier.fillMaxWidth(),
                        variant = RmButtonVariant.Link,
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeFeatureRow(@DrawableRes icon: Int, @StringRes title: Int, @StringRes subtitle: Int) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = scheme.primary.copy(alpha = if (RoomMateTheme.colors.isDark) 0.18f else 0.10f),
            contentColor = scheme.primary,
        ) {
            Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(subtitle),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
