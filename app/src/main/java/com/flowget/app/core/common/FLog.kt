package com.flowget.app.core.common

import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 日志门面：分级、分模块 tag、Debug 落文件、Release 仅保留 W/E，脱敏后写入。 */
object FLog {
    private const val MAX_BYTES = 5L * 1024 * 1024
    private const val MAX_FILES = 3
    var debugEnabled: Boolean = true
    var logDir: File? = null

    fun v(tag: String, msg: String) { if (debugEnabled) write("V", tag, msg) }
    fun d(tag: String, msg: String) { if (debugEnabled) write("D", tag, msg) }
    fun i(tag: String, msg: String) { write("I", tag, Redactor.redactText(msg)) }
    fun w(tag: String, msg: String, t: Throwable? = null) { write("W", tag, Redactor.redactText(msg) + (t?.let { " ${it.javaClass.simpleName}:${it.message}" } ?: "")) }
    fun e(tag: String, msg: String, t: Throwable? = null) { write("E", tag, Redactor.redactText(msg) + (t?.let { " ${it.javaClass.simpleName}:${it.message}" } ?: "")) }

    private fun write(level: String, tag: String, msg: String) {
        val line = "[$level][$tag] $msg"
        try {
            when (level) {
                "V" -> Log.v(tag, msg)
                "D" -> Log.d(tag, msg)
                "I" -> Log.i(tag, msg)
                "W" -> Log.w(tag, msg)
                else -> Log.e(tag, msg)
            }
        } catch (_: Throwable) { }
        val dir = logDir ?: return
        try {
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "flowget.log")
            if (file.exists() && file.length() > MAX_BYTES) roll(dir, file)
            file.appendText("${SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())} $line\n")
        } catch (_: Throwable) { }
    }

    private fun roll(dir: File, current: File) {
        for (i in MAX_FILES - 1 downTo 1) {
            val src = File(dir, if (i == 1) "flowget.log" else "flowget.$i.log")
            val dst = File(dir, "flowget.${i + 1}.log")
            if (src.exists()) { dst.delete(); src.renameTo(dst) }
        }
        current.delete()
    }

    fun clearLogs() {
        logDir?.listFiles()?.forEach { it.delete() }
    }
}
