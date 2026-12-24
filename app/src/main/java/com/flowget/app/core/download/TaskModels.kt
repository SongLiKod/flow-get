package com.flowget.app.core.download

import com.flowget.app.core.common.ErrorCode
import com.flowget.app.data.db.TaskEntity

enum class TaskType { HTTP, FTP, BT, M3U8, DASH, NETDISK, SHORTVIDEO, AIGC }

enum class TaskState { QUEUED, CONNECTING, DOWNLOADING, PAUSED, MERGING, VERIFYING, COMPLETED, FAILED, DELETED }

object TaskStateMachine {
    private val allowed: Map<TaskState, Set<TaskState>> = mapOf(
        TaskState.QUEUED to setOf(TaskState.CONNECTING, TaskState.PAUSED, TaskState.FAILED, TaskState.DELETED, TaskState.QUEUED),
        TaskState.CONNECTING to setOf(TaskState.DOWNLOADING, TaskState.PAUSED, TaskState.FAILED, TaskState.DELETED, TaskState.QUEUED, TaskState.MERGING, TaskState.COMPLETED),
        TaskState.DOWNLOADING to setOf(TaskState.PAUSED, TaskState.FAILED, TaskState.DELETED, TaskState.MERGING, TaskState.VERIFYING, TaskState.COMPLETED, TaskState.QUEUED, TaskState.DOWNLOADING),
        TaskState.PAUSED to setOf(TaskState.QUEUED, TaskState.CONNECTING, TaskState.DELETED, TaskState.FAILED),
        TaskState.MERGING to setOf(TaskState.VERIFYING, TaskState.COMPLETED, TaskState.FAILED, TaskState.PAUSED, TaskState.DELETED),
        TaskState.VERIFYING to setOf(TaskState.COMPLETED, TaskState.FAILED, TaskState.DELETED),
        TaskState.COMPLETED to setOf(TaskState.QUEUED, TaskState.DELETED, TaskState.FAILED),
        TaskState.FAILED to setOf(TaskState.QUEUED, TaskState.CONNECTING, TaskState.PAUSED, TaskState.DELETED, TaskState.COMPLETED),
        TaskState.DELETED to setOf(TaskState.QUEUED)
    )

    fun canTransition(from: TaskState, to: TaskState): Boolean = allowed[from]?.contains(to) == true
    fun canTransition(from: String, to: String): Boolean =
        try { canTransition(TaskState.valueOf(from), TaskState.valueOf(to)) } catch (_: Throwable) { false }
}

data class DownloadRequest(
    val url: String,
    val name: String? = null,
    val dir: String? = null,
    val threads: Int? = null,
    val headers: Map<String, String> = emptyMap(),
    val referer: String? = null,
    val cookie: String? = null,
    val checksum: String? = null,
    val checksumAlgo: String? = null,
    val speedLimit: Long? = null,
    val priority: Int = 0,
    val seqDownload: Boolean = false,
    val type: TaskType? = null,
    val sourceInfo: String? = null,
    val tags: String? = null,
    val conflictPolicy: String = "RENAME",
    val size: Long = -1,
    val mimeType: String? = null,
    val autoStart: Boolean = true,
    val dirFinal: String? = null
)

data class SpeedInfo(
    val taskSpeed: Long = 0,
    val totalSpeed: Long = 0,
    val etaSeconds: Long = -1,
    val playableEnd: Long = 0
)

data class TaskSnapshot(
    val id: String,
    val type: String,
    val url: String,
    val name: String,
    val dir: String,
    val size: Long,
    val doneBytes: Long,
    val status: String,
    val priority: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val errorCode: String?,
    val errorTitle: String?,
    val errorDetail: String?,
    val speed: Long = 0,
    val threads: Int = 8,
    val mimeType: String? = null,
    val seqDownload: Boolean = false,
    val pausedByUser: Boolean = false,
    val seedingEnabled: Boolean = false,
    val uploadedBytes: Long = 0,
    val tags: String? = null,
    val savePath: String? = null,
    val completedAt: Long? = null,
    val etag: String? = null,
    val referer: String? = null,
    val cookie: String? = null,
    val headersJson: String? = null,
    val speedLimit: Long? = null,
    val checksum: String? = null,
    val checksumAlgo: String? = null,
    val errorSuggestion: String? = null
)

fun TaskEntity.toSnapshot(speed: Long = 0): TaskSnapshot {
    val err = errorCode?.let { code -> ErrorCode.entries.firstOrNull { it.code == code } }
    return TaskSnapshot(
        id = id, type = type, url = url, name = name, dir = dir, size = size, doneBytes = doneBytes,
        status = status, priority = priority, createdAt = createdAt, updatedAt = updatedAt,
        errorCode = errorCode, errorTitle = err?.title, errorDetail = errorDetail,
        speed = speed, threads = threads, mimeType = mimeType, seqDownload = seqDownload,
        pausedByUser = pausedByUser, seedingEnabled = seedingEnabled, uploadedBytes = uploadedBytes,
        tags = tags, savePath = savePath, completedAt = completedAt, etag = etag,
        referer = referer, cookie = cookie, headersJson = headersJson, speedLimit = speedLimit,
        checksum = checksum, checksumAlgo = checksumAlgo, errorSuggestion = err?.suggestion
    )
}

fun TaskEntity.state(): TaskState = try { TaskState.valueOf(status) } catch (_: Throwable) { TaskState.QUEUED }
fun TaskEntity.typeEnum(): TaskType = try { TaskType.valueOf(type) } catch (_: Throwable) { TaskType.HTTP }

interface DownloadEngine {
    suspend fun enqueue(req: DownloadRequest): FlowResult<String>
    fun observeAll(): kotlinx.coroutines.flow.Flow<List<TaskSnapshot>>
    fun observe(taskId: String): kotlinx.coroutines.flow.Flow<TaskSnapshot?>
    suspend fun pause(taskId: String)
    suspend fun resume(taskId: String)
    suspend fun cancel(taskId: String, deleteFiles: Boolean)
    suspend fun setSpeedLimit(taskId: String?, bytesPerSec: Long?)
    suspend fun startAll()
    suspend fun pauseAll()
    suspend fun retry(taskId: String)
    suspend fun reDownload(taskId: String)
    fun totalSpeed(): kotlinx.coroutines.flow.StateFlow<Long>
    fun speedSamples(taskId: String?): List<Long>
}

typealias FlowResult<T> = com.flowget.app.core.common.FlowResult<T>
