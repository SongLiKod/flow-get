package com.flowget.app.feature.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.MainViewModel
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(vm: MainViewModel, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var agreed by remember { mutableStateOf(false) }
    var showAgreement by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var showP2p by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(36.dp))
            Image(
                painter = painterResource(com.flowget.app.R.drawable.ic_flowget),
                contentDescription = "汇流 Flowget",
                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(18.dp))
            )
            Spacer(Modifier.height(12.dp))
            Text("汇流 Flowget", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("找得到、下得快、断得续、看得成", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
            Spacer(Modifier.height(24.dp))
            InfoBanner("汇流是一款纯本地、无广告、无行为追踪的全能下载工具：统一管理直链、BT/磁力、HLS/DASH 流媒体、网盘分享与短视频/AIGC 产物，支持多线程断点续传与边下边播。")
            Spacer(Modifier.height(14.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OnboardFeature("① 直链下载", "HTTP/HTTPS/FTP 多线程分段、断点续传、队列并发、限速与完整性校验")
                OnboardFeature("② BT / 磁力", "DHT/PEX/LPD、种子文件选择与优先级、顺序下载预览、做种与上传控制")
                OnboardFeature("③ 网页嗅探", "内置多标签浏览器，嗅探 MP4 / HLS / DASH / 音频，清晰度选择与分片合并")
                OnboardFeature("④ 边下边播", "直链/BT/流媒体下载过程中直接播放，进度条仅允许在已下载区间拖动")
                OnboardFeature("⑤ 本地管理", "媒体库、文件管理、私密空间 AES-256-GCM 加密、压缩包解压与文件校验")
            }
            Spacer(Modifier.height(16.dp))
            InfoBanner("版权与使用须知：本应用仅提供下载协议与工具能力，不对用户下载内容的版权合法性负责。请仅下载你本人所有或已获得授权的公开内容，尊重站点与内容方版权；不破解 DRM、付费墙、登录鉴权与网盘提取码。", warning = true)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(checked = agreed, onCheckedChange = { agreed = it })
                Column(Modifier.weight(1f)) {
                    Text("我已阅读并同意以下文件：", fontSize = 13.sp)
                    Row {
                        TextButton(onClick = { showAgreement = true }) { Text("《用户协议》", fontSize = 12.sp) }
                        TextButton(onClick = { showPrivacy = true }) { Text("《隐私政策》", fontSize = 12.sp) }
                        TextButton(onClick = { showP2p = true }) { Text("《P2P 说明》", fontSize = 12.sp) }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    scope.launch {
                        vm.settingsRepo.update { it.copy(onboardingDone = true, privacyAccepted = true) }
                    }
                    onDone()
                },
                enabled = agreed,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp)
            ) { Text("同意并开始使用", fontSize = 16.sp) }
            Spacer(Modifier.height(12.dp))
            Text("纯本地应用 · 无账号 · 无广告 · 无第三方追踪 SDK", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    }
    if (showAgreement) LegalDialog("用户协议", LegalTexts.userAgreement, { showAgreement = false })
    if (showPrivacy) LegalDialog("隐私政策", LegalTexts.privacyPolicy, { showPrivacy = false })
    if (showP2p) LegalDialog("P2P 上传行为说明", LegalTexts.p2pNotice, { showP2p = false })
}

@Composable
private fun OnboardFeature(title: String, desc: String) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)) {
        Column(Modifier.padding(12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(desc, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp)
        }
    }
}

@Composable
fun LegalDialog(title: String, text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(Modifier.height(380.dp).verticalScroll(rememberScrollState())) { Text(text, fontSize = 12.sp, lineHeight = 18.sp) } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("我知道了") } }
    )
}

object LegalTexts {
    val userAgreement = """
        汇流 Flowget 用户协议（摘要）
        1. 本应用为纯本地下载工具，不提供任何资源内容、索引或云存储服务。
        2. 用户应确保其下载行为符合所在地区法律法规，仅下载本人所有或已获得授权的公开内容，不得用于侵犯著作权、传播违法信息等用途。
        3. 本应用不破解 DRM、站点加密、付费墙、账号鉴权与网盘提取码，不绕过任何官方访问控制与限速机制。
        4. BT/P2P 功能会进行上传分享，用户应了解 P2P 网络行为并自行承担相应责任。
        5. 第三方搜索源由用户自行添加与配置，应用不预装、不推荐任何资源站点；用户应遵守目标站点条款。
        6. 私密空间密码由用户自行保管，忘记密码将无法恢复加密文件。
        7. 本应用按现状提供，不对下载内容的合法性、完整性与可用性作保证。
    """.trimIndent()

    val privacyPolicy = """
        汇流 Flowget 隐私政策（摘要）
        一、收集的数据
        本应用为纯本地应用，不注册账号、不收集 IMEI/IMSI/MAC/AndroidID 等设备标识用于追踪，不集成广告 SDK 与行为追踪 SDK。下载任务、配置、搜索历史、浏览器历史、播放记录等仅保存在本机。
        二、权限用途
        • 网络/网络状态：下载、嗅探、BT 连接；区分 Wi-Fi/移动网络执行策略。
        • 通知：显示下载进度、完成/失败与录制状态。
        • 存储/媒体读取：保存与打开下载文件、解压、私密空间迁移。
        • 麦克风：仅在你主动使用「录制兜底」时采集音频。
        • 生物识别：仅用于私密空间本地验证，不上传生物特征。
        • 悬浮窗/安装未知应用：仅在你主动使用对应功能时使用。
        三、上传范围
        下载链接、Cookie 仅发送至对应下载目标站点；以图搜源默认仅本地特征比对，只有你开启「允许上传到检索服务」并配置接口后才会向该地址上传图片。浏览器 Cookie 不会向第三方泄露。
        四、缓存与删除
        可在设置中一键清除缓存、Cookie、历史、日志、搜源缓存；卸载应用将删除本机全部本地数据。私密空间密钥由 Android Keystore 保护。
        五、联系方式
        侵权投诉与反馈请通过应用内「设置 → 反馈与侵权举报」提交。
    """.trimIndent()

    val p2pNotice = """
        P2P 上传行为说明
        1. BT/磁力下载基于 BitTorrent 协议，下载过程中及完成后可能向其他对等节点上传已下载的数据分片。
        2. 可在「设置 → BT 设置」中配置做种开关、上传限速、做种时长与分享率上限，并在任务详情中随时停止做种。
        3. 默认仅在你可控的设置下开启做种；开启「仅在充电 + Wi-Fi 做种」可降低移动网络流量与耗电。
        4. 本应用不内置任何资源站点，也不对通过 P2P 获取的内容合法性作保证。请仅下载你有权获取的公开内容。
    """.trimIndent()

    val reportText = """
        侵权举报与反馈
        如您认为通过本应用访问的某些来源侵犯了您的合法权益，请提供：
        1. 权利证明与身份说明；
        2. 涉及的具体链接/来源及侵权说明；
        3. 你的联系方式。
        本应用不运营任何索引源或存储服务，将根据有效通知配合处理相关功能与内置配置。
        本应用不预装任何第三方资源站点；搜索源由用户自行配置并可在「源管理」中移除。
    """.trimIndent()
}
