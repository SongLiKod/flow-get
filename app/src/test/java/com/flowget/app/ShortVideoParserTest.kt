package com.flowget.app

import com.flowget.app.core.sniffer.AdapterRegistry
import com.flowget.app.core.sniffer.DoubaoAdapter
import com.flowget.app.core.sniffer.DoubaoNoWatermark
import com.flowget.app.core.sniffer.GenericPageAdapter
import com.flowget.app.core.sniffer.ShortVideoParser
import com.flowget.app.core.sniffer.WechatChannelsAdapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortVideoParserTest {
    @Test fun extractUrl_andShortVideoDetection_fromDouyinShareText() {
        val parser = ShortVideoParser()
        val shareText = "0.76 复制打开抖音，看看【小木3.0的作品】# 女人味穿搭 https://v.douyin.com/hepseJdEc84/ F@H.vF :9pm qRK:/ 11/13"
        assertEquals("https://v.douyin.com/hepseJdEc84/", parser.extractUrl(shareText))
        assertTrue(parser.isShortVideoShare(shareText))
        assertTrue(parser.isShortVideoShare("https://v.douyin.com/hepseJdEc84/"))
        assertFalse(parser.isShortVideoShare("https://example.com/video.mp4"))
    }

    @Test fun wechatChannelsLink_isDetectedAndExtractsShortId() {
        val parser = ShortVideoParser()
        val shortUrl = "https://weixin.qq.com/sph/AOYNxGVzXA"
        assertTrue(parser.isShortVideoShare(shortUrl))
        val adapter = AdapterRegistry.adapterFor(parser.extractHost(shortUrl))
        assertTrue(adapter is WechatChannelsAdapter)
        assertTrue(adapter!!.selfFetching)
        assertEquals("AOYNxGVzXA", WechatChannelsAdapter.extractShortId(shortUrl))
        assertEquals("AOYNxGVzXA", WechatChannelsAdapter.extractShortId("https://channels.weixin.qq.com/finder-preview/pages/sph?id=AOYNxGVzXA"))
        assertEquals(null, WechatChannelsAdapter.extractShortId("https://weixin.qq.com/"))
    }

    @Test fun doubaoShareLink_isDetectedAndExtractsShareParams() {
        val parser = ShortVideoParser()
        val url = "https://www.doubao.com/video-sharing?source_type=mobile&share_id=64983808304837634&video_id=v0d69cg10004dcn66lta0nc5mnl671eg"
        assertTrue(parser.isShortVideoShare(url))
        val adapter = AdapterRegistry.adapterFor(parser.extractHost(url))
        assertTrue(adapter is DoubaoAdapter)
        assertTrue(adapter!!.selfFetching)
        assertEquals("64983808304837634", DoubaoAdapter.queryParam(url, "share_id"))
        assertEquals("v0d69cg10004dcn66lta0nc5mnl671eg", DoubaoAdapter.queryParam(url, "video_id"))
        assertEquals("v1", DoubaoAdapter.queryParam("https://www.doubao.com/video-sharing?vid=v1", "vid"))
        assertEquals(null, DoubaoAdapter.queryParam(url, "missing"))
    }

    @Test fun videoApiDefaults_coverDoubaoAndWechatAndAreEditableEntries() {
        val defaults = com.flowget.app.core.api.ApiConfigRepository.videoDefaults()
        val ids = defaults.map { it.id }.toSet()
        assertTrue(ids.containsAll(setOf(
            "builtin_doubao_share", "builtin_doubao_video_model", "builtin_doubao_play_info",
            "builtin_doubao_no_watermark", "builtin_wechat_parse_api", "builtin_wechat_preview_api",
            "builtin_wechat_feed_api", "builtin_wechat_yuanbao"
        )))
        assertEquals(defaults.size, ids.size)
        assertTrue(defaults.all { it.builtin && it.enabled })
        assertTrue(defaults.filter { it.id.startsWith("builtin_doubao_") || it.id.startsWith("builtin_wechat_") }
            .all { it.endpointTemplate.startsWith("http") && it.bodyTemplate.isNotBlank() })
    }

    @Test fun doubaoNoWatermarkApiUrl_stripsForceParamsAndKeepsKeySeed() {
        val clean = DoubaoNoWatermark.buildCleanApiUrl(
            "https://vas-lf-x.snssdk.com/video/api?key_seed=abc&force_fids=1&logo_type=2&x=1"
        )
        assertNotNull(clean)
        assertTrue(clean!!.contains("key_seed=abc"))
        assertTrue(clean.contains("codec_type=1"))
        assertFalse(clean.contains("force_fids"))
        assertFalse(clean.contains("logo_type"))
        assertTrue(clean.contains("x=1"))
    }

    @Test fun douyinPage_unescapesJsonSlashesAndExtractsPlayUrl() = runBlocking {
        val html = """
            <html><head><title>#女人味穿搭 孔雀绿好好看呢 - 抖音</title></head>
            <body><script>window._ROUTER_DATA={"video":{"play_addr":{"uri":"v0300fg","url_list":["https:\u002F\u002Faweme.snssdk.com\u002Faweme\u002Fv1\u002Fplaywm\u002F?video_id=v0300fg&ratio=720p&line=0"]}}}</script></body></html>
        """.trimIndent()
        val adapter = GenericPageAdapter("douyin", "抖音", "1.2", listOf("douyin.com", "iesdouyin.com"))
        val result = adapter.parse("https://www.iesdouyin.com/share/video/7722487186632901455/", html)
        assertNotNull(result)
        val parsed = result!!
        assertEquals("抖音", parsed.platform)
        assertEquals("#女人味穿搭 孔雀绿好好看呢", parsed.title)
        assertEquals(2, parsed.qualities.size)
        assertEquals("https://aweme.snssdk.com/aweme/v1/play/?video_id=v0300fg&ratio=720p&line=0", parsed.qualities[0].url)
        assertEquals("mp4", parsed.qualities[0].format)
        assertTrue(parsed.qualities[0].label.contains("无水印"))
        assertEquals("https://aweme.snssdk.com/aweme/v1/playwm/?video_id=v0300fg&ratio=720p&line=0", parsed.qualities[1].url)
        assertTrue(parsed.qualities[1].label.contains("水印"))
        assertTrue(parsed.watermarkFree)
    }

    @Test fun douyinPage_doesNotTreatSharePageUrlAsVideoQuality() = runBlocking {
        val html = """
            <html><head><title>宝宝 #日常自拍分享 - 抖音</title></head>
            <body><script>window._ROUTER_DATA={"url":"https:\u002F\u002Fwww.iesdouyin.com\u002Fshare\u002Fvideo\u002F7723184702773194850\u002F?region=CN",
            "video":{"play_addr":{"uri":"v0d00fg","url_list":["https:\u002F\u002Faweme.snssdk.com\u002Faweme\u002Fv1\u002Fplaywm\u002F?video_id=v0d00fg&ratio=720p&line=0"]}}}</script></body></html>
        """.trimIndent()
        val adapter = GenericPageAdapter("douyin", "抖音", "1.2", listOf("douyin.com", "iesdouyin.com"))
        val parsed = adapter.parse("https://www.iesdouyin.com/share/video/7723184702773194850/", html)!!
        assertEquals(2, parsed.qualities.size)
        assertTrue(parsed.qualities.none { it.url.contains("/share/") })
        assertEquals("https://aweme.snssdk.com/aweme/v1/play/?video_id=v0d00fg&ratio=720p&line=0", parsed.qualities[0].url)
        assertEquals("https://aweme.snssdk.com/aweme/v1/playwm/?video_id=v0d00fg&ratio=720p&line=0", parsed.qualities[1].url)
    }

    @Test fun douyinImageNote_extractsImagesAndIgnoresAudioPlayAddr() = runBlocking {
        val html = """
            <html><head><title>图文作品 - 抖音</title></head>
            <body><script>window._ROUTER_DATA={"aweme_type":2,"video":{"play_addr":{"url_list":["https:\u002F\u002Faweme.snssdk.com\u002Faweme\u002Fv1\u002Fplaywm\u002F?video_id=https://lf26-music-east.douyinstatic.com/obj/ies-music-hj/123.mp3&ratio=720p&line=0"]}},
            "images":[{"uri":"abc","url_list":["https:\u002F\u002Fp5-sign.douyinpic.com\u002Fabc~q75.webp?x=1","https:\u002F\u002Fp5-sign.douyinpic.com\u002Fabc~q75.jpeg?x=1"],"download_url_list":["https:\u002F\u002Fp5-sign.douyinpic.com\u002Fabc-water.webp?x=1"]},{"uri":"def","url_list":["https:\u002F\u002Fp5-sign.douyinpic.com\u002Fdef~q75.webp?x=1"]}]}</script></body></html>
        """.trimIndent()
        val adapter = GenericPageAdapter("douyin", "抖音", "1.2", listOf("douyin.com", "iesdouyin.com"))
        val parsed = adapter.parse("https://www.iesdouyin.com/share/note/7723017622917525224/", html)!!
        assertTrue(parsed.qualities.isEmpty())
        assertEquals(2, parsed.images.size)
        assertEquals("https://p5-sign.douyinpic.com/abc~q75.jpeg?x=1", parsed.images[0])
        assertEquals("https://p5-sign.douyinpic.com/def~q75.webp?x=1", parsed.images[1])
        assertTrue(parsed.audioUrls.any { it.endsWith(".mp3") })
    }
}
