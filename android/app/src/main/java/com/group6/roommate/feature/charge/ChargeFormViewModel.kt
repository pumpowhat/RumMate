package com.group6.roommate.feature.charge

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.ExpenseCategory
import com.group6.roommate.feature.expense.ExpenseRoomMember
import com.group6.roommate.feature.expense.ExpensesRepository
import com.group6.roommate.feature.expense.PREVIEW_DEBOUNCE_MS
import com.group6.roommate.feature.expense.PreviewShare
import com.group6.roommate.feature.expense.SplitCheck
import com.group6.roommate.feature.expense.SplitDraft
import com.group6.roommate.feature.expense.SplitMode
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.expense.checkSplit
import com.group6.roommate.feature.expense.previewSplitResult
import com.group6.roommate.feature.expense.stepped
import com.group6.roommate.feature.expense.vndOrNull
import com.group6.roommate.feature.expense.withFixed
import com.group6.roommate.feature.expense.withMode
import com.group6.roommate.feature.expense.withPercent
import com.group6.roommate.feature.expense.withToggledMember
import com.group6.roommate.feature.stay.RoomZone
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The server adds the period to it to title each expense. */
private const val MAX_NAME_LENGTH = 100
private const val DEFAULT_REMIND_DAYS = 3

internal data class ChargeFormState(
    val loading: Boolean = true,
    val loadError: UiText? = null,
    val editing: Boolean = false,
    val members: List<ExpenseRoomMember> = emptyList(),
    val myMemberId: String? = null,
    val name: String = "",
    val nameMissing: Boolean = false,
    val amountText: String = "",
    val category: ExpenseCategory = ExpenseCategory.Rent,
    val cycle: ChargeCycle = ChargeCycle.Monthly,
    val dueDay: Int = 5,
    val remindDaysBefore: Int = DEFAULT_REMIND_DAYS,
    val payerId: String? = null,
    val startsOn: LocalDate = LocalDate.now(RoomZone),
    val endsOn: LocalDate? = null,
    /** Follow the room: people who join later share the next periods too. */
    val allMembers: Boolean = true,
    val draft: SplitDraft = SplitDraft(),
    val status: UiText? = null,
    val splitOk: Boolean = false,
    val previewing: Boolean = false,
    val shares: Map<String, PreviewShare> = emptyMap(),
    val saving: Boolean = false,
    val saveError: UiText? = null,
) {
    val amount: Long? get() = amountText.vndOrNull()
    val memberIds: List<String> get() = members.map(ExpenseRoomMember::id)
    val datesOk: Boolean get() = endsOn == null || endsOn >= startsOn
    val canSave: Boolean get() = splitOk && datesOk && payerId != null && !saving

    /** PERCENT and FIXED name each member's part, so they cannot follow the room. */
    val canFollowRoom: Boolean get() = draft.mode == SplitMode.Equal || draft.mode == SplitMode.Days
}

/** The request for a complete form, or null while something is missing. */
internal fun ChargeFormState.toInput(): ChargeInput? {
    val split = (checkSplit(amount, draft, memberIds) as? SplitCheck.Ready)?.input ?: return null
    val everyone = allMembers && canFollowRoom
    return ChargeInput(
        name = name.trim().ifEmpty { return null },
        amount = split.amount,
        category = category,
        cycle = cycle,
        dueDay = dueDay,
        remindDaysBefore = remindDaysBefore,
        payerMemberId = payerId ?: return null,
        splitMode = split.splitMode,
        allMembers = everyone,
        members = if (everyone) emptyList() else split.members,
        startsOn = startsOn.toString(),
        endsOn = endsOn?.toString(),
    )
}

/** Fills the form from a saved charge; a payer who left has to be picked again. */
internal fun ChargeFormState.filledFrom(charge: RecurringCharge): ChargeFormState {
    val weights = charge.members.mapNotNull { m -> m.weight?.let { m.memberId to BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() } }.toMap()
    return copy(
        name = charge.name,
        amountText = charge.amount.toString(),
        category = charge.category,
        cycle = charge.cycle,
        dueDay = charge.dueDay,
        remindDaysBefore = charge.remindDaysBefore,
        payerId = charge.payer.memberId.takeIf { it in memberIds },
        startsOn = LocalDate.parse(charge.startsOn),
        endsOn = charge.endsOn?.let(LocalDate::parse),
        allMembers = charge.allMembers,
        draft = SplitDraft(
            mode = charge.splitMode,
            included = if (charge.allMembers) memberIds.toSet() else charge.members.map(ChargeMember::memberId).toSet(),
            percents = if (charge.splitMode == SplitMode.Percent) weights else emptyMap(),
            fixed = if (charge.splitMode == SplitMode.Fixed) weights else emptyMap(),
        ),
    )
}

internal data class ChargeFormEvent(@param:StringRes val message: Int)

/** "Thêm khoản thu" and "Sửa khoản thu". */
@HiltViewModel
internal class ChargeFormViewModel @Inject constructor(
    private val charges: ChargesRepository,
    private val expenses: ExpensesRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ChargeFormState())
    val state: StateFlow<ChargeFormState> = _state.asStateFlow()

    /** Sent once the charge is saved or ended, to leave the screen. */
    private val _done = Channel<ChargeFormEvent>(Channel.BUFFERED)
    val done = _done.receiveAsFlow()

    private var roomId: String? = null
    private var chargeId: String? = null
    private var previewJob: Job? = null

    /** Loads the members, and the charge when [chargeId] is set; later calls keep the form. */
    fun open(roomId: String, chargeId: String?) {
        if (this.roomId != null) return
        this.roomId = roomId
        this.chargeId = chargeId
        load()
    }

    fun load() {
        val room = roomId ?: return
        val id = chargeId
        _state.update { it.copy(loading = true, loadError = null, editing = id != null) }
        viewModelScope.launch {
            val (roster, list) = coroutineScope {
                val roster = async { expenses.roster(room) }
                val list = async { if (id == null) null else charges.list(room) }
                roster.await() to list.await()
            }
            if (roster !is ApiResult.Success) return@launch fail(chargeError(roster))
            if (list != null && list !is ApiResult.Success) return@launch fail(chargeError(list))
            val charge = (list as? ApiResult.Success)?.value?.items?.find { it.id == id }
            if (id != null && charge == null) return@launch fail(UiText(R.string.charge_error_not_found))
            _state.update {
                val members = roster.value.members
                val form = it.copy(
                    loading = false,
                    members = members,
                    myMemberId = roster.value.myMemberId,
                    payerId = roster.value.myMemberId,
                    draft = it.draft.copy(included = members.map(ExpenseRoomMember::id).toSet()),
                )
                if (charge == null) form else form.filledFrom(charge)
            }
            recheck()
        }
    }

    private fun fail(message: UiText) = _state.update { it.copy(loading = false, loadError = message) }

    fun setName(text: String) = edit { it.copy(name = text.take(MAX_NAME_LENGTH), nameMissing = false) }

    fun setAmount(text: String) = edit(split = true) { it.copy(amountText = text.filter(Char::isDigit).take(13)) }

    fun setCategory(category: ExpenseCategory) = edit { it.copy(category = category) }

    fun setCycle(cycle: ChargeCycle) = edit {
        // The 5th of the month and Friday are not the same day, so start again from a common one.
        if (cycle == it.cycle) it else it.copy(cycle = cycle, dueDay = if (cycle == ChargeCycle.Weekly) 1 else 5)
    }

    fun setDueDay(day: Int) = edit { it.copy(dueDay = day) }

    fun setRemindDays(days: Int) = edit { it.copy(remindDaysBefore = days) }

    fun setPayer(memberId: String) = edit { it.copy(payerId = memberId) }

    fun setStartsOn(date: LocalDate) = edit { it.copy(startsOn = date) }

    fun setEndsOn(date: LocalDate?) = edit { it.copy(endsOn = date) }

    fun setAllMembers(all: Boolean) = edit(split = true) {
        it.copy(allMembers = all, draft = if (all) it.draft.copy(included = it.memberIds.toSet()) else it.draft)
    }

    fun setMode(mode: SplitMode) = edit(split = true) { it.copy(draft = it.draft.withMode(mode, it.amount, it.memberIds)) }

    /** Leaving someone out means the split no longer follows the whole room. */
    fun toggleMember(memberId: String) = edit(split = true) {
        it.copy(allMembers = false, draft = it.draft.withToggledMember(memberId))
    }

    fun setPercent(memberId: String, text: String) = edit(split = true) { it.copy(draft = it.draft.withPercent(memberId, text)) }

    fun setFixed(memberId: String, text: String) = edit(split = true) { it.copy(draft = it.draft.withFixed(memberId, text)) }

    fun step(memberId: String, up: Boolean) = edit(split = true) { it.copy(draft = it.draft.stepped(memberId, up)) }

    fun save() {
        val room = roomId ?: return
        val state = _state.value
        if (state.name.isBlank()) {
            _state.update { it.copy(nameMissing = true) }
            return
        }
        if (!state.canSave) return
        val input = state.toInput() ?: return
        val id = chargeId
        submit(if (id == null) R.string.charge_saved else R.string.charge_updated) {
            if (id == null) charges.create(room, input) else charges.update(room, id, input)
        }
    }

    fun end() {
        val room = roomId ?: return
        val id = chargeId ?: return
        if (!_state.value.saving) submit(R.string.charge_ended_toast) { charges.end(room, id) }
    }

    private fun submit(@StringRes message: Int, call: suspend () -> ApiResult<RecurringCharge>) {
        _state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch {
            val result = call()
            _state.update { it.copy(saving = false, saveError = if (result is ApiResult.Success) null else chargeError(result)) }
            if (result is ApiResult.Success) _done.send(ChargeFormEvent(message))
        }
    }

    private fun edit(split: Boolean = false, change: (ChargeFormState) -> ChargeFormState) {
        if (_state.value.loading || _state.value.saving) return
        _state.update { change(it).copy(saveError = null) }
        if (split) recheck()
    }

    /** Checks the split on the device, then asks the server for the shares after a short pause. */
    private fun recheck() {
        val room = roomId ?: return
        previewJob?.cancel()
        val state = _state.value
        when (val check = checkSplit(state.amount, state.draft, state.memberIds)) {
            is SplitCheck.Invalid -> _state.update {
                it.copy(status = check.reason, splitOk = false, previewing = false, shares = emptyMap())
            }
            is SplitCheck.Ready -> {
                _state.update { it.copy(splitOk = false, previewing = true) }
                previewJob = viewModelScope.launch {
                    delay(PREVIEW_DEBOUNCE_MS)
                    val result = expenses.previewSplitResult(room, check.input)
                    // The preview counts this month, so it may find nobody at home for a charge that
                    // starts later. The server counts the days of each period when it is due.
                    val later = check.input.splitMode == SplitMode.Days && !result.splitOk
                    _state.update {
                        it.copy(
                            previewing = false,
                            splitOk = result.splitOk || later,
                            status = if (later) UiText(R.string.charge_days_later) else result.status,
                            shares = result.shares,
                        )
                    }
                }
            }
        }
    }
}
