package com.group6.roommate.feature.chore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatEvent
import com.group6.roommate.feature.chat.ChatRepository
import com.group6.roommate.feature.room.RoomMember
import com.group6.roommate.feature.room.RoomsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class ChoreNotice { NoAccess, Submitted, Rotation, Assignee, Deadline, Missing, Failed }

internal data class ChoreDraft(
    val source: Chore? = null,
    val title: String = "",
    val description: String = "",
    val date: LocalDate? = null,
    val time: LocalTime? = null,
    val priority: ChorePriority = ChorePriority.NORMAL,
    val assigneeId: String? = null,
    val deadlineChanged: Boolean = false,
) {
    val valid: Boolean get() = title.isNotBlank() && date != null && time != null

    /** A rotation fixes who does a turn; one nobody holds (its member left) can be given to someone. */
    val canPickAssignee: Boolean get() = source?.rotationId == null || source.assignee == null

    fun input(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): ChoreInput? {
        val day = date ?: return null
        val clock = time ?: return null
        val due = if (source == null || deadlineChanged) day.atTime(clock).atZone(zone).toInstant() else null
        if (title.isBlank() || due?.isAfter(now) == false) return null
        return ChoreInput(title.trim(), description.trim().ifEmpty { null }, priority, assigneeId, due?.toString())
    }
}

internal data class ChoresState(
    val filter: ChoreFilter = ChoreFilter(),
    val chores: List<Chore> = emptyList(),
    val stats: ChoreStats? = null,
    /** Grows with every chore event, so the roster reloads even when this list stays the same. */
    val revision: Int = 0,
    val members: List<RoomMember> = emptyList(),
    val memberLoadFailed: Boolean = false,
    val myMemberId: String? = null,
    val canAssign: Boolean = false,
    val next: String? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val fetchingMore: Boolean = false,
    val listFailed: Boolean = false,
    val viewed: Chore? = null,
    val draft: ChoreDraft? = null,
    val deleting: Chore? = null,
    val busy: Boolean = false,
    val notice: ChoreNotice? = null,
)

@HiltViewModel
internal class ChoresViewModel @Inject constructor(
    private val repository: ChoresRepository,
    private val submissions: ChoreSubmissionsRepository,
    private val rooms: RoomsRepository,
    private val chat: ChatRepository,
    private val tokens: TokenStore,
) : ViewModel() {
    private val mutable = MutableStateFlow(ChoresState())
    val state = mutable.asStateFlow()
    private var roomId: String? = null
    private var pageJob: Job? = null
    private var memberJob: Job? = null

    fun open(room: String) {
        if (roomId == room) {
            loadPage(background = true)
            loadStats()
            return
        }
        pageJob?.cancel()
        memberJob?.cancel()
        roomId = room
        mutable.value = ChoresState()
        refresh()
    }

    fun refresh() {
        loadMembers()
        loadPage()
        loadStats()
    }

    private fun loadStats() {
        val room = roomId ?: return
        viewModelScope.launch {
            val result = submissions.stats(room)
            val stats = (result as? ApiResult.Success)?.value
            if (stats != null) mutable.update { it.copy(stats = stats) }
        }
    }

    private fun loadMembers() {
        val room = roomId ?: return
        memberJob?.cancel()
        memberJob = viewModelScope.launch {
            when (val response = rooms.members(room)) {
                is ApiResult.Success -> mutable.update { it.copy(members = response.value, memberLoadFailed = false) }
                else -> mutable.update { it.copy(memberLoadFailed = true) }
            }
        }
    }

    fun filter(filter: ChoreFilter) {
        if (filter == mutable.value.filter) return
        pageJob?.cancel()
        mutable.update { it.copy(filter = filter, chores = emptyList(), next = null, loading = true) }
        loadPage()
    }

    fun more() {
        if (pageJob?.isActive == true) return
        val cursor = mutable.value.next ?: return
        loadPage(cursor)
    }

    private fun loadPage(cursor: String? = null, background: Boolean = false) {
        val room = roomId ?: return
        val filter = mutable.value.filter
        pageJob?.cancel()
        mutable.update {
            it.copy(
                refreshing = !background && cursor == null && !it.loading,
                fetchingMore = cursor != null,
                listFailed = false,
            )
        }
        pageJob = viewModelScope.launch {
            val response = repository.list(room, filter, cursor)
            val page = (response as? ApiResult.Success)?.value
            mutable.update { current ->
                if (page == null) {
                    val denied = response is ApiResult.HttpError && response.statusCode == 403
                    current.copy(
                        loading = false, refreshing = false, fetchingMore = false, listFailed = true,
                        chores = if (denied) emptyList() else current.chores,
                        next = if (denied) null else current.next,
                        canAssign = !denied && current.canAssign,
                        viewed = if (denied) null else current.viewed,
                    )
                } else {
                    val items = if (cursor == null) page.items else (current.chores + page.items).distinctBy(Chore::id)
                    current.copy(
                        chores = items, myMemberId = page.myMemberId, canAssign = page.canAssign,
                        next = page.nextCursor, loading = false, refreshing = false, fetchingMore = false,
                        viewed = items.firstOrNull { it.id == current.viewed?.id } ?: current.viewed,
                    )
                }
            }
        }
    }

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
                        loadMembers()
                        loadPage(background = true)
                        loadStats()
                    }
                    is ChatEvent.ChoreChanged -> {
                        mutable.update { it.copy(revision = it.revision + 1) }
                        loadPage(background = true)
                        loadStats()
                    }
                    is ChatEvent.Disconnected -> forbidden = event.forbidden
                    else -> Unit
                }
            }
            loadPage(background = true)
            if (forbidden) return
            delay(retry)
            retry = (retry * 2).coerceAtMost(8_000L)
        }
    }

    fun view(chore: Chore?) = mutable.update { it.copy(viewed = chore) }

    fun edit(chore: Chore?) {
        if (!mutable.value.canAssign || (chore != null && chore.status != ChoreStatus.TODO)) return
        val due = chore?.let { Instant.parse(it.dueAt).atZone(ZoneId.systemDefault()) }
        mutable.update {
            it.copy(viewed = null, notice = null, draft = ChoreDraft(
                source = chore,
                title = chore?.title.orEmpty(),
                description = chore?.description.orEmpty(),
                date = due?.toLocalDate(),
                time = due?.toLocalTime(),
                priority = chore?.priority ?: ChorePriority.NORMAL,
                assigneeId = chore?.assignee?.id,
            ))
        }
    }

    fun change(transform: (ChoreDraft) -> ChoreDraft) = mutable.update {
        if (it.busy) it else it.copy(draft = it.draft?.let(transform), notice = null)
    }

    fun dismissEditor() = mutable.update { if (it.busy) it else it.copy(draft = null, notice = null) }

    fun confirmDelete(chore: Chore?) = mutable.update {
        if (it.busy) it else it.copy(deleting = chore, viewed = if (chore != null) null else it.viewed)
    }

    fun save() {
        val draft = mutable.value.draft ?: return
        val input = draft.input()
        if (input == null) {
            if (draft.valid) mutable.update { it.copy(notice = ChoreNotice.Deadline) }
            return
        }
        mutate { room ->
            val result = repository.save(room, draft.source?.id, input)
            if (result is ApiResult.Success && result.value != null) {
                mutable.update { it.copy(draft = null) }
                loadPage()
            } else failure(result)
        }
    }

    fun delete() {
        val chore = mutable.value.deleting ?: return
        mutate { room ->
            val result = repository.delete(room, chore.id)
            if (result is ApiResult.Success) {
                mutable.update { it.copy(deleting = null, chores = it.chores.filterNot { item -> item.id == chore.id }) }
                loadPage()
            } else {
                mutable.update { it.copy(deleting = null) }
                failure(result)
            }
        }
    }

    fun clearNotice() = mutable.update { it.copy(notice = null) }

    private fun mutate(request: suspend (String) -> Unit) {
        val room = roomId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            try {
                request(room)
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }

    private fun failure(result: ApiResult<*>) {
        val error = result as? ApiResult.HttpError
        val notice = when (error?.statusCode) {
            403 -> ChoreNotice.NoAccess
            404 -> ChoreNotice.Missing
            409 -> if (error.error?.message == "Cannot reassign a rotated chore") ChoreNotice.Rotation else ChoreNotice.Submitted
            422 -> ChoreNotice.Assignee
            else -> ChoreNotice.Failed
        }
        mutable.update { it.copy(notice = notice, canAssign = it.canAssign && notice != ChoreNotice.NoAccess) }
        if (notice == ChoreNotice.Assignee) loadMembers()
        if (notice in setOf(ChoreNotice.Missing, ChoreNotice.Submitted, ChoreNotice.NoAccess)) loadPage(background = true)
    }
}
