package com.group6.roommate.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.RoomMateTheme
import com.group6.roommate.ui.theme.pressScale

enum class RmButtonVariant { Primary, Secondary, Text, Link, Destructive }

@Composable
fun RmButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: RmButtonVariant = RmButtonVariant.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val rmColors = RoomMateTheme.colors
    val interactions = remember { MutableInteractionSource() }
    val background = when (variant) {
        RmButtonVariant.Primary -> ButtonBlue
        RmButtonVariant.Secondary -> colors.primary.copy(alpha = if (rmColors.isDark) 0.20f else 0.12f)
        RmButtonVariant.Destructive -> colors.error.copy(alpha = if (rmColors.isDark) 0.18f else 0.10f)
        RmButtonVariant.Text -> rmColors.controlFill
        RmButtonVariant.Link -> Color.Transparent
    }
    val foreground = when (variant) {
        RmButtonVariant.Primary -> Color.White
        RmButtonVariant.Destructive -> colors.error
        RmButtonVariant.Text -> colors.onSurface
        else -> colors.primary
    }
    val compact = variant == RmButtonVariant.Link || variant == RmButtonVariant.Destructive

    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = if (compact) 44.dp else 50.dp).pressScale(interactions),
        enabled = enabled && !loading,
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(
            containerColor = background,
            contentColor = foreground,
            disabledContainerColor = if (loading || background == Color.Transparent) background else colors.onSurface.copy(alpha = 0.12f),
            disabledContentColor = if (loading) foreground else colors.onSurface.copy(alpha = 0.38f),
        ),
        interactionSource = interactions,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(16.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
            Spacer(Modifier.size(8.dp))
        } else if (leadingIcon != null) {
            leadingIcon()
            Spacer(Modifier.size(10.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (variant == RmButtonVariant.Link) FontWeight.Medium else FontWeight.SemiBold,
        )
    }
}
