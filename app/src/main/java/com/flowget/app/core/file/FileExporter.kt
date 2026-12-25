package com.flowget.app.core.file

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

data class ExportProgress(val doneBytes: Long, val totalBytes: Long)

/**
 * 将应用私有目录中的文件/文件夹导出到用户可见的外部目录：
 * - Android 10+：MediaStore 写入公共 Downloads/Flowget；
 * - Android 8/9：尝试直接写入公共 Downloads/Flowget（需要存储权限）；
 * - 所有版本：SAF 目录选择（DocumentFile），由用户选择任意可写外部目录。
 */
object FileExporter {
    private const val BUFFER_SIZE = 256 * 1024
    private const val EXPORT_FOLDER = "Flowget"

    suspend fun exportToPublicDownloads(
        context: Context,
        source: File,
        onProgress: suspend (ExportProgress) -> Unit = {}
    ): FlowResult<String> = withContext(Dispatchers.IO) {
        if (!source.exists()) return@withContext FlowResult.Failure(ErrorCode.FM_IO_ERROR, "源文件不存在")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val location = exportToMediaStore(context, source, onProgress)
                FlowResult.Success("已导出到公共目录：$location")
            } else {
                val location = exportToLegacyDownloads(source, onProgress)
                FlowResult.Success("已导出到公共目录：$location")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FLog.w("EXPORT", "export to downloads failed: ${t.message}")
            FlowResult.Failure(ErrorCode.FM_IO_ERROR, t.message ?: "导出失败")
        }
    }

    suspend fun exportToTree(
        context: Context,
        source: File,
        treeUri: Uri,
        onProgress: suspend (ExportProgress) -> Unit = {}
    ): FlowResult<String> = withContext(Dispatchers.IO) {
        if (!source.exists()) return@withContext FlowResult.Failure(ErrorCode.FM_IO_ERROR, "源文件不存在")
        try {
            try {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Throwable) { }
            val root = DocumentFile.fromTreeUri(context, treeUri)
                ?: return@withContext FlowResult.Failure(ErrorCode.FM_IO_ERROR, "无法访问所选目录")
            if (!root.exists() || !root.canWrite()) {
                return@withContext FlowResult.Failure(ErrorCode.FM_IO_ERROR, "所选目录不可写，请重新选择")
            }
            val total = totalBytes(source)
            var done = 0L
            val onBytes: suspend (Long) -> Unit = { bytes ->
                done += bytes
                onProgress(ExportProgress(done, total))
            }
            val targetName: String
            if (source.isDirectory) {
                val dirName = uniqueName(source.name.ifBlank { "Flowget" }, { root.findFile(it) != null }, isDirectory = true)
                val destDir = root.createDirectory(dirName)
                    ?: return@withContext FlowResult.Failure(ErrorCode.FM_IO_ERROR, "无法在目标目录创建文件夹")
                val count = copyDirectoryToTree(context, source, destDir, onBytes)
                targetName = "$dirName（$count 个文件）"
            } else {
                val name = uniqueName(source.name.ifBlank { "export_${System.currentTimeMillis()}" }, { root.findFile(it) != null })
                val doc = root.createFile(mimeOrOctet(source.name), name)
                    ?: return@withContext FlowResult.Failure(ErrorCode.FM_IO_ERROR, "无法在目标目录创建文件")
                try {
                    copyFileToUri(context, source, doc.uri, onBytes)
                } catch (t: Throwable) {
                    try { doc.delete() } catch (_: Throwable) { }
                    throw t
                }
                targetName = name
            }
            val folderName = root.name?.takeIf { it.isNotBlank() } ?: treeUri.lastPathSegment?.substringAfterLast(':') ?: "外部目录"
            FlowResult.Success("已导出「$targetName」到「$folderName」")
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            FLog.w("EXPORT", "export to tree failed: ${t.message}")
            FlowResult.Failure(ErrorCode.FM_IO_ERROR, t.message ?: "导出失败")
        }
    }

    /** 同名文件自动追加 (1)(2)…；目录不拆扩展名。 */
    fun uniqueName(name: String, exists: (String) -> Boolean, isDirectory: Boolean = false): String {
        if (!exists(name)) return name
        val dot = if (isDirectory) -1 else name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = if (isDirectory) "$name ($i)" else "$base ($i)$ext"
            if (!exists(candidate)) return candidate
            i++
        }
    }

    fun totalBytes(file: File): Long {
        return try {
            if (file.isDirectory) file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            else file.length()
        } catch (_: Throwable) { 0L }
    }

    private suspend fun exportToMediaStore(
        context: Context,
        source: File,
        onProgress: suspend (ExportProgress) -> Unit
    ): String {
        val resolver = context.contentResolver
        val baseRel = "${Environment.DIRECTORY_DOWNLOADS}/$EXPORT_FOLDER/"
        val total = totalBytes(source)
        var done = 0L
        val progress: suspend (Long) -> Unit = {
            onProgress(ExportProgress(done, total))
        }

        suspend fun exportOne(file: File, relDir: String): String {
            currentCoroutineContext().ensureActive()
            val name = uniqueName(file.name, { mediaNameExists(resolver, relDir, it) })
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mimeOrOctet(file.name))
                put(MediaStore.Downloads.RELATIVE_PATH, relDir)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法创建目标文件：${file.name}")
            try {
                resolver.openOutputStream(uri, "w")?.use { out ->
                    copyFileToStream(file, out) { bytes ->
                        done += bytes
                        progress(done)
                    }
                } ?: throw IOException("无法打开目标文件输出流")
                val doneValues = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, doneValues, null, null)
            } catch (t: Throwable) {
                try { resolver.delete(uri, null, null) } catch (_: Throwable) { }
                throw t
            }
            return name
        }

        suspend fun exportDir(dir: File, relDir: String): Int {
            var count = 0
            dir.listFiles()?.sortedBy { it.name }?.forEach { child ->
                currentCoroutineContext().ensureActive()
                if (child.isDirectory) {
                    val subDir = "$relDir${child.name}/"
                    count += exportDir(child, subDir)
                } else if (child.isFile) {
                    exportOne(child, relDir)
                    count++
                }
            }
            return count
        }

        return if (source.isDirectory) {
            val folderName = uniqueFolderName(resolver, baseRel, source.name.ifBlank { "Flowget" })
            val relRoot = "$baseRel$folderName/"
            val count = exportDir(source, relRoot)
            "$baseRel$folderName（$count 个文件）"
        } else {
            val name = exportOne(source, baseRel)
            "$baseRel$name"
        }
    }

    private fun mediaNameExists(
        resolver: android.content.ContentResolver,
        relDir: String,
        name: String
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            val rel = if (relDir.endsWith("/")) relDir else "$relDir/"
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                "${MediaStore.Downloads.RELATIVE_PATH}=? AND ${MediaStore.Downloads.DISPLAY_NAME}=?",
                arrayOf(rel, name),
                null
            )?.use { c -> c.moveToFirst() } ?: false
        } catch (_: Throwable) { false }
    }

    private fun uniqueFolderName(
        resolver: android.content.ContentResolver,
        baseRel: String,
        baseName: String
    ): String {
        var candidate = baseName
        var i = 1
        while (folderExists(resolver, baseRel, candidate) && i < 10_000) {
            candidate = "$baseName ($i)"
            i++
        }
        return candidate
    }

    private fun folderExists(
        resolver: android.content.ContentResolver,
        baseRel: String,
        folderName: String
    ): Boolean {
        return try {
            val prefix = "$baseRel$folderName/%"
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID),
                "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?",
                arrayOf(prefix),
                null
            )?.use { c -> c.moveToFirst() } ?: false
        } catch (_: Throwable) { false }
    }

    private suspend fun exportToLegacyDownloads(
        source: File,
        onProgress: suspend (ExportProgress) -> Unit
    ): String {
        @Suppress("DEPRECATION")
        val base = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), EXPORT_FOLDER)
        if (!base.exists() && !base.mkdirs()) {
            throw IOException("无法访问公共下载目录，请改用“选择外部文件夹”导出")
        }
        val total = totalBytes(source)
        var done = 0L
        val progress: suspend (Long) -> Unit = { onProgress(ExportProgress(done, total)) }

        suspend fun copyOne(file: File, dir: File): String {
            currentCoroutineContext().ensureActive()
            val name = uniqueName(file.name, { File(dir, it).exists() })
            val target = File(dir, name)
            try {
                FileOutputStream(target).use { out ->
                    copyFileToStream(file, out) { bytes ->
                        done += bytes
                        progress(done)
                    }
                }
            } catch (t: Throwable) {
                try { target.delete() } catch (_: Throwable) { }
                throw t
            }
            if (!target.canRead() || target.length() != file.length()) throw IOException("写入不完整：${file.name}")
            return name
        }

        suspend fun copyDir(src: File, dst: File): Int {
            var count = 0
            src.listFiles()?.sortedBy { it.name }?.forEach { child ->
                currentCoroutineContext().ensureActive()
                if (child.isDirectory) {
                    val subName = uniqueName(child.name, { File(dst, it).exists() }, isDirectory = true)
                    val sub = File(dst, subName)
                    if (!sub.mkdirs() && !sub.exists()) throw IOException("无法创建目录：${subName}")
                    count += copyDir(child, sub)
                } else if (child.isFile) {
                    copyOne(child, dst)
                    count++
                }
            }
            return count
        }

        return if (source.isDirectory) {
            val folderName = uniqueName(source.name.ifBlank { "Flowget" }, { File(base, it).exists() }, isDirectory = true)
            val dir = File(base, folderName)
            if (!dir.mkdirs() && !dir.exists()) throw IOException("无法创建导出目录")
            val count = copyDir(source, dir)
            "Downloads/$EXPORT_FOLDER/$folderName（$count 个文件）"
        } else {
            val name = copyOne(source, base)
            "Downloads/$EXPORT_FOLDER/$name"
        }
    }

    private suspend fun copyDirectoryToTree(
        context: Context,
        sourceDir: File,
        destDir: DocumentFile,
        onChunkBytes: suspend (Long) -> Unit
    ): Int {
        var count = 0
        sourceDir.listFiles()?.sortedBy { it.name }?.forEach { child ->
            currentCoroutineContext().ensureActive()
            if (child.isDirectory) {
                val name = uniqueName(child.name, { destDir.findFile(it) != null }, isDirectory = true)
                val sub = destDir.createDirectory(name) ?: throw IOException("无法创建目录：$name")
                count += copyDirectoryToTree(context, child, sub, onChunkBytes)
            } else if (child.isFile) {
                val name = uniqueName(child.name, { destDir.findFile(it) != null })
                val doc = destDir.createFile(mimeOrOctet(child.name), name) ?: throw IOException("无法创建文件：$name")
                try {
                    copyFileToUri(context, child, doc.uri, onChunkBytes)
                } catch (t: Throwable) {
                    try { doc.delete() } catch (_: Throwable) { }
                    throw t
                }
                count++
            }
        }
        return count
    }

    private suspend fun copyFileToUri(
        context: Context,
        source: File,
        uri: Uri,
        onChunkBytes: suspend (Long) -> Unit
    ) {
        val out = context.contentResolver.openOutputStream(uri, "w") ?: throw IOException("无法打开目标文件输出流")
        out.use { stream ->
            copyFileToStream(source, stream) { bytes ->
                onChunkBytes(bytes)
            }
        }
    }

    private suspend fun copyFileToStream(
        source: File,
        out: OutputStream,
        onBytes: suspend (Long) -> Unit
    ) {
        val buf = ByteArray(BUFFER_SIZE)
        source.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                onBytes(n.toLong())
            }
            out.flush()
        }
    }

    private fun mimeOrOctet(name: String): String {
        val mime = FileOpener.mimeFromName(name)
        return if (mime == "*/*") "application/octet-stream" else mime
    }
}
