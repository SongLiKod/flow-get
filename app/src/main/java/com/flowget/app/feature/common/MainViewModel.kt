package com.flowget.app.feature.common

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flowget.app.FlowgetApp
import com.flowget.app.core.bt.TorrentParser
import com.flowget.app.core.bt.TorrentPreview
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.IdGenerator
import com.flowget.app.core.download.BatchImportItem
import com.flowget.app.core.download.BatchImporter
import com.flowget.app.core.download.DownloadRequest
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.network.ProbeResult
import com.flowget.app.core.network.RangeProbe
import com.flowget.app.data.db.MediaItemEntity
import com.flowget.app.data.db.TaskEntity
import com.flowget.app.data.settings.AppSettings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val container: com.flowget.app.AppContainer get() = (getApplication<FlowgetApp>()).container
    val db get() = container.db
    val engine get() = container.engine
    val settingsRepo get() = container.settingsRepo

    val messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val pendingBrowserUrl = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val pendingNetdiskLink = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val pendingTorrentPreview = MutableSharedFlow<TorrentImport>(replay = 1, extraBufferCapacity = 2)
    val pendingPlayTask = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 2)
    val pendingShortVideo = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 2)
    val pendingNetdiskText get() = container.pendingNetdiskText
    val pendingSearchKeyword get() = container.pendingSearchKeyword
    val pendingAddLink get() = container.pendingAddLink
    val pendingBrowserText get() = container.pendingBrowserText
    val pendingShortVideoText get() = container.pendingShortVideoText

    val tasks: StateFlow<List<com.flowget.app.core.download.TaskSnapshot>> =
        engine.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val totalSpeed: StateFlow<Long> = engine.totalSpeed()
    val counters = engine.counters()
    val settings: StateFlow<AppSettings> =
        settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, container.settingsCache)
    val mediaItems: StateFlow<List<MediaItemEntity>> =
        db.mediaDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun toast(message: String) {
        messages.tryEmit(message)
    }

    suspend fun probe(url: String, headers: Map<String, String> = emptyMap(), referer: String? = null, cookie: String? = null): FlowResult<ProbeResult> =
        RangeProbe.probe(url, headers, referer, cookie)

    fun enqueue(req: DownloadRequest, onResult: (FlowResult<String>) -> Unit = {}) {
        viewModelScope.launch {
            val res = engine.enqueue(req)
            if (res is FlowResult.Failure) toast("${res.code.title}：${res.detail ?: res.code.suggestion}")
            onResult(res)
        }
    }

    fun enqueueAllText(text: String, dir: String? = null, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val items = BatchImporter.parseText(text).filter { it.valid }
            var ok = 0
            items.forEach { item ->
                val type = when (item.kind) {
                    "BT" -> TaskType.BT
                    "FTP" -> TaskType.FTP
                    "M3U8" -> TaskType.M3U8
                    "DASH" -> TaskType.DASH
                    else -> TaskType.HTTP
                }
                val res = engine.enqueue(DownloadRequest(url = item.normalizedUrl, type = type, dir = dir))
                if (res is FlowResult.Success) ok++ else toast("${item.raw.take(40)} 添加失败：${(res as? FlowResult.Failure)?.code?.title ?: "错误"}")
            }
            onDone(ok)
        }
    }

    data class TorrentImport(
        val bytes: ByteArray,
        val fileName: String,
        val preview: TorrentPreview
    )

    fun prepareTorrent(bytes: ByteArray, fileName: String) {
        val parsed = TorrentParser.parse(bytes)
        if (parsed is FlowResult.Success) {
            pendingTorrentPreview.tryEmit(TorrentImport(bytes, fileName, parsed.data))
        } else {
            toast("种子解析失败：${(parsed as FlowResult.Failure).detail ?: parsed.code.title}")
        }
    }

    fun addTorrentImport(import: TorrentImport, selected: Map<Int, Pair<Boolean, Int>>, seq: Boolean, dir: String?, tags: String?, onDone: (String?) -> Unit = {}) {
        viewModelScope.launch {
            try {
                val btDir = File(getApplication<Application>().filesDir, "bt").apply { mkdirs() }
                val saved = File(btDir, "import_${IdGenerator.newId()}.torrent")
                saved.writeBytes(import.bytes)
                val res = engine.enqueue(
                    DownloadRequest(
                        url = TorrentParser.buildMagnet(import.preview.infoHash, import.preview.name, import.preview.trackers),
                        name = import.preview.name,
                        dir = dir,
                        type = TaskType.BT,
                        seqDownload = seq,
                        tags = tags,
                        sourceInfo = "localTorrentPath=${saved.absolutePath}",
                        size = import.preview.totalSize,
                        conflictPolicy = "RENAME"
                    )
                )
                if (res is FlowResult.Success) {
                    val id = res.data
                    val entities = import.preview.files.map { f ->
                        val sel = selected[f.index]
                        com.flowget.app.data.db.BtFileEntity(
                            taskId = id, fileIndex = f.index, path = f.path, size = f.size,
                            selected = sel?.first ?: true, priority = sel?.second ?: 2
                        )
                    }
                    db.btDao().insertFiles(entities)
                    toast("已添加 BT 任务：${import.preview.name}")
                    onDone(id)
                } else {
                    val fail = res as FlowResult.Failure
                    toast("添加失败：${fail.code.title}")
                    onDone(null)
                }
            } catch (t: Throwable) {
                toast("添加失败：${t.message}")
                onDone(null)
            }
        }
    }

    fun openInBrowser(url: String) {
        pendingBrowserUrl.tryEmit(url)
        pendingBrowserText.value = url
    }

    fun openNetdisk(text: String) {
        pendingNetdiskLink.tryEmit(text)
        pendingNetdiskText.value = text
    }

    fun playTask(taskId: String) {
        pendingPlayTask.tryEmit(taskId)
    }

    fun openShortVideo(text: String) {
        pendingShortVideo.tryEmit(text)
        pendingShortVideoText.value = text
    }
}
