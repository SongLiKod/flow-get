package com.flowget.app.core.task

import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.download.StorageGateway
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.download.typeEnum
import com.flowget.app.core.file.ArchiveExtractor
import com.flowget.app.data.db.AppDatabase
import com.flowget.app.data.db.TaskEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * 解析任务包含的全部可播放媒体文件与导出源：
 * - BT 多文件种子 / 目录任务：返回选中文件中的全部音视频；
 * - 压缩包任务：按需解压到归档同目录的 `_files` 文件夹后返回其中全部音视频；
 * - 导出源：多文件返回任务根目录（递归导出全部文件），压缩包导出解压后的全部内容。
 */
object TaskMediaFiles {
    private val VIDEO_EXT = setOf("mp4", "mkv", "webm", "avi", "mov", "ts", "m4v", "3gp", "flv", "wmv", "mpg", "mpeg")
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")
    private val ARCHIVE_SUFFIXES = listOf(".zip", ".rar", ".7z", ".zip.001", ".rar.001", ".7z.001", ".z01")
    private val extractMutex = Mutex()

    fun isMediaFile(file: File): Boolean {
        val ext = file.extension.lowercase()
        return ext in VIDEO_EXT || ext in AUDIO_EXT
    }

    fun isArchiveFile(file: File): Boolean {
        val name = file.name.lowercase()
        return ARCHIVE_SUFFIXES.any { name.endsWith(it) } || name.matches(Regex(".*\\.z\\d{2}$"))
    }

    fun isArchiveName(name: String): Boolean {
        val lower = name.lowercase()
        return ARCHIVE_SUFFIXES.any { lower.endsWith(it) } || lower.matches(Regex(".*\\.z\\d{2}$"))
    }

    fun mediaFilesInDir(dir: File, limit: Int = 2000): List<File> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return try {
            dir.walkTopDown()
                .filter { it.isFile && it.length() > 0 && isMediaFile(it) }
                .take(limit)
                .sortedWith(compareBy<File> { it.absolutePath.lowercase() })
                .toList()
        } catch (_: Throwable) { emptyList() }
    }

    suspend fun playableFiles(task: TaskEntity, db: AppDatabase, storage: StorageGateway): FlowResult<List<File>> {
        return try {
            if (task.typeEnum() == TaskType.BT) {
                val base = storage.resolveDir(task.dir, null, false)
                val selected = db.btDao().getFiles(task.id).filter { it.selected }
                val files = selected.map { File(base, it.path) }.filter { it.isFile && it.length() > 0 }
                val media = files.filter { isMediaFile(it) }.sortedWith(compareBy<File> { it.absolutePath.lowercase() })
                if (media.isNotEmpty()) return FlowResult.Success(media)
                if (files.size == 1 && isArchiveFile(files[0])) {
                    return archiveMediaFiles(files[0])
                }
                val savePath = task.savePath?.let { File(it) }
                if (savePath != null && savePath.isDirectory) return FlowResult.Success(mediaFilesInDir(savePath))
                if (savePath != null && savePath.isFile) {
                    if (isArchiveFile(savePath)) return archiveMediaFiles(savePath)
                    if (isMediaFile(savePath)) return FlowResult.Success(listOf(savePath))
                }
                return FlowResult.Success(emptyList())
            }
            val savePath = task.savePath?.let { File(it) }
                ?: return FlowResult.Success(emptyList())
            when {
                savePath.isDirectory -> FlowResult.Success(mediaFilesInDir(savePath))
                savePath.isFile && isArchiveFile(savePath) -> archiveMediaFiles(savePath)
                savePath.isFile && isMediaFile(savePath) -> FlowResult.Success(listOf(savePath))
                else -> FlowResult.Success(emptyList())
            }
        } catch (t: Throwable) {
            FlowResult.Failure(ErrorCode.FM_IO_ERROR, t.message ?: "读取任务媒体列表失败")
        }
    }

    suspend fun playableFilesById(taskId: String, db: AppDatabase, storage: StorageGateway): FlowResult<List<File>> {
        val task = db.taskDao().getById(taskId) ?: return FlowResult.Failure(ErrorCode.TASK_NOT_FOUND, "任务不存在")
        return playableFiles(task, db, storage)
    }

    /** 导出源：单文件=文件；多文件/目录/压缩包=包含全部内容的文件夹。 */
    suspend fun exportSource(task: TaskEntity, db: AppDatabase, storage: StorageGateway): FlowResult<File> {
        return try {
            if (task.typeEnum() == TaskType.BT) {
                val base = storage.resolveDir(task.dir, null, false)
                val selected = db.btDao().getFiles(task.id).filter { it.selected }
                val files = selected.map { File(base, it.path) }.filter { it.exists() }
                if (files.size > 1) {
                    val root = findCommonExportRoot(task, base, files)
                    return FlowResult.Success(root)
                }
                val single = files.firstOrNull() ?: task.savePath?.let { File(it) }
                    ?: return FlowResult.Failure(ErrorCode.FM_IO_ERROR, "文件尚未下载完成")
                if (!single.exists()) return FlowResult.Failure(ErrorCode.FM_IO_ERROR, "文件不存在")
                if (single.isFile && isArchiveFile(single)) {
                    val ex = ensureArchiveExtracted(single)
                    if (ex is FlowResult.Success && hasExtractedContent(ex.data)) return FlowResult.Success(ex.data)
                }
                return FlowResult.Success(single)
            }
            val savePath = task.savePath?.let { File(it) }
                ?: return FlowResult.Failure(ErrorCode.FM_IO_ERROR, "文件尚未下载完成")
            if (!savePath.exists()) return FlowResult.Failure(ErrorCode.FM_IO_ERROR, "文件不存在")
            if (savePath.isFile && isArchiveFile(savePath)) {
                val ex = ensureArchiveExtracted(savePath)
                if (ex is FlowResult.Success && hasExtractedContent(ex.data)) {
                    return FlowResult.Success(ex.data)
                }
                if (ex is FlowResult.Failure && isArchiveFile(savePath)) {
                    // 需要密码或解压失败时仍允许导出原始压缩包
                    FLog.w("EXPORT", "archive extract failed: ${ex.detail}")
                }
            }
            FlowResult.Success(savePath)
        } catch (t: Throwable) {
            FlowResult.Failure(ErrorCode.FM_IO_ERROR, t.message ?: "解析导出内容失败")
        }
    }

    private fun hasExtractedContent(dir: File): Boolean = try {
        dir.isDirectory && dir.walkTopDown().any { it.isFile && it.name != ".flowget_extracted" }
    } catch (_: Throwable) { false }

    private suspend fun archiveMediaFiles(archive: File): FlowResult<List<File>> {
        return when (val res = ensureArchiveExtracted(archive)) {
            is FlowResult.Failure -> res
            is FlowResult.Success -> FlowResult.Success(mediaFilesInDir(res.data))
            else -> FlowResult.Success(emptyList())
        }
    }

    suspend fun ensureArchiveExtracted(archive: File): FlowResult<File> = extractMutex.withLock {
        val parent = archive.parentFile ?: return@withLock FlowResult.Failure(ErrorCode.FM_EXTRACT, "压缩包路径无效")
        val dest = File(parent, "${archive.nameWithoutExtension}_files")
        val marker = File(dest, ".flowget_extracted")
        if (dest.exists() && marker.exists()) {
            return@withLock FlowResult.Success(dest)
        }
        // 清理上次中断留下的不完整解压目录
        if (dest.exists()) {
            try { dest.deleteRecursively() } catch (_: Throwable) { }
        }
        when (val res = ArchiveExtractor.extract(archive, dest)) {
            is FlowResult.Success -> {
                try { marker.writeText("ok") } catch (_: Throwable) { }
                FlowResult.Success(dest)
            }
            is FlowResult.Failure -> {
                try { dest.deleteRecursively() } catch (_: Throwable) { }
                FlowResult.Failure(res.code, res.detail ?: res.code.suggestion)
            }
            else -> FlowResult.Failure(ErrorCode.FM_EXTRACT, "解压已取消")
        }
    }

    private fun findCommonExportRoot(task: TaskEntity, baseDir: File, files: List<File>): File {
        val baseCanon = try { baseDir.canonicalFile } catch (_: Throwable) { baseDir }
        val taskDir = File(baseDir, task.name)
        if (taskDir.exists() && taskDir.isDirectory) {
            val taskCanon = try { taskDir.canonicalFile } catch (_: Throwable) { taskDir }
            val allInside = files.all { f ->
                val p = try { f.canonicalPath } catch (_: Throwable) { f.absolutePath }
                p == taskCanon.path || p.startsWith(taskCanon.path + File.separator)
            }
            if (allInside) return taskCanon
        }
        var dir: File? = try { files.first().parentFile?.canonicalFile } catch (_: Throwable) { files.first().parentFile }
        while (dir != null) {
            val prefix = dir.path + File.separator
            val allInside = files.all { f ->
                val p = try { f.canonicalPath } catch (_: Throwable) { f.absolutePath }
                p == dir!!.path || p.startsWith(prefix)
            }
            if (allInside) {
                if (dir.path != baseCanon.path && dir.path.startsWith(baseCanon.path + File.separator)) return dir
                break
            }
            dir = dir.parentFile?.canonicalFile
        }
        return if (files.size == 1) files.first() else (taskDir.takeIf { it.exists() && it.isDirectory } ?: baseDir)
    }
}
