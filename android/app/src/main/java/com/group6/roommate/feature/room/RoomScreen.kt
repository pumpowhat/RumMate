package com.group6.roommate.feature.room

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.core.preferences.ThemeMode
import com.group6.roommate.feature.admin.ReportSheet
import com.group6.roommate.feature.admin.ReportSubject
import com.group6.roommate.feature.admin.ReportTarget
import com.group6.roommate.feature.leave.LeaveReviewsRow
import com.group6.roommate.feature.profile.ProfileViewModel
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmStatus
import com.group6.roommate.ui.components.StatusChip
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.navigation.RmRoutes
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.NeutralControlTint
import com.group6.roommate.ui.theme.RoomMateTheme
import com.group6.roommate.ui.theme.SettingIconGray
import com.group6.roommate.ui.theme.SwitchOnGreen
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
internal class RoomArchiveModel @Inject constructor(private val rooms: RoomsRepository) : ViewModel() {
    var saving by mutableStateOf(false)
        private set
    var result by mutableStateOf<ApiResult<Unit?>?>(null)
        private set

    fun archive(roomId: String) {
        if (saving) return
        saving = true
        result = null
        viewModelScope.launch {
            try {
                result = rooms.archive(roomId)
            } finally {
                saving = false
            }
        }
    }
}

@Composable
internal fun RoomScreen(
    rooms: RoomsRepository?,
    roomId: String,
    canManage: Boolean,
    onNameChanged: (String) -> Unit,
    onArchived: () -> Unit,
    open: (RmRoutes.Feature) -> Unit,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
) {
    var reporting by rememberSaveable(roomId) { mutableStateOf(false) }
    RoomPageColumn {
        if (rooms != null) {
            RoomManagement(rooms, roomId, canManage, onNameChanged, onArchived)
            Spacer(Modifier.height(16.dp))
            LeaveReviewsRow(roomId, onOpen = { open(RmRoutes.LeaveRequests) })
        }
        RoomSettings(themeMode, onThemeModeChange, onReport = { reporting = true }.takeIf { rooms != null }, open)
    }
    if (reporting) {
        ReportSheet(
            roomId = roomId,
            subject = ReportSubject(ReportTarget.Room, roomId, stringResource(R.string.report_whole_room)),
            onDismiss = { reporting = false },
            choose = true,
        )
    }
}

@Composable
private fun RoomSettings(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onReport: (() -> Unit)?,
    open: (RmRoutes.Feature) -> Unit,
) {
    val dark = themeMode.isDark(isSystemInDarkTheme())
    val explicitMode = if (dark) ThemeMode.Dark else ThemeMode.Light
    val colors = RoomMateTheme.colors
    val chevron: @Composable () -> Unit = {
        Icon(
            painterResource(R.drawable.ic_room_chevron),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = colors.textSecondary,
        )
    }
    RmListGroup {
        listOf(
            Triple(R.string.nav_invite, RmRoutes.Invite, R.drawable.ic_room_qr to colors.success),
            Triple(R.string.nav_member_permissions, RmRoutes.MemberPermissions, R.drawable.ic_shield to ButtonBlue),
            Triple(R.string.nav_stay_calendar, RmRoutes.StayCalendar, R.drawable.ic_calendar to colors.accent),
            Triple(R.string.nav_deposit, RmRoutes.Deposit, R.drawable.ic_coin to colors.warning),
        ).forEach { (label, route, badge) ->
            RmListRow(
                title = stringResource(label),
                leading = { RoomSettingIcon(badge.first, badge.second) },
                trailing = chevron,
                onClick = { open(route) },
                showDivider = true,
            )
        }
        // Turning "follow system" off keeps the theme currently on screen.
        RoomSwitchRow(R.drawable.ic_nav_sun, ButtonBlue, R.string.room_system_theme, themeMode == ThemeMode.System) {
            onThemeModeChange(if (it) ThemeMode.System else explicitMode)
        }
        RoomSwitchRow(R.drawable.ic_nav_moon, SettingIconGray, R.string.room_dark_theme, dark) {
            onThemeModeChange(if (it) ThemeMode.Dark else ThemeMode.Light)
        }
        if (onReport != null) {
            RmListRow(
                title = stringResource(R.string.report_action),
                leading = { RoomSettingIcon(R.drawable.ic_alert, colors.warning) },
                onClick = onReport,
                showDivider = true,
            )
        }
        val error = MaterialTheme.colorScheme.error
        RmListRow(
            title = stringResource(R.string.room_leave_action),
            titleColor = error,
            leading = { RoomSettingIcon(R.drawable.ic_room_leave, error) },
            onClick = { open(RmRoutes.LeaveRoom) },
        )
    }
}

@Composable
private fun RoomSwitchRow(
    @DrawableRes icon: Int,
    iconColor: Color,
    @StringRes label: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RoomSettingIcon(icon, iconColor)
        Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = SwitchOnGreen,
                checkedThumbColor = Color.White,
                uncheckedTrackColor = NeutralControlTint,
                uncheckedThumbColor = Color.White,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
    HorizontalDivider(Modifier.padding(start = 58.dp), color = RoomMateTheme.colors.separator, thickness = 0.5.dp)
}

@Composable
internal fun RoomSettingIcon(@DrawableRes icon: Int, background: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = background, contentColor = Color.White) {
        Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(17.dp))
        }
    }
}

internal val joinedDateFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    .withZone(ZoneId.of("Asia/Ho_Chi_Minh"))

@Composable
private fun RoomManagement(
    rooms: RoomsRepository,
    roomId: String,
    canManage: Boolean,
    onNameChanged: (String) -> Unit,
    onArchived: () -> Unit,
) {
    val archive: RoomArchiveModel = hiltViewModel()
    val profileModel: ProfileViewModel = hiltViewModel()
    val profile by profileModel.profile.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val profileVersion = profile?.let { it.displayName to it.avatarUrl }
    val current by produceState<ApiResult<RoomOverview>?>(null, rooms, roomId, refresh, profileVersion) {
        value = null
        value = rooms.overview(roomId)
    }
    val archiveResult = archive.result

    LaunchedEffect(archiveResult) {
        if (archiveResult is ApiResult.Success) onArchived()
    }

    when (val result = current) {
        null -> RoomLoading()
        is ApiResult.Success -> {
            val overview = result.value
            val room = overview.room
            LaunchedEffect(room.name) { onNameChanged(room.name) }
            if (editing) {
                Column(
                    Modifier.padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        stringResource(R.string.room_edit),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.displaySmall,
                    )
                    RoomEditor(room, onCancel = { editing = false }) { saved ->
                        editing = false
                        onNameChanged(saved.name)
                        refresh++
                    }
                }
            } else {
                RoomOverviewCard(overview)
                if (canManage) {
                    Spacer(Modifier.height(12.dp))
                    RoomOwnerActions(
                        editing = { editing = true },
                        confirmArchive = { confirming = true },
                        archive = archive,
                    )
                }
                if (archiveResult is ApiResult.HttpError || archiveResult is ApiResult.NetworkError) {
                    RoomError(archiveResult, fallback = R.string.room_archive_failed)
                }
            }
        }
        else -> RoomFailure(result, onRetry = { refresh++ })
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.room_archive)) },
            text = { Text(stringResource(R.string.room_archive_confirmation)) },
            confirmButton = {
                RmButton(
                    stringResource(R.string.room_archive),
                    onClick = {
                        confirming = false
                        archive.archive(roomId)
                    },
                    variant = RmButtonVariant.Destructive,
                )
            },
            dismissButton = {
                RmButton(
                    stringResource(R.string.room_cancel),
                    onClick = { confirming = false },
                    variant = RmButtonVariant.Link,
                )
            },
        )
    }
}

@Composable
private fun RoomOverviewCard(overview: RoomOverview) {
    val (room, members) = overview
    if (!room.address.isNullOrBlank()) {
        RmCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.room_address), style = MaterialTheme.typography.labelMedium)
            Text(room.address, style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(Modifier.height(16.dp))
    }
    Text(
        stringResource(R.string.room_member_heading, room.memberCount, room.maxMembers),
        modifier = Modifier.semantics { heading() },
        color = RoomMateTheme.colors.textSecondary,
        style = MaterialTheme.typography.labelLarge,
    )
    Spacer(Modifier.height(8.dp))
    RmListGroup {
        members.forEachIndexed { index, member ->
            val joinedDate = remember(member.joinedAt) {
                runCatching { joinedDateFormat.format(Instant.parse(member.joinedAt)) }.getOrNull()
            }
            RmListRow(
                title = member.displayName,
                subtitle = joinedDate?.let { stringResource(R.string.room_member_joined, it) },
                leading = { RoomInitial(member.displayName, member.avatarUrl) },
                trailing = { if (member.role == RoomRole.Owner) StatusChip(RmStatus.Owner) },
                showDivider = index < members.lastIndex,
            )
        }
    }
}

@Composable
private fun RoomOwnerActions(editing: () -> Unit, confirmArchive: () -> Unit, archive: RoomArchiveModel) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RmButton(
            stringResource(R.string.room_edit),
            editing,
            modifier = Modifier.weight(1f),
            variant = RmButtonVariant.Secondary,
            enabled = !archive.saving,
        )
        RmButton(
            stringResource(R.string.room_archive),
            confirmArchive,
            modifier = Modifier.weight(1f),
            variant = RmButtonVariant.Destructive,
            loading = archive.saving,
        )
    }
}
