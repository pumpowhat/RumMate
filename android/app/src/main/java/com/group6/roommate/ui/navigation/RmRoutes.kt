package com.group6.roommate.ui.navigation

import kotlinx.serialization.Serializable

internal object RmRoutes {
    @Serializable data object Auth
    @Serializable data object Welcome
    @Serializable data object Login
    @Serializable data object Register
    /** [email] is what the user had typed on the sign-in screen. */
    @Serializable data class ForgotPassword(val email: String = "")
    @Serializable data object RoomPicker
    /** [code] is filled when the screen opens from an invite QR (`roommate://join?code=…`). */
    @Serializable data class JoinRoom(val code: String? = null)
    @Serializable data object CreateRoom
    /** Profile & settings, opened from the avatar in any top bar once signed in. */
    @Serializable data object Profile
    @Serializable data object EditProfile
    @Serializable data object ProfileBankAccount
    /** F25, for system administrators only. */
    @Serializable data object Admin
    /** The room shell. Every room API lives under `/rooms/{roomId}`. */
    @Serializable data class Main(val roomId: String, val roomName: String, val canManage: Boolean = false)

    sealed interface Tab

    @Serializable data object ChatTab : Tab
    @Serializable data object ExpensesTab : Tab
    @Serializable data object ChoresTab : Tab
    @Serializable data object HomeTab : Tab
    @Serializable data object RoomTab : Tab

    sealed interface Feature

    @Serializable data object Chat : Feature
    @Serializable data class Receipt(val receiptId: String? = null) : Feature

    @Serializable data object Expenses : Feature
    @Serializable data class NewExpense(
        val receiptFileId: String? = null,
        val shoppingItemId: String? = null,
        val prefillTitle: String? = null,
        val prefillAmount: Long? = null,
        val prefillPayerId: String? = null,
    ) : Feature
    @Serializable data class ExpenseDetail(val expenseId: String) : Feature
    @Serializable data class EditExpense(val expenseId: String) : Feature
    @Serializable data object SettleUp : Feature
    @Serializable data class BalanceDetails(val memberId: String, val name: String) : Feature
    @Serializable data object Payment : Feature
    @Serializable data class ConfirmPayment(val paymentId: String) : Feature
    @Serializable data class PayMember(
        val memberId: String,
        val name: String,
        val amount: Long = 0,
        val resendOf: String? = null,
    ) : Feature
    @Serializable data object BankAccount : Feature
    /** [fund] opens the shared fund instead of the recurring charges. */
    @Serializable data class RecurringAndFund(val fund: Boolean = false) : Feature
    @Serializable data object NewCharge : Feature
    @Serializable data class EditCharge(val chargeId: String) : Feature
    @Serializable data object Utilities : Feature
    @Serializable data class UtilityTariff(val kind: String) : Feature
    @Serializable data class UtilityReading(val kind: String) : Feature
    @Serializable data object Reports : Feature

    @Serializable data object Chores : Feature
    @Serializable data class ChoreDetail(val choreId: String) : Feature
    /** [choreId] starts a request about that chore, mine or somebody else's. */
    @Serializable data class ChoreSwap(val choreId: String? = null) : Feature

    @Serializable data object Home : Feature
    @Serializable data class BoardAndPolls(val initialTab: Int = 0) : Feature
    @Serializable data class NewPoll(val fromChat: Boolean = false) : Feature
    @Serializable data class PollDetail(val pollId: String) : Feature
    @Serializable data class NewEvent(val initialDate: String? = null) : Feature
    @Serializable data class EditEvent(val eventId: String) : Feature
    @Serializable data class EventDetail(val eventId: String) : Feature
    @Serializable data class AssetLoans(val initialTab: Int = 0) : Feature
    @Serializable data object Issues : Feature
    @Serializable data object NewIssue : Feature
    @Serializable data class IssueDetail(val issueId: String) : Feature
    /** The room's notification list, opened from the bell in the top bar. */
    @Serializable data object Notifications : Feature

    @Serializable data object Room : Feature
    @Serializable data object Invite : Feature
    @Serializable data object MemberPermissions : Feature
    @Serializable data object StayCalendar : Feature
    @Serializable data object Deposit : Feature
    @Serializable data object LeaveRoom : Feature
    /** The people waiting for this user to let them leave. */
    @Serializable data object LeaveRequests : Feature
}
