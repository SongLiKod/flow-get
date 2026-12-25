package com.flowget.app.core.bt

import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.common.IdGenerator
import com.flowget.app.core.download.DownloadEngineImpl
import com.flowget.app.core.download.DownloadRequest
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.data.db.AppDatabase
import com.flowget.app.data.db.RssFeedEntity
import com.flowget.app.data.db.RssItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class RssRule(
    val keywords: List<String> = emptyList(),
    val regex: String = "",
    val minSize: Long = 0,
    val maxSize: Long = 0,
    val autoDownload: Boolean = true,
    val type: String = "AUTO" // AUTO / MAGNET / DIRECT
)

/** RSS 订阅：解析、规则匹配（关键词/正则/大小）、自动入队、去重。 */
class RssEngine(
    private val db: AppDatabase,
    private val engine: DownloadEngineImpl
) {
    private val client get() = HttpClientFactory.shared()

    suspend fun addFeed(url: String, title: String = "", rules: RssRule = RssRule()): String {
        val id = IdGenerator.newId()
        db.rssDao().upsertFeed(RssFeedEntity(id = id, url = url.trim(), title = title, rulesJson = rulesToJson(rules)))
        return id
    }

    suspend fun updateFeed(feed: RssFeedEntity) { db.rssDao().upsertFeed(feed) }
    suspend fun deleteFeed(id: String) { db.rssDao().deleteFeed(id) }

    suspend fun checkAll(): Int {
        var added = 0
        for (feed in db.rssDao().getEnabledFeeds()) {
            try { added += checkFeed(feed) } catch (t: Throwable) { FLog.w("RSS", "check feed failed ${feed.url}: ${t.message}") }
        }
        return added
    }

    suspend fun checkFeed(feed: RssFeedEntity): Int = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(feed.url).get().header("User-Agent", HttpClientFactory.currentUserAgent()).build()
        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            resp.body?.string() ?: ""
        }
        val parsedItems = parseFeed(feed.id, body)
        val previouslyAdded = try { db.rssDao().getAddedGuids(feed.id).toSet() } catch (_: Throwable) { emptySet() }
        val items = parsedItems.map { it.copy(added = it.guid in previouslyAdded) }
        db.rssDao().upsertItems(items)
        val rules = rulesFromJson(feed.rulesJson)
        var addedCount = 0
        for (item in items) {
            val alreadyAdded = item.guid in previouslyAdded
            if (matches(rules, item) && !alreadyAdded && !item.added) {
                val link = when {
                    rules.type == "MAGNET" && !item.magnet.isNullOrBlank() -> item.magnet
                    rules.type == "MAGNET" -> null
                    rules.type == "DIRECT" -> item.link.takeIf { it.startsWith("http") || it.startsWith("ftp") }
                    else -> item.magnet?.takeIf { it.startsWith("magnet:") } ?: item.link.takeIf { it.startsWith("http") || it.startsWith("ftp") || it.startsWith("magnet:") }
                }
                if (!link.isNullOrBlank()) {
                    db.rssDao().markItemAdded(item.guid)
                    if (rules.autoDownload) {
                        val type = when {
                            link.startsWith("magnet:", true) -> TaskType.BT
                            link.startsWith("ftp://", true) -> TaskType.FTP
                            else -> TaskType.HTTP
                        }
                        val res = engine.enqueue(DownloadRequest(url = link, name = item.title.take(120), type = type, tags = "RSS"))
                        if (res is com.flowget.app.core.common.FlowResult.Success) addedCount++
                    } else {
                        addedCount++
                    }
                }
            }
        }
        db.rssDao().updateLastCheck(feed.id, System.currentTimeMillis())
        addedCount
    }

    private suspend fun alreadyInDb(feedId: String, guid: String): Boolean {
        return false // RssItem 通过 REPLACE 保留 added 标记；现有条目解析后 added 状态来自数据库
    }

    fun matches(rule: RssRule, item: RssItemEntity): Boolean {
        if (item.size > 0 && rule.minSize > 0 && item.size < rule.minSize) return false
        if (item.size > 0 && rule.maxSize > 0 && item.size > rule.maxSize) return false
        val title = item.title.lowercase()
        if (rule.keywords.isNotEmpty() && rule.keywords.none { title.contains(it.lowercase()) }) return false
        if (rule.regex.isNotBlank()) {
            val hit = try { Regex(rule.regex, RegexOption.IGNORE_CASE).containsMatchIn(item.title) } catch (_: Throwable) { false }
            if (!hit) return false
        }
        return true
    }

    fun parseFeed(feedId: String, xml: String): List<RssItemEntity> {
        val result = mutableListOf<RssItemEntity>()
        try {
            val factory = XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = false
            val parser = factory.newPullParser()
            parser.setInput(xml.reader())
            var event = parser.eventType
            var title = ""
            var link = ""
            var guid = ""
            var pubDate = ""
            var enclosureUrl = ""
            var enclosureLen = 0L
            var sizeText = ""
            var inItem = false
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    val name = parser.name.substringAfter(':').lowercase()
                    when (name) {
                        "item", "entry" -> { inItem = true; title = ""; link = ""; guid = ""; pubDate = ""; enclosureUrl = ""; enclosureLen = 0; sizeText = "" }
                        "title" -> if (inItem) title = parser.nextText().trim()
                        "link" -> if (inItem) {
                            val href = parser.getAttributeValue(null, "href")
                            if (!href.isNullOrBlank()) link = href else link = parser.nextText().trim()
                        }
                        "guid", "id" -> if (inItem) guid = parser.nextText().trim()
                        "pubdate", "published", "updated" -> if (inItem) pubDate = parser.nextText().trim()
                        "enclosure" -> if (inItem) {
                            enclosureUrl = parser.getAttributeValue(null, "url") ?: ""
                            enclosureLen = parser.getAttributeValue(null, "length")?.toLongOrNull() ?: 0L
                        }
                        "size", "length" -> if (inItem) sizeText = parser.nextText().trim()
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    val name = parser.name.substringAfter(':').lowercase()
                    if (name == "item" || name == "entry") {
                        inItem = false
                        val magnet = Regex("magnet:\\?[^\\s\"<>]+", RegexOption.IGNORE_CASE).find("$link $enclosureUrl $title")?.value
                        val finalLink = link.ifBlank { enclosureUrl }
                        val size = when {
                            enclosureLen > 0 -> enclosureLen
                            sizeText.toLongOrNull() != null -> sizeText.toLong()
                            else -> parseSizeText("$title $enclosureUrl")
                        }
                        val key = guid.ifBlank { finalLink.ifBlank { title + pubDate } }
                        if (key.isNotBlank()) {
                            result.add(
                                RssItemEntity(
                                    guid = "${feedId}_${key.hashCode()}",
                                    feedId = feedId, title = title.ifBlank { finalLink },
                                    link = finalLink, magnet = magnet, size = size,
                                    publishedAt = parseDate(pubDate), added = false
                                )
                            )
                        }
                    }
                }
                event = parser.next()
            }
        } catch (t: Throwable) { FLog.w("RSS", "parse failed: ${t.message}") }
        return result
    }

    private fun parseSizeText(text: String): Long {
        val m = Regex("(\\d+(?:\\.\\d+)?)\\s*(GB|GiB|MB|MiB|KB|KiB|TB)\\b", RegexOption.IGNORE_CASE).find(text) ?: return 0
        val value = m.groupValues[1].toDoubleOrNull() ?: return 0
        val mult = when (m.groupValues[2].uppercase()) {
            "TB" -> 1024L * 1024 * 1024 * 1024
            "GB", "GIB" -> 1024L * 1024 * 1024
            "MB", "MIB" -> 1024L * 1024
            "KB", "KIB" -> 1024L
            else -> 1L
        }
        return (value * mult).toLong()
    }

    private fun parseDate(text: String): Long {
        if (text.isBlank()) return System.currentTimeMillis()
        val patterns = listOf("EEE, dd MMM yyyy HH:mm:ss zzz", "EEE, dd MMM yyyy HH:mm:ss Z", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ssXXX")
        for (p in patterns) {
            try {
                val fmt = SimpleDateFormat(p, Locale.US)
                fmt.timeZone = TimeZone.getTimeZone("UTC")
                fmt.parse(text)?.let { return it.time }
            } catch (_: Throwable) { }
        }
        return System.currentTimeMillis()
    }

    fun rulesToJson(r: RssRule): String = JSONObject().apply {
        put("keywords", org.json.JSONArray(r.keywords)); put("regex", r.regex)
        put("minSize", r.minSize); put("maxSize", r.maxSize)
        put("autoDownload", r.autoDownload); put("type", r.type)
    }.toString()

    fun rulesFromJson(json: String): RssRule {
        val obj = HeadersJson.parseObject(json) ?: return RssRule()
        val arr = obj.optJSONArray("keywords")
        val kws = mutableListOf<String>()
        if (arr != null) for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { kws.add(it) }
        return RssRule(
            keywords = kws, regex = obj.optString("regex"),
            minSize = obj.optLong("minSize"), maxSize = obj.optLong("maxSize"),
            autoDownload = obj.optBoolean("autoDownload", true), type = obj.optString("type", "AUTO")
        )
    }
}
