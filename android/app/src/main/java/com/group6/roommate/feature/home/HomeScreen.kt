package com.group6.roommate.feature.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.group6.roommate.R
import com.group6.roommate.feature.inventory.HomeInventoryViewModel
import com.group6.roommate.feature.inventory.homeInventoryContent
import com.group6.roommate.feature.shopping.AddShoppingItemSheet
import com.group6.roommate.feature.shopping.DeleteShoppingItemDialog
import com.group6.roommate.feature.shopping.MarkBoughtSheet
import com.group6.roommate.feature.shopping.ShoppingItem
import com.group6.roommate.feature.shopping.ShoppingViewModel
import com.group6.roommate.feature.shopping.shoppingContent
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.theme.RoomMateTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    roomId: String?,
    open: (RmRoutes.Feature) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.20f else 0.12f
    val demoItems = listOf(
        Triple(R.string.nav_board_and_polls, RmRoutes.BoardAndPolls(), Triple(R.drawable.ic_megaphone, scheme.primary.copy(alpha = softAlpha), scheme.primary)),
        Triple(R.string.nav_asset_loans, RmRoutes.AssetLoans(), Triple(R.drawable.ic_box, colors.accent.copy(alpha = softAlpha), colors.accent)),
        Triple(R.string.nav_issues, RmRoutes.Issues, Triple(R.drawable.ic_wrench, colors.warning.copy(alpha = softAlpha), colors.warning)),
    )

    if (roomId == null) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "home-links") {
                HomeLinksGroup(demoItems, open)
            }
        }
        return
    }

    val utilityItems = listOf(
        Triple(R.string.nav_board_and_polls, RmRoutes.BoardAndPolls(), Triple(R.drawable.ic_megaphone, scheme.primary.copy(alpha = softAlpha), scheme.primary)),
        Triple(R.string.nav_issues, RmRoutes.Issues, Triple(R.drawable.ic_wrench, colors.warning.copy(alpha = softAlpha), colors.warning)),
    )

    val model: ShoppingViewModel = hiltViewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val inventoryModel: HomeInventoryViewModel = hiltViewModel()
    val inventoryState by inventoryModel.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    var showAddSheet by rememberSaveable(roomId) { mutableStateOf(false) }
    var buyingItem by remember { mutableStateOf<ShoppingItem?>(null) }
    var deletingItem by remember { mutableStateOf<ShoppingItem?>(null) }

    LaunchedEffect(roomId, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.open(roomId)
            inventoryModel.open(roomId)
            launch { model.listen(roomId) }
            launch { inventoryModel.listen(roomId) }
        }
    }
    LaunchedEffect(model) {
        model.notices.collect { notice ->
            snackbar.showSnackbar(context.getString(notice.message))
        }
    }
    LaunchedEffect(inventoryModel) {
        inventoryModel.notices.collect { notice ->
            snackbar.showSnackbar(context.getString(notice.message))
        }
    }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = state.refreshing || inventoryState.refreshing,
            onRefresh = {
                model.refresh()
                inventoryModel.refresh()
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                shoppingContent(
                    state = state,
                    onRetry = model::retry,
                    onFilter = model::setFilter,
                    onAdd = {
                        model.clearSheetError()
                        showAddSheet = true
                    },
                    onClaim = { model.claim(it.id) },
                    onUnclaim = { model.unclaim(it.id) },
                    onMarkBought = {
                        model.clearSheetError()
                        buyingItem = it
                    },
                    onDelete = { deletingItem = it },
                    onCreateExpense = { item ->
                        open(
                            RmRoutes.NewExpense(
                                shoppingItemId = item.id,
                                prefillTitle = item.name,
                                prefillAmount = item.price,
                                prefillPayerId = item.boughtBy?.id,
                            ),
                        )
                    },
                    onOpenExpense = { expenseId -> open(RmRoutes.ExpenseDetail(expenseId)) },
                    onLoadMore = model::loadMore,
                )

                homeInventoryContent(
                    state = inventoryState,
                    onSelectSegment = inventoryModel::selectSegment,
                    onRetry = inventoryModel::retry,
                    onOpenInventory = { initialTab -> open(RmRoutes.AssetLoans(initialTab = initialTab)) },
                )

                item(key = "home-links-header") {
                    Text(
                        text = stringResource(R.string.shopping_features_section),
                        modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.2).sp,
                        ),
                        color = scheme.onSurface,
                    )
                }

                item(key = "home-links") {
                    HomeLinksGroup(utilityItems, open)
                }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
        )
    }

    if (showAddSheet) {
        AddShoppingItemSheet(
            busy = state.busy,
            error = state.sheetError,
            onDismiss = { showAddSheet = false },
            onAdd = { name -> model.addItem(name) { showAddSheet = false } },
        )
    }

    buyingItem?.let { item ->
        MarkBoughtSheet(
            item = item,
            busy = state.busy,
            error = state.sheetError,
            onDismiss = { buyingItem = null },
            onConfirm = { price, quantity -> model.markBought(item.id, price, quantity) { buyingItem = null } },
        )
    }

    deletingItem?.let { item ->
        DeleteShoppingItemDialog(
            item = item,
            busy = state.busy,
            onDismiss = { deletingItem = null },
            onConfirm = { model.deleteItem(item.id) { deletingItem = null } },
        )
    }
}

@Composable
private fun HomeLinksGroup(
    items: List<Triple<Int, RmRoutes.Feature, Triple<Int, Color, Color>>>,
    open: (RmRoutes.Feature) -> Unit,
) {
    val colors = RoomMateTheme.colors
    RmListGroup {
        items.forEachIndexed { index, (label, route, visual) ->
            val (icon, bg, fg) = visual
            RmListRow(
                title = stringResource(label),
                leading = { HomeFeatureIcon(icon, bg, fg) },
                trailing = {
                    Icon(
                        painterResource(R.drawable.ic_room_chevron),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = colors.textSecondary,
                    )
                },
                onClick = { open(route) },
                showDivider = index < items.lastIndex,
            )
        }
    }
}

@Composable
private fun HomeFeatureIcon(@DrawableRes icon: Int, background: Color, foreground: Color) {
    Box(
        Modifier.size(38.dp).background(background, RoundedCornerShape(11.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp), tint = foreground)
    }
}
