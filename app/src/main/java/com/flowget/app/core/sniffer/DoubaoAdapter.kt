package com.flowget.app.core.sniffer

import com.flowget.app.core.api.ApiConfigRepository
import com.flowget.app.core.api.ApiHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * 豆包视频分享页是前端渲染的 SPA，直接抓取链接只会得到不含视频地址的壳页面；
 * 视频信息由 API 管理中的“豆包视频分享信息”接口按 share_id + vid 返回。
 * 无水印链路依次尝试“豆包无水印视频模型”“豆包无水印媒体信息”“豆包无水印资源兜底”，
 * 所有接口地址、请求头和请求体都可在 API 管理界面修改。
 */
class DoubaoAdapter(
    private val apiRepo: ApiConfigRepository? = null,
    private val cookieProvider: () -> String? = { null }
) : ShortVideoAdapter {
    override val id = "doubao"
    override val platform = "豆包"
    override val version = "1.3"
    override val domains = listOf("doubao.com")
    override val selfFetching: Boolean = true

    override fun matches(host: String): Boolean =
        host.equals("doubao.com", true) || host.endsWith(".doubao.com", true)

    override suspend fun parse(url: String, html: String): ShortVideoResult? = withContext(Dispatchers.IO) {
        val shareId = queryParam(url, "share_id") ?: return@withContext null
        val vid = queryParam(url, "video_id") ?: queryParam(url, "vid") ?: return@withContext null
        val configs = loadVideoApiConfigs(apiRepo)
        val shareCfg = configs["builtin_doubao_share"]?.takeIf { it.enabled } ?: return@withContext null
        val cookie = try {
            cookieProvider()?.trim()
        } catch (_: Throwable) {
            null
        }
        val vars = mapOf(
            "url" to url,
            "url_raw" to url,
            "share_id" to shareId,
            "vid" to vid
        )
        val extraHeaders = mutableMapOf("Referer" to url)
        if (!cookie.isNullOrBlank()) extraHeaders["Cookie"] = cookie
        val body = try {
            ApiHttp.execute(shareCfg, vars, extraHeaders).body
        } catch (_: Throwable) {
            return@withContext null
        }
        val parsed = parseResponse(url, body) ?: return@withContext null
        val mainUrl = parsed.qualities.firstOrNull()?.url ?: return@withContext parsed
        if (cookie.isNullOrBlank()) {
            return@withContext parsed.copy(
                notice = "无水印版需先在浏览器登录豆包本人账号后重试；当前提供平台水印版"
            )
        }
        val cleanUrl = DoubaoNoWatermark.resolve(url, shareId, vid, cookie, configs)
            ?: fetchWithoutWatermark(url, shareId, vid, mainUrl, cookie, configs)
        if (cleanUrl == null) {
            return@withContext parsed.copy(
                notice = "未获取到无水印版本：请确认已在浏览器登录豆包且为本人账号内容；当前提供平台水印版"
            )
        }
        val clean = MediaQuality(
            id = "doubao_clean_0",
            label = "无水印原画质（推荐）",
            url = cleanUrl,
            format = "mp4",
            mimeType = "video/mp4"
        )
        parsed.copy(
            qualities = listOf(clean) + parsed.qualities.map { it.copy(label = "平台水印版 ${it.label}") },
            watermarkFree = true,
            notice = ""
        )
    }

    /** 通过 API 管理中配置的“豆包无水印资源兜底”接口获取无水印原画质。 */
    private suspend fun fetchWithoutWatermark(
        sourceUrl: String,
        shareId: String,
        vid: String,
        mainUrl: String,
        cookie: String,
        configs: Map<String, com.flowget.app.core.api.ApiConfig>
    ): String? {
        val cfg = configs["builtin_doubao_no_watermark"]?.takeIf { it.enabled } ?: return null
        val uri = try {
            URI(mainUrl).path.trimEnd('/').substringAfterLast('/').takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        } ?: return null
        val vars = mapOf(
            "url" to sourceUrl,
            "url_raw" to sourceUrl,
            "share_id" to shareId,
            "vid" to vid,
            "uri" to uri,
            "uri_raw" to uri
        )
        val body = try {
            ApiHttp.execute(cfg, vars, mapOf("Cookie" to cookie, "Referer" to sourceUrl)).body
        } catch (_: Throwable) {
            return null
        }
        val root = try {
            JSONObject(body)
        } catch (_: Throwable) {
            return null
        }
        if (root.optInt("code", -1) != 0) return null
        val data = root.optJSONObject("data") ?: return null
        if (data.has("without_watermark") && !data.optBoolean("without_watermark")) return null
        val found = LinkedHashSet<String>()
        collectVideoUrls(data, found)
        return found.firstOrNull()
    }

    private fun collectVideoUrls(node: Any?, out: MutableSet<String>) {
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    when (val value = node.opt(key)) {
                        is String -> if (looksLikeVideo(value)) out.add(value)
                        else -> collectVideoUrls(value, out)
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectVideoUrls(node.opt(i), out)
            }
            is String -> if (looksLikeVideo(node)) out.add(node)
        }
    }

    private fun looksLikeVideo(url: String): Boolean {
        if (!url.startsWith("http")) return false
        val lower = url.lowercase()
        if (Regex("\\.(?:jpe?g|png|webp|gif|avif)(?:\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(lower)) return false
        if (lower.contains("avatar") || lower.contains("cover") || lower.contains("poster")) return false
        return lower.contains("365yg.com") || lower.contains("douyin") || lower.contains(".mp4") ||
            lower.contains("/video/") || lower.contains("video_id") || lower.contains("mime_type=video")
    }

    companion object {
        internal fun queryParam(url: String, name: String): String? = UrlQuery.param(url, name)

        internal fun parseResponse(url: String, body: String): ShortVideoResult? {
            val root = try {
                JSONObject(body)
            } catch (_: Throwable) {
                return null
            }
            if (root.optInt("code", -1) != 0) return null
            val data = root.optJSONObject("data") ?: return null
            val play = data.optJSONObject("play_info") ?: return null
            val main = play.optString("main").takeIf { it.startsWith("http") } ?: return null
            val backup = play.optString("backup").takeIf { it.startsWith("http") && it != main }
            val poster = play.optString("poster_url")
            val definition = play.optString("definition")
            val width = play.optInt("width")
            val height = play.optInt("height")
            val user = data.optJSONObject("user_info")
            val author = user?.optString("nickname").orEmpty().ifBlank { user?.optString("user_name").orEmpty() }
            val prompt = data.optString("prompt").lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
            val title = prompt.ifBlank { "豆包 AI 视频" }.take(80)
            val resolution = listOfNotNull(
                definition.takeIf { it.isNotBlank() },
                if (width > 0 && height > 0) "${width}×${height}" else null
            ).joinToString(" · ")

            val qualities = buildList {
                add(
                    MediaQuality(
                        id = "doubao_0",
                        label = if (resolution.isBlank()) "原画质（主线路）" else "原画质 $resolution（主线路）",
                        url = main,
                        format = "mp4",
                        mimeType = "video/mp4",
                        width = width,
                        height = height
                    )
                )
                if (backup != null) {
                    add(
                        MediaQuality(
                            id = "doubao_1",
                            label = if (resolution.isBlank()) "原画质（备用线路）" else "原画质 $resolution（备用线路）",
                            url = backup,
                            format = "mp4",
                            mimeType = "video/mp4",
                            width = width,
                            height = height
                        )
                    )
                }
            }
            return ShortVideoResult(
                platform = "豆包",
                title = title,
                author = author,
                coverUrl = poster,
                sourcePageUrl = url,
                qualities = qualities,
                watermarkFree = false
            )
        }
    }
}
