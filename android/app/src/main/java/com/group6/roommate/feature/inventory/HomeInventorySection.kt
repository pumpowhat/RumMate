package com.group6.roommate.feature.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.components.resolveAvatarUrl
import com.group6.roommate.ui.theme.RoomMateTheme

private const val HomeConsumablesPreviewLimit = 4
private const val HomeAssetsPreviewLimit = 3

internal fun LazyListScope.homeInventoryContent(
    state: HomeInventoryState,
    onSelectSegment: (Int) -> Unit,
    onRetry: () -> Unit,
    onOpenInventory: (initialTab: Int) -> Unit,
) {
    item(key = "home-inventory-header") {
        Text(
            text = stringResource(R.string.inventory_section_title),
            modifier = Modifier.padding(start = 4.dp, top = 8.dp),
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }

    item(key = "home-inventory-segmented") {
        RmSegmented(
            options = listOf(
                stringResource(R.string.inventory_tab_consumables),
                stringResource(R.string.inventory_tab_assets),
            ),
            selectedIndex = state.selectedSegment,
            onSelect = onSelectSegment,
        )
    }

    item(key = "home-inventory-preview") {
        if (state.selectedSegment == 0) {
            HomeConsumablesPreview(
                items = state.consumables.take(HomeConsumablesPreviewLimit),
                loading = state.loading && state.consumables.isEmpty(),
                failed = state.consumablesFailed && state.consumables.isEmpty(),
                onRetry = onRetry,
                onOpen = { onOpenInventory(0) },
            )
        } else {
            HomeAssetsPreview(
                items = state.assets.take(HomeAssetsPreviewLimit),
                myMemberId = state.myMemberId,
                loading = state.loading && state.assets.isEmpty(),
                failed = state.assetsFailed && state.assets.isEmpty(),
                onRetry = onRetry,
                onOpen = { onOpenInventory(1) },
            )
        }
    }

    item(key = "home-inventory-entry") {
        HomeInventoryEntryRow(
            summary = state.loanSummary,
            onClick = { onOpenInventory(1) },
        )
    }
}

@Composable
private fun HomeConsumablesPreview(
    items: List<InventoryItem>,
    loading: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
) {
    when {
        loading -> PreviewLoading()
        failed -> PreviewError(onRetry = onRetry)
        items.isEmpty() -> PreviewEmpty()
        else -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        pair.forEach { item ->
                            HomeConsumableCard(
                                item = item,
                                onClick = onOpen,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeConsumableCard(
    item: InventoryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val fill = consumableFillFraction(item)
    val barColor = if (item.isLowStock) scheme.error else scheme.primary
    val labelColor = if (item.isLowStock) scheme.error else colors.textSecondary

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = scheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(colors.controlFill),
            ) {
                if (fill > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fill)
                            .clip(RoundedCornerShape(3.dp))
                            .background(barColor),
                    )
                }
            }

            Text(
                text = consumablePreviewLabel(item),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun consumablePreviewLabel(item: InventoryItem): String {
    val qty = formatQuantity(item.quantity)
    val isPercent = item.unit.trim() == "%" && item.capacity == 100.0
    return when {
        isPercent && item.isLowStock -> stringResource(R.string.inventory_low_stock_percent, qty)
        isPercent -> stringResource(R.string.inventory_stock_percent, qty)
        item.capacity != null && item.isLowStock -> stringResource(
            R.string.inventory_low_stock_with_capacity,
            qty,
            formatQuantity(item.capacity),
            item.unit,
        )
        item.capacity != null -> stringResource(
            R.string.inventory_stock_short_capacity,
            qty,
            formatQuantity(item.capacity),
            item.unit,
        )
        item.isLowStock -> stringResource(R.string.inventory_low_stock_no_capacity, qty, item.unit)
        else -> stringResource(R.string.inventory_stock_remaining, qty, item.unit)
    }
}

@Composable
private fun HomeAssetsPreview(
    items: List<AssetItem>,
    myMemberId: String,
    loading: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
) {
    when {
        loading -> PreviewLoading()
        failed -> PreviewError(onRetry = onRetry)
        items.isEmpty() -> PreviewEmpty()
        else -> {
            RmListGroup {
                items.forEachIndexed { index, asset ->
                    RmListRow(
                        title = asset.name,
                        subtitle = assetPreviewSubtitle(asset, myMemberId),
                        leading = { AssetPreviewThumb(asset) },
                        trailing = { AssetConditionChip(asset.condition) },
                        onClick = onOpen,
                        showDivider = index < items.lastIndex,
                    )
                }
            }
        }
    }
}

@Composable
private fun AssetPreviewThumb(asset: AssetItem) {
    val context = LocalContext.current
    val colors = RoomMateTheme.colors
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier = Modifier.size(38.dp).clip(shape).background(colors.controlFill),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_box),
            contentDescription = null,
            modifier = Modifier.size(19.dp),
            tint = colors.textSecondary,
        )
        val url = resolveAvatarUrl(asset.photoUrl)
        if (url != null) {
            val fileId = asset.photoFileId
            AsyncImage(
                model = remember(url, fileId) {
                    ImageRequest.Builder(context)
                        .data(url)
                        .apply {
                            if (fileId != null) {
                                memoryCacheKey(fileId)
                                diskCacheKey(fileId)
                            }
                        }
                        .build()
                },
                contentDescription = asset.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun AssetConditionChip(condition: AssetCondition) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f
    val (labelRes, fg) = when (condition) {
        AssetCondition.GOOD -> R.string.asset_condition_good to colors.success
        AssetCondition.WORN -> R.string.asset_condition_worn to colors.textSecondary
        AssetCondition.NEEDS_REPAIR -> R.string.asset_condition_needs_repair to colors.warning
        AssetCondition.BROKEN -> R.string.asset_condition_broken to scheme.error
    }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(fg.copy(alpha = softAlpha))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun assetPreviewSubtitle(asset: AssetItem, myMemberId: String): String {
    val owner = when {
        asset.owner == null -> stringResource(R.string.asset_owner_shared)
        myMemberId.isNotEmpty() && asset.owner.id == myMemberId -> stringResource(R.string.asset_owner_you)
        else -> stringResource(R.string.asset_owner_member, asset.owner.name)
    }
    val location = asset.location?.trim().orEmpty()
    return if (location.isNotEmpty()) "$owner · $location" else owner
}

@Composable
private fun HomeInventoryEntryRow(
    summary: List<LoanSummaryPart>,
    onClick: () -> Unit,
) {
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.20f else 0.12f
    val subtitle = formatLoanSummary(summary)
    RmListGroup {
        RmListRow(
            title = stringResource(R.string.nav_asset_loans),
            subtitle = subtitle,
            leading = {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .background(colors.accent.copy(alpha = softAlpha), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_box),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = colors.accent,
                    )
                }
            },
            trailing = {
                Icon(
                    painterResource(R.drawable.ic_room_chevron),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.textSecondary,
                )
            },
            onClick = onClick,
        )
    }
}

@Composable
private fun formatLoanSummary(parts: List<LoanSummaryPart>): String {
    if (parts.isEmpty()) return stringResource(R.string.inventory_home_entry_subtitle)
    val labels = ArrayList<String>(parts.size)
    for (part in parts) {
        labels += when (part) {
            is LoanSummaryPart.PendingApprovalSingle ->
                stringResource(R.string.inventory_home_pending_single, part.borrowerName, part.assetName)
            is LoanSummaryPart.PendingApprovalCount ->
                stringResource(R.string.inventory_home_pending_count, part.count)
            is LoanSummaryPart.ReturnConfirmSingle ->
                stringResource(R.string.inventory_home_return_confirm_single, part.borrowerName, part.assetName)
            is LoanSummaryPart.ReturnConfirmCount ->
                stringResource(R.string.inventory_home_return_confirm_count, part.count)
            is LoanSummaryPart.BorrowingSingle ->
                stringResource(R.string.inventory_home_borrowing_single, part.assetName)
            is LoanSummaryPart.BorrowingCount ->
                stringResource(R.string.inventory_home_borrowing_count, part.count)
            is LoanSummaryPart.MyReturnPendingSingle ->
                stringResource(R.string.inventory_home_my_return_pending_single, part.assetName)
            is LoanSummaryPart.MyReturnPendingCount ->
                stringResource(R.string.inventory_home_my_return_pending_count, part.count)
            is LoanSummaryPart.MyPendingSingle ->
                stringResource(R.string.inventory_home_my_pending_single, part.assetName)
            is LoanSummaryPart.MyPendingCount ->
                stringResource(R.string.inventory_home_my_pending_count, part.count)
        }
    }
    return labels.joinToString(separator = " · ")
}

@Composable
private fun PreviewLoading() {
    Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun PreviewEmpty() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.inventory_empty),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun PreviewError(onRetry: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.inventory_load_failed),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.inventory_retry))
            }
        }
    }
}
