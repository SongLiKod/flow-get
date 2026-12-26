package com.flowget.app.feature.browser

import android.content.Context
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/** 浏览器标签会话：脱离 Compose 生命周期并落盘，切页/重建后恢复标签与页面地址。 */
class BrowserUiSessionState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val tabs = mutableStateListOf<BrowserTab>()
    val currentTabId = mutableLongStateOf(1L)
    val nextTabId = mutableLongStateOf(2L)

    init {
        load()
    }

    fun ensureInitial(customHome: String, incognito: Boolean) {
        if (tabs.isNotEmpty()) return
        tabs.add(BrowserTab(id = 1L, url = customHome, incognito = incognito))
        currentTabId.longValue = 1L
        nextTabId.longValue = 2L
    }

    fun persist() {
        try {
            val o = JSONObject()
            o.put("currentTabId", currentTabId.longValue)
            o.put("nextTabId", nextTabId.longValue)
            val arr = JSONArray()
            tabs.forEach { tab ->
                arr.put(JSONObject().apply {
                    put("id", tab.id)
                    put("title", tab.title)
                    put("url", tab.url)
                    put("incognito", tab.incognito)
                })
            }
            o.put("tabs", arr)
            prefs.edit().putString(KEY, o.toString()).apply()
        } catch (_: Throwable) { }
    }

    private fun load() {
        try {
            val raw = prefs.getString(KEY, null) ?: return
            val o = JSONObject(raw)
            val arr = o.optJSONArray("tabs") ?: return
            val loaded = mutableListOf<BrowserTab>()
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                loaded.add(
                    BrowserTab(
                        id = t.optLong("id", i + 1L),
                        title = t.optString("title", "新标签页"),
                        url = t.optString("url", ""),
                        incognito = t.optBoolean("incognito", false)
                    )
                )
            }
            if (loaded.isNotEmpty()) {
                tabs.addAll(loaded)
                currentTabId.longValue = o.optLong("currentTabId", loaded.first().id)
                nextTabId.longValue = o.optLong("nextTabId", (loaded.maxOf { it.id }) + 1L)
            }
        } catch (_: Throwable) { }
    }

    private companion object {
        const val PREFS = "flowget_ui_session"
        const val KEY = "browser_session"
    }
}
