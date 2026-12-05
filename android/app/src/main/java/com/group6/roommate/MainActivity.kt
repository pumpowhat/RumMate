package com.group6.roommate

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.view.WindowCompat
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.preferences.ThemeMode
import com.group6.roommate.core.preferences.ThemePreferences
import com.group6.roommate.feature.auth.AuthRepository
import com.group6.roommate.feature.room.RoomsRepository
import com.group6.roommate.ui.navigation.RmNavHost
import com.group6.roommate.ui.theme.RoomMateTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var tokens: TokenStore
    @Inject internal lateinit var auth: dagger.Lazy<AuthRepository>
    @Inject internal lateinit var rooms: dagger.Lazy<RoomsRepository>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            RoomMateTheme(darkTheme = darkTheme) {
                RmNavHost(mode, darkTheme, signedIn, rooms, auth) { selected ->
                    scope.launch { themePreferences.setMode(selected) }
                }
            }
        }
    }
}
