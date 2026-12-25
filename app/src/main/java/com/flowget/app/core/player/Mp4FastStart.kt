package com.flowget.app.core.player

import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

/**
 * 面向边下边播的 MP4 快速启动映射：
 * 当文件布局为 [ftyp][mdat][moov]（moov 在末尾）时，只要头部与尾部 moov 已下载，
 * 就构造虚拟流 [ftyp][patched moov][mdat]，把 moov 中 stco/co64 的采样偏移整体加上 moov 长度，
 * 让播放器无需等待整个 mdat 下载即可解析容器并开始播放。
 */
object Mp4FastStart {
    data class BoxHeader(val type: String, val size: Long, val headerLen: Int, val start: Long)

    data class VirtualMap(
        val mdatStart: Long,
        val moovOrigStart: Long,
        val moovSize: Long,
        val totalSize: Long,
        val patchedMoov: ByteArray
    ) {
        val mdatVirtualStart: Long get() = mdatStart + moovSize
        val moovOrigEnd: Long get() = moovOrigStart + moovSize

        /** 把原始文件已下载区间映射为虚拟快速启动文件的可用区间。 */
        fun mapRanges(orig: List<LongRange>): List<LongRange> {
            val out = mutableListOf<LongRange>()
            for (r in orig) {
                addClipped(r, 0L, mdatStart, 0L, out)
                addClipped(r, mdatStart, moovOrigStart, moovSize, out)
                addClipped(r, moovOrigEnd, totalSize, 0L, out)
            }
            // patched moov 在构建时已完整读取到内存，始终可读
            if (moovSize > 0) out.add(mdatStart..(mdatStart + moovSize - 1))
            return merge(out)
        }

        /** 从原始文件中按虚拟布局读取字节，返回实际读取长度。 */
        fun read(raf: RandomAccessFile, virtualPos: Long, buf: ByteArray, maxLen: Int): Int {
            var pos = virtualPos
            var written = 0
            var remaining = maxLen
            while (remaining > 0 && pos < totalSize) {
                when {
                    pos < mdatStart -> {
                        val n = minOf(mdatStart - pos, remaining.toLong()).toInt()
                        raf.seek(pos)
                        val r = raf.read(buf, written, n)
                        if (r <= 0) break
                        written += r; pos += r; remaining -= r
                    }
                    pos < mdatVirtualStart -> {
                        val off = (pos - mdatStart).toInt()
                        val n = minOf(mdatVirtualStart - pos, remaining.toLong(), (moovSize.toInt() - off).toLong()).toInt()
                        if (n <= 0) break
                        System.arraycopy(patchedMoov, off, buf, written, n)
                        written += n; pos += n; remaining -= n
                    }
                    pos < moovOrigEnd -> {
                        val origPos = mdatStart + (pos - mdatVirtualStart)
                        val n = minOf(moovOrigEnd - pos, remaining.toLong()).toInt()
                        raf.seek(origPos)
                        val r = raf.read(buf, written, n)
                        if (r <= 0) break
                        written += r; pos += r; remaining -= r
                    }
                    else -> {
                        raf.seek(pos)
                        val n = raf.read(buf, written, remaining)
                        if (n <= 0) break
                        written += n; pos += n; remaining -= n
                    }
                }
            }
            return written
        }
    }

    /** 判断是否值得/能够构建快速启动映射；已经 faststart 或文件头/尾未就绪时返回 null。 */
    fun build(file: File, ranges: List<LongRange>, totalSize: Long): VirtualMap? {
        if (totalSize < 32 || ranges.isEmpty()) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                var pos = 0L
                var guard = 0
                while (pos + 8 <= totalSize && guard++ < 32) {
                    val h = readHeader(raf, ranges, pos, totalSize) ?: return null
                    if (h.size < h.headerLen || pos + h.size > totalSize) return null
                    when (h.type) {
                        "moov" -> return null // 已经 faststart，无需重排
                        "mdat" -> {
                            val mdatStart = pos
                            val mdatEnd = pos + h.size
                            var cur = mdatEnd
                            var g2 = 0
                            while (cur + 8 <= totalSize && g2++ < 16) {
                                val nh = readHeader(raf, ranges, cur, totalSize) ?: return null
                                if (nh.size < nh.headerLen || cur + nh.size > totalSize) return null
                                if (nh.type == "moov") {
                                    if (nh.size > 64L * 1024 * 1024) return null
                                    if (!isAvailable(ranges, cur, nh.size)) return null
                                    val moovSize = nh.size
                                    val moov = readAt(raf, cur, moovSize.toInt()) ?: return null
                                    patchMoovOffsets(moov, mdatStart, mdatEnd, moovSize)
                                    return VirtualMap(mdatStart, cur, moovSize, totalSize, moov)
                                }
                                cur += nh.size
                            }
                            return null
                        }
                        else -> pos += h.size
                    }
                }
                null
            }
        } catch (_: Throwable) { null }
    }

    private fun readHeader(raf: RandomAccessFile, ranges: List<LongRange>, pos: Long, total: Long): BoxHeader? {
        if (pos < 0 || pos + 8 > total || !isAvailable(ranges, pos, 8)) return null
        val h8 = readAt(raf, pos, 8) ?: return null
        val size32 = readU32(h8, 0)
        val type = String(h8, 4, 4, StandardCharsets.US_ASCII)
        var size = size32
        var headerLen = 8
        if (size32 == 1L) {
            if (pos + 16 > total || !isAvailable(ranges, pos, 16)) return null
            val h16 = readAt(raf, pos, 16) ?: return null
            size = readU64(h16, 8)
            headerLen = 16
        }
        if (size <= 0L) return null
        return BoxHeader(type, size, headerLen, pos)
    }

    private fun patchMoovOffsets(moov: ByteArray, mdatStart: Long, mdatEnd: Long, delta: Long) {
        val headerLen = moovHeaderLen(moov)
        walkBoxes(moov, headerLen, moov.size, mdatStart, mdatEnd, delta)
    }

    private fun moovHeaderLen(data: ByteArray): Int =
        if (data.size >= 16 && readU32(data, 0) == 1L) 16 else 8

    private fun walkBoxes(data: ByteArray, start: Int, end: Int, mdatStart: Long, mdatEnd: Long, delta: Long) {
        var p = start
        var guard = 0
        while (p + 8 <= end && guard++ < 4096) {
            var size = readU32(data, p)
            val type = String(data, p + 4, 4, StandardCharsets.US_ASCII)
            var headerLen = 8
            if (size == 1L) {
                if (p + 16 > end) break
                size = readU64(data, p + 8)
                headerLen = 16
            }
            if (size < headerLen || p + size > end || size > Int.MAX_VALUE) break
            val boxEnd = p + size.toInt()
            when (type) {
                "moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "udta" ->
                    walkBoxes(data, p + headerLen, boxEnd, mdatStart, mdatEnd, delta)
                "meta" -> if (p + headerLen + 4 <= boxEnd) walkBoxes(data, p + headerLen + 4, boxEnd, mdatStart, mdatEnd, delta)
                "stco" -> {
                    val payload = p + headerLen
                    if (payload + 8 <= boxEnd) {
                        val count = readU32(data, payload + 4).toInt().coerceAtLeast(0)
                        val table = payload + 8
                        var i = 0
                        while (i < count && table + i * 4 + 4 <= boxEnd) {
                            val off = readU32(data, table + i * 4)
                            if (off >= mdatStart && off < mdatEnd) {
                                val newOff = off + delta
                                if (newOff <= 0xFFFFFFFFL) writeU32(data, table + i * 4, newOff)
                            }
                            i++
                        }
                    }
                }
                "co64" -> {
                    val payload = p + headerLen
                    if (payload + 8 <= boxEnd) {
                        val count = readU32(data, payload + 4).toInt().coerceAtLeast(0)
                        val table = payload + 8
                        var i = 0
                        while (i < count && table + i * 8 + 8 <= boxEnd) {
                            val off = readU64(data, table + i * 8)
                            if (off >= mdatStart && off < mdatEnd) writeU64(data, table + i * 8, off + delta)
                            i++
                        }
                    }
                }
            }
            p = boxEnd
        }
    }

    private fun isAvailable(ranges: List<LongRange>, start: Long, len: Long): Boolean {
        if (len <= 0) return true
        val end = start + len - 1
        return ranges.any { it.first <= start && it.last >= end }
    }

    private fun readAt(raf: RandomAccessFile, pos: Long, len: Int): ByteArray? {
        if (len < 0) return null
        return try {
            val buf = ByteArray(len)
            raf.seek(pos)
            var off = 0
            while (off < len) {
                val n = raf.read(buf, off, len - off)
                if (n <= 0) return null
                off += n
            }
            buf
        } catch (_: Throwable) { null }
    }

    private fun addClipped(r: LongRange, from: Long, toExclusive: Long, delta: Long, out: MutableList<LongRange>) {
        val s = maxOf(r.first, from)
        val e = minOf(r.last + 1, toExclusive) - 1
        if (s <= e) out.add((s + delta)..(e + delta))
    }

    private fun merge(ranges: List<LongRange>): List<LongRange> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedBy { it.first }
        val out = mutableListOf<LongRange>()
        for (r in sorted) {
            if (out.isEmpty()) { out.add(r); continue }
            val last = out.last()
            if (r.first <= last.last + 1) out[out.lastIndex] = last.first..maxOf(last.last, r.last)
            else out.add(r)
        }
        return out
    }

    private fun readU32(data: ByteArray, off: Int): Long {
        if (off < 0 || off + 4 > data.size) return 0
        return ((data[off].toLong() and 0xFF) shl 24) or
            ((data[off + 1].toLong() and 0xFF) shl 16) or
            ((data[off + 2].toLong() and 0xFF) shl 8) or
            (data[off + 3].toLong() and 0xFF)
    }

    private fun readU64(data: ByteArray, off: Int): Long {
        if (off < 0 || off + 8 > data.size) return 0
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (data[off + i].toLong() and 0xFF)
        return v
    }

    private fun writeU32(data: ByteArray, off: Int, value: Long) {
        data[off] = ((value shr 24) and 0xFF).toByte()
        data[off + 1] = ((value shr 16) and 0xFF).toByte()
        data[off + 2] = ((value shr 8) and 0xFF).toByte()
        data[off + 3] = (value and 0xFF).toByte()
    }

    private fun writeU64(data: ByteArray, off: Int, value: Long) {
        for (i in 0 until 8) data[off + i] = ((value shr (56 - i * 8)) and 0xFF).toByte()
    }
}
