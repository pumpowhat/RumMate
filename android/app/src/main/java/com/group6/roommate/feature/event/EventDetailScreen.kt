package com.group6.roommate.feature.event

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
internal fun EventDetailScreen(
    roomId: String,
    eventId: String,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    model: EventDetailViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    var confirmDelete by rememberSaveable(eventId) { mutableStateOf(false) }

    LaunchedEffect(model, lifecycle, roomId, eventId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.open(roomId, eventId)
            model.listen(roomId, eventId)
        }
    }

    LaunchedEffect(state.gone) {
        if (state.gone) {
            Toast.makeText(context, R.string.event_gone, Toast.LENGTH_SHORT).show()
            onBack()
        }
    }

    val detail = state.detail

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            detail == null && state.loading -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            detail == null && state.error != null -> item(key = "error") {
                RmCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(state.error!!), color = MaterialTheme.colorScheme.error)
                        RmButton(
                            stringResource(R.string.event_retry),
                            onClick = model::refresh,
                            variant = RmButtonVariant.Text,
                        )
                    }
                }
            }
            detail != null -> {
                item(key = "hero") {
                    EventHeroCard(
                        detail = detail,
                        busy = state.busy,
                        actionError = state.actionError,
                        onToggleJoin = model::toggleJoin,
                    )
                }

                item(key = "participants-heading") {
                    Text(
                        text = stringResource(R.string.event_detail_participants_heading, detail.participants.size),
                        modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                item(key = "participants-list") {
                    if (detail.participants.isEmpty()) {
                        RmCard(Modifier.fillMaxWidth()) {
                            Text(
                                text = stringResource(R.string.event_detail_no_participants),
                                color = RoomMateTheme.colors.textSecondary,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    } else {
                        RmListGroup {
                            detail.participants.forEachIndexed { index, participant ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    MemberAvatar(
                                        name = participant.displayName,
                                        avatarUrl = participant.avatarUrl,
                                        size = 30.dp,
                                    )
                                    Text(
                                        text = participant.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                                if (index < detail.participants.lastIndex) {
                                    HorizontalDivider(
                                        Modifier.padding(start = 56.dp),
                                        color = RoomMateTheme.colors.separator,
                                        thickness = 0.5.dp,
                                    )
                                }
                            }
                        }
                    }
                }

                if (detail.canManage) {
                    item(key = "manage-actions") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RmButton(
                                text = stringResource(R.string.event_edit),
                                onClick = onEdit,
                                modifier = Modifier.weight(1f),
                                variant = RmButtonVariant.Secondary,
                                enabled = !state.busy,
                            )
                            RmButton(
                                text = stringResource(R.string.event_delete),
                                onClick = { confirmDelete = true },
                                modifier = Modifier.weight(1f),
                                variant = RmButtonVariant.Destructive,
                                enabled = !state.busy,
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete && detail?.canManage == true) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.event_delete_confirm_title)) },
            text = { Text(stringResource(R.string.event_delete_confirm_message)) },
            confirmButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = {
                        confirmDelete = false
                        model.delete(onDeleted = onBack)
                    },
                ) {
                    Text(
                        stringResource(R.string.event_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.event_form_cancel))
                }
            },
        )
    }
}

@Composable
private fun EventHeroCard(
    detail: EventDetail,
    busy: Boolean,
    actionError: Int?,
    onToggleJoin: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f

    RmCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(scheme.primary.copy(alpha = softAlpha), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_calendar),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = scheme.primary,
                    )
                }
                Text(
                    text = detail.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }

            HorizontalDivider(color = colors.separator, thickness = 0.5.dp)

            MetaRow(
                icon = R.drawable.ic_clock,
                label = stringResource(R.string.event_detail_time),
                value = formatEventDetailRange(detail.startsAt, detail.endsAt),
            )

            if (!detail.location.isNullOrBlank()) {
                MetaRow(
                    icon = R.drawable.ic_nav_home,
                    label = stringResource(R.string.event_detail_location),
                    value = detail.location,
                )
            }

            MetaRow(
                icon = R.drawable.ic_notification,
                label = stringResource(R.string.event_detail_reminder),
                value = reminderText(detail.remindBeforeMin),
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MemberAvatar(
                    name = detail.creator.displayName,
                    avatarUrl = detail.creator.avatarUrl,
                    size = 24.dp,
                )
                Column {
                    Text(
                        stringResource(R.string.event_detail_creator),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    Text(
                        detail.creator.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            if (!detail.description.isNullOrBlank()) {
                HorizontalDivider(color = colors.separator, thickness = 0.5.dp)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.event_detail_description),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    Text(
                        detail.description,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            actionError?.let { errorRes ->
                Text(
                    text = stringResource(errorRes),
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            RmButton(
                text = stringResource(if (detail.isJoined) R.string.event_joined else R.string.event_join),
                onClick = onToggleJoin,
                modifier = Modifier.fillMaxWidth(),
                variant = if (detail.isJoined) RmButtonVariant.Secondary else RmButtonVariant.Primary,
                loading = busy,
                leadingIcon = if (detail.isJoined) {
                    {
                        Icon(
                            painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else null,
            )
        }
    }
}

@Composable
private fun MetaRow(@DrawableRes icon: Int, label: String, value: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.padding(top = 2.dp).size(18.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = RoomMateTheme.colors.textSecondary,
            )
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun reminderText(minutes: Int?): String = when (val label = reminderLabelOf(minutes)) {
    ReminderLabel.None -> stringResource(R.string.event_remind_none)
    is ReminderLabel.Minutes -> stringResource(R.string.event_detail_reminder_minutes, label.value)
    is ReminderLabel.Hours -> stringResource(R.string.event_detail_reminder_hours, label.value)
    is ReminderLabel.Days -> stringResource(R.string.event_detail_reminder_days, label.value)
}
