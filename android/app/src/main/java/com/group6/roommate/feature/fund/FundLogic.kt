package com.group6.roommate.feature.fund

import androidx.annotation.StringRes
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.UiText

/** What the contribute button says for me this month, and whether it does anything. */
internal data class ContributeButton(val kind: Kind, val amount: Long = 0, val enabled: Boolean = true) {
    enum class Kind { Amount, More, Open, Waiting, Done }
}

/**
 * Follows the design: "Góp 100.000 ₫" until I gave my share, then "Đã góp tháng này". Whoever keeps
 * the fund can always open the form, to record what other members hand over.
 */
internal fun Fund.contributeButton(): ContributeButton {
    val me = members.find { it.memberId == myMemberId }
    val open = ContributeButton(ContributeButton.Kind.Open)
    if (me == null || monthlyContribution == 0L) return open
    return when (me.status) {
        ContributionStatus.Unpaid -> ContributeButton(ContributeButton.Kind.Amount, monthlyContribution)
        ContributionStatus.Partial -> ContributeButton(ContributeButton.Kind.More, monthlyContribution - me.contributed)
        ContributionStatus.Pending ->
            if (canManage) open else ContributeButton(ContributeButton.Kind.Waiting, enabled = false)
        ContributionStatus.Paid ->
            if (canManage) open else ContributeButton(ContributeButton.Kind.Done, enabled = false)
    }
}

/** What [memberId] still has to give this month, to fill in the form. */
internal fun Fund.remainingFor(memberId: String): Long {
    val member = members.find { it.memberId == memberId } ?: return 0
    return (monthlyContribution - member.contributed - member.pending).coerceAtLeast(0)
}

/** Who keeps the fund: the members the owner delegated it to, or else the owner, who comes first. */
internal fun Fund.keepers(): List<String> =
    members.drop(1).filter(FundContributor::managesFund).ifEmpty { members.take(1) }.map(FundContributor::displayName)

/** Signed for display: money into the fund is positive. */
internal val FundTransaction.signedAmount: Long get() = if (kind == FundKind.Contribute) amount else -amount

/** "2026-12" as "T12". */
internal fun String.fundMonth(): String = "T" + (substringAfter('-').toIntOrNull() ?: this)

/** The form of the contribute and spend sheets. */
internal data class FundForm(
    val kind: FundKind,
    /** Who gave or spent the money; only whoever keeps the fund can pick someone else. */
    val memberId: String,
    /** Digits only, whole VND. */
    val amount: String = "",
    val reason: String = "",
    val photo: String? = null,
    val fileId: String? = null,
    val uploading: Boolean = false,
) {
    val amountValue: Long get() = amount.toLongOrNull() ?: 0

    fun overspends(balance: Long) = kind == FundKind.Spend && amountValue > balance

    fun canSend(balance: Long): Boolean = amountValue > 0 && !uploading && !overspends(balance) &&
        (kind != FundKind.Spend || (reason.isNotBlank() && fileId != null))

    fun toInput() = NewFundTransaction(kind, amountValue, memberId, reason.trim().ifEmpty { null }, fileId)
}

/** Keeps the digits a user typed, without leading zeros. */
internal fun digitsOf(text: String): String = text.filter(Char::isDigit).trimStart('0').take(12)

/** [conflict] is what a 409 means for the call: not enough money, or already resolved. */
internal fun fundError(result: ApiResult<*>, @StringRes conflict: Int = R.string.fund_error_resolved) = UiText(
    when {
        result is ApiResult.NetworkError -> R.string.fund_error_network
        result !is ApiResult.HttpError -> R.string.fund_error_generic
        result.statusCode == 403 -> R.string.fund_error_forbidden
        result.statusCode == 404 -> R.string.fund_error_not_found
        result.statusCode == 409 -> conflict
        result.statusCode == 422 -> R.string.fund_error_invalid
        else -> R.string.fund_error_generic
    },
)
