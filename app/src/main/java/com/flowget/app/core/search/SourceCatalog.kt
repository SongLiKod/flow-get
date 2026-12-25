package com.flowget.app.core.search

import com.flowget.app.core.common.HeadersJson
import org.json.JSONArray
import org.json.JSONObject

data class SourceCatalogItem(
    val name: String,
    val type: String,
    val configJson: String,
    val description: String = "",
    val enabled: Boolean = true
) {
    val key: String get() = "$name|$configJson"
}

data class SourceCheckResult(
    val ok: Boolean,
    val count: Int,
    val elapsedMs: Long,
    val message: String
)

/** 在线源目录 JSON 解析：兼容数组根节点、{"sources":[...]} 与 {"items":[...]}。 */
object SourceCatalogParser {
    fun parse(text: String): List<SourceCatalogItem> {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return emptyList()
        val array: JSONArray = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> {
                val root = JSONObject(trimmed)
                root.optJSONArray("sources") ?: root.optJSONArray("items") ?: root.optJSONArray("data")
                ?: throw IllegalArgumentException("目录 JSON 缺少 sources/items 数组")
            }
            else -> throw IllegalArgumentException("目录内容不是 JSON")
        }
        val out = LinkedHashMap<String, SourceCatalogItem>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = obj.optString("name").trim().ifBlank { "在线源 ${i + 1}" }
            val type = normalizeType(obj.optString("type"), obj)
            val configJson = when (val raw = obj.opt("configJson") ?: obj.opt("config")) {
                is JSONObject -> raw.toString()
                is String -> raw.trim()
                else -> ""
            }.ifBlank {
                // 兼容平铺字段：{"name":"...","type":"BT","mode":"html","urlTemplate":"..."}
                val flat = JSONObject()
                listOf("mode", "urlTemplate", "url", "itemsPath", "fields", "headers").forEach { key ->
                    if (obj.has(key) && !obj.isNull(key)) flat.put(key, obj.opt(key))
                }
                if (flat.has("urlTemplate") || flat.has("url") || flat.has("mode")) flat.toString() else ""
            }
            if (configJson.isBlank()) continue
            val parsedConfig = HeadersJson.parseObject(configJson) ?: continue
            if (parsedConfig.optString("urlTemplate").isBlank() && parsedConfig.optString("url").isBlank() && parsedConfig.optString("mode").isBlank()) continue
            val item = SourceCatalogItem(
                name = name,
                type = type,
                configJson = configJson,
                description = obj.optString("description").ifBlank { obj.optString("desc") }.trim(),
                enabled = obj.optBoolean("enabled", true)
            )
            out.putIfAbsent(item.key, item)
        }
        return out.values.toList()
    }

    private fun normalizeType(raw: String, obj: JSONObject): String {
        val t = raw.trim().uppercase()
        if (t in setOf("WEB", "BT", "CLOUD", "MEDIA")) return t
        val mode = obj.optString("mode").lowercase()
        val cfg = obj.opt("configJson") ?: obj.opt("config")
        val modeFromCfg = when (cfg) {
            is JSONObject -> cfg.optString("mode").lowercase()
            is String -> runCatching { JSONObject(cfg).optString("mode") }.getOrDefault("").lowercase()
            else -> ""
        }
        return when {
            mode.contains("torrent") || mode.contains("magnet") || modeFromCfg.contains("torrent") -> "BT"
            mode.contains("cloud") || mode.contains("netdisk") -> "CLOUD"
            mode.contains("media") -> "MEDIA"
            else -> "WEB"
        }
    }
}
