package com.flowget.app.feature.files

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.file.ArchiveExtractor
import com.flowget.app.core.file.Cleaner
import com.flowget.app.core.file.Deduper
import com.flowget.app.core.file.ExtractProgress
import com.flowget.app.core.file.FileOpener
import com.flowget.app.core.file.HashUtil
import com.flowget.app.core.file.StorageStats
import com.flowget.app.core.file.StorageStatsCalculator
import com.flowget.app.core.file.VaultPrivacy
import com.flowget.app.core.file.VaultProgress
import com.flowget.app.core.media.MediaCategory
import com.flowget.app.core.media.MediaTypeResolver
import com.flowget.app.data.db.MediaItemEntity
import com.flowget.app.data.db.VaultEntryEntity
import com.flowget.app.feature.common.ConfirmDialog
import com.flowget.app.feature.common.EmptyState
import com.flowget.app.feature.common.ExportFileDialog
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.IosLargeTitle
import com.flowget.app.feature.common.InputDialog
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.MediaCover
import com.flowget.app.feature.common.SectionCard
import com.flowget.app.feature.common.SelectChip
import com.flowget.app.feature.common.TagBadge
import com.flowget.app.feature.player.findActivity
import com.flowget.app.ui.theme.FlowTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val LIB_TABS = listOf("媒体库", "文件", "私密空间")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(vm: MainViewModel, onOpenPlayerPath: (String, String) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var exportFile by remember { mutableStateOf<File?>(null) }
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            IosLargeTitle(
                title = "媒体与文件",
                subtitle = "本地媒体库 · 文件管理 · 私密空间"
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LIB_TABS.forEachIndexed { i, label -> SelectChip(label, tab == i) { tab = i } }
            }
            when (tab) {
                0 -> MediaLibraryTab(vm, onOpenPlayerPath) { exportFile = it }
                1 -> FilesTab(vm, onOpenPlayerPath) { exportFile = it }
                2 -> VaultTab(vm, onOpenPlayerPath)
            }
        }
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
private fun MediaLibraryTab(vm: MainViewModel, onOpenPlayerPath: (String, String) -> Unit, onExport: (File) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by vm.mediaItems.collectAsState()
    var kind by remember { mutableStateOf("ALL") }
    var sortByTime by remember { mutableStateOf(true) }
    var onlyFavorite by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDelete by remember { mutableStateOf(false) }

    val filtered = remember(items, kind, sortByTime, onlyFavorite) {
        items.filter { m ->
            val k = when (kind) { "ALL" -> true; "VIDEO" -> m.kind == "VIDEO"; "AUDIO" -> m.kind == "AUDIO"; "IMAGE" -> m.kind == "IMAGE"; "DOC" -> m.kind == "DOC"; else -> true }
            k && (!onlyFavorite || m.favorite)
        }.sortedWith(if (sortByTime) compareByDescending<MediaItemEntity> { it.addedAt } else compareBy { it.title.lowercase() })
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("ALL" to "全部", "VIDEO" to "视频", "AUDIO" to "音频", "IMAGE" to "图片", "DOC" to "文档").forEach { (k, label) -> SelectChip(label, kind == k) { kind = k } }
            SelectChip(if (sortByTime) "按时间 ↓" else "按名称 ↑", false) { sortByTime = !sortByTime }
            SelectChip("仅收藏", onlyFavorite) { onlyFavorite = !onlyFavorite }
            SelectChip(if (selectionMode) "完成" else "批量管理", selectionMode) {
                selectionMode = !selectionMode
                if (!selectionMode) selectedIds = emptySet()
            }
        }
        if (selectionMode) {
            val allSelected = filtered.isNotEmpty() && selectedIds.size == filtered.size
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = {
                    selectedIds = if (allSelected) emptySet() else filtered.map { it.id }.toSet()
                }) { Text(if (allSelected) "取消全选" else "全选", fontSize = 12.sp) }
                TextButton(onClick = { showBatchDelete = true }, enabled = selectedIds.isNotEmpty()) {
                    Text(
                        "删除所选 (${selectedIds.size})",
                        fontSize = 12.sp,
                        color = if (selectedIds.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
            }
        }
        if (filtered.isEmpty()) {
            EmptyState("暂无媒体文件", "下载完成的视频、音频、图片与文档会自动归集到媒体库", action = { TextButton(onClick = { vm.toast("请先在任务页添加下载") }) { Text("去下载") } })
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.id }) { m ->
                    MediaCard(
                        vm, m, onOpenPlayerPath, onExport,
                        selectionMode = selectionMode,
                        selected = m.id in selectedIds,
                        onToggleSelect = {
                            selectedIds = if (m.id in selectedIds) selectedIds - m.id else selectedIds + m.id
                        }
                    )
                }
                item { Spacer(Modifier.height(96.dp)) }
            }
        }
    }
    if (showBatchDelete) {
        val targets = filtered.filter { it.id in selectedIds }
        ConfirmDialog(
            title = "批量删除媒体文件",
            message = "确定删除选中的 ${targets.size} 个文件？将同时删除本地文件，此操作不可恢复。",
            confirmText = "删除",
            danger = true,
            onConfirm = {
                showBatchDelete = false
                selectionMode = false
                selectedIds = emptySet()
                scope.launch {
                    targets.forEach { item ->
                        withContext(Dispatchers.IO) {
                            try {
                                val f = File(item.path)
                                if (f.isDirectory) f.deleteRecursively() else if (f.exists()) f.delete()
                            } catch (_: Throwable) { }
                        }
                        try { vm.db.mediaDao().deleteByPath(item.path) } catch (_: Throwable) { }
                    }
                    vm.toast("已删除 ${targets.size} 个文件")
                }
            },
            onDismiss = { showBatchDelete = false }
        )
    }
}

@Composable
private fun MediaCard(
    vm: MainViewModel,
    item: MediaItemEntity,
    onOpenPlayerPath: (String, String) -> Unit,
    onExport: (File) -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var showVaultUnlock by remember { mutableStateOf(false) }
    val file = remember(item.path) { File(item.path) }
    fun moveToVault() {
        if (!file.exists()) { vm.toast("文件不存在，可能已被移动"); return }
        scope.launch {
            vm.toast("正在加密移入私密空间…")
            when (val res = vm.container.vaultStore.moveIn(file)) {
                is FlowResult.Success -> {
                    vm.db.mediaDao().deleteByPath(item.path)
                    vm.toast("已移入私密空间（加密存储）")
                }
                is FlowResult.Failure -> vm.toast("移入失败：${res.detail ?: res.code.title}")
                else -> { }
            }
        }
    }
    val kindLabel = when (item.kind) { "VIDEO" -> "视频"; "AUDIO" -> "音频"; "IMAGE" -> "图片"; "DOC" -> "文档"; else -> item.kind }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable {
            if (selectionMode) onToggleSelect()
            else if (item.kind == "VIDEO" || item.kind == "AUDIO") onOpenPlayerPath(item.path, item.title)
            else if (!FileOpener.open(context, file, item.mimeType.ifBlank { null })) vm.toast("无法打开文件")
        },
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 0.dp,
        shadowElevation = 1.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if ((item.kind == "VIDEO" || item.kind == "IMAGE") && file.exists()) {
                MediaCover(
                    file = file,
                    kind = item.kind,
                    durationMs = item.duration,
                    modifier = Modifier.width(96.dp).height(66.dp),
                    cornerRadius = 14
                )
            } else {
                Box(
                    Modifier
                        .size(66.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.10f)
                                )
                            ),
                            RoundedCornerShape(14.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(if (item.kind == "VIDEO") Icons.Default.PlayArrow else Icons.Default.InsertDriveFile, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TagBadge(kindLabel)
                    if (item.favorite) TagBadge("已收藏", FlowTokens.Amber)
                    Text(Formatters.bytes(item.size), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (item.duration > 0) Text(Formatters.duration(item.duration), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (item.resolution.isNotBlank()) Text(item.resolution, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(Formatters.etaClock(item.addedAt), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selectionMode) {
                Checkbox(checked = selected, onCheckedChange = { onToggleSelect() })
            } else Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "更多") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(if (item.kind == "IMAGE" || item.kind == "DOC") "打开" else "播放") }, onClick = {
                        menu = false
                        if (item.kind == "VIDEO" || item.kind == "AUDIO") onOpenPlayerPath(item.path, item.title) else FileOpener.open(context, file, item.mimeType.ifBlank { null })
                    })
                    DropdownMenuItem(text = { Text("打开所在目录") }, onClick = { menu = false; vm.toast("文件路径：${item.path}") })
                    DropdownMenuItem(text = { Text("导出到外部目录") }, onClick = {
                        menu = false
                        if (file.exists()) onExport(file) else vm.toast("文件不存在，无法导出")
                    })
                    DropdownMenuItem(text = { Text("分享文件") }, onClick = { menu = false; if (!FileOpener.share(context, file)) vm.toast("分享失败") })
                    DropdownMenuItem(text = { Text(if (item.favorite) "取消收藏" else "收藏") }, onClick = { menu = false; scope.launch { vm.db.mediaDao().setFavorite(item.id, !item.favorite) } })
                    DropdownMenuItem(text = { Text("清除此播放记录") }, onClick = { menu = false; scope.launch { vm.container.playbackHistory.savePosition(item.id, 0); vm.toast("已清除续播位置") } })
                    DropdownMenuItem(text = { Text("移入私密空间", color = MaterialTheme.colorScheme.error) }, onClick = {
                        menu = false
                        if (vm.container.vaultStore.isUnlocked()) moveToVault() else showVaultUnlock = true
                    })
                }
            }
        }
    }
    if (showVaultUnlock) {
        VaultUnlockDialog(
            vm = vm,
            onUnlocked = { showVaultUnlock = false; moveToVault() },
            onDismiss = { showVaultUnlock = false }
        )
    }
}

@Composable
private fun FilesTab(vm: MainViewModel, onOpenPlayerPath: (String, String) -> Unit, onExport: (File) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val defaultDir = remember { vm.container.storage.defaultDir() }
    var currentDir by remember { mutableStateOf(defaultDir) }
    var refreshKey by remember { mutableStateOf(0) }
    var stats by remember { mutableStateOf(StorageStats()) }
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var showCleanConfirm by remember { mutableStateOf(false) }
    var cleaning by remember { mutableStateOf(false) }
    var duplicates by remember { mutableStateOf<List<Deduper.DuplicateGroup>>(emptyList()) }
    var showDuplicates by remember { mutableStateOf(false) }
    var scanningDuplicates by remember { mutableStateOf(false) }
    var hashTarget by remember { mutableStateOf<File?>(null) }
    var extractTarget by remember { mutableStateOf<File?>(null) }
    var deleteTarget by remember { mutableStateOf<File?>(null) }
    var menuTarget by remember { mutableStateOf<File?>(null) }
    var vaultMoveFile by remember { mutableStateOf<File?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDelete by remember { mutableStateOf(false) }
    LaunchedEffect(currentDir) { selectedPaths = emptySet() }

    fun moveFileToVault(f: File) {
        if (!f.exists() || !f.isFile) { vm.toast("文件不存在，可能已被移动"); return }
        scope.launch {
            vm.toast("正在加密移入私密空间…")
            when (val res = vm.container.vaultStore.moveIn(f)) {
                is FlowResult.Success -> {
                    refreshKey++
                    vm.db.mediaDao().deleteByPath(f.absolutePath)
                    vm.toast("已加密移入私密空间")
                }
                is FlowResult.Failure -> vm.toast("移入失败：${res.detail ?: res.code.title}")
                else -> { }
            }
        }
    }

    LaunchedEffect(currentDir, refreshKey) {
        withContext(Dispatchers.IO) {
            stats = StorageStatsCalculator.calculate(context, defaultDir)
            files = (currentDir.listFiles()?.toList() ?: emptyList()).sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        SectionCard(title = "存储用量与清理") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("已下载占用", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(Formatters.bytes(stats.totalBytes), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                }
                Column {
                    Text("剩余空间", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(Formatters.bytes(stats.availableBytes), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                }
                Column {
                    Text("文件数", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${stats.fileCount}", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("按类型：" + stats.byCategory.entries.joinToString(" · ") { "${categoryLabel(it.key)} ${Formatters.bytes(it.value)}" }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("缓存 ${Formatters.bytes(stats.cacheBytes)} · 临时分片 ${Formatters.bytes(stats.tempBytes)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showCleanConfirm = true }, enabled = !cleaning) { Text("清理临时分片/缓存", fontSize = 12.sp) }
                OutlinedButton(onClick = {
                    scope.launch {
                        scanningDuplicates = true
                        duplicates = Deduper.findDuplicates(listOf(defaultDir))
                        scanningDuplicates = false
                        if (duplicates.isEmpty()) vm.toast("未发现重复文件") else showDuplicates = true
                    }
                }, enabled = !scanningDuplicates) { Text(if (scanningDuplicates) "扫描中…" else "查找重复文件", fontSize = 12.sp) }
                OutlinedButton(onClick = { refreshKey++ }) { Icon(Icons.Default.Refresh, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("刷新", fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.height(10.dp))
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (currentDir != defaultDir && currentDir.parentFile != null) {
                    IconButton(onClick = { currentDir = currentDir.parentFile ?: defaultDir }) { Icon(Icons.Default.ArrowBack, "上级目录") }
                } else {
                    Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp))
                }
                Text(currentDir.absolutePath, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    selectionMode = !selectionMode
                    if (!selectionMode) selectedPaths = emptySet()
                }) { Text(if (selectionMode) "完成" else "批量", fontSize = 12.sp) }
            }
            if (selectionMode) {
                val allSelected = files.isNotEmpty() && selectedPaths.size == files.size
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = {
                        selectedPaths = if (allSelected) emptySet() else files.map { it.absolutePath }.toSet()
                    }) { Text(if (allSelected) "取消全选" else "全选", fontSize = 12.sp) }
                    TextButton(onClick = { showBatchDelete = true }, enabled = selectedPaths.isNotEmpty()) {
                        Text(
                            "删除所选 (${selectedPaths.size})",
                            fontSize = 12.sp,
                            color = if (selectedPaths.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            if (files.isEmpty()) {
                Text("此目录为空", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
            }
            files.forEach { f ->
                val fileSelected = f.absolutePath in selectedPaths
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (fileSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent, RoundedCornerShape(12.dp))
                        .clickable {
                            if (selectionMode) {
                                selectedPaths = if (fileSelected) selectedPaths - f.absolutePath else selectedPaths + f.absolutePath
                            } else if (f.isDirectory) currentDir = f else if (!FileOpener.open(context, f)) vm.toast("没有可用的打开方式")
                        }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val fileCategory = remember(f.absolutePath, f.lastModified(), f.length()) {
                        if (f.isDirectory) null else MediaTypeResolver.resolve(f)
                    }
                    if (fileCategory == MediaCategory.VIDEO || fileCategory == MediaCategory.IMAGE) {
                        MediaCover(
                            file = f,
                            kind = if (fileCategory == MediaCategory.VIDEO) "VIDEO" else "IMAGE",
                            modifier = Modifier.width(52.dp).height(40.dp),
                            cornerRadius = 10
                        )
                    } else {
                        Box(
                            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(
                                Brush.verticalGradient(
                                    if (f.isDirectory) listOf(FlowTokens.Blue, FlowTokens.Blue.copy(alpha = 0.7f))
                                    else listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surfaceVariant)
                                )
                            ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (f.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                                null,
                                tint = if (f.isDirectory) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (f.isDirectory) "${f.listFiles()?.size ?: 0} 项" else "${Formatters.bytes(f.length())} · ${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(f.lastModified()))}",
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (selectionMode) {
                        Checkbox(checked = fileSelected, onCheckedChange = {
                            selectedPaths = if (fileSelected) selectedPaths - f.absolutePath else selectedPaths + f.absolutePath
                        })
                    } else {
                        IconButton(onClick = { menuTarget = f }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.MoreVert, "更多", modifier = Modifier.size(18.dp)) }
                    }
                }
                Divider()
            }
        }
        Spacer(Modifier.height(96.dp))
    }

    if (showBatchDelete) {
        val targets = files.filter { it.absolutePath in selectedPaths }
        ConfirmDialog(
            title = "批量删除文件",
            message = "确定删除选中的 ${targets.size} 项？文件夹会连同内部内容一起删除，此操作不可恢复。",
            confirmText = "删除",
            danger = true,
            onConfirm = {
                showBatchDelete = false
                selectionMode = false
                selectedPaths = emptySet()
                scope.launch {
                    withContext(Dispatchers.IO) {
                        targets.forEach { f ->
                            try { if (f.isDirectory) f.deleteRecursively() else if (f.exists()) f.delete() } catch (_: Throwable) { }
                        }
                    }
                    targets.forEach { f ->
                        try { vm.db.mediaDao().deleteByPathTree(f.absolutePath) } catch (_: Throwable) { }
                    }
                    refreshKey++
                    vm.toast("已删除 ${targets.size} 项")
                }
            },
            onDismiss = { showBatchDelete = false }
        )
    }

    if (showCleanConfirm) {
        ConfirmDialog(
            title = "清理临时分片与缓存",
            message = "将清理未完成任务残留分片、缓存目录中的临时文件；不会删除已完成文件与正在下载任务的进度。",
            confirmText = "开始清理",
            onConfirm = {
                scope.launch {
                    cleaning = true
                    val active = vm.db.taskDao().getAll().filter { it.status in listOf("QUEUED", "CONNECTING", "DOWNLOADING", "MERGING", "VERIFYING", "PAUSED") }.map { it.id }.toSet()
                    val tempDirs = File(context.filesDir, "tasks").listFiles()?.toList() ?: emptyList()
                    val res = Cleaner.clean(context, active, tempDirs)
                    cleaning = false
                    refreshKey++
                    vm.toast("已释放 ${Formatters.bytes(res.freedBytes)}（${res.deletedParts} 个任务残留，${res.deletedCacheFiles} 个缓存项）")
                }
            },
            onDismiss = { showCleanConfirm = false }
        )
    }

    if (showDuplicates) {
        AlertDialog(
            onDismissRequest = { showDuplicates = false },
            title = { Text("发现 ${duplicates.size} 组重复文件") },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    Text("共可释放 ${Formatters.bytes(duplicates.sumOf { it.wastedBytes })}；删除每组除第一个外的重复副本（需二次确认，不可恢复）。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    duplicates.forEach { g ->
                        Spacer(Modifier.height(8.dp))
                        Text("大小 ${Formatters.bytes(g.size)} · ${g.files.size} 个副本", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        g.files.forEachIndexed { idx, f ->
                            Text((if (idx == 0) "保留：" else "重复：") + f.absolutePath, fontSize = 10.sp, color = if (idx == 0) FlowTokens.Green else MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        var freed = 0L
                        duplicates.forEach { g -> g.files.drop(1).forEach { f -> freed += f.length(); f.delete() } }
                        showDuplicates = false
                        refreshKey++
                        vm.toast("已删除重复副本，释放 ${Formatters.bytes(freed)}")
                    }
                }) { Text("删除重复副本") }
            },
            dismissButton = { TextButton(onClick = { showDuplicates = false }) { Text("取消") } }
        )
    }

    menuTarget?.let { f ->
        AlertDialog(
            onDismissRequest = { menuTarget = null },
            title = { Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    FileMenuAction("打开") { menuTarget = null; if (f.isDirectory) currentDir = f else FileOpener.open(context, f) }
                    FileMenuAction("导出到外部目录") { menuTarget = null; onExport(f) }
                    if (f.isFile) {
                        FileMenuAction("分享") { menuTarget = null; FileOpener.share(context, f) }
                        FileMenuAction("计算哈希 / 校验") { hashTarget = f; menuTarget = null }
                        if (isArchive(f)) FileMenuAction("解压") { extractTarget = f; menuTarget = null }
                        FileMenuAction("移入私密空间") {
                            menuTarget = null
                            if (vm.container.vaultStore.isUnlocked()) moveFileToVault(f) else vaultMoveFile = f
                        }
                        FileMenuAction("删除文件", danger = true) { deleteTarget = f; menuTarget = null }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menuTarget = null }) { Text("关闭") } }
        )
    }

    deleteTarget?.let { f ->
        ConfirmDialog(title = "删除文件", message = "确定删除「${f.name}」？此操作不可恢复。", confirmText = "删除", danger = true,
            onConfirm = { f.delete(); scope.launch { vm.db.mediaDao().deleteByPath(f.absolutePath) }; refreshKey++; vm.toast("已删除") },
            onDismiss = { deleteTarget = null })
    }

    hashTarget?.let { f ->
        HashDialog(file = f, onDismiss = { hashTarget = null })
    }

    extractTarget?.let { f ->
        ExtractDialog(vm, file = f, onDismiss = { extractTarget = null }, onDone = { refreshKey++ })
    }

    vaultMoveFile?.let { f ->
        VaultUnlockDialog(
            vm = vm,
            onUnlocked = {
                vaultMoveFile = null
                moveFileToVault(f)
            },
            onDismiss = { vaultMoveFile = null }
        )
    }
}

@Composable
private fun FileMenuAction(text: String, danger: Boolean = false, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(text, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth())
    }
}

private fun isArchive(f: File): Boolean {
    val n = f.name.lowercase()
    return n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z") || n.endsWith(".001") || n.matches(Regex(".*\\.z\\d{2}$"))
}

@Composable
private fun HashDialog(file: File, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var algo by remember { mutableStateOf("SHA-256") }
    var computing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var result by remember { mutableStateOf<HashUtil.HashResult?>(null) }
    var expected by remember { mutableStateOf("") }
    var verified by remember { mutableStateOf<Boolean?>(null) }
    var verifying by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("文件校验：${file.name}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("MD5", "SHA-1", "SHA-256").forEach { a -> SelectChip(a, algo == a) { algo = a; result = null; verified = null } }
                }
                Spacer(Modifier.height(6.dp))
                Text("大小：${Formatters.bytes(file.length())}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (computing) {
                    Spacer(Modifier.height(6.dp))
                    androidx.compose.material3.LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text("计算中… ${(progress * 100).toInt()}%", fontSize = 11.sp)
                }
                result?.let { r ->
                    Spacer(Modifier.height(8.dp))
                    Text("${r.algo} 校验值", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(r.hex, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = expected, onValueChange = { expected = it; verified = null }, label = { Text("输入期望值进行比对") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = {
                            verifying = true
                            scope.launch {
                                verified = withContext(Dispatchers.IO) { HashUtil.verify(file, expected, r.algo) }
                                verifying = false
                            }
                        }, enabled = expected.isNotBlank() && !verifying) { Text(if (verifying) "比对中…" else "比对") }
                        verified?.let { ok -> Text(if (ok) "✓ 校验一致" else "✗ 校验不一致", color = if (ok) FlowTokens.Green else MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                computing = true; progress = 0f; result = null; verified = null
                scope.launch {
                    val total = file.length().coerceAtLeast(1)
                    result = HashUtil.compute(file, algo) { done -> progress = (done.toFloat() / total).coerceIn(0f, 1f) }
                    computing = false
                }
            }, enabled = !computing) { Text("计算校验值") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
private fun ExtractDialog(vm: MainViewModel, file: File, onDismiss: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var destPath by remember { mutableStateOf(File(file.parentFile, file.nameWithoutExtension + "_extracted").absolutePath) }
    var password by remember { mutableStateOf("") }
    var extracting by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ExtractProgress?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!extracting) onDismiss() },
        title = { Text("解压：${file.name}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("支持 ZIP / 7Z / RAR 与分卷压缩包；加密压缩包可输入密码。路径穿越（Zip Slip）已防护。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = destPath, onValueChange = { destPath = it }, label = { Text("解压目标目录") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("密码（如有）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                if (extracting) {
                    Spacer(Modifier.height(8.dp))
                    val p = progress
                    if (p != null && p.totalBytes > 0) {
                        androidx.compose.material3.LinearProgressIndicator(progress = { (p.doneBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    } else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("解压中… ${p?.currentName ?: ""}", fontSize = 11.sp)
                }
                message?.let { Spacer(Modifier.height(6.dp)); Text(it, fontSize = 12.sp, color = if (it.startsWith("成功")) FlowTokens.Green else MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                extracting = true; message = null
                scope.launch {
                    val real = ArchiveExtractor.extract(file, File(destPath), password.ifBlank { null }) { p -> progress = p }
                    extracting = false
                    when (real) {
                        is FlowResult.Success -> { message = "成功解压到 ${real.data.absolutePath}"; vm.toast("解压成功"); onDone() }
                        is FlowResult.Failure -> message = "解压失败：${real.detail ?: real.code.suggestion}"
                        else -> message = "已取消"
                    }
                }
            }, enabled = !extracting && destPath.isNotBlank()) { Text("开始解压") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !extracting) { Text("关闭") } }
    )
}

@Composable
private fun VaultTab(vm: MainViewModel, onOpenPlayerPath: (String, String) -> Unit) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val scope = rememberCoroutineScope()
    // 使用 Activity 生命周期而不是导航条目生命周期：应用退到后台才自动锁定，应用内跳转播放预览返回不锁定
    val activityLifecycleOwner = activity as? androidx.lifecycle.LifecycleOwner
    val entries by remember { vm.db.vaultDao().observeEntries() }.collectAsState(initial = emptyList())
    val auth = remember { vm.container.vaultStore.auth }
    var unlocked by remember { mutableStateOf(vm.container.vaultStore.isUnlocked()) }
    var hasPassword by remember { mutableStateOf(auth.hasPassword()) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var migration by remember { mutableStateOf<VaultProgress?>(null) }
    var busy by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableStateOf(0) }
    // 系统文件选择器会触发 ON_STOP；选文件/加密迁移期间不能自动锁定，否则返回后移入必然失败
    val suppressAutoLock = remember { mutableStateOf(false) }

    // 进入私密空间时启用 FLAG_SECURE，离开时清除；退到后台自动重新锁定
    DisposableEffect(activityLifecycleOwner) {
        activity?.let { VaultPrivacy.applySecureFlag(it, true) }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !suppressAutoLock.value) {
                vm.container.vaultStore.lock()
                unlocked = false
                password = ""
            }
        }
        activityLifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose {
            activityLifecycleOwner?.lifecycle?.removeObserver(observer)
            activity?.let { VaultPrivacy.applySecureFlag(it, false) }
        }
    }

    val credentialLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK) {
            vm.container.vaultStore.unlockAfterBiometric(true)
            unlocked = true
            error = null
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) {
            suppressAutoLock.value = false
        } else {
            scope.launch {
                busy = true; migration = VaultProgress(0, 0)
                val tempDir = File(context.cacheDir, "vault_import").apply { mkdirs() }
                val name = queryFileName(context, uri) ?: "vault_${System.currentTimeMillis()}"
                val tmp = File(tempDir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
                try {
                    context.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    when (val res = vm.container.vaultStore.moveIn(tmp) { p -> migration = p }) {
                        is FlowResult.Success -> { vm.toast("已加密存入私密空间"); refreshKey++ }
                        is FlowResult.Failure -> vm.toast("移入失败：${res.detail ?: res.code.title}")
                        else -> { }
                    }
                } catch (t: Throwable) { vm.toast("移入失败：${t.message}") }
                finally {
                    try { tmp.delete() } catch (_: Throwable) { }
                    busy = false; migration = null
                    suppressAutoLock.value = false
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        InfoBanner("私密空间使用 AES-256-GCM 分块加密（4MB/块），密钥由 Android Keystore 主密钥包裹；目录放置 .nomedia 不参与媒体扫描，进入时启用 FLAG_SECURE 防截图预览。密码由你自行保管，忘记密码将无法恢复。")
        Spacer(Modifier.height(10.dp))
        when {
            !hasPassword -> {
                SectionCard(title = "首次设置私密空间") {
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("设置密码（至少 4 位）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it }, label = { Text("确认密码") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    error?.let { Spacer(Modifier.height(4.dp)); Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        if (password.length < 4) { error = "密码至少 4 位"; return@Button }
                        if (password != confirmPassword) { error = "两次输入的密码不一致"; return@Button }
                        vm.container.vaultStore.setupPassword(password)
                        hasPassword = true; unlocked = true; error = null; password = ""; confirmPassword = ""
                        vm.toast("私密空间已创建，请牢记密码")
                    }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Lock, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("创建并进入私密空间") }
                }
            }
            !unlocked -> {
                SectionCard(title = "验证身份进入私密空间") {
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("输入密码") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    error?.let { Spacer(Modifier.height(4.dp)); Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    if (auth.isLockedOut()) Text("失败次数过多，请 ${auth.lockoutRemainingSec()} 秒后再试（失败 ${auth.failedAttemptCount()} 次）", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (vm.container.vaultStore.unlockWithPassword(password)) {
                                unlocked = true; error = null; password = ""
                            } else {
                                error = if (auth.isLockedOut()) "验证失败次数过多，已临时锁定" else "密码错误（连续失败 ${auth.failedAttemptCount()} 次）"
                            }
                        }) { Icon(Icons.Default.LockOpen, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("验证进入") }
                        if (auth.biometricAvailable(context)) {
                            OutlinedButton(onClick = {
                                auth.authenticateBiometric(activity ?: return@OutlinedButton) { ok ->
                                    activity?.runOnUiThread {
                                        if (ok) { vm.container.vaultStore.unlockAfterBiometric(true); unlocked = true; error = null }
                                        else error = "生物识别未通过，可使用密码"
                                    }
                                }
                            }) { Text("生物识别") }
                        }
                        val intent = auth.confirmCredentialIntent(context)
                        if (intent != null && android.os.Build.VERSION.SDK_INT < 28) {
                            OutlinedButton(onClick = { credentialLauncher.launch(intent) }) { Text("锁屏密码") }
                        }
                    }
                }
            }
            else -> {
                SectionCard(title = "私密文件（${entries.size} 个）") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { suppressAutoLock.value = true; filePicker.launch("*/*") }, enabled = !busy) { Icon(Icons.Default.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("添加文件（加密移入）") }
                        OutlinedButton(onClick = {
                            vm.container.vaultStore.lock(); unlocked = false; password = ""; vm.toast("私密空间已锁定")
                        }) { Icon(Icons.Default.Lock, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("锁定") }
                    }
                    if (migration != null) {
                        Spacer(Modifier.height(8.dp))
                        val m = migration!!
                        androidx.compose.material3.LinearProgressIndicator(progress = { if (m.totalBytes > 0) (m.doneBytes.toFloat() / m.totalBytes).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth())
                        Text("加密迁移中… ${Formatters.bytes(m.doneBytes)} / ${Formatters.bytes(m.totalBytes)}", fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    if (entries.isEmpty()) Text("尚无加密文件。添加文件后将以分块加密方式保存，其他应用与相册不可见。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    entries.forEach { e ->
                        VaultEntryRow(vm, e, onOpenPlayerPath, refreshKey = refreshKey, onChanged = { refreshKey++ })
                        Divider()
                    }
                }
            }
        }
        Spacer(Modifier.height(96.dp))
    }
}

@Composable
private fun VaultEntryRow(vm: MainViewModel, entry: VaultEntryEntity, onOpenPlayerPath: (String, String) -> Unit, refreshKey: Int, onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var deleteConfirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val category = remember(entry.id, entry.origName, entry.mimeType) {
        MediaTypeResolver.resolve(File(entry.origName), entry.mimeType)
    }
    val isVideo = category == MediaCategory.VIDEO
    val isImage = category == MediaCategory.IMAGE
    var thumbnail by remember(entry.id, refreshKey) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var thumbnailLoading by remember(entry.id, refreshKey) { mutableStateOf(false) }
    LaunchedEffect(entry.id, refreshKey) {
        if (isVideo || isImage) {
            thumbnailLoading = true
            thumbnail = vm.container.vaultStore.loadThumbnail(entry)
            thumbnailLoading = false
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(54.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            val bmp = thumbnail
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = if (isVideo) "视频封面" else "图片封面",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                if (isVideo) {
                    Box(
                        Modifier.size(24.dp).clip(RoundedCornerShape(999.dp)).background(Color.Black.copy(alpha = 0.48f)),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Default.PlayArrow, "播放", tint = Color.White, modifier = Modifier.size(16.dp)) }
                }
            } else {
                Icon(
                    when {
                        isVideo -> Icons.Default.PlayArrow
                        isImage -> Icons.Default.Image
                        else -> Icons.Default.InsertDriveFile
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                if (thumbnailLoading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.origName, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Formatters.bytes(entry.size)} · ${Formatters.etaClock(entry.addedAt)} · AES-256-GCM", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = {
            scope.launch {
                busy = true
                when (val res = vm.container.vaultStore.decryptToPreview(entry)) {
                    is FlowResult.Success -> {
                        val f = res.data
                        val cat = MediaTypeResolver.resolve(f, entry.mimeType)
                        if (cat == MediaCategory.VIDEO || cat == MediaCategory.AUDIO) onOpenPlayerPath(f.absolutePath, entry.origName)
                        else if (!FileOpener.open(context, f, entry.mimeType)) vm.toast("无法打开预览文件")
                    }
                    is FlowResult.Failure -> vm.toast("预览失败：${res.detail ?: res.code.title}")
                    else -> { }
                }
                busy = false
            }
        }, enabled = !busy) { Text("预览", fontSize = 11.sp) }
        TextButton(onClick = {
            scope.launch {
                busy = true
                val destDir = vm.container.storage.defaultDir()
                when (val res = vm.container.vaultStore.moveOut(entry, destDir)) {
                    is FlowResult.Success -> {
                        try { vm.container.indexMovedOutFile(res.data, entry.mimeType) } catch (_: Throwable) { }
                        vm.toast("已移出解密到：${res.data.absolutePath}")
                        onChanged()
                    }
                    is FlowResult.Failure -> vm.toast("移出失败：${res.detail ?: res.code.title}")
                    else -> { }
                }
                busy = false
            }
        }, enabled = !busy) { Text("移出", fontSize = 11.sp) }
        TextButton(onClick = { deleteConfirm = true }) { Icon(Icons.Default.Delete, "删除", modifier = Modifier.size(16.dp)) }
    }
    if (deleteConfirm) {
        ConfirmDialog(title = "删除私密文件", message = "确定永久删除「${entry.origName}」？此操作不可恢复。", confirmText = "删除", danger = true,
            onConfirm = { scope.launch { vm.container.vaultStore.deleteEntry(entry); onChanged() } },
            onDismiss = { deleteConfirm = false })
    }
}

private fun categoryLabel(key: String): String = when (key) {
    "VIDEO" -> "视频"; "AUDIO" -> "音频"; "IMAGE" -> "图片"; "DOCUMENT" -> "文档"; "ARCHIVE" -> "压缩包"; "APP" -> "应用"; else -> "其他"
}

private fun queryFileName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Throwable) { null }
}
