package com.group6.roommate.feature.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.profile.ProfileRepository
import com.group6.roommate.feature.room.RoomMember
import com.group6.roommate.feature.room.RoomsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal const val REPORT_DETAIL_MAX = 1_000
internal const val LOCK_REASON_MAX = 500
private const val SEARCH_DELAY_MS = 350L

/** One list of the admin screen. [items] is null until the first page is there. */
internal data class AdminList<T>(
    val items: List<T>? = null,
    val nextCursor: String? = null,
    val loadingMore: Boolean = false,
    val error: UiText? = null,
)

internal data class AdminState(
    val stats: AdminStats? = null,
    val statsError: UiText? = null,
    val query: String = "",
    val users: AdminList<AdminUser> = AdminList(),
    val openOnly: Boolean = true,
    val reports: AdminList<ContentReport> = AdminList(),
    /** The account whose lock or unlock waits for a confirmation. */
    val account: AdminUser? = null,
    /** The report and the decision that wait for a confirmation. */
    val deciding: Pair<ContentReport, ReportDecision>? = null,
    val busy: Boolean = false,
    /** What the last action did, or why it failed. */
    val notice: UiText? = null,
    val failed: Boolean = false,
)

@HiltViewModel
internal class AdminViewModel @Inject constructor(private val repository: AdminRepository) : ViewModel() {
    private val mutable = MutableStateFlow(AdminState())
    val state: StateFlow<AdminState> = mutable.asStateFlow()
    private var statsJob: Job? = null
    private var usersJob: Job? = null
    private var reportsJob: Job? = null

    init {
        loadStats()
        loadUsers()
        loadReports()
    }

    fun loadStats() {
        statsJob?.cancel()
        statsJob = viewModelScope.launch {
            val result = repository.stats()
            mutable.update {
                if (result is ApiResult.Success) it.copy(stats = result.value, statsError = null)
                else it.copy(statsError = adminError(result))
            }
        }
    }

    fun search(query: String) {
        mutable.update { it.copy(query = query) }
        loadUsers(SEARCH_DELAY_MS)
    }

    fun loadUsers(waitMs: Long = 0) {
        usersJob?.cancel()
        usersJob = viewModelScope.launch {
            delay(waitMs)
            val result = repository.users(state.value.query)
            mutable.update {
                if (result is ApiResult.Success) {
                    it.copy(users = AdminList(result.value.items, result.value.nextCursor))
                } else {
                    it.copy(users = it.users.copy(loadingMore = false, error = adminError(result)))
                }
            }
        }
    }

    fun moreUsers() {
        val before = state.value
        val cursor = before.users.nextCursor ?: return
        if (before.users.loadingMore) return
        mutable.update { it.copy(users = it.users.copy(loadingMore = true, error = null)) }
        usersJob = viewModelScope.launch {
            val result = repository.users(before.query, cursor)
            mutable.update {
                val users = it.users
                if (result is ApiResult.Success) {
                    val items = (users.items.orEmpty() + result.value.items).distinctBy(AdminUser::id)
                    it.copy(users = AdminList(items, result.value.nextCursor))
                } else {
                    it.copy(users = users.copy(loadingMore = false, error = adminError(result)))
                }
            }
        }
    }

    fun showOpenOnly(openOnly: Boolean) {
        if (openOnly == state.value.openOnly) return
        mutable.update { it.copy(openOnly = openOnly, reports = AdminList()) }
        loadReports()
    }

    fun loadReports() {
        reportsJob?.cancel()
        reportsJob = viewModelScope.launch {
            val result = repository.reports(state.value.openOnly)
            mutable.update {
                if (result is ApiResult.Success) {
                    it.copy(reports = AdminList(result.value.items, result.value.nextCursor))
                } else {
                    it.copy(reports = it.reports.copy(loadingMore = false, error = adminError(result)))
                }
            }
        }
    }

    fun moreReports() {
        val before = state.value
        val cursor = before.reports.nextCursor ?: return
        if (before.reports.loadingMore) return
        mutable.update { it.copy(reports = it.reports.copy(loadingMore = true, error = null)) }
        reportsJob = viewModelScope.launch {
            val result = repository.reports(before.openOnly, cursor)
            mutable.update {
                val reports = it.reports
                if (result is ApiResult.Success) {
                    val items = (reports.items.orEmpty() + result.value.items).distinctBy(ContentReport::id)
                    it.copy(reports = AdminList(items, result.value.nextCursor))
                } else {
                    it.copy(reports = reports.copy(loadingMore = false, error = adminError(result)))
                }
            }
        }
    }

    fun clearNotice() = mutable.update { it.copy(notice = null) }

    fun askAccount(user: AdminUser) = mutable.update { it.copy(account = user, notice = null) }

    fun askDecision(report: ContentReport, decision: ReportDecision) =
        mutable.update { it.copy(deciding = report to decision, notice = null) }

    fun dismiss() = mutable.update { it.copy(account = null, deciding = null) }

    /** Locks the chosen account, or unlocks it when it is locked. */
    fun changeAccount(reason: String) {
        val user = state.value.account ?: return
        val locking = user.status == AccountStatus.Active
        act(
            done = UiText(if (locking) R.string.admin_locked_done else R.string.admin_unlocked_done, listOf(user.displayName)),
            conflict = R.string.admin_error_lock,
        ) {
            if (locking) repository.lock(user.id, reason) else repository.unlock(user.id)
        }
    }

    fun decide(note: String) {
        val (report, decision) = state.value.deciding ?: return
        act(done = UiText(R.string.admin_decided_done), conflict = R.string.admin_error_report) {
            repository.resolve(report.id, decision.copy(note = note.trim().ifEmpty { null }))
        }
    }

    private fun act(done: UiText, conflict: Int, call: suspend () -> ApiResult<*>) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, account = null, deciding = null, notice = null) }
        viewModelScope.launch {
            val result = call()
            val worked = result is ApiResult.Success
            mutable.update {
                it.copy(busy = false, failed = !worked, notice = if (worked) done else adminError(result, conflict))
            }
            // A lock shows up in all three tabs.
            loadStats()
            loadUsers()
            loadReports()
        }
    }
}

/** What a report is about, chosen before the form opens. */
internal data class ReportSubject(val type: ReportTarget, val id: String, val name: String)

internal data class ReportFormState(
    /** The room and its other members, for a report that does not start from some content. */
    val choices: List<ReportSubject> = emptyList(),
    val sending: Boolean = false,
    val sent: Boolean = false,
    val error: UiText? = null,
)

/** The report form any member can open. */
@HiltViewModel
internal class ReportFormViewModel @Inject constructor(
    private val repository: AdminRepository,
    private val rooms: RoomsRepository,
    private val profiles: ProfileRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(ReportFormState())
    val state: StateFlow<ReportFormState> = mutable.asStateFlow()

    /** Starts a new report; [pickFrom] also loads the members to choose from. */
    fun start(roomId: String, pickFrom: ReportSubject?) {
        mutable.value = ReportFormState(choices = listOfNotNull(pickFrom))
        if (pickFrom == null) return
        viewModelScope.launch {
            val me = (profiles.load() as? ApiResult.Success)?.value?.id
            val members = rooms.members(roomId)
            mutable.update {
                if (members is ApiResult.Success && me != null) {
                    it.copy(choices = listOf(pickFrom) + members.value.filter { m -> m.userId != me }.map(::subject))
                } else {
                    it.copy(error = UiText(R.string.report_members_failed))
                }
            }
        }
    }

    fun send(roomId: String, subject: ReportSubject, reason: ReportReason, detail: String) {
        if (state.value.sending) return
        mutable.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            val input = NewContentReport(subject.type, subject.id, roomId, reason, detail.trim().ifEmpty { null })
            val result = repository.report(input)
            mutable.update {
                if (result is ApiResult.Success) it.copy(sending = false, sent = true)
                else it.copy(sending = false, error = adminError(result, conflict = R.string.report_error_again))
            }
        }
    }

    private fun subject(member: RoomMember) = ReportSubject(ReportTarget.User, member.userId, member.displayName)
}
