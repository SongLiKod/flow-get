package com.flowget.app.core.search

import com.flowget.app.core.api.ApiCategories
import com.flowget.app.core.api.ApiConfig
import com.flowget.app.core.api.ApiHttp
import com.flowget.app.core.common.HeadersJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder

data class DiscoveryItem(
    val id: String,
    val name: String,
    val target: String = SourceDiscoveryEngine.TARGET_SEARCH,
    val sourceType: String = "WEB",
    val category: String = "",
    val provider: String = "",
    val domains: String = "",
    val method: String = "GET",
    val endpointTemplate: String = "",
    val headersJson: String = "",
    val bodyTemplate: String = "",
    val description: String = "",
    val tags: String = "",
    val configJson: String = "",
    val origin: String = "内置候选",
    val templateOnly: Boolean = false
) {
    val key: String get() = "$target|$name|${configJson.ifBlank { endpointTemplate }}"

    fun toApiConfig(): ApiConfig = ApiConfig(
        id = "",
        name = name,
        category = category,
        provider = provider,
        domains = domains,
        method = method,
        endpointTemplate = endpointTemplate,
        headersJson = headersJson,
        bodyTemplate = bodyTemplate,
        enabled = true,
        builtin = false,
        description = description,
        updatedAt = System.currentTimeMillis()
    )
}

/** 搜索源/API 发现：内置候选与模板、在线目录转换、网页发现辅助。 */
object SourceDiscoveryEngine {
    const val TARGET_SEARCH = "search"
    const val TARGET_API = "api"

    fun builtInCandidates(): List<DiscoveryItem> {
        fun cfg(mode: String, url: String, extra: JSONObject.() -> Unit = {}): String =
            JSONObject().put("mode", mode).put("urlTemplate", url).apply(extra).toString()

        return listOf(
            DiscoveryItem(
                id = "cand_btdig", name = "BTDig 独立源", target = TARGET_SEARCH, sourceType = "BT",
                configJson = cfg("html", "https://btdig.com/search?q={keyword}&p={page}"),
                description = "DHT 磁力索引，适合番号 / 影视 / 合集", tags = "BT 磁力 DHT 番号 内置同款", origin = "内置候选"
            ),
            DiscoveryItem(
                id = "cand_bt4g", name = "BT4G 独立源", target = TARGET_SEARCH, sourceType = "BT",
                configJson = cfg("html", "https://bt4gprx.com/search?q={keyword}&page={page}"),
                description = "DHT 磁力索引页", tags = "BT 磁力 DHT 番号 内置同款", origin = "内置候选"
            ),
            DiscoveryItem(
                id = "cand_torrentkitty", name = "Torrent Kitty 独立源", target = TARGET_SEARCH, sourceType = "BT",
                configJson = cfg("html", "https://www.torrentkitty.tv/search/{keyword}/"),
                description = "磁力索引页，按番号 / 片名列出磁力", tags = "BT 磁力 番号 内置同款", origin = "内置候选"
            ),
            DiscoveryItem(
                id = "cand_nyaa", name = "Nyaa RSS 独立源", target = TARGET_SEARCH, sourceType = "BT",
                configJson = cfg("rss", "https://nyaa.si/?page=rss&q={keyword}&c=0_0&f=0"),
                description = "动漫 / 编号向 RSS 磁力索引", tags = "BT RSS 动漫 编号 内置同款", origin = "内置候选"
            ),
            DiscoveryItem(
                id = "cand_sukebei", name = "Sukebei Nyaa RSS 独立源", target = TARGET_SEARCH, sourceType = "BT",
                configJson = cfg("rss", "https://sukebei.nyaa.si/?page=rss&q={keyword}&c=0_0&f=0"),
                description = "番号向 RSS 磁力索引", tags = "BT RSS 番号 内置同款", origin = "内置候选"
            ),
            DiscoveryItem(
                id = "cand_apibay", name = "apibay JSON 独立源", target = TARGET_SEARCH, sourceType = "BT",
                configJson = cfg("json", "https://apibay.org/q.php?q={keyword}") {
                    put("fields", JSONObject().put("title", "name").put("infoHash", "info_hash").put("size", "size").put("seeds", "seeders"))
                },
                description = "公共 JSON 种子接口", tags = "BT JSON 种子 内置同款", origin = "内置候选"
            ),
            DiscoveryItem(
                id = "cand_torrentscsv", name = "Torrents-CSV 独立源", target = TARGET_SEARCH, sourceType = "BT",
                configJson = cfg("json", "https://torrents-csv.com/service/search?q={keyword}") {
                    put("itemsPath", "torrents")
                    put("fields", JSONObject().put("title", "name").put("infoHash", "infohash").put("size", "size_bytes").put("seeds", "seeders"))
                },
                description = "开放种子数据集 JSON 接口", tags = "BT JSON 种子 内置同款", origin = "内置候选"
            ),
            DiscoveryItem(
                id = "tpl_json", name = "JSON API 搜索源模板", target = TARGET_SEARCH, sourceType = "WEB",
                configJson = """{"mode":"json","urlTemplate":"https://example.org/api/search?q={keyword}&page={page}","itemsPath":"data.list","fields":{"title":"name","link":"url","magnet":"magnet","size":"size","seeds":"seeds"}}""",
                description = "按 JSON 字段映射提取标题、链接、磁力、大小与做种", tags = "JSON API 模板 搜索源", templateOnly = true, origin = "模板"
            ),
            DiscoveryItem(
                id = "tpl_html", name = "HTML 页面搜索源模板", target = TARGET_SEARCH, sourceType = "WEB",
                configJson = """{"mode":"html","urlTemplate":"https://example.org/search?q={keyword}&p={page}"}""",
                description = "抓取 HTML 页面中的磁力、直链、媒体与网盘链接", tags = "HTML 页面 磁力 模板 搜索源", templateOnly = true, origin = "模板"
            ),
            DiscoveryItem(
                id = "tpl_torznab", name = "Torznab 搜索源模板", target = TARGET_SEARCH, sourceType = "BT",
                configJson = """{"mode":"torznab","urlTemplate":"https://example.org/api?t=search&q={keyword}&apikey=YOUR_KEY"}""",
                description = "兼容 Torznab / Jackett / Prowlarr 索引接口", tags = "Torznab BT API 模板 搜索源", templateOnly = true, origin = "模板"
            ),
            DiscoveryItem(
                id = "tpl_rss", name = "RSS 搜索源模板", target = TARGET_SEARCH, sourceType = "BT",
                configJson = """{"mode":"rss","urlTemplate":"https://example.org/rss?q={keyword}"}""",
                description = "解析 RSS / Atom 中的 infoHash、磁力或链接", tags = "RSS BT 种子 模板 搜索源", templateOnly = true, origin = "模板"
            ),
            DiscoveryItem(
                id = "tpl_api_video", name = "视频解析 API 模板", target = TARGET_API, category = ApiCategories.VIDEO,
                method = "GET", endpointTemplate = "https://api.example.com/parse?url={url}",
                description = "添加后到 API 管理编辑地址/Headers；支持返回 JSON 或 HTML 视频直链", tags = "视频 短视频 解析 API 模板", templateOnly = true, origin = "模板"
            ),
            DiscoveryItem(
                id = "tpl_api_netdisk", name = "网盘解析 API 模板", target = TARGET_API, category = ApiCategories.NETDISK,
                method = "GET", endpointTemplate = "https://api.example.com/pan?url={url}&code={code}",
                description = "添加后到 API 管理编辑；可返回 JSON 文件列表/直链或 HTML", tags = "网盘 解析 API 模板", templateOnly = true, origin = "模板"
            ),
            DiscoveryItem(
                id = "tpl_api_subtitle", name = "字幕搜索 API 模板", target = TARGET_API, category = ApiCategories.SUBTITLE,
                method = "GET", endpointTemplate = "https://api.example.com/sub?q={query}",
                description = "添加后到 API 管理编辑；返回 JSON 字幕数组", tags = "字幕 API 模板", templateOnly = true, origin = "模板"
            ),
            DiscoveryItem(
                id = "tpl_api_image", name = "以图搜源 API 模板", target = TARGET_API, category = ApiCategories.IMAGE,
                method = "POST", endpointTemplate = "https://api.example.com/image-search",
                description = "添加后到 API 管理编辑；POST multipart image 返回 results[]", tags = "以图搜源 识图 API 模板", templateOnly = true, origin = "模板"
            )
        )
    }

    fun matches(item: DiscoveryItem, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isBlank()) return true
        val haystack = listOf(
            item.name, item.description, item.tags, item.endpointTemplate, item.configJson,
            item.sourceType, item.category, item.provider, item.origin, item.domains
        ).joinToString(" ").lowercase()
        return q.split(Regex("\\s+")).filter { it.isNotBlank() }.all { haystack.contains(it) }
    }

    fun catalogToDiscovery(item: SourceCatalogItem): DiscoveryItem = DiscoveryItem(
        id = "catalog_${item.key.hashCode()}",
        name = item.name,
        target = TARGET_SEARCH,
        sourceType = item.type,
        configJson = item.configJson,
        description = item.description,
        tags = "在线目录 ${item.type}",
        origin = "在线目录"
    )

    suspend fun discoverWeb(query: String, engine: String, endpoints: Map<String, String> = emptyMap()): List<DiscoveryItem> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext emptyList()
        val web = BuiltinWebSearchSource(
            engine = engine,
            keyword = clean,
            deep = false,
            endpoints = endpoints
        )
        val results = try {
            withTimeoutOrNull(18000) { web.search("$clean API 搜索源 接口 Torznab 磁力 RSS", 1) } ?: emptyList()
        } catch (_: Throwable) { emptyList() }
        val out = mutableListOf<DiscoveryItem>()
        results.forEach { item ->
            val url = (item.detailPage ?: item.entry).takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) } ?: return@forEach
            if (isSearchEngineUrl(url)) return@forEach
            val text = "${item.title} ${item.snippet}".lowercase()
            val host = try { URI(url).host.orEmpty() } catch (_: Throwable) { "" }
            val baseName = "${item.title.ifBlank { host }.take(52)}${if (host.isNotBlank()) " · $host" else ""}"
            when {
                text.contains("解析") && (text.contains("视频") || text.contains("短视频") || text.contains("抖音")) -> {
                    out.add(
                        DiscoveryItem(
                            id = "web_${url.hashCode()}", name = baseName, target = TARGET_API, category = ApiCategories.VIDEO,
                            method = "GET", endpointTemplate = templatizeApiUrl(url, "{url}"),
                            description = "网页发现：${item.snippet.ifBlank { item.title }.take(90)}",
                            tags = "网页发现 视频解析 API", origin = "网页发现"
                        )
                    )
                }
                text.contains("解析") && text.contains("网盘") -> {
                    out.add(
                        DiscoveryItem(
                            id = "web_${url.hashCode()}", name = baseName, target = TARGET_API, category = ApiCategories.NETDISK,
                            provider = "ANY", method = "GET", endpointTemplate = templatizeApiUrl(url, "{url}"),
                            description = "网页发现：${item.snippet.ifBlank { item.title }.take(90)}",
                            tags = "网页发现 网盘解析 API", origin = "网页发现"
                        )
                    )
                }
                else -> {
                    val sourceType = when {
                        text.contains("磁力") || text.contains("bt") || text.contains("种子") || text.contains("torrent") -> "BT"
                        text.contains("网盘") || text.contains("夸克") || text.contains("百度网盘") -> "CLOUD"
                        else -> "WEB"
                    }
                    val mode = when {
                        url.contains("torznab") || text.contains("torznab") -> "torznab"
                        url.contains(".json") || text.contains("json") -> "json"
                        url.contains("rss") || url.endsWith(".xml") || text.contains("rss") -> "rss"
                        else -> "html"
                    }
                    val urlTemplate = templatizeSearchUrl(url)
                    val config = JSONObject().put("mode", mode).put("urlTemplate", urlTemplate).toString()
                    out.add(
                        DiscoveryItem(
                            id = "web_${url.hashCode()}", name = baseName, target = TARGET_SEARCH, sourceType = sourceType,
                            configJson = config,
                            description = "网页发现：${item.snippet.ifBlank { item.title }.take(90)}",
                            tags = "网页发现 $sourceType $mode", origin = "网页发现"
                        )
                    )
                }
            }
        }
        out.distinctBy { it.target + "|" + it.endpointTemplate.ifBlank { it.configJson } }.take(10)
    }

    suspend fun checkApiCandidate(item: DiscoveryItem, keyword: String = "test"): SourceCheckResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val config = item.toApiConfig()
        if (config.endpointTemplate.isBlank() || (!config.endpointTemplate.startsWith("http://", true) && !config.endpointTemplate.startsWith("https://", true))) {
            return@withContext SourceCheckResult(false, 0, 0, "接口地址无效")
        }
        if (config.headersJson.isNotBlank() && HeadersJson.parseObject(config.headersJson) == null) {
            return@withContext SourceCheckResult(false, 0, 0, "Headers 不是有效 JSON")
        }
        try {
            val q = keyword.trim().ifBlank { "test" }
            val response = withTimeoutOrNull(10000) {
                ApiHttp.execute(
                    config,
                    mapOf(
                        "url" to q, "share_url" to q, "code" to q, "pwd" to q,
                        "query" to q, "keyword" to q, "provider" to item.provider
                    )
                )
            }
            val elapsed = System.currentTimeMillis() - started
            when {
                response == null -> SourceCheckResult(false, 0, elapsed, "超时")
                response.body.isBlank() -> SourceCheckResult(false, 0, elapsed, "HTTP ${response.code} · 返回内容为空")
                else -> SourceCheckResult(true, 1, elapsed, "HTTP ${response.code} · ${response.body.length} 字节")
            }
        } catch (e: Throwable) {
            SourceCheckResult(false, 0, System.currentTimeMillis() - started, e.message?.take(48) ?: "请求失败")
        }
    }

    private fun isSearchEngineUrl(url: String): Boolean {
        val u = url.lowercase()
        return listOf("bing.com/search", "baidu.com/s?", "google.com/search", "so.com/s?", "duckduckgo.com/").any { u.contains(it) }
    }

    private fun templatizeSearchUrl(rawUrl: String): String {
        val queryKeys = setOf("q", "wd", "query", "keyword", "keywords", "search", "s", "k", "term")
        return rewriteUrlQuery(rawUrl, queryKeys, "{keyword}") ?: rawUrl
    }

    private fun templatizeApiUrl(rawUrl: String, placeholder: String): String {
        val queryKeys = setOf("url", "share_url", "share", "link", "u", "target")
        return rewriteUrlQuery(rawUrl, queryKeys, placeholder)
            ?: rewriteUrlQuery(rawUrl, setOf("code", "pwd"), "{code}")
            ?: rawUrl
    }

    private fun rewriteUrlQuery(rawUrl: String, keys: Set<String>, placeholder: String): String? {
        return try {
            val uri = URI(rawUrl)
            val pairs = (uri.rawQuery ?: "").split('&').filter { it.isNotBlank() }.toMutableList()
            var replaced = false
            val mapped = pairs.map { pair ->
                val key = pair.substringBefore('=')
                if (key.lowercase() in keys) {
                    replaced = true
                    "$key=$placeholder"
                } else pair
            }.toMutableList()
            if (!replaced) mapped.add("q=$placeholder")
            val query = mapped.joinToString("&")
            val port = if (uri.port > 0) ":${uri.port}" else ""
            val path = uri.rawPath ?: ""
            "${uri.scheme}://${uri.host}$port$path?$query"
        } catch (_: Throwable) { null }
    }
}
