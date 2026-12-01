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
import com.group6.roommate.core.preferences.ThemeMode
import com.group6.roommate.core.preferences.ThemePreferences
import com.group6.roommate.ui.navigation.RmNavHost
import com.group6.roommate.ui.theme.RoomMateTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val themePreferences = ThemePreferences(this)
        setContent {
            val scope = rememberCoroutineScope()
            val mode by themePreferences.mode.collectAsState(initial = ThemeMode.System)
            val darkTheme = mode.isDark(isSystemInDarkTheme())
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            RoomMateTheme(darkTheme = darkTheme) {
                RmNavHost(mode, darkTheme) { selected ->
                    scope.launch { themePreferences.setMode(selected) }
                }
            }
        }
    }
}
