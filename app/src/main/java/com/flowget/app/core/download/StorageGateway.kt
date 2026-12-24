package com.flowget.app.core.download

import android.content.Context
import android.os.Environment
import android.os.StatFs
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FlowResult
import java.io.File

/** 存储与权限：默认下载目录、按类型分目录、剩余空间预检、同名加序号。 */
class StorageGateway(private val context: Context) {
    fun defaultDir(): File {
        val ext = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(ext ?: File(context.filesDir, "downloads"), "Flowget")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun tasksDir(): File = File(context.filesDir, "tasks").apply { if (!exists()) mkdirs() }

    fun taskTempDir(taskId: String): File = File(tasksDir(), taskId).apply { if (!exists()) mkdirs() }

    fun vaultDir(): File = File(context.filesDir, "vault").apply { if (!exists()) mkdirs() }

    fun resolveDir(dir: String?, mime: String?, saveByType: Boolean): File {
        val base = if (dir.isNullOrBlank()) defaultDir() else File(dir)
        val target = if (saveByType) File(base, typeFolder(mime)) else base
        if (!target.exists()) target.mkdirs()
        if (!target.canWrite()) {
            val fallback = defaultDir()
            if (!fallback.exists()) fallback.mkdirs()
            return fallback
        }
        return target
    }

    fun typeFolder(mime: String?): String = when {
        mime == null -> "Other"
        mime.startsWith("video/") -> "Video"
        mime.startsWith("audio/") -> "Audio"
        mime.startsWith("image/") -> "Image"
        mime.startsWith("text/") || mime.contains("pdf") || mime.contains("word") || mime.contains("excel") -> "Document"
        mime.contains("zip") || mime.contains("rar") || mime.contains("7z") || mime.contains("tar") || mime.contains("gzip") -> "Archive"
        mime.contains("android.package") -> "Apps"
        else -> "Other"
    }

    fun checkSpace(dir: File, needed: Long): FlowResult<Unit> {
        if (needed <= 0) return FlowResult.Success(Unit)
        return try {
            val stat = StatFs(dir.absolutePath)
            val available = stat.availableBytes
            if (available < needed + 16L * 1024 * 1024) FlowResult.Failure(ErrorCode.ENG_NO_SPACE, "需要 ${needed / 1024 / 1024}MB，可用 ${available / 1024 / 1024}MB")
            else FlowResult.Success(Unit)
        } catch (_: Throwable) { FlowResult.Success(Unit) }
    }

    fun uniqueFile(dir: File, name: String, policy: String = "RENAME"): File {
        val safeName = sanitize(name)
        val first = File(dir, safeName)
        if (!first.exists() || policy == "OVERWRITE") return first
        val dot = safeName.lastIndexOf('.')
        val base = if (dot > 0) safeName.substring(0, dot) else safeName
        val ext = if (dot > 0) safeName.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = File(dir, "$base ($i)$ext")
            if (!candidate.exists()) return candidate
            i++
        }
    }

    fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_").trim().trim('.')
        return if (cleaned.isBlank()) "download_${System.currentTimeMillis()}" else cleaned.take(180)
    }
}
