package com.flowget.app.core.media

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.flowget.app.FlowgetApp
import com.flowget.app.R
import com.flowget.app.core.common.FLog
import com.flowget.app.core.task.NotificationChannels
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 录制兜底：MediaProjection + MediaRecorder 边播边录，保存为本地可播放 mp4；录制状态在常驻通知中提示。 */
class ScreenRecordService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopRecording()
            ACTION_START -> startRecording(intent)
            else -> { }
        }
        return START_NOT_STICKY
    }

    private fun startRecording(intent: Intent) {
        NotificationChannels.ensure(this)
        val notification = NotificationCompat.Builder(this, NotificationChannels.RECORD_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_flowget)
            .setContentTitle("正在录制兜底")
            .setContentText("边播边录中，点击通知栏停止可保存视频")
            .setOngoing(true)
            .build()
        val stopIntent = Intent(this, ScreenRecordService::class.java).apply { action = ACTION_STOP }
        val stopPending = android.app.PendingIntent.getService(this, 9, stopIntent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(this, NotificationChannels.RECORD_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_flowget)
            .setContentTitle("正在录制兜底")
            .setContentText("质量取决于当前播放缓冲；点击停止并保存")
            .setOngoing(true)
            .addAction(0, "停止录制", stopPending)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFY_ID, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else startForeground(NOTIFY_ID, builder.build())
        } catch (t: Throwable) { FLog.w("RECORD", "foreground failed: ${t.message}") }
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (data == null) { FLog.w("RECORD", "no projection data"); stopSelf(); return }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = manager.getMediaProjection(resultCode, data)
            projection = mp
            // Android 14+ 要求在 createVirtualDisplay 之前注册 MediaProjection 回调
            try {
                mp.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() { if (recorder != null) stopRecording() }
                }, android.os.Handler(android.os.Looper.getMainLooper()))
            } catch (t: Throwable) { FLog.w("RECORD", "register callback failed: ${t.message}") }
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels.coerceAtMost(1280) / 2 * 2
            val height = metrics.heightPixels.coerceAtMost(2304) / 2 * 2
            val density = metrics.densityDpi
            val dir = (application as? FlowgetApp)?.container?.storage?.defaultDir() ?: File(filesDir, "records").apply { mkdirs() }
            val name = "record_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.mp4"
            val file = File(dir, name)
            outputFile = file
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            recorder = rec
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setVideoSize(width, height)
            rec.setVideoFrameRate(30)
            rec.setVideoEncodingBitRate(4_000_000)
            rec.setAudioEncodingBitRate(128_000)
            rec.setAudioSamplingRate(44_100)
            rec.setOutputFile(file.absolutePath)
            rec.prepare()
            val surface = rec.surface
            virtualDisplay = projection?.createVirtualDisplay("FlowgetRecord", width, height, density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null)
            rec.start()
            startedAt = System.currentTimeMillis()
            FLog.i("RECORD", "started -> ${file.absolutePath}")
        } catch (t: Throwable) {
            FLog.e("RECORD", "start failed", t)
            cleanup()
            stopSelf()
        }
    }

    private fun stopRecording() {
        try {
            if (recorder != null) {
                try { recorder?.stop() } catch (t: Throwable) { FLog.w("RECORD", "stop failed: ${t.message}") }
            }
        } catch (_: Throwable) { } finally {
            cleanup()
            val file = outputFile
            if (file != null && file.exists()) {
                FLog.i("RECORD", "saved ${file.absolutePath} duration=${System.currentTimeMillis() - startedAt}ms")
                try {
                    val notification = NotificationCompat.Builder(this, NotificationChannels.RESULT_CHANNEL)
                        .setSmallIcon(R.drawable.ic_stat_flowget)
                        .setContentTitle("录制已保存")
                        .setContentText(file.name)
                        .setAutoCancel(true)
                        .build()
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    nm.notify(file.name.hashCode() and 0xFFF, notification)
                } catch (_: Throwable) { }
            }
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) { }
            stopSelf()
        }
    }

    private fun cleanup() {
        try { virtualDisplay?.release() } catch (_: Throwable) { }
        virtualDisplay = null
        try { recorder?.reset(); recorder?.release() } catch (_: Throwable) { }
        recorder = null
        try { projection?.stop() } catch (_: Throwable) { }
        projection = null
    }

    override fun onDestroy() {
        if (recorder != null) {
            try { recorder?.stop() } catch (_: Throwable) { }
            cleanup()
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.flowget.app.action.RECORD_START"
        const val ACTION_STOP = "com.flowget.app.action.RECORD_STOP"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        private const val NOTIFY_ID = 1003

        fun start(context: Context, resultCode: Int, data: Intent) {
            try {
                val intent = Intent(context, ScreenRecordService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_RESULT_CODE, resultCode)
                    putExtra(EXTRA_RESULT_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
            } catch (t: Throwable) { FLog.w("RECORD", "start service failed: ${t.message}") }
        }

        fun stop(context: Context) {
            try { context.startService(Intent(context, ScreenRecordService::class.java).apply { action = ACTION_STOP }) } catch (_: Throwable) { }
        }
    }
}
