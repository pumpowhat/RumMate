package com.group6.roommate.feature.profile

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.group6.roommate.BuildConfig
import com.group6.roommate.R
import com.group6.roommate.core.preferences.ThemeMode
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.components.resolveAvatarUrl
import com.group6.roommate.ui.navigation.ThemeControls
import com.group6.roommate.ui.theme.RoomMateTheme

/**
 * Profile (read from `GET /me`) and app settings: theme, the bank account used for VietQR,
 * app version and sign-out. Plain column content: the caller provides scrolling.
 */
@Composable
internal fun ProfileScreen(
    theme: ThemeControls,
    onEditProfile: () -> Unit,
    onBankAccount: () -> Unit,
    onAdmin: () -> Unit,
    model: ProfileViewModel = hiltViewModel(),
) {
    val profile by model.profile.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    var confirmLogout by rememberSaveable { mutableStateOf(false) }
    var verifying by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        ProfileHeader(
            profile = profile,
            state = state,
            onEditProfile = onEditProfile,
            onRetry = { model.load(force = true) },
        )

        if (profile?.emailVerified == false) {
            RmListGroup {
                LinkRow(
                    R.string.profile_verify_email,
                    R.string.profile_verify_email_hint,
                    R.drawable.ic_alert,
                    RoomMateTheme.colors.warning,
                    onClick = { verifying = true },
                )
            }
        }

        Section(stringResource(R.string.profile_section_appearance)) {
            val modes = listOf(ThemeMode.System, ThemeMode.Light, ThemeMode.Dark)
            RmSegmented(
                options = listOf(
                    stringResource(R.string.profile_theme_system),
                    stringResource(R.string.profile_theme_light),
                    stringResource(R.string.profile_theme_dark),
                ),
                selectedIndex = modes.indexOf(theme.mode.value),
                onSelect = { theme.setMode(modes[it]) },
            )
        }

        Section(stringResource(R.string.profile_section_payment)) {
            RmListGroup {
                LinkRow(
                    R.string.nav_bank_account,
                    R.string.profile_bank_account_hint,
                    R.drawable.ic_coin,
                    RoomMateTheme.colors.success,
                    onBankAccount,
                )
            }
        }

        if (profile?.isAdmin == true) {
            Section(stringResource(R.string.profile_admin)) {
                RmListGroup {
                    LinkRow(
                        R.string.nav_admin,
                        R.string.admin_entry_hint,
                        R.drawable.ic_shield,
                        MaterialTheme.colorScheme.primary,
                        onAdmin,
                    )
                }
            }
        }

        Section(stringResource(R.string.profile_section_app)) {
            RmListGroup {
                RmListRow(
                    title = stringResource(R.string.profile_version),
                    trailing = { Text(BuildConfig.VERSION_NAME, color = RoomMateTheme.colors.textSecondary) },
                )
            }
        }

        RmButton(
            stringResource(R.string.profile_logout),
            { confirmLogout = true },
            Modifier.fillMaxWidth(),
            variant = RmButtonVariant.Destructive,
            loading = state.loggingOut,
            enabled = !state.loggingOut,
        )
    }

    profile?.takeIf { verifying }?.let { VerifyEmailSheet(it.email, onClose = { verifying = false }) }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(stringResource(R.string.profile_logout_title)) },
            text = { Text(stringResource(R.string.profile_logout_message)) },
            confirmButton = {
                RmButton(
                    stringResource(R.string.profile_logout),
                    {
                        confirmLogout = false
                        model.logout()
                    },
                    variant = RmButtonVariant.Destructive,
                )
            },
            dismissButton = {
                RmButton(stringResource(R.string.profile_cancel), { confirmLogout = false }, variant = RmButtonVariant.Text)
            },
        )
    }
}

@Composable
private fun LinkRow(
    @StringRes title: Int,
    @StringRes hint: Int,
    @DrawableRes icon: Int,
    iconColor: Color,
    onClick: () -> Unit,
) {
    RmListRow(
        title = stringResource(title),
        subtitle = stringResource(hint),
        leading = {
            Box(
                Modifier.size(30.dp).background(iconColor, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
            }
        },
        onClick = onClick,
        trailing = {
            Icon(
                painterResource(R.drawable.ic_room_chevron),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = RoomMateTheme.colors.textSecondary,
            )
        },
    )
}

@Composable
private fun ProfileHeader(
    profile: Profile?,
    state: ProfileUiState,
    onEditProfile: () -> Unit,
    onRetry: () -> Unit,
) {
    RmCard(Modifier.fillMaxWidth()) {
        when {
            profile != null -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ProfileAvatar(profile.displayName, profile.avatarUrl, 64.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(profile.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(profile.email, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
                        if (profile.isAdmin) {
                            Text(
                                stringResource(R.string.profile_admin),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                RmButton(
                    text = stringResource(R.string.profile_edit),
                    onClick = onEditProfile,
                    modifier = Modifier.fillMaxWidth(),
                    variant = RmButtonVariant.Secondary,
                )
            }
            state.failed -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.profile_load_error), color = MaterialTheme.colorScheme.error)
                RmButton(stringResource(R.string.profile_retry), onRetry, variant = RmButtonVariant.Secondary)
            }
            else -> Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title.uppercase(),
            Modifier.padding(start = 4.dp),
            color = RoomMateTheme.colors.textSecondary,
            style = MaterialTheme.typography.labelMedium,
        )
        content()
    }
}

/** The user's photo, or the first letter of their name while it loads or when there is none. */
@Composable
internal fun ProfileAvatar(name: String?, url: String?, size: Dp) {
    val label = name?.trim().orEmpty()
    if (label.isNotEmpty()) {
        MemberAvatar(name = label, avatarUrl = url, size = size)
    } else {
        Box(
            Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center,
        ) {
            resolveAvatarUrl(url)?.let { resolved ->
                AsyncImage(resolved, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            }
        }
    }
}

/** Top-bar button with the user's avatar; opens Profile & settings. */
@Composable
internal fun ProfileButton(onClick: () -> Unit, model: ProfileViewModel = hiltViewModel()) {
    val profile by model.profile.collectAsStateWithLifecycle()
    val description = stringResource(R.string.profile_open)
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = description }) {
        // Screen readers announce the button, not the letter inside the avatar.
        Box(Modifier.clearAndSetSemantics {}) {
            ProfileAvatar(profile?.displayName, profile?.avatarUrl, 30.dp)
        }
    }
}
