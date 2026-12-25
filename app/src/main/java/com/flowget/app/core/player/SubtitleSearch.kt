package com.flowget.app.core.player

import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.core.network.RequestDecorator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder

data class OnlineSubtitle(val name: String, val url: String, val language: String = "")

/** 在线字幕匹配：由用户配置接口，播放器内手动触发；解析 JSON 结果数组。 */
object SubtitleSearch {
    private val client get() = HttpClientFactory.shared()

    suspend fun search(endpointTemplate: String, query: String): FlowResult<List<OnlineSubtitle>> = withContext(Dispatchers.IO) {
        if (endpointTemplate.isBlank()) return@withContext FlowResult.Failure(ErrorCode.BRW_NO_MEDIA, "尚未配置字幕搜索接口，请先在设置中填写 URL 模板")
        return@withContext try {
            val url = endpointTemplate.replace("{query}", URLEncoder.encode(query, "UTF-8"))
            val builder = Request.Builder().url(url).get()
            RequestDecorator.decorate(builder, url)
            val text = client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext FlowResult.Failure(ErrorCode.BRW_NO_MEDIA, "字幕接口返回 HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
            val root = HeadersJson.parseObject(text)
            val array: JSONArray? = root?.optJSONArray("results") ?: root?.optJSONArray("data") ?: run {
                try { JSONArray(text) } catch (_: Throwable) { null }
            }
            val list = mutableListOf<OnlineSubtitle>()
            if (array != null) {
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val name = o.optString("name").ifBlank { o.optString("title").ifBlank { o.optString("label") } }
                    val u = o.optString("url").ifBlank { o.optString("link") }
                    if (u.startsWith("http")) list.add(OnlineSubtitle(name.ifBlank { "字幕 ${i + 1}" }, u, o.optString("language").ifBlank { o.optString("lang") }))
                }
            }
            FlowResult.Success(list)
        } catch (e: Exception) {
            FlowResult.Failure(ErrorCode.BRW_NO_MEDIA, e.message ?: "字幕搜索失败")
        }
    }

    suspend fun downloadText(url: String): String? = withContext(Dispatchers.IO) {
        try {
            val builder = Request.Builder().url(url).get()
            RequestDecorator.decorate(builder, url)
            client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                resp.body?.string()
            }
        } catch (_: Throwable) { null }
    }
}
