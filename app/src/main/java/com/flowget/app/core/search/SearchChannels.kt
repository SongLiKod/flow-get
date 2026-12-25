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
        val tokens = keyword.lowercase().split(Regex("""[\s,，。;；|/\\]+""")).map { it.trim() }.filter { it.length >= 1 && it !in stopTokens }
        if (tokens.isEmpty()) return 0.6
        val lower = text.lowercase()
        val hits = tokens.count { lower.contains(it) }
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
}

/** 内置网盘资源检索：通过公开搜索页定向查询网盘关键词，并从摘要与结果页正文提取分享链接与提取码。 */
class BuiltinNetdiskSearchSource(private val keyword: String) : SearchSource {
    override val id: String = "builtin_netdisk_search"
    override val type: SourceType = SourceType.CLOUD
    override val name: String = "内置网盘检索"

    private val client: OkHttpClient get() = HttpClientFactory.create(connectTimeoutSec = 6, readTimeoutSec = 9)
    private val desktopUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    override suspend fun search(keyword: String, page: Int): List<SearchItem> = withContext(Dispatchers.IO) {
        val queries = listOf(
            "$keyword 百度网盘 提取码",
            "$keyword 夸克 阿里云盘 蓝奏云 网盘 资源"
        )
        val hits = coroutineScope {
            queries.map { q ->
                async(Dispatchers.IO) {
                    try {
                        withTimeoutOrNull(7000) {
                            val html = SoSearchLimiter.limited { fetch(SoSearchParser.searchUrl(q, page)) }
                            SoSearchParser.parse(html)
                        } ?: emptyList()
                    } catch (_: Throwable) { emptyList() }
                }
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
            if (related && !hit.href.contains("so.com", true) && detailCandidates.size < 4) {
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
        cleaned.sortedByDescending { it.relevance }.take(60)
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

/** 内置公开 BT 索引检索：公共 JSON 索引 + 公开磁力索引页 + 网页磁力扫描，结果统一为可下载磁力链接。 */
class BuiltinBtIndexSource(private val keyword: String) : SearchSource {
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
        val results = coroutineScope {
            val jobs = mutableListOf<kotlinx.coroutines.Deferred<List<SearchItem>>>()
            jobs.add(async(Dispatchers.IO) { if (page <= 1) safe { searchApiBay(keyword) } else emptyList() })
            if (page <= 1 && keyword.any { it.code > 127 }) {
                // 中文关键词：先通过公开搜索解析英文片名/别名，再查询公开 BT JSON 索引
                jobs.add(async(Dispatchers.IO) { safe { searchByEnglishAliases(keyword) } })
            }
            jobs.add(async(Dispatchers.IO) { if (page <= 1) safe { searchMagnetHtml("https://btdig.com/search?q=${enc(keyword)}&p=0", "https://btdig.com", keyword) } else emptyList() })
            jobs.add(async(Dispatchers.IO) { if (page <= 1) safe { searchMagnetHtml("https://bt4gprx.com/search?q=${enc(keyword)}&page=1", "https://bt4gprx.com", keyword) } else emptyList() })
            jobs.add(async(Dispatchers.IO) { safe { searchWebMagnetPages(keyword) } })
            jobs.awaitAll()
        }.flatten()
        results
            .filter { it.infoHash != null && it.entry.startsWith("magnet:", true) }
            .distinctBy { it.infoHash }
            .sortedWith(compareByDescending<SearchItem> { it.seeds }.thenByDescending { it.relevance })
            .take(80)
    }

    private suspend fun searchByEnglishAliases(keyword: String): List<SearchItem> {
        val aliases = resolveEnglishAliases(keyword)
        if (aliases.isEmpty()) return emptyList()
        val out = mutableListOf<SearchItem>()
        aliases.take(2).forEach { alias ->
            try {
                out.addAll(searchApiBay(alias))
            } catch (_: Throwable) { }
        }
        return out
    }

    private suspend fun resolveEnglishAliases(keyword: String): List<String> {
        val html = withTimeoutOrNull(6000) { SoSearchLimiter.limited { fetch(SoSearchParser.searchUrl("$keyword 英文名")) } } ?: return emptyList()
        return EnglishAliasExtractor.extract(SoSearchParser.parse(html))
    }

    private suspend fun safe(block: suspend () -> List<SearchItem>): List<SearchItem> = try {
        block()
    } catch (_: Throwable) { emptyList() }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private suspend fun searchApiBay(keyword: String): List<SearchItem> {
        val body = withTimeoutOrNull(7000) { fetch("https://apibay.org/q.php?q=${enc(keyword)}") } ?: return emptyList()
        if (!body.trimStart().startsWith("[")) return emptyList()
        val arr = try { JSONArray(body) } catch (_: Throwable) { return emptyList() }
        val out = mutableListOf<SearchItem>()
        val stop = setOf("the", "a", "an", "of", "to", "in", "on", "and", "or", "for")
        val tokens = keyword.lowercase().split(Regex("""[\s,，。;；|/\\]+""")).map { it.trim() }
            .filter { it.length >= 2 && it !in stop }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val hash = o.optString("info_hash").lowercase()
            val rawName = o.optString("name")
            if (id == "0" || hash.length != 40 || !hash.matches(Regex("[0-9a-f]{40}"))) continue
            if (rawName.isBlank() || rawName.equals("No results returned", true)) continue
            // 公共索引对非拉丁关键词可能返回默认榜单，按关键词过滤避免混入无关内容
            val title = rawName.replace('.', ' ').replace('_', ' ').replace(Regex("\\s+"), " ").trim()
            val lower = title.lowercase()
            if (tokens.isNotEmpty()) {
                val hits = tokens.count { lower.contains(it) }
                val required = if (tokens.size <= 2) tokens.size else (tokens.size + 1) / 2
                if (hits < required) continue
            }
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
                detail = null
            )?.let { out.add(it) }
        }
        return out
    }

    private fun searchMagnetHtml(url: String, baseUrl: String, keyword: String): List<SearchItem> {
        val html = fetch(url)
        val doc = Jsoup.parse(html, baseUrl)
        val out = mutableListOf<SearchItem>()
        val anchors = doc.select("a[href*=/torrent/], a[href*=/magnet/], a[href*=info_hash]")
        for (a in anchors) {
            val href = a.absUrl("href").ifBlank { a.attr("href") }
            val hash = Regex("([0-9a-fA-F]{40})").find(href)?.groupValues?.get(1)?.lowercase() ?: continue
            val parent = a.parent()?.parent() ?: a.parent()
            val containerText = (parent?.text() ?: a.text()).trim()
            if (containerText.length < 3) continue
            val anchorTitle = a.text().trim()
            val title = when {
                anchorTitle.length >= 3 && anchorTitle.length <= 140 && !anchorTitle.equals("magnet", true) -> anchorTitle
                else -> containerText.substringBefore(" ").take(120)
            }.ifBlank { keyword }
            val tokens = keyword.lowercase().split(Regex("""[\s,，。;；|/\\]+""")).map { it.trim() }.filter { it.isNotEmpty() }
            if (tokens.isNotEmpty() && tokens.none { title.lowercase().contains(it) || containerText.lowercase().contains(it) }) continue
            val text = (a.parent()?.text().orEmpty() + " " + containerText).take(300)
            val size = CloudResourceExtractor.parseSize(text)
            val seeds = Regex("""(?:seeders?|seeds?|做种)\s*[:：]?\s*(\d{1,6})""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val magnet = TorrentParser.buildMagnet(hash, title, trackers)
            basedItem(title, magnet, hash, size, seeds, 0, 0, keyword, text, href)?.let { out.add(it) }
            if (out.size >= 30) break
        }
        return out
    }

    private suspend fun searchWebMagnetPages(keyword: String): List<SearchItem> = coroutineScope {
        val queries = listOf("$keyword magnet", "$keyword bt 种子 磁力 下载")
        val hits = queries.map { q ->
            async(Dispatchers.IO) {
                try {
                    val html = withTimeoutOrNull(6000) { SoSearchLimiter.limited { fetch(SoSearchParser.searchUrl(q)) } }
                        ?: return@async emptyList<WebSearchHit>()
                    SoSearchParser.parse(html)
                } catch (_: Throwable) { emptyList() }
            }
        }.awaitAll().flatten().distinctBy { it.href }
        val direct = hits.flatMap { extractMagnetFromHtml(it.title, it.href, it.snippet, keyword) }
        val pages = hits.filter { hit -> !hit.href.contains("so.com", true) }.take(3)
        val scanned = pages.map { hit ->
            async(Dispatchers.IO) {
                try {
                    val html = withTimeoutOrNull(5500) { fetch(hit.href) } ?: return@async emptyList<SearchItem>()
                    extractMagnetFromHtml(hit.title, hit.href, html, keyword)
                } catch (_: Throwable) { emptyList() }
            }
        }.awaitAll().flatten()
        (scanned + direct).distinctBy { it.infoHash }
    }

    private fun extractMagnetFromHtml(title: String, pageUrl: String, content: String, keyword: String): List<SearchItem> {
        val unescaped = CloudResourceExtractor.unescape(content)
        val out = mutableListOf<SearchItem>()
        val seen = mutableSetOf<String>()
        Regex("""magnet:\?[^\s"'<>\\]+""", RegexOption.IGNORE_CASE).findAll(unescaped).forEach { m ->
            val raw = m.value.trimEnd('.', ',', ';', '"', '\'', ')', ']', '，', '。')
            val parsed = TorrentParser.parseMagnet(raw) as? FlowResult.Success ?: return@forEach
            val info = parsed.data
            if (!seen.add(info.infoHash)) return@forEach
            val displayTitle = info.displayName?.takeIf { it.isNotBlank() } ?: title
            basedItem(displayTitle, raw, info.infoHash, 0L, 0, 0, 0, keyword, title, pageUrl)?.let { out.add(it) }
        }
        if (out.size < 20) {
            // 兼容只暴露 40 位 InfoHash 的页面
            Regex("""\b([0-9a-fA-F]{40})\b""").findAll(unescaped).forEach { m ->
                val hash = m.groupValues[1].lowercase()
                if (!seen.add(hash)) return@forEach
                val context = unescaped.substring((m.range.first - 60).coerceAtLeast(0), (m.range.last + 80).coerceAtMost(unescaped.length))
                if (Regex("""btih|magnet|torrent|种子|磁力""", RegexOption.IGNORE_CASE).containsMatchIn(context)) {
                    val magnet = TorrentParser.buildMagnet(hash, title, trackers)
                    basedItem(title, magnet, hash, CloudResourceExtractor.parseSize(context), 0, 0, 0, keyword, context, pageUrl)?.let { out.add(it) }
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
        detail: String?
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
            source = name,
            entry = magnet,
            sourceName = name,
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
