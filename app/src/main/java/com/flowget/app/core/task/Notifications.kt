package com.flowget.app.core.task

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.flowget.app.MainActivity
import com.flowget.app.R
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.Formatters
import com.flowget.app.data.db.TaskEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object NotificationChannels {
    const val DOWNLOAD_CHANNEL = "flowget_download_progress"
    const val RESULT_CHANNEL = "flowget_download_result"
    const val RECORD_CHANNEL = "flowget_record"

    fun ensure(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(DOWNLOAD_CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(DOWNLOAD_CHANNEL, "下载进度", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                })
            }
            if (nm.getNotificationChannel(RESULT_CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(RESULT_CHANNEL, "下载完成与失败", NotificationManager.IMPORTANCE_DEFAULT))
            }
            if (nm.getNotificationChannel(RECORD_CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(RECORD_CHANNEL, "录制兜底", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }
}

class DownloadNotifier(private val context: Context) {
    companion object {
        const val FOREGROUND_ID = 1001
        const val RESULT_BASE_ID = 3000
    }

    init { NotificationChannels.ensure(context) }

    private fun immutable(flags: Int) = flags or PendingIntent.FLAG_IMMUTABLE

    private fun actionIntent(action: String, taskId: String? = null): PendingIntent {
        val intent = Intent(context, ActionReceiver::class.java).apply {
            this.action = action
            if (taskId != null) putExtra("taskId", taskId)
        }
        val requestCode = (action + (taskId ?: "")).hashCode()
        return PendingIntent.getBroadcast(context, requestCode, intent, immutable(PendingIntent.FLAG_UPDATE_CURRENT))
    }

    fun buildProgress(downloading: Int, queued: Int, done: Int, failed: Int, totalSpeed: Long, topTaskName: String?, topProgress: Int?): Notification {
        val content = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(context, 0, content, immutable(PendingIntent.FLAG_UPDATE_CURRENT))
        val title = when {
            downloading > 0 -> "正在下载 $downloading 个任务"
            queued > 0 -> "等待下载 $queued 个任务"
            else -> "汇流 Flowget"
        }
        val text = buildString {
            append(if (topTaskName != null) "$topTaskName  " else "")
            if (topProgress != null) append("$topProgress%  ")
            append(Formatters.speed(totalSpeed))
            append(" · 完成 $done")
            if (failed > 0) append(" · 失败 $failed")
        }
        val builder = NotificationCompat.Builder(context, NotificationChannels.DOWNLOAD_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_flowget)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(downloading > 0 || queued > 0)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentPending)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (topProgress != null) {
            builder.setProgress(100, topProgress, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        if (downloading > 0) {
            builder.addAction(0, "暂停全部", actionIntent(ActionReceiver.ACTION_PAUSE_ALL))
        } else {
            builder.addAction(0, "继续全部", actionIntent(ActionReceiver.ACTION_RESUME_ALL))
        }
        builder.addAction(0, "新建任务", PendingIntent.getActivity(context, 11, Intent(context, MainActivity::class.java).putExtra("open_add", true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), immutable(PendingIntent.FLAG_UPDATE_CURRENT)))
        return builder.build()
    }

    fun updateProgress(downloading: Int, queued: Int, done: Int, failed: Int, totalSpeed: Long, topTaskName: String?, topProgress: Int?) {
        try {
            NotificationManagerCompat.from(context).notify(FOREGROUND_ID, buildProgress(downloading, queued, done, failed, totalSpeed, topTaskName, topProgress))
        } catch (_: Throwable) { }
    }

    fun notifyCompleted(task: TaskEntity) {
        try {
            if (!canNotify()) return
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("taskId", task.id)
            }
            val pending = PendingIntent.getActivity(context, task.id.hashCode(), openIntent, immutable(PendingIntent.FLAG_UPDATE_CURRENT))
            val builder = NotificationCompat.Builder(context, NotificationChannels.RESULT_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_flowget)
                .setContentTitle("下载完成")
                .setContentText("${task.name} · ${Formatters.bytes(task.size)}")
                .setAutoCancel(true)
                .setContentIntent(pending)
            val openFile = Intent(context, ActionReceiver::class.java).apply {
                action = ActionReceiver.ACTION_OPEN_TASK
                putExtra("taskId", task.id)
            }
            builder.addAction(0, "打开", PendingIntent.getBroadcast(context, task.id.hashCode() + 7, openFile, immutable(PendingIntent.FLAG_UPDATE_CURRENT)))
            NotificationManagerCompat.from(context).notify(RESULT_BASE_ID + (task.id.hashCode() and 0xFFF), builder.build())
        } catch (t: Throwable) { FLog.w("NOTIFY", "notifyCompleted failed: ${t.message}") }
    }

    fun notifyFailed(task: TaskEntity, title: String, suggestion: String) {
        try {
            if (!canNotify()) return
            val retry = Intent(context, ActionReceiver::class.java).apply {
                action = ActionReceiver.ACTION_RETRY_TASK
                putExtra("taskId", task.id)
            }
            val pending = PendingIntent.getBroadcast(context, task.id.hashCode() + 3, retry, immutable(PendingIntent.FLAG_UPDATE_CURRENT))
            val builder = NotificationCompat.Builder(context, NotificationChannels.RESULT_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_flowget)
                .setContentTitle("下载失败：$title")
                .setContentText("${task.name} · $suggestion")
                .setAutoCancel(true)
                .addAction(0, "重试", pending)
            NotificationManagerCompat.from(context).notify(RESULT_BASE_ID + (task.id.hashCode() and 0xFFF), builder.build())
        } catch (t: Throwable) { FLog.w("NOTIFY", "notifyFailed failed: ${t.message}") }
    }

    private fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return try { context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { true }
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
}

/** 通知动作/桌面 Widget 动作统一接收器。 */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext as? com.flowget.app.FlowgetApp
        val container = app?.container
        if (container == null) { pending.finish(); return }
        val taskId = intent.getStringExtra("taskId")
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_PAUSE_ALL -> container.engine.pauseAll()
                    ACTION_RESUME_ALL -> container.engine.startAll()
                    ACTION_PAUSE_TASK -> taskId?.let { container.engine.pause(it) }
                    ACTION_RESUME_TASK -> taskId?.let { container.engine.resume(it) }
                    ACTION_RETRY_TASK -> taskId?.let { container.engine.retry(it) }
                    ACTION_CANCEL_TASK -> taskId?.let { container.engine.cancel(it, deleteFiles = intent.getBooleanExtra("deleteFiles", false)) }
                    ACTION_OPEN_TASK -> {
                        val task = taskId?.let { container.db.taskDao().getById(it) }
                        if (task?.savePath != null) {
                            val f = java.io.File(task.savePath!!)
                            if (f.exists()) {
                                val mime = task.mimeType
                                if (mime?.startsWith("video/") == true || mime?.startsWith("audio/") == true) {
                                    val i = Intent(context, MainActivity::class.java).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                                        putExtra("play_task", task.id)
                                    }
                                    context.startActivity(i)
                                } else com.flowget.app.core.file.FileOpener.open(context, f, mime)
                            }
                        }
                    }
                }
            } catch (t: Throwable) { FLog.w("ACTION", "action failed: ${t.message}") }
            finally { pending.finish() }
        }
    }

    companion object {
        const val ACTION_PAUSE_ALL = "com.flowget.app.action.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.flowget.app.action.RESUME_ALL"
        const val ACTION_PAUSE_TASK = "com.flowget.app.action.PAUSE_TASK"
        const val ACTION_RESUME_TASK = "com.flowget.app.action.RESUME_TASK"
        const val ACTION_RETRY_TASK = "com.flowget.app.action.RETRY_TASK"
        const val ACTION_CANCEL_TASK = "com.flowget.app.action.CANCEL_TASK"
        const val ACTION_OPEN_TASK = "com.flowget.app.action.OPEN_TASK"
    }
}

/** 剪贴板智能识别：识别直链/磁力/网盘链接。 */
object ClipboardHelper {
    private val urlRegex = Regex("(https?://[^\\s<>\"']+|ftp://[^\\s<>\"']+|magnet:\\?[^\\s<>\"']+)", RegexOption.IGNORE_CASE)
    fun detect(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return urlRegex.find(text.trim())?.value
    }
}

/** 系统分享接入与默认链接接管：解析文本与 .torrent 文件。 */
object IntentLinkParser {
    private val urlRegex = Regex("(https?://[^\\s<>\"']+|ftp://[^\\s<>\"']+|magnet:\\?[^\\s<>\"']+)", RegexOption.IGNORE_CASE)
    fun extractLinks(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        val links = urlRegex.findAll(text).map { it.value.trimEnd('.', ',', ')', ']') }.distinct().toList()
        if (links.isNotEmpty()) return links
        return text.lines().map { it.trim() }.filter { it.isNotBlank() && (it.startsWith("http") || it.startsWith("ftp") || it.startsWith("magnet")) }
    }
}
