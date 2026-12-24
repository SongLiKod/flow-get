package com.flowget.app.core.file

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import androidx.core.content.FileProvider
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.media.MediaCategory
import com.flowget.app.core.media.MediaTypeResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** 打开与分享：FileProvider 授权 URI，系统「打开方式」与分享面板。 */
object FileOpener {
    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun open(context: Context, file: File, mime: String? = null): Boolean {
        return try {
            val uri = uriFor(context, file)
            val type = mime ?: mimeFromName(file.name)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, type)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            FLog.w("FILE", "open failed: ${t.message}")
            false
        }
    }

    fun share(context: Context, file: File): Boolean {
        return try {
            val uri = uriFor(context, file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeFromName(file.name)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "分享文件").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (t: Throwable) { FLog.w("FILE", "share failed: ${t.message}"); false }
    }

    fun mimeFromName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "ts" -> "video/mp2t"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "pdf" -> "application/pdf"
        "txt", "md" -> "text/plain"
        "apk" -> "application/vnd.android.package-archive"
        "zip" -> "application/zip"
        "rar" -> "application/x-rar-compressed"
        "7z" -> "application/x-7z-compressed"
        else -> "*/*"
    }
}

data class StorageStats(
    val totalBytes: Long = 0,
    val availableBytes: Long = 0,
    val cacheBytes: Long = 0,
    val tempBytes: Long = 0,
    val fileCount: Int = 0,
    val byCategory: Map<String, Long> = emptyMap()
)

/** 存储统计：按类型统计占用、可用空间、缓存与临时分片体积。 */
object StorageStatsCalculator {
    suspend fun calculate(context: Context, downloadDir: File): StorageStats = withContext(Dispatchers.IO) {
        val byCat = mutableMapOf<String, Long>()
        var total = 0L
        var count = 0
        try {
            downloadDir.walkTopDown().filter { it.isFile }.forEach { f ->
                val size = f.length()
                total += size
                count++
                val cat = MediaTypeResolver.resolve(f).name
                byCat[cat] = (byCat[cat] ?: 0L) + size
            }
        } catch (_: Throwable) { }
        val cache = try { context.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } } catch (_: Throwable) { 0L }
        val temp = try {
            val tasksDir = File(context.filesDir, "tasks")
            tasksDir.walkTopDown().filter { it.isFile && (it.name == "data.part" || it.name.endsWith(".tmp")) }.sumOf { it.length() }
        } catch (_: Throwable) { 0L }
        val available = try { StatFs(downloadDir.absolutePath).availableBytes } catch (_: Throwable) { 0L }
        StorageStats(total, available, cache, temp, count, byCat)
    }
}

data class CleanResult(val freedBytes: Long, val deletedParts: Int, val deletedCacheFiles: Int)

/** 清理工具：清理未完成任务残留分片、缓存；白名单保护已完成文件。 */
object Cleaner {
    suspend fun clean(context: Context, activeTaskIds: Set<String>, tempTaskDirs: List<File>, cleanCache: Boolean = true): CleanResult = withContext(Dispatchers.IO) {
        var freed = 0L
        var parts = 0
        var caches = 0
        tempTaskDirs.forEach { dir ->
            val id = dir.name
            if (id in activeTaskIds) return@forEach
            try {
                if (dir.exists()) {
                    val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    dir.deleteRecursively()
                    freed += size
                    parts++
                }
            } catch (_: Throwable) { }
        }
        if (cleanCache) {
            try {
                context.cacheDir.listFiles()?.forEach { f ->
                    val size = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    if (f.deleteRecursively()) { freed += size; caches++ }
                }
            } catch (_: Throwable) { }
        }
        CleanResult(freed, parts, caches)
    }
}

/** 哈希与去重：MD5/SHA-1/SHA-256 流式计算；按大小+哈希识别重复。 */
object HashUtil {
    data class HashResult(val algo: String, val hex: String, val size: Long, val elapsedMs: Long)

    suspend fun compute(file: File, algo: String = "SHA-256", onProgress: (suspend (Long) -> Unit)? = null): HashResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val md = MessageDigest.getInstance(normalize(algo))
        val total = file.length()
        var done = 0L
        var lastReport = 0L
        file.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                done += n
                if (onProgress != null && done - lastReport >= 1024 * 1024) {
                    lastReport = done
                    onProgress(done)
                }
            }
        }
        if (onProgress != null) onProgress(total)
        val hex = md.digest().joinToString("") { "%02x".format(it) }
        HashResult(algo.uppercase(), hex, total, System.currentTimeMillis() - start)
    }

    fun normalize(algo: String): String = when (algo.uppercase().replace("_", "-")) {
        "MD5" -> "MD5"
        "SHA1", "SHA-1" -> "SHA-1"
        "SHA256", "SHA-256" -> "SHA-256"
        "SHA512", "SHA-512" -> "SHA-512"
        else -> "SHA-256"
    }

    fun verify(file: File, expected: String, algo: String): Boolean {
        return try {
            val md = MessageDigest.getInstance(normalize(algo))
            file.inputStream().use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            hex.equals(expected.trim(), ignoreCase = true)
        } catch (_: Throwable) { false }
    }
}

object Deduper {
    data class DuplicateGroup(val size: Long, val hash: String, val files: List<File>) {
        val wastedBytes: Long get() = size * (files.size - 1).coerceAtLeast(0)
    }

    suspend fun findDuplicates(dirs: List<File>, onProgress: (suspend (Int, Int) -> Unit)? = null): List<DuplicateGroup> = withContext(Dispatchers.IO) {
        val files = dirs.filter { it.exists() }.flatMap { dir ->
            try { dir.walkTopDown().filter { it.isFile && it.length() > 0 }.toList() } catch (_: Throwable) { emptyList() }
        }.distinctBy { it.absolutePath }
        val bySize = files.groupBy { it.length() }.filterValues { it.size > 1 }
        val result = mutableListOf<DuplicateGroup>()
        val candidates = bySize.values.flatten()
        var idx = 0
        val hashMap = mutableMapOf<String, MutableList<File>>()
        for (f in candidates) {
            idx++
            if (onProgress != null && idx % 5 == 0) onProgress(idx, candidates.size)
            try {
                val hash = HashUtil.compute(f, "SHA-256").hex
                hashMap.getOrPut("${f.length()}_$hash") { mutableListOf() }.add(f)
            } catch (_: Throwable) { }
        }
        hashMap.filterValues { it.size > 1 }.forEach { (key, list) ->
            result.add(DuplicateGroup(list.first().length(), key.substringAfter('_'), list))
        }
        result.sortedByDescending { it.wastedBytes }
    }
}
