package com.group6.roommate.feature.chore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal val VietnamZone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")

/** Longest gap between turns, in days, weeks or months (`interval` on the server). */
internal const val MAX_ROTATION_INTERVAL = 30

internal enum class RotationNotice { NoAccess, InvalidInput, InvalidMember, Missing, Failed }

internal data class RotationDraft(
    val source: ChoreRotation? = null,
    val title: String = "",
    val description: String = "",
    val priority: ChorePriority = ChorePriority.NORMAL,
    val cadence: RotationCadence = RotationCadence.WEEKLY,
    val interval: Int = 1,
    val startDate: LocalDate = LocalDate.now(VietnamZone),
    val dueTime: LocalTime = LocalTime.of(20, 0),
    val memberIds: List<String> = emptyList(),
) {
    val valid: Boolean get() = title.isNotBlank() && memberIds.isNotEmpty()

    fun toggleMember(memberId: String): RotationDraft = copy(
        memberIds = if (memberId in memberIds) memberIds - memberId else memberIds + memberId,
    )

    fun moveMemberUp(index: Int): RotationDraft {
        if (index <= 0 || index >= memberIds.size) return this
        val next = memberIds.toMutableList()
        val item = next.removeAt(index)
        next.add(index - 1, item)
        return copy(memberIds = next)
    }

    fun moveMemberDown(index: Int): RotationDraft {
        if (index < 0 || index >= memberIds.lastIndex) return this
        val next = memberIds.toMutableList()
        val item = next.removeAt(index)
        next.add(index + 1, item)
        return copy(memberIds = next)
    }

    fun formattedTime(): String = dueTime.format(timeFormatter)

    fun toInput(): RotationInput? {
        if (!valid) return null
        return RotationInput(
            title = title.trim(),
            description = description.trim().ifEmpty { null },
            priority = priority,
            cadence = cadence,
            interval = interval,
            startDate = startDate.toString(),
            dueTime = formattedTime(),
            memberIds = memberIds,
        )
    }

    companion object {
        private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        fun fromRotation(rotation: ChoreRotation): RotationDraft {
            val parsedTime = runCatching { LocalTime.parse(rotation.dueTime.take(5), timeFormatter) }
                .getOrElse { LocalTime.of(20, 0) }
            return RotationDraft(
                source = rotation,
                title = rotation.title,
                description = rotation.description.orEmpty(),
                priority = rotation.priority,
                cadence = rotation.cadence,
                interval = rotation.interval,
                startDate = LocalDate.parse(rotation.startDate),
                dueTime = parsedTime,
                memberIds = rotation.members.sortedBy(RotationMember::position).map(RotationMember::id),
            )
        }
    }
}

internal data class RotationsState(
    val rotations: List<ChoreRotation> = emptyList(),
    val roster: List<RosterEntry> = emptyList(),
    val canAssign: Boolean = false,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val loadFailed: Boolean = false,
    val draft: RotationDraft? = null,
    val confirmingDelete: Boolean = false,
    val busy: Boolean = false,
    val togglingId: String? = null,
    val notice: RotationNotice? = null,
)

@HiltViewModel
internal class RotationsViewModel @Inject constructor(
    private val repository: RotationsRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(RotationsState())
    val state = mutable.asStateFlow()
    private var roomId: String? = null
    private var loadJob: Job? = null

    fun open(room: String) {
        if (roomId == room) return
        loadJob?.cancel()
        roomId = room
        mutable.value = RotationsState()
        refresh()
    }

    fun refresh(background: Boolean = false) {
        val room = roomId ?: return
        loadJob?.cancel()
        mutable.update {
            it.copy(
                refreshing = !background && !it.loading,
                loadFailed = false,
            )
        }
        loadJob = viewModelScope.launch {
            val listDeferred = async { repository.list(room) }
            val rosterDeferred = async { repository.roster(room) }
            val listResult = listDeferred.await()
            val rosterResult = rosterDeferred.await()
            val listData = (listResult as? ApiResult.Success)?.value
            val rosterData = (rosterResult as? ApiResult.Success)?.value
            mutable.update { current ->
                if (listData == null || rosterData == null) {
                    val denied = (listResult as? ApiResult.HttpError)?.statusCode == 403 ||
                        (rosterResult as? ApiResult.HttpError)?.statusCode == 403
                    current.copy(
                        loading = false,
                        refreshing = false,
                        loadFailed = true,
                        canAssign = !denied && current.canAssign,
                        notice = if (denied) RotationNotice.NoAccess else current.notice,
                    )
                } else {
                    current.copy(
                        rotations = listData.items,
                        roster = rosterData,
                        canAssign = listData.canAssign,
                        loading = false,
                        refreshing = false,
                        loadFailed = false,
                    )
                }
            }
        }
    }

    fun edit(rotation: ChoreRotation?) {
        if (!mutable.value.canAssign) {
            mutable.update { it.copy(notice = RotationNotice.NoAccess) }
            return
        }
        val draft = rotation?.let(RotationDraft::fromRotation) ?: RotationDraft()
        mutable.update { it.copy(draft = draft, notice = null) }
    }

    fun change(update: (RotationDraft) -> RotationDraft) = mutable.update { current ->
        current.copy(draft = current.draft?.let(update), notice = null)
    }

    fun dismissEditor() {
        if (!mutable.value.busy) mutable.update { it.copy(draft = null, notice = null) }
    }

    fun save() {
        val room = roomId ?: return
        val draft = mutable.value.draft ?: return
        if (!draft.valid || mutable.value.busy) return
        mutable.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            try {
                val input = draft.toInput() ?: return@launch
                val result = if (draft.source == null) {
                    repository.create(room, input)
                } else {
                    repository.update(room, draft.source.id, input)
                }
                if (result is ApiResult.Success && result.value != null) {
                    mutable.update { it.copy(draft = null) }
                    refresh(background = true)
                } else {
                    handleFailure(result)
                }
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun confirmDelete(show: Boolean) {
        if (!mutable.value.busy) mutable.update { it.copy(confirmingDelete = show) }
    }

    /** Deletes the rotation open in the editor. */
    fun delete() {
        val room = roomId ?: return
        val rotation = mutable.value.draft?.source ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            try {
                val result = repository.delete(room, rotation.id)
                mutable.update { it.copy(confirmingDelete = false) }
                if (result is ApiResult.Success) {
                    mutable.update { it.copy(draft = null) }
                    refresh(background = true)
                } else {
                    handleFailure(result)
                }
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun toggle(rotation: ChoreRotation, enabled: Boolean) {
        val room = roomId ?: return
        if (!mutable.value.canAssign) {
            mutable.update { it.copy(notice = RotationNotice.NoAccess) }
            return
        }
        if (mutable.value.busy || mutable.value.togglingId != null) return
        mutable.update { it.copy(togglingId = rotation.id, notice = null) }
        viewModelScope.launch {
            try {
                val result = repository.toggle(room, rotation.id, enabled)
                if (result is ApiResult.Success && result.value != null) {
                    refresh(background = true)
                } else {
                    handleFailure(result)
                }
            } finally {
                mutable.update { it.copy(togglingId = null) }
            }
        }
    }

    fun clearNotice() = mutable.update { it.copy(notice = null) }

    private fun handleFailure(result: ApiResult<*>) {
        val code = (result as? ApiResult.HttpError)?.statusCode
        val notice = when (code) {
            403 -> RotationNotice.NoAccess
            400 -> RotationNotice.InvalidInput
            404 -> RotationNotice.Missing
            422 -> RotationNotice.InvalidMember
            else -> RotationNotice.Failed
        }
        mutable.update {
            it.copy(
                notice = notice,
                canAssign = it.canAssign && notice != RotationNotice.NoAccess,
            )
        }
        if (notice == RotationNotice.Missing || notice == RotationNotice.NoAccess) {
            refresh(background = true)
        }
    }
}
