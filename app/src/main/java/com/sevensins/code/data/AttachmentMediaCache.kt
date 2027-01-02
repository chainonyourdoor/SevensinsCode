package com.sevensins.code.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class MediaThumbResult(
    val bitmap: ImageBitmap,
    val durationMs: Long? = null
)

/**
 * Single Source of Truth for attachment media persistence & native preview decoding.
 *
 * Layer 1 (RAM): LruCache for instant thumbnails while scrolling chat.
 * Layer 2 (Android disk): `cacheDir/attachments/<cacheKey>` survives app restarts & works even
 *         before the Linux container finishes rebooting; also provides a seekable local File for
 *         native VideoView playback & MediaMetadataRetriever frame extraction.
 * Layer 3 (Linux container daemon): authenticated `GET /api/uploads/<savedName>` backs up every
 *         attachment permanently on `/var/lib/sevensinscode/uploads/` across container restarts.
 */
object AttachmentMediaCache {
    private const val MAX_DISK_CACHE_BYTES = 150L * 1024L * 1024L

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val thumbCache = LruCache<String, MediaThumbResult>(64)

    private fun cacheDir(context: Context): File =
        File(context.cacheDir, "attachments").apply { if (!exists()) mkdirs() }

    private fun cacheFileFor(context: Context, att: AttachmentItem): File =
        File(cacheDir(context), att.cacheKey)

    fun seedLocalBytes(context: Context, att: AttachmentItem, bytes: ByteArray) {
        runCatching {
            val target = cacheFileFor(context, att)
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
            thumbCache.remove(att.cacheKey)
            trimDiskCacheIfNeeded(cacheDir(context))
        }
    }

    suspend fun ensureLocalFile(context: Context, att: AttachmentItem): File? = withContext(Dispatchers.IO) {
        val target = cacheFileFor(context, att)
        if (target.isFile && target.length() > 0L) {
            target.setLastModified(System.currentTimeMillis())
            return@withContext target
        }

        val inlineBytes = att.localPreviewBytes
        if (inlineBytes != null && inlineBytes.isNotEmpty()) {
            seedLocalBytes(context, att, inlineBytes)
            if (target.isFile && target.length() > 0L) return@withContext target
        }

        val previewPath = att.resolvedPreviewUrl ?: return@withContext null
        val (baseUrl, token) = DaemonAuthStore.currentCredentials() ?: return@withContext null
        val fullUrl = if (previewPath.startsWith("http://") || previewPath.startsWith("https://")) {
            previewPath
        } else {
            val cleanBase = baseUrl.trimEnd('/')
            val cleanPath = if (previewPath.startsWith("/")) previewPath else "/$previewPath"
            "$cleanBase$cleanPath"
        }

        runCatching {
            val req = Request.Builder()
                .url(fullUrl)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body
                val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
                try {
                    body.byteStream().use { input ->
                        tmp.outputStream().use { output ->
                            input.copyTo(output, bufferSize = 32 * 1024)
                        }
                    }
                    if (tmp.length() <= 0L) {
                        tmp.delete()
                        return@runCatching null
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    trimDiskCacheIfNeeded(cacheDir(context))
                    target
                } catch (e: Exception) {
                    tmp.delete()
                    null
                }
            }
        }.getOrNull()
    }

    suspend fun loadThumbnail(
        context: Context,
        att: AttachmentItem,
        maxDim: Int = 384
    ): MediaThumbResult? {
        if (!att.isVisualMedia) return null
        val key = att.cacheKey
        thumbCache.get(key)?.let { return it }

        return withContext(Dispatchers.IO) {
            thumbCache.get(key)?.let { return@withContext it }
            val result = if (att.isImage) {
                val bmp = att.localPreviewBytes?.let { decodeSampledBytes(it, maxDim) }
                    ?: ensureLocalFile(context, att)?.let { decodeSampledFile(it, maxDim) }
                bmp?.let { MediaThumbResult(it.asImageBitmap(), null) }
            } else {
                val file = ensureLocalFile(context, att) ?: return@withContext null
                extractVideoThumb(file, maxDim)
            }
            if (result != null) {
                thumbCache.put(key, result)
            }
            result
        }
    }

    suspend fun loadFullBitmap(
        context: Context,
        att: AttachmentItem,
        maxDim: Int = 2048
    ): Bitmap? {
        if (!att.isImage) return null
        return withContext(Dispatchers.IO) {
            att.localPreviewBytes?.let { decodeSampledBytes(it, maxDim) }
                ?: ensureLocalFile(context, att)?.let { decodeSampledFile(it, maxDim) }
        }
    }

    private fun extractVideoThumb(file: File, maxDim: Int): MediaThumbResult? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val rawFrame = retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
                ?: return null
            val scaled = scaleDownBitmap(rawFrame, maxDim)
            if (scaled !== rawFrame) rawFrame.recycle()
            MediaThumbResult(scaled.asImageBitmap(), durationMs)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeSampledBytes(bytes: ByteArray, maxDim: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching null
        val scaled = scaleDownBitmap(decoded, maxDim)
        if (scaled !== decoded) decoded.recycle()
        scaled
    }.getOrNull()

    private fun decodeSampledFile(file: File, maxDim: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@runCatching null
        val scaled = scaleDownBitmap(decoded, maxDim)
        if (scaled !== decoded) decoded.recycle()
        scaled
    }.getOrNull()

    private fun computeSampleSize(w: Int, h: Int, maxDim: Int): Int {
        var sample = 1
        while ((w / sample) > maxDim * 2 || (h / sample) > maxDim * 2) {
            sample *= 2
        }
        return sample
    }

    private fun scaleDownBitmap(bmp: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(bmp.width, bmp.height)
        if (maxSide <= maxDim || maxSide <= 0) return bmp
        val ratio = maxDim.toFloat() / maxSide.toFloat()
        val dstW = (bmp.width * ratio).toInt().coerceAtLeast(1)
        val dstH = (bmp.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, dstW, dstH, true)
    }

    private fun trimDiskCacheIfNeeded(dir: File) {
        runCatching {
            val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
            var total = files.sumOf { it.length() }
            if (total <= MAX_DISK_CACHE_BYTES) return
            val targetBytes = (MAX_DISK_CACHE_BYTES * 8L) / 10L
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= targetBytes) break
                val len = f.length()
                if (f.delete()) total -= len
            }
        }
    }

    fun formatDuration(ms: Long?): String {
        if (ms == null || ms <= 0L) return ""
        val totalSec = (ms / 1000L).coerceAtLeast(1L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return "$min:${sec.toString().padStart(2, '0')}"
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        return when {
            bytes < 1024L -> "${bytes} B"
            bytes < 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
            else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
