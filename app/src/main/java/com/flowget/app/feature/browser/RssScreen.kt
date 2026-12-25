package com.flowget.app.feature.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.core.bt.RssRule
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.download.DownloadRequest
import com.flowget.app.core.download.TaskType
import com.flowget.app.data.db.RssFeedEntity
import com.flowget.app.feature.common.FlowTopBar
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.SectionCard
import kotlinx.coroutines.launch

@Composable
fun RssScreen(vm: MainViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val feeds by remember { vm.db.rssDao().observeFeeds() }.collectAsState(initial = emptyList())
    var showAdd by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            FlowTopBar(title = "RSS 自动下载", subtitle = "订阅源管理 · 规则匹配 · 自动入队与去重", onBack = onBack, actions = {
                TextButton(onClick = { showAdd = true }) { Text("添加订阅") }
            })
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    scope.launch {
                        checking = true
                        val count = vm.container.rssEngine.checkAll()
                        checking = false
                        vm.toast("RSS 检查完成，命中 $count 条新资源")
                    }
                }, enabled = !checking) { Text(if (checking) "检查中…" else "全部检查更新") }
                OutlinedButton(onClick = { showAdd = true }) { Text("新增订阅源") }
            }
            if (feeds.isEmpty()) {
                Column(Modifier.padding(16.dp)) {
                    InfoBanner("尚未添加 RSS 订阅源。可添加你自行选择的合法 BT/资源更新源，配置关键词、正则与大小规则后自动入队；产品不预装任何站点。")
                }
            } else {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(feeds, key = { it.id }) { feed -> RssFeedCard(vm, feed) }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }

    if (showAdd) {
        var url by remember { mutableStateOf("") }
        var title by remember { mutableStateOf("") }
        var keywords by remember { mutableStateOf("") }
        var regex by remember { mutableStateOf("") }
        var minMb by remember { mutableStateOf("") }
        var maxMb by remember { mutableStateOf("") }
        var auto by remember { mutableStateOf(true) }
        var type by remember { mutableStateOf("AUTO") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("添加 RSS 订阅源") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("RSS / Atom / Torznab URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("显示名称（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = keywords, onValueChange = { keywords = it }, label = { Text("关键词（逗号分隔，命中任一）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = regex, onValueChange = { regex = it }, label = { Text("正则表达式（可选）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = minMb, onValueChange = { minMb = it }, label = { Text("最小 MB") }, modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(value = maxMb, onValueChange = { maxMb = it }, label = { Text("最大 MB") }, modifier = Modifier.weight(1f), singleLine = true)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("链接类型", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("AUTO" to "自动", "MAGNET" to "仅磁力", "DIRECT" to "仅直链").forEach { (k, label) ->
                            TextButton(onClick = { type = k }) { Text(if (type == k) "● $label" else label) }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = auto, onCheckedChange = { auto = it })
                        Text("命中规则后自动下载（否则仅列出供确认）", fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (url.isBlank()) { vm.toast("请输入 RSS 地址"); return@Button }
                    scope.launch {
                        val rule = RssRule(
                            keywords = keywords.split(',', '，').map { it.trim() }.filter { it.isNotBlank() },
                            regex = regex.trim(),
                            minSize = (minMb.toDoubleOrNull() ?: 0.0).let { (it * 1024 * 1024).toLong() },
                            maxSize = (maxMb.toDoubleOrNull() ?: 0.0).let { (it * 1024 * 1024).toLong() },
                            autoDownload = auto, type = type
                        )
                        vm.container.rssEngine.addFeed(url.trim(), title.trim(), rule)
                        showAdd = false
                        vm.toast("已添加订阅源，可点击检查更新")
                    }
                }) { Text("添加") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun RssFeedCard(vm: MainViewModel, feed: RssFeedEntity) {
    val scope = rememberCoroutineScope()
    val items by remember(feed.id) { vm.db.rssDao().observeItems(feed.id) }.collectAsState(initial = emptyList())
    val rule = remember(feed.rulesJson) { vm.container.rssEngine.rulesFromJson(feed.rulesJson) }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(feed.title.ifBlank { feed.url }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(feed.url, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        append("规则：${if (rule.keywords.isEmpty()) "全部" else rule.keywords.joinToString(",")}")
                        if (rule.regex.isNotBlank()) append(" · 正则")
                        append(" · ${if (rule.autoDownload) "自动下载" else "仅列出"}")
                    }, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = feed.enabled, onCheckedChange = { enabled -> scope.launch { vm.container.rssEngine.updateFeed(feed.copy(enabled = enabled)) } })
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                scope.launch {
                    val res = vm.container.rssEngine.checkFeed(feed)
                    vm.toast("检查完成，处理 $res 条；缓存 ${items.size} 条历史")
                }
            }) { Text("检查更新", fontSize = 12.sp) }
            OutlinedButton(onClick = { scope.launch { vm.container.rssEngine.deleteFeed(feed.id) } }) { Text("删除", fontSize = 12.sp) }
            Text("最近检查：${if (feed.lastCheckAt > 0) Formatters.etaClock(feed.lastCheckAt) else "从未"}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically))
        }
        if (items.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            items.take(15).forEach { item ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(item.title, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(buildString { if (item.size > 0) append(Formatters.bytes(item.size) + " · "); if (item.publishedAt > 0) append(Formatters.etaClock(item.publishedAt)) }, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        if (item.added) Text("已加入", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                        else {
                            TextButton(onClick = {
                                val entry = item.magnet?.takeIf { it.startsWith("magnet:") } ?: item.link
                                val type = when {
                                    entry.startsWith("magnet:", true) -> TaskType.BT
                                    entry.startsWith("ftp://", true) -> TaskType.FTP
                                    entry.contains(".m3u8", true) -> TaskType.M3U8
                                    entry.contains(".mpd", true) -> TaskType.DASH
                                    else -> TaskType.HTTP
                                }
                                scope.launch {
                                    val res = vm.engine.enqueue(DownloadRequest(url = entry, name = item.title.take(120), type = type, tags = "RSS"))
                                    if (res is FlowResult.Success) { vm.db.rssDao().markItemAdded(item.guid); vm.toast("已加入下载队列") } else vm.toast("添加失败")
                                }
                            }) { Text("加入下载", fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
    }
}
