package com.flowget.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.download.DownloadRequest
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.file.FileOpener
import com.flowget.app.core.netdisk.NetdiskRecognizer
import com.flowget.app.core.task.IntentLinkParser
import com.flowget.app.feature.browser.BrowserScreen
import com.flowget.app.feature.browser.NetdiskScreen
import com.flowget.app.feature.browser.RssScreen
import com.flowget.app.feature.browser.ShortVideoScreen
import com.flowget.app.feature.common.FlowLogoBadge
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.flowBackdrop
import com.flowget.app.feature.files.LibraryScreen
import com.flowget.app.feature.player.PlayerScreen
import com.flowget.app.feature.search.SearchScreen
import com.flowget.app.feature.settings.ApiManagerScreen
import com.flowget.app.feature.settings.OnboardingScreen
import com.flowget.app.feature.settings.SettingsScreen
import com.flowget.app.feature.task.HomeScreen
import com.flowget.app.feature.task.TaskDetailScreen
import com.flowget.app.feature.task.TorrentPreviewDialog
import com.flowget.app.ui.theme.FlowTokens
import com.flowget.app.ui.theme.FlowgetTheme
import androidx.compose.foundation.layout.navigationBarsPadding
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private var pendingRoute by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent {
            val vm: MainViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
            val settings by vm.settings.collectAsState()
            val darkTheme = when (settings.theme) {
                "dark" -> true
                "light" -> false
                else -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            val density = LocalDensity.current
            FlowgetTheme(darkTheme = darkTheme, dynamicColor = settings.dynamicColor) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalDensity provides Density(density.density, (density.fontScale * settings.fontScale).coerceIn(0.7f, 1.6f))
                ) {
                    AppRoot(
                        vm = vm,
                        pendingRoute = pendingRoute,
                        onRouteConsumed = { pendingRoute = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val container = (application as FlowgetApp).container
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.dataString
                if (!data.isNullOrBlank()) dispatchLink(container, data, intent.type)
            }
            Intent.ACTION_SEND -> {
                val stream = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
                val mime = intent.type.orEmpty()
                if (stream != null) {
                    var name = ""
                    try {
                        contentResolver.query(stream, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) name = c.getString(0) ?: ""
                        }
                    } catch (_: Throwable) { }
                    val looksTorrent = mime.contains("torrent", true) ||
                        name.endsWith(".torrent", true) ||
                        stream.toString().contains(".torrent", true)
                    if (looksTorrent) {
                        try {
                            val bytes = contentResolver.openInputStream(stream)?.use { it.readBytes() }
                            if (bytes != null && bytes.isNotEmpty()) {
                                if (name.isBlank()) name = "share_${System.currentTimeMillis()}.torrent"
                                container.pendingTorrentShare.value = bytes to name
                                pendingRoute = "home"
                                return
                            }
                        } catch (t: Throwable) {
                            com.flowget.app.core.common.FLog.w("SHARE", "read shared torrent failed: ${t.message}")
                        }
                    }
                }
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
                if (!text.isNullOrBlank()) {
                    if (dispatchLink(container, text, mime)) return
                    container.appScope.launch {
                        val links = IntentLinkParser.extractLinks(text)
                        links.forEach { link -> container.engine.enqueue(DownloadRequest(url = link)) }
                    }
                    pendingRoute = "home"
                }
            }
        }
        if (intent.getBooleanExtra("open_add", false)) {
            container.pendingAddLink.value = ""
            pendingRoute = "home"
        }
        intent.getStringExtra("taskId")?.let { id ->
            if (id.isNotBlank()) {
                pendingRoute = "task/$id"
                return
            }
        }
        intent.getStringExtra("play_task")?.let { id ->
            if (id.isNotBlank()) {
                pendingRoute = "player?taskId=${Uri.encode(id)}"
                return
            }
        }
        intent.getStringExtra("open_path")?.let { path ->
            if (path.isNotBlank()) {
                val f = File(path)
                if (f.exists()) FileOpener.open(this, f)
            }
        }
    }

    /** 处理分享/外链：网盘 -> 网盘页；短视频 -> 短视频页；其他 -> 首页添加任务弹层。返回是否已定向路由。 */
    private fun dispatchLink(container: AppContainer, raw: String, mime: String?): Boolean {
        val text = raw.trim()
        if (text.isBlank()) return false
        val newIntent = Intent(this, MainActivity::class.java)
        if (NetdiskRecognizer.recognize(text) is FlowResult.Success) {
            container.appScope.launch { container.pendingNetdiskText.value = text }
            pendingRoute = "netdisk"
            return true
        }
        if (container.shortVideoParser.isShortVideoShare(text) ||
            listOf("douyin.com", "kuaishou.com", "xiaohongshu.com", "bilibili.com", "b23.tv", "channels.weixin.qq.com").any { text.contains(it, true) }) {
            container.appScope.launch { container.pendingShortVideoText.value = text }
            pendingRoute = "shorts"
            return true
        }
        if (text.startsWith("http", true) || text.startsWith("ftp://", true) || text.startsWith("magnet:", true)) {
            container.appScope.launch {
                val links = IntentLinkParser.extractLinks(text)
                if (links.size == 1) {
                    container.pendingAddLink.value = links.first()
                } else {
                    container.pendingAddLink.value = text
                }
            }
            pendingRoute = "home"
            return true
        }
        return false
    }
}

private data class BottomItem(val route: String, val label: String, val icon: ImageVector)

private val BOTTOM_ITEMS = listOf(
    BottomItem("home", "任务", Icons.Default.CloudDownload),
    BottomItem("browser", "浏览器", Icons.Default.Public),
    BottomItem("search", "搜索", Icons.Default.Search),
    BottomItem("library", "媒体", Icons.Default.VideoLibrary),
    BottomItem("settings", "设置", Icons.Default.Tune)
)

@Composable
private fun AppRoot(vm: MainViewModel, pendingRoute: String?, onRouteConsumed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val settings by vm.settings.collectAsState()
    val backStack by navController.currentBackStackEntryAsState()
    val overlayRoute = backStack?.destination?.route
    val overlayActive = overlayRoute != null && overlayRoute != "tabs"
    val onboardingDone = settings.onboardingDone && settings.privacyAccepted
    val focusManager = LocalFocusManager.current

    var activeTab by rememberSaveable { mutableStateOf(vm.container.lastActiveTab) }
    val visitedTabs = remember {
        mutableStateListOf("home").apply { if (activeTab != "home") add(activeTab) }
    }
    val switchTab: (String) -> Unit = { route ->
        activeTab = route
        if (route !in visitedTabs) visitedTabs.add(route)
    }
    LaunchedEffect(activeTab) {
        vm.container.lastActiveTab = activeTab
        focusManager.clearFocus()
    }
    BackHandler(enabled = !overlayActive && activeTab != "home") { switchTab("home") }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(Unit) {
        vm.messages.collectLatest { msg ->
            try { snackbarHostState.showSnackbar(msg) } catch (_: Throwable) { }
        }
    }
    var torrentImport by remember { mutableStateOf<MainViewModel.TorrentImport?>(null) }
    LaunchedEffect(Unit) {
        vm.pendingTorrentPreview.collectLatest { torrentImport = it }
    }
    LaunchedEffect(Unit) {
        vm.container.pendingTorrentShare.collectLatest { share ->
            if (share != null) {
                vm.container.pendingTorrentShare.value = null
                vm.prepareTorrent(share.first, share.second)
            }
        }
    }
    LaunchedEffect(pendingRoute) {
        val route = pendingRoute ?: return@LaunchedEffect
        onRouteConsumed()
        kotlinx.coroutines.delay(120)
        if (route in BOTTOM_ITEMS.map { it.route }) {
            switchTab(route)
        } else {
            try { navController.navigate(route) { launchSingleTop = true } } catch (_: Throwable) { }
        }
    }
    LaunchedEffect(onboardingDone) {
        if (onboardingDone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try { notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS) } catch (_: Throwable) { }
        }
    }

    if (!onboardingDone) {
        OnboardingScreen(vm = vm, onDone = { })
        return
    }

    // 底部 Tab 页面常驻组合，切换时只改变可见性，避免搜索状态与 WebView 页面被销毁重建
    val showBottom = !overlayActive
    Box(Modifier.fillMaxSize().flowBackdrop()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            snackbarHost = {
                SnackbarHost(
                    snackbarHostState,
                    modifier = Modifier.padding(bottom = if (showBottom) 96.dp else 4.dp, start = 12.dp, end = 12.dp)
                )
            }
        ) { padding ->
            Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    visitedTabs.forEach { tab ->
                        val active = tab == activeTab
                        key(tab) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .zIndex(if (active) 1f else 0f)
                                    .then(
                                        if (active) Modifier
                                        else Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics { }
                                    )
                            ) {
                                when (tab) {
                                    "home" -> HomeScreen(
                                        vm = vm,
                                        onOpenTask = { navController.navigate("task/$it") },
                                        onOpenPlayer = { navController.navigate("player?taskId=${Uri.encode(it)}") },
                                        onOpenNetdisk = { navController.navigate("netdisk") },
                                        onOpenShortVideo = { text -> vm.openShortVideo(text); navController.navigate("shorts") },
                                        onOpenRss = { navController.navigate("rss") },
                                        onOpenSettings = { switchTab("settings") }
                                    )
                                    "browser" -> BrowserScreen(
                                        vm = vm,
                                        isActive = active,
                                        onOpenShortVideo = { text -> vm.openShortVideo(text); navController.navigate("shorts") },
                                        onOpenNetdisk = { text -> vm.openNetdisk(text); navController.navigate("netdisk") }
                                    )
                                    "search" -> SearchScreen(
                                        vm = vm,
                                        onOpenBrowser = { url -> vm.openInBrowser(url); switchTab("browser") },
                                        onOpenNetdisk = { text -> vm.openNetdisk(text); navController.navigate("netdisk") },
                                        onOpenPlayerPath = { path, title -> navController.navigate("player?path=${Uri.encode(path)}&title=${Uri.encode(title)}") }
                                    )
                                    "library" -> LibraryScreen(
                                        vm = vm,
                                        onOpenPlayerPath = { path, title -> navController.navigate("player?path=${Uri.encode(path)}&title=${Uri.encode(title)}") }
                                    )
                                    "settings" -> SettingsScreen(
                                        vm = vm,
                                        onOpenNetdisk = { navController.navigate("netdisk") },
                                        onOpenShortVideo = { vm.openShortVideo(""); navController.navigate("shorts") },
                                        onOpenRss = { navController.navigate("rss") },
                                        onOpenApiManager = { navController.navigate("apis") }
                                    )
                                }
                            }
                        }
                    }
                    // 隐藏的 Tab 仍在组合中保留状态，用一层透明拦截器避免误触
                    if (visitedTabs.size > 1) {
                        Box(Modifier.fillMaxSize().zIndex(0.5f).blockPointerEvents())
                    }
                    // 二级页面覆盖时，底部 Tab 不允许响应触摸
                    if (overlayActive) {
                        Box(Modifier.fillMaxSize().zIndex(2f).blockPointerEvents())
                    }
                }

                // 二级页面自带的透明 Scaffold 需要统一的整屏背景，避免透出下方常驻 Tab 的文字
                if (overlayActive) {
                    Box(Modifier.fillMaxSize().flowBackdrop())
                }

                NavHost(
                    navController = navController,
                    startDestination = "tabs",
                    modifier = Modifier.fillMaxSize()
                ) {
                    composable("tabs") { }
                    composable("apis") {
                        ApiManagerScreen(vm = vm, onBack = { navController.popBackStack() })
                    }
                    composable("task/{taskId}", arguments = listOf(navArgument("taskId") { type = NavType.StringType })) { entry ->
                        val taskId = entry.arguments?.getString("taskId").orEmpty()
                        TaskDetailScreen(vm = vm, taskId = taskId, onBack = { navController.popBackStack() }, onPlay = { navController.navigate("player?taskId=${Uri.encode(it)}") })
                    }
                    composable(
                        "player?taskId={taskId}&path={path}&title={title}",
                        arguments = listOf(
                            navArgument("taskId") { type = NavType.StringType; nullable = true; defaultValue = null },
                            navArgument("path") { type = NavType.StringType; nullable = true; defaultValue = null },
                            navArgument("title") { type = NavType.StringType; nullable = true; defaultValue = null }
                        )
                    ) { entry ->
                        PlayerScreen(
                            vm = vm,
                            taskId = entry.arguments?.getString("taskId"),
                            path = entry.arguments?.getString("path"),
                            titleArg = entry.arguments?.getString("title"),
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable("netdisk") {
                        NetdiskScreen(
                            vm = vm,
                            onBack = { navController.popBackStack() },
                            onOpenOfficial = { url ->
                                vm.openInBrowser(url)
                                navController.popBackStack()
                                switchTab("browser")
                            }
                        )
                    }
                    composable("shorts") {
                        ShortVideoScreen(
                            vm = vm,
                            onBack = { navController.popBackStack() },
                            onOpenBrowser = { url ->
                                vm.openInBrowser(url)
                                navController.popBackStack()
                                switchTab("browser")
                            }
                        )
                    }
                    composable("rss") {
                        RssScreen(vm = vm, onBack = { navController.popBackStack() })
                    }
                }
                if (showBottom) {
                    IosFloatingTabBar(
                        currentRoute = activeTab,
                        onSelect = { route -> if (activeTab != route) switchTab(route) },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 22.dp).padding(bottom = 10.dp)
                    )
                }
            }
        }
        torrentImport?.let { imp ->
            TorrentPreviewDialog(vm = vm, import = imp, onDismiss = { torrentImport = null }, onAdded = { torrentImport = null; switchTab("home") })
        }
    }
}

private fun Modifier.blockPointerEvents(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) { awaitPointerEvent() }
    }
}

@Composable
private fun IosFloatingTabBar(
    currentRoute: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(26.dp)
    Surface(
        modifier = modifier.fillMaxWidth().height(66.dp).shadow(16.dp, shape, clip = false),
        shape = shape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BOTTOM_ITEMS.forEach { item ->
                val selected = currentRoute == item.route
                val tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(20.dp))
                        .then(
                            if (selected) Modifier.background(FlowTokens.primaryGradient)
                            else Modifier.background(Color.Transparent)
                        )
                        .clickable { onSelect(item.route) },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(item.icon, contentDescription = item.label, tint = tint, modifier = Modifier.width(21.dp).height(21.dp))
                        Spacer(Modifier.height(2.dp))
                        Text(
                            item.label,
                            color = tint,
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
