package com.flowget.app.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** 本地视频/图片封面加载：内存 LRU + 磁盘缓存，视频取首帧，图片按目标尺寸采样。 */
object MediaThumbnail {
    private val memoryCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    suspend fun load(
        context: Context,
        file: File?,
        kind: String,
        maxSizePx: Int = 320,
        useDiskCache: Boolean = true,
        cacheKeyOverride: String? = null
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (file == null || !file.exists() || !file.isFile) return@withContext null
        val normalizedKind = kind.uppercase()
        if (normalizedKind != "VIDEO" && normalizedKind != "IMAGE") return@withContext null
        val key = cacheKeyOverride ?: cacheKey(file, normalizedKind, maxSizePx)
        memoryCache.get(key)?.let { if (!it.isRecycled) return@withContext it }
        val dir = File(context.cacheDir, "thumbnails").apply { if (!exists()) mkdirs() }
        val cacheFile = File(dir, "$key.jpg")
        if (useDiskCache && cacheFile.exists() && cacheFile.length() > 0) {
            val cached = try { BitmapFactory.decodeFile(cacheFile.absolutePath) } catch (_: Throwable) { null }
            if (cached != null) {
                memoryCache.put(key, cached)
                return@withContext cached
            }
        }
        val bitmap = try {
            if (normalizedKind == "VIDEO") loadVideoFrame(file, maxSizePx) else loadImage(file, maxSizePx)
        } catch (_: Throwable) { null }
        if (bitmap != null) {
            memoryCache.put(key, bitmap)
            if (useDiskCache) {
                try {
                    val tmp = File(dir, "$key.tmp")
                    tmp.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 84, out) }
                    if (cacheFile.exists()) cacheFile.delete()
                    if (!tmp.renameTo(cacheFile)) {
                        tmp.copyTo(cacheFile, overwrite = true)
                        tmp.delete()
                    }
                } catch (_: Throwable) { }
            }
        }
        bitmap
    }

    /** 私密空间锁定时清空内存缩略图，避免明文封面驻留内存。 */
    fun clearMemory() {
        try { memoryCache.evictAll() } catch (_: Throwable) { }
    }

    private fun cacheKey(file: File, kind: String, maxSizePx: Int): String {
        val raw = "${file.absolutePath}|${file.lastModified()}|${file.length()}|$kind|$maxSizePx"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun loadImage(file: File, maxSizePx: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = ImageDecoder.createSource(file)
                return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val scale = minOf(1f, maxSizePx.toFloat() / maxOf(w, h))
                    val tw = (w * scale).toInt().coerceAtLeast(1)
                    val th = (h * scale).toInt().coerceAtLeast(1)
                    decoder.setTargetSize(tw, th)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (_: Throwable) { }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sample = 1
        while (maxDim / sample > maxSizePx * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val currentMax = maxOf(decoded.width, decoded.height)
        if (currentMax <= maxSizePx) return decoded
        val scale = maxSizePx.toFloat() / currentMax
        val scaled = Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true)
        if (scaled != decoded) decoded.recycle()
        return scaled
    }

    private fun loadVideoFrame(file: File, maxSizePx: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxSizePx, maxSizePx)
                    ?: retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } else {
                retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } ?: return null
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val oriented = if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, matrix, true)
                if (rotated != frame) frame.recycle()
                rotated
            } else frame
            val currentMax = maxOf(oriented.width, oriented.height)
            if (currentMax <= maxSizePx) oriented else {
                val scale = maxSizePx.toFloat() / currentMax
                val scaled = Bitmap.createScaledBitmap(oriented, (oriented.width * scale).toInt().coerceAtLeast(1), (oriented.height * scale).toInt().coerceAtLeast(1), true)
                if (scaled != oriented) oriented.recycle()
                scaled
            }
        } catch (_: Throwable) {
            null
        } finally {
            try { retriever.release() } catch (_: Throwable) { }
        }
    }
}
