package com.group6.roommate.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.group6.roommate.BuildConfig
import com.group6.roommate.ui.theme.RoomMateTheme
import kotlin.math.abs
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private data class AvatarPalette(val lightBg: Color, val lightFg: Color, val darkBg: Color, val darkFg: Color)

// Per-member avatar palette matching the RumMate design system.
private val AvatarColors = listOf(
    AvatarPalette(Color(0xFFE3EEFC), Color(0xFF0058B0), Color(0x3D3395FF), Color(0xFF8CC2FF)), // Blue
    AvatarPalette(Color(0xFFF1E6FA), Color(0xFF7B2CBF), Color(0x42BF5AF2), Color(0xFFDDA8FA)), // Purple
    AvatarPalette(Color(0xFFFDEBD9), Color(0xFF9A4300), Color(0x3DFF9F0A), Color(0xFFFFC266)), // Orange
    AvatarPalette(Color(0xFFE2F3E6), Color(0xFF1E6B34), Color(0x3830D158), Color(0xFF7EE29A)), // Green
    AvatarPalette(Color(0xFFDDF3FB), Color(0xFF00627F), Color(0x3864D2FF), Color(0xFF7FD8FF)), // Cyan
    AvatarPalette(Color(0xFFFCE4EA), Color(0xFFA3123A), Color(0x38FF375F), Color(0xFFFF8FA8)), // Rose
)

/**
 * Resolves a backend-relative avatar path (e.g. `/api/v1/files/{id}/content?…`) against [baseUrl],
 * while keeping absolute URLs (such as Google profile photos or local `content://` URIs) as-is.
 */
internal fun resolveAvatarUrl(url: String?, baseUrl: String = BuildConfig.BASE_URL): String? {
    val trimmed = url?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    if (!trimmed.startsWith("/")) return trimmed
    return baseUrl.toHttpUrlOrNull()?.resolve(trimmed)?.toString() ?: trimmed
}

/**
 * Circular member avatar with deterministic per-member color from the RumMate design palette
 * and optional photo loaded via Coil.
 */
@Composable
fun MemberAvatar(
    name: String,
    modifier: Modifier = Modifier,
    avatarUrl: String? = null,
    size: Dp = 38.dp,
    announceName: Boolean = false,
) {
    val key = name.trim().lowercase()
    val index = abs(key.hashCode()) % AvatarColors.size
    val palette = AvatarColors[index]
    val dark = RoomMateTheme.colors.isDark
    val bg = if (dark) palette.darkBg else palette.lightBg
    val fg = if (dark) palette.darkFg else palette.lightFg
    val initial = name.trim().firstOrNull()?.uppercase() ?: "?"

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .then(
                if (announceName && name.isNotBlank()) Modifier.semantics { contentDescription = name }
                else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            color = fg,
            fontSize = (size.value * 0.37f).sp,
            fontWeight = FontWeight.Bold,
        )
        val resolvedUrl = resolveAvatarUrl(avatarUrl)
        if (resolvedUrl != null) {
            AsyncImage(
                model = resolvedUrl,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}
