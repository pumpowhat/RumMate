package com.group6.roommate.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStateTest {
    private val mine = ChatMessage(
        id = "mine", type = "TEXT", createdAt = "2026-12-08T10:01:00.000Z",
        sender = ChatSender("An", memberId = "an"),
    )
    private val theirs = ChatMessage(
        id = "theirs", type = "TEXT", createdAt = "2026-12-08T10:00:00.000Z",
        sender = ChatSender("Bình", memberId = "binh"),
    )
    private val room = ChatRoomState(memberId = "an", canPin = true)

    @Test
    fun matchesSenderAndDeduplicatesRestAndSocketInEitherOrder() {
        val initial = ChatState(messages = listOf(theirs), room = room)
        val restMessage = mine.copy(isMine = true)
        val restFirst = initial.copy(messages = initial.messages.withMessage(restMessage))
            .applyEvent(ChatEvent.NewMessage(mine))
        val socketFirst = initial.applyEvent(ChatEvent.NewMessage(mine))
        assertEquals(listOf(restMessage, theirs), restFirst.messages)
        assertEquals(restFirst.messages, socketFirst.messages.withMessage(restMessage))
        assertTrue(socketFirst.messages.first().isMine)
    }

    @Test
    fun restCopyMarksASocketEchoAsMineAndKeepsItsRealtimeChanges() {
        // GET state failed, so the echo cannot tell this is the user's own message.
        val reaction = ChatReaction("binh", "👍")
        val echoed = ChatState(messages = listOf(theirs))
            .applyEvent(ChatEvent.NewMessage(mine))
            .applyEvent(ChatEvent.Reaction("room", mine.id, "binh", reaction))
        val sent = echoed.messages.withMessage(mine.copy(isMine = true), fromRest = true)
        assertEquals(listOf(mine.id, theirs.id), sent.map(ChatMessage::id))
        assertTrue(sent.first().isMine)
        assertEquals(listOf(reaction), sent.first().reactions)
    }

    @Test
    fun removingAReactionKeepsOtherMembersAndIgnoresAnOlderRead() {
        val an = ChatReaction("an", "👍")
        val binh = ChatReaction("binh", "👍")
        val currentRead = ChatReader("binh", "Bình", lastReadMessageId = mine.id, updatedAt = "2026-12-08T10:02:00.000Z")
        val olderRead = currentRead.copy(lastReadMessageId = theirs.id, updatedAt = "2026-12-08T10:01:00.000Z")
        val state = ChatState(messages = listOf(mine.copy(reactions = listOf(an, binh))), room = room)
            .applyEvent(ChatEvent.Reaction("room", mine.id, "an"))
            .applyEvent(ChatEvent.Read("room", currentRead))
            .applyEvent(ChatEvent.Read("room", olderRead))
        assertEquals(listOf(binh), state.messages.single().reactions)
        assertEquals(listOf(currentRead), state.room?.readers)
    }

    @Test
    fun expenseCreatedConvertsReceiptDraftMessageToExpenseCard() {
        val receiptMessage = ChatMessage(
            id = "m-receipt",
            type = "RECEIPT",
            createdAt = "2026-12-15T10:00:00.000Z",
            sender = ChatSender("An", memberId = "an"),
            attachments = listOf(ChatAttachment("f1")),
            receipt = ChatReceipt(
                id = "rc1",
                status = "DRAFT",
                total = 245_000L,
                store = "WinMart",
                fileId = "f1",
                senderMemberId = "an",
            ),
        )
        val expense = ChatExpense(id = "e1", title = "WinMart", amount = 245_000L, payerName = "An")
        val updated = ChatState(messages = listOf(receiptMessage, theirs), room = room)
            .applyEvent(
                ChatEvent.ExpenseCreated(
                    roomId = "room",
                    expenseId = "e1",
                    messageId = "m-receipt",
                    receiptId = "rc1",
                    expense = expense,
                ),
            )
        val converted = updated.messages.first()
        assertEquals("EXPENSE_CARD", converted.type)
        assertEquals(expense, converted.expense)
        assertNull(converted.receipt)
        assertEquals(listOf(ChatAttachment("f1")), converted.attachments)
    }
}
