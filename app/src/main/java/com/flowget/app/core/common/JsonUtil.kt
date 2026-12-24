package com.flowget.app.core.common

import org.json.JSONArray
import org.json.JSONObject

object HeadersJson {
    fun encode(headers: Map<String, String>): String {
        val obj = JSONObject()
        headers.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    fun decode(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            val map = mutableMapOf<String, String>()
            obj.keys().forEach { k -> map[k] = obj.optString(k) }
            map
        } catch (_: Throwable) { emptyMap() }
    }

    fun encodeList(list: List<String>): String = JSONArray(list).toString()

    fun decodeList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        } catch (_: Throwable) { emptyList() }
    }

    fun parseObject(json: String?): JSONObject? = try { if (json.isNullOrBlank()) null else JSONObject(json) } catch (_: Throwable) { null }
}
