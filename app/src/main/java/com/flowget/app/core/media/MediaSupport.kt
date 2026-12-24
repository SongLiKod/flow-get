package com.flowget.app.core.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import com.flowget.app.core.common.FLog
import java.io.File
import java.nio.ByteBuffer

data class MediaMeta(
    val durationMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val bitrate: Long = 0,
    val mimeType: String = "",
    val title: String = "",
    val artist: String = ""
)

/** 媒体元信息读取：时长、分辨率、码率、编码。 */
object MediaProbe {
    fun probe(file: File): MediaMeta {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            MediaMeta(
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
                bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0,
                mimeType = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty(),
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
            )
        } catch (_: Throwable) { MediaMeta() } finally {
            try { retriever.release() } catch (_: Throwable) { }
        }
    }
}

enum class MediaCategory { VIDEO, AUDIO, IMAGE, DOCUMENT, ARCHIVE, APP, OTHER }

/** 媒体类型识别：MIME + 扩展名 + 魔数三重判定。 */
object MediaTypeResolver {
    fun resolve(file: File, mimeHint: String? = null): MediaCategory {
        val ext = file.extension.lowercase()
        val fromExt = when (ext) {
            "mp4", "mkv", "webm", "avi", "mov", "flv", "ts", "m4v", "3gp", "m3u8", "mpd" -> MediaCategory.VIDEO
            "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma" -> MediaCategory.AUDIO
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "avif", "heic" -> MediaCategory.IMAGE
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "epub", "csv" -> MediaCategory.DOCUMENT
            "zip", "rar", "7z", "tar", "gz", "bz2", "xz" -> MediaCategory.ARCHIVE
            "apk", "xapk", "apks" -> MediaCategory.APP
            else -> null
        }
        if (fromExt != null && fromExt != MediaCategory.OTHER) return fromExt
        val mime = (mimeHint ?: "").lowercase()
        when {
            mime.startsWith("video/") -> return MediaCategory.VIDEO
            mime.startsWith("audio/") -> return MediaCategory.AUDIO
            mime.startsWith("image/") -> return MediaCategory.IMAGE
            mime.contains("pdf") || mime.startsWith("text/") || mime.contains("word") || mime.contains("sheet") -> return MediaCategory.DOCUMENT
            mime.contains("zip") || mime.contains("rar") || mime.contains("7z") -> return MediaCategory.ARCHIVE
            mime.contains("android.package") -> return MediaCategory.APP
        }
        val magic = try {
            val buf = ByteArray(12)
            file.inputStream().use { it.read(buf) }
            buf
        } catch (_: Throwable) { ByteArray(0) }
        return when {
            magic.size >= 8 && magic[4].toInt().toChar() == 'f' && magic[5].toInt().toChar() == 't' && magic[6].toInt().toChar() == 'y' && magic[7].toInt().toChar() == 'p' -> MediaCategory.VIDEO
            magic.size >= 4 && magic[0].toInt() == 0xFF && (magic[1].toInt() and 0xF6) == 0xF0 -> MediaCategory.AUDIO
            magic.size >= 4 && magic[0].toInt() == 0x49 && magic[1].toInt() == 0x44 && magic[2].toInt() == 0x33 -> MediaCategory.AUDIO
            magic.size >= 8 && magic[0].toInt() == 0x89 && magic[1].toInt() == 0x50 && magic[2].toInt() == 0x4E && magic[3].toInt() == 0x47 -> MediaCategory.IMAGE
            magic.size >= 2 && magic[0].toInt() == 0xFF && magic[1].toInt() == 0xD8 -> MediaCategory.IMAGE
            magic.size >= 4 && magic[0].toInt() == 0x50 && magic[1].toInt() == 0x4B -> MediaCategory.ARCHIVE
            magic.size >= 3 && magic[0].toInt().toChar() == 'R' && magic[1].toInt().toChar() == 'a' && magic[2].toInt().toChar() == 'r' -> MediaCategory.ARCHIVE
            magic.size >= 6 && magic[0].toInt() == 0x37 && magic[1].toInt() == 0x7A -> MediaCategory.ARCHIVE
            magic.size >= 4 && magic[0].toInt().toChar() == '%' && magic[1].toInt().toChar() == 'P' -> MediaCategory.DOCUMENT
            else -> MediaCategory.OTHER
        }
    }

    fun mediaKind(category: MediaCategory): String? = when (category) {
        MediaCategory.VIDEO -> "VIDEO"
        MediaCategory.AUDIO -> "AUDIO"
        MediaCategory.IMAGE -> "IMAGE"
        MediaCategory.DOCUMENT -> "DOC"
        else -> null
    }
}

/** ts 合并：二进制顺序拼接，处理 EXT-X-DISCONTINUITY（TS 播放器可兼容）。 */
object TsMerger {
    fun merge(parts: List<File>, output: File) {
        output.parentFile?.mkdirs()
        output.outputStream().buffered(256 * 1024).use { out ->
            val buf = ByteArray(256 * 1024)
            for (part in parts) {
                if (!part.exists()) continue
                part.inputStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
        }
    }

    fun isTransportStream(file: File): Boolean {
        return try {
            file.inputStream().use { input ->
                val b = input.read()
                b == 0x47
            }
        } catch (_: Throwable) { false }
    }
}

/** DASH 音视频合并 / 容器转换 / 音频提取：Media3 无 ffmpeg 时使用 MediaExtractor + MediaMuxer 无重编码重封装。 */
object Muxer {
    fun mux(videoFile: File, audioFile: File, outputFile: File): Boolean {
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        return try {
            videoExtractor = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
            audioExtractor = if (audioFile.exists() && audioFile.length() > 0) MediaExtractor().apply { setDataSource(audioFile.absolutePath) } else null
            val videoTrack = findTrack(videoExtractor, "video/")
            val audioTrack = audioExtractor?.let { findTrack(it, "audio/") } ?: -1
            val fallbackAudioTrack = if (videoTrack < 0) findTrack(videoExtractor, "audio/") else -1
            val vTrack = if (videoTrack >= 0) videoTrack else fallbackAudioTrack
            if (vTrack < 0 && audioTrack < 0) return false
            if (vTrack >= 0) videoExtractor.selectTrack(vTrack)
            if (audioTrack >= 0 && audioExtractor != null) audioExtractor.selectTrack(audioTrack)
            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var outVideoTrack = -1
            var outAudioTrack = -1
            if (vTrack >= 0) {
                val fmt = videoExtractor.getTrackFormat(vTrack)
                outVideoTrack = muxer.addTrack(fmt)
            }
            if (audioTrack >= 0 && audioExtractor != null) {
                val fmt = audioExtractor.getTrackFormat(audioTrack)
                outAudioTrack = muxer.addTrack(fmt)
            }
            muxer.start()
            val buffer = ByteBuffer.allocate(2 * 1024 * 1024)
            val info = android.media.MediaCodec.BufferInfo()
            var videoDone = vTrack < 0
            var audioDone = audioTrack < 0
            val videoStartTime = if (vTrack >= 0) videoExtractor.getSampleTime().coerceAtLeast(0) else 0
            val audioStartTime = if (audioTrack >= 0 && audioExtractor != null) audioExtractor.getSampleTime().coerceAtLeast(0) else 0
            while (!videoDone || !audioDone) {
                val vTime = if (!videoDone) videoExtractor.getSampleTime() else Long.MAX_VALUE
                val aTime = if (!audioDone && audioExtractor != null) audioExtractor.getSampleTime() else Long.MAX_VALUE
                val smallest = minOf(vTime, aTime)
                if (smallest == Long.MAX_VALUE) break
                try {
                    if (vTime <= aTime) {
                        buffer.clear()
                        val size = videoExtractor.readSampleData(buffer, 0)
                        if (size < 0) { videoDone = true; continue }
                        val flags = if (videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        info.set(0, size, videoExtractor.sampleTime - videoStartTime, flags)
                        muxer.writeSampleData(outVideoTrack, buffer, info)
                        videoExtractor.advance()
                    } else if (audioExtractor != null) {
                        buffer.clear()
                        val size = audioExtractor.readSampleData(buffer, 0)
                        if (size < 0) { audioDone = true; continue }
                        info.set(0, size, (audioExtractor.sampleTime - audioStartTime).coerceAtLeast(0), 0)
                        muxer.writeSampleData(outAudioTrack, buffer, info)
                        audioExtractor.advance()
                    }
                } catch (_: Throwable) { break }
            }
            muxer.stop()
            outputFile.exists() && outputFile.length() > 0
        } catch (t: Throwable) {
            FLog.w("MUX", "mux failed: ${t.message}")
            try { if (outputFile.exists()) outputFile.delete() } catch (_: Throwable) { }
            false
        } finally {
            try { muxer?.release() } catch (_: Throwable) { }
            try { videoExtractor?.release() } catch (_: Throwable) { }
            try { audioExtractor?.release() } catch (_: Throwable) { }
        }
    }

    private fun findTrack(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return -1
    }
}

/** 纯音频提取：从视频/流媒体中导出 m4a（或直接复制 mp3）。 */
object AudioExtractor {
    fun extract(input: File, output: File): Boolean {
        if (input.extension.lowercase() == "mp3") {
            return try { input.copyTo(output, overwrite = true); true } catch (_: Throwable) { false }
        }
        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        return try {
            extractor = MediaExtractor().apply { setDataSource(input.absolutePath) }
            var audioTrack = -1
            var mime = ""
            for (i in 0 until extractor.trackCount) {
                val m = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) { audioTrack = i; mime = m; break }
            }
            if (audioTrack < 0) return false
            extractor.selectTrack(audioTrack)
            output.parentFile?.mkdirs()
            if (output.exists()) output.delete()
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrack = muxer.addTrack(extractor.getTrackFormat(audioTrack))
            muxer.start()
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = android.media.MediaCodec.BufferInfo()
            val start = extractor.sampleTime.coerceAtLeast(0)
            while (true) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.set(0, size, (extractor.sampleTime - start).coerceAtLeast(0), 0)
                muxer.writeSampleData(outTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
            output.exists() && output.length() > 0
        } catch (t: Throwable) {
            FLog.w("AUDIO", "extract failed: ${t.message}")
            try { if (output.exists()) output.delete() } catch (_: Throwable) { }
            false
        } finally {
            try { muxer?.release() } catch (_: Throwable) { }
            try { extractor?.release() } catch (_: Throwable) { }
        }
    }
}

/** 字幕处理：VTT/SRT 下载、格式互转、与媒体同名同目录。 */
object SubtitleHandler {
    fun saveSubtitle(content: String, mediaFile: File, hintName: String): File {
        val base = mediaFile.nameWithoutExtension
        val trimmed = content.trim()
        val isVtt = trimmed.startsWith("WEBVTT", true) || trimmed.contains("-->") && trimmed.contains(".") && Regex("\\d{2}:\\d{2}:\\d{2}\\.\\d{3}").containsMatchIn(trimmed)
        val isSrt = !trimmed.startsWith("WEBVTT", true) && Regex("\\d{2}:\\d{2}:\\d{2},\\d{3}").containsMatchIn(trimmed)
        val ext = if (isSrt) "srt" else "vtt"
        val out = File(mediaFile.parentFile, "$base.$ext")
        try { out.writeText(if (isSrt) srtToVtt(trimmed) else if (!isVtt) "WEBVTT\n\n" + trimmed else trimmed) } catch (_: Throwable) { }
        return out
    }

    fun srtToVtt(srt: String): String {
        val converted = srt.replace(Regex("(\\d{2}:\\d{2}:\\d{2}),(\\d{3})"), "$1.$2")
        return "WEBVTT\n\n$converted"
    }

    fun vttToSrt(vtt: String): String {
        return vtt.removePrefix("WEBVTT").trim().replace(Regex("(\\d{2}:\\d{2}:\\d{2})\\.(\\d{3})"), "$1,$2")
    }

    fun isSubtitleUrl(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return path.endsWith(".vtt") || path.endsWith(".srt") || path.endsWith("subtitle") || path.contains("subtitle")
    }
}
