package com.group6.roommate.feature.room

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmStatus
import com.group6.roommate.ui.components.StatusChip
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
internal fun RoomPicker(
    rooms: RoomsRepository?,
    onCreate: () -> Unit,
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
    Text(stringResource(R.string.room_picker_subtitle), color = RoomMateTheme.colors.textSecondary)
    Surface(
        onClick = onCreate,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Text("+", Modifier.padding(horizontal = 13.dp, vertical = 4.dp), style = MaterialTheme.typography.titleLarge)
            }
            Text(stringResource(R.string.room_create), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.room_create_owner),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    when (val current = result) {
        null -> RoomLoading()
        is ApiResult.Success -> {
            if (current.value.isEmpty()) {
                Text(stringResource(R.string.room_picker_empty), color = RoomMateTheme.colors.textSecondary)
            } else {
                Text(stringResource(R.string.room_picker_list), style = MaterialTheme.typography.titleMedium)
                RmListGroup {
                    current.value.forEachIndexed { index, room ->
                        RmListRow(
                            title = room.name,
                            subtitle = stringResource(R.string.room_member_count, room.memberCount, room.maxMembers),
                            leading = { RoomInitial(room.name) },
                            trailing = { if (room.role == RoomRole.Owner) StatusChip(RmStatus.Owner) },
                            onClick = { onChoose(room) },
                            showDivider = index < current.value.lastIndex,
                        )
                    }
                }
            }
        }
        else -> RoomFailure(current, onRetry = { refresh++ })
    }
}
