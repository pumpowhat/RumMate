package com.group6.roommate.feature.room

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class MemberPermission(
    val key: String,
    @get:StringRes val title: Int,
    @get:StringRes val description: Int,
) {
    ExpenseCreate("expense.create", R.string.permission_expense_create, R.string.permission_expense_create_detail),
    PaymentApprove("payment.approve", R.string.permission_payment_approve, R.string.permission_payment_approve_detail),
    FundManage("fund.manage", R.string.permission_fund_manage, R.string.permission_fund_manage_detail),
    ChoreAssign("chore.assign", R.string.permission_chore_assign, R.string.permission_chore_assign_detail),
    InventoryManage("inventory.manage", R.string.permission_inventory_manage, R.string.permission_inventory_manage_detail),
    MemberApprove("member.approve", R.string.permission_member_approve, R.string.permission_member_approve_detail),
}

internal data class MemberPermissionHistory(
    val items: List<PermissionLog> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
)

internal data class MemberPermissionsState(
    val role: RoomRole? = null,
    val members: List<RoomMember> = emptyList(),
    val selectedId: String? = null,
    val loadError: ApiResult<Nothing>? = null,
    val loading: Boolean = true,
    val saving: Boolean = false,
    @get:StringRes val actionError: Int? = null,
    val actionRetryable: Boolean = false,
    val transferring: Boolean = false,
    val transferred: Boolean = false,
    val history: MemberPermissionHistory? = null,
) {
    val selected: RoomMember? get() = members.find { it.id == selectedId }
    val canEditSelection: Boolean get() = role == RoomRole.Owner && selected?.role == RoomRole.Member

    /** The role the rest of the room should assume: not the owner any more once a handover is under way. */
    val effectiveRole: RoomRole? get() = if (transferring) RoomRole.Member else role
}

@HiltViewModel
internal class MemberPermissionsViewModel @Inject constructor(private val rooms: RoomsRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(MemberPermissionsState())
    val state = mutableState.asStateFlow()
    private var loadJob: Job? = null
    private var historyJob: Job? = null
    private var openedRoom: String? = null
    /** The last toggle, removal or transfer that failed, replayed by "Thử lại". */
    private var failedAction: (() -> Unit)? = null

    /** Loads once per room, so a configuration change keeps the loaded state and open history. */
    fun open(roomId: String) {
        if (openedRoom == roomId) return
        openedRoom = roomId
        load(roomId)
    }

    fun retryAction() {
        val action = failedAction.takeIf { state.value.actionRetryable } ?: return
        failedAction = null
        action()
    }

    fun load(roomId: String) {
        if (state.value.saving || loadJob?.isActive == true) return
        historyJob?.cancel()
        mutableState.update { it.copy(loading = true, loadError = null, actionError = null, history = null) }
        loadJob = viewModelScope.launch {
            val roster = when (val result = rooms.members(roomId)) {
                is ApiResult.Success -> result.value
                is ApiResult.HttpError -> return@launch showLoadError(result)
                is ApiResult.NetworkError -> return@launch showLoadError(result)
            }
            val role = when (val result = rooms.list()) {
                is ApiResult.Success -> result.value.find { it.id == roomId }?.role
                is ApiResult.HttpError -> return@launch showLoadError(result)
                is ApiResult.NetworkError -> return@launch showLoadError(result)
            }
            if (role == null) return@launch showLoadError(ApiResult.HttpError(403, null))
            mutableState.update {
                it.copy(role = role, members = roster, selectedId = selection(roster, it.selectedId), loading = false)
            }
        }
    }

    private fun showLoadError(error: ApiResult<Nothing>) {
        mutableState.update { it.copy(loadError = error, loading = false) }
    }

    fun select(memberId: String) {
        if (state.value.saving || state.value.selectedId == memberId) return
        historyJob?.cancel()
        mutableState.update { it.copy(selectedId = memberId, actionError = null, history = null) }
    }

    fun setPermission(roomId: String, permission: MemberPermission, granted: Boolean) {
        val member = editableMember() ?: return
        if ((permission.key in member.permissions) == granted) return
        // Only keys this app knows go back: the server rejects the whole list for one it does not.
        val known = member.permissions.filter { key -> MemberPermission.entries.any { it.key == key } }
        val updated = if (granted) known + permission.key else known - permission.key
        mutableState.update {
            it.withPermissions(member.id, updated).copy(saving = true, actionError = null)
        }
        viewModelScope.launch {
            when (val result = rooms.updatePermissions(roomId, member.id, updated)) {
                is ApiResult.Success -> {
                    mutableState.update {
                        it.withPermissions(member.id, result.value.permissions).copy(saving = false)
                    }
                    if (state.value.history != null) fetchHistory(roomId, reset = true)
                }
                else -> {
                    failedAction = { setPermission(roomId, permission, granted) }
                    mutableState.update {
                        it.withPermissions(member.id, member.permissions)
                            .copy(saving = false, actionError = R.string.permission_update_failed, actionRetryable = true)
                    }
                }
            }
        }
    }

    fun remove(roomId: String, memberId: String) {
        val member = editableMember()?.takeIf { it.id == memberId } ?: return
        failedAction = null
        mutableState.update { it.copy(saving = true, actionError = null) }
        viewModelScope.launch {
            when (val result = rooms.removeMember(roomId, member.id)) {
                is ApiResult.Success -> {
                    historyJob?.cancel()
                    mutableState.update {
                        val members = it.members.filterNot { row -> row.id == member.id }
                        it.copy(members = members, selectedId = selection(members, null), history = null, saving = false)
                    }
                }
                else -> {
                    val error = removeError(result)
                    // Settling is done elsewhere, so only a generic failure is worth retrying here.
                    failedAction = if (error == R.string.permission_remove_failed) ({ remove(roomId, memberId) }) else null
                    mutableState.update { it.copy(saving = false, actionError = error, actionRetryable = failedAction != null) }
                }
            }
        }
    }

    fun transfer(roomId: String, memberId: String) {
        val member = editableMember()?.takeIf { it.id == memberId } ?: return
        mutableState.update { it.copy(saving = true, transferring = true, actionError = null) }
        viewModelScope.launch {
            when (val result = rooms.transferOwnership(roomId, member.id)) {
                is ApiResult.Success -> mutableState.update {
                    val members = it.members.map { row ->
                        row.copy(role = if (row.id == result.value.ownerMemberId) RoomRole.Owner else RoomRole.Member)
                    }
                    it.copy(role = RoomRole.Member, members = members, transferred = true, transferring = false, saving = false)
                }
                else -> {
                    failedAction = { transfer(roomId, memberId) }
                    mutableState.update {
                        it.copy(
                            saving = false,
                            transferring = false,
                            actionError = R.string.permission_transfer_failed,
                            actionRetryable = true,
                        )
                    }
                }
            }
        }
    }

    fun acknowledgeTransfer() {
        mutableState.update { it.copy(transferred = false) }
    }

    fun fetchHistory(roomId: String, reset: Boolean = false) {
        val current = state.value
        val member = current.selected ?: return
        if (current.saving || current.loading) return
        if (reset) historyJob?.cancel() else if (historyJob?.isActive == true) return
        val history = if (reset) MemberPermissionHistory() else current.history ?: MemberPermissionHistory()
        mutableState.update { it.copy(history = history.copy(loading = true, failed = false)) }
        historyJob = viewModelScope.launch {
            val result = rooms.permissionHistory(roomId, member.id, history.nextCursor)
            mutableState.update {
                if (it.selectedId != member.id) return@update it
                val next = when (result) {
                    is ApiResult.Success -> MemberPermissionHistory(
                        items = (history.items + result.value.items).distinctBy(PermissionLog::id),
                        nextCursor = result.value.nextCursor,
                    )
                    else -> history.copy(failed = true)
                }
                it.copy(history = next)
            }
        }
    }

    @StringRes
    private fun removeError(result: ApiResult<*>): Int {
        val message = (result as? ApiResult.HttpError)?.takeIf { it.statusCode == 409 }?.error?.message
        return when (message) {
            "Member must settle their balance first" -> R.string.permission_remove_unsettled
            "Member has pending payments" -> R.string.permission_remove_pending_payment
            else -> R.string.permission_remove_failed
        }
    }

    private fun editableMember(): RoomMember? {
        val current = state.value
        return current.selected?.takeIf {
            current.canEditSelection && !current.loading && !current.saving && current.loadError == null
        }
    }

    private fun selection(members: List<RoomMember>, selectedId: String?): String? =
        members.find { it.id == selectedId }?.id
            ?: members.firstOrNull { it.role == RoomRole.Member }?.id
            ?: members.firstOrNull()?.id

    private fun MemberPermissionsState.withPermissions(memberId: String, permissions: List<String>) =
        copy(members = members.map { if (it.id == memberId) it.copy(permissions = permissions) else it })
}
