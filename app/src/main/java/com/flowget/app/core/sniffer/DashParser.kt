package com.flowget.app.core.sniffer

import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FlowResult
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.ceil

data class DashTrack(
    val id: String,
    val type: String, // video / audio / text
    val mimeType: String,
    val codecs: String = "",
    val bandwidth: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val language: String = "",
    val initUrl: String? = null,
    val segmentUrls: List<String> = emptyList(),
    val durationMs: Long = 0,
    val drmProtected: Boolean = false
) {
    val qualityLabel: String get() = when {
        type == "video" && height > 0 -> "${height}p"
        type == "audio" -> if (language.isNotBlank()) "音频 ($language)" else "音频"
        type == "text" -> if (language.isNotBlank()) "字幕 ($language)" else "字幕"
        else -> id
    }
}

data class DashManifest(
    val baseUrl: String,
    val durationMs: Long,
    val isDynamic: Boolean,
    val tracks: List<DashTrack>,
    val drmProtected: Boolean
) {
    val videoTracks: List<DashTrack> get() = tracks.filter { it.type == "video" }.sortedByDescending { it.bandwidth }
    val audioTracks: List<DashTrack> get() = tracks.filter { it.type == "audio" }.sortedByDescending { it.bandwidth }
    val subtitleTracks: List<DashTrack> get() = tracks.filter { it.type == "text" }
}

/** mpd 解析：Period、AdaptationSet、Representation、SegmentTemplate/SegmentTimeline/SegmentList、音视频分离轨道、字幕。 */
object DashParser {
    fun parse(xml: String, baseUrl: String): FlowResult<DashManifest> {
        return try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
            val root = doc.documentElement ?: return FlowResult.Failure(ErrorCode.BRW_DASH, "MPD 为空")
            val mpdBase = resolveBase(baseUrl, childText(root, "BaseURL"))
            val durationMs = parseIsoDuration(root.getAttribute("mediaPresentationDuration")) ?: 0
            val dynamic = root.getAttribute("type").equals("dynamic", true)
            val tracks = mutableListOf<DashTrack>()
            var globalDrm = false

            val periods = childrenByLocal(root, "Period").ifEmpty { listOf(root) }
            for (period in periods) {
                val periodBase = resolveBase(mpdBase, childText(period, "BaseURL"))
                val periodDuration = parseIsoDuration(period.getAttribute("duration")) ?: durationMs
                val adaptationSets = childrenByLocal(period, "AdaptationSet")
                for (asSet in adaptationSets) {
                    val asBase = resolveBase(periodBase, childText(asSet, "BaseURL"))
                    val hasDrm = childrenByLocal(asSet, "ContentProtection").isNotEmpty()
                    if (hasDrm) globalDrm = true
                    val representations = childrenByLocal(asSet, "Representation")
                    for (rep in representations) {
                        val repBase = resolveBase(asBase, childText(rep, "BaseURL"))
                        val mime = rep.getAttribute("mimeType").ifBlank { asSet.getAttribute("mimeType") }
                        val contentType = (asSet.getAttribute("contentType").ifBlank { rep.getAttribute("contentType") }).lowercase()
                        val type = when {
                            contentType.contains("video") || mime.startsWith("video/") -> "video"
                            contentType.contains("audio") || mime.startsWith("audio/") -> "audio"
                            contentType.contains("text") || mime.contains("ttml") || mime.contains("vtt") -> "text"
                            else -> if (rep.getAttribute("height").isNotBlank()) "video" else "audio"
                        }
                        val repDrm = hasDrm || childrenByLocal(rep, "ContentProtection").isNotEmpty()
                        if (repDrm) globalDrm = true
                        val template = findFirst(rep, "SegmentTemplate") ?: findFirst(asSet, "SegmentTemplate")
                        val segList = findFirst(rep, "SegmentList") ?: findFirst(asSet, "SegmentList")
                        val segBase = findFirst(rep, "SegmentBase") ?: findFirst(asSet, "SegmentBase")
                        val timescale = (template?.getAttribute("timescale") ?: segList?.getAttribute("timescale"))?.toLongOrNull() ?: 1000L
                        val startNumber = (template?.getAttribute("startNumber") ?: segList?.getAttribute("startNumber"))?.toIntOrNull() ?: 1
                        val segDuration = (template?.getAttribute("duration") ?: segList?.getAttribute("duration"))?.toLongOrNull() ?: 0L
                        val repId = rep.getAttribute("id").ifBlank { "rep" }
                        val bandwidth = rep.getAttribute("bandwidth").toLongOrNull()
                            ?: asSet.getAttribute("bandwidth").toLongOrNull() ?: 0L
                        val initUrl = buildInit(template, segList, repBase, repId, bandwidth)
                        val segmentUrls = mutableListOf<String>()
                        if (template != null) {
                            val mediaTpl = template.getAttribute("media")
                            val timeline = findFirst(template, "SegmentTimeline")
                            if (timeline != null) {
                                var time = 0L
                                childrenByLocal(timeline, "S").forEach { s ->
                                    val t = s.getAttribute("t").toLongOrNull() ?: time
                                    val d = s.getAttribute("d").toLongOrNull() ?: 0L
                                    val r = s.getAttribute("r").toIntOrNull() ?: 0
                                    if (d > 0) {
                                        val repeatCount = if (r < 0) {
                                            val periodTicks = periodDuration * timescale / 1000
                                            maxOf(0L, (periodTicks - (t - time)) / d).toInt().coerceAtMost(10000)
                                        } else r
                                        for (i in 0..repeatCount) {
                                            val segTime = t + i * d
                                            segmentUrls.add(resolveBase(repBase, substitute(mediaTpl, repId, bandwidth, startNumber + segmentUrls.size, segTime)))
                                        }
                                        time = t + (repeatCount + 1) * d
                                    }
                                }
                            } else if (segDuration > 0) {
                                val count = if (periodDuration > 0) ceil((periodDuration * timescale / 1000.0) / segDuration).toInt().coerceAtLeast(1).coerceAtMost(20000) else 1
                                for (i in 0 until count) {
                                    segmentUrls.add(resolveBase(repBase, substitute(mediaTpl, repId, bandwidth, startNumber + i, i * segDuration)))
                                }
                            }
                        } else if (segList != null) {
                            val initEl = findFirst(segList, "Initialization")
                            initEl?.let { init ->
                                val src = init.getAttribute("sourceURL")
                                if (src.isNotBlank()) segmentUrls.add(resolveBase(repBase, src))
                            }
                            childrenByLocal(segList, "SegmentURL").forEach { seg ->
                                val media = seg.getAttribute("media")
                                if (media.isNotBlank()) segmentUrls.add(resolveBase(repBase, media))
                            }
                        } else {
                            // SegmentBase 或整文件
                            if (repBase.isNotBlank()) segmentUrls.add(repBase)
                        }
                        val trackDuration = periodDuration.takeIf { it > 0 } ?: durationMs
                        tracks.add(
                            DashTrack(
                                id = repId, type = type, mimeType = mime, codecs = rep.getAttribute("codecs").ifBlank { asSet.getAttribute("codecs") },
                                bandwidth = bandwidth, width = rep.getAttribute("width").toIntOrNull() ?: asSet.getAttribute("width").toIntOrNull() ?: 0,
                                height = rep.getAttribute("height").toIntOrNull() ?: asSet.getAttribute("height").toIntOrNull() ?: 0,
                                language = asSet.getAttribute("lang").ifBlank { rep.getAttribute("lang") },
                                initUrl = initUrl, segmentUrls = segmentUrls.distinct(),
                                durationMs = trackDuration, drmProtected = repDrm
                            )
                        )
                    }
                }
            }
            if (tracks.isEmpty()) return FlowResult.Failure(ErrorCode.BRW_DASH, "MPD 中没有轨道")
            FlowResult.Success(DashManifest(baseUrl, durationMs, dynamic, tracks, globalDrm))
        } catch (e: Exception) {
            FlowResult.Failure(ErrorCode.BRW_DASH, e.message)
        }
    }

    private fun buildInit(template: Element?, list: Element?, base: String, repId: String, bw: Long): String? {
        template?.getAttribute("initialization")?.takeIf { it.isNotBlank() }?.let {
            return resolveBase(base, substitute(it, repId, bw, 1, 0))
        }
        list?.let { l ->
            childrenByLocal(l, "Initialization").firstOrNull()?.let { init ->
                val src = init.getAttribute("sourceURL")
                if (src.isNotBlank()) return resolveBase(base, src)
            }
        }
        return null
    }

    private fun substitute(tpl: String, repId: String, bandwidth: Long, number: Int, time: Long): String {
        val dollar = "$"
        var out = tpl.replace("${dollar}RepresentationID$dollar", repId).replace("${dollar}Bandwidth$dollar", bandwidth.toString())
        out = Regex("\\${dollar}Number(?:%0?(\\d+)d)?\\${dollar}").replace(out) { m ->
            val width = m.groupValues[1].toIntOrNull() ?: 0
            if (width > 0) String.format("%0${width}d", number) else number.toString()
        }
        out = Regex("\\${dollar}Time(?:%0?(\\d+)d)?\\${dollar}").replace(out) { m ->
            val width = m.groupValues[1].toIntOrNull() ?: 0
            if (width > 0) String.format("%0${width}d", time) else time.toString()
        }
        // literal $$ 保持为 $
        return out
    }

    private fun resolveBase(base: String, child: String?): String {
        if (child.isNullOrBlank()) return base
        return try { URI(base).resolve(child.trim()).toString() } catch (_: Throwable) {
            if (child.startsWith("http")) child else base.substringBeforeLast('/') + "/" + child
        }
    }

    private fun childText(parent: Element, local: String): String? =
        childrenByLocal(parent, local).firstOrNull()?.textContent?.trim()?.takeIf { it.isNotBlank() }

    private fun childrenByLocal(parent: Element, local: String): List<Element> {
        val out = mutableListOf<Element>()
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) {
                val el = n as Element
                val name = el.localName ?: el.nodeName.substringAfter(':')
                if (name == local) out.add(el)
            }
        }
        return out
    }

    private fun findFirst(parent: Element, local: String): Element? {
        val direct = childrenByLocal(parent, local)
        if (direct.isNotEmpty()) return direct.first()
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) {
                val found = findFirst(n as Element, local)
                if (found != null) return found
            }
        }
        return null
    }

    fun parseIsoDuration(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val m = Regex("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?").matchEntire(iso.trim()) ?: return null
        val d = m.groupValues[1].toLongOrNull() ?: 0
        val h = m.groupValues[2].toLongOrNull() ?: 0
        val min = m.groupValues[3].toLongOrNull() ?: 0
        val s = m.groupValues[4].toDoubleOrNull() ?: 0.0
        return ((d * 86400 + h * 3600 + min * 60) * 1000 + (s * 1000).toLong())
    }
}
