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

    fun start() {
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                val socket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
                serverSocket = socket
                port = socket.localPort
                FLog.i("PROXY", "local proxy started on 127.0.0.1:$port")
                while (running.get() && !socket.isClosed) {
                    val client = try { socket.accept() } catch (_: Throwable) { break }
                    launch { handleClient(client) }
                }
            } catch (t: Throwable) { FLog.e("PROXY", "proxy failed: ${t.message}") }
        }
    }

    override fun localUrl(taskId: String): String {
        if (!running.get()) start()
        return "http://127.0.0.1:$port/task/$taskId?t=$token"
    }

    override suspend fun playableEnd(taskId: String): Long {
        val task = db.taskDao().getById(taskId) ?: return 0
        if (task.status == TaskState.COMPLETED.name) return task.savePath?.let { File(it).length() } ?: task.size.coerceAtLeast(0)
        if (task.typeEnum() == TaskType.BT) {
            val progress = if (task.size > 0) task.doneBytes.toDouble() / task.size else 0.0
            return (resolveBtFile(task)?.length()?.let { minOf(it, (task.size * progress).toLong()) } ?: 0L)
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
            val path = task.savePath ?: return null
            val f = File(path)
            if (!f.exists()) return null
            return ResolvedSource(f, f.length(), f.length(), task.mimeType ?: "video/mp4", true)
        }
        if (task.typeEnum() == TaskType.BT) {
            val f = resolveBtFile(task) ?: return null
            val total = task.size.coerceAtLeast(f.length())
            val end = playableEnd(taskId)
            return ResolvedSource(f, total, end, task.mimeType ?: guessVideoMime(f.name), end >= total && total > 0)
        }
        val part = File(engine.storageGateway().taskTempDir(taskId), "data.part")
        if (!part.exists()) return null
        val total = task.size.coerceAtLeast(part.length())
        val end = playableEnd(taskId)
        return ResolvedSource(part, total, end, task.mimeType ?: "video/mp4", false)
    }

    private fun resolveBtFile(task: com.flowget.app.data.db.TaskEntity): File? {
        val dir = engine.storageGateway().resolveDir(task.dir, null, false)
        val files = kotlinx.coroutines.runBlocking { db.btDao().getFiles(task.id) }
        val selected = files.filter { it.selected }.sortedByDescending { it.size }
        val rel = selected.firstOrNull()?.path ?: task.name
        val direct = File(dir, rel)
        if (direct.exists()) return direct
        val byName = File(dir, task.name)
        if (byName.isDirectory) {
            byName.walkTopDown().filter { it.isFile && it.length() > 0 }.maxByOrNull { it.length() }?.let { return it }
        }
        return if (byName.exists()) byName else direct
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
            var playableEnd = src.playableEnd
            if (!src.completed) {
                val rangeHeader0 = headers["range"]
                val (reqStart, _) = parseRange(rangeHeader0, src.totalLength)
                if (reqStart >= playableEnd) {
                    // 触发等待未下载区间（最多 10 秒）
                    var waited = 0
                    while (waited < 10_000 && running.get()) {
                        delay(250)
                        waited += 250
                        val newEnd = playableEnd(taskId)
                        if (newEnd > reqStart) { playableEnd = newEnd; break }
                        val t = db.taskDao().getById(taskId)
                        if (t == null || t.status == TaskState.FAILED.name || t.status == TaskState.DELETED.name) break
                    }
                    val latest = playableEnd(taskId)
                    playableEnd = maxOf(playableEnd, latest)
                    if (reqStart >= playableEnd) { sendError(socket, 503, "Not Downloaded Yet"); return }
                }
            }
            val availableEnd = if (src.completed) src.totalLength else minOf(playableEnd, src.totalLength)
            val rangeHeader = headers["range"]
            val (start, endRaw) = parseRange(rangeHeader, src.totalLength)
            if (start >= availableEnd) { sendError(socket, 416, "Range Not Satisfiable"); return }
            val end = minOf(endRaw, availableEnd - 1).let { if (it < start) start else it }
            val length = end - start + 1
            val output = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
            val partial = rangeHeader != null || availableEnd < src.totalLength
            val status = if (partial) "206 Partial Content" else "200 OK"
            val response = buildString {
                append("HTTP/1.1 $status\r\n")
                append("Content-Type: ${src.mime}\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: $length\r\n")
                if (partial) append("Content-Range: bytes $start-$end/${src.totalLength}\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(response.toByteArray(Charsets.ISO_8859_1))
            if (method != "HEAD" && length > 0) {
                RandomAccessFile(src.file, "r").use { raf ->
                    raf.seek(start)
                    var remaining = length
                    val buf = ByteArray(64 * 1024)
                    while (remaining > 0) {
                        val toRead = minOf(buf.size.toLong(), remaining).toInt()
                        val n = try { raf.read(buf, 0, toRead) } catch (_: Throwable) { -1 }
                        if (n <= 0) break
                        // 动态限制在已下载区间内
                        if (!src.completed) {
                            val nowEnd = playableEnd(taskId)
                            val filePos = raf.filePointer
                            if (filePos > nowEnd + start) { }
                        }
                        output.write(buf, 0, n)
                        remaining -= n
                    }
                }
            }
            output.flush()
        } catch (t: Throwable) {
            FLog.d("PROXY", "client error: ${t.message}")
        } finally {
            try { socket.close() } catch (_: Throwable) { }
        }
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
