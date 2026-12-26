package com.flowget.app.feature.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.download.DownloadRequest
import com.flowget.app.core.download.TaskType
import com.flowget.app.core.sniffer.AdapterRegistry
import com.flowget.app.core.sniffer.ShortVideoResult
import com.flowget.app.feature.common.FlowTopBar
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.NetworkImage
import com.flowget.app.feature.common.SectionCard
import kotlinx.coroutines.launch

@Composable
fun ShortVideoScreen(vm: MainViewModel, initialText: String? = null, onBack: () -> Unit, onOpenBrowser: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val pending by vm.pendingShortVideoText.collectAsState()
    var input by remember { mutableStateOf(initialText ?: pending ?: "") }
    LaunchedEffect(pending) {
        val p = pending; if (!p.isNullOrBlank()) { input = p; vm.pendingShortVideoText.value = null }
    }
    var loading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ShortVideoResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showAdapters by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            FlowTopBar(
                title = "短视频链接解析",
                subtitle = "抖音 / 快手 / 小红书 / 哔哩哔哩 / 视频号 / 豆包（公开内容）",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
            InfoBanner("仅解析公开可访问的分享链接，不绕过平台登录、风控与加密；保留作者与来源信息，并提供平台水印版与无水印候选直链。")
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(), label = { Text("粘贴分享文案或链接") },
                placeholder = { Text("例如：复制打开抖音分享文案…") }, minLines = 3, maxLines = 5
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    scope.launch {
                        loading = true; error = null; result = null
                        when (val res = vm.container.shortVideoParser.parse(input)) {
                            is FlowResult.Success -> result = res.data
                            is FlowResult.Failure -> error = "${res.code.title}：${res.detail ?: res.code.suggestion}"
                            else -> error = "解析已取消"
                        }
                        loading = false
                    }
                }, enabled = !loading && input.isNotBlank()) {
                    if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("开始解析")
                }
                OutlinedButton(onClick = { showAdapters = !showAdapters }) { Text("适配清单") }
            }
            Spacer(Modifier.height(10.dp))
            if (showAdapters) {
                SectionCard(title = "平台适配清单（版本化）") {
                    AdapterRegistry.list().forEach { a ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${a.platform} (${a.id})", fontSize = 12.sp)
                            Text("v${a.version} · ${a.domains.joinToString(",").ifBlank { "通用" }}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 8.dp))
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("页面结构变化导致解析失败时会给出明确原因，可回退到浏览器普通嗅探或录制兜底；单一平台失效不影响其他平台。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(10.dp))
            }
            error?.let {
                InfoBanner(it + "\n降级建议：可前往内置浏览器打开分享页面，使用媒体嗅探或「录制兜底」。", warning = true)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onOpenBrowser("https://www.douyin.com/") }) { Text("去浏览器嗅探") }
                    OutlinedButton(onClick = { onOpenBrowser("https://www.baidu.com/") }) { Text("打开浏览器") }
                }
                Spacer(Modifier.height(10.dp))
            }
            result?.let { r ->
                SectionCard(title = "解析结果 · ${r.platform}") {
                    Row(Modifier.fillMaxWidth()) {
                        NetworkImage(r.coverUrl, Modifier.size(92.dp).clip(RoundedCornerShape(10.dp)))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            if (r.author.isNotBlank()) Text("作者：${r.author}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            if (r.watermarkFree) Text("已优先提供无水印/原画质候选", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                            if (r.notice.isNotBlank()) Text(r.notice, fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                            if (r.notice.contains("yuanbao.tencent.com")) {
                                OutlinedButton(onClick = { onOpenBrowser("https://yuanbao.tencent.com/") }) { Text("去浏览器登录元宝", fontSize = 12.sp) }
                            }
                            if (r.notice.contains("豆包")) {
                                OutlinedButton(onClick = { onOpenBrowser("https://www.doubao.com/") }) { Text("去浏览器登录豆包", fontSize = 12.sp) }
                            }
                            if (r.images.isNotEmpty()) Text("图文作品 · ${r.images.size} 张图片", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                            Text(r.sourcePageUrl.take(70), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (r.qualities.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text("可选清晰度 / 直链", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    r.qualities.forEach { q ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(q.label, fontSize = 13.sp)
                                Text("${q.format.uppercase()} · ${q.url.take(70)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Button(onClick = {
                                val type = if (q.format == "m3u8" || q.url.contains(".m3u8", true)) TaskType.M3U8 else TaskType.HTTP
                                val fileName = r.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60) + "." + q.format
                                // 豆包视频 CDN 带豆包 Referer 会返回 403；视频号 CDN 需要 channels 域名 Referer
                                val referer = when {
                                    r.platform == "豆包" || q.url.contains("365yg.com", true) -> null
                                    r.platform == "微信视频号" -> "https://channels.weixin.qq.com/"
                                    else -> r.sourcePageUrl
                                }
                                vm.enqueue(DownloadRequest(url = q.url, name = fileName, type = type, referer = referer, tags = "短视频")) { res ->
                                    if (res is FlowResult.Success) vm.toast("已加入下载队列")
                                }
                            }) { Text("下载", fontSize = 12.sp) }
                        }
                    }
                    if (r.images.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("图片列表", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        r.images.forEachIndexed { index, imageUrl ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("图片 ${index + 1}", fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Button(onClick = {
                                    val ext = Regex("\\.(jpe?g|png|webp|gif|avif)(?:\\?|$)", RegexOption.IGNORE_CASE)
                                        .find(imageUrl)?.groupValues?.get(1)?.lowercase() ?: "jpg"
                                    val base = r.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60)
                                    vm.enqueue(DownloadRequest(
                                        url = imageUrl,
                                        name = "${base}_${index + 1}.$ext",
                                        type = TaskType.HTTP,
                                        referer = r.sourcePageUrl,
                                        tags = "短视频"
                                    )) { res ->
                                        if (res is FlowResult.Success) vm.toast("已加入下载队列")
                                    }
                                }) { Text("下载", fontSize = 12.sp) }
                            }
                        }
                    }
                    if (r.audioUrls.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("音频直链", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        r.audioUrls.forEach { audio ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(audio, fontSize = 10.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = {
                                    vm.enqueue(DownloadRequest(url = audio, name = "audio_${System.currentTimeMillis()}.m4a", type = TaskType.HTTP, referer = r.sourcePageUrl, tags = "短视频")) { }
                                }) { Text("下载音频", fontSize = 11.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
}
