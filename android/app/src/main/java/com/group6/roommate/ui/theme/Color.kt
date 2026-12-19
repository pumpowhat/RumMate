package com.group6.roommate.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class RoomMateColors(
    val accent: Color,
    val success: Color,
    val warning: Color,
    val textSecondary: Color,
    val separator: Color,
    val input: Color,
    val controlFill: Color,
    val segmentedThumb: Color,
    val isDark: Boolean,
)

internal val ButtonBlue = Color(0xFF0071E3)
internal val NeutralControlTint = Color(0x24787880)
internal val SettingIconGray = Color(0xFF3A3A3C)
internal val SwitchOnGreen = Color(0xFF34C759)

internal val LightRoomMateColors = RoomMateColors(
    accent = Color(0xFF5E5CE6),
    success = Color(0xFF248A3D),
    warning = Color(0xFFC93400),
    textSecondary = Color(0xFF6E6E73),
    separator = Color(0xFFD2D2D7),
    input = Color(0xFFF5F5F7),
    controlFill = Color(0x24787880),
    segmentedThumb = Color.White,
    isDark = false,
)
internal val DarkRoomMateColors = RoomMateColors(
    accent = Color(0xFF7D7AFF),
    success = Color(0xFF30D158),
    warning = Color(0xFFFF9F0A),
    textSecondary = Color(0xFFA1A1A6),
    separator = Color(0xFF38383A),
    input = Color(0xFF2C2C2E),
    controlFill = Color(0x47787880),
    segmentedThumb = Color(0xFF636366),
    isDark = true,
)

private val LightText = Color(0xFF1D1D1F)
private val DarkText = Color(0xFFF5F5F7)

internal val LightColorScheme = lightColorScheme(
    primary = ButtonBlue, onPrimary = Color.White,
    secondary = LightRoomMateColors.accent, onSecondary = Color.White,
    background = Color(0xFFF5F5F7), onBackground = LightText,
    surface = Color.White, onSurface = LightText,
    surfaceVariant = LightRoomMateColors.input, onSurfaceVariant = LightRoomMateColors.textSecondary,
    surfaceContainer = LightRoomMateColors.input,
    outline = LightRoomMateColors.textSecondary, outlineVariant = LightRoomMateColors.separator,
    error = Color(0xFFD70015), onError = Color.White,
)
internal val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF3395FF), onPrimary = Color.Black,
    secondary = DarkRoomMateColors.accent, onSecondary = Color.Black,
    background = Color.Black, onBackground = DarkText,
    surface = Color(0xFF1C1C1E), onSurface = DarkText,
    surfaceVariant = DarkRoomMateColors.input, onSurfaceVariant = DarkRoomMateColors.textSecondary,
    surfaceContainer = DarkRoomMateColors.input,
    outline = DarkRoomMateColors.textSecondary, outlineVariant = DarkRoomMateColors.separator,
    error = Color(0xFFFF453A), onError = Color.Black,
)
