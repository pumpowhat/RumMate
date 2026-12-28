package com.group6.roommate.feature.chore

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.feature.chat.chatCaptureDirectory
import com.group6.roommate.feature.chat.chatCaptureUri
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.RoomMateTheme
import java.io.File
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubmitChoreSheet(
    photoUri: String?,
    uploading: Boolean,
    uploaded: Boolean,
    uploadError: Boolean,
    busy: Boolean,
    onPhotoPicked: (Uri) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val context = LocalContext.current
    var note by rememberSaveable { mutableStateOf("") }
    var captureName by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraUnavailable by rememberSaveable { mutableStateOf(false) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            cameraUnavailable = false
            onPhotoPicked(uri)
        }
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = captureName?.let { File(chatCaptureDirectory(context), it) }
        captureName = null
        if (file != null) {
            if (ok) {
                cameraUnavailable = false
                onPhotoPicked(chatCaptureUri(context, file))
            } else {
                file.delete()
            }
        }
    }

    fun launchCamera() {
        val dir = chatCaptureDirectory(context).apply { mkdirs() }
        val file = File(dir, "chore-${UUID.randomUUID()}.jpg")
        captureName = file.name
        try {
            takePhoto.launch(chatCaptureUri(context, file))
        } catch (_: ActivityNotFoundException) {
            captureName = null
            file.delete()
            cameraUnavailable = true
        }
    }

    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val canSubmit = uploaded && !uploading && !busy

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.chore_submit_photo),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val secondaryColors = ButtonDefaults.buttonColors(
                    containerColor = scheme.primary.copy(alpha = if (colors.isDark) 0.20f else 0.12f),
                    contentColor = scheme.primary,
                    disabledContainerColor = scheme.onSurface.copy(alpha = 0.12f),
                    disabledContentColor = scheme.onSurface.copy(alpha = 0.38f),
                )
                Button(
                    onClick = ::launchCamera,
                    modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                    enabled = !busy && !uploading,
                    shape = MaterialTheme.shapes.small,
                    colors = secondaryColors,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_camera), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(
                        stringResource(R.string.chore_take_photo),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = {
                        pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                    enabled = !busy && !uploading,
                    shape = MaterialTheme.shapes.small,
                    colors = secondaryColors,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_image), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(
                        stringResource(R.string.chore_pick_photo),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (cameraUnavailable) {
                Text(
                    stringResource(R.string.utility_camera_unavailable),
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (photoUri != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.controlFill),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = photoUri,
                        contentDescription = stringResource(R.string.chore_proof_photo),
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.Crop,
                    )
                    if (uploading) {
                        Box(
                            Modifier.matchParentSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = androidx.compose.ui.graphics.Color.White)
                        }
                    }
                }
            }

            when {
                uploading -> Text(
                    stringResource(R.string.chore_photo_uploading),
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                uploadError -> Text(
                    stringResource(R.string.chore_invalid_photo),
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                photoUri == null -> Text(
                    stringResource(R.string.chore_photo_required_hint),
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            RmTextField(
                value = note,
                onValueChange = { if (it.length <= 1000) note = it },
                label = stringResource(R.string.chore_submit_note_label),
                placeholder = stringResource(R.string.chore_submit_note_hint),
                enabled = !busy,
                containerColor = scheme.surface,
                singleLine = false,
                minLines = 1,
                maxLines = 3,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    text = stringResource(R.string.room_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Text,
                    enabled = !busy,
                )
                RmButton(
                    text = stringResource(R.string.chore_send),
                    onClick = { onSubmit(note) },
                    modifier = Modifier.weight(1f),
                    enabled = canSubmit,
                    loading = busy,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RedoChoreSheet(
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var reviewNote by rememberSaveable { mutableStateOf("") }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val canSubmit = reviewNote.trim().isNotEmpty() && !busy

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.chore_redo_sheet_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            RmTextField(
                value = reviewNote,
                onValueChange = { if (it.length <= 1000) reviewNote = it },
                label = stringResource(R.string.chore_redo_note_label),
                placeholder = stringResource(R.string.chore_redo_note_hint),
                enabled = !busy,
                containerColor = scheme.surface,
                singleLine = false,
                minLines = 2,
                maxLines = 4,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    text = stringResource(R.string.room_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Text,
                    enabled = !busy,
                )
                RmButton(
                    text = stringResource(R.string.chore_send),
                    onClick = { onConfirm(reviewNote) },
                    modifier = Modifier.weight(1f),
                    enabled = canSubmit,
                    loading = busy,
                )
            }
        }
    }
}
