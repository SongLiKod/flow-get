package com.flowget.app.core.sniffer

import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.ErrorCode
import java.net.URI
import java.util.Locale

data class HlsVariant(
    val url: String,
    val bandwidth: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val resolution: String = "",
    val codecs: String = "",
    val name: String = "",
    val audioGroup: String = "",
    val subtitleGroup: String = ""
) {
    val qualityLabel: String get() = when {
        name.isNotBlank() -> name
        resolution.isNotBlank() -> resolution
        height > 0 -> "${height}p"
        bandwidth > 0 -> "${bandwidth / 1000} kbps"
        else -> "自动"
    }
}

data class HlsSubtitle(val url: String, val language: String, val name: String, val group: String = "", val isDefault: Boolean = false)
data class HlsAudioTrack(val url: String, val language: String, val name: String, val group: String = "", val isDefault: Boolean = false)
data class HlsKey(val method: String = "NONE", val uri: String = "", val ivHex: String = "")
data class HlsSegment(
    val index: Int, val uri: String, val duration: Double = 0.0,
    val key: HlsKey? = null, val mapUri: String? = null, val discontinuity: Boolean = false
)

data class HlsPlaylist(
    val baseUrl: String,
    val isMaster: Boolean = false,
    val variants: List<HlsVariant> = emptyList(),
    val segments: List<HlsSegment> = emptyList(),
    val targetDuration: Int = 0,
    val totalDuration: Double = 0.0,
    val drmProtected: Boolean = false,
    val encryption: String = "NONE",
    val initMapUri: String? = null,
    val subtitles: List<HlsSubtitle> = emptyList(),
    val audioTracks: List<HlsAudioTrack> = emptyList(),
    val ended: Boolean = true,
    val version: Int = 3,
    val mediaSequence: Int = 0
)

/** HLS/m3u8 解析：主清单/媒体清单、多码率变体、EXT-X-KEY（AES-128）、EXT-X-MAP、字幕与音轨。 */
object HlsParser {
    fun parse(text: String, baseUrl: String): FlowResult<HlsPlaylist> {
        try {
            val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (lines.isEmpty()) return FlowResult.Failure(ErrorCode.BRW_HLS, "清单为空")
            val isMaster = lines.any { it.startsWith("#EXT-X-STREAM-INF") }
            return if (isMaster) parseMaster(lines, baseUrl) else parseMedia(lines, baseUrl)
        } catch (e: Exception) {
            return FlowResult.Failure(ErrorCode.BRW_HLS, e.message)
        }
    }

    private fun parseMaster(lines: List<String>, baseUrl: String): FlowResult<HlsPlaylist> {
        val variants = mutableListOf<HlsVariant>()
        val media = mutableListOf<Pair<Map<String, String>, String>>() // attrs + uri
        var pending: Map<String, String>? = null
        var version = 3
        var drm = false
        var encryption = "NONE"
        lines.forEach { line ->
            when {
                line.startsWith("#EXT-X-VERSION:") -> version = line.substringAfter(':').trim().toIntOrNull() ?: 3
                line.startsWith("#EXT-X-SESSION-KEY:") -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    val method = attrs["METHOD"]?.uppercase() ?: ""
                    if (method.isNotBlank() && method != "NONE" && method != "AES-128") {
                        drm = true
                        encryption = method
                    }
                }
                line.startsWith("#EXT-X-STREAM-INF:") -> pending = parseAttributes(line.substringAfter(':'))
                line.startsWith("#EXT-X-MEDIA:") -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    if (attrs["TYPE"] == "SUBTITLES" && !attrs["URI"].isNullOrBlank()) {
                        media.add(attrs to resolve(baseUrl, attrs["URI"]!!))
                    }
                }
                line.startsWith("#") -> { }
                else -> {
                    val attrs = pending
                    if (attrs != null) {
                        val res = attrs["RESOLUTION"] ?: ""
                        val (w, h) = if (res.contains('x')) res.substringBefore('x').toIntOrNull() to res.substringAfter('x').toIntOrNull() else null to null
                        variants.add(
                            HlsVariant(
                                url = resolve(baseUrl, line),
                                bandwidth = attrs["BANDWIDTH"]?.toLongOrNull() ?: 0,
                                width = w ?: 0, height = h ?: 0, resolution = res,
                                codecs = attrs["CODECS"] ?: "", name = attrs["NAME"] ?: "",
                                audioGroup = attrs["AUDIO"] ?: "", subtitleGroup = attrs["SUBTITLES"] ?: ""
                            )
                        )
                        pending = null
                    }
                }
            }
        }
        // audio renditions
        val audioTracks = lines.filter { it.startsWith("#EXT-X-MEDIA:") }.map { parseAttributes(it.substringAfter(':')) }
            .filter { it["TYPE"] == "AUDIO" && !it["URI"].isNullOrBlank() }
        val subtitles = media.filter { it.first["TYPE"] == "SUBTITLES" }.map { (attrs, url) ->
            HlsSubtitle(url, attrs["LANGUAGE"] ?: "", attrs["NAME"] ?: attrs["LANGUAGE"] ?: "字幕", attrs["GROUP-ID"] ?: "", attrs["DEFAULT"] == "YES")
        }
        val audioList = lines.filter { it.startsWith("#EXT-X-MEDIA:") }.map { parseAttributes(it.substringAfter(':')) }
            .filter { it["TYPE"] == "AUDIO" && !it["URI"].isNullOrBlank() }.map { attrs ->
                HlsAudioTrack(resolve(baseUrl, attrs["URI"]!!), attrs["LANGUAGE"] ?: "", attrs["NAME"] ?: "音轨", attrs["GROUP-ID"] ?: "", attrs["DEFAULT"] == "YES")
            }
        if (variants.isEmpty()) return FlowResult.Failure(ErrorCode.BRW_HLS, "主清单中没有可用清晰度")
        return FlowResult.Success(
            HlsPlaylist(
                baseUrl = baseUrl, isMaster = true, variants = variants.sortedByDescending { it.bandwidth },
                subtitles = subtitles, audioTracks = audioList, version = version,
                drmProtected = drm, encryption = encryption
            )
        )
    }

    private fun parseMedia(lines: List<String>, baseUrl: String): FlowResult<HlsPlaylist> {
        val segments = mutableListOf<HlsSegment>()
        var currentKey: HlsKey? = null
        var currentMap: String? = null
        var pendingDuration = 0.0
        var pendingDiscontinuity = false
        var sequence = 0
        var totalDuration = 0.0
        var targetDuration = 0
        var drm = false
        var encrypted = "NONE"
        var initMap: String? = null
        var ended = false
        var version = 3
        var mediaSequence = 0
        var pendingVariant = false
        val subtitles = mutableListOf<HlsSubtitle>()
        val audioTracks = mutableListOf<HlsAudioTrack>()
        var pendingMediaAttrs: Map<String, String>? = null

        lines.forEach { line ->
            when {
                line.startsWith("#EXT-X-VERSION:") -> version = line.substringAfter(':').trim().toIntOrNull() ?: 3
                line.startsWith("#EXT-X-TARGETDURATION:") -> targetDuration = line.substringAfter(':').trim().toIntOrNull() ?: 0
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSequence = line.substringAfter(':').trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
                    sequence = mediaSequence
                }
                line.startsWith("#EXT-X-ENDLIST") -> ended = true
                line.startsWith("#EXT-X-DISCONTINUITY") -> pendingDiscontinuity = true
                line.startsWith("#EXT-X-STREAM-INF:") -> pendingVariant = true // 混合清单容错
                line.startsWith("#EXT-X-MEDIA:") -> pendingMediaAttrs = parseAttributes(line.substringAfter(':'))
                line.startsWith("#EXTINF:") -> {
                    pendingDuration = line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    val method = attrs["METHOD"]?.uppercase() ?: "NONE"
                    when (method) {
                        "NONE" -> { currentKey = null; encrypted = "NONE" }
                        "AES-128" -> {
                            val uri = attrs["URI"]
                            if (!uri.isNullOrBlank()) {
                                currentKey = HlsKey("AES-128", resolve(baseUrl, uri), attrs["IV"] ?: "")
                                encrypted = "AES-128"
                            }
                        }
                        else -> {
                            drm = true
                            encrypted = method
                            currentKey = HlsKey(method, attrs["URI"]?.let { resolve(baseUrl, it) } ?: "", attrs["IV"] ?: "")
                        }
                    }
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    val uri = attrs["URI"]
                    if (!uri.isNullOrBlank()) {
                        currentMap = resolve(baseUrl, uri)
                        if (initMap == null) initMap = currentMap
                    }
                }
                line.startsWith("#EXT-X-SESSION-KEY:") -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    val method = attrs["METHOD"]?.uppercase() ?: ""
                    if (method.isNotBlank() && method != "NONE" && method != "AES-128") { drm = true; encrypted = method }
                }
                line.startsWith("#") -> { }
                else -> {
                    if (pendingVariant) {
                        pendingVariant = false
                    } else if (pendingMediaAttrs != null) {
                        val attrs = pendingMediaAttrs
                        pendingMediaAttrs = null
                        val uri = resolve(baseUrl, line)
                        if (attrs["TYPE"] == "SUBTITLES") subtitles.add(HlsSubtitle(uri, attrs["LANGUAGE"] ?: "", attrs["NAME"] ?: "字幕", attrs["GROUP-ID"] ?: "", attrs["DEFAULT"] == "YES"))
                        else if (attrs["TYPE"] == "AUDIO") audioTracks.add(HlsAudioTrack(uri, attrs["LANGUAGE"] ?: "", attrs["NAME"] ?: "音轨", attrs["GROUP-ID"] ?: "", attrs["DEFAULT"] == "YES"))
                    } else {
                        val uri = resolve(baseUrl, line)
                        val isMap = uri == currentMap && segments.isEmpty() && pendingDuration == 0.0
                        if (!isMap) {
                            segments.add(
                                HlsSegment(
                                    index = sequence, uri = uri, duration = pendingDuration,
                                    key = currentKey, mapUri = currentMap,
                                    discontinuity = pendingDiscontinuity
                                )
                            )
                            totalDuration += pendingDuration
                            sequence++
                            pendingDuration = 0.0
                            pendingDiscontinuity = false
                        }
                    }
                }
            }
        }
        if (segments.isEmpty()) return FlowResult.Failure(ErrorCode.BRW_HLS, "媒体清单中没有分片")
        return FlowResult.Success(
            HlsPlaylist(
                baseUrl = baseUrl, isMaster = false, segments = segments, targetDuration = targetDuration,
                totalDuration = totalDuration, drmProtected = drm, encryption = encrypted,
                initMapUri = initMap, subtitles = subtitles, audioTracks = audioTracks, ended = ended, version = version,
                mediaSequence = mediaSequence
            )
        )
    }

    fun parseAttributes(text: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val regex = Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)")
        regex.findAll(text).forEach { m ->
            val key = m.groupValues[1]
            val value = m.groupValues[2].trim().trim('"')
            map[key] = value
        }
        return map
    }

    fun resolve(baseUrl: String, ref: String): String {
        val trimmed = ref.trim()
        return try {
            URI(baseUrl).resolve(trimmed.replace(" ", "%20")).toString()
        } catch (_: Throwable) {
            if (trimmed.startsWith("http")) trimmed else baseUrl.substringBeforeLast('/') + "/" + trimmed
        }
    }

    fun formatLabel(v: HlsVariant): String {
        val res = if (v.resolution.isNotBlank()) v.resolution else if (v.height > 0) "${v.height}p" else ""
        val bw = if (v.bandwidth > 0) String.format(Locale.US, "%.1f Mbps", v.bandwidth / 1_000_000.0) else ""
        return listOf(res, bw).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "自动" }
    }
}
