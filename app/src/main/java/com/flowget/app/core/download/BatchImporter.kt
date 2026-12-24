package com.flowget.app.core.download

import com.flowget.app.core.common.Redactor
import com.flowget.app.core.common.isFtpUrl
import com.flowget.app.core.common.isHttpUrl
import com.flowget.app.core.common.isMagnet
import com.flowget.app.core.network.RangeProbe
import com.flowget.app.core.network.ProbeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

data class BatchImportItem(val raw: String, val normalizedUrl: String, val kind: String, val valid: Boolean, val reason: String = "")

/** 批量导入：多行/文件解析、URL 规范化、去重、并发受限探测。 */
object BatchImporter {
    private val urlRegex = Regex("(https?://[^\\s<>\"']+|ftp://[^\\s<>\"']+|magnet:\\?[^\\s<>\"']+)", RegexOption.IGNORE_CASE)

    fun parseText(text: String): List<BatchImportItem> {
        val tokens = mutableListOf<String>()
        text.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isBlank()) return@forEach
            val found = urlRegex.findAll(trimmed).map { it.value }.toList()
            if (found.isNotEmpty()) tokens.addAll(found) else tokens.add(trimmed)
        }
        val seen = mutableSetOf<String>()
        return tokens.map { raw ->
            val normalized = normalize(raw)
            val valid = normalized.isHttpUrl() || normalized.isFtpUrl() || normalized.isMagnet()
            val dedup = seen.add(normalized)
            val kind = when {
                normalized.isMagnet() -> "BT"
                normalized.isFtpUrl() -> "FTP"
                normalized.contains(".m3u8", true) -> "M3U8"
                normalized.contains(".mpd", true) -> "DASH"
                else -> "HTTP"
            }
            BatchImportItem(
                raw = Redactor.redactUrl(raw), normalizedUrl = normalized, kind = kind,
                valid = valid && dedup,
                reason = when { !valid -> "无法识别的链接"; !dedup -> "重复链接已去重"; else -> "" }
            )
        }
    }

    fun normalize(raw: String): String {
        val t = raw.trim().trim('"', '\'', '<', '>', '。', '，', ',', ')', ']')
        return if (t.startsWith("http://", true) || t.startsWith("https://", true) || t.startsWith("ftp://", true) || t.startsWith("magnet:?", true)) t else t
    }

    suspend fun probeLimited(urls: List<String>, limit: Int = 4): List<FlowResult<ProbeResult>> = coroutineScope {
        val chunks = urls.chunked(limit.coerceAtLeast(1))
        val out = mutableListOf<FlowResult<ProbeResult>>()
        for (chunk in chunks) {
            val results = chunk.map { url -> async(Dispatchers.IO) { RangeProbe.probe(url) } }.awaitAll()
            out.addAll(results)
        }
        out
    }
}

