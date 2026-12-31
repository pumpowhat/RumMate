package com.group6.roommate.feature.leave

import androidx.annotation.StringRes
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.UiText

/** Where the caller's money stands before they can ask to leave. */
internal enum class BalanceStep { Settled, Waiting, Owes, IsOwed }

internal val LeavePreview.balanceStep: BalanceStep
    get() = when {
        expectedNet < 0 -> BalanceStep.Owes
        expectedNet > 0 -> BalanceStep.IsOwed
        pendingPayments > 0 -> BalanceStep.Waiting
        else -> BalanceStep.Settled
    }

/** Money and loans are the caller's to sort out; chores and the fund are handled by the approval. */
internal const val LEAVE_STEPS = 4

internal val LeavePreview.doneSteps: Int
    get() = LEAVE_STEPS - (if (LeaveBlocker.Balance in blockers) 1 else 0) - (if (LeaveBlocker.Loans in blockers) 1 else 0)

internal val LeavePreview.pendingRequest: LeaveRequest?
    get() = request?.takeIf { it.status == LeaveStatus.Pending }

/** An owner who is not alone hands the room over to someone. */
internal val LeavePreview.needsSuccessor: Boolean
    get() = isOwner && !willArchive

/** The member picked on screen while they can still take over, otherwise the longest-staying one. */
internal fun LeavePreview.successorFor(pickedId: String?): Successor? =
    if (needsSuccessor) successors.find { it.memberId == pickedId } ?: successors.firstOrNull() else null

internal val LeavePreview.canSubmit: Boolean
    get() = blockers.isEmpty() && pendingRequest == null && (!needsSuccessor || successors.isNotEmpty())

/**
 * Someone who paid a deposit has to say whether the landlord gave it back. Both answers let them
 * leave: the question is only there so nobody forgets their money.
 */
internal fun LeavePreview.awaitsDepositAnswer(returned: Boolean?): Boolean = paidDeposit > 0 && returned == null

@get:StringRes
internal val LeaveBlocker.label: Int
    get() = when (this) {
        LeaveBlocker.Balance -> R.string.leave_blocker_balance
        LeaveBlocker.Payments -> R.string.leave_blocker_payments
        LeaveBlocker.Contributions -> R.string.leave_blocker_contributions
        LeaveBlocker.Loans -> R.string.leave_blocker_loans
        LeaveBlocker.NoSuccessor -> R.string.leave_blocker_successor
    }

internal fun leaveError(result: ApiResult<*>) = UiText(
    when {
        result is ApiResult.NetworkError -> R.string.leave_error_network
        result !is ApiResult.HttpError -> R.string.leave_error_generic
        result.statusCode == 403 -> R.string.leave_error_forbidden
        result.statusCode == 404 -> R.string.leave_error_not_found
        result.statusCode == 409 -> R.string.leave_error_conflict
        result.statusCode == 422 -> R.string.leave_error_successor
        else -> R.string.leave_error_generic
    },
)
