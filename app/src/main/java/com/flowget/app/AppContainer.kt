package com.flowget.app

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.flowget.app.core.api.ApiConfigRepository
import com.flowget.app.core.bt.BtEngine
import com.flowget.app.core.bt.BtLinkValidator
import com.flowget.app.core.bt.RssEngine
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.IdGenerator
import com.flowget.app.core.download.DownloadEngineImpl
import com.flowget.app.core.download.StorageGateway
import com.flowget.app.core.file.VaultMigrator
import com.flowget.app.core.file.VaultStore
import com.flowget.app.core.media.MediaDownloader
import com.flowget.app.core.media.MediaCategory
import com.flowget.app.core.media.MediaProbe
import com.flowget.app.core.media.MediaTypeResolver
import com.flowget.app.core.netdisk.NetdiskAuthStore
import com.flowget.app.core.netdisk.NetdiskService
import com.flowget.app.core.network.BandwidthLimiter
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.core.network.NetworkMonitor
import com.flowget.app.core.player.CastController
import com.flowget.app.core.player.LocalProxyServer
import com.flowget.app.core.player.PlaybackHistory
import com.flowget.app.core.search.ImageSearchEngine
import com.flowget.app.core.search.SearchAggregator
import com.flowget.app.core.search.SearchSourceManager
import com.flowget.app.core.sniffer.AdapterRegistry
import com.flowget.app.core.sniffer.DoubaoAdapter
import com.flowget.app.core.sniffer.ShortVideoParser
import com.flowget.app.core.sniffer.WechatChannelsAdapter
import com.flowget.app.core.task.Diagnostics
import com.flowget.app.core.task.DownloadNotifier
import com.flowget.app.core.task.UsageStats
import com.flowget.app.data.db.AppDatabase
import com.flowget.app.data.db.MediaItemEntity
import com.flowget.app.data.db.TaskEntity
import com.flowget.app.data.settings.AppSettings
import com.flowget.app.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** 手工依赖装配容器（进程内单例），持有引擎、仓储与工具，供 Service/Receiver/UI 共享。 */
class AppContainer(private val context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val db: AppDatabase = AppDatabase.get(context)
    val settingsRepo = SettingsRepository(context)
    val apiConfigRepo = ApiConfigRepository(settingsRepo)
    @Volatile var settingsCache: AppSettings = AppSettings()
    val storage = StorageGateway(context)
    val limiter = BandwidthLimiter()
    val networkMonitor = NetworkMonitor(context)
    val engine = DownloadEngineImpl(context, db, settingsRepo, storage, limiter, networkMonitor)
    val btEngine = BtEngine(context, db, settingsRepo, storage, networkMonitor)
    val btLinkValidator = BtLinkValidator(context)
    val mediaDownloader = MediaDownloader(storage, settingsRepo, limiter)
    val rssEngine = RssEngine(db, engine)
    val searchManager = SearchSourceManager(db)
    val searchAggregator = SearchAggregator(db, settingsRepo, apiConfigRepo)
    val proxyServer = LocalProxyServer(context, db, engine)
    val playbackHistory = PlaybackHistory(db)
    val vaultStore = VaultStore(context, db)
    val vaultMigrator = VaultMigrator(vaultStore)
    val netdiskAuthStore = NetdiskAuthStore(context)
    val netdiskService = NetdiskService(netdiskAuthStore, apiConfigRepo)
    val imageSearchEngine = ImageSearchEngine(db, settingsRepo, apiConfigRepo)
    val castController = CastController()
    val shortVideoParser = ShortVideoParser(apiConfigRepo).also {
        // 视频号直链解析复用内置浏览器里用户自己的元宝网页登录态，不绕过登录
        AdapterRegistry.addOrReplace(WechatChannelsAdapter(apiConfigRepo) {
            try {
                android.webkit.CookieManager.getInstance().getCookie("https://yuanbao.tencent.com")
            } catch (_: Throwable) {
                null
            }
        })
        // 豆包无水印原画质同样复用内置浏览器里用户自己的豆包登录态，不绕过登录
        AdapterRegistry.addOrReplace(DoubaoAdapter(apiConfigRepo) {
            try {
                android.webkit.CookieManager.getInstance().getCookie("https://www.doubao.com")
            } catch (_: Throwable) {
                null
            }
        })
    }
    val notifier = DownloadNotifier(context)
    val pendingAddLink = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val pendingBrowserText = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val pendingNetdiskText = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val pendingShortVideoText = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val pendingSearchKeyword = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val pendingTorrentShare = kotlinx.coroutines.flow.MutableStateFlow<Pair<ByteArray, String>?>(null)
    @Volatile var lastActiveTab: String = "home"
    val searchUiSession = com.flowget.app.feature.search.SearchUiSessionState(context)
    val browserUiSession = com.flowget.app.feature.browser.BrowserUiSessionState(context)

    init {
        engine.mediaHandler = mediaDownloader
        engine.btHandler = btEngine
        wireEngineCallbacks()
        appScope.launch {
            try { apiConfigRepo.ensureDefaults() } catch (t: Throwable) { FLog.w("APP", "api config seed failed: ${t.message}") }
        }
        appScope.launch {
            settingsRepo.settings.collect { s ->
                settingsCache = s
                apiConfigRepo.onSettings(s)
                HttpClientFactory.configure(
                    userAgent = s.browserUserAgent.takeIf { it.isNotBlank() },
                    proxy = settingsRepo.proxyConfig(s)
                )
                limiter.setGlobalLimit(s.globalSpeedLimit.takeIf { it > 0 })
                limiter.setNetworkPolicy(s.wifiSpeedLimit, s.cellularSpeedLimit)
            }
        }
        appScope.launch {
            try { engine.ensureInitialized() } catch (t: Throwable) { FLog.e("APP", "engine init failed", t) }
            try { vaultMigrator.recover() } catch (t: Throwable) { FLog.w("APP", "vault recover failed: ${t.message}") }
            try { proxyServer.start() } catch (t: Throwable) { FLog.e("APP", "proxy init failed", t) }
            while (true) {
                delay(30_000)
                try { engine.evaluateScheduleRules() } catch (_: Throwable) { }
            }
        }
        appScope.launch {
            while (true) {
                try {
                    delay(30 * 60_000L)
                    val settings = settingsRepo.snapshot()
                    try { rssEngine.checkAll() } catch (_: Throwable) { }
                    val days = settings.imageCacheAutoDeleteDays
                    if (days > 0) {
                        try { db.statsDao().deleteImageCacheBefore(System.currentTimeMillis() - days * 86400_000L) } catch (_: Throwable) { }
                    }
                } catch (_: Throwable) { }
            }
        }
    }

    private fun wireEngineCallbacks() {
        engine.onTaskCompleted = { task, file ->
            try { indexMedia(task, file) } catch (t: Throwable) { FLog.w("INDEX", "media index failed: ${t.message}") }
            try { UsageStats.record(db, file.length().takeIf { it > 0 } ?: task.size.coerceAtLeast(0), task.uploadedBytes, completed = true) } catch (_: Throwable) { }
            try {
                if (settingsCache.notifyEnabled) notifier.notifyCompleted(task)
            } catch (_: Throwable) { }
            try { if (task.autoOpen && settingsCache.autoOpen) openCompleted(task, file) } catch (_: Throwable) { }
        }
        engine.onTaskFailed = { task, code, detail ->
            try {
                if (settingsCache.notifyEnabled) notifier.notifyFailed(task, code.title, code.suggestion)
            } catch (_: Throwable) { }
            try { UsageStats.record(db, 0, task.uploadedBytes, completed = false) } catch (_: Throwable) { }
        }
        engine.onTaskProgress = { _ -> }
    }

    private suspend fun indexMedia(task: TaskEntity, file: File) {
        val files = when {
            task.type == "BT" -> {
                val dir = storage.resolveDir(task.dir, null, false)
                val btFiles = try { db.btDao().getFiles(task.id) } catch (_: Throwable) { emptyList() }
                val selected = btFiles.filter { it.selected && it.path.isNotBlank() }
                    .map { File(dir, it.path) }
                    .filter { it.isFile }
                selected.ifEmpty { if (file.isDirectory) file.walkTopDown().filter { it.isFile }.take(200).toList() else listOf(file) }
            }
            file.isDirectory -> file.walkTopDown().filter { it.isFile }.take(200).toList()
            else -> listOf(file)
        }
        if (files.isEmpty()) return
        // 重下/重复完成时先清理该任务旧索引，避免媒体库出现重复条目
        try { db.mediaDao().getByTask(task.id).forEach { db.mediaDao().delete(it.id) } } catch (_: Throwable) { }
        for (f in files) {
            if (!f.exists() || !f.isFile) continue
            val category = MediaTypeResolver.resolve(f, if (files.size == 1) task.mimeType else null)
            val kind = MediaTypeResolver.mediaKind(category) ?: continue
            val probe = if (kind == "VIDEO" || kind == "AUDIO") MediaProbe.probe(f) else null
            val resolution = if (probe != null && probe.width > 0 && probe.height > 0) "${probe.width}x${probe.height}" else ""
            db.mediaDao().insert(
                MediaItemEntity(
                    id = IdGenerator.newId(), taskId = task.id, kind = kind,
                    title = f.nameWithoutExtension.ifBlank { f.name }, path = f.absolutePath,
                    duration = probe?.durationMs ?: 0, resolution = resolution,
                    addedAt = System.currentTimeMillis(), size = f.length(),
                    mimeType = probe?.mimeType?.takeIf { it.isNotBlank() } ?: (task.mimeType ?: "")
                )
            )
        }
    }

    /** 私密文件移出解密后重新归集到媒体库，避免只出现在下载目录却不在资源列表。 */
    suspend fun indexMovedOutFile(file: File, mimeHint: String? = null) {
        if (!file.exists() || !file.isFile) return
        val category = MediaTypeResolver.resolve(file, mimeHint)
        val kind = MediaTypeResolver.mediaKind(category) ?: return
        val probe = if (kind == "VIDEO" || kind == "AUDIO") MediaProbe.probe(file) else null
        val resolution = if (probe != null && probe.width > 0 && probe.height > 0) "${probe.width}x${probe.height}" else ""
        try { db.mediaDao().deleteByPath(file.absolutePath) } catch (_: Throwable) { }
        db.mediaDao().insert(
            MediaItemEntity(
                id = IdGenerator.newId(),
                taskId = "vault_out_${file.name.hashCode()}",
                kind = kind,
                title = file.nameWithoutExtension.ifBlank { file.name },
                path = file.absolutePath,
                duration = probe?.durationMs ?: 0,
                resolution = resolution,
                addedAt = System.currentTimeMillis(),
                size = file.length(),
                mimeType = probe?.mimeType?.takeIf { it.isNotBlank() } ?: (mimeHint ?: "")
            )
        )
    }

    private fun openCompleted(task: TaskEntity, file: File) {
        try {
            val intent = android.content.Intent(context, MainActivity::class.java).apply {
                flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (task.mimeType?.startsWith("video/") == true || task.mimeType?.startsWith("audio/") == true) {
                    putExtra("play_task", task.id)
                } else {
                    putExtra("open_path", if (file.isDirectory) task.savePath ?: file.absolutePath else file.absolutePath)
                }
            }
            context.startActivity(intent)
        } catch (_: Throwable) { }
    }

    fun settingProxyApplied(s: AppSettings) {
        HttpClientFactory.configure(
            userAgent = s.browserUserAgent.takeIf { it.isNotBlank() },
            proxy = settingsRepo.proxyConfig(s)
        )
    }
}
