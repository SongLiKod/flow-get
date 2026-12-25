package com.flowget.app

import com.flowget.app.core.api.ApiHttp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiConfigRenderTest {
    @Test fun render_encodesVariablesAndSupportsRaw() {
        val url = ApiHttp.render(
            "https://api.example.com/parse?url={url}&code={code}&raw={url_raw}",
            mapOf("url" to "https://v.douyin.com/a b/", "code" to "x+y")
        )
        assertTrue(url.contains("url=https%3A%2F%2Fv.douyin.com%2Fa+b%2F"))
        assertTrue(url.contains("code=x%2By"))
        assertTrue(url.contains("raw=https://v.douyin.com/a b/"))
    }

    @Test fun render_keepsNumericPlaceholdersForPaging() {
        val url = ApiHttp.render(
            "https://example.org/search?q={query}&page={page}",
            mapOf("query" to "流浪地球", "page" to "2")
        )
        assertTrue(url.contains("page=2"))
        assertEquals(1, Regex("page=2").findAll(url).count())
    }
}
