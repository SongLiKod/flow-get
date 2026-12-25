package com.flowget.app.feature.settings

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.feature.common.FlowGradientButton
import com.flowget.app.feature.common.FlowLogoBadge
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.common.flowBackdrop
import com.flowget.app.feature.common.flowGlass
import com.flowget.app.ui.theme.FlowTokens
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(vm: MainViewModel, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var agreed by remember { mutableStateOf(false) }
    var showAgreement by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var showP2p by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().flowBackdrop().safeDrawingPadding()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(10.dp))
            FlowLogoBadge(size = 76.dp, shapeRadius = 24.dp)
            Spacer(Modifier.height(16.dp))
            Text("汇流 Flowget", fontSize = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "百川汇流，多来源资源汇入统一任务中心",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("找得到", "下得快", "断得续", "看得成").forEach { tag ->
                    val isAccent = tag == "下得快" || tag == "看得成"
                    Text(
                        tag,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isAccent) Color.White else MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .background(
                                if (isAccent) FlowTokens.primaryGradient
                                else Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.10f)
                                    )
                                ),
                                RoundedCornerShape(999.dp)
                            )
                            .padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Column(
                Modifier.fillMaxWidth().flowGlass(radius = 24.dp, alpha = 0.86f).padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                OnboardFeature(Icons.Default.Download, "直链 · BT · 磁力", "多线程分段、断点续传、顺序预览与做种控制", FlowTokens.Blue)
                OnboardFeature(Icons.Default.Public, "浏览器 · 嗅探", "HLS / DASH 清晰度选择、分片合并与边播", FlowTokens.Cyan)
                OnboardFeature(Icons.Default.Search, "搜索 · 搜源", "全网聚合检索、以图搜源与片段溯源", FlowTokens.Violet)
                OnboardFeature(Icons.Default.Lock, "文件 · 私密空间", "解压校验、加密空间、媒体库与统一任务", FlowTokens.Amber)
            }
            Spacer(Modifier.height(14.dp))
            InfoBanner("仅下载本人所有或已获授权的公开内容；不破解 DRM、付费墙、登录鉴权与网盘提取码。", warning = true)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().flowGlass(radius = 18.dp, alpha = 0.9f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = agreed, onCheckedChange = { agreed = it })
                    Text("我已阅读并同意以下文件：", fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    TextButton(onClick = { showAgreement = true }) { Text("《用户协议》", fontSize = 12.sp) }
                    TextButton(onClick = { showPrivacy = true }) { Text("《隐私政策》", fontSize = 12.sp) }
                    TextButton(onClick = { showP2p = true }) { Text("《P2P 说明》", fontSize = 12.sp) }
                }
            }
            Spacer(Modifier.height(12.dp))
            FlowGradientButton(
                text = "同意并开始使用",
                modifier = Modifier.fillMaxWidth(),
                enabled = agreed,
                height = 54.dp,
                onClick = {
                    scope.launch {
                        vm.settingsRepo.update { it.copy(onboardingDone = true, privacyAccepted = true) }
                    }
                    onDone()
                }
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "纯本地应用 · 无账号 · 无广告 · 无第三方追踪 SDK",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
    if (showAgreement) LegalDialog("用户协议", LegalTexts.userAgreement) { showAgreement = false }
    if (showPrivacy) LegalDialog("隐私政策", LegalTexts.privacyPolicy) { showPrivacy = false }
    if (showP2p) LegalDialog("P2P 上传行为说明", LegalTexts.p2pNotice) { showP2p = false }
}

@Composable
private fun OnboardFeature(icon: ImageVector, title: String, desc: String, tint: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(36.dp)
                .background(
                    Brush.verticalGradient(listOf(tint, tint.copy(alpha = 0.68f))),
                    RoundedCornerShape(11.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(desc, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp)
        }
    }
}

@Composable
fun LegalDialog(title: String, text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(26.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            Column(Modifier.height(380.dp).verticalScroll(rememberScrollState())) {
                Text(text, fontSize = 12.5.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("我知道了", fontWeight = FontWeight.SemiBold) } }
    )
}

object LegalTexts {
    val userAgreement = """
        汇流 Flowget 用户协议（摘要）
        1. 本应用为纯本地下载工具，不提供任何资源内容、索引或云存储服务。
        2. 用户应确保其下载行为符合所在地区法律法规，仅下载本人所有或已获得授权的公开内容，不得用于侵犯著作权、传播违法信息等用途。
        3. 本应用不破解 DRM、站点加密、付费墙、账号鉴权与网盘提取码，不绕过任何官方访问控制与限速机制。
        4. BT/P2P 功能会进行上传分享，用户应了解 P2P 网络行为并自行承担相应责任。
        5. 内置公开搜索/公开索引通道可在「源管理」中关闭；第三方搜索源由用户自行添加与配置，用户应遵守目标站点条款并自行承担使用责任。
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
        4. 本应用不内置需登录的私有资源站点；公开搜索/索引通道可在「源管理」关闭，也不对通过 P2P 获取的内容合法性作保证。请仅下载你有权获取的公开内容。
    """.trimIndent()

    val reportText = """
        侵权举报与反馈
        如您认为通过本应用访问的某些来源侵犯了您的合法权益，请提供：
        1. 权利证明与身份说明；
        2. 涉及的具体链接/来源及侵权说明；
        3. 你的联系方式。
        本应用不运营任何索引源或存储服务，将根据有效通知配合处理相关功能与内置配置。
        内置公开搜索/公开索引通道可在「源管理」中按需关闭；自定义搜索源由用户自行配置并可随时移除。
    """.trimIndent()
}
