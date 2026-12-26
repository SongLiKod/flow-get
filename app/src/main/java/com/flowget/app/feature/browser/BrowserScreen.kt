package com.flowget.app.feature.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoLibrary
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.download.DownloadRequest
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.media.ScreenRecordService
import com.flowget.app.core.netdisk.NetdiskRecognizer
import com.flowget.app.core.sniffer.AigcAsset
import com.flowget.app.core.sniffer.AigcExtractor
import com.flowget.app.core.sniffer.MediaCandidate
import com.flowget.app.core.sniffer.MediaKind
import com.flowget.app.core.sniffer.MediaQuality
import com.flowget.app.core.sniffer.MediaResolver
import com.flowget.app.core.sniffer.MediaSniffer
import com.flowget.app.core.sniffer.PageResource
import com.flowget.app.core.sniffer.PageResourceScanner
import com.flowget.app.core.sniffer.ResolvedMedia
import com.flowget.app.core.sniffer.SnifferScripts
import com.flowget.app.data.db.BookmarkEntity
import com.flowget.app.data.db.DomainRuleEntity
import com.flowget.app.feature.common.FlowActionChip
import com.flowget.app.feature.common.FlowGlassIconButton
import com.flowget.app.feature.common.FlowLogoBadge
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.IosSearchField
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.SectionCard
import com.flowget.app.feature.common.SelectChip
import com.flowget.app.feature.common.TagBadge
import com.flowget.app.feature.common.flowBackdrop
import com.flowget.app.feature.common.flowGlass
import com.flowget.app.feature.player.findActivity
import com.flowget.app.ui.theme.FlowTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class BrowserTab(
    val id: Long,
    val title: String = "新标签页",
    val url: String = "",
    val incognito: Boolean = false
)

data class WebDownload(
    val url: String,
    val mime: String,
    val contentDisposition: String?,
    val userAgent: String?,
    val length: Long,
    val pageUrl: String
)

private data class DefaultNav(val title: String, val url: String)

private val DEFAULT_NAV = listOf(
    DefaultNav("必应搜索", "https://www.bing.com/"),
    DefaultNav("百度", "https://www.baidu.com/"),
    DefaultNav("哔哩哔哩", "https://www.bilibili.com/"),
    DefaultNav("知乎", "https://www.zhihu.com/"),
    DefaultNav("GitHub", "https://github.com/"),
    DefaultNav("维基百科", "https://zh.wikipedia.org/"),
    DefaultNav("抖音", "https://www.douyin.com/"),
    DefaultNav("小红书", "https://www.xiaohongshu.com/")
)

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    vm: MainViewModel,
    isActive: Boolean = true,
    onOpenShortVideo: (String) -> Unit,
    onOpenNetdisk: (String) -> Unit
) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()
    val rules by remember { vm.db.browserDao().observeRules() }.collectAsState(initial = emptyList())
    val bookmarks by remember { vm.db.browserDao().observeBookmarks() }.collectAsState(initial = emptyList())
    val history by remember { vm.db.browserDao().observeHistory() }.collectAsState(initial = emptyList())

    val sniffer = remember { MediaSniffer() }
    val resolver = remember { MediaResolver() }
    val candidates by sniffer.candidates.collectAsState()
    val blobs by sniffer.blobs.collectAsState()

    val session = vm.container.browserUiSession
    remember(session) { session.ensureInitial(settings.browserCustomHome, settings.browserIncognito) }
    LaunchedEffect(session) {
        snapshotFlow {
            Triple(
                session.tabs.map { listOf(it.id, it.title, it.url, it.incognito) },
                session.currentTabId.longValue,
                session.nextTabId.longValue
            )
        }.collect { session.persist() }
    }
    val tabs = session.tabs
    var nextTabId by session.nextTabId
    var currentTabId by session.currentTabId
    val webViews = remember { mutableMapOf<Long, WebView>() }
    val currentTab = tabs.firstOrNull { it.id == currentTabId } ?: tabs.first()
    var address by remember { mutableStateOf(currentTab.url) }
    var pageTitle by remember { mutableStateOf(currentTab.title) }
    var progress by remember { mutableStateOf(0) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var resources by remember { mutableStateOf<List<PageResource>>(emptyList()) }
    val resourceMimes = remember { ConcurrentHashMap<String, String>() }
    var showTabs by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showMediaPanel by remember { mutableStateOf(false) }
    var showPageResources by remember { mutableStateOf(false) }
    var showFind by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var pendingDownload by remember { mutableStateOf<WebDownload?>(null) }
    var resolvedMedia by remember { mutableStateOf<ResolvedMedia?>(null) }
    var resolvingCandidate by remember { mutableStateOf(false) }
    var showShortDialog by remember { mutableStateOf(false) }
    var shortInput by remember { mutableStateOf("") }
    var showDomainRules by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    var bookmarkTitle by remember { mutableStateOf("") }
    var bookmarkUrl by remember { mutableStateOf("") }
    var showAigc by remember { mutableStateOf(false) }
    var aigcAssets by remember { mutableStateOf<List<AigcAsset>>(emptyList()) }
    var showHistory by remember { mutableStateOf(false) }
    var showLiveDialog by remember { mutableStateOf(false) }
    var liveUrl by remember { mutableStateOf("") }
    var mediaPrompt by remember { mutableStateOf<MediaCandidate?>(null) }
    var lastSniffCount by remember { mutableStateOf(0) }

    val currentSettings by rememberUpdatedState(settings)
    val webBackgroundArgb = MaterialTheme.colorScheme.background.toArgb()
    val currentRules by rememberUpdatedState(rules)
    val currentPageUrl by rememberUpdatedState(currentTab.url)
    val currentTabRef by rememberUpdatedState(currentTab)
    val currentTabIdRef by rememberUpdatedState(currentTabId)
    // 供 WebView 后台线程（shouldInterceptRequest）安全读取，避免跨线程访问 WebView / Compose 状态
    val pageUrlRef = remember { AtomicReference("") }
    val blockTrackersRef = remember { AtomicBoolean(true) }
    SideEffect {
        pageUrlRef.set(currentTab.url)
        blockTrackersRef.set(settings.browserBlockTrackers)
    }

    fun tabIdOfView(view: WebView?): Long? {
        if (view == null) return null
        return webViews.entries.firstOrNull { it.value === view }?.key
    }

    fun updateTabPage(tabId: Long, url: String, title: String?) {
        val isHome = url.isBlank() || url.equals("about:blank", true)
        val normalized = if (isHome) "" else url
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx >= 0) {
            val t = tabs[idx]
            tabs[idx] = t.copy(
                title = if (isHome) "新标签页" else title?.takeIf { it.isNotBlank() } ?: t.title,
                url = normalized
            )
        }
        if (currentTabIdRef == tabId) {
            address = normalized
            if (isHome) pageTitle = "新标签页" else if (!title.isNullOrBlank()) pageTitle = title
            pageUrlRef.set(normalized)
        }
    }

    fun safeWebLoad(target: WebView?, url: String) {
        try {
            target?.loadUrl(url)
        } catch (t: Throwable) {
            vm.toast("无法打开链接：${t.message ?: "地址无效"}")
        }
    }

    fun loadUrl(raw: String) {
        val text = raw.trim()
        if (text.isBlank()) return
        val url = try { normalizeUrl(text, currentSettings.searchEngine) } catch (t: Throwable) {
            vm.toast("链接格式无效"); return
        }
        val tab = currentTabRef
        val idx = tabs.indexOfFirst { it.id == tab.id }
        if (idx >= 0) tabs[idx] = tab.copy(url = url)
        address = url
        pageUrlRef.set(url)
        val wv = webView
        if (wv != null) safeWebLoad(wv, url) else {
            // WebView will be created shortly; load after it exists
            Handler(Looper.getMainLooper()).postDelayed({ safeWebLoad(webView, url) }, 180)
        }
    }

    fun goHome() {
        val tab = currentTabRef
        val idx = tabs.indexOfFirst { it.id == tab.id }
        if (idx >= 0) tabs[idx] = tabs[idx].copy(url = "", title = "新标签页")
        address = ""
        pageTitle = "新标签页"
        pageUrlRef.set("")
        progress = 0
        sniffer.clear()
        resources = emptyList()
        mediaPrompt = null
        lastSniffCount = 0
        safeWebLoad(webView, "about:blank")
    }

    LaunchedEffect(currentTabId) {
        webView = webViews[currentTabId]
    }

    val pendingBrowser by vm.pendingBrowserText.collectAsState()
    LaunchedEffect(pendingBrowser) {
        val u = pendingBrowser
        if (!u.isNullOrBlank()) {
            vm.pendingBrowserText.value = null
            address = u
            val tab = tabs.firstOrNull { it.id == currentTabId }
            if (tab != null) {
                val idx = tabs.indexOfFirst { it.id == tab.id }
                if (idx >= 0) tabs[idx] = tab.copy(url = u)
            }
            pageUrlRef.set(u)
            val wv = webView
            if (wv != null) safeWebLoad(wv, u) else Handler(Looper.getMainLooper()).postDelayed({ safeWebLoad(webView, u) }, 350)
        }
    }

    fun refreshSniffState() {
        val page = currentTabRef.url
        val list = resources
        if (list.isEmpty()) return
    }

    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            ScreenRecordService.start(context, res.resultCode, res.data!!)
            vm.toast("录制兜底已开始：请保持页面播放，通知栏或浏览器菜单可停止并保存")
        } else vm.toast("未授权屏幕录制，已取消录制兜底")
    }

    val recordAudioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        try {
            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(manager.createScreenCaptureIntent())
        } catch (t: Throwable) { vm.toast("无法启动录制兜底：${t.message}") }
    }

    fun startRecordFallback() {
        try {
            if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                recordAudioPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            } else {
                val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(manager.createScreenCaptureIntent())
            }
        } catch (t: Throwable) { vm.toast("无法启动录制兜底：${t.message}") }
    }

    fun enqueueWebDownload(dl: WebDownload, forceType: TaskType? = null) {
        val url = dl.url
        if (url.startsWith("magnet:", true)) {
            vm.enqueue(DownloadRequest(url = url, type = TaskType.BT)) { if (it is FlowResult.Success) vm.toast("已加入磁力任务") }
            return
        }
        val netdisk = NetdiskRecognizer.recognize(url)
        if (netdisk is FlowResult.Success) { vm.openNetdisk(url); onOpenNetdisk(url); return }
        val type = forceType ?: when {
            dl.mime.contains("mpegurl", true) || url.contains(".m3u8", true) -> TaskType.M3U8
            dl.mime.contains("dash+xml", true) || url.contains(".mpd", true) -> TaskType.DASH
            else -> TaskType.HTTP
        }
        val cookie = CookieManager.getInstance().getCookie(url)
        val name = com.flowget.app.core.network.RangeProbe.parseFileName(dl.contentDisposition, url).ifBlank { null }
        val headers = mapOfNotNull("Referer" to dl.pageUrl.takeIf { it.isNotBlank() }, "User-Agent" to (dl.userAgent ?: currentSettings.browserUserAgent.takeIf { it.isNotBlank() }))
        vm.enqueue(
            DownloadRequest(
                url = url, name = name, type = type, headers = headers,
                referer = dl.pageUrl.takeIf { it.isNotBlank() }, cookie = cookie,
                mimeType = dl.mime.takeIf { it.isNotBlank() && it != "application/octet-stream" },
                size = dl.length.takeIf { it > 0 } ?: -1,
                tags = "浏览器"
            )
        ) { res -> if (res is FlowResult.Success) vm.toast("已加入下载队列：${res.data.take(6)}…") }
    }

    fun handleWebDownload(dl: WebDownload) {
        if (dl.url.startsWith("blob:", true) || dl.url.startsWith("data:", true)) {
            vm.toast("Blob/Data 媒体无法直接下载，请使用媒体嗅探面板中的录制兜底")
            showMediaPanel = true
            return
        }
        val host = try { Uri.parse(dl.pageUrl.ifBlank { dl.url }).host.orEmpty() } catch (_: Throwable) { "" }
        val rule = currentRules.firstOrNull { it.host.equals(host, true) }?.action ?: "DEFAULT"
        when (rule) {
            "SKIP" -> vm.toast("该站点已设置「跳过下载」，未创建任务")
            "AUTO" -> enqueueWebDownload(dl)
            else -> if (currentSettings.browserConfirmDownload) pendingDownload = dl else enqueueWebDownload(dl)
        }
    }

    val downloadHandler = rememberUpdatedState<(WebDownload) -> Unit> { handleWebDownload(it) }
    val onMediaHint = rememberUpdatedState<(String, String, String) -> Unit> { u, k, m ->
        val page = currentTabRef.url
        val cand = sniffer.onJsHint(u, k, m, page)
        if (cand != null && cand.kind != MediaKind.IMAGE) mediaPrompt = cand
    }
    Box(Modifier.fillMaxSize().flowBackdrop()) {
        Column(Modifier.fillMaxSize()) {
            // 顶栏：玻璃地址栏与标签
            Column(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .padding(top = 8.dp, bottom = 4.dp)
                    .flowGlass(radius = 22.dp, alpha = 0.95f)
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (currentTab.incognito) {
                        Box(
                            Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(FlowTokens.Violet.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Default.Lock, "无痕", tint = FlowTokens.Violet, modifier = Modifier.size(16.dp)) }
                        Spacer(Modifier.width(6.dp))
                    }
                    IosSearchField(
                        value = address,
                        onValueChange = { address = it },
                        placeholder = "搜索或输入网址",
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(FlowTokens.primaryGradient).clickable { loadUrl(address) },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Default.ArrowForward, "前往", tint = Color.White, modifier = Modifier.size(19.dp)) }
                    Spacer(Modifier.width(5.dp))
                    FlowGlassIconButton(
                        icon = Icons.Default.VideoLibrary,
                        contentDescription = "标签页",
                        onClick = { showTabs = true },
                        size = 38.dp
                    )
                    Spacer(Modifier.width(3.dp))
                    FlowGlassIconButton(
                        icon = Icons.Default.MoreVert,
                        contentDescription = "菜单",
                        onClick = { showMenu = true },
                        size = 38.dp
                    )
                }
                if (progress in 1..99) {
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        Box(Modifier.fillMaxWidth(progress / 100f).fillMaxSize().background(FlowTokens.primaryGradient))
                    }
                }
            }
            // 嗅探媒体提示条
            val prompt = mediaPrompt
            if (prompt != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)
                        .clip(RoundedCornerShape(18.dp)).background(FlowTokens.primaryGradient)
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Download, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("发现可下载媒体：${prompt.title.take(24)}（${kindLabel(prompt.kind)}）", fontSize = 11.sp, color = Color.White, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { mediaPrompt = null; showMediaPanel = true }) { Text("查看", fontSize = 11.sp, color = Color.White) }
                    IconButton(onClick = { mediaPrompt = null }, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.Close, "关闭", tint = Color.White, modifier = Modifier.size(14.dp)) }
                }
            }

            // 内容区：每个标签页保留独立 WebView，切换标签不重新加载页面
            Box(Modifier.weight(1f).fillMaxWidth()) {
                tabs.forEach { tab ->
                    val tabId = tab.id
                    key(tabId) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    webViews[tabId] = this
                                    setBackgroundColor(webBackgroundArgb)
                                    this.settings.javaScriptEnabled = true
                                    this.settings.domStorageEnabled = true
                                    this.settings.databaseEnabled = true
                                    this.settings.mediaPlaybackRequiresUserGesture = false
                                    this.settings.allowFileAccess = false
                                    this.settings.allowContentAccess = false
                                    this.settings.loadsImagesAutomatically = true
                                    this.settings.useWideViewPort = true
                                    this.settings.loadWithOverviewMode = true
                                    this.settings.setSupportMultipleWindows(true)
                                    this.settings.javaScriptCanOpenWindowsAutomatically = true
                                    this.settings.setSupportZoom(true)
                                    this.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                    this.settings.cacheMode = WebSettings.LOAD_DEFAULT
                                    this.settings.builtInZoomControls = true
                                    this.settings.displayZoomControls = false
                                    this.settings.userAgentString = currentSettings.browserUserAgent.takeIf { it.isNotBlank() } ?: DEFAULT_BROWSER_UA
                                    CookieManager.getInstance().setAcceptCookie(true)
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                    addJavascriptInterface(BrowserJsBridge { u, k, m ->
                                        if (currentTabIdRef == tabId) {
                                            Handler(Looper.getMainLooper()).post { onMediaHint.value(u, k, m) }
                                        }
                                    }, "FlowgetBridge")
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                            return try {
                                                val req = request ?: return null
                                                val url = req.url?.toString() ?: return null
                                                if (blockTrackersRef.get() && isTrackerUrl(url)) {
                                                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                                }
                                                // 注意：shouldInterceptRequest 运行在 WebView 后台线程，禁止调用 view.url 等 WebView 方法
                                                if (currentTabIdRef == tabId) {
                                                    val page = tabs.firstOrNull { it.id == tabId }?.url.orEmpty()
                                                    val headers = req.requestHeaders.orEmpty()
                                                    try { sniffer.onRequest(url, null, headers, page) } catch (_: Throwable) { }
                                                }
                                                if (classifyResource(url) != null) {
                                                    resourceMimes[url] = req.requestHeaders?.get("Accept").orEmpty()
                                                }
                                                null
                                            } catch (t: Throwable) {
                                                FLog.w("BROWSER", "intercept error: ${t.message}")
                                                null
                                            }
                                        }

                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                            return try {
                                                val url = request?.url?.toString() ?: return false
                                                if (url.startsWith("magnet:", true)) {
                                                    vm.enqueue(DownloadRequest(url = url, type = TaskType.BT)) { if (it is FlowResult.Success) vm.toast("已加入磁力下载") }
                                                    return true
                                                }
                                                if (url.startsWith("http://", true) || url.startsWith("https://", true)) return false
                                                try {
                                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    ctx.startActivity(intent)
                                                } catch (_: Throwable) { }
                                                true
                                            } catch (t: Throwable) {
                                                FLog.w("BROWSER", "override url error: ${t.message}")
                                                false
                                            }
                                        }

                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            super.onPageStarted(view, url, favicon)
                                            val u = url ?: return
                                            val id = tabIdOfView(view) ?: tabId
                                            updateTabPage(id, u, view?.title)
                                            if (currentTabIdRef == id) {
                                                progress = 0
                                                sniffer.clear()
                                                resources = emptyList()
                                                mediaPrompt = null
                                                lastSniffCount = 0
                                            }
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            super.onPageFinished(view, url)
                                            val u = url ?: return
                                            val id = tabIdOfView(view) ?: tabId
                                            val isHome = u.equals("about:blank", true)
                                            updateTabPage(id, u, view?.title)
                                            if (currentTabIdRef != id) return
                                            progress = 100
                                            if (isHome) return
                                            try {
                                                view?.evaluateJavascript(SnifferScripts.HOOK_JS, null)
                                                collectPageResources(view, u, ctx, sniffer) { list ->
                                                    resources = list
                                                    // 将页面视频/音频/图片资源纳入嗅探面板
                                                    list.filter { it.type == "VIDEO" || it.type == "AUDIO" }.forEach { res ->
                                                        sniffer.onJsHint(res.url, if (res.type == "VIDEO") "video" else "audio", "", u)
                                                    }
                                                }
                                            } catch (t: Throwable) { FLog.w("BROWSER", "inject error: ${t.message}") }
                                            val tabNow = tabs.firstOrNull { it.id == id }
                                            if (tabNow != null && !tabNow.incognito) {
                                                scope.launch(Dispatchers.IO) {
                                                    try {
                                                        vm.db.browserDao().insertHistory(com.flowget.app.data.db.BrowserHistoryEntity(url = u, title = view?.title ?: u, incognito = false))
                                                    } catch (_: Throwable) { }
                                                }
                                            }
                                        }
                                    }
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            val id = tabIdOfView(view) ?: tabId
                                            if (currentTabIdRef == id) progress = newProgress
                                        }
                                        override fun onReceivedTitle(view: WebView?, title: String?) {
                                            if (title.isNullOrBlank() || title.equals("about:blank", true)) return
                                            val id = tabIdOfView(view) ?: tabId
                                            val idx = tabs.indexOfFirst { it.id == id }
                                            if (idx >= 0) tabs[idx] = tabs[idx].copy(title = title)
                                            if (currentTabIdRef == id) pageTitle = title
                                        }

                                        override fun onCreateWindow(
                                            view: WebView?,
                                            isDialog: Boolean,
                                            isUserGesture: Boolean,
                                            resultMsg: Message?
                                        ): Boolean {
                                            val mainView = view ?: return false
                                            val popup = WebView(mainView.context)
                                            popup.webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                                                    val target = request?.url?.toString() ?: return true
                                                    if (target.startsWith("http://", true) || target.startsWith("https://", true)) {
                                                        safeWebLoad(mainView, target)
                                                    }
                                                    return true
                                                }

                                                override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                                                    if (!url.isNullOrBlank() && url != "about:blank") {
                                                        if (url.startsWith("http://", true) || url.startsWith("https://", true)) safeWebLoad(mainView, url)
                                                        v?.stopLoading()
                                                    }
                                                }
                                            }
                                            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                            transport.webView = popup
                                            resultMsg.sendToTarget()
                                            return true
                                        }

                                        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                                            if (view == null || result == null) return false
                                            android.app.AlertDialog.Builder(view.context)
                                                .setMessage(message.orEmpty())
                                                .setPositiveButton("确定") { _, _ -> result.confirm() }
                                                .setOnCancelListener { result.confirm() }
                                                .show()
                                            return true
                                        }

                                        override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                                            if (view == null || result == null) return false
                                            android.app.AlertDialog.Builder(view.context)
                                                .setMessage(message.orEmpty())
                                                .setPositiveButton("确定") { _, _ -> result.confirm() }
                                                .setNegativeButton("取消") { _, _ -> result.cancel() }
                                                .setOnCancelListener { result.cancel() }
                                                .show()
                                            return true
                                        }
                                    }
                                    setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
                                        val pageUrl = tabs.firstOrNull { it.id == tabId }?.url.orEmpty()
                                        downloadHandler.value(WebDownload(url, mimetype.orEmpty(), contentDisposition, userAgent, contentLength, pageUrl))
                                    }
                                    if (currentTabIdRef == tabId) webView = this
                                    val initial = tabs.firstOrNull { it.id == tabId }?.url.orEmpty()
                                    if (initial.isNotBlank() && !initial.equals("about:blank", true)) {
                                        try { this.loadUrl(initial) } catch (t: Throwable) { FLog.w("BROWSER", "initial load failed: ${t.message}") }
                                    }
                                }
                            },
                            update = { wv ->
                                val visible = isActive && currentTabId == tabId && currentTab.url.isNotBlank()
                                wv.visibility = if (visible) View.VISIBLE else View.INVISIBLE
                                wv.setBackgroundColor(webBackgroundArgb)
                                wv.settings.userAgentString = currentSettings.browserUserAgent.takeIf { it.isNotBlank() } ?: DEFAULT_BROWSER_UA
                            }
                        )
                    }
                }

                if (currentTab.url.isBlank()) {
                    // 导航主页：显式铺主题背景，避免 WebView 默认黑底在浅色模式下透出
                    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = 176.dp)) {
                        Box(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(24.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            FlowTokens.Blue.copy(alpha = 0.20f),
                                            FlowTokens.Cyan.copy(alpha = 0.09f),
                                            MaterialTheme.colorScheme.surface
                                        )
                                    )
                                )
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
                                .padding(16.dp)
                        ) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FlowLogoBadge(size = 42.dp, shapeRadius = 14.dp)
                                    Spacer(Modifier.width(11.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("汇流浏览器", fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
                                        Text("搜索 · 浏览 · 媒体嗅探", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (currentTab.incognito) TagBadge("无痕", FlowTokens.Violet)
                                }
                                Spacer(Modifier.height(14.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    BrowserQuickTile(
                                        title = "嗅探",
                                        count = candidates.size + blobs.size,
                                        icon = Icons.Default.VideoLibrary,
                                        accent = FlowTokens.Cyan,
                                        modifier = Modifier.weight(1f)
                                    ) { showMediaPanel = true }
                                    BrowserQuickTile(
                                        title = "资源",
                                        count = resources.size,
                                        icon = Icons.Default.Download,
                                        accent = FlowTokens.Blue,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        resources = emptyList()
                                        webView?.evaluateJavascript(SnifferScripts.COLLECT_RESOURCES_JS) { result ->
                                            val urls = parseJsStringArray(result)
                                            resources = PageResourceScanner.fromUrls(urls, currentTabRef.url, resourceMimes)
                                            showPageResources = true
                                        }
                                    }
                                    BrowserQuickTile(
                                        title = "书签",
                                        count = bookmarks.size,
                                        icon = Icons.Default.Bookmark,
                                        accent = FlowTokens.Amber,
                                        modifier = Modifier.weight(1f)
                                    ) { showBookmarks = true }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Text("常用导航", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        val navAccents = listOf(FlowTokens.Blue, FlowTokens.Cyan, FlowTokens.Amber, FlowTokens.Violet, FlowTokens.Green, FlowTokens.Red, FlowTokens.BlueDark, FlowTokens.CyanDark)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            DEFAULT_NAV.withIndex().chunked(2).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { entry ->
                                        val nav = entry.value
                                        val accent = navAccents[entry.index % navAccents.size]
                                        val host = try { Uri.parse(nav.url).host.orEmpty().removePrefix("www.") } catch (_: Throwable) { "" }
                                        Surface(
                                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { loadUrl(nav.url) },
                                            shape = RoundedCornerShape(16.dp),
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.52f))
                                        ) {
                                            Row(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Box(
                                                    Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.15f)),
                                                    contentAlignment = Alignment.Center
                                                ) { Text(nav.title.take(1), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = accent) }
                                                Spacer(Modifier.width(8.dp))
                                                Column(Modifier.weight(1f)) {
                                                    Text(nav.title, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    if (host.isNotBlank()) Text(host, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("我的书签", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { showBookmarks = true }) { Text("管理", fontSize = 12.sp) }
                        }
                        if (bookmarks.isEmpty()) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            ) {
                                Text("暂无书签，打开网页后可从菜单添加", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 13.dp, vertical = 12.dp))
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                bookmarks.take(8).forEach { b ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { loadUrl(b.url) },
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                    ) {
                                        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.Bookmark, null, tint = if (b.isNav) FlowTokens.Amber else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(9.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(b.title.ifBlank { b.url }, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                val host = try { Uri.parse(b.url).host.orEmpty().removePrefix("www.") } catch (_: Throwable) { "" }
                                                if (host.isNotBlank()) Text(host, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 底部导航栏（浏览器内）悬浮玻璃胶囊，叠加在网页内容之上，避开应用主 Dock
        val navItems = listOf(
            Triple(Icons.Default.ArrowBack, "后退", "back"),
            Triple(Icons.Default.ArrowForward, "前进", "forward"),
            Triple(Icons.Default.Refresh, "刷新", "refresh"),
            Triple(Icons.Default.Home, "主页", "home"),
            Triple(Icons.Default.Bookmark, "书签", "bookmarks"),
            Triple(Icons.Default.Download, "资源", "resources")
        )
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 84.dp)
                .padding(vertical = 6.dp)
                .flowGlass(radius = 26.dp, alpha = 0.82f)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
                navItems.forEach { (icon, label, action) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                when (action) {
                                    "back" -> if (webView?.canGoBack() == true) {
                                        webView?.goBack()
                                    } else if (currentTabRef.url.isNotBlank()) {
                                        // 网页历史到头时回到浏览器主页，避免停留在空白 WebView 或无法返回
                                        goHome()
                                    }
                                    "forward" -> webView?.goForward()
                                    "refresh" -> webView?.reload()
                                    "home" -> goHome()
                                    "bookmarks" -> showBookmarks = true
                                    "resources" -> {
                                        resources = emptyList()
                                        webView?.evaluateJavascript(SnifferScripts.COLLECT_RESOURCES_JS) { result ->
                                            val urls = parseJsStringArray(result)
                                            resources = PageResourceScanner.fromUrls(urls, currentTabRef.url, resourceMimes)
                                            showPageResources = true
                                        }
                                    }
                                }
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(icon, label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.height(2.dp))
                        Text(label, fontSize = 9.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { showMediaPanel = true },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(11.dp)).background(FlowTokens.primaryGradient),
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Default.VideoLibrary, "嗅探面板", tint = Color.White, modifier = Modifier.size(18.dp)) }
                        val count = candidates.size + blobs.size
                        if (count > 0) {
                            Text(
                                if (count > 99) "99+" else "$count",
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.align(Alignment.TopEnd)
                                    .background(FlowTokens.Red, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(1.dp))
                    Text("嗅探", fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                }
            }
    }

    // 菜单
    if (showMenu) {
        AlertDialog(
            onDismissRequest = { showMenu = false },
            title = { Text("浏览器菜单") },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                    BrowserMenuRow("新建普通标签") { showMenu = false; val id = nextTabId++; tabs.add(BrowserTab(id, url = settings.browserCustomHome)); currentTabId = id; address = settings.browserCustomHome; pageTitle = "新标签页" }
                    BrowserMenuRow("新建无痕标签") { showMenu = false; val id = nextTabId++; tabs.add(BrowserTab(id, title = "新标签页", url = "", incognito = true)); currentTabId = id; address = ""; pageTitle = "新标签页"; vm.toast("无痕标签不写入历史") }
                    BrowserMenuRow("页面内查找") { showMenu = false; showFind = true }
                    BrowserMenuRow("书签与导航管理") { showMenu = false; showBookmarks = true }
                    BrowserMenuRow("历史记录") { showMenu = false; showHistory = true }
                    BrowserMenuRow("域名接管规则") { showMenu = false; showDomainRules = true }
                    BrowserMenuRow("媒体嗅探面板（${candidates.size + blobs.size}）") { showMenu = false; showMediaPanel = true }
                    BrowserMenuRow("页面资源批量下载（${resources.size}）") {
                        showMenu = false
                        webView?.evaluateJavascript(SnifferScripts.COLLECT_RESOURCES_JS) { result ->
                            resources = PageResourceScanner.fromUrls(parseJsStringArray(result), currentTabRef.url, resourceMimes)
                            showPageResources = true
                        }
                    }
                    BrowserMenuRow("短视频链接解析") { showMenu = false; showShortDialog = true }
                    BrowserMenuRow("AIGC 产物下载（原画质）") {
                        showMenu = false
                        webView?.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                            val html = decodeJsString(raw)
                            aigcAssets = AigcExtractor.extractFromHtml(currentTabRef.url, html)
                            if (aigcAssets.isEmpty()) vm.toast("当前页面未识别到 AIGC 图片/视频产物") else showAigc = true
                        }
                    }
                    BrowserMenuRow("直播录制（m3u8）") { showMenu = false; showLiveDialog = true }
                    BrowserMenuRow("录制兜底（边播边录）") { showMenu = false; startRecordFallback() }
                    BrowserMenuRow("网盘链接解析") { showMenu = false; onOpenNetdisk("") }
                    BrowserMenuRow("清除缓存 / Cookie / 站点数据") {
                        showMenu = false
                        try {
                            CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush()
                            WebStorage.getInstance().deleteAllData()
                            webView?.clearCache(true); webView?.clearHistory()
                            scope.launch { vm.db.browserDao().clearHistory() }
                            vm.toast("已清除浏览器缓存、Cookie、站点数据与历史")
                        } catch (t: Throwable) { vm.toast("清除失败：${t.message}") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMenu = false }) { Text("关闭") } }
        )
    }

    // 多标签
    if (showTabs) {
        AlertDialog(
            onDismissRequest = { showTabs = false },
            title = { Text("标签页（${tabs.size}）") },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    tabs.forEach { tab ->
                        Row(Modifier.fillMaxWidth().clickable {
                            currentTabId = tab.id; address = tab.url; pageTitle = tab.title; showTabs = false
                            webView = webViews[tab.id]
                            sniffer.clear(); resources = emptyList()
                        }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (tab.incognito) { Icon(Icons.Default.Lock, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
                            Column(Modifier.weight(1f)) {
                                Text(tab.title.ifBlank { "新标签页" }, fontSize = 13.sp, fontWeight = if (tab.id == currentTabId) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(tab.url.ifBlank { "空白页" }, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (tabs.size > 1) {
                                IconButton(onClick = {
                                    val idx = tabs.indexOfFirst { it.id == tab.id }
                                    if (idx >= 0) tabs.removeAt(idx)
                                    webViews.remove(tab.id)?.let { oldView ->
                                        try { oldView.stopLoading(); oldView.destroy() } catch (_: Throwable) { }
                                    }
                                    if (currentTabId == tab.id) {
                                        val next = tabs.firstOrNull()
                                        if (next != null) {
                                            currentTabId = next.id; address = next.url; pageTitle = next.title
                                            webView = webViews[next.id]
                                        }
                                    }
                                }) { Icon(Icons.Default.Close, "关闭标签", modifier = Modifier.size(16.dp)) }
                            }
                        }
                        Divider()
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val id = nextTabId++
                    tabs.add(BrowserTab(id, url = settings.browserCustomHome, incognito = false))
                    currentTabId = id; address = settings.browserCustomHome; pageTitle = "新标签页"; showTabs = false
                }) { Text("新建标签") }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    val id = nextTabId++
                    tabs.add(BrowserTab(id, title = "新标签页", url = "", incognito = true))
                    currentTabId = id; address = ""; pageTitle = "新标签页"; showTabs = false
                }) { Text("无痕标签") }
            }
        )
    }

    // 下载确认
    pendingDownload?.let { dl ->
        AlertDialog(
            onDismissRequest = { pendingDownload = null },
            title = { Text("确认下载") },
            text = { Column { Text("文件名：${com.flowget.app.core.network.RangeProbe.parseFileName(dl.contentDisposition, dl.url).ifBlank { dl.url.takeLast(60) }}", fontSize = 13.sp); Text("类型：${dl.mime.ifBlank { "未知" }}", fontSize = 12.sp); Text("大小：${if (dl.length > 0) Formatters.bytes(dl.length) else "未知"}", fontSize = 12.sp); Text("来源：${dl.pageUrl}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
            confirmButton = { Button(onClick = { enqueueWebDownload(dl); pendingDownload = null }) { Text("加入下载") } },
            dismissButton = { TextButton(onClick = { pendingDownload = null }) { Text("取消") } }
        )
    }

    // 媒体嗅探面板
    if (showMediaPanel) {
        MediaPanelDialog(
            vm = vm,
            sniffer = sniffer,
            resolver = resolver,
            candidates = candidates,
            blobs = blobs,
            pageUrl = currentTab.url,
            resolving = resolvingCandidate,
            onResolve = { candidate ->
                scope.launch {
                    resolvingCandidate = true
                    val page = currentTabRef.url
                    val enriched = candidate.copy(
                        pageUrl = candidate.pageUrl.ifBlank { page },
                        headers = candidate.headers + mapOfNotNull(
                            "Referer" to (candidate.pageUrl.ifBlank { page }).takeIf { it.isNotBlank() },
                            "Cookie" to CookieManager.getInstance().getCookie(candidate.url),
                            "User-Agent" to (currentSettings.browserUserAgent.takeIf { it.isNotBlank() } ?: DEFAULT_BROWSER_UA)
                        )
                    )
                    resolvedMedia = resolver.resolve(enriched)
                    resolvingCandidate = false
                    showMediaPanel = false
                }
            },
            onRecordFallback = { startRecordFallback(); showMediaPanel = false },
            onClose = { showMediaPanel = false }
        )
    }

    resolvedMedia?.let { media ->
        MediaPickerDialog(
            vm = vm,
            media = media,
            pageUrl = currentTab.url,
            onDismiss = { resolvedMedia = null },
            onEnqueued = { resolvedMedia = null }
        )
    }

    // 页面资源批量
    if (showPageResources) {
        PageResourcesDialog(vm, resources, currentTab.url, onDismiss = { showPageResources = false })
    }

    // 页面内查找
    if (showFind) {
        AlertDialog(
            onDismissRequest = { showFind = false },
            title = { Text("页面内查找") },
            text = {
                Column {
                    OutlinedTextField(value = findQuery, onValueChange = { findQuery = it }, label = { Text("查找内容") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { if (findQuery.isNotBlank()) webView?.evaluateJavascript("window.find(${JSONObject.quote(findQuery)})", null) }) { Text("下一个") }
                        OutlinedButton(onClick = { webView?.clearMatches(); showFind = false }) { Text("结束查找") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showFind = false }) { Text("关闭") } }
        )
    }

    // 域名规则
    if (showDomainRules) {
        var host by remember { mutableStateOf("") }
        var action by remember { mutableStateOf("MANUAL") }
        AlertDialog(
            onDismissRequest = { showDomainRules = false },
            title = { Text("域名接管规则") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    InfoBanner("按站点设置自动接管、手动确认或跳过下载；未匹配的站点走全局默认策略。")
                    Spacer(Modifier.height(6.dp))
                    rules.forEach { r ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.host, fontSize = 12.sp)
                                Text(actionLabel(r.action), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { scope.launch { vm.db.browserDao().deleteRule(r.host) } }) { Text("删除", fontSize = 11.sp) }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("域名（如 example.com）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("AUTO" to "自动接管", "MANUAL" to "手动确认", "SKIP" to "跳过").forEach { (k, label) -> SelectChip(label, action == k) { action = k } }
                    }
                    Button(onClick = {
                        val h = host.trim().lowercase().removePrefix("http://").removePrefix("https://").substringBefore('/')
                        if (h.isNotBlank()) scope.launch { vm.db.browserDao().upsertRule(DomainRuleEntity(h, action)); host = ""; vm.toast("已保存规则") }
                    }) { Text("保存规则") }
                }
            },
            confirmButton = { TextButton(onClick = { showDomainRules = false }) { Text("关闭") } }
        )
    }

    // 书签管理
    if (showBookmarks) {
        AlertDialog(
            onDismissRequest = { showBookmarks = false },
            title = { Text("书签与导航") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val url = currentTabRef.url
                            if (url.isNotBlank()) scope.launch {
                                vm.db.browserDao().insertBookmark(BookmarkEntity(url = url, title = pageTitle.ifBlank { url }, isNav = true))
                                vm.toast("已添加为书签/导航")
                            } else vm.toast("当前页面为空")
                        }) { Text("添加当前页", fontSize = 11.sp) }
                    }
                    Spacer(Modifier.height(6.dp))
                    if (bookmarks.isEmpty()) Text("暂无书签", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    bookmarks.forEach { b ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable { showBookmarks = false; loadUrl(b.url) }) {
                                Text((if (b.isNav) "★ " else "") + b.title.ifBlank { b.url }, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(b.url, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { scope.launch { vm.db.browserDao().deleteBookmark(b.id) } }) { Icon(Icons.Default.Close, "删除", modifier = Modifier.size(16.dp)) }
                        }
                        Divider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBookmarks = false }) { Text("关闭") } }
        )
    }

    // 历史记录
    if (showHistory) {
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text("浏览历史") },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    Row { TextButton(onClick = { scope.launch { vm.db.browserDao().clearHistory(); vm.toast("已清空浏览历史") } }) { Text("清空历史", color = MaterialTheme.colorScheme.error) } }
                    if (history.isEmpty()) Text("暂无历史记录", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    history.take(100).forEach { h ->
                        Column(Modifier.fillMaxWidth().clickable { showHistory = false; loadUrl(h.url) }.padding(vertical = 5.dp)) {
                            Text(h.title.ifBlank { h.url }, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${h.url} · ${Formatters.etaClock(h.visitedAt)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Divider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHistory = false }) { Text("关闭") } }
        )
    }

    // 短视频
    if (showShortDialog) {
        AlertDialog(
            onDismissRequest = { showShortDialog = false },
            title = { Text("短视频链接解析") },
            text = { Column { OutlinedTextField(value = shortInput, onValueChange = { shortInput = it }, label = { Text("粘贴分享文案或链接") }, modifier = Modifier.fillMaxWidth(), minLines = 3) } },
            confirmButton = {
                Button(onClick = {
                    val text = shortInput.trim()
                    if (text.isNotBlank()) { showShortDialog = false; vm.openShortVideo(text); onOpenShortVideo(text) }
                }, enabled = shortInput.isNotBlank()) { Text("解析") }
            },
            dismissButton = { TextButton(onClick = { showShortDialog = false }) { Text("取消") } }
        )
    }

    // AIGC 产物
    if (showAigc) {
        val selected = remember { mutableStateListOf<String>() }
        AlertDialog(
            onDismissRequest = { showAigc = false },
            title = { Text("AIGC 产物（${aigcAssets.size}）") },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    InfoBanner("识别 AI 生成平台输出的图片/视频原画质地址，保存后按媒体类型自动进入媒体库。")
                    aigcAssets.forEach { asset ->
                        val checked = asset.url in selected
                        Row(Modifier.fillMaxWidth().clickable { if (checked) selected.remove(asset.url) else selected.add(asset.url) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = checked, onCheckedChange = { if (it) selected.add(asset.url) else selected.remove(asset.url) })
                            Column(Modifier.weight(1f)) {
                                Text(asset.title, fontSize = 12.sp)
                                Text(asset.url.take(70), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Divider()
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    var count = 0
                    aigcAssets.filter { it.url in selected }.forEach { asset ->
                        val ext = asset.url.substringBefore('?').substringAfterLast('.', if (asset.type == "VIDEO") "mp4" else "png").take(5)
                        vm.enqueue(DownloadRequest(
                            url = asset.url, name = "${asset.title.take(40)}_${System.currentTimeMillis() % 10000}.$ext",
                            type = TaskType.HTTP, referer = currentTabRef.url,
                            headers = mapOfNotNull("Referer" to currentTabRef.url.takeIf { it.isNotBlank() }, "Cookie" to CookieManager.getInstance().getCookie(asset.url)),
                            tags = "AIGC"
                        )) { if (it is FlowResult.Success) count++ }
                    }
                    vm.toast("已添加 ${selected.size} 个 AIGC 原画质下载任务")
                    showAigc = false
                }, enabled = selected.isNotEmpty()) { Text("保存所选原画质") }
            },
            dismissButton = { TextButton(onClick = { showAigc = false }) { Text("取消") } }
        )
    }

    // 直播录制
    if (showLiveDialog) {
        AlertDialog(
            onDismissRequest = { showLiveDialog = false },
            title = { Text("直播录制（HLS）") },
            text = {
                Column {
                    InfoBanner("输入 m3u8 直播地址后可开始边播边录；录制时长受设置中默认上限控制，也可在任务详情点击「停止录制并保存」。产物为本地可播放文件。")
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = liveUrl, onValueChange = { liveUrl = it }, label = { Text("直播 m3u8 地址") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val u = liveUrl.trim()
                    if (u.isBlank()) return@Button
                    val name = "直播录制_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(java.util.Date())}.ts"
                    vm.enqueue(DownloadRequest(url = u, name = name, type = TaskType.M3U8, referer = currentTabRef.url.takeIf { it.isNotBlank() }, tags = "直播录制")) { if (it is FlowResult.Success) vm.toast("直播录制任务已开始") }
                    showLiveDialog = false
                }) { Text("开始录制") }
            },
            dismissButton = { TextButton(onClick = { showLiveDialog = false }) { Text("取消") } }
        )
    }

    LaunchedEffect(isActive, currentTabId, tabs.size) {
        webViews.forEach { (id, wv) ->
            try {
                if (isActive && id == currentTabId) wv.onResume() else wv.onPause()
            } catch (_: Throwable) { }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViews.values.forEach { wv ->
                try { wv.stopLoading(); wv.destroy() } catch (_: Throwable) { }
            }
            webViews.clear()
            webView = null
        }
    }
}

class BrowserJsBridge(private val onMedia: (String, String, String) -> Unit) {
    @JavascriptInterface
    fun onMedia(url: String, kind: String, mime: String) {
        try { onMedia(url, kind, mime) } catch (_: Throwable) { }
    }
}

@Composable
private fun BrowserQuickTile(
    title: String,
    count: Int,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) { Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp)) }
                Spacer(Modifier.weight(1f))
                Text(if (count > 99) "99+" else "$count", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.height(7.dp))
            Text(title, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun BrowserMenuRow(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(text, modifier = Modifier.fillMaxWidth(), fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun MediaPanelDialog(
    vm: MainViewModel,
    sniffer: MediaSniffer,
    resolver: MediaResolver,
    candidates: List<MediaCandidate>,
    blobs: List<MediaCandidate>,
    pageUrl: String,
    resolving: Boolean,
    onResolve: (MediaCandidate) -> Unit,
    onRecordFallback: () -> Unit,
    onClose: () -> Unit
) {
    var tab by remember { mutableStateOf(0) }
    var filter by remember { mutableStateOf("ALL") }
    val filtered = candidates.filter { c ->
        when (filter) {
            "ALL" -> true
            "HLS" -> c.kind == MediaKind.HLS
            "DASH" -> c.kind == MediaKind.DASH
            "VIDEO" -> c.kind == MediaKind.DIRECT_VIDEO
            "AUDIO" -> c.kind == MediaKind.DIRECT_AUDIO
            else -> true
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().flowBackdrop().safeDrawingPadding()) {
            Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FlowLogoBadge(size = 32.dp, shapeRadius = 10.dp)
                    Spacer(Modifier.width(9.dp))
                    Text("媒体嗅探", fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { sniffer.clear() }) { Text("清空") }
                    TextButton(onClick = onClose) { Text("关闭") }
                }
                Spacer(Modifier.height(8.dp))
                InfoBanner("自动检测 MP4/WebM、HLS、DASH 与音频；blob 或受保护内容提供录制兜底。")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectChip("媒体列表（${candidates.size}）", tab == 0) { tab = 0 }
                    SelectChip("Blob 录制兜底（${blobs.size}）", tab == 1) { tab = 1 }
                }
                Spacer(Modifier.height(6.dp))
                if (tab == 0) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("ALL" to "全部", "HLS" to "HLS", "DASH" to "DASH", "VIDEO" to "视频", "AUDIO" to "音频").forEach { (k, label) -> SelectChip(label, filter == k) { filter = k } }
                    }
                    if (resolving) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("正在解析清晰度/轨道清单…", fontSize = 11.sp) }
                    if (filtered.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("暂未嗅探到媒体。请在页面中播放视频/音频后稍候。", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    } else {
                        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(filtered, key = { it.id }) { c ->
                                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))) {
                                    Column(Modifier.padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(c.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            TagBadge(kindLabel(c.kind), MaterialTheme.colorScheme.primary)
                                        }
                                        Spacer(Modifier.height(3.dp))
                                        Text(c.url, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Spacer(Modifier.height(8.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            FlowActionChip(
                                                text = if (c.kind == MediaKind.HLS || c.kind == MediaKind.DASH) "选择清晰度" else "下载",
                                                primary = true,
                                                enabled = !resolving,
                                                onClick = { onResolve(c) }
                                            )
                                            FlowActionChip(
                                                text = if (c.protected) "受保护不可下载" else "详情",
                                                onClick = { vm.toast(if (c.protected) "检测到 DRM/受保护内容，不支持下载" else "可点击解析下载") }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        InfoBanner("blob 媒体无法取得直链时，使用「边播边录」兜底：录制当前屏幕播放缓冲（质量取决于播放缓存/清晰度），停止后保存为可播放 mp4。", warning = true)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = onRecordFallback) { Text("开始录制兜底") }
                        Spacer(Modifier.height(8.dp))
                        blobs.forEach { b ->
                            Text("${b.mimeType.ifBlank { "未知 MIME" }} · ${b.url}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (blobs.isEmpty()) Text("页面中未检测到 blob/MediaSource 线索", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaPickerDialog(vm: MainViewModel, media: ResolvedMedia, pageUrl: String, onDismiss: () -> Unit, onEnqueued: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedIndex by remember { mutableStateOf(0) }
    var audioOnly by remember { mutableStateOf(false) }
    var selectedSubtitle by remember { mutableStateOf(media.subtitles.firstOrNull { it.isDefault }?.url ?: media.subtitles.firstOrNull()?.url) }
    var selectedAudio by remember { mutableStateOf(media.audioTracks.firstOrNull { it.isDefault }?.url ?: media.audioTracks.firstOrNull()?.url) }
    val selectedQuality = media.qualities.getOrNull(selectedIndex)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(media.title.take(40), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                if (media.drmProtected) {
                    InfoBanner("检测到 DRM / 受保护内容：仅支持播放，不提供破解下载入口。", warning = true)
                    Spacer(Modifier.height(6.dp))
                }
                media.error?.let { InfoBanner(it, warning = true); Spacer(Modifier.height(6.dp)) }
                if (media.qualities.isNotEmpty()) {
                    Text("清晰度 / 格式", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    media.qualities.forEachIndexed { idx, q ->
                        Row(Modifier.fillMaxWidth().clickable { selectedIndex = idx }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = idx == selectedIndex, onCheckedChange = { if (it) selectedIndex = idx })
                            Column(Modifier.weight(1f)) {
                                Text(q.label, fontSize = 13.sp)
                                Text(buildString {
                                    append(q.format.uppercase())
                                    if (q.bandwidth > 0) append(" · ${"%.1f".format(q.bandwidth / 1_000_000.0)} Mbps")
                                    if (q.sizeEstimate > 0) append(" · 预估 ${Formatters.bytes(q.sizeEstimate)}")
                                    if (q.codecs.isNotBlank()) append(" · ${q.codecs.take(24)}")
                                }, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Divider()
                    }
                    Spacer(Modifier.height(6.dp))
                    if (media.type == "HLS" && media.audioTracks.isNotEmpty()) {
                        Text("音轨选择", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        media.audioTracks.forEach { a ->
                            Row(Modifier.fillMaxWidth().clickable { selectedAudio = a.url }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = selectedAudio == a.url, onCheckedChange = { if (it) selectedAudio = a.url })
                                Text("${a.name} ${if (a.language.isNotBlank()) "(${a.language})" else ""} · 独立音频轨道", fontSize = 12.sp)
                            }
                        }
                    }
                    if (media.subtitles.isNotEmpty()) {
                        Text("字幕选择（保存到同目录同名）", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = selectedSubtitle == null, onCheckedChange = { if (it) selectedSubtitle = null })
                            Text("不下载字幕", fontSize = 12.sp)
                        }
                        media.subtitles.forEach { s ->
                            Row(Modifier.fillMaxWidth().clickable { selectedSubtitle = s.url }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = selectedSubtitle == s.url, onCheckedChange = { if (it) selectedSubtitle = s.url })
                                Text("${s.name} ${if (s.language.isNotBlank()) "(${s.language})" else ""}", fontSize = 12.sp)
                            }
                        }
                    }
                    if (media.type == "HLS" || media.type == "DASH") {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = audioOnly, onCheckedChange = { audioOnly = it })
                            Text("纯音频提取（仅导出 m4a 音轨）", fontSize = 12.sp)
                        }
                        Text("说明：流媒体将自动下载分片并合并（AES-128 合法解密，DASH 音视频轨道合轨）；完成后可在媒体库打开。", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Text("没有可下载的清晰度条目。可回退普通嗅探或录制兜底。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedQuality != null && !media.drmProtected,
                onClick = {
                    val q = selectedQuality ?: return@Button
                    val sourceUrl = media.sourceUrl
                    val headers = mapOfNotNull(
                        "Referer" to pageUrl.takeIf { it.isNotBlank() },
                        "User-Agent" to (vm.settings.value.browserUserAgent.takeIf { it.isNotBlank() } ?: DEFAULT_BROWSER_UA)
                    )
                    val cookie = CookieManager.getInstance().getCookie(sourceUrl)
                    val baseName = media.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(70).ifBlank { "media_${System.currentTimeMillis()}" }
                    when (media.type) {
                        "HLS" -> {
                            val info = JSONObject().apply {
                                put("variantUrl", q.url)
                                val audio = selectedAudio ?: q.audioUrl
                                if (!audio.isNullOrBlank() && !audioOnly) put("audioUrl", audio)
                                if (!selectedSubtitle.isNullOrBlank()) put("subtitleUrl", selectedSubtitle)
                                put("audioOnly", audioOnly)
                            }
                            val ext = if (audioOnly) "m4a" else "ts"
                            vm.enqueue(DownloadRequest(
                                url = sourceUrl, name = "$baseName.$ext", type = TaskType.M3U8,
                                headers = headers, referer = pageUrl.takeIf { it.isNotBlank() }, cookie = cookie,
                                sourceInfo = info.toString(), autoStart = true, tags = "嗅探"
                            )) { res -> if (res is FlowResult.Success) { vm.toast("已加入 HLS 下载队列"); onEnqueued() } }
                        }
                        "DASH" -> {
                            val info = try { JSONObject(q.extraJson) } catch (_: Throwable) { JSONObject() }
                            if (!selectedAudio.isNullOrBlank()) info.put("audioTrackId", selectedAudio)
                            if (!selectedSubtitle.isNullOrBlank()) info.put("subtitleTrackId", selectedSubtitle)
                            info.put("audioOnly", audioOnly)
                            vm.enqueue(DownloadRequest(
                                url = sourceUrl, name = "$baseName.${if (audioOnly) "m4a" else "mp4"}", type = TaskType.DASH,
                                headers = headers, referer = pageUrl.takeIf { it.isNotBlank() }, cookie = cookie,
                                sourceInfo = info.toString(), autoStart = true, tags = "嗅探"
                            )) { res -> if (res is FlowResult.Success) { vm.toast("已加入 DASH 下载队列"); onEnqueued() } }
                        }
                        else -> {
                            val ext = sourceUrl.substringBefore('?').substringAfterLast('.', "bin").take(6)
                            val type = if (q.url.contains(".m3u8", true)) TaskType.M3U8 else if (q.url.contains(".mpd", true)) TaskType.DASH else TaskType.HTTP
                            val mergedHeaders = headers + mapOfNotNull("Cookie" to cookie)
                            vm.enqueue(DownloadRequest(
                                url = q.url, name = "$baseName.$ext", type = type,
                                headers = mergedHeaders, referer = pageUrl.takeIf { it.isNotBlank() }, cookie = cookie,
                                autoStart = true, tags = "嗅探"
                            )) { res -> if (res is FlowResult.Success) { vm.toast("已加入下载队列"); onEnqueued() } }
                        }
                    }
                }
            ) { Text(if (media.type == "HLS" || media.type == "DASH") "选择此清晰度并下载" else "开始下载") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun PageResourcesDialog(vm: MainViewModel, resources: List<PageResource>, pageUrl: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf("ALL") }
    var preferOriginal by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    val filtered = resources.filter { filter == "ALL" || it.type == filter }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("页面资源批量下载") },
        text = {
            Column(Modifier.heightIn(max = 460.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("ALL" to "全部", "IMAGE" to "图片", "VIDEO" to "视频", "AUDIO" to "音频", "DOCUMENT" to "文档").forEach { (k, label) -> SelectChip(label, filter == k) { filter = k } }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = preferOriginal, onCheckedChange = { preferOriginal = it })
                    Text("图片优先保存原图/大图", fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { if (selected.size == filtered.size) selected.clear() else { selected.clear(); selected.addAll(filtered.map { it.url }) } }) { Text("全选/清空", fontSize = 11.sp) }
                }
                if (filtered.isEmpty()) Text("当前筛选下没有页面资源", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.weight(1f)) {
                    items(filtered, key = { it.url }) { res ->
                        val checked = res.url in selected
                        Row(Modifier.fillMaxWidth().clickable { if (checked) selected.remove(res.url) else selected.add(res.url) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = checked, onCheckedChange = { if (it) selected.add(res.url) else selected.remove(res.url) })
                            Column(Modifier.weight(1f)) {
                                Text(res.title, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${res.type} · ${res.url.take(70)}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = selected.isNotEmpty(), onClick = {
                val cookie = CookieManager.getInstance().getCookie(pageUrl)
                val headers = mapOfNotNull("Referer" to pageUrl.takeIf { it.isNotBlank() }, "User-Agent" to vm.settings.value.browserUserAgent.takeIf { it.isNotBlank() })
                val targets = if (filter == "IMAGE" && preferOriginal) PageResourceScanner.imageDownloadCandidates(filtered, true).filter { it in selected || filtered.any { r -> r.url in selected } } else selected.toList()
                val finalTargets = if (filter == "IMAGE" && preferOriginal) {
                    filtered.filter { it.url in selected }.flatMap { r -> PageResourceScanner.imageDownloadCandidates(listOf(r), true) }.distinct()
                } else selected.distinct()
                finalTargets.forEach { url ->
                    val res = resources.firstOrNull { it.url == url } ?: resources.firstOrNull { r -> url.contains(r.url.substringBefore('?')) }
                    val name = url.substringBefore('?').substringAfterLast('/').ifBlank { "resource_${System.currentTimeMillis()}" }
                    vm.enqueue(DownloadRequest(
                        url = url, name = name,
                        type = if (url.contains(".m3u8", true)) TaskType.M3U8 else if (url.contains(".mpd", true)) TaskType.DASH else TaskType.HTTP,
                        headers = headers, referer = pageUrl.takeIf { it.isNotBlank() }, cookie = cookie,
                        tags = "页面资源"
                    )) { }
                }
                vm.toast("已添加 ${finalTargets.size} 个批量下载任务")
                onDismiss()
            }) { Text("批量下载 (${if (filter == "IMAGE" && preferOriginal) filtered.filter { it.url in selected }.size else selected.size})") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

private const val DEFAULT_BROWSER_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

private fun normalizeUrl(input: String, searchEngine: String): String {
    val t = input.trim()
    if (t.startsWith("http://", true) || t.startsWith("https://", true) || t.startsWith("ftp://", true) || t.startsWith("about:", true)) return t
    if (t.startsWith("magnet:", true) || t.startsWith("file:", true)) return t
    if (t.contains('.') && !t.contains(' ') && !t.contains('，')) return "https://$t"
    val q = Uri.encode(t)
    return when (searchEngine) {
        "baidu" -> "https://www.baidu.com/s?wd=$q"
        "google" -> "https://www.google.com/search?q=$q"
        "duckduckgo" -> "https://duckduckgo.com/?q=$q"
        else -> "https://www.bing.com/search?q=$q"
    }
}

private fun isTrackerUrl(url: String): Boolean {
    val lower = url.lowercase()
    val hosts = listOf(
        "google-analytics.com", "googletagmanager.com", "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "facebook.net", "facebook.com/tr", "scorecardresearch.com", "adsystem.com", "adnxs.com", "taboola.com",
        "outbrain.com", "criteo.com", "umeng.com", "cnzz.com", "growingio.com", "sensorsdata.cn", "appsflyer.com"
    )
    return hosts.any { lower.contains(it) }
}

private fun classifyResource(url: String): String? {
    val path = url.substringBefore('?').lowercase()
    return when {
        Regex("\\.(jpg|jpeg|png|webp|gif|bmp|svg|avif)$").containsMatchIn(path) -> "IMAGE"
        Regex("\\.(mp3|m4a|aac|flac|wav|ogg)$").containsMatchIn(path) -> "AUDIO"
        Regex("\\.(mp4|webm|mkv|mov|m3u8|mpd|ts)$").containsMatchIn(path) -> "VIDEO"
        Regex("\\.(pdf|docx?|xlsx?|pptx?|txt|epub|zip|rar|7z|apk)$").containsMatchIn(path) -> "DOCUMENT"
        else -> null
    }
}

private fun kindLabel(kind: MediaKind): String = when (kind) {
    MediaKind.HLS -> "HLS/m3u8"
    MediaKind.DASH -> "DASH/mpd"
    MediaKind.DIRECT_VIDEO -> "视频直链"
    MediaKind.DIRECT_AUDIO -> "音频直链"
    MediaKind.IMAGE -> "图片"
    MediaKind.BLOB -> "Blob（录制兜底）"
    else -> "媒体"
}

private fun actionLabel(action: String): String = when (action) {
    "AUTO" -> "自动接管下载"
    "SKIP" -> "跳过下载"
    else -> "手动确认下载"
}

private fun collectPageResources(view: WebView?, pageUrl: String, ctx: Context, sniffer: MediaSniffer, onResult: (List<PageResource>) -> Unit) {
    view?.evaluateJavascript(SnifferScripts.COLLECT_RESOURCES_JS) { result ->
        val urls = parseJsStringArray(result)
        val resources = PageResourceScanner.fromUrls(urls, pageUrl)
        onResult(resources)
    }
}

private fun parseJsStringArray(result: String?): List<String> {
    if (result.isNullOrBlank() || result == "null") return emptyList()
    return try {
        val decoded = JSONTokenerCompat.nextValue(result)
        val jsonText = when (decoded) {
            is String -> decoded
            is JSONArray -> decoded.toString()
            else -> result.trim('"').replace("\\\"", "\"")
        }
        val arr = JSONArray(jsonText)
        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    } catch (_: Throwable) { emptyList() }
}

private fun decodeJsString(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return try {
        val v = JSONTokenerCompat.nextValue(raw)
        if (v is String) v else raw.trim('"')
    } catch (_: Throwable) { raw.trim('"') }
}

private object JSONTokenerCompat {
    fun nextValue(text: String): Any? = org.json.JSONTokener(text).nextValue()
}

private fun mapOfNotNull(vararg pairs: Pair<String, String?>): Map<String, String> {
    val m = mutableMapOf<String, String>()
    pairs.forEach { (k, v) -> if (!v.isNullOrBlank()) m[k] = v }
    return m
}


private fun pendingBrowserTextOrEmpty(fallback: String, pendingBrowserUrlValue: String): String {
    return pendingBrowserUrlValue.ifBlank { fallback }
}
