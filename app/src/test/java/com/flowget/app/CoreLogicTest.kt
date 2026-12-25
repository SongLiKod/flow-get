package com.flowget.app

import com.flowget.app.core.bt.Bencode
import com.flowget.app.core.bt.MagnetParser
import com.flowget.app.core.bt.TorrentParser
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.Redactor
import com.flowget.app.core.download.ChunkPlanner
import com.flowget.app.core.download.ErrorClassifier
import com.flowget.app.core.download.IntegrityChecker
import com.flowget.app.core.download.ResumeCoordinator
import com.flowget.app.core.download.TaskState
import com.flowget.app.core.download.TaskStateMachine
import com.flowget.app.core.network.BandwidthLimiter
import com.flowget.app.core.network.NetworkType
import com.flowget.app.core.network.RequestDecorator
import com.flowget.app.core.network.RetryPolicy
import com.flowget.app.core.player.PlayableRange
import com.flowget.app.core.sniffer.DashParser
import com.flowget.app.core.sniffer.HlsParser
import com.flowget.app.data.db.ChunkEntity
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class CoreLogicTest {
    @Test fun formatters_bytesAndSpeed() {
        assertEquals("0 B/s", Formatters.speed(0))
        assertEquals("1.0 KB", Formatters.bytes(1024))
        assertEquals("1.5 MB", Formatters.bytes(1024 * 1024 + 512 * 1024))
        assertEquals("01:05", Formatters.duration(65_000))
        assertEquals(50, Formatters.percent(50, 100))
    }

    @Test fun redactor_hidesSensitiveParams() {
        val url = "https://example.com/file?token=abc123&sign=xyz&name=ok&cookie=secret"
        val redacted = Redactor.redactUrl(url)
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("xyz"))
        assertFalse(redacted.contains("secret"))
        assertTrue(redacted.contains("name=ok"))
    }

    @Test fun redactor_hidesHeaders() {
        val headers = mapOf("Cookie" to "sid=1", "Authorization" to "Bearer x", "X-Custom" to "v")
        val redacted = Redactor.redactHeaders(headers)
        assertEquals("***", redacted["Cookie"])
        assertEquals("***", redacted["Authorization"])
        assertEquals("v", redacted["X-Custom"])
    }

    @Test fun chunkPlanner_coversWholeRange() {
        val total = 100L * 1024 * 1024
        val chunks = ChunkPlanner.plan("t1", total, 8)
        assertEquals(0L, chunks.first().start)
        assertEquals(total, chunks.last().end)
        assertEquals(total, chunks.sumOf { it.end - it.start })
        for (i in 1 until chunks.size) assertEquals(chunks[i - 1].end, chunks[i].start)
    }

    @Test fun chunkPlanner_respectsMinChunkAndUnknownSize() {
        val small = ChunkPlanner.plan("t2", 1000, 8)
        assertEquals(1, small.size)
        assertEquals(1000, small[0].end)
        val unknown = ChunkPlanner.plan("t3", -1, 8)
        assertEquals(1, unknown.size)
        assertEquals(-1L, unknown[0].end)
        val cs = ChunkPlanner.chunkSizeFor(100L * 1024 * 1024, 1)
        assertTrue(cs >= 512L * 1024 && cs <= 64L * 1024 * 1024)
    }

    @Test fun chunkPlanner_streamingChunksCoverFileAndPrioritizeHeadTail() {
        val total = 100L * 1024 * 1024
        val chunks = ChunkPlanner.planStreaming("s1", total, 8)
        assertTrue(chunks.size in 200..320)
        assertEquals(0L, chunks.first().start)
        assertEquals(total, chunks.last().end)
        assertEquals(total, chunks.sumOf { it.end - it.start })
        val ordered = ChunkPlanner.orderForPlayback(chunks)
        assertEquals(chunks.first().chunkIndex, ordered[0].chunkIndex)
        assertEquals(chunks.last().chunkIndex, ordered[1].chunkIndex)
        assertEquals(chunks[chunks.size - 2].chunkIndex, ordered[2].chunkIndex)
        assertEquals(chunks.size, ordered.map { it.chunkIndex }.distinct().size)
        val small = ChunkPlanner.planStreaming("s2", 1000L * 1024, 8)
        assertEquals(1000L * 1024, small.sumOf { it.end - it.start })
    }

    @Test fun resumeCoordinator_reconcilesActualFileLength() {
        val file = File.createTempFile("flowget_part", ".part")
        try {
            file.writeBytes(ByteArray(1500))
            val chunks = listOf(
                ChunkEntity("t", 0, 0, 1000, 1200, 0, "DONE"),
                ChunkEntity("t", 1, 1000, 2000, 1000, 0, "DONE"),
                ChunkEntity("t", 2, 2000, 3000, 0, 0, "PENDING")
            )
            val merged = ResumeCoordinator.reconcile(chunks, file)
            assertEquals(1000, merged[0].done)
            assertEquals("DONE", merged[0].state)
            assertEquals(500, merged[1].done)
            assertEquals("PENDING", merged[1].state)
            assertEquals(0, merged[2].done)
            assertEquals(1500L, ResumeCoordinator.playableEnd(merged))
        } finally { file.delete() }
    }

    @Test fun stateMachine_blocksIllegalTransitions() {
        assertTrue(TaskStateMachine.canTransition(TaskState.QUEUED, TaskState.CONNECTING))
        assertTrue(TaskStateMachine.canTransition(TaskState.DOWNLOADING, TaskState.PAUSED))
        assertTrue(TaskStateMachine.canTransition(TaskState.PAUSED, TaskState.QUEUED))
        assertFalse(TaskStateMachine.canTransition(TaskState.COMPLETED, TaskState.DOWNLOADING))
        assertFalse(TaskStateMachine.canTransition(TaskState.DELETED, TaskState.CONNECTING))
        assertFalse(TaskStateMachine.canTransition("UNKNOWN", "QUEUED"))
    }

    @Test fun errorClassifier_mapsHttpAndThrowable() {
        assertEquals(ErrorCode.ENG_AUTH, ErrorClassifier.fromHttp(403))
        assertEquals(ErrorCode.ENG_NOT_FOUND, ErrorClassifier.fromHttp(404))
        assertEquals(ErrorCode.ENG_SERVER_REJECT, ErrorClassifier.fromHttp(503))
        assertEquals(ErrorCode.ENG_TIMEOUT, ErrorClassifier.fromThrowable(java.net.SocketTimeoutException()))
        assertEquals(ErrorCode.ENG_NETWORK, ErrorClassifier.fromThrowable(java.net.UnknownHostException("x")))
        assertTrue(ErrorClassifier.isRetryable(ErrorCode.ENG_NETWORK))
        assertFalse(ErrorClassifier.isRetryable(ErrorCode.ENG_AUTH))
    }

    @Test fun retryPolicy_exponentialBackoffAndJitterBounds() {
        val p = RetryPolicy(maxRetries = 4, baseDelayMs = 100, maxDelayMs = 1000, jitter = false)
        assertEquals(100L, p.delayFor(0))
        assertEquals(200L, p.delayFor(1))
        assertEquals(800L, p.delayFor(3))
        assertEquals(1000L, p.delayFor(6))
        assertFalse(p.shouldRetry(4, ErrorCode.ENG_NETWORK))
        assertFalse(p.shouldRetry(0, ErrorCode.ENG_AUTH))
        assertTrue(p.shouldRetry(0, ErrorCode.ENG_TIMEOUT))
    }

    @Test fun integrityChecker_verifiesSizeAndHash() = runBlocking {
        val f = File.createTempFile("flowget_hash", ".bin")
        try {
            f.writeText("flowget-test-content")
            val md5 = MessageDigest.getInstance("MD5").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
            assertTrue(IntegrityChecker.verify(f, f.length(), md5, "MD5"))
            assertFalse(IntegrityChecker.verify(f, f.length(), "deadbeef", "MD5"))
            assertFalse(IntegrityChecker.verify(f, f.length() + 1, null, null))
            assertEquals(64, IntegrityChecker.hashFile(f, "SHA-256").length)
        } finally { f.delete() }
    }

    @Test fun bencode_roundTripAndInfoSlice() {
        val info = linkedMapOf<String, Any?>(
            "length" to 12L, "name" to "test.bin", "piece length" to 16384L,
            "pieces" to "01234567890123456789".toByteArray()
        )
        val torrent = Bencode.encode(linkedMapOf<String, Any?>("announce" to "http://tracker.example/ann", "info" to info))
        val decoded = Bencode.decode(torrent)
        assertNotNull(decoded.infoSlice)
        val root = decoded.value as Map<*, *>
        assertEquals("http://tracker.example/ann", String(root["announce"] as ByteArray))
        val decodedInfo = root["info"] as Map<*, *>
        assertEquals("test.bin", String(decodedInfo["name"] as ByteArray))
        assertEquals(12L, decodedInfo["length"])
    }

    @Test fun torrentParser_parsesSingleAndMultiFile() {
        val singleInfo = linkedMapOf<String, Any?>(
            "length" to 12L, "name" to "test.bin", "piece length" to 16384L,
            "pieces" to "01234567890123456789".toByteArray()
        )
        val single = Bencode.encode(linkedMapOf<String, Any?>("announce" to "http://tracker.example/ann", "info" to singleInfo))
        val r = TorrentParser.parse(single)
        assertTrue(r is FlowResult.Success)
        val preview = (r as FlowResult.Success).data
        assertEquals("test.bin", preview.name)
        assertEquals(12L, preview.totalSize)
        assertEquals(1, preview.files.size)
        assertEquals(40, preview.infoHash.length)
        assertTrue(preview.trackers.contains("http://tracker.example/ann"))

        val multiInfo = linkedMapOf<String, Any?>(
            "files" to listOf(
                linkedMapOf<String, Any?>("length" to 5L, "path" to listOf("a.txt")),
                linkedMapOf<String, Any?>("length" to 10L, "path" to listOf("dir", "b.mkv"))
            ),
            "name" to "bundle", "piece length" to 16384L,
            "pieces" to "01234567890123456789".toByteArray()
        )
        val multi = Bencode.encode(linkedMapOf<String, Any?>("info" to multiInfo))
        val r2 = TorrentParser.parse(multi)
        assertTrue(r2 is FlowResult.Success)
        val p2 = (r2 as FlowResult.Success).data
        assertEquals(2, p2.files.size)
        assertEquals("dir/b.mkv", p2.files[1].path)
        assertEquals(15L, p2.totalSize)
    }

    @Test fun magnetParser_parsesHashNameTrackers() {
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=My%20Movie&tr=http%3A%2F%2Ftracker.example%2Fann"
        val res = TorrentParser.parseMagnet(magnet)
        assertTrue(res is FlowResult.Success)
        val m = (res as FlowResult.Success).data
        assertEquals("0123456789abcdef0123456789abcdef01234567", m.infoHash)
        assertEquals("My Movie", m.displayName)
        assertEquals(1, m.trackers.size)
        assertEquals("My Movie", MagnetParser.displayName(magnet))
        assertTrue(TorrentParser.parseMagnet("not-a-magnet") is FlowResult.Failure)
    }

    @Test fun hlsParser_parsesMasterAndMedia() {
        val master = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2"
            360p.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2400000,RESOLUTION=1280x720
            720p.m3u8
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="中文",LANGUAGE="zh",URI="zh.vtt"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",LANGUAGE="en",URI="en.m3u8",DEFAULT=YES
        """.trimIndent()
        val r = HlsParser.parse(master, "https://example.com/video/master.m3u8")
        assertTrue(r is FlowResult.Success)
        val p = (r as FlowResult.Success).data
        assertTrue(p.isMaster)
        assertEquals(2, p.variants.size)
        assertEquals("https://example.com/video/720p.m3u8", p.variants[0].url)
        assertEquals(1, p.subtitles.size)
        assertEquals(1, p.audioTracks.size)

        val media = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x00000000000000000000000000000001
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:4.0,
            seg0.m4s
            #EXTINF:3.5,
            seg1.m4s
            #EXT-X-ENDLIST
        """.trimIndent()
        val r2 = HlsParser.parse(media, "https://example.com/video/720p.m3u8")
        assertTrue(r2 is FlowResult.Success)
        val p2 = (r2 as FlowResult.Success).data
        assertFalse(p2.isMaster)
        assertFalse(p2.drmProtected)
        assertEquals("AES-128", p2.encryption)
        assertEquals(2, p2.segments.size)
        assertEquals("https://example.com/video/init.mp4", p2.initMapUri)
        assertEquals(7.5, p2.totalDuration, 0.001)

        val drm = "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\"\n#EXTINF:4,\nseg.ts\n#EXT-X-ENDLIST"
        val r3 = HlsParser.parse(drm, "https://example.com/master.m3u8")
        assertTrue(r3 is FlowResult.Success)
        assertTrue((r3 as FlowResult.Success).data.drmProtected)
    }

    @Test fun dashParser_parsesTracksAndDuration() {
        val mpd = """<?xml version="1.0" encoding="UTF-8"?>
<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT1M">
  <Period>
    <AdaptationSet contentType="video" mimeType="video/mp4">
      <Representation id="v1" bandwidth="2000000" width="1280" height="720" codecs="avc1.4d401f">
        <SegmentTemplate timescale="1000" duration="4000" initialization="init-v1.mp4" media="seg-v1-${'$'}Number${'$'}.m4s" startNumber="1"/>
      </Representation>
      <Representation id="v2" bandwidth="500000" width="640" height="360">
        <SegmentTemplate timescale="1000" duration="4000" initialization="init-v2.mp4" media="seg-v2-${'$'}Number${'$'}.m4s" startNumber="1"/>
      </Representation>
    </AdaptationSet>
    <AdaptationSet contentType="audio" mimeType="audio/mp4" lang="zh">
      <Representation id="a1" bandwidth="128000">
        <SegmentTemplate timescale="1000" duration="4000" initialization="init-a.mp4" media="seg-a-${'$'}Number${'$'}.m4s" startNumber="1"/>
      </Representation>
    </AdaptationSet>
  </Period>
</MPD>"""
        val r = DashParser.parse(mpd, "https://example.com/dash/manifest.mpd")
        assertTrue(r is FlowResult.Success)
        val m = (r as FlowResult.Success).data
        assertEquals(60000L, m.durationMs)
        assertEquals(2, m.videoTracks.size)
        assertEquals("v1", m.videoTracks[0].id)
        assertEquals(720, m.videoTracks[0].height)
        assertEquals(1, m.audioTracks.size)
        assertEquals("zh", m.audioTracks[0].language)
        assertEquals("https://example.com/dash/init-v1.mp4", m.videoTracks[0].initUrl)
        assertEquals(15, m.videoTracks[0].segmentUrls.size)
        assertEquals("https://example.com/dash/seg-v1-1.m4s", m.videoTracks[0].segmentUrls[0])
        assertEquals(60000L, DashParser.parseIsoDuration("PT1M"))
        assertEquals(3723000L, DashParser.parseIsoDuration("PT1H2M3S"))
    }

    @Test fun bandwidthLimiter_networkPolicyAndNoDeadlockForLargeChunk() = runBlocking {
        val limiter = BandwidthLimiter()
        limiter.setGlobalLimit(5000)
        limiter.setNetworkPolicy(wifiBytesPerSec = 0, cellularBytesPerSec = 1000)
        limiter.setCurrentNetwork(NetworkType.WIFI)
        assertEquals(5000L, limiter.effectiveGlobalLimit())
        limiter.setCurrentNetwork(NetworkType.CELLULAR)
        assertEquals(1000L, limiter.effectiveGlobalLimit())
        limiter.setCurrentNetwork(NetworkType.WIFI)
        assertEquals(5000L, limiter.effectiveGlobalLimit())
        limiter.setScheduleLimit(2000)
        assertEquals(2000L, limiter.effectiveGlobalLimit())
        limiter.setScheduleLimit(null)

        // 请求字节数大于每秒限速时也必须能在有限时间内完成（旧实现会无限等待）
        val fast = BandwidthLimiter()
        fast.setGlobalLimit(100_000)
        withTimeout(4_000) { fast.acquire("task", 120_000) }
    }

    @Test fun hlsParser_mediaSequenceAndMasterDrm() {
        val media = """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:100
            #EXT-X-TARGETDURATION:4
            #EXTINF:4.0,
            seg100.ts
            #EXTINF:4.0,
            seg101.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val r = HlsParser.parse(media, "https://example.com/v/index.m3u8")
        assertTrue(r is FlowResult.Success)
        val p = (r as FlowResult.Success).data
        assertEquals(100, p.mediaSequence)
        assertEquals(100, p.segments[0].index)
        assertEquals(101, p.segments[1].index)

        val master = """
            #EXTM3U
            #EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI="skd://drm"
            #EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=1280x720
            720p.m3u8
        """.trimIndent()
        val r2 = HlsParser.parse(master, "https://example.com/v/master.m3u8")
        assertTrue(r2 is FlowResult.Success)
        assertTrue((r2 as FlowResult.Success).data.drmProtected)
    }

    @Test fun requestDecorator_addsIdentityAndKeepsTaskHeaders() {
        val req = RequestDecorator.decorate(
            Request.Builder().url("https://example.com/file.bin").get(),
            "https://example.com/file.bin",
            mapOf("X-Test" to "v", "Accept-Encoding" to "identity"),
            referer = "https://example.com/page",
            cookie = "sid=1"
        ).build()
        assertEquals("identity", req.header("Accept-Encoding"))
        assertEquals("v", req.header("X-Test"))
        assertEquals("sid=1", req.header("Cookie"))
        assertEquals("https://example.com/page", req.header("Referer"))
    }

    @Test fun playableRange_contiguousPrefixOnly() {
        val chunks = listOf(
            ChunkEntity("t", 0, 0, 100, 100, 0, "DONE"),
            ChunkEntity("t", 1, 100, 200, 30, 0, "RUNNING"),
            ChunkEntity("t", 2, 200, 300, 100, 0, "DONE")
        )
        assertEquals(130L, PlayableRange.contiguousEnd(chunks))
    }

    @Test fun dashParser_marksDrmProtected() {
        val mpd = """<MPD mediaPresentationDuration="PT10S"><Period><AdaptationSet contentType="video" mimeType="video/mp4"><ContentProtection schemeIdUri="urn:uuid:edef8ba9"/><Representation id="v" bandwidth="1000"><SegmentTemplate duration="5" media="s${'$'}Number${'$'}.m4s" startNumber="1"/></Representation></AdaptationSet></Period></MPD>"""
        val r = DashParser.parse(mpd, "https://example.com/m.mpd")
        assertTrue(r is FlowResult.Success)
        assertTrue((r as FlowResult.Success).data.drmProtected)
    }
}
