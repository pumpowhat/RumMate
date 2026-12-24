package com.group6.roommate.feature.issue

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.group6.roommate.R
import com.group6.roommate.feature.chat.chatCaptureDirectory
import com.group6.roommate.feature.chat.chatCaptureUri
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import java.io.File
import java.io.IOException

private const val MaxIssuePhotos = 10

@Composable
internal fun NewIssueScreen(
    roomId: String,
    onCreated: (String) -> Unit,
    model: NewIssueViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()

    var title by rememberSaveable { mutableStateOf("") }
    var location by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var urgentIndex by rememberSaveable { mutableStateOf(0) }
    var photoUris by rememberSaveable { mutableStateOf(listOf<String>()) }
    var captureFileName by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraUnavailable by rememberSaveable { mutableStateOf(false) }

    val pickPhotos = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MaxIssuePhotos),
    ) { uris ->
        if (uris.isNotEmpty()) {
            photoUris = (photoUris + uris.map { it.toString() }).distinct().take(MaxIssuePhotos)
            cameraUnavailable = false
            model.clearError()
        }
    }

    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val capture = captureFileName?.let { File(chatCaptureDirectory(context), it) }
        captureFileName = null
        if (capture != null) {
            if (ok) {
                val uri = chatCaptureUri(context, capture).toString()
                photoUris = (photoUris + uri).distinct().take(MaxIssuePhotos)
                cameraUnavailable = false
                model.clearError()
            } else {
                capture.delete()
            }
        }
    }

    fun launchCamera() {
        try {
            val dir = chatCaptureDirectory(context).apply { mkdirs() }
            val file = File.createTempFile("issue-", ".jpg", dir)
            captureFileName = file.name
            cameraUnavailable = false
            takePhoto.launch(chatCaptureUri(context, file))
        } catch (_: ActivityNotFoundException) {
            captureFileName?.let { File(chatCaptureDirectory(context), it).delete() }
            captureFileName = null
            cameraUnavailable = true
        } catch (_: IOException) {
            captureFileName = null
            cameraUnavailable = true
        }
    }

    val canSubmit = canSubmitNewIssue(title, description, location) && !state.submitting
    val priority = if (urgentIndex == 1) IssuePriority.Urgent else IssuePriority.Normal

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        RmCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RmTextField(
                    value = title,
                    onValueChange = { title = it.take(MAX_ISSUE_TITLE); model.clearError() },
                    label = stringResource(R.string.issue_form_title),
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = stringResource(R.string.issue_form_title_placeholder),
                    enabled = !state.submitting,
                )
                RmTextField(
                    value = location,
                    onValueChange = { location = it.take(MAX_ISSUE_LOCATION); model.clearError() },
                    label = stringResource(R.string.issue_form_location),
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = stringResource(R.string.issue_form_location_placeholder),
                    enabled = !state.submitting,
                )
                RmTextField(
                    value = description,
                    onValueChange = { description = it.take(MAX_ISSUE_TEXT); model.clearError() },
                    label = stringResource(R.string.issue_form_description),
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = stringResource(R.string.issue_form_description_placeholder),
                    singleLine = false,
                    enabled = !state.submitting,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.issue_form_priority),
                        color = RoomMateTheme.colors.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    RmSegmented(
                        options = listOf(
                            stringResource(R.string.issue_priority_normal),
                            stringResource(R.string.issue_priority_urgent),
                        ),
                        selectedIndex = urgentIndex,
                        onSelect = { if (!state.submitting) urgentIndex = it },
                    )
                }
            }
        }

        RmCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.issue_form_photos),
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RmButton(
                        text = stringResource(R.string.issue_form_take_photo),
                        onClick = ::launchCamera,
                        modifier = Modifier.weight(1f),
                        variant = RmButtonVariant.Secondary,
                        enabled = !state.submitting && photoUris.size < MaxIssuePhotos,
                        leadingIcon = {
                            Icon(
                                painterResource(R.drawable.ic_camera),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                    RmButton(
                        text = stringResource(R.string.issue_form_pick_photo),
                        onClick = {
                            pickPhotos.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        modifier = Modifier.weight(1f),
                        variant = RmButtonVariant.Secondary,
                        enabled = !state.submitting && photoUris.size < MaxIssuePhotos,
                        leadingIcon = {
                            Icon(
                                painterResource(R.drawable.ic_image),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
                if (cameraUnavailable) {
                    Text(
                        text = stringResource(R.string.issue_camera_unavailable),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (photoUris.isNotEmpty()) {
                    SelectedPhotoStrip(
                        uris = photoUris,
                        enabled = !state.submitting,
                        onRemove = { uri -> photoUris = photoUris.filterNot { it == uri } },
                    )
                }
            }
        }

        state.error?.let { err ->
            Text(
                text = stringResource(err),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
            )
        }

        RmButton(
            text = stringResource(R.string.issue_form_submit),
            onClick = {
                model.submit(
                    roomId = roomId,
                    title = title,
                    description = description,
                    location = location,
                    priority = priority,
                    photoUris = photoUris,
                    resolver = context.contentResolver,
                    onCreated = onCreated,
                )
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = canSubmit,
            loading = state.submitting,
        )
        }
    }
}

@Composable
internal fun SelectedPhotoStrip(
    uris: List<String>,
    enabled: Boolean,
    onRemove: (String) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(uris, key = { it }) { uriText ->
            Box(Modifier.size(80.dp)) {
                AsyncImage(
                    model = uriText.toUri(),
                    contentDescription = null,
                    modifier = Modifier
                        .size(80.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(RoomMateTheme.colors.input),
                    contentScale = ContentScale.Crop,
                )
                if (enabled) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(22.dp)
                            .clickable { onRemove(uriText) },
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.65f),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.issue_form_remove_photo),
                                modifier = Modifier.size(13.dp),
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}
