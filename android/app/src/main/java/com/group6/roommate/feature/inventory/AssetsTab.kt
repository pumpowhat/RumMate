package com.group6.roommate.feature.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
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
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.resolveAvatarUrl
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

private val DueDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

internal fun formatDueDate(dueOn: String): String = try {
    LocalDate.parse(dueOn).format(DueDateFormatter)
} catch (_: DateTimeParseException) {
    dueOn
}

@Composable
internal fun assetConditionLabelRes(condition: AssetCondition): Int = when (condition) {
    AssetCondition.GOOD -> R.string.asset_condition_good
    AssetCondition.WORN -> R.string.asset_condition_worn
    AssetCondition.NEEDS_REPAIR -> R.string.asset_condition_needs_repair
    AssetCondition.BROKEN -> R.string.asset_condition_broken
}

@Composable
internal fun assetOwnerLabel(owner: AssetMember?, myMemberId: String): String = when {
    owner == null -> stringResource(R.string.asset_owner_shared)
    myMemberId.isNotEmpty() && owner.id == myMemberId -> stringResource(R.string.asset_owner_you)
    else -> stringResource(R.string.asset_owner_member, owner.name)
}

@Composable
internal fun AssetsTab(
    state: InventoryState,
    onRetry: () -> Unit,
    onFilter: (AssetFilter) -> Unit,
    onBorrow: (AssetItem) -> Unit,
    onChangeCondition: (AssetItem) -> Unit,
    onEdit: (AssetItem) -> Unit,
    onDelete: (AssetItem) -> Unit,
    onApproveLoan: (String) -> Unit,
    onDeclineLoan: (String) -> Unit,
    onReturnLoan: (String) -> Unit,
    onConfirmReturnLoan: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 14.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.loans.pendingApproval.isNotEmpty()) {
            items(state.loans.pendingApproval, key = { "pending-${it.id}" }) { loan ->
                PendingApprovalCard(
                    loan = loan,
                    busy = state.busy,
                    onApprove = { onApproveLoan(loan.id) },
                    onDecline = { onDeclineLoan(loan.id) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        if (state.loans.returnConfirmation.isNotEmpty()) {
            items(state.loans.returnConfirmation, key = { "return-${it.id}" }) { loan ->
                ReturnConfirmationCard(
                    loan = loan,
                    busy = state.busy,
                    onConfirmReturn = { onConfirmReturnLoan(loan.id) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        if (state.loans.myLoans.isNotEmpty()) {
            items(state.loans.myLoans, key = { "mine-${it.id}" }) { loan ->
                MyLoanBanner(
                    loan = loan,
                    busy = state.busy,
                    onReturn = { onReturnLoan(loan.id) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        item(key = "asset-filters") {
            AssetFilterRow(
                selected = state.assetFilter,
                onSelect = onFilter,
            )
        }

        when {
            state.assetsLoading || (state.loading && state.assets.isEmpty()) -> item(key = "assets-loading") {
                InventoryCenteredLoading()
            }
            state.assetsFailed && state.assets.isEmpty() -> item(key = "assets-error") {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    InventoryErrorCard(
                        message = stringResource(R.string.inventory_load_failed),
                        onRetry = onRetry,
                    )
                }
            }
            state.assets.isEmpty() -> item(key = "assets-empty") {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    InventoryEmptyCard()
                }
            }
            else -> items(state.assets, key = AssetItem::id) { asset ->
                AssetCard(
                    asset = asset,
                    myMemberId = state.myMemberId,
                    canManage = state.canManage,
                    busy = state.busy,
                    onBorrow = { onBorrow(asset) },
                    onChangeCondition = { onChangeCondition(asset) },
                    onEdit = { onEdit(asset) },
                    onDelete = { onDelete(asset) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun PendingApprovalCard(
    loan: AssetLoan,
    busy: Boolean,
    onApprove: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surface,
        shadowElevation = if (colors.isDark) 0.dp else 1.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MemberAvatar(name = loan.borrower.name, avatarUrl = loan.borrower.avatarUrl, size = 40.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.asset_loan_request_title, loan.borrower.name),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = scheme.onSurface,
                    )
                    Text(
                        text = stringResource(
                            R.string.asset_loan_request_subtitle,
                            loan.assetName,
                            formatDueDate(loan.dueOn),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RmButton(
                    text = stringResource(R.string.asset_action_decline),
                    onClick = onDecline,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Destructive,
                    enabled = !busy,
                )
                RmButton(
                    text = stringResource(R.string.asset_action_approve),
                    onClick = onApprove,
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                )
            }
        }
    }
}

@Composable
private fun ReturnConfirmationCard(
    loan: AssetLoan,
    busy: Boolean,
    onConfirmReturn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surface,
        shadowElevation = if (colors.isDark) 0.dp else 1.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MemberAvatar(name = loan.borrower.name, avatarUrl = loan.borrower.avatarUrl, size = 40.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(
                            R.string.asset_loan_return_confirm_title,
                            loan.borrower.name,
                            loan.assetName,
                        ),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = scheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.asset_loan_due_on, formatDueDate(loan.dueOn)),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }
            RmButton(
                text = stringResource(R.string.asset_action_confirm_return),
                onClick = onConfirmReturn,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
            )
        }
    }
}

@Composable
private fun MyLoanBanner(
    loan: AssetLoan,
    busy: Boolean,
    onReturn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val dueFormatted = formatDueDate(loan.dueOn)

    when (loan.status) {
        AssetLoanStatus.BORROWED -> {
            val bg = colors.warning.copy(alpha = if (colors.isDark) 0.18f else 0.10f)
            val border = BorderStroke(1.dp, colors.warning.copy(alpha = if (colors.isDark) 0.35f else 0.24f))
            val title = loan.assetOwner?.let { owner ->
                stringResource(R.string.asset_loan_borrowing_title, loan.assetName, owner.name)
            } ?: stringResource(R.string.asset_loan_borrowing_shared_title, loan.assetName)
            val subtitle = if (loan.isOverdue) {
                stringResource(R.string.asset_loan_overdue, dueFormatted)
            } else {
                stringResource(R.string.asset_loan_due_on, dueFormatted)
            }

            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = bg,
                border = border,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = scheme.onSurface,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (loan.isOverdue) scheme.error else colors.warning,
                            fontWeight = if (loan.isOverdue) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                    InventoryPillButton(
                        text = stringResource(R.string.asset_action_return),
                        background = colors.warning,
                        foreground = if (colors.isDark) scheme.background else scheme.surface,
                        enabled = !busy,
                        onClick = onReturn,
                    )
                }
            }
        }
        AssetLoanStatus.RETURN_PENDING -> {
            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = scheme.surfaceVariant,
            ) {
                Text(
                    text = stringResource(R.string.asset_loan_return_pending, loan.assetName),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.textSecondary,
                )
            }
        }
        AssetLoanStatus.PENDING -> {
            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = scheme.surfaceVariant,
            ) {
                Text(
                    text = stringResource(R.string.asset_loan_pending, loan.assetName, dueFormatted),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.textSecondary,
                )
            }
        }
        else -> Unit
    }
}

@Composable
private fun AssetFilterRow(
    selected: AssetFilter,
    onSelect: (AssetFilter) -> Unit,
) {
    val filters = listOf(
        AssetFilter.ALL to R.string.asset_filter_all,
        AssetFilter.SHARED to R.string.asset_filter_shared,
        AssetFilter.MINE to R.string.asset_filter_mine,
        AssetFilter.REPAIR to R.string.asset_filter_repair,
    )
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(filters, key = { (filter, _) -> filter.name }) { (filter, labelRes) ->
            FilterChip(
                selected = selected == filter,
                onClick = { onSelect(filter) },
                label = { Text(stringResource(labelRes), maxLines = 1) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssetCard(
    asset: AssetItem,
    myMemberId: String,
    canManage: Boolean,
    busy: Boolean,
    onBorrow: () -> Unit,
    onChangeCondition: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f
    val owner = assetOwnerLabel(asset.owner, myMemberId)
    val location = asset.location?.trim().orEmpty()
    val subtitle = if (location.isNotEmpty()) "$owner · $location" else owner

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surface,
        shadowElevation = if (colors.isDark) 0.dp else 1.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AssetThumb(asset = asset)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = asset.name,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = scheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AssetConditionChip(asset.condition)
            }

            asset.activeLoan?.let { active ->
                val lineColor = when {
                    active.isOverdue -> scheme.error
                    active.status == AssetLoanStatus.RETURN_PENDING -> colors.warning
                    else -> colors.textSecondary
                }
                val lineText = if (active.status == AssetLoanStatus.RETURN_PENDING) {
                    stringResource(R.string.asset_loan_active_return_pending, active.borrower.name)
                } else {
                    stringResource(
                        R.string.asset_loan_active_borrowed,
                        active.borrower.name,
                        formatDueDate(active.dueOn),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(lineColor.copy(alpha = if (colors.isDark) 0.16f else 0.08f))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MemberAvatar(name = active.borrower.name, avatarUrl = active.borrower.avatarUrl, size = 22.dp)
                    Text(
                        text = lineText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = lineColor,
                    )
                }
            } ?: if (asset.myPendingLoanId != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(scheme.surfaceVariant)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = stringResource(R.string.asset_loan_pending_short),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Unit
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
                    // Never show "Mượn" when an active loan exists on the asset.
                    if (asset.activeLoan == null && asset.canBorrow) {
                        InventoryPillButton(
                            text = stringResource(R.string.asset_action_borrow),
                            background = scheme.primary.copy(alpha = softAlpha),
                            foreground = scheme.primary,
                            enabled = !busy,
                            onClick = onBorrow,
                        )
                    }
                    InventoryPillButton(
                        text = stringResource(R.string.asset_condition_action),
                        background = colors.controlFill,
                        foreground = scheme.onSurface,
                        enabled = !busy,
                        onClick = onChangeCondition,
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
private fun AssetThumb(asset: AssetItem) {
    val context = LocalContext.current
    val colors = RoomMateTheme.colors
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(shape)
            .background(colors.controlFill),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_box),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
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
