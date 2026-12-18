package com.group6.roommate.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
fun RmCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val elevation = if (RoomMateTheme.colors.isDark) 0.dp else 2.dp
    Surface(modifier, shape = MaterialTheme.shapes.large, shadowElevation = elevation) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun RmListGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(content = content)
    }
}

@Composable
fun RmListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    showDivider: Boolean = false,
    titleColor: Color = Color.Unspecified,
) {
    val clickable = if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)
    Column(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().then(clickable).heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, color = titleColor, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (subtitle != null) {
                    Text(subtitle, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
            trailing?.invoke()
        }
        if (showDivider) {
            val indent = if (leading == null) 16.dp else 64.dp
            HorizontalDivider(Modifier.padding(start = indent), color = RoomMateTheme.colors.separator, thickness = 0.5.dp)
        }
    }
}
