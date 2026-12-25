package com.flowget.app

import com.flowget.app.core.player.Mp4FastStart
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

class Mp4FastStartTest {
    private fun box(type: String, payload: ByteArray): ByteArray {
        val size = 8 + payload.size
        return ByteBuffer.allocate(size)
            .putInt(size)
            .put(type.toByteArray(Charsets.US_ASCII))
            .put(payload)
            .array()
    }

    private fun buildNonFastStartFile(): Pair<File, ByteArray> {
        val ftyp = box("ftyp", "isom0000".toByteArray(Charsets.US_ASCII))
        val mdatPayload = ByteArray(100) { i -> (i and 0xFF).toByte() }
        val mdat = box("mdat", mdatPayload)
        val stcoPayload = ByteBuffer.allocate(12).putInt(0).putInt(1).putInt(24).array() // 采样偏移 24 = mdatStart(16)+8
        val stco = box("stco", stcoPayload)
        val moov = box("moov", stco)
        val all = ftyp + mdat + moov
        val f = File.createTempFile("flowget_mp4_", ".mp4")
        f.writeBytes(all)
        return f to all
    }

    @Test fun buildsVirtualFastStartMapFromHeadAndTail() {
        val (file, original) = buildNonFastStartFile()
        try {
            val ranges = listOf(0L..31L, 124L..151L)
            val map = Mp4FastStart.build(file, ranges, original.size.toLong())
            assertNotNull(map)
            map!!
            assertEquals(16L, map.mdatStart)
            assertEquals(124L, map.moovOrigStart)
            assertEquals(28L, map.moovSize)
            assertEquals(44L, map.mdatVirtualStart)

            // stco 中采样偏移 24 应被修正为 24 + moovSize(28) = 52
            val patchedOffset = ByteBuffer.wrap(map.patchedMoov, 24, 4).int
            assertEquals(52, patchedOffset)

            // 虚拟可用区间：头部 ftyp(0..15) + 前置 moov(16..43) + mdat 头部与少量数据(44..59)
            val virtualRanges = map.mapRanges(ranges)
            assertEquals(listOf(0L..59L), virtualRanges)

            // 虚拟布局读取：ftyp + patched moov + 原始 mdat
            val out = ByteArray(original.size)
            RandomAccessFile(file, "r").use { raf ->
                val n = map.read(raf, 0, out, original.size)
                assertEquals(original.size, n)
            }
            assertArrayEquals(original.copyOfRange(0, 16), out.copyOfRange(0, 16))
            assertArrayEquals(map.patchedMoov, out.copyOfRange(16, 44))
            assertArrayEquals(original.copyOfRange(16, 124), out.copyOfRange(44, 152))
        } finally { file.delete() }
    }

    @Test fun skipsWhenMoovAlreadyBeforeMdatOrNotDownloaded() {
        val ftyp = box("ftyp", "isom0000".toByteArray(Charsets.US_ASCII))
        val mdat = box("mdat", ByteArray(20))
        val stco = box("stco", ByteBuffer.allocate(12).putInt(0).putInt(1).putInt(0).array())
        val moov = box("moov", stco)
        val faststart = File.createTempFile("flowget_fast_", ".mp4")
        try {
            faststart.writeBytes(ftyp + moov + mdat)
            val ranges = listOf(0L until faststart.length())
            assertNull(Mp4FastStart.build(faststart, ranges, faststart.length()))
        } finally { faststart.delete() }

        val (slow, original) = buildNonFastStartFile()
        try {
            // 仅头部已下载，尾部 moov 未就绪时不构建
            assertNull(Mp4FastStart.build(slow, listOf(0L..31L), original.size.toLong()))
            // 头部+尾部完整下载可构建
            val ok = Mp4FastStart.build(slow, listOf(0L until original.size), original.size.toLong())
            assertNotNull(ok)
            assertTrue(ok!!.moovSize > 0)
        } finally { slow.delete() }
    }
}
