package com.group6.roommate.feature.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.group6.roommate.R
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
internal fun ConsumablesTab(
    state: InventoryState,
    onRetry: () -> Unit,
    onUse: (InventoryItem) -> Unit,
    onRestock: (InventoryItem) -> Unit,
    onOpenHistory: (InventoryItem) -> Unit,
    onEdit: (InventoryItem) -> Unit,
    onDelete: (InventoryItem) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            state.loading && state.consumables.isEmpty() -> item(key = "consumables-loading") {
                InventoryCenteredLoading()
            }
            state.consumablesFailed && state.consumables.isEmpty() -> item(key = "consumables-error") {
                InventoryErrorCard(
                    message = stringResource(R.string.inventory_load_failed),
                    onRetry = onRetry,
                )
            }
            state.consumables.isEmpty() -> item(key = "consumables-empty") {
                InventoryEmptyCard()
            }
            else -> items(state.consumables, key = InventoryItem::id) { item ->
                ConsumableCard(
                    item = item,
                    canManage = state.canManage,
                    busy = state.busy,
                    onClick = { onOpenHistory(item) },
                    onUse = { onUse(item) },
                    onRestock = { onRestock(item) },
                    onEdit = { onEdit(item) },
                    onDelete = { onDelete(item) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConsumableCard(
    item: InventoryItem,
    canManage: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onUse: () -> Unit,
    onRestock: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f
    val fill = consumableFillFraction(item)
    val barColor = if (item.isLowStock) scheme.error else scheme.primary
    val stockText = if (item.capacity != null) {
        stringResource(
            R.string.inventory_stock_with_capacity,
            formatQuantity(item.quantity),
            formatQuantity(item.capacity),
            item.unit,
            formatQuantity(item.minQuantity),
        )
    } else {
        stringResource(
            R.string.inventory_stock_no_capacity,
            formatQuantity(item.quantity),
            item.unit,
            formatQuantity(item.minQuantity),
        )
    }

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surface,
        shadowElevation = if (colors.isDark) 0.dp else 1.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = item.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.isLowStock) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(scheme.error.copy(alpha = softAlpha))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.inventory_low_stock),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = scheme.error,
                            maxLines = 1,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.controlFill),
            ) {
                if (fill > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fill)
                            .clip(RoundedCornerShape(4.dp))
                            .background(barColor),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stockText,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                    color = if (item.isLowStock) scheme.error else colors.textSecondary,
                )
                Icon(
                    painter = painterResource(R.drawable.ic_room_chevron),
                    contentDescription = stringResource(R.string.inventory_movement_history_title),
                    modifier = Modifier.size(14.dp),
                    tint = colors.textSecondary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    InventoryPillButton(
                        text = stringResource(R.string.inventory_action_use),
                        background = colors.controlFill,
                        foreground = scheme.onSurface,
                        enabled = !busy,
                        onClick = onUse,
                    )
                    InventoryPillButton(
                        text = stringResource(R.string.inventory_action_restock),
                        background = scheme.primary.copy(alpha = softAlpha),
                        foreground = scheme.primary,
                        enabled = !busy,
                        onClick = onRestock,
                    )
                }
                if (canManage) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = onEdit,
                            enabled = !busy,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.inventory_edit),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        TextButton(
                            onClick = onDelete,
                            enabled = !busy,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.inventory_delete),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun InventoryPillButton(
    text: String,
    background: Color,
    foreground: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 38.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (enabled) background else background.copy(alpha = 0.45f),
        contentColor = if (enabled) foreground else foreground.copy(alpha = 0.45f),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun InventoryCenteredLoading() {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
    }
}

@Composable
internal fun InventoryEmptyCard() {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.controlFill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_box),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = colors.textSecondary,
                )
            }
            Text(
                text = stringResource(R.string.inventory_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
internal fun InventoryErrorCard(
    message: String,
    onRetry: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(2.dp))
            TextButton(onClick = onRetry) {
                Text(
                    text = stringResource(R.string.inventory_retry),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
