package com.flowget.app.core.sniffer

import java.net.URI
import java.net.URLDecoder

/** 从 URL 查询串中读取参数，兼容无 `?` 或 URI 解析失败的情况。 */
internal object UrlQuery {
    fun param(url: String, name: String): String? {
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
}
