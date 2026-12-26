package com.flowget.app.feature.task

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CloudDownload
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
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.flowget.app.core.bt.TorrentParser
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.download.BatchImporter
import com.flowget.app.core.download.DownloadRequest
import com.flowget.app.core.download.TaskSnapshot
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.file.FileOpener
import com.flowget.app.core.netdisk.NetdiskRecognizer
import com.flowget.app.core.network.ProbeResult
import com.flowget.app.core.network.RangeProbe
import com.flowget.app.core.task.ClipboardHelper
import com.flowget.app.core.task.TaskMediaFiles
import com.flowget.app.feature.common.ConfirmDialog
import com.flowget.app.feature.common.EmptyState
import com.flowget.app.feature.common.ExportFileDialog
import com.flowget.app.feature.common.FlowActionChip
import com.flowget.app.feature.common.FlowGlassIconButton
import com.flowget.app.feature.common.FlowGradientButton
import com.flowget.app.feature.common.FlowTopBar
import com.flowget.app.feature.common.flowBackdrop
import com.flowget.app.feature.common.IosLargeTitle
import com.flowget.app.feature.common.IosSearchField
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.InputDialog
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.MediaCover
import com.flowget.app.feature.common.ProgressLine
import com.flowget.app.feature.common.SectionCard
import com.flowget.app.feature.common.SelectChip
import com.flowget.app.feature.common.TagBadge
import com.flowget.app.feature.common.ThemeQuickToggle
import com.flowget.app.ui.theme.FlowTokens
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: MainViewModel,
    onOpenTask: (String) -> Unit,
    onOpenPlayer: (String) -> Unit,
    onOpenNetdisk: () -> Unit,
    onOpenShortVideo: (String) -> Unit,
    onOpenRss: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tasks by vm.tasks.collectAsStateSafe(emptyList())
    val totalSpeed by vm.totalSpeed.collectAsStateSafe(0L)
    val counters by vm.counters.collectAsStateSafe(com.flowget.app.core.download.DownloadEngineImpl.EngineCounters())
    val settings by vm.settings.collectAsStateSafe(com.flowget.app.data.settings.AppSettings())

    var statusFilter by remember { mutableStateOf("ACTIVE") }
    var typeFilter by remember { mutableStateOf("ALL") }
    var query by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }
    var prefillLink by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<TaskSnapshot?>(null) }
    var actionTarget by remember { mutableStateOf<TaskSnapshot?>(null) }
    var renameTarget by remember { mutableStateOf<TaskSnapshot?>(null) }
    var moveTarget by remember { mutableStateOf<TaskSnapshot?>(null) }
    var speedTarget by remember { mutableStateOf<TaskSnapshot?>(null) }
    var tagTarget by remember { mutableStateOf<TaskSnapshot?>(null) }
    var exportFile by remember { mutableStateOf<java.io.File?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDelete by remember { mutableStateOf(false) }

    fun prepareTaskExport(taskId: String) {
        scope.launch {
            val entity = try { vm.engine.getTask(taskId) } catch (_: Throwable) { null }
            if (entity == null) { vm.toast("任务不存在"); return@launch }
            vm.toast("正在准备导出内容…")
            when (val res = TaskMediaFiles.exportSource(entity, vm.db, vm.container.storage)) {
                is FlowResult.Success -> exportFile = res.data
                is FlowResult.Failure -> vm.toast("无法导出：${res.detail ?: res.code.title}")
                else -> { }
            }
        }
    }
    var clipboardPrompt by remember { mutableStateOf<String?>(null) }
    var lastClipboard by remember { mutableStateOf("") }
    var sortDesc by remember { mutableStateOf(true) }
    var showOverflow by remember { mutableStateOf(false) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var backupText by remember { mutableStateOf("") }

    val pendingAddLink by vm.pendingAddLink.collectAsState(initial = null)
    LaunchedEffect(pendingAddLink) {
        val link = pendingAddLink
        if (link != null) {
            vm.pendingAddLink.value = null
            prefillLink = link
            showAdd = true
        }
    }

    // 剪贴板监听（仅前台，Android 10+ 限制）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, settings.clipboardDetect) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                try {
                    if (settings.clipboardDetect) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                        val link = ClipboardHelper.detect(text)
                        if (!link.isNullOrBlank() && link != lastClipboard) {
                            lastClipboard = link
                            clipboardPrompt = link
                        }
                    }
                } catch (_: Throwable) { }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(settings.clipboardDetect) { if (!settings.clipboardDetect) clipboardPrompt = null }

    val filtered = remember(tasks, statusFilter, typeFilter, query, sortDesc) {
        tasks.filter { t ->
            val statusOk = when (statusFilter) {
                "ACTIVE" -> t.status in listOf("QUEUED", "CONNECTING", "DOWNLOADING", "MERGING", "VERIFYING", "PAUSED")
                "DONE" -> t.status == "COMPLETED"
                "FAILED" -> t.status == "FAILED"
                "DELETED" -> t.status == "DELETED"
                else -> t.status != "DELETED"
            }
            val typeOk = when (typeFilter) {
                "ALL" -> true
                "BT" -> t.type == "BT"
                "VIDEO" -> t.mimeType?.startsWith("video/") == true || t.name.matches(Regex(".*\\.(mp4|mkv|webm|avi|mov|ts|m3u8|mpd|flv)$", RegexOption.IGNORE_CASE)) || t.type == "M3U8" || t.type == "DASH"
                "AUDIO" -> t.mimeType?.startsWith("audio/") == true || t.name.matches(Regex(".*\\.(mp3|m4a|aac|flac|wav|ogg)$", RegexOption.IGNORE_CASE))
                "IMAGE" -> t.mimeType?.startsWith("image/") == true || t.name.matches(Regex(".*\\.(jpg|jpeg|png|gif|webp|bmp)$", RegexOption.IGNORE_CASE))
                "DOC" -> t.mimeType?.startsWith("text/") == true || t.name.matches(Regex(".*\\.(pdf|docx?|xlsx?|pptx?|txt|md|epub)$", RegexOption.IGNORE_CASE))
                "ARCHIVE" -> t.name.matches(Regex(".*\\.(zip|rar|7z|tar|gz|iso)$", RegexOption.IGNORE_CASE))
                else -> true
            }
            val queryOk = query.isBlank() || t.name.contains(query, true) || t.url.contains(query, true)
            statusOk && typeOk && queryOk
        }.sortedWith(compareBy<TaskSnapshot> { if (it.priority > 0) 0 else 1 }.thenBy { if (sortDesc) -it.createdAt else it.createdAt })
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            IosLargeTitle(
                title = if (selectionMode) "已选 ${selectedIds.size} 项" else "任务",
                subtitle = if (selectionMode) "点击任务多选，可批量删除" else if (totalSpeed > 0) "↓ ${Formatters.speed(totalSpeed)} · 进行中 ${counters.downloading} · 等待 ${counters.queued}" else "找得到、下得快、断得续、看得成"
            ) {
                if (selectionMode) {
                    val allSelected = filtered.isNotEmpty() && selectedIds.size == filtered.size
                    TextButton(onClick = {
                        selectedIds = if (allSelected) emptySet() else filtered.map { it.id }.toSet()
                    }) { Text(if (allSelected) "取消全选" else "全选", fontSize = 12.sp) }
                    TextButton(onClick = { showBatchDelete = true }, enabled = selectedIds.isNotEmpty()) {
                        Text("删除", fontSize = 12.sp, color = if (selectedIds.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                    }
                    IconButton(onClick = { selectionMode = false; selectedIds = emptySet() }) {
                        Icon(Icons.Default.Close, "完成", tint = MaterialTheme.colorScheme.primary)
                    }
                } else {
                    ThemeQuickToggle(vm)
                    IconButton(onClick = { selectionMode = true; selectedIds = emptySet() }) {
                        Icon(Icons.Default.CheckCircle, "批量选择", tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = { showAdd = true; prefillLink = "" }) { Icon(Icons.Default.Add, "添加任务", tint = MaterialTheme.colorScheme.primary) }
                    Box {
                        IconButton(onClick = { showOverflow = true }) { Icon(Icons.Default.MoreVert, "更多", tint = MaterialTheme.colorScheme.primary) }
                        DropdownMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
                            DropdownMenuItem(text = { Text("全部开始") }, onClick = { showOverflow = false; scope.launch { vm.engine.startAll() } })
                            DropdownMenuItem(text = { Text("全部暂停") }, onClick = { showOverflow = false; scope.launch { vm.engine.pauseAll() } })
                            DropdownMenuItem(text = { Text("导出任务备份") }, onClick = {
                                showOverflow = false
                                scope.launch { backupText = com.flowget.app.core.task.TaskBackup.exportJson(vm.db); showBackupDialog = true }
                            })
                            DropdownMenuItem(text = { Text("从备份恢复") }, onClick = { showOverflow = false; showImportDialog = true })
                            DropdownMenuItem(text = { Text("清理已删除任务") }, onClick = {
                                showOverflow = false
                                scope.launch { tasks.filter { it.status == "DELETED" }.forEach { vm.engine.purgeDeleted(it.id) }; vm.toast("已清理已删除任务") }
                            })
                            DropdownMenuItem(text = { Text("RSS 订阅") }, onClick = { showOverflow = false; onOpenRss() })
                            DropdownMenuItem(text = { Text("设置") }, onClick = { showOverflow = false; onOpenSettings() })
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            val fabShape = RoundedCornerShape(999.dp)
            Row(
                modifier = Modifier
                    .padding(bottom = 76.dp)
                    .shadow(10.dp, fabShape, clip = false)
                    .clip(fabShape)
                    .background(FlowTokens.primaryGradient)
                    .clickable { showAdd = true; prefillLink = "" }
                    .padding(horizontal = 18.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.CloudDownload, null, tint = Color.White, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                Text("新建下载", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            IosSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索任务名称 / 链接",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("ACTIVE" to "进行中", "DONE" to "已完成", "FAILED" to "失败", "DELETED" to "已删除", "ALL" to "全部").forEach { (key, label) ->
                    SelectChip(label, statusFilter == key) { statusFilter = key }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val types = listOf("ALL" to "全部", "VIDEO" to "视频", "AUDIO" to "音频", "IMAGE" to "图片", "DOC" to "文档", "ARCHIVE" to "压缩包", "BT" to "BT")
                LazyRowCompact(items = types, selected = typeFilter, onSelect = { typeFilter = it }, modifier = Modifier.weight(1f))
                FlowGlassIconButton(
                    icon = Icons.Default.Sort,
                    contentDescription = "排序",
                    onClick = { sortDesc = !sortDesc },
                    size = 34.dp
                )
            }
            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        title = when (statusFilter) { "ACTIVE" -> "暂无进行中的下载"; "FAILED" -> "没有失败任务"; else -> "暂无任务" },
                        subtitle = "粘贴直链、磁力或种子文件即可开始下载",
                        icon = Icons.Default.CloudDownload
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp, 10.dp, 14.dp, 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(filtered, key = { it.id }) { task ->
                        val archiveLike = TaskMediaFiles.isArchiveName(task.name)
                        val mediaLike = task.mimeType?.startsWith("video/") == true || task.mimeType?.startsWith("audio/") == true ||
                            task.type == "BT" || task.type == "M3U8" || task.type == "DASH" || task.type == "SHORTVIDEO" ||
                            archiveLike ||
                            task.name.matches(Regex(".*\\.(mp4|mkv|webm|avi|mov|flv|ts|m3u8|mpd|mp3|m4a|aac|flac|wav|ogg)$", RegexOption.IGNORE_CASE))
                        TaskCard(
                            task = task,
                            onOpen = { onOpenTask(task.id) },
                            onPlay = {
                                if (mediaLike) onOpenPlayer(task.id)
                                else {
                                    val path = task.savePath
                                    val f = path?.let { java.io.File(it) }
                                    if (f != null && f.exists()) {
                                        if (!FileOpener.open(context, f, task.mimeType)) vm.toast("没有可用的打开方式")
                                    } else vm.toast("文件尚未下载完成")
                                }
                            },
                            onPause = { scope.launch { vm.engine.pause(task.id) } },
                            onResume = { scope.launch { vm.engine.resume(task.id) } },
                            onRetry = { scope.launch { vm.engine.retry(task.id) } },
                            onExport = { prepareTaskExport(task.id) },
                            onMore = { actionTarget = task },
                            selectionMode = selectionMode,
                            selected = task.id in selectedIds,
                            onToggleSelect = {
                                selectedIds = if (task.id in selectedIds) selectedIds - task.id else selectedIds + task.id
                            }
                        )
                    }
                }
            }
        }
    }

    // 任务更多操作菜单
    val target = actionTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text(target.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TaskMenuAction("查看详情") { actionTarget = null; onOpenTask(target.id) }
                    if (target.savePath != null) TaskMenuAction("播放/打开") { actionTarget = null; onOpenPlayer(target.id) }
                    if (target.savePath != null) TaskMenuAction("导出到外部目录") {
                        actionTarget = null
                        prepareTaskExport(target.id)
                    }
                    TaskMenuAction("重命名") { renameTarget = target; actionTarget = null }
                    TaskMenuAction("移动存储目录") { moveTarget = target; actionTarget = null }
                    TaskMenuAction("复制下载链接") {
                        copyToClipboard(context, target.url); vm.toast("已复制链接"); actionTarget = null
                    }
                    TaskMenuAction("设置单任务限速") { speedTarget = target; actionTarget = null }
                    TaskMenuAction("标签分组") { tagTarget = target; actionTarget = null }
                    TaskMenuAction(if (target.priority > 0) "取消置顶" else "置顶任务") {
                        scope.launch { vm.engine.setPriority(target.id, if (target.priority > 0) 0 else 1) }; actionTarget = null
                    }
                    TaskMenuAction("重新下载") { scope.launch { vm.engine.reDownload(target.id) }; actionTarget = null }
                    TaskMenuAction("设为 Wi-Fi 外不可下载提示") { actionTarget = null }
                    TaskMenuAction("删除任务", danger = true) { deleteTarget = target; actionTarget = null }
                }
            },
            confirmButton = { TextButton(onClick = { actionTarget = null }) { Text("关闭") } }
        )
    }

    val del = deleteTarget
    if (del != null) {
        var deleteFile by remember(del.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除任务") },
            text = {
                Column {
                    Text("确定删除「${del.name}」？")
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { deleteFile = !deleteFile }) {
                        Checkbox(checked = deleteFile, onCheckedChange = { deleteFile = it })
                        Text("同时删除已下载的本地文件与分片", fontSize = 13.sp)
                    }
                    if (deleteFile) Text("此操作不可恢复", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { vm.engine.cancel(del.id, deleteFile) }
                    deleteTarget = null
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } }
        )
    }

    if (showBatchDelete) {
        var deleteFiles by remember { mutableStateOf(false) }
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBatchDelete = false },
            title = { Text("批量删除任务") },
            text = {
                Column {
                    Text("确定删除选中的 $count 个任务？")
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { deleteFiles = !deleteFiles }) {
                        Checkbox(checked = deleteFiles, onCheckedChange = { deleteFiles = it })
                        Text("同时删除已下载的本地文件与分片", fontSize = 13.sp)
                    }
                    if (deleteFiles) Text("此操作不可恢复", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val ids = selectedIds.toList()
                    showBatchDelete = false
                    selectionMode = false
                    selectedIds = emptySet()
                    scope.launch {
                        ids.forEach { id -> vm.engine.cancel(id, deleteFiles) }
                        vm.toast("已删除 ${ids.size} 个任务")
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showBatchDelete = false }) { Text("取消") } }
        )
    }

    renameTarget?.let { t ->
        InputDialog(
            title = "重命名任务", initial = t.name, label = "新名称",
            onConfirm = { name -> if (name.isNotBlank()) scope.launch { vm.engine.rename(t.id, name.trim()) } },
            onDismiss = { renameTarget = null }
        )
    }
    moveTarget?.let { t ->
        InputDialog(
            title = "移动存储目录", initial = t.dir, label = "目录路径（留空使用默认目录）",
            onConfirm = { dir -> scope.launch { vm.engine.moveDir(t.id, dir.trim()) } },
            onDismiss = { moveTarget = null }
        )
    }
    speedTarget?.let { t ->
        val currentKb = (t.speedLimit ?: 0L) / 1024
        InputDialog(
            title = "单任务限速（KB/s，0 为不限）", initial = if (currentKb > 0) currentKb.toString() else "", label = "速度 KB/s",
            onConfirm = { value ->
                val kb = value.trim().toLongOrNull() ?: 0L
                scope.launch { vm.engine.setSpeedLimit(t.id, if (kb > 0) kb * 1024 else null) }
            },
            onDismiss = { speedTarget = null }
        )
    }
    tagTarget?.let { t ->
        InputDialog(
            title = "标签（逗号分隔）", initial = t.tags ?: "", label = "标签",
            onConfirm = { tags ->
                scope.launch { vm.engine.updateTask(t.id) { it.copy(tags = tags.trim().ifBlank { null }, updatedAt = System.currentTimeMillis()) } }
            },
            onDismiss = { tagTarget = null }
        )
    }

    // 剪贴板提示
    clipboardPrompt?.let { link ->
        val shortVideo = vm.container.shortVideoParser.isShortVideoShare(link)
        AlertDialog(
            onDismissRequest = { clipboardPrompt = null },
            title = { Text(if (shortVideo) "检测到短视频分享链接" else "检测到剪贴板链接") },
            text = { Text(link.take(200), fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    val text = link
                    clipboardPrompt = null
                    if (shortVideo) {
                        onOpenShortVideo(text)
                    } else if (TorrentParser.parseMagnet(text) is FlowResult.Success) {
                        scope.launch {
                            val res = vm.engine.enqueue(DownloadRequest(url = text, type = TaskType.BT, seqDownload = settings.btSequentialDefault))
                            if (res is FlowResult.Success) vm.toast("已添加磁力任务") else vm.toast("添加失败")
                        }
                    } else if (NetdiskRecognizer.recognize(text) is FlowResult.Success) {
                        vm.openNetdisk(text); onOpenNetdisk()
                    } else {
                        showAdd = true; prefillLink = text
                    }
                }) { Text(if (shortVideo) "去解析" else "添加下载") }
            },
            dismissButton = { TextButton(onClick = { clipboardPrompt = null }) { Text("忽略") } }
        )
    }

    if (showAdd) {
        AddTaskDialog(
            vm = vm,
            prefill = prefillLink,
            onDismiss = { showAdd = false },
            onOpenNetdisk = { showAdd = false; onOpenNetdisk() },
            onOpenShortVideo = { text -> showAdd = false; onOpenShortVideo(text) }
        )
    }

    if (showBackupDialog) {
        AlertDialog(
            onDismissRequest = { showBackupDialog = false },
            title = { Text("任务备份（JSON）") },
            text = {
                Column {
                    Text("可复制备份内容保存，或从备份恢复未完成任务与分片记录。", fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = backupText, onValueChange = {}, modifier = Modifier.fillMaxWidth().height(240.dp), readOnly = true, textStyle = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { copyToClipboard(context, backupText); vm.toast("已复制到剪贴板") }) { Text("复制") } },
            dismissButton = { TextButton(onClick = { showBackupDialog = false }) { Text("关闭") } }
        )
    }
    if (showImportDialog) {
        InputDialog(
            title = "从备份恢复", label = "粘贴 JSON 备份内容", multiline = true, confirmText = "恢复",
            onConfirm = { text ->
                scope.launch {
                    val count = com.flowget.app.core.task.TaskBackup.restore(vm.db, vm.engine, text)
                    vm.toast("已恢复 $count 个任务")
                }
            },
            onDismiss = { showImportDialog = false }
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
private fun <T> kotlinx.coroutines.flow.StateFlow<T>.collectAsStateSafe(initial: T) = this.collectAsState(initial = initial)

@Composable
private fun LazyRowCompact(items: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (key, label) ->
            SelectChip(label, selected == key) { onSelect(key) }
        }
    }
}

@Composable
private fun TaskMenuAction(text: String, danger: Boolean = false, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(text, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun TaskCard(
    task: TaskSnapshot,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onExport: () -> Unit,
    onMore: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {}
) {
    val statusColor = when (task.status) {
        "COMPLETED" -> FlowTokens.Green
        "FAILED" -> MaterialTheme.colorScheme.error
        "PAUSED" -> FlowTokens.Amber
        "DELETED" -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }
    val statusLabel = when (task.status) {
        "QUEUED" -> "排队中"; "CONNECTING" -> "连接中"; "DOWNLOADING" -> "下载中"
        "PAUSED" -> "已暂停"; "MERGING" -> "合并中"; "VERIFYING" -> "校验中"
        "COMPLETED" -> "已完成"; "FAILED" -> "失败"; "DELETED" -> "已删除"; else -> task.status
    }
    val typeLabel = when {
        task.type == "BT" -> "BT"
        task.type == "M3U8" -> "HLS"
        task.type == "DASH" -> "DASH"
        task.type == "FTP" -> "FTP"
        task.name.matches(Regex(".*\\.(mp4|mkv|webm|avi|mov|ts|flv)$", RegexOption.IGNORE_CASE)) -> "视频"
        task.name.matches(Regex(".*\\.(mp3|m4a|flac|wav|aac)$", RegexOption.IGNORE_CASE)) -> "音频"
        task.name.matches(Regex(".*\\.(jpg|jpeg|png|webp|gif)$", RegexOption.IGNORE_CASE)) -> "图片"
        task.name.matches(Regex(".*\\.(zip|rar|7z|tar|gz)$", RegexOption.IGNORE_CASE)) -> "压缩包"
        task.name.matches(Regex(".*\\.(apk)$", RegexOption.IGNORE_CASE)) -> "应用"
        else -> "文件"
    }
    val typeIcon = when {
        task.type == "BT" -> Icons.Default.Link
        task.type == "M3U8" || task.type == "DASH" -> Icons.Default.VideoLibrary
        typeLabel == "视频" -> Icons.Default.VideoLibrary
        typeLabel == "音频" -> Icons.Default.MusicNote
        typeLabel == "图片" -> Icons.Default.Image
        typeLabel == "压缩包" || typeLabel == "应用" || typeLabel == "文件" -> Icons.Default.InsertDriveFile
        else -> Icons.Default.Download
    }
    val iconTint = when {
        task.status == "FAILED" -> FlowTokens.Red
        task.status == "PAUSED" -> FlowTokens.Amber
        task.status == "COMPLETED" -> FlowTokens.Green
        task.type == "BT" -> FlowTokens.Violet
        else -> FlowTokens.Blue
    }
    val coverFile = remember(task.savePath, task.status) {
        task.savePath?.let { File(it) }?.takeIf { it.isFile && it.exists() }
    }
    val coverKind = when {
        typeLabel == "视频" || task.mimeType?.startsWith("video/") == true -> "VIDEO"
        typeLabel == "图片" || task.mimeType?.startsWith("image/") == true -> "IMAGE"
        else -> null
    }
    val shape = RoundedCornerShape(22.dp)
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { if (selectionMode) onToggleSelect() else onOpen() },
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        shadowElevation = 1.dp,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(
                Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(
                        Brush.verticalGradient(
                            listOf(statusColor.copy(alpha = 0.95f), statusColor.copy(alpha = 0.35f))
                        )
                    )
            )
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 14.dp, top = 14.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (coverFile != null && coverKind != null) {
                        MediaCover(
                            file = coverFile,
                            kind = coverKind,
                            modifier = Modifier.size(42.dp),
                            cornerRadius = 13
                        )
                    } else {
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(
                                    Brush.verticalGradient(listOf(iconTint, iconTint.copy(alpha = 0.68f)))
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(typeIcon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(task.name, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            TagBadge(typeLabel, MaterialTheme.colorScheme.primary)
                            TagBadge(statusLabel, statusColor)
                            if (task.priority > 0) TagBadge("置顶", FlowTokens.Red)
                            task.tags?.takeIf { it.isNotBlank() }?.let { TagBadge(it.take(10), FlowTokens.Violet) }
                        }
                    }
                    if (selectionMode) {
                        Checkbox(checked = selected, onCheckedChange = { onToggleSelect() })
                    } else {
                        FlowGlassIconButton(
                            icon = Icons.Default.MoreVert,
                            contentDescription = "更多",
                            onClick = onMore,
                            size = 32.dp,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            background = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(11.dp))
                if (task.status == "DOWNLOADING" || task.status == "CONNECTING" || task.status == "PAUSED" || task.status == "QUEUED" || task.status == "MERGING" || task.status == "VERIFYING") {
                    ProgressLine(task.doneBytes, task.size)
                    Spacer(Modifier.height(7.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            buildString {
                                if (task.size > 0) append("${Formatters.bytes(task.doneBytes)} / ${Formatters.bytes(task.size)} · ${Formatters.percent(task.doneBytes, task.size)}%")
                                else append(Formatters.bytes(task.doneBytes))
                            },
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            Formatters.speed(task.speed),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.09f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                } else if (task.status == "COMPLETED") {
                    Text("${Formatters.bytes(task.size)} · ${Formatters.etaClock(task.completedAt ?: task.updatedAt)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (task.status == "FAILED") {
                    Text("${task.errorTitle ?: "下载失败"}${task.errorSuggestion?.let { " · $it" } ?: ""}", fontSize = 11.sp, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else if (task.status == "DELETED") {
                    Text("已删除 · 可重试重新下载", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    when (task.status) {
                        "DOWNLOADING", "CONNECTING", "MERGING", "VERIFYING" -> {
                            FlowActionChip(text = "暂停", icon = Icons.Default.Pause, onClick = onPause)
                        }
                        "PAUSED", "QUEUED" -> {
                            FlowActionChip(text = "继续", icon = Icons.Default.PlayArrow, primary = true, onClick = onResume)
                        }
                        "FAILED" -> {
                            FlowActionChip(text = "重试", icon = Icons.Default.Refresh, primary = true, onClick = onRetry)
                        }
                        "COMPLETED" -> {
                            FlowActionChip(text = "播放/打开", icon = Icons.Default.PlayArrow, primary = true, onClick = onPlay)
                            if (task.savePath != null) {
                                FlowActionChip(text = "导出", icon = Icons.Default.Share, onClick = onExport)
                            }
                        }
                    }
                    if ((task.status == "DOWNLOADING" || task.status == "PAUSED") && (task.mimeType?.startsWith("video/") == true || task.mimeType?.startsWith("audio/") == true || task.type == "BT")) {
                        FlowActionChip(text = "边下边播", icon = Icons.Default.VideoLibrary, onClick = onPlay)
                    }
                    Spacer(Modifier.weight(1f))
                    if (task.size > 0 && task.status == "DOWNLOADING") {
                        Text(Formatters.eta((task.size - task.doneBytes).coerceAtLeast(0), task.speed), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

fun copyToClipboard(context: Context, text: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("flowget", text))
    } catch (_: Throwable) { }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTaskDialog(
    vm: MainViewModel,
    prefill: String = "",
    onDismiss: () -> Unit,
    onOpenNetdisk: () -> Unit,
    onOpenShortVideo: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsStateSafe(com.flowget.app.data.settings.AppSettings())
    var text by remember { mutableStateOf(prefill) }
    var name by remember { mutableStateOf("") }
    var dir by remember { mutableStateOf(settings.downloadDir) }
    var threads by remember { mutableStateOf(settings.threads.toFloat()) }
    var priority by remember { mutableStateOf(0) }
    var seq by remember { mutableStateOf(settings.btSequentialDefault) }
    var autoStart by remember { mutableStateOf(true) }
    var showAdvanced by remember { mutableStateOf(false) }
    var referer by remember { mutableStateOf("") }
    var cookie by remember { mutableStateOf("") }
    var headersText by remember { mutableStateOf("") }
    var checksum by remember { mutableStateOf("") }
    var checksumAlgo by remember { mutableStateOf("") }
    var speedKb by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var probing by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<ProbeResult?>(null) }
    var probeError by remember { mutableStateOf<String?>(null) }
    var fallbackUrl by remember { mutableStateOf<String?>(null) }
    var batchItems by remember { mutableStateOf<List<com.flowget.app.core.download.BatchImportItem>>(emptyList()) }
    var magnetInfo by remember { mutableStateOf<com.flowget.app.core.bt.MagnetInfo?>(null) }
    var netdiskLink by remember { mutableStateOf<com.flowget.app.core.netdisk.NetdiskLink?>(null) }
    var shortVideoHint by remember { mutableStateOf(false) }
    var showBatchList by remember { mutableStateOf(false) }

    val textFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { text = it.readText().take(200_000) }
            } catch (t: Throwable) { vm.toast("读取文件失败：${t.message}") }
        }
    }
    val torrentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    var fileName = "import_${System.currentTimeMillis()}.torrent"
                    try {
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) fileName = c.getString(0) ?: fileName
                        }
                    } catch (_: Throwable) { }
                    vm.prepareTorrent(bytes, fileName)
                    onDismiss()
                } else vm.toast("种子文件为空")
            } catch (t: Throwable) { vm.toast("读取种子失败：${t.message}") }
        }
    }

    suspend fun analyze() {
        val raw = text.trim()
        if (raw.isBlank()) { probeError = "请输入或粘贴下载链接"; return }
        probing = true; probeError = null; probeResult = null; fallbackUrl = null; batchItems = emptyList(); magnetInfo = null; netdiskLink = null; shortVideoHint = false
        try {
            // 分享文案中的短链也会被识别成普通 URL，必须在探测/下载前拦截，否则会把分享页 HTML 当视频下载
            val shortDomainHint = listOf(
                "douyin.com", "iesdouyin.com", "kuaishou.com", "xiaohongshu.com",
                "xhslink.com", "bilibili.com", "b23.tv", "channels.weixin.qq.com"
            ).any { raw.contains(it, true) }
            if (vm.container.shortVideoParser.isShortVideoShare(raw) || shortDomainHint) {
                shortVideoHint = true
                return
            }
            val parsed = BatchImporter.parseText(raw)
            val validParsed = parsed.filter { it.valid }
            if (validParsed.size > 1) {
                batchItems = parsed
                showBatchList = true
                return
            }
            val single = validParsed.firstOrNull()
            if (single == null) {
                probeError = "无法识别的链接，请输入 http/https/ftp 直链或 magnet 磁力链接"
                return
            }
            when {
                single.kind == "BT" -> {
                    when (val m = TorrentParser.parseMagnet(single.normalizedUrl)) {
                        is FlowResult.Success -> magnetInfo = m.data
                        is FlowResult.Failure -> probeError = m.detail ?: m.code.title
                        else -> probeError = "解析已取消"
                    }
                }
                NetdiskRecognizer.recognize(raw) is FlowResult.Success -> {
                    netdiskLink = (NetdiskRecognizer.recognize(raw) as FlowResult.Success).data
                    name = text
                }
                single.normalizedUrl.startsWith("ftp://", true) -> {
                    fallbackUrl = single.normalizedUrl
                    if (name.isBlank()) name = RangeProbe.fileNameFromUrl(single.normalizedUrl)
                }
                else -> {
                    val res = vm.probe(single.normalizedUrl)
                    when (res) {
                        is FlowResult.Success -> {
                            probeResult = res.data
                            if (name.isBlank()) name = res.data.fileName
                        }
                        is FlowResult.Failure -> {
                            probeError = "${res.code.title}：${res.detail ?: res.code.suggestion}。仍可填写请求头后直接添加下载"
                            // 鉴权/来源校验类链接探测失败时仍允许进入设置并直接入队
                            fallbackUrl = single.normalizedUrl
                        }
                        else -> probeError = "解析已取消"
                    }
                }
            }
        } finally { probing = false }
    }

    LaunchedEffect(prefill) {
        if (prefill.isNotBlank()) {
            text = prefill
            analyze()
        }
    }

    fun startSingle() {
        val url = probeResult?.url
            ?: magnetInfo?.let { TorrentParser.buildMagnet(it.infoHash, it.displayName ?: "BT", it.trackers) }
            ?: fallbackUrl
            ?: return
        val headers = parseHeadersText(headersText)
        val type = when {
            magnetInfo != null || url.startsWith("magnet:", true) -> TaskType.BT
            url.startsWith("ftp://", true) -> TaskType.FTP
            probeResult?.mimeType?.contains("mpegurl", true) == true || url.contains(".m3u8", true) -> TaskType.M3U8
            probeResult?.mimeType?.contains("dash+xml", true) == true || url.contains(".mpd", true) -> TaskType.DASH
            else -> TaskType.HTTP
        }
        val speedBytes = speedKb.trim().toLongOrNull()?.let { if (it > 0) it * 1024 else null }
        vm.enqueue(
            DownloadRequest(
                url = url,
                name = name.trim().ifBlank { probeResult?.fileName },
                dir = dir.trim(),
                threads = threads.toInt().coerceIn(1, 16),
                headers = headers,
                referer = referer.trim().ifBlank { null },
                cookie = cookie.trim().ifBlank { null },
                checksum = checksum.trim().ifBlank { null },
                checksumAlgo = checksumAlgo.trim().ifBlank { null },
                speedLimit = speedBytes,
                priority = priority,
                seqDownload = seq,
                type = type,
                tags = tags.trim().ifBlank { null },
                size = probeResult?.totalSize ?: -1,
                mimeType = probeResult?.mimeType,
                autoStart = autoStart
            )
        ) { res -> if (res is FlowResult.Success) { vm.toast("已加入下载队列"); onDismiss() } }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().flowBackdrop()) {
            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    FlowTopBar(
                        title = "新建下载",
                        subtitle = "直链 · 磁力 · 网盘 · 短视频",
                        onBack = onDismiss,
                        actions = {
                            val clip = try {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            } catch (_: Throwable) { "" }
                            FlowActionChip(text = "粘贴", icon = Icons.Default.ContentPaste, onClick = {
                                if (clip.isNotBlank()) { text = clip; scope.launch { analyze() } }
                            })
                        }
                    )
                }
            ) { padding ->
                Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    InfoBanner("仅可下载你本人所有或已获得授权的公开内容；尊重站点与内容方版权。不破解 DRM、付费墙与登录鉴权。")
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = text, onValueChange = { text = it; probeResult = null; probeError = null; fallbackUrl = null; magnetInfo = null; netdiskLink = null; shortVideoHint = false },
                        modifier = Modifier.fillMaxWidth(), label = { Text("下载链接 / 磁力 / 分享文案") },
                        placeholder = { Text("粘贴多条链接可批量导入") }, minLines = 3, maxLines = 6
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { scope.launch { analyze() } }, enabled = !probing) {
                            if (probing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("解析链接")
                        }
                        OutlinedButton(onClick = { torrentPicker.launch(arrayOf("*/*")) }) { Text("选择种子文件") }
                        OutlinedButton(onClick = { textFilePicker.launch(arrayOf("text/*")) }) { Text("导入文本") }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onOpenNetdisk) { Text("网盘链接解析") }
                        OutlinedButton(onClick = { onOpenShortVideo(text.trim()) }) { Text("短视频解析") }
                    }
                    Spacer(Modifier.height(10.dp))

                    probeError?.let { InfoBanner(it, warning = true); Spacer(Modifier.height(10.dp)) }
                    shortVideoHint.let { hint ->
                        if (hint) {
                            SectionCard(title = "检测到短视频平台分享链接") {
                                Text("支持抖音/快手/小红书/哔哩哔哩等公开分享链接解析；解析失败时可在浏览器中使用嗅探或录制兜底。", fontSize = 12.sp)
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = { onOpenShortVideo(text.trim()) }) { Text("打开短视频解析") }
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                    netdiskLink?.let { link ->
                        SectionCard(title = "识别为 ${link.provider.displayName}") {
                            Text("分享 ID：${link.shareId}", fontSize = 12.sp)
                            if (link.requiresExtractCode) Text(if (link.extractCode != null) "提取码：${link.extractCode}" else "该分享可能需要提取码，请在网盘解析页输入", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = onOpenNetdisk) { Text("进入网盘解析（遵守官方访问边界）") }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    magnetInfo?.let { m ->
                        SectionCard(title = "磁力链接预览") {
                            Text("名称：${m.displayName ?: "（元数据获取后显示）"}", fontSize = 13.sp)
                            Text("InfoHash：${m.infoHash}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (m.trackers.isNotEmpty()) Text("Tracker：${m.trackers.size} 个", fontSize = 12.sp)
                            Spacer(Modifier.height(6.dp))
                            InfoBanner("添加后将通过 DHT/PEX/LPD 与 Tracker 获取元数据；文件列表与健康度会在任务详情中展示，可勾选文件、调整优先级并开启顺序下载预览。")
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = seq, onCheckedChange = { seq = it })
                                Text("顺序下载（边下边播预览）", fontSize = 13.sp)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    probeResult?.let { p ->
                        SectionCard(title = "链接解析结果") {
                            Text(p.fileName, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                            Spacer(Modifier.height(4.dp))
                            Text("大小：${if (p.totalSize > 0) Formatters.bytes(p.totalSize) else "未知"} · 类型：${p.mimeType}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("分段下载：${if (p.supportsRanges) "支持 Range 多线程" else "不支持 Range，将自动回退单线程"}", fontSize = 12.sp, color = if (p.supportsRanges) FlowTokens.Green else FlowTokens.Amber)
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    if (probeResult != null || magnetInfo != null || fallbackUrl != null) {
                        SectionCard(title = "下载设置") {
                            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("文件名") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(value = dir, onValueChange = { dir = it }, label = { Text("存储目录（留空默认）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                            if (magnetInfo == null && fallbackUrl?.startsWith("ftp://", true) != true) {
                                Spacer(Modifier.height(8.dp))
                                Text("线程数：${threads.toInt()}", fontSize = 12.sp)
                                Slider(value = threads, onValueChange = { threads = it }, valueRange = 1f..16f, steps = 14)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = priority > 0, onCheckedChange = { priority = if (it) 1 else 0 })
                                Text("置顶优先下载", fontSize = 13.sp)
                                Spacer(Modifier.width(12.dp))
                                Checkbox(checked = autoStart, onCheckedChange = { autoStart = it })
                                Text("添加后立即开始", fontSize = 13.sp)
                            }
                            TextButton(onClick = { showAdvanced = !showAdvanced }) { Text(if (showAdvanced) "收起高级设置" else "高级设置（请求头 / 校验 / 限速 / 标签）") }
                            if (showAdvanced) {
                                OutlinedTextField(value = referer, onValueChange = { referer = it }, label = { Text("Referer") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                Spacer(Modifier.height(6.dp))
                                OutlinedTextField(value = cookie, onValueChange = { cookie = it }, label = { Text("Cookie") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
                                Spacer(Modifier.height(6.dp))
                                OutlinedTextField(value = headersText, onValueChange = { headersText = it }, label = { Text("自定义请求头（每行 Key: Value）") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(value = checksum, onValueChange = { checksum = it }, label = { Text("校验值") }, modifier = Modifier.weight(1f), singleLine = true)
                                    OutlinedTextField(value = checksumAlgo, onValueChange = { checksumAlgo = it }, label = { Text("算法 MD5/SHA-256") }, modifier = Modifier.weight(1f), singleLine = true)
                                }
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(value = speedKb, onValueChange = { speedKb = it }, label = { Text("限速 KB/s") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                    OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("标签") }, modifier = Modifier.weight(1f), singleLine = true)
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            FlowGradientButton(
                                text = "开始下载",
                                icon = Icons.Default.Download,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { startSingle() }
                            )
                        }
                    }

                    if (batchItems.isNotEmpty()) {
                        SectionCard(title = "批量导入（${batchItems.count { it.valid }} 条有效 / 共 ${batchItems.size} 条）") {
                            batchItems.forEach { item ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (item.valid) Icons.Default.CheckCircle else Icons.Default.Error, null, tint = if (item.valid) FlowTokens.Green else MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(item.normalizedUrl.take(90), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (!item.valid) Text(item.reason, fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
                                        else Text("类型：${item.kind}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            if (batchItems.any { it.normalizedUrl.startsWith("magnet:", true) }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = seq, onCheckedChange = { seq = it })
                                    Text("BT 磁力任务开启顺序下载", fontSize = 12.sp)
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = {
                                val validCount = batchItems.count { it.valid }
                                vm.enqueueAllText(text, dir.trim().ifBlank { null }) { ok ->
                                    vm.toast("批量添加完成：成功 $ok / 有效 $validCount")
                                    onDismiss()
                                }
                            }, enabled = batchItems.any { it.valid }, modifier = Modifier.fillMaxWidth()) { Text("批量加入下载队列") }
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(onClick = { showAdvanced = !showAdvanced }, modifier = Modifier.fillMaxWidth()) { Text(if (showAdvanced) "收起" else "批量任务存储设置") }
                            if (showAdvanced) {
                                OutlinedTextField(value = dir, onValueChange = { dir = it }, label = { Text("存储目录（留空默认）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                Spacer(Modifier.height(6.dp))
                                OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("标签（应用到全部）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun parseHeadersText(text: String): Map<String, String> {
    val map = mutableMapOf<String, String>()
    text.lines().forEach { line ->
        val idx = line.indexOf(':')
        if (idx > 0) {
            val k = line.substring(0, idx).trim()
            val v = line.substring(idx + 1).trim()
            if (k.isNotBlank() && v.isNotBlank()) map[k] = v
        }
    }
    return map
}
