package com.flowget.app.core.network

import okhttp3.Request
import java.net.URLDecoder

/** 任务级请求头、Cookie、Referer 注入与 Cookie 合并。 */
object RequestDecorator {
    fun decorate(
        builder: Request.Builder,
        url: String,
        headers: Map<String, String> = emptyMap(),
        referer: String? = null,
        cookie: String? = null,
        userAgent: String? = null
    ): Request.Builder {
        val hasUa = headers.keys.any { it.equals("User-Agent", true) }
        if (!hasUa) builder.header("User-Agent", userAgent ?: HttpClientFactory.currentUserAgent())
        if (!referer.isNullOrBlank() && headers.keys.none { it.equals("Referer", true) }) {
            builder.header("Referer", referer)
        }
        if (!cookie.isNullOrBlank() && headers.keys.none { it.equals("Cookie", true) }) {
            builder.header("Cookie", cookie)
        }
        headers.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) builder.header(k, v)
        }
        // 下载/探测请求必须按原始字节读取，避免 OkHttp 透明 gzip 破坏 Range 与总长度
        if (headers.keys.none { it.equals("Accept-Encoding", true) }) {
            builder.header("Accept-Encoding", "identity")
        }
        return builder
    }

    /** 从 Set-Cookie 响应头提取 name=value 对。 */
    fun extractCookies(setCookies: List<String>): String =
        setCookies.mapNotNull { it.substringBefore(';').takeIf { c -> c.contains('=') } }.distinct().joinToString("; ")

    /** 从 JSON/配置文件中的 Cookie 字段解析。 */
    fun parseCookieString(raw: String): String =
        try { URLDecoder.decode(raw, "UTF-8") } catch (_: Throwable) { raw }
}
