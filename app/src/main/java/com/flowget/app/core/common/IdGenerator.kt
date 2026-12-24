package com.flowget.app.core.common

import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** 时间有序 ID 生成（ULID 风格）。 */
object IdGenerator {
    private val counter = AtomicLong(0)
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun newId(): String {
        val time = System.currentTimeMillis()
        val sb = StringBuilder(26)
        var t = time
        val timeChars = CharArray(10)
        for (i in 9 downTo 0) { timeChars[i] = ALPHABET[(t % 32).toInt()]; t /= 32 }
        sb.append(timeChars)
        val rand = UUID.randomUUID().mostSignificantBits xor (counter.incrementAndGet() * 0x9E3779B97F4A7C15uL.toLong())
        var r = rand
        for (i in 0 until 16) { sb.append(ALPHABET[(r and 31).toInt().let { if (it < 0) -it else it } % 32]); r = r ushr 5 }
        return sb.toString()
    }
}
