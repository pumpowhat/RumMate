package com.group6.roommate.feature.issue

import android.content.ContentResolver
import android.net.Uri
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.InvalidChatPhoto
import com.group6.roommate.feature.chat.readChatPhoto
import com.group6.roommate.feature.expense.ExpenseRoster
import com.group6.roommate.feature.expense.ExpensesRepository
import com.group6.roommate.feature.expense.PREVIEW_DEBOUNCE_MS
import com.group6.roommate.feature.expense.PreviewShare
import com.group6.roommate.feature.expense.SPLIT_FIXED_STEP
import com.group6.roommate.feature.expense.SPLIT_PERCENT_STEP
import com.group6.roommate.feature.expense.SplitCheck
import com.group6.roommate.feature.expense.SplitDraft
import com.group6.roommate.feature.expense.SplitMode
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.expense.checkSplit
import com.group6.roommate.feature.expense.previewSummary
import com.group6.roommate.feature.expense.vndOrNull
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import java.time.YearMonth
import javax.inject.Inject
import kotlin.math.max
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class IssuesListState(
    val items: List<IssueSummary>? = null,
    val nextCursor: String? = null,
    val filter: IssueStatus? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    @param:StringRes val error: Int? = null,
)

@HiltViewModel
internal class IssuesListViewModel @Inject constructor(
    private val repository: IssuesRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(IssuesListState())
    val state = mutable.asStateFlow()
    private var roomId: String? = null
    private var loadJob: Job? = null

    fun open(roomId: String) {
        val changed = this.roomId != roomId
        this.roomId = roomId
        if (changed || mutable.value.items == null) refresh() else refresh(silent = true)
    }

    fun selectFilter(status: IssueStatus?) {
        if (mutable.value.filter == status) return
        mutable.update { it.copy(filter = status, items = null, nextCursor = null, error = null) }
        refresh()
    }

    fun refresh(silent: Boolean = false) {
        val room = roomId ?: return
        val filter = mutable.value.filter
        loadJob?.cancel()
        if (!silent) mutable.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            when (val result = repository.list(room, filter, cursor = null)) {
                is ApiResult.Success -> mutable.update {
                    it.copy(
                        items = result.value.items,
                        nextCursor = result.value.nextCursor,
                        loading = false,
                        error = null,
                    )
                }
                else -> mutable.update {
                    it.copy(loading = false, error = issueErrorMessage(result))
                }
            }
        }
    }

    fun loadMore() {
        val room = roomId ?: return
        val current = mutable.value
        val cursor = current.nextCursor ?: return
        if (current.loadingMore) return
        mutable.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            when (val result = repository.list(room, current.filter, cursor)) {
                is ApiResult.Success -> mutable.update { state ->
                    state.copy(
                        items = ((state.items ?: emptyList()) + result.value.items).distinctBy(IssueSummary::id),
                        nextCursor = result.value.nextCursor,
                        loadingMore = false,
                        error = null,
                    )
                }
                else -> mutable.update {
                    it.copy(loadingMore = false, error = issueErrorMessage(result))
                }
            }
        }
    }
}

internal data class NewIssueState(
    val submitting: Boolean = false,
    @param:StringRes val error: Int? = null,
)

@HiltViewModel
internal class NewIssueViewModel @Inject constructor(
    private val repository: IssuesRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(NewIssueState())
    val state = mutable.asStateFlow()

    fun clearError() {
        mutable.update { it.copy(error = null) }
    }

    fun submit(
        roomId: String,
        title: String,
        description: String,
        location: String,
        priority: IssuePriority,
        photoUris: List<String>,
        resolver: ContentResolver,
        onCreated: (String) -> Unit,
    ) {
        if (!canSubmitNewIssue(title, description, location) || mutable.value.submitting) return
        mutable.update { it.copy(submitting = true, error = null) }
        viewModelScope.launch {
            val uploadedIds = mutableListOf<String>()
            for (uriText in photoUris) {
                val uploaded = uploadPhoto(repository, roomId, resolver, uriText.toUri())
                if (uploaded == null) {
                    mutable.update { it.copy(submitting = false, error = R.string.issue_error_photo_upload) }
                    return@launch
                }
                uploadedIds += uploaded
            }
            when (
                val result = repository.create(
                    roomId,
                    CreateIssueInput(
                        title = title.trim(),
                        description = description.trim(),
                        location = location.trim(),
                        priority = priority,
                        photoFileIds = uploadedIds,
                    ),
                )
            ) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(submitting = false, error = null) }
                    onCreated(result.value.id)
                }
                else -> mutable.update {
                    it.copy(submitting = false, error = issueErrorMessage(result))
                }
            }
        }
    }
}

internal data class IssueExpenseFormState(
    val amountText: String = "",
    val payerMemberId: String? = null,
    val split: SplitDraft = SplitDraft(),
    val shares: Map<String, PreviewShare> = emptyMap(),
    val previewStatus: UiText? = null,
    val splitOk: Boolean = false,
    val previewing: Boolean = false,
)

internal data class IssueDetailState(
    val detail: IssueDetail? = null,
    val roster: ExpenseRoster? = null,
    val loading: Boolean = false,
    val busy: Boolean = false,
    @param:StringRes val error: Int? = null,
    @param:StringRes val actionError: Int? = null,
    val expenseForm: IssueExpenseFormState = IssueExpenseFormState(),
)

@HiltViewModel
internal class IssueDetailViewModel @Inject constructor(
    private val repository: IssuesRepository,
    private val expenses: ExpensesRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(IssueDetailState())
    val state = mutable.asStateFlow()
    private var roomId: String? = null
    private var issueId: String? = null
    private var previewJob: Job? = null

    fun open(roomId: String, issueId: String) {
        val changed = this.roomId != roomId || this.issueId != issueId
        this.roomId = roomId
        this.issueId = issueId
        if (changed || mutable.value.detail == null) {
            load(showSpinner = true)
        } else {
            load(showSpinner = false)
        }
        loadRoster(roomId)
    }

    fun clearActionError() {
        mutable.update { it.copy(actionError = null) }
    }

    fun refresh() = load(showSpinner = mutable.value.detail == null)

    private fun load(showSpinner: Boolean) {
        val room = roomId ?: return
        val id = issueId ?: return
        if (showSpinner) mutable.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val result = repository.get(room, id)) {
                is ApiResult.Success -> mutable.update {
                    it.copy(detail = result.value, loading = false, error = null)
                }
                else -> mutable.update {
                    it.copy(loading = false, error = issueErrorMessage(result))
                }
            }
        }
    }

    private fun loadRoster(roomId: String) {
        viewModelScope.launch {
            when (val result = expenses.roster(roomId)) {
                is ApiResult.Success -> mutable.update { it.copy(roster = result.value) }
                else -> Unit
            }
        }
    }

    fun patchPlan(
        assigneeMemberId: String?,
        scheduledRepairAt: String?,
        estimatedCost: Long?,
        onSaved: () -> Unit,
    ) {
        val room = roomId ?: return
        val id = issueId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, actionError = null) }
        viewModelScope.launch {
            when (
                val result = repository.patch(
                    room,
                    id,
                    PatchIssueInput(
                        assigneeMemberId = assigneeMemberId,
                        scheduledRepairAt = scheduledRepairAt,
                        estimatedCost = estimatedCost,
                    ),
                )
            ) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(detail = result.value, busy = false, actionError = null) }
                    onSaved()
                }
                else -> mutable.update {
                    it.copy(busy = false, actionError = issueErrorMessage(result))
                }
            }
        }
    }

    fun addUpdate(
        body: String,
        status: IssueStatus?,
        photoUris: List<String>,
        resolver: ContentResolver,
        onSaved: () -> Unit,
    ) {
        val room = roomId ?: return
        val id = issueId ?: return
        if (!canSubmitIssueUpdate(body, status, photoUris.size) || mutable.value.busy) return
        mutable.update { it.copy(busy = true, actionError = null) }
        viewModelScope.launch {
            val uploadedIds = mutableListOf<String>()
            for (uriText in photoUris) {
                val uploaded = uploadPhoto(repository, room, resolver, uriText.toUri())
                if (uploaded == null) {
                    mutable.update { it.copy(busy = false, actionError = R.string.issue_error_photo_upload) }
                    return@launch
                }
                uploadedIds += uploaded
            }
            when (
                val result = repository.addUpdate(
                    room,
                    id,
                    CreateIssueUpdateInput(
                        body = body.trim().ifEmpty { null },
                        status = status,
                        photoFileIds = uploadedIds.ifEmpty { null },
                    ),
                )
            ) {
                is ApiResult.Success -> {
                    mutable.update { it.copy(detail = result.value, busy = false, actionError = null) }
                    onSaved()
                }
                else -> mutable.update {
                    it.copy(busy = false, actionError = issueErrorMessage(result, IssueErrorContext.Update))
                }
            }
        }
    }

    fun markDoneQuickly() {
        val room = roomId ?: return
        val id = issueId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, actionError = null) }
        viewModelScope.launch {
            when (
                val result = repository.addUpdate(
                    room,
                    id,
                    CreateIssueUpdateInput(status = IssueStatus.Done),
                )
            ) {
                is ApiResult.Success -> mutable.update {
                    it.copy(detail = result.value, busy = false, actionError = null)
                }
                else -> mutable.update {
                    it.copy(busy = false, actionError = issueErrorMessage(result, IssueErrorContext.Update))
                }
            }
        }
    }

    fun prepareExpenseForm() {
        val current = mutable.value
        val roster = current.roster
        val members = roster?.members.orEmpty()
        val initialAmount = current.detail?.estimatedCost?.takeIf { it > 0 }?.toString().orEmpty()
        val initialPayer = roster?.myMemberId ?: members.firstOrNull()?.id
        val initialDraft = SplitDraft(
            mode = SplitMode.Equal,
            included = members.map { it.id }.toSet(),
        )
        mutable.update {
            it.copy(
                actionError = null,
                expenseForm = IssueExpenseFormState(
                    amountText = initialAmount,
                    payerMemberId = initialPayer,
                    split = initialDraft,
                ),
            )
        }
        recomputeSplitPreview()
    }

    fun updateExpenseAmount(value: String) {
        mutable.update { it.copy(expenseForm = it.expenseForm.copy(amountText = value)) }
        recomputeSplitPreview()
    }

    fun selectExpensePayer(memberId: String) {
        mutable.update { it.copy(expenseForm = it.expenseForm.copy(payerMemberId = memberId)) }
    }

    fun updateSplitMode(mode: SplitMode) {
        mutable.update { state ->
            val members = state.roster?.members.orEmpty()
            val prev = state.expenseForm.split
            val next = prev.copy(
                mode = mode,
                included = prev.included.ifEmpty { members.map { it.id }.toSet() },
            )
            state.copy(expenseForm = state.expenseForm.copy(split = next))
        }
        recomputeSplitPreview()
    }

    fun toggleSplitMember(memberId: String) {
        mutable.update { state ->
            val prev = state.expenseForm.split
            val nextIncluded = if (memberId in prev.included) prev.included - memberId else prev.included + memberId
            state.copy(expenseForm = state.expenseForm.copy(split = prev.copy(included = nextIncluded)))
        }
        recomputeSplitPreview()
    }

    fun updateSplitPercent(memberId: String, value: String) {
        mutable.update { state ->
            val prev = state.expenseForm.split
            state.copy(expenseForm = state.expenseForm.copy(split = prev.copy(percents = prev.percents + (memberId to value))))
        }
        recomputeSplitPreview()
    }

    fun updateSplitFixed(memberId: String, value: String) {
        mutable.update { state ->
            val prev = state.expenseForm.split
            state.copy(expenseForm = state.expenseForm.copy(split = prev.copy(fixed = prev.fixed + (memberId to value))))
        }
        recomputeSplitPreview()
    }

    fun stepSplitValue(memberId: String, up: Boolean) {
        val form = mutable.value.expenseForm
        val draft = form.split
        when (draft.mode) {
            SplitMode.Percent -> {
                val cur = draft.percents[memberId]?.trim()?.replace(',', '.')?.toDoubleOrNull()?.toInt() ?: 0
                val next = (cur + if (up) SPLIT_PERCENT_STEP else -SPLIT_PERCENT_STEP).coerceIn(0, 100)
                updateSplitPercent(memberId, next.toString())
            }
            SplitMode.Fixed -> {
                val cur = draft.fixed[memberId]?.vndOrNull() ?: 0L
                val next = max(0L, cur + if (up) SPLIT_FIXED_STEP else -SPLIT_FIXED_STEP)
                updateSplitFixed(memberId, next.toString())
            }
            else -> Unit
        }
    }

    fun shiftDaysMonth(delta: Long) {
        mutable.update { state ->
            val prev = state.expenseForm.split
            val month = YearMonth.from(prev.stayFrom).plusMonths(delta)
            state.copy(
                expenseForm = state.expenseForm.copy(
                    split = prev.copy(stayFrom = month.atDay(1), stayTo = month.atEndOfMonth()),
                ),
            )
        }
        recomputeSplitPreview()
    }

    private fun recomputeSplitPreview() {
        val room = roomId ?: return
        val state = mutable.value
        val members = state.roster?.members.orEmpty()
        val form = state.expenseForm
        val check = checkSplit(form.amountText.vndOrNull(), form.split, members.map { it.id })
        previewJob?.cancel()
        when (check) {
            is SplitCheck.Invalid -> mutable.update {
                it.copy(
                    expenseForm = it.expenseForm.copy(
                        shares = emptyMap(),
                        previewStatus = check.reason,
                        splitOk = false,
                        previewing = false,
                    ),
                )
            }
            is SplitCheck.Ready -> {
                mutable.update {
                    it.copy(
                        expenseForm = it.expenseForm.copy(
                            previewing = true,
                            splitOk = false,
                        ),
                    )
                }
                previewJob = viewModelScope.launch {
                    delay(PREVIEW_DEBOUNCE_MS)
                    when (val res = expenses.preview(room, check.input)) {
                        is ApiResult.Success -> mutable.update {
                            it.copy(
                                expenseForm = it.expenseForm.copy(
                                    shares = res.value.shares.associateBy(PreviewShare::memberId),
                                    previewStatus = previewSummary(res.value),
                                    splitOk = true,
                                    previewing = false,
                                ),
                            )
                        }
                        else -> mutable.update {
                            it.copy(
                                expenseForm = it.expenseForm.copy(
                                    shares = emptyMap(),
                                    previewStatus = UiText(issueErrorMessage(res)),
                                    splitOk = false,
                                    previewing = false,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    fun submitExpense(onCreated: (String) -> Unit) {
        val room = roomId ?: return
        val id = issueId ?: return
        val state = mutable.value
        if (state.busy) return
        val members = state.roster?.members.orEmpty()
        val form = state.expenseForm
        val check = checkSplit(form.amountText.vndOrNull(), form.split, members.map { it.id })
        if (check !is SplitCheck.Ready) return
        val input = check.input
        mutable.update { it.copy(busy = true, actionError = null) }
        viewModelScope.launch {
            when (
                val result = repository.createExpense(
                    room,
                    id,
                    CreateIssueExpenseInput(
                        amount = input.amount,
                        payerMemberId = form.payerMemberId,
                        splitMode = input.splitMode,
                        splits = input.members,
                        stayFrom = input.stayFrom,
                        stayTo = input.stayTo,
                    ),
                )
            ) {
                is ApiResult.Success -> {
                    val expense = result.value
                    mutable.update { current ->
                        current.copy(
                            busy = false,
                            actionError = null,
                            detail = current.detail?.copy(
                                repairExpenseId = expense.id,
                                repairExpense = IssueExpenseRef(
                                    id = expense.id,
                                    title = expense.title,
                                    amount = expense.amount,
                                    spentOn = expense.spentOn,
                                ),
                                canRecordExpense = false,
                            ),
                        )
                    }
                    onCreated(expense.id)
                }
                else -> mutable.update {
                    it.copy(busy = false, actionError = issueErrorMessage(result, IssueErrorContext.Expense))
                }
            }
        }
    }
}

private suspend fun uploadPhoto(
    repository: IssuesRepository,
    roomId: String,
    resolver: ContentResolver,
    uri: Uri,
): String? {
    val bytes = try {
        readChatPhoto(resolver, uri)
    } catch (_: InvalidChatPhoto) {
        return null
    } catch (_: IOException) {
        return null
    }
    return when (val result = repository.upload(roomId, bytes)) {
        is ApiResult.Success -> result.value?.id
        else -> null
    }
}
