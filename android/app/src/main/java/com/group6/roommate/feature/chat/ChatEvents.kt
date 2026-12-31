package com.group6.roommate.feature.chat

import io.socket.client.AckWithTimeout
import io.socket.client.IO
import io.socket.client.Socket
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import org.json.JSONObject

internal sealed interface ChatEvent {
    data object Joined : ChatEvent
    data class Disconnected(val refreshToken: Boolean = false, val forbidden: Boolean = false) : ChatEvent
    data class NewMessage(val message: ChatMessage) : ChatEvent

    @Serializable
    data class Reaction(
        val roomId: String,
        val messageId: String,
        val memberId: String,
        val reaction: ChatReaction? = null,
    ) : ChatEvent

    @Serializable
    data class Pin(
        val roomId: String,
        val messageId: String,
        val pin: ChatPin? = null,
        val pinnedMessage: PinnedChatMessage? = null,
    ) : ChatEvent

    @Serializable
    data class Read(val roomId: String, val reader: ChatReader) : ChatEvent

    @Serializable
    data class ChoreChanged(val roomId: String, val choreId: String) : ChatEvent

    @Serializable
    data class EventChanged(val roomId: String, val eventId: String) : ChatEvent

    @Serializable
    data class ShoppingChanged(val roomId: String, val itemId: String) : ChatEvent

    @Serializable
    data class InventoryChanged(val roomId: String, val itemId: String) : ChatEvent

    @Serializable
    data class AssetChanged(val roomId: String, val assetId: String, val loanId: String? = null) : ChatEvent

    @Serializable
    data class FundChanged(val roomId: String) : ChatEvent

    @Serializable
    data class DepositChanged(val roomId: String) : ChatEvent

    @Serializable
    data class PaymentChanged(val roomId: String, val paymentId: String) : ChatEvent

    /** A request that needs an approval changed, e.g. to leave the room. */
    @Serializable
    data class RequestChanged(val roomId: String, val kind: String, val requestId: String) : ChatEvent

    /** An administrator hid the message. */
    @Serializable
    data class MessageDeleted(val roomId: String, val messageId: String) : ChatEvent

    @Serializable
    data class PollUpdated(
        val roomId: String,
        val pollId: String,
        val status: String,
        val voterCount: Int,
    ) : ChatEvent

    /** Something was added to this user's notifications in the room; the tab badges reload. */
    @Serializable
    data class NotificationNew(val roomId: String, val category: String, val type: String) : ChatEvent

    @Serializable
    data class ExpenseCreated(
        val roomId: String,
        val expenseId: String,
        val messageId: String? = null,
        val receiptId: String? = null,
        val expense: ChatExpense? = null,
    ) : ChatEvent
}

/**
 * Adds [message] once. [fromRest] marks the server's reply to a send: it knows `isMine` even when a socket
 * echo arrived first without room state, while the echo may already carry newer realtime changes.
 */
internal fun List<ChatMessage>.withMessage(message: ChatMessage, fromRest: Boolean = false): List<ChatMessage> {
    if (any { it.id == message.id }) {
        return if (fromRest) map { if (it.id == message.id) it.copy(isMine = it.isMine || message.isMine) else it } else this
    }
    return (this + message).sortedWith(compareByDescending<ChatMessage> { it.createdAt }.thenByDescending { it.id })
}

internal fun ChatState.applyEvent(event: ChatEvent): ChatState = when (event) {
    is ChatEvent.NewMessage -> {
        val sender = event.message.sender?.memberId
        copy(messages = messages.withMessage(event.message.copy(isMine = sender != null && sender == room?.memberId)))
    }
    is ChatEvent.Reaction -> copy(messages = messages.map { message ->
        if (message.id != event.messageId) message
        else {
            val otherReactions = message.reactions.filterNot { it.memberId == event.memberId }
            message.copy(reactions = otherReactions + listOfNotNull(event.reaction))
        }
    })
    is ChatEvent.Pin -> copy(
        messages = messages.map { if (it.id == event.messageId) it.copy(pin = event.pin) else it },
        room = room?.copy(pinnedMessage = event.pinnedMessage),
    )
    is ChatEvent.MessageDeleted -> copy(
        messages = messages.filterNot { it.id == event.messageId },
        room = room?.let { if (it.pinnedMessage?.id == event.messageId) it.copy(pinnedMessage = null) else it },
    )
    is ChatEvent.Read -> {
        val previous = room?.readers?.find { it.memberId == event.reader.memberId }
        if (previous != null && previous.updatedAt > event.reader.updatedAt) this
        else copy(room = room?.copy(readers = room.readers.filterNot { it.memberId == event.reader.memberId } + event.reader))
    }
    is ChatEvent.PollUpdated -> copy(messages = messages.map { message ->
        val poll = message.poll
        if (poll?.id == event.pollId) message.copy(poll = poll.copy(voterCount = event.voterCount)) else message
    })
    is ChatEvent.ExpenseCreated -> {
        val expense = event.expense
        val messageId = event.messageId
        if (expense == null || messageId == null) this
        else copy(messages = messages.map { message ->
            if (message.id == messageId) {
                message.copy(type = "EXPENSE_CARD", expense = expense, receipt = null)
            } else {
                message
            }
        })
    }
    ChatEvent.Joined, is ChatEvent.Disconnected, is ChatEvent.ChoreChanged, is ChatEvent.EventChanged,
    is ChatEvent.ShoppingChanged, is ChatEvent.InventoryChanged, is ChatEvent.AssetChanged,
    is ChatEvent.FundChanged, is ChatEvent.DepositChanged, is ChatEvent.PaymentChanged,
    is ChatEvent.RequestChanged, is ChatEvent.NotificationNew -> this
}

internal fun chatEvents(url: HttpUrl, roomId: String, token: String, json: Json): Flow<ChatEvent> = callbackFlow {
    val options = IO.Options.builder()
        .setForceNew(true)
        .setReconnection(false)
        .setTimeout(8_000)
        .setAuth(mapOf("token" to token))
        .build()
    val socket = IO.socket(url.toUri(), options)
    fun disconnected(refreshToken: Boolean = false, forbidden: Boolean = false) {
        trySend(ChatEvent.Disconnected(refreshToken, forbidden))
        close()
    }
    fun event(name: String, decode: (String) -> ChatEvent?) {
        socket.on(name) { args ->
            val payload = args.firstOrNull() as? JSONObject ?: return@on
            val change = try {
                decode(payload.toString())
            } catch (_: SerializationException) {
                disconnected()
                null
            }
            if (change != null && trySend(change).isFailure) close()
        }
    }

    socket.on(Socket.EVENT_CONNECT) {
        val body = JSONObject().put("roomId", roomId)
        socket.emit("room:join", arrayOf<Any>(body), object : AckWithTimeout(5_000) {
            override fun onTimeout() = disconnected()

            override fun onSuccess(vararg args: Any?) {
                val ack = args.firstOrNull() as? JSONObject
                if (ack?.optBoolean("ok") == true) {
                    if (trySend(ChatEvent.Joined).isFailure) close()
                } else {
                    val error = ack?.optString("error")
                    disconnected(refreshToken = error == "Unauthorized", forbidden = error == "Not a member of this room")
                }
            }
        })
    }
    socket.on(Socket.EVENT_CONNECT_ERROR) { args ->
        val error = args.firstOrNull()
        val message = (error as? JSONObject)?.optString("message") ?: (error as? Throwable)?.message
        disconnected(refreshToken = message == "Unauthorized")
    }
    socket.on(Socket.EVENT_DISCONNECT) { args ->
        disconnected(refreshToken = args.firstOrNull() == "io server disconnect")
    }
    // The user left or was removed: the same as being turned away when joining.
    socket.on("room:removed") { args ->
        if ((args.firstOrNull() as? JSONObject)?.optString("roomId") == roomId) disconnected(forbidden = true)
    }
    event("message:new") {
        json.decodeFromString<ChatMessage>(it).takeIf { message -> message.roomId == roomId }?.let(ChatEvent::NewMessage)
    }
    event("message:reaction") { json.decodeFromString<ChatEvent.Reaction>(it).takeIf { it.roomId == roomId } }
    event("message:pin") { json.decodeFromString<ChatEvent.Pin>(it).takeIf { it.roomId == roomId } }
    event("message:read") { json.decodeFromString<ChatEvent.Read>(it).takeIf { it.roomId == roomId } }
    event("poll:updated") { json.decodeFromString<ChatEvent.PollUpdated>(it).takeIf { it.roomId == roomId } }
    event("expense:created") { json.decodeFromString<ChatEvent.ExpenseCreated>(it).takeIf { it.roomId == roomId } }
    event("chore:changed") { json.decodeFromString<ChatEvent.ChoreChanged>(it).takeIf { it.roomId == roomId } }
    event("event:changed") { json.decodeFromString<ChatEvent.EventChanged>(it).takeIf { it.roomId == roomId } }
    event("shopping:changed") { json.decodeFromString<ChatEvent.ShoppingChanged>(it).takeIf { it.roomId == roomId } }
    event("inventory:changed") { json.decodeFromString<ChatEvent.InventoryChanged>(it).takeIf { it.roomId == roomId } }
    event("asset:changed") { json.decodeFromString<ChatEvent.AssetChanged>(it).takeIf { it.roomId == roomId } }
    event("fund:changed") { json.decodeFromString<ChatEvent.FundChanged>(it).takeIf { it.roomId == roomId } }
    event("deposit:changed") { json.decodeFromString<ChatEvent.DepositChanged>(it).takeIf { it.roomId == roomId } }
    event("payment:status") { json.decodeFromString<ChatEvent.PaymentChanged>(it).takeIf { it.roomId == roomId } }
    event("message:deleted") { json.decodeFromString<ChatEvent.MessageDeleted>(it).takeIf { it.roomId == roomId } }
    event("request:status") { json.decodeFromString<ChatEvent.RequestChanged>(it).takeIf { it.roomId == roomId } }
    event("notification:new") { json.decodeFromString<ChatEvent.NotificationNew>(it).takeIf { it.roomId == roomId } }
    socket.connect()
    awaitClose {
        socket.off()
        socket.disconnect()
    }
}
