package com.group6.roommate.feature.expense

import androidx.annotation.StringRes
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.stay.RoomZone
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** A string resource with its format arguments, resolved in the UI. */
internal data class UiText(@param:StringRes val id: Int, val args: List<Any> = emptyList())

/**
 * What the user has entered for the split. Percent and fixed amounts are kept as typed, so a
 * half-typed number does not jump; [checkSplit] reads them.
 */
internal data class SplitDraft(
    val mode: SplitMode = SplitMode.Equal,
    /** Who shares the expense in EQUAL and DAYS. */
    val included: Set<String> = emptySet(),
    val percents: Map<String, String> = emptyMap(),
    val fixed: Map<String, String> = emptyMap(),
    /** The stay range for DAYS, by default the current month. */
    val stayFrom: LocalDate = YearMonth.now(RoomZone).atDay(1),
    val stayTo: LocalDate = YearMonth.now(RoomZone).atEndOfMonth(),
)

internal sealed interface SplitCheck {
    /** The split is complete; the server preview decides the shares. */
    data class Ready(val input: PreviewInput) : SplitCheck

    /** Something to fix first, shown in the status line under the split. */
    data class Invalid(val reason: UiText) : SplitCheck
}

/**
 * Percent with at most 2 decimals, from 0 to 100. The server wants each share above 0, so a
 * member at 0 % (the − button can reach it) is left out of the split by the caller.
 */
private fun String.percentOrNull(): BigDecimal? {
    val value = trim().replace(',', '.').toBigDecimalOrNull() ?: return null
    return value.takeIf { it.stripTrailingZeros().scale() <= 2 && it >= BigDecimal.ZERO && it <= BigDecimal(100) }
}

/** Parses typed VND, ignoring the grouping dots and spaces people type. */
internal fun String.vndOrNull(): Long? {
    val digits = filter { it.isDigit() }
    if (digits.isEmpty() || digits.length > 13) return null
    return digits.toLong()
}

/**
 * Checks the split on the device so obvious mistakes show at once, and builds the preview
 * request when it is complete. [memberIds] keeps the room order in the request.
 */
internal fun checkSplit(amount: Long?, draft: SplitDraft, memberIds: List<String>): SplitCheck {
    if (amount == null || amount <= 0) return SplitCheck.Invalid(UiText(R.string.expense_split_need_amount))
    if (amount > MAX_EXPENSE_AMOUNT) return SplitCheck.Invalid(UiText(R.string.expense_split_amount_too_large))
    return when (draft.mode) {
        SplitMode.Equal, SplitMode.Days -> {
            val members = memberIds.filter { it in draft.included }
            if (members.isEmpty()) return SplitCheck.Invalid(UiText(R.string.expense_split_need_member))
            if (draft.mode == SplitMode.Days && draft.stayTo < draft.stayFrom) {
                return SplitCheck.Invalid(UiText(R.string.expense_split_bad_range))
            }
            ready(amount, draft, members.map { SplitMemberInput(it) })
        }
        SplitMode.Percent -> {
            val typed = memberIds.mapNotNull { id -> draft.percents[id]?.takeIf { it.isNotBlank() }?.let { id to it } }
            val parsed = typed.map { (id, text) -> id to (text.percentOrNull() ?: return SplitCheck.Invalid(UiText(R.string.expense_split_bad_percent))) }
                .filter { it.second > BigDecimal.ZERO }
            if (parsed.isEmpty()) return SplitCheck.Invalid(UiText(R.string.expense_split_need_member))
            val total = parsed.fold(BigDecimal.ZERO) { sum, (_, value) -> sum + value }
            if (total.compareTo(BigDecimal(100)) != 0) {
                return SplitCheck.Invalid(UiText(R.string.expense_split_percent_total, listOf(total.stripTrailingZeros().toPlainString())))
            }
            ready(amount, draft, parsed.map { (id, value) -> SplitMemberInput(id, value.toDouble()) })
        }
        SplitMode.Fixed -> {
            val parsed = memberIds.mapNotNull { id ->
                val text = draft.fixed[id]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                id to (text.vndOrNull() ?: return SplitCheck.Invalid(UiText(R.string.expense_split_bad_fixed)))
            }.filter { it.second > 0 }
            if (parsed.isEmpty()) return SplitCheck.Invalid(UiText(R.string.expense_split_need_member))
            val total = parsed.sumOf { it.second }
            when {
                total < amount -> SplitCheck.Invalid(UiText(R.string.expense_split_fixed_short, listOf(formatVnd(amount - total))))
                total > amount -> SplitCheck.Invalid(UiText(R.string.expense_split_fixed_over, listOf(formatVnd(total - amount))))
                else -> ready(amount, draft, parsed.map { (id, value) -> SplitMemberInput(id, value.toDouble()) })
            }
        }
    }
}

private fun ready(amount: Long, draft: SplitDraft, members: List<SplitMemberInput>) = SplitCheck.Ready(
    PreviewInput(
        amount = amount,
        splitMode = draft.mode,
        members = members,
        stayFrom = draft.stayFrom.toString().takeIf { draft.mode == SplitMode.Days },
        stayTo = draft.stayTo.toString().takeIf { draft.mode == SplitMode.Days },
    ),
)

/** The green status line once the server preview matches the amount. */
internal fun previewSummary(preview: SplitPreview): UiText = when (preview.splitMode) {
    SplitMode.Equal -> UiText(R.string.expense_split_ok_equal, listOf(preview.shares.size))
    SplitMode.Percent -> UiText(R.string.expense_split_ok_percent, listOf(formatVnd(preview.amount)))
    SplitMode.Fixed -> UiText(R.string.expense_split_ok_fixed, listOf(formatVnd(preview.amount)))
    SplitMode.Days -> UiText(
        R.string.expense_split_ok_days,
        listOf(preview.shares.sumOf { (it.weight ?: 0.0).toLong() }, formatVnd(preview.amount)),
    )
}

internal const val SPLIT_PERCENT_STEP = 5
internal const val SPLIT_FIXED_STEP = 10_000L
internal const val PREVIEW_DEBOUNCE_MS = 350L

/**
 * Starting values when the user switches to PERCENT or FIXED: an even split of 100 % or of
 * [amount], with the remainder on the first member, so the totals match at once.
 */
internal fun evenSplit(total: Long, memberIds: List<String>): Map<String, String> {
    if (memberIds.isEmpty() || total <= 0) return emptyMap()
    val each = total / memberIds.size
    val rest = total - each * memberIds.size
    return memberIds.mapIndexed { index, id -> id to (each + if (index == 0) rest else 0).toString() }.toMap()
}

internal fun SplitDraft.withMode(mode: SplitMode, amount: Long?, memberIds: List<String>): SplitDraft {
    val sharing = memberIds.filter { it in included }.ifEmpty { memberIds }
    return when {
        mode == SplitMode.Percent && percents.values.all(String::isBlank) ->
            copy(mode = mode, percents = evenSplit(100, sharing))
        mode == SplitMode.Fixed && fixed.values.all(String::isBlank) ->
            copy(mode = mode, fixed = evenSplit(amount ?: 0, sharing))
        else -> copy(mode = mode)
    }
}

internal fun SplitDraft.withToggledMember(memberId: String): SplitDraft =
    copy(included = if (memberId in included) included - memberId else included + memberId)

internal fun SplitDraft.withPercent(memberId: String, text: String): SplitDraft =
    copy(percents = percents + (memberId to text.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(6)))

internal fun SplitDraft.withFixed(memberId: String, text: String): SplitDraft =
    copy(fixed = fixed + (memberId to text.filter(Char::isDigit).take(13)))

internal fun SplitDraft.stepped(memberId: String, up: Boolean): SplitDraft = when (mode) {
    SplitMode.Percent -> {
        val now = percents[memberId]?.replace(',', '.')?.toBigDecimalOrNull() ?: BigDecimal.ZERO
        val next = (now + BigDecimal(if (up) SPLIT_PERCENT_STEP else -SPLIT_PERCENT_STEP))
            .coerceIn(BigDecimal.ZERO, BigDecimal(100))
        copy(percents = percents + (memberId to next.stripTrailingZeros().toPlainString()))
    }
    SplitMode.Fixed -> {
        val now = fixed[memberId]?.vndOrNull() ?: 0
        val next = (now + if (up) SPLIT_FIXED_STEP else -SPLIT_FIXED_STEP).coerceAtLeast(0)
        copy(fixed = fixed + (memberId to next.toString()))
    }
    else -> this
}

internal fun SplitDraft.shiftedMonth(months: Long): SplitDraft {
    val month = YearMonth.from(stayFrom).plusMonths(months)
    return copy(stayFrom = month.atDay(1), stayTo = month.atEndOfMonth())
}
