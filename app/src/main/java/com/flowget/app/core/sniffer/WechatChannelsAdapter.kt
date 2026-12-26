package com.flowget.app.core.sniffer

import com.flowget.app.core.network.HttpClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.random.Random

/**
 * 微信视频号：公开预览页只返回文案、作者、封面等元数据，不提供视频直链；
 * 视频地址需要用户自己在元宝网页端的登录态换取临时访问凭据后再请求预览接口。
 * 这里不绕过登录：未检测到登录态时仍展示公开元数据并提示用户去浏览器登录元宝。
 */
class WechatChannelsAdapter(
    private val cookieProvider: () -> String? = { null }
) : ShortVideoAdapter {
    override val id = "wechat_channels"
    override val platform = "微信视频号"
    override val version = "1.1"
    override val domains = listOf("weixin.qq.com", "channels.weixin.qq.com", "finder.video.qq.com")
    override val selfFetching: Boolean = true

    override fun matches(host: String): Boolean =
        domains.any { host.equals(it, true) || host.endsWith(".$it", true) }

    override suspend fun parse(url: String, html: String): ShortVideoResult? = withContext(Dispatchers.IO) {
        val shortId = extractShortId(url) ?: return@withContext null
        val previewBody = postJson(
            PREVIEW_API,
            mapOf(
                "Origin" to PREVIEW_ORIGIN,
                "Referer" to "$PREVIEW_ORIGIN/finder-preview/pages/sph?id=$shortId"
            ),
            JSONObject()
                .put("baseReq", JSONObject().put("generalToken", ""))
                .put("shortUri", shortId)
                .toString()
        ) ?: return@withContext null
        val root = parseJson(previewBody) ?: return@withContext null
        if (root.optInt("errCode", -1) != 0) return@withContext null
        val data = root.optJSONObject("data") ?: return@withContext null
        val feed = data.optJSONObject("feedInfo") ?: return@withContext null
        val author = data.optJSONObject("authorInfo")?.optString("nickname").orEmpty()
        val description = stripHtml(feed.optString("description"))
        val title = description.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }?.take(80) ?: "视频号"
        val cover = feed.optString("coverUrl")
        val images = mutableListOf<String>()
        feed.optJSONArray("picInfo")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val imageUrl = item.optString("url")
                if (imageUrl.startsWith("http")) images.add(imageUrl)
            }
        }

        var videoLinks: List<Pair<String, String>> = emptyList()
        var notice = ""
        val publicNotice = data.optJSONObject("errMsg")?.let { stripHtml(it.optString("title")) }.orEmpty()
        val cookie = try {
            cookieProvider()?.trim()
        } catch (_: Throwable) {
            null
        }
        if (cookie.isNullOrBlank()) {
            notice = "视频号视频直链需要登录态：请先在浏览器打开 yuanbao.tencent.com 登录后重试"
        } else {
            val resolved = resolveWithYuanbao(shortId, cookie)
            videoLinks = resolved.first
            notice = resolved.second.orEmpty()
        }
        if (videoLinks.isEmpty() && publicNotice.isNotBlank()) notice = publicNotice
        if (videoLinks.isEmpty() && images.isEmpty() && notice.isBlank()) {
            notice = "该内容暂不支持直接解析，可回退浏览器嗅探或录制"
        }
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
            title = title,
            author = author,
            coverUrl = cover,
            sourcePageUrl = url,
            qualities = qualities,
            images = images,
            notice = notice
        )
    }

    /** 依次换取元宝临时访问凭据并请求视频号预览接口，返回视频直链候选与失败原因。 */
    private fun resolveWithYuanbao(
        shortId: String,
        cookie: String
    ): Pair<List<Pair<String, String>>, String?> {
        val cookieMap = parseCookie(cookie)
        val hyUser = cookieMap["hy_user"]
        val hyToken = cookieMap["hy_token"]
        if (hyUser.isNullOrBlank() || hyToken.isNullOrBlank()) {
            return emptyList<Pair<String, String>>() to "元宝登录态不完整，请在浏览器重新登录 yuanbao.tencent.com"
        }
        val parsePayload = JSONObject()
            .put("type", "video_channel_url")
            .put("url", "https://weixin.qq.com/sph/$shortId")
            .put("scene", 1)
            .toString()
        val parseBody = postJson(
            YUANBAO_PARSE_API,
            mapOf(
                "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8",
                "Origin" to YUANBAO_ORIGIN,
                "Referer" to "$YUANBAO_ORIGIN/",
                "X-Requested-With" to "XMLHttpRequest",
                "X-Source" to "web",
                "X-Platform" to "mac",
                "X-Language" to "zh-CN",
                "X-Id" to hyUser,
                "T-Userid" to hyUser,
                "Cookie" to cookie
            ),
            parsePayload,
            desktopUserAgent = true
        ) ?: return emptyList<Pair<String, String>>() to "元宝解析接口请求失败，请检查网络后重试"
        val root = parseJson(parseBody) ?: return emptyList<Pair<String, String>>() to "元宝解析接口返回异常"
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
        val rid = "${java.lang.Long.toHexString(System.currentTimeMillis() / 1000)}-" +
            (1..8).map { "0123456789abcdef"[Random.nextInt(16)] }.joinToString("")
        val pageUrl = "$PREVIEW_ORIGIN/finder-preview/pages/feed"
        val apiUrl = "$PREVIEW_API?_rid=$rid&_pageUrl=${encode(pageUrl)}"
        val referer = "$pageUrl?entry_card_type=48&comment_scene=39&appid=0" +
            "&token=${encode(token)}&entry_scene=0&eid=${encode(exportId)}"
        val feedBody = postJson(
            apiUrl,
            mapOf(
                "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8",
                "Origin" to PREVIEW_ORIGIN,
                "Referer" to referer
            ),
            JSONObject()
                .put("baseReq", JSONObject().put("generalToken", token))
                .put("exportId", exportId)
                .toString()
        ) ?: return emptyList<Pair<String, String>>() to "视频号接口请求失败，请稍后重试"
        val feedRoot = parseJson(feedBody)
            ?: return emptyList<Pair<String, String>>() to "视频号接口返回异常"
        if (feedRoot.optInt("errCode", -1) != 0) {
            return emptyList<Pair<String, String>>() to "视频号接口返回错误，链接可能已失效"
        }
        val feedData = feedRoot.optJSONObject("data")
            ?: return emptyList<Pair<String, String>>() to "视频号接口未返回内容"
        val feedInfo = feedData.optJSONObject("feedInfo")
            ?: return emptyList<Pair<String, String>>() to "视频号接口未返回视频信息"
        val errTitle = feedData.optJSONObject("errMsg")?.let { stripHtml(it.optString("title")) }.orEmpty()
        if (errTitle.isNotBlank()) {
            return emptyList<Pair<String, String>>() to errTitle
        }
        val h264 = feedInfo.optJSONObject("h264VideoInfo")?.optString("videoUrl").orEmpty()
        val h265 = feedInfo.optJSONObject("h265VideoInfo")?.optString("videoUrl").orEmpty()
        val generic = feedInfo.optString("videoUrl")
        val out = LinkedHashSet<String>()
        val links = mutableListOf<Pair<String, String>>()
        fun add(label: String, link: String) {
            if (link.startsWith("http") && out.add(link)) links.add(label to link)
        }
        add("原画质 H.264（推荐）", h264)
        add("原画质 H.265", h265)
        add("原画质", generic)
        if (links.isEmpty()) {
            return emptyList<Pair<String, String>>() to "未获取到视频地址，该内容可能是图文动态或被限制访问"
        }
        return links to null
    }

    private fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        desktopUserAgent: Boolean = false
    ): String? {
        val builder = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
        headers.forEach { (key, value) -> if (value.isNotBlank()) builder.header(key, value) }
        if (desktopUserAgent) {
            builder.header(
                "User-Agent",
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            )
        }
        HttpClientFactory.forDownload().newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.string()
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
        private const val PREVIEW_HOST = "https://channels.weixin.qq.com"
        private const val PREVIEW_ORIGIN = PREVIEW_HOST
        private const val PREVIEW_API = "$PREVIEW_HOST/finder-preview/api/feed/get_feed_info"
        private const val YUANBAO_ORIGIN = "https://yuanbao.tencent.com"
        private const val YUANBAO_PARSE_API = "$YUANBAO_ORIGIN/api/weixin/get_parse_result"
        private val AUTH_ERROR_CODES = setOf("20000", "401", "1001", "20036")
        private val SHORT_ID_PATH = Regex("/sph/([A-Za-z0-9_-]+)")
        private val SHORT_ID_QUERY = Regex("[?&]id=([A-Za-z0-9_-]+)")

        internal fun extractShortId(url: String): String? =
            SHORT_ID_PATH.find(url)?.groupValues?.get(1)
                ?: SHORT_ID_QUERY.find(url)?.groupValues?.get(1)
                ?: UrlQuery.param(url, "id")?.takeIf { Regex("[A-Za-z0-9_-]+").matches(it) }
    }
}
