package com.group6.roommate.feature.notification

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.room.RoomRole
import com.group6.roommate.feature.room.RoomsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
internal class NotificationRoomLinkViewModel @Inject constructor(
    val hub: PushHub,
    private val rooms: RoomsRepository,
) : ViewModel() {
    /** The user's room the notification is about, or null when they are no longer in it. */
    suspend fun room(roomId: String) =
        (rooms.list() as? ApiResult.Success)?.value?.firstOrNull { it.id == roomId }
}

/**
 * Opens the room of a tapped push when another room (or the room picker) is on screen; the
 * room shell then opens the screen the push is about. A push for a room the user has left is
 * dropped.
 */
@Composable
internal fun NotificationRoomLink(
    currentRoomId: String?,
    onOpenRoom: (id: String, name: String, owner: Boolean) -> Unit,
    model: NotificationRoomLinkViewModel = hiltViewModel(),
) {
    val target by model.hub.pendingTarget.collectAsState()
    LaunchedEffect(target, currentRoomId) {
        val tapped = target ?: return@LaunchedEffect
        if (tapped.roomId == currentRoomId) return@LaunchedEffect
        val room = model.room(tapped.roomId)
        if (room == null) model.hub.consume(tapped)
        else onOpenRoom(room.id, room.name, room.role == RoomRole.Owner)
    }
}
