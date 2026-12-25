package com.flowget.app.core.download

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.PowerManager
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.common.IdGenerator
import com.flowget.app.core.network.BandwidthLimiter
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.core.network.NetworkMonitor
import com.flowget.app.core.network.NetworkType
import com.flowget.app.core.network.ProbeResult
import com.flowget.app.core.network.RangeProbe
import com.flowget.app.core.network.RequestDecorator
import com.flowget.app.core.network.RetryPolicy
import com.flowget.app.data.db.AppDatabase
import com.flowget.app.data.db.ChunkEntity
import com.flowget.app.data.db.TaskEntity
import com.flowget.app.data.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Web/BT/流媒体统一任务处理器扩展点，避免 core 层循环依赖。 */
interface MediaTaskHandler {
    suspend fun runTask(task: TaskEntity, onProgress: suspend (done: Long, total: Long) -> Unit, onStatus: suspend (String) -> Unit, isCancelled: () -> Boolean): FlowResult<String>
    suspend fun requestStop(taskId: String) { }
}

interface BtTaskHandler {
    fun isAvailable(): Boolean
    suspend fun runTask(task: TaskEntity, onUpdate: suspend (BtUpdate) -> Unit): FlowResult<String>
    suspend fun pause(taskId: String)
    suspend fun resume(taskId: String) { }
    suspend fun remove(taskId: String, deleteFiles: Boolean)
    suspend fun setFileSelection(taskId: String, selected: List<Pair<Int, Int>>)
    fun playableBytes(taskId: String): Long = 0L
    suspend fun enableSequentialPreview(taskId: String) { }
}

data class BtUpdate(
    val doneBytes: Long, val totalBytes: Long, val downloadSpeed: Long, val uploadSpeed: Long,
    val uploadedBytes: Long, val peers: Int, val seeds: Int, val progress: Float, val state: String,
    val filesDone: Map<Int, Long> = emptyMap(),
    val playableBytes: Long = 0L
)

class DownloadEngineImpl(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsRepo: SettingsRepository,
    private val storage: StorageGateway,
    private val limiter: BandwidthLimiter,
    private val networkMonitor: NetworkMonitor
) : DownloadEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client get() = HttpClientFactory.forDownload()
    private val schedulerMutex = Mutex()
    private val runtimes = ConcurrentHashMap<String, Runtime>()
    private val _speeds = MutableStateFlow<Map<String, SpeedInfo>>(emptyMap())
    private val _totalSpeed = MutableStateFlow(0L)
    private val samples = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val _counters = MutableStateFlow<EngineCounters>(EngineCounters())

    var mediaHandler: MediaTaskHandler? = null
    var btHandler: BtTaskHandler? = null
    var onTaskCompleted: (suspend (TaskEntity, File) -> Unit)? = null
    var onTaskFailed: (suspend (TaskEntity, ErrorCode, String?) -> Unit)? = null
    var onTaskDeleted: (suspend (TaskEntity) -> Unit)? = null
    var onTaskProgress: (suspend (TaskSnapshot) -> Unit)? = null
    @Volatile private var initialized = false
    private var lastLowBatteryPause = 0L

    data class EngineCounters(
        val downloading: Int = 0,
        val queued: Int = 0,
        val done: Int = 0,
        val failed: Int = 0,
        val globalSpeed: Long = 0
    )

    private class Runtime(val taskId: String) {
        @Volatile var job: Job? = null
        @Volatile var active: Boolean = false
        @Volatile var pausedByUser: Boolean = false
        @Volatile var totalSize: Long = -1
        @Volatile var playableEnd: Long = 0
        @Volatile var currentSpeed: Long = 0
        @Volatile var lastBytes: Long = 0
        val bytesCounter = AtomicLong(0)
        val chunkProgress = ConcurrentHashMap<Int, Long>()
        val chunkStates = ConcurrentHashMap<Int, String>()
        val activeCalls: MutableSet<Call> = ConcurrentHashMap.newKeySet()
        val chunkBounds = ConcurrentHashMap<Int, Pair<Long, Long>>()
        val persistMutex = Mutex()
        @Volatile var lastPersist = 0L
        @Volatile var singleStream: Boolean = false
        @Volatile var supportsRanges: Boolean = true
        @Volatile var cancelled: Boolean = false
    }

    private class ChunkHttpException(val code: ErrorCode, msg: String? = null) : Exception(msg ?: code.title)
    private class ChunkFailureException(val code: ErrorCode, msg: String? = null) : Exception(msg ?: code.title)
    private class FallbackRequiredException : Exception()

    init {
        scope.launch { ticker() }
        scope.launch {
            networkMonitor.state.collect { type ->
                limiter.setCurrentNetwork(type)
                val settings = settingsRepo.snapshot()
                if (type == NetworkType.NONE) return@collect
                if (settings.wifiOnly && type == NetworkType.CELLULAR) {
                    runtimes.values.filter { it.active }.map { it.taskId }.forEach { id ->
                        pauseInternal(id, byPolicy = true, autoResume = true)
                    }
                } else {
                    // 仅恢复因 Wi-Fi 策略自动暂停的任务，用户手动暂停的任务保持暂停
                    val autoPaused = db.taskDao().getAll().filter {
                        it.status == TaskState.PAUSED.name && !it.pausedByUser
                    }
                    autoPaused.forEach { t ->
                        updateTaskField(t.id) {
                            it.copy(status = TaskState.QUEUED.name, pausedByUser = false, errorCode = null, errorDetail = null, updatedAt = now())
                        }
                    }
                    if (autoPaused.isNotEmpty()) {
                        try { DownloadService.start(context) } catch (_: Throwable) { }
                    }
                    schedule()
                }
            }
        }
    }

    fun ensureInitialized() {
        if (initialized) return
        initialized = true
        scope.launch {
            try {
                val settings = settingsRepo.snapshot()
                limiter.setGlobalLimit(settings.globalSpeedLimit.takeIf { it > 0 })
                limiter.setNetworkPolicy(settings.wifiSpeedLimit, settings.cellularSpeedLimit)
                limiter.setCurrentNetwork(networkMonitor.state.value)
                val unfinished = db.taskDao().getUnfinished()
                var hasRunnable = false
                for (t in unfinished) {
                    val temp = storage.taskTempDir(t.id)
                    val part = File(temp, "data.part")
                    val chunks = db.chunkDao().getByTask(t.id)
                    if (chunks.isNotEmpty() && t.type != "BT" && t.type != "M3U8" && t.type != "DASH") {
                        val reconciled = ResumeCoordinator.reconcile(chunks, part)
                        db.chunkDao().insertAll(reconciled)
                    }
                    val next = when {
                        t.pausedByUser -> TaskState.PAUSED
                        t.status == "COMPLETED" || t.status == "DELETED" -> t.state()
                        else -> TaskState.QUEUED
                    }
                    if (next == TaskState.QUEUED) hasRunnable = true
                    db.taskDao().update(t.copy(status = next.name, updatedAt = System.currentTimeMillis()))
                }
                if (hasRunnable) {
                    try { DownloadService.start(context) } catch (_: Throwable) { }
                }
                schedule()
            } catch (t: Throwable) { FLog.e("ENG", "recover failed", t) }
        }
    }

    override fun observeAll(): Flow<List<TaskSnapshot>> =
        combine(db.taskDao().observeAll(), _speeds) { tasks, speeds ->
            tasks.map { it.toSnapshot(speeds[it.id]?.taskSpeed ?: 0) }
        }

    override fun observe(taskId: String): Flow<TaskSnapshot?> =
        combine(db.taskDao().observeById(taskId), _speeds) { t, speeds ->
            t?.toSnapshot(speeds[taskId]?.taskSpeed ?: 0)
        }

    override fun totalSpeed(): StateFlow<Long> = _totalSpeed.asStateFlow()
    override fun speedSamples(taskId: String?): List<Long> = samples[taskId ?: "*"]?.toList() ?: emptyList()

    fun observeChunks(taskId: String): Flow<List<ChunkEntity>> = db.chunkDao().observeByTask(taskId)
    fun counters(): StateFlow<EngineCounters> = _counters.asStateFlow()
    fun scope(): CoroutineScope = scope
    fun storageGateway(): StorageGateway = storage

    override suspend fun enqueue(req: DownloadRequest): FlowResult<String> {
        return try {
            val url = req.url.trim()
            if (url.isBlank()) return FlowResult.Failure(ErrorCode.TASK_PARSE_LINK, "链接为空")
            val existing = db.taskDao().findByUrl(url)
            if (existing != null && existing.status != TaskState.DELETED.name) {
                return FlowResult.Success(existing.id)
            }
            val detectedType = req.type ?: when {
                url.startsWith("magnet:?", true) -> TaskType.BT
                url.startsWith("ftp://", true) -> TaskType.FTP
                url.contains(".m3u8", true) -> TaskType.M3U8
                url.contains(".mpd", true) -> TaskType.DASH
                else -> TaskType.HTTP
            }
            val settings = settingsRepo.snapshot()
            var name = req.name
            var size = req.size
            var mime = req.mimeType
            var etag: String? = null
            var lastModified: String? = null
            var supportsFtp = false
            var finalUrl = url

            if (detectedType == TaskType.HTTP || detectedType == TaskType.FTP || detectedType == TaskType.M3U8 || detectedType == TaskType.DASH) {
                if (detectedType == TaskType.FTP) {
                    val ftpSize = FtpDownloader.size(url)
                    size = if (ftpSize > 0) ftpSize else size
                    name = name ?: RangeProbe.fileNameFromUrl(url).ifBlank { "ftp_${System.currentTimeMillis()}" }
                    mime = mime ?: RangeProbe.guessMime(name!!)
                    supportsFtp = true
                } else if (name == null || size <= 0) {
                    val probe = RangeProbe.probe(url, req.headers, req.referer, req.cookie, client)
                    if (probe is FlowResult.Success) {
                        name = name ?: probe.data.fileName
                        size = if (probe.data.totalSize > 0) probe.data.totalSize else size
                        mime = mime ?: probe.data.mimeType
                        etag = probe.data.etag
                        lastModified = probe.data.lastModified
                        finalUrl = probe.data.finalUrl
                    } else if (probe is FlowResult.Failure) {
                        // 探测失败仍可入队并展示原因；对于 404/鉴权则直接返回失败
                        if (probe.code == ErrorCode.ENG_NOT_FOUND || probe.code == ErrorCode.ENG_AUTH) {
                            val msg = if (probe.code == ErrorCode.ENG_AUTH) "鉴权失败，请配置 Cookie/请求头" else "资源不存在或已失效"
                            return FlowResult.Failure(probe.code, msg)
                        }
                    }
                }
            } else if (detectedType == TaskType.BT) {
                name = name ?: com.flowget.app.core.bt.MagnetParser.displayName(url) ?: "BT 任务"
                mime = mime ?: "application/x-bittorrent"
            }
            if (name.isNullOrBlank()) name = RangeProbe.fileNameFromUrl(url).ifBlank { "download_${System.currentTimeMillis()}" }
            if (mime.isNullOrBlank()) mime = RangeProbe.guessMime(name!!)
            val dir = req.dir ?: settings.downloadDir
            val now = System.currentTimeMillis()
            val threads = (req.threads ?: settings.threads).coerceIn(1, 16)
            val entity = TaskEntity(
                id = IdGenerator.newId(),
                type = detectedType.name,
                url = finalUrl,
                name = name!!,
                dir = dir,
                size = if (size > 0) size else -1,
                doneBytes = 0,
                status = TaskState.QUEUED.name,
                priority = req.priority,
                queueOrder = now,
                createdAt = now,
                updatedAt = now,
                speedLimit = req.speedLimit,
                threads = threads,
                headersJson = if (req.headers.isNotEmpty()) HeadersJson.encode(req.headers) else null,
                referer = req.referer,
                cookie = req.cookie,
                checksum = req.checksum,
                checksumAlgo = req.checksumAlgo,
                mimeType = mime,
                seqDownload = req.seqDownload || (detectedType == TaskType.BT && settings.btSequentialDefault),
                seedingEnabled = settings.btSeedingEnabled,
                seedRatioLimit = settings.btSeedRatioLimit,
                seedTimeLimitMin = settings.btSeedTimeLimitMin,
                uploadLimit = settings.btUploadLimit.takeIf { it > 0 },
                tags = req.tags,
                autoOpen = settings.autoOpen,
                sourceInfo = req.sourceInfo,
                etag = etag,
                lastModified = lastModified,
                conflictPolicy = req.conflictPolicy
            )
            db.taskDao().insert(entity)
            req.speedLimit?.let { limiter.setTaskLimit(entity.id, it) }
            try { DownloadService.start(context) } catch (_: Throwable) { }
            if (req.autoStart) schedule()
            FLog.i("ENG", "enqueue ${entity.type} id=${entity.id} size=${entity.size} name=${entity.name}")
            FlowResult.Success(entity.id)
        } catch (e: Exception) {
            FLog.e("ENG", "enqueue failed", e)
            FlowResult.Failure(ErrorCode.ENG_UNKNOWN, e.message)
        }
    }

    private suspend fun schedule() {
        if (!initialized) return
        schedulerMutex.withLock {
            try {
                val settings = settingsRepo.snapshot()
                if (settings.wifiOnly && networkMonitor.state.value == NetworkType.CELLULAR) return
                if (networkMonitor.state.value == NetworkType.NONE) {
                    networkMonitor.refresh()
                    if (networkMonitor.state.value == NetworkType.NONE) return
                }
                val maxConcurrent = settings.concurrentTasks.coerceIn(1, 16)
                var running = runtimes.values.count { it.active }
                val queued = db.taskDao().getActive().filter { t ->
                    if (t.pausedByUser) return@filter false
                    when (t.status) {
                        TaskState.QUEUED.name, TaskState.CONNECTING.name -> true
                        // 异常遗留的 DOWNLOADING 状态（无活跃运行时）允许自愈重启
                        TaskState.DOWNLOADING.name -> {
                            val rt = runtimes[t.id]
                            rt == null || (!rt.active && !rt.pausedByUser && !rt.cancelled)
                        }
                        else -> false
                    }
                }.sortedWith(compareByDescending<TaskEntity> { it.priority }.thenBy { it.queueOrder }.thenBy { it.createdAt })
                for (task in queued) {
                    if (running >= maxConcurrent) break
                    val rt = runtimes.computeIfAbsent(task.id) { Runtime(task.id) }
                    if (rt.active || rt.pausedByUser || rt.cancelled) continue
                    rt.active = true
                    rt.pausedByUser = false
                    rt.cancelled = false
                    running++
                    launchTask(task, rt)
                }
                refreshCounters()
            } catch (t: Throwable) { FLog.e("ENG", "schedule error", t) }
        }
    }

    private fun launchTask(task: TaskEntity, rt: Runtime) {
        rt.job = scope.launch {
            try {
                when (task.typeEnum()) {
                    TaskType.BT -> executeBt(task, rt)
                    TaskType.M3U8, TaskType.DASH -> executeMedia(task, rt)
                    TaskType.FTP -> executeFtp(task, rt)
                    else -> executeHttp(task, rt)
                }
            } catch (e: CancellationException) {
                FLog.i("ENG", "task cancelled id=${rt.taskId}")
                if (!rt.cancelled && rt.pausedByUser) persistFinalProgressQuiet(rt)
            } catch (e: ChunkFailureException) {
                failTask(rt, e.code, e.message)
            } catch (e: ChunkHttpException) {
                failTask(rt, e.code, e.message)
            } catch (e: Throwable) {
                failTask(rt, ErrorClassifier.fromThrowable(e), e.message)
            } finally {
                rt.active = false
                rt.currentSpeed = 0
                rt.activeCalls.clear()
                _speeds.value = _speeds.value + (rt.taskId to SpeedInfo(0, 0, -1, rt.playableEnd))
                refreshCounters()
                schedule()
            }
        }
    }

    private suspend fun executeHttp(taskIn: TaskEntity, rt: Runtime) {
        var task = db.taskDao().getById(taskIn.id) ?: return
        rt.pausedByUser = false
        updateTaskField(task.id) { it.copy(status = TaskState.CONNECTING.name, updatedAt = now(), errorCode = null, errorDetail = null) }
        val tempDir = storage.taskTempDir(task.id)
        val partFile = File(tempDir, "data.part")
        val partsMeta = File(tempDir, "meta.json")
        val chunksFile = File(tempDir, "chunks.json")

        var chunks = db.chunkDao().getByTask(task.id)
        val headers = HeadersJson.decode(task.headersJson)
        var totalSize = task.size
        var supportsRanges = true
        var singleStream = false
        var name = task.name
        var mime = task.mimeType

        if (chunks.isEmpty()) {
            // 新建任务：探测元信息（对可重试网络错误自动退避重试）
            val probe = probeWithRetry(task, headers)
            if (probe is FlowResult.Failure) {
                throw ChunkFailureException(probe.code, probe.detail ?: probe.code.title)
            }
            val data = (probe as FlowResult.Success).data
            totalSize = if (data.totalSize > 0) data.totalSize else -1
            supportsRanges = data.supportsRanges
            if (task.name.isBlank() || task.name.startsWith("download_") || task.name == RangeProbe.fileNameFromUrl(task.url)) {
                if (data.fileName.isNotBlank()) name = data.fileName
            }
            if (!data.mimeType.isNullOrBlank() && data.mimeType != "application/octet-stream") mime = data.mimeType
            updateTaskField(task.id) {
                it.copy(name = name, size = totalSize, mimeType = mime ?: it.mimeType, etag = data.etag, lastModified = data.lastModified, url = data.finalUrl)
            }
            task = db.taskDao().getById(task.id) ?: return
            val plan = if (supportsRanges && totalSize > 0) {
                if (isPlayableMedia(task, mime)) ChunkPlanner.planStreaming(task.id, totalSize, task.threads)
                else ChunkPlanner.plan(task.id, totalSize, task.threads)
            } else {
                listOf(ChunkEntity(task.id, 0, 0, totalSize, 0, 0, "PENDING"))
            }
            chunks = plan
            singleStream = !supportsRanges || totalSize <= 0 || chunks.size == 1
            // 预检剩余空间
            val targetDir = storage.resolveDir(task.dir, task.mimeType, settingsRepo.snapshot().saveByType)
            val space = storage.checkSpace(targetDir, totalSize)
            if (space is FlowResult.Failure) {
                throw ChunkFailureException(space.code, space.detail)
            }
            if (totalSize > 0) {
                try {
                    RandomAccessFile(partFile, "rw").use { it.setLength(totalSize) }
                } catch (e: IOException) {
                    throw ChunkFailureException(ErrorCode.ENG_IO, e.message)
                }
            }
            db.chunkDao().insertAll(chunks)
            writeChunksJson(chunksFile, chunks)
            writeMetaJson(partsMeta, task)
        } else {
            chunks = ResumeCoordinator.reconcile(chunks, partFile)
            totalSize = if (task.size > 0) task.size else chunks.firstOrNull()?.end ?: -1
            val probe = probeWithRetry(task, headers)
            if (probe is FlowResult.Success) {
                val data = probe.data
                supportsRanges = data.supportsRanges
                val sizeChanged = data.totalSize > 0 && totalSize > 0 && data.totalSize != totalSize
                val etagChanged = !task.etag.isNullOrBlank() && !data.etag.isNullOrBlank() && task.etag != data.etag
                val modifiedChanged = !task.lastModified.isNullOrBlank() && !data.lastModified.isNullOrBlank() && task.lastModified != data.lastModified
                if (sizeChanged || etagChanged || modifiedChanged) {
                    // 远端文件已变化：放弃旧分片，从头规划，避免拼接损坏
                    try { partFile.delete() } catch (_: Throwable) { }
                    totalSize = data.totalSize
                    chunks = if (supportsRanges && totalSize > 0) {
                        if (isPlayableMedia(task, data.mimeType)) ChunkPlanner.planStreaming(task.id, totalSize, task.threads)
                        else ChunkPlanner.plan(task.id, totalSize, task.threads)
                    } else listOf(ChunkEntity(task.id, 0, 0, totalSize, 0, 0, "PENDING"))
                    db.chunkDao().deleteByTask(task.id)
                    db.chunkDao().insertAll(chunks)
                    if (totalSize > 0) {
                        try { RandomAccessFile(partFile, "rw").use { it.setLength(totalSize) } } catch (_: Throwable) { }
                    }
                    updateTaskField(task.id) {
                        it.copy(doneBytes = 0, size = totalSize, etag = data.etag, lastModified = data.lastModified,
                            url = data.finalUrl, mimeType = data.mimeType.takeIf { m -> m.isNotBlank() && m != "application/octet-stream" } ?: it.mimeType, updatedAt = now())
                    }
                } else {
                    if (data.totalSize > 0 && totalSize <= 0) totalSize = data.totalSize
                    updateTaskField(task.id) {
                        it.copy(
                            size = if (data.totalSize > 0) data.totalSize else it.size,
                            etag = data.etag ?: it.etag,
                            lastModified = data.lastModified ?: it.lastModified,
                            url = data.finalUrl,
                            mimeType = data.mimeType.takeIf { m -> m.isNotBlank() && m != "application/octet-stream" } ?: it.mimeType,
                            updatedAt = now()
                        )
                    }
                }
                task = db.taskDao().getById(task.id) ?: return
                db.chunkDao().insertAll(chunks)
            } else if (probe is FlowResult.Failure && (probe.code == ErrorCode.ENG_AUTH || probe.code == ErrorCode.ENG_NOT_FOUND)) {
                throw ChunkFailureException(probe.code, probe.detail ?: probe.code.title)
            } else {
                // 网络暂时不可用：沿用既有分片状态，交给分片下载阶段重试
                supportsRanges = chunks.size > 1
                db.chunkDao().insertAll(chunks)
            }
            // 恢复时若仅一个分片则按单流处理；是否支持 Range 以本次探测结果为准
            singleStream = chunks.size == 1
        }
        rt.totalSize = totalSize
        rt.supportsRanges = supportsRanges
        rt.singleStream = singleStream
        rt.chunkProgress.clear()
        rt.chunkStates.clear()
        rt.chunkBounds.clear()
        chunks.forEach { c ->
            rt.chunkProgress[c.chunkIndex] = c.done
            rt.chunkStates[c.chunkIndex] = c.state
            rt.chunkBounds[c.chunkIndex] = c.start to c.end
        }
        rt.playableEnd = if (isPlayableMedia(task, mime)) contiguousPrefixFromChunks(chunks) else ResumeCoordinator.playableEnd(chunks)

        val doneTotal = chunks.sumOf { c ->
            if (c.end >= 0) c.done.coerceAtMost(c.end - c.start) else c.done
        }
        updateTaskField(task.id) { it.copy(status = TaskState.DOWNLOADING.name, doneBytes = doneTotal, updatedAt = now()) }
        if (totalSize > 0 && chunks.all { c -> c.end >= 0 && c.done >= c.end - c.start }) {
            finalizeHttpTask(task.id)
            return
        }
        // 若服务器不支持 Range，但历史有多个分片（例如之前误判），切单流
        if (!supportsRanges && chunks.size > 1) {
            chunks = listOf(ChunkEntity(task.id, 0, 0, totalSize, 0, 0, "DONE").copy(state = "PENDING"))
            db.chunkDao().deleteByTask(task.id)
            db.chunkDao().insert(chunks[0])
            rt.chunkProgress.clear(); rt.chunkProgress[0] = 0
            rt.chunkStates.clear(); rt.chunkStates[0] = "PENDING"
            rt.chunkBounds.clear(); rt.chunkBounds[0] = 0L to totalSize
            rt.singleStream = true
            try { if (partFile.exists()) partFile.delete(); if (totalSize > 0) { RandomAccessFile(partFile, "rw").use { it.setLength(totalSize) } } } catch (_: Throwable) { }
        }

        // 下载
        try {
            val semaphore = Semaphore(if (singleStream) 1 else task.threads.coerceIn(1, 16))
            coroutineScope {
                val pending = chunks.filter { c ->
                    val size = if (c.end >= 0) c.end - c.start else -1
                    size < 0 || c.done < size
                }
                val ordered = if (isPlayableMedia(task, mime)) ChunkPlanner.orderForPlayback(pending) else pending
                ordered.map { chunk ->
                    async {
                        semaphore.withPermit {
                            downloadChunk(task, rt, chunk, totalSize, partFile, chunksFile, headers)
                        }
                    }
                }.awaitAll()
            }
        } catch (e: FallbackRequiredException) {
            FLog.w("ENG", "fallback single stream id=${task.id}")
            rt.singleStream = true
            rt.supportsRanges = false
            persistProgress(task, rt, chunksFile, force = true)
            // 重置为单流从头下载
            try { partFile.delete() } catch (_: Throwable) { }
            val single = ChunkEntity(task.id, 0, 0, totalSize, 0, 0, "PENDING")
            db.chunkDao().deleteByTask(task.id)
            db.chunkDao().insert(single)
            rt.chunkProgress.clear(); rt.chunkProgress[0] = 0
            rt.chunkStates.clear(); rt.chunkStates[0] = "PENDING"
            rt.chunkBounds.clear(); rt.chunkBounds[0] = 0L to totalSize
            if (totalSize > 0) RandomAccessFile(partFile, "rw").use { it.setLength(totalSize) }
            updateTaskField(task.id) { it.copy(doneBytes = 0) }
            writeChunksJson(chunksFile, listOf(single))
            downloadChunk(task, rt, single, totalSize, partFile, chunksFile, headers)
        }

        currentCoroutineContext().ensureActive()
        // 校验是否全部完成
        val latest = db.chunkDao().getByTask(task.id)
        val finished = latest.all { c -> c.end < 0 || c.done >= c.end - c.start || rt.chunkStates[c.chunkIndex] == "DONE" }
        if (!finished) {
            throw ChunkFailureException(ErrorCode.ENG_NETWORK, "部分分片未完成")
        }
        rt.playableEnd = if (totalSize > 0) totalSize else partFile.length()
        finalizeHttpTask(task.id)
    }

    private suspend fun probeWithRetry(task: TaskEntity, headers: Map<String, String>): FlowResult<ProbeResult> {
        val settings = settingsRepo.snapshot()
        val policy = RetryPolicy(maxRetries = settings.retryCount, baseDelayMs = settings.retryIntervalMs.coerceAtLeast(200))
        var last: FlowResult<ProbeResult> = FlowResult.Failure(ErrorCode.ENG_NETWORK)
        for (attempt in 0..settings.retryCount) {
            currentCoroutineContext().ensureActive()
            last = RangeProbe.probe(task.url, headers, task.referer, task.cookie, client)
            if (last is FlowResult.Success) return last
            val fail = last as? FlowResult.Failure ?: return last
            if (!ErrorClassifier.isRetryable(fail.code) || attempt >= settings.retryCount) return last
            delay(policy.delayFor(attempt + 1))
        }
        return last
    }

    private suspend fun downloadChunk(
        task: TaskEntity, rt: Runtime, chunkIn: ChunkEntity, totalSize: Long,
        partFile: File, chunksFile: File, headers: Map<String, String>
    ) {
        var chunk = chunkIn
        val settings = settingsRepo.snapshot()
        val policy = RetryPolicy(maxRetries = settings.retryCount, baseDelayMs = settings.retryIntervalMs.coerceAtLeast(200))
        var retry = chunk.retry
        val endExclusive = chunk.end
        val chunkSize = if (endExclusive >= 0) endExclusive - chunk.start else -1L
        var done = chunk.done
        if (chunkSize >= 0 && done >= chunkSize) {
            markChunkDone(task, rt, chunk, chunksFile)
            return
        }

        while (true) {
            if (rt.pausedByUser || rt.cancelled) throw CancellationException("paused")
            if (chunkSize >= 0 && done >= chunkSize) {
                markChunkDone(task, rt, chunk, chunksFile)
                return
            }
            val offset = chunk.start + done
            val rangeEnd = if (endExclusive >= 0) endExclusive - 1 else null
            try {
                val builder = Request.Builder().url(task.url).get()
                if (rt.singleStream && !rt.supportsRanges) {
                    // 单流服务器：首次从头下载，断点续传尝试 Range，若忽略返回 200 则从头重写
                    if (offset > 0) builder.header("Range", "bytes=$offset-")
                } else {
                    builder.header("Range", if (rangeEnd != null) "bytes=$offset-$rangeEnd" else "bytes=$offset-")
                }
                RequestDecorator.decorate(builder, task.url, headers, task.referer, task.cookie).build().let { req ->
                    val call = client.newCall(req)
                    rt.activeCalls.add(call)
                    val resp = try { call.execute() } finally { rt.activeCalls.remove(call) }
                    resp.use { response ->
                        val code = response.code
                        if (code == 401 || code == 403 || code == 404 || code == 410 || code == 416 || code >= 400 && code < 500) {
                            if (code == 416 && chunkSize >= 0 && done >= chunkSize) {
                                markChunkDone(task, rt, chunk, chunksFile)
                                return
                            }
                            throw ChunkHttpException(ErrorClassifier.fromHttp(code), "HTTP $code")
                        }
                        if (code >= 500) throw ChunkHttpException(ErrorClassifier.fromHttp(code), "HTTP $code")
                        if (code == 200 && !rt.singleStream) {
                            // 多分片请求收到 200：服务器忽略了 Range，整任务回退单流
                            throw FallbackRequiredException()
                        }
                        if (code == 200 && offset > 0) {
                            // 单流且服务器忽略 Range：从 0 重下
                            done = 0
                            chunk = chunk.copy(done = 0)
                            rt.chunkProgress[chunk.chunkIndex] = 0
                            updateTaskField(task.id) { it.copy(doneBytes = 0) }
                        }
                        val writeOffset = if (code == 200) chunk.start else offset
                        if (code == 206 && writeOffset != offset) {
                            throw ChunkFailureException(ErrorCode.ENG_SERVER_REJECT, "服务器返回的区间不匹配")
                        }
                        val body = response.body ?: throw ChunkFailureException(ErrorCode.ENG_NETWORK, "空响应")
                        body.byteStream().use { input ->
                            RandomAccessFile(partFile, "rw").use { raf ->
                                raf.seek(writeOffset)
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    if (rt.pausedByUser || rt.cancelled) throw CancellationException("paused")
                                    var toRead = buf.size
                                    if (chunkSize >= 0) {
                                        val remaining = chunkSize - done
                                        if (remaining <= 0) break
                                        toRead = minOf(toRead, remaining.toInt())
                                    }
                                    val n = try { input.read(buf, 0, toRead) } catch (e: IOException) {
                                        if (!currentCoroutineContext().isActive) throw CancellationException("cancelled")
                                        throw e
                                    }
                                    if (n < 0) break
                                    limiter.acquire(task.id, n)
                                    if (rt.pausedByUser || rt.cancelled) throw CancellationException("paused")
                                    raf.write(buf, 0, n)
                                    done += n
                                    rt.bytesCounter.addAndGet(n.toLong())
                                    rt.chunkProgress[chunk.chunkIndex] = done
                                    chunk = chunk.copy(done = done, state = "RUNNING")
                                    val now = System.currentTimeMillis()
                                    if (now - rt.lastPersist >= 1000L) {
                                        rt.lastPersist = now
                                        updatePlayable(rt)
                                        persistProgress(task, rt, chunksFile, force = false, singleChunk = chunk)
                                    }
                                }
                            }
                        }
                    }
                }
                if (chunkSize >= 0 && done >= chunkSize) {
                    markChunkDone(task, rt, chunk, chunksFile)
                    return
                }
                if (chunkSize < 0) {
                    // 未知长度单流：读到 EOF 即完成
                    rt.chunkStates[chunk.chunkIndex] = "DONE"
                    chunk = chunk.copy(done = done, state = "DONE")
                    persistProgress(task, rt, chunksFile, force = true, singleChunk = chunk)
                    markChunkDone(task, rt, chunk, chunksFile)
                    return
                }
                // 连接提前结束，重试续传剩余部分
                throw IOException("连接提前结束 (done=$done/$chunkSize)")
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    try {
                        rt.chunkProgress[chunk.chunkIndex] = done
                        chunk = chunk.copy(done = done)
                        persistProgress(task, rt, chunksFile, force = true, singleChunk = chunk)
                    } catch (_: Throwable) { }
                }
                throw e
            } catch (e: FallbackRequiredException) {
                withContext(NonCancellable) {
                    rt.chunkProgress[chunk.chunkIndex] = done
                    try { persistProgress(task, rt, chunksFile, force = true, singleChunk = chunk.copy(done = done)) } catch (_: Throwable) { }
                }
                throw e
            } catch (e: ChunkFailureException) {
                withContext(NonCancellable) { try { persistProgress(task, rt, chunksFile, force = true, singleChunk = chunk.copy(done = done)) } catch (_: Throwable) { } }
                throw e
            } catch (e: ChunkHttpException) {
                if (!ErrorClassifier.isRetryable(e.code) || retry >= settings.retryCount) {
                    withContext(NonCancellable) { try { persistProgress(task, rt, chunksFile, force = true, singleChunk = chunk.copy(done = done)) } catch (_: Throwable) { } }
                    throw ChunkFailureException(e.code, e.message)
                }
                retry++
                rt.chunkStates[chunk.chunkIndex] = "RETRY"
                updateTaskField(task.id) { it.copy(retryCount = it.retryCount + 1) }
                delay(policy.delayFor(retry))
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) throw CancellationException("cancelled")
                val code = ErrorClassifier.fromThrowable(e)
                if (!ErrorClassifier.isRetryable(code) || retry >= settings.retryCount) {
                    withContext(NonCancellable) { try { persistProgress(task, rt, chunksFile, force = true, singleChunk = chunk.copy(done = done)) } catch (_: Throwable) { } }
                    throw ChunkFailureException(code, e.message)
                }
                retry++
                rt.chunkStates[chunk.chunkIndex] = "RETRY"
                updateTaskField(task.id) { it.copy(retryCount = it.retryCount + 1) }
                withContext(NonCancellable) { try { persistProgress(task, rt, chunksFile, force = true, singleChunk = chunk.copy(done = done)) } catch (_: Throwable) { } }
                delay(policy.delayFor(retry))
            }
        }
    }

    private suspend fun markChunkDone(task: TaskEntity, rt: Runtime, chunk: ChunkEntity, chunksFile: File) {
        val size = if (chunk.end >= 0) chunk.end - chunk.start else chunk.done
        rt.chunkProgress[chunk.chunkIndex] = size.coerceAtLeast(0)
        rt.chunkStates[chunk.chunkIndex] = "DONE"
        rt.bytesCounter.addAndGet(0)
        updatePlayable(rt)
        persistProgress(task, rt, chunksFile, force = true, singleChunk = chunk.copy(done = size, state = "DONE"))
        if (task.threads > 0) {
            // 不改变任务整体状态，仅落盘
        }
    }

    private fun updatePlayable(rt: Runtime) {
        var end = 0L
        val bounds = rt.chunkBounds.entries.sortedBy { it.key }
        if (bounds.isEmpty()) {
            // 兼容未记录 bounds 的旧运行时
            val indices = rt.chunkProgress.keys.sorted()
            for (idx in indices) {
                val done = rt.chunkProgress[idx] ?: 0
                end += done
                if (rt.chunkStates[idx] != "DONE" && !rt.singleStream) break
            }
            rt.playableEnd = end
            return
        }
        for ((idx, bound) in bounds) {
            val done = (rt.chunkProgress[idx] ?: 0L).coerceAtLeast(0)
            if (done <= 0) break
            val size = if (bound.second >= 0) bound.second - bound.first else -1L
            if (bound.first > end) break
            val chunkDone = if (size >= 0) done.coerceAtMost(size) else done
            end = maxOf(end, bound.first + chunkDone)
            if (size >= 0 && chunkDone < size) break
        }
        rt.playableEnd = end
    }

    private fun isPlayableMedia(task: TaskEntity, mime: String? = task.mimeType): Boolean {
        val m = mime?.lowercase().orEmpty()
        if (m.startsWith("video/") || m.startsWith("audio/")) return true
        val ext = task.name.substringAfterLast('.', "").lowercase()
        return ext in setOf("mp4", "mkv", "webm", "mov", "flv", "ts", "m4v", "3gp", "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")
    }

    private fun contiguousPrefixFromChunks(chunks: List<ChunkEntity>): Long {
        var end = 0L
        for (c in chunks.sortedBy { it.chunkIndex }) {
            val size = if (c.end >= 0) c.end - c.start else -1L
            if (c.done <= 0) break
            if (c.start > end) break
            val done = if (size >= 0) c.done.coerceAtMost(size) else c.done
            end = maxOf(end, c.start + done)
            if (size >= 0 && done < size) break
        }
        return end
    }

    /** 当前任务所有已下载字节区间（合并相邻区间），供本地代理边下边播按任意 Range 读取。 */
    fun downloadedRanges(taskId: String): List<LongRange> {
        val raw = mutableListOf<LongRange>()
        val rt = runtimes[taskId]
        if (rt != null && rt.chunkBounds.isNotEmpty()) {
            for ((idx, bound) in rt.chunkBounds.entries) {
                val done = (rt.chunkProgress[idx] ?: 0L).coerceAtLeast(0)
                if (done <= 0) continue
                val size = if (bound.second >= 0) bound.second - bound.first else -1L
                val len = if (size >= 0) done.coerceAtMost(size) else done
                if (len > 0) raw.add(bound.first until (bound.first + len))
            }
        } else {
            val chunks = try { kotlinx.coroutines.runBlocking { db.chunkDao().getByTask(taskId) } } catch (_: Throwable) { emptyList() }
            for (c in chunks) {
                val done = c.done.coerceAtLeast(0)
                if (done <= 0) continue
                val size = if (c.end >= 0) c.end - c.start else -1L
                val len = if (size >= 0) done.coerceAtMost(size) else done
                if (len > 0) raw.add(c.start until (c.start + len))
            }
        }
        if (raw.isEmpty()) return emptyList()
        val sorted = raw.sortedBy { it.first }
        val merged = mutableListOf<LongRange>()
        for (r in sorted) {
            if (merged.isEmpty()) { merged.add(r); continue }
            val last = merged.last()
            if (r.first <= last.last + 1) {
                val newEnd = maxOf(last.last, r.last)
                merged[merged.lastIndex] = last.first..newEnd
            } else merged.add(r)
        }
        return merged
    }

    fun btPlayableBytes(taskId: String): Long = btHandler?.playableBytes(taskId) ?: 0L

    suspend fun enableBtSequentialPreview(taskId: String) {
        try { btHandler?.enableSequentialPreview(taskId) } catch (_: Throwable) { }
    }

    private suspend fun persistProgress(
        task: TaskEntity, rt: Runtime, chunksFile: File, force: Boolean, singleChunk: ChunkEntity? = null
    ) {
        rt.persistMutex.withLock {
            val chunkEntities = db.chunkDao().getByTask(task.id)
            val updated = chunkEntities.map { c ->
                val done = rt.chunkProgress[c.chunkIndex] ?: c.done
                val state = rt.chunkStates[c.chunkIndex] ?: c.state
                c.copy(done = done, state = state)
            }.let { list ->
                if (singleChunk != null) list.map { if (it.chunkIndex == singleChunk.chunkIndex) it.copy(done = singleChunk.done, state = singleChunk.state) else it }
                else list
            }
            val totalDone = updated.sumOf { c -> if (c.end >= 0) c.done.coerceIn(0L, c.end - c.start) else c.done.coerceAtLeast(0) }
            if (updated.isNotEmpty()) db.chunkDao().insertAll(updated)
            updateTaskField(task.id) { it.copy(doneBytes = totalDone, updatedAt = now()) }
            writeChunksJson(chunksFile, updated)
            val snapshot = db.taskDao().getById(task.id)?.toSnapshot(rt.currentSpeed)
            if (snapshot != null) { try { onTaskProgress?.invoke(snapshot) } catch (_: Throwable) { } }
        }
    }

    private suspend fun persistFinalProgressQuiet(rt: Runtime) {
        try {
            val task = db.taskDao().getById(rt.taskId) ?: return
            val chunksFile = File(storage.taskTempDir(rt.taskId), "chunks.json")
            rt.persistMutex.withLock {
                val existing = db.chunkDao().getByTask(task.id)
                // BT / 流媒体 / FTP 没有分片记录，进度由各自执行器维护；此处不得回写为 0
                if (existing.isEmpty()) return@withLock
                val entities = existing.map { c ->
                    c.copy(done = rt.chunkProgress[c.chunkIndex] ?: c.done, state = rt.chunkStates[c.chunkIndex] ?: c.state)
                }
                val totalDone = entities.sumOf { c -> if (c.end >= 0) c.done.coerceIn(0L, c.end - c.start) else c.done.coerceAtLeast(0) }
                db.chunkDao().insertAll(entities)
                updateTaskField(task.id) { it.copy(doneBytes = totalDone, updatedAt = now()) }
                writeChunksJson(chunksFile, entities)
            }
        } catch (_: Throwable) { }
    }

    private fun writeChunksJson(file: File, chunks: List<ChunkEntity>) {
        try {
            val arr = JSONArray()
            chunks.forEach { c ->
                arr.put(JSONObject().apply {
                    put("index", c.chunkIndex); put("start", c.start); put("end", c.end)
                    put("done", c.done); put("state", c.state); put("retry", c.retry)
                })
            }
            val tmp = File(file.parentFile, "chunks.json.tmp")
            tmp.writeText(arr.toString())
            atomicReplace(tmp, file)
        } catch (t: Throwable) { FLog.w("ENG", "write chunks failed ${t.message}") }
    }

    private fun writeMetaJson(file: File, task: TaskEntity) {
        try {
            val obj = JSONObject().apply {
                put("id", task.id); put("url", task.url); put("name", task.name)
                put("size", task.size); put("threads", task.threads); put("mime", task.mimeType ?: "")
                put("etag", task.etag ?: ""); put("updatedAt", task.updatedAt)
            }
            val tmp = File(file.parentFile, "meta.json.tmp")
            tmp.writeText(obj.toString())
            atomicReplace(tmp, file)
        } catch (_: Throwable) { }
    }

    private fun atomicReplace(tmp: File, target: File) {
        try {
            java.nio.file.Files.move(
                tmp.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Throwable) {
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        }
    }

    private suspend fun finalizeHttpTask(taskId: String) {
        val task = db.taskDao().getById(taskId) ?: return
        val tempDir = storage.taskTempDir(taskId)
        val partFile = File(tempDir, "data.part")
        updateTaskField(taskId) { it.copy(status = TaskState.MERGING.name, updatedAt = now()) }
        val totalSize = if (task.size > 0) task.size else partFile.length()
        if (partFile.length() < totalSize) {
            throw ChunkFailureException(ErrorCode.ENG_NETWORK, "下载不完整 (${partFile.length()}/$totalSize)")
        }
        // 单流未知长度：裁剪到实际下载字节
        if (task.size <= 0) {
            RandomAccessFile(partFile, "rw").use { it.setLength(partFile.length()) }
        }
        val settings = settingsRepo.snapshot()
        val finalDir = storage.resolveDir(task.dir, task.mimeType, settings.saveByType)
        val finalFile = storage.uniqueFile(finalDir, task.name, task.conflictPolicy)
        if (finalFile.exists() && task.conflictPolicy == "OVERWRITE") finalFile.delete()
        val moved = try {
            if (!finalFile.parentFile?.exists()!!) finalFile.parentFile?.mkdirs()
            partFile.renameTo(finalFile).also { if (!it) copyFile(partFile, finalFile) }
        } catch (e: IOException) {
            throw ChunkFailureException(ErrorCode.ENG_IO, e.message)
        }
        if (!finalFile.exists()) throw ChunkFailureException(ErrorCode.ENG_IO, "无法写入目标文件")
        updateTaskField(taskId) { it.copy(status = TaskState.VERIFYING.name, updatedAt = now(), savePath = finalFile.absolutePath) }
        val expectedSize = if (task.size > 0) task.size else finalFile.length()
        val valid = try {
            IntegrityChecker.verify(finalFile, expectedSize, task.checksum, task.checksumAlgo)
        } catch (e: Exception) {
            throw ChunkFailureException(ErrorCode.ENG_IO, e.message)
        }
        if (!valid) {
            throw ChunkFailureException(ErrorCode.ENG_CHECKSUM, "完整性校验失败")
        }
        updateTaskField(taskId) {
            it.copy(
                status = TaskState.COMPLETED.name, doneBytes = finalFile.length(), size = finalFile.length(),
                updatedAt = now(), completedAt = now(), errorCode = null, errorDetail = null,
                savePath = finalFile.absolutePath
            )
        }
        try { if (settings.autoCleanParts) { tempDir.deleteRecursively() } else { partFile.delete() } } catch (_: Throwable) { }
        try { db.chunkDao().deleteByTask(taskId) } catch (_: Throwable) { }
        val done = db.taskDao().getById(taskId)
        if (done != null) {
            try { onTaskCompleted?.invoke(done, finalFile) } catch (t: Throwable) { FLog.e("ENG", "onCompleted error", t) }
        }
        FLog.i("ENG", "completed id=$taskId path=${finalFile.absolutePath}")
    }

    private fun copyFile(src: File, dst: File) {
        if (dst.exists()) dst.delete()
        src.inputStream().use { input -> dst.outputStream().use { output -> input.copyTo(output, 256 * 1024) } }
        src.delete()
    }

    private suspend fun executeFtp(task: TaskEntity, rt: Runtime) {
        updateTaskField(task.id) { it.copy(status = TaskState.CONNECTING.name, errorCode = null, updatedAt = now()) }
        val tempDir = storage.taskTempDir(task.id)
        val part = File(tempDir, "data.part")
        val existingDone = if (part.exists()) part.length() else 0L
        var total = task.size
        if (total <= 0) {
            total = FtpDownloader.size(task.url)
            if (total > 0) updateTaskField(task.id) { it.copy(size = total) }
        }
        val targetDir = storage.resolveDir(task.dir, task.mimeType, settingsRepo.snapshot().saveByType)
        val space = storage.checkSpace(targetDir, if (total > 0) total else 0)
        if (space is FlowResult.Failure) throw ChunkFailureException(space.code, space.detail)
        rt.totalSize = total
        val baseline = if (existingDone > 0) existingDone else 0L
        rt.playableEnd = baseline
        updateTaskField(task.id) { it.copy(status = TaskState.DOWNLOADING.name, doneBytes = baseline, size = total, updatedAt = now()) }
        val result = FtpDownloader.retrieve(task.url, part, existingDone) { n ->
            rt.bytesCounter.addAndGet(n)
            rt.playableEnd = part.length()
            val now = System.currentTimeMillis()
            if (now - rt.lastPersist > 1000) {
                rt.lastPersist = now
                val done = part.length()
                updateTaskField(task.id) { it.copy(doneBytes = done, updatedAt = now()) }
            }
            limiter.acquire(task.id, n.toInt())
        }
        when (result) {
            is FlowResult.Failure -> throw ChunkFailureException(result.code, result.detail)
            is FlowResult.Success -> {
                val finalDir = storage.resolveDir(task.dir, task.mimeType, settingsRepo.snapshot().saveByType)
                val finalFile = storage.uniqueFile(finalDir, task.name, task.conflictPolicy)
                if (!finalFile.parentFile?.exists()!!) finalFile.parentFile?.mkdirs()
                if (!part.renameTo(finalFile)) copyFile(part, finalFile)
                updateTaskField(task.id) {
                    it.copy(status = TaskState.COMPLETED.name, doneBytes = finalFile.length(), size = finalFile.length(), savePath = finalFile.absolutePath, completedAt = now(), updatedAt = now())
                }
                try { tempDir.deleteRecursively() } catch (_: Throwable) { }
                val done = db.taskDao().getById(task.id)
                if (done != null) onTaskCompleted?.invoke(done, finalFile)
            }
            else -> throw CancellationException("ftp cancelled")
        }
    }

    private suspend fun executeMedia(task: TaskEntity, rt: Runtime) {
        val handler = mediaHandler ?: throw ChunkFailureException(ErrorCode.BRW_PARSE, "流媒体处理模块未初始化")
        updateTaskField(task.id) { it.copy(status = TaskState.DOWNLOADING.name, errorCode = null, updatedAt = now()) }
        var lastReportedDone = 0L
        val result = handler.runTask(
            task,
            onProgress = { done, total ->
                val delta = (done - lastReportedDone).coerceAtLeast(0)
                lastReportedDone = done
                rt.bytesCounter.addAndGet(delta)
                rt.playableEnd = done
                rt.totalSize = total
                updateTaskField(task.id) { it.copy(doneBytes = done, size = if (total > 0) total else it.size, updatedAt = now()) }
            },
            onStatus = { status ->
                val target = try { TaskState.valueOf(status) } catch (_: Throwable) { null }
                if (target != null) updateTaskField(task.id) { it.copy(status = target.name, updatedAt = now()) }
            },
            isCancelled = { rt.pausedByUser || rt.cancelled }
        )
        when (result) {
            is FlowResult.Failure -> throw ChunkFailureException(result.code, result.detail)
            is FlowResult.Success -> {
                val path = result.data
                val file = File(path)
                updateTaskField(task.id) {
                    it.copy(status = TaskState.COMPLETED.name, doneBytes = file.length(), size = file.length(), savePath = path, completedAt = now(), updatedAt = now())
                }
                val done = db.taskDao().getById(task.id)
                if (done != null) onTaskCompleted?.invoke(done, file)
            }
            else -> throw CancellationException("media cancelled")
        }
    }

    private suspend fun executeBt(task: TaskEntity, rt: Runtime) {
        val handler = btHandler ?: throw ChunkFailureException(ErrorCode.BT_ENGINE_UNAVAILABLE, "BT 引擎未初始化")
        if (!handler.isAvailable()) throw ChunkFailureException(ErrorCode.BT_ENGINE_UNAVAILABLE, "当前设备架构不支持 BT 引擎")
        updateTaskField(task.id) { it.copy(status = TaskState.CONNECTING.name, errorCode = null, updatedAt = now()) }
        val result = handler.runTask(task) { update ->
            rt.totalSize = update.totalBytes
            rt.playableEnd = when {
                update.playableBytes > 0 -> update.playableBytes
                task.seqDownload -> estimatePlayable(update)
                else -> 0L
            }
            rt.currentSpeed = update.downloadSpeed
            rt.bytesCounter.set(update.doneBytes)
            val st = when (update.state) {
                "DOWNLOADING", "DOWNLOADING_METADATA" -> TaskState.DOWNLOADING
                "SEEDING" -> TaskState.DOWNLOADING
                "PAUSED" -> TaskState.PAUSED
                "FINISHED" -> TaskState.DOWNLOADING
                else -> TaskState.DOWNLOADING
            }
            updateTaskField(task.id) {
                it.copy(
                    status = st.name, doneBytes = update.doneBytes,
                    size = if (update.totalBytes > 0) update.totalBytes else it.size,
                    uploadedBytes = update.uploadedBytes, updatedAt = now()
                )
            }
            update.filesDone.forEach { (idx, done) ->
                try { db.btDao().updateFileProgress(task.id, idx, done) } catch (_: Throwable) { }
            }
            val speeds = _speeds.value.toMutableMap()
            speeds[task.id] = SpeedInfo(update.downloadSpeed, 0, -1, rt.playableEnd)
            _speeds.value = speeds
        }
        when (result) {
            is FlowResult.Failure -> throw ChunkFailureException(result.code, result.detail)
            is FlowResult.Success -> {
                val path = result.data
                val file = File(path)
                updateTaskField(task.id) {
                    it.copy(status = TaskState.COMPLETED.name, doneBytes = if (it.size > 0) it.size else file.length(), savePath = path, completedAt = now(), updatedAt = now())
                }
                val done = db.taskDao().getById(task.id)
                if (done != null) onTaskCompleted?.invoke(done, if (file.isDirectory) file else file)
            }
            else -> throw CancellationException("bt cancelled")
        }
    }

    private fun estimatePlayable(update: BtUpdate): Long {
        if (update.totalBytes <= 0) return 0
        // 顺序下载时进度即大致连续可播区间（保守取已下载字节）
        return (update.totalBytes * update.progress).toLong()
    }

    private suspend fun failTask(rt: Runtime, code: ErrorCode, detail: String?) {
        val task = db.taskDao().getById(rt.taskId) ?: return
        if (task.status == TaskState.DELETED.name || task.status == TaskState.COMPLETED.name) return
        // 用户暂停/取消导致的中断不标记失败
        if (rt.pausedByUser || rt.cancelled) return
        val current = task.state()
        if (current == TaskState.FAILED) return
        FLog.e("ENG", "task failed id=${task.id} code=${code.code} detail=$detail")
        updateTaskField(task.id) {
            it.copy(status = TaskState.FAILED.name, errorCode = code.code, errorDetail = detail ?: code.title, updatedAt = now())
        }
        val failed = db.taskDao().getById(task.id)
        if (failed != null) { try { onTaskFailed?.invoke(failed, code, detail) } catch (_: Throwable) { } }
    }

    override suspend fun pause(taskId: String) = withContext(Dispatchers.IO) { pauseInternal(taskId, byPolicy = false) }

    private suspend fun pauseInternal(taskId: String, byPolicy: Boolean, autoResume: Boolean = false) {
        val task = db.taskDao().getById(taskId) ?: return
        if (task.state() == TaskState.COMPLETED || task.state() == TaskState.DELETED) return
        // 用户手动暂停保持 pausedByUser=true；因 Wi-Fi 策略自动暂停的标记为可自动恢复
        val userPaused = !(byPolicy && autoResume)
        // 先落盘 PAUSED 状态，避免取消任务时 finally 触发 schedule() 把任务再次拉起
        updateTaskField(taskId) {
            if (it.state() == TaskState.COMPLETED) it
            else it.copy(status = TaskState.PAUSED.name, pausedByUser = userPaused, updatedAt = now())
        }
        val rt = runtimes[taskId]
        if (task.typeEnum() == TaskType.BT) {
            try { btHandler?.pause(taskId) } catch (_: Throwable) { }
        }
        if (rt != null) {
            rt.pausedByUser = true
            rt.activeCalls.forEach { try { it.cancel() } catch (_: Throwable) { } }
            val job = rt.job
            if (job != null) {
                withTimeoutOrNull(3000) { job.cancelAndJoin() }
            }
            if (rt.active) { rt.active = false }
            persistFinalProgressQuiet(rt)
        }
        // 取消过程中任务可能写回了 CONNECTING/DOWNLOADING，这里再次收敛为 PAUSED
        updateTaskField(taskId) {
            if (it.state() == TaskState.COMPLETED) it
            else it.copy(status = TaskState.PAUSED.name, pausedByUser = userPaused, updatedAt = now())
        }
        schedule()
    }

    override suspend fun resume(taskId: String) = withContext(Dispatchers.IO) {
        val task = db.taskDao().getById(taskId) ?: return@withContext
        if (task.status == TaskState.COMPLETED.name || task.status == TaskState.DELETED.name) return@withContext
        updateTaskField(taskId) { it.copy(status = TaskState.QUEUED.name, pausedByUser = false, errorCode = null, errorDetail = null, updatedAt = now()) }
        if (task.typeEnum() == TaskType.BT) {
            try { btHandler?.resume(taskId) } catch (_: Throwable) { }
        }
        try { DownloadService.start(context) } catch (_: Throwable) { }
        schedule()
    }

    override suspend fun cancel(taskId: String, deleteFiles: Boolean) = withContext(Dispatchers.IO) {
        val task = db.taskDao().getById(taskId) ?: return@withContext
        val rt = runtimes[taskId]
        if (rt != null) {
            rt.cancelled = true
            rt.activeCalls.forEach { try { it.cancel() } catch (_: Throwable) { } }
            rt.job?.let { withTimeoutOrNull(3000) { it.cancelAndJoin() } }
            rt.active = false
        }
        if (task.typeEnum() == TaskType.BT) {
            try { btHandler?.remove(taskId, deleteFiles) } catch (_: Throwable) { }
        }
        val tempDir = storage.taskTempDir(taskId)
        try { tempDir.deleteRecursively() } catch (_: Throwable) { }
        if (deleteFiles) {
            task.savePath?.let { path ->
                try {
                    val f = File(path)
                    if (f.isDirectory) f.deleteRecursively() else f.delete()
                } catch (_: Throwable) { }
            }
            try { db.mediaDao().getByTask(taskId).forEach { db.mediaDao().delete(it.id) } } catch (_: Throwable) { }
        }
        try { db.chunkDao().deleteByTask(taskId) } catch (_: Throwable) { }
        try { db.btDao().deleteFiles(taskId); db.btDao().deletePeers(taskId) } catch (_: Throwable) { }
        updateTaskField(taskId) { it.copy(status = TaskState.DELETED.name, errorCode = null, errorDetail = null, speedLimit = null, updatedAt = now()) }
        try { onTaskDeleted?.invoke(task) } catch (_: Throwable) { }
        runtimes.remove(taskId)
        schedule()
    }

    suspend fun purgeDeleted(taskId: String) {
        db.taskDao().delete(taskId)
        runtimes.remove(taskId)
    }

    override suspend fun retry(taskId: String) = withContext(Dispatchers.IO) {
        val task = db.taskDao().getById(taskId) ?: return@withContext
        if (task.state() == TaskState.DELETED) return@withContext
        updateTaskField(taskId) { it.copy(status = TaskState.QUEUED.name, errorCode = null, errorDetail = null, pausedByUser = false, retryCount = 0, updatedAt = now()) }
        try { DownloadService.start(context) } catch (_: Throwable) { }
        schedule()
    }

    override suspend fun reDownload(taskId: String) = withContext(Dispatchers.IO) {
        val task = db.taskDao().getById(taskId) ?: return@withContext
        val rt = runtimes[taskId]
        rt?.activeCalls?.forEach { try { it.cancel() } catch (_: Throwable) { } }
        rt?.job?.cancelAndJoin()
        runtimes.remove(taskId)
        task.savePath?.let { try { File(it).delete() } catch (_: Throwable) { } }
        try { storage.taskTempDir(taskId).deleteRecursively() } catch (_: Throwable) { }
        db.chunkDao().deleteByTask(taskId)
        db.btDao().deleteFiles(taskId); db.btDao().deletePeers(taskId)
        if (task.typeEnum() == TaskType.BT) { try { btHandler?.remove(taskId, true) } catch (_: Throwable) { } }
        updateTaskField(taskId) {
            it.copy(status = TaskState.QUEUED.name, doneBytes = 0, uploadedBytes = 0, errorCode = null, errorDetail = null, savePath = null, completedAt = null, pausedByUser = false, retryCount = 0, updatedAt = now())
        }
        try { DownloadService.start(context) } catch (_: Throwable) { }
        schedule()
    }

    override suspend fun setSpeedLimit(taskId: String?, bytesPerSec: Long?) = withContext(Dispatchers.IO) {
        if (taskId == null) {
            limiter.setGlobalLimit(bytesPerSec)
        } else {
            limiter.setTaskLimit(taskId, bytesPerSec)
            updateTaskField(taskId) { it.copy(speedLimit = bytesPerSec?.takeIf { b -> b > 0 }) }
        }
    }

    override suspend fun startAll() = withContext(Dispatchers.IO) {
        val unfinished = db.taskDao().getUnfinished()
        unfinished.forEach { t ->
            if (t.status == TaskState.PAUSED.name || t.status == TaskState.FAILED.name || t.status == TaskState.QUEUED.name) {
                updateTaskField(t.id) { it.copy(status = TaskState.QUEUED.name, pausedByUser = false, errorCode = null, updatedAt = now()) }
            }
        }
        try { DownloadService.start(context) } catch (_: Throwable) { }
        schedule()
    }

    override suspend fun pauseAll() = withContext(Dispatchers.IO) {
        val unfinished = db.taskDao().getUnfinished()
        // 先统一落盘 PAUSED，避免逐个取消时旧任务 finally 把后续排队任务启动
        unfinished.forEach { t ->
            updateTaskField(t.id) {
                if (it.state() == TaskState.COMPLETED || it.state() == TaskState.DELETED) it
                else it.copy(status = TaskState.PAUSED.name, pausedByUser = true, updatedAt = now())
            }
        }
        for (t in unfinished) {
            val rt = runtimes[t.id]
            if (t.typeEnum() == TaskType.BT) {
                try { btHandler?.pause(t.id) } catch (_: Throwable) { }
            }
            if (rt != null) {
                rt.pausedByUser = true
                rt.activeCalls.forEach { try { it.cancel() } catch (_: Throwable) { } }
                val job = rt.job
                if (job != null) withTimeoutOrNull(3000) { job.cancelAndJoin() }
                if (rt.active) rt.active = false
                persistFinalProgressQuiet(rt)
            }
        }
        updateTaskFieldAllQueuedPaused()
        // 收敛取消过程中可能被写回的其他未完成状态
        db.taskDao().getUnfinished().forEach { t ->
            if (t.status != TaskState.PAUSED.name) {
                db.taskDao().update(t.copy(status = TaskState.PAUSED.name, pausedByUser = true, updatedAt = now()))
            }
        }
        schedule()
    }

    private suspend fun updateTaskFieldAllQueuedPaused() {
        db.taskDao().getAll().forEach { t ->
            if (t.status == TaskState.QUEUED.name || t.status == TaskState.CONNECTING.name) {
                db.taskDao().update(t.copy(status = TaskState.PAUSED.name, pausedByUser = true, updatedAt = now()))
            }
        }
    }

    suspend fun reorder(taskId: String, newOrder: Long) = updateTaskField(taskId) { it.copy(queueOrder = newOrder, updatedAt = now()) }
    suspend fun setPriority(taskId: String, priority: Int) = updateTaskField(taskId) { it.copy(priority = priority, updatedAt = now()) }
    suspend fun rename(taskId: String, newName: String) = withContext(Dispatchers.IO) {
        val t = db.taskDao().getById(taskId) ?: return@withContext
        val safeNew = newName.trim()
        if (safeNew.isBlank()) return@withContext
        var newSavePath = t.savePath
        val oldPath = t.savePath
        if (t.status == TaskState.COMPLETED.name && oldPath != null) {
            val oldFile = File(oldPath)
            if (oldFile.exists() && oldFile.isFile) {
                val ext = oldFile.extension.let { if (it.isBlank()) "" else ".$it" }
                val targetName = if (safeNew.contains('.')) safeNew else safeNew + ext
                val target = storage.uniqueFile(oldFile.parentFile ?: storage.defaultDir(), targetName, "RENAME")
                if (target.absolutePath != oldFile.absolutePath) {
                    val ok = oldFile.renameTo(target) || try { oldFile.copyTo(target, overwrite = true); oldFile.delete(); true } catch (_: Throwable) { false }
                    if (ok) newSavePath = target.absolutePath
                }
            }
        }
        updateTaskField(taskId) { it.copy(name = safeNew, savePath = newSavePath, updatedAt = now()) }
    }

    suspend fun moveDir(taskId: String, newDir: String) = withContext(Dispatchers.IO) {
        val t = db.taskDao().getById(taskId) ?: return@withContext
        var newSavePath = t.savePath
        if (t.status == TaskState.COMPLETED.name && !t.savePath.isNullOrBlank()) {
            val oldFile = File(t.savePath!!)
            if (oldFile.exists() && oldFile.isFile) {
                val settings = settingsRepo.snapshot()
                val targetDir = storage.resolveDir(newDir, t.mimeType, settings.saveByType)
                val target = storage.uniqueFile(targetDir, oldFile.name, "RENAME")
                if (target.absolutePath != oldFile.absolutePath) {
                    val ok = oldFile.renameTo(target) || try { oldFile.copyTo(target, overwrite = true); oldFile.delete(); true } catch (_: Throwable) { false }
                    if (ok) newSavePath = target.absolutePath
                }
            }
        }
        updateTaskField(taskId) { it.copy(dir = newDir, savePath = newSavePath, updatedAt = now()) }
    }
    suspend fun updateTask(id: String, transform: (TaskEntity) -> TaskEntity) = updateTaskField(id, transform)

    suspend fun updateTaskField(id: String, transform: (TaskEntity) -> TaskEntity) {
        val current = db.taskDao().getById(id) ?: return
        try { db.taskDao().update(transform(current)) } catch (t: Throwable) { FLog.e("ENG", "update task failed", t) }
    }

    private fun now() = System.currentTimeMillis()

    private suspend fun ticker() {
        var tick = 0
        while (true) {
            try {
                delay(500)
                tick++
                val speedMap = _speeds.value.toMutableMap()
                var totalSpeed = 0L
                for ((id, rt) in runtimes) {
                    val bytes = rt.bytesCounter.get()
                    val delta = (bytes - rt.lastBytes).coerceAtLeast(0)
                    rt.lastBytes = bytes
                    val speed = delta * 2
                    rt.currentSpeed = if (rt.active) speed else 0
                    if (rt.active) totalSpeed += rt.currentSpeed
                    val task = db.taskDao().getById(id)
                    val remaining = if (task != null && task.size > 0) (task.size - task.doneBytes).coerceAtLeast(0) else -1
                    val eta = if (rt.currentSpeed > 0 && remaining >= 0) remaining / rt.currentSpeed else -1
                    speedMap[id] = SpeedInfo(rt.currentSpeed, totalSpeed, eta, rt.playableEnd)
                    if (rt.active) {
                        val deque = samples.getOrPut(id) { ArrayDeque() }
                        synchronized(deque) {
                            deque.addLast(rt.currentSpeed)
                            while (deque.size > 60) deque.removeFirst()
                        }
                    }
                }
                val allDeque = samples.getOrPut("*") { ArrayDeque() }
                synchronized(allDeque) {
                    allDeque.addLast(totalSpeed)
                    while (allDeque.size > 60) allDeque.removeFirst()
                }
                _speeds.value = speedMap
                _totalSpeed.value = totalSpeed
                if (tick % 2 == 0) refreshCounters()
                if (tick % 10 == 0) checkLowBattery()
            } catch (e: CancellationException) { throw e }
            catch (t: Throwable) { FLog.w("ENG", "ticker error ${t.message}") }
        }
    }

    private suspend fun refreshCounters() {
        try {
            val all = db.taskDao().getAll()
            _counters.value = EngineCounters(
                downloading = all.count { it.status == TaskState.DOWNLOADING.name || it.status == TaskState.CONNECTING.name },
                queued = all.count { it.status == TaskState.QUEUED.name },
                done = all.count { it.status == TaskState.COMPLETED.name },
                failed = all.count { it.status == TaskState.FAILED.name },
                globalSpeed = _totalSpeed.value
            )
        } catch (_: Throwable) { }
    }

    private suspend fun checkLowBattery() {
        val settings = settingsRepo.snapshot()
        if (!settings.pauseOnLowBattery) return
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (pm.isPowerSaveMode) {
            val now = System.currentTimeMillis()
            if (now - lastLowBatteryPause < 30_000) return
            lastLowBatteryPause = now
            for (rt in runtimes.values.filter { it.active }) {
                val task = db.taskDao().getById(rt.taskId) ?: continue
                if (task.typeEnum() != TaskType.BT) pauseInternal(rt.taskId, byPolicy = true)
            }
        }
    }

    /** 调度规则执行（由 ScheduleReceiver / 定时循环调用）。 */
    suspend fun evaluateScheduleRules() {
        try {
            val rules = db.statsDao().observeSchedules().first().filter { it.enabled }
            val cal = java.util.Calendar.getInstance()
            val minute = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
            val dayBit = 1 shl cal.get(java.util.Calendar.DAY_OF_WEEK)
            var activeLimit: Long? = null
            for (rule in rules) {
                if (rule.daysMask != 0 && (rule.daysMask and dayBit) == 0) continue
                val inWindow = if (rule.startMinute <= rule.endMinute) minute in rule.startMinute until rule.endMinute
                else minute >= rule.startMinute || minute < rule.endMinute
                if (!inWindow) continue
                when (rule.action) {
                    "START" -> if (db.taskDao().getUnfinished().any { it.status == TaskState.PAUSED.name && !it.pausedByUser }) startAll()
                    "PAUSE" -> pauseAll()
                    "LIMIT" -> if (rule.speedBytes > 0) activeLimit = minOf(activeLimit ?: Long.MAX_VALUE, rule.speedBytes)
                }
            }
            // 时段内按最低限速档执行；离开时段后撤销计划限速，恢复手动/网络策略档位
            limiter.setScheduleLimit(activeLimit)
        } catch (t: Throwable) { FLog.w("ENG", "schedule eval failed ${t.message}") }
    }

    /** 供播放器/代理读取当前已下载连续区间（以分片记录为准）。 */
    suspend fun playableEnd(taskId: String): Long {
        val rt = runtimes[taskId]
        if (rt != null) return rt.playableEnd
        val chunks = db.chunkDao().getByTask(taskId)
        if (chunks.isNotEmpty()) return ResumeCoordinator.playableEnd(chunks)
        val task = db.taskDao().getById(taskId)
        return if (task?.status == TaskState.COMPLETED.name) task.size.coerceAtLeast(0) else 0
    }

    suspend fun supportsSequentialPlayback(taskId: String): Boolean {
        val task = db.taskDao().getById(taskId) ?: return false
        return task.typeEnum() == TaskType.BT && task.seqDownload
    }

    suspend fun getTask(taskId: String): TaskEntity? = db.taskDao().getById(taskId)
}
