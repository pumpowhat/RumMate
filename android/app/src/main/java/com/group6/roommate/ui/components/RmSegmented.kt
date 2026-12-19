package com.group6.roommate.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.group6.roommate.ui.theme.RmMotion
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
fun RmSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val themeColors = RoomMateTheme.colors
    val segmentShape = RoundedCornerShape(8.dp)
    BoxWithConstraints(
        modifier.fillMaxWidth().selectableGroup()
            .background(themeColors.controlFill, RoundedCornerShape(10.dp)).padding(2.dp),
    ) {
        if (selectedIndex in options.indices) {
            val segmentWidth = maxWidth / options.size
            val offset by animateDpAsState(segmentWidth * selectedIndex.toFloat(), RmMotion.standard(), label = "segment")
            Box(Modifier.matchParentSize()) {
                Box(
                    Modifier.offset(x = offset).width(segmentWidth).fillMaxHeight()
                        .then(if (themeColors.isDark) Modifier else Modifier.shadow(1.dp, segmentShape))
                        .background(themeColors.segmentedThumb, segmentShape),
                )
            }
        }
        Row {
            options.forEachIndexed { index, option ->
                val selected = selectedIndex == index
                Box(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(segmentShape)
                        .selectable(selected, role = Role.RadioButton, onClick = { onSelect(index) })
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        option,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}
