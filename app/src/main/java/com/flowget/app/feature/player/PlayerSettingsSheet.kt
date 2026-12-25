package com.flowget.app.feature.player

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.ui.AspectRatioFrameLayout
import com.flowget.app.feature.common.FlowSlider
import com.flowget.app.ui.theme.FlowTokens
import kotlin.math.abs

private val PlayerSpeedOptions = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** 播放设置底部面板：替代旧版堆叠按钮 AlertDialog，分组展示播放/画面/字幕/更多。 */
@Composable
fun PlayerSettingsSheet(
    displayTitle: String,
    playlistSize: Int,
    playlistIndex: Int,
    playlistCurrentName: String?,
    playbackSpeed: Float,
    zoom: Float,
    mirror: Boolean,
    rotation: Int,
    resizeMode: Int,
    hasSubtitle: Boolean,
    subtitleLabel: String,
    subtitleSize: Float,
    subtitlePosition: Int,
    subtitleColor: String,
    sleepActive: Boolean,
    onDismiss: () -> Unit,
    onOpenPlaylist: () -> Unit,
    onPreviousEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onZoomChange: (Float) -> Unit,
    onRotate: () -> Unit,
    onToggleMirror: () -> Unit,
    onResetFrame: () -> Unit,
    onResizeModeChange: (Int) -> Unit,
    onLoadSubtitle: () -> Unit,
    onOnlineSubtitle: () -> Unit,
    onRemoveSubtitle: () -> Unit,
    onSubtitleSizeChange: (Float) -> Unit,
    onSubtitlePositionChange: (Int) -> Unit,
    onSubtitleColorChange: (String) -> Unit,
    onBackgroundAudio: () -> Unit,
    onSleepTimer: () -> Unit,
    onCast: () -> Unit,
    onTracks: () -> Unit
) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val shape = if (landscape) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    var localSubtitleSize by remember { mutableStateOf(subtitleSize) }
    var localSubtitlePosition by remember { mutableStateOf(subtitlePosition) }
    var localSubtitleColor by remember { mutableStateOf(subtitleColor) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } }
        ) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
                contentAlignment = Alignment.BottomCenter
            ) {
                val maxSheetHeight = maxHeight * if (landscape) 0.92f else 0.88f
                Column(
                    Modifier
                        .fillMaxWidth(if (landscape) 0.78f else 1f)
                        .heightIn(max = maxSheetHeight)
                        .clip(shape)
                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surfaceContainerLow)))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
                        .pointerInput(Unit) { detectTapGestures { } }
                ) {
                    Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(width = 38.dp, height = 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)))
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(FlowTokens.primaryGradient),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Settings, contentDescription = null, tint = Color.White, modifier = Modifier.size(23.dp))
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text("播放设置", color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(displayTitle.ifBlank { "正在播放" }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), CircleShape)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "关闭", tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f), modifier = Modifier.size(19.dp))
                        }
                    }
                    Column(
                        Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp)
                            .padding(bottom = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // 播放与选集
                        SheetSection("播放", "倍速、合集切换") {
                            var selectedSpeed by remember { mutableStateOf(playbackSpeed) }
                            if (playlistSize > 1) {
                                Text(
                                    playlistCurrentName?.takeIf { it.isNotBlank() } ?: "第 ${playlistIndex + 1} 集",
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    SheetPill(
                                        text = "选集 ${playlistIndex + 1}/${playlistSize}",
                                        selected = true,
                                        modifier = Modifier.weight(1f),
                                        onClick = onOpenPlaylist
                                    )
                                    SheetPill(
                                        text = "上一集",
                                        selected = false,
                                        enabled = playlistIndex > 0,
                                        modifier = Modifier.weight(1f),
                                        onClick = onPreviousEpisode
                                    )
                                    SheetPill(
                                        text = "下一集",
                                        selected = false,
                                        enabled = playlistIndex < playlistSize - 1,
                                        modifier = Modifier.weight(1f),
                                        onClick = onNextEpisode
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("播放倍速", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.weight(1f))
                                Text(formatSpeed(selectedSpeed), color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(7.dp))
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PlayerSpeedOptions.forEach { speed ->
                                    SheetPill(
                                        text = formatSpeed(speed),
                                        selected = abs(selectedSpeed - speed) < 0.01f,
                                        onClick = {
                                            selectedSpeed = speed
                                            onSpeedChange(speed)
                                        }
                                    )
                                }
                            }
                        }

                        // 画面
                        SheetSection("画面", when (resizeMode) {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "填充"
                            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "拉伸"
                            else -> "适应"
                        }) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                SheetPill("适应", resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT, Modifier.weight(1f)) {
                                    onResizeModeChange(AspectRatioFrameLayout.RESIZE_MODE_FIT)
                                }
                                SheetPill("填充", resizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM, Modifier.weight(1f)) {
                                    onResizeModeChange(AspectRatioFrameLayout.RESIZE_MODE_ZOOM)
                                }
                                SheetPill("拉伸", resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FILL, Modifier.weight(1f)) {
                                    onResizeModeChange(AspectRatioFrameLayout.RESIZE_MODE_FILL)
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("画面缩放", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.weight(1f))
                                SheetValueBadge("${"%.2f".format(zoom)}x")
                            }
                            SheetSlider(value = zoom, onValueChange = onZoomChange, range = 1f..2.5f)
                            Spacer(Modifier.height(4.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                SheetIconPill(Icons.Default.ScreenRotation, "旋转 90°", Modifier.weight(1f), onClick = onRotate)
                                SheetIconPill(Icons.Default.Flip, if (mirror) "取消镜像" else "镜像", Modifier.weight(1f), selected = mirror, onClick = onToggleMirror)
                                SheetIconPill(Icons.Default.RestartAlt, "重置画面", Modifier.weight(1f), onClick = onResetFrame)
                            }
                            if (rotation != 0) {
                                Text("当前旋转 ${rotation}°", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.5.sp, modifier = Modifier.padding(top = 7.dp))
                            }
                        }

                        // 字幕
                        SheetSection("字幕", if (hasSubtitle) "已加载外挂字幕" else "外挂 / 在线字幕") {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                SheetIconPill(Icons.Default.Subtitles, "加载外挂字幕", Modifier.weight(1f), onClick = onLoadSubtitle)
                                SheetIconPill(Icons.Default.Search, "在线匹配", Modifier.weight(1f), onClick = onOnlineSubtitle)
                            }
                            if (hasSubtitle) {
                                Spacer(Modifier.height(7.dp))
                                SheetActionRow(
                                    icon = Icons.Default.Subtitles,
                                    title = "卸载当前字幕",
                                    subtitle = subtitleLabel.takeUnless { it.isBlank() },
                                    accent = FlowTokens.Amber,
                                    onClick = onRemoveSubtitle
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("字幕字号", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.weight(1f))
                                SheetValueBadge("${"%.1f".format(localSubtitleSize)}x")
                            }
                            SheetSlider(
                                value = localSubtitleSize,
                                onValueChange = { localSubtitleSize = it; onSubtitleSizeChange(it) },
                                range = 0.7f..1.8f
                            )
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("字幕位置", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.weight(1f))
                                SheetValueBadge("${localSubtitlePosition}%")
                            }
                            SheetSlider(
                                value = localSubtitlePosition.toFloat(),
                                onValueChange = { localSubtitlePosition = it.toInt(); onSubtitlePositionChange(it.toInt()) },
                                range = 10f..95f
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("字幕颜色", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.weight(1f))
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    SheetPill(
                                        text = "白色",
                                        selected = localSubtitleColor.equals("#FFFFFFFF", true),
                                        onClick = {
                                            localSubtitleColor = "#FFFFFFFF"
                                            onSubtitleColorChange("#FFFFFFFF")
                                        },
                                        leadingDot = Color.White
                                    )
                                    SheetPill(
                                        text = "黄色",
                                        selected = localSubtitleColor.equals("#FFFFEB3B", true),
                                        onClick = {
                                            localSubtitleColor = "#FFFFEB3B"
                                            onSubtitleColorChange("#FFFFEB3B")
                                        },
                                        leadingDot = Color(0xFFFFEB3B)
                                    )
                                }
                            }
                        }

                        // 更多
                        SheetSection("更多", null) {
                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                SheetActionRow(
                                    icon = Icons.Default.Headset,
                                    title = "后台音频播放",
                                    subtitle = "切换到通知栏控制音频",
                                    accent = FlowTokens.Cyan,
                                    onClick = onBackgroundAudio
                                )
                                SheetActionRow(
                                    icon = Icons.Default.Timer,
                                    title = "睡眠定时",
                                    subtitle = if (sleepActive) "已设置，点击修改或取消" else "15 / 30 / 60 分钟后暂停",
                                    accent = FlowTokens.Amber,
                                    onClick = onSleepTimer
                                )
                                SheetActionRow(
                                    icon = Icons.Default.Cast,
                                    title = "投屏到电视（DLNA）",
                                    subtitle = "发现同网设备",
                                    accent = FlowTokens.BlueDark,
                                    onClick = onCast
                                )
                                SheetActionRow(
                                    icon = Icons.Default.Subtitles,
                                    title = "音轨 / 字幕轨道",
                                    subtitle = "切换内嵌音轨与字幕",
                                    accent = FlowTokens.Violet,
                                    onClick = onTracks
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 快捷倍速选择弹层，替换旧版简陋的 AlertDialog。 */
@Composable
fun PlayerSpeedChooser(
    playbackSpeed: Float,
    onSelect: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .padding(horizontal = 22.dp)
                    .widthIn(max = 380.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surfaceContainerLow)))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(26.dp))
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("播放倍速", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text("当前 ${formatSpeed(playbackSpeed)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "关闭", tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f), modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.height(16.dp))
                PlayerSpeedOptions.chunked(3).forEachIndexed { rowIndex, row ->
                    if (rowIndex > 0) Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { speed ->
                            SheetPill(
                                text = formatSpeed(speed),
                                selected = abs(playbackSpeed - speed) < 0.01f,
                                modifier = Modifier.weight(1f),
                                onClick = { onSelect(speed) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetSection(title: String, badge: String?, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(1.dp, MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
            .padding(horizontal = 13.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.size(width = 3.dp, height = 13.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            Spacer(Modifier.width(7.dp))
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (!badge.isNullOrBlank()) {
                Spacer(Modifier.weight(1f))
                Text(badge, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(11.dp))
        content()
    }
}

@Composable
private fun SheetPill(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingDot: Color? = null,
    onClick: () -> Unit
) {
    val bg = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    }
    val borderColor = if (selected && enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
    val textColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.30f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
    }
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(11.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingDot != null) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(leadingDot).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, color = textColor, fontSize = 11.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun SheetIconPill(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val borderColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
            }
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SheetSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>
) {
    FlowSlider(
        value = value,
        onValueChange = onValueChange,
        range = range,
        inactiveColor = MaterialTheme.colorScheme.outlineVariant
    )
}

@Composable
private fun SheetValueBadge(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.primary,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp)
    )
}

private fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"
