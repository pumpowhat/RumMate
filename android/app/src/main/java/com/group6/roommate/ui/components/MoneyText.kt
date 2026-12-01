package com.group6.roommate.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.ui.theme.RoomMateTheme

/**
 * A signed balance: negative in warning, positive in success, and zero ("0 ₫") in the
 * regular text color, as on the prototype's settled-up state.
 *
 * Tabular figures only take effect with the Bold weight of Be Vietnam Pro (the bundled
 * derivative adds `tnum`); with Medium or Regular styles the digits keep proportional widths.
 */
@Composable
fun MoneyText(amount: Long, modifier: Modifier = Modifier, style: TextStyle = RoomMateTheme.amount) {
    val colors = RoomMateTheme.colors
    Text(
        text = formatVnd(amount, showPositiveSign = true),
        modifier = modifier,
        color = when {
            amount < 0 -> colors.warning
            amount > 0 -> colors.success
            else -> MaterialTheme.colorScheme.onSurface
        },
        style = style.copy(fontFeatureSettings = "tnum"),
    )
}
