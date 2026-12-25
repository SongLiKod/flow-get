package com.flowget.app

import com.flowget.app.core.bt.TorrentParser
import com.flowget.app.core.common.FlowResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BtLinkFormatTest {
    @Test fun parseMagnet_validatesHexInfoHash() {
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=GVG-545&tr=udp%3A%2F%2Ftracker.example%3A1337%2Fannounce"
        val res = TorrentParser.parseMagnet(magnet)
        assertTrue(res is FlowResult.Success)
        val info = (res as FlowResult.Success).data
        assertEquals("0123456789abcdef0123456789abcdef01234567", info.infoHash)
        assertEquals("GVG-545", info.displayName)
        assertEquals(1, info.trackers.size)
    }

    @Test fun parseMagnet_rejectsInvalidHashOrScheme() {
        assertTrue(TorrentParser.parseMagnet("https://example.org/a.mp4") is FlowResult.Failure)
        assertTrue(TorrentParser.parseMagnet("magnet:?xt=urn:btih:not-a-hash") is FlowResult.Failure)
    }
}
