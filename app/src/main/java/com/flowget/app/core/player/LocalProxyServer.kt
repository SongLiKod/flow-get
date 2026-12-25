package com.flowget.app.core.player

import android.content.Context
import com.flowget.app.core.common.FLog
import com.flowget.app.core.download.DownloadEngineImpl
import com.flowget.app.core.download.ResumeCoordinator
import com.flowget.app.core.download.TaskState
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.download.typeEnum
import com.flowget.app.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** 边下边播数据源接口。 */
interface PlaybackSource {
    fun playableRanges(taskId: String): Flow<List<LongRange>>
    fun localUrl(taskId: String): String
    suspend fun playableEnd(taskId: String): Long
    fun stop()
}

/** 可播区间计算：依据分片位图计算连续可读区间。 */
object PlayableRange {
    fun fromChunks(chunks: List<com.flowget.app.data.db.ChunkEntity>): List<LongRange> {
        val ranges = mutableListOf<LongRange>()
        var currentStart = -1L
        var currentEnd = -1L
        for (c in chunks.sortedBy { it.chunkIndex }) {
            val doneEnd = c.start + c.done
            val complete = c.state == "DONE" || (c.end >= 0 && doneEnd >= c.end)
            if (c.done > 0) {
                if (currentStart < 0) { currentStart = c.start; currentEnd = doneEnd }
                else if (c.start <= currentEnd) currentEnd = maxOf(currentEnd, doneEnd)
                else { ranges.add(currentStart until currentEnd); currentStart = c.start; currentEnd = doneEnd }
                if (!complete) break
            } else break
        }
        if (currentStart >= 0 && currentEnd > currentStart) ranges.add(currentStart until currentEnd)
        return ranges
    }

    fun contiguousEnd(chunks: List<com.flowget.app.data.db.ChunkEntity>): Long =
        fromChunks(chunks).lastOrNull()?.last?.plus(1) ?: 0L
}

/**
 * 本地回环代理服务：仅监听 127.0.0.1，随机端口 + 一次性 token。
 * 已下载区间返回 206；未下载区间触发等待并挂起（超时 10s 返回 503）；支持 HEAD。
 */
class LocalProxyServer(
    private val context: Context,
    private val db: AppDatabase,
    private val engine: DownloadEngineImpl
) : PlaybackSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val token = UUID.randomUUID().toString().replace("-", "")
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var port: Int = 0

    @Synchronized
    fun start() {
        if (running.get() && serverSocket?.isClosed == false) return
        try {
            // 同步绑定端口，确保 localUrl() 第一次调用就能拿到有效端口
            val socket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
            serverSocket = socket
            port = socket.localPort
            running.set(true)
            FLog.i("PROXY", "local proxy started on 127.0.0.1:$port")
            scope.launch {
                while (running.get() && !socket.isClosed) {
                    val client = try { socket.accept() } catch (_: Throwable) { break }
                    launch { handleClient(client) }
                }
            }
        } catch (t: Throwable) {
            running.set(false)
            FLog.e("PROXY", "proxy failed: ${t.message}")
        }
    }

    override fun localUrl(taskId: String): String {
        if (!running.get() || serverSocket?.isClosed != false) start()
        return if (port > 0) "http://127.0.0.1:$port/task/$taskId?t=$token" else ""
    }

    override suspend fun playableEnd(taskId: String): Long {
        val task = db.taskDao().getById(taskId) ?: return 0
        if (task.status == TaskState.COMPLETED.name) {
            val f = task.savePath?.let { File(it) }
            return if (f != null && f.isFile) f.length() else task.size.coerceAtLeast(0)
        }
        if (task.typeEnum() == TaskType.BT) {
            val info = resolveBtFileInfo(task) ?: return 0
            val contiguous = engine.btPlayableBytes(taskId)
            if (contiguous > 0) return contiguous.coerceIn(0L, info.size)
            return 0L
        }
        val rtEnd = engine.playableEnd(taskId)
        if (rtEnd > 0) return rtEnd
        val chunks = db.chunkDao().getByTask(taskId)
        return PlayableRange.contiguousEnd(chunks)
    }

    override fun playableRanges(taskId: String): Flow<List<LongRange>> = flow {
        while (scope.isActive) {
            val end = playableEnd(taskId)
            emit(if (end > 0) listOf(0L until end) else emptyList())
            val task = db.taskDao().getById(taskId)
            if (task?.status == TaskState.COMPLETED.name || task?.status == TaskState.FAILED.name || task?.status == TaskState.DELETED.name) break
            delay(500)
        }
    }

    private data class ResolvedSource(val file: File, val totalLength: Long, val playableEnd: Long, val mime: String, val completed: Boolean)

    private suspend fun resolveSource(taskId: String): ResolvedSource? {
        val task = db.taskDao().getById(taskId) ?: return null
        if (task.status == TaskState.COMPLETED.name) {
            if (task.typeEnum() == TaskType.BT) {
                val info = resolveBtFileInfo(task) ?: return null
                val size = info.size.coerceAtLeast(info.file.length()).coerceAtLeast(1)
                return ResolvedSource(info.file, size, size, task.mimeType ?: guessVideoMime(info.file.name), true)
            }
            val path = task.savePath ?: return null
            val f = File(path)
            if (!f.exists() || !f.isFile) return null
            return ResolvedSource(f, f.length(), f.length(), task.mimeType ?: "video/mp4", true)
        }
        if (task.typeEnum() == TaskType.BT) {
            val info = resolveBtFileInfo(task) ?: return null
            val f = info.file
            val total = info.size.coerceAtLeast(1)
            val end = playableEnd(taskId).coerceIn(0L, total)
            return ResolvedSource(f, total, end, task.mimeType ?: guessVideoMime(f.name), end >= total && total > 0)
        }
        val part = File(engine.storageGateway().taskTempDir(taskId), "data.part")
        if (!part.exists()) return null
        val total = if (task.size > 0) task.size else part.length().coerceAtLeast(1)
        val end = playableEnd(taskId).coerceIn(0L, total)
        return ResolvedSource(part, total, end, task.mimeType ?: "video/mp4", false)
    }

    private data class BtFileInfo(val file: File, val entity: com.flowget.app.data.db.BtFileEntity?, val size: Long)

    private suspend fun resolveBtFileInfo(task: com.flowget.app.data.db.TaskEntity): BtFileInfo? {
        val dir = engine.storageGateway().resolveDir(task.dir, null, false)
        val files = db.btDao().getFiles(task.id)
        val selected = files.filter { it.selected }.sortedByDescending { it.size }
        val entity = selected.firstOrNull()
        val rel = entity?.path ?: task.name
        val direct = File(dir, rel)
        if (direct.exists() && direct.isFile) {
            return BtFileInfo(direct, entity, entity?.size?.takeIf { it > 0 } ?: direct.length())
        }
        val byName = File(dir, task.name)
        if (byName.isDirectory) {
            val biggest = byName.walkTopDown().filter { it.isFile && it.length() > 0 }.maxByOrNull { it.length() }
            if (biggest != null) {
                val match = selected.firstOrNull { it.path.endsWith(biggest.name) || biggest.absolutePath.endsWith(it.path) }
                return BtFileInfo(biggest, match, match?.size?.takeIf { it > 0 } ?: biggest.length())
            }
        }
        if (byName.exists() && byName.isFile) return BtFileInfo(byName, entity, entity?.size?.takeIf { it > 0 } ?: byName.length())
        return null
    }

    private fun guessVideoMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "ts" -> "video/mp2t"
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        else -> "application/octet-stream"
    }

    private suspend fun handleClient(socket: Socket) {
        if (!scope.isActive) return
        try {
            socket.soTimeout = 15_000
            val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val requestLine = input.readLine() ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
            val uri = java.net.URI("http://127.0.0.1$target")
            val query = uri.query.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            if (query["t"] != token) { sendError(socket, 403, "Forbidden"); return }
            val path = uri.path
            val taskId = path.removePrefix("/task/").removePrefix("/").substringBefore('/')
            if (!path.startsWith("/task/") || taskId.isBlank()) { sendError(socket, 404, "Not Found"); return }
            val task = db.taskDao().getById(taskId)
            if (task == null) { sendError(socket, 404, "Task Not Found"); return }
            if (task.status == TaskState.DELETED.name) { sendError(socket, 410, "Deleted"); return }
            var source = resolveSource(taskId)
            if (source == null) {
                // 尚未创建分片文件，等待一小段时间
                for (i in 0 until 20) {
                    delay(300)
                    source = resolveSource(taskId)
                    if (source != null) break
                }
            }
            val src = source ?: run { sendError(socket, 503, "No Data Yet"); return }
            val rangeHeader = headers["range"]
            val (start, endRaw) = parseRange(rangeHeader, src.totalLength)
            val end = if (rangeHeader == null) src.totalLength - 1 else endRaw.coerceIn(start, src.totalLength - 1)
            if (start < 0 || start >= src.totalLength) { sendError(socket, 416, "Range Not Satisfiable"); return }

            var ranges = availableRanges(taskId, src)
            // 非 faststart MP4：头部与尾部 moov 已下载时，构造虚拟快速启动流（moov 前置 + stco/co64 偏移修正）
            var virtualMap: Mp4FastStart.VirtualMap? = null
            if (task.status != TaskState.COMPLETED.name && task.typeEnum() != TaskType.BT && looksLikeMp4(task.name, src.mime)) {
                virtualMap = Mp4FastStart.build(src.file, ranges, src.totalLength)
            }
            fun effectiveRanges(orig: List<LongRange>): List<LongRange> =
                virtualMap?.mapRanges(orig) ?: orig

            // 等待请求起点所在区间可读（下载进行中允许短暂等待新分片写入）
            var effRanges = effectiveRanges(ranges)
            val waitBegin = System.currentTimeMillis()
            while (contiguousEndFrom(effRanges, start) <= start) {
                val nowTask = db.taskDao().getById(taskId)
                if (nowTask == null || nowTask.status == TaskState.DELETED.name || nowTask.status == TaskState.FAILED.name) {
                    sendError(socket, 503, "Not Downloaded Yet"); return
                }
                if (System.currentTimeMillis() - waitBegin > 15_000) {
                    sendError(socket, 503, "Not Downloaded Yet"); return
                }
                delay(150)
                ranges = availableRanges(taskId, src)
                effRanges = effectiveRanges(ranges)
            }

            val length = end - start + 1
            val output = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
            val hasRange = rangeHeader != null
            val status = if (hasRange) "206 Partial Content" else "200 OK"
            val response = buildString {
                append("HTTP/1.1 $status\r\n")
                append("Content-Type: ${src.mime}\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: $length\r\n")
                if (hasRange) append("Content-Range: bytes $start-$end/${src.totalLength}\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n")
                append("Cache-Control: no-store\r\n\r\n")
            }
            output.write(response.toByteArray(Charsets.ISO_8859_1))
            output.flush()
            if (method == "HEAD" || length <= 0) return

            var raf: RandomAccessFile? = null
            try {
                raf = RandomAccessFile(src.file, "r")
                val map = virtualMap
                if (map == null) raf.seek(start)
                var pos = start
                val buf = ByteArray(64 * 1024)
                var lastDataAt = System.currentTimeMillis()
                var lastRangeCheck = 0L
                var availableEnd = contiguousEndFrom(effRanges, pos)
                while (pos <= end && running.get() && scope.isActive) {
                    val now = System.currentTimeMillis()
                    if (pos >= availableEnd || now - lastRangeCheck > 250) {
                        lastRangeCheck = now
                        ranges = availableRanges(taskId, src)
                        effRanges = effectiveRanges(ranges)
                        availableEnd = contiguousEndFrom(effRanges, pos)
                    }
                    if (pos >= availableEnd) {
                        val nowTask = db.taskDao().getById(taskId)
                        if (nowTask == null || nowTask.status == TaskState.DELETED.name || nowTask.status == TaskState.FAILED.name) break
                        if (nowTask.status == TaskState.COMPLETED.name) {
                            availableEnd = src.totalLength
                        } else if (now - lastDataAt > 20_000) {
                            break
                        } else {
                            delay(120)
                            continue
                        }
                    }
                    val toSend = minOf(availableEnd - pos, (end - pos + 1), buf.size.toLong()).toInt()
                    if (toSend <= 0) { delay(80); continue }
                    val n = if (map != null) map.read(raf, pos, buf, toSend)
                    else try { raf.read(buf, 0, toSend) } catch (_: Throwable) { -1 }
                    if (n <= 0) break
                    output.write(buf, 0, n)
                    output.flush()
                    pos += n
                    lastDataAt = System.currentTimeMillis()
                }
            } finally {
                try { raf?.close() } catch (_: Throwable) { }
            }
        } catch (t: Throwable) {
            FLog.d("PROXY", "client error: ${t.message}")
        } finally {
            try { socket.close() } catch (_: Throwable) { }
        }
    }

    private fun looksLikeMp4(name: String, mime: String): Boolean {
        val m = mime.lowercase()
        if (m.contains("mp4") || m.contains("quicktime")) return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf("mp4", "m4v", "mov")
    }

    private suspend fun availableRanges(taskId: String, src: ResolvedSource): List<LongRange> {
        if (src.completed) return listOf(0L until src.totalLength.coerceAtLeast(1))
        val task = db.taskDao().getById(taskId)
        if (task?.status == TaskState.COMPLETED.name) return listOf(0L until src.totalLength.coerceAtLeast(1))
        return if (task?.typeEnum() == TaskType.BT) {
            val end = playableEnd(taskId).coerceIn(0L, src.totalLength)
            if (end > 0) listOf(0L until end) else emptyList()
        } else {
            engine.downloadedRanges(taskId).filter { it.last >= 0 }
        }
    }

    private fun contiguousEndFrom(ranges: List<LongRange>, pos: Long): Long {
        for (r in ranges) {
            if (pos in r) return r.last + 1
            if (r.first > pos) break
        }
        return pos
    }

    private fun parseRange(header: String?, total: Long): Pair<Long, Long> {
        if (header.isNullOrBlank()) return 0L to (total - 1).coerceAtLeast(0)
        val m = Regex("bytes=(\\d*)-(\\d*)").find(header)
        if (m == null) return 0L to (total - 1).coerceAtLeast(0)
        val startStr = m.groupValues[1]
        val endStr = m.groupValues[2]
        var start = startStr.toLongOrNull() ?: 0L
        var end = endStr.toLongOrNull() ?: (total - 1)
        if (startStr.isBlank() && endStr.isNotBlank()) {
            val suffix = endStr.toLongOrNull() ?: 0L
            start = (total - suffix).coerceAtLeast(0)
            end = total - 1
        }
        if (total > 0) {
            start = start.coerceIn(0, (total - 1).coerceAtLeast(0))
            end = end.coerceIn(start, (total - 1).coerceAtLeast(0))
        }
        return start to end
    }

    private fun sendError(socket: Socket, code: Int, message: String) {
        try {
            val body = message.toByteArray()
            val resp = "HTTP/1.1 $code $message\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().write(resp.toByteArray())
            socket.getOutputStream().write(body)
            socket.getOutputStream().flush()
        } catch (_: Throwable) { }
    }

    override fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Throwable) { }
        serverSocket = null
    }
}

/** 播放历史与续播持久化。 */
class PlaybackHistory(private val db: AppDatabase) {
    suspend fun savePosition(mediaId: String, positionMs: Long) {
        db.mediaDao().saveHistory(com.flowget.app.data.db.PlayHistoryEntity(mediaId, positionMs, System.currentTimeMillis()))
    }

    suspend fun position(mediaId: String): Long = db.mediaDao().getHistory(mediaId)?.positionMs ?: 0L

    suspend fun clear() = db.mediaDao().clearHistory()
}
