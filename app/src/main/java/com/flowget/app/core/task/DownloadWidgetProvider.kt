package com.flowget.app.core.task

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.flowget.app.FlowgetApp
import com.flowget.app.MainActivity
import com.flowget.app.R
import com.flowget.app.core.common.Formatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 桌面 Widget：展示下载状态与速度，提供暂停全部、新建任务快捷操作。 */
class DownloadWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { render(context, appWidgetManager, appWidgetIds) } finally { pending.finish() }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_PAUSE_ALL) {
            val app = context.applicationContext as? FlowgetApp
            app?.container?.appScope?.launch(Dispatchers.IO) { app.container.engine.pauseAll() }
        }
        updateAll(context)
    }

    companion object {
        const val ACTION_PAUSE_ALL = "com.flowget.app.ACTION_WIDGET_PAUSE_ALL"
        private var lastUpdate = 0L

        fun updateAll(context: Context) {
            val now = System.currentTimeMillis()
            if (now - lastUpdate < 900) return
            lastUpdate = now
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DownloadWidgetProvider::class.java))
            if (ids.isEmpty()) return
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try { render(context, manager, ids) } catch (_: Throwable) { }
            }
        }

        private suspend fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val app = context.applicationContext as? FlowgetApp
            val container = app?.container
            var downloading = 0
            var queued = 0
            var speed = 0L
            var topName = ""
            var topPercent = 0
            if (container != null) {
                val tasks = container.db.taskDao().getAll()
                downloading = tasks.count { it.status == "DOWNLOADING" || it.status == "CONNECTING" }
                queued = tasks.count { it.status == "QUEUED" }
                speed = container.engine.totalSpeed().value
                val top = tasks.filter { it.status == "DOWNLOADING" || it.status == "CONNECTING" }.maxByOrNull { it.doneBytes }
                if (top != null) {
                    topName = top.name
                    topPercent = if (top.size > 0) ((top.doneBytes * 100) / top.size).toInt() else 0
                }
            }
            for (id in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget_download)
                val open = Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP }
                val openPending = PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_root, openPending)
                views.setOnClickPendingIntent(R.id.widget_title, openPending)
                views.setTextViewText(
                    R.id.widget_status,
                    when {
                        downloading > 0 -> "下载中 $downloading · 等待 $queued" + if (topName.isNotBlank()) "\n$topName $topPercent%" else ""
                        queued > 0 -> "等待下载 $queued 个任务"
                        else -> "暂无下载任务"
                    }
                )
                views.setTextViewText(R.id.widget_speed, Formatters.speed(speed))
                val pauseIntent = Intent(context, DownloadWidgetProvider::class.java).apply { action = ACTION_PAUSE_ALL }
                val pausePending = PendingIntent.getBroadcast(context, 2, pauseIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_pause, pausePending)
                val newIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra("open_add", true)
                }
                val newPending = PendingIntent.getActivity(context, 3, newIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_new, newPending)
                manager.updateAppWidget(id, views)
            }
        }
    }
}
