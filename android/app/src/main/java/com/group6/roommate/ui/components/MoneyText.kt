package com.group6.roommate.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
fun MoneyText(amount: Long, modifier: Modifier = Modifier, style: TextStyle = RoomMateTheme.amount) {
    val colors = RoomMateTheme.colors
    Text(
        text = formatVnd(amount, showPositiveSign = true),
        modifier = modifier,
        color = if (amount < 0) colors.warning else colors.success,
        style = style.copy(fontFeatureSettings = "tnum"),
    )
}
