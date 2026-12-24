package com.flowget.app.core.common

import java.util.Locale

/** 字节、速率、时长与剩余时间格式化。 */
object Formatters {
    private val units = arrayOf("B", "KB", "MB", "GB", "TB")

    fun bytes(value: Long, decimals: Int = 1): String {
        if (value < 0) return "-"
        if (value < 1024) return "$value B"
        var v = value.toDouble()
        var i = 0
        while (v >= 1024 && i < units.lastIndex) {
            v /= 1024; i++
        }
        return String.format(Locale.US, "%.${decimals}f %s", v, units[i])
    }

    fun speed(bytesPerSec: Long): String = if (bytesPerSec <= 0) "0 B/s" else "${bytes(bytesPerSec)}/s"

    fun duration(ms: Long): String {
        if (ms <= 0) return "00:00"
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun eta(remainingBytes: Long, speed: Long): String {
        if (remainingBytes <= 0) return "0s"
        if (speed <= 0) return "--"
        val sec = remainingBytes / speed
        return when {
            sec < 60 -> "${sec}s"
            sec < 3600 -> "${sec / 60}m ${sec % 60}s"
            else -> "${sec / 3600}h ${(sec % 3600) / 60}m"
        }
    }

    fun percent(done: Long, total: Long): Int =
        if (total <= 0) 0 else ((done.toDouble() / total) * 100).toInt().coerceIn(0, 100)

    fun etaClock(ms: Long): String {
        val date = java.util.Date(ms)
        return java.text.SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(date)
    }
}
