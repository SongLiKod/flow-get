package com.flowget.app.core.sniffer

import com.flowget.app.core.api.ApiConfig
import com.flowget.app.core.api.ApiConfigRepository
import com.flowget.app.core.api.ApiHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.random.Random

/**
 * 微信视频号解析：
 * 1. 优先调用 API 管理中配置的“视频号第三方解析 API”（可随时替换为任意可用服务）；
 * 2. 再用“视频号公开预览接口”补全文案、作者、封面等公开元数据；
 * 3. 若仍无视频直链，则用内置浏览器里用户自己的元宝登录态走元宝接口换取临时凭证。
 * 所有接口地址、请求头、请求体均来自 API 管理，不在代码中写死。
 */
class WechatChannelsAdapter(
    private val apiRepo: ApiConfigRepository? = null,
    private val cookieProvider: () -> String? = { null }
) : ShortVideoAdapter {
    override val id = "wechat_channels"
    override val platform = "微信视频号"
    override val version = "1.2"
    override val domains = listOf("weixin.qq.com", "channels.weixin.qq.com", "finder.video.qq.com")
    override val selfFetching: Boolean = true

    override fun matches(host: String): Boolean =
        domains.any { host.equals(it, true) || host.endsWith(".$it", true) }

    override suspend fun parse(url: String, html: String): ShortVideoResult? = withContext(Dispatchers.IO) {
        val shortId = extractShortId(url) ?: return@withContext null
        val configs = loadVideoApiConfigs(apiRepo)
        val baseVars = mapOf(
            "url" to url,
            "url_raw" to url,
            "short_id" to shortId,
            "short_id_raw" to shortId
        )

        var title = ""
        var author = ""
        var cover = ""
        var description = ""
        val images = mutableListOf<String>()
        val audio = mutableListOf<String>()
        val videoLinks = mutableListOf<Pair<String, String>>()

        // 1. 第三方解析 API（默认内置条目可在 API 管理替换）
        var thirdPartyError = ""
        val parseApi = configs["builtin_wechat_parse_api"]?.takeIf { it.enabled }
        if (parseApi != null) {
            val body = try {
                ApiHttp.execute(parseApi, baseVars).body
            } catch (e: Throwable) {
                thirdPartyError = e.message ?: "请求失败"
                null
            }
            if (!body.isNullOrBlank()) {
                val parsed = parseThirdPartyBody(body)
                if (parsed != null) {
                    if (parsed.links.isNotEmpty()) videoLinks.addAll(parsed.links)
                    if (parsed.title.isNotBlank()) title = parsed.title
                    if (parsed.author.isNotBlank()) author = parsed.author
                    if (parsed.cover.isNotBlank()) cover = parsed.cover
                    images.addAll(parsed.images)
                    audio.addAll(parsed.audio)
                }
            }
        }

        // 2. 公开预览接口补全元数据（并兼容新版直接返回 videoUrl 的预览接口）
        val previewApi = configs["builtin_wechat_preview_api"]?.takeIf { it.enabled }
        if (previewApi != null) {
            val previewOrigin = originOf(previewApi, baseVars)
            val pageUrl = "$previewOrigin/finder-preview/pages/sph?id=$shortId"
            val previewVars = baseVars + mapOf(
                "token" to "",
                "token_raw" to "",
                "export_id" to "",
                "export_id_raw" to "",
                "referer" to pageUrl,
                "referer_raw" to pageUrl
            )
            val body = try {
                ApiHttp.execute(
                    previewApi,
                    previewVars,
                    mapOf("Referer" to pageUrl)
                ).body
            } catch (_: Throwable) {
                null
            }
            if (!body.isNullOrBlank()) {
                val feed = parseFeedBody(body, url)
                if (feed != null) {
                    if (title.isBlank()) title = feed.title
                    if (author.isBlank()) author = feed.author
                    if (cover.isBlank()) cover = feed.cover
                    if (description.isBlank()) description = feed.description
                    if (videoLinks.isEmpty() && feed.links.isNotEmpty()) videoLinks.addAll(feed.links)
                    if (images.isEmpty()) images.addAll(feed.images)
                    if (audio.isEmpty()) audio.addAll(feed.audio)
                }
            }
        }

        // 3. 元宝登录态兜底（复用内置浏览器里用户自己的元宝 Cookie）
        var notice = ""
        if (videoLinks.isEmpty()) {
            val cookie = try {
                cookieProvider()?.trim()
            } catch (_: Throwable) {
                null
            }
            if (!cookie.isNullOrBlank()) {
                val resolved = resolveWithYuanbao(url, shortId, cookie, configs, baseVars)
                if (resolved.first.isNotEmpty()) {
                    videoLinks.addAll(resolved.first)
                } else {
                    notice = resolved.second.orEmpty()
                }
            } else {
                notice = if (thirdPartyError.isNotBlank()) {
                    "第三方视频号解析 API 请求失败（$thirdPartyError），可在「设置 → API 管理 → 视频号第三方解析 API」替换接口地址；当前显示公开元数据"
                } else {
                    "未获取到视频直链：可在「设置 → API 管理 → 视频号第三方解析 API」配置可用解析服务，或先在浏览器登录 yuanbao.tencent.com 后重试"
                }
            }
        }
        if (videoLinks.isEmpty() && notice.isBlank()) {
            notice = "未获取到视频直链：可在「设置 → API 管理 → 视频号第三方解析 API」配置可用解析服务，或在浏览器登录元宝后重试"
        }
        if (title.isBlank()) title = description.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }?.take(80) ?: "视频号"
        val trimmedTitle = title.take(80)
        val qualities = videoLinks.mapIndexed { index, (label, link) ->
            MediaQuality(
                id = "${id}_$index",
                label = label,
                url = link,
                format = "mp4",
                mimeType = "video/mp4"
            )
        }
        ShortVideoResult(
            platform = platform,
            title = trimmedTitle,
            author = author,
            coverUrl = cover,
            sourcePageUrl = url,
            qualities = qualities,
            audioUrls = audio.distinct(),
            images = images.distinct(),
            notice = if (qualities.isEmpty()) notice else ""
        )
    }

    private data class ParsedMedia(
        val title: String = "",
        val author: String = "",
        val cover: String = "",
        val description: String = "",
        val links: List<Pair<String, String>> = emptyList(),
        val images: List<String> = emptyList(),
        val audio: List<String> = emptyList()
    )

    private fun parseFeedBody(body: String, sourceUrl: String): ParsedMedia? {
        val root = parseJson(body) ?: return null
        if (root.optInt("errCode", 0) != 0) return null
        val data = root.optJSONObject("data") ?: return null
        val feed = data.optJSONObject("feedInfo") ?: return null
        val author = data.optJSONObject("authorInfo")?.optString("nickname").orEmpty()
        val description = stripHtml(feed.optString("description"))
        val title = feed.optString("title").takeIf { it.isNotBlank() }
            ?: description.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty()
        val cover = feed.optString("coverUrl")
        val images = mutableListOf<String>()
        feed.optJSONArray("picInfo")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val imageUrl = item.optString("url")
                if (imageUrl.startsWith("http")) images.add(imageUrl)
            }
        }
        val audio = mutableListOf<String>()
        feed.optJSONObject("bgmInfo")?.optString("bgmUrl")?.takeIf { it.startsWith("http") }?.let { audio.add(it) }
        val links = mutableListOf<Pair<String, String>>()
        extractFeedVideoLinks(feed, links)
        return ParsedMedia(
            title = title, author = author, cover = cover, description = description,
            links = links.distinctBy { it.second }, images = images, audio = audio
        )
    }

    private fun extractFeedVideoLinks(feed: JSONObject, out: MutableList<Pair<String, String>>) {
        val seen = out.map { it.second }.toMutableSet()
        fun add(label: String, url: String) {
            if (url.startsWith("http") && seen.add(url)) out.add(label to url)
        }
        feed.optJSONObject("h264VideoInfo")?.optString("videoUrl")?.takeIf { it.isNotBlank() }?.let { add("原画质 H.264（推荐）", it) }
        feed.optJSONObject("h265VideoInfo")?.optString("videoUrl")?.takeIf { it.isNotBlank() }?.let { add("原画质 H.265", it) }
        feed.optString("videoUrl").takeIf { it.isNotBlank() }?.let { add("原画质", it) }
        feed.optString("video_url").takeIf { it.isNotBlank() }?.let { add("原画质", it) }
    }

    private fun parseThirdPartyBody(body: String): ParsedMedia? {
        val root = parseJson(body) ?: return null
        val data = root.optJSONObject("data") ?: root.optJSONObject("result") ?: root
        val feed = findObjectByKey(root, "feedInfo") ?: findObjectByKey(data, "feed_info")
        val links = mutableListOf<Pair<String, String>>()
        val seen = mutableSetOf<String>()
        fun add(label: String, raw: String) {
            val link = raw.trim()
            if (looksLikeVideoUrl(link) && seen.add(link)) links.add(label to link)
        }
        if (feed != null) extractFeedVideoLinks(feed, links)
        // 兼容 DouParse / 其他第三方接口常见字段
        for (container in listOf(root, data, root.optJSONObject("data")?.optJSONObject("data"))) {
            if (container == null) continue
            container.optString("video_url").takeIf { it.isNotBlank() }?.let { add("原画质", it) }
            container.optString("videoUrl").takeIf { it.isNotBlank() }?.let { add("原画质", it) }
            container.optString("play_url").takeIf { it.isNotBlank() }?.let { add("无水印原画质（推荐）", it) }
            container.optString("playUrl").takeIf { it.isNotBlank() }?.let { add("无水印原画质（推荐）", it) }
            container.optJSONArray("video_list")?.let { arr ->
                for (i in 0 until arr.length()) {
                    when (val item = arr.opt(i)) {
                        is String -> add("原画质 ${i + 1}", item)
                        is JSONObject -> {
                            val u = item.optString("url").ifBlank { item.optString("video_url") }
                            add("原画质 ${i + 1}", u)
                        }
                    }
                }
            }
            container.optJSONObject("qualities")?.let { q ->
                val keys = q.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val v = q.opt(key)
                    if (v is String) add("原画质 $key", v)
                    else if (v is JSONObject) add("原画质 $key", v.optString("url"))
                }
            }
        }
        // 通用递归兜底：只接受视频形态 URL，跳过封面/头像/图片
        collectVideoUrls(root, links, seen, null)
        if (links.isEmpty()) return null
        val authorObj = findObjectByKey(root, "authorInfo") ?: data.optJSONObject("author")
        val author = authorObj?.optString("nickname").orEmpty()
            .ifBlank { authorObj?.optString("name").orEmpty() }
            .ifBlank { data.optString("author") }
        val title = listOfNotNull(
            feed?.optString("description"), feed?.optString("title"),
            data.optString("title"), data.optString("desc"), data.optString("description"),
            root.optString("title"), root.optString("msg")
        ).map { stripHtml(it).lineSequence().map { l -> l.trim() }.firstOrNull { l -> l.isNotBlank() }.orEmpty() }
            .firstOrNull { it.isNotBlank() }.orEmpty()
        val cover = listOfNotNull(
            feed?.optString("coverUrl"),
            data.optString("cover_url"), data.optString("coverUrl"), data.optString("cover"),
            root.optString("cover_url"), root.optString("cover")
        ).firstOrNull { it.startsWith("http") }.orEmpty()
        val images = mutableListOf<String>()
        feed?.optJSONArray("picInfo")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val u = item.optString("url")
                if (u.startsWith("http")) images.add(u)
            }
        }
        data.optJSONArray("image_list")?.let { arr ->
            for (i in 0 until arr.length()) {
                when (val item = arr.opt(i)) {
                    is String -> if (item.startsWith("http")) images.add(item)
                    is JSONObject -> item.optString("url").takeIf { it.startsWith("http") }?.let { images.add(it) }
                }
            }
        }
        val audio = mutableListOf<String>()
        (data.optString("audio_url").ifBlank { feed?.optJSONObject("bgmInfo")?.optString("bgmUrl").orEmpty() })
            .takeIf { it.startsWith("http") }?.let { audio.add(it) }
        return ParsedMedia(
            title = title, author = author, cover = cover,
            links = links, images = images, audio = audio
        )
    }

    private fun findObjectByKey(node: Any?, key: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject(key)?.let { return it }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k == key) continue
                    findObjectByKey(node.opt(k), key)?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) findObjectByKey(node.opt(i), key)?.let { return it }
            }
        }
        return null
    }

    private fun collectVideoUrls(
        node: Any?,
        out: MutableList<Pair<String, String>>,
        seen: MutableSet<String>,
        keyHint: String?
    ) {
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val lowerKey = key.lowercase()
                    if (lowerKey.contains("cover") || lowerKey.contains("poster") || lowerKey.contains("avatar") ||
                        lowerKey.contains("head") || lowerKey.contains("thumb") || lowerKey.contains("image") ||
                        lowerKey.contains("pic") || lowerKey.contains("bgm") || lowerKey.contains("music")
                    ) continue
                    collectVideoUrls(node.opt(key), out, seen, lowerKey)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectVideoUrls(node.opt(i), out, seen, keyHint)
            }
            is String -> {
                if (looksLikeVideoUrl(node) && seen.add(node)) {
                    val label = when {
                        keyHint?.contains("h265") == true -> "原画质 H.265"
                        keyHint?.contains("h264") == true -> "原画质 H.264（推荐）"
                        keyHint?.contains("play") == true && keyHint.contains("watermark") -> "无水印原画质（推荐）"
                        else -> "原画质"
                    }
                    out.add(label to node)
                }
            }
        }
    }

    private fun looksLikeVideoUrl(url: String): Boolean {
        if (!url.startsWith("http")) return false
        val lower = url.lowercase()
        if (Regex("\\.(?:jpe?g|png|webp|gif|avif)(?:\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(lower)) return false
        if (lower.contains("wxampicformat") || lower.contains("picformat=")) return false
        return lower.contains("finder.video.qq.com") || lower.contains("video.qq.com") ||
            lower.contains(".mp4") || lower.contains("mime_type=video") || lower.contains("x-snsvideoflag")
    }

    /** 元宝登录态兜底：按 API 管理配置的元宝接口与视频号 Feed 接口解析。 */
    private suspend fun resolveWithYuanbao(
        sourceUrl: String,
        shortId: String,
        cookie: String,
        configs: Map<String, ApiConfig>,
        baseVars: Map<String, String>
    ): Pair<List<Pair<String, String>>, String?> {
        val yuanbaoCfg = configs["builtin_wechat_yuanbao"]?.takeIf { it.enabled }
            ?: return emptyList<Pair<String, String>>() to "未启用视频号元宝解析接口"
        val cookieMap = parseCookie(cookie)
        val hyUser = cookieMap["hy_user"].orEmpty()
        val hyToken = cookieMap["hy_token"].orEmpty()
        if (hyUser.isBlank() || hyToken.isBlank()) {
            return emptyList<Pair<String, String>>() to "元宝登录态不完整，请在浏览器重新登录 yuanbao.tencent.com"
        }
        val parseBody = try {
            ApiHttp.execute(
                yuanbaoCfg,
                baseVars,
                mapOf(
                    "Cookie" to cookie,
                    "X-Id" to hyUser,
                    "T-Userid" to hyUser
                )
            ).body
        } catch (_: Throwable) {
            return emptyList<Pair<String, String>>() to "元宝解析接口请求失败，请检查网络或 API 管理中的元宝接口配置"
        }
        val root = parseJson(parseBody)
            ?: return emptyList<Pair<String, String>>() to "元宝解析接口返回异常"
        val errCode = root.optJSONObject("error")?.optString("code")?.takeIf { it.isNotBlank() }
            ?: root.optString("code")
        if (errCode in AUTH_ERROR_CODES) {
            return emptyList<Pair<String, String>>() to "元宝登录态已失效，请在浏览器重新登录 yuanbao.tencent.com"
        }
        val data = root.optJSONObject("data")
            ?: return emptyList<Pair<String, String>>() to "未获取到视频信息，链接可能已失效或内容不可见"
        val playable = data.optString("playable_url")
        var exportId = data.optString("wx_export_id")
        var token = ""
        if (playable.isNotBlank()) {
            token = UrlQuery.param(playable, "token").orEmpty()
            exportId = UrlQuery.param(playable, "eid") ?: exportId
        }
        if (exportId.isBlank() || token.isBlank()) {
            return emptyList<Pair<String, String>>() to "未获取到视频访问凭据，可能不是视频或链接已失效"
        }
        val feedCfg = (configs["builtin_wechat_feed_api"] ?: configs["builtin_wechat_preview_api"])
            ?.takeIf { it.enabled }
            ?: return emptyList<Pair<String, String>>() to "未启用视频号 Feed 接口"
        val feedVars = baseVars + mapOf(
            "token" to token,
            "token_raw" to token,
            "export_id" to exportId,
            "export_id_raw" to exportId,
            "referer" to "",
            "referer_raw" to ""
        )
        val feedOrigin = originOf(feedCfg, feedVars)
        val pageUrl = "$feedOrigin/finder-preview/pages/feed"
        val referer = "$pageUrl?entry_card_type=48&comment_scene=39&appid=0" +
            "&token=${encode(token)}&entry_scene=0&eid=${encode(exportId)}"
        val vars = baseVars + mapOf(
            "token" to token,
            "token_raw" to token,
            "export_id" to exportId,
            "export_id_raw" to exportId,
            "referer" to referer,
            "referer_raw" to referer
        )
        val _rid = "${java.lang.Long.toHexString(System.currentTimeMillis() / 1000)}-" +
            (1..8).map { "0123456789abcdef"[Random.nextInt(16)] }.joinToString("")
        val feedBody = try {
            ApiHttp.execute(
                feedCfg,
                vars + mapOf("rid" to _rid, "rid_raw" to _rid),
                mapOf("Referer" to referer, "Origin" to feedOrigin)
            ).body
        } catch (_: Throwable) {
            return emptyList<Pair<String, String>>() to "视频号接口请求失败，请稍后重试或检查 API 管理配置"
        }
        val parsed = parseFeedBody(feedBody, sourceUrl)
            ?: return emptyList<Pair<String, String>>() to "视频号接口未返回可播放视频，链接可能已失效"
        if (parsed.links.isEmpty()) {
            return emptyList<Pair<String, String>>() to "未获取到视频地址，该内容可能是图文动态或被限制访问"
        }
        return parsed.links to null
    }

    private fun originOf(cfg: ApiConfig, vars: Map<String, String>): String {
        val endpoint = ApiHttp.render(cfg.endpointTemplate, vars)
        return try {
            val uri = java.net.URI(endpoint)
            if (uri.scheme != null && uri.rawAuthority != null) "${uri.scheme}://${uri.rawAuthority}" else ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun parseJson(text: String): JSONObject? = try {
        JSONObject(text)
    } catch (_: Throwable) {
        null
    }

    private fun parseCookie(cookie: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        cookie.split(';').forEach { item ->
            val idx = item.indexOf('=')
            if (idx > 0) out[item.substring(0, idx).trim()] = item.substring(idx + 1).trim()
        }
        return out
    }

    private fun stripHtml(input: String): String = input
        .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), " ")
        .replace(Regex("<[^>]+>"), "")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .trim()

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        private val AUTH_ERROR_CODES = setOf("20000", "401", "1001", "20036")
        private val SHORT_ID_PATH = Regex("/sph/([A-Za-z0-9_-]+)")
        private val SHORT_ID_QUERY = Regex("[?&]id=([A-Za-z0-9_-]+)")

        internal fun extractShortId(url: String): String? =
            SHORT_ID_PATH.find(url)?.groupValues?.get(1)
                ?: SHORT_ID_QUERY.find(url)?.groupValues?.get(1)
                ?: UrlQuery.param(url, "id")?.takeIf { Regex("[A-Za-z0-9_-]+").matches(it) }
    }
}
