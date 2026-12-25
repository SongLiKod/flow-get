package com.flowget.app.core.search

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import com.flowget.app.core.api.ApiCategories
import com.flowget.app.core.api.ApiConfigRepository
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.common.IdGenerator
import com.flowget.app.core.media.MediaTypeResolver
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.data.db.AppDatabase
import com.flowget.app.data.db.ImageSearchCacheEntity
import com.flowget.app.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ImageSearchResult(
    val title: String,
    val sourceName: String,
    val relevance: Double,
    val pageUrl: String? = null,
    val downloadEntry: String? = null,
    val downloadType: String? = null,
    val matchedPositionMs: Long = -1,
    val lowConfidence: Boolean = false,
    val localPath: String? = null
)

data class ImageSearchResponse(
    val fingerprint: String,
    val results: List<ImageSearchResult>,
    val remoteUsed: Boolean,
    val note: String = ""
)

/** 以图搜源与视频片段溯源：感知哈希（dHash）本地比对 + 可选第三方/自建识图接口；不后台静默上传。 */
class ImageSearchEngine(
    private val db: AppDatabase,
    private val settingsRepo: SettingsRepository,
    private val apiRepo: ApiConfigRepository? = null
) {
    private val client get() = HttpClientFactory.forDownload()

    fun dHash(bitmap: Bitmap): Long {
        val small = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        var hash = 0L
        for (y in 0 until 8) {
            var prevGray = -1
            for (x in 0 until 9) {
                val pixel = small.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                val gray = (r * 299 + g * 587 + b * 114) / 1000
                if (x > 0 && gray >= prevGray) hash = hash or (1L shl (y * 8 + x - 1))
                prevGray = gray
            }
        }
        if (small != bitmap) small.recycle()
        return hash
    }

    fun dHashFile(file: File): Long? {
        return try {
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            val h = dHash(bmp)
            bmp.recycle()
            h
        } catch (_: Throwable) { null }
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    fun similarity(a: Long, b: Long): Double = 1.0 - hamming(a, b) / 64.0

    fun hex(hash: Long): String = "%016x".format(hash)

    private fun libraryFiles(downloadDir: File): List<File> {
        return try {
            downloadDir.walkTopDown().filter { it.isFile && it.length() > 1024 && it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "mp4", "mkv", "webm", "mov") }.take(500).toList()
        } catch (_: Throwable) { emptyList() }
    }

    suspend fun searchByImage(image: File, downloadDir: File, allowRemote: Boolean = true, onProgress: suspend (String) -> Unit = {}): FlowResult<ImageSearchResponse> = withContext(Dispatchers.IO) {
        val bitmap = try { BitmapFactory.decodeFile(image.absolutePath) } catch (_: Throwable) { null }
            ?: return@withContext FlowResult.Failure(ErrorCode.BRW_NO_MEDIA, "无法读取图片")
        val hash = dHash(bitmap)
        bitmap.recycle()
        val results = mutableListOf<ImageSearchResult>()
        onProgress("正在比对本地媒体库…")
        val candidates = libraryFiles(downloadDir)
        for (f in candidates) {
            val cat = MediaTypeResolver.resolve(f)
            if (cat == com.flowget.app.core.media.MediaCategory.IMAGE) {
                val h = dHashFile(f) ?: continue
                val sim = similarity(hash, h)
                if (sim >= 0.72) {
                    results.add(
                        ImageSearchResult(
                            title = f.nameWithoutExtension, sourceName = "本地媒体库", relevance = sim,
                            pageUrl = null, localPath = f.absolutePath
                        )
                    )
                }
            } else if (cat == com.flowget.app.core.media.MediaCategory.VIDEO) {
                // 视频封面/首帧粗匹配
                try {
                    val retriever = MediaMetadataRetriever()
                    retriever.setDataSource(f.absolutePath)
                    val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                    retriever.release()
                    if (frame != null) {
                        val h = dHash(frame)
                        frame.recycle()
                        val sim = similarity(hash, h)
                        if (sim >= 0.7) {
                            results.add(
                                ImageSearchResult(
                                    title = f.nameWithoutExtension, sourceName = "本地视频帧", relevance = sim,
                                    matchedPositionMs = 0, lowConfidence = sim < 0.8, localPath = f.absolutePath
                                )
                            )
                        }
                    } else if (duration == 0L) { }
                } catch (_: Throwable) { }
            }
        }

        val settings = settingsRepo.snapshot()
        var remoteUsed = false
        var note = "本地特征比对完成（未上传任何数据）"
        val remoteUrl = (apiRepo?.firstEndpoint(ApiCategories.IMAGE) ?: settings.remoteImageSearchUrl).trim()
        if (allowRemote && settings.imageUploadConsent && remoteUrl.isNotBlank()) {
            onProgress("正在上传图片到你配置的检索服务…")
            try {
                val remote = remoteSearch(remoteUrl, image)
                if (remote != null) {
                    remoteUsed = true
                    results.addAll(remote)
                    note = "已使用你配置的远程检索服务（已获授权上传）"
                }
            } catch (t: Throwable) {
                FLog.w("IMGSEARCH", "remote failed: ${t.message}")
                note = "远程检索失败（${t.message ?: "网络异常"}），已返回本地比对结果"
            }
        } else if (remoteUrl.isNotBlank() && !settings.imageUploadConsent) {
            note = "本地特征比对完成；未开启「允许上传到检索服务」，因此未调用远程识图"
        }
        val sorted = results.sortedByDescending { it.relevance }.take(50)
        val response = ImageSearchResponse(hex(hash), sorted, remoteUsed, note)
        saveCache(image, hash, null, response)
        FlowResult.Success(response)
    }

    private fun remoteSearch(endpoint: String, image: File): List<ImageSearchResult>? {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("image", image.name, image.asRequestBody("image/*".toMediaType()))
            .build()
        val req = Request.Builder().url(endpoint).post(body).build()
        val text = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            resp.body?.string() ?: ""
        }
        val parsed = HeadersJson.parseObject(text) ?: return null
        val arr = parsed.optJSONArray("results") ?: parsed.optJSONArray("data") ?: return null
        val out = mutableListOf<ImageSearchResult>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").ifBlank { o.optString("name") }
            val source = o.optString("source").ifBlank { o.optString("pageUrl") }
            val relevance = o.optDouble("relevance", o.optDouble("score", 0.0)).coerceIn(0.0, 1.0)
            val download = o.optString("downloadUrl").ifBlank { o.optString("magnet") }.ifBlank { o.optString("url") }
            val type = when {
                download.startsWith("magnet:", true) -> "BT"
                download.contains(".m3u8", true) || download.contains(".mpd", true) -> "MEDIA"
                download.startsWith("http", true) -> "DIRECT"
                else -> null
            }
            out.add(
                ImageSearchResult(
                    title = title.ifBlank { "匹配结果 ${i + 1}" }, sourceName = o.optString("sourceName", "远程检索"),
                    relevance = relevance, pageUrl = source.takeIf { it.startsWith("http") },
                    downloadEntry = download.takeIf { it.isNotBlank() }, downloadType = type,
                    lowConfidence = relevance < 0.6
                )
            )
        }
        return out
    }

    /** 视频片段溯源：抽取关键帧比对，返回来源候选、大致位置与置信度。 */
    suspend fun traceVideo(videoFile: File, downloadDir: File, onProgress: suspend (String) -> Unit = {}): FlowResult<ImageSearchResponse> = withContext(Dispatchers.IO) {
        try {
            onProgress("正在抽取关键帧…")
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(videoFile.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            val times = listOf(0L, duration / 3, duration * 2 / 3).filter { it >= 0 }.distinct()
            val queryHashes = mutableListOf<Pair<Long, Long>>()
            for (t in times) {
                val frame = try { retriever.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) } catch (_: Throwable) { null } ?: continue
                queryHashes.add(dHash(frame) to t)
                frame.recycle()
            }
            retriever.release()
            if (queryHashes.isEmpty()) return@withContext FlowResult.Failure(ErrorCode.BRW_NO_MEDIA, "无法抽取视频关键帧")
            onProgress("正在比对本地媒体库…")
            val results = mutableListOf<ImageSearchResult>()
            val candidates = libraryFiles(downloadDir).filter { it.absolutePath != videoFile.absolutePath }
            for (f in candidates) {
                val cat = MediaTypeResolver.resolve(f)
                if (cat != com.flowget.app.core.media.MediaCategory.VIDEO && cat != com.flowget.app.core.media.MediaCategory.IMAGE) continue
                var bestSim = 0.0
                var bestPos = -1L
                for ((qh, qtime) in queryHashes) {
                    if (cat == com.flowget.app.core.media.MediaCategory.IMAGE) {
                        val h = dHashFile(f) ?: continue
                        val sim = similarity(qh, h)
                        if (sim > bestSim) { bestSim = sim; bestPos = qtime }
                    } else {
                        try {
                            val r = MediaMetadataRetriever()
                            r.setDataSource(f.absolutePath)
                            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                            for (frac in listOf(0.1, 0.5, 0.85)) {
                                val frame = r.getFrameAtTime((dur * frac).toLong() * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                                val sim = similarity(qh, dHash(frame))
                                frame.recycle()
                                if (sim > bestSim) { bestSim = sim; bestPos = (dur * frac).toLong() }
                            }
                            r.release()
                        } catch (_: Throwable) { }
                    }
                }
                if (bestSim >= 0.72) {
                    results.add(
                        ImageSearchResult(
                            title = f.nameWithoutExtension, sourceName = "本地视频片段匹配", relevance = bestSim,
                            matchedPositionMs = bestPos, lowConfidence = bestSim < 0.82, localPath = f.absolutePath
                        )
                    )
                }
            }
            val fp = queryHashes.joinToString(",") { hex(it.first) }
            val response = ImageSearchResponse(fp, results.sortedByDescending { it.relevance }.take(30), false, "片段溯源仅用于出处识别；低置信度结果已标注")
            saveCache(videoFile, queryHashes.first().first, null, response)
            FlowResult.Success(response)
        } catch (e: Exception) {
            FlowResult.Failure(ErrorCode.BRW_NO_MEDIA, e.message)
        }
    }

    private suspend fun saveCache(file: File, hash: Long, sourceUrl: String?, response: ImageSearchResponse) {
        try {
            val arr = JSONArray()
            response.results.forEach { r ->
                arr.put(JSONObject().apply {
                    put("title", r.title); put("sourceName", r.sourceName); put("relevance", r.relevance)
                    put("pageUrl", r.pageUrl ?: ""); put("downloadEntry", r.downloadEntry ?: ""); put("downloadType", r.downloadType ?: "")
                    put("matchedPositionMs", r.matchedPositionMs); put("lowConfidence", r.lowConfidence); put("localPath", r.localPath ?: "")
                })
            }
            db.statsDao().insertImageCache(
                ImageSearchCacheEntity(
                    id = IdGenerator.newId(), imagePath = file.absolutePath, fingerprint = response.fingerprint,
                    sourceUrl = sourceUrl, resultJson = arr.toString(), uploaded = response.remoteUsed
                )
            )
        } catch (_: Throwable) { }
    }

    suspend fun clearCache() {
        db.statsDao().clearImageCache()
    }

    fun parseCacheResult(json: String): List<ImageSearchResult> {
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ImageSearchResult(
                    title = o.optString("title"), sourceName = o.optString("sourceName"),
                    relevance = o.optDouble("relevance", 0.0), pageUrl = o.optString("pageUrl").takeIf { it.isNotBlank() },
                    downloadEntry = o.optString("downloadEntry").takeIf { it.isNotBlank() },
                    downloadType = o.optString("downloadType").takeIf { it.isNotBlank() },
                    matchedPositionMs = o.optLong("matchedPositionMs", -1), lowConfidence = o.optBoolean("lowConfidence"),
                    localPath = o.optString("localPath").takeIf { it.isNotBlank() }
                )
            }
        } catch (_: Throwable) { emptyList() }
    }
}
