package com.group6.roommate

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.preferences.ThemeMode
import com.group6.roommate.core.preferences.ThemePreferences
import com.group6.roommate.feature.auth.AuthRepository
import com.group6.roommate.feature.room.RoomsRepository
import com.group6.roommate.ui.navigation.RmNavHost
import com.group6.roommate.ui.theme.RoomMateTheme
import com.group6.roommate.feature.notification.NotificationTarget
import com.group6.roommate.feature.notification.PushHub
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var tokens: TokenStore
    @Inject internal lateinit var auth: dagger.Lazy<AuthRepository>
    @Inject internal lateinit var rooms: dagger.Lazy<RoomsRepository>
    @Inject internal lateinit var pushes: PushHub

    /** An invite link waiting for the user to be signed in, then handed to the NavController. */
    private val inviteLink = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        inviteLink.value = if (savedInstanceState == null) intent.inviteLink()
        else savedInstanceState.getString(KEY_INVITE_LINK)?.toUri()
        // RmNavHost hands the link over itself once signed in, so NavHost must not handle it on launch.
        if (intent.inviteLink() != null) intent = Intent(intent).setData(null)
        if (savedInstanceState == null) NotificationTarget.fromIntent(intent)?.let(pushes::open)
        enableEdgeToEdge()
        val themePreferences = ThemePreferences(this)
        setContent {
            val scope = rememberCoroutineScope()
            val mode by themePreferences.mode.collectAsState(initial = ThemeMode.System)
            val signedIn by tokens.isSignedIn.collectAsState(initial = null)
            val darkTheme = mode.isDark(isSystemInDarkTheme())
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            // Keeps the keyboard insets observed. When a screen is replaced while the keyboard is
            // closing, nothing else may be listening, and the next screen keeps the empty space.
            WindowInsets.ime
            RoomMateTheme(darkTheme = darkTheme) {
                RmNavHost(
                    mode, darkTheme, signedIn, rooms, auth,
                    inviteLink = inviteLink.value,
                    onInviteLinkHandled = { inviteLink.value = null },
                ) { selected ->
                    scope.launch { themePreferences.setMode(selected) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.inviteLink()?.let { inviteLink.value = it }
        NotificationTarget.fromIntent(intent)?.let(pushes::open)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_INVITE_LINK, inviteLink.value?.toString())
    }

    private fun Intent.inviteLink(): Uri? =
        data?.takeIf { action == Intent.ACTION_VIEW && it.scheme == "roommate" && it.host == "join" }

    private companion object {
        const val KEY_INVITE_LINK = "invite_link"
    }
}
