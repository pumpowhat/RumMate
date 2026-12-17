package com.group6.roommate.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.group6.roommate.R

private const val PreviewPlaceholderWidthDp = 232f
private const val PreviewPlaceholderHeightDp = 160f
private const val PreviewMaxWidthDp = 240f
private const val PreviewMaxHeightDp = 320f
private const val PreviewMinAspectRatio = 0.45f
private const val PreviewMaxAspectRatio = 2.4f
private const val ViewerMinScale = 1f
private const val ViewerDoubleTapScale = 2.5f
private const val ViewerMaxScale = 4f

/**
 * Computes chat bubble preview dimensions (widthDp to heightDp) that preserve
 * the photo's original aspect ratio within [PreviewMaxWidthDp] x [PreviewMaxHeightDp],
 * clamping only extreme panoramas or tall screenshots so the chat list stays legible.
 */
internal fun chatPhotoPreviewSize(width: Int, height: Int): Pair<Float, Float> {
    if (width <= 0 || height <= 0) return PreviewPlaceholderWidthDp to PreviewPlaceholderHeightDp
    val aspect = (width.toFloat() / height.toFloat()).coerceIn(PreviewMinAspectRatio, PreviewMaxAspectRatio)
    return if (aspect >= PreviewMaxWidthDp / PreviewMaxHeightDp) {
        PreviewMaxWidthDp to (PreviewMaxWidthDp / aspect)
    } else {
        (PreviewMaxHeightDp * aspect) to PreviewMaxHeightDp
    }
}

/** Bounds pan translation inside the zoomed viewport so the photo cannot be dragged off-screen. */
internal fun clampPhotoPan(
    offsetX: Float,
    offsetY: Float,
    scale: Float,
    viewportWidth: Float,
    viewportHeight: Float,
): Pair<Float, Float> {
    if (scale <= ViewerMinScale || viewportWidth <= 0f || viewportHeight <= 0f) return 0f to 0f
    val maxX = viewportWidth * (scale - ViewerMinScale) / 2f
    val maxY = viewportHeight * (scale - ViewerMinScale) / 2f
    return offsetX.coerceIn(-maxX, maxX) to offsetY.coerceIn(-maxY, maxY)
}

@Composable
internal fun ChatPhotoViewer(
    fileId: String,
    fetchUrl: suspend (String) -> String?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var attempt by remember(fileId) { mutableIntStateOf(0) }
    var url by remember(fileId) { mutableStateOf<String?>(null) }
    var failed by remember(fileId) { mutableStateOf(false) }
    var loaded by remember(fileId) { mutableStateOf(false) }
    var scale by remember(fileId) { mutableFloatStateOf(ViewerMinScale) }
    var offsetX by remember(fileId) { mutableFloatStateOf(0f) }
    var offsetY by remember(fileId) { mutableFloatStateOf(0f) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(fileId, attempt) {
        failed = false
        loaded = false
        url = null
        url = fetchUrl(fileId)
        failed = url == null
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .onSizeChanged { viewport = it },
            contentAlignment = Alignment.Center,
        ) {
            if (failed) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.chat_image_failed),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { attempt++ }) {
                        Text(stringResource(R.string.chat_retry), color = Color.White)
                    }
                }
            } else {
                val image = url
                if (image != null) {
                    AsyncImage(
                        model = remember(image, fileId) {
                            ImageRequest.Builder(context)
                                .data(image)
                                .memoryCacheKey(fileId)
                                .diskCacheKey(fileId)
                                .build()
                        },
                        contentDescription = stringResource(R.string.chat_image),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(fileId) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val nextScale = (scale * zoom).coerceIn(ViewerMinScale, ViewerMaxScale)
                                    val (clampedX, clampedY) = clampPhotoPan(
                                        offsetX + pan.x,
                                        offsetY + pan.y,
                                        nextScale,
                                        viewport.width.toFloat(),
                                        viewport.height.toFloat(),
                                    )
                                    scale = nextScale
                                    offsetX = clampedX
                                    offsetY = clampedY
                                }
                            }
                            .pointerInput(fileId) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        if (scale > ViewerMinScale) {
                                            scale = ViewerMinScale
                                            offsetX = 0f
                                            offsetY = 0f
                                        } else {
                                            scale = ViewerDoubleTapScale
                                        }
                                    },
                                )
                            }
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offsetX
                                translationY = offsetY
                            },
                        onSuccess = { loaded = true },
                        onError = { failed = true },
                    )
                }
                if (!loaded) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(32.dp), strokeWidth = 2.5.dp)
                }
            }

            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .padding(12.dp)
                    .size(48.dp)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.chat_close_image),
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}
