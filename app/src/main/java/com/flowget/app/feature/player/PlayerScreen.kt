package com.flowget.app.feature.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import com.flowget.app.core.api.ApiCategories
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.download.TaskState
import com.flowget.app.core.task.TaskMediaFiles
import com.flowget.app.core.player.AudioPlaybackService
import com.flowget.app.core.player.DlnaDevice
import com.flowget.app.core.player.OnlineSubtitle
import com.flowget.app.core.player.SubtitleSearch
import com.flowget.app.feature.common.FlowGradientButton
import com.flowget.app.feature.common.FlowLogoBadge
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.ui.theme.FlowTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@UnstableApi
@Composable
fun PlayerScreen(vm: MainViewModel, taskId: String?, path: String?, titleArg: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val scope = rememberCoroutineScope()
    val task by remember(taskId) {
        if (taskId != null) vm.engine.observe(taskId) else kotlinx.coroutines.flow.flowOf(null)
    }.collectAsState(initial = null)
    val playableEnd by remember(taskId) {
        if (taskId != null) vm.container.proxyServer.playableRanges(taskId) else kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    val settings by vm.settings.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val onSurface = scheme.onSurface
    val onSurfaceVariant = scheme.onSurfaceVariant
    val surface = scheme.surface
    val outline = scheme.outlineVariant
    val background = scheme.background
    val isDarkTheme = background.luminance() < 0.45f

    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var durationMs by remember { mutableStateOf(0L) }
    var positionMs by remember { mutableStateOf(0L) }
    var bufferedMs by remember { mutableStateOf(0L) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var prepared by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var zoom by remember { mutableStateOf(1f) }
    var mirror by remember { mutableStateOf(false) }
    var rotation by remember { mutableStateOf(0) }
    var resizeMode by remember { mutableStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var subtitleUri by remember { mutableStateOf<Uri?>(null) }
    var previewSeekMs by remember { mutableStateOf<Long?>(null) }
    var gestureText by remember { mutableStateOf<String?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var showTracks by remember { mutableStateOf(false) }
    var showCast by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showOnlineSubtitle by remember { mutableStateOf(false) }
    var onlineQuery by remember { mutableStateOf("") }
    var onlineEndpoint by remember { mutableStateOf("") }
    var onlineResults by remember { mutableStateOf<List<OnlineSubtitle>>(emptyList()) }
    var onlineSearching by remember { mutableStateOf(false) }
    var onlineMessage by remember { mutableStateOf<String?>(null) }
    var showSpeed by remember { mutableStateOf(false) }
    var sleepAt by remember { mutableStateOf(0L) }
    var pip by remember { mutableStateOf(false) }
    var castDevices by remember { mutableStateOf<List<DlnaDevice>>(emptyList()) }
    var castDiscovering by remember { mutableStateOf(false) }
    var castDevice by remember { mutableStateOf<DlnaDevice?>(null) }
    var pendingPosition by remember { mutableStateOf(0L) }
    var tracks by remember { mutableStateOf<Tracks?>(null) }
    var autoRetryCount by remember { mutableStateOf(0) }
    var btSequentialRequested by remember { mutableStateOf(false) }
    var playlist by remember(taskId, path) { mutableStateOf(if (path != null) listOf(File(path)) else emptyList()) }
    var playlistIndex by remember(taskId, path) { mutableStateOf(0) }
    var playlistResolved by remember(taskId, path) { mutableStateOf(path != null) }
    var playlistError by remember(taskId, path) { mutableStateOf<String?>(null) }
    var showPlaylist by remember { mutableStateOf(false) }
    var playbackEnded by remember { mutableStateOf(false) }

    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            subtitleUri = uri
            pendingPosition = player?.currentPosition ?: 0L
            prepared = false
        }
    }

    val activePlaylistFile = playlist.getOrNull(playlistIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0)))
    val mediaId = path ?: activePlaylistFile?.absolutePath ?: taskId ?: "unknown"
    val mediaIdState = rememberUpdatedState(mediaId)
    val displayTitle = when {
        path != null -> titleArg ?: File(path).name
        playlist.size > 1 && activePlaylistFile != null -> activePlaylistFile.nameWithoutExtension
        else -> task?.name ?: activePlaylistFile?.nameWithoutExtension ?: titleArg ?: path?.let { File(it).name } ?: "播放"
    }

    fun selectEpisode(index: Int) {
        if (index !in playlist.indices || index == playlistIndex) return
        playlistIndex = index
        pendingPosition = 0L
        prepared = false
        durationMs = 0L
        positionMs = 0L
        bufferedMs = 0L
        errorText = null
        autoRetryCount = 0
        playbackEnded = false
    }

    fun togglePlayback() {
        val pl = player ?: return
        val ended = pl.playbackState == Player.STATE_ENDED ||
            (!pl.isPlaying && durationMs > 0 && pl.currentPosition >= durationMs - 250L)
        if (ended) {
            // 播完后再次点击播放：从头重播，而不是对 STATE_ENDED 的播放器空调用 play()
            playbackEnded = false
            positionMs = 0L
            previewSeekMs = null
            pl.seekTo(0L)
            pl.play()
        } else if (pl.isPlaying) {
            pl.pause()
        } else {
            pl.play()
        }
    }

    fun toggleFullscreen() {
        val next = !isFullscreen
        isFullscreen = next
        applyPlayerFullscreen(activity, next)
        try {
            activity?.requestedOrientation = if (next) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } catch (_: Throwable) { }
    }

    fun buildSource(pl: ExoPlayer, currentTask: com.flowget.app.core.download.TaskSnapshot?, startMs: Long) {
        val uri: Uri
        val headers: Map<String, String>
        val isStreamUrl: Boolean
        var streamType = ""
        if (path != null) {
            uri = Uri.fromFile(File(path))
            headers = emptyMap(); isStreamUrl = false
        } else if (currentTask != null) {
            val savedPath = currentTask.savePath
            val savedFile = savedPath?.let { File(it) }
            val playlistFile = playlist.getOrNull(playlistIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0)))
            val playbackFile = playlistFile?.takeIf { it.isFile && it.exists() }
                ?: if (savedFile?.isFile == true) savedFile else null
            val completed = currentTask.status == TaskState.COMPLETED.name && playbackFile != null
            if (completed && playbackFile != null) {
                uri = Uri.fromFile(playbackFile)
                headers = emptyMap(); isStreamUrl = false
            } else if (currentTask.type == "M3U8" || currentTask.type == "DASH" || currentTask.type == "SHORTVIDEO") {
                uri = Uri.parse(currentTask.url)
                headers = HeadersJson.decode(currentTask.headersJson) + mapOfNotNull("Referer" to currentTask.referer, "Cookie" to currentTask.cookie)
                isStreamUrl = true
                streamType = if (currentTask.type == "DASH") "DASH" else "HLS"
            } else {
                val localUrl = vm.container.proxyServer.localUrl(currentTask.id)
                if (localUrl.isBlank()) {
                    errorText = "本地播放代理未就绪，请稍后重试"
                    return
                }
                uri = Uri.parse(localUrl)
                headers = emptyMap(); isStreamUrl = false
            }
        } else {
            uri = Uri.parse("")
            headers = emptyMap(); isStreamUrl = false
        }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(30000)
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val itemBuilder = MediaItem.Builder().setUri(uri)
        subtitleUri?.let { sub ->
            val mime = if ((sub.toString().contains(".srt", true))) androidx.media3.common.MimeTypes.APPLICATION_SUBRIP else androidx.media3.common.MimeTypes.TEXT_VTT
            itemBuilder.setSubtitleConfigurations(listOf(
                MediaItem.SubtitleConfiguration.Builder(sub).setMimeType(mime).setLanguage("zh").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
            ))
        }
        val item = itemBuilder.build()
        val source = when {
            !isStreamUrl -> ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(item)
            streamType == "DASH" -> DashMediaSource.Factory(dataSourceFactory).createMediaSource(item)
            else -> HlsMediaSource.Factory(dataSourceFactory).setAllowChunklessPreparation(true).createMediaSource(item)
        }
        pl.setMediaSource(source, startMs.coerceAtLeast(0))
        pl.prepare()
        pl.playWhenReady = true
    }

    LaunchedEffect(Unit) {
        val pl = ExoPlayer.Builder(context).build()
        pl.setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true
        )
        try { pl.setWakeMode(C.WAKE_MODE_LOCAL) } catch (_: Throwable) { }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing) showControls = true
            }
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> buffering = true
                    Player.STATE_READY -> {
                        buffering = false
                        prepared = true
                        val d = pl.duration
                        if (d != C.TIME_UNSET && d > 0) durationMs = d
                    }
                    Player.STATE_ENDED -> {
                        buffering = false
                        playbackEnded = true
                    }
                    else -> { }
                }
            }
            override fun onTracksChanged(t: Tracks) { tracks = t }
            override fun onPlayerError(error: PlaybackException) {
                errorText = "${error.errorCodeName}: ${error.message ?: "播放失败"}"
            }
        }
        pl.addListener(listener)
        player = pl
    }
    // 准备/切换源
    val completedKey = task?.status == TaskState.COMPLETED.name
    val taskReady = task != null
    val needPlaylist = taskId != null && path == null && completedKey
    // 已完成任务解析全部可播放媒体（BT 多文件/目录/压缩包）
    LaunchedEffect(taskId, completedKey, path) {
        val t = task
        if (taskId == null || path != null) return@LaunchedEffect
        if (t != null && t.status == TaskState.COMPLETED.name && !playlistResolved) {
            val entity = try { vm.db.taskDao().getById(taskId) } catch (_: Throwable) { null }
            if (entity == null) {
                playlist = emptyList()
                playlistError = "任务不存在或已被删除"
                playlistResolved = true
                return@LaunchedEffect
            }
            when (val res = TaskMediaFiles.playableFiles(entity, vm.db, vm.container.storage)) {
                is FlowResult.Success -> {
                    playlist = res.data
                    playlistIndex = 0
                    playlistError = if (res.data.isEmpty()) "未找到可播放的视频文件" else null
                }
                is FlowResult.Failure -> {
                    playlist = emptyList()
                    playlistError = res.detail ?: res.code.title
                }
                else -> { playlist = emptyList(); playlistError = "读取媒体列表已取消" }
            }
            playlistResolved = true
        }
    }
    // 播放结束后自动切换下一集
    LaunchedEffect(playbackEnded, playlist.size, playlistIndex) {
        if (playbackEnded) {
            if (playlist.size > 1 && playlistIndex < playlist.size - 1) {
                delay(450)
                selectEpisode(playlistIndex + 1)
            } else {
                playbackEnded = false
            }
        }
    }
    // BT 边下边播：动态开启顺序下载，优先补齐文件头部连续分片
    LaunchedEffect(taskId, task?.type, completedKey) {
        val t = task
        if (!btSequentialRequested && taskId != null && t?.type == "BT" && t.status != TaskState.COMPLETED.name) {
            btSequentialRequested = true
            try { vm.engine.enableBtSequentialPreview(taskId) } catch (_: Throwable) { }
        }
    }
    // 边下边播遇到容器解析错误时，下载继续进行期间自动重试（最多 2 次）
    LaunchedEffect(errorText) {
        val t = task
        if (errorText != null && autoRetryCount < 2 && taskId != null && t != null &&
            t.status != TaskState.COMPLETED.name && t.status != TaskState.FAILED.name && t.status != TaskState.DELETED.name && t.status != TaskState.PAUSED.name) {
            delay(1600)
            val latest = try { vm.engine.getTask(taskId) } catch (_: Throwable) { null }
            if (latest != null && latest.status != TaskState.FAILED.name && latest.status != TaskState.DELETED.name && latest.status != TaskState.PAUSED.name) {
                autoRetryCount++
                errorText = null
                prepared = false
                player?.let { buildSource(it, t, positionMs) }
            }
        }
    }
    LaunchedEffect(player, taskId, taskReady, completedKey, path, subtitleUri, playlistResolved, playlistIndex, playlist) {
        val pl = player ?: return@LaunchedEffect
        val t = task
        if (taskId != null && t == null) return@LaunchedEffect
        if (needPlaylist && !playlistResolved) return@LaunchedEffect
        if (needPlaylist && playlistError != null) {
            errorText = playlistError
            return@LaunchedEffect
        }
        val start = if (pendingPosition > 0) pendingPosition else try {
            val saved = vm.container.playbackHistory.position(mediaId)
            if (saved > 5000) saved else 0L
        } catch (_: Throwable) { 0L }
        pendingPosition = 0L
        buildSource(pl, t, start)
    }

    // 进度轮询与播放历史保存
    LaunchedEffect(player, mediaId) {
        val pl = player ?: return@LaunchedEffect
        var lastSave = 0L
        while (true) {
            try {
                positionMs = pl.currentPosition.coerceAtLeast(0)
                bufferedMs = pl.bufferedPosition.coerceAtLeast(0)
                val d = pl.duration
                if (d != C.TIME_UNSET && d > 0) durationMs = d
                if (pl.isPlaying && pl.currentPosition - lastSave > 5000) {
                    lastSave = pl.currentPosition
                    vm.container.playbackHistory.savePosition(mediaId, pl.currentPosition)
                }
            } catch (_: Throwable) { }
            delay(300)
        }
    }
    // 离开时保存历史与释放
    DisposableEffect(Unit) {
        onDispose {
            try { applyPlayerFullscreen(activity, false) } catch (_: Throwable) { }
            try { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } catch (_: Throwable) { }
            try {
                val pos = player?.currentPosition ?: 0L
                if (pos > 0) vm.container.appScope.launch(kotlinx.coroutines.Dispatchers.IO) { vm.container.playbackHistory.savePosition(mediaIdState.value, pos) }
            } catch (_: Throwable) { }
            try { player?.release() } catch (_: Throwable) { }
            player = null
        }
    }
    // PiP 状态轮询
    LaunchedEffect(Unit) {
        while (true) { pip = activity?.isInPictureInPictureMode == true; delay(400) }
    }
    // 睡眠定时
    LaunchedEffect(sleepAt) {
        if (sleepAt > System.currentTimeMillis()) {
            delay(sleepAt - System.currentTimeMillis())
            player?.pause()
            vm.toast("睡眠定时已到，已暂停播放")
            sleepAt = 0L
        }
    }
    // 播放中自动隐藏控制层；暂停、拖动进度与弹窗操作时保持可见
    LaunchedEffect(showControls, isPlaying, previewSeekMs) {
        if (showControls && isPlaying && previewSeekMs == null) {
            delay(3600)
            showControls = false
        }
    }

    val currentTask = task
    val isPartialProxy = taskId != null && currentTask != null && currentTask.status != TaskState.COMPLETED.name && currentTask.type != "M3U8" && currentTask.type != "DASH" && currentTask.type != "SHORTVIDEO"
    val playableBytes = playableEnd.lastOrNull()?.last?.plus(1) ?: 0L
    val taskSize = currentTask?.size ?: -1L
    // 播放器进度以毫秒计，代理返回的是字节区间，需要按时长/文件大小换算
    val playableMs = when {
        !isPartialProxy -> if (durationMs > 0) durationMs else 1L
        durationMs > 0 && taskSize > 0 -> (durationMs.toDouble() * playableBytes.toDouble() / taskSize.toDouble()).toLong().coerceIn(1L, durationMs)
        durationMs > 0 -> durationMs
        else -> 1L
    }
    val maxSeekMs = playableMs

    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(background, scheme.surfaceContainerLow)))
            .pointerInput(player, durationMs) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onDoubleTap = { togglePlayback() }
                )
            }
            .pointerInput(player, maxSeekMs, durationMs) {
                var startPos = 0L
                var startX = 0f
                var startY = 0f
                var accumX = 0f
                var accumY = 0f
                var horizontal = false
                var startVolume = 1f
                var startBrightness = 0.5f
                detectDragGestures(
                    onDragStart = { offset ->
                        startX = offset.x; startY = offset.y; accumX = 0f; accumY = 0f
                        startPos = player?.currentPosition ?: 0L
                        startVolume = player?.volume ?: 1f
                        startBrightness = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        accumX += dragAmount.x; accumY += dragAmount.y
                        if (accumX == 0f && accumY == 0f) horizontal = true
                        if (kotlin.math.abs(accumX) > kotlin.math.abs(accumY)) {
                            horizontal = true
                            val dur = if (durationMs > 0) durationMs else maxSeekMs
                            val delta = (accumX / size.width * dur).toLong()
                            val target = (startPos + delta).coerceIn(0, maxSeekMs)
                            previewSeekMs = target
                            gestureText = "拖动至 ${Formatters.duration(target)}"
                        } else {
                            horizontal = false
                            val ratio = (-accumY / size.height).coerceIn(-1f, 1f)
                            if (startX < size.width / 2) {
                                val b = (startBrightness + ratio).coerceIn(0.02f, 1f)
                                try {
                                    activity?.window?.let { w ->
                                        val lp = w.attributes
                                        lp.screenBrightness = b
                                        w.attributes = lp
                                    }
                                } catch (_: Throwable) { }
                                gestureText = "亮度 ${(b * 100).toInt()}%"
                            } else {
                                val v = (startVolume + ratio).coerceIn(0f, 1f)
                                player?.volume = v
                                gestureText = "音量 ${(v * 100).toInt()}%"
                            }
                        }
                    },
                    onDragEnd = {
                        val target = previewSeekMs
                        if (target != null && horizontal) {
                            if (isPartialProxy && target > maxSeekMs) {
                                vm.toast("只能拖动到已下载区间（当前可播 ${Formatters.duration(maxSeekMs)}）")
                            } else player?.seekTo(target.coerceIn(0L, maxSeekMs))
                        }
                        previewSeekMs = null
                        gestureText = null
                    },
                    onDragCancel = { previewSeekMs = null; gestureText = null }
                )
            }
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize().graphicsLayer(
                scaleX = (if (mirror) -1f else 1f) * zoom,
                scaleY = zoom,
                rotationZ = rotation.toFloat()
            ),
            factory = { ctx -> PlayerView(ctx).apply { useController = false; keepScreenOn = true } },
            update = { view ->
                view.player = player
                view.resizeMode = resizeMode
                view.setShutterBackgroundColor(background.toArgb())
                try {
                    view.subtitleView?.setStyle(
                        CaptionStyleCompat(
                            android.graphics.Color.parseColor(settings.subtitleColor.takeIf { it.startsWith("#") && it.length == 9 } ?: "#FFFFFFFF"),
                            android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null
                        )
                    )
                    view.subtitleView?.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * settings.subtitleSize)
                    view.subtitleView?.setBottomPaddingFraction(((100 - settings.subtitlePosition).coerceIn(0, 90) / 100f) * 0.45f)
                } catch (_: Throwable) { }
            }
        )
        if (!prepared && errorText == null) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (isDarkTheme) 0.28f else 0.10f)), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .background(surface.copy(alpha = 0.94f))
                        .border(1.dp, outline, RoundedCornerShape(24.dp))
                        .padding(horizontal = 26.dp, vertical = 22.dp)
                ) {
                    FlowLogoBadge(size = 48.dp, shapeRadius = 16.dp)
                    Spacer(Modifier.height(12.dp))
                    CircularProgressIndicator(color = scheme.primary, strokeWidth = 3.dp, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.height(10.dp))
                    val loadingText = if (taskId != null && task?.status == TaskState.COMPLETED.name && !playlistResolved) {
                        "正在解析视频列表与压缩包内容…"
                    } else "正在准备播放…"
                    Text(loadingText, color = onSurfaceVariant, fontSize = 12.sp)
                }
            }
        }
        if (prepared && buffering && errorText == null && !pip && previewSeekMs == null) {
            Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(surface.copy(alpha = 0.92f))
                        .border(1.dp, outline, RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(color = scheme.primary, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("缓冲中…", color = onSurface, fontSize = 11.5.sp)
                }
            }
        }
        errorText?.let { err ->
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (isDarkTheme) 0.72f else 0.42f)), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .padding(26.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(surface.copy(alpha = 0.97f))
                        .border(1.dp, outline, RoundedCornerShape(26.dp))
                        .padding(24.dp)
                ) {
                    FlowLogoBadge(size = 44.dp, shapeRadius = 14.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(if (playlistError != null) "无法播放合集" else "播放失败", color = onSurface, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                    Text(err, color = scheme.error, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
                    if (playlistError != null) {
                        Text("若压缩包有密码或已损坏，请先在「媒体与文件 → 文件」中解压后再播放或导出。", color = onSurfaceVariant, fontSize = 11.5.sp, lineHeight = 16.sp)
                    } else if (currentTask?.status != TaskState.COMPLETED.name) {
                        Text("播放器已优先下载文件头部与尾部元数据；若视频尚未启用快速启动（moov 在文件末尾），可等待下载继续或完成后播放。", color = onSurfaceVariant, fontSize = 11.5.sp, lineHeight = 16.sp)
                    }
                    if (playlistError == null) {
                        Spacer(Modifier.height(16.dp))
                        FlowGradientButton(
                            text = "重新尝试",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { errorText = null; prepared = false; player?.let { buildSource(it, currentTask, positionMs) } }
                        )
                    }
                }
            }
        }
        if (gestureText != null && !pip) {
            Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                Text(
                    gestureText!!,
                    color = onSurface,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(surface.copy(alpha = 0.92f))
                        .border(1.dp, outline, RoundedCornerShape(18.dp))
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }
        }
        if (!pip) {
            if (showControls || previewSeekMs != null || !isPlaying) {
                // 顶部渐变遮罩与悬浮操作
                Box(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(background.copy(alpha = 0.92f), background.copy(alpha = 0.55f), Color.Transparent)))
                        .padding(top = 8.dp, bottom = 28.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(40.dp).clip(CircleShape)
                                .background(surface.copy(alpha = 0.86f))
                                .border(1.dp, outline, CircleShape)
                        ) { Icon(Icons.Default.ArrowBack, "返回", tint = onSurface, modifier = Modifier.size(21.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(displayTitle, color = onSurface, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val statusText = buildString {
                                when {
                                    currentTask != null -> {
                                        append(if (currentTask.status == TaskState.COMPLETED.name) "本地播放" else "边下边播")
                                        if (playlist.size > 1) append(" · 第 ${playlistIndex + 1}/${playlist.size} 集")
                                        if (currentTask.speed > 0) append(" · ${Formatters.speed(currentTask.speed)}")
                                    }
                                    playlist.size > 1 -> append("第 ${playlistIndex + 1}/${playlist.size} 集")
                                    path != null -> append("本地视频")
                                }
                            }
                            if (statusText.isNotBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                                    Box(
                                        Modifier.size(5.dp).clip(CircleShape).background(
                                            if (currentTask != null && currentTask.status != TaskState.COMPLETED.name) FlowTokens.Amber else FlowTokens.CyanSoft
                                        )
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(statusText, color = onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        if (playlist.size > 1) {
                            PlayerTopActionButton(Icons.Default.PlaylistPlay, "选集", label = "${playlistIndex + 1}/${playlist.size}") { showPlaylist = true }
                            Spacer(Modifier.width(6.dp))
                        }
                        PlayerTopActionButton(Icons.Default.Settings, "音轨字幕") { showTracks = true }
                        Spacer(Modifier.width(6.dp))
                        PlayerTopActionButton(Icons.Default.MoreVert, "更多") { showMenu = true }
                    }
                }
                // 下载联动状态条
                if (currentTask != null && currentTask.status != TaskState.COMPLETED.name) {
                    Column(Modifier.align(Alignment.TopCenter).padding(top = 84.dp).fillMaxWidth().padding(horizontal = 14.dp)) {
                        val t = currentTask
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                .background(surface.copy(alpha = 0.92f))
                                .border(1.dp, outline, RoundedCornerShape(16.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    buildString {
                                        if (t.size > 0) append("已下载 ${Formatters.percent(t.doneBytes, t.size)}% · ")
                                        append("速率 ${Formatters.speed(t.speed)}")
                                    }, color = onSurface, fontSize = 11.5.sp, modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = {
                                    scope.launch {
                                        if (t.status == "DOWNLOADING" || t.status == "CONNECTING") vm.engine.pause(t.id) else vm.engine.resume(t.id)
                                    }
                                }) { Text(if (t.status == "DOWNLOADING" || t.status == "CONNECTING") "暂停下载" else "继续下载", color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
                            }
                            if (t.size > 0) {
                                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(scheme.surfaceVariant)) {
                                    Box(Modifier.fillMaxWidth(Formatters.percent(t.doneBytes, t.size) / 100f).fillMaxSize().background(FlowTokens.primaryGradient))
                                }
                            }
                        }
                    }
                }
                // 底部控制区
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, background.copy(alpha = 0.82f), background)))
                        .padding(top = 36.dp)
                ) {
                    PlayerBottomPanel(
                        positionMs = positionMs,
                        durationMs = durationMs,
                        bufferedMs = bufferedMs,
                        maxSeekMs = maxSeekMs,
                        previewSeekMs = previewSeekMs,
                        isPartialProxy = isPartialProxy,
                        isPlaying = isPlaying,
                        playbackSpeed = player?.playbackParameters?.speed ?: 1f,
                        playlistSize = playlist.size,
                        playlistIndex = playlistIndex,
                        isFullscreen = isFullscreen,
                        onPreviewSeek = { previewSeekMs = it },
                        onSeek = { target, beyond ->
                            if (beyond && isPartialProxy) vm.toast("只能拖动到已下载区间（当前可播 ${Formatters.duration(maxSeekMs)}）")
                            val clamped = target.coerceIn(0L, maxSeekMs)
                            positionMs = clamped
                            player?.seekTo(clamped)
                        },
                        onTogglePlay = { togglePlayback() },
                        onSeekBy = { delta ->
                            player?.let {
                                val target = (it.currentPosition + delta).coerceIn(0L, maxSeekMs)
                                positionMs = target
                                it.seekTo(target)
                            }
                        },
                        onOpenSpeed = { showSpeed = true },
                        onToggleFullscreen = { toggleFullscreen() },
                        onPip = {
                            try {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    activity?.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(16, 9)).build())
                                } else vm.toast("当前系统版本不支持画中画")
                            } catch (t: Throwable) { vm.toast("画中画启动失败：${t.message}") }
                        },
                        onOpenPlaylist = { showPlaylist = true },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    )
                }
            }
        }
    }

    if (showMenu) {
        PlayerSettingsSheet(
            displayTitle = displayTitle,
            playlistSize = playlist.size,
            playlistIndex = playlistIndex,
            playlistCurrentName = activePlaylistFile?.name,
            playbackSpeed = player?.playbackParameters?.speed ?: 1f,
            zoom = zoom,
            mirror = mirror,
            rotation = rotation,
            resizeMode = resizeMode,
            hasSubtitle = subtitleUri != null,
            subtitleLabel = subtitleUri?.lastPathSegment ?: subtitleUri?.toString()?.takeLast(32).orEmpty(),
            subtitleSize = settings.subtitleSize,
            subtitlePosition = settings.subtitlePosition,
            subtitleColor = settings.subtitleColor,
            sleepActive = sleepAt > System.currentTimeMillis(),
            onDismiss = { showMenu = false },
            onOpenPlaylist = { showMenu = false; showPlaylist = true },
            onPreviousEpisode = { showMenu = false; if (playlistIndex > 0) selectEpisode(playlistIndex - 1) },
            onNextEpisode = { showMenu = false; if (playlistIndex < playlist.size - 1) selectEpisode(playlistIndex + 1) },
            onSpeedChange = { spd -> player?.setPlaybackSpeed(spd) },
            onZoomChange = { zoom = it.coerceIn(1f, 2.5f) },
            onRotate = { rotation = (rotation + 90) % 360 },
            onToggleMirror = { mirror = !mirror },
            onResetFrame = { rotation = 0; zoom = 1f; mirror = false },
            onResizeModeChange = { resizeMode = it },
            onLoadSubtitle = {
                showMenu = false
                subtitlePicker.launch(arrayOf("text/*", "application/x-subrip", "text/vtt"))
            },
            onOnlineSubtitle = {
                showMenu = false
                onlineQuery = displayTitle
                onlineEndpoint = vm.container.apiConfigRepo.cachedFirstEndpoint(ApiCategories.SUBTITLE) ?: settings.subtitleSearchUrl
                onlineMessage = null
                onlineResults = emptyList()
                showOnlineSubtitle = true
            },
            onRemoveSubtitle = {
                subtitleUri = null
                pendingPosition = player?.currentPosition ?: 0L
                prepared = false
                vm.toast("已卸载字幕")
            },
            onSubtitleSizeChange = { size ->
                scope.launch { vm.settingsRepo.update { s -> s.copy(subtitleSize = size.coerceIn(0.7f, 1.8f)) } }
            },
            onSubtitlePositionChange = { pos ->
                scope.launch { vm.settingsRepo.update { s -> s.copy(subtitlePosition = pos.coerceIn(10, 95)) } }
            },
            onSubtitleColorChange = { color ->
                scope.launch { vm.settingsRepo.update { s -> s.copy(subtitleColor = color) } }
            },
            onBackgroundAudio = {
                showMenu = false
                val activeFile = playlist.getOrNull(playlistIndex)?.takeIf { it.exists() }
                val url = when {
                    activeFile != null -> Uri.fromFile(activeFile).toString()
                    path != null -> Uri.fromFile(File(path)).toString()
                    currentTask?.status == TaskState.COMPLETED.name && currentTask.savePath != null -> Uri.fromFile(File(currentTask.savePath!!)).toString()
                    currentTask != null -> vm.container.proxyServer.localUrl(currentTask.id)
                    else -> ""
                }
                AudioPlaybackService.play(context, url, displayTitle, player?.currentPosition ?: 0L)
                vm.toast("已开始后台音频播放（通知栏可控制）")
            },
            onSleepTimer = { showMenu = false; showSleep = true },
            onCast = { showMenu = false; showCast = true },
            onTracks = { showMenu = false; showTracks = true }
        )
    }

    if (showTracks) {
        val t = tracks
        AlertDialog(
            onDismissRequest = { showTracks = false },
            title = { Text("音轨与字幕轨道") },
            text = {
                Column {
                    if (t == null || t.groups.isEmpty()) Text("当前媒体未解析到可选轨道；外挂字幕可通过菜单加载。", fontSize = 12.sp)
                    t?.groups?.forEachIndexed { gi, group ->
                        val typeLabel = when (group.type) {
                            C.TRACK_TYPE_VIDEO -> "视频"; C.TRACK_TYPE_AUDIO -> "音频"; C.TRACK_TYPE_TEXT -> "字幕"; else -> "其他"
                        }
                        Text("$typeLabel 轨道", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                        for (ti in 0 until group.length) {
                            if (!group.isTrackSupported(ti)) continue
                            val fmt = group.getTrackFormat(ti)
                            val selected = group.isTrackSelected(ti)
                            val label = listOfNotNull(
                                fmt.language, fmt.label, fmt.codecs ?: fmt.sampleMimeType,
                                if (fmt.width > 0) "${fmt.width}x${fmt.height}" else null
                            ).joinToString(" · ").ifBlank { "轨道 ${gi + 1}-${ti + 1}" }
                            TextButton(onClick = {
                                val pl = player ?: return@TextButton
                                try {
                                    pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, ti)).build()
                                    vm.toast("已选择：$label")
                                    showTracks = false
                                } catch (e: Throwable) { vm.toast("切换失败：${e.message}") }
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text((if (selected) "✓ " else "   ") + label, fontSize = 12.sp, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                    TextButton(onClick = {
                        val pl = player ?: return@TextButton
                        pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon().clearOverrides().build()
                        vm.toast("已恢复自动轨道选择")
                    }) { Text("自动选择") }
                }
            },
            confirmButton = { TextButton(onClick = { showTracks = false }) { Text("关闭") } }
        )
    }

    if (showSpeed) {
        PlayerSpeedChooser(
            playbackSpeed = player?.playbackParameters?.speed ?: 1f,
            onSelect = { spd -> player?.setPlaybackSpeed(spd); showSpeed = false },
            onDismiss = { showSpeed = false }
        )
    }

    if (showSleep) {
        AlertDialog(
            onDismissRequest = { showSleep = false },
            title = { Text("睡眠定时") },
            text = {
                Column {
                    listOf(15 to "15 分钟", 30 to "30 分钟", 60 to "60 分钟").forEach { (min, label) ->
                        TextButton(onClick = {
                            sleepAt = System.currentTimeMillis() + min * 60_000L
                            vm.toast("已设置 $label 后停止播放")
                            showSleep = false
                        }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                    }
                    if (sleepAt > 0) TextButton(onClick = { sleepAt = 0L; showSleep = false; vm.toast("已取消睡眠定时") }) { Text("取消定时") }
                }
            },
            confirmButton = { TextButton(onClick = { showSleep = false }) { Text("关闭") } }
        )
    }

    if (showCast) {
        LaunchedEffect(showCast) {
            if (showCast && castDevices.isEmpty()) {
                castDiscovering = true
                castDevices = vm.container.castController.discover(4000)
                castDiscovering = false
            }
        }
        AlertDialog(
            onDismissRequest = { showCast = false },
            title = { Text("DLNA 投屏") },
            text = {
                Column {
                    if (castDiscovering) Text("正在发现同网 DLNA 设备…", fontSize = 12.sp)
                    if (!castDiscovering && castDevices.isEmpty()) Text("未发现同网 DLNA 电视/播放设备；请确保设备与手机在同一 Wi-Fi。", fontSize = 12.sp)
                    castDevices.forEach { dev ->
                        TextButton(onClick = {
                            val castUrl = currentTask?.url?.takeIf { it.startsWith("http") } ?: path?.let { Uri.fromFile(File(it)).toString() }
                            if (castUrl.isNullOrBlank()) { vm.toast("当前媒体没有可投屏的 URL"); return@TextButton }
                            scope.launch {
                                val ok = vm.container.castController.cast(dev, castUrl, displayTitle)
                                vm.toast(if (ok) "已投屏到 ${dev.friendlyName}" else "投屏失败，已保持本地播放")
                                if (ok) castDevice = dev
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("${dev.friendlyName}", modifier = Modifier.fillMaxWidth()) }
                    }
                    if (castDevice != null) {
                        OutlinedButton(onClick = {
                            scope.launch { vm.container.castController.stop(castDevice!!); castDevice = null; vm.toast("已退出投屏") }
                        }) { Text("退出投屏") }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("说明：投屏使用媒体原始 HTTP 地址；本地代理/私密文件地址电视可能无法访问，投屏失败会自动回退本地播放。", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = {
                        scope.launch { castDiscovering = true; castDevices = vm.container.castController.discover(4000); castDiscovering = false }
                    }) { Text("重新扫描") }
                }
            },
            confirmButton = { TextButton(onClick = { showCast = false }) { Text("关闭") } }
        )
    }
    if (showOnlineSubtitle) {
        AlertDialog(
            onDismissRequest = { showOnlineSubtitle = false },
            title = { Text("在线字幕匹配") },
            text = {
                Column {
                    InfoBanner("字幕搜索为手动触发：仅在你点击搜索时向设置的字幕接口发送片名关键词，不上传视频/音频内容。")
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = onlineEndpoint, onValueChange = { onlineEndpoint = it }, label = { Text("字幕接口 URL（含 {query}）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = onlineQuery, onValueChange = { onlineQuery = it }, label = { Text("片名 / 关键词") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = {
                            scope.launch {
                                vm.container.apiConfigRepo.upsertPrimaryEndpoint(
                                    ApiCategories.SUBTITLE, "builtin_subtitle_search", "在线字幕搜索接口",
                                    onlineEndpoint.trim(), "GET", "可使用变量：{query}"
                                )
                                onlineSearching = true; onlineMessage = null; onlineResults = emptyList()
                                when (val res = SubtitleSearch.search(onlineEndpoint, onlineQuery)) {
                                    is com.flowget.app.core.common.FlowResult.Success -> {
                                        onlineResults = res.data
                                        if (res.data.isEmpty()) onlineMessage = "未找到匹配字幕，可调整关键词或字幕源"
                                    }
                                    is com.flowget.app.core.common.FlowResult.Failure -> onlineMessage = res.detail ?: res.code.title
                                    else -> { }
                                }
                                onlineSearching = false
                            }
                        }, enabled = !onlineSearching) { if (onlineSearching) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("搜索字幕") }
                        TextButton(onClick = {
                            scope.launch {
                                vm.container.apiConfigRepo.upsertPrimaryEndpoint(
                                    ApiCategories.SUBTITLE, "builtin_subtitle_search", "在线字幕搜索接口",
                                    onlineEndpoint.trim(), "GET", "可使用变量：{query}"
                                )
                                vm.toast("字幕接口已保存")
                            }
                        }) { Text("保存接口") }
                    }
                    onlineMessage?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                    onlineResults.forEach { sub ->
                        TextButton(onClick = {
                            scope.launch {
                                val text = SubtitleSearch.downloadText(sub.url)
                                if (text.isNullOrBlank()) { vm.toast("字幕下载失败"); return@launch }
                                val dir = File(context.cacheDir, "subtitles").apply { mkdirs() }
                                val isSrt = Regex("\\d{2}:\\d{2}:\\d{2},\\d{3}").containsMatchIn(text)
                                val out = File(dir, "sub_${System.currentTimeMillis()}.${if (isSrt) "srt" else "vtt"}")
                                out.writeText(if (isSrt) com.flowget.app.core.media.SubtitleHandler.srtToVtt(text) else text)
                                pendingPosition = player?.currentPosition ?: 0L
                                subtitleUri = Uri.fromFile(out)
                                prepared = false
                                showOnlineSubtitle = false
                                vm.toast("已加载在线字幕：${sub.name}")
                            }
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text("${sub.name}${if (sub.language.isNotBlank()) " (${sub.language})" else ""}", fontSize = 12.sp, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showOnlineSubtitle = false }) { Text("关闭") } }
        )
    }
    if (showPlaylist) {
        AlertDialog(
            onDismissRequest = { showPlaylist = false },
            shape = RoundedCornerShape(26.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("选集（共 ${playlist.size} 集）", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
            text = {
                Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                    playlist.forEachIndexed { index, file ->
                        val current = index == playlistIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.11f) else Color.Transparent)
                                .clickable { selectEpisode(index); showPlaylist = false }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (current) Icons.Default.Check else Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    file.name,
                                    fontSize = 13.sp,
                                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(Formatters.bytes(file.length()), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Tag(if (current) "播放中" else "第 ${index + 1} 集")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPlaylist = false }) { Text("关闭") } }
        )
    }
}

@Composable
private fun Tag(text: String) {
    Text(
        text,
        fontSize = 10.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    )
}

@Composable
private fun MenuRow(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(text, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Start)
    }
}

private fun mapOfNotNull(vararg pairs: Pair<String, String?>): Map<String, String> {
    val m = mutableMapOf<String, String>()
    pairs.forEach { (k, v) -> if (!v.isNullOrBlank()) m[k] = v }
    return m
}

private fun applyPlayerFullscreen(activity: Activity?, fullscreen: Boolean) {
    val a = activity ?: return
    try {
        val window = a.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreen) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            WindowCompat.setDecorFitsSystemWindows(window, true)
        }
    } catch (_: Throwable) { }
}

fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
