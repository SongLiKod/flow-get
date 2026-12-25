package com.flowget.app.feature.search

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.download.DownloadRequest
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.netdisk.NetdiskRecognizer
import com.flowget.app.core.api.ApiCategories
import com.flowget.app.core.bt.BtLinkStatus
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.search.BuiltinSourceCatalog
import com.flowget.app.core.search.BuiltinSourceInfo
import com.flowget.app.core.search.ImageSearchResponse
import com.flowget.app.core.search.ImageSearchResult
import com.flowget.app.core.search.ResultType
import com.flowget.app.core.search.SearchFilter
import com.flowget.app.core.search.SearchItem
import com.flowget.app.core.search.SearchResponse
import com.flowget.app.core.search.SourceCatalogItem
import com.flowget.app.core.search.SourceCheckResult
import com.flowget.app.core.search.SourceType
import com.flowget.app.data.db.SearchFavoriteEntity
import com.flowget.app.data.db.SearchSourceEntity
import com.flowget.app.feature.common.FlowTopBar
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.IosLargeTitle
import com.flowget.app.feature.common.IosSearchField
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.SectionCard
import com.flowget.app.feature.common.SelectChip
import com.flowget.app.feature.common.TagBadge
import com.flowget.app.ui.theme.FlowTokens
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.File

private val SEARCH_TABS = listOf("全网搜索", "以图搜源", "源管理", "历史收藏")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    vm: MainViewModel,
    onOpenBrowser: (String) -> Unit,
    onOpenNetdisk: (String) -> Unit,
    onOpenPlayerPath: (String, String) -> Unit
) {
    var tab by remember { mutableStateOf(0) }
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            IosLargeTitle(
                title = "搜索",
                subtitle = "内置多引擎网页搜索 · 聚合 · 以图搜源 · 自配扩展源"
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SEARCH_TABS.forEachIndexed { idx, label ->
                    SelectChip(label, tab == idx) { tab = idx }
                }
            }
            when (tab) {
                0 -> AggregateSearchTab(vm, onOpenBrowser, onOpenNetdisk)
                1 -> ImageSearchTab(vm, onOpenBrowser, onOpenNetdisk, onOpenPlayerPath)
                2 -> SourceManagerTab(vm)
                3 -> HistoryFavoritesTab(vm) { keyword -> tab = 0; vm.pendingSearchKeyword.value = keyword }
            }
        }
    }
}

@Composable
private fun AggregateSearchTab(vm: MainViewModel, onOpenBrowser: (String) -> Unit, onOpenNetdisk: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()
    val sources by remember { vm.db.searchDao().observeSources() }.collectAsState(initial = emptyList())
    val history by remember { vm.db.searchDao().observeHistory() }.collectAsState(initial = emptyList())
    val pendingKeyword by vm.pendingSearchKeyword.collectAsState()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var response by remember { mutableStateOf<SearchResponse?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var typeFilter by remember { mutableStateOf<Set<ResultType>>(emptySet()) }
    var fileType by remember { mutableStateOf("ALL") }
    var sizePreset by remember { mutableStateOf("ANY") }
    var timePreset by remember { mutableStateOf(0) }
    var sortBy by remember { mutableStateOf("RELEVANCE") }
    var showFilters by remember { mutableStateOf(false) }
    var deepSearch by remember { mutableStateOf(true) }
    var lastDeepSearch by remember { mutableStateOf(true) }
    var btChecks by remember { mutableStateOf<Map<String, BtLinkStatus>>(emptyMap()) }
    var validatingAllBt by remember { mutableStateOf(false) }

    fun currentFilter(): SearchFilter = SearchFilter(
        fileTypes = if (fileType == "ALL") emptySet() else setOf(fileType),
        minSize = when (sizePreset) { "S" -> 100L * 1024 * 1024; "M" -> 1024L * 1024 * 1024; else -> 0 },
        maxSize = when (sizePreset) { "S" -> 100L * 1024 * 1024; "M" -> 0; else -> 0 },
        timeWithinDays = timePreset,
        sortBy = sortBy
    )

    fun runSearch(keyword: String) {
        val q = keyword.trim()
        if (q.isBlank()) return
        query = q
        lastDeepSearch = deepSearch
        scope.launch {
            searching = true; error = null
            vm.container.searchManager.addHistory(q)
            // 聚合阶段不裁剪，保留完整结果；界面筛选/排序实时在本地应用，切换条件无需重新联网
            try { response = vm.container.searchAggregator.search(q, 1, SearchFilter(), deep = deepSearch) } catch (t: Throwable) { error = t.message ?: "搜索失败" }
            searching = false
        }
    }

    fun btKey(item: SearchItem): String = item.infoHash ?: item.fingerprint

    fun validateBt(item: SearchItem) {
        if (item.type != ResultType.BT || !item.entry.startsWith("magnet:", true)) return
        val key = btKey(item)
        when (btChecks[key]) {
            is BtLinkStatus.Checking, is BtLinkStatus.Valid -> return
            else -> { }
        }
        btChecks = btChecks + (key to BtLinkStatus.Checking)
        scope.launch {
            val status = vm.container.btLinkValidator.validate(item.entry, timeoutSec = 10)
            btChecks = btChecks + (key to status)
        }
    }

    fun validateBtBatch(items: List<SearchItem>) {
        val targets = items.filter { it.type == ResultType.BT && it.entry.startsWith("magnet:", true) && btChecks[btKey(it)] !is BtLinkStatus.Valid }
            .take(3)
        if (targets.isEmpty()) { vm.toast("没有待校验的 BT 链接"); return }
        validatingAllBt = true
        btChecks = btChecks + targets.associate { btKey(it) to BtLinkStatus.Checking }
        scope.launch {
            val results = coroutineScope {
                targets.map { item ->
                    async { btKey(item) to vm.container.btLinkValidator.validate(item.entry, timeoutSec = 10) }
                }.awaitAll().toMap()
            }
            btChecks = btChecks + results
            validatingAllBt = false
            val valid = results.values.count { it is BtLinkStatus.Valid }
            vm.toast("BT 校验完成：有效 $valid/${results.size}")
        }
    }

    LaunchedEffect(pendingKeyword) {
        val k = pendingKeyword
        if (!k.isNullOrBlank()) { vm.pendingSearchKeyword.value = null; runSearch(k) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        val userEnabled = sources.count { it.enabled }
        val disabledBuiltins = settings.disabledBuiltinSources
        val baseEnabled = BuiltinSourceCatalog.baseSources.count { it.id !in disabledBuiltins }
        val btEnabled = BuiltinSourceCatalog.btProviders.count { it.id !in disabledBuiltins }
        val customSources = if (userEnabled > 0) " + $userEnabled 自定义源" else ""
        InfoBanner("内置通道：$baseEnabled/${BuiltinSourceCatalog.baseSources.size} 基础 · $btEnabled/${BuiltinSourceCatalog.btProviders.size} BT$customSources；可在「源管理」启停。")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IosSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索直链 / BT / 网页媒体 / 网盘",
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { runSearch(query) }, enabled = !searching && query.isNotBlank(), shape = RoundedCornerShape(12.dp)) {
                if (searching) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary) else Text("搜索")
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val types = listOf(null to "全部", ResultType.DIRECT to "直链", ResultType.BT to "BT/磁力", ResultType.MEDIA to "网页媒体", ResultType.CLOUD to "网盘分享", ResultType.WEB to "网页")
            types.forEach { (t, label) ->
                SelectChip(label, if (t == null) typeFilter.isEmpty() else typeFilter.contains(t)) {
                    typeFilter = if (t == null) emptySet() else if (typeFilter.contains(t)) typeFilter - t else typeFilter + t
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        val activeFilterCount = listOf(fileType != "ALL", sizePreset != "ANY", timePreset != 0, sortBy != "RELEVANCE").count { it }
        val filterSummary = listOf(
            if (fileType == "ALL") "" else fileTypeLabel(fileType),
            when (sizePreset) { "S" -> "<100MB"; "M" -> "≥1GB"; else -> "" },
            when (timePreset) { 7 -> "7天内"; 30 -> "30天内"; else -> "" },
            when (sortBy) { "SIZE" -> "按大小"; "SEEDS" -> "按做种"; else -> "" }
        ).filter { it.isNotBlank() }.joinToString(" · ")
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SelectChip("深度搜索", deepSearch) { deepSearch = !deepSearch }
            OutlinedButton(
                onClick = { showFilters = !showFilters },
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                modifier = Modifier.height(38.dp)
            ) {
                Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (activeFilterCount > 0) "筛选与排序 · $activeFilterCount" else "筛选与排序", fontSize = 12.5.sp)
                Spacer(Modifier.width(2.dp))
                Icon(if (showFilters) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            if (filterSummary.isNotBlank()) {
                Text(filterSummary, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        if (showFilters) {
            Spacer(Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                shadowElevation = 1.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.52f))
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SearchFilterGroup(
                        "文件类型",
                        listOf("ALL" to "全部类型", "VIDEO" to "视频", "AUDIO" to "音频", "DOC" to "文档", "ARCHIVE" to "压缩包", "OTHER" to "其他").map { (k, label) ->
                            Triple(label, fileType == k) { fileType = k }
                        }
                    )
                    SearchFilterGroup(
                        "大小",
                        listOf("ANY" to "任意大小", "S" to "<100MB", "M" to "≥1GB").map { (k, label) ->
                            Triple(label, sizePreset == k) { sizePreset = k }
                        }
                    )
                    SearchFilterGroup(
                        "时间",
                        listOf(0 to "不限时间", 7 to "7天内", 30 to "30天内").map { (k, label) ->
                            Triple(label, timePreset == k) { timePreset = k }
                        }
                    )
                    SearchFilterGroup(
                        "排序",
                        listOf("RELEVANCE" to "相关度", "SIZE" to "大小", "SEEDS" to "做种数").map { (k, label) ->
                            Triple(label, sortBy == k) { sortBy = k }
                        }
                    )
                    if (activeFilterCount > 0) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = {
                                fileType = "ALL"; sizePreset = "ANY"; timePreset = 0; sortBy = "RELEVANCE"
                            }) { Text("重置筛选", fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
        if (searching) {
            LinearProgressRow("正在聚合内置网页、网盘与 BT 通道（并行检索，部分来源超时不影响其他结果）…")
        }
        error?.let { InfoBanner(it, warning = true); Spacer(Modifier.height(8.dp)) }
        if (history.isNotEmpty() && response == null && !searching) {
            Spacer(Modifier.height(12.dp))
            Text("最近搜索", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(7.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                history.take(12).forEach { h -> SelectChip(h.keyword.take(16), false) { runSearch(h.keyword) } }
            }
        }
        val resp = response
        if (resp != null) {
            Spacer(Modifier.height(8.dp))
            val ranked = remember(resp, fileType, sizePreset, timePreset, sortBy, query) {
                vm.container.searchAggregator.rank(resp.items, query, currentFilter())
            }
            val filtered = ranked.filter { typeFilter.isEmpty() || it.type in typeFilter }
            val btCandidates = filtered.filter { it.type == ResultType.BT && it.entry.startsWith("magnet:", true) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "找到 ${filtered.size} 条结果 · 用时 ${resp.elapsedMs}ms${if (lastDeepSearch) " · 深度搜索" else ""}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (btCandidates.isNotEmpty()) {
                    TextButton(onClick = { validateBtBatch(btCandidates) }, enabled = !validatingAllBt) {
                        Text(if (validatingAllBt) "校验中…" else "校验 BT 链接", fontSize = 11.sp)
                    }
                }
            }
            if (resp.errors.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                InfoBanner("部分来源失败（不影响其他结果）：\n" + resp.errors.entries.joinToString("\n") { "${it.key}：${it.value}" }, warning = true)
            }
            if (resp.notes.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    resp.notes.entries.joinToString("\n") { "${it.key}：${it.value}" },
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (filtered.isEmpty() && !searching) {
                Spacer(Modifier.height(16.dp))
                val looksExactCode = Regex("""^[A-Za-z]{2,12}[-_ ]?\d{2,8}(?:[-_ ]\d{2,6})?$""").matches(query.trim())
                Text(
                    if (looksExactCode) "未找到「$query」的精确匹配结果。BT 结果取决于已启用的 BT 通道与索引是否收录该编号；可在「源管理」开启更多 BT 通道（如 BTDig / BT4G / Torrent Kitty / Sukebei Nyaa / JavDB）后重试。"
                    else "未找到匹配结果，可调整筛选条件或添加更多搜索源。",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val grouped = filtered.groupBy { it.type }.toList().sortedBy { it.first.ordinal }
            grouped.forEach { (type, items) ->
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TagBadge(type.label, groupColor(type))
                    Spacer(Modifier.width(6.dp))
                    Text("${items.size} 条", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                items.forEach { item ->
                    val key = btKey(item)
                    SearchResultCard(
                        vm = vm,
                        item = item,
                        onOpenBrowser = onOpenBrowser,
                        onOpenNetdisk = onOpenNetdisk,
                        btStatus = if (item.type == ResultType.BT) btChecks[key] else null,
                        onValidateBt = if (item.type == ResultType.BT && item.entry.startsWith("magnet:", true)) {
                            { validateBt(item) }
                        } else null
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun SearchFilterGroup(title: String, chips: List<Triple<String, Boolean, () -> Unit>>) {
    Column {
        Text(title, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            chips.forEach { (label, selected, onClick) ->
                SelectChip(label, selected, onClick)
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    vm: MainViewModel,
    item: SearchItem,
    onOpenBrowser: (String) -> Unit,
    onOpenNetdisk: (String) -> Unit,
    btStatus: BtLinkStatus? = null,
    onValidateBt: (() -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    fun primaryAction() {
        when (item.type) {
            ResultType.BT -> {
                if (!item.canDownload) { vm.toast("该来源受访问限制，不提供下载入口"); return }
                if (item.entry.startsWith("magnet:", true)) {
                    vm.enqueue(DownloadRequest(url = item.entry, name = item.title.take(120), type = TaskType.BT)) { if (it is FlowResult.Success) vm.toast("已加入 BT 下载队列") }
                } else onOpenBrowser(item.detailPage ?: item.entry)
            }
            ResultType.DIRECT -> {
                if (!item.canDownload) { vm.toast("该来源受访问限制，不提供下载入口"); return }
                val type = when {
                    item.entry.contains(".m3u8", true) -> TaskType.M3U8
                    item.entry.contains(".mpd", true) -> TaskType.DASH
                    else -> TaskType.HTTP
                }
                vm.enqueue(DownloadRequest(url = item.entry, name = item.title.take(120), type = type)) { if (it is FlowResult.Success) vm.toast("已加入下载队列") }
            }
            ResultType.MEDIA -> {
                if (!item.canDownload) { vm.toast("该来源受访问限制，不提供下载入口"); return }
                val entry = item.entry
                if (entry.contains(".m3u8", true) || entry.contains(".mpd", true)) {
                    val type = if (entry.contains(".mpd", true)) TaskType.DASH else TaskType.M3U8
                    vm.enqueue(DownloadRequest(url = entry, name = item.title.take(120), type = type)) { if (it is FlowResult.Success) vm.toast("已加入流媒体下载队列") }
                } else if (Regex("""\.(mp4|webm|mkv|mov|flv|ts|mp3|m4a|aac|flac|wav|ogg)(\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(entry.substringBefore('?'))) {
                    vm.enqueue(DownloadRequest(url = entry, name = item.title.take(120), type = TaskType.HTTP)) { if (it is FlowResult.Success) vm.toast("已加入下载队列") }
                } else onOpenBrowser(item.detailPage ?: entry)
            }
            ResultType.CLOUD -> {
                if (item.entry.startsWith("http", true) && NetdiskRecognizer.recognize(item.entry) is FlowResult.Success) {
                    val shareText = if (!item.extractCode.isNullOrBlank()) "${item.entry} 提取码：${item.extractCode}" else item.entry
                    vm.openNetdisk(shareText); onOpenNetdisk(shareText)
                } else onOpenBrowser(item.detailPage ?: item.entry)
            }
            ResultType.WEB -> onOpenBrowser(item.detailPage ?: item.entry)
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { primaryAction() },
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 0.dp,
        shadowElevation = 1.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.52f))
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(item.title, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.snippet.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(item.snippet, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TagBadge(item.sourceName.ifBlank { item.source }.take(14), groupColor(item.type))
                if (item.fileType.isNotBlank()) TagBadge(fileTypeLabel(item.fileType))
                if (item.size > 0) Text(Formatters.bytes(item.size), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (item.seeds > 0) Text("做种 ${item.seeds}", fontSize = 11.sp, color = FlowTokens.Green)
                if (item.time > 0) Text(Formatters.etaClock(item.time), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (item.type == ResultType.CLOUD) {
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TagBadge(item.cloudProvider ?: "网盘", FlowTokens.Cyan)
                    if (item.requiresExtractCode) TagBadge(if (item.extractCode != null) "提取码 ${item.extractCode}" else "需要提取码", FlowTokens.Amber) else TagBadge("无需提取码", FlowTokens.Green)
                    if (!item.canDownload || item.accessRestricted) TagBadge("受访问限制", MaterialTheme.colorScheme.error)
                }
            }
            if (btStatus != null) {
                Spacer(Modifier.height(6.dp))
                when (btStatus) {
                    is BtLinkStatus.Checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.8.dp, color = FlowTokens.Cyan)
                        Text("正在校验 BT 链接（获取种子元数据）…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    is BtLinkStatus.Valid -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TagBadge("BT 有效", FlowTokens.Green)
                        Text(
                            "元数据已获取 · ${Formatters.bytes(btStatus.size)} · ${btStatus.files} 个文件 · ${"%.1f".format(btStatus.elapsedMs / 1000.0)}s",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    is BtLinkStatus.Invalid -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TagBadge("BT 无效", FlowTokens.Red)
                        Text(btStatus.reason, fontSize = 11.sp, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    is BtLinkStatus.NoMetadata -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TagBadge("未验证", FlowTokens.Amber)
                        Text(btStatus.reason, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.entry.take(70), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (onValidateBt != null) {
                    val checking = btStatus is BtLinkStatus.Checking
                    TextButton(onClick = onValidateBt, enabled = !checking) {
                        Text(
                            when (btStatus) {
                                is BtLinkStatus.Checking -> "校验中…"
                                is BtLinkStatus.Valid, is BtLinkStatus.NoMetadata, is BtLinkStatus.Invalid -> "重新校验"
                                null -> "校验"
                            },
                            fontSize = 11.sp
                        )
                    }
                }
                val actionText = when (item.type) {
                    ResultType.CLOUD -> if (!item.canDownload) "官方流程" else if (NetdiskRecognizer.recognize(item.entry) is FlowResult.Success) "解析下载" else "打开页面"
                    ResultType.WEB -> "打开网页"
                    ResultType.BT -> if (item.entry.startsWith("magnet:", true)) "下载" else "打开页面"
                    ResultType.MEDIA -> if (Regex("""\.(m3u8|mpd|mp4|webm|mkv|mov|flv|ts|mp3|m4a|aac|flac|wav|ogg)(\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(item.entry.substringBefore('?'))) "下载" else "打开页面"
                    ResultType.DIRECT -> "下载"
                }
                TextButton(onClick = { if (!item.canDownload) onOpenBrowser(item.detailPage ?: item.entry) else primaryAction() }, enabled = item.canDownload || item.type == ResultType.CLOUD) { Text(actionText, fontSize = 11.sp) }
            }
        }
    }
}

@Composable
private fun BuiltinToggleRow(info: BuiltinSourceInfo, enabled: Boolean, check: SourceCheckResult? = null, onToggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(info.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                TagBadge(
                    info.badge,
                    when (info.type) {
                        SourceType.BT -> FlowTokens.Violet
                        SourceType.WEB -> FlowTokens.Blue
                        SourceType.CLOUD -> FlowTokens.Cyan
                        else -> FlowTokens.Green
                    }
                )
                if (check != null) {
                    TagBadge(if (check.ok) "可用 ${check.count} 条" else "未返回", if (check.ok) FlowTokens.Green else FlowTokens.Amber)
                }
            }
            Text(info.description, fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (check != null && !check.ok) {
                Text(check.message, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = enabled, onCheckedChange = onToggle)
    }
}

@Composable
private fun SourceManagerTab(vm: MainViewModel) {
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()
    val sources by remember { vm.db.searchDao().observeSources() }.collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<SearchSourceEntity?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var exportText by remember { mutableStateOf("") }
    var testKeyword by remember { mutableStateOf("流浪地球") }
    var sourceChecks by remember { mutableStateOf<Map<String, SourceCheckResult>>(emptyMap()) }
    var checkingBuiltins by remember { mutableStateOf(false) }
    var checkingCustom by remember { mutableStateOf(false) }
    var checkingSourceIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var catalogUrl by remember(settings.searchSourceCatalogUrl) { mutableStateOf(settings.searchSourceCatalogUrl) }
    var catalogItems by remember { mutableStateOf<List<Pair<SourceCatalogItem, SourceCheckResult>>>(emptyList()) }
    var catalogLoading by remember { mutableStateOf(false) }
    var catalogMessage by remember { mutableStateOf<String?>(null) }
    var addedCatalogKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun checkBuiltinSources() {
        if (checkingBuiltins) return
        checkingBuiltins = true
        scope.launch {
            try {
                val res = vm.container.searchAggregator.checkBuiltinSources(testKeyword)
                sourceChecks = sourceChecks + res.mapKeys { "builtin:${it.key}" }
                val ok = res.values.count { it.ok }
                vm.toast("内置通道检测完成：可用 $ok/${res.size}")
            } catch (t: Throwable) {
                vm.toast("检测失败：${t.message ?: "请求错误"}")
            } finally {
                checkingBuiltins = false
            }
        }
    }

    fun checkCustomSources() {
        if (checkingCustom) return
        if (sources.isEmpty()) { vm.toast("暂无自定义源"); return }
        checkingCustom = true
        val snapshot = sources
        scope.launch {
            try {
                val results = mutableMapOf<String, SourceCheckResult>()
                for (chunk in snapshot.chunked(3)) {
                    val part = coroutineScope {
                        chunk.map { source ->
                            async { source.id to vm.container.searchAggregator.checkSource(source.name, source.type, source.configJson, testKeyword) }
                        }.awaitAll()
                    }
                    part.forEach { results[it.first] = it.second }
                    sourceChecks = sourceChecks + results
                }
                val ok = results.values.count { it.ok }
                vm.toast("自定义源检测完成：可用 $ok/${snapshot.size}")
            } catch (t: Throwable) {
                vm.toast("检测失败：${t.message ?: "请求错误"}")
            } finally {
                checkingCustom = false
            }
        }
    }

    fun checkSingleSource(source: SearchSourceEntity) {
        if (source.id in checkingSourceIds) return
        checkingSourceIds = checkingSourceIds + source.id
        scope.launch {
            val res = vm.container.searchAggregator.checkSource(source.name, source.type, source.configJson, testKeyword)
            sourceChecks = sourceChecks + (source.id to res)
            checkingSourceIds = checkingSourceIds - source.id
        }
    }

    fun loadCatalog() {
        val url = catalogUrl.trim()
        if (url.isBlank()) { vm.toast("请输入在线源目录地址"); return }
        if (catalogLoading) return
        catalogLoading = true
        catalogMessage = null
        catalogItems = emptyList()
        addedCatalogKeys = emptySet()
        scope.launch {
            try {
                vm.container.apiConfigRepo.setCatalogUrl(url)
                val items = vm.container.searchManager.fetchCatalog(url)
                if (items.isEmpty()) {
                    catalogMessage = "目录中没有可用搜索源"
                    return@launch
                }
                val checked = mutableListOf<Pair<SourceCatalogItem, SourceCheckResult>>()
                for (chunk in items.chunked(3)) {
                    val part = coroutineScope {
                        chunk.map { item ->
                            async { item to vm.container.searchAggregator.checkSource(item.name, item.type, item.configJson, testKeyword) }
                        }.awaitAll()
                    }
                    checked.addAll(part)
                    catalogItems = checked.toList()
                }
                val ok = checked.count { it.second.ok }
                catalogMessage = "检测完成：有效 $ok/${checked.size}（关键词：${testKeyword.trim().ifBlank { "流浪地球" }}）"
            } catch (t: Throwable) {
                catalogMessage = "拉取失败：${t.message ?: "网络错误"}"
            } finally {
                catalogLoading = false
            }
        }
    }

    fun catalogAdded(item: SourceCatalogItem): Boolean =
        item.key in addedCatalogKeys || sources.any { it.name == item.name && it.configJson == item.configJson }

    fun addCatalogItem(item: SourceCatalogItem, onDone: (() -> Unit)? = null) {
        scope.launch {
            when (val res = vm.container.searchManager.add(item.name, item.type, item.configJson, item.enabled)) {
                is FlowResult.Success -> {
                    addedCatalogKeys = addedCatalogKeys + item.key
                    vm.toast("已添加：${item.name}")
                    onDone?.invoke()
                }
                is FlowResult.Failure -> vm.toast("添加失败：${res.detail ?: res.code.title}")
                else -> { }
            }
        }
    }

    fun addAllValidCatalog() {
        val valid = catalogItems.filter { it.second.ok && !catalogAdded(it.first) }.map { it.first }
        if (valid.isEmpty()) { vm.toast("没有待添加的有效源"); return }
        scope.launch {
            var added = 0
            valid.forEach { item ->
                val res = vm.container.searchManager.add(item.name, item.type, item.configJson, item.enabled)
                if (res is FlowResult.Success) {
                    addedCatalogKeys = addedCatalogKeys + item.key
                    added++
                }
            }
            vm.toast("已添加 $added 个有效搜索源")
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        InfoBanner("内置通道可在下方启停；在线目录拉取后用关键词实测，只把能返回结果的源加入列表。")
        Spacer(Modifier.height(8.dp))

        SectionCard(title = "在线搜索源管理") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = testKeyword,
                    onValueChange = { testKeyword = it },
                    label = { Text("检测关键词") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = { checkBuiltinSources() },
                    enabled = !checkingBuiltins,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 11.dp),
                    modifier = Modifier.height(52.dp)
                ) {
                    if (checkingBuiltins) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp) else Text("检测内置", fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { checkCustomSources() },
                    enabled = !checkingCustom && sources.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (checkingCustom) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp) else Text("检测自定义源", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { sourceChecks = emptyMap() },
                    enabled = sourceChecks.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("清除检测", fontSize = 12.sp) }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = catalogUrl,
                onValueChange = { catalogUrl = it },
                label = { Text("在线源目录 URL（JSON）") },
                placeholder = { Text("https://example.org/sources.json") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { loadCatalog() },
                    enabled = !catalogLoading && catalogUrl.isNotBlank(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (catalogLoading) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else Text("拉取并检测", fontSize = 12.sp)
                }
                if (catalogLoading) Text("正在实测在线源…", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            catalogMessage?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, fontSize = 11.5.sp, color = if (it.startsWith("拉取失败")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (catalogItems.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                val validCount = catalogItems.count { it.second.ok }
                val pendingValid = catalogItems.count { it.second.ok && !catalogAdded(it.first) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("有效 $validCount/${catalogItems.size}", fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    if (pendingValid > 0) TextButton(onClick = { addAllValidCatalog() }) { Text("全部添加有效", fontSize = 12.sp) }
                }
                Spacer(Modifier.height(2.dp))
                catalogItems.forEach { (item, check) ->
                    val added = catalogAdded(item)
                    val typeColor = when (item.type) {
                        "BT" -> FlowTokens.Violet
                        "CLOUD" -> FlowTokens.Cyan
                        "MEDIA" -> FlowTokens.Amber
                        else -> FlowTokens.Blue
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f))
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 9.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(item.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                TagBadge(item.type, typeColor)
                                TagBadge(if (check.ok) "有效" else "无效", if (check.ok) FlowTokens.Green else FlowTokens.Red)
                            }
                            if (item.description.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(item.description, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${check.message} · ${check.elapsedMs}ms",
                                    fontSize = 10.5.sp,
                                    color = if (check.ok) FlowTokens.Green else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (check.ok) {
                                    TextButton(onClick = { if (!added) addCatalogItem(item) }, enabled = !added) {
                                        Text(if (added) "已添加" else "添加", fontSize = 11.5.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        val disabledBuiltins = settings.disabledBuiltinSources
        val enabledBt = BuiltinSourceCatalog.btProviders.count { it.id !in disabledBuiltins }
        SectionCard(title = "内置通道管理（${BuiltinSourceCatalog.baseSources.size + enabledBt}/${BuiltinSourceCatalog.all.size} 已启用）") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TagBadge("网页", FlowTokens.Blue)
                TagBadge("网盘", FlowTokens.Cyan)
                TagBadge("BT · $enabledBt", FlowTokens.Violet)
                TagBadge(searchEngineLabel(settings.searchEngine), FlowTokens.Green)
            }
            Spacer(Modifier.height(8.dp))
            BuiltinSourceCatalog.baseSources.forEach { info ->
                BuiltinToggleRow(info, info.id !in disabledBuiltins, sourceChecks["builtin:${info.id}"]) { enabled ->
                    scope.launch {
                        vm.container.settingsRepo.setBuiltinSourceEnabled(info.id, enabled)
                        vm.toast("${info.name}已${if (enabled) "启用" else "停用"}")
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("内置 BT 通道", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    scope.launch {
                        vm.container.settingsRepo.setBuiltinSourcesEnabled(BuiltinSourceCatalog.btIds, true)
                        vm.toast("已启用全部 BT 通道")
                    }
                }) { Text("全部启用", fontSize = 11.sp) }
                TextButton(onClick = {
                    scope.launch {
                        vm.container.settingsRepo.setBuiltinSourcesEnabled(BuiltinSourceCatalog.btIds, false)
                        vm.toast("已关闭全部 BT 通道")
                    }
                }) { Text("全部关闭", fontSize = 11.sp) }
            }
            BuiltinSourceCatalog.btProviders.forEach { info ->
                BuiltinToggleRow(info, info.id !in disabledBuiltins, sourceChecks["builtin:${info.id}"]) { enabled ->
                    scope.launch {
                        vm.container.settingsRepo.setBuiltinSourceEnabled(info.id, enabled)
                        vm.toast("${info.name}已${if (enabled) "启用" else "停用"}")
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("番号类关键词优先开启 BTDig、BT4G、Torrent Kitty、Sukebei Nyaa、JavDB；检测不可用的通道可关闭以缩短耗时。", fontSize = 11.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { showAdd = true }) { Icon(Icons.Default.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("添加自定义源") }
            OutlinedButton(onClick = {
                scope.launch { exportText = vm.container.searchManager.exportSources(); showExport = true }
            }) { Text("导出配置") }
            OutlinedButton(onClick = { showImport = true }) { Text("导入配置") }
        }
        Spacer(Modifier.height(10.dp))
        if (sources.isEmpty()) {
            SectionCard(title = "暂无自定义搜索源") {
                Text("内置通道可在上方按需启停，自定义源可留空。也可以添加你信任的公开索引源，例如：\n• JSON API：{\"mode\":\"json\",\"urlTemplate\":\"https://example.org/api/search?q={keyword}&page={page}\",\"itemsPath\":\"data.list\",\"fields\":{\"title\":\"name\",\"link\":\"url\",\"magnet\":\"magnet\",\"size\":\"size\",\"seeds\":\"seeds\"}}\n• HTML 页面：{\"mode\":\"html\",\"urlTemplate\":\"https://example.org/search?q={keyword}&p={page}\"}\n• Torznab：{\"mode\":\"torznab\",\"urlTemplate\":\"https://example.org/api?t=search&q={keyword}&apikey=YOUR_KEY\"}", fontSize = 11.sp, lineHeight = 17.sp)
            }
        } else {
            sources.forEach { s ->
                val check = sourceChecks[s.id]
                val checking = s.id in checkingSourceIds
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TagBadge(s.type)
                                TagBadge(if (s.enabled) "已启用" else "已禁用", if (s.enabled) FlowTokens.Green else MaterialTheme.colorScheme.onSurfaceVariant)
                                if (check != null) TagBadge(if (check.ok) "有效 ${check.count} 条" else "未返回", if (check.ok) FlowTokens.Green else FlowTokens.Amber)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(s.configJson, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            if (check != null) {
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    if (check.ok) "检测通过：${check.message} · ${check.elapsedMs}ms" else "检测：${check.message}",
                                    fontSize = 10.5.sp,
                                    color = if (check.ok) FlowTokens.Green else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(checked = s.enabled, onCheckedChange = { scope.launch { vm.container.searchManager.update(s.copy(enabled = it)) } })
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = { checkSingleSource(s) }, enabled = !checking) { Text(if (checking) "检测中…" else "检测", fontSize = 12.sp) }
                        OutlinedButton(onClick = { editing = s }) { Text("编辑", fontSize = 12.sp) }
                        OutlinedButton(onClick = { scope.launch { vm.container.searchManager.delete(s.id); vm.toast("已删除搜索源") } }) { Text("删除", fontSize = 12.sp) }
                        OutlinedButton(onClick = {
                            scope.launch { vm.container.searchManager.addFavorite(s.name, "SOURCE", s.id); vm.toast("已收藏该源") }
                        }) { Text("收藏", fontSize = 12.sp) }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    if (showAdd || editing != null) {
        val existing = editing
        var name by remember(existing?.id) { mutableStateOf(existing?.name ?: "") }
        var type by remember(existing?.id) { mutableStateOf(existing?.type ?: "WEB") }
        var config by remember(existing?.id) { mutableStateOf(existing?.configJson ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editing = null },
            title = { Text(if (existing != null) "编辑搜索源" else "添加搜索源") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(6.dp))
                    Text("来源类型", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("WEB" to "网页索引", "BT" to "BT索引", "CLOUD" to "网盘聚合", "MEDIA" to "媒体").forEach { (k, label) ->
                            SelectChip(label, type == k) { type = k }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = config, onValueChange = { config = it }, label = { Text("源配置 JSON") }, modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp), maxLines = 10)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { config = """{"mode":"json","urlTemplate":"https://example.org/api/search?q={keyword}&page={page}","itemsPath":"data.list","fields":{"title":"name","link":"url","magnet":"magnet","size":"size","seeds":"seeds"}}""" }) { Text("JSON 示例", fontSize = 11.sp) }
                        TextButton(onClick = { config = """{"mode":"html","urlTemplate":"https://example.org/search?q={keyword}&page={page}"}""" }) { Text("HTML 示例", fontSize = 11.sp) }
                        TextButton(onClick = { config = """{"mode":"torznab","urlTemplate":"https://example.org/api?t=search&q={keyword}&page={page}"}""" }) { Text("Torznab 示例", fontSize = 11.sp) }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isBlank() || config.isBlank()) { vm.toast("请填写名称与配置"); return@Button }
                    scope.launch {
                        if (existing != null) {
                            vm.container.searchManager.update(existing.copy(name = name.trim(), type = type, configJson = config.trim()))
                            vm.toast("搜索源已更新")
                        } else {
                            when (val res = vm.container.searchManager.add(name.trim(), type, config.trim())) {
                                is FlowResult.Success -> vm.toast("搜索源已添加")
                                is FlowResult.Failure -> vm.toast("${res.code.title}：${res.detail}")
                                else -> { }
                            }
                        }
                        showAdd = false; editing = null
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editing = null }) { Text("取消") } }
        )
    }
    if (showExport) {
        AlertDialog(
            onDismissRequest = { showExport = false },
            title = { Text("导出源配置") },
            text = { Column(Modifier.height(320.dp).verticalScroll(rememberScrollState())) { Text(exportText, fontSize = 11.sp) } },
            confirmButton = { TextButton(onClick = { showExport = false }) { Text("关闭") } }
        )
    }
    if (showImport) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("导入源配置") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("粘贴 JSON 数组") }, modifier = Modifier.fillMaxWidth().height(240.dp), maxLines = 12) },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        try {
                            val count = vm.container.searchManager.importSources(text)
                            vm.toast("已导入 $count 个搜索源")
                            showImport = false
                        } catch (t: Throwable) { vm.toast("导入失败：${t.message}") }
                    }
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showImport = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun HistoryFavoritesTab(vm: MainViewModel, onKeyword: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val history by remember { vm.db.searchDao().observeHistory() }.collectAsState(initial = emptyList())
    val favorites by remember { vm.db.searchDao().observeFavorites() }.collectAsState(initial = emptyList())
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        SectionCard(title = "搜索历史（可清空）") {
            if (history.isEmpty()) Text("暂无搜索历史", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            history.take(50).forEach { h ->
                Row(Modifier.fillMaxWidth().clickable { onKeyword(h.keyword) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Search, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text(h.keyword, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(Formatters.etaClock(h.createdAt), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { scope.launch { vm.container.searchManager.addFavorite(h.keyword, "PAGE", h.keyword); vm.toast("已收藏") } }) { Text("收藏", fontSize = 10.sp) }
                }
            }
            if (history.isNotEmpty()) {
                TextButton(onClick = { scope.launch { vm.container.searchManager.clearHistory(); vm.toast("已清空搜索历史") } }) { Text("清空历史", color = MaterialTheme.colorScheme.error) }
            }
        }
        Spacer(Modifier.height(10.dp))
        SectionCard(title = "我的收藏") {
            if (favorites.isEmpty()) Text("暂无收藏；可收藏常用索引源与搜索词/页面", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            favorites.forEach { fav ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    TagBadge(if (fav.type == "SOURCE") "源" else "页面")
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(fav.name, fontSize = 13.sp)
                        Text(fav.value.take(60), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { scope.launch { vm.container.searchManager.removeFavorite(fav.id) } }) { Icon(Icons.Default.Delete, "删除", modifier = Modifier.size(18.dp)) }
                }
            }
        }
    }
}

@Composable
private fun ImageSearchTab(
    vm: MainViewModel,
    onOpenBrowser: (String) -> Unit,
    onOpenNetdisk: (String) -> Unit,
    onOpenPlayerPath: (String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()
    val cache by remember { vm.db.statsDao().observeImageCache() }.collectAsState(initial = emptyList())
    var selectedImage by remember { mutableStateOf<File?>(null) }
    var selectedVideo by remember { mutableStateOf<File?>(null) }
    var previewBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var response by remember { mutableStateOf<ImageSearchResponse?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var remoteUrl by remember(settings.remoteImageSearchUrl) { mutableStateOf(settings.remoteImageSearchUrl) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val file = copyUriToCache(context, uri, "img_${System.currentTimeMillis()}")
            if (file != null) {
                selectedImage = file; selectedVideo = null; previewBitmap = try { BitmapFactory.decodeFile(file.absolutePath) } catch (_: Throwable) { null }
                response = null; error = null
            }
        }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val file = copyUriToCache(context, uri, "clip_${System.currentTimeMillis()}")
            if (file != null) { selectedVideo = file; selectedImage = null; previewBitmap = null; response = null; error = null }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        InfoBanner("以图搜源与片段溯源仅用于识别作品出处。默认只在本地提取感知特征并比对你的本地媒体库，不会上传图片/视频；仅当你开启「允许上传到检索服务」并配置服务地址后才会向该地址上传，且无后台静默上传。")
        Spacer(Modifier.height(8.dp))
        SectionCard(title = "检索来源与隐私设置") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = settings.imageUploadConsent, onCheckedChange = { v -> scope.launch { vm.settingsRepo.update { it.copy(imageUploadConsent = v) } } })
                Text("允许上传图片到远程检索服务（默认关闭）", fontSize = 12.sp)
            }
            OutlinedTextField(value = remoteUrl, onValueChange = { remoteUrl = it }, label = { Text("远程检索接口 URL（POST multipart image；返回 results[]）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    scope.launch {
                        vm.container.apiConfigRepo.upsertPrimaryEndpoint(
                            ApiCategories.IMAGE, "builtin_image_search", "远程以图搜源接口",
                            remoteUrl.trim(), "POST", "POST multipart image，返回 results[]"
                        )
                        vm.toast("已保存检索服务地址")
                    }
                }) { Text("保存地址", fontSize = 12.sp) }
                OutlinedButton(onClick = { scope.launch { vm.container.imageSearchEngine.clearCache(); vm.toast("已清除搜源缓存") } }) { Text("清除缓存", fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.height(8.dp))
        SectionCard(title = "以图搜源 / 视频片段溯源") {
            previewBitmap?.let { bmp ->
                Image(bitmap = bmp.asImageBitmap(), contentDescription = "预览", modifier = Modifier.fillMaxWidth().height(180.dp))
                Spacer(Modifier.height(6.dp))
            }
            selectedVideo?.let { Text("已选择视频片段：${it.name} (${Formatters.bytes(it.length())})", fontSize = 12.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { imagePicker.launch("image/*") }) { Icon(Icons.Default.ImageSearch, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("选择图片") }
                OutlinedButton(onClick = { videoPicker.launch("video/*") }) { Text("选择视频片段") }
                Button(onClick = {
                    scope.launch {
                        busy = true; error = null; response = null
                        val downloadDir = vm.container.storage.defaultDir()
                        if (selectedImage != null) {
                            when (val res = vm.container.imageSearchEngine.searchByImage(selectedImage!!, downloadDir) { progress = it }) {
                                is FlowResult.Success -> response = res.data
                                is FlowResult.Failure -> error = res.detail ?: res.code.title
                                else -> { }
                            }
                        } else if (selectedVideo != null) {
                            when (val res = vm.container.imageSearchEngine.traceVideo(selectedVideo!!, downloadDir) { progress = it }) {
                                is FlowResult.Success -> response = res.data
                                is FlowResult.Failure -> error = res.detail ?: res.code.title
                                else -> { }
                            }
                        } else error = "请先选择图片或视频片段"
                        busy = false
                    }
                }, enabled = !busy && (selectedImage != null || selectedVideo != null)) {
                    if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("开始检索")
                }
            }
            if (busy && progress.isNotBlank()) { Spacer(Modifier.height(6.dp)); LinearProgressRow(progress) }
            error?.let { Spacer(Modifier.height(6.dp)); InfoBanner(it, warning = true) }
        }
        response?.let { r ->
            Spacer(Modifier.height(8.dp))
            SectionCard(title = "检索结果（${r.results.size}）") {
                Text("特征指纹：${r.fingerprint.take(32)}…", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(r.note, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(6.dp))
                if (r.results.isEmpty()) Text("未找到足够相似的结果。可尝试更清晰的图片或开启远程检索服务。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                r.results.forEach { item ->
                    ImageResultRow(vm, item, onOpenBrowser, onOpenNetdisk, onOpenPlayerPath)
                    Divider()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SectionCard(title = "搜源缓存（${cache.size} 条，可清除）") {
            if (cache.isEmpty()) Text("暂无缓存记录", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            cache.take(10).forEach { c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("指纹 ${c.fingerprint.take(24)}… · ${if (c.uploaded) "曾授权上传" else "仅本地"} · ${Formatters.etaClock(c.createdAt)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(c.imagePath.substringAfterLast('/'), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (cache.isNotEmpty()) TextButton(onClick = { scope.launch { vm.container.imageSearchEngine.clearCache(); vm.toast("已清除搜源缓存") } }) { Text("清除全部缓存", color = MaterialTheme.colorScheme.error) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ImageResultRow(
    vm: MainViewModel,
    item: ImageSearchResult,
    onOpenBrowser: (String) -> Unit,
    onOpenNetdisk: (String) -> Unit,
    onOpenPlayerPath: (String, String) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.title, fontWeight = FontWeight.Medium, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.lowConfidence) TagBadge("低置信度", FlowTokens.Amber) else TagBadge("${(item.relevance * 100).toInt()}%", FlowTokens.Green)
        }
        Text("来源：${item.sourceName} · 相关度 ${"%.0f".format(item.relevance * 100)}%" + if (item.matchedPositionMs >= 0) " · 匹配位置 ${Formatters.duration(item.matchedPositionMs)}" else "", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item.localPath?.let { path ->
                TextButton(onClick = { onOpenPlayerPath(path, File(path).name) }) { Text("本地播放/打开", fontSize = 11.sp) }
            }
            item.pageUrl?.let { url -> TextButton(onClick = { onOpenBrowser(url) }) { Text("打开来源页", fontSize = 11.sp) } }
            item.downloadEntry?.let { entry ->
                TextButton(onClick = {
                    when (item.downloadType) {
                        "BT" -> vm.enqueue(DownloadRequest(url = entry, name = item.title.take(100), type = TaskType.BT)) { }
                        "MEDIA" -> onOpenBrowser(entry)
                        "DIRECT" -> vm.enqueue(DownloadRequest(url = entry, name = item.title.take(100), type = TaskType.HTTP)) { }
                        else -> vm.openNetdisk(entry)
                    }
                }) { Text("关联下载", fontSize = 11.sp) }
            }
        }
    }
}

@Composable
private fun LinearProgressRow(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun groupColor(type: ResultType): Color = when (type) {
    ResultType.BT -> FlowTokens.Violet
    ResultType.CLOUD -> FlowTokens.Cyan
    ResultType.MEDIA -> FlowTokens.Amber
    ResultType.DIRECT -> FlowTokens.Blue
    ResultType.WEB -> Color(0xFF6B7C93)
}

private fun fileTypeLabel(key: String): String = when (key) {
    "VIDEO" -> "视频"; "AUDIO" -> "音频"; "DOC" -> "文档"; "ARCHIVE" -> "压缩包"; else -> "其他"
}

private fun copyUriToCache(context: Context, uri: Uri, prefix: String): File? {
    return try {
        val dir = File(context.cacheDir, "search_inputs").apply { mkdirs() }
        val ext = when {
            context.contentResolver.getType(uri)?.contains("png") == true -> "png"
            context.contentResolver.getType(uri)?.contains("webp") == true -> "webp"
            context.contentResolver.getType(uri)?.startsWith("video") == true -> "mp4"
            else -> "jpg"
        }
        val out = File(dir, "$prefix.$ext")
        context.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
        if (out.length() > 0) out else null
    } catch (_: Throwable) { null }
}


private fun searchEngineLabel(engine: String): String = when (engine.lowercase()) {
    "baidu" -> "百度"
    "google" -> "Google"
    "duckduckgo" -> "DuckDuckGo"
    "so" -> "360"
    else -> "必应"
}
