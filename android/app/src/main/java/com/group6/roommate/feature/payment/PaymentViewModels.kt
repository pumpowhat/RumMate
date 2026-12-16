package com.group6.roommate.feature.payment

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.chat.readChatPhoto
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The message to show for a failed payment call. */
@StringRes
internal fun paymentError(result: ApiResult<*>): Int = when {
    result is ApiResult.NetworkError -> R.string.payment_error_network
    result is ApiResult.HttpError && result.statusCode == 403 -> R.string.payment_error_forbidden
    result is ApiResult.HttpError && result.statusCode == 404 -> R.string.payment_error_not_found
    result is ApiResult.HttpError && result.statusCode == 409 -> R.string.payment_error_resolved
    result is ApiResult.HttpError && result.statusCode == 422 -> R.string.payment_error_member_left
    else -> R.string.payment_error_generic
}

// ---------------------------------------------------------------------------------------------
// Pay a member: their bank account and VietQR, the amount and the transfer screenshot.

internal data class PayState(
    val payee: PayeeBankAccount? = null,
    /** The receiver has not added a bank account: no QR, the payer still sends proof. */
    val payeeMissing: Boolean = false,
    val loadingPayee: Boolean = true,
    /** Digits only, whole VND. */
    val amount: String = "",
    val note: String = "",
    val proof: Uri? = null,
    val proofFileId: String? = null,
    val uploading: Boolean = false,
    val sending: Boolean = false,
    val sent: Payment? = null,
    @get:StringRes val error: Int? = null,
) {
    val amountValue: Long get() = amount.toLongOrNull() ?: 0
    val canSend: Boolean get() = amountValue > 0 && proofFileId != null && !uploading && !sending && sent == null
}

@HiltViewModel
internal class PayViewModel @Inject constructor(
    private val repository: PaymentsRepository,
    @ApplicationContext private val context: Context,
    val imageLoader: ImageLoader,
) : ViewModel() {
    private val mutable = MutableStateFlow(PayState())
    val state: StateFlow<PayState> = mutable.asStateFlow()
    private var roomId: String? = null
    private var toMemberId: String? = null
    private var resendOf: String? = null

    fun open(roomId: String, toMemberId: String, amount: Long, resendOf: String?) {
        if (this.roomId != null) return
        this.roomId = roomId
        this.toMemberId = toMemberId
        this.resendOf = resendOf
        mutable.update { it.copy(amount = if (amount > 0) amount.toString() else "") }
        loadPayee()
    }

    fun loadPayee() {
        val room = roomId ?: return
        val member = toMemberId ?: return
        mutable.update { it.copy(loadingPayee = true, error = null) }
        viewModelScope.launch {
            val result = repository.payee(room, member)
            mutable.update {
                when {
                    result is ApiResult.Success -> it.copy(payee = result.value, payeeMissing = false, loadingPayee = false)
                    result is ApiResult.HttpError && result.statusCode == 404 ->
                        it.copy(payee = null, payeeMissing = true, loadingPayee = false)
                    else -> it.copy(loadingPayee = false, error = paymentError(result))
                }
            }
        }
    }

    /** The VietQR for the current amount; null until the receiver's account is known. */
    fun qrUrl(): String? {
        val room = roomId ?: return null
        val member = toMemberId ?: return null
        if (state.value.payee == null) return null
        return repository.vietQrUrl(room, member, state.value.amountValue.takeIf { it > 0 })
    }

    fun setAmount(text: String) {
        val digits = text.filter(Char::isDigit).trimStart('0').take(13)
        mutable.update { it.copy(amount = digits, error = null) }
    }

    fun setNote(text: String) = mutable.update { it.copy(note = text.take(500)) }

    fun pickProof(uri: Uri) {
        val room = roomId ?: return
        if (state.value.sending) return
        mutable.update { it.copy(proof = uri, proofFileId = null, uploading = true, error = null) }
        viewModelScope.launch {
            val bytes = try {
                readChatPhoto(context.contentResolver, uri)
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            val uploaded = bytes?.let { repository.uploadProof(room, it) }
            val id = (uploaded as? ApiResult.Success)?.value?.id
            mutable.update {
                if (it.proof != uri) it
                else if (id == null) it.copy(uploading = false, proof = null, error = R.string.payment_error_upload)
                else it.copy(uploading = false, proofFileId = id)
            }
        }
    }

    fun send() {
        val room = roomId ?: return
        val member = toMemberId ?: return
        val snapshot = state.value
        val proofId = snapshot.proofFileId ?: return
        if (!snapshot.canSend) return
        mutable.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            val result = repository.create(
                room,
                NewPayment(
                    toMemberId = member,
                    amount = snapshot.amountValue,
                    proofFileId = proofId,
                    note = snapshot.note.trim().ifEmpty { null },
                    resendOfPaymentId = resendOf,
                ),
            )
            mutable.update {
                if (result is ApiResult.Success) it.copy(sending = false, sent = result.value)
                else it.copy(sending = false, error = paymentError(result))
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Payments of the room: waiting for me, sent by me, or all.

internal data class PaymentsState(
    val box: PaymentBox = PaymentBox.Inbox,
    val items: List<Payment>? = null,
    val nextCursor: String? = null,
    val myMemberId: String? = null,
    val pendingForMe: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    @get:StringRes val error: Int? = null,
)

@HiltViewModel
internal class PaymentsViewModel @Inject constructor(
    private val repository: PaymentsRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
) : ViewModel() {
    private val mutable = MutableStateFlow(PaymentsState())
    val state: StateFlow<PaymentsState> = mutable.asStateFlow()
    private var roomId: String? = null
    private var job: Job? = null

    fun open(roomId: String) {
        if (this.roomId == roomId) return
        this.roomId = roomId
        refresh()
    }

    fun select(box: PaymentBox) {
        if (box == state.value.box) return
        mutable.update { it.copy(box = box, items = null, nextCursor = null) }
        refresh()
    }

    fun refresh(background: Boolean = false) {
        val room = roomId ?: return
        val box = state.value.box
        job?.cancel()
        mutable.update { it.copy(loading = !background, loadingMore = false, error = null) }
        job = viewModelScope.launch {
            val result = repository.list(room, box, status = if (box == PaymentBox.Inbox) PaymentStatus.Pending else null)
            mutable.update {
                if (result is ApiResult.Success) {
                    it.copy(
                        items = result.value.items,
                        nextCursor = result.value.nextCursor,
                        myMemberId = result.value.myMemberId,
                        pendingForMe = result.value.pendingForMe,
                        loading = false,
                    )
                } else {
                    it.copy(loading = false, error = paymentError(result))
                }
            }
        }
    }

    fun loadMore() {
        val room = roomId ?: return
        val snapshot = state.value
        val cursor = snapshot.nextCursor ?: return
        if (snapshot.loading || snapshot.loadingMore) return
        mutable.update { it.copy(loadingMore = true, error = null) }
        job = viewModelScope.launch {
            val status = if (snapshot.box == PaymentBox.Inbox) PaymentStatus.Pending else null
            val result = repository.list(room, snapshot.box, cursor, status)
            mutable.update {
                if (result is ApiResult.Success) {
                    it.copy(
                        items = (it.items.orEmpty() + result.value.items).distinctBy(Payment::id),
                        nextCursor = result.value.nextCursor,
                        loadingMore = false,
                    )
                } else {
                    it.copy(loadingMore = false, error = paymentError(result))
                }
            }
        }
    }

    /** Reloads when any payment of the room changes; reconnects with backoff while the screen is shown. */
    suspend fun listen(room: String) {
        val sessionId = tokens.current()?.id ?: return
        var retry = 1_000L
        while (true) {
            val session = tokens.current()?.takeIf { it.id == sessionId } ?: return
            var forbidden = false
            chat.events(room, session.accessToken).collect { event ->
                when (event) {
                    ChatEvent.Joined -> {
                        retry = 1_000L
                        refresh(background = true)
                    }
                    is ChatEvent.PaymentChanged -> refresh(background = true)
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            if (forbidden) return
            delay(retry)
            retry = (retry * 2).coerceAtMost(8_000L)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// One payment: the receiver confirms or rejects, the sender cancels or resends.

internal data class PaymentDetailState(
    val payment: Payment? = null,
    val proofUrl: String? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val rejecting: Boolean = false,
    @get:StringRes val error: Int? = null,
    @get:StringRes val done: Int? = null,
)

@HiltViewModel
internal class PaymentDetailViewModel @Inject constructor(
    private val repository: PaymentsRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(PaymentDetailState())
    val state: StateFlow<PaymentDetailState> = mutable.asStateFlow()
    private var paymentId: String? = null

    fun open(id: String) {
        if (paymentId == id) return
        paymentId = id
        load()
    }

    fun load() {
        val id = paymentId ?: return
        mutable.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val result = repository.get(id)
            if (result is ApiResult.Success) {
                show(result.value)
                val url = repository.proofUrl(result.value.proofFileId)
                mutable.update { it.copy(proofUrl = url) }
            } else {
                mutable.update { it.copy(loading = false, error = paymentError(result)) }
            }
        }
    }

    fun confirm() = act(R.string.payment_done_confirmed) { repository.confirm(it) }

    fun cancel() = act(R.string.payment_done_cancelled) { repository.cancel(it) }

    fun startReject(show: Boolean) = mutable.update { if (it.busy) it else it.copy(rejecting = show, error = null) }

    fun reject(reason: RejectReason, note: String) =
        act(R.string.payment_done_rejected) { repository.reject(it, reason, note) }

    fun clearDone() = mutable.update { it.copy(done = null) }

    private fun show(payment: Payment) = mutable.update { it.copy(payment = payment, loading = false) }

    private fun act(@StringRes done: Int, call: suspend (String) -> ApiResult<Payment>) {
        val id = paymentId ?: return
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val result = call(id)
            if (result is ApiResult.Success) {
                show(result.value)
                mutable.update { it.copy(busy = false, rejecting = false, done = done) }
            } else {
                mutable.update { it.copy(busy = false, error = paymentError(result)) }
                // Someone else may have resolved it; show what the server has now.
                if (result is ApiResult.HttpError && result.statusCode == 409) load()
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// My bank account, where roommates transfer money to me with VietQR.

internal data class BankAccountState(
    val banks: List<Bank> = emptyList(),
    val saved: BankAccount? = null,
    val bankBin: String? = null,
    val accountNumber: String = "",
    val accountName: String = "",
    val loading: Boolean = true,
    val busy: Boolean = false,
    @get:StringRes val error: Int? = null,
    @get:StringRes val done: Int? = null,
) {
    val valid: Boolean
        get() = bankBin != null && accountNumber.length in 4..19 && accountName.isNotBlank()
    val changed: Boolean
        get() = saved == null || saved.bankBin != bankBin || saved.accountNumber != accountNumber ||
            saved.accountName != accountName.trim()
}

@HiltViewModel
internal class BankAccountViewModel @Inject constructor(
    private val repository: PaymentsRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(BankAccountState())
    val state: StateFlow<BankAccountState> = mutable.asStateFlow()

    init {
        load()
    }

    fun load() {
        mutable.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val banks = repository.banks()
            val mine = repository.myBankAccount()
            mutable.update {
                if (banks is ApiResult.Success && mine is ApiResult.Success) {
                    val account = mine.value.account
                    it.copy(
                        banks = banks.value,
                        saved = account,
                        bankBin = account?.bankBin,
                        accountNumber = account?.accountNumber.orEmpty(),
                        accountName = account?.accountName.orEmpty(),
                        loading = false,
                    )
                } else {
                    it.copy(loading = false, error = paymentError(if (banks !is ApiResult.Success) banks else mine))
                }
            }
        }
    }

    fun setBank(bin: String) = mutable.update { it.copy(bankBin = bin, done = null) }

    fun setAccountNumber(text: String) =
        mutable.update { it.copy(accountNumber = text.filter(Char::isLetterOrDigit).take(19), done = null) }

    /** Banks print holder names in capitals without marks; we keep what the user types. */
    fun setAccountName(text: String) = mutable.update { it.copy(accountName = text.take(70), done = null) }

    fun save() {
        val snapshot = state.value
        val bin = snapshot.bankBin ?: return
        if (!snapshot.valid || snapshot.busy) return
        mutable.update { it.copy(busy = true, error = null, done = null) }
        viewModelScope.launch {
            val result = repository.saveBankAccount(
                BankAccountInput(bin, snapshot.accountNumber, snapshot.accountName.trim()),
            )
            mutable.update {
                if (result is ApiResult.Success) {
                    it.copy(busy = false, saved = result.value, accountName = result.value.accountName, done = R.string.bank_saved)
                } else {
                    it.copy(busy = false, error = paymentError(result))
                }
            }
        }
    }

    fun remove() {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, error = null, done = null) }
        viewModelScope.launch {
            val result = repository.removeBankAccount()
            mutable.update {
                if (result is ApiResult.Success) {
                    it.copy(busy = false, saved = null, bankBin = null, accountNumber = "", accountName = "", done = R.string.bank_removed)
                } else {
                    it.copy(busy = false, error = paymentError(result))
                }
            }
        }
    }
}
