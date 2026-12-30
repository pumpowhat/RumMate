package com.group6.roommate.feature.shopping

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.inventory.formatQuantity
import com.group6.roommate.ui.theme.RoomMateTheme

internal fun LazyListScope.shoppingContent(
    state: ShoppingState,
    onRetry: () -> Unit,
    onFilter: (ShoppingStatus?) -> Unit,
    onAdd: () -> Unit,
    onClaim: (ShoppingItem) -> Unit,
    onUnclaim: (ShoppingItem) -> Unit,
    onMarkBought: (ShoppingItem) -> Unit,
    onDelete: (ShoppingItem) -> Unit,
    onCreateExpense: (ShoppingItem) -> Unit,
    onOpenExpense: (String) -> Unit,
    onLoadMore: () -> Unit,
) {
    item(key = "shopping-header") {
        ShoppingHeader(
            unboughtCount = state.unboughtCount,
            onAdd = onAdd,
        )
    }

    item(key = "shopping-filters") {
        ShoppingFilterRow(
            selected = state.statusFilter,
            onSelect = onFilter,
        )
    }

    when {
        state.loading && state.items.isEmpty() -> {
            item(key = "shopping-loading") {
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }
            }
        }
        state.loadFailed && state.items.isEmpty() -> {
            item(key = "shopping-error") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            stringResource(R.string.shopping_load_failed),
                            color = RoomMateTheme.colors.textSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = onRetry) {
                            Text(stringResource(R.string.room_retry))
                        }
                    }
                }
            }
        }
        state.items.isEmpty() -> {
            item(key = "shopping-empty") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Box(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(R.string.shopping_empty),
                            color = RoomMateTheme.colors.textSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        else -> {
            item(key = "shopping-card") {
                val colors = RoomMateTheme.colors
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        state.items.forEachIndexed { index, item ->
                            ShoppingItemRow(
                                item = item,
                                myMemberId = state.myMemberId,
                                isOwner = state.isOwner,
                                busy = state.busy && state.busyItemId == item.id,
                                anyBusy = state.busy,
                                onClaim = { onClaim(item) },
                                onUnclaim = { onUnclaim(item) },
                                onMarkBought = { onMarkBought(item) },
                                onDelete = { onDelete(item) },
                                onCreateExpense = { onCreateExpense(item) },
                                onOpenExpense = onOpenExpense,
                            )
                            if (index < state.items.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 50.dp),
                                    color = colors.separator,
                                    thickness = 0.5.dp,
                                )
                            }
                        }
                    }
                }
            }
            if (state.nextCursor != null) {
                item(key = "shopping-more") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = onLoadMore, enabled = !state.loadingMore) {
                            Text(
                                stringResource(
                                    if (state.loadingMore) R.string.chore_loading_more else R.string.chore_more,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShoppingHeader(
    unboughtCount: Int,
    onAdd: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f
    val addLabel = stringResource(R.string.shopping_add_title)

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.shopping_section_title),
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp,
            ),
            color = scheme.onSurface,
        )
        Text(
            text = stringResource(R.string.shopping_unbought_count, unboughtCount),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Surface(
            onClick = onAdd,
            shape = CircleShape,
            color = scheme.primary.copy(alpha = softAlpha),
            modifier = Modifier.size(36.dp).semantics { contentDescription = addLabel },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    "+",
                    color = scheme.primary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 22.sp,
                )
            }
        }
    }
}

@Composable
private fun ShoppingFilterRow(
    selected: ShoppingStatus?,
    onSelect: (ShoppingStatus?) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(R.string.shopping_filter_all)) },
        )
        FilterChip(
            selected = selected == ShoppingStatus.NEEDED,
            onClick = { onSelect(ShoppingStatus.NEEDED) },
            label = { Text(stringResource(R.string.shopping_filter_needed)) },
        )
        FilterChip(
            selected = selected == ShoppingStatus.CLAIMED,
            onClick = { onSelect(ShoppingStatus.CLAIMED) },
            label = { Text(stringResource(R.string.shopping_filter_claimed)) },
        )
        FilterChip(
            selected = selected == ShoppingStatus.BOUGHT,
            onClick = { onSelect(ShoppingStatus.BOUGHT) },
            label = { Text(stringResource(R.string.shopping_filter_bought)) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShoppingItemRow(
    item: ShoppingItem,
    myMemberId: String,
    isOwner: Boolean,
    busy: Boolean,
    anyBusy: Boolean,
    onClaim: () -> Unit,
    onUnclaim: () -> Unit,
    onMarkBought: () -> Unit,
    onDelete: () -> Unit,
    onCreateExpense: () -> Unit,
    onOpenExpense: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f
    val bought = item.status == ShoppingStatus.BOUGHT
    val claimedByMe = item.status == ShoppingStatus.CLAIMED && item.claimedBy?.id == myMemberId
    val claimedByOther = item.status == ShoppingStatus.CLAIMED && !claimedByMe
    val canMarkBought = item.status == ShoppingStatus.NEEDED || claimedByMe
    val canUnclaim = claimedByMe || (item.status == ShoppingStatus.CLAIMED && isOwner)

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ShoppingCheckCircle(
            bought = bought,
            enabled = canMarkBought && !anyBusy,
            muted = claimedByOther,
            onClick = onMarkBought,
            modifier = Modifier.padding(top = 1.dp),
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = item.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        textDecoration = if (bought) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = if (bought) colors.textSecondary else scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else if (item.canDelete) {
                    val deleteDesc = stringResource(R.string.shopping_delete)
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !anyBusy, onClick = onDelete)
                            .semantics {
                                role = Role.Button
                                contentDescription = deleteDesc
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_trash),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = colors.textSecondary,
                        )
                    }
                }
            }

            Text(
                text = shoppingSubtitle(item),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            FlowRow(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (item.status) {
                    ShoppingStatus.NEEDED -> {
                        ActionPill(
                            text = stringResource(R.string.shopping_claim),
                            bg = scheme.primary.copy(alpha = softAlpha),
                            fg = scheme.primary,
                            enabled = !anyBusy,
                            onClick = onClaim,
                        )
                    }
                    ShoppingStatus.CLAIMED -> {
                        if (canUnclaim) {
                            ActionPill(
                                text = stringResource(R.string.shopping_unclaim),
                                bg = colors.controlFill,
                                fg = colors.textSecondary,
                                enabled = !anyBusy,
                                onClick = onUnclaim,
                            )
                        }
                    }
                    ShoppingStatus.BOUGHT -> {
                        if (item.expenseId != null) {
                            ActionPill(
                                text = stringResource(R.string.shopping_view_expense),
                                bg = colors.success.copy(alpha = softAlpha),
                                fg = colors.success,
                                enabled = true,
                                trailingChevron = true,
                                onClick = { onOpenExpense(item.expenseId) },
                            )
                        } else if (item.canCreateExpense && (item.price ?: 0L) > 0L) {
                            ActionPill(
                                text = stringResource(R.string.shopping_create_expense),
                                bg = scheme.primary.copy(alpha = softAlpha),
                                fg = scheme.primary,
                                enabled = !anyBusy,
                                onClick = onCreateExpense,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShoppingCheckCircle(
    bought: Boolean,
    enabled: Boolean,
    muted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RoomMateTheme.colors
    val markLabel = stringResource(R.string.shopping_mark_bought_desc)
    val baseModifier = modifier
        .size(24.dp)
        .clip(CircleShape)
        .then(
            if (bought) {
                Modifier.background(colors.success)
            } else {
                Modifier.border(
                    BorderStroke(
                        1.5.dp,
                        if (muted) colors.separator.copy(alpha = 0.55f) else colors.textSecondary,
                    ),
                    CircleShape,
                )
            },
        )
        .then(
            if (enabled && !bought) {
                Modifier
                    .clickable(onClick = onClick)
                    .semantics {
                        role = Role.Checkbox
                        contentDescription = markLabel
                    }
            } else {
                Modifier
            },
        )

    Box(modifier = baseModifier, contentAlignment = Alignment.Center) {
        if (bought) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = Color.White,
            )
        }
    }
}

@Composable
private fun ActionPill(
    text: String,
    bg: Color,
    fg: Color,
    enabled: Boolean,
    trailingChevron: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = bg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = text,
                color = fg,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
            if (trailingChevron) {
                Icon(
                    painterResource(R.drawable.ic_room_chevron),
                    contentDescription = null,
                    modifier = Modifier.size(11.dp),
                    tint = fg,
                )
            }
        }
    }
}

@Composable
private fun shoppingSubtitle(item: ShoppingItem): String {
    val origin = if (item.origin == ShoppingOrigin.LOW_STOCK) {
        val inv = item.inventory?.takeIf { !it.archived }
        when {
            inv == null -> stringResource(R.string.shopping_auto_added)
            inv.capacity != null -> stringResource(
                R.string.shopping_low_stock_with_capacity,
                formatQuantity(inv.quantity),
                formatQuantity(inv.capacity),
                inv.unit,
            )
            else -> stringResource(
                R.string.shopping_low_stock_no_capacity,
                formatQuantity(inv.quantity),
                inv.unit,
            )
        }
    } else {
        stringResource(R.string.shopping_added_by, item.addedBy?.name.orEmpty())
    }
    return when (item.status) {
        ShoppingStatus.NEEDED -> origin
        ShoppingStatus.CLAIMED -> {
            val claimer = item.claimedBy?.name.orEmpty()
            "$origin · ${stringResource(R.string.shopping_claimed_by, claimer)}"
        }
        ShoppingStatus.BOUGHT -> {
            val buyer = item.boughtBy?.name.orEmpty()
            val price = formatVnd(item.price ?: 0L)
            "${stringResource(R.string.shopping_bought_by, buyer)} · $price"
        }
    }
}
