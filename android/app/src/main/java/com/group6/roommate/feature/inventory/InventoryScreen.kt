package com.group6.roommate.feature.inventory

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.theme.RoomMateTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InventoryScreen(
    roomId: String,
    initialTab: Int = 0,
    model: InventoryViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val snackbar = remember { SnackbarHostState() }
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors

    var showConsumableForm by rememberSaveable { mutableStateOf(false) }
    var editingConsumableId by rememberSaveable { mutableStateOf<String?>(null) }
    var movementTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var movementModeName by rememberSaveable { mutableStateOf(MovementMode.USE.name) }
    var deletingConsumableId by rememberSaveable { mutableStateOf<String?>(null) }

    var showAssetForm by rememberSaveable { mutableStateOf(false) }
    var editingAssetId by rememberSaveable { mutableStateOf<String?>(null) }
    var conditionTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var borrowingAssetId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingAssetId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(roomId, initialTab) { model.open(roomId, initialTab) }
    LaunchedEffect(roomId, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.listen(roomId) }
    }
    LaunchedEffect(model) {
        model.notices.collect { notice ->
            val canRetry = notice == InventoryNotice.LoadFailed
            val result = snackbar.showSnackbar(
                message = context.getString(notice.message),
                actionLabel = if (canRetry) context.getString(R.string.inventory_retry) else null,
                duration = if (canRetry) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (canRetry && result == SnackbarResult.ActionPerformed) model.refresh()
        }
    }

    val editingConsumable = editingConsumableId?.let { id -> state.consumables.find { it.id == id } }
    val movementTarget = movementTargetId?.let { id -> state.consumables.find { it.id == id } }
    val movementMode = MovementMode.entries.find { it.name == movementModeName } ?: MovementMode.USE
    val deletingConsumable = deletingConsumableId?.let { id -> state.consumables.find { it.id == id } }

    val editingAsset = editingAssetId?.let { id -> state.assets.find { it.id == id } }
    val conditionTarget = conditionTargetId?.let { id -> state.assets.find { it.id == id } }
    val borrowingAsset = borrowingAssetId?.let { id -> state.assets.find { it.id == id } }
    val deletingAsset = deletingAssetId?.let { id -> state.assets.find { it.id == id } }

    LaunchedEffect(state.loading, editingConsumableId, editingConsumable) {
        if (!state.loading && editingConsumableId != null && editingConsumable == null) {
            model.clearSheetError()
            showConsumableForm = false
            editingConsumableId = null
        }
    }
    LaunchedEffect(state.loading, state.assetsLoading, editingAssetId, editingAsset) {
        if (!state.loading && !state.assetsLoading && editingAssetId != null && editingAsset == null) {
            model.clearSheetError()
            showAssetForm = false
            editingAssetId = null
        }
    }

    Scaffold(
        containerColor = scheme.background,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (state.canManage) {
                val addLabel = stringResource(
                    if (state.selectedTab == 0) R.string.inventory_add_consumable else R.string.asset_add_title,
                )
                FloatingActionButton(
                    onClick = {
                        model.clearSheetError()
                        if (state.selectedTab == 0) {
                            editingConsumableId = null
                            showConsumableForm = true
                        } else {
                            editingAssetId = null
                            showAssetForm = true
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    containerColor = scheme.primary,
                    contentColor = scheme.onPrimary,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_room_add),
                        contentDescription = addLabel,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            PrimaryTabRow(
                selectedTabIndex = state.selectedTab,
                containerColor = scheme.background,
                contentColor = scheme.primary,
                divider = {
                    HorizontalDivider(color = colors.separator, thickness = 0.5.dp)
                },
            ) {
                InventoryTabItem(
                    selected = state.selectedTab == 0,
                    label = stringResource(R.string.inventory_tab_consumables),
                    badgeCount = state.lowStockCount,
                    badgeDescription = if (state.lowStockCount > 0) {
                        stringResource(R.string.inventory_tab_low_stock_cd, state.lowStockCount)
                    } else {
                        null
                    },
                    errorBadge = true,
                    onClick = { model.selectTab(0) },
                )
                InventoryTabItem(
                    selected = state.selectedTab == 1,
                    label = stringResource(R.string.inventory_tab_assets),
                    badgeCount = state.pendingLoanActionsCount,
                    badgeDescription = if (state.pendingLoanActionsCount > 0) {
                        stringResource(R.string.asset_tab_pending_cd, state.pendingLoanActionsCount)
                    } else {
                        null
                    },
                    errorBadge = false,
                    onClick = { model.selectTab(1) },
                )
            }

            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = model::refresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                if (state.selectedTab == 0) {
                    ConsumablesTab(
                        state = state,
                        onRetry = model::retry,
                        onUse = { item ->
                            model.clearSheetError()
                            movementModeName = MovementMode.USE.name
                            movementTargetId = item.id
                        },
                        onRestock = { item ->
                            model.clearSheetError()
                            movementModeName = MovementMode.RESTOCK.name
                            movementTargetId = item.id
                        },
                        onOpenHistory = model::openHistory,
                        onEdit = { item ->
                            model.clearSheetError()
                            editingConsumableId = item.id
                            showConsumableForm = true
                        },
                        onDelete = { item -> deletingConsumableId = item.id },
                    )
                } else {
                    AssetsTab(
                        state = state,
                        onRetry = model::retry,
                        onFilter = model::setAssetFilter,
                        onBorrow = { asset ->
                            model.clearSheetError()
                            borrowingAssetId = asset.id
                        },
                        onChangeCondition = { asset ->
                            model.clearSheetError()
                            conditionTargetId = asset.id
                        },
                        onEdit = { asset ->
                            model.clearSheetError()
                            editingAssetId = asset.id
                            showAssetForm = true
                        },
                        onDelete = { asset -> deletingAssetId = asset.id },
                        onApproveLoan = model::approveLoan,
                        onDeclineLoan = model::declineLoan,
                        onReturnLoan = model::returnLoan,
                        onConfirmReturnLoan = model::confirmReturnLoan,
                    )
                }
            }
        }
    }

    if (showConsumableForm && (editingConsumableId == null || editingConsumable != null)) {
        ConsumableFormSheet(
            editing = editingConsumable,
            busy = state.busy,
            error = state.sheetError,
            onDismiss = {
                model.clearSheetError()
                showConsumableForm = false
                editingConsumableId = null
            },
            onCreate = { name, unit, quantity, minQuantity, capacity ->
                model.createConsumable(name, unit, quantity, minQuantity, capacity) {
                    showConsumableForm = false
                    editingConsumableId = null
                }
            },
            onUpdate = { id, name, unit, minQuantity, capacity ->
                model.updateConsumable(id, name, unit, minQuantity, capacity) {
                    showConsumableForm = false
                    editingConsumableId = null
                }
            },
        )
    }

    movementTarget?.let { item ->
        StockMovementSheet(
            item = item,
            mode = movementMode,
            busy = state.busy,
            error = state.sheetError,
            onDismiss = {
                model.clearSheetError()
                movementTargetId = null
            },
            onSubmit = { amount, note ->
                model.recordMovement(item.id, movementMode, amount, note) {
                    movementTargetId = null
                }
            },
        )
    }

    state.historyItem?.let { item ->
        MovementHistorySheet(
            item = item,
            movements = state.movements,
            hasMore = state.movementsCursor != null,
            loading = state.historyLoading,
            loadingMore = state.historyLoadingMore,
            failed = state.historyFailed,
            onRetry = model::retryHistory,
            onLoadMore = model::loadMoreHistory,
            onDismiss = model::closeHistory,
        )
    }

    deletingConsumable?.let { item ->
        DeleteConfirmDialog(
            title = stringResource(R.string.inventory_delete_consumable_title),
            message = stringResource(R.string.inventory_delete_consumable_message, item.name),
            busy = state.busy,
            onDismiss = { deletingConsumableId = null },
            onConfirm = {
                model.deleteConsumable(item.id) { deletingConsumableId = null }
            },
        )
    }

    if (showAssetForm && (editingAssetId == null || editingAsset != null)) {
        AssetFormSheet(
            editing = editingAsset,
            members = state.members,
            myMemberId = state.myMemberId,
            busy = state.busy,
            error = state.sheetError,
            onDismiss = {
                model.clearSheetError()
                showAssetForm = false
                editingAssetId = null
            },
            onCreate = { name, ownerMemberId, location, condition, photoUri ->
                model.createAsset(name, ownerMemberId, location, condition, photoUri, context.contentResolver) {
                    showAssetForm = false
                    editingAssetId = null
                }
            },
            onUpdate = { id, name, ownerMemberId, location, condition, photoUri, removePhoto ->
                model.updateAsset(
                    id = id,
                    rawName = name,
                    ownerMemberId = ownerMemberId,
                    location = location,
                    condition = condition,
                    photoUri = photoUri,
                    removePhoto = removePhoto,
                    resolver = context.contentResolver,
                ) {
                    showAssetForm = false
                    editingAssetId = null
                }
            },
        )
    }

    conditionTarget?.let { asset ->
        AssetConditionSheet(
            asset = asset,
            busy = state.busy,
            error = state.sheetError,
            onDismiss = {
                model.clearSheetError()
                conditionTargetId = null
            },
            onSave = { condition ->
                model.updateAssetCondition(asset.id, condition) {
                    conditionTargetId = null
                }
            },
        )
    }

    borrowingAsset?.let { asset ->
        BorrowAssetSheet(
            asset = asset,
            myMemberId = state.myMemberId,
            busy = state.busy,
            error = state.sheetError,
            onDismiss = {
                model.clearSheetError()
                borrowingAssetId = null
            },
            onConfirm = { dueOn ->
                model.requestLoan(asset.id, dueOn) {
                    borrowingAssetId = null
                }
            },
        )
    }

    deletingAsset?.let { asset ->
        DeleteConfirmDialog(
            title = stringResource(R.string.asset_delete_title),
            message = stringResource(R.string.asset_delete_message, asset.name),
            busy = state.busy,
            onDismiss = { deletingAssetId = null },
            onConfirm = {
                model.deleteAsset(asset.id) { deletingAssetId = null }
            },
        )
    }
}

@Composable
private fun InventoryTabItem(
    selected: Boolean,
    label: String,
    badgeCount: Int,
    badgeDescription: String?,
    errorBadge: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    Tab(
        selected = selected,
        onClick = onClick,
        selectedContentColor = scheme.primary,
        unselectedContentColor = colors.textSecondary,
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badgeCount > 0) {
                    Spacer(Modifier.width(6.dp))
                    Badge(
                        modifier = if (badgeDescription != null) {
                            Modifier.semantics { contentDescription = badgeDescription }
                        } else {
                            Modifier
                        },
                        containerColor = if (errorBadge) scheme.error else scheme.primary,
                        contentColor = if (errorBadge) scheme.onError else scheme.onPrimary,
                    ) {
                        Text(if (badgeCount > 99) "99+" else badgeCount.toString())
                    }
                }
            }
        },
    )
}
