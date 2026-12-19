package com.group6.roommate.feature.room

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmStatus
import com.group6.roommate.ui.components.StatusChip
import com.group6.roommate.ui.theme.NeutralControlTint
import com.group6.roommate.ui.theme.RoomMateTheme
import com.group6.roommate.ui.theme.SwitchOnGreen
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun MemberPermissionsScreen(
    roomId: String,
    onRoleChanged: (RoomRole) -> Unit,
    onOwnershipTransferred: () -> Unit,
) {
    val model: MemberPermissionsViewModel = hiltViewModel()
    val state by model.state.collectAsState()
    val selected = state.selected
    var confirmation by rememberSaveable { mutableStateOf<MemberConfirmation?>(null) }

    LaunchedEffect(roomId) { model.open(roomId) }
    LaunchedEffect(state.effectiveRole, state.transferred) {
        state.effectiveRole?.let(onRoleChanged)
        if (state.transferred) {
            model.acknowledgeTransfer()
            onOwnershipTransferred()
        }
    }

    when {
        state.loading -> Box(Modifier.fillMaxSize().padding(16.dp)) { RoomLoading() }
        state.loadError != null -> Column(Modifier.fillMaxSize().padding(16.dp)) {
            RoomFailure(checkNotNull(state.loadError)) { model.load(roomId) }
        }
        selected == null -> Box(Modifier.fillMaxSize().padding(16.dp)) {
            Text(stringResource(R.string.permission_no_members))
        }
        else -> LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                MemberRoster(state.members, selected.id, enabled = !state.saving, onSelect = model::select)
            }
            item(selected.id) {
                PermissionHeading(stringResource(R.string.permission_of_member, selected.displayName))
                if (selected.role == RoomRole.Owner) {
                    RmListGroup { RmListRow(stringResource(R.string.permission_owner_all)) }
                } else {
                    PermissionToggles(
                        selected,
                        enabled = state.canEditSelection && !state.saving,
                        onToggle = { permission, granted -> model.setPermission(roomId, permission, granted) },
                    )
                    if (state.role == RoomRole.Member) {
                        Text(
                            stringResource(R.string.permission_read_only),
                            Modifier.padding(top = 8.dp),
                            color = RoomMateTheme.colors.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            if (state.canEditSelection) {
                item {
                    val primary = MaterialTheme.colorScheme.primary
                    val error = MaterialTheme.colorScheme.error
                    RmListGroup {
                        RmListRow(
                            stringResource(R.string.permission_transfer),
                            leading = {
                                Icon(painterResource(R.drawable.ic_crown), contentDescription = null, modifier = Modifier.size(20.dp), tint = primary)
                            },
                            onClick = if (state.saving) null else { { confirmation = MemberConfirmation.Transfer } },
                            titleColor = primary,
                            showDivider = true,
                        )
                        RmListRow(
                            stringResource(R.string.permission_remove),
                            leading = {
                                Icon(painterResource(R.drawable.ic_trash), contentDescription = null, modifier = Modifier.size(20.dp), tint = error)
                            },
                            onClick = if (state.saving) null else { { confirmation = MemberConfirmation.Remove } },
                            titleColor = error,
                        )
                    }
                }
            }
            if (state.saving) {
                item { Text(stringResource(R.string.permission_saving), style = MaterialTheme.typography.bodyMedium) }
            }
            state.actionError?.let { error ->
                item { PermissionFailure(error, onRetry = model::retryAction.takeIf { state.actionRetryable }) }
            }
            val history = state.history
            item {
                if (history == null) {
                    RmListGroup {
                        RmListRow(
                            stringResource(R.string.permission_history),
                            onClick = if (state.saving) null else { { model.fetchHistory(roomId) } },
                        )
                    }
                } else {
                    PermissionHeading(stringResource(R.string.permission_history_title))
                    if (history.items.isEmpty() && !history.loading && !history.failed) {
                        Text(stringResource(R.string.permission_history_empty), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (history != null) {
                if (history.items.isNotEmpty()) {
                    item(key = "history-group") {
                        RmListGroup {
                            history.items.forEachIndexed { index, log ->
                                PermissionHistoryRow(log, showDivider = index < history.items.lastIndex)
                            }
                        }
                    }
                }
                item {
                    when {
                        history.loading -> RoomLoading()
                        history.failed -> PermissionFailure(
                            R.string.permission_history_failed,
                            enabled = !state.saving,
                            onRetry = { model.fetchHistory(roomId) },
                        )
                        history.nextCursor != null -> TextButton(
                            onClick = { model.fetchHistory(roomId) },
                            enabled = !state.saving,
                        ) { Text(stringResource(R.string.permission_history_more)) }
                    }
                }
            }
        }
    }

    if (selected != null && state.canEditSelection && state.loadError == null && !state.loading && !state.saving) {
        confirmation?.let { action ->
            PermissionConfirmation(
                action,
                selected.displayName,
                onDismiss = { confirmation = null },
                onConfirm = {
                    confirmation = null
                    when (action) {
                        MemberConfirmation.Transfer -> model.transfer(roomId, selected.id)
                        MemberConfirmation.Remove -> model.remove(roomId, selected.id)
                    }
                },
            )
        }
    }
}

@Composable
private fun MemberRoster(
    members: List<RoomMember>,
    selectedId: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    RmListGroup {
        members.forEachIndexed { index, member ->
            val isSelected = member.id == selectedId
            val joined = remember(member.joinedAt) {
                runCatching { joinedDateFormat.format(Instant.parse(member.joinedAt)) }.getOrNull()
            }
            val background = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent
            RmListRow(
                title = member.displayName,
                modifier = Modifier.background(background).semantics { selected = isSelected },
                subtitle = joined?.let { stringResource(R.string.room_member_joined, it) },
                leading = { RoomInitial(member.displayName, member.avatarUrl) },
                trailing = {
                    if (member.role == RoomRole.Owner) {
                        StatusChip(RmStatus.Owner)
                    } else {
                        Surface(shape = CircleShape, color = RoomMateTheme.colors.controlFill) {
                            Text(
                                stringResource(R.string.permission_member_role),
                                Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                color = RoomMateTheme.colors.textSecondary,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                },
                onClick = if (enabled) { { onSelect(member.id) } } else null,
                showDivider = index < members.lastIndex,
            )
        }
    }
}

@Composable
private fun PermissionToggles(
    member: RoomMember,
    enabled: Boolean,
    onToggle: (MemberPermission, Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    RmListGroup {
        MemberPermission.entries.forEachIndexed { index, permission ->
            val checked = permission.key in member.permissions
            val (icon, tint) = when (permission) {
                MemberPermission.ExpenseCreate -> R.drawable.ic_receipt to colors.warning
                MemberPermission.PaymentApprove -> R.drawable.ic_check to colors.success
                MemberPermission.FundManage -> R.drawable.ic_coin to colors.accent
                MemberPermission.ChoreAssign -> R.drawable.ic_nav_chores to scheme.primary
                MemberPermission.InventoryManage -> R.drawable.ic_box to colors.textSecondary
                MemberPermission.MemberApprove -> R.drawable.ic_nav_members to scheme.primary
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .toggleable(checked, enabled, Role.Switch) { onToggle(permission, it) }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoomSettingIcon(icon, tint)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(permission.title), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(permission.description),
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = checked,
                    onCheckedChange = null,
                    enabled = enabled,
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = SwitchOnGreen,
                        checkedThumbColor = Color.White,
                        uncheckedTrackColor = NeutralControlTint,
                        uncheckedThumbColor = Color.White,
                        uncheckedBorderColor = Color.Transparent,
                    ),
                )
            }
            if (index < MemberPermission.entries.lastIndex) {
                HorizontalDivider(Modifier.padding(start = 52.dp), color = colors.separator, thickness = 0.5.dp)
            }
        }
    }
}

private enum class MemberConfirmation(
    @get:StringRes val action: Int,
    @get:StringRes val title: Int,
    @get:StringRes val message: Int,
) {
    Remove(R.string.permission_remove, R.string.permission_remove_title, R.string.permission_remove_confirmation),
    Transfer(R.string.permission_transfer, R.string.permission_transfer_title, R.string.permission_transfer_confirmation),
}

@Composable
private fun PermissionConfirmation(
    confirmation: MemberConfirmation,
    memberName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(confirmation.title, memberName)) },
        text = { Text(stringResource(confirmation.message, memberName)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    stringResource(confirmation.action),
                    color = if (confirmation == MemberConfirmation.Remove) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.room_cancel)) } },
    )
}

@Composable
private fun PermissionHeading(text: String) {
    Text(
        text,
        Modifier.padding(start = 4.dp, bottom = 6.dp).semantics { heading() },
        color = RoomMateTheme.colors.textSecondary,
        style = MaterialTheme.typography.labelLarge,
    )
}

@Composable
private fun PermissionFailure(@StringRes message: Int, enabled: Boolean = true, onRetry: (() -> Unit)?) {
    RmListGroup {
        RmListRow(stringResource(message), titleColor = MaterialTheme.colorScheme.error)
        if (onRetry != null) {
            TextButton(onClick = onRetry, enabled = enabled, modifier = Modifier.padding(start = 8.dp)) {
                Text(stringResource(R.string.room_retry))
            }
        }
    }
}

private val permissionLogDate = DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm").withZone(ZoneId.of("Asia/Ho_Chi_Minh"))

@Composable
private fun PermissionHistoryRow(log: PermissionLog, showDivider: Boolean) {
    val date = remember(log.createdAt) {
        runCatching { permissionLogDate.format(Instant.parse(log.createdAt)) }.getOrDefault(log.createdAt)
    }
    val labels = MemberPermission.entries.associate { it.key to stringResource(it.title) }
    val granted = (log.after - log.before.toSet()).joinToString(", ") { labels[it] ?: it }
    val revoked = (log.before - log.after.toSet()).joinToString(", ") { labels[it] ?: it }
    val changes = listOfNotNull(
        granted.takeIf(String::isNotEmpty)?.let { stringResource(R.string.permission_history_granted, it) },
        revoked.takeIf(String::isNotEmpty)?.let { stringResource(R.string.permission_history_revoked, it) },
    ).joinToString("\n")
    RmListRow(title = "${log.changedByDisplayName} · $date", subtitle = changes, showDivider = showDivider)
}
