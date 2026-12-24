package com.flowget.app.core.bt

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/** 轻量 bencode 解码器，同时保留顶层 info 字典原始字节用于 SHA-1 InfoHash 计算。 */
object Bencode {
    data class Decoded(val value: Any?, val infoSlice: ByteArray?, val infoStart: Int, val infoEnd: Int)

    fun decode(bytes: ByteArray): Decoded {
        val parser = Parser(bytes)
        val value = parser.parseValue()
        return Decoded(value, parser.infoSlice, parser.infoStart, parser.infoEnd)
    }

    fun encode(value: Any?): ByteArray {
        val out = ByteArrayOutputStream()
        write(value, out)
        return out.toByteArray()
    }

    @Suppress("UNCHECKED_CAST")
    private fun write(value: Any?, out: ByteArrayOutputStream) {
        when (value) {
            null -> out.write("0:".toByteArray())
            is Int -> write(value.toLong(), out)
            is Long -> { val s = "i${value}e"; out.write(s.toByteArray()) }
            is String -> { val b = value.toByteArray(StandardCharsets.UTF_8); out.write("${b.size}:".toByteArray()); out.write(b) }
            is ByteArray -> { out.write("${value.size}:".toByteArray()); out.write(value) }
            is List<*> -> { out.write('l'.code); value.forEach { write(it, out) }; out.write('e'.code) }
            is Map<*, *> -> {
                out.write('d'.code)
                val sorted = (value as Map<String, Any?>).toSortedMap()
                sorted.forEach { (k, v) -> write(k, out); write(v, out) }
                out.write('e'.code)
            }
            else -> write(value.toString(), out)
        }
    }

    private class Parser(private val bytes: ByteArray) {
        private var pos = 0
        var infoSlice: ByteArray? = null
        var infoStart = -1
        var infoEnd = -1

        fun parseValue(): Any? {
            if (pos >= bytes.size) throw IllegalArgumentException("bencode 数据为空")
            return when (bytes[pos].toInt().toChar()) {
                'i' -> parseInteger()
                'l' -> parseList()
                'd' -> parseDict()
                else -> parseString()
            }
        }

        private fun parseInteger(): Long {
            pos++ // i
            val start = pos
            while (pos < bytes.size && bytes[pos].toInt().toChar() != 'e') pos++
            val text = String(bytes, start, pos - start, StandardCharsets.US_ASCII)
            if (pos >= bytes.size) throw IllegalArgumentException("整数未闭合")
            pos++ // e
            return text.toLongOrNull() ?: throw IllegalArgumentException("非法整数: $text")
        }

        private fun parseString(): ByteArray {
            val start = pos
            while (pos < bytes.size && bytes[pos].toInt().toChar() != ':') pos++
            if (pos >= bytes.size) throw IllegalArgumentException("字符串缺少冒号")
            val len = String(bytes, start, pos - start, StandardCharsets.US_ASCII).toIntOrNull()
                ?: throw IllegalArgumentException("非法字符串长度")
            pos++ // :
            if (len < 0 || pos + len > bytes.size) throw IllegalArgumentException("字符串越界")
            val result = bytes.copyOfRange(pos, pos + len)
            pos += len
            return result
        }

        private fun parseList(): List<Any?> {
            pos++ // l
            val list = mutableListOf<Any?>()
            while (pos < bytes.size && bytes[pos].toInt().toChar() != 'e') list.add(parseValue())
            if (pos >= bytes.size) throw IllegalArgumentException("列表未闭合")
            pos++ // e
            return list
        }

        private fun parseDict(): Map<String, Any?> {
            pos++ // d
            val map = LinkedHashMap<String, Any?>()
            while (pos < bytes.size && bytes[pos].toInt().toChar() != 'e') {
                val key = String(parseString(), StandardCharsets.UTF_8)
                val valueStart = pos
                val value = parseValue()
                if (key == "info" && pos <= bytes.size && !isNestedInfo()) {
                    infoStart = valueStart
                    infoEnd = pos
                    infoSlice = bytes.copyOfRange(valueStart, pos)
                }
                map[key] = value
            }
            if (pos >= bytes.size) throw IllegalArgumentException("字典未闭合")
            pos++ // e
            return map
        }

        // 只有最顶层字典的 info 才会在解析第一层时被捕获；嵌套字典里的 info 不覆盖。
        private fun isNestedInfo(): Boolean = infoSlice != null
    }

    fun Any?.asDict(): Map<String, Any?> = (this as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value } ?: emptyMap()
    @Suppress("UNCHECKED_CAST")
    fun Any?.asList(): List<Any?> = this as? List<Any?> ?: emptyList()
    fun Any?.asString(): String = when (this) {
        is ByteArray -> String(this, StandardCharsets.UTF_8)
        is String -> this
        else -> ""
    }
    fun Any?.asLong(default: Long = 0): Long = (this as? Long) ?: (this as? Number)?.toLong() ?: default
    fun Any?.asBytes(): ByteArray = when (this) {
        is ByteArray -> this
        is String -> this.toByteArray(StandardCharsets.UTF_8)
        else -> ByteArray(0)
    }
}
