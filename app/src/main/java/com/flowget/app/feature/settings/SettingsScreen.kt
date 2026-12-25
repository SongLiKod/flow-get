package com.flowget.app.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.BuildConfig
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.common.FLog
import com.flowget.app.core.task.Diagnostics
import com.flowget.app.core.task.TaskBackup
import com.flowget.app.core.task.UsageStats
import com.flowget.app.core.task.UsageTotals
import com.flowget.app.data.db.ScheduleRuleEntity
import com.flowget.app.data.settings.AppSettings
import com.flowget.app.feature.common.ConfirmDialog
import com.flowget.app.feature.common.IosDivider
import com.flowget.app.feature.common.IosGroup
import com.flowget.app.feature.common.IosLargeTitle
import com.flowget.app.feature.common.IosRow
import com.flowget.app.feature.common.IosSectionHeader
import com.flowget.app.feature.common.IosSearchField
import com.flowget.app.feature.common.IosSegmentedControl
import com.flowget.app.feature.common.IosSwitch
import com.flowget.app.feature.common.InputDialog
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.SelectChip
import com.flowget.app.feature.common.SettingSliderRow
import com.flowget.app.ui.theme.IosPalette
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    vm: MainViewModel,
    onOpenNetdisk: () -> Unit,
    onOpenShortVideo: () -> Unit,
    onOpenRss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()
    var query by remember { mutableStateOf("") }
    var usage by remember { mutableStateOf(UsageTotals()) }
    var schedules by remember { mutableStateOf<List<ScheduleRuleEntity>>(emptyList()) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showLegal by remember { mutableStateOf<String?>(null) }
    var showLicenses by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var showScheduleAdd by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }
    var showRestore by remember { mutableStateOf(false) }
    var backupText by remember { mutableStateOf("") }
    var editDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editKey by remember { mutableStateOf("") }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.toast(if (granted) "通知权限已授予" else "通知权限被拒绝，可在系统设置中开启")
    }

    LaunchedEffect(Unit) {
        try { usage = UsageStats.totals(vm.db) } catch (_: Throwable) { }
        try { schedules = vm.db.statsDao().observeSchedules().first() } catch (_: Throwable) { }
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        scope.launch {
            vm.settingsRepo.update(transform)
            val next = transform(vm.settings.value)
            vm.container.settingProxyApplied(next)
        }
    }

    @Composable
    fun Matches(vararg keywords: String, content: @Composable () -> Unit) {
        if (query.isBlank() || keywords.any { it.contains(query, true) || query.contains(it, true) }) content()
    }

    fun showEdit(key: String, title: String, initial: String) {
        editKey = key
        editDialog = title to initial
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            IosLargeTitle(
                title = "设置",
                subtitle = "下载 · 网络 · BT · 浏览器 · 通知 · 外观 · 隐私 · 合规"
            )
            IosSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 100.dp)
            ) {
                if (query.isNotBlank()) {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        com.flowget.app.feature.common.InfoBanner("显示包含「$query」的设置项；清空搜索恢复全部设置。")
                    }
                }

                if (query.isBlank() || query.containsAny("下载", "目录", "线程", "并发", "限速", "重试", "自动", "校验", "存储", "网络")) {
                    IosSectionHeader("下载与网络")
                    IosGroup {
                        Matches("下载目录", "存储路径", "目录") {
                            IosRow(
                                title = "下载目录",
                                subtitle = "默认保存在应用下载目录，支持外置存储/SD 卡路径",
                                icon = Icons.Default.Folder, iconTint = IosPalette.Blue,
                                value = settings.downloadDir.ifBlank { vm.container.storage.defaultDir().absolutePath }.let { if (it.length > 26) "…" + it.takeLast(25) else it },
                                showChevron = true,
                                onClick = { showEdit("downloadDir", "下载目录", settings.downloadDir) }
                            )
                            IosDivider()
                        }
                        Matches("按类型分文件夹", "分类") {
                            IosRow(
                                title = "按类型分文件夹存放",
                                subtitle = "视频 / 音频 / 图片 / 文档 / 压缩包自动归档",
                                icon = Icons.Default.Folder, iconTint = IosPalette.Teal,
                                trailing = { IosSwitch(checked = settings.saveByType) { v -> update { it.copy(saveByType = v) } } }
                            )
                            IosDivider()
                        }
                        Matches("线程数", "线程") {
                            SettingSliderRow("默认下载线程数", "${settings.threads} 线程", settings.threads.toFloat(), 1f..16f, 14) { v -> update { it.copy(threads = v.toInt().coerceIn(1, 16)) } }
                            IosDivider()
                        }
                        Matches("并发任务数", "并发") {
                            SettingSliderRow("同时下载任务数", "${settings.concurrentTasks} 个", settings.concurrentTasks.toFloat(), 1f..16f, 14) { v -> update { it.copy(concurrentTasks = v.toInt().coerceIn(1, 16)) } }
                            IosDivider()
                        }
                        Matches("全局限速", "限速") {
                            IosRow(
                                title = "全局限速",
                                subtitle = "令牌桶限速，0 表示不限速",
                                icon = Icons.Default.Speed, iconTint = IosPalette.Red,
                                value = if (settings.globalSpeedLimit > 0) "${settings.globalSpeedLimit / 1024} KB/s" else "不限速",
                                showChevron = true,
                                onClick = { showEdit("globalSpeed", "全局限速（KB/s，0 不限）", if (settings.globalSpeedLimit > 0) (settings.globalSpeedLimit / 1024).toString() else "0") }
                            )
                            IosDivider()
                        }
                        Matches("WiFi 限速", "移动网络限速", "带宽计划") {
                            IosRow(
                                title = "Wi-Fi 限速",
                                icon = Icons.Default.Wifi, iconTint = IosPalette.Green,
                                value = if (settings.wifiSpeedLimit > 0) "${settings.wifiSpeedLimit / 1024} KB/s" else "不限",
                                showChevron = true,
                                onClick = { showEdit("wifiSpeed", "Wi-Fi 限速（KB/s，0 不限）", if (settings.wifiSpeedLimit > 0) (settings.wifiSpeedLimit / 1024).toString() else "0") }
                            )
                            IosDivider()
                            IosRow(
                                title = "移动网络限速",
                                icon = Icons.Default.DataUsage, iconTint = IosPalette.Orange,
                                value = if (settings.cellularSpeedLimit > 0) "${settings.cellularSpeedLimit / 1024} KB/s" else "不限",
                                showChevron = true,
                                onClick = { showEdit("cellSpeed", "移动网络限速（KB/s，0 不限）", if (settings.cellularSpeedLimit > 0) (settings.cellularSpeedLimit / 1024).toString() else "0") }
                            )
                            IosDivider()
                        }
                        Matches("仅 Wi-Fi 下载", "移动网络") {
                            IosRow(
                                title = "仅 Wi-Fi 下载",
                                subtitle = "移动网络下自动暂停新任务，网络恢复后继续",
                                icon = Icons.Default.Wifi, iconTint = IosPalette.Blue,
                                trailing = { IosSwitch(checked = settings.wifiOnly) { v -> update { it.copy(wifiOnly = v) } } }
                            )
                            IosDivider()
                            IosRow(
                                title = "移动网络下载提醒",
                                icon = Icons.Default.Notifications, iconTint = IosPalette.Orange,
                                trailing = { IosSwitch(checked = settings.mobileWarning) { v -> update { it.copy(mobileWarning = v) } } }
                            )
                            IosDivider()
                        }
                        Matches("重试次数", "重试间隔", "失败重试") {
                            IosRow(
                                title = "自动重试次数",
                                icon = Icons.Default.Refresh, iconTint = IosPalette.Blue,
                                value = "${settings.retryCount} 次",
                                showChevron = true,
                                onClick = { showEdit("retryCount", "自动重试次数（0–10）", settings.retryCount.toString()) }
                            )
                            IosDivider()
                            IosRow(
                                title = "重试基础间隔",
                                icon = Icons.Default.Timer, iconTint = IosPalette.Purple,
                                value = "${settings.retryIntervalMs} ms",
                                showChevron = true,
                                onClick = { showEdit("retryInterval", "重试基础间隔（毫秒）", settings.retryIntervalMs.toString()) }
                            )
                            IosDivider()
                        }
                        Matches("完成后自动打开", "自动清理分片") {
                            IosRow(
                                title = "下载完成后自动打开文件",
                                subtitle = "按配置调用系统打开方式或播放器",
                                icon = Icons.Default.PlayArrow, iconTint = IosPalette.Green,
                                trailing = { IosSwitch(checked = settings.autoOpen) { v -> update { it.copy(autoOpen = v) } } }
                            )
                            IosDivider()
                            IosRow(
                                title = "完成后自动清理分片临时文件",
                                subtitle = "释放存储空间，不保留 data.part",
                                icon = Icons.Default.Delete, iconTint = IosPalette.Gray,
                                trailing = { IosSwitch(checked = settings.autoCleanParts) { v -> update { it.copy(autoCleanParts = v) } } }
                            )
                            IosDivider()
                        }
                        Matches("剪贴板", "识别链接") {
                            IosRow(
                                title = "剪贴板智能识别",
                                subtitle = "前台复制直链/磁力/网盘链接后弹出添加提示",
                                icon = Icons.Default.ContentPaste, iconTint = IosPalette.Indigo,
                                trailing = { IosSwitch(checked = settings.clipboardDetect) { v -> update { it.copy(clipboardDetect = v) } } }
                            )
                            IosDivider()
                        }
                        Matches("默认校验算法", "完整性校验") {
                            IosRow(
                                title = "默认校验算法",
                                subtitle = "下载完成可校验长度与 MD5/SHA 值",
                                icon = Icons.Default.Check, iconTint = IosPalette.Green,
                                value = settings.defaultChecksumAlgo.ifBlank { "不自动校验" },
                                showChevron = true,
                                onClick = {
                                    update { s ->
                                        val next = when (s.defaultChecksumAlgo) { "" -> "MD5"; "MD5" -> "SHA-1"; "SHA-1" -> "SHA-256"; else -> "" }
                                        s.copy(defaultChecksumAlgo = next)
                                    }
                                }
                            )
                            IosDivider()
                        }
                        Matches("网络状态", "网络") {
                            val net by vm.container.networkMonitor.state.collectAsState()
                            IosRow(
                                title = "当前网络状态",
                                subtitle = "仅用于执行 Wi-Fi / 移动网络策略",
                                icon = Icons.Default.Wifi, iconTint = IosPalette.Teal,
                                value = when (net.name) { "WIFI" -> "Wi-Fi"; "CELLULAR" -> "移动网络"; "ETHERNET" -> "以太网"; else -> "无网络" }
                            )
                        }
                    }
                }

                if (query.isBlank() || query.containsAny("代理", "proxy", "SOCKS", "HTTP", "P2P")) {
                    IosSectionHeader("网络代理")
                    IosGroup {
                        IosRow(
                            title = "启用 HTTP / SOCKS 代理",
                            subtitle = "普通下载与 P2P 连接共用，代理不可用时快速失败",
                            icon = Icons.Default.Link, iconTint = IosPalette.Indigo,
                            trailing = { IosSwitch(checked = settings.proxyEnabled) { v -> update { it.copy(proxyEnabled = v) } } }
                        )
                        if (settings.proxyEnabled) {
                            IosDivider()
                            IosSegmentedRow(
                                title = "代理类型",
                                options = listOf("HTTP" to "HTTP", "SOCKS" to "SOCKS5"),
                                selected = settings.proxyType,
                                onSelect = { k -> update { it.copy(proxyType = k) } }
                            )
                            IosDivider()
                            IosRow(title = "代理主机", value = settings.proxyHost.ifBlank { "未设置" }, showChevron = true, onClick = { showEdit("proxyHost", "代理主机", settings.proxyHost) })
                            IosDivider()
                            IosRow(title = "代理端口", value = settings.proxyPort.toString(), showChevron = true, onClick = { showEdit("proxyPort", "代理端口", settings.proxyPort.toString()) })
                            IosDivider()
                            IosRow(title = "代理用户名", value = settings.proxyUser.ifBlank { "无" }, showChevron = true, onClick = { showEdit("proxyUser", "代理用户名（可选）", settings.proxyUser) })
                            IosDivider()
                            IosRow(title = "代理密码", value = if (settings.proxyPass.isNotBlank()) "已设置" else "未设置", showChevron = true, onClick = { showEdit("proxyPass", "代理密码（可选）", "") })
                        }
                    }
                    IosFootnote("代理密码仅保存在本机；代理失效时任务会给出明确失败原因与重试入口。")
                }

                if (query.isBlank() || query.containsAny("BT", "做种", "DHT", "Tracker", "端口", "上传", "RSS")) {
                    IosSectionHeader("BT / 磁力")
                    IosGroup {
                        Matches("BT 顺序下载", "顺序下载") {
                            IosRow(
                                title = "BT 默认顺序下载",
                                subtitle = "按文件顺序优先请求头部分片，便于边下边播预览",
                                icon = Icons.Default.Download, iconTint = IosPalette.Purple,
                                trailing = { IosSwitch(checked = settings.btSequentialDefault) { v -> update { it.copy(btSequentialDefault = v) } } }
                            )
                            IosDivider()
                        }
                        Matches("BT 做种", "做种", "分享率", "上传限速") {
                            IosRow(
                                title = "下载完成后自动做种",
                                subtitle = "可在任务详情中随时停止做种",
                                icon = Icons.Default.Share, iconTint = IosPalette.Green,
                                trailing = { IosSwitch(checked = settings.btSeedingEnabled) { v -> update { it.copy(btSeedingEnabled = v) } } }
                            )
                            IosDivider()
                            IosRow(
                                title = "仅在充电 + Wi-Fi 时做种",
                                subtitle = "降低移动网络流量与耗电",
                                icon = Icons.Default.BatteryFull, iconTint = IosPalette.Green,
                                trailing = { IosSwitch(checked = settings.seedOnlyChargingWifi) { v -> update { it.copy(seedOnlyChargingWifi = v) } } }
                            )
                            IosDivider()
                            IosRow(title = "做种分享率上限", value = if (settings.btSeedRatioLimit > 0) "${settings.btSeedRatioLimit}" else "不限", showChevron = true, onClick = { showEdit("seedRatio", "做种分享率上限（0 不限）", settings.btSeedRatioLimit.toString()) })
                            IosDivider()
                            IosRow(title = "做种时长上限", value = if (settings.btSeedTimeLimitMin > 0) "${settings.btSeedTimeLimitMin} 分钟" else "不限", showChevron = true, onClick = { showEdit("seedTime", "做种时长上限（分钟，0 不限）", settings.btSeedTimeLimitMin.toString()) })
                            IosDivider()
                            IosRow(title = "BT 上传限速", value = if (settings.btUploadLimit > 0) "${settings.btUploadLimit / 1024} KB/s" else "不限", showChevron = true, onClick = { showEdit("btUpload", "BT 上传限速（KB/s，0 不限）", (settings.btUploadLimit / 1024).toString()) })
                            IosDivider()
                        }
                        Matches("DHT", "PEX", "LPD", "加密连接", "BT 端口") {
                            IosRow(title = "DHT 分布式哈希表", subtitle = "无 Tracker 时也可发现对等节点", icon = Icons.Default.Cloud, iconTint = IosPalette.Blue, trailing = { IosSwitch(checked = settings.btDhtEnabled) { v -> update { it.copy(btDhtEnabled = v) } } })
                            IosDivider()
                            IosRow(title = "PEX 对等节点交换", subtitle = "通过已连接节点扩展节点池", icon = Icons.Default.Share, iconTint = IosPalette.Teal, trailing = { IosSwitch(checked = settings.btPexEnabled) { v -> update { it.copy(btPexEnabled = v) } } })
                            IosDivider()
                            IosRow(title = "LPD 本地节点发现", subtitle = "局域网内发现其他 BT 客户端", icon = Icons.Default.Wifi, iconTint = IosPalette.Indigo, trailing = { IosSwitch(checked = settings.btLpdEnabled) { v -> update { it.copy(btLpdEnabled = v) } } })
                            IosDivider()
                            IosRow(title = "监听端口", value = "${settings.btPort}", showChevron = true, onClick = { showEdit("btPort", "BT 监听端口（1024–65535）", settings.btPort.toString()) })
                            IosDivider()
                            IosRow(title = "连接加密偏好", value = when (settings.btEncryption) { "disabled" -> "禁用"; "forced" -> "强制"; else -> "优先" }, showChevron = true, onClick = {
                                update { s -> s.copy(btEncryption = when (s.btEncryption) { "disabled" -> "prefer"; "prefer" -> "forced"; else -> "disabled" }) }
                            })
                            IosDivider()
                        }
                        Matches("RSS", "订阅") {
                            IosRow(title = "RSS 订阅自动下载", subtitle = "订阅源管理、关键词/正则/大小规则", icon = Icons.Default.Article, iconTint = IosPalette.Orange, showChevron = true, onClick = onOpenRss)
                        }
                    }
                }

                if (query.isBlank() || query.containsAny("浏览器", "搜索", "UA", "无痕", "缓存", "Cookie", "字幕")) {
                    IosSectionHeader("浏览器")
                    IosGroup {
                        Matches("默认搜索引擎", "搜索引擎") {
                            IosSegmentedRow(
                                title = "默认搜索引擎",
                                options = listOf("bing" to "Bing", "baidu" to "百度", "google" to "Google", "duckduckgo" to "DuckDuckGo"),
                                selected = settings.searchEngine,
                                onSelect = { k -> update { it.copy(searchEngine = k) } }
                            )
                            IosDivider()
                        }
                        Matches("无痕", "追踪拦截") {
                            IosRow(title = "无痕标签默认开启", subtitle = "无痕标签不写入历史", icon = Icons.Default.Lock, iconTint = IosPalette.Purple, trailing = { IosSwitch(checked = settings.browserIncognito) { v -> update { it.copy(browserIncognito = v) } } })
                            IosDivider()
                            IosRow(title = "拦截第三方追踪器", subtitle = "屏蔽常见广告与行为追踪域名", icon = Icons.Default.Security, iconTint = IosPalette.Green, trailing = { IosSwitch(checked = settings.browserBlockTrackers) { v -> update { it.copy(browserBlockTrackers = v) } } })
                            IosDivider()
                            IosRow(title = "下载前确认", subtitle = "嗅探触发/链接下载前确认（域名规则可覆盖）", icon = Icons.Default.Check, iconTint = IosPalette.Blue, trailing = { IosSwitch(checked = settings.browserConfirmDownload) { v -> update { it.copy(browserConfirmDownload = v) } } })
                            IosDivider()
                        }
                        Matches("UA", "User-Agent", "主页", "字幕") {
                            IosRow(title = "自定义 User-Agent", value = settings.browserUserAgent.ifBlank { "默认移动 UA" }, showChevron = true, onClick = { showEdit("browserUa", "自定义 User-Agent（留空使用默认）", settings.browserUserAgent) })
                            IosDivider()
                            IosRow(title = "自定义主页", value = settings.browserCustomHome.ifBlank { "内置导航主页" }, showChevron = true, onClick = { showEdit("browserHome", "浏览器主页 URL", settings.browserCustomHome) })
                            IosDivider()
                            IosRow(title = "在线字幕搜索接口", subtitle = "含 {query} 占位符，返回 JSON 数组；播放器内手动触发", value = settings.subtitleSearchUrl.ifBlank { "未配置" }, showChevron = true, onClick = { showEdit("subtitleSearch", "字幕搜索接口 URL（含 {query}）", settings.subtitleSearchUrl) })
                            IosDivider()
                        }
                        Matches("清除缓存", "Cookie", "站点数据") {
                            IosRow(
                                title = "清除浏览器缓存 / Cookie / 站点数据",
                                icon = Icons.Default.Delete, iconTint = IosPalette.Red,
                                titleColor = MaterialTheme.colorScheme.error,
                                onClick = {
                                    try {
                                        CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush()
                                        WebStorage.getInstance().deleteAllData()
                                        val wv = WebView(context); wv.clearCache(true); wv.clearHistory(); wv.destroy()
                                        scope.launch { vm.db.browserDao().clearHistory(); vm.db.browserDao().clearIncognitoHistory() }
                                        vm.toast("已清除缓存、Cookie、站点数据与浏览历史")
                                    } catch (t: Throwable) { vm.toast("清除失败：${t.message}") }
                                }
                            )
                        }
                    }
                }

                if (query.isBlank() || query.containsAny("通知", "后台", "保活", "低电量", "电池")) {
                    IosSectionHeader("通知与后台")
                    IosGroup {
                        Matches("通知开关", "通知权限") {
                            IosRow(title = "下载通知", subtitle = "常驻进度通知与完成/失败通知", icon = Icons.Default.Notifications, iconTint = IosPalette.Red, trailing = {
                                IosSwitch(checked = settings.notifyEnabled) { v ->
                                    update { it.copy(notifyEnabled = v) }
                                    if (v && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                }
                            })
                            IosDivider()
                            IosRow(title = "申请通知权限", icon = Icons.Default.Notifications, iconTint = IosPalette.Orange, showChevron = true, onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) else vm.toast("当前系统无需申请通知权限")
                            })
                            IosDivider()
                        }
                        Matches("后台下载", "保活", "低电量", "电池优化") {
                            IosRow(title = "后台下载保活策略", subtitle = "使用前台服务 dataSync，不使用黑科技保活", icon = Icons.Default.Timer, iconTint = IosPalette.Blue, trailing = { IosSwitch(checked = settings.backgroundKeepAlive) { v -> update { it.copy(backgroundKeepAlive = v) } } })
                            IosDivider()
                            IosRow(title = "低电量模式暂停下载", subtitle = "省电模式下自动暂停非必要任务", icon = Icons.Default.BatteryFull, iconTint = IosPalette.Green, trailing = { IosSwitch(checked = settings.pauseOnLowBattery) { v -> update { it.copy(pauseOnLowBattery = v) } } })
                            IosDivider()
                            IosRow(title = "电池优化设置 / 白名单引导", icon = Icons.Default.Settings, iconTint = IosPalette.Gray, showChevron = true, onClick = {
                                try {
                                    context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
                                } catch (_: Throwable) {
                                    try { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) } catch (_: Throwable) { }
                                }
                            })
                        }
                    }
                }

                if (query.isBlank() || query.containsAny("主题", "外观", "字号", "语言", "深色", "浅色")) {
                    IosSectionHeader("外观与语言")
                    IosGroup {
                        Matches("主题", "深色", "浅色") {
                            IosSegmentedRow(
                                title = "外观主题",
                                options = listOf("system" to "自动", "light" to "浅色", "dark" to "深色"),
                                selected = settings.theme,
                                onSelect = { k -> update { it.copy(theme = k) } }
                            )
                            IosDivider()
                        }
                        Matches("字号缩放", "字体") {
                            SettingSliderRow("界面字号缩放", "${"%.2f".format(settings.fontScale)}x", settings.fontScale, 0.85f..1.4f, 5) { v -> update { it.copy(fontScale = v) } }
                            IosDivider()
                        }
                        Matches("语言", "中文", "English") {
                            IosSegmentedRow(
                                title = "语言",
                                options = listOf("zh" to "简体中文", "en" to "English"),
                                selected = settings.language,
                                onSelect = { k -> update { it.copy(language = k) }; vm.toast("语言设置已保存（当前界面以简体中文为主）") }
                            )
                        }
                    }
                    IosFootnote("汇流全局采用 Apple iOS 系统风格配色与布局，跟随系统浅色 / 深色模式自动切换。")
                }

                if (query.isBlank() || query.containsAny("定时", "计划", "带宽", "时段", "统计", "流量", "用量", "备份")) {
                    IosSectionHeader("定时下载、带宽计划与统计")
                    IosGroup {
                        Matches("定时下载", "带宽计划", "时段") {
                            schedules.forEach { rule ->
                                IosRow(
                                    title = "${formatMinute(rule.startMinute)} – ${formatMinute(rule.endMinute)}",
                                    subtitle = when (rule.action) { "START" -> "自动开始任务"; "PAUSE" -> "自动暂停任务"; else -> "切换限速档位 ${rule.speedBytes / 1024} KB/s" },
                                    icon = Icons.Default.Schedule, iconTint = IosPalette.Indigo,
                                    trailing = { IosSwitch(checked = rule.enabled) { en ->
                                        scope.launch { vm.db.statsDao().upsertSchedule(rule.copy(enabled = en)); schedules = vm.db.statsDao().observeSchedules().first() }
                                    } }
                                )
                                IosDivider()
                            }
                            IosRow(
                                title = "添加定时 / 带宽规则",
                                subtitle = "按时间段自动开始/暂停/切换限速，手动操作可覆盖",
                                icon = Icons.Default.Add, iconTint = IosPalette.Blue,
                                showChevron = true,
                                onClick = { showScheduleAdd = true }
                            )
                            if (schedules.isNotEmpty()) {
                                schedules.forEachIndexed { idx, rule ->
                                    // 删除入口以小号次级按钮放在列表底部
                                }
                                IosDivider()
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("管理已有规则：", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    schedules.forEach { r ->
                                        Text(
                                            "删除 ${formatMinute(r.startMinute)}",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                                scope.launch { vm.db.statsDao().deleteSchedule(r.id); schedules = vm.db.statsDao().observeSchedules().first() }
                                            }.padding(horizontal = 4.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            IosDivider()
                        }
                        Matches("今日下载", "累计下载", "用量统计") {
                            IosRow(title = "今日下载流量", icon = Icons.Default.DataUsage, iconTint = IosPalette.Blue, value = Formatters.bytes(usage.todayDown))
                            IosDivider()
                            IosRow(title = "累计下载 / 上传", icon = Icons.Default.Storage, iconTint = IosPalette.Teal, value = "${Formatters.bytes(usage.totalDown)} / ${Formatters.bytes(usage.totalUp)}")
                            IosDivider()
                            IosRow(title = "累计完成任务", icon = Icons.Default.Check, iconTint = IosPalette.Green, value = "${usage.tasksCompleted} 个")
                            IosDivider()
                        }
                        Matches("任务备份", "导入导出", "备份") {
                            IosRow(title = "导出任务备份", subtitle = "JSON 格式，包含未完成任务与分片记录", icon = Icons.Default.Backup, iconTint = IosPalette.Orange, showChevron = true, onClick = {
                                scope.launch { backupText = TaskBackup.exportJson(vm.db); showBackup = true }
                            })
                            IosDivider()
                            IosRow(title = "从备份恢复任务", icon = Icons.Default.Refresh, iconTint = IosPalette.Green, showChevron = true, onClick = { showRestore = true })
                        }
                    }
                }

                if (query.isBlank() || query.containsAny("隐私", "数据", "清除", "搜源", "上传")) {
                    IosSectionHeader("隐私与数据")
                    IosGroup {
                        Matches("允许上传", "以图搜源", "远程检索") {
                            IosRow(title = "允许上传图片到远程检索服务", subtitle = "默认关闭；仅调用你配置的接口，无后台静默上传", icon = Icons.Default.Lock, iconTint = IosPalette.Green, trailing = { IosSwitch(checked = settings.imageUploadConsent) { v -> update { it.copy(imageUploadConsent = v) } } })
                            IosDivider()
                            IosRow(title = "远程搜源接口", value = settings.remoteImageSearchUrl.ifBlank { "未配置（仅本地特征比对）" }, showChevron = true, onClick = { showEdit("remoteImage", "远程检索接口 URL", settings.remoteImageSearchUrl) })
                            IosDivider()
                        }
                        Matches("一键清除", "清除数据", "隐私政策", "用户协议", "P2P") {
                            IosRow(title = "一键清除本地数据", subtitle = "缓存 / Cookie / 历史 / 日志 / 搜源缓存，不删除已下载文件", icon = Icons.Default.Delete, iconTint = IosPalette.Red, titleColor = MaterialTheme.colorScheme.error, showChevron = true, onClick = { showClearConfirm = true })
                            IosDivider()
                            IosRow(title = "隐私政策", icon = Icons.Default.Security, iconTint = IosPalette.Blue, showChevron = true, onClick = { showLegal = "隐私政策" })
                            IosDivider()
                            IosRow(title = "用户协议", icon = Icons.Default.Description, iconTint = IosPalette.Gray, showChevron = true, onClick = { showLegal = "用户协议" })
                            IosDivider()
                            IosRow(title = "P2P 上传行为说明", icon = Icons.Default.Share, iconTint = IosPalette.Purple, showChevron = true, onClick = { showLegal = "P2P 说明" })
                        }
                    }
                }

                if (query.isBlank() || query.containsAny("网盘", "短视频", "工具", "RSS")) {
                    IosSectionHeader("工具")
                    IosGroup {
                        Matches("网盘解析", "网盘") {
                            IosRow(title = "网盘资源解析", subtitle = "百度 / 夸克 / 阿里 / 115 / 天翼 / 蓝奏", icon = Icons.Default.Cloud, iconTint = IosPalette.Blue, showChevron = true, onClick = onOpenNetdisk)
                            IosDivider()
                        }
                        Matches("短视频解析", "短视频") {
                            IosRow(title = "短视频链接解析", subtitle = "抖音 / 快手 / 小红书 / B站 / 视频号（公开内容）", icon = Icons.Default.PlayArrow, iconTint = IosPalette.Red, showChevron = true, onClick = onOpenShortVideo)
                            IosDivider()
                        }
                        Matches("RSS 订阅", "RSS") {
                            IosRow(title = "RSS 订阅自动下载", subtitle = "订阅源管理与规则匹配", icon = Icons.Default.Article, iconTint = IosPalette.Orange, showChevron = true, onClick = onOpenRss)
                        }
                    }
                }

                if (query.isBlank() || query.containsAny("反馈", "诊断", "举报", "侵权", "关于", "许可", "版本", "合规")) {
                    IosSectionHeader("合规、反馈与关于")
                    IosGroup {
                        Matches("反馈", "诊断", "举报", "侵权") {
                            IosRow(title = "反馈与侵权举报", subtitle = "提交反馈 / 生成脱敏诊断包", icon = Icons.Default.Build, iconTint = IosPalette.Orange, showChevron = true, onClick = { showReport = true })
                            IosDivider()
                            IosRow(title = "生成并分享脱敏诊断包", subtitle = "设备信息、任务状态与已脱敏日志", icon = Icons.Default.Description, iconTint = IosPalette.Gray, showChevron = true, onClick = {
                                scope.launch {
                                    val text = Diagnostics.generate(context, vm.db, includeLogs = true)
                                    Diagnostics.share(context, text)
                                }
                            })
                            IosDivider()
                        }
                        Matches("开源许可", "关于", "版本") {
                            IosRow(title = "开源许可登记", value = "第三方组件与许可证", icon = Icons.Default.Article, iconTint = IosPalette.Blue, showChevron = true, onClick = { showLicenses = true })
                            IosDivider()
                            IosRow(title = "关于汇流 Flowget", subtitle = "纯本地 · 无广告 · 无行为追踪 SDK", value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", icon = Icons.Default.Info, iconTint = IosPalette.Gray)
                        }
                    }
                    Text(
                        "汇流 Flowget · Apple iOS 风格界面\n让多来源资源汇入统一任务中心",
                        modifier = Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 12.dp),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 16.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }

                Spacer(Modifier.height(112.dp))
            }
        }
    }

    editDialog?.let { (title, initial) ->
        InputDialog(
            title = title, initial = initial, label = "请输入", confirmText = "保存",
            onConfirm = { value ->
                val v = value.trim()
                when (editKey) {
                    "downloadDir" -> update { it.copy(downloadDir = v) }
                    "globalSpeed" -> update { it.copy(globalSpeedLimit = (v.toLongOrNull() ?: 0).coerceAtLeast(0) * 1024) }
                    "wifiSpeed" -> update { it.copy(wifiSpeedLimit = (v.toLongOrNull() ?: 0).coerceAtLeast(0) * 1024) }
                    "cellSpeed" -> update { it.copy(cellularSpeedLimit = (v.toLongOrNull() ?: 0).coerceAtLeast(0) * 1024) }
                    "retryCount" -> update { it.copy(retryCount = (v.toIntOrNull() ?: 5).coerceIn(0, 10)) }
                    "retryInterval" -> update { it.copy(retryIntervalMs = (v.toLongOrNull() ?: 1000).coerceIn(200, 60000)) }
                    "proxyHost" -> update { it.copy(proxyHost = v) }
                    "proxyPort" -> update { it.copy(proxyPort = (v.toIntOrNull() ?: 0).coerceIn(0, 65535)) }
                    "proxyUser" -> update { it.copy(proxyUser = v) }
                    "proxyPass" -> update { it.copy(proxyPass = v) }
                    "seedRatio" -> update { it.copy(btSeedRatioLimit = (v.toDoubleOrNull() ?: 1.0).coerceAtLeast(0.0)) }
                    "seedTime" -> update { it.copy(btSeedTimeLimitMin = (v.toIntOrNull() ?: 0).coerceAtLeast(0)) }
                    "btUpload" -> update { it.copy(btUploadLimit = (v.toLongOrNull() ?: 0).coerceAtLeast(0) * 1024) }
                    "btPort" -> update { it.copy(btPort = (v.toIntOrNull() ?: 6881).coerceIn(1024, 65535)) }
                    "browserUa" -> update { it.copy(browserUserAgent = v) }
                    "browserHome" -> update { it.copy(browserCustomHome = v) }
                    "remoteImage" -> update { it.copy(remoteImageSearchUrl = v) }
                    "subtitleSearch" -> update { it.copy(subtitleSearchUrl = v) }
                }
            },
            onDismiss = { editDialog = null }
        )
    }

    if (showClearConfirm) {
        ConfirmDialog(
            title = "一键清除本地数据",
            message = "将清除：缓存、Cookie、浏览器站点数据、浏览历史、搜索历史、播放历史、搜源缓存、诊断日志。不会删除已下载的文件、任务记录与私密空间加密文件。",
            confirmText = "确认清除", danger = true,
            onConfirm = {
                try {
                    CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush()
                    WebStorage.getInstance().deleteAllData()
                    val wv = WebView(context); wv.clearCache(true); wv.clearHistory(); wv.destroy()
                } catch (_: Throwable) { }
                FLog.clearLogs()
                context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                scope.launch {
                    vm.container.searchManager.clearHistory()
                    vm.db.browserDao().clearHistory()
                    vm.db.browserDao().clearIncognitoHistory()
                    vm.db.mediaDao().clearHistory()
                    vm.db.statsDao().clearImageCache()
                    vm.db.statsDao().clearDiagnostics()
                    vm.toast("本地隐私数据已清除")
                }
            },
            onDismiss = { showClearConfirm = false }
        )
    }

    showLegal?.let { title ->
        val text = when (title) { "隐私政策" -> LegalTexts.privacyPolicy; "用户协议" -> LegalTexts.userAgreement; else -> LegalTexts.p2pNotice }
        LegalDialog(title, text) { showLegal = null }
    }

    if (showLicenses) {
        AlertDialog(
            onDismissRequest = { showLicenses = false },
            shape = RoundedCornerShape(18.dp),
            title = { Text("开源许可登记", fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    val libs = listOf(
                        "Kotlin / kotlinx.coroutines" to "Apache-2.0",
                        "Jetpack Compose / Material3" to "Apache-2.0",
                        "AndroidX Room / DataStore / WorkManager / Media3" to "Apache-2.0",
                        "OkHttp / Okio" to "Apache-2.0",
                        "libtorrent4j + libtorrent" to "MIT / BSD-3-Clause（闭源兼容）",
                        "zip4j" to "Apache-2.0",
                        "junrar" to "BSD / UnRAR 限制（仅解压，不含压缩）",
                        "Apache Commons Compress" to "Apache-2.0",
                        "XZ for Java" to "Public Domain / LGPL 例外",
                        "Android Keystore / BiometricPrompt" to "Android SDK"
                    )
                    libs.forEach { (name, lic) ->
                        Column(Modifier.padding(vertical = 5.dp)) {
                            Text(name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(lic, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IosDivider()
                    }
                    Spacer(Modifier.height(8.dp))
                    com.flowget.app.feature.common.InfoBanner("未引入 GPL/AGPL 组件；音视频重封装使用系统 MediaExtractor/MediaMuxer，未静态链接 FFmpeg。完整登记表见 docs/tech/licenses.md。")
                }
            },
            confirmButton = { TextButton(onClick = { showLicenses = false }) { Text("关闭", fontWeight = FontWeight.SemiBold) } }
        )
    }

    if (showReport) {
        var category by remember { mutableStateOf("功能反馈") }
        var desc by remember { mutableStateOf("") }
        var includeDiag by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showReport = false },
            shape = RoundedCornerShape(18.dp),
            title = { Text("反馈与侵权举报", fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
            text = {
                Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("功能反馈", "问题反馈", "侵权举报").forEach { c -> SelectChip(c, category == c) { category = c } }
                    }
                    if (category == "侵权举报") {
                        Spacer(Modifier.height(8.dp))
                        com.flowget.app.feature.common.InfoBanner(LegalTexts.reportText, warning = true)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("问题描述 / 举报说明") }, modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp), maxLines = 6, shape = RoundedCornerShape(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeDiag, onCheckedChange = { includeDiag = it })
                        Text("附带脱敏诊断信息（不含 IMEI / AndroidID / 剪贴板）", fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        val report = buildString {
                            appendLine("【$category】")
                            appendLine(desc)
                            if (includeDiag) { appendLine(); append(Diagnostics.generate(context, vm.db, includeLogs = true)) }
                        }
                        Diagnostics.share(context, report, "汇流 Flowget $category")
                        showReport = false
                    }
                }, enabled = desc.isNotBlank(), shape = RoundedCornerShape(12.dp)) { Text("提交（系统分享）") }
            },
            dismissButton = { TextButton(onClick = { showReport = false }) { Text("取消") } }
        )
    }

    if (showBackup) {
        AlertDialog(
            onDismissRequest = { showBackup = false },
            shape = RoundedCornerShape(18.dp),
            title = { Text("任务备份 JSON") },
            text = { OutlinedTextField(value = backupText, onValueChange = {}, modifier = Modifier.fillMaxWidth().height(260.dp), readOnly = true, textStyle = MaterialTheme.typography.bodySmall, shape = RoundedCornerShape(10.dp)) },
            confirmButton = { TextButton(onClick = { showBackup = false }) { Text("关闭") } },
            dismissButton = {
                TextButton(onClick = {
                    try {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("backup", backupText))
                        vm.toast("备份已复制到剪贴板")
                    } catch (_: Throwable) { }
                }) { Text("复制") }
            }
        )
    }
    if (showRestore) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showRestore = false },
            shape = RoundedCornerShape(18.dp),
            title = { Text("从备份恢复任务") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("粘贴备份 JSON") }, modifier = Modifier.fillMaxWidth().height(240.dp), maxLines = 12, shape = RoundedCornerShape(10.dp)) },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        val count = TaskBackup.restore(vm.db, vm.engine, text)
                        vm.toast("已恢复 $count 个任务")
                        showRestore = false
                    }
                }, shape = RoundedCornerShape(12.dp)) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { showRestore = false }) { Text("取消") } }
        )
    }

    if (showScheduleAdd) {
        var start by remember { mutableStateOf("23:00") }
        var end by remember { mutableStateOf("07:00") }
        var action by remember { mutableStateOf("LIMIT") }
        var speedKb by remember { mutableStateOf("1024") }
        var allDays by remember { mutableStateOf(true) }
        // Calendar.DAY_OF_WEEK: 1=周日 ... 7=周六
        var selectedDays by remember { mutableStateOf(setOf(1, 2, 3, 4, 5, 6, 7)) }
        AlertDialog(
            onDismissRequest = { showScheduleAdd = false },
            shape = RoundedCornerShape(18.dp),
            title = { Text("添加定时 / 带宽计划", fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = start, onValueChange = { start = it }, label = { Text("开始 HH:mm") }, modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(10.dp))
                        OutlinedTextField(value = end, onValueChange = { end = it }, label = { Text("结束 HH:mm") }, modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(10.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("START" to "自动开始", "PAUSE" to "自动暂停", "LIMIT" to "限速档").forEach { (k, label) -> SelectChip(label, action == k) { action = k } }
                    }
                    if (action == "LIMIT") {
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(value = speedKb, onValueChange = { speedKb = it }, label = { Text("限速 KB/s（夜间全速可填大值）") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(10.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = allDays, onCheckedChange = { allDays = it })
                        Text("每天执行", fontSize = 13.sp)
                    }
                    if (!allDays) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(1 to "日", 2 to "一", 3 to "二", 4 to "三", 5 to "四", 6 to "五", 7 to "六").forEach { (d, label) ->
                                SelectChip(label, d in selectedDays) {
                                    selectedDays = if (d in selectedDays) selectedDays - d else selectedDays + d
                                }
                            }
                        }
                    }
                    Text("规则到时段自动调度；可手动覆盖，支持多条时段规则。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val s = parseMinute(start); val e = parseMinute(end)
                    if (s < 0 || e < 0) { vm.toast("时间格式应为 HH:mm"); return@Button }
                    if (!allDays && selectedDays.isEmpty()) { vm.toast("请至少选择一天"); return@Button }
                    val mask = if (allDays) 0xFE else selectedDays.fold(0) { acc, d -> acc or (1 shl d) }
                    scope.launch {
                        vm.db.statsDao().upsertSchedule(
                            ScheduleRuleEntity(
                                id = System.currentTimeMillis().toString(), startMinute = s, endMinute = e,
                                action = action, speedBytes = (speedKb.toLongOrNull() ?: 0) * 1024,
                                enabled = true, daysMask = mask
                            )
                        )
                        schedules = vm.db.statsDao().observeSchedules().first()
                        showScheduleAdd = false
                        vm.toast("已添加计划规则")
                    }
                }, shape = RoundedCornerShape(12.dp)) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showScheduleAdd = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun IosSegmentedRow(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(title, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
        IosSegmentedControl(options = options, selected = selected, onSelect = onSelect)
    }
}

@Composable
private fun IosFootnote(text: String) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 7.dp, bottom = 2.dp),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

private fun String.containsAny(vararg keys: String): Boolean = keys.any { this.contains(it, true) }

private fun formatMinute(m: Int): String = "%02d:%02d".format(m / 60, m % 60)

private fun parseMinute(text: String): Int {
    val parts = text.trim().split(':')
    if (parts.size != 2) return -1
    val h = parts[0].toIntOrNull() ?: return -1
    val m = parts[1].toIntOrNull() ?: return -1
    if (h !in 0..23 || m !in 0..59) return -1
    return h * 60 + m
}
