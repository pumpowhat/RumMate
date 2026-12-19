package com.group6.roommate.feature.profile

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.RoomMateTheme
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Safety cap when reading raw bytes from the picker (keeps up to 10 MB so server-side 5 MB
 * validation produces HTTP 400 cleanly without risking an OOM on huge files).
 */
private const val MaxRawAvatarReadBytes = 10 * 1024 * 1024 + 1

private data class PickedAvatarFile(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String,
)

@Composable
internal fun EditProfileScreen(
    onSaved: () -> Unit,
    model: EditProfileViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(model) {
        model.events.collect { event ->
            when (event) {
                EditProfileEvent.Saved -> onSaved()
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val file = readPickedAvatar(context.contentResolver, uri)
            if (file == null) {
                model.onAvatarReadFailed()
            } else {
                model.onAvatarSelected(file.bytes, file.fileName, file.mimeType, uri.toString())
            }
        }
    }

    val busy = state.uploadingAvatar || state.saving
    val launchPicker: () -> Unit = {
        if (!busy) {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }

    val nameErrorText = when (state.displayNameError) {
        DisplayNameError.Blank -> stringResource(R.string.profile_edit_name_empty)
        DisplayNameError.TooLong -> stringResource(R.string.profile_edit_name_too_long)
        null -> null
    }
    val uploadErrorText = when (state.uploadError) {
        AvatarUploadError.InvalidOrTooLarge -> stringResource(R.string.profile_edit_avatar_invalid)
        AvatarUploadError.Failed -> stringResource(R.string.profile_edit_save_error)
        null -> null
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        AvatarPickerCard(
            name = state.displayName.ifBlank { state.initialDisplayName },
            avatarUrl = state.previewUri ?: state.initialAvatarUrl,
            uploading = state.uploadingAvatar,
            enabled = !busy,
            uploadError = uploadErrorText,
            onPickAvatar = launchPicker,
        )

        RmCard(Modifier.fillMaxWidth()) {
            RmTextField(
                value = state.displayName,
                onValueChange = model::onDisplayNameChange,
                label = stringResource(R.string.profile_edit_name_label),
                placeholder = stringResource(R.string.profile_edit_name_placeholder),
                error = nameErrorText,
                enabled = !state.saving,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (state.canSave) model.save() },
                ),
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text(
                    text = stringResource(R.string.profile_edit_name_counter, state.trimmedName.length),
                    color = if (state.displayNameError == DisplayNameError.TooLong) {
                        MaterialTheme.colorScheme.error
                    } else {
                        RoomMateTheme.colors.textSecondary
                    },
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        if (state.saveError) {
            Text(
                text = stringResource(R.string.profile_edit_save_error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        RmButton(
            text = stringResource(R.string.profile_edit_save),
            onClick = model::save,
            modifier = Modifier.fillMaxWidth(),
            variant = RmButtonVariant.Primary,
            enabled = state.canSave,
            loading = state.saving,
        )
    }
}

@Composable
private fun AvatarPickerCard(
    name: String,
    avatarUrl: String?,
    uploading: Boolean,
    enabled: Boolean,
    uploadError: String?,
    onPickAvatar: () -> Unit,
) {
    val changeLabel = stringResource(R.string.profile_edit_change_avatar)
    val uploadingLabel = stringResource(R.string.profile_edit_uploading_avatar)

    RmCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .semantics { contentDescription = changeLabel }
                    .clickable(enabled = enabled, role = Role.Button, onClick = onPickAvatar),
                contentAlignment = Alignment.Center,
            ) {
                ProfileAvatar(name = name, url = avatarUrl, size = 96.dp)
                if (uploading) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            color = Color.White,
                            strokeWidth = 2.5.dp,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(ButtonBlue)
                            .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_camera),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = Color.White,
                        )
                    }
                }
            }

            Text(
                text = if (uploading) uploadingLabel else changeLabel,
                color = if (uploading) RoomMateTheme.colors.textSecondary else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(MaterialTheme.shapes.small)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onPickAvatar)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )

            Text(
                text = uploadError ?: stringResource(R.string.profile_edit_avatar_hint),
                color = if (uploadError != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    RoomMateTheme.colors.textSecondary
                },
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private suspend fun readPickedAvatar(resolver: ContentResolver, uri: Uri): PickedAvatarFile? =
    withContext(Dispatchers.IO) {
        try {
            val mimeType = resolver.getType(uri) ?: "image/jpeg"
            val fileName = queryFileName(resolver, uri) ?: defaultFileName(mimeType)
            val stream = resolver.openInputStream(uri) ?: return@withContext null
            stream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    total += read
                    if (total > MaxRawAvatarReadBytes) return@withContext null
                    out.write(buffer, 0, read)
                }
                val bytes = out.toByteArray()
                if (bytes.isEmpty()) null else PickedAvatarFile(bytes, fileName, mimeType)
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

private fun queryFileName(resolver: ContentResolver, uri: Uri): String? =
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

private fun defaultFileName(mimeType: String): String = when (mimeType.lowercase()) {
    "image/png" -> "avatar.png"
    "image/webp" -> "avatar.webp"
    else -> "avatar.jpg"
}
