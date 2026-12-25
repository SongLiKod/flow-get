package com.flowget.app.core.search

import com.flowget.app.core.bt.TorrentParser
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.netdisk.NetdiskProvider
import com.flowget.app.core.netdisk.NetdiskRecognizer
import com.flowget.app.core.network.HttpClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URLDecoder
import java.net.URLEncoder

/** 搜索结果页抽象（网页搜索与网盘检索共用）。 */
data class WebSearchHit(val title: String, val href: String, val snippet: String)

/** 360 搜索并发限流，避免多通道同时请求触发站点风控。 */
object SoSearchLimiter {
    private val semaphore = Semaphore(2)
    suspend fun <T> limited(block: suspend () -> T): T = semaphore.withPermit { block() }
}

/** 关键词分词与匹配：兼容 GVG-545 / GVG.545 / GVG 545 等索引命名差异。 */
object SearchTokens {
    private val stopWords = setOf("the", "a", "an", "of", "to", "in", "on", "and", "or", "for", "的", "了", "和", "与")

    fun tokens(keyword: String): List<String> = keyword.lowercase()
        .split(Regex("""[\s\-_.:：,，。;；|/\\]+"""))
        .map { it.trim() }
        .filter { it.isNotEmpty() && it !in stopWords }

    fun normalize(text: String): String = text.lowercase()
        .replace(Regex("""[\-_.:：]+"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    fun matchCount(keyword: String, text: String): Int {
        val tokens = tokens(keyword)
        if (tokens.isEmpty()) return 0
        val normalized = normalize(text)
        val nonCjk = tokens.filter { it.all { ch -> ch.code < 128 } }
        // 拉丁/数字片段按独立词匹配，避免 "545" 命中 "5450" 这类误判
        val hits = tokens.count { token ->
            if (token.all { ch -> ch.code < 128 }) {
                Regex("""(?<![a-z0-9])${Regex.escape(token)}(?![a-z0-9])""").containsMatchIn(normalized)
            } else normalized.contains(token)
        }
        return if (hits == 0 && nonCjk.isEmpty()) 0 else hits
    }

    fun matches(keyword: String, text: String): Boolean {
        val tokens = tokens(keyword)
        if (tokens.isEmpty()) return true
        val hits = matchCount(keyword, text)
        val required = if (tokens.size <= 2) tokens.size else (tokens.size + 1) / 2
        return hits >= required
    }
}

/** 内置通道元数据：用于源管理与聚合调度，禁用状态持久化在设置中。 */
data class BuiltinSourceInfo(
    val id: String,
    val name: String,
    val type: SourceType,
    val badge: String,
    val description: String
)

object BuiltinSourceCatalog {
    val web = BuiltinSourceInfo(
        id = "builtin_web_search",
        name = "内置全网搜索",
        type = SourceType.WEB,
        badge = "网页",
        description = "主搜索引擎 + 360 备用 / Bing RSS 多查询，抓取直链、网页媒体与磁力"
    )
    val netdisk = BuiltinSourceInfo(
        id = "builtin_netdisk_search",
        name = "内置网盘检索",
        type = SourceType.CLOUD,
        badge = "网盘",
        description = "定向检索百度 / 夸克 / 阿里 / 115 / 天翼 / 蓝奏分享与提取码"
    )
    val btProviders = listOf(
        BuiltinSourceInfo(
            id = "bt_btdig", name = "BTDig", type = SourceType.BT, badge = "DHT",
            description = "DHT 磁力索引页，番号 / 影视 / 合集覆盖较广"
        ),
        BuiltinSourceInfo(
            id = "bt_bt4g", name = "BT4G", type = SourceType.BT, badge = "DHT",
            description = "DHT 磁力索引页，支持番号与通用关键词检索"
        ),
        BuiltinSourceInfo(
            id = "bt_torrentkitty", name = "Torrent Kitty", type = SourceType.BT, badge = "HTML",
            description = "磁力索引页，按番号 / 片名列出磁力链接"
        ),
        BuiltinSourceInfo(
            id = "bt_sukebei", name = "Sukebei Nyaa", type = SourceType.BT, badge = "RSS",
            description = "番号向 RSS 磁力索引，按 infoHash 生成 magnet"
        ),
        BuiltinSourceInfo(
            id = "bt_nyaa", name = "Nyaa", type = SourceType.BT, badge = "RSS",
            description = "动漫 / 编号向 RSS 磁力索引"
        ),
        BuiltinSourceInfo(
            id = "bt_javdb", name = "JavDB 番号磁力", type = SourceType.BT, badge = "番号",
            description = "按番号检索作品页并提取页面磁力链接"
        ),
        BuiltinSourceInfo(
            id = "bt_apibay", name = "apibay", type = SourceType.BT, badge = "JSON",
            description = "公共 JSON 种子索引，海外影视 / 软件资源"
        ),
        BuiltinSourceInfo(
            id = "bt_torrentscsv", name = "Torrents-CSV", type = SourceType.BT, badge = "JSON",
            description = "开放种子数据集 JSON 接口"
        ),
        BuiltinSourceInfo(
            id = "bt_webscan", name = "网页磁力扫描", type = SourceType.BT, badge = "扫描",
            description = "360 + Bing 搜索 magnet / btih 并扫描结果页"
        )
    )
    val baseSources = listOf(web, netdisk)
    val all = baseSources + btProviders
    val btIds: Set<String> = btProviders.map { it.id }.toSet()
    fun btName(id: String): String = btProviders.firstOrNull { it.id == id }?.name ?: "BT"
}

data class NyaaRssEntry(
    val title: String,
    val link: String,
    val infoHash: String,
    val size: Long,
    val seeders: Int,
    val leechers: Int,
    val pubDate: String
)

/** Nyaa / Sukebei RSS 解析：标题、infoHash、做种数与大小。 */
object NyaaRssParser {
    fun parse(xml: String): List<NyaaRssEntry> {
        val out = mutableListOf<NyaaRssEntry>()
        Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(xml).forEach { m ->
            val raw = m.groupValues[1]
            fun tag(vararg names: String): String {
                for (name in names) {
                    val regex = Regex(
                        "<(?:[A-Za-z0-9]+:)?${Regex.escape(name)}(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9]+:)?${Regex.escape(name)}>",
                        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
                    )
                    val value = regex.find(raw)?.groupValues?.get(1)
                    if (!value.isNullOrBlank()) return Jsoup.parse(value).text().trim()
                }
                return ""
            }
            val title = tag("title").replace(Regex("\\s+"), " ").trim()
            val link = tag("link", "guid")
            val hash = tag("infoHash", "info_hash").lowercase().let { h ->
                if (h.matches(Regex("[0-9a-f]{40}"))) h
                else Regex("([0-9a-fA-F]{40})").find(link)?.groupValues?.get(1)?.lowercase().orEmpty()
            }
            if (title.isBlank() || !hash.matches(Regex("[0-9a-f]{40}"))) return@forEach
            out.add(
                NyaaRssEntry(
                    title = title,
                    link = link,
                    infoHash = hash,
                    size = CloudResourceExtractor.parseSize(tag("size")),
                    seeders = tag("seeders", "seed").toIntOrNull() ?: 0,
                    leechers = tag("leechers", "leech").toIntOrNull() ?: 0,
                    pubDate = tag("pubDate")
                )
            )
        }
        return out.distinctBy { it.infoHash }
    }
}

/** Bing RSS 搜索结果解析（作为 360 搜索的备用引擎）。 */
object BingRssParser {
    fun searchUrl(query: String, page: Int = 1): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val first = (page - 1).coerceAtLeast(0) * 10 + 1
        return "https://www.bing.com/search?format=rss&q=$encoded&first=$first"
    }

    fun parse(xml: String): List<WebSearchHit> {
        val out = mutableListOf<WebSearchHit>()
        Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val item = m.groupValues[1]
            val titleRaw = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(item)?.groupValues?.get(1).orEmpty()
            val link = Regex("<link>(.*?)</link>", RegexOption.DOT_MATCHES_ALL).find(item)?.groupValues?.get(1)?.trim().orEmpty()
            val descRaw = Regex("<description>(.*?)</description>", RegexOption.DOT_MATCHES_ALL).find(item)?.groupValues?.get(1).orEmpty()
            val title = Jsoup.parse(titleRaw).text().trim()
            val desc = Jsoup.parse(descRaw).text().trim()
            if (title.length >= 2 && link.startsWith("http")) out.add(WebSearchHit(title, link, desc))
        }
        return out.distinctBy { it.href.substringBefore('#').trimEnd('/') }
    }
}

/** 360 搜索 HTML 解析：结果链接优先从 data-mdurl 取真实目标地址，摘要保留完整网盘链接与提取码。 */
object SoSearchParser {
    fun searchUrl(query: String, page: Int = 1): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val base = "https://www.so.com/s?q=$encoded"
        return if (page > 1) "$base&pn=${page.coerceAtLeast(1)}" else base
    }

    fun parse(html: String, baseUrl: String = "https://www.so.com"): List<WebSearchHit> {
        val doc = Jsoup.parse(html, baseUrl)
        val out = mutableListOf<WebSearchHit>()
        doc.select("li.res-list").forEach { el ->
            val a = el.selectFirst("h3 a[data-mdurl], h3 a[href], a[data-mdurl]") ?: return@forEach
            val href = a.attr("data-mdurl").trim().ifBlank {
                a.absUrl("href").ifBlank { a.attr("href") }
            }
            if (!href.startsWith("http://", true) && !href.startsWith("https://", true)) return@forEach
            val title = a.text().trim()
            if (title.isBlank() || title.length < 2) return@forEach
            val snippet = el.selectFirst("p.res-desc")?.text()?.trim()?.takeIf { it.isNotBlank() }
                ?: el.selectFirst("span[data-result-summary], .res-list-summary, .res-desc")?.text()?.trim()?.takeIf { it.isNotBlank() }
                ?: el.select("p").map { it.text().trim() }.filter { it.length >= 8 }.joinToString(" ").take(360)
            out.add(WebSearchHit(title, href, snippet))
        }
        if (out.isEmpty()) {
            doc.select("h3 a[data-mdurl], h3 a[href^=http]").forEach { a ->
                val href = a.attr("data-mdurl").trim().ifBlank { a.absUrl("href").ifBlank { a.attr("href") } }
                val title = a.text().trim()
                if (href.startsWith("http") && title.length >= 2) {
                    val parentText = a.parent()?.parent()?.text()?.take(300).orEmpty()
                    out.add(WebSearchHit(title, href, parentText))
                }
            }
        }
        return out.filter { hit ->
            val lower = hit.href.lowercase()
            !lower.contains("so.com/link") && !lower.contains("javascript:")
        }.distinctBy { it.href.substringBefore('#').trimEnd('/') }
    }
}

/** 从文本中提取网盘分享链接与提取码，生成可直接解析的网盘结果。 */
object CloudResourceExtractor {
    private val cloudUrlRegex = Regex(
        """https?://(?:pan\.baidu\.com/s/|pan\.quark\.cn/s/|(?:www\.)?(?:aliyundrive|alipan)\.com/s/|115\.com/s/|cloud\.189\.cn/t/|[A-Za-z0-9.\-]*lanzou[a-z]?\.com/)[A-Za-z0-9_\-/?=&.%]+""",
        RegexOption.IGNORE_CASE
    )
    private val codeRegex = Regex("""(?:提取码|访问码|密码|密\s*码|pwd|code)\s*[:：=]?\s*([A-Za-z0-9]{4})""", RegexOption.IGNORE_CASE)
    private val stopTokens = setOf("的", "了", "和", "与", "a", "an", "the", "of", "to", "in", "on")

    fun containsCloud(text: String): Boolean = cloudUrlRegex.containsMatchIn(unescape(text))

    fun extract(
        text: String,
        title: String,
        sourceName: String,
        detailUrl: String?,
        keyword: String,
        defaultSnippet: String = "",
        maxItems: Int = 6
    ): List<SearchItem> {
        if (text.isBlank()) return emptyList()
        val normalized = unescape(text)
        val out = mutableListOf<SearchItem>()
        val seen = mutableSetOf<String>()
        cloudUrlRegex.findAll(normalized).forEach matches@{ m ->
            if (out.size >= maxItems) return@matches
            val raw = m.value.trimEnd('.', ',', ';', '，', '。', '；', '）', ')', ']', ']', '"', '\'')
            if (raw.length < 18) return@matches
            val recognized = NetdiskRecognizer.recognize(raw)
            if (recognized !is FlowResult.Success<*>) return@matches
            val link = (recognized as FlowResult.Success).data
            val canonical = link.url.substringBefore('#')
            if (!seen.add(canonical)) return@matches
            val after = normalized.substring(m.range.last + 1, (m.range.last + 1 + 90).coerceAtMost(normalized.length))
            val before = normalized.substring((m.range.first - 60).coerceAtLeast(0), m.range.first)
            val code = link.extractCode
                ?: codeRegex.find(after)?.groupValues?.get(1)
                ?: codeRegex.find(before)?.groupValues?.get(1)
            val context = normalized.substring((m.range.first - 80).coerceAtLeast(0), (m.range.last + 100).coerceAtMost(normalized.length))
            val relevance = relevance(keyword, "$title $context")
            out.add(
                SearchItem(
                    type = ResultType.CLOUD,
                    title = title.trim().ifBlank { "${link.provider.displayName} 分享" }.take(120),
                    size = parseSize("$title $context"),
                    source = sourceName,
                    entry = canonical,
                    sourceName = sourceName,
                    extractCode = code,
                    cloudProvider = link.provider.displayName,
                    requiresExtractCode = link.requiresExtractCode && code.isNullOrBlank(),
                    accessRestricted = false,
                    detailPage = detailUrl,
                    relevance = relevance,
                    fileType = guessFileType("$title $context"),
                    snippet = (if (defaultSnippet.isNotBlank()) "$defaultSnippet · " else "") + context.take(180)
                )
            )
        }
        return out
    }

    fun unescape(text: String): String = text
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("\\/", "/")
        .replace("\\u0026", "&")
        .replace("\\u003d", "=")
        .replace("\\u002F", "/")

    fun relevance(keyword: String, text: String): Double {
        val tokens = SearchTokens.tokens(keyword)
        if (tokens.isEmpty()) return 0.6
        val hits = SearchTokens.matchCount(keyword, text)
        if (hits == 0) return 0.3
        return (0.55 + 0.45 * hits / tokens.size).coerceIn(0.0, 1.0)
    }

    fun guessFileType(text: String): String {
        val lower = text.lowercase()
        return when {
            Regex("""\.(mp4|mkv|avi|mov|webm|ts|flv|rmvb|wmv|m3u8|mpd)""").containsMatchIn(lower) || lower.contains("电影") || lower.contains("视频") || lower.contains("1080p") || lower.contains("4k") -> "VIDEO"
            Regex("""\.(mp3|flac|wav|aac|m4a|ogg)""").containsMatchIn(lower) || lower.contains("音乐") || lower.contains("无损") -> "AUDIO"
            Regex("""\.(pdf|docx?|xlsx?|pptx?|txt|epub|azw3)""").containsMatchIn(lower) -> "DOC"
            Regex("""\.(zip|rar|7z|tar|gz|iso)""").containsMatchIn(lower) || lower.contains("压缩包") -> "ARCHIVE"
            else -> "OTHER"
        }
    }

    fun parseSize(text: String): Long {
        val m = Regex("""(\d+(?:\.\d+)?)\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|B)""", RegexOption.IGNORE_CASE).find(text) ?: return 0
        val v = m.groupValues[1].toDoubleOrNull() ?: return 0
        val mult = when (m.groupValues[2].uppercase()) {
            "TB", "TIB" -> 1024L * 1024 * 1024 * 1024
            "GB", "GIB" -> 1024L * 1024 * 1024
            "MB", "MIB" -> 1024L * 1024
            "KB", "KIB" -> 1024L
            else -> 1L
        }
        return (v * mult).toLong()
    }
}

/** 内置网盘资源检索：通过公开搜索页定向查询网盘关键词，并从摘要与结果页正文提取分享链接与提取码。 */
class BuiltinNetdiskSearchSource(
    private val keyword: String,
    private val deep: Boolean = false,
    private val endpoints: Map<String, String> = emptyMap()
) : SearchSource {
    override val id: String = "builtin_netdisk_search"
    override val type: SourceType = SourceType.CLOUD
    override val name: String = "内置网盘检索"

    private val client: OkHttpClient get() = HttpClientFactory.create(connectTimeoutSec = 6, readTimeoutSec = 9)
    private val desktopUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    override suspend fun search(keyword: String, page: Int): List<SearchItem> = withContext(Dispatchers.IO) {
        val queries = buildList {
            add("$keyword 百度网盘 提取码")
            add("$keyword 夸克 阿里云盘 蓝奏云 网盘 资源")
            if (deep) {
                add("$keyword 网盘 分享 提取码")
                add("\"$keyword\" 百度网盘 资源")
            }
        }
        val hits = coroutineScope {
            queries.flatMap { q ->
                listOf(
                    async(Dispatchers.IO) {
                        try {
                            withTimeoutOrNull(7000) {
                                val url = resolveSearchEndpoint(endpoints, "so", SoSearchParser.searchUrl(q, page), q, page)
                                val html = SoSearchLimiter.limited { fetch(url) }
                                SoSearchParser.parse(html)
                            } ?: emptyList()
                        } catch (_: Throwable) { emptyList() }
                    },
                    async(Dispatchers.IO) {
                        try {
                            withTimeoutOrNull(7000) {
                                val url = resolveSearchEndpoint(endpoints, "bing_rss", BingRssParser.searchUrl(q, page), q, page)
                                BingRssParser.parse(fetch(url))
                            } ?: emptyList()
                        } catch (_: Throwable) { emptyList() }
                    }
                )
            }.awaitAll()
        }.flatten().distinctBy { it.href.substringBefore('#').trimEnd('/') }

        val direct = mutableListOf<SearchItem>()
        val detailCandidates = mutableListOf<WebSearchHit>()
        hits.forEach { hit ->
            val extracted = CloudResourceExtractor.extract(
                text = "${hit.title} ${hit.snippet} ${hit.href}",
                title = hit.title,
                sourceName = name,
                detailUrl = hit.href,
                keyword = keyword,
                defaultSnippet = hit.snippet
            )
            direct.addAll(extracted)
            val related = hit.title.contains("网盘", true) || hit.snippet.contains("网盘", true) ||
                hit.snippet.contains("提取码", true) || hit.snippet.contains("资源", true) || hit.title.contains("资源", true)
            if (related && !hit.href.contains("so.com", true) && detailCandidates.size < if (deep) 7 else 4) {
                detailCandidates.add(hit)
            }
        }
        val scanned = coroutineScope {
            detailCandidates.map { hit ->
                async(Dispatchers.IO) {
                    try {
                        val html = withTimeoutOrNull(5500) { fetch(hit.href) } ?: return@async emptyList()
                        val body = Jsoup.parse(html).body()?.text().orEmpty().take(120_000)
                        CloudResourceExtractor.extract(
                            text = "${hit.title} $body",
                            title = hit.title,
                            sourceName = name,
                            detailUrl = hit.href,
                            keyword = keyword,
                            defaultSnippet = hit.snippet
                        )
                    } catch (_: Throwable) { emptyList() }
                }
            }.awaitAll()
        }.flatten()
        val deduped = (scanned + direct).distinctBy { it.fingerprint }
        // 去掉被同来源更长链接包含的截断链接（摘要中常见 ... 截断）
        val cleaned = deduped.filterNot { item ->
            deduped.any { other ->
                other !== item && other.entry.length > item.entry.length && other.entry.startsWith(item.entry) &&
                    other.cloudProvider == item.cloudProvider
            }
        }
        cleaned.sortedByDescending { it.relevance }.take(if (deep) 100 else 60)
    }

    private fun fetch(url: String): String {
        val req = Request.Builder().url(url).get()
            .header("User-Agent", desktopUa)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
            .header("Accept-Encoding", "identity")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return resp.body?.string()?.take(2_000_000) ?: ""
        }
    }
}

/** 内置公开 BT 索引：按通道调度多个公开索引/磁力源，结果统一为可下载磁力链接。 */
class BuiltinBtIndexSource(
    private val keyword: String,
    private val enabledProviders: Set<String> = BuiltinSourceCatalog.btIds,
    private val deep: Boolean = false,
    private val endpoints: Map<String, String> = emptyMap()
) : SearchSource {
    override val id: String = "builtin_bt_index"
    override val type: SourceType = SourceType.BT
    override val name: String = "公开 BT 索引"

    private val client: OkHttpClient get() = HttpClientFactory.create(connectTimeoutSec = 6, readTimeoutSec = 9)
    private val desktopUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private val trackers = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce"
    )

    override suspend fun search(keyword: String, page: Int): List<SearchItem> = withContext(Dispatchers.IO) {
        if (enabledProviders.isEmpty()) return@withContext emptyList()
        val results = coroutineScope {
            val jobs = mutableListOf<kotlinx.coroutines.Deferred<List<SearchItem>>>()
            if ("bt_apibay" in enabledProviders) {
                jobs.add(async(Dispatchers.IO) { if (page <= 1) safe { searchApiBay(keyword) } else emptyList() })
            }
            if ("bt_torrentscsv" in enabledProviders) {
                jobs.add(async(Dispatchers.IO) { if (page <= 1) safe { searchTorrentsCsv(keyword) } else emptyList() })
            }
            if (page <= 1 && keyword.any { it.code > 127 }) {
                val aliasTargets = buildSet {
                    if ("bt_apibay" in enabledProviders) add("bt_apibay")
                    if ("bt_torrentscsv" in enabledProviders) add("bt_torrentscsv")
                }
                if (aliasTargets.isNotEmpty()) {
                    // 中文关键词：先通过公开搜索解析英文片名/别名，再查询公开 BT JSON 索引
                    jobs.add(async(Dispatchers.IO) { safe { searchByEnglishAliases(keyword, aliasTargets) } })
                }
            }
            if ("bt_btdig" in enabledProviders) {
                jobs.add(async(Dispatchers.IO) {
                    safe {
                        val defaultUrl = "https://btdig.com/search?q=${enc(keyword)}&p=${(page - 1).coerceAtLeast(0)}"
                        val url = resolveSearchEndpoint(endpoints, "bt_btdig", defaultUrl, keyword, page)
                        searchIndexPage(url, "https://btdig.com", keyword, "BTDig")
                    }
                })
            }
            if ("bt_bt4g" in enabledProviders) {
                jobs.add(async(Dispatchers.IO) {
                    safe {
                        val defaultUrl = "https://bt4gprx.com/search?q=${enc(keyword)}&page=${page.coerceAtLeast(1)}"
                        val url = resolveSearchEndpoint(endpoints, "bt_bt4g", defaultUrl, keyword, page)
                        searchIndexPage(url, "https://bt4gprx.com", keyword, "BT4G")
                    }
                })
            }
            if ("bt_torrentkitty" in enabledProviders) {
                jobs.add(async(Dispatchers.IO) {
                    if (page <= 1) safe {
                        val defaultUrl = "https://www.torrentkitty.tv/search/${enc(keyword)}/"
                        val url = resolveSearchEndpoint(endpoints, "bt_torrentkitty", defaultUrl, keyword, page)
                        searchIndexPage(url, "https://www.torrentkitty.tv", keyword, "Torrent Kitty")
                    } else emptyList()
                })
            }
            if ("bt_sukebei" in enabledProviders) {
                jobs.add(async(Dispatchers.IO) { safe { searchNyaa("sukebei.nyaa.si", keyword, page, "Sukebei Nyaa") } })
            }
            if ("bt_nyaa" in enabledProviders) {
                jobs.add(async(Dispatchers.IO) { safe { searchNyaa("nyaa.si", keyword, page, "Nyaa") } })
            }
            if ("bt_javdb" in enabledProviders) {
                jobs.add(async(Dispatchers.IO) { if (page <= 1) safe { searchJavDb(keyword) } else emptyList() })
            }
            if ("bt_webscan" in enabledProviders) {
                jobs.add(async(Dispatchers.IO) { safe { searchWebMagnetPages(keyword, page) } })
            }
            if (jobs.isEmpty()) emptyList() else jobs.awaitAll()
        }.flatten()
        results
            .filter { it.infoHash != null && it.entry.startsWith("magnet:", true) }
            .distinctBy { it.infoHash }
            .sortedWith(compareByDescending<SearchItem> { it.seeds }.thenByDescending { it.relevance })
            .take(if (deep) 180 else 100)
    }

    private suspend fun searchByEnglishAliases(keyword: String, targets: Set<String>): List<SearchItem> {
        val aliases = resolveEnglishAliases(keyword)
        if (aliases.isEmpty()) return emptyList()
        val out = mutableListOf<SearchItem>()
        aliases.take(2).forEach { alias ->
            if ("bt_apibay" in targets) {
                try { out.addAll(searchApiBay(alias)) } catch (_: Throwable) { }
            }
            if ("bt_torrentscsv" in targets) {
                try { out.addAll(searchTorrentsCsv(alias)) } catch (_: Throwable) { }
            }
        }
        return out.distinctBy { it.infoHash }
    }

    private suspend fun resolveEnglishAliases(keyword: String): List<String> {
        val query = "$keyword 英文名"
        val url = resolveSearchEndpoint(endpoints, "so", SoSearchParser.searchUrl(query), query, 1)
        val html = withTimeoutOrNull(6000) { SoSearchLimiter.limited { fetch(url) } } ?: return emptyList()
        return EnglishAliasExtractor.extract(SoSearchParser.parse(html))
    }

    private suspend fun safe(block: suspend () -> List<SearchItem>): List<SearchItem> = try {
        block()
    } catch (_: Throwable) { emptyList() }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private suspend fun searchApiBay(keyword: String): List<SearchItem> {
        val defaultUrl = "https://apibay.org/q.php?q=${enc(keyword)}"
        val url = resolveSearchEndpoint(endpoints, "bt_apibay", defaultUrl, keyword, 1)
        val body = withTimeoutOrNull(7000) { fetch(url) } ?: return emptyList()
        if (!body.trimStart().startsWith("[")) return emptyList()
        val arr = try { JSONArray(body) } catch (_: Throwable) { return emptyList() }
        val out = mutableListOf<SearchItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val hash = o.optString("info_hash").lowercase()
            val rawName = o.optString("name")
            if (id == "0" || hash.length != 40 || !hash.matches(Regex("[0-9a-f]{40}"))) continue
            if (rawName.isBlank() || rawName.equals("No results returned", true)) continue
            // 公共索引对非拉丁关键词可能返回默认榜单，按关键词过滤避免混入无关内容
            val title = rawName.replace('.', ' ').replace('_', ' ').replace(Regex("\\s+"), " ").trim()
            if (!SearchTokens.matches(keyword, title)) continue
            val size = o.optString("size").toLongOrNull() ?: 0L
            val seeds = o.optString("seeders").toIntOrNull() ?: 0
            val leechers = o.optString("leechers").toIntOrNull() ?: 0
            val added = (o.optString("added").toLongOrNull() ?: 0L) * 1000L
            val magnet = TorrentParser.buildMagnet(hash, rawName, trackers)
            basedItem(
                title = title,
                magnet = magnet,
                infoHash = hash,
                size = size,
                seeds = seeds,
                leechers = leechers,
                added = added,
                keyword = keyword,
                snippet = "做种 $seeds · 下载 $leechers · ${formatSize(size)}",
                detail = null,
                providerName = "apibay"
            )?.let { out.add(it) }
        }
        return out
    }

    private suspend fun searchTorrentsCsv(keyword: String): List<SearchItem> {
        val defaultUrl = "https://torrents-csv.com/service/search?q=${enc(keyword)}"
        val url = resolveSearchEndpoint(endpoints, "bt_torrentscsv", defaultUrl, keyword, 1)
        val body = withTimeoutOrNull(7000) { fetch(url) } ?: return emptyList()
        if (!body.trimStart().startsWith("{")) return emptyList()
        val root = try { org.json.JSONObject(body) } catch (_: Throwable) { return emptyList() }
        val arr = root.optJSONArray("torrents") ?: return emptyList()
        val out = mutableListOf<SearchItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val hash = o.optString("infohash").lowercase()
            if (!hash.matches(Regex("[0-9a-f]{40}"))) continue
            val rawName = o.optString("name")
            if (rawName.isBlank()) continue
            val title = rawName.replace('.', ' ').replace('_', ' ').replace(Regex("\\s+"), " ").trim()
            if (!SearchTokens.matches(keyword, title)) continue
            val magnet = TorrentParser.buildMagnet(hash, rawName, trackers)
            val item = basedItem(
                title = title,
                magnet = magnet,
                infoHash = hash,
                size = o.optLong("size_bytes", 0L),
                seeds = o.optInt("seeders", 0),
                leechers = o.optInt("leechers", 0),
                added = o.optLong("created_unix", 0L) * 1000L,
                keyword = keyword,
                snippet = "做种 ${o.optInt("seeders", 0)} · 下载 ${o.optInt("leechers", 0)} · ${formatSize(o.optLong("size_bytes", 0L))}",
                detail = null,
                providerName = "Torrents-CSV"
            )
            if (item != null) out.add(item)
            if (out.size >= 60) break
        }
        return out
    }

    /** 解析 HTML 磁力索引页：优先从行内 / 锚点提取 hash 与标题，兼容 BTDig、BT4G、Torrent Kitty 等不同结构。 */
    private fun searchIndexPage(url: String, baseUrl: String, keyword: String, providerName: String): List<SearchItem> {
        val html = fetch(url)
        val effectiveBase = runCatching {
            val uri = java.net.URI(url)
            if (!uri.host.isNullOrBlank()) "${uri.scheme ?: "https"}://${uri.authority}" else baseUrl
        }.getOrDefault(baseUrl)
        val doc = Jsoup.parse(html, effectiveBase)
        val out = mutableListOf<SearchItem>()
        val seen = mutableSetOf<String>()
        val anchors = doc.select("a[href*=magnet], a[href*=info_hash], a[href*=/torrent/], a[href*=/magnet/], a[href*=/info/]")
        for (a in anchors) {
            val href = a.absUrl("href").ifBlank { a.attr("href") }
            val urnHash = Regex("urn:btih:([A-Za-z0-9]{32,40})", RegexOption.IGNORE_CASE).find(href)?.groupValues?.get(1)
            val hash = when {
                urnHash != null -> TorrentParser.normalizeHash(urnHash)
                else -> Regex("([0-9a-fA-F]{40})").find(href)?.groupValues?.get(1)?.lowercase()
            } ?: continue
            if (!hash.matches(Regex("[0-9a-f]{40}")) || !seen.add(hash)) continue
            val row = a.closest("tr") ?: a.closest("li") ?: a.parent()?.parent() ?: a.parent()
            val rowText = row?.text().orEmpty().trim()
            val anchorTitle = a.text().trim().takeIf { it.length in 3..140 && !it.equals("magnet", true) && !it.matches(Regex("[0-9a-fA-F]{40}")) }
            val titleFromRow = row?.selectFirst("a[href*=/torrent/], a[href*=/detail/], a[href*=/info/], a.torrent_name, td.name a, .torrent_name")
                ?.text()?.trim()?.takeIf { it.length >= 3 }
            val matchedTitle = listOfNotNull(titleFromRow, anchorTitle, rowText.takeIf { it.isNotBlank() }?.take(120))
                .firstOrNull { it.length >= 3 && SearchTokens.matches(keyword, it) }
                ?: listOfNotNull(titleFromRow, anchorTitle).firstOrNull { it.length >= 3 }
            val contextText = listOfNotNull(matchedTitle, rowText).joinToString(" ")
            if (!SearchTokens.matches(keyword, "$contextText $href")) continue
            val title = (matchedTitle ?: keyword).replace(Regex("\\s+"), " ").trim().take(140)
            val snippet = rowText.ifBlank { anchorTitle.orEmpty() }.take(300)
            val size = CloudResourceExtractor.parseSize(snippet)
            val seeds = Regex("""(?:seeders?|seeds?|做种)\s*[:：]?\s*(\d{1,6})""", RegexOption.IGNORE_CASE).find(snippet)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val magnet = TorrentParser.buildMagnet(hash, title, trackers)
            basedItem(title, magnet, hash, size, seeds, 0, 0, keyword, snippet, href, providerName)?.let { out.add(it) }
            if (out.size >= 40) break
        }
        if (out.isEmpty()) {
            val fallback = extractMagnetFromHtml(keyword, url, html, keyword, providerName)
            fallback.filter { SearchTokens.matches(keyword, it.title) }.forEach { out.add(it) }
        }
        return out.distinctBy { it.infoHash }
    }

    private suspend fun searchNyaa(host: String, keyword: String, page: Int, providerName: String): List<SearchItem> {
        val providerKey = if (host.startsWith("sukebei", true)) "bt_sukebei" else "bt_nyaa"
        val defaultUrl = "https://$host/?page=rss&q=${enc(keyword)}&c=0_0&f=0" + if (page > 1) "&p=${page - 1}" else ""
        val url = resolveSearchEndpoint(endpoints, providerKey, defaultUrl, keyword, page)
        val xml = withTimeoutOrNull(7000) { fetch(url) } ?: return emptyList()
        val out = mutableListOf<SearchItem>()
        NyaaRssParser.parse(xml).forEach { entry ->
            if (!SearchTokens.matches(keyword, entry.title)) return@forEach
            val magnet = TorrentParser.buildMagnet(entry.infoHash, entry.title, trackers)
            basedItem(
                title = entry.title,
                magnet = magnet,
                infoHash = entry.infoHash,
                size = entry.size,
                seeds = entry.seeders,
                leechers = entry.leechers,
                added = parseRfcDate(entry.pubDate),
                keyword = keyword,
                snippet = "做种 ${entry.seeders} · 下载 ${entry.leechers} · ${formatSize(entry.size)}",
                detail = entry.link.takeIf { it.startsWith("http") },
                providerName = providerName
            )?.let { out.add(it) }
        }
        return out
    }

    /** JavDB 番号检索：搜索作品页后抓取页面中的 magnet 链接。 */
    private suspend fun searchJavDb(keyword: String): List<SearchItem> {
        val defaultUrl = "https://javdb.com/search?q=${enc(keyword)}&f=all"
        val searchUrl = resolveSearchEndpoint(endpoints, "bt_javdb", defaultUrl, keyword, 1)
        val html = withTimeoutOrNull(7000) { fetch(searchUrl) } ?: return emptyList()
        val effectiveBase = runCatching {
            val uri = java.net.URI(searchUrl)
            if (!uri.host.isNullOrBlank()) "${uri.scheme ?: "https"}://${uri.authority}" else "https://javdb.com"
        }.getOrDefault("https://javdb.com")
        val doc = Jsoup.parse(html, effectiveBase)
        val detailLinks = doc.select("a[href*=/v/]").mapNotNull { a ->
            val href = a.absUrl("href").ifBlank { a.attr("href") }
            if (Regex("/v/[A-Za-z0-9]+").containsMatchIn(href)) href.substringBefore('?').trimEnd('/') else null
        }.distinct().take(3)
        val out = mutableListOf<SearchItem>()
        out.addAll(extractMagnetFromHtml(keyword, searchUrl, html, keyword, "JavDB 番号磁力"))
        detailLinks.forEach { url ->
            val pageHtml = try { withTimeoutOrNull(6000) { fetch(url) } ?: "" } catch (_: Throwable) { "" }
            if (pageHtml.isBlank()) return@forEach
            val pageDoc = Jsoup.parse(pageHtml, url)
            val pageTitle = pageDoc.selectFirst("h2.title, h1, title")?.text()
                ?.replace(Regex("\\s+"), " ")?.trim()?.take(140).orEmpty().ifBlank { keyword }
            val displayTitle = if (SearchTokens.matches(keyword, pageTitle)) pageTitle else "$keyword · $pageTitle"
            out.addAll(extractMagnetFromHtml(displayTitle, url, pageHtml, keyword, "JavDB 番号磁力"))
        }
        return out.distinctBy { it.infoHash }.take(30)
    }

    private fun parseRfcDate(text: String): Long {
        if (text.isBlank()) return 0L
        return try {
            java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", java.util.Locale.US).parse(text)?.time ?: 0L
        } catch (_: Throwable) { 0L }
    }

    private suspend fun searchWebMagnetPages(keyword: String, page: Int = 1): List<SearchItem> = coroutineScope {
        val queries = buildList {
            add("$keyword magnet:?xt=urn:btih")
            add("\"$keyword\" magnet")
            add("$keyword torrent")
            add("$keyword bt 种子 磁力 下载")
            if (deep) {
                add("$keyword 磁力链接 种子")
                add("$keyword magnet 下载")
            }
        }
        val hits = queries.flatMap { q ->
            listOf(
                async(Dispatchers.IO) {
                    try {
                        val url = resolveSearchEndpoint(endpoints, "so", SoSearchParser.searchUrl(q, page), q, page)
                        val html = withTimeoutOrNull(6000) { SoSearchLimiter.limited { fetch(url) } }
                            ?: return@async emptyList<WebSearchHit>()
                        SoSearchParser.parse(html)
                    } catch (_: Throwable) { emptyList() }
                },
                async(Dispatchers.IO) {
                    try {
                        val url = resolveSearchEndpoint(endpoints, "bing_rss", BingRssParser.searchUrl(q, page), q, page)
                        withTimeoutOrNull(6000) { BingRssParser.parse(fetch(url)) } ?: emptyList()
                    } catch (_: Throwable) { emptyList() }
                }
            )
        }.awaitAll().flatten().filter { SearchTokens.matches(keyword, "${it.title} ${it.snippet}") }.distinctBy { it.href }
        val direct = hits.flatMap { extractMagnetFromHtml(it.title, it.href, it.snippet, keyword, "网页磁力扫描") }
        val pages = hits.filter { hit -> !hit.href.contains("so.com", true) && !hit.href.contains("bing.com", true) }.take(if (deep) 10 else 6)
        val scanned = pages.map { hit ->
            async(Dispatchers.IO) {
                try {
                    val html = withTimeoutOrNull(5500) { fetch(hit.href) } ?: return@async emptyList<SearchItem>()
                    extractMagnetFromHtml(hit.title, hit.href, html, keyword, "网页磁力扫描")
                } catch (_: Throwable) { emptyList() }
            }
        }.awaitAll().flatten()
        (scanned + direct).distinctBy { it.infoHash }
    }

    private fun extractMagnetFromHtml(
        title: String,
        pageUrl: String,
        content: String,
        keyword: String,
        providerName: String
    ): List<SearchItem> {
        val unescaped = CloudResourceExtractor.unescape(content)
        val out = mutableListOf<SearchItem>()
        val seen = mutableSetOf<String>()
        Regex("""magnet:\?[^\s"'<>\\]+""", RegexOption.IGNORE_CASE).findAll(unescaped).forEach { m ->
            val raw = m.value.trimEnd('.', ',', ';', '"', '\'', ')', ']', '，', '。')
            val parsed = TorrentParser.parseMagnet(raw) as? FlowResult.Success ?: return@forEach
            val info = parsed.data
            if (!seen.add(info.infoHash)) return@forEach
            val displayTitle = info.displayName?.takeIf { it.isNotBlank() } ?: title
            basedItem(displayTitle, raw, info.infoHash, 0L, 0, 0, 0, keyword, title, pageUrl, providerName)?.let { out.add(it) }
        }
        if (out.size < 20) {
            // 兼容只暴露 40 位 InfoHash 的页面
            Regex("""\b([0-9a-fA-F]{40})\b""").findAll(unescaped).forEach { m ->
                val hash = m.groupValues[1].lowercase()
                if (!seen.add(hash)) return@forEach
                val context = unescaped.substring((m.range.first - 60).coerceAtLeast(0), (m.range.last + 80).coerceAtMost(unescaped.length))
                if (Regex("""btih|magnet|torrent|种子|磁力""", RegexOption.IGNORE_CASE).containsMatchIn(context)) {
                    val magnet = TorrentParser.buildMagnet(hash, title, trackers)
                    basedItem(title, magnet, hash, CloudResourceExtractor.parseSize(context), 0, 0, 0, keyword, context, pageUrl, providerName)?.let { out.add(it) }
                }
            }
        }
        return out.take(24)
    }

    private fun basedItem(
        title: String,
        magnet: String,
        infoHash: String,
        size: Long,
        seeds: Int,
        leechers: Int,
        added: Long,
        keyword: String,
        snippet: String,
        detail: String?,
        providerName: String
    ): SearchItem? {
        val cleanTitle = title.trim().ifBlank { "磁力资源" }.take(140)
        val relevance = CloudResourceExtractor.relevance(keyword, cleanTitle)
        return SearchItem(
            type = ResultType.BT,
            title = cleanTitle,
            size = size,
            seeds = seeds,
            leechers = leechers,
            time = added,
            source = providerName,
            entry = magnet,
            sourceName = providerName,
            infoHash = infoHash,
            detailPage = detail,
            relevance = relevance,
            fileType = CloudResourceExtractor.guessFileType(cleanTitle),
            snippet = snippet.take(220)
        )
    }

    private fun formatSize(size: Long): String = if (size <= 0) "大小未知" else {
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = size.toDouble(); var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        String.format(java.util.Locale.US, "%.1f %s", v, units[i])
    }

    private fun fetch(url: String): String {
        val req = Request.Builder().url(url).get()
            .header("User-Agent", desktopUa)
            .header("Accept", "text/html,application/json,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
            .header("Accept-Encoding", "identity")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return resp.body?.string()?.take(2_000_000) ?: ""
        }
    }
}

/** 从公开搜索页的标题/摘要中解析作品英文名，用于中文关键词查询公开 BT JSON 索引。 */
object EnglishAliasExtractor {
    private val patterns = listOf(
        Regex("""(?:英文名(?:称)?|英语名(?:称)?|英文|English\s*name)\s*(?:是|为|[:：])?\s*([A-Za-z][A-Za-z0-9'’\-:&., ]{2,60})""", RegexOption.IGNORE_CASE),
        Regex("""[《「“"]([A-Za-z][A-Za-z0-9'’\-:&., ]{2,60})[》」”"]""")
    )
    private val stop = setOf("english", "name", "movie", "film", "the", "and", "title", "wandering", "is", "of", "in", "on")
    private val noiseWords = setOf("wander", "baidu", "wiki", "imdb", "douban")

    fun extract(hits: List<WebSearchHit>): List<String> {
        val out = LinkedHashSet<String>()
        hits.forEach { hit ->
            val text = "${hit.title} ${hit.snippet}"
            patterns.forEach { regex ->
                regex.findAll(text).forEach { m ->
                    val cleaned = clean(m.groupValues.getOrNull(1).orEmpty())
                    if (cleaned.isNotBlank() && cleaned.lowercase() !in stop) out.add(cleaned)
                }
            }
        }
        return out.filter { candidate ->
            val lower = candidate.lowercase().split(' ')
            candidate.length in 3..60 && lower.none { it in noiseWords } &&
                candidate.any { it.isLetter() }
        }.take(4)
    }

    private fun clean(raw: String): String = raw
        .replace(Regex("""[?_].*$"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('.', ',', ':', ';', '-', '&', '’', '\'')
        .take(60)
        .trim()

    fun extractFromHits(hits: List<WebSearchHit>): List<String> = extract(hits)
}

/** 供搜索单元测试使用的小型解析辅助（不依赖 Android）。 */
object SearchTestHooks {
    fun parseSo(html: String): List<WebSearchHit> = SoSearchParser.parse(html)
    fun extractClouds(text: String, title: String, keyword: String, source: String = "内置网盘检索"): List<SearchItem> =
        CloudResourceExtractor.extract(text, title, source, null, keyword)
    fun extractEnglishAliases(html: String): List<String> = EnglishAliasExtractor.extract(SoSearchParser.parse(html))
    fun extractApyBay(json: String, keyword: String): List<SearchItem> {
        val arr = JSONArray(json)
        val out = mutableListOf<SearchItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val hash = o.optString("info_hash").lowercase()
            val rawName = o.optString("name")
            if (o.optString("id") == "0" || rawName.equals("No results returned", true) || !hash.matches(Regex("[0-9a-f]{40}"))) continue
            val title = rawName.replace('.', ' ').replace('_', ' ').trim()
            if (keyword.isNotBlank() && !title.lowercase().contains(keyword.lowercase())) continue
            val magnet = TorrentParser.buildMagnet(hash, rawName)
            out.add(
                SearchItem(
                    type = ResultType.BT, title = title, size = o.optString("size").toLongOrNull() ?: 0L,
                    seeds = o.optString("seeders").toIntOrNull() ?: 0, source = "公开 BT 索引", entry = magnet,
                    sourceName = "公开 BT 索引", infoHash = hash, relevance = 1.0, fileType = "VIDEO",
                    snippet = "做种 ${o.optString("seeders")}"
                )
            )
        }
        return out
    }
}
