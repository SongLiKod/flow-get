package com.flowget.app.core.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.flowget.app.FlowgetApp
import com.flowget.app.core.common.FLog
import com.flowget.app.core.task.DownloadNotifier
import com.flowget.app.core.task.DownloadWidgetProvider
import com.flowget.app.core.task.UsageStats
import com.flowget.app.data.db.TaskEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 前台服务：持有常驻通知，dataSync 类型，驱动进度通知、完成通知、统计与 Widget 刷新。 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null
    private var notifier: DownloadNotifier? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifier = DownloadNotifier(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val notification = notifier?.buildProgress(0, 0, 0, 0, 0, null, null)
                ?: android.app.Notification.Builder(this).setSmallIcon(com.flowget.app.R.drawable.ic_stat_flowget).setContentTitle("汇流 Flowget").build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(DownloadNotifier.FOREGROUND_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(DownloadNotifier.FOREGROUND_ID, notification)
            }
        } catch (t: Throwable) { FLog.w("SERVICE", "startForeground failed: ${t.message}") }
        ensureCollect()
        return START_STICKY
    }

    private fun ensureCollect() {
        if (collectJob?.isActive == true) return
        val app = application as? FlowgetApp ?: return
        val container = app.container ?: return
        collectJob = scope.launch {
            try {
                combine(
                    container.engine.observeAll(),
                    container.engine.totalSpeed(),
                    container.engine.counters()
                ) { tasks, speed, counters -> Triple(tasks, speed, counters) }.collect { (tasks, speed, counters) ->
                    val top = tasks.filter { it.status == "DOWNLOADING" || it.status == "CONNECTING" }.maxByOrNull { it.doneBytes }
                    val progress = if (top != null && top.size > 0) ((top.doneBytes * 100) / top.size).toInt().coerceIn(0, 100) else null
                    val downloading = counters.downloading
                    val queued = counters.queued
                    if (container.settingsCache.notifyEnabled) {
                        notifier?.updateProgress(downloading, queued, counters.done, counters.failed, speed, top?.name, progress)
                    }
                    DownloadWidgetProvider.updateAll(applicationContext)
                    if (downloading == 0 && queued == 0) {
                        // 保留 2 秒后退出前台
                        delay(2000)
                        if (container.engine.counters().value.downloading == 0 && container.engine.counters().value.queued == 0) {
                            try {
                                stopForeground(STOP_FOREGROUND_REMOVE)
                                stopSelf()
                            } catch (_: Throwable) { }
                        }
                    }
                }
            } catch (t: Throwable) { FLog.w("SERVICE", "collect failed: ${t.message}") }
        }
    }

    override fun onDestroy() {
        collectJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            try {
                val intent = Intent(context, DownloadService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
            } catch (t: Throwable) { FLog.w("SERVICE", "start failed: ${t.message}") }
        }
    }
}
