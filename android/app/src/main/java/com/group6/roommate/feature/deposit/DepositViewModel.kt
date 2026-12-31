package com.group6.roommate.feature.deposit

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.chat.readChatPhoto
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.fund.digitsOf
import com.group6.roommate.feature.payment.PaymentsRepository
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

/** F26: who put down how much for the room. */
@HiltViewModel
internal class DepositViewModel @Inject constructor(
    private val repository: DepositRepository,
    private val payments: PaymentsRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
    @ApplicationContext private val context: Context,
    /** Authenticated, for the VietQR. */
    val imageLoader: ImageLoader,
) : ViewModel() {
    private val mutable = MutableStateFlow(DepositState())
    val state: StateFlow<DepositState> = mutable.asStateFlow()
    private var roomId: String? = null
    private var job: Job? = null

    fun open(roomId: String) {
        if (this.roomId == roomId) return
        this.roomId = roomId
        mutable.value = DepositState()
        refresh()
    }

    /** Only the latest call may write the list. */
    fun refresh() {
        val room = roomId ?: return
        job?.cancel()
        job = viewModelScope.launch {
            val result = repository.deposits(room)
            if (result is ApiResult.Success) show(result.value)
            else mutable.update { it.copy(error = depositError(result)) }
        }
    }

    private fun show(page: RoomDeposits) {
        val before = (state.value.sheet as? DepositSheet.Member)?.member?.proofFileId
        mutable.update { it.withPage(page) }
        val member = (state.value.sheet as? DepositSheet.Member)?.member ?: return
        if (member.proofFileId != before) loadProof(member)
    }

    // --- Sheets ---

    fun editDefault() = mutable.update {
        val page = it.page ?: return@update it
        it.copy(sheet = DepositSheet.Default(digitsOf(page.defaultAmount.toString())), sheetError = null, done = null)
    }

    fun openMember(member: MemberDeposit) {
        if (state.value.busy) return
        mutable.update { it.copy(sheet = member.toSheet(), sheetError = null, done = null) }
        loadProof(member)
    }

    private fun loadProof(member: MemberDeposit) {
        val fileId = member.proofFileId ?: return
        viewModelScope.launch {
            val url = repository.proofUrl(fileId)
            mutable.update {
                val sheet = it.sheet as? DepositSheet.Member
                if (sheet?.member?.proofFileId != fileId) it
                else it.copy(sheet = sheet.copy(photoUrl = url, photoFailed = url == null))
            }
        }
    }

    fun startPaying() {
        val room = roomId ?: return
        val page = state.value.page ?: return
        val amount = page.mine?.amount ?: return
        val owner = page.owner ?: return
        if (!page.canPay) return
        mutable.update { it.copy(sheet = DepositSheet.Pay(amount, owner), sheetError = null, done = null) }
        viewModelScope.launch {
            val result = payments.payee(room, owner.memberId)
            editPay {
                when {
                    it.owner.memberId != owner.memberId -> it
                    result is ApiResult.Success -> it.copy(payee = result.value, loadingPayee = false)
                    else -> it.copy(
                        payeeMissing = result is ApiResult.HttpError && result.statusCode == 404,
                        loadingPayee = false,
                    )
                }
            }
            val missing = result is ApiResult.HttpError && result.statusCode == 404
            if (result !is ApiResult.Success && !missing) {
                mutable.update { if (it.sheet is DepositSheet.Pay) it.copy(sheetError = depositError(result)) else it }
            }
        }
    }

    /** The VietQR to the owner for exactly the deposit; null until their account is known. */
    fun qrUrl(sheet: DepositSheet.Pay): String? {
        val room = roomId ?: return null
        if (sheet.payee == null) return null
        return payments.vietQrUrl(room, sheet.owner.memberId, sheet.amount)
    }

    fun closeSheet() = mutable.update { if (it.busy) it else it.copy(sheet = null, sheetError = null) }

    fun setAmount(text: String) = mutable.update {
        val digits = digitsOf(text)
        when (val sheet = it.sheet) {
            is DepositSheet.Default -> it.copy(sheet = sheet.copy(amount = digits), sheetError = null)
            is DepositSheet.Member -> it.copy(sheet = sheet.copy(amount = digits), sheetError = null)
            else -> it
        }
    }

    fun setPaid(paid: Boolean) = mutable.update {
        val sheet = it.sheet as? DepositSheet.Member ?: return@update it
        it.copy(sheet = sheet.copy(paid = paid), sheetError = null)
    }

    fun pickProof(uri: Uri) {
        val room = roomId ?: return
        val photo = uri.toString()
        if (state.value.busy || state.value.sheet !is DepositSheet.Pay) return
        mutable.update { it.copy(sheetError = null) }
        editPay { it.copy(photo = photo, fileId = null, uploading = true) }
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
                val sheet = it.sheet as? DepositSheet.Pay
                when {
                    // The sheet was closed or another photo was picked meanwhile.
                    sheet?.photo != photo || !sheet.uploading -> it
                    id == null -> it.copy(
                        sheet = sheet.copy(photo = null, uploading = false),
                        sheetError = UiText(R.string.deposit_error_upload),
                    )
                    else -> it.copy(sheet = sheet.copy(fileId = id, uploading = false))
                }
            }
        }
    }

    private fun editPay(change: (DepositSheet.Pay) -> DepositSheet.Pay) = mutable.update {
        val sheet = it.sheet as? DepositSheet.Pay ?: return@update it
        it.copy(sheet = change(sheet))
    }

    // --- Actions ---

    fun saveDefault() {
        val sheet = state.value.sheet as? DepositSheet.Default ?: return
        perform(UiText(R.string.deposit_done_default)) { repository.setDefault(it, sheet.amount.toLongOrNull() ?: 0) }
    }

    fun saveMember() {
        val sheet = state.value.sheet as? DepositSheet.Member ?: return
        if (!sheet.canSave) return
        perform(UiText(R.string.deposit_done_member, listOf(sheet.member.displayName))) {
            repository.setForMember(it, sheet.member.memberId, sheet.amountValue, sheet.paid)
        }
    }

    fun confirm() {
        val member = (state.value.sheet as? DepositSheet.Member)?.member ?: return
        perform(UiText(R.string.deposit_done_confirmed, listOf(member.displayName))) { repository.confirm(it, member.memberId) }
    }

    fun reject(reason: String) {
        val member = (state.value.sheet as? DepositSheet.Member)?.member ?: return
        perform(UiText(R.string.deposit_done_rejected, listOf(member.displayName))) {
            repository.reject(it, member.memberId, reason)
        }
    }

    fun send() {
        val sheet = state.value.sheet as? DepositSheet.Pay ?: return
        val fileId = sheet.fileId ?: return
        if (!sheet.canSend) return
        perform(UiText(R.string.deposit_done_sent, listOf(sheet.owner.displayName))) { repository.submit(it, sheet.amount, fileId) }
    }

    fun withdraw() = perform(UiText(R.string.deposit_done_withdrawn)) { repository.withdraw(it) }

    /** Every action answers with the new list, so a success needs no reload. */
    private fun perform(done: UiText, call: suspend (roomId: String) -> ApiResult<RoomDeposits>) {
        val room = roomId ?: return
        if (state.value.busy) return
        job?.cancel()
        mutable.update { it.copy(busy = true, error = null, sheetError = null, done = null) }
        viewModelScope.launch {
            val result = call(room)
            if (result is ApiResult.Success) {
                job?.cancel()
                mutable.update { it.copy(busy = false, sheet = null).withPage(result.value).copy(done = done) }
                return@launch
            }
            mutable.update { it.copy(busy = false) }
            // Whatever was refused, the list on screen is stale; the reload clears an old error.
            if (result is ApiResult.HttpError) {
                refresh()
                job?.join()
            }
            val message = depositError(result)
            mutable.update { if (it.sheet == null) it.copy(error = message) else it.copy(sheetError = message) }
        }
    }

    /** Reloads when a deposit changes on another phone; reconnects with backoff while the screen is shown. */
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
                        refresh()
                    }
                    is ChatEvent.DepositChanged -> refresh()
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
