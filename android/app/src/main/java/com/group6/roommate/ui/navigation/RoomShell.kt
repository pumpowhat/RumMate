package com.group6.roommate.ui.navigation

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.group6.roommate.R
import com.group6.roommate.feature.announcement.BoardAndPollsScreen
import com.group6.roommate.feature.balance.BalanceDetailsScreen
import com.group6.roommate.feature.balance.SettleUpScreen
import com.group6.roommate.feature.charge.ChargeFormScreen
import com.group6.roommate.feature.chat.ChatScreen
import com.group6.roommate.feature.chore.ChoreDetailScreen
import com.group6.roommate.feature.chore.ChoreSwapScreen
import com.group6.roommate.feature.chore.ChoresDemo
import com.group6.roommate.feature.chore.ChoresScreen
import com.group6.roommate.feature.event.EventDetailScreen
import com.group6.roommate.feature.event.EventFormScreen
import com.group6.roommate.feature.event.EventsTab
import com.group6.roommate.feature.expense.ExpenseDetailScreen
import com.group6.roommate.feature.expense.ExpenseFormScreen
import com.group6.roommate.feature.expense.ExpensesScreen
import com.group6.roommate.feature.deposit.DepositScreen
import com.group6.roommate.feature.fund.RecurringAndFundScreen
import com.group6.roommate.feature.home.HomeScreen
import com.group6.roommate.feature.inventory.InventoryScreen
import com.group6.roommate.feature.invite.InviteScreen
import com.group6.roommate.feature.issue.IssueDetailScreen
import com.group6.roommate.feature.issue.IssuesScreen
import com.group6.roommate.feature.issue.NewIssueScreen
import com.group6.roommate.feature.leave.LeaveReviewsScreen
import com.group6.roommate.feature.leave.LeaveRoomScreen
import com.group6.roommate.feature.notification.NotificationCategory
import com.group6.roommate.feature.notification.NotificationsScreen
import com.group6.roommate.feature.notification.RoomBadges
import com.group6.roommate.feature.notification.RoomBadgesViewModel
import com.group6.roommate.feature.notification.count
import com.group6.roommate.feature.notification.notificationRoute
import com.group6.roommate.feature.payment.BankAccountScreen
import com.group6.roommate.feature.payment.PayScreen
import com.group6.roommate.feature.payment.PaymentDetailScreen
import com.group6.roommate.feature.payment.PaymentsScreen
import com.group6.roommate.feature.poll.PollDetailScreen
import com.group6.roommate.feature.poll.PollFormScreen
import com.group6.roommate.feature.poll.PollsTab
import com.group6.roommate.feature.receipt.ReceiptScreen
import com.group6.roommate.feature.report.ReportsRoute
import com.group6.roommate.feature.room.MemberPermissionsScreen
import com.group6.roommate.feature.room.RoomRole
import com.group6.roommate.feature.room.RoomScreen
import com.group6.roommate.feature.room.RoomsRepository
import com.group6.roommate.feature.stay.StayCalendarScreen
import com.group6.roommate.feature.utility.UtilitiesScreen
import com.group6.roommate.feature.utility.UtilityKind
import com.group6.roommate.feature.utility.UtilityReadingScreen
import com.group6.roommate.feature.utility.UtilityTariffScreen
import com.group6.roommate.ui.theme.RoomMateTheme
import com.group6.roommate.ui.theme.rmScreenEnter
import com.group6.roommate.ui.theme.rmScreenExit
import com.group6.roommate.ui.theme.rmTabEnter
import com.group6.roommate.ui.theme.rmTabExit
import kotlinx.coroutines.flow.MutableStateFlow

private enum class Tab(
    val route: RmRoutes.Tab,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    val category: NotificationCategory,
) {
    Chat(RmRoutes.ChatTab, R.string.nav_chat, R.drawable.ic_nav_chat, NotificationCategory.Chat),
    Expenses(RmRoutes.ExpensesTab, R.string.nav_expenses, R.drawable.ic_nav_wallet, NotificationCategory.Expenses),
    Chores(RmRoutes.ChoresTab, R.string.nav_chores, R.drawable.ic_nav_chores, NotificationCategory.Chores),
    Home(RmRoutes.HomeTab, R.string.nav_home, R.drawable.ic_nav_home, NotificationCategory.Home),
    Room(RmRoutes.RoomTab, R.string.nav_room, R.drawable.ic_nav_members, NotificationCategory.Room);

    fun badge(badges: RoomBadges): Int = badges.count(category)

    companion object {
        fun active(destination: NavDestination?): Tab? = entries.firstOrNull { tab ->
            destination?.hierarchy?.any { it.hasRoute(tab.route::class) } == true
        }
    }
}

@Composable
internal fun RoomShell(
    room: RmRoutes.Main,
    theme: ThemeControls,
    rooms: RoomsRepository?,
    onPickRoom: () -> Unit,
    onProfile: (() -> Unit)? = null,
) {
    // Switching rooms starts from a fresh back stack, so no screen of the old room survives.
    key(room.roomId) {
        var roomName by rememberSaveable { mutableStateOf(room.roomName) }
        val canManage = rememberSaveable { mutableStateOf(room.canManage) }
        // The signed-out demo room has no server to ask for badges.
        val badges = if (room.roomId == DEMO_ROOM_ID) null else hiltViewModel<RoomBadgesViewModel>()
        val toolbar = RoomToolbar(roomName, onPickRoom, onProfile)
        RoomTabsHost(room, theme, badges, toolbar, rooms, canManage, { roomName = it }, onPickRoom)
    }
}

@Composable
private fun RoomTabsHost(
    room: RmRoutes.Main,
    theme: ThemeControls,
    badgesModel: RoomBadgesViewModel?,
    toolbar: RoomToolbar,
    rooms: RoomsRepository?,
    canManage: MutableState<Boolean>,
    onNameChanged: (String) -> Unit,
    onLeft: () -> Unit,
) {
    val nav = rememberNavController()
    val current by nav.currentBackStackEntryAsState()
    val selected = Tab.active(current?.destination)
    val open: (RmRoutes.Feature) -> Unit = remember(nav) { { nav.navigate(it) { launchSingleTop = true } } }
    val back: () -> Unit = remember(nav) { { nav.popBackStack() } }
    val selectTab: (Tab) -> Unit = remember(nav) {
        { tab ->
            if (Tab.active(nav.currentDestination) != tab) {
                nav.navigate(tab.route) {
                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                    restoreState = true
                    launchSingleTop = true
                }
            }
        }
    }
    val badges by (badgesModel?.badges ?: remember { MutableStateFlow(RoomBadges()) }).collectAsState()
    if (badgesModel != null) {
        // The list lives under the Home tab; it must not mark Home items read before they are seen.
        val onList = current?.destination?.hasRoute(RmRoutes.Notifications::class) == true
        RoomNotifications(room.roomId, badgesModel, selected?.category.takeUnless { onList }, onLeft) { route ->
            if (route == RmRoutes.Chat) selectTab(Tab.Chat) else open(route)
        }
    }
    val roomToolbar = if (badgesModel == null) toolbar else toolbar.copy(
        onNotifications = { open(RmRoutes.Notifications) },
        unread = { badges.expenses + badges.chores + badges.home + badges.room },
    )

    CompositionLocalProvider(LocalRoomToolbar provides roomToolbar) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                RoomTabs(selected, badges, dark = theme.dark.value, onSelect = selectTab)
            },
        ) { padding ->
            NavHost(
                nav,
                startDestination = RmRoutes.ChatTab,
                modifier = Modifier.padding(padding).consumeWindowInsets(padding),
                enterTransition = { if (changesTab()) rmTabEnter() else rmScreenEnter() },
                exitTransition = { if (changesTab()) rmTabExit() else rmScreenExit() },
                popEnterTransition = { if (changesTab()) rmTabEnter() else rmScreenEnter(popping = true) },
                popExitTransition = { if (changesTab()) rmTabExit() else rmScreenExit(popping = true) },
            ) {
                navigation<RmRoutes.ChatTab>(startDestination = RmRoutes.Chat) {
                    roomPage<RmRoutes.Chat>(R.string.nav_chat, theme, compact = room.roomId != DEMO_ROOM_ID) {
                        if (room.roomId == DEMO_ROOM_ID) {
                            RoomPageColumn { FeatureLinks(open, R.string.nav_receipt to RmRoutes.Receipt()) }
                        } else {
                            ChatScreen(room.roomId, open)
                        }
                    }
                    roomPageOf<RmRoutes.Receipt>(R.string.nav_receipt, theme, back) { route ->
                        if (room.roomId != DEMO_ROOM_ID) {
                            ReceiptScreen(
                                room.roomId,
                                route.receiptId,
                                onDone = back,
                                onOpenExpense = { open(RmRoutes.ExpenseDetail(it)) },
                                onManualFallback = { fileId ->
                                    nav.navigate(RmRoutes.NewExpense(fileId)) {
                                        popUpTo<RmRoutes.Receipt> { inclusive = true }
                                        launchSingleTop = true
                                    }
                                },
                            )
                        }
                    }
                }
                navigation<RmRoutes.ExpensesTab>(startDestination = RmRoutes.Expenses) {
                    roomPage<RmRoutes.Expenses>(R.string.nav_expenses, theme) {
                        if (room.roomId == DEMO_ROOM_ID) {
                            RoomPageColumn {
                                FeatureLinks(
                                    open,
                                    R.string.nav_new_expense to RmRoutes.NewExpense(),
                                    R.string.nav_settle_up to RmRoutes.SettleUp,
                                    R.string.nav_payment to RmRoutes.Payment,
                                    R.string.nav_confirm_payment to RmRoutes.ConfirmPayment(DEMO_PAYMENT_ID),
                                    R.string.nav_recurring_and_fund to RmRoutes.RecurringAndFund(),
                                    R.string.nav_utilities to RmRoutes.Utilities,
                                    R.string.nav_reports to RmRoutes.Reports,
                                )
                            }
                        } else {
                            ExpensesScreen(room.roomId, open)
                        }
                    }
                    roomPageOf<RmRoutes.NewExpense>(R.string.nav_new_expense, theme, back) { route ->
                        if (room.roomId != DEMO_ROOM_ID) {
                            ExpenseFormScreen(
                                roomId = room.roomId,
                                expenseId = null,
                                onDone = back,
                                receiptFileId = route.receiptFileId,
                                shoppingItemId = route.shoppingItemId,
                                prefillTitle = route.prefillTitle,
                                prefillAmount = route.prefillAmount,
                                prefillPayerId = route.prefillPayerId,
                            )
                        }
                    }
                    roomPageOf<RmRoutes.ExpenseDetail>(R.string.nav_expense_detail, theme, back) { route ->
                        ExpenseDetailScreen(
                            room.roomId,
                            route.expenseId,
                            onEdit = { open(RmRoutes.EditExpense(route.expenseId)) },
                            onDeleted = back,
                        )
                    }
                    roomPageOf<RmRoutes.EditExpense>(R.string.nav_edit_expense, theme, back) { route ->
                        ExpenseFormScreen(room.roomId, route.expenseId, onDone = back)
                    }
                    roomPage<RmRoutes.SettleUp>(R.string.nav_settle_up, theme, back) {
                        if (room.roomId != DEMO_ROOM_ID) {
                            SettleUpScreen(
                                room.roomId,
                                onMember = { id, name -> open(RmRoutes.BalanceDetails(id, name)) },
                                onPay = { id, name, amount -> open(RmRoutes.PayMember(id, name, amount)) },
                                onPayments = { open(RmRoutes.Payment) },
                            )
                        }
                    }
                    roomPageOf<RmRoutes.BalanceDetails>(R.string.nav_balance_details, theme, back) { route ->
                        BalanceDetailsScreen(room.roomId, route.memberId, route.name, onExpense = { open(RmRoutes.ExpenseDetail(it)) })
                    }
                    roomPage<RmRoutes.Payment>(R.string.nav_payment, theme, back) {
                        if (room.roomId != DEMO_ROOM_ID) {
                            PaymentsScreen(
                                room.roomId,
                                onOpen = { open(RmRoutes.ConfirmPayment(it)) },
                                onBankAccount = { open(RmRoutes.BankAccount) },
                            )
                        }
                    }
                    roomPageOf<RmRoutes.ConfirmPayment>(R.string.nav_payment_detail, theme, back) { route ->
                        if (route.paymentId != DEMO_PAYMENT_ID) {
                            PaymentDetailScreen(route.paymentId, onResend = { payment ->
                                open(RmRoutes.PayMember(payment.to.memberId, payment.to.displayName, payment.amount, payment.id))
                            })
                        }
                    }
                    roomPageOf<RmRoutes.PayMember>(R.string.nav_pay_member, theme, back) { route ->
                        PayScreen(
                            room.roomId, route.memberId, route.name, route.amount, route.resendOf,
                            onSent = { open(RmRoutes.ConfirmPayment(it)) },
                        )
                    }
                    roomPage<RmRoutes.BankAccount>(R.string.nav_bank_account, theme, back) { BankAccountScreen() }
                    roomPageOf<RmRoutes.RecurringAndFund>(R.string.nav_recurring_and_fund, theme, back) { route ->
                        if (room.roomId != DEMO_ROOM_ID) RecurringAndFundScreen(room.roomId, route.fund, open)
                    }
                    roomPage<RmRoutes.NewCharge>(R.string.nav_new_charge, theme, back) {
                        ChargeFormScreen(room.roomId, chargeId = null, onDone = back)
                    }
                    roomPageOf<RmRoutes.EditCharge>(R.string.nav_edit_charge, theme, back) { route ->
                        ChargeFormScreen(room.roomId, route.chargeId, onDone = back)
                    }
                    roomPage<RmRoutes.Utilities>(R.string.nav_utilities, theme, back, compact = true) {
                        if (room.roomId != DEMO_ROOM_ID) {
                            UtilitiesScreen(
                                room.roomId,
                                onTariff = { open(RmRoutes.UtilityTariff(it.name)) },
                                onReading = { open(RmRoutes.UtilityReading(it.name)) },
                                onExpense = { open(RmRoutes.ExpenseDetail(it)) },
                            )
                        }
                    }
                    roomPageOf<RmRoutes.UtilityTariff>(R.string.utility_tariff, theme, back, compact = true) { route ->
                        UtilityTariffScreen(room.roomId, UtilityKind.valueOf(route.kind), onSaved = back)
                    }
                    roomPageOf<RmRoutes.UtilityReading>(R.string.utility_new_reading, theme, back, compact = true) { route ->
                        UtilityReadingScreen(
                            room.roomId, UtilityKind.valueOf(route.kind),
                            onTariff = { open(RmRoutes.UtilityTariff(route.kind)) },
                            onSaved = back,
                        )
                    }
                    composable<RmRoutes.Reports> {
                        ReportsRoute(room.roomId, toolbar.name, theme, back)
                    }
                }
                navigation<RmRoutes.ChoresTab>(startDestination = RmRoutes.Chores) {
                    roomPage<RmRoutes.Chores>(R.string.nav_chores, theme) {
                        if (room.roomId == DEMO_ROOM_ID) ChoresDemo(open)
                        else ChoresScreen(room.roomId, open)
                    }
                    roomPageOf<RmRoutes.ChoreDetail>(R.string.chore_detail_title, theme, back, compact = true) { route ->
                        if (room.roomId != DEMO_ROOM_ID) {
                            ChoreDetailScreen(
                                room.roomId, route.choreId,
                                onDeleted = back,
                                onSwap = { open(RmRoutes.ChoreSwap(route.choreId)) },
                            )
                        }
                    }
                    roomPageOf<RmRoutes.ChoreSwap>(R.string.nav_chore_swap, theme, back) { route ->
                        if (room.roomId != DEMO_ROOM_ID) ChoreSwapScreen(room.roomId, route.choreId)
                    }
                }
                navigation<RmRoutes.HomeTab>(startDestination = RmRoutes.Home) {
                    roomPage<RmRoutes.Home>(R.string.nav_home_title, theme) {
                        HomeScreen(room.roomId.takeUnless { it == DEMO_ROOM_ID }, open)
                    }
                    roomPageOf<RmRoutes.BoardAndPolls>(R.string.nav_board_and_polls, theme, back) { route ->
                        if (room.roomId != DEMO_ROOM_ID) {
                            var selectedEventDate by rememberSaveable { mutableStateOf<String?>(null) }
                            BoardAndPollsScreen(
                                roomId = room.roomId,
                                initialTab = route.initialTab,
                                onCreateEvent = { open(RmRoutes.NewEvent(selectedEventDate)) },
                                pollsTab = {
                                    PollsTab(
                                        room.roomId,
                                        onCreate = { open(RmRoutes.NewPoll()) },
                                        onDetail = { open(RmRoutes.PollDetail(it)) },
                                    )
                                },
                                eventsTab = {
                                    EventsTab(
                                        roomId = room.roomId,
                                        onDetail = { open(RmRoutes.EventDetail(it)) },
                                        onSelectedDateChanged = { selectedEventDate = it.toString() },
                                    )
                                },
                            )
                        }
                    }
                    roomPageOf<RmRoutes.NewPoll>(R.string.poll_new, theme, back, compact = true) { route ->
                        PollFormScreen(room.roomId, route.fromChat, onDone = back)
                    }
                    roomPageOf<RmRoutes.PollDetail>(R.string.poll_detail, theme, back) { route ->
                        PollDetailScreen(room.roomId, route.pollId)
                    }
                    roomPageOf<RmRoutes.NewEvent>(R.string.nav_new_event, theme, back, compact = true) { route ->
                        if (room.roomId != DEMO_ROOM_ID) {
                            EventFormScreen(
                                roomId = room.roomId,
                                eventId = null,
                                initialDate = route.initialDate,
                                onDone = back,
                                onGone = back,
                            )
                        }
                    }
                    roomPageOf<RmRoutes.EditEvent>(R.string.nav_edit_event, theme, back, compact = true) { route ->
                        if (room.roomId != DEMO_ROOM_ID) {
                            EventFormScreen(
                                roomId = room.roomId,
                                eventId = route.eventId,
                                initialDate = null,
                                onDone = back,
                                onGone = { nav.popBackStack<RmRoutes.EventDetail>(inclusive = true) },
                            )
                        }
                    }
                    roomPageOf<RmRoutes.EventDetail>(R.string.nav_event_detail, theme, back, compact = true) { route ->
                        if (room.roomId != DEMO_ROOM_ID) {
                            EventDetailScreen(
                                roomId = room.roomId,
                                eventId = route.eventId,
                                onEdit = { open(RmRoutes.EditEvent(route.eventId)) },
                                onBack = back,
                            )
                        }
                    }
                    roomPage<RmRoutes.Notifications>(R.string.nav_notifications, theme, back) {
                        NotificationsScreen(room.roomId, open)
                    }
                    roomPageOf<RmRoutes.AssetLoans>(R.string.nav_asset_loans, theme, back, compact = true) { route ->
                        if (room.roomId != DEMO_ROOM_ID) {
                            InventoryScreen(room.roomId, route.initialTab)
                        }
                    }
                    roomPage<RmRoutes.Issues>(R.string.nav_issues, theme, back, compact = true) {
                        if (room.roomId != DEMO_ROOM_ID) {
                            IssuesScreen(
                                roomId = room.roomId,
                                onCreate = { open(RmRoutes.NewIssue) },
                                onDetail = { open(RmRoutes.IssueDetail(it)) },
                            )
                        }
                    }
                    roomPage<RmRoutes.NewIssue>(R.string.nav_new_issue, theme, back, compact = true) {
                        if (room.roomId != DEMO_ROOM_ID) {
                            NewIssueScreen(
                                roomId = room.roomId,
                                onCreated = { issueId ->
                                    nav.navigate(RmRoutes.IssueDetail(issueId)) {
                                        popUpTo<RmRoutes.NewIssue> { inclusive = true }
                                        launchSingleTop = true
                                    }
                                },
                            )
                        }
                    }
                    roomPageOf<RmRoutes.IssueDetail>(R.string.nav_issue_detail, theme, back, compact = true) { route ->
                        if (room.roomId != DEMO_ROOM_ID) {
                            IssueDetailScreen(
                                roomId = room.roomId,
                                issueId = route.issueId,
                                onOpenExpense = { open(RmRoutes.ExpenseDetail(it)) },
                            )
                        }
                    }
                }
                navigation<RmRoutes.RoomTab>(startDestination = RmRoutes.Room) {
                    roomPage<RmRoutes.Room>(R.string.nav_room, theme) {
                        RoomScreen(
                            rooms, room.roomId, canManage.value, onNameChanged, onLeft,
                            open, theme.mode.value, theme::setMode,
                        )
                    }
                    roomPage<RmRoutes.Invite>(R.string.nav_invite, theme, back) {
                        if (room.roomId != DEMO_ROOM_ID) InviteScreen(room.roomId)
                    }
                    roomPage<RmRoutes.MemberPermissions>(R.string.permission_screen_title, theme, back, compact = true) {
                        if (room.roomId != DEMO_ROOM_ID) {
                            MemberPermissionsScreen(
                                room.roomId,
                                onRoleChanged = { canManage.value = it == RoomRole.Owner },
                                onOwnershipTransferred = back,
                            )
                        }
                    }
                    roomPage<RmRoutes.StayCalendar>(R.string.nav_stay_calendar, theme, back) {
                        StayCalendarScreen(room.roomId, isOwner = canManage.value)
                    }
                    roomPage<RmRoutes.Deposit>(R.string.nav_deposit, theme, back) {
                        if (room.roomId != DEMO_ROOM_ID) DepositScreen(room.roomId)
                    }
                    roomPage<RmRoutes.LeaveRoom>(R.string.nav_leave_room, theme, back) {
                        if (room.roomId != DEMO_ROOM_ID) LeaveRoomScreen(room.roomId, open, onLeft)
                    }
                    roomPage<RmRoutes.LeaveRequests>(R.string.nav_leave_requests, theme, back) {
                        if (room.roomId != DEMO_ROOM_ID) {
                            LeaveReviewsScreen(room.roomId, onBecameOwner = { canManage.value = true })
                        }
                    }
                }
            }
        }
    }
}

/**
 * Keeps the badges live while the shell is visible, marks the open tab's notifications read,
 * asks for the notification permission once, and opens the screen of a tapped push.
 */
@Composable
private fun RoomNotifications(
    roomId: String,
    model: RoomBadgesViewModel,
    selected: NotificationCategory?,
    onLeft: () -> Unit,
    open: (RmRoutes.Feature) -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(roomId, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.listen() }
    }
    LaunchedEffect(selected) { model.select(selected) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) model.syncToken()
    }
    LaunchedEffect(Unit) {
        if (model.shouldAskPermission()) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // Someone approved this user's request to leave while the room is open.
    LaunchedEffect(roomId) {
        model.hub.pushes.collect { if (it.roomId == roomId && it.type == "leave.approved") onLeft() }
    }

    val target by model.hub.pendingTarget.collectAsState()
    LaunchedEffect(target) {
        val tapped = target?.takeIf { it.roomId == roomId } ?: return@LaunchedEffect
        model.hub.consume(tapped)
        tapped.notificationId?.let(model::markRead)
        open(notificationRoute(tapped.type, tapped.data))
    }
}

/** A room page whose content needs the route's arguments. */
private inline fun <reified T : RmRoutes.Feature> NavGraphBuilder.roomPageOf(
    @StringRes title: Int,
    theme: ThemeControls,
    noinline back: (() -> Unit)?,
    compact: Boolean = false,
    noinline content: @Composable (T) -> Unit,
) {
    composable<T> { entry ->
        val route = entry.toRoute<T>()
        RoomPage(title, theme, back, { content(route) }, compact)
    }
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.changesTab(): Boolean =
    Tab.active(initialState.destination) != Tab.active(targetState.destination)

private inline fun <reified T : RmRoutes.Feature> NavGraphBuilder.roomPage(
    @StringRes title: Int,
    theme: ThemeControls,
    noinline back: (() -> Unit)? = null,
    compact: Boolean = false,
    noinline content: @Composable () -> Unit = {},
) {
    composable<T> { RoomPage(title, theme, back, content, compact) }
}

@Composable
private fun RoomTabs(selected: Tab?, badges: RoomBadges, dark: Boolean, onSelect: (Tab) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = NavigationBarItemDefaults.colors(
        selectedIconColor = scheme.primary,
        selectedTextColor = scheme.primary,
        indicatorColor = scheme.primary.copy(alpha = if (dark) 0.18f else 0.10f),
        unselectedIconColor = RoomMateTheme.colors.textSecondary,
        unselectedTextColor = RoomMateTheme.colors.textSecondary,
    )
    Column {
        HorizontalDivider(color = RoomMateTheme.colors.separator)
        NavigationBar(containerColor = scheme.background, tonalElevation = 0.dp) {
            for (tab in Tab.entries) {
                NavigationBarItem(
                    selected = tab == selected,
                    onClick = { onSelect(tab) },
                    icon = {
                        BadgedBox(badge = {
                            val badge = tab.badge(badges)
                            if (badge > 0) {
                                val count = stringResource(R.string.nav_badge_count, badge)
                                Badge(Modifier.clearAndSetSemantics { contentDescription = count }) {
                                    Text(if (badge > 99) "99+" else badge.toString())
                                }
                            }
                        }) {
                            Icon(painterResource(tab.icon), contentDescription = null, modifier = Modifier.size(23.dp))
                        }
                    },
                    label = {
                        Text(stringResource(tab.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    colors = colors,
                )
            }
        }
    }
}
