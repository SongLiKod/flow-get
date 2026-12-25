package com.flowget.app

import com.flowget.app.core.search.CloudResourceExtractor
import com.flowget.app.core.search.ResultType
import com.flowget.app.core.search.SearchTestHooks
import com.flowget.app.core.search.SoSearchParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchChannelsTest {
    @Test fun soParser_readsRealUrlAndSnippet() {
        val html = """
            <ul>
              <li class="res-list">
                <h3 class="res-title"><a href="https://www.so.com/link?m=abc" data-mdurl="https://example.com/share/123">《流浪地球》百度云资源</a></h3>
                <p class="res-desc">链接:https://pan.baidu.com/s/1Z6Kc_tdNcY13tvqvL2wCYg?pwd=c8xy 提取码:c8xy</p>
              </li>
              <li class="res-list">
                <h3><a data-mdurl="https://example.org/page">流浪地球 蓝光资源</a></h3>
                <span data-result-summary>网盘资源汇总，持续更新</span>
              </li>
            </ul>
        """.trimIndent()
        val hits = SoSearchParser.parse(html)
        assertEquals(2, hits.size)
        assertEquals("https://example.com/share/123", hits[0].href)
        assertTrue(hits[0].snippet.contains("pan.baidu.com/s/1Z6Kc_tdNcY13tvqvL2wCYg"))
        assertEquals("https://example.org/page", hits[1].href)
        assertTrue(hits[1].snippet.contains("网盘资源汇总"))
    }

    @Test fun cloudExtractor_extractsMultipleProvidersAndCodes() {
        val text = "链接：https://pan.baidu.com/s/1Z6Kc_tdNcY13tvqvL2wCYg?pwd=c8xy 提取码:c8xy " +
            "夸克：https://pan.quark.cn/s/abcdef123456 提取码：ab12 " +
            "蓝奏：https://example.lanzouj.com/iabcdefg 密码 9988"
        val items = CloudResourceExtractor.extract(text, "流浪地球 4K 资源合集", "内置网盘检索", "https://example.com/page", "流浪地球")
        assertEquals(3, items.size)
        assertTrue(items.all { it.type == ResultType.CLOUD })
        assertEquals("百度网盘", items[0].cloudProvider)
        assertEquals("c8xy", items[0].extractCode)
        assertFalse(items[0].requiresExtractCode)
        assertEquals("https://pan.baidu.com/s/1Z6Kc_tdNcY13tvqvL2wCYg", items[0].entry)
        assertEquals("夸克网盘", items[1].cloudProvider)
        assertEquals("ab12", items[1].extractCode)
        assertEquals("蓝奏云", items[2].cloudProvider)
        assertEquals("9988", items[2].extractCode)
    }

    @Test fun cloudExtractor_marksMissingCodeAsRequired() {
        val items = CloudResourceExtractor.extract(
            "资源地址 https://pan.baidu.com/s/1abcdefghijklmnopqrstuv 请及时保存",
            "资料备份", "内置网盘检索", null, "资料"
        )
        assertEquals(1, items.size)
        assertTrue(items[0].requiresExtractCode)
        assertEquals(null, items[0].extractCode)
    }

    @Test fun englishAliasExtractor_resolvesChineseTitleForBtIndex() {
        val html = """
            <li class="res-list">
              <h3><a data-mdurl="https://example.com/en">为什么《流浪地球》英文是The Wandering Earth?_wander</a></h3>
              <p class="res-desc">流浪地球英文名是The Wandering Earth。改编自刘慈欣同名小说。</p>
            </li>
        """.trimIndent()
        val aliases = SearchTestHooks.extractEnglishAliases(html)
        assertTrue(aliases.contains("The Wandering Earth"))
    }

    @Test fun searchTokens_matchCodeAcrossSeparators() {
        val tokens = com.flowget.app.core.search.SearchTokens.tokens("GVG-545")
        assertEquals(listOf("gvg", "545"), tokens)
        assertTrue(com.flowget.app.core.search.SearchTokens.matches("GVG-545", "GVG.545.1080p.WEB-DL"))
        assertTrue(com.flowget.app.core.search.SearchTokens.matches("gvg-545", "gvg 545 mp4"))
        assertTrue(com.flowget.app.core.search.SearchTokens.matches("GVG-545", "[GVG-545] title"))
        assertFalse(com.flowget.app.core.search.SearchTokens.matches("GVG-545", "GVG-5450 unrelated"))
    }

    @Test fun bingRssParser_readsItems() {
        val xml = "<rss><channel><item><title>GVG-545 sample</title><link>https://example.com/a</link><description>magnet result</description></item></channel></rss>"
        val hits = com.flowget.app.core.search.BingRssParser.parse(xml)
        assertEquals(1, hits.size)
        assertEquals("https://example.com/a", hits[0].href)
        assertTrue(hits[0].title.contains("GVG-545"))
        assertTrue(hits[0].snippet.contains("magnet"))
    }

    @Test fun builtinSources_areDistinctChannels() {
        val web = com.flowget.app.core.search.BuiltinWebSearchSource("bing", "test")
        val netdisk = com.flowget.app.core.search.BuiltinNetdiskSearchSource("test")
        val bt = com.flowget.app.core.search.BuiltinBtIndexSource("test")
        assertEquals("内置全网搜索", web.name)
        assertEquals("内置网盘检索", netdisk.name)
        assertEquals("公开 BT 索引", bt.name)
        assertEquals("builtin_web_search", web.id)
        assertEquals("builtin_netdisk_search", netdisk.id)
        assertEquals(web.id, com.flowget.app.core.search.BuiltinSourceCatalog.web.id)
    }

    @Test fun builtinCatalog_listsManageableBtChannels() {
        val catalog = com.flowget.app.core.search.BuiltinSourceCatalog
        val ids = catalog.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(catalog.btIds.containsAll(setOf("bt_btdig", "bt_bt4g", "bt_torrentkitty", "bt_sukebei", "bt_nyaa", "bt_javdb", "bt_apibay", "bt_torrentscsv", "bt_webscan")))
        assertTrue(catalog.btProviders.size >= 8)
        assertTrue(catalog.btProviders.all { it.type.name == "BT" && it.description.isNotBlank() })
    }

    @Test fun nyaaRssParser_extractsInfoHashAndNyaaFields() {
        val xml = """
            <rss xmlns:nyaa="https://nyaa.si/xmlns/nyaa"><channel><item>
              <title>GVG-545 1080p</title>
              <link>https://sukebei.nyaa.si/view/123456</link>
              <guid isPermaLink="true">https://sukebei.nyaa.si/view/123456</guid>
              <pubDate>Thu, 25 Dec 2026 08:00:00 +0000</pubDate>
              <nyaa:seeders>12</nyaa:seeders>
              <nyaa:leechers>3</nyaa:leechers>
              <nyaa:infoHash>0123456789abcdef0123456789abcdef01234567</nyaa:infoHash>
              <nyaa:size>1.5 GiB</nyaa:size>
            </item></channel></rss>
        """.trimIndent()
        val entries = com.flowget.app.core.search.NyaaRssParser.parse(xml)
        assertEquals(1, entries.size)
        assertEquals("0123456789abcdef0123456789abcdef01234567", entries[0].infoHash)
        assertEquals(12, entries[0].seeders)
        assertEquals(3, entries[0].leechers)
        assertEquals((1.5 * 1024 * 1024 * 1024).toLong(), entries[0].size)
        assertTrue(entries[0].title.contains("GVG-545"))
        assertTrue(entries[0].link.startsWith("https://sukebei.nyaa.si/"))
    }
}
