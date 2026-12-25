package com.flowget.app.core.sniffer

import android.net.Uri
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.IdGenerator
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.core.network.RequestDecorator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

enum class MediaKind { HLS, DASH, DIRECT_VIDEO, DIRECT_AUDIO, IMAGE, BLOB, UNKNOWN }

data class MediaCandidate(
    val id: String = IdGenerator.newId(),
    val url: String,
    val kind: MediaKind,
    val mimeType: String = "",
    val title: String = "",
    val pageUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val blob: Boolean = false,
    val protected: Boolean = false,
    val discoveredAt: Long = System.currentTimeMillis()
)

data class MediaQuality(
    val id: String,
    val label: String,
    val url: String,
    val format: String,
    val mimeType: String = "",
    val bandwidth: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val sizeEstimate: Long = -1,
    val codecs: String = "",
    val audioUrl: String? = null,
    val audioTrackId: String? = null,
    val subtitleUrl: String? = null,
    val subtitleTrackId: String? = null,
    val audioOnly: Boolean = false,
    val extraJson: String = ""
)

data class ResolvedMedia(
    val sourceUrl: String,
    val title: String,
    val type: String, // HLS / DASH / DIRECT
    val qualities: List<MediaQuality>,
    val subtitles: List<HlsSubtitle> = emptyList(),
    val audioTracks: List<HlsAudioTrack> = emptyList(),
    val drmProtected: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val error: String? = null
)

/** 请求嗅探：捕获 URL/Header/Content-Type，按扩展名与 MIME 判定媒体；分片聚合到同一媒体条目。 */
class MediaSniffer {
    private val _candidates = MutableStateFlow<List<MediaCandidate>>(emptyList())
    val candidates: StateFlow<List<MediaCandidate>> = _candidates.asStateFlow()
    private val _blobs = MutableStateFlow<List<MediaCandidate>>(emptyList())
    val blobs: StateFlow<List<MediaCandidate>> = _blobs.asStateFlow()

    fun clear() {
        _candidates.value = emptyList()
        _blobs.value = emptyList()
    }

    fun onRequest(url: String, mimeType: String?, headers: Map<String, String> = emptyMap(), pageUrl: String = ""): MediaCandidate? {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank() || cleanUrl.startsWith("data:", true) || cleanUrl.startsWith("blob:", true)) return null
        if (isTracker(cleanUrl)) return null
        val kind = classify(cleanUrl, mimeType) ?: return null
        // 只保留对媒体访问必要的头部，避免把 WebView 的 Accept-Encoding/Range 等带入 OkHttp 破坏解析
        val safeHeaders = headers.filterKeys { key ->
            key.lowercase() in setOf("cookie", "referer", "user-agent", "origin", "authorization")
        }
        val candidate = MediaCandidate(
            url = cleanUrl, kind = kind, mimeType = mimeType.orEmpty(),
            title = guessTitle(cleanUrl, pageUrl), pageUrl = pageUrl, headers = safeHeaders
        )
        addCandidate(candidate)
        return candidate
    }

    fun onJsHint(url: String, kindHint: String = "", mime: String = "", pageUrl: String = ""): MediaCandidate? {
        val clean = url.trim().replace("\\u0026", "&").replace("\\/", "/")
        if (clean.isBlank()) return null
        if (clean.startsWith("blob:", true)) {
            val candidate = MediaCandidate(url = clean, kind = MediaKind.BLOB, mimeType = mime, title = "Blob 媒体（需录制兜底）", pageUrl = pageUrl, blob = true)
            addBlob(candidate)
            return candidate
        }
        val kind = classify(clean, mime) ?: when (kindHint.lowercase()) {
            "hls", "m3u8" -> MediaKind.HLS
            "dash", "mpd" -> MediaKind.DASH
            "video" -> MediaKind.DIRECT_VIDEO
            "audio" -> MediaKind.DIRECT_AUDIO
            else -> null
        } ?: return null
        if (kind == MediaKind.HLS && clean.contains(".ts", true)) return null
        val candidate = MediaCandidate(url = clean, kind = kind, mimeType = mime, title = guessTitle(clean, pageUrl), pageUrl = pageUrl)
        addCandidate(candidate)
        return candidate
    }

    fun addBlob(candidate: MediaCandidate) {
        if (_blobs.value.none { it.url == candidate.url }) {
            _blobs.value = (_blobs.value + candidate).takeLast(30)
        }
    }

    private fun addCandidate(candidate: MediaCandidate) {
        val current = _candidates.value
        if (current.any { it.url == candidate.url }) return
        // 分片聚合：同 host + 目录前缀的 ts/m4s 不单独展示
        val seg = isSegment(candidate.url)
        if (seg) {
            val prefix = candidate.url.substringBeforeLast('/')
            val existing = current.firstOrNull { it.kind == MediaKind.HLS && it.url.substringBeforeLast('/').startsWith(prefix.take(prefix.length - 2).ifBlank { prefix }) }
            if (existing != null) return
        }
        _candidates.value = (current + candidate).takeLast(200)
    }

    fun classify(url: String, mime: String?): MediaKind? {
        val m = mime?.lowercase().orEmpty()
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            m.contains("mpegurl") || path.endsWith(".m3u8") || path.endsWith(".m3u") -> MediaKind.HLS
            m.contains("dash+xml") || path.endsWith(".mpd") -> MediaKind.DASH
            m.startsWith("video/") || path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".mkv") || path.endsWith(".mov") || path.endsWith(".flv") -> MediaKind.DIRECT_VIDEO
            m.startsWith("audio/") || path.endsWith(".mp3") || path.endsWith(".m4a") || path.endsWith(".aac") || path.endsWith(".flac") || path.endsWith(".wav") || path.endsWith(".ogg") || path.endsWith(".opus") -> MediaKind.DIRECT_AUDIO
            m.startsWith("image/") || path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp") || path.endsWith(".gif") -> MediaKind.IMAGE
            isSegment(url) -> null
            else -> null
        }
    }

    private fun isSegment(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return Regex("\\.(ts|m4s|aac|fmp4|cmfv|cmfa)$").containsMatchIn(path) || path.contains("/seg-") || path.contains("segment")
    }

    private fun guessTitle(url: String, pageUrl: String): String {
        val name = Uri.parse(url).lastPathSegment?.takeIf { it.isNotBlank() && it.length < 80 }
        val host = try { Uri.parse(pageUrl.ifBlank { url }).host } catch (_: Throwable) { null }
        return name ?: host ?: "媒体资源"
    }

    private fun isTracker(url: String): Boolean {
        val lower = url.lowercase()
        return listOf("google-analytics", "googletagmanager", "doubleclick", "facebook.net/tr", "scorecardresearch", "umeng", "cnzz", "baidu.com/hm.js", "adsystem").any { lower.contains(it) }
    }

    fun removeCandidate(id: String) {
        _candidates.value = _candidates.value.filterNot { it.id == id }
    }

    fun candidatesByKind(kind: MediaKind): List<MediaCandidate> = _candidates.value.filter { it.kind == kind }
}

/** 嗅探结果 → 可下载计划（清晰度聚合/大小预估/轨道清单/DRM 判定）。 */
class MediaResolver {
    private val client: OkHttpClient get() = HttpClientFactory.forDownload()

    suspend fun resolve(candidate: MediaCandidate): ResolvedMedia = withContext(Dispatchers.IO) {
        try {
            when (candidate.kind) {
                MediaKind.HLS -> resolveHls(candidate)
                MediaKind.DASH -> resolveDash(candidate)
                MediaKind.BLOB -> ResolvedMedia(candidate.url, candidate.title, "DIRECT", emptyList(), error = "Blob 媒体需使用录制兜底")
                MediaKind.IMAGE -> resolveDirect(candidate)
                else -> resolveDirect(candidate)
            }
        } catch (e: Exception) {
            ResolvedMedia(candidate.url, candidate.title, "DIRECT", emptyList(), headers = candidate.headers, error = e.message ?: "媒体解析失败")
        }
    }

    private fun fetchText(url: String, headers: Map<String, String>, referer: String?): String {
        val builder = Request.Builder().url(url).get()
        RequestDecorator.decorate(builder, url, headers, referer)
        client.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return resp.body?.string() ?: throw IllegalStateException("空响应")
        }
    }

    private fun resolveHls(candidate: MediaCandidate): ResolvedMedia {
        val text = fetchText(candidate.url, candidate.headers, candidate.pageUrl.ifBlank { null })
        val parsed = HlsParser.parse(text, candidate.url)
        if (parsed is FlowResult.Failure) return ResolvedMedia(candidate.url, candidate.title, "HLS", emptyList(), headers = candidate.headers, error = parsed.detail ?: "HLS 解析失败")
        val playlist = (parsed as FlowResult.Success).data
        if (playlist.drmProtected) {
            return ResolvedMedia(candidate.url, candidate.title, "HLS", emptyList(), drmProtected = true, headers = candidate.headers, error = "DRM/受保护流不可下载（${playlist.encryption}）")
        }
        if (playlist.isMaster) {
            val qualities = playlist.variants.mapIndexed { idx, v ->
                var duration = 0.0
                // 尝试获取该变体时长以估算大小（失败不影响主流程）
                try {
                    val mediaText = fetchText(v.url, candidate.headers, candidate.pageUrl.ifBlank { null })
                    val media = HlsParser.parse(mediaText, v.url)
                    if (media is FlowResult.Success && !media.data.isMaster) duration = media.data.totalDuration
                } catch (_: Throwable) { }
                val size = if (v.bandwidth > 0 && duration > 0) (v.bandwidth / 8.0 * duration).toLong() else -1L
                val audio = playlist.audioTracks.firstOrNull { it.group == v.audioGroup && it.isDefault }
                    ?: playlist.audioTracks.firstOrNull { it.group == v.audioGroup }
                val subtitle = playlist.subtitles.firstOrNull { it.group == v.subtitleGroup } ?: playlist.subtitles.firstOrNull()
                MediaQuality(
                    id = "hls_$idx", label = HlsParser.formatLabel(v), url = v.url,
                    format = if (v.codecs.contains("mp4a", true) || v.url.contains(".aac", true)) "m3u8" else "m3u8",
                    mimeType = "application/vnd.apple.mpegurl", bandwidth = v.bandwidth,
                    width = v.width, height = v.height, sizeEstimate = size, codecs = v.codecs,
                    audioUrl = audio?.url, subtitleUrl = subtitle?.url,
                    extraJson = "{\"variantUrl\":\"${v.url.replace("\"", "\\\"")}\",\"bandwidth\":${v.bandwidth}}"
                )
            }
            return ResolvedMedia(
                sourceUrl = candidate.url, title = candidate.title, type = "HLS", qualities = qualities,
                subtitles = playlist.subtitles, audioTracks = playlist.audioTracks,
                drmProtected = playlist.drmProtected, headers = candidate.headers
            )
        } else {
            if (playlist.drmProtected) {
                return ResolvedMedia(candidate.url, candidate.title, "HLS", emptyList(), drmProtected = true, headers = candidate.headers, error = "DRM/受保护流不可下载")
            }
            val size = estimateFromSegments(playlist)
            val label = if (playlist.totalDuration > 0) "自动 · ${formatDuration(playlist.totalDuration)}" else "自动"
            val quality = MediaQuality(
                id = "hls_single", label = label, url = candidate.url, format = "m3u8",
                mimeType = "application/vnd.apple.mpegurl", sizeEstimate = size,
                subtitleUrl = playlist.subtitles.firstOrNull()?.url,
                extraJson = "{\"variantUrl\":\"${candidate.url.replace("\"", "\\\"")}\"}"
            )
            return ResolvedMedia(
                sourceUrl = candidate.url, title = candidate.title, type = "HLS", qualities = listOf(quality),
                subtitles = playlist.subtitles, audioTracks = playlist.audioTracks,
                drmProtected = false, headers = candidate.headers
            )
        }
    }

    private fun resolveDash(candidate: MediaCandidate): ResolvedMedia {
        val text = fetchText(candidate.url, candidate.headers, candidate.pageUrl.ifBlank { null })
        val parsed = DashParser.parse(text, candidate.url)
        if (parsed is FlowResult.Failure) return ResolvedMedia(candidate.url, candidate.title, "DASH", emptyList(), headers = candidate.headers, error = parsed.detail ?: "DASH 解析失败")
        val manifest = (parsed as FlowResult.Success).data
        if (manifest.drmProtected) {
            return ResolvedMedia(candidate.url, candidate.title, "DASH", emptyList(), drmProtected = true, headers = candidate.headers, error = "DRM/受保护流不可下载")
        }
        val bestAudio = manifest.audioTracks.firstOrNull()
        val bestSub = manifest.subtitleTracks.firstOrNull()
        val videos = manifest.videoTracks.map { t ->
            val size = if (t.bandwidth > 0 && t.durationMs > 0) (t.bandwidth / 8.0 * t.durationMs / 1000.0).toLong() else -1L
            MediaQuality(
                id = "dash_${t.id}", label = "${t.qualityLabel}${if (t.codecs.isNotBlank()) " · ${t.codecs.substringBefore('.')}" else ""}",
                url = candidate.url, format = "mpd", mimeType = t.mimeType, bandwidth = t.bandwidth,
                width = t.width, height = t.height, sizeEstimate = size, codecs = t.codecs,
                audioTrackId = bestAudio?.id, subtitleTrackId = bestSub?.id,
                extraJson = "{\"videoTrackId\":\"${t.id}\",\"audioTrackId\":\"${bestAudio?.id ?: ""}\",\"subtitleTrackId\":\"${bestSub?.id ?: ""}\"}"
            )
        }
        val qualities = if (videos.isNotEmpty()) videos else manifest.audioTracks.map { t ->
            MediaQuality(
                id = "dash_audio_${t.id}", label = t.qualityLabel, url = candidate.url, format = "mpd",
                mimeType = t.mimeType, bandwidth = t.bandwidth, audioOnly = true,
                extraJson = "{\"audioTrackId\":\"${t.id}\",\"audioOnly\":true}"
            )
        }
        return ResolvedMedia(
            sourceUrl = candidate.url, title = candidate.title, type = "DASH", qualities = qualities,
            drmProtected = false, headers = candidate.headers
        )
    }

    private fun resolveDirect(candidate: MediaCandidate): ResolvedMedia {
        val ext = candidate.url.substringBefore('?').substringAfterLast('.', "bin").lowercase()
        val audio = candidate.kind == MediaKind.DIRECT_AUDIO
        val quality = MediaQuality(
            id = "direct_0", label = if (audio) "音频 (${ext.uppercase()})" else "原始画质 (${ext.uppercase()})",
            url = candidate.url, format = ext, mimeType = candidate.mimeType, audioOnly = audio
        )
        return ResolvedMedia(candidate.url, candidate.title, "DIRECT", listOf(quality), headers = candidate.headers)
    }

    private fun estimateFromSegments(playlist: HlsPlaylist): Long {
        // 无带宽信息时用分片时长粗估（假设 2 Mbps）
        val dur = playlist.totalDuration
        return if (dur > 0) (dur * 2_000_000 / 8).toLong() else -1
    }

    private fun formatDuration(sec: Double): String {
        val s = sec.toLong()
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
    }
}

/** 页面资源清单：图片/音频/文档按类型分组、去重。 */
data class PageResource(val url: String, val type: String, val title: String = "", val size: Long = 0)

object PageResourceScanner {
    fun fromUrls(urls: List<String>, pageUrl: String, mimeMap: Map<String, String> = emptyMap()): List<PageResource> {
        val seen = mutableSetOf<String>()
        return urls.mapNotNull { raw ->
            val url = raw.trim().replace("\\/", "/")
            if (url.isBlank() || url.startsWith("data:", true)) return@mapNotNull null
            val abs = try { java.net.URI(pageUrl).resolve(url).toString() } catch (_: Throwable) { url.ifBlank { return@mapNotNull null } }
            if (!seen.add(abs)) return@mapNotNull null
            val path = abs.substringBefore('?').substringBefore('#').lowercase()
            val mime = mimeMap[abs]?.lowercase().orEmpty()
            val type = when {
                mime.startsWith("image/") || Regex("\\.(jpg|jpeg|png|webp|gif|bmp|svg|avif)$").containsMatchIn(path) -> "IMAGE"
                mime.startsWith("audio/") || Regex("\\.(mp3|m4a|aac|flac|wav|ogg|opus)$").containsMatchIn(path) -> "AUDIO"
                mime.startsWith("video/") || Regex("\\.(mp4|webm|mkv|mov|m3u8|mpd)$").containsMatchIn(path) -> "VIDEO"
                Regex("\\.(pdf|doc|docx|xls|xlsx|ppt|pptx|txt|epub|zip|rar|7z|apk)$").containsMatchIn(path) -> "DOCUMENT"
                else -> return@mapNotNull null
            }
            PageResource(abs, type, abs.substringAfterLast('/').substringBefore('?').ifBlank { "资源" })
        }
    }

    fun imageDownloadCandidates(resources: List<PageResource>, preferOriginal: Boolean): List<String> =
        resources.filter { it.type == "IMAGE" }.map { it.url }.map { u ->
            if (preferOriginal) u.replace(Regex("(https?://[^/]+/[^?]*?)(?:[_-](?:thumb|small|medium|\\d{2,4}x\\d{2,4}|w\\d+|h\\d+))(\\.(?:jpg|jpeg|png|webp|gif).*)$", RegexOption.IGNORE_CASE), "$1$2") else u
        }.distinct()
}

/** JS 注入脚本：hook XHR/fetch/MediaSource/createObjectURL 与资源采集。 */
object SnifferScripts {
    val HOOK_JS: String = """
        (function(){
          if (window.__flowgetHooked) return; window.__flowgetHooked = true;
          function send(u, k, m){ try { if (window.FlowgetBridge) window.FlowgetBridge.onMedia(String(u), k||'', m||''); } catch(e){} }
          function looksMedia(u){ return /\.(m3u8|mpd|mp4|webm|mkv|mov|flv|mp3|m4a|aac|flac|wav|ogg)(\?|$)/i.test(u||''); }
          var origOpen = XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open = function(method, url){ try { if (looksMedia(url)) send(url, '', ''); } catch(e){} return origOpen.apply(this, arguments); };
          var origFetch = window.fetch;
          if (origFetch) { window.fetch = function(input, init){ try { var u = typeof input === 'string' ? input : (input && input.url); if (looksMedia(u)) send(u, '', ''); } catch(e){} return origFetch.apply(this, arguments); }; }
          var origCreate = URL.createObjectURL;
          URL.createObjectURL = function(obj){ try { var t = obj && obj.type || ''; send('blob:' + Math.random().toString(36).slice(2), 'blob', t); if (obj && obj.type && obj.type.indexOf('video')===0) send('blob-media', 'blob', obj.type); } catch(e){} return origCreate.apply(this, arguments); };
          if (window.MediaSource && MediaSource.prototype.addSourceBuffer) {
            var origAdd = MediaSource.prototype.addSourceBuffer;
            MediaSource.prototype.addSourceBuffer = function(mime){ try { send('blob:mse', 'blob', mime||''); } catch(e){} return origAdd.apply(this, arguments); };
          }
          var origSetAttr = Element.prototype.setAttribute;
          Element.prototype.setAttribute = function(name, value){ try { if ((name==='src'||name==='data-src') && looksMedia(value)) send(value,'',''); } catch(e){} return origSetAttr.apply(this, arguments); };
          function scanMedia(){ try { document.querySelectorAll('video,audio,source').forEach(function(el){ var u = el.currentSrc || el.src || el.getAttribute('src'); if (u && u.indexOf('blob:')!==0 && looksMedia(u)) send(u,'',''); }); } catch(e){} }
          document.addEventListener('DOMContentLoaded', scanMedia);
          setInterval(scanMedia, 2000);
        })();
    """.trimIndent()

    val COLLECT_RESOURCES_JS: String = """
        (function(){
          var out = [];
          function add(u){ if (!u) return; try { out.push(new URL(u, document.baseURI).href); } catch(e){ if (String(u).indexOf('http')===0) out.push(String(u)); } }
          document.querySelectorAll('img').forEach(function(el){ add(el.currentSrc || el.src || el.getAttribute('data-src') || el.getAttribute('data-original')); });
          document.querySelectorAll('a[href]').forEach(function(el){ add(el.href); });
          document.querySelectorAll('video,audio,source').forEach(function(el){ add(el.currentSrc || el.src || el.getAttribute('src')); });
          document.querySelectorAll('link[href]').forEach(function(el){ add(el.href); });
          return JSON.stringify(out.slice(0, 800));
        })();
    """.trimIndent()

    val EXTRACT_SHORT_VIDEO_JS: String = """
        (function(){
          try {
            var html = document.documentElement.innerHTML;
            var res = { title: document.title || '', cover: '', videos: [], audios: [] };
            var ogv = document.querySelector('meta[property="og:video"], meta[property="og:video:url"], meta[name="og:video"]');
            if (ogv && ogv.content) res.videos.push(ogv.content);
            var ogi = document.querySelector('meta[property="og:image"], meta[name="og:image"]');
            if (ogi && ogi.content) res.cover = ogi.content;
            var matches = html.match(/https?:\/\/[^"\\\s]+?\.(?:mp4|m4a|mp3|m3u8)(?:\?[^"\\\s]*)?/g) || [];
            matches.forEach(function(u){ if (res.videos.indexOf(u) < 0) res.videos.push(u.replace(/\\u0026/g,'&').replace(/\\\//g,'/')); });
            return JSON.stringify(res);
          } catch(e) { return JSON.stringify({ error: String(e) }); }
        })();
    """.trimIndent()
}
