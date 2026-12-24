package com.flowget.app.core.task

import android.content.Context
import android.content.Intent
import android.os.Build
import com.flowget.app.BuildConfig
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.common.Redactor
import com.flowget.app.core.download.DownloadEngineImpl
import com.flowget.app.core.download.TaskState
import com.flowget.app.data.db.AppDatabase
import com.flowget.app.data.db.ChunkEntity
import com.flowget.app.data.db.TaskEntity
import com.flowget.app.data.db.UsageStatEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class UsageTotals(val todayDown: Long = 0, val todayUp: Long = 0, val totalDown: Long = 0, val totalUp: Long = 0, val tasksCompleted: Int = 0)

/** 流量统计：今日与累计下载/上传体积。 */
object UsageStats {
    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    suspend fun record(db: AppDatabase, downBytes: Long, upBytes: Long = 0, completed: Boolean = false) {
        try {
            val key = today()
            val existing = db.statsDao().getUsage(key) ?: UsageStatEntity(date = key)
            db.statsDao().upsertUsage(
                existing.copy(
                    downBytes = existing.downBytes + downBytes,
                    upBytes = existing.upBytes + upBytes,
                    tasksCompleted = existing.tasksCompleted + if (completed) 1 else 0
                )
            )
        } catch (t: Throwable) { FLog.w("STATS", "record failed: ${t.message}") }
    }

    suspend fun totals(db: AppDatabase): UsageTotals {
        val list = try { db.statsDao().observeUsage().first() } catch (_: Throwable) { emptyList() }
        val todayKey = today()
        val today = list.firstOrNull { it.date == todayKey }
        return UsageTotals(
            todayDown = today?.downBytes ?: 0, todayUp = today?.upBytes ?: 0,
            totalDown = list.sumOf { it.downBytes }, totalUp = list.sumOf { it.upBytes },
            tasksCompleted = list.sumOf { it.tasksCompleted }
        )
    }
}

/** 任务导入导出：导出任务列表与链接备份 JSON；恢复未完成任务与分片记录。 */
object TaskBackup {
    suspend fun exportJson(db: AppDatabase): String = withContext(Dispatchers.IO) {
        val root = JSONObject()
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())
        val arr = JSONArray()
        for (t in db.taskDao().getAll()) {
            val o = JSONObject().apply {
                put("id", t.id); put("type", t.type); put("url", t.url); put("name", t.name); put("dir", t.dir)
                put("size", t.size); put("doneBytes", t.doneBytes); put("status", t.status); put("priority", t.priority)
                put("queueOrder", t.queueOrder); put("createdAt", t.createdAt); put("updatedAt", t.updatedAt)
                put("threads", t.threads); put("headersJson", t.headersJson ?: ""); put("referer", t.referer ?: "")
                put("cookie", t.cookie ?: ""); put("mimeType", t.mimeType ?: ""); put("seqDownload", t.seqDownload)
                put("checksum", t.checksum ?: ""); put("checksumAlgo", t.checksumAlgo ?: ""); put("sourceInfo", t.sourceInfo ?: "")
                put("tags", t.tags ?: ""); put("savePath", t.savePath ?: ""); put("conflictPolicy", t.conflictPolicy)
                val chunks = JSONArray()
                db.chunkDao().getByTask(t.id).forEach { c ->
                    chunks.put(JSONObject().apply {
                        put("index", c.chunkIndex); put("start", c.start); put("end", c.end); put("done", c.done); put("state", c.state)
                    })
                }
                put("chunks", chunks)
            }
            arr.put(o)
        }
        root.put("tasks", arr)
        root.toString(2)
    }

    suspend fun restore(db: AppDatabase, engine: DownloadEngineImpl, json: String): Int = withContext(Dispatchers.IO) {
        var count = 0
        try {
            val root = JSONObject(json)
            val arr = root.optJSONArray("tasks") ?: return@withContext 0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url")
                if (url.isBlank()) continue
                val existing = db.taskDao().findByUrl(url)
                if (existing != null && existing.status != TaskState.DELETED.name) continue
                val now = System.currentTimeMillis()
                val status = o.optString("status", "QUEUED")
                val restoredStatus = when (status) {
                    "COMPLETED", "DELETED" -> status
                    else -> "QUEUED"
                }
                val task = TaskEntity(
                    id = o.optString("id").ifBlank { System.currentTimeMillis().toString() + "_$i" },
                    type = o.optString("type", "HTTP"), url = url, name = o.optString("name", "restored_$i"),
                    dir = o.optString("dir"), size = o.optLong("size", -1), doneBytes = o.optLong("doneBytes", 0),
                    status = restoredStatus, priority = o.optInt("priority", 0), queueOrder = o.optLong("queueOrder", now),
                    createdAt = o.optLong("createdAt", now), updatedAt = now, threads = o.optInt("threads", 8),
                    headersJson = o.optString("headersJson").takeIf { it.isNotBlank() },
                    referer = o.optString("referer").takeIf { it.isNotBlank() },
                    cookie = o.optString("cookie").takeIf { it.isNotBlank() },
                    mimeType = o.optString("mimeType").takeIf { it.isNotBlank() },
                    seqDownload = o.optBoolean("seqDownload", false),
                    checksum = o.optString("checksum").takeIf { it.isNotBlank() },
                    checksumAlgo = o.optString("checksumAlgo").takeIf { it.isNotBlank() },
                    sourceInfo = o.optString("sourceInfo").takeIf { it.isNotBlank() },
                    tags = o.optString("tags").takeIf { it.isNotBlank() },
                    savePath = o.optString("savePath").takeIf { it.isNotBlank() },
                    conflictPolicy = o.optString("conflictPolicy", "RENAME")
                )
                val dupId = db.taskDao().getById(task.id)
                if (dupId != null) continue
                db.taskDao().insert(task)
                val chunksArr = o.optJSONArray("chunks")
                if (chunksArr != null && chunksArr.length() > 0) {
                    val chunks = mutableListOf<ChunkEntity>()
                    for (j in 0 until chunksArr.length()) {
                        val c = chunksArr.optJSONObject(j) ?: continue
                        chunks.add(
                            ChunkEntity(
                                taskId = task.id, chunkIndex = c.optInt("index"),
                                start = c.optLong("start"), end = c.optLong("end"),
                                done = c.optLong("done"), state = c.optString("state", "PENDING")
                            )
                        )
                    }
                    if (chunks.isNotEmpty()) db.chunkDao().insertAll(chunks)
                }
                count++
                if (restoredStatus == "QUEUED") {
                    try { engine.resume(task.id) } catch (_: Throwable) { }
                }
            }
        } catch (t: Throwable) { FLog.e("BACKUP", "restore failed", t) }
        count
    }
}

/** 脱敏诊断包与反馈：设备信息、最近日志、任务状态；用户确认后提交。 */
object Diagnostics {
    suspend fun generate(context: Context, db: AppDatabase, includeLogs: Boolean = true): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        sb.appendLine("=== 汇流 Flowget 诊断信息 ===")
        sb.appendLine("应用版本: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        sb.appendLine("设备: ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString(",")}")
        sb.appendLine("时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        try {
            val tasks = db.taskDao().getAll()
            sb.appendLine("任务总数: ${tasks.size}，进行中: ${tasks.count { it.status == "DOWNLOADING" || it.status == "CONNECTING" || it.status == "QUEUED" }}，完成: ${tasks.count { it.status == "COMPLETED" }}，失败: ${tasks.count { it.status == "FAILED" }}")
            tasks.filter { it.status == "FAILED" }.take(10).forEach { t ->
                sb.appendLine("- 失败任务: ${t.type} ${t.name.take(40)} 错误=${t.errorCode ?: "-"} 详情=${(t.errorDetail ?: "").take(80)}")
            }
        } catch (_: Throwable) { }
        if (includeLogs) {
            sb.appendLine("--- 最近日志（已脱敏） ---")
            try {
                val dir = FLog.logDir
                val logFile = dir?.let { File(it, "flowget.log") }
                if (logFile?.exists() == true) {
                    val lines = logFile.readLines().takeLast(150)
                    lines.forEach { sb.appendLine(Redactor.redactText(it).take(300)) }
                } else sb.appendLine("(无日志文件)")
            } catch (_: Throwable) { sb.appendLine("(日志读取失败)") }
        }
        sb.toString()
    }

    fun share(context: Context, text: String, subject: String = "汇流 Flowget 反馈与诊断") {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(intent, "提交反馈").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) { FLog.w("DIAG", "share failed: ${t.message}") }
    }
}

/** 本地崩溃捕获：仅保存本地日志，不上送标识符。 */
object CrashGuard {
    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val dir = File(context.filesDir, "logs").apply { mkdirs() }
                val file = File(dir, "crash_${System.currentTimeMillis()}.log")
                file.writeText("thread=${thread.name}\n${throwable.stackTraceToString()}")
                FLog.e("CRASH", "uncaught exception", throwable)
            } catch (_: Throwable) { }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
