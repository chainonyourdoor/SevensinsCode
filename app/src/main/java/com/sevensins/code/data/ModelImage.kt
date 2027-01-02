package com.sevensins.code.data

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.sqrt

private const val MAX_PIXELS = 2_000_000.0
private const val MAX_BYTES = 900 * 1024
private const val JPEG_QUALITY = 88

data class UploadPayload(val name: String, val mimeType: String, val bytes: ByteArray)

/**
 * Builds an optional lightweight copy of large photos/screenshots for inline AI vision input
 * while the caller keeps and saves the untouched HD original.
 * Returns null if the original is already compact or cannot be shrunk cleanly.
 */
fun shrinkImageForModel(name: String, mimeType: String, bytes: ByteArray): UploadPayload? {
    val mime = mimeType.lowercase()
    if (mime != "image/jpeg" && mime != "image/png" && mime != "image/webp") return null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null

    return runCatching {
        var resized = false
        // ImageDecoder applies EXIF rotation, which BitmapFactory does not.
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val pixels = info.size.width.toDouble() * info.size.height
            if (pixels > MAX_PIXELS) {
                val scale = sqrt(MAX_PIXELS / pixels)
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1)
                )
                resized = true
            }
        }
        if (!resized && bytes.size <= MAX_BYTES) {
            bitmap.recycle()
            return null
        }

        val keepAlpha = mime == "image/png" && bitmap.hasAlpha()
        val out = ByteArrayOutputStream()
        bitmap.compress(
            if (keepAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
            JPEG_QUALITY,
            out
        )
        bitmap.recycle()
        val encoded = out.toByteArray()
        when {
            encoded.size >= bytes.size -> null
            keepAlpha -> UploadPayload(name, "image/png", encoded)
            else -> UploadPayload("${name.substringBeforeLast('.')}.jpg", "image/jpeg", encoded)
        }
    }.getOrNull()
}
