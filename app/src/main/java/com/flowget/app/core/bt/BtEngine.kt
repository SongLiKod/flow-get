package com.flowget.app.core.bt

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.download.BtTaskHandler
import com.flowget.app.core.download.BtUpdate
import com.flowget.app.core.download.StorageGateway
import com.flowget.app.core.network.NetworkMonitor
import com.flowget.app.data.db.AppDatabase
import com.flowget.app.data.db.BtFileEntity
import com.flowget.app.data.db.BtPeerEntity
import com.flowget.app.data.db.TaskEntity
import com.flowget.app.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.InfoHash
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.swig.settings_pack
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** libtorrent4j 封装：DHT/PEX/LPD、文件选择、顺序下载、做种、Tracker、Peer 详情、种子导出。 */
class BtEngine(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsRepo: SettingsRepository,
    private val storage: StorageGateway,
    private val networkMonitor: NetworkMonitor
) : BtTaskHandler {
    private val sessionMutex = Mutex()
    private var session: SessionManager? = null
    private var initFailed = false
    private val handles = ConcurrentHashMap<String, TorrentHandle>() // taskId -> handle
    private val torrentInfos = ConcurrentHashMap<String, TorrentInfo>() // taskId -> metadata
    private val playablePrefix = ConcurrentHashMap<String, Long>() // taskId -> 连续可播字节数
    private val infoHashes = ConcurrentHashMap<String, Sha1Hash>() // taskId -> sha1
    private val torrentFiles = ConcurrentHashMap<String, File>() // taskId -> .torrent path
    private val stopSeeding = ConcurrentHashMap.newKeySet<String>()
    private val pausedTasks = ConcurrentHashMap.newKeySet<String>()
    private var lastPeerSnapshot = 0L

    private fun torrentDir(): File = File(context.filesDir, "bt").apply { if (!exists()) mkdirs() }

    override fun isAvailable(): Boolean = !initFailed

    private suspend fun ensureSession(): SessionManager? = sessionMutex.withLock {
        if (session != null) return session
        if (initFailed) return null
        try {
            val settings = settingsRepo.snapshot()
            val sp = SettingsPack.defaultSettings()
            sp.setEnableDht(settings.btDhtEnabled)
            sp.activeDownloads(settings.concurrentTasks.coerceIn(1, 16))
                 .activeSeeds(settings.concurrentTasks.coerceIn(1, 16))
                 .connectionsLimit(300)
                 .downloadRateLimit(settings.globalSpeedLimit.toInt().coerceAtLeast(0))
                 .uploadRateLimit(settings.btUploadLimit.toInt().coerceAtLeast(0))
            try {
                sp.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), settings.btLpdEnabled)
                sp.setString(
                    settings_pack.string_types.listen_interfaces.swigValue(),
                    "0.0.0.0:${settings.btPort.coerceIn(1024, 65535)}"
                )
                sp.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
                sp.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
                val enc = when (settings.btEncryption.lowercase()) {
                    "disabled" -> 0
                    "forced" -> 2
                    else -> 1
                }
                sp.setInteger(settings_pack.int_types.out_enc_policy.swigValue(), enc)
                sp.setInteger(settings_pack.int_types.in_enc_policy.swigValue(), enc)
                sp.setInteger(settings_pack.int_types.allowed_enc_level.swigValue(), 3)
                sp.setInteger(settings_pack.int_types.alert_mask.swigValue(), 0x7fffffff)
                if (settings.proxyEnabled && settings.proxyHost.isNotBlank() && settings.proxyPort > 0) {
                    val proxyType = when {
                        settings.proxyType.equals("SOCKS", true) && settings.proxyUser.isNotBlank() -> 3
                        settings.proxyType.equals("SOCKS", true) -> 2
                        settings.proxyUser.isNotBlank() -> 5
                        else -> 4
                    }
                    sp.setInteger(settings_pack.int_types.proxy_type.swigValue(), proxyType)
                    sp.setInteger(settings_pack.int_types.proxy_port.swigValue(), settings.proxyPort)
                    sp.setString(settings_pack.string_types.proxy_hostname.swigValue(), settings.proxyHost)
                    if (settings.proxyUser.isNotBlank()) {
                        sp.setString(settings_pack.string_types.proxy_username.swigValue(), settings.proxyUser)
                        sp.setString(settings_pack.string_types.proxy_password.swigValue(), settings.proxyPass)
                    }
                }
            } catch (t: Throwable) { FLog.w("BT", "some settings not applied: ${t.message}") }
            val s = SessionManager()
            s.addListener(object : AlertListener {
                override fun types(): IntArray = intArrayOf()
                override fun alert(alert: org.libtorrent4j.alerts.Alert<*>) {
                    FLog.d("BT", "alert=${alert.type()}")
                }
            })
            s.start(SessionParams(sp))
            session = s
            FLog.i("BT", "libtorrent session started dht=${settings.btDhtEnabled} port=${settings.btPort}")
            s
        } catch (t: Throwable) {
            FLog.e("BT", "libtorrent init failed: ${t.javaClass.simpleName} ${t.message}")
            if (t is LinkageError || t is UnsatisfiedLinkError) initFailed = true
            null
        }
    }

    override suspend fun runTask(task: TaskEntity, onUpdate: suspend (BtUpdate) -> Unit): FlowResult<String> {
        val s = ensureSession() ?: return FlowResult.Failure(ErrorCode.BT_ENGINE_UNAVAILABLE, "BT 原生引擎加载失败")
        pausedTasks.remove(task.id)
        stopSeeding.remove(task.id)
        return try {
            val settings = settingsRepo.snapshot()
            val saveDir = storage.resolveDir(task.dir, null, false)
            val torrentBytes: ByteArray = loadOrFetchTorrent(s, task) ?: return FlowResult.Failure(ErrorCode.BT_METADATA_TIMEOUT, "获取磁力元数据超时")
            val torrentInfo = try { TorrentInfo(torrentBytes) } catch (e: Throwable) {
                return FlowResult.Failure(ErrorCode.BT_PARSE, e.message)
            }
            if (!torrentInfo.isValid) return FlowResult.Failure(ErrorCode.BT_PARSE, "种子文件无效")

            val infoHash: Sha1Hash = torrentInfo.infoHash()
            infoHashes[task.id] = infoHash
            torrentInfos[task.id] = torrentInfo
            playablePrefix.putIfAbsent(task.id, 0L)

            var files = db.btDao().getFiles(task.id)
            if (files.isEmpty()) {
                val fs = torrentInfo.files()
                val list = (0 until fs.numFiles()).map { i ->
                    BtFileEntity(task.id, i, fs.filePath(i), fs.fileSize(i), selected = true, priority = 2)
                }
                db.btDao().insertFiles(list)
                files = list
            }
            val totalSize = torrentInfo.totalSize().takeIf { it > 0 } ?: files.sumOf { it.size }
            val space = storage.checkSpace(saveDir, totalSize)
            if (space is FlowResult.Failure) return FlowResult.Failure(space.code, space.detail)

            var handle = s.find(infoHash)
            if (handle == null || !handle.isValid) {
                val priorities = Array(torrentInfo.numFiles()) { i ->
                    val f = files.firstOrNull { it.fileIndex == i }
                    if (f == null || !f.selected) Priority.IGNORE else priorityOf(f.priority)
                }
                val flags = buildFlags(task, settings)
                s.download(torrentInfo, saveDir, null, priorities, null, flags)
                var attempts = 0
                while (attempts < 30) {
                    delay(200)
                    handle = s.find(infoHash)
                    if (handle != null && handle.isValid) break
                    attempts++
                }
            }
            if (handle == null || !handle.isValid) return FlowResult.Failure(ErrorCode.BT_ADD, "无法创建 BT 任务")
            handles[task.id] = handle
            try { handle.resume() } catch (_: Throwable) { }

            // 应用文件优先级
            val priorities = Array(torrentInfo.numFiles()) { i ->
                val f = files.firstOrNull { it.fileIndex == i }
                if (f == null || !f.selected) Priority.IGNORE else priorityOf(f.priority)
            }
            try { handle.prioritizeFiles(priorities) } catch (_: Throwable) { }
            // 顺序下载
            try {
                if (task.seqDownload) handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                else handle.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            } catch (_: Throwable) { }
            // 额外 Tracker
            val extraTrackers = (task.trackerExtra ?: "").split('\n', ',', ' ')
                .map { it.trim() }.filter { it.startsWith("http") || it.startsWith("udp") || it.startsWith("wss") }
            val magnetTrackers = if (task.url.startsWith("magnet:", true)) MagnetParser.trackers(task.url) else emptyList()
            (extraTrackers + magnetTrackers).distinct().forEach { tr ->
                try { handle.addTracker(AnnounceEntry(tr)) } catch (_: Throwable) { }
            }
            if (task.uploadLimit != null && task.uploadLimit > 0) {
                try { handle.setUploadLimit(task.uploadLimit.toInt()) } catch (_: Throwable) { }
            }
            try { if (!settings.btDhtEnabled) handle.setFlags(TorrentFlags.DISABLE_DHT, TorrentFlags.DISABLE_DHT) } catch (_: Throwable) { }
            try { if (!settings.btPexEnabled) handle.setFlags(TorrentFlags.DISABLE_PEX, TorrentFlags.DISABLE_PEX) } catch (_: Throwable) { }
            try { if (!settings.btLpdEnabled) handle.setFlags(TorrentFlags.DISABLE_LSD, TorrentFlags.DISABLE_LSD) } catch (_: Throwable) { }

            var finishedAt = 0L
            var lastUpdate = 0L
            var lastSaved = 0L
            while (true) {
                if (pausedTasks.contains(task.id)) return FlowResult.Cancelled
                val status = try { handle.status() } catch (e: Throwable) {
                    return FlowResult.Failure(ErrorCode.BT_ADD, e.message)
                }
                val stateName = status.state()?.name ?: "DOWNLOADING"
                val totalWanted = status.totalWanted().takeIf { it > 0 } ?: totalSize
                val done = status.totalDone().coerceAtLeast(0)
                val progress = status.progress().coerceIn(0f, 1f)
                val now = System.currentTimeMillis()
                if (now - lastUpdate >= 800) {
                    lastUpdate = now
                    val fileProgress = try { handle.fileProgress() } catch (_: Throwable) { LongArray(0) }
                    val map = mutableMapOf<Int, Long>()
                    files.forEachIndexed { idx, f -> if (idx < fileProgress.size) map[f.fileIndex] = fileProgress[idx] }
                    val playable = computeContiguousPlayable(torrentInfo, files, handle, status)
                    playablePrefix[task.id] = playable
                    onUpdate(
                        BtUpdate(
                            doneBytes = done, totalBytes = totalWanted, downloadSpeed = status.downloadRate().toLong(),
                            uploadSpeed = status.uploadRate().toLong(), uploadedBytes = status.totalUpload().coerceAtLeast(0),
                            peers = status.numPeers(), seeds = status.numSeeds(), progress = progress,
                            state = stateName, filesDone = map, playableBytes = playable
                        )
                    )
                    // 节点快照（每 2 秒）
                    if (now - lastPeerSnapshot >= 2000) {
                        lastPeerSnapshot = now
                        try { snapshotPeers(task.id, handle) } catch (_: Throwable) { }
                    }
                    if (now - lastSaved >= 15_000) {
                        lastSaved = now
                        try { handle.saveResumeData() } catch (_: Throwable) { }
                    }
                }
                if (stateName == "FINISHED" || stateName == "SEEDING" || progress >= 0.999f || status.isFinished) {
                    if (finishedAt == 0L) {
                        finishedAt = now
                        // 触发一次最终进度
                        val fileProgress = try { handle.fileProgress() } catch (_: Throwable) { LongArray(0) }
                        val map = mutableMapOf<Int, Long>()
                        files.forEachIndexed { idx, f -> if (idx < fileProgress.size) map[f.fileIndex] = fileProgress[idx] }
                        onUpdate(BtUpdate(totalWanted, totalWanted, 0, status.uploadRate().toLong(), status.totalUpload(), status.numPeers(), status.numSeeds(), 1f, "FINISHED", map))
                    }
                    val shouldSeed = task.seedingEnabled && !stopSeeding.contains(task.id) &&
                        (!settings.seedOnlyChargingWifi || isChargingAndWifi())
                    if (!shouldSeed) break
                    val ratio = if (done > 0) status.totalUpload().toDouble() / done.toDouble() else 0.0
                    val elapsedMin = (System.currentTimeMillis() - finishedAt) / 60000.0
                    if (task.seedRatioLimit > 0 && ratio >= task.seedRatioLimit) break
                    if (task.seedTimeLimitMin > 0 && elapsedMin >= task.seedTimeLimitMin) break
                    if (task.seedRatioLimit <= 0 && task.seedTimeLimitMin <= 0 && ratio > 8.0) break
                }
                delay(300)
            }
            try { handle.pause() } catch (_: Throwable) { }
            FlowResult.Success(determineOutputPath(torrentInfo, saveDir, files))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            FLog.e("BT", "runTask failed ${task.id}", e)
            FlowResult.Failure(ErrorCode.BT_ADD, e.message)
        }
    }

    private suspend fun loadOrFetchTorrent(s: SessionManager, task: TaskEntity): ByteArray? = withContext(Dispatchers.IO) {
        val saved = File(torrentDir(), "${task.id}.torrent")
        if (saved.exists() && saved.length() > 0) return@withContext saved.readBytes()
        // 本地导入的种子文件
        val sourceInfo = task.sourceInfo ?: ""
        val localPath = sourceInfo.substringAfter("localTorrentPath=", "").substringBefore(';')
        if (localPath.isNotBlank()) {
            val f = File(localPath)
            if (f.exists()) {
                val bytes = f.readBytes()
                try { saved.writeBytes(bytes) } catch (_: Throwable) { }
                return@withContext bytes
            }
        }
        if (task.url.startsWith("magnet:?", true)) {
            val metadataDir = File(torrentDir(), "meta_${task.id}").apply { mkdirs() }
            val bytes = try {
                s.fetchMagnet(task.url, 90, metadataDir)
            } catch (t: Throwable) {
                FLog.w("BT", "fetchMagnet failed: ${t.message}")
                null
            } finally {
                try { metadataDir.deleteRecursively() } catch (_: Throwable) { }
            }
            if (bytes != null && bytes.isNotEmpty()) {
                try { saved.writeBytes(bytes) } catch (_: Throwable) { }
                return@withContext bytes
            }
        }
        null
    }

    private fun buildFlags(task: TaskEntity, settings: com.flowget.app.data.settings.AppSettings): torrent_flags_t {
        var flags = torrent_flags_t()
        if (task.seqDownload) flags = flags.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        if (!settings.btPexEnabled) flags = flags.or_(TorrentFlags.DISABLE_PEX)
        if (!settings.btDhtEnabled) flags = flags.or_(TorrentFlags.DISABLE_DHT)
        if (!settings.btLpdEnabled) flags = flags.or_(TorrentFlags.DISABLE_LSD)
        return flags
    }

    private fun priorityOf(p: Int): Priority = when (p) {
        0 -> Priority.IGNORE
        1 -> Priority.LOW
        3 -> Priority.TOP_PRIORITY
        else -> Priority.DEFAULT
    }

    private suspend fun snapshotPeers(taskId: String, handle: TorrentHandle) {
        val list = handle.peerInfo()
        if (list.isEmpty()) { db.btDao().deletePeers(taskId); return }
        val now = System.currentTimeMillis()
        val entities = list.take(100).map { p ->
            BtPeerEntity(
                taskId = taskId, addr = p.ip(), client = p.client().orEmpty(),
                down = p.downSpeed().toLong(), up = p.upSpeed().toLong(),
                source = sourceName(p.source()), progress = p.progress(), capturedAt = now
            )
        }
        db.btDao().deletePeers(taskId)
        db.btDao().insertPeers(entities)
        db.btDao().cleanupPeers(now - 10 * 60_000)
    }

    private fun sourceName(src: Byte): String {
        val v = src.toInt()
        return when {
            v and 1 != 0 -> "Tracker"
            v and 2 != 0 -> "DHT"
            v and 4 != 0 -> "PEX"
            v and 8 != 0 -> "LSD"
            else -> "Peer"
        }
    }

    private fun isChargingAndWifi(): Boolean {
        val wifi = networkMonitor.isWifi()
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val charging = bm?.isCharging == true
        return wifi && charging
    }

    /** 计算当前选中最大文件从文件头开始的连续完整分片字节数，避免把稀疏缺口误判为可播数据。 */
    private fun computeContiguousPlayable(
        info: TorrentInfo,
        files: List<BtFileEntity>,
        handle: TorrentHandle,
        status: TorrentStatus
    ): Long {
        val target = files.filter { it.selected }.sortedByDescending { it.size }.firstOrNull()
            ?: files.maxByOrNull { it.size } ?: return 0L
        val idx = target.fileIndex
        val fs = info.files()
        if (idx < 0 || idx >= fs.numFiles()) return 0L
        val fileSize = fs.fileSize(idx)
        if (fileSize <= 0) return 0L
        val firstPiece = fs.pieceIndexAtFile(idx)
        val lastPiece = fs.lastPieceIndexAtFile(idx)
        val pieces = try {
            val p = status.pieces()
            if (p.size() > 0) p else handle.status(TorrentHandle.QUERY_PIECES).pieces()
        } catch (_: Throwable) { null }
        if (pieces == null || pieces.size() == 0) return 0L
        if (firstPiece < 0 || firstPiece >= pieces.size() || !pieces.getBit(firstPiece)) return 0L
        var missing = -1
        for (p in firstPiece..lastPiece) {
            if (p >= pieces.size() || !pieces.getBit(p)) { missing = p; break }
        }
        if (missing < 0) return fileSize
        val pieceLength = info.pieceLength().toLong().coerceAtLeast(1L)
        val fileStart = fs.fileOffset(idx)
        val endOffset = missing.toLong() * pieceLength - fileStart
        return endOffset.coerceIn(0L, fileSize)
    }

    override fun playableBytes(taskId: String): Long = playablePrefix[taskId] ?: 0L

    override suspend fun enableSequentialPreview(taskId: String) {
        val handle = handles[taskId] ?: return
        try {
            handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD, TorrentFlags.SEQUENTIAL_DOWNLOAD)
        } catch (t: Throwable) { FLog.w("BT", "enable sequential failed: ${t.message}") }
        // 把选中媒体文件开头若干分片设为最高优先级并加截止时间，尽快补齐可播前缀
        try {
            val info = torrentInfos[taskId] ?: return
            val files = db.btDao().getFiles(taskId)
            val target = files.filter { it.selected }.maxByOrNull { it.size } ?: return
            val fs = info.files()
            if (target.fileIndex < 0 || target.fileIndex >= fs.numFiles()) return
            val first = fs.pieceIndexAtFile(target.fileIndex)
            val last = fs.lastPieceIndexAtFile(target.fileIndex)
            if (first < 0) return
            val end = minOf(last, first + 7)
            for (p in first..end) {
                try {
                    handle.piecePriority(p, Priority.TOP_PRIORITY)
                    handle.setPieceDeadline(p, 1000)
                } catch (_: Throwable) { }
            }
        } catch (t: Throwable) { FLog.w("BT", "preview priority failed: ${t.message}") }
    }

    private fun determineOutputPath(info: TorrentInfo, saveDir: File, files: List<BtFileEntity>): String {
        val fs = info.files()
        if (fs.numFiles() == 1) return File(saveDir, fs.filePath(0)).absolutePath
        val selected = files.filter { it.selected }.sortedByDescending { it.size }
        val first = selected.firstOrNull()?.path ?: fs.filePath(0)
        return File(saveDir, first).absolutePath.takeIf { File(it).exists() } ?: saveDir.absolutePath
    }

    override suspend fun pause(taskId: String) {
        pausedTasks.add(taskId)
        handles[taskId]?.let { try { it.pause() } catch (_: Throwable) { } }
    }

    override suspend fun resume(taskId: String) {
        pausedTasks.remove(taskId)
        handles[taskId]?.let { try { it.resume() } catch (_: Throwable) { } }
    }

    override suspend fun remove(taskId: String, deleteFiles: Boolean) {
        pausedTasks.add(taskId)
        stopSeeding.add(taskId)
        val handle = handles.remove(taskId)
        torrentInfos.remove(taskId)
        playablePrefix.remove(taskId)
        val hash = infoHashes.remove(taskId)
        if (handle != null) {
            try {
                val s = session
                if (s != null) {
                    s.remove(handle)
                }
            } catch (t: Throwable) { FLog.w("BT", "remove handle failed ${t.message}") }
        }
        if (deleteFiles) {
            try {
                val task = db.taskDao().getById(taskId)
                val savedTorrent = File(torrentDir(), "$taskId.torrent")
                task?.let { t ->
                    val dir = storage.resolveDir(t.dir, null, false).canonicalFile
                    val info = if (savedTorrent.exists()) {
                        try { TorrentInfo(savedTorrent) } catch (_: Throwable) { null }
                    } else null
                    val targetName = info?.name()?.takeIf { it.isNotBlank() } ?: t.name
                    if (targetName.isNotBlank()) {
                        val target = File(dir, targetName).canonicalFile
                        if (target.path.startsWith(dir.path + File.separator)) target.deleteRecursively()
                    }
                }
                if (savedTorrent.exists()) savedTorrent.delete()
            } catch (t: Throwable) { FLog.w("BT", "delete files failed: ${t.message}") }
        }
        handle?.let { try { it.pause() } catch (_: Throwable) { } }
        torrentFiles.remove(taskId)?.let { if (deleteFiles) it.delete() }
    }

    override suspend fun setFileSelection(taskId: String, selected: List<Pair<Int, Int>>) {
        val handle = handles[taskId]
        val task = db.taskDao().getById(taskId)
        val files = db.btDao().getFiles(taskId)
        val updated = files.map { f ->
            val hit = selected.firstOrNull { it.first == f.fileIndex }
            if (hit != null) f.copy(selected = hit.second > 0, priority = if (hit.second > 0) hit.second else 0) else f.copy(selected = false, priority = 0)
        }
        db.btDao().insertFiles(updated)
        if (handle != null) {
            updated.forEach { f ->
                try { handle.filePriority(f.fileIndex, if (f.selected) priorityOf(f.priority) else Priority.IGNORE) } catch (_: Throwable) { }
            }
            try {
                if (task?.seqDownload == true) handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD, TorrentFlags.SEQUENTIAL_DOWNLOAD)
            } catch (_: Throwable) { }
        }
    }

    suspend fun stopSeeding(taskId: String) {
        stopSeeding.add(taskId)
        handles[taskId]?.let { try { it.pause() } catch (_: Throwable) { } }
    }

    suspend fun trackers(taskId: String): List<String> {
        val handle = handles[taskId] ?: return emptyList()
        return try { handle.trackers().map { it.url() } } catch (_: Throwable) { emptyList() }
    }

    suspend fun addTracker(taskId: String, url: String): Boolean {
        val handle = handles[taskId] ?: return false
        return try { handle.addTracker(AnnounceEntry(url.trim())); true } catch (_: Throwable) { false }
    }

    suspend fun exportTorrent(taskId: String, dest: File): Boolean {
        val src = File(torrentDir(), "$taskId.torrent")
        if (!src.exists()) return false
        return try { src.copyTo(dest, overwrite = true); true } catch (_: Throwable) { false }
    }

    suspend fun setDownloadLimit(taskId: String, bytesPerSec: Long) {
        handles[taskId]?.let { try { it.setDownloadLimit(bytesPerSec.toInt()) } catch (_: Throwable) { } }
    }

    suspend fun setUploadLimit(taskId: String, bytesPerSec: Long) {
        handles[taskId]?.let { try { it.setUploadLimit(bytesPerSec.toInt()) } catch (_: Throwable) { } }
    }

    suspend fun torrentPreviewFromSaved(taskId: String): TorrentPreview? {
        val src = File(torrentDir(), "$taskId.torrent")
        if (!src.exists()) return null
        return (TorrentParser.parse(src.readBytes()) as? FlowResult.Success)?.data
    }

    fun shutdown() {
        try { session?.stop() } catch (_: Throwable) { }
        session = null
    }
}
