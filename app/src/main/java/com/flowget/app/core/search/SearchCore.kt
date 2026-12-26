package com.flowget.app.core.search

import com.flowget.app.core.api.ApiCategories
import com.flowget.app.core.api.ApiConfigRepository
import com.flowget.app.core.api.ApiHttp
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.common.IdGenerator
import com.flowget.app.core.netdisk.NetdiskRecognizer
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.data.db.AppDatabase
import com.flowget.app.data.db.SearchFavoriteEntity
import com.flowget.app.data.db.SearchHistoryEntity
import com.flowget.app.data.db.SearchSourceEntity
import com.flowget.app.data.settings.SettingsRepository
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.net.URLEncoder

/** 解析搜索/索引 API 模板；未配置时回退内置默认 URL。 */
fun resolveSearchEndpoint(
    endpoints: Map<String, String>,
    provider: String,
    fallback: String,
    query: String,
    page: Int
): String {
    val key = provider.lowercase()
    if (!endpoints.containsKey(key)) return if (endpoints.isNotEmpty()) "" else fallback
    val template = endpoints[key].orEmpty()
    if (template.isBlank()) return ""
    val safePage = page.coerceAtLeast(1)
    val start = (safePage - 1) * 10
    return ApiHttp.render(
        template,
        mapOf(
            "query" to query,
            "keyword" to query,
            "page" to safePage.toString(),
            "page0" to (safePage - 1).toString(),
            "start" to start.toString(),
            "first" to (start + 1).toString(),
            "pn" to safePage.toString(),
            "num" to "20"
        )
    )
}

enum class SourceType { WEB, BT, CLOUD, MEDIA }
enum class ResultType(val label: String) { DIRECT("直链"), BT("BT/磁力"), MEDIA("网页媒体"), CLOUD("网盘分享"), WEB("网页") }

data class SearchItem(
    val type: ResultType,
    val title: String,
    val size: Long = 0,
    val seeds: Int = 0,
    val leechers: Int = 0,
    val time: Long = 0,
    val source: String = "",
    val entry: String,
    val sourceName: String = "",
    val infoHash: String? = null,
    val extractCode: String? = null,
    val cloudProvider: String? = null,
    val requiresExtractCode: Boolean = false,
    val accessRestricted: Boolean = false,
    val detailPage: String? = null,
    val relevance: Double = 0.0,
    val fileType: String = "",
    val snippet: String = ""
) {
    val fingerprint: String get() = infoHash ?: entry.substringBefore('?').lowercase()
    val canDownload: Boolean get() = !accessRestricted
}

interface SearchSource {
    val id: String
    val type: SourceType
    val name: String
    suspend fun search(keyword: String, page: Int = 1): List<SearchItem>
}

data class SearchFilter(
    val fileTypes: Set<String> = emptySet(), // VIDEO/AUDIO/DOC/ARCHIVE/OTHER
    val minSize: Long = 0,
    val maxSize: Long = 0,
    val timeWithinDays: Int = 0, // 0 all
    val sortBy: String = "RELEVANCE" // RELEVANCE / SIZE / SEEDS
)

data class SearchResponse(
    val items: List<SearchItem>,
    val errors: Map<String, String>,
    val elapsedMs: Long,
    val notes: Map<String, String> = emptyMap()
)

/** 通用检索源实现：JSON API / 网页 HTML / Torznab/RSS / 网盘分享解析。配置由用户自行添加。 */
class ConfigurableSearchSource(
    override val id: String,
    override val type: SourceType,
    override val name: String,
    private val configJson: String
) : SearchSource {
    private val client = HttpClientFactory.shared()
    private val btTrackers = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce"
    )

    override suspend fun search(keyword: String, page: Int): List<SearchItem> = withContext(Dispatchers.IO) {
        val cfg = HeadersJson.parseObject(configJson) ?: JSONObject()
        val mode = cfg.optString("mode", when (type) {
            SourceType.BT -> "html"
            else -> "html"
        }).lowercase()
        val headers = mutableMapOf<String, String>()
        cfg.optJSONObject("headers")?.let { obj -> obj.keys().forEach { k -> headers[k] = obj.optString(k) } }
        val keywordEncoded = URLEncoder.encode(keyword, "UTF-8")
        val urlTemplate = cfg.optString("urlTemplate").ifBlank { cfg.optString("url") }
        val url = urlTemplate.replace("{keyword}", keywordEncoded).replace("{page}", page.toString())
        if (url.isBlank()) throw IllegalStateException("搜索源未配置 url/urlTemplate")
        val req = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> req.header(k, v) }
        val resp = client.newCall(req.build()).execute()
        resp.use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            val body = r.body?.string().orEmpty()
            when (mode) {
                "json" -> parseJson(body, cfg, keyword)
                "torznab", "rss", "xml" -> parseTorznab(body, keyword)
                else -> parseHtml(body, keyword, url)
            }
        }
    }

    private fun parseJson(body: String, cfg: JSONObject, keyword: String): List<SearchItem> {
        val root = try { JSONObject(body) } catch (_: Throwable) { return emptyList() }
        val arrayKey = cfg.optString("itemsPath", "")
        val array = findArray(root, arrayKey) ?: return emptyList()
        val fields = cfg.optJSONObject("fields")
        fun field(item: JSONObject, name: String, default: String = ""): String {
            val key = fields?.optString(name)?.takeIf { it.isNotBlank() } ?: name
            return item.optString(key, default)
        }
        val out = mutableListOf<SearchItem>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val title = field(obj, "title").ifBlank { field(obj, "name") }
            val rawEntry = field(obj, "magnet").ifBlank { field(obj, "link") }.ifBlank { field(obj, "url") }
            val hashField = field(obj, "infoHash").ifBlank {
                obj.optString("infohash").ifBlank { obj.optString("info_hash").ifBlank { obj.optString("hash") } }
            }
            val hash = normalizeInfoHash(hashField) ?: normalizeInfoHash(rawEntry) ?: extractInfoHash(rawEntry)
            val entry = when {
                rawEntry.startsWith("magnet:", true) -> rawEntry
                hash != null && (type == SourceType.BT || rawEntry.isBlank() || normalizeInfoHash(rawEntry) != null) ->
                    com.flowget.app.core.bt.TorrentParser.buildMagnet(hash, title, btTrackers)
                else -> rawEntry
            }
            if (entry.isBlank()) continue
            val typeDetected = when {
                entry.startsWith("magnet:", true) -> ResultType.BT
                entry.contains(".m3u8", true) || entry.contains(".mpd", true) -> ResultType.MEDIA
                containsCloudLink(entry) -> ResultType.CLOUD
                else -> if (type == SourceType.BT) ResultType.BT else ResultType.DIRECT
            }
            val cloudInfo = if (typeDetected == ResultType.CLOUD) parseCloud(entry) else null
            out.add(
                SearchItem(
                    type = typeDetected, title = title.ifBlank { entry.take(60) },
                    size = parseSize(field(obj, "size")), seeds = field(obj, "seeds").toIntOrNull() ?: 0,
                    leechers = field(obj, "leechers").toIntOrNull() ?: 0,
                    time = parseTime(field(obj, "time")), source = name, entry = entry,
                    sourceName = name, infoHash = extractInfoHash(entry),
                    extractCode = cloudInfo?.first, cloudProvider = cloudInfo?.second,
                    requiresExtractCode = cloudInfo?.first != null,
                    relevance = relevance(keyword, title), fileType = fileTypeOf(title.ifBlank { entry })
                )
            )
        }
        return out
    }

    private fun findArray(root: JSONObject, path: String): JSONArray? {
        if (path.isBlank()) {
            if (root.has("results") && root.optJSONArray("results") != null) return root.optJSONArray("results")
            if (root.has("data")) {
                val d = root.opt("data")
                if (d is JSONArray) return d
                if (d is JSONObject) return findArray(d, "")
            }
            if (root.has("items")) return root.optJSONArray("items")
            return null
        }
        var current: Any? = root
        path.split('.').forEach { seg ->
            current = when (current) {
                is JSONObject -> current.opt(seg)
                is JSONArray -> current.opt(seg.toIntOrNull() ?: 0)
                else -> null
            }
        }
        return current as? JSONArray
    }

    private fun parseHtml(body: String, keyword: String, baseUrl: String): List<SearchItem> {
        val unescaped = body.replace("&amp;", "&").replace("\\/", "/")
        val out = mutableListOf<SearchItem>()
        // 磁力链接及锚文本
        Regex("magnet:\\?[^\"'\\s<>]+", RegexOption.IGNORE_CASE).findAll(unescaped).forEach { m ->
            val magnet = m.value
            val idx = m.range.first
            val contextStart = (idx - 300).coerceAtLeast(0)
            val context = unescaped.substring(contextStart, m.range.first)
            val anchor = Regex(">([^<>]{3,120})</a>\\s*$").find(context)?.groupValues?.get(1)?.trim()
            val title = anchor?.takeIf { it.length > 2 } ?: "磁力资源 ${extractInfoHash(magnet)?.take(8) ?: ""}"
            val size = Regex("(\\d+(?:\\.\\d+)?\\s*(?:GB|MB|KB|TB))", RegexOption.IGNORE_CASE).find(context)?.groupValues?.get(1)?.let { parseSize(it) } ?: 0
            out.add(
                SearchItem(
                    type = ResultType.BT, title = title, size = size, source = name, entry = magnet,
                    sourceName = name, infoHash = extractInfoHash(magnet), relevance = relevance(keyword, title),
                    fileType = fileTypeOf(title)
                )
            )
        }
        // BT 索引页常见只暴露 40 位 InfoHash 的锚点
        if (type == SourceType.BT) {
            val seen = out.mapNotNull { it.infoHash?.lowercase() }.toMutableSet()
            Regex("""\b([0-9a-fA-F]{40})\b""").findAll(unescaped).forEach { m ->
                val hash = m.groupValues[1].lowercase()
                if (!seen.add(hash)) return@forEach
                val ctxStart = (m.range.first - 220).coerceAtLeast(0)
                val ctxEnd = (m.range.last + 220).coerceAtMost(unescaped.length)
                val context = unescaped.substring(ctxStart, ctxEnd)
                if (!Regex("""magnet|btih|info_hash|/torrent/|/info/|种子|磁力|torrent""", RegexOption.IGNORE_CASE).containsMatchIn(context)) return@forEach
                val anchor = Regex(""">([^<>]{3,140})</a>""").findAll(context)
                    .map { Jsoup.parse(it.groupValues[1]).text().trim() }
                    .firstOrNull { it.length >= 3 && !it.equals("magnet", true) && !it.matches(Regex("[0-9a-fA-F]{40}")) && !it.startsWith("http") }
                val title = anchor ?: keyword
                val size = parseSize(context)
                val seeds = Regex("""(?:seeders?|seeds?|做种)\s*[:：]?\s*(\d{1,6})""", RegexOption.IGNORE_CASE).find(context)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val magnet = com.flowget.app.core.bt.TorrentParser.buildMagnet(hash, title, btTrackers)
                out.add(
                    SearchItem(
                        type = ResultType.BT, title = title, size = size, seeds = seeds, source = name, entry = magnet,
                        sourceName = name, infoHash = hash, relevance = relevance(keyword, title),
                        fileType = fileTypeOf(title)
                    )
                )
            }
        }
        // 直链/媒体/网盘链接
        Regex("href=[\"'](https?://[^\"']+)[\"'][^>]*>([^<>]{2,160})</a>", RegexOption.IGNORE_CASE).findAll(unescaped).forEach { m ->
            val link = m.groupValues[1]
            val title = m.groupValues[2].trim()
            val cloud = parseCloud(link)
            val type = when {
                cloud != null -> ResultType.CLOUD
                link.contains(".m3u8", true) || link.contains(".mpd", true) || Regex("\\.(mp4|webm|mkv|mp3|m4a)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(link) -> ResultType.MEDIA
                Regex("\\.(zip|rar|7z|apk|pdf|txt|docx?|xlsx?|iso|exe|dmg|tar\\.gz)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(link) -> ResultType.DIRECT
                else -> return@forEach
            }
            out.add(
                SearchItem(
                    type = type, title = title.ifBlank { link.take(60) }, source = name, entry = link,
                    sourceName = name, extractCode = cloud?.first, cloudProvider = cloud?.second,
                    requiresExtractCode = cloud?.first != null, relevance = relevance(keyword, title),
                    fileType = fileTypeOf(title.ifBlank { link })
                )
            )
        }
        // 合并重复
        return out.distinctBy { it.fingerprint }.take(200)
    }

    private fun parseTorznab(body: String, keyword: String): List<SearchItem> {
        val out = mutableListOf<SearchItem>()
        try {
            val factory = XmlPullParserFactory.newInstance(); factory.isNamespaceAware = false
            val parser = factory.newPullParser(); parser.setInput(body.reader())
            var event = parser.eventType
            var inItem = false
            var title = ""; var link = ""; var magnet = ""; var infoHash = ""; var size = 0L; var seeds = 0; var date = ""
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    val tag = parser.name.substringAfter(':').lowercase()
                    when (tag) {
                        "item" -> { inItem = true; title = ""; link = ""; magnet = ""; infoHash = ""; size = 0; seeds = 0; date = "" }
                        "title" -> if (inItem) title = parser.nextText().trim()
                        "link" -> if (inItem) link = parser.nextText().trim()
                        "guid" -> if (inItem && link.isBlank()) link = parser.nextText().trim()
                        "enclosure" -> if (inItem) {
                            val u = parser.getAttributeValue(null, "url") ?: ""
                            if (u.startsWith("magnet", true)) magnet = u else if (link.isBlank()) link = u
                            size = parser.getAttributeValue(null, "length")?.toLongOrNull() ?: size
                        }
                        "attr" -> if (inItem) {
                            when (parser.getAttributeValue(null, "name")?.lowercase()) {
                                "magneturl" -> magnet = parser.getAttributeValue(null, "value") ?: magnet
                                "seeders", "seeds" -> seeds = parser.getAttributeValue(null, "value")?.toIntOrNull() ?: seeds
                                "size" -> size = parser.getAttributeValue(null, "value")?.toLongOrNull() ?: size
                            }
                        }
                        "pubdate" -> if (inItem) date = parser.nextText().trim()
                        "size" -> if (inItem) size = parser.nextText().trim().toLongOrNull() ?: size
                        "seeders" -> if (inItem) seeds = parser.nextText().trim().toIntOrNull() ?: seeds
                        "infohash" -> if (inItem) infoHash = parser.nextText().trim()
                    }
                } else if (event == XmlPullParser.END_TAG && parser.name.substringAfter(':').lowercase() == "item") {
                    inItem = false
                    val rawEntry = magnet.ifBlank { link }
                    val hash = normalizeInfoHash(infoHash) ?: normalizeInfoHash(link) ?: extractInfoHash(magnet)
                    val entry = if (!rawEntry.startsWith("magnet", true) && hash != null) {
                        com.flowget.app.core.bt.TorrentParser.buildMagnet(hash, title, btTrackers)
                    } else rawEntry
                    if (entry.isNotBlank()) {
                        val isMagnet = entry.startsWith("magnet", true)
                        out.add(
                            SearchItem(
                                type = if (isMagnet) ResultType.BT else ResultType.DIRECT, title = title,
                                size = size, seeds = seeds, time = parseTime(date), source = name, entry = entry,
                                sourceName = name, infoHash = extractInfoHash(entry), relevance = relevance(keyword, title),
                                fileType = fileTypeOf(title)
                            )
                        )
                    }
                }
                event = parser.next()
            }
        } catch (t: Throwable) { FLog.w("SEARCH", "torznab parse failed: ${t.message}") }
        return out
    }

    private fun containsCloudLink(text: String): Boolean = parseCloud(text) != null

    private fun parseCloud(text: String): Pair<String?, String>? {
        val providers = mapOf(
            "baidu" to Regex("pan\\.baidu\\.com/s/([A-Za-z0-9_\\-]+)"),
            "quark" to Regex("pan\\.quark\\.cn/s/([A-Za-z0-9_\\-]+)"),
            "aliyun" to Regex("(?:www\\.)?aliyundrive\\.com/s/([A-Za-z0-9_\\-]+)|alipan\\.com/s/([A-Za-z0-9_\\-]+)"),
            "115" to Regex("115\\.com/s/([A-Za-z0-9_\\-]+)"),
            "tianyi" to Regex("cloud\\.189\\.cn/t/([A-Za-z0-9_\\-]+)")
        )
        for ((provider, regex) in providers) {
            val m = regex.find(text) ?: continue
            val code = Regex("[?&]pwd=([A-Za-z0-9]{4})", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
            return code to provider
        }
        return null
    }

    private fun extractInfoHash(text: String): String? {
        val m = Regex("urn:btih:([A-Za-z0-9]{32,40})", RegexOption.IGNORE_CASE).find(text) ?: return null
        return com.flowget.app.core.bt.TorrentParser.normalizeHash(m.groupValues[1])
    }

    private fun normalizeInfoHash(text: String): String? {
        val t = text.trim()
        if (t.matches(Regex("[0-9a-fA-F]{40}"))) return t.lowercase()
        if (t.matches(Regex("[A-Za-z2-7]{32}"))) return com.flowget.app.core.bt.TorrentParser.normalizeHash(t)
        return extractInfoHash(t)
    }

    private fun parseSize(text: String): Long {
        val t = text.trim()
        t.toLongOrNull()?.let { return it }
        val m = Regex("(\\d+(?:\\.\\d+)?)\\s*(TB|GB|MB|KB|B)", RegexOption.IGNORE_CASE).find(t) ?: return 0
        val v = m.groupValues[1].toDoubleOrNull() ?: return 0
        val mult = when (m.groupValues[2].uppercase()) {
            "TB" -> 1024L * 1024 * 1024 * 1024; "GB" -> 1024L * 1024 * 1024; "MB" -> 1024L * 1024; "KB" -> 1024L; else -> 1L
        }
        return (v * mult).toLong()
    }

    private fun parseTime(text: String): Long {
        text.trim().toLongOrNull()?.let { return if (it < 10_000_000_000L) it * 1000 else it }
        return try {
            val fmt = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
            fmt.parse(text)?.time ?: 0L
        } catch (_: Throwable) { 0L }
    }

    private fun relevance(keyword: String, title: String): Double {
        val k = keyword.lowercase().trim()
        if (k.isBlank()) return 0.5
        val t = title.lowercase()
        var score = 0.0
        if (t.contains(k)) score += 1.0
        val tokens = k.split(' ').filter { it.isNotBlank() }
        if (tokens.isNotEmpty()) {
            val hit = tokens.count { t.contains(it) }
            score += hit.toDouble() / tokens.size
        }
        return (score / 2.0).coerceIn(0.0, 1.0)
    }

    private fun fileTypeOf(text: String): String {
        val lower = text.lowercase()
        return when {
            Regex("\\.(mp4|mkv|avi|mov|webm|ts|flv|rmvb|wmv|m3u8|mpd)").containsMatchIn(lower) || lower.contains("1080p") || lower.contains("2160p") || lower.contains("4k") -> "VIDEO"
            Regex("\\.(mp3|flac|wav|aac|m4a|ogg)").containsMatchIn(lower) || lower.contains("无损") || lower.contains("专辑") -> "AUDIO"
            Regex("\\.(pdf|docx?|xlsx?|pptx?|txt|epub|azw3)").containsMatchIn(lower) -> "DOC"
            Regex("\\.(zip|rar|7z|tar|gz|iso)").containsMatchIn(lower) -> "ARCHIVE"
            else -> "OTHER"
        }
    }
}

/**
 * 内置全网网页搜索：无需配置任何搜索源即可使用。
 * 根据设置中的搜索引擎抓取公开搜索结果页：
 * - 精确编号（如 HEYZO-0193 / ABC-123）自动使用引号精确检索并只保留编号匹配结果；
 * - 分别执行通用关键词、磁力/磁力/流媒体/网盘规则查询、filetype 规则查询；
 * - 对命中的结果页进一步抓取页面内容，提取磁力链接、网盘分享、直链与 HLS/DASH/MP4 媒体地址；
 * - 结果按 BT/磁力、网盘、直链、网页媒体、网页分组。
 */
class BuiltinWebSearchSource(
    private val engine: String = "bing",
    private val keyword: String = "",
    private val deep: Boolean = false,
    private val endpoints: Map<String, String> = emptyMap()
) : SearchSource {
    override val id: String = "builtin_web_search"
    override val type: SourceType = SourceType.WEB
    override val name: String = "内置全网搜索"

    private data class PageResult(val title: String, val href: String, val snippet: String)

    private val client = HttpClientFactory.create(connectTimeoutSec = 7, readTimeoutSec = 10)
    private val desktopUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private val exactCodeNorm: String? = detectExactCode(keyword)
    private val keywordTokens: List<String> = keyword.lowercase()
        .split(Regex("""[\s,，。;；|/\\]+"""))
        .map { it.trim() }
        .filter { it.length >= 1 && it !in setOf("的", "了", "和", "与", "a", "an", "the", "of", "to") }

    fun isExactCodeQuery(): Boolean = exactCodeNorm != null

    private fun engineName(): String = when (engine.lowercase()) {
        "baidu" -> "百度网页搜索"
        "google" -> "Google 网页搜索"
        "duckduckgo" -> "DuckDuckGo 网页搜索"
        "so" -> "360 网页搜索"
        else -> "必应网页搜索"
    }

    override suspend fun search(keyword: String, page: Int): List<SearchItem> = withContext(Dispatchers.IO) {
        val primary = engine.lowercase().ifBlank { "bing" }
        val jobs = mutableListOf<Pair<String, String>>()
        if (exactCodeNorm != null) {
            val code = keyword.trim()
            jobs.add(primary to "\"$code\"")
            if (primary != "baidu") jobs.add("baidu" to code)
            jobs.add("so" to "\"$code\"")
            jobs.add(primary to "\"$code\" magnet 磁力 m3u8 mp4 网盘")
            if (primary != "baidu") jobs.add("baidu" to "$code 磁力 下载")
            if (deep) {
                jobs.add(primary to "$code 磁力链接 种子 torrent")
                jobs.add("so" to "$code 磁力 种子 下载")
                jobs.add(primary to "$code 百度网盘 夸克 提取码")
            }
        } else {
            jobs.add(primary to keyword.trim())
            jobs.add("so" to keyword.trim())
            jobs.add(primary to "$keyword 磁力 magnet m3u8 网盘")
            jobs.add(primary to "$keyword filetype:mp4 OR filetype:mp3 OR filetype:zip OR filetype:pdf")
            if (primary != "baidu") jobs.add("baidu" to keyword.trim())
            if (deep) {
                jobs.add(primary to "$keyword 磁力链接 种子 torrent 下载")
                jobs.add(primary to "$keyword 百度网盘 夸克 阿里云盘 提取码")
                jobs.add("so" to "$keyword 磁力 下载")
            }
        }
        val rawPages = mutableListOf<PageResult>()
        var lastError: Throwable? = null
        coroutineScope {
            jobs.map { (eng, q) ->
                async(Dispatchers.IO) {
                    try {
                        withTimeoutOrNull(6500) { searchPages(eng, q, page) } ?: emptyList()
                    } catch (t: Throwable) {
                        lastError = t
                        emptyList()
                    }
                }
            }.awaitAll().forEach { rawPages.addAll(it) }
        }
        // 关键过滤：精确编号只保留编号匹配结果；普通关键词要求标题/摘要/链接命中关键词
        val pages = rawPages
            .distinctBy { it.href.substringBefore('#').trimEnd('/') }
            .filter { isRelevantText("${it.title} ${it.snippet} ${it.href}") }
            .let { if (exactCodeNorm != null) it.sortedWith(compareByDescending<PageResult> { pagePriority(it) }.thenBy { it.href.length }) else it }
        val engineItems = pages.flatMap { buildItems(it) }.distinctBy { it.fingerprint }
        // 对命中的结果页抓取真实资源链接（磁力 / 网盘 / m3u8 / mp4 / 直链）
        val scanCandidates = pages
            .filter { !isDirectFile(it.href) && !isSearchEngineHost(it.href) && !isNonHtmlPage(it.href) }
            .sortedByDescending { pagePriority(it) }
            .take(if (deep) (if (exactCodeNorm != null) 10 else 8) else (if (exactCodeNorm != null) 6 else 4))
        val scannedItems = coroutineScope {
            scanCandidates.map { p ->
                async(Dispatchers.IO) {
                    try { withTimeoutOrNull(4500) { scanPage(p) } ?: emptyList() } catch (_: Throwable) { emptyList() }
                }
            }.awaitAll()
        }.flatten().distinctBy { it.fingerprint }
        val combined = (scannedItems + engineItems)
            .distinctBy { it.fingerprint }
            .sortedWith(compareByDescending<SearchItem> { downloadPriority(it) }.thenByDescending { it.relevance })
            .take(if (deep) 140 else 80)
        if (combined.isEmpty() && lastError != null && rawPages.isEmpty()) throw lastError!!
        combined
    }

    private fun detectExactCode(raw: String): String? {
        val t = raw.trim()
        if (t.isBlank() || t.contains(' ')) {
            // 允许 "ABC-123" 这种单个编号，空白分词后仅当整体是一个编号时才启用精确编号模式
            if (t.contains(' ')) return null
        }
        val pattern = Regex("""^[A-Za-z]{2,12}[-_ ]?\d{2,8}(?:[-_ ]\d{2,6})?$""")
        if (!pattern.matches(t)) return null
        return normalizeCode(t).takeIf { it.length >= 4 }
    }

    private fun normalizeCode(text: String): String = text.uppercase().replace(Regex("""[^A-Z0-9]"""), "")

    private fun isRelevantText(text: String): Boolean {
        if (exactCodeNorm != null) return normalizeCode(text).contains(exactCodeNorm)
        if (keywordTokens.isEmpty()) return true
        val lower = text.lowercase()
        return keywordTokens.any { lower.contains(it) }
    }

    private fun pagePriority(p: PageResult): Int {
        val lower = "${p.title} ${p.snippet}".lowercase()
        var score = 0
        if (exactCodeNorm != null && normalizeCode("${p.title} ${p.snippet} ${p.href}").contains(exactCodeNorm)) score += 6
        if (lower.contains("磁力") || lower.contains("magnet") || lower.contains("torrent") || lower.contains("种子")) score += 4
        if (lower.contains("m3u8") || lower.contains("mp4") || lower.contains("在线观看") || lower.contains("在线播放") || lower.contains("下载")) score += 3
        if (lower.contains("网盘") || lower.contains("百度网盘") || lower.contains("夸克") || lower.contains("阿里云盘") || lower.contains("提取码")) score += 3
        if (lower.contains("高清") || lower.contains("1080p") || lower.contains("4k")) score += 1
        return score
    }

    private fun downloadPriority(item: SearchItem): Int = when (item.type) {
        ResultType.BT -> if (item.entry.startsWith("magnet:", true)) 5 else 4
        ResultType.CLOUD -> if (item.entry.contains("/s/") || item.entry.contains("/t/")) 5 else 4
        ResultType.MEDIA -> if (isMediaFileUrl(item.entry)) 5 else 4
        ResultType.DIRECT -> 5
        ResultType.WEB -> 1
    }

    private fun isMediaFileUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return Regex("""\.(m3u8|mpd|mp4|webm|mkv|mov|flv|ts|mp3|m4a|aac|flac|wav|ogg)$""").containsMatchIn(path)
    }

    private fun isDirectFile(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return Regex("""\.(zip|rar|7z|tar|gz|iso|apk|pdf|docx?|xlsx?|pptx?|txt|epub|torrent|mp4|mkv|mp3|m4a|flac|wav)$""").containsMatchIn(path)
    }

    private fun isSearchEngineHost(url: String): Boolean {
        val lower = url.lowercase()
        // 注意：media 的 /link?url= 是跳转链接，属于目标页面入口，不能排除
        return listOf("bing.com/search", "baidu.com/s?", "google.com/search", "duckduckgo.com/").any { lower.contains(it) }
    }

    private fun isNonHtmlPage(url: String): Boolean {
        val lower = url.lowercase()
        val blockedHosts = listOf("image.baidu.com", "image.so.com", "image.search.", "video.baidu.com", "map.baidu.com", "translate.google.", "tieba.baidu.com/p/")
        if (blockedHosts.any { lower.contains(it) }) return true
        if (lower.contains("tn=baiduimage") || lower.contains("tn=baiduvideo") || lower.contains(".jpg") || lower.contains(".jpeg") || lower.contains(".png") || lower.contains(".gif") || lower.contains(".webp")) return true
        return false
    }

    private suspend fun searchPages(eng: String, query: String, page: Int): List<PageResult> = withContext(Dispatchers.IO) {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val start = ((page - 1).coerceAtLeast(0)) * 10
        val e = eng.lowercase().ifBlank { "bing" }
        val fallbackUrl = when (e) {
            "baidu" -> "https://www.baidu.com/s?wd=$encoded&pn=$start&rn=20"
            "google" -> "https://www.google.com/search?q=$encoded&num=20&start=$start"
            "duckduckgo" -> "https://html.duckduckgo.com/html/?q=$encoded&s=$start"
            "so" -> SoSearchParser.searchUrl(query, page)
            else -> "https://www.bing.com/search?q=$encoded&first=${start + 1}&count=20"
        }
        val url = resolveSearchEndpoint(endpoints, e, fallbackUrl, query, page)
        if (url.isBlank()) return@withContext emptyList()
        val html = if (e == "so") SoSearchLimiter.limited { fetchHtml(url) } else fetchHtml(url)
        val results = when (e) {
            "baidu" -> parseBaidu(html, url)
            "google" -> parseGoogle(html, url)
            "duckduckgo" -> parseDuckDuckGo(html, url)
            "so" -> SoSearchParser.parse(html, url).map { PageResult(it.title, it.href, it.snippet) }
            else -> parseBing(html, url).ifEmpty { fetchBingRss(query, page) }
        }
        results
    }

    private fun fetchHtml(url: String): String = fetchHtmlWithFinalUrl(url).first

    private fun fetchHtmlWithFinalUrl(url: String): Pair<String, String> {
        val req = okhttp3.Request.Builder().url(url).get()
            .header("User-Agent", desktopUa)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("搜索引擎返回 HTTP ${resp.code}")
            val body = resp.body?.string()?.take(2_000_000) ?: ""
            return body to resp.request.url.toString()
        }
    }

    private fun parseBing(html: String, baseUrl: String): List<PageResult> {
        val doc = Jsoup.parse(html, baseUrl)
        val list = mutableListOf<PageResult>()
        doc.select("li.b_algo").forEach { el ->
            val a = el.selectFirst("h2 a") ?: el.selectFirst("a[href]") ?: return@forEach
            val href = cleanHref(a.absUrl("href").ifBlank { a.attr("href") })
            val title = a.text().trim()
            if (title.isBlank() || !isUsableResult(href, title)) return@forEach
            val snippet = el.selectFirst(".b_caption p, .b_lineclamp2, .b_lineclamp3, p")?.text()?.trim().orEmpty()
            list.add(PageResult(title, href, snippet))
        }
        if (list.isEmpty()) {
            doc.select("h2 a[href]").forEach { a ->
                val href = cleanHref(a.absUrl("href").ifBlank { a.attr("href") })
                val title = a.text().trim()
                if (title.isNotBlank() && isUsableResult(href, title)) list.add(PageResult(title, href, ""))
            }
        }
        return list
    }

    private fun fetchBingRss(query: String, page: Int): List<PageResult> {
        return try {
            val encoded = java.net.URLEncoder.encode(query, "UTF-8")
            val fallback = "https://www.bing.com/search?format=rss&q=$encoded&first=${(page - 1).coerceAtLeast(0) * 10 + 1}"
            val url = resolveSearchEndpoint(endpoints, "bing_rss", fallback, query, page)
            if (url.isBlank()) return emptyList()
            val xml = fetchHtml(url)
            val list = mutableListOf<PageResult>()
            Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
                val item = m.groupValues[1]
                val title = Jsoup.parse(Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(item)?.groupValues?.get(1) ?: "").text()
                val link = Regex("<link>(.*?)</link>", RegexOption.DOT_MATCHES_ALL).find(item)?.groupValues?.get(1)?.trim() ?: ""
                val desc = Jsoup.parse(Regex("<description>(.*?)</description>", RegexOption.DOT_MATCHES_ALL).find(item)?.groupValues?.get(1) ?: "").text()
                if (title.isNotBlank() && link.startsWith("http")) list.add(PageResult(title, link, desc))
            }
            list
        } catch (_: Throwable) { emptyList() }
    }

    private fun parseDuckDuckGo(html: String, baseUrl: String): List<PageResult> {
        val doc = Jsoup.parse(html, baseUrl)
        val list = mutableListOf<PageResult>()
        val blocks = doc.select("div.result").ifEmpty { doc.select("div.results_links") }
        blocks.forEach { el ->
            val a = el.selectFirst("a.result__a") ?: el.selectFirst("a[href]") ?: return@forEach
            val href = decodeDuckUrl(a.absUrl("href").ifBlank { a.attr("href") })
            val title = a.text().trim()
            if (title.isBlank() || !isUsableResult(href, title)) return@forEach
            val snippet = el.selectFirst(".result__snippet")?.text()?.trim().orEmpty()
            list.add(PageResult(title, href, snippet))
        }
        return list
    }

    private fun decodeDuckUrl(raw: String): String {
        return try {
            val uri = java.net.URI(raw)
            val query = uri.rawQuery ?: return raw
            query.split('&').firstOrNull { it.startsWith("uddg=") }?.let {
                URLDecoder.decode(it.substringAfter('='), "UTF-8")
            } ?: raw
        } catch (_: Throwable) { raw }
    }

    private fun parseBaidu(html: String, baseUrl: String): List<PageResult> {
        val doc = Jsoup.parse(html, baseUrl)
        val list = mutableListOf<PageResult>()
        doc.select("div.result, div.c-container").forEach { el ->
            val a = el.selectFirst("h3 a") ?: el.selectFirst("a[href]") ?: return@forEach
            val href = cleanHref(a.absUrl("href").ifBlank { a.attr("href") })
            val title = a.text().trim()
            if (title.isBlank() || title == "百度一下" || !isUsableResult(href, title)) return@forEach
            val snippet = el.selectFirst(".c-abstract, .content-right_8Zs40, .c-span-last, p")?.text()?.trim().orEmpty()
            list.add(PageResult(title, href, snippet))
        }
        if (list.isEmpty()) {
            doc.select("h3 a[href]").forEach { a ->
                val title = a.text().trim(); val href = cleanHref(a.absUrl("href").ifBlank { a.attr("href") })
                if (title.isNotBlank() && isUsableResult(href, title)) list.add(PageResult(title, href, ""))
            }
        }
        return list
    }

    private fun parseGoogle(html: String, baseUrl: String): List<PageResult> {
        val doc = Jsoup.parse(html, baseUrl)
        val list = mutableListOf<PageResult>()
        doc.select("div.g, div.MjjYud, div.tF2Cxc").forEach { el ->
            val a = el.selectFirst("a:has(h3)") ?: el.selectFirst("a[href]") ?: return@forEach
            val rawHref = a.absUrl("href").ifBlank { a.attr("href") }
            val href = if (rawHref.contains("/url?q=")) URLDecoder.decode(rawHref.substringAfter("/url?q=").substringBefore('&'), "UTF-8") else cleanHref(rawHref)
            val title = (el.selectFirst("h3")?.text() ?: a.text()).trim()
            if (title.isBlank() || !isUsableResult(href, title)) return@forEach
            val snippet = el.selectFirst(".VwiC3b, span.aCOpRe, div.IsZvec")?.text()?.trim().orEmpty()
            list.add(PageResult(title, href, snippet))
        }
        return list
    }

    private fun cleanHref(raw: String): String {
        val h = raw.trim()
        if (h.startsWith("//")) return "https:$h"
        if (h.startsWith("/url?q=")) return URLDecoder.decode(h.substringAfter("/url?q=").substringBefore('&'), "UTF-8")
        return h
    }

    private fun isUsableResult(href: String, title: String): Boolean {
        if (!href.startsWith("http://", true) && !href.startsWith("https://", true)) return false
        val lower = href.lowercase()
        val blocked = listOf("bing.com/search", "bing.com/images", "bing.com/videos", "bing.com/news", "microsoft.com", "go.microsoft.com", "baidu.com/s?", "baidu.com/?", "image.baidu.com", "tn=baiduimage", "google.com/search", "duckduckgo.com/y.js", "duckduckgo.com/settings", "so.com/link", "so.com/s?", "javascript:")
        if (blocked.any { lower.contains(it) }) return false
        if (title.length < 2) return false
        return true
    }

    private fun buildItems(page: PageResult): List<SearchItem> {
        val title = page.title
        val href = page.href
        val snippet = page.snippet
        val source = engineName()
        val combined = "$title $snippet $href"
        if (!isRelevantText(combined)) return emptyList()
        val out = mutableListOf<SearchItem>()
        val size = parseSizeFromText(combined)
        val seeds = Regex("""(?:做种|seeders?|seeds?)\s*[:：]?\s*(\d{1,6})""", RegexOption.IGNORE_CASE).find(combined)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val fileType = inferFileType(combined)
        val relevance = computeRelevance(title, snippet, href)

        fun add(type: ResultType, itemTitle: String, entry: String, extraSnippet: String = snippet, infoHash: String? = null, cloudProvider: String? = null, extractCode: String? = null, requiresCode: Boolean = false, itemFileType: String = fileType, itemSize: Long = size, detail: String? = if (type == ResultType.WEB) href else null) {
            if (entry.isBlank()) return
            out.add(
                SearchItem(
                    type = type,
                    title = itemTitle.trim().ifBlank { entry.take(70) },
                    size = itemSize,
                    seeds = if (type == ResultType.BT) seeds else 0,
                    time = 0L,
                    source = source,
                    entry = entry,
                    sourceName = source,
                    infoHash = infoHash,
                    extractCode = extractCode,
                    cloudProvider = cloudProvider,
                    requiresExtractCode = requiresCode,
                    detailPage = detail ?: href,
                    relevance = relevance,
                    fileType = itemFileType,
                    snippet = extraSnippet.take(240)
                )
            )
        }

        // 1) 磁力链接（链接或摘要中出现）
        Regex("""magnet:\?[^\s"'<>]+""", RegexOption.IGNORE_CASE).findAll(combined).map { it.value.trimEnd('.', ',', ')', ']') }.distinct().take(3).forEach { magnet ->
            val infoHash = Regex("""urn:btih:([A-Za-z0-9]{32,40})""", RegexOption.IGNORE_CASE).find(magnet)?.groupValues?.get(1)
                ?.let { com.flowget.app.core.bt.TorrentParser.normalizeHash(it) }
            add(ResultType.BT, title.ifBlank { "磁力资源" }, magnet, infoHash = infoHash, itemFileType = "VIDEO", detail = href)
        }

        // 2) 网盘分享链接（可能在同一摘要中出现多条，全部提取并带出提取码）
        CloudResourceExtractor.extract(combined, title, source, href, keyword, snippet, maxItems = 4).forEach { item ->
            out.add(item.copy(relevance = relevance))
        }

        // 3) 摘要/标题/链接中出现的直链、媒体链接
        val urlRegex = Regex("""https?://[^\s"'<>，。；）)]+""", RegexOption.IGNORE_CASE)
        val foundUrls = (urlRegex.findAll("$href $snippet $title").map { it.value.trimEnd('.', ',', ')', ']', '。') } + href).distinct().take(12)
        for (u in foundUrls) {
            val path = u.substringBefore('?').substringBefore('#').lowercase()
            if (isCloudUrl(u)) continue
            when {
                Regex("""\.(m3u8|mpd)(\?|$)""").containsMatchIn(path) -> add(ResultType.MEDIA, title, u, itemFileType = "VIDEO", detail = href)
                Regex("""\.(mp4|webm|mkv|mov|flv|ts|mp3|m4a|aac|flac|wav|ogg)(\?|$)""").containsMatchIn(path) ->
                    add(ResultType.MEDIA, title, u, itemFileType = if (Regex("""\.(mp3|m4a|aac|flac|wav|ogg)""").containsMatchIn(path)) "AUDIO" else "VIDEO", detail = href)
                Regex("""\.(zip|rar|7z|tar|gz|iso|apk|pdf|docx?|xlsx?|pptx?|txt|epub|torrent)(\?|$)""").containsMatchIn(path) ->
                    add(ResultType.DIRECT, title, u, itemFileType = inferFileType(title + " " + u), detail = href)
            }
        }

        // 4) 网页结果本身：按标题/摘要规则归类，便于按类型筛选；点击打开内置浏览器后可继续嗅探/解析
        if (isUsableResult(href, title)) {
            val lower = combined.lowercase()
            val pageType = when {
                lower.contains("磁力") || lower.contains("magnet") || lower.contains("torrent") || lower.contains("种子") -> ResultType.BT
                lower.contains("网盘") || lower.contains("百度网盘") || lower.contains("夸克") || lower.contains("阿里云盘") || lower.contains("提取码") -> ResultType.CLOUD
                Regex("""\.(m3u8|mpd)(\?|$)""").containsMatchIn(href.substringBefore('?').lowercase()) -> ResultType.MEDIA
                Regex("""\.(zip|rar|7z|tar|gz|iso|apk|pdf|docx?|xlsx?|pptx?|txt|epub|torrent)(\?|$)""").containsMatchIn(href.substringBefore('?').lowercase()) -> ResultType.DIRECT
                lower.contains("m3u8") || lower.contains("在线观看") || lower.contains("在线播放") || lower.contains("高清完整版") || lower.contains("视频下载") || lower.contains("mp4") -> ResultType.MEDIA
                Regex("""\.(mp4|mkv|webm|mov|ts)(\?|$)""").containsMatchIn(href.substringBefore('?').lowercase()) -> ResultType.MEDIA
                else -> ResultType.WEB
            }
            add(pageType, title, href, detail = href)
        }
        return out
    }

    /** 抓取命中的结果页，从页面 HTML 中提取真实资源链接 */
    private suspend fun scanPage(page: PageResult): List<SearchItem> = withContext(Dispatchers.IO) {
        val out = mutableListOf<SearchItem>()
        val source = engineName()
        val fetched = try { withTimeoutOrNull(4200) { fetchHtmlWithFinalUrl(page.href) } ?: return@withContext emptyList() } catch (_: Throwable) { return@withContext emptyList() }
        val html = fetched.first
        val finalUrl = fetched.second
        val unescaped = html.replace("&amp;", "&").replace("\\/", "/").replace("\\u0026", "&")
        val doc = try { Jsoup.parse(html, finalUrl) } catch (_: Throwable) { null }
        val bodyText = doc?.body()?.text().orEmpty()
        // 精确编号模式：页面正文/标题/URL 必须命中编号
        if (exactCodeNorm != null && !normalizeCode("${page.title} ${page.href} $bodyText").contains(exactCodeNorm)) {
            return@withContext emptyList()
        }
        if (keywordTokens.isNotEmpty() && exactCodeNorm == null && keywordTokens.none { ("${page.title} $bodyText ${page.href}").lowercase().contains(it) }) {
            return@withContext emptyList()
        }
        val pageTitle = page.title.ifBlank { keyword.ifBlank { page.href } }
        val pageSnippet = page.snippet.take(200)
        val relevance = 1.0
        val seen = mutableSetOf<String>()

        fun add(type: ResultType, itemTitle: String, entry: String, fileType: String = "OTHER", infoHash: String? = null, cloudProvider: String? = null, extractCode: String? = null, requiresCode: Boolean = false, detail: String = page.href, snippet: String = pageSnippet) {
            if (entry.isBlank() || !seen.add("${type}_${entry.substringBefore('#')}")) return
            if (out.size >= 24) return
            out.add(
                SearchItem(
                    type = type, title = itemTitle.trim().ifBlank { entry.take(70) }, source = source, entry = entry,
                    sourceName = source, infoHash = infoHash, extractCode = extractCode, cloudProvider = cloudProvider,
                    requiresExtractCode = requiresCode, detailPage = detail, relevance = relevance,
                    fileType = fileType, snippet = snippet
                )
            )
        }

        fun addMagnet(magnetRaw: String, anchor: String) {
            val magnet = magnetRaw.trim().trimEnd('.', ',', '"', '\'', ')', ']')
            if (!magnet.startsWith("magnet:", true)) return
            val dn = Regex("""[?&]dn=([^&]+)""", RegexOption.IGNORE_CASE).find(magnet)?.groupValues?.get(1)?.let {
                try { URLDecoder.decode(it, "UTF-8") } catch (_: Throwable) { it }
            }
            val hash = Regex("""urn:btih:([A-Za-z0-9]{32,40})""", RegexOption.IGNORE_CASE).find(magnet)?.groupValues?.get(1)
                ?.let { com.flowget.app.core.bt.TorrentParser.normalizeHash(it) }
            val t = dn?.takeIf { it.isNotBlank() } ?: anchor.takeIf { it.length in 4..100 } ?: pageTitle
            add(ResultType.BT, t, magnet, "VIDEO", infoHash = hash, detail = page.href, snippet = pageSnippet)
        }

        fun addCloud(rawUrl: String, anchor: String, contextText: String) {
            val linkRes = NetdiskRecognizer.recognize(rawUrl)
            if (linkRes !is FlowResult.Success<*>) return
            val link = (linkRes as FlowResult.Success).data
            val code = link.extractCode ?: Regex("""(?:提取码|访问码|密码|pwd|code)\s*[:：=]?\s*([A-Za-z0-9]{4})""", RegexOption.IGNORE_CASE).find(contextText)?.groupValues?.get(1)
            add(ResultType.CLOUD, anchor.takeIf { it.length in 3..100 } ?: pageTitle, link.url, cloudProvider = link.provider.displayName, extractCode = code, requiresCode = link.requiresExtractCode && code == null, detail = page.href, snippet = contextText.take(200))
        }

        // 1) a 标签中的磁力、网盘、媒体、直链、种子
        var mediaCount = 0
        var directCount = 0
        var cloudCount = 0
        doc?.select("a[href]")?.forEach { a ->
            val rawHref = a.attr("href").trim()
            if (rawHref.isBlank() || rawHref.startsWith("javascript:", true) || rawHref.startsWith("#")) return@forEach
            val abs = try { a.absUrl("href").ifBlank { java.net.URI(page.href).resolve(rawHref).toString() } } catch (_: Throwable) { rawHref }
            val text = a.text().trim().take(100)
            when {
                abs.startsWith("magnet:", true) -> addMagnet(abs, text)
                isCloudUrl(abs) && cloudCount < 6 -> {
                    cloudCount++
                    val idx = unescaped.indexOf(rawHref.take(40))
                    val context = if (idx >= 0) unescaped.substring((idx - 240).coerceAtLeast(0), (idx + 360).coerceAtMost(unescaped.length)) else "${a.parent()?.text().orEmpty()} $text"
                    addCloud(abs, text, Jsoup.parse(context).text() + " " + context)
                }
                isMediaFileUrl(abs) && mediaCount < 5 && isUsableMediaUrl(abs) -> {
                    mediaCount++
                    val path = abs.substringBefore('?').lowercase()
                    val ft = if (Regex("""\.(mp3|m4a|aac|flac|wav|ogg)$""").containsMatchIn(path)) "AUDIO" else "VIDEO"
                    add(ResultType.MEDIA, if (text.length in 3..80) text else pageTitle, abs, ft, detail = page.href)
                }
                Regex("""\.(zip|rar|7z|tar|gz|iso|apk|pdf|docx?|xlsx?|pptx?|txt|epub|torrent)(\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(abs.substringBefore('?')) && directCount < 5 -> {
                    directCount++
                    add(ResultType.DIRECT, if (text.length in 3..80) text else abs.substringAfterLast('/'), abs, inferFileType("$text $abs"), detail = page.href)
                }
            }
        }
        // 2) video / source 标签
        doc?.select("video[src], video source[src], source[src]")?.forEach { el ->
            val src = el.absUrl("src").ifBlank { el.attr("src") }
            if (src.startsWith("http") && isMediaFileUrl(src) && isUsableMediaUrl(src) && mediaCount < 8) {
                mediaCount++
                add(ResultType.MEDIA, pageTitle, src, if (src.contains(".mp3", true) || src.contains(".m4a", true)) "AUDIO" else "VIDEO", detail = page.href)
            }
        }
        // 3) 脚本/JSON 内嵌的磁力链接
        Regex("""magnet:\?[^\s"'<>\\]+""", RegexOption.IGNORE_CASE).findAll(unescaped).forEach { m ->
            if (out.size < 24) addMagnet(m.value, pageTitle)
        }
        // 4) 脚本/JSON 内嵌的媒体地址（m3u8 / mp4 等）
        Regex("""https?://[^\s"'<>\\]+\.(?:m3u8|mpd|mp4|webm|mkv|mov)(?:\?[^\s"'<>\\]*)?""", RegexOption.IGNORE_CASE).findAll(unescaped).forEach { m ->
            val u = m.value
            if (mediaCount < 8 && isUsableMediaUrl(u) && !out.any { it.entry == u }) {
                mediaCount++
                add(ResultType.MEDIA, pageTitle, u, if (u.contains(".m3u8", true) || u.contains(".mpd", true)) "VIDEO" else "VIDEO", detail = page.href)
            }
        }
        // 5) 脚本/JSON 内嵌的网盘链接
        if (cloudCount < 8) {
            val panRegex = Regex("""https?://(?:pan\.baidu\.com/s/|pan\.quark\.cn/s/|(?:www\.)?(?:aliyundrive|alipan)\.com/s/|115\.com/s/|cloud\.189\.cn/t/|[\w.-]*lanzou[\w]*\.com/)[^\s"'<>\\]+""", RegexOption.IGNORE_CASE)
            panRegex.findAll(unescaped).forEach { m ->
                if (cloudCount < 8) {
                    cloudCount++
                    val startIdx = (m.range.first - 260).coerceAtLeast(0)
                    val endIdx = (m.range.last + 260).coerceAtMost(unescaped.length)
                    addCloud(m.value, pageTitle, Jsoup.parse(unescaped.substring(startIdx, endIdx)).text() + " " + unescaped.substring(startIdx, endIdx))
                }
            }
        }
        return@withContext out
    }

    private fun isCloudUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("pan.baidu.com/s/") || lower.contains("pan.quark.cn/s/") || lower.contains("aliyundrive.com/s/") ||
            lower.contains("alipan.com/s/") || lower.contains("115.com/s/") || lower.contains("cloud.189.cn/t/") ||
            Regex("""https?://[\w.-]*lanzou[\w]*\.com/""").containsMatchIn(lower)
    }

    private fun isUsableMediaUrl(url: String): Boolean {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
        val lower = url.lowercase()
        if (listOf("doubleclick", "googlesyndication", "adsystem", "analytics", "pixel", "beacon", "logo", "avatar", "icon", "emoji", "sticker", "sprite", "jquery", "bootstrap", "fontawesome", "cdn.jsdelivr").any { lower.contains(it) }) return false
        return true
    }

    private fun parseSizeFromText(text: String): Long {
        val m = Regex("""(\d+(?:\.\d+)?)\s*(TB|GB|MB|KB)""", RegexOption.IGNORE_CASE).find(text) ?: return 0
        val v = m.groupValues[1].toDoubleOrNull() ?: return 0
        val mult = when (m.groupValues[2].uppercase()) {
            "TB" -> 1024L * 1024 * 1024 * 1024
            "GB" -> 1024L * 1024 * 1024
            "MB" -> 1024L * 1024
            else -> 1024L
        }
        return (v * mult).toLong()
    }

    private fun inferFileType(text: String): String {
        val lower = text.lowercase()
        return when {
            Regex("""\.(mp4|mkv|avi|mov|webm|ts|flv|rmvb|wmv|m3u8|mpd)""").containsMatchIn(lower) || lower.contains("1080p") || lower.contains("2160p") || lower.contains("4k") || lower.contains("视频") -> "VIDEO"
            Regex("""\.(mp3|flac|wav|aac|m4a|ogg)""").containsMatchIn(lower) || lower.contains("无损") || lower.contains("音乐") -> "AUDIO"
            Regex("""\.(pdf|docx?|xlsx?|pptx?|txt|epub|azw3)""").containsMatchIn(lower) -> "DOC"
            Regex("""\.(zip|rar|7z|tar|gz|iso)""").containsMatchIn(lower) || lower.contains("压缩包") -> "ARCHIVE"
            else -> "OTHER"
        }
    }

    private fun computeRelevance(title: String, snippet: String, href: String): Double {
        if (exactCodeNorm != null) {
            return if (normalizeCode("$title $snippet $href").contains(exactCodeNorm)) 1.0 else 0.0
        }
        if (keywordTokens.isEmpty()) return 0.5
        val titleLower = title.lowercase()
        val snippetLower = snippet.lowercase()
        val hrefLower = href.lowercase()
        var hitScore = 0.0
        var hits = 0
        for (token in keywordTokens) {
            var best = 0.0
            if (titleLower.contains(token)) best = 1.0
            else if (snippetLower.contains(token)) best = 0.75
            else if (hrefLower.contains(token)) best = 0.5
            if (best > 0) hits++
            hitScore += best
        }
        if (hits == 0) return 0.0
        val coverage = hits.toDouble() / keywordTokens.size
        val avg = hitScore / keywordTokens.size
        val phraseBonus = if (titleLower.contains(keyword.lowercase().trim())) 0.25 else 0.0
        return (0.25 * coverage + 0.65 * avg + phraseBonus).coerceIn(0.0, 1.0)
    }
}

/** 并发聚合与超时：多源并发、单源超时 8s、部分失败不影响整体；去重、排序、分组。 */
class SearchAggregator(
    private val db: AppDatabase,
    private val settingsRepo: SettingsRepository? = null,
    private val apiConfigRepo: ApiConfigRepository? = null
) {
    private suspend fun searchEndpoints(): Map<String, String> {
        val apis = try { apiConfigRepo?.listAll().orEmpty() } catch (_: Throwable) { emptyList() }
        // 预置全部内置 provider 键，删除/停用某个 API 后对应通道直接停用，不会再回退代码里的硬编码地址
        val keys = mutableSetOf(
            "bing", "so", "baidu", "google", "duckduckgo", "bing_rss",
            "bt_btdig", "bt_bt4g", "bt_torrentkitty", "bt_sukebei", "bt_nyaa",
            "bt_javdb", "bt_apibay", "bt_torrentscsv"
        )
        apis.filter {
            it.method != "PAGE" && it.provider.isNotBlank() &&
                (it.category == ApiCategories.ENGINE || it.category == ApiCategories.INDEX)
        }.forEach { keys.add(it.provider.lowercase()) }
        val map = keys.associateWith { "" }.toMutableMap()
        apis.filter {
            it.method != "PAGE" && it.provider.isNotBlank() &&
                (it.category == ApiCategories.ENGINE || it.category == ApiCategories.INDEX)
        }.forEach { map[it.provider.lowercase()] = if (it.enabled) it.endpointTemplate else "" }
        return map
    }
    fun buildSource(entity: SearchSourceEntity): SearchSource {
        val type = try { SourceType.valueOf(entity.type) } catch (_: Throwable) { SourceType.WEB }
        return ConfigurableSearchSource(entity.id, type, entity.name, entity.configJson)
    }

    private data class PageOutcome(val items: List<SearchItem>, val error: String?)

    suspend fun search(
        keyword: String,
        page: Int = 1,
        filter: SearchFilter = SearchFilter(),
        deep: Boolean = false
    ): SearchResponse {
        val started = System.currentTimeMillis()
        val snapshot = try { settingsRepo?.snapshot() } catch (_: Throwable) { null }
        val engine = snapshot?.searchEngine ?: "bing"
        val disabled = snapshot?.disabledBuiltinSources ?: emptySet()
        val endpoints = searchEndpoints()
        val builtinSources = buildList {
            if (BuiltinSourceCatalog.web.id !in disabled) add(BuiltinWebSearchSource(engine, keyword, deep, endpoints))
            if (BuiltinSourceCatalog.netdisk.id !in disabled) add(BuiltinNetdiskSearchSource(keyword, deep, endpoints))
            val enabledBt = BuiltinSourceCatalog.btProviders.map { it.id }.filter { it !in disabled }.toSet()
            if (enabledBt.isNotEmpty()) add(BuiltinBtIndexSource(keyword, enabledBt, deep, endpoints))
        }
        val userSources = db.searchDao().getEnabledSources().map { buildSource(it) }
        val sources = builtinSources + userSources
        if (sources.isEmpty()) {
            return SearchResponse(
                items = emptyList(),
                errors = emptyMap(),
                elapsedMs = System.currentTimeMillis() - started,
                notes = mapOf("搜索源" to "所有搜索源均已停用，请在「源管理」启用至少一个通道")
            )
        }
        val errors = mutableMapOf<String, String>()
        val notes = mutableMapOf<String, String>()
        val all = mutableListOf<SearchItem>()
        val pagesToRun = if (deep && page <= 1) listOf(1, 2) else listOf(page)
        coroutineScope {
            val jobs = sources.map { source ->
                async(Dispatchers.IO) {
                    val limitMs = when (source) {
                        is BuiltinWebSearchSource -> 16000L
                        is BuiltinNetdiskSearchSource, is BuiltinBtIndexSource -> 15000L
                        else -> 8000L
                    }
                    val outcomes = coroutineScope {
                        pagesToRun.map { p ->
                            async(Dispatchers.IO) {
                                withTimeoutOrNull(limitMs) {
                                    try {
                                        PageOutcome(source.search(keyword, p), null)
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        PageOutcome(emptyList(), e.message ?: "请求失败")
                                    }
                                } ?: PageOutcome(emptyList(), "请求超时 (${limitMs / 1000}s)")
                            }
                        }.awaitAll()
                    }
                    val combined = outcomes.flatMap { it.items }.distinctBy { it.fingerprint }
                    val error = if (combined.isEmpty()) outcomes.mapNotNull { it.error }.firstOrNull() else null
                    Pair(source, combined to error)
                }
            }
            jobs.awaitAll().forEach { (source, result) ->
                val (list, err) = result
                all.addAll(list)
                if (err != null && !errors.containsKey(source.name)) errors[source.name] = err
                if (list.isEmpty() && err == null) {
                    when (source) {
                        is BuiltinBtIndexSource -> notes[source.name] = "BT 通道未命中（索引未收录或站点不可达）；可在「源管理」调整内置 BT 通道或添加自定义源"
                        is BuiltinNetdiskSearchSource -> notes[source.name] = "未提取到网盘分享链接，可尝试更具体的关键词或结果页"
                        else -> { }
                    }
                }
            }
        }
        val ranked = rank(all, keyword, filter)
        return SearchResponse(ranked, errors, System.currentTimeMillis() - started, notes)
    }

    private suspend fun runSourceCheck(source: SearchSource, keyword: String, timeoutMs: Long, started: Long): SourceCheckResult {
        return try {
            val items = withTimeoutOrNull(timeoutMs) { source.search(keyword, 1) }
            val elapsed = System.currentTimeMillis() - started
            when {
                items == null -> SourceCheckResult(false, 0, elapsed, "超时")
                items.isEmpty() -> SourceCheckResult(false, 0, elapsed, "无结果")
                else -> SourceCheckResult(true, items.size, elapsed, "${items.size} 条")
            }
        } catch (e: Throwable) {
            SourceCheckResult(false, 0, System.currentTimeMillis() - started, e.message?.take(48) ?: "请求失败")
        }
    }

    suspend fun checkSource(name: String, type: String, configJson: String, keyword: String = "流浪地球"): SourceCheckResult {
        val started = System.currentTimeMillis()
        val q = keyword.trim().ifBlank { "流浪地球" }
        return try {
            val st = runCatching { SourceType.valueOf(type.trim().uppercase()) }.getOrDefault(SourceType.WEB)
            val source = ConfigurableSearchSource("check_${started}", st, name, configJson)
            runSourceCheck(source, q, 9000L, started)
        } catch (e: Throwable) {
            SourceCheckResult(false, 0, System.currentTimeMillis() - started, e.message?.take(48) ?: "配置无效")
        }
    }

    suspend fun checkBuiltinSources(keyword: String = "流浪地球"): Map<String, SourceCheckResult> {
        val q = keyword.trim().ifBlank { "流浪地球" }
        val engine = try { settingsRepo?.snapshot()?.searchEngine ?: "bing" } catch (_: Throwable) { "bing" }
        val endpoints = searchEndpoints()
        val specs: List<Pair<String, () -> SearchSource>> = buildList {
            add(BuiltinSourceCatalog.web.id to { BuiltinWebSearchSource(engine, q, false, endpoints) })
            add(BuiltinSourceCatalog.netdisk.id to { BuiltinNetdiskSearchSource(q, false, endpoints) })
            BuiltinSourceCatalog.btProviders.forEach { info ->
                add(info.id to { BuiltinBtIndexSource(q, setOf(info.id), false, endpoints) })
            }
        }
        return coroutineScope {
            specs.map { (id, factory) ->
                async(Dispatchers.IO) {
                    val started = System.currentTimeMillis()
                    id to runSourceCheck(factory(), q, 15000L, started)
                }
            }.awaitAll().toMap()
        }
    }

    fun rank(items: List<SearchItem>, keyword: String, filter: SearchFilter): List<SearchItem> {
        val seen = mutableSetOf<String>()
        var filtered = items.filter { item ->
            val fp = item.fingerprint
            if (fp.isNotBlank() && !seen.add(fp)) return@filter false
            if (filter.fileTypes.isNotEmpty() && item.fileType !in filter.fileTypes) return@filter false
            if (item.size > 0 && filter.minSize > 0 && item.size < filter.minSize) return@filter false
            if (item.size > 0 && filter.maxSize > 0 && item.size > filter.maxSize) return@filter false
            if (filter.timeWithinDays > 0 && item.time > 0) {
                val cutoff = System.currentTimeMillis() - filter.timeWithinDays * 86400_000L
                if (item.time < cutoff) return@filter false
            }
            true
        }
        filtered = when (filter.sortBy) {
            "SIZE" -> filtered.sortedByDescending { it.size }
            "SEEDS" -> filtered.sortedByDescending { it.seeds }
            else -> filtered.sortedWith(
                compareByDescending<SearchItem> {
                    val typeBonus = when (it.type) { ResultType.BT -> 0.12; ResultType.CLOUD -> 0.10; ResultType.MEDIA -> 0.08; ResultType.DIRECT -> 0.06; else -> 0.0 }
                    it.relevance + typeBonus + if (it.title.lowercase().contains(keyword.lowercase().trim())) 0.2 else 0.0
                }
                    .thenByDescending { it.seeds }
                    .thenByDescending { it.size }
            )
        }
        return filtered
    }

    fun group(items: List<SearchItem>): Map<ResultType, List<SearchItem>> =
        items.groupBy { it.type }.toList().sortedBy { it.first.ordinal }.toMap()
}

class SearchSourceManager(private val db: AppDatabase) {
    suspend fun add(name: String, type: String, configJson: String, enabled: Boolean = true): FlowResult<String> {
        return try {
            val obj = HeadersJson.parseObject(configJson)
            if (obj == null || (obj.optString("urlTemplate").isBlank() && obj.optString("url").isBlank() && obj.optString("mode").isBlank())) {
                return FlowResult.Failure(ErrorCode.TASK_PARSE_LINK, "配置需包含 url/urlTemplate 等字段（JSON）")
            }
            val id = IdGenerator.newId()
            db.searchDao().upsertSource(SearchSourceEntity(id, name.trim().ifBlank { "未命名源" }, type, configJson, enabled))
            FlowResult.Success(id)
        } catch (e: Exception) { FlowResult.Failure(ErrorCode.TASK_PARSE_LINK, e.message) }
    }

    suspend fun update(entity: SearchSourceEntity) = db.searchDao().upsertSource(entity)
    suspend fun toggle(id: String) {
        val s = db.searchDao().getSource(id) ?: return
        db.searchDao().upsertSource(s.copy(enabled = !s.enabled))
    }
    suspend fun delete(id: String) = db.searchDao().deleteSource(id)

    suspend fun fetchCatalog(url: String): List<SourceCatalogItem> = withContext(Dispatchers.IO) {
        val clean = url.trim()
        if (clean.isBlank() || (!clean.startsWith("http://", true) && !clean.startsWith("https://", true))) {
            throw IllegalArgumentException("请输入 http/https 目录地址")
        }
        val req = Request.Builder().url(clean).get()
            .header("Accept", "application/json,text/plain,*/*")
            .header("User-Agent", HttpClientFactory.currentUserAgent())
            .header("Accept-Encoding", "identity")
            .build()
        HttpClientFactory.shared().newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val body = resp.body?.string().orEmpty().take(2_000_000)
            SourceCatalogParser.parse(body)
        }
    }

    suspend fun exportSources(): String {
        val list = db.searchDao().getEnabledSources()
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().apply {
                put("name", s.name); put("type", s.type); put("configJson", s.configJson); put("enabled", s.enabled)
            })
        }
        return arr.toString(2)
    }

    suspend fun importSources(json: String): Int {
        val arr = JSONArray(json)
        var count = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name", "导入源 ${i + 1}")
            val type = o.optString("type", "WEB")
            val cfg = o.optString("configJson").ifBlank { o.optString("config") }
            if (cfg.isNotBlank() && add(name, type, cfg, o.optBoolean("enabled", true)).isSuccess) count++
        }
        return count
    }

    suspend fun addHistory(keyword: String) {
        val clean = keyword.trim()
        if (clean.isBlank()) return
        db.searchDao().deleteHistoryByKeyword(clean)
        db.searchDao().addHistory(SearchHistoryEntity(keyword = clean))
    }
    suspend fun clearHistory() = db.searchDao().clearHistory()
    suspend fun addFavorite(name: String, type: String, value: String) {
        db.searchDao().addFavorite(SearchFavoriteEntity(type = type, name = name, value = value))
    }
    suspend fun removeFavorite(id: Long) = db.searchDao().deleteFavorite(id)
}
