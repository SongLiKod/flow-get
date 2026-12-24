package com.flowget.app.core.media

import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.download.MediaTaskHandler
import com.flowget.app.core.download.StorageGateway
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.download.typeEnum
import com.flowget.app.core.network.BandwidthLimiter
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.core.network.RequestDecorator
import com.flowget.app.core.network.RetryPolicy
import com.flowget.app.core.sniffer.DashManifest
import com.flowget.app.core.sniffer.DashParser
import com.flowget.app.core.sniffer.DashTrack
import com.flowget.app.core.sniffer.HlsParser
import com.flowget.app.core.sniffer.HlsPlaylist
import com.flowget.app.core.sniffer.HlsSegment
import com.flowget.app.core.sniffer.HlsVariant
import com.flowget.app.data.db.TaskEntity
import com.flowget.app.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.spec.AlgorithmParameterSpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** HLS/DASH 流媒体下载：分片并发、AES-128 解密、ts 合并、DASH 音视频合轨、字幕保存、直播录制。 */
class MediaDownloader(
    private val storage: StorageGateway,
    private val settingsRepo: SettingsRepository,
    private val limiter: BandwidthLimiter
) : MediaTaskHandler {
    private val client: OkHttpClient = HttpClientFactory.forDownload()
    private val stopRequests = ConcurrentHashMap.newKeySet<String>()

    override suspend fun requestStop(taskId: String) {
        stopRequests.add(taskId)
    }

    override suspend fun runTask(
        task: TaskEntity,
        onProgress: suspend (done: Long, total: Long) -> Unit,
        onStatus: suspend (String) -> Unit,
        isCancelled: () -> Boolean
    ): FlowResult<String> {
        stopRequests.remove(task.id)
        return try {
            when (task.typeEnum()) {
                TaskType.M3U8 -> downloadHls(task, onProgress, onStatus, isCancelled)
                TaskType.DASH -> downloadDash(task, onProgress, onStatus, isCancelled)
                else -> FlowResult.Failure(ErrorCode.BRW_PARSE, "不支持的流媒体任务类型")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            FLog.e("MEDIA", "download failed ${task.id}", e)
            FlowResult.Failure(ErrorCode.BRW_PARSE, e.message)
        }
    }

    private suspend fun fetchText(url: String, headers: Map<String, String>, referer: String?): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).get()
        RequestDecorator.decorate(builder, url, headers, referer)
        client.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} ($url)")
            resp.body?.string() ?: throw IllegalStateException("空响应")
        }
    }

    private suspend fun fetchJsonSourceInfo(task: TaskEntity): JSONObject = HeadersJson.parseObject(task.sourceInfo) ?: JSONObject()

    private suspend fun downloadHls(
        task: TaskEntity,
        onProgress: suspend (Long, Long) -> Unit,
        onStatus: suspend (String) -> Unit,
        isCancelled: () -> Boolean
    ): FlowResult<String> {
        val headers = HeadersJson.decode(task.headersJson)
        val referer = task.referer ?: task.url
        val info = fetchJsonSourceInfo(task)
        val tempDir = File(storage.taskTempDir(task.id), "media").apply { mkdirs() }
        val wantedVariant = info.optString("variantUrl", "")
        val wantedAudio = info.optString("audioUrl", "")
        val wantedSubtitle = info.optString("subtitleUrl", "")
        val audioOnly = info.optBoolean("audioOnly", false) || task.name.endsWith(".m4a", true) || task.name.endsWith(".mp3", true)

        val firstText = fetchText(task.url, headers, referer)
        val firstParsed = HlsParser.parse(firstText, task.url)
        if (firstParsed is FlowResult.Failure) return FlowResult.Failure(firstParsed.code, firstParsed.detail)
        var playlist = (firstParsed as FlowResult.Success).data
        var variantBandwidth = 0L
        var audioUrl: String? = wantedAudio.takeIf { it.isNotBlank() }
        var subtitleUrl: String? = wantedSubtitle.takeIf { it.isNotBlank() }

        if (playlist.isMaster) {
            val variant = playlist.variants.firstOrNull { wantedVariant.isNotBlank() && it.url == wantedVariant }
                ?: playlist.variants.maxByOrNull { it.bandwidth }
                ?: return FlowResult.Failure(ErrorCode.BRW_HLS, "主清单无可用变体")
            variantBandwidth = variant.bandwidth
            if (audioUrl.isNullOrBlank()) {
                audioUrl = playlist.audioTracks.firstOrNull { it.group == variant.audioGroup && it.isDefault }?.url
                    ?: playlist.audioTracks.firstOrNull { it.group == variant.audioGroup }?.url
            }
            if (subtitleUrl.isNullOrBlank()) {
                subtitleUrl = playlist.subtitles.firstOrNull { it.group == variant.subtitleGroup }?.url ?: playlist.subtitles.firstOrNull()?.url
            }
            val mediaText = fetchText(variant.url, headers, referer)
            val mediaParsed = HlsParser.parse(mediaText, variant.url)
            if (mediaParsed is FlowResult.Failure) return FlowResult.Failure(mediaParsed.code, mediaParsed.detail)
            playlist = (mediaParsed as FlowResult.Success).data
            if (playlist.isMaster) return FlowResult.Failure(ErrorCode.BRW_HLS, "变体清单格式异常")
        }
        if (playlist.drmProtected) return FlowResult.Failure(ErrorCode.BRW_PROTECTED, "检测到 DRM 加密（${playlist.encryption}），不提供破解下载")

        val live = !playlist.ended
        val downloadResult = downloadHlsMediaPlaylist(task, playlist, tempDir.resolve("video.stream"), headers, referer, onProgress, isCancelled, live, variantBandwidth)
        if (downloadResult is FlowResult.Failure) return downloadResult
        val videoBytes = (downloadResult as FlowResult.Success).data
        val videoFile = tempDir.resolve("video.stream")
        if (videoFile.exists() && videoFile.length() > 0) videoBytes

        var audioFile: File? = null
        if (!audioUrl.isNullOrBlank() && !audioOnly) {
            try {
                val audioText = fetchText(audioUrl, headers, referer)
                val ap = HlsParser.parse(audioText, audioUrl)
                if (ap is FlowResult.Success && !ap.data.isMaster) {
                    val af = tempDir.resolve("audio.stream")
                    val ar = downloadHlsMediaPlaylist(task, ap.data, af, headers, referer, { _, _ -> }, isCancelled, live = !ap.data.ended, bandwidth = 0)
                    if (ar is FlowResult.Success && af.exists() && af.length() > 0) audioFile = af
                }
            } catch (t: Throwable) { FLog.w("MEDIA", "audio rendition failed: ${t.message}") }
        }

        val settings = settingsRepo.snapshot()
        val finalDir = storage.resolveDir(task.dir, if (audioOnly) "audio/mp4" else "video/mp4", settings.saveByType)
        val baseName = cleanBaseName(task.name)
        var finalFile: File
        if (audioOnly) {
            val out = storage.uniqueFile(finalDir, "$baseName.m4a")
            val extracted = AudioExtractor.extract(videoFile, out)
            if (!extracted) {
                val raw = storage.uniqueFile(finalDir, "$baseName.ts")
                if (!videoFile.renameTo(raw)) videoFile.copyTo(raw, overwrite = true)
                finalFile = raw
            } else finalFile = out
        } else if (audioFile != null) {
            val out = storage.uniqueFile(finalDir, "$baseName.mp4")
            val muxed = Muxer.mux(videoFile, audioFile, out)
            if (muxed) finalFile = out else {
                val fallback = moveAsOutput(videoFile, finalDir, baseName)
                finalFile = fallback
            }
        } else {
            finalFile = moveAsOutput(videoFile, finalDir, baseName)
        }

        // 字幕
        if (!subtitleUrl.isNullOrBlank()) {
            try {
                val subText = fetchSubtitleContent(subtitleUrl, headers, referer)
                if (subText.isNotBlank()) SubtitleHandler.saveSubtitle(subText, finalFile, "subtitle")
            } catch (t: Throwable) { FLog.w("MEDIA", "subtitle failed: ${t.message}") }
        }
        try { tempDir.deleteRecursively() } catch (_: Throwable) { }
        onProgress(finalFile.length(), finalFile.length())
        return FlowResult.Success(finalFile.absolutePath)
    }

    private suspend fun downloadHlsMediaPlaylist(
        task: TaskEntity, playlist: HlsPlaylist, outFile: File, headers: Map<String, String>, referer: String,
        onProgress: suspend (Long, Long) -> Unit, isCancelled: () -> Boolean, live: Boolean, bandwidth: Long
    ): FlowResult<Unit> {
        val segDir = File(outFile.parentFile, outFile.name + "_segments").apply { mkdirs() }
        val downloadedUrls = mutableSetOf<String>()
        val segmentFiles = mutableListOf<File>()
        val keyCache = ConcurrentHashMap<String, ByteArray>()
        val bytesDownloaded = AtomicLong(0)
        val totalEstimate = if (playlist.totalDuration > 0) ((bandwidth.takeIf { it > 0 } ?: 2_000_000L) / 8.0 * playlist.totalDuration).toLong() else -1L
        var seqIndex = 0
        val liveLimitSec = settingsRepo.snapshot().recordDurationLimitSec.coerceAtLeast(10)
        val liveStart = System.currentTimeMillis()
        var currentPlaylist = playlist
        var initWritten = false
        val initMap = playlist.initMapUri
        val initFile = File(segDir, "init.bin")

        suspend fun processSegments(segments: List<HlsSegment>) {
            val pending = segments.filter { it.uri !in downloadedUrls }
            val semaphore = Semaphore(4)
            val results = coroutineScope {
                pending.map { seg ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val dest = File(segDir, String.format("seg_%06d.bin", seqIndex + seg.index))
                            val raw = downloadBytesWithRetry(seg.uri, headers, referer, isCancelled)
                                ?: throw IllegalStateException("分片下载失败: ${seg.uri}")
                            val data = if (seg.key?.method == "AES-128") {
                                val keyBytes = keyCache.getOrPut(seg.key.uri) {
                                    val kb = downloadRawBytes(seg.key.uri, headers, referer)
                                    if (kb.size != 16) throw IllegalStateException("AES-128 密钥长度异常")
                                    kb
                                }
                                decryptAes128(raw, keyBytes, seg.key.ivHex, seg.index.toLong())
                            } else raw
                            dest.writeBytes(data)
                            if (seg.mapUri != null && !initWritten) {
                                val mapData = downloadRawBytes(seg.mapUri, headers, referer)
                                initFile.writeBytes(mapData)
                            }
                            downloadedUrls.add(seg.uri)
                            bytesDownloaded.addAndGet(data.size.toLong())
                            onProgress(bytesDownloaded.get(), if (totalEstimate > 0) maxOf(totalEstimate, bytesDownloaded.get()) else if (live) -1L else bytesDownloaded.get())
                            seg.index to dest
                        }
                    }
                }.awaitAll()
            }
            results.sortedBy { it.first }.forEach { segmentFiles.add(it.second) }
            seqIndex = maxOf(seqIndex, segments.size)
        }

        try {
            downloadSingleMapIfNeeded(initMap, initFile, headers, referer)
            processSegments(currentPlaylist.segments)
            if (live) {
                while (currentCoroutineContext().isActive && !stopRequests.contains(task.id) && !isCancelled()) {
                    if ((System.currentTimeMillis() - liveStart) / 1000 >= liveLimitSec) break
                    val waited = (currentPlaylist.targetDuration.takeIf { it > 0 } ?: 4) * 1000L
                    val startWait = System.currentTimeMillis()
                    while (System.currentTimeMillis() - startWait < waited) {
                        delay(500)
                        if (stopRequests.contains(task.id) || isCancelled()) break
                    }
                    if (stopRequests.contains(task.id) || isCancelled()) break
                    try {
                        val text = fetchText(task.url, headers, referer)
                        val p = HlsParser.parse(text, task.url)
                        if (p is FlowResult.Success) {
                            var pl = p.data
                            if (pl.isMaster) {
                                val v = pl.variants.firstOrNull { it.url == task.url } ?: pl.variants.maxByOrNull { it.bandwidth }
                                if (v != null) { val t2 = fetchText(v.url, headers, referer); val p2 = HlsParser.parse(t2, v.url); if (p2 is FlowResult.Success) pl = p2.data }
                            }
                            if (!pl.isMaster) {
                                currentPlaylist = pl
                                processSegments(pl.segments)
                                if (pl.ended) break
                            }
                        }
                    } catch (t: Throwable) { FLog.w("MEDIA", "live refresh failed: ${t.message}") }
                }
            }
            if (initFile.exists() && initFile.length() > 0) {
                val ordered = if (isMp4Init(initFile)) List(segmentFiles.size + 1) { if (it == 0) initFile else segmentFiles[it - 1] } else segmentFiles
                TsMerger.merge(ordered, outFile)
            } else {
                TsMerger.merge(segmentFiles, outFile)
            }
            try { segDir.deleteRecursively() } catch (_: Throwable) { }
            return FlowResult.Success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return FlowResult.Failure(ErrorCode.BRW_HLS, e.message)
        }
    }

    private suspend fun downloadSingleMapIfNeeded(initMap: String?, initFile: File, headers: Map<String, String>, referer: String) {
        if (!initMap.isNullOrBlank()) {
            try {
                val data = downloadRawBytes(initMap, headers, referer)
                initFile.writeBytes(data)
            } catch (_: Throwable) { }
        }
    }

    private suspend fun downloadDash(
        task: TaskEntity,
        onProgress: suspend (Long, Long) -> Unit,
        onStatus: suspend (String) -> Unit,
        isCancelled: () -> Boolean
    ): FlowResult<String> {
        val headers = HeadersJson.decode(task.headersJson)
        val referer = task.referer ?: task.url
        val info = fetchJsonSourceInfo(task)
        val xml = fetchText(task.url, headers, referer)
        val parsed = DashParser.parse(xml, task.url)
        if (parsed is FlowResult.Failure) return FlowResult.Failure(parsed.code, parsed.detail)
        val manifest = (parsed as FlowResult.Success).data
        if (manifest.drmProtected) return FlowResult.Failure(ErrorCode.BRW_PROTECTED, "DASH 流受 DRM 保护，不可下载")
        val audioOnly = info.optBoolean("audioOnly", false)
        val videoId = info.optString("videoTrackId", "")
        val audioId = info.optString("audioTrackId", "")
        val subtitleId = info.optString("subtitleTrackId", "")
        val videoTrack = manifest.videoTracks.firstOrNull { it.id == videoId } ?: manifest.videoTracks.firstOrNull()
        val audioTrack = manifest.audioTracks.firstOrNull { it.id == audioId } ?: manifest.audioTracks.firstOrNull()
        val subtitleTrack = manifest.subtitleTracks.firstOrNull { it.id == subtitleId } ?: manifest.subtitleTracks.firstOrNull()
        if (videoTrack == null && audioTrack == null) return FlowResult.Failure(ErrorCode.BRW_DASH, "未找到可下载轨道")

        val tempDir = File(storage.taskTempDir(task.id), "media").apply { mkdirs() }
        val allSegments = listOfNotNull(videoTrack?.takeIf { !audioOnly }, audioTrack).sumOf { it.segmentUrls.size.coerceAtLeast(1) }
        val bytesDownloaded = AtomicLong(0)
        val totalEstimate = listOfNotNull(videoTrack?.takeIf { !audioOnly }, audioTrack).sumOf { t ->
            if (t.bandwidth > 0 && t.durationMs > 0) (t.bandwidth / 8.0 * t.durationMs / 1000.0).toLong() else 0L
        }.takeIf { it > 0 } ?: -1L
        var segmentsDone = 0
        suspend fun progress(data: Long) {
            bytesDownloaded.addAndGet(data)
            segmentsDone++
            onProgress(bytesDownloaded.get(), if (totalEstimate > 0) maxOf(totalEstimate, bytesDownloaded.get()) else if (allSegments > 0) (bytesDownloaded.get() / allSegments * allSegments).coerceAtLeast(0) else bytesDownloaded.get())
            if (allSegments > 0) {
                val estTotal = if (totalEstimate > 0) totalEstimate else bytesDownloaded.get() * allSegments / segmentsDone.coerceAtLeast(1)
                onProgress(bytesDownloaded.get(), estTotal)
            }
        }

        suspend fun downloadTrack(track: DashTrack, outFile: File) {
            val tracker = File(tempDir, "${outFile.name}_parts").apply { mkdirs() }
            val parts = mutableListOf<File>()
            var idx = 0
            if (!track.initUrl.isNullOrBlank()) {
                val data = downloadBytesWithRetry(track.initUrl, headers, referer, isCancelled) ?: throw IllegalStateException("初始化分片失败")
                val f = File(tracker, String.format("init_%06d.bin", idx++))
                f.writeBytes(data); parts.add(f); progress(data.size.toLong())
            }
            if (track.segmentUrls.isEmpty()) throw IllegalStateException("轨道无分片")
            val semaphore = Semaphore(4)
            val results = coroutineScope {
                track.segmentUrls.mapIndexed { index, url ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val data = downloadBytesWithRetry(url, headers, referer, isCancelled) ?: throw IllegalStateException("分片下载失败 ($index)")
                            val f = File(tracker, String.format("seg_%06d.bin", index))
                            f.writeBytes(data)
                            progress(data.size.toLong())
                            index to f
                        }
                    }
                }.awaitAll()
            }
            results.sortedBy { it.first }.forEach { parts.add(it.second) }
            TsMerger.merge(parts, outFile)
            try { tracker.deleteRecursively() } catch (_: Throwable) { }
        }

        val videoFile = if (videoTrack != null && !audioOnly) File(tempDir, "video.mp4").also { downloadTrack(videoTrack, it) } else null
        val audioFile = if (audioTrack != null) File(tempDir, "audio.mp4").also { downloadTrack(audioTrack, it) } else null

        val settings = settingsRepo.snapshot()
        val finalDir = storage.resolveDir(task.dir, "video/mp4", settings.saveByType)
        val baseName = cleanBaseName(task.name)
        val finalFile: File = when {
            audioOnly && audioFile != null -> {
                val out = storage.uniqueFile(finalDir, "$baseName.m4a")
                if (!AudioExtractor.extract(audioFile, out)) {
                    val raw = storage.uniqueFile(finalDir, "$baseName.m4a")
                    audioFile.copyTo(raw, overwrite = true); raw
                } else out
            }
            videoFile != null && audioFile != null -> {
                val out = storage.uniqueFile(finalDir, "$baseName.mp4")
                if (Muxer.mux(videoFile, audioFile, out)) out else {
                    val fallback = storage.uniqueFile(finalDir, "$baseName.raw.mp4")
                    videoFile.copyTo(fallback, overwrite = true); fallback
                }
            }
            videoFile != null -> {
                val out = storage.uniqueFile(finalDir, "$baseName.mp4")
                if (!videoFile.renameTo(out)) videoFile.copyTo(out, overwrite = true)
                out
            }
            audioFile != null -> {
                val out = storage.uniqueFile(finalDir, "$baseName.m4a")
                if (!audioFile.renameTo(out)) audioFile.copyTo(out, overwrite = true)
                out
            }
            else -> return FlowResult.Failure(ErrorCode.BRW_DASH, "没有可下载轨道")
        }
        if (subtitleTrack != null && subtitleTrack.segmentUrls.isNotEmpty()) {
            try {
                val text = if (subtitleTrack.segmentUrls.size == 1) {
                    val u = subtitleTrack.segmentUrls.first()
                    if (u.endsWith(".vtt", true) || u.endsWith(".srt", true)) fetchText(u, headers, referer) else ""
                } else {
                    val sb = StringBuilder()
                    subtitleTrack.segmentUrls.forEach { u -> sb.append(fetchText(u, headers, referer)).append("\n") }
                    sb.toString()
                }
                if (text.isNotBlank()) SubtitleHandler.saveSubtitle(text, finalFile, "subtitle")
            } catch (t: Throwable) { FLog.w("MEDIA", "dash subtitle failed: ${t.message}") }
        }
        try { tempDir.deleteRecursively() } catch (_: Throwable) { }
        onProgress(finalFile.length(), finalFile.length())
        return FlowResult.Success(finalFile.absolutePath)
    }

    private suspend fun downloadBytesWithRetry(url: String, headers: Map<String, String>, referer: String, isCancelled: () -> Boolean): ByteArray? {
        val policy = RetryPolicy(maxRetries = 4, baseDelayMs = 800)
        for (attempt in 0..4) {
            if (isCancelled()) return null
            try {
                return downloadRawBytes(url, headers, referer)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                if (attempt >= 4) return null
                delay(policy.delayFor(attempt))
            }
        }
        return null
    }

    private suspend fun downloadRawBytes(url: String, headers: Map<String, String>, referer: String): ByteArray = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val builder = Request.Builder().url(url).get()
        RequestDecorator.decorate(builder, url, headers, referer)
        client.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val bytes = resp.body?.bytes() ?: throw IllegalStateException("空响应")
            limiter.acquire("__media__", bytes.size)
            bytes
        }
    }

    private suspend fun fetchSubtitleContent(url: String, headers: Map<String, String>, referer: String): String {
        val text = fetchText(url, headers, referer)
        if (text.trimStart().startsWith("#EXTM3U")) {
            val parsed = HlsParser.parse(text, url)
            if (parsed is FlowResult.Success && !parsed.data.isMaster) {
                val sb = StringBuilder("WEBVTT\n\n")
                parsed.data.segments.forEachIndexed { idx, seg ->
                    try {
                        val part = fetchText(seg.uri, headers, referer)
                        sb.append(part.replace("WEBVTT", "").trim()).append("\n\n")
                    } catch (_: Throwable) { }
                }
                return sb.toString()
            }
        }
        return text
    }

    private fun decryptAes128(data: ByteArray, key: ByteArray, ivHex: String, sequence: Long): ByteArray {
        val iv = if (ivHex.isNotBlank()) {
            val clean = ivHex.removePrefix("0x").removePrefix("0X")
            val hex = clean.padStart(32, '0').takeLast(32)
            ByteArray(16) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        } else {
            val ivBytes = ByteArray(16)
            var seq = sequence
            for (i in 15 downTo 8) {
                ivBytes[i] = (seq and 0xFF).toByte()
                seq = seq shr 8
            }
            ivBytes
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    private fun isMp4Init(file: File): Boolean {
        return try {
            val buf = ByteArray(12)
            file.inputStream().use { it.read(buf) }
            String(buf, 4, 4, Charsets.US_ASCII) == "ftyp"
        } catch (_: Throwable) { false }
    }

    private fun moveAsOutput(raw: File, finalDir: File, baseName: String): File {
        val isTs = TsMerger.isTransportStream(raw)
        val ext = if (isTs) "ts" else "mp4"
        val out = storage.uniqueFile(finalDir, "$baseName.$ext")
        if (!raw.renameTo(out)) raw.copyTo(out, overwrite = true)
        return out
    }

    private fun cleanBaseName(name: String): String {
        val base = name.substringBeforeLast('.').ifBlank { name }
        val lowered = base.lowercase()
        return if (lowered == "index" || lowered == "playlist" || lowered == "master" || lowered == "video" || lowered == "stream") "video_${System.currentTimeMillis()}" else base
    }
}
