package com.flowget.app.feature.player

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.core.common.Formatters
import com.flowget.app.ui.theme.FlowTokens

/** 播放页进度条：支持已缓冲/可播区间展示、拖动预览气泡与精确触控。 */
@Composable
fun PlayerSeekBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    maxSeekMs: Long,
    previewSeekMs: Long?,
    isPartialProxy: Boolean,
    onPreviewSeek: (Long?) -> Unit,
    onSeek: (targetMs: Long, beyondPlayable: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val totalMs = (if (durationMs > 0) durationMs else maxSeekMs).coerceAtLeast(1L)
    val displayMs = (previewSeekMs ?: positionMs).coerceIn(0L, totalMs)
    val playedFraction = (displayMs.toFloat() / totalMs).coerceIn(0f, 1f)
    val bufferedFraction = (bufferedMs.toFloat() / totalMs).coerceIn(0f, 1f)
    val playableFraction = (maxSeekMs.toFloat() / totalMs).coerceIn(0f, 1f)
    var dragging by remember { mutableStateOf(false) }
    val latestPreviewCallback = rememberUpdatedState(onPreviewSeek)
    val latestSeekCallback = rememberUpdatedState(onSeek)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val surface = MaterialTheme.colorScheme.surface

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .semantics {
                contentDescription = "播放进度"
                stateDescription = "${Formatters.duration(displayMs)} / ${Formatters.duration(totalMs)}"
            }
            .pointerInput(totalMs, maxSeekMs) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    fun mapXToSeek(x: Float): Pair<Long, Boolean> {
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val raw = ((x / width).coerceIn(0f, 1f) * totalMs).toLong()
                        return raw.coerceIn(0L, maxSeekMs) to (raw > maxSeekMs + 600L)
                    }
                    var latest = mapXToSeek(down.position.x)
                    dragging = true
                    latestPreviewCallback.value(latest.first)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        if (change.positionChanged()) {
                            change.consume()
                            latest = mapXToSeek(change.position.x)
                            latestPreviewCallback.value(latest.first)
                        }
                    }
                    dragging = false
                    latestSeekCallback.value(latest.first, latest.second)
                    latestPreviewCallback.value(null)
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val width = size.width
            val centerY = 32.dp.toPx()
            val trackHeight = if (dragging) 7.dp.toPx() else 5.dp.toPx()
            val top = centerY - trackHeight / 2f
            val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            drawRoundRect(
                color = onSurface.copy(alpha = 0.18f),
                topLeft = Offset(0f, top),
                size = Size(width, trackHeight),
                cornerRadius = radius
            )
            if (isPartialProxy && playableFraction < 0.999f) {
                drawRoundRect(
                    color = secondary.copy(alpha = 0.22f),
                    topLeft = Offset(0f, top),
                    size = Size(width * playableFraction, trackHeight),
                    cornerRadius = radius
                )
            }
            val shownBuffered = if (isPartialProxy) minOf(bufferedFraction, playableFraction) else bufferedFraction
            if (shownBuffered > 0f) {
                drawRoundRect(
                    color = onSurface.copy(alpha = 0.32f),
                    topLeft = Offset(0f, top),
                    size = Size(width * shownBuffered, trackHeight),
                    cornerRadius = radius
                )
            }
            val playedRight = width * playedFraction
            if (playedRight > 0f) {
                clipRect(right = playedRight) {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            listOf(FlowTokens.Blue, FlowTokens.Cyan),
                            startX = 0f,
                            endX = width
                        ),
                        topLeft = Offset(0f, top),
                        size = Size(width, trackHeight),
                        cornerRadius = radius
                    )
                }
            }
            if (isPartialProxy && playableFraction < 0.999f) {
                val edgeX = width * playableFraction
                drawLine(
                    color = secondary.copy(alpha = 0.9f),
                    start = Offset(edgeX, top - 3.dp.toPx()),
                    end = Offset(edgeX, top + trackHeight + 3.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
            val thumbX = width * playedFraction
            val thumbRadius = if (dragging) 8.dp.toPx() else 6.dp.toPx()
            if (dragging) {
                drawCircle(secondary.copy(alpha = 0.24f), radius = thumbRadius + 8.dp.toPx(), center = Offset(thumbX, centerY))
            }
            drawCircle(Color.Black.copy(alpha = 0.28f), radius = thumbRadius + 1.5.dp.toPx(), center = Offset(thumbX, centerY + 1.dp.toPx()))
            drawCircle(Color.White, radius = thumbRadius, center = Offset(thumbX, centerY))
            if (dragging) {
                drawCircle(primary, radius = thumbRadius * 0.42f, center = Offset(thumbX, centerY))
            }
        }
        if (dragging) {
            val bubbleWidth = 78.dp
            val bubbleX = (maxWidth * playedFraction - bubbleWidth / 2)
                .coerceIn(0.dp, (maxWidth - bubbleWidth).coerceAtLeast(0.dp))
            Box(
                Modifier
                    .offset(x = bubbleX, y = 0.dp)
                    .width(bubbleWidth)
                    .clip(RoundedCornerShape(10.dp))
                    .background(surface.copy(alpha = 0.96f))
                    .border(1.dp, primary.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    Formatters.duration(displayMs),
                    color = onSurface,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/** 底部播放控制区：时间、可播/剩余提示、进度条、主控制与快捷功能。 */
@Composable
fun PlayerBottomPanel(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    maxSeekMs: Long,
    previewSeekMs: Long?,
    isPartialProxy: Boolean,
    isPlaying: Boolean,
    playbackSpeed: Float,
    playlistSize: Int,
    playlistIndex: Int,
    isFullscreen: Boolean,
    onPreviewSeek: (Long?) -> Unit,
    onSeek: (targetMs: Long, beyondPlayable: Boolean) -> Unit,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onOpenSpeed: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onPip: () -> Unit,
    onOpenPlaylist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val totalMs = (if (durationMs > 0) durationMs else maxSeekMs).coerceAtLeast(1L)
    val shownMs = (previewSeekMs ?: positionMs).coerceIn(0L, totalMs)
    val compact = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val onSurface = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(
                Formatters.duration(shownMs),
                color = onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(5.dp))
            Text(
                "/ ${Formatters.duration(totalMs)}",
                color = muted,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 1.dp)
            )
            Spacer(Modifier.weight(1f))
            if (isPartialProxy) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(primary.copy(alpha = 0.12f))
                        .border(1.dp, primary.copy(alpha = 0.26f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(primary))
                    Spacer(Modifier.width(5.dp))
                    Text("可播 ${Formatters.duration(maxSeekMs)}", color = primary, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }
            } else {
                Text(
                    "剩余 -${Formatters.duration((totalMs - shownMs).coerceAtLeast(0L))}",
                    color = muted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(bottom = 1.dp)
                )
            }
        }
        PlayerSeekBar(
            positionMs = positionMs,
            durationMs = durationMs,
            bufferedMs = bufferedMs,
            maxSeekMs = maxSeekMs,
            previewSeekMs = previewSeekMs,
            isPartialProxy = isPartialProxy,
            onPreviewSeek = onPreviewSeek,
            onSeek = onSeek
        )
        @Composable
        fun Transport() {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlayerTransportButton(Icons.Default.Replay10, "后退10秒", Modifier.size(if (compact) 44.dp else 48.dp)) { onSeekBy(-10_000L) }
                Spacer(Modifier.width(if (compact) 18.dp else 26.dp))
                Box(
                    Modifier
                        .size(if (compact) 60.dp else 66.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        .clickable(onClick = onTogglePlay),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .size(if (compact) 49.dp else 54.dp)
                            .clip(CircleShape)
                            .background(FlowTokens.primaryGradient),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "暂停" else "播放",
                            tint = Color.White,
                            modifier = Modifier.size(if (compact) 28.dp else 31.dp)
                        )
                    }
                }
                Spacer(Modifier.width(if (compact) 18.dp else 26.dp))
                PlayerTransportButton(Icons.Default.Forward10, "前进10秒", Modifier.size(if (compact) 44.dp else 48.dp)) { onSeekBy(10_000L) }
            }
        }

        @Composable
        fun ActionPills(useWeight: Boolean) {
            Row(
                Modifier.then(if (useWeight) Modifier.fillMaxWidth() else Modifier),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayerActionPill(
                    text = "倍速 ${formatSpeed(playbackSpeed)}",
                    modifier = if (useWeight) Modifier.weight(1f) else Modifier,
                    onClick = onOpenSpeed
                )
                if (playlistSize > 1) {
                    PlayerActionPill(
                        text = "选集 ${playlistIndex + 1}/${playlistSize}",
                        icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                        modifier = if (useWeight) Modifier.weight(1f) else Modifier,
                        onClick = onOpenPlaylist
                    )
                }
                PlayerActionPill(
                    text = if (isFullscreen) "退出全屏" else "全屏",
                    icon = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    modifier = if (useWeight) Modifier.weight(1f) else Modifier,
                    onClick = onToggleFullscreen
                )
                PlayerActionPill(
                    text = "小窗",
                    icon = Icons.Default.PictureInPicture,
                    modifier = if (useWeight) Modifier.weight(1f) else Modifier,
                    onClick = onPip
                )
            }
        }

        if (compact) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Transport()
                Spacer(Modifier.weight(1f))
                ActionPills(useWeight = false)
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) { Transport() }
            Spacer(Modifier.height(10.dp))
            ActionPills(useWeight = true)
        }
    }
}

@Composable
private fun PlayerTransportButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(25.dp))
    }
}

@Composable
private fun PlayerActionPill(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** 顶部悬浮操作按钮：图标或图标 + 简短文案（如选集 2/8）。 */
@Composable
fun PlayerTopActionButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(13.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = if (label == null) 9.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = description, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
        if (!label.isNullOrBlank()) {
            Spacer(Modifier.width(4.dp))
            Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

private fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"
