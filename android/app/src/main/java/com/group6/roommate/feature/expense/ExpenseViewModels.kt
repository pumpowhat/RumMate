package com.group6.roommate.feature.expense

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.stay.RoomZone
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How a failed expense call reads to the user. */
internal fun expenseError(result: ApiResult<*>, days: Boolean = false): UiText = UiText(
    when {
        result is ApiResult.NetworkError -> R.string.expense_error_network
        result !is ApiResult.HttpError -> R.string.expense_error_generic
        result.statusCode == 403 -> R.string.expense_error_forbidden
        result.statusCode == 404 -> R.string.expense_error_not_found
        result.statusCode == 409 -> R.string.expense_error_member_left
        result.statusCode == 422 && days -> R.string.expense_split_nobody_present
        result.statusCode == 422 -> R.string.expense_split_rejected
        else -> R.string.expense_error_generic
    },
)

// ---------------------------------------------------------------------------------------------
// List

internal data class ExpenseListState(
    val items: List<ExpenseSummary>? = null,
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: ApiResult<*>? = null,
)

/** The "Chi tiêu" tab: the room's expenses, latest purchase first. */
@HiltViewModel
internal class ExpenseListViewModel @Inject constructor(private val expenses: ExpensesRepository) : ViewModel() {
    private val _state = MutableStateFlow(ExpenseListState())
    val state: StateFlow<ExpenseListState> = _state.asStateFlow()
    private var roomId: String? = null
    private var job: Job? = null

    /** Reloads the first page; called each time the tab is shown, so saved changes appear. */
    fun refresh(roomId: String) {
        this.roomId = roomId
        job?.cancel()
        _state.update { it.copy(loading = true, loadingMore = false, error = null) }
        job = viewModelScope.launch {
            val result = expenses.list(roomId)
            _state.update {
                when (result) {
                    is ApiResult.Success -> it.copy(loading = false, items = result.value.items, nextCursor = result.value.nextCursor)
                    else -> it.copy(loading = false, error = result)
                }
            }
        }
    }

    fun loadMore() {
        val room = roomId ?: return
        val snapshot = _state.value
        val cursor = snapshot.nextCursor ?: return
        if (snapshot.loading || snapshot.loadingMore) return
        _state.update { it.copy(loadingMore = true, error = null) }
        job = viewModelScope.launch {
            val result = expenses.list(room, cursor)
            _state.update {
                when (result) {
                    is ApiResult.Success -> it.copy(
                        loadingMore = false,
                        items = (it.items.orEmpty() + result.value.items).distinctBy(ExpenseSummary::id),
                        nextCursor = result.value.nextCursor,
                    )
                    else -> it.copy(loadingMore = false, error = result)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Create and edit

internal data class ExpenseFormState(
    val loading: Boolean = true,
    val loadError: ApiResult<*>? = null,
    val editing: Boolean = false,
    val amountFromMeter: Boolean = false,
    val members: List<ExpenseRoomMember> = emptyList(),
    val myMemberId: String? = null,
    val amountText: String = "",
    val title: String = "",
    val payerId: String? = null,
    val category: ExpenseCategory = ExpenseCategory.Food,
    val spentOn: LocalDate = LocalDate.now(RoomZone),
    val note: String = "",
    val draft: SplitDraft = SplitDraft(),
    /** The status line under the split: what to fix, or a summary once the server agrees. */
    val status: UiText? = null,
    /** The server preview matches what is on screen, so the expense can be saved. */
    val splitOk: Boolean = false,
    val previewing: Boolean = false,
    /** Each member's share (and days, for DAYS) from the last matching preview. */
    val shares: Map<String, PreviewShare> = emptyMap(),
    val saving: Boolean = false,
    val titleMissing: Boolean = false,
    val saveError: UiText? = null,
) {
    val amount: Long? get() = amountText.vndOrNull()
    val canSave: Boolean get() = splitOk && !saving && payerId != null
}

internal sealed interface ExpenseFormEvent {
    data class Saved(val expenseId: String, val created: Boolean) : ExpenseFormEvent
}

/** "Thêm khoản chi" and "Sửa khoản chi": the form, the split and its live server preview. */
@HiltViewModel
internal class ExpenseFormViewModel @Inject constructor(private val expenses: ExpensesRepository) : ViewModel() {
    private val _state = MutableStateFlow(ExpenseFormState())
    val state: StateFlow<ExpenseFormState> = _state.asStateFlow()
    private val _events = Channel<ExpenseFormEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var roomId: String? = null
    private var expenseId: String? = null
    private var previewJob: Job? = null

    /** Loads the members, and the expense when [expenseId] is set; later calls keep the form. */
    fun open(roomId: String, expenseId: String?) {
        if (this.roomId != null) return
        this.roomId = roomId
        this.expenseId = expenseId
        load()
    }

    fun load() {
        val room = roomId ?: return
        _state.update { it.copy(loading = true, loadError = null, editing = expenseId != null) }
        viewModelScope.launch {
            val roster = expenses.roster(room)
            if (roster !is ApiResult.Success) {
                _state.update { it.copy(loading = false, loadError = roster) }
                return@launch
            }
            val members = roster.value.members
            _state.update { it.copy(myMemberId = roster.value.myMemberId) }
            val id = expenseId
            if (id == null) {
                _state.update {
                    it.copy(
                        loading = false,
                        members = members,
                        payerId = roster.value.myMemberId ?: members.firstOrNull()?.id,
                        draft = it.draft.copy(included = members.map(ExpenseRoomMember::id).toSet()),
                    )
                }
            } else {
                when (val detail = expenses.get(room, id)) {
                    is ApiResult.Success -> _state.update { prefill(it.copy(loading = false, members = members), detail.value) }
                    else -> {
                        _state.update { it.copy(loading = false, loadError = detail) }
                        return@launch
                    }
                }
            }
            recheck()
        }
    }

    fun setAmount(text: String) {
        if (_state.value.amountFromMeter) return
        edit(split = true) { it.copy(amountText = text.filter(Char::isDigit).take(13)) }
    }

    fun setTitle(text: String) = edit { it.copy(title = text.take(120), titleMissing = false) }

    fun setPayer(memberId: String) = edit { it.copy(payerId = memberId) }

    fun setCategory(category: ExpenseCategory) = edit { it.copy(category = category) }

    fun setSpentOn(date: LocalDate) = edit { it.copy(spentOn = date) }

    fun setNote(text: String) = edit { it.copy(note = text.take(500)) }

    fun setMode(mode: SplitMode) = edit(split = true) { state ->
        val ids = state.members.map(ExpenseRoomMember::id)
        val sharing = ids.filter { it in state.draft.included }.ifEmpty { ids }
        val draft = state.draft
        state.copy(
            draft = when {
                mode == SplitMode.Percent && draft.percents.values.all(String::isBlank) ->
                    draft.copy(mode = mode, percents = evenSplit(100, sharing))
                mode == SplitMode.Fixed && draft.fixed.values.all(String::isBlank) ->
                    draft.copy(mode = mode, fixed = evenSplit(state.amount ?: 0, sharing))
                else -> draft.copy(mode = mode)
            },
        )
    }

    fun toggleMember(memberId: String) = edit(split = true) { state ->
        val included = state.draft.included
        state.copy(draft = state.draft.copy(included = if (memberId in included) included - memberId else included + memberId))
    }

    fun setPercent(memberId: String, text: String) = edit(split = true) {
        it.copy(draft = it.draft.copy(percents = it.draft.percents + (memberId to text.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(6))))
    }

    fun setFixed(memberId: String, text: String) = edit(split = true) {
        it.copy(draft = it.draft.copy(fixed = it.draft.fixed + (memberId to text.filter(Char::isDigit).take(13))))
    }

    /** The −/+ buttons of the design: 5 % or 10.000 ₫ a tap, never below 0 or above 100 %. */
    fun step(memberId: String, up: Boolean) = edit(split = true) { state ->
        val draft = state.draft
        when (draft.mode) {
            SplitMode.Percent -> {
                val now = draft.percents[memberId]?.replace(',', '.')?.toBigDecimalOrNull() ?: BigDecimal.ZERO
                val next = (now + BigDecimal(if (up) PERCENT_STEP else -PERCENT_STEP)).coerceIn(BigDecimal.ZERO, BigDecimal(100))
                state.copy(draft = draft.copy(percents = draft.percents + (memberId to next.stripTrailingZeros().toPlainString())))
            }
            SplitMode.Fixed -> {
                val now = draft.fixed[memberId]?.vndOrNull() ?: 0
                val next = (now + if (up) FIXED_STEP else -FIXED_STEP).coerceAtLeast(0)
                state.copy(draft = draft.copy(fixed = draft.fixed + (memberId to next.toString())))
            }
            else -> state
        }
    }

    /** Moves the DAYS range to the whole previous or next month. */
    fun shiftMonth(months: Long) = edit(split = true) { state ->
        val month = java.time.YearMonth.from(state.draft.stayFrom).plusMonths(months)
        state.copy(draft = state.draft.copy(stayFrom = month.atDay(1), stayTo = month.atEndOfMonth()))
    }

    fun save() {
        val room = roomId ?: return
        val state = _state.value
        if (state.saving) return
        val title = state.title.trim()
        if (title.isEmpty()) {
            _state.update { it.copy(titleMissing = true) }
            return
        }
        val check = checkSplit(state.amount, state.draft, state.members.map(ExpenseRoomMember::id))
        val payer = state.payerId
        if (check !is SplitCheck.Ready || !state.splitOk || payer == null) return
        val split = check.input
        val input = ExpenseInput(
            title = title,
            amount = split.amount,
            category = state.category,
            spentOn = state.spentOn.toString(),
            payerMemberId = payer,
            splitMode = split.splitMode,
            members = split.members,
            note = state.note.trim().ifEmpty { null },
            stayFrom = split.stayFrom,
            stayTo = split.stayTo,
        )
        _state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch {
            val id = expenseId
            val result = if (id == null) expenses.create(room, input) else expenses.update(room, id, input)
            when (result) {
                is ApiResult.Success -> {
                    _state.update { it.copy(saving = false) }
                    _events.send(ExpenseFormEvent.Saved(result.value.id, created = id == null))
                }
                else -> _state.update {
                    val error = if (result is ApiResult.HttpError && result.statusCode == 422 &&
                        result.error?.message == "A utility expense keeps the amount of its meter reading"
                    ) {
                        UiText(R.string.expense_amount_from_meter)
                    } else {
                        expenseError(result, days = split.splitMode == SplitMode.Days)
                    }
                    it.copy(saving = false, saveError = error)
                }
            }
        }
    }

    private fun edit(split: Boolean = false, change: (ExpenseFormState) -> ExpenseFormState) {
        if (_state.value.loading || _state.value.saving) return
        _state.update { change(it).copy(saveError = null) }
        if (split) recheck()
    }

    /** Checks the split on the device, then asks the server for the shares after a short pause. */
    private fun recheck() {
        val room = roomId ?: return
        previewJob?.cancel()
        val state = _state.value
        when (val check = checkSplit(state.amount, state.draft, state.members.map(ExpenseRoomMember::id))) {
            is SplitCheck.Invalid -> _state.update {
                it.copy(status = check.reason, splitOk = false, previewing = false, shares = emptyMap())
            }
            is SplitCheck.Ready -> {
                _state.update { it.copy(splitOk = false, previewing = true) }
                previewJob = viewModelScope.launch {
                    delay(PREVIEW_DEBOUNCE_MS)
                    val result = expenses.preview(room, check.input)
                    _state.update {
                        when (result) {
                            is ApiResult.Success -> it.copy(
                                previewing = false,
                                splitOk = true,
                                status = previewSummary(result.value),
                                shares = result.value.shares.associateBy(PreviewShare::memberId),
                            )
                            else -> it.copy(
                                previewing = false,
                                splitOk = false,
                                shares = emptyMap(),
                                status = expenseError(result, days = check.input.splitMode == SplitMode.Days),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun prefill(state: ExpenseFormState, expense: ExpenseDetail): ExpenseFormState {
        val ids = expense.splits.map(ExpenseSplit::memberId)
        val weights = expense.splits.associate { it.memberId to it.weight }
        val month = java.time.YearMonth.from(LocalDate.parse(expense.spentOn))
        return state.copy(
            amountText = expense.amount.toString(),
            amountFromMeter = expense.source == "UTILITY",
            title = expense.title,
            payerId = expense.payer.memberId,
            category = expense.category,
            spentOn = LocalDate.parse(expense.spentOn),
            note = expense.note.orEmpty(),
            draft = SplitDraft(
                mode = expense.splitMode,
                included = ids.toSet(),
                percents = if (expense.splitMode == SplitMode.Percent) {
                    weights.mapValues { (_, weight) -> weight?.let { BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }.orEmpty() }
                } else {
                    emptyMap()
                },
                fixed = if (expense.splitMode == SplitMode.Fixed) expense.splits.associate { it.memberId to it.share.toString() } else emptyMap(),
                stayFrom = expense.stayFrom?.let(LocalDate::parse) ?: month.atDay(1),
                stayTo = expense.stayTo?.let(LocalDate::parse) ?: month.atEndOfMonth(),
            ),
        )
    }

    private companion object {
        const val PREVIEW_DEBOUNCE_MS = 350L
        const val PERCENT_STEP = 5
        const val FIXED_STEP = 10_000L
    }
}

// ---------------------------------------------------------------------------------------------
// Detail

internal data class ExpenseDetailState(
    val loading: Boolean = true,
    val error: ApiResult<*>? = null,
    val expense: ExpenseDetail? = null,
    /** The recorder or the room owner may edit and delete (the server checks it again). */
    val canChange: Boolean = false,
    val deleting: Boolean = false,
    val deleteError: UiText? = null,
)

internal sealed interface ExpenseDetailEvent {
    data object Deleted : ExpenseDetailEvent
}

@HiltViewModel
internal class ExpenseDetailViewModel @Inject constructor(private val expenses: ExpensesRepository) : ViewModel() {
    private val _state = MutableStateFlow(ExpenseDetailState())
    val state: StateFlow<ExpenseDetailState> = _state.asStateFlow()
    private val _events = Channel<ExpenseDetailEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()
    private var roomId: String? = null
    private var expenseId: String? = null

    /** Loads (again) each time the screen is shown, so an edit made meanwhile appears. */
    fun refresh(roomId: String, expenseId: String) {
        this.roomId = roomId
        this.expenseId = expenseId
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val roster = expenses.roster(roomId)
            val detail = expenses.get(roomId, expenseId)
            _state.update { state ->
                when (detail) {
                    is ApiResult.Success -> {
                        val me = (roster as? ApiResult.Success)?.value?.me
                        state.copy(
                            loading = false,
                            expense = detail.value,
                            canChange = me != null && (me.id == detail.value.createdByMemberId || me.role == "OWNER"),
                        )
                    }
                    else -> state.copy(loading = false, error = detail)
                }
            }
        }
    }

    fun delete() {
        val room = roomId ?: return
        val id = expenseId ?: return
        if (_state.value.deleting) return
        _state.update { it.copy(deleting = true, deleteError = null) }
        viewModelScope.launch {
            val result = expenses.delete(room, id)
            _state.update { it.copy(deleting = false, deleteError = if (result is ApiResult.Success) null else expenseError(result)) }
            if (result is ApiResult.Success) _events.send(ExpenseDetailEvent.Deleted)
        }
    }
}
