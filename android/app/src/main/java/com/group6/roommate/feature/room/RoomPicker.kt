package com.group6.roommate.feature.room

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
internal fun RoomPicker(
    rooms: RoomsRepository?,
    onCreate: () -> Unit,
    onJoin: () -> Unit,
    onChoose: (RoomSummary) -> Unit,
    onDemoRoom: (() -> Unit)?,
) {
    if (rooms == null) {
        Text(stringResource(R.string.room_sign_in), color = RoomMateTheme.colors.textSecondary)
        if (onDemoRoom != null) {
            RmListGroup {
                RmListRow(
                    title = stringResource(R.string.nav_demo_room),
                    subtitle = stringResource(R.string.room_demo_label),
                    onClick = onDemoRoom,
                )
            }
        }
        return
    }

    var refresh by remember { mutableIntStateOf(0) }
    val result by produceState<ApiResult<List<RoomSummary>>?>(null, rooms, refresh) {
        value = null
        value = rooms.list()
    }
    Text(
        stringResource(R.string.room_picker_subtitle),
        color = RoomMateTheme.colors.textSecondary,
        style = MaterialTheme.typography.bodyMedium,
    )
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RoomPickerAction(
            title = stringResource(R.string.room_create),
            subtitle = stringResource(R.string.room_create_owner),
            icon = R.drawable.ic_room_add,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            filled = true,
            onClick = onCreate,
        )
        RoomPickerAction(
            title = stringResource(R.string.room_scan_qr),
            subtitle = stringResource(R.string.room_invite_code),
            icon = R.drawable.ic_room_qr,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            filled = false,
            onClick = onJoin,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.room_picker_list),
            modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
            color = RoomMateTheme.colors.textSecondary,
            style = MaterialTheme.typography.titleSmall,
        )
        when (val current = result) {
            null -> RoomLoading()
            is ApiResult.Success -> {
                if (current.value.isEmpty()) {
                    Text(stringResource(R.string.room_picker_empty), color = RoomMateTheme.colors.textSecondary)
                } else {
                    RmListGroup {
                        current.value.forEachIndexed { index, room ->
                            RmListRow(
                                title = room.name,
                                subtitle = stringResource(R.string.room_member_count, room.memberCount),
                                leading = { RoomPickerIcon(R.drawable.ic_nav_home, compact = true) },
                                trailing = { RoomRowChevron() },
                                onClick = { onChoose(room) },
                                showDivider = index < current.value.lastIndex,
                            )
                        }
                    }
                }
            }
            else -> RoomFailure(current, onRetry = { refresh++ })
        }
        if (result is ApiResult.Success) {
            RmButton(
                stringResource(R.string.invite_refresh_rooms),
                { refresh++ },
                variant = RmButtonVariant.Link,
            )
        }
    }
}

@Composable
private fun RoomPickerAction(
    title: String,
    subtitle: String,
    @DrawableRes icon: Int,
    modifier: Modifier,
    filled: Boolean,
    onClick: () -> Unit,
) {
    Surface(onClick = onClick, modifier = modifier, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RoomPickerIcon(icon, filled = filled)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun RoomPickerIcon(@DrawableRes icon: Int, filled: Boolean = false, compact: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (filled) ButtonBlue else colors.primary.copy(alpha = 0.10f),
        contentColor = if (filled) Color.White else colors.primary,
    ) {
        Box(Modifier.size(if (compact) 36.dp else 40.dp), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(if (compact) 20.dp else 22.dp))
        }
    }
}

@Composable
private fun RoomRowChevron() {
    Icon(
        painterResource(R.drawable.ic_room_chevron),
        contentDescription = null,
        modifier = Modifier.size(18.dp),
        tint = RoomMateTheme.colors.textSecondary,
    )
}
