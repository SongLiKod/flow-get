package com.flowget.app.core.bt

import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.bt.Bencode.asBytes
import com.flowget.app.core.bt.Bencode.asDict
import com.flowget.app.core.bt.Bencode.asList
import com.flowget.app.core.bt.Bencode.asLong
import com.flowget.app.core.bt.Bencode.asString
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest

data class TorrentFileEntry(
    val index: Int,
    val path: String,
    val size: Long,
    val selected: Boolean = true,
    val priority: Int = 2
)

data class TorrentPreview(
    val name: String,
    val infoHash: String,
    val totalSize: Long,
    val files: List<TorrentFileEntry>,
    val trackers: List<String>,
    val comment: String = "",
    val createdBy: String = "",
    val isPrivate: Boolean = false
)

data class MagnetInfo(
    val infoHash: String,
    val displayName: String?,
    val trackers: List<String>,
    val peers: List<String> = emptyList()
)

/** .torrent 解析（bencode）与 magnet 解析（xt/dn/tr），InfoHash 校验。 */
object TorrentParser {
    fun parse(bytes: ByteArray): FlowResult<TorrentPreview> {
        return try {
            val decoded = Bencode.decode(bytes)
            val root = decoded.value.asDict()
            if (root.isEmpty()) return FlowResult.Failure(ErrorCode.BT_PARSE, "不是有效的种子文件")
            val info = root["info"].asDict()
            if (info.isEmpty()) return FlowResult.Failure(ErrorCode.BT_PARSE, "缺少 info 字段")
            val infoSlice = decoded.infoSlice ?: Bencode.encode(info)
            val hash = sha1Hex(infoSlice)
            val name = (info["name.utf-8"] ?: info["name"]).asString().ifBlank { "torrent_$hash" }
            val pieceLength = info["piece length"].asLong(16384)
            val files = mutableListOf<TorrentFileEntry>()
            val fileList = info["files"].asList()
            if (fileList.isNotEmpty()) {
                fileList.forEachIndexed { idx, item ->
                    val dict = item.asDict()
                    val pathParts = (dict["path.utf-8"] ?: dict["path"]).asList().map { it.asString() }
                    val path = pathParts.joinToString("/").ifBlank { "file_$idx" }
                    files.add(TorrentFileEntry(idx, path, dict["length"].asLong(0)))
                }
            } else {
                val len = info["length"].asLong(0)
                files.add(TorrentFileEntry(0, name, len))
            }
            if (infoSlice.size < 10) return FlowResult.Failure(ErrorCode.BT_PARSE, "种子 info 损坏")
            val total = info["length"].asLong(0).takeIf { fileList.isEmpty() && it > 0 } ?: files.sumOf { it.size }
            val trackers = mutableListOf<String>()
            root["announce"].asString().takeIf { it.isNotBlank() }?.let { trackers.add(it) }
            root["announce-list"].asList().forEach { tier ->
                tier.asList().forEach { t -> t.asString().takeIf { it.isNotBlank() && !trackers.contains(it) }?.let { trackers.add(it) } }
            }
            if (pieceLength <= 0) return FlowResult.Failure(ErrorCode.BT_PARSE, "非法分片大小")
            FlowResult.Success(
                TorrentPreview(
                    name = name, infoHash = hash, totalSize = total, files = files,
                    trackers = trackers,
                    comment = root["comment"].asString(),
                    createdBy = root["created by"].asString(),
                    isPrivate = info["private"].asLong(0) == 1L
                )
            )
        } catch (e: Exception) {
            FlowResult.Failure(ErrorCode.BT_PARSE, e.message)
        }
    }

    fun parseMagnet(magnet: String): FlowResult<MagnetInfo> {
        return try {
            val trimmed = magnet.trim()
            if (!trimmed.startsWith("magnet:?", true)) return FlowResult.Failure(ErrorCode.BT_PARSE, "不是磁力链接")
            val query = trimmed.substringAfter('?', "")
            var xt: String? = null
            var dn: String? = null
            val trs = mutableListOf<String>()
            val peers = mutableListOf<String>()
            query.split('&').forEach { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) return@forEach
                val key = pair.substring(0, idx)
                val value = decodeComponent(pair.substring(idx + 1))
                when (key.lowercase()) {
                    "xt" -> if (value.startsWith("urn:btih:", true) || value.startsWith("urn:btmh:", true)) xt = value
                    "dn" -> dn = value
                    "tr" -> if (value.isNotBlank() && !trs.contains(value)) trs.add(value)
                    "x.pe" -> if (value.isNotBlank()) peers.add(value)
                }
            }
            val xtValue = xt ?: return FlowResult.Failure(ErrorCode.BT_PARSE, "缺少 xt 参数")
            val hash = if (xtValue.startsWith("urn:btih:", true)) {
                normalizeHash(xtValue.substringAfter("urn:btih:", ""))
            } else {
                return FlowResult.Failure(ErrorCode.BT_PARSE, "暂仅支持 BTIH v1 磁力链接")
            } ?: return FlowResult.Failure(ErrorCode.BT_PARSE, "InfoHash 格式无效")
            FlowResult.Success(MagnetInfo(hash, dn, trs, peers))
        } catch (e: Exception) {
            FlowResult.Failure(ErrorCode.BT_PARSE, e.message)
        }
    }

    fun normalizeHash(raw: String): String? {
        val t = raw.trim()
        return when {
            t.matches(Regex("[0-9a-fA-F]{40}")) -> t.lowercase()
            t.matches(Regex("[A-Za-z2-7]{32}")) -> base32ToHex(t)
            else -> null
        }
    }

    private fun base32ToHex(s: String): String? {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val out = ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (ch in s.uppercase()) {
            val v = alphabet.indexOf(ch)
            if (v < 0) return null
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.write((buffer shr bits) and 0xFF)
            }
        }
        if (out.size() != 20) return null
        return out.toByteArray().joinToString("") { "%02x".format(it) }
    }

    private fun decodeComponent(s: String): String =
        try { URLDecoder.decode(s, "UTF-8") } catch (_: Throwable) { s }

    fun buildMagnet(infoHash: String, name: String, trackers: List<String> = emptyList()): String {
        val sb = StringBuilder("magnet:?xt=urn:btih:").append(infoHash)
        if (name.isNotBlank()) sb.append("&dn=").append(URLEncoder.encode(name, "UTF-8"))
        trackers.forEach { sb.append("&tr=").append(URLEncoder.encode(it, "UTF-8")) }
        return sb.toString()
    }

    fun sha1Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun ByteArrayOutputStream.write(b: Int) { write(byteArrayOf(b.toByte())) }
}

/** Magnet 便捷解析。 */
object MagnetParser {
    fun displayName(magnet: String): String? = (TorrentParser.parseMagnet(magnet) as? FlowResult.Success)?.data?.displayName
    fun infoHash(magnet: String): String? = (TorrentParser.parseMagnet(magnet) as? FlowResult.Success)?.data?.infoHash
    fun trackers(magnet: String): List<String> = (TorrentParser.parseMagnet(magnet) as? FlowResult.Success)?.data?.trackers ?: emptyList()
}
