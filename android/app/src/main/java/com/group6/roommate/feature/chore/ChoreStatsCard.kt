package com.group6.roommate.feature.chore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.theme.RoomMateTheme
import kotlin.math.roundToInt

@Composable
internal fun ChoreStatsCard(stats: ChoreStats) {
    if (stats.items.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = scheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.chore_stats_title, stats.windowDays),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = scheme.onSurface,
            )
            stats.items.forEach { stat ->
                val rate = stat.rate
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MemberAvatar(
                            name = stat.member.name,
                            avatarUrl = stat.member.avatarUrl,
                            size = 28.dp,
                        )
                        Text(
                            stat.member.name,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (rate != null) {
                            val pct = (rate * 100.0).roundToInt()
                            Text(
                                stringResource(R.string.chore_stats_value, stat.onTime, stat.approved, pct),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (rate >= 0.8) colors.success else colors.warning,
                            )
                        } else {
                            Text(
                                stringResource(R.string.chore_stats_empty),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    LinearProgressIndicator(
                        progress = { rate?.toFloat()?.coerceIn(0f, 1f) ?: 0f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = when {
                            rate == null -> colors.controlFill
                            rate >= 0.8 -> colors.success
                            else -> colors.warning
                        },
                        trackColor = colors.controlFill,
                    )
                }
            }
        }
    }
}
