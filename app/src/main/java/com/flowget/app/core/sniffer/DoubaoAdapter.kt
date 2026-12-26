package com.flowget.app.core.sniffer

import com.flowget.app.core.network.HttpClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

/**
 * 豆包视频分享页是前端渲染的 SPA，直接抓取链接只会得到不含视频地址的壳页面；
 * 视频信息由分享接口按 share_id + vid 返回，因此这里自行请求接口而不是解析 HTML。
 */
class DoubaoAdapter : ShortVideoAdapter {
    override val id = "doubao"
    override val platform = "豆包"
    override val version = "1.0"
    override val domains = listOf("doubao.com")
    override val selfFetching: Boolean = true

    override fun matches(host: String): Boolean =
        host.equals("doubao.com", true) || host.endsWith(".doubao.com", true)

    override suspend fun parse(url: String, html: String): ShortVideoResult? = withContext(Dispatchers.IO) {
        val shareId = queryParam(url, "share_id") ?: return@withContext null
        val vid = queryParam(url, "video_id") ?: queryParam(url, "vid") ?: return@withContext null
        val payload = JSONObject().put("share_id", shareId).put("vid", vid).toString()
        val request = Request.Builder()
            .url(API_URL)
            .header("Referer", url)
            .header("Origin", "https://www.doubao.com")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        HttpClientFactory.forDownload().newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            parseResponse(url, resp.body?.string().orEmpty())
        }
    }

    companion object {
        const val API_URL = "https://www.doubao.com/creativity/share/get_video_share_info"

        internal fun queryParam(url: String, name: String): String? {
            val query = try {
                URI(url).rawQuery
            } catch (_: Throwable) {
                null
            } ?: url.substringAfter('?', "").substringBefore('#').takeIf { it.isNotBlank() } ?: return null
            return query.split('&').firstNotNullOfOrNull { pair ->
                val key = pair.substringBefore('=')
                if (key != name) return@firstNotNullOfOrNull null
                val value = pair.substringAfter('=', "")
                if (value.isBlank()) return@firstNotNullOfOrNull null
                try {
                    URLDecoder.decode(value, "UTF-8")
                } catch (_: Throwable) {
                    value
                }
            }
        }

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
