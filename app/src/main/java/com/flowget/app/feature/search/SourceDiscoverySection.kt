package com.flowget.app.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.core.api.ApiCategories
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.search.DiscoveryItem
import com.flowget.app.core.search.SourceCheckResult
import com.flowget.app.core.search.SourceDiscoveryEngine
import com.flowget.app.data.db.SearchSourceEntity
import com.flowget.app.feature.common.FlowActionChip
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.SectionCard
import com.flowget.app.feature.common.TagBadge
import com.flowget.app.ui.theme.FlowTokens
import kotlinx.coroutines.launch

@Composable
fun SourceDiscoverySection(
    vm: MainViewModel,
    sources: List<SearchSourceEntity>,
    testKeyword: String,
    onEditSearchSource: (SearchSourceEntity) -> Unit
) {
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()
    val apiConfigs = remember(settings.apiConfigsJson) {
        vm.container.apiConfigRepo.parseForUi(settings.apiConfigsJson, settings)
    }
    val apiEndpoints = remember(apiConfigs) {
        apiConfigs.filter {
            it.provider.isNotBlank() && it.method != "PAGE" &&
                (it.category == ApiCategories.ENGINE || it.category == ApiCategories.INDEX)
        }.associate { it.provider.lowercase() to if (it.enabled) it.endpointTemplate else "" }
    }
    val builtInCandidates = remember { SourceDiscoveryEngine.builtInCandidates() }
    var query by remember { mutableStateOf("") }
    var catalogUrl by remember(settings.searchSourceCatalogUrl) { mutableStateOf(settings.searchSourceCatalogUrl) }
    var catalogItems by remember { mutableStateOf<List<DiscoveryItem>>(emptyList()) }
    var catalogLoading by remember { mutableStateOf(false) }
    var catalogMessage by remember { mutableStateOf<String?>(null) }
    var webItems by remember { mutableStateOf<List<DiscoveryItem>>(emptyList()) }
    var webLoading by remember { mutableStateOf(false) }
    var webMessage by remember { mutableStateOf<String?>(null) }
    var checks by remember { mutableStateOf<Map<String, SourceCheckResult>>(emptyMap()) }
    var checkingKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var addedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun isAdded(item: DiscoveryItem): Boolean {
        if (item.key in addedKeys) return true
        return if (item.target == SourceDiscoveryEngine.TARGET_SEARCH) {
            sources.any { it.name == item.name && it.configJson == item.configJson }
        } else {
            apiConfigs.any { it.name == item.name && it.endpointTemplate == item.endpointTemplate }
        }
    }

    fun checkItem(item: DiscoveryItem) {
        if (item.key in checkingKeys) return
        checkingKeys = checkingKeys + item.key
        scope.launch {
            val res = if (item.target == SourceDiscoveryEngine.TARGET_SEARCH) {
                vm.container.searchAggregator.checkSource(item.name, item.sourceType, item.configJson, testKeyword)
            } else {
                SourceDiscoveryEngine.checkApiCandidate(item, testKeyword)
            }
            checks = checks + (item.key to res)
            checkingKeys = checkingKeys - item.key
        }
    }

    fun addItem(item: DiscoveryItem) {
        val added = isAdded(item)
        if (added) return
        scope.launch {
            if (item.target == SourceDiscoveryEngine.TARGET_SEARCH) {
                when (val res = vm.container.searchManager.add(item.name, item.sourceType, item.configJson, true)) {
                    is FlowResult.Success -> {
                        addedKeys = addedKeys + item.key
                        vm.toast("已添加搜索源：${item.name}")
                    }
                    is FlowResult.Failure -> vm.toast("添加失败：${res.detail ?: res.code.title}")
                    else -> { }
                }
            } else {
                when (val res = vm.container.apiConfigRepo.add(item.toApiConfig())) {
                    is FlowResult.Success -> {
                        addedKeys = addedKeys + item.key
                        vm.toast("已添加到 API 管理：${item.name}")
                    }
                    is FlowResult.Failure -> vm.toast("添加失败：${res.detail ?: res.code.title}")
                    else -> { }
                }
            }
        }
    }

    fun loadCatalog() {
        val url = catalogUrl.trim()
        if (url.isBlank()) { vm.toast("请输入在线目录地址"); return }
        if (catalogLoading) return
        catalogLoading = true
        catalogMessage = null
        catalogItems = emptyList()
        scope.launch {
            try {
                vm.container.apiConfigRepo.setCatalogUrl(url)
                val items = vm.container.searchManager.fetchCatalog(url)
                catalogItems = items.map { SourceDiscoveryEngine.catalogToDiscovery(it) }
                catalogMessage = if (catalogItems.isEmpty()) "目录为空" else "已拉取 ${catalogItems.size} 个在线源，检测通过后可添加"
            } catch (t: Throwable) {
                catalogMessage = "拉取失败：${t.message ?: "网络错误"}"
            } finally {
                catalogLoading = false
            }
        }
    }

    fun discoverWeb() {
        val q = query.trim().ifBlank { testKeyword.trim() }
        if (q.isBlank()) { vm.toast("请输入搜索关键词"); return }
        if (webLoading) return
        webLoading = true
        webMessage = null
        webItems = emptyList()
        scope.launch {
            try {
                webItems = SourceDiscoveryEngine.discoverWeb(q, settings.searchEngine, apiEndpoints)
                webMessage = if (webItems.isEmpty()) {
                    "未从网页发现可用候选；可尝试更具体的关键词，如“磁力搜索 API”“Torznab 接口”"
                } else "网页发现 ${webItems.size} 个候选，检测通过后可添加"
            } catch (t: Throwable) {
                webMessage = "联网发现失败：${t.message ?: "网络错误"}"
            } finally {
                webLoading = false
            }
        }
    }

    val builtInMatched = builtInCandidates.filter { SourceDiscoveryEngine.matches(it, query) }
    val builtInFiltered = if (query.isBlank()) builtInMatched.filter { !it.templateOnly }.take(4) else builtInMatched
    val catalogFiltered = catalogItems.filter { SourceDiscoveryEngine.matches(it, query) }
    val webFiltered = webItems.filter { SourceDiscoveryEngine.matches(it, query) }

    SectionCard(title = "搜索源发现（模板 / 在线目录 / 网页发现）") {
        Text(
            "输入关键词搜索搜索源或 API；普通候选检测通过后添加，模板可编辑后再添加。",
            fontSize = 11.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(9.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("搜索来源 / API / 网址") },
                placeholder = { Text("例如：BT、番号、Torznab、视频解析、字幕") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = { discoverWeb() },
                enabled = !webLoading,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 11.dp),
                modifier = Modifier.height(52.dp)
            ) {
                if (webLoading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                else {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("联网发现", fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = catalogUrl,
            onValueChange = { catalogUrl = it },
            label = { Text("在线源目录 URL（JSON）") },
            placeholder = { Text("https://example.org/sources.json") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { loadCatalog() },
                enabled = !catalogLoading && catalogUrl.isNotBlank(),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (catalogLoading) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else Text("拉取在线目录", fontSize = 12.sp)
            }
            catalogMessage?.let {
                Text(
                    it,
                    fontSize = 11.sp,
                    color = if (it.startsWith("拉取失败")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        webMessage?.let {
            Spacer(Modifier.height(5.dp))
            Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (builtInFiltered.isNotEmpty()) {
            DiscoveryGroupHeader("内置候选 / 模板", builtInFiltered.size)
            builtInFiltered.forEach { item ->
                DiscoveryCard(
                    item = item,
                    check = checks[item.key],
                    checking = item.key in checkingKeys,
                    added = isAdded(item),
                    testKeyword = testKeyword,
                    onCheck = { checkItem(item) },
                    onAdd = { addItem(item) },
                    onEditSearchSource = {
                        onEditSearchSource(
                            SearchSourceEntity(
                                id = "",
                                name = item.name,
                                type = item.sourceType,
                                configJson = item.configJson,
                                enabled = true
                            )
                        )
                    }
                )
                Spacer(Modifier.height(7.dp))
            }
        }
        if (catalogFiltered.isNotEmpty()) {
            DiscoveryGroupHeader("在线目录结果", catalogFiltered.size)
            catalogFiltered.forEach { item ->
                DiscoveryCard(
                    item = item,
                    check = checks[item.key],
                    checking = item.key in checkingKeys,
                    added = isAdded(item),
                    testKeyword = testKeyword,
                    onCheck = { checkItem(item) },
                    onAdd = { addItem(item) },
                    onEditSearchSource = {
                        onEditSearchSource(
                            SearchSourceEntity(
                                id = "",
                                name = item.name,
                                type = item.sourceType,
                                configJson = item.configJson,
                                enabled = true
                            )
                        )
                    }
                )
                Spacer(Modifier.height(7.dp))
            }
        }
        if (webFiltered.isNotEmpty()) {
            DiscoveryGroupHeader("网页发现结果", webFiltered.size)
            webFiltered.forEach { item ->
                DiscoveryCard(
                    item = item,
                    check = checks[item.key],
                    checking = item.key in checkingKeys,
                    added = isAdded(item),
                    testKeyword = testKeyword,
                    onCheck = { checkItem(item) },
                    onAdd = { addItem(item) },
                    onEditSearchSource = {
                        onEditSearchSource(
                            SearchSourceEntity(
                                id = "",
                                name = item.name,
                                type = item.sourceType,
                                configJson = item.configJson,
                                enabled = true
                            )
                        )
                    }
                )
                Spacer(Modifier.height(7.dp))
            }
        }
        if (query.isBlank()) {
            Spacer(Modifier.height(6.dp))
            Text("输入关键词可搜索更多 BT/搜索源模板与 API 模板。", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (builtInFiltered.isEmpty() && catalogFiltered.isEmpty() && webFiltered.isEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text("没有匹配的候选，试试“联网发现”或调整关键词。", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DiscoveryGroupHeader(title: String, count: Int) {
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.width(6.dp))
        Text("$count", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun DiscoveryCard(
    item: DiscoveryItem,
    check: SourceCheckResult?,
    checking: Boolean,
    added: Boolean,
    testKeyword: String,
    onCheck: () -> Unit,
    onAdd: () -> Unit,
    onEditSearchSource: () -> Unit
) {
    val isSearch = item.target == SourceDiscoveryEngine.TARGET_SEARCH
    val targetLabel = if (isSearch) "搜索源 · ${item.sourceType}" else "API · ${ApiCategories.label(item.category)}"
    val targetColor = if (isSearch) FlowTokens.Violet else FlowTokens.Blue
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f), RoundedCornerShape(16.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (added) TagBadge("已添加", FlowTokens.Green)
            if (item.templateOnly) TagBadge("模板", FlowTokens.Amber)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TagBadge(targetLabel, targetColor)
            TagBadge(item.origin, if (item.origin == "在线目录") FlowTokens.Cyan else if (item.origin == "网页发现") FlowTokens.Amber else FlowTokens.Blue)
            if (!isSearch && item.method.isNotBlank()) TagBadge(item.method, FlowTokens.Green)
        }
        Spacer(Modifier.height(5.dp))
        val preview = if (isSearch) item.configJson else item.endpointTemplate
        Text(
            preview.ifBlank { "未配置" },
            fontSize = 10.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (item.description.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(item.description, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (check != null) {
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TagBadge(if (check.ok) "检测通过" else "未通过", if (check.ok) FlowTokens.Green else FlowTokens.Red)
                Text(
                    "${check.message}${if (check.elapsedMs > 0) " · ${check.elapsedMs}ms" else ""}",
                    fontSize = 10.5.sp,
                    color = if (check.ok) FlowTokens.Green else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            if (item.templateOnly) {
                if (isSearch) {
                    FlowActionChip(text = "编辑并添加", icon = Icons.Default.Edit, primary = true, enabled = !added, onClick = onEditSearchSource)
                } else {
                    FlowActionChip(text = if (added) "已添加" else "添加到 API 管理", icon = Icons.Default.Add, primary = true, enabled = !added, onClick = onAdd)
                }
            } else {
                FlowActionChip(
                    text = if (checking) "检测中…" else if (check != null) "重新检测" else "检测",
                    icon = Icons.Default.Search,
                    enabled = !checking,
                    onClick = onCheck
                )
                if (isSearch) {
                    FlowActionChip(
                        text = if (added) "已添加" else "添加",
                        icon = Icons.Default.Add,
                        primary = check?.ok == true,
                        enabled = !added && check?.ok == true,
                        onClick = onAdd
                    )
                    FlowActionChip(text = "编辑后添加", icon = Icons.Default.Edit, onClick = onEditSearchSource)
                } else {
                    FlowActionChip(
                        text = if (added) "已添加" else "添加到 API 管理",
                        icon = Icons.Default.Add,
                        primary = check?.ok == true,
                        enabled = !added && check?.ok == true,
                        onClick = onAdd
                    )
                    FlowActionChip(
                        text = if (added) "已添加" else "先添加后编辑",
                        icon = Icons.Default.Edit,
                        enabled = !added,
                        onClick = onAdd
                    )
                }
            }
        }
        if (!item.templateOnly && check == null && !checking) {
            Spacer(Modifier.height(4.dp))
            Text("检测关键词：${testKeyword.ifBlank { "流浪地球" }}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
