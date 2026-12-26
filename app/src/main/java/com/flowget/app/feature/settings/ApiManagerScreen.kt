package com.flowget.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flowget.app.core.api.ApiCategories
import com.flowget.app.core.api.ApiConfig
import com.flowget.app.core.common.FlowResult
import com.flowget.app.feature.common.ConfirmDialog
import com.flowget.app.feature.common.FlowActionChip
import com.flowget.app.feature.common.FlowTopBar
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.SelectChip
import com.flowget.app.feature.common.TagBadge
import com.flowget.app.ui.theme.FlowTokens
import kotlinx.coroutines.launch

@Composable
fun ApiManagerScreen(vm: MainViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()
    val apis = remember(settings.apiConfigsJson) {
        vm.container.apiConfigRepo.parseForUi(settings.apiConfigsJson, settings)
    }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ApiConfig?>(null) }
    var deleteTarget by remember { mutableStateOf<ApiConfig?>(null) }
    var resetTarget by remember { mutableStateOf<ApiConfig?>(null) }
    var showResetConfirm by remember { mutableStateOf(false) }
    val defaultIds = remember(settings.apiConfigsJson) {
        vm.container.apiConfigRepo.defaults(settings).map { it.id }.toSet()
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            FlowTopBar(
                title = "API 管理",
                subtitle = "统一管理解析接口，失效直接替换",
                onBack = onBack,
                actions = {
                    FlowActionChip(text = "新增", icon = Icons.Default.Add, primary = true) { showAdd = true }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp)) {
            InfoBanner("视频解析（含豆包/视频号细分接口）、网盘解析、字幕、以图搜源与搜索目录 API 均可编辑地址/请求头/请求体；修改后立即生效，无需改代码。")
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectChip("全部", selectedCategory == null) { selectedCategory = null }
                ApiCategories.all.forEach { (key, label) ->
                    val count = apis.count { it.category == key }
                    SelectChip(if (count > 0) "$label $count" else label, selectedCategory == key) { selectedCategory = key }
                }
            }
            Spacer(Modifier.height(10.dp))
            val filtered = apis.filter { selectedCategory == null || it.category == selectedCategory }
                .sortedWith(compareByDescending<ApiConfig> { it.builtin }.thenBy { it.sortOrder }.thenBy { it.name })
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${filtered.size} 个 API", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = { showResetConfirm = true }) { Text("恢复默认 API", fontSize = 12.sp) }
            }
            if (filtered.isEmpty()) {
                InfoBanner("该分类还没有 API，点击右上角「新增」添加。")
            }
            filtered.forEach { api ->
                ApiCard(
                    api = api,
                    canReset = api.id in defaultIds,
                    onToggle = { enabled -> scope.launch { vm.container.apiConfigRepo.setEnabled(api.id, enabled) } },
                    onEdit = { editing = api },
                    onReset = { resetTarget = api },
                    onDelete = { deleteTarget = api }
                )
                Spacer(Modifier.height(9.dp))
            }
            Spacer(Modifier.height(120.dp))
        }
    }

    if (showAdd || editing != null) {
        val existing = editing
        ApiEditorDialog(
            initial = existing,
            onDismiss = { showAdd = false; editing = null },
            onSave = { config ->
                scope.launch {
                    val res = if (existing == null) vm.container.apiConfigRepo.add(config) else vm.container.apiConfigRepo.update(config)
                    when (res) {
                        is FlowResult.Success -> {
                            vm.toast(if (existing == null) "已添加 API" else "API 已更新")
                            showAdd = false; editing = null
                        }
                        is FlowResult.Failure -> vm.toast("保存失败：${res.detail ?: res.code.title}")
                        else -> { }
                    }
                }
            }
        )
    }

    resetTarget?.let { target ->
        ConfirmDialog(
            title = "重置该 API",
            message = "将把「${target.name}」恢复为默认地址与参数，当前自定义修改会被覆盖。",
            confirmText = "重置",
            onConfirm = {
                scope.launch {
                    when (val res = vm.container.apiConfigRepo.resetEntry(target.id)) {
                        is FlowResult.Success -> vm.toast("已重置：${target.name}")
                        is FlowResult.Failure -> vm.toast("重置失败：${res.detail ?: res.code.title}")
                        else -> { }
                    }
                    resetTarget = null
                }
            },
            onDismiss = { resetTarget = null }
        )
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = "删除 API",
            message = "确定删除「${target.name}」？删除后依赖该接口的功能将回退到其他已启用 API 或不可用。",
            confirmText = "删除",
            danger = true,
            onConfirm = {
                scope.launch {
                    vm.container.apiConfigRepo.delete(target.id)
                    vm.toast("已删除：${target.name}")
                    deleteTarget = null
                }
            },
            onDismiss = { deleteTarget = null }
        )
    }

    if (showResetConfirm) {
        ConfirmDialog(
            title = "恢复默认 API",
            message = "将补齐并重置内置 API 条目（视频/网盘页面解析、字幕、以图搜源、在线源目录），自定义 API 保留。",
            confirmText = "恢复默认",
            onConfirm = {
                scope.launch {
                    vm.container.apiConfigRepo.resetDefaults()
                    vm.toast("已恢复默认 API")
                    showResetConfirm = false
                }
            },
            onDismiss = { showResetConfirm = false }
        )
    }
}

@Composable
private fun ApiCard(
    api: ApiConfig,
    canReset: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit
) {
    val accent = apiCategoryColor(api.category)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(api.name, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (api.builtin) TagBadge("内置", FlowTokens.Violet)
                    if (!api.enabled) TagBadge("已停用", MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TagBadge(ApiCategories.label(api.category), accent)
                    TagBadge(if (api.method == "PAGE") "页面解析" else api.method, FlowTokens.Blue)
                    if (api.provider.isNotBlank()) {
                        TagBadge(if (api.provider.equals("page", true)) "页面解析" else api.provider.uppercase(), FlowTokens.Cyan)
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = api.enabled, onCheckedChange = onToggle)
        }
        if (api.method != "PAGE") {
            Spacer(Modifier.height(8.dp))
            Text(
                api.endpointTemplate.ifBlank { "未配置接口地址" },
                fontSize = 11.sp,
                color = if (api.endpointTemplate.isBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (api.domains.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text("适用域名：${api.domains}", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (api.description.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(api.description, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowActionChip(text = "编辑", icon = Icons.Default.Edit, onClick = onEdit)
            if (canReset) FlowActionChip(text = "重置", icon = Icons.Default.Refresh, onClick = onReset)
            FlowActionChip(text = "删除", icon = Icons.Default.Delete, onClick = onDelete)
        }
    }
}

private fun apiCategoryColor(category: String): Color = when (category) {
    ApiCategories.VIDEO -> FlowTokens.Blue
    ApiCategories.NETDISK -> FlowTokens.Cyan
    ApiCategories.SUBTITLE -> FlowTokens.Amber
    ApiCategories.IMAGE -> FlowTokens.Violet
    ApiCategories.SEARCH -> FlowTokens.Green
    ApiCategories.ENGINE -> FlowTokens.BlueDark
    ApiCategories.INDEX -> FlowTokens.Red
    else -> FlowTokens.BlueDark
}

@Composable
private fun ApiEditorDialog(
    initial: ApiConfig?,
    onDismiss: () -> Unit,
    onSave: (ApiConfig) -> Unit
) {
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val shape = if (landscape) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val isPage = initial?.method == "PAGE"
    var name by remember(initial?.id) { mutableStateOf(initial?.name ?: "") }
    var category by remember(initial?.id) { mutableStateOf(initial?.category ?: ApiCategories.VIDEO) }
    var provider by remember(initial?.id) { mutableStateOf(initial?.provider ?: "") }
    var domains by remember(initial?.id) { mutableStateOf(initial?.domains ?: "") }
    var method by remember(initial?.id) {
        mutableStateOf(
            initial?.method ?: when (category) {
                ApiCategories.IMAGE -> "POST"
                else -> "GET"
            }
        )
    }
    var endpoint by remember(initial?.id) { mutableStateOf(initial?.endpointTemplate ?: "") }
    var headers by remember(initial?.id) { mutableStateOf(initial?.headersJson ?: "") }
    var body by remember(initial?.id) { mutableStateOf(initial?.bodyTemplate ?: "") }
    var description by remember(initial?.id) { mutableStateOf(initial?.description ?: "") }
    var enabled by remember(initial?.id) { mutableStateOf(initial?.enabled ?: true) }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(
            Modifier.fillMaxSize().background(Color(0xB3030812))
                .statusBarsPadding().navigationBarsPadding()
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.BottomCenter
        ) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                val maxH = maxHeight * if (landscape) 0.92f else 0.9f
                Column(
                    Modifier
                        .fillMaxWidth(if (landscape) 0.78f else 1f)
                        .heightIn(max = maxH)
                        .clip(shape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape)
                        .pointerInput(Unit) { detectTapGestures { } }
                ) {
                    Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(width = 38.dp, height = 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (initial == null) "新增 API" else "编辑 API", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            if (initial?.builtin == true) Text("内置 API 可编辑名称/说明/启停，或停用后新增替代 API", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "关闭") }
                    }
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("API 名称") },
                            placeholder = { Text("例如：某某视频解析 API") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ApiCategories.all.forEach { (key, label) ->
                                SelectChip(label, category == key) {
                                    category = key
                                    if (initial == null) {
                                        method = if (key == ApiCategories.IMAGE) "POST" else "GET"
                                    }
                                }
                            }
                        }
                        if (isPage) {
                            InfoBanner("内置页面解析无需接口地址；可修改名称/说明或停用，失效时也可新增外部 API 替代。")
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SelectChip("GET", method == "GET") { method = "GET" }
                                SelectChip("POST", method == "POST") { method = "POST" }
                            }
                            OutlinedTextField(
                                value = provider,
                                onValueChange = { provider = it },
                                label = {
                                    Text(
                                        when (category) {
                                            ApiCategories.ENGINE, ApiCategories.INDEX -> "功能绑定标识（勿改）"
                                            else -> "平台 / 网盘标识（可选）"
                                        }
                                    )
                                },
                                placeholder = {
                                    Text(
                                        when (category) {
                                            ApiCategories.NETDISK -> "ANY / BAIDU / QUARK / ALIYUN / PAN115 / TIANYI / LANZOU"
                                            ApiCategories.ENGINE -> "bing / baidu / google / duckduckgo / so / bing_rss"
                                            ApiCategories.INDEX -> "bt_btdig / bt_bt4g / bt_torrentkitty ..."
                                            else -> "例如：douyin"
                                        }
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (category == ApiCategories.VIDEO || category == ApiCategories.NETDISK) {
                                OutlinedTextField(
                                    value = domains,
                                    onValueChange = { domains = it },
                                    label = { Text(if (category == ApiCategories.VIDEO) "适用域名（逗号分隔，留空匹配全部）" else "适用网盘域名（说明，可编辑）") },
                                    placeholder = { Text(if (category == ApiCategories.VIDEO) "例如：douyin.com, iesdouyin.com" else "例如：pan.baidu.com, pan.quark.cn") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            OutlinedTextField(
                                value = endpoint,
                                onValueChange = { endpoint = it },
                                label = { Text("接口地址模板") },
                                placeholder = {
                                    Text(
                                        when (category) {
                                            ApiCategories.VIDEO -> "https://api.example.com/parse?url={url}"
                                            ApiCategories.NETDISK -> "https://api.example.com/pan?url={url}&code={code}"
                                            ApiCategories.SUBTITLE -> "https://api.example.com/sub?q={query}"
                                            ApiCategories.IMAGE -> "https://api.example.com/image-search"
                                            ApiCategories.SEARCH -> "https://example.org/flowget-sources.json"
                                            else -> "https://api.example.com/search?q={query}"
                                        }
                                    )
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("变量：{url} {code} {pwd} {query} {keyword} {provider}；原始不编码加 _raw，如 {url_raw}", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 15.sp)
                            OutlinedTextField(
                                value = headers,
                                onValueChange = { headers = it },
                                label = { Text("Headers JSON（可选）") },
                                placeholder = { Text("{\"Authorization\":\"Bearer ...\"}") },
                                minLines = 2, maxLines = 4,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (method == "POST") {
                                OutlinedTextField(
                                    value = body,
                                    onValueChange = { body = it },
                                    label = { Text("POST Body 模板（可选）") },
                                    placeholder = { Text("{\"url\":\"{url_raw}\"}") },
                                    minLines = 2, maxLines = 4,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it },
                            label = { Text("备注（可选）") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("启用该 API", fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Switch(checked = enabled, onCheckedChange = { enabled = it })
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                modifier = Modifier.weight(1f).height(46.dp)
                            ) { Text("取消") }
                            Button(
                                onClick = {
                                    val config = ApiConfig(
                                        id = initial?.id ?: "",
                                        name = name.trim(),
                                        category = category,
                                        provider = provider.trim(),
                                        domains = domains.trim(),
                                        method = if (isPage) "PAGE" else method,
                                        endpointTemplate = if (isPage) "" else endpoint.trim(),
                                        headersJson = if (isPage) "" else headers.trim(),
                                        bodyTemplate = if (isPage) "" else body.trim(),
                                        enabled = enabled,
                                        builtin = initial?.builtin == true,
                                        description = description.trim(),
                                        sortOrder = initial?.sortOrder ?: 0,
                                        updatedAt = System.currentTimeMillis()
                                    )
                                    val invalid = vmConfigValidation(config)
                                    if (invalid != null) { error = invalid; return@Button }
                                    error = null
                                    onSave(config)
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).height(46.dp)
                            ) { Text("保存", fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            }
        }
    }
}

private fun vmConfigValidation(config: ApiConfig): String? {
    if (config.name.isBlank()) return "请填写 API 名称"
    if (config.method != "PAGE") {
        val template = config.endpointTemplate.trim()
        if (template.isBlank()) return "请填写接口地址模板"
        val variableStart = listOf("{url}", "{url_raw}", "{share_url}", "{share_url_raw}", "{final_url}").any { template.startsWith(it) }
        if (!variableStart && !template.startsWith("http://", true) && !template.startsWith("https://", true)) return "接口地址需以 http(s):// 或 {url} 等变量开头"
    }
    if ((config.category == ApiCategories.ENGINE || config.category == ApiCategories.INDEX) && config.provider.isBlank()) return "请填写功能绑定标识"
    if (config.headersJson.isNotBlank() && com.flowget.app.core.common.HeadersJson.parseObject(config.headersJson) == null) return "Headers 不是有效 JSON 对象"
    return null
}
