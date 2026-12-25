package com.flowget.app.feature.task

import android.content.Context
import android.content.ClipboardManager
import android.content.ClipData
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.common.Redactor
import com.flowget.app.core.download.TaskSnapshot
import com.flowget.app.core.file.FileOpener
import com.flowget.app.core.task.TaskMediaFiles
import com.flowget.app.core.task.UsageStats
import com.flowget.app.core.task.UsageTotals
import com.flowget.app.feature.common.ConfirmDialog
import com.flowget.app.feature.common.ExportFileDialog
import com.flowget.app.feature.common.FlowActionChip
import com.flowget.app.feature.common.FlowGlassIconButton
import com.flowget.app.feature.common.FlowTopBar
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.InputDialog
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.ProgressLine
import com.flowget.app.feature.common.SectionCard
import com.flowget.app.feature.common.TagBadge
import com.flowget.app.ui.theme.FlowTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetailScreen(vm: MainViewModel, taskId: String, onBack: () -> Unit, onPlay: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val taskFlow = remember(taskId) { vm.engine.observe(taskId) }
    val task by taskFlow.collectAsState(initial = null)
    val chunks by remember(taskId) { vm.engine.observeChunks(taskId) }.collectAsState(initial = emptyList())
    val btFiles by remember(taskId) { vm.db.btDao().observeFiles(taskId) }.collectAsState(initial = emptyList())
    val btPeers by remember(taskId) { vm.db.btDao().observePeers(taskId) }.collectAsState(initial = emptyList())
    var trackers by remember { mutableStateOf<List<String>>(emptyList()) }
    var newTracker by remember { mutableStateOf("") }
    var samples by remember { mutableStateOf<List<Long>>(emptyList()) }
    var usage by remember { mutableStateOf(UsageTotals()) }
    var showDelete by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var showTag by remember { mutableStateOf(false) }
    var showHeaders by remember { mutableStateOf(false) }
    var expandedMenu by remember { mutableStateOf(false) }
    var priorityMenuFor by remember { mutableStateOf<Int?>(null) }
    var exportFile by remember { mutableStateOf<File?>(null) }

    fun prepareTaskExport() {
        scope.launch {
            val entity = try { vm.engine.getTask(taskId) } catch (_: Throwable) { null }
            if (entity == null) { vm.toast("任务不存在"); return@launch }
            vm.toast("正在准备导出内容…")
            when (val res = TaskMediaFiles.exportSource(entity, vm.db, vm.container.storage)) {
                is com.flowget.app.core.common.FlowResult.Success -> exportFile = res.data
                is com.flowget.app.core.common.FlowResult.Failure -> vm.toast("无法导出：${res.detail ?: res.code.title}")
                else -> { }
            }
        }
    }

    LaunchedEffect(taskId) {
        while (true) {
            samples = vm.engine.speedSamples(taskId).takeLast(60)
            try { usage = UsageStats.totals(vm.db) } catch (_: Throwable) { }
            val currentTask = try { vm.db.taskDao().getById(taskId) } catch (_: Throwable) { null }
            if (currentTask?.type == "BT") {
                try { trackers = vm.container.btEngine.trackers(taskId) } catch (_: Throwable) { }
            }
            delay(1000)
        }
    }

    val t = task
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            FlowTopBar(
                title = t?.name ?: "任务详情",
                subtitle = t?.let { "${it.type} · ${it.id.take(10)}" },
                onBack = onBack
            ) {
                    FlowGlassIconButton(
                        icon = Icons.Default.Share,
                        contentDescription = "更多",
                        onClick = { expandedMenu = true },
                        size = 36.dp,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    DropdownMenu(expanded = expandedMenu, onDismissRequest = { expandedMenu = false }) {
                        DropdownMenuItem(text = { Text("重命名") }, onClick = { expandedMenu = false; showRename = true })
                        DropdownMenuItem(text = { Text("移动目录") }, onClick = { expandedMenu = false; showMove = true })
                        DropdownMenuItem(text = { Text("标签") }, onClick = { expandedMenu = false; showTag = true })
                        DropdownMenuItem(text = { Text("编辑 Cookie/Referer") }, onClick = { expandedMenu = false; showHeaders = true })
                        DropdownMenuItem(text = { Text("复制链接") }, onClick = {
                            expandedMenu = false
                            t?.let { copyToClipboard(context, it.url); vm.toast("已复制链接") }
                        })
                        DropdownMenuItem(text = { Text("导出到外部目录") }, onClick = {
                            expandedMenu = false
                            val path = t?.savePath
                            val f = path?.let { File(it) }
                            if (f != null && f.exists()) prepareTaskExport() else vm.toast("文件尚未下载完成")
                        })
                        if (t?.type == "BT") {
                            DropdownMenuItem(text = { Text("导出 .torrent") }, onClick = {
                                expandedMenu = false
                                scope.launch {
                                    val st = vm.settings.value
                                    val dir = vm.container.storage.defaultDir()
                                    val out = File(dir, "${t.name.substringBeforeLast('.').ifBlank { t.name }}.torrent")
                                    val ok = vm.container.btEngine.exportTorrent(t.id, out)
                                    vm.toast(if (ok) "种子已导出：${out.absolutePath}" else "暂无可导出的种子元数据（需先完成元数据获取）")
                                }
                            })
                            DropdownMenuItem(text = { Text("停止做种") }, onClick = {
                                expandedMenu = false
                                scope.launch { vm.container.btEngine.stopSeeding(taskId); vm.toast("已停止做种") }
                            })
                        }
                        DropdownMenuItem(text = { Text(if (t?.priority == 1) "取消置顶" else "置顶任务") }, onClick = {
                            expandedMenu = false
                            t?.let { scope.launch { vm.engine.setPriority(it.id, if (it.priority == 1) 0 else 1) } }
                        })
                        DropdownMenuItem(text = { Text("重新下载") }, onClick = { expandedMenu = false; scope.launch { vm.engine.reDownload(taskId) } })
                        DropdownMenuItem(text = { Text("删除任务", color = MaterialTheme.colorScheme.error) }, onClick = { expandedMenu = false; showDelete = true })
                    }
            }
        }
    ) { padding ->
        if (t == null) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TagBadge(t.type)
                            TagBadge(statusLabel(t.status), statusColor(t.status))
                            if (t.priority > 0) TagBadge("置顶", FlowTokens.Red)
                            t.tags?.takeIf { it.isNotBlank() }?.let { TagBadge(it.take(16)) }
                        }
                    }
                    if (t.status == "DOWNLOADING" || t.status == "CONNECTING") {
                        FlowActionChip(
                            text = if (t.type == "M3U8" && t.tags?.contains("直播录制") == true) "停止并保存" else "暂停",
                            icon = if (t.type == "M3U8" && t.tags?.contains("直播录制") == true) Icons.Default.Check else Icons.Default.Pause,
                            primary = true,
                            onClick = {
                                if ((t.type == "M3U8" || t.type == "DASH") && t.tags?.contains("直播录制") == true) {
                                    scope.launch { vm.container.mediaDownloader.requestStop(taskId); vm.toast("正在停止录制并保存…") }
                                } else scope.launch { vm.engine.pause(taskId) }
                            }
                        )
                    } else if (t.status == "PAUSED" || t.status == "QUEUED") {
                        FlowActionChip(text = "继续", icon = Icons.Default.PlayArrow, primary = true, onClick = { scope.launch { vm.engine.resume(taskId) } })
                    } else if (t.status == "FAILED") {
                        FlowActionChip(text = "重试", icon = Icons.Default.Refresh, primary = true, onClick = { scope.launch { vm.engine.retry(taskId) } })
                    }
                }
                Spacer(Modifier.height(12.dp))
                ProgressLine(t.doneBytes, t.size)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        buildString {
                            if (t.size > 0) append("${Formatters.bytes(t.doneBytes)} / ${Formatters.bytes(t.size)} (${Formatters.percent(t.doneBytes, t.size)}%)")
                            else append(Formatters.bytes(t.doneBytes))
                        }, fontSize = 12.sp
                    )
                    Text(Formatters.speed(t.speed), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (t.mimeType?.startsWith("video/") == true || t.mimeType?.startsWith("audio/") == true || t.type == "BT" || t.type == "M3U8" || t.type == "DASH" || TaskMediaFiles.isArchiveName(t.name)) {
                        FlowActionChip(text = if (TaskMediaFiles.isArchiveName(t.name)) "播放合集" else "播放 / 边下边播", icon = Icons.Default.PlayArrow, primary = true, onClick = { onPlay(taskId) })
                    }
                    FlowActionChip(text = "打开文件", icon = Icons.Default.Download, onClick = {
                        val path = t.savePath
                        if (path != null && File(path).exists()) {
                            if (File(path).isDirectory) FileOpener.open(context, File(path)) else FileOpener.open(context, File(path), t.mimeType)
                        } else vm.toast("文件尚未下载完成")
                    })
                    FlowActionChip(text = "分享", icon = Icons.Default.Share, onClick = {
                        val path = t.savePath
                        if (path != null && File(path).exists()) FileOpener.share(context, File(path)) else vm.toast("文件尚未就绪")
                    })
                    FlowActionChip(text = "导出", icon = Icons.Default.Share, onClick = {
                        val path = t.savePath
                        if (path != null && File(path).exists()) prepareTaskExport() else vm.toast("文件尚未下载完成")
                    })
                    FlowActionChip(text = "重新下载", icon = Icons.Default.Refresh, onClick = { scope.launch { vm.engine.reDownload(taskId) } })
                }
            }
            if (t.status == "FAILED" || t.status == "DELETED") {
                Spacer(Modifier.height(10.dp))
                InfoBanner(
                    "错误类型：${t.errorCode ?: "-"} ${t.errorTitle ?: ""}\n处理建议：${t.errorSuggestion ?: "点击重试或检查网络/请求头"}\n详情：${t.errorDetail ?: "-"}",
                    warning = true
                )
            }
            if (t.status == "COMPLETED" && t.savePath != null) {
                Spacer(Modifier.height(10.dp))
                InfoBanner("已完成并保存到：${t.savePath}")
            }
            Spacer(Modifier.height(10.dp))

            SectionCard(title = "实时速率曲线") {
                SpeedChart(samples)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("当前 ${Formatters.speed(t.speed)}", fontSize = 12.sp)
                    Text("ETA ${if (t.size > 0 && t.status == "DOWNLOADING") Formatters.eta((t.size - t.doneBytes).coerceAtLeast(0), t.speed) else "--"}", fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("今日下载 ${Formatters.bytes(usage.todayDown)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("累计下载 ${Formatters.bytes(usage.totalDown)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("累计完成 ${usage.tasksCompleted} 个任务", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(10.dp))

            SectionCard(title = "任务信息") {
                InfoRow("状态", statusLabel(t.status))
                InfoRow("下载地址", Redactor.redactUrl(t.url))
                InfoRow("存储目录", t.savePath?.let { File(it).parent } ?: t.dir.ifBlank { vm.container.storage.defaultDir().absolutePath })
                InfoRow("线程数", "${t.threads}")
                InfoRow("MIME", t.mimeType ?: "-")
                InfoRow("分片/分段", "${chunks.count { it.state == "DONE" }}/${chunks.size}")
                InfoRow("支持 Range", if (t.etag != null || chunks.size > 1) "是" else "单线程回退")
                InfoRow("校验", if (t.checksum.isNullOrBlank()) "未配置" else "${t.checksumAlgo ?: "自动"} ${t.checksum.take(16)}…")
                if (t.type == "BT") {
                    InfoRow("已上传", Formatters.bytes(t.uploadedBytes))
                    InfoRow("做种开关", if (t.seedingEnabled) "开启" else "关闭")
                }
                InfoRow("创建时间", Formatters.etaClock(t.createdAt))
            }
            Spacer(Modifier.height(10.dp))

            if (chunks.isNotEmpty() && t.type != "BT") {
                SectionCard(title = "分片进度（${chunks.size} 个分片）") {
                    val rows = chunks.chunked(12)
                    rows.take(24).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { c ->
                                val color = when {
                                    c.state == "DONE" || (c.end >= 0 && c.done >= c.end - c.start) -> FlowTokens.Green
                                    c.done > 0 || c.state == "RUNNING" -> FlowTokens.Amber
                                    c.state == "RETRY" -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                }
                                Box(Modifier.weight(1f).height(10.dp).background(color, RoundedCornerShape(2.dp)))
                            }
                            repeat(12 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (rows.size > 24) Text("… 共 ${chunks.size} 个分片，显示前 288 个", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(10.dp))
            }

            if (t.type == "BT") {
                SectionCard(title = "种子文件选择（${btFiles.size} 个）") {
                    if (btFiles.isEmpty()) Text("正在解析种子元数据，稍后将显示文件列表…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    btFiles.forEach { f ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = f.selected, onCheckedChange = { checked ->
                                scope.launch {
                                    val list = btFiles.map { bf -> bf.fileIndex to (if (bf.fileIndex == f.fileIndex) { if (checked) bf.priority.coerceAtLeast(2) else 0 } else if (bf.selected) bf.priority.coerceAtLeast(2) else 0) }
                                    vm.container.btEngine.setFileSelection(taskId, list)
                                }
                            })
                            Column(Modifier.weight(1f)) {
                                Text(f.path, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${Formatters.bytes(f.size)} · 已下载 ${Formatters.bytes(f.doneBytes)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box {
                                TextButton(onClick = { priorityMenuFor = f.fileIndex }) { Text("优先级：${priorityLabel(f.priority)}", fontSize = 11.sp) }
                                DropdownMenu(expanded = priorityMenuFor == f.fileIndex, onDismissRequest = { priorityMenuFor = null }) {
                                    listOf(1 to "低", 2 to "普通", 3 to "高", 0 to "跳过").forEach { (p, label) ->
                                        DropdownMenuItem(text = { Text(label) }, onClick = {
                                            priorityMenuFor = null
                                            scope.launch {
                                                val list = btFiles.map { bf -> bf.fileIndex to (if (bf.fileIndex == f.fileIndex) p else if (bf.selected) bf.priority.coerceAtLeast(2) else 0) }
                                                vm.container.btEngine.setFileSelection(taskId, list)
                                            }
                                        })
                                    }
                                }
                            }
                        }
                        Divider()
                    }
                }
                Spacer(Modifier.height(10.dp))
                SectionCard(title = "做种与上传控制") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("下载完成后继续做种", fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Switch(checked = t.seedingEnabled, onCheckedChange = { enabled ->
                            scope.launch { vm.engine.updateTask(taskId) { it.copy(seedingEnabled = enabled, updatedAt = System.currentTimeMillis()) } }
                        })
                    }
                    InfoRow("上传速率", "由 BT 引擎实时控制")
                    InfoRow("做种比例上限", if (t.seedingEnabled) "按设置执行" else "-")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { scope.launch { vm.container.btEngine.stopSeeding(taskId) } }) { Text("立即停止做种") }
                        OutlinedButton(onClick = { scope.launch { vm.container.btEngine.setUploadLimit(taskId, 0) } }) { Text("取消上传限速") }
                    }
                }
                Spacer(Modifier.height(10.dp))
                SectionCard(title = "Tracker 管理（${trackers.size}）") {
                    trackers.take(20).forEach { tr -> Text("• $tr", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = newTracker, onValueChange = { newTracker = it }, label = { Text("添加 Tracker URL") }, modifier = Modifier.weight(1f), singleLine = true)
                        Spacer(Modifier.width(6.dp))
                        Button(onClick = {
                            val url = newTracker.trim()
                            if (url.isNotBlank()) {
                                scope.launch {
                                    val ok = vm.container.btEngine.addTracker(taskId, url)
                                    vm.toast(if (ok) "已添加 Tracker" else "添加失败")
                                    if (ok) newTracker = ""
                                }
                            }
                        }) { Text("添加") }
                    }
                }
                Spacer(Modifier.height(10.dp))
                SectionCard(title = "对等节点（${btPeers.size}）") {
                    if (btPeers.isEmpty()) Text("暂无活跃节点，DHT/PEX/Tracker 正在发现中…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    btPeers.take(50).forEach { p ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(p.addr, fontSize = 12.sp)
                                Text("${p.client.ifBlank { "未知客户端" }} · 来源 ${p.source}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("↓${Formatters.speed(p.down)} ↑${Formatters.speed(p.up)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            SectionCard(title = "快捷操作") {
                val quickActions = listOf(
                    "重命名" to { showRename = true },
                    "移动目录" to { showMove = true },
                    "标签" to { showTag = true },
                    "请求头/Cookie" to { showHeaders = true }
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    quickActions.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { (label, action) ->
                                OutlinedButton(
                                    onClick = action,
                                    modifier = Modifier.weight(1f).height(42.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
                                ) {
                                    Text(label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { showDelete = true },
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("删除任务", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showDelete) {
        var deleteFiles by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("删除任务") },
            text = {
                Column {
                    Text("确定删除「${t?.name ?: ""}」？")
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { deleteFiles = !deleteFiles }) {
                        Checkbox(checked = deleteFiles, onCheckedChange = { deleteFiles = it })
                        Text("同时删除已下载文件与分片")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { scope.launch { vm.engine.cancel(taskId, deleteFiles) }; showDelete = false; onBack() }) { Text("删除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("取消") } }
        )
    }
    if (showRename) {
        InputDialog(title = "重命名", initial = t?.name ?: "", onConfirm = { if (it.isNotBlank()) scope.launch { vm.engine.rename(taskId, it.trim()) } }, onDismiss = { showRename = false })
    }
    if (showMove) {
        InputDialog(title = "移动目录", initial = t?.dir ?: "", onConfirm = { dir -> scope.launch { vm.engine.moveDir(taskId, dir.trim()) } }, onDismiss = { showMove = false })
    }
    if (showTag) {
        InputDialog(title = "标签（逗号分隔）", initial = t?.tags ?: "", onConfirm = { tags ->
            scope.launch { vm.engine.updateTask(taskId) { it.copy(tags = tags.trim().ifBlank { null }, updatedAt = System.currentTimeMillis()) } }
        }, onDismiss = { showTag = false })
    }
    if (showHeaders) {
        var referer by remember(t?.id) { mutableStateOf(t?.referer ?: "") }
        var cookie by remember(t?.id) { mutableStateOf(t?.cookie ?: "") }
        var headers by remember(t?.id) { mutableStateOf(t?.headersJson ?: "") }
        AlertDialog(
            onDismissRequest = { showHeaders = false },
            title = { Text("编辑 Cookie / Referer / 请求头") },
            text = {
                Column {
                    OutlinedTextField(value = referer, onValueChange = { referer = it }, label = { Text("Referer") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = cookie, onValueChange = { cookie = it }, label = { Text("Cookie") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = headers, onValueChange = { headers = it }, label = { Text("Headers JSON（可选）") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        vm.engine.updateTask(taskId) {
                            it.copy(
                                referer = referer.trim().ifBlank { null },
                                cookie = cookie.trim().ifBlank { null },
                                headersJson = headers.trim().ifBlank { null },
                                updatedAt = System.currentTimeMillis()
                            )
                        }
                        vm.engine.retry(taskId)
                        vm.toast("已保存请求配置并重试")
                        showHeaders = false
                    }
                }) { Text("保存并重试") }
            },
            dismissButton = { TextButton(onClick = { showHeaders = false }) { Text("取消") } }
        )
    }
    exportFile?.let { file ->
        ExportFileDialog(
            file = file,
            onDismiss = { exportFile = null },
            onExported = { msg -> vm.toast(msg) }
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(84.dp))
        Text(value, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SpeedChart(samples: List<Long>) {
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        drawLine(grid, Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), 1f)
        drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), 1f)
        if (samples.size < 2) return@Canvas
        val max = (samples.maxOrNull() ?: 1L).coerceAtLeast(1L).toFloat()
        val path = Path()
        val stepX = size.width / (samples.size - 1)
        samples.forEachIndexed { i, v ->
            val x = i * stepX
            val y = size.height - (v / max) * (size.height - 8f) - 4f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 4f))
    }
}

private fun statusLabel(status: String): String = when (status) {
    "QUEUED" -> "排队中"; "CONNECTING" -> "连接中"; "DOWNLOADING" -> "下载中"
    "PAUSED" -> "已暂停"; "MERGING" -> "合并中"; "VERIFYING" -> "校验中"
    "COMPLETED" -> "已完成"; "FAILED" -> "失败"; "DELETED" -> "已删除"; else -> status
}

@Composable
private fun statusColor(status: String): Color = when (status) {
    "COMPLETED" -> FlowTokens.Green
    "FAILED" -> MaterialTheme.colorScheme.error
    "PAUSED" -> FlowTokens.Amber
    "DELETED" -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.primary
}

private fun priorityLabel(p: Int): String = when (p) { 0 -> "跳过"; 1 -> "低"; 3 -> "高"; else -> "普通" }
