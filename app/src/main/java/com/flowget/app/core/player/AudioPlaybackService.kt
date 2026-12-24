package com.flowget.app.core.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.flowget.app.core.common.FLog

/** 后台音频播放：Media3 MediaSessionService + 通知栏/锁屏控制，音频焦点由 ExoPlayer 管理。 */
@OptIn(UnstableApi::class)
class AudioPlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val p = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        player = p
        mediaSession = MediaSession.Builder(this, p).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            val action = intent.action
            when (action) {
                ACTION_PLAY -> {
                    val url = intent.getStringExtra(EXTRA_URL)
                    val title = intent.getStringExtra(EXTRA_TITLE) ?: "后台音频"
                    val position = intent.getLongExtra(EXTRA_POSITION, 0L)
                    if (!url.isNullOrBlank()) {
                        val p = player
                        if (p != null) {
                            p.setMediaItem(MediaItem.Builder().setUri(url).setMediaMetadata(
                                androidx.media3.common.MediaMetadata.Builder().setTitle(title).build()
                            ).build(), position)
                            p.prepare()
                            p.playWhenReady = true
                        }
                    }
                }
                ACTION_PAUSE -> player?.pause()
                ACTION_STOP -> { player?.stop(); stopSelf() }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
        else super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "后台音频播放", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "flowget_audio_playback"
        const val ACTION_PLAY = "com.flowget.app.action.AUDIO_PLAY"
        const val ACTION_PAUSE = "com.flowget.app.action.AUDIO_PAUSE"
        const val ACTION_STOP = "com.flowget.app.action.AUDIO_STOP"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_POSITION = "position"

        fun play(context: Context, url: String, title: String, positionMs: Long = 0L) {
            try {
                val intent = Intent(context, AudioPlaybackService::class.java).apply {
                    action = ACTION_PLAY
                    putExtra(EXTRA_URL, url); putExtra(EXTRA_TITLE, title); putExtra(EXTRA_POSITION, positionMs)
                }
                context.startForegroundService(intent)
            } catch (t: Throwable) { FLog.w("PLAYER", "start audio service failed: ${t.message}") }
        }

        fun stop(context: Context) {
            try {
                context.startService(Intent(context, AudioPlaybackService::class.java).apply { action = ACTION_STOP })
            } catch (_: Throwable) { }
        }
    }
}
