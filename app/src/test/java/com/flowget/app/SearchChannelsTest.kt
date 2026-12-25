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

    @Test fun builtinSources_areDistinctChannels() {
        val web = com.flowget.app.core.search.BuiltinWebSearchSource("bing", "test")
        val netdisk = com.flowget.app.core.search.BuiltinNetdiskSearchSource("test")
        val bt = com.flowget.app.core.search.BuiltinBtIndexSource("test")
        assertEquals("内置全网搜索", web.name)
        assertEquals("内置网盘检索", netdisk.name)
        assertEquals("公开 BT 索引", bt.name)
    }
}
