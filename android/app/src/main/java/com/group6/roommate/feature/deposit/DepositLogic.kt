package com.group6.roommate.feature.deposit

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.payment.PayeeBankAccount

internal val RoomDeposits.mine: MemberDeposit? get() = members.find { it.memberId == myMemberId }

internal val RoomDeposits.owner: MemberDeposit? get() = members.find { it.memberId == ownerMemberId }

/** The owner has nobody to transfer to: they record their own deposit in the list instead. */
internal val RoomDeposits.canPay: Boolean get() = !canManage && mine?.status == DepositStatus.Unpaid

/** What the open bottom sheet is about. Amounts are digits only, as typed. */
internal sealed interface DepositSheet {
    data class Default(val amount: String) : DepositSheet

    /** One member, for the owner to edit or review, or for anyone to look at the proof. */
    data class Member(
        val member: MemberDeposit,
        val amount: String,
        val paid: Boolean,
        val photoUrl: String? = null,
        val photoFailed: Boolean = false,
    ) : DepositSheet {
        val amountValue: Long get() = amount.toLongOrNull() ?: 0
        val canSave: Boolean get() = !paid || amountValue > 0
    }

    data class Pay(
        /** What the member saw when they opened the sheet; the server refuses it if it changed since. */
        val amount: Long,
        val owner: MemberDeposit,
        val payee: PayeeBankAccount? = null,
        /** The owner has not added a bank account: no QR, the member still sends proof. */
        val payeeMissing: Boolean = false,
        val loadingPayee: Boolean = true,
        val photo: String? = null,
        val fileId: String? = null,
        val uploading: Boolean = false,
    ) : DepositSheet {
        val canSend: Boolean get() = fileId != null && !uploading
    }
}

internal data class DepositState(
    val page: RoomDeposits? = null,
    val error: UiText? = null,
    /** Said once at the top after something was saved. */
    val done: UiText? = null,
    val sheet: DepositSheet? = null,
    val busy: Boolean = false,
    val sheetError: UiText? = null,
)

/**
 * Puts a fresh [page] on screen. An open sheet follows it: it closes when what it was about is over,
 * and keeps what the user typed otherwise. The "done" line goes once a deposit moves on: "waiting for
 * the owner" is wrong as soon as they answered.
 */
internal fun DepositState.withPage(page: RoomDeposits): DepositState {
    val sheet = when (val open = sheet) {
        is DepositSheet.Member -> page.members.find { it.memberId == open.member.memberId }?.let { fresh ->
            when {
                fresh.proofFileId != open.member.proofFileId || fresh.status != open.member.status -> fresh.toSheet()
                else -> open.copy(member = fresh)
            }
        }
        is DepositSheet.Default -> open.takeIf { page.canManage }
        is DepositSheet.Pay -> open.takeIf { page.canPay && page.ownerMemberId == open.owner.memberId }
        null -> null
    }
    return copy(
        page = page,
        error = null,
        done = done.takeIf { this.page?.statuses == page.statuses },
        sheet = sheet,
        sheetError = if (sheet == null) null else sheetError,
    )
}

private val RoomDeposits.statuses get() = members.associate { it.memberId to it.status }

internal fun MemberDeposit.toSheet() =
    DepositSheet.Member(this, amount = if (amount > 0) amount.toString() else "", paid = status == DepositStatus.Paid)

internal fun depositError(result: ApiResult<*>) = UiText(
    when {
        result is ApiResult.NetworkError -> R.string.deposit_error_network
        result !is ApiResult.HttpError -> R.string.deposit_error_generic
        result.statusCode == 403 -> R.string.deposit_error_forbidden
        result.statusCode == 404 -> R.string.deposit_error_not_found
        result.statusCode == 409 -> R.string.deposit_error_changed
        else -> R.string.deposit_error_generic
    },
)
