package com.flowget.app.feature.browser

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.download.DownloadRequest
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.netdisk.NetdiskLink
import com.flowget.app.core.netdisk.NetdiskParseResult
import com.flowget.app.core.netdisk.NetdiskProvider
import com.flowget.app.core.netdisk.NetdiskRecognizer
import com.flowget.app.feature.common.FlowTopBar
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.SectionCard
import com.flowget.app.feature.common.flowBackdrop
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun NetdiskScreen(vm: MainViewModel, initialText: String? = null, onBack: () -> Unit, onOpenOfficial: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val pending by vm.pendingNetdiskText.collectAsState()
    var input by remember { mutableStateOf(initialText ?: pending ?: "") }
    LaunchedEffect(pending) {
        val p = pending; if (!p.isNullOrBlank()) { input = p; vm.pendingNetdiskText.value = null }
    }
    var link by remember { mutableStateOf<NetdiskLink?>(null) }
    var code by remember { mutableStateOf("") }
    var parseResult by remember { mutableStateOf<NetdiskParseResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var parsing by remember { mutableStateOf(false) }
    var loginProvider by remember { mutableStateOf<NetdiskProvider?>(null) }
    var refreshKey by remember { mutableStateOf(0) }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = { FlowTopBar(title = "网盘资源解析", subtitle = "仅在本人有权访问前提下接管，不绕过官方限制", onBack = onBack) }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
            InfoBanner("访问边界：本功能仅处理你本人所有或已获授权访问的公开分享；不破解提取码、私密分享、账号鉴权、加密与会员限速。转存、离线下载等网盘特有操作以官方能力为准，产品仅提供官方流程跳转。")
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(), label = { Text("粘贴网盘分享链接或分享文案") },
                placeholder = { Text("支持百度 / 夸克 / 阿里云盘 / 115 / 天翼 / 蓝奏") }, minLines = 2, maxLines = 4
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    parseResult = null; link = null; error = null
                    when (val res = NetdiskRecognizer.recognize(input)) {
                        is FlowResult.Success -> {
                            link = res.data
                            code = res.data.extractCode ?: ""
                        }
                        is FlowResult.Failure -> error = res.detail ?: res.code.title
                        else -> error = "识别已取消"
                    }
                }) { Text("识别链接") }
                OutlinedButton(onClick = { refreshKey++ }) { Text("刷新授权状态") }
            }
            Spacer(Modifier.height(10.dp))
            error?.let { InfoBanner(it, warning = true); Spacer(Modifier.height(10.dp)) }

            link?.let { l ->
                SectionCard(title = "${l.provider.displayName} 分享") {
                    Text("分享链接：${l.url}", fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("分享 ID：${l.shareId}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (l.requiresExtractCode) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("提取码（如分享需要）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    }
                    Spacer(Modifier.height(8.dp))
                    val hasSession = remember(l.provider, refreshKey) { vm.container.netdiskAuthStore.hasSession(l.provider) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("官方授权登录态：${if (hasSession) "已保存（加密）" else "未登录"}", fontSize = 12.sp, color = if (hasSession) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { loginProvider = l.provider }) { Text(if (hasSession) "重新授权登录" else "官方授权登录") }
                        if (hasSession) {
                            OutlinedButton(onClick = {
                                vm.container.netdiskAuthStore.logout(l.provider)
                                refreshKey++
                                vm.toast("已退出授权并清除登录态")
                            }) { Text("退出授权") }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                parsing = true; parseResult = null
                                parseResult = vm.container.netdiskService.parseShare(l, code.trim().ifBlank { null })
                                parsing = false
                            }
                        },
                        enabled = !parsing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (parsing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("解析分享文件")
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            parseResult?.let { r ->
                SectionCard(title = "解析结果") {
                    if (r.needExtractCode) {
                        InfoBanner("需要提取码或提取码不正确：请输入正确提取码；本产品不提供绕过入口。", warning = true)
                    }
                    if (r.needLogin) {
                        InfoBanner("需要官方登录授权后访问。请点击「官方授权登录」完成登录后重试。", warning = true)
                    }
                    if (r.entries.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("文件列表（${r.entries.size}）", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        r.entries.take(100).forEach { e ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(e.name, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (e.size > 0) Text(Formatters.bytes(e.size), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (!e.directUrl.isNullOrBlank()) {
                                    TextButton(onClick = {
                                        val cookie = vm.container.netdiskAuthStore.getCookies(r.link.provider)
                                        vm.enqueue(DownloadRequest(url = e.directUrl!!, name = e.name, type = TaskType.HTTP, cookie = cookie, headers = mapOf("Referer" to r.link.url), tags = "网盘")) {
                                            if (it is FlowResult.Success) vm.toast("已加入下载队列")
                                        }
                                    }) { Text("接管下载", fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                    r.restrictedReason?.let {
                        Spacer(Modifier.height(8.dp))
                        InfoBanner(it, warning = !r.directLinksAvailable)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onOpenOfficial(r.officialFlowUrl.ifBlank { r.link.officialUrl }) }) { Text("打开官方流程") }
                        if (r.link.provider == NetdiskProvider.BAIDU || r.link.provider == NetdiskProvider.ALIYUN) {
                            OutlinedButton(onClick = { onOpenOfficial(r.link.provider.loginUrl) }) { Text("转存/离线（官方）") }
                        }
                    }
                    if (!r.directLinksAvailable) {
                        Spacer(Modifier.height(6.dp))
                        Text("说明：受官方防盗链、会员限速与登录态限制时，不会强制突破；请在官方通道下载或转存。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    loginProvider?.let { provider ->
        OfficialLoginDialog(vm, provider, onDismiss = { loginProvider = null }, onSaved = {
            refreshKey++
            loginProvider = null
            vm.toast("已保存 ${provider.displayName} 官方授权登录态（加密存储）")
        })
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfficialLoginDialog(vm: MainViewModel, provider: NetdiskProvider, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val webBackgroundArgb = MaterialTheme.colorScheme.background.toArgb()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().flowBackdrop().safeDrawingPadding()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${provider.displayName} · 官方授权登录", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text("仅在官方页面输入账号信息；应用不记录账号密码，仅加密保存 Cookie 登录态", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Button(onClick = {
                        val host = try { android.net.Uri.parse(provider.loginUrl).host.orEmpty() } catch (_: Throwable) { provider.officialHost }
                        val cookies = CookieManager.getInstance().getCookie("https://$host") ?: CookieManager.getInstance().getCookie(provider.loginUrl).orEmpty()
                        if (cookies.isBlank()) {
                            vm.toast("尚未检测到登录 Cookie，请先在页面完成登录")
                        } else {
                            vm.container.netdiskAuthStore.saveSession(provider, cookies)
                            onSaved()
                        }
                    }) { Text("保存登录态") }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setBackgroundColor(webBackgroundArgb)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.userAgentString = com.flowget.app.core.network.HttpClientFactory.currentUserAgent()
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                            webViewClient = WebViewClient()
                            loadUrl(provider.loginUrl)
                        }
                    }
                )
            }
        }
    }
}
