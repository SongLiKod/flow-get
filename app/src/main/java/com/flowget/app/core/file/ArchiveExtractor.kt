package com.flowget.app.core.file

import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.github.junrar.Archive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.FileOutputStream

data class ExtractProgress(val doneBytes: Long, val totalBytes: Long, val currentName: String = "")

/** 压缩包解压：ZIP（含加密/分卷）、7Z、RAR 与分卷合并；路径穿越（Zip Slip）防护。 */
object ArchiveExtractor {
    suspend fun extract(
        archive: File,
        destDir: File,
        password: String? = null,
        onProgress: suspend (ExtractProgress) -> Unit = {}
    ): FlowResult<File> = withContext(Dispatchers.IO) {
        try {
            if (!archive.exists()) return@withContext FlowResult.Failure(ErrorCode.FM_EXTRACT, "压缩包不存在")
            if (!destDir.exists()) destDir.mkdirs()
            val destCanonical = destDir.canonicalFile
            val name = archive.name.lowercase()
            var tempArchive: File? = null
            val effective = when {
                name.matches(Regex(".*\\.(7z|zip|rar)\\.001$")) || name.matches(Regex(".*\\.\\d{3}$")) && !name.endsWith(".rar") -> {
                    tempArchive = mergeSplitVolumes(archive)
                    tempArchive ?: return@withContext FlowResult.Failure(ErrorCode.FM_EXTRACT, "分卷文件不完整")
                }
                name.matches(Regex(".*\\.z\\d{2}$")) -> {
                    // split zip: 使用同目录的 .zip 主卷
                    val base = archive.name.substringBeforeLast('.')
                    val zipMain = File(archive.parentFile, "$base.zip")
                    if (!zipMain.exists()) return@withContext FlowResult.Failure(ErrorCode.FM_EXTRACT, "缺少分卷主文件 $base.zip")
                    zipMain
                }
                else -> archive
            }
            val result = try {
                val lower = effective.name.lowercase()
                when {
                    lower.endsWith(".zip") || lower.endsWith(".zip.001") || archive.name.lowercase().matches(Regex(".*\\.z\\d{2}$")) -> extractZip(effective, destCanonical, password, onProgress)
                    lower.endsWith(".7z") -> extract7z(effective, destCanonical, password, onProgress)
                    lower.endsWith(".rar") -> extractRar(effective, destCanonical, password, onProgress)
                    else -> FlowResult.Failure(ErrorCode.FM_EXTRACT, "不支持的压缩格式")
                }
            } finally {
                try { tempArchive?.delete() } catch (_: Throwable) { }
            }
            result
        } catch (e: Exception) {
            FLog.e("FM", "extract failed: ${e.message}")
            val msg = if (e.message?.contains("password", true) == true || e.message?.contains("Wrong Password", true) == true) "密码错误" else (e.message ?: "解压失败")
            FlowResult.Failure(ErrorCode.FM_EXTRACT, msg)
        }
    }

    private suspend fun mergeSplitVolumes(first: File): File? {
        val baseName = first.name.substringBeforeLast('.')
        val dir = first.parentFile ?: return null
        val ext = baseName.substringAfterLast('.', "").lowercase()
        val suffix = if (ext.isNotBlank()) ".$ext" else ""
        val temp = File(dir, "$baseName.merged.${System.currentTimeMillis()}$suffix")
        try {
            temp.outputStream().buffered().use { out ->
                var idx = 1
                while (true) {
                    val part = File(dir, String.format("%s.%03d", baseName, idx))
                    if (!part.exists()) break
                    part.inputStream().use { it.copyTo(out, 256 * 1024) }
                    idx++
                }
                if (idx == 1) return null
            }
            return temp
        } catch (_: Throwable) {
            temp.delete()
            return null
        }
    }

    private fun safeTarget(root: File, entryName: String): File? {
        val cleaned = entryName.replace('\\', '/').trimStart('/')
        if (cleaned.isBlank()) return null
        val target = File(root, cleaned).canonicalFile
        return if (target.path == root.path || target.path.startsWith(root.path + File.separator)) target else null
    }

    private suspend fun extractZip(zip: File, dest: File, password: String?, onProgress: suspend (ExtractProgress) -> Unit): FlowResult<File> {
        val zf = ZipFile(zip)
        if (zf.isEncrypted && !password.isNullOrEmpty()) zf.setPassword(password.toCharArray())
        val headers = zf.fileHeaders
        val total = headers.sumOf { it.uncompressedSize.coerceAtLeast(0) }
        var done = 0L
        for (h in headers) {
            val target = safeTarget(dest, h.fileName) ?: return FlowResult.Failure(ErrorCode.FM_EXTRACT, "检测到不安全的压缩包路径: ${h.fileName}")
            if (h.isDirectory) { target.mkdirs(); continue }
            target.parentFile?.mkdirs()
            zf.getInputStream(h).use { input ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done % (512 * 1024) < buf.size) onProgress(ExtractProgress(done, total, h.fileName))
                    }
                }
            }
        }
        return FlowResult.Success(dest)
    }

    private suspend fun extract7z(file: File, dest: File, password: String?, onProgress: suspend (ExtractProgress) -> Unit): FlowResult<File> {
        val sz = if (password.isNullOrEmpty()) SevenZFile(file) else SevenZFile(file, password.toCharArray())
        sz.use { seven ->
            var done = 0L
            var total = 0L
            try { seven.entries.forEach { total += it.size.coerceAtLeast(0) } } catch (_: Throwable) { }
            val buf = ByteArray(128 * 1024)
            while (true) {
                val entry = seven.nextEntry ?: break
                val target = safeTarget(dest, entry.name) ?: return FlowResult.Failure(ErrorCode.FM_EXTRACT, "检测到不安全的压缩包路径: ${entry.name}")
                if (entry.isDirectory) { target.mkdirs(); continue }
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { out ->
                    while (true) {
                        val n = try { seven.read(buf) } catch (e: Exception) {
                            if (e.message?.contains("password", true) == true) throw IllegalStateException("密码错误")
                            throw e
                        }
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done % (512 * 1024) < buf.size) onProgress(ExtractProgress(done, total, entry.name))
                    }
                }
            }
        }
        return FlowResult.Success(dest)
    }

    private suspend fun extractRar(file: File, dest: File, password: String?, onProgress: suspend (ExtractProgress) -> Unit): FlowResult<File> {
        val archive = if (password.isNullOrEmpty()) Archive(file) else Archive(file, password)
        archive.use { arc ->
            var done = 0L
            var total = 0L
            try { arc.fileHeaders.forEach { total += it.fullUnpackSize } } catch (_: Throwable) { }
            for (header in arc.fileHeaders) {
                if (header.isDirectory) {
                    safeTarget(dest, header.fileName)?.mkdirs()
                    continue
                }
                val target = safeTarget(dest, header.fileName) ?: return FlowResult.Failure(ErrorCode.FM_EXTRACT, "检测到不安全的压缩包路径: ${header.fileName}")
                target.parentFile?.mkdirs()
                arc.getInputStream(header).use { input ->
                    FileOutputStream(target).use { out ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (done % (512 * 1024) < buf.size) onProgress(ExtractProgress(done, total, header.fileName))
                        }
                    }
                }
            }
        }
        return FlowResult.Success(dest)
    }
}
