// The framework ExifInterface reads streams correctly from API 25 and
// minSdk is 27, so the androidx copy would only add a dependency.
@file:SuppressLint("ExifInterface")

package com.group6.roommate.feature.chat

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Longest edge of an uploaded chat photo, in pixels. */
internal const val ChatPhotoMaxEdge = 1600
internal const val ChatPhotoQuality = 85
private const val MaxUploadBytes = 10 * 1024 * 1024

internal fun chatCaptureDirectory(context: Context): File = context.cacheDir.resolve("chat-captures")

internal fun chatCaptureUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.chat-capture", file)

/** The selected file is not an image the phone can decode. */
internal class InvalidChatPhoto : IOException()

/**
 * The largest power-of-two `inSampleSize` that still keeps the longest edge
 * at or above [maxEdge], so decoding a 4000 px photo needs a quarter of the
 * memory before the exact resize.
 */
internal fun chatPhotoSampleSize(width: Int, height: Int, maxEdge: Int = ChatPhotoMaxEdge): Int {
    var sample = 1
    while (max(width, height) / (sample * 2) >= maxEdge) sample *= 2
    return sample
}

/** The size after scaling the longest edge down to [maxEdge]; never upscales. */
internal fun chatPhotoTargetSize(width: Int, height: Int, maxEdge: Int = ChatPhotoMaxEdge): Pair<Int, Int> {
    val longest = max(width, height)
    if (longest <= maxEdge) return width to height
    val scale = maxEdge.toFloat() / longest
    return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
}

/**
 * Reads a picked or captured photo, turns it upright from its EXIF
 * orientation, shrinks it to at most [ChatPhotoMaxEdge] px and encodes it as
 * JPEG. A 12 MP camera photo of 4–8 MB becomes roughly 300–600 KB, and HEIC
 * photos from the picker become JPEG, which the server accepts.
 */
internal suspend fun readChatPhoto(resolver: ContentResolver, uri: Uri): ByteArray =
    withContext(Dispatchers.IO) {
        fun open(): InputStream = resolver.openInputStream(uri) ?: throw IOException("Cannot read selected photo")

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw InvalidChatPhoto()

        val options = BitmapFactory.Options().apply {
            inSampleSize = chatPhotoSampleSize(bounds.outWidth, bounds.outHeight)
        }
        val decoded = open().use { BitmapFactory.decodeStream(it, null, options) } ?: throw InvalidChatPhoto()
        val orientation = try {
            open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        } catch (_: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val upright = upright(resized(decoded), orientation)
        val output = ByteArrayOutputStream()
        flattened(upright).compress(Bitmap.CompressFormat.JPEG, ChatPhotoQuality, output)
        output.toByteArray().also { if (it.size > MaxUploadBytes) throw InvalidChatPhoto() }
    }

private fun resized(bitmap: Bitmap): Bitmap {
    val (width, height) = chatPhotoTargetSize(bitmap.width, bitmap.height)
    if (width == bitmap.width && height == bitmap.height) return bitmap
    return bitmap.scale(width, height).also { if (it !== bitmap) bitmap.recycle() }
}

private fun upright(bitmap: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> matrix.apply { setRotate(90f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> matrix.apply { setRotate(-90f); postScale(-1f, 1f) }
        else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        .also { if (it !== bitmap) bitmap.recycle() }
}

/** JPEG has no transparency: paint a transparent PNG or WebP onto white. */
private fun flattened(bitmap: Bitmap): Bitmap {
    if (!bitmap.hasAlpha()) return bitmap
    val opaque = createBitmap(bitmap.width, bitmap.height)
    Canvas(opaque).apply {
        drawColor(Color.WHITE)
        drawBitmap(bitmap, 0f, 0f, null)
    }
    bitmap.recycle()
    return opaque
}
