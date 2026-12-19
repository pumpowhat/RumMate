package com.group6.roommate.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle

private val LocalRoomMateColors = staticCompositionLocalOf { LightRoomMateColors }

object RoomMateTheme {
    val colors: RoomMateColors
        @Composable @ReadOnlyComposable get() = LocalRoomMateColors.current

    val amount: TextStyle get() = AmountStyle
    val monoCode: TextStyle get() = MonoCodeStyle
}

@Composable
fun RoomMateTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalRoomMateColors provides if (darkTheme) DarkRoomMateColors else LightRoomMateColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
            typography = RoomMateTypography,
            shapes = RoomMateShapes,
            content = content,
        )
    }
}
