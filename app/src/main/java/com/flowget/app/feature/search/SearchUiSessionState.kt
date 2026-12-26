package com.flowget.app.feature.search

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.flowget.app.core.bt.BtLinkStatus
import com.flowget.app.core.search.ResultType
import com.flowget.app.core.search.SearchItem
import com.flowget.app.core.search.SearchResponse
import org.json.JSONArray
import org.json.JSONObject

/** 搜索页会话状态：脱离 Compose 生命周期并落盘，切页/重建 Activity 后仍可恢复搜索结果。 */
class SearchUiSessionState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val subtab = mutableIntStateOf(0)
    val query = mutableStateOf("")
    val response = mutableStateOf<SearchResponse?>(null)
    val error = mutableStateOf<String?>(null)
    val typeFilter = mutableStateOf<Set<ResultType>>(emptySet())
    val fileType = mutableStateOf("ALL")
    val sizePreset = mutableStateOf("ANY")
    val timePreset = mutableIntStateOf(0)
    val sortBy = mutableStateOf("RELEVANCE")
    val showFilters = mutableStateOf(false)
    val deepSearch = mutableStateOf(true)
    val lastDeepSearch = mutableStateOf(true)
    val btChecks = mutableStateOf<Map<String, BtLinkStatus>>(emptyMap())
    val validatingAllBt = mutableStateOf(false)
    val searching = mutableStateOf(false)

    init {
        load()
    }

    fun persist() {
        try {
            val o = JSONObject()
            o.put("subtab", subtab.intValue)
            o.put("query", query.value)
            o.put("error", error.value ?: "")
            o.put("fileType", fileType.value)
            o.put("sizePreset", sizePreset.value)
            o.put("timePreset", timePreset.intValue)
            o.put("sortBy", sortBy.value)
            o.put("showFilters", showFilters.value)
            o.put("deepSearch", deepSearch.value)
            o.put("lastDeepSearch", lastDeepSearch.value)
            val filters = JSONArray()
            typeFilter.value.forEach { filters.put(it.name) }
            o.put("typeFilter", filters)
            response.value?.let { o.put("response", encodeResponse(it)) }
            prefs.edit().putString(KEY, o.toString()).apply()
        } catch (_: Throwable) { }
    }

    private fun load() {
        try {
            val raw = prefs.getString(KEY, null) ?: return
            val o = JSONObject(raw)
            subtab.intValue = o.optInt("subtab", 0)
            query.value = o.optString("query", "")
            error.value = o.optString("error", "").takeIf { it.isNotBlank() }
            fileType.value = o.optString("fileType", "ALL")
            sizePreset.value = o.optString("sizePreset", "ANY")
            timePreset.intValue = o.optInt("timePreset", 0)
            sortBy.value = o.optString("sortBy", "RELEVANCE")
            showFilters.value = o.optBoolean("showFilters", false)
            deepSearch.value = o.optBoolean("deepSearch", true)
            lastDeepSearch.value = o.optBoolean("lastDeepSearch", true)
            val filters = o.optJSONArray("typeFilter")
            if (filters != null) {
                val set = mutableSetOf<ResultType>()
                for (i in 0 until filters.length()) {
                    try { set.add(ResultType.valueOf(filters.optString(i))) } catch (_: Throwable) { }
                }
                typeFilter.value = set
            }
            o.optJSONObject("response")?.let { response.value = decodeResponse(it) }
        } catch (_: Throwable) { }
    }

    private fun encodeResponse(resp: SearchResponse): JSONObject {
        val o = JSONObject()
        o.put("elapsedMs", resp.elapsedMs)
        val items = JSONArray()
        resp.items.forEach { item -> items.put(encodeItem(item)) }
        o.put("items", items)
        o.put("errors", JSONObject(resp.errors as Map<*, *>))
        o.put("notes", JSONObject(resp.notes as Map<*, *>))
        return o
    }

    private fun encodeItem(item: SearchItem): JSONObject = JSONObject().apply {
        put("type", item.type.name)
        put("title", item.title)
        put("size", item.size)
        put("seeds", item.seeds)
        put("leechers", item.leechers)
        put("time", item.time)
        put("source", item.source)
        put("entry", item.entry)
        put("sourceName", item.sourceName)
        put("infoHash", item.infoHash ?: JSONObject.NULL)
        put("extractCode", item.extractCode ?: JSONObject.NULL)
        put("cloudProvider", item.cloudProvider ?: JSONObject.NULL)
        put("requiresExtractCode", item.requiresExtractCode)
        put("accessRestricted", item.accessRestricted)
        put("detailPage", item.detailPage ?: JSONObject.NULL)
        put("relevance", item.relevance)
        put("fileType", item.fileType)
        put("snippet", item.snippet)
    }

    private fun decodeResponse(o: JSONObject): SearchResponse {
        val items = mutableListOf<SearchItem>()
        val arr = o.optJSONArray("items") ?: JSONArray()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { items.add(decodeItem(it)) }
        }
        return SearchResponse(
            items = items,
            errors = decodeMap(o.optJSONObject("errors")),
            elapsedMs = o.optLong("elapsedMs", 0L),
            notes = decodeMap(o.optJSONObject("notes"))
        )
    }

    private fun decodeItem(o: JSONObject): SearchItem = SearchItem(
        type = try { ResultType.valueOf(o.optString("type")) } catch (_: Throwable) { ResultType.WEB },
        title = o.optString("title"),
        size = o.optLong("size"),
        seeds = o.optInt("seeds"),
        leechers = o.optInt("leechers"),
        time = o.optLong("time"),
        source = o.optString("source"),
        entry = o.optString("entry"),
        sourceName = o.optString("sourceName"),
        infoHash = o.nullableString("infoHash"),
        extractCode = o.nullableString("extractCode"),
        cloudProvider = o.nullableString("cloudProvider"),
        requiresExtractCode = o.optBoolean("requiresExtractCode"),
        accessRestricted = o.optBoolean("accessRestricted"),
        detailPage = o.nullableString("detailPage"),
        relevance = o.optDouble("relevance", 0.0),
        fileType = o.optString("fileType"),
        snippet = o.optString("snippet")
    )

    private fun decodeMap(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        val out = linkedMapOf<String, String>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = o.optString(k)
        }
        return out
    }

    private fun JSONObject.nullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key)
    }

    private companion object {
        const val PREFS = "flowget_ui_session"
        const val KEY = "search_session"
    }
}
