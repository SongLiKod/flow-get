package com.flowget.app.core.sniffer

import com.flowget.app.core.api.ApiCategories
import com.flowget.app.core.api.ApiConfig
import com.flowget.app.core.api.ApiConfigRepository
import com.flowget.app.core.api.ApiHttp
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FeatureFlags
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.core.network.RequestDecorator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class ShortVideoResult(
    val platform: String,
    val title: String,
    val author: String = "",
    val coverUrl: String = "",
    val sourcePageUrl: String,
    val qualities: List<MediaQuality>,
    val audioUrls: List<String> = emptyList(),
    val images: List<String> = emptyList(),
    val watermarkFree: Boolean = false
)

interface ShortVideoAdapter {
    val id: String
    val platform: String
    val version: String
    val domains: List<String>
    /** 为 true 时适配器自行请求平台接口，解析流程不再抓取分享页 HTML。 */
    val selfFetching: Boolean get() = false
    fun matches(host: String): Boolean
    suspend fun parse(url: String, html: String): ShortVideoResult?
}

/** 通用解析器：分享页 og 标签 / JSON 内嵌 play_addr / video_url 等，平台适配器失败后的统一兜底。 */
open class GenericPageAdapter(
    override val id: String,
    override val platform: String,
    override val version: String = "1.0",
    override val domains: List<String> = emptyList()
) : ShortVideoAdapter {
    override fun matches(host: String): Boolean = domains.any { host.equals(it, true) || host.endsWith(".$it", true) }

    override suspend fun parse(url: String, html: String): ShortVideoResult? {
        val unescaped = decodeEscaped(html)
        val title = (meta(unescaped, "og:title")
            ?: Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE).find(unescaped)?.groupValues?.get(1)?.trim()
            ?: Regex("\"(?:title|desc|description)\"\\s*:\\s*\"([^\"]{1,160})\"").find(unescaped)?.groupValues?.get(1)?.trim()
            ?: "")
            .removeSuffix(" - 抖音").trim()
        val cover = meta(unescaped, "og:image") ?: Regex("\"cover\"\\s*:\\s*\"([^\"]+)\"").find(unescaped)?.groupValues?.get(1)?.replace("\\u0026", "&") ?: ""
        val author = Regex("\"nickname\"\\s*:\\s*\"([^\"]+)\"").find(unescaped)?.groupValues?.get(1)
            ?: Regex("\"author\"\\s*:\\s*\"([^\"]+)\"").find(unescaped)?.groupValues?.get(1) ?: ""
        val videos = LinkedHashSet<String>()
        // JSON 数组 url_list 中的媒体地址
        Regex("\"url_list\"\\s*:\\s*\\[([^\\]]+)\\]").findAll(unescaped).forEach { m ->
            Regex("\"(https?://[^\"]+)\"").findAll(m.groupValues[1]).forEach { u ->
                val link = u.groupValues[1].replace("\\u0026", "&")
                if (looksVideo(link)) videos.add(link)
            }
        }
        listOf(
            "play_addr", "download_addr", "playApi", "video_url", "videoUrl", "playUrl",
            "origin_url", "main_url", "play_url", "download_url", "url", "video"
        ).forEach { key ->
            Regex("\"$key\"\\s*:\\s*\"(https?://[^\"]+)\"").findAll(unescaped).forEach { m ->
                val link = m.groupValues[1].replace("\\u0026", "&")
                if (looksVideo(link)) videos.add(link)
            }
        }
        Regex("https?://[^\"'\\s<>]+?\\.(?:mp4|m3u8)(?:\\?[^\"'\\s<>]*)?", RegexOption.IGNORE_CASE).findAll(unescaped).forEach {
            videos.add(it.value.replace("\\u0026", "&"))
        }
        meta(unescaped, "og:video")?.let { if (looksVideo(it)) videos.add(it) }
        Regex("<video[^>]+src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(unescaped).forEach {
            if (looksVideo(it.groupValues[1])) videos.add(it.groupValues[1])
        }
        val images = extractImages(unescaped)
        val audio = LinkedHashSet<String>()
        Regex("https?://[^\"'\\s<>]+?\\.(?:mp3|m4a|aac)(?:\\?[^\"'\\s<>]*)?", RegexOption.IGNORE_CASE).findAll(unescaped).forEach { audio.add(it.value) }
        if (videos.isEmpty() && images.isEmpty()) return null
        val candidates = LinkedHashSet<String>()
        videos.forEach { link ->
            candidates.add(link)
            // 抖音 playwm 直链仅去掉水印路径段即可得到无水印直链；保留原始水印直链供用户选择
            if (link.contains("/playwm", true)) {
                candidates.add(link.replace(Regex("/playwm(?=/|\\?|$)", RegexOption.IGNORE_CASE), "/play"))
            }
        }
        val ordered = candidates.sortedWith(
            compareByDescending<String> { !isWatermarkedUrl(it) }
                .thenByDescending { it.contains(".mp4", true) || it.contains("/play/", true) }
                .thenBy { it.length }
        )
        val qualities = ordered.mapIndexed { i, link ->
            val watermarked = isWatermarkedUrl(link)
            MediaQuality(
                id = "${id}_$i",
                label = when {
                    !watermarked && link.contains("/play/", true) -> "无水印版（推荐）"
                    watermarked -> "平台水印版"
                    i == 0 -> "无水印/原画质（优先）"
                    else -> "候选清晰度 ${i + 1}"
                },
                url = link, format = if (link.contains(".m3u8", true)) "m3u8" else "mp4",
                mimeType = if (link.contains(".m3u8", true)) "application/vnd.apple.mpegurl" else "video/mp4"
            )
        }
        return ShortVideoResult(
            platform = platform, title = title.ifBlank { "短视频" }, author = author,
            coverUrl = cover, sourcePageUrl = url, qualities = qualities, audioUrls = audio.toList(),
            images = images,
            watermarkFree = ordered.any { !isWatermarkedUrl(it) }
        )
    }

    /** 抖音图文作品的 `images` 数组：每个元素优先取无水印 url_list 中的 jpeg/jpg，其余回退首个地址。 */
    private fun extractImages(unescaped: String): List<String> {
        val array = jsonArrayAfter(unescaped, "images") ?: return emptyList()
        val out = LinkedHashSet<String>()
        Regex("(?<!download_)\"url_list\"\\s*:\\s*\\[([^\\]]+)\\]").findAll(array).forEach { m ->
            val links = Regex("\"(https?://[^\"]+)\"").findAll(m.groupValues[1])
                .map { it.groupValues[1].replace("\\u0026", "&") }
                .filter { !looksVideo(it) }
                .toList()
            val best = links.firstOrNull { Regex("\\.(?:jpe?g)(?:\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(it) }
                ?: links.firstOrNull()
            if (!best.isNullOrBlank()) out.add(best)
        }
        return out.toList()
    }

    /** 直接扫描平衡括号取出 `"key":[...]` 的 JSON 数组原文，避免嵌套数组截断。 */
    private fun jsonArrayAfter(input: String, key: String): String? {
        val marker = "\"$key\""
        var from = 0
        while (true) {
            val idx = input.indexOf(marker, from)
            if (idx < 0) return null
            var i = idx + marker.length
            while (i < input.length && input[i].isWhitespace()) i++
            if (i < input.length && input[i] == ':') {
                i++
                while (i < input.length && input[i].isWhitespace()) i++
                if (i < input.length && input[i] == '[') {
                    val start = i
                    var depth = 0
                    var inStr = false
                    var escaped = false
                    while (i < input.length) {
                        val c = input[i]
                        if (inStr) {
                            if (escaped) escaped = false
                            else if (c == '\\') escaped = true
                            else if (c == '"') inStr = false
                        } else {
                            when (c) {
                                '"' -> inStr = true
                                '[' -> depth++
                                ']' -> {
                                    depth--
                                    if (depth == 0) return input.substring(start, i + 1)
                                }
                            }
                        }
                        i++
                    }
                    return null
                }
            }
            from = idx + marker.length
        }
    }

    private fun isWatermarkedUrl(link: String): Boolean =
        link.contains("playwm", true) || Regex("[?&]watermark=(?:1|true)", RegexOption.IGNORE_CASE).containsMatchIn(link)

    /** Douyin 等页面常把 JSON URL 写成 `https:\u002F\u002F...`，统一还原后再提取直链。 */
    private fun decodeEscaped(input: String): String {
        val decoded = Regex("\\\\u([0-9a-fA-F]{4})").replace(input) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }
        return decoded.replace("\\/", "/").replace("\\\"", "\"").replace("&amp;", "&")
    }

    private fun meta(html: String, property: String): String? {
        val patterns = listOf(
            "<meta[^>]+(?:property|name|itemprop)=[\"']$property[\"'][^>]+content=[\"']([^\"']+)[\"']",
            "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name|itemprop)=[\"']$property[\"']"
        )
        patterns.forEach { p -> Regex(p, RegexOption.IGNORE_CASE).find(html)?.let { return it.groupValues[1].replace("&amp;", "&") } }
        return null
    }

    private fun looksVideo(u: String): Boolean {
        val lower = u.lowercase()
        if (lower.contains(".js") || lower.contains(".html")) return false
        // 分享页地址本身含 /share/video/ 等路径，不能被误判为视频直链
        if (lower.contains("/share/")) return false
        // 图文作品的 play_addr 可能是音频直链（video_id=...mp3），不可当视频下载
        if (lower.contains(".mp3") || lower.contains(".m4a") || lower.contains(".aac") ||
            lower.contains("video_id=http") || lower.contains("video_id=%68")) return false
        return lower.contains(".mp4") || lower.contains(".m3u8") || lower.contains("/video/") ||
            lower.contains("video_id") || lower.contains("playwm") || lower.contains("/v1/play")
    }
}

object AdapterRegistry {
    private val adapters: MutableList<ShortVideoAdapter> = mutableListOf(
        GenericPageAdapter("douyin", "抖音", "1.2", listOf("douyin.com", "iesdouyin.com")),
        GenericPageAdapter("kuaishou", "快手", "1.1", listOf("kuaishou.com", "chenzhongtech.com", "gifshow.com")),
        GenericPageAdapter("wechat_channels", "微信视频号", "1.0", listOf("channels.weixin.qq.com", "finder.video.qq.com", "weixin.qq.com")),
        GenericPageAdapter("xiaohongshu", "小红书", "1.0", listOf("xiaohongshu.com", "xhslink.com")),
        GenericPageAdapter("bilibili", "哔哩哔哩", "1.0", listOf("bilibili.com", "b23.tv")),
        DoubaoAdapter(),
        GenericPageAdapter("general", "通用短视频", "1.0", emptyList())
    )
    fun list(): List<ShortVideoAdapter> = adapters.toList()
    fun adapterFor(host: String): ShortVideoAdapter? = adapters.firstOrNull { it.id != "general" && it.matches(host) } ?: adapters.firstOrNull { it.id == "general" }
    fun addOrReplace(adapter: ShortVideoAdapter) {
        adapters.removeAll { it.id == adapter.id }
        adapters.add(adapter)
    }
}

/** 短视频链接解析：分享文案提取 URL、短链跳转追踪、平台适配器插件化、失败可降级嗅探/录制。 */
class ShortVideoParser(private val apiRepo: ApiConfigRepository? = null) {
    private val client get() = HttpClientFactory.forDownload()

    fun extractUrl(shareText: String): String? {
        val regex = Regex("https?://[^\\s<>\"'，。；、）)]+", RegexOption.IGNORE_CASE)
        return regex.findAll(shareText).map { it.value.trimEnd('.', ',', ';') }.firstOrNull { it.isNotBlank() }
    }

    fun extractHost(url: String): String = try {
        java.net.URI(url).host.orEmpty()
    } catch (_: Throwable) { "" }

    /** 判断分享文案/链接是否属于已适配的短视频平台或已配置视频解析 API 域名。 */
    fun isShortVideoShare(shareTextOrUrl: String): Boolean {
        val url = extractUrl(shareTextOrUrl) ?: return false
        val host = extractHost(url)
        if (host.isBlank()) return false
        if (AdapterRegistry.list().any { it.id != "general" && it.matches(host) }) return true
        val configured = apiRepo?.cachedList().orEmpty().filter {
            it.enabled && it.category == ApiCategories.VIDEO && it.method != "PAGE" && it.domains.isNotBlank()
        }
        return configured.any { apiRepo?.matchesHost(it, host) == true }
    }

    suspend fun parse(shareTextOrUrl: String): FlowResult<ShortVideoResult> = withContext(Dispatchers.IO) {
        if (!FeatureFlags.shortVideoAdaptersEnabled) return@withContext FlowResult.Failure(ErrorCode.BRW_SHORTVIDEO, "短视频解析已在特性开关中关闭")
        val rawUrl = extractUrl(shareTextOrUrl) ?: return@withContext FlowResult.Failure(ErrorCode.BRW_SHORTVIDEO, "未找到有效的分享链接")
        try {
            var lastApiError: String? = null
            val allApis = apiRepo?.listAll().orEmpty()
            val host = extractHost(rawUrl)
            val videoApis = allApis.filter {
                it.category == ApiCategories.VIDEO && it.id != "builtin_video_page" && it.enabled && it.method != "PAGE" &&
                    (apiRepo?.matchesHost(it, host) == true)
            }.sortedWith(compareByDescending<ApiConfig> { it.domains.isNotBlank() }.thenBy { it.sortOrder }.thenBy { it.name })
            for (api in videoApis) {
                try {
                    val response = ApiHttp.execute(
                        api,
                        mapOf(
                            "url" to rawUrl,
                            "share_url" to rawUrl,
                            "final_url" to rawUrl,
                            "keyword" to rawUrl,
                            "query" to rawUrl
                        )
                    )
                    val parsed = GenericPageAdapter(api.id, api.name.ifBlank { "视频解析 API" }, "api", emptyList()).parse(rawUrl, response.body)
                    if (parsed != null) {
                        return@withContext FlowResult.Success(parsed.copy(platform = api.name.ifBlank { parsed.platform }))
                    }
                    lastApiError = "${api.name} 未返回可播放视频地址"
                } catch (e: Exception) {
                    lastApiError = "${api.name} 失败：${e.message ?: "网络错误"}"
                }
            }
            val pageApi = allApis.firstOrNull { it.id == "builtin_video_page" }
            val pageParserEnabled = apiRepo == null || pageApi?.enabled == true
            if (!pageParserEnabled) {
                return@withContext FlowResult.Failure(ErrorCode.BRW_SHORTVIDEO, lastApiError ?: "未启用视频解析 API 或内置页面解析")
            }
            val rawHost = extractHost(rawUrl)
            val directAdapter = AdapterRegistry.list().firstOrNull {
                it.id != "general" && it.selfFetching && it.matches(rawHost)
            }
            if (directAdapter != null) {
                val result = directAdapter.parse(rawUrl, "")
                if (result != null) return@withContext FlowResult.Success(result)
                val apiHint = lastApiError?.let { "；外部 API：$it" } ?: ""
                return@withContext FlowResult.Failure(
                    ErrorCode.BRW_SHORTVIDEO,
                    "${directAdapter.platform}分享页未返回可播放视频（适配器 v${directAdapter.version}），链接可能已失效$apiHint；可确认链接后重试或回退浏览器嗅探/录制兜底"
                )
            }
            val (finalUrl, html) = fetchPageWithConfig(apiRepo?.let { pageApi }, rawUrl)
            val finalHost = extractHost(finalUrl)
            val adapter = AdapterRegistry.list().firstOrNull {
                it.id != "general" && (it.matches(finalHost) || it.matches(rawHost))
            } ?: AdapterRegistry.list().first()
            val result = adapter.parse(finalUrl, html)
            if (result != null) {
                FlowResult.Success(result)
            } else {
                val apiHint = lastApiError?.let { "；外部 API：$it" } ?: ""
                FlowResult.Failure(ErrorCode.BRW_SHORTVIDEO, "平台页面结构可能已变化（${adapter.platform} v${adapter.version}），未解析到可播放直链$apiHint；可回退到普通媒体嗅探或录制兜底")
            }
        } catch (e: Exception) {
            FLog.w("SHORT", "parse failed: ${e.message}")
            FlowResult.Failure(ErrorCode.BRW_SHORTVIDEO, e.message ?: "解析失败，可回退到普通媒体嗅探或录制兜底")
        }
    }

    /** 按 API 管理中的内置短视频页面解析配置抓取页面；默认 {url} 直接请求分享链接。 */
    private fun fetchPageWithConfig(api: ApiConfig?, rawUrl: String): Pair<String, String> {
        val template = api?.endpointTemplate?.takeIf { it.isNotBlank() } ?: "{url}"
        val vars = mapOf(
            "url" to rawUrl,
            "share_url" to rawUrl,
            "final_url" to rawUrl,
            "keyword" to rawUrl,
            "query" to rawUrl
        )
        val fetchUrl = if (template.trim() in setOf("{url}", "{url_raw}", "{share_url}", "{share_url_raw}", "{final_url}")) {
            rawUrl
        } else ApiHttp.render(template, vars)
        val method = api?.method?.uppercase()?.takeIf { it == "GET" || it == "POST" } ?: "GET"
        val customHeaders = api?.headersJson?.takeIf { it.isNotBlank() }?.let { HeadersJson.parseObject(it) }
        val builder = Request.Builder().url(fetchUrl)
        if (method == "POST") {
            val bodyText = ApiHttp.render(api?.bodyTemplate.orEmpty(), vars)
            val contentType = customHeaders?.optString("Content-Type")?.takeIf { it.isNotBlank() } ?: "application/json; charset=utf-8"
            builder.post(bodyText.toRequestBody(contentType.toMediaType()))
        } else {
            builder.get()
        }
        if (customHeaders == null || customHeaders.optString("User-Agent").isBlank()) {
            builder.header("User-Agent", HttpClientFactory.currentUserAgent())
        }
        if (customHeaders == null || customHeaders.optString("Accept").isBlank()) {
            builder.header("Accept", "text/html,application/json,*/*")
        }
        if (customHeaders == null || customHeaders.optString("Accept-Encoding").isBlank()) {
            builder.header("Accept-Encoding", "identity")
        }
        customHeaders?.keys()?.forEach { key ->
            val value = customHeaders.optString(key)
            if (key.isNotBlank() && value.isNotBlank()) builder.header(key, value)
        }
        client.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("页面解析请求返回 HTTP ${resp.code}")
            return resp.request.url.toString() to (resp.body?.string().orEmpty())
        }
    }
}

/** AIGC 生成产物提取：识别原画质图片/视频地址。 */
data class AigcAsset(val url: String, val type: String, val title: String = "", val originalUrl: String = "")

object AigcExtractor {
    private val imageExt = Regex("\\.(png|jpg|jpeg|webp|avif)(\\?|$)", RegexOption.IGNORE_CASE)
    private val videoExt = Regex("\\.(mp4|webm|mov)(\\?|$)", RegexOption.IGNORE_CASE)

    fun extractFromHtml(pageUrl: String, html: String): List<AigcAsset> {
        if (!FeatureFlags.aigcExtractorEnabled) return emptyList()
        val unescaped = html.replace("\\u0026", "&").replace("\\/", "/").replace("&amp;", "&")
        val out = LinkedHashMap<String, AigcAsset>()
        fun add(raw: String, type: String, title: String = "") {
            val url = raw.trim().trim('"', '\'')
            if (!url.startsWith("http") || url.startsWith("data:")) return
            if (url.contains("avatar", true) || url.contains("icon", true) || url.contains("logo", true)) return
            val clean = stripResize(url)
            out.putIfAbsent(clean, AigcAsset(url = clean, type = type, title = title.ifBlank { "AI 生成${if (type == "VIDEO") "视频" else "图片"}" }, originalUrl = clean))
        }
        Regex("<meta[^>]+(?:property|name)=[\"']og:(image|video)[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(unescaped).forEach { m ->
            add(m.groupValues[2], if (m.groupValues[1] == "video") "VIDEO" else "IMAGE")
        }
        Regex("<img[^>]+(?:data-original|data-src|src)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(unescaped).forEach { m ->
            val u = m.groupValues[1]
            if (imageExt.containsMatchIn(u)) add(u, "IMAGE")
        }
        Regex("https?://[^\"'\\s<>]+?\\.(?:png|jpg|jpeg|webp|avif|mp4|webm|mov)(?:\\?[^\"'\\s<>]*)?", RegexOption.IGNORE_CASE).findAll(unescaped).forEach { m ->
            val u = m.value
            when {
                videoExt.containsMatchIn(u) -> add(u, "VIDEO")
                imageExt.containsMatchIn(u) -> add(u, "IMAGE")
            }
        }
        return out.values.take(100)
    }

    private fun stripResize(url: String): String {
        val patterns = listOf(
            Regex("([?&])(?:x-oss-process|imageView2|imageMogr2|resize|width|height|w|h)=[^&#]*", RegexOption.IGNORE_CASE),
            Regex("@![^?]*$")
        )
        var result = url
        patterns.forEach { p -> result = p.replace(result) { if (it.groupValues.size > 1) it.groupValues[1] else "" } }
        return result.trimEnd('?', '&')
    }

    fun isAigcHost(host: String): Boolean = listOf("doubao.com", "jimeng.jianying.com", "dreamina.capcut.com", "midjourney.com", "yiyan.baidu.com", "tongyi.aliyun.com", "kimi.moonshot.cn").any { host.contains(it, true) }
}
