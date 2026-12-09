package com.group6.roommate.feature.expense

import com.group6.roommate.R
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SplitDraftTest {
    private val ids = listOf("a", "b", "c")

    private fun invalid(amount: Long?, draft: SplitDraft) = (checkSplit(amount, draft, ids) as SplitCheck.Invalid).reason

    private fun ready(amount: Long?, draft: SplitDraft) = (checkSplit(amount, draft, ids) as SplitCheck.Ready).input

    @Test
    fun needsAnAmountAndSomeoneToShare() {
        assertEquals(R.string.expense_split_need_amount, invalid(null, SplitDraft(included = setOf("a"))).id)
        assertEquals(R.string.expense_split_need_amount, invalid(0, SplitDraft(included = setOf("a"))).id)
        assertEquals(R.string.expense_split_amount_too_large, invalid(MAX_EXPENSE_AMOUNT + 1, SplitDraft(included = setOf("a"))).id)
        assertEquals(R.string.expense_split_need_member, invalid(1000, SplitDraft()).id)
    }

    @Test
    fun equalSendsTheTickedMembersInRoomOrder() {
        val input = ready(300_000, SplitDraft(included = setOf("c", "a")))
        assertEquals(SplitMode.Equal, input.splitMode)
        assertEquals(listOf(SplitMemberInput("a"), SplitMemberInput("c")), input.members)
        assertNull(input.stayFrom)
    }

    @Test
    fun percentMustAddUpToExactly100() {
        val draft = SplitDraft(mode = SplitMode.Percent, percents = mapOf("a" to "50", "b" to "33.33", "c" to "16.67"))
        assertEquals(listOf(50.0, 33.33, 16.67), ready(250_000, draft).members.map { it.weight })

        val short = invalid(250_000, draft.copy(percents = mapOf("a" to "50", "b" to "30")))
        assertEquals(R.string.expense_split_percent_total, short.id)
        assertEquals(listOf("80"), short.args)

        // A blank or 0 % member is left out of the split rather than sent.
        val skip = ready(100, draft.copy(percents = mapOf("a" to "100", "b" to "", "c" to "0")))
        assertEquals(listOf("a"), skip.members.map { it.memberId })
    }

    @Test
    fun percentRejectsWhatTheServerWould() {
        listOf("101", "12.345", "-5", "abc").forEach { bad ->
            val draft = SplitDraft(mode = SplitMode.Percent, percents = mapOf("a" to bad, "b" to "50"))
            assertEquals(bad, R.string.expense_split_bad_percent, invalid(1000, draft).id)
        }
        // A comma works as the decimal point, as Vietnamese keyboards type it.
        val comma = SplitDraft(mode = SplitMode.Percent, percents = mapOf("a" to "50,5", "b" to "49.5"))
        assertEquals(50.5, ready(1000, comma).members.first().weight)
    }

    @Test
    fun fixedAmountsMustMatchTheTotal() {
        val draft = SplitDraft(mode = SplitMode.Fixed, fixed = mapOf("a" to "100000", "b" to "50.000"))
        assertEquals(listOf(100_000.0, 50_000.0), ready(150_000, draft).members.map { it.weight })

        val short = invalid(200_000, draft)
        assertEquals(R.string.expense_split_fixed_short, short.id)
        assertEquals(listOf("50.000 ₫"), short.args)
        assertEquals(R.string.expense_split_fixed_over, invalid(120_000, draft).id)
    }

    @Test
    fun daysSendsTheStayRange() {
        val draft = SplitDraft(
            mode = SplitMode.Days,
            included = setOf("a", "b"),
            stayFrom = LocalDate.of(2026, 11, 1),
            stayTo = LocalDate.of(2026, 11, 30),
        )
        val input = ready(900_000, draft)
        assertEquals("2026-11-01", input.stayFrom)
        assertEquals("2026-11-30", input.stayTo)
        assertEquals(
            R.string.expense_split_bad_range,
            invalid(900_000, draft.copy(stayTo = LocalDate.of(2026, 10, 31))).id,
        )
    }

    @Test
    fun evenSplitPutsTheRemainderOnTheFirstMember() {
        assertEquals(mapOf("a" to "34", "b" to "33", "c" to "33"), evenSplit(100, ids))
        assertEquals(emptyMap<String, String>(), evenSplit(0, ids))
    }

    @Test
    fun readsTypedVnd() {
        assertEquals(1_250_000L, "1.250.000".vndOrNull())
        assertNull("".vndOrNull())
        assertNull("12345678901234".vndOrNull())
    }
}
