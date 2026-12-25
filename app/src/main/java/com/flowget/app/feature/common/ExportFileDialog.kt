package com.flowget.app.feature.common

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.Formatters
import com.flowget.app.core.file.ExportProgress
import com.flowget.app.core.file.FileExporter
import com.flowget.app.core.file.FileOpener
import com.flowget.app.ui.theme.IosPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 导出弹层：将应用私有目录中的文件/文件夹导出到系统公共下载目录或用户通过系统文件选择器指定的外部目录。
 */
@Composable
fun ExportFileDialog(
    file: File,
    onDismiss: () -> Unit,
    onExported: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var progressText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun startExport(block: suspend (suspend (ExportProgress) -> Unit) -> FlowResult<String>) {
        if (busy) return
        busy = true
        error = null
        progress = 0f
        progressText = ""
        scope.launch {
            val res = try {
                block { p ->
                    withContext(Dispatchers.Main) {
                        progress = if (p.totalBytes > 0) (p.doneBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f) else 0f
                        progressText = if (p.totalBytes > 0) {
                            "${Formatters.bytes(p.doneBytes)} / ${Formatters.bytes(p.totalBytes)}"
                        } else Formatters.bytes(p.doneBytes)
                    }
                }
            } catch (t: Throwable) {
                FlowResult.Failure(com.flowget.app.core.common.ErrorCode.FM_IO_ERROR, t.message ?: "导出失败")
            }
            busy = false
            when (res) {
                is FlowResult.Success -> {
                    onExported(res.data)
                    onDismiss()
                }
                is FlowResult.Failure -> error = res.detail ?: res.code.title
                else -> { }
            }
        }
    }

    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            startExport { onProgress -> FileExporter.exportToTree(context, file, uri, onProgress) }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(26.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("导出到外部目录", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(file.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text(
                    if (file.isDirectory) "文件夹 · 将递归导出其中全部文件"
                    else "${Formatters.bytes(file.length())} · ${FileOpener.mimeFromName(file.name)}",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                if (busy) {
                    ProgressLine((progress * 1000).toLong(), 1000)
                    Spacer(Modifier.height(8.dp))
                    Text("正在导出… $progressText", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    ExportOptionRow(
                        title = "系统下载目录",
                        subtitle = "保存到公共 Downloads/Flowget，其他应用可见",
                        icon = Icons.Default.Download,
                        tint = IosPalette.Blue,
                        onClick = {
                            startExport { onProgress -> FileExporter.exportToPublicDownloads(context, file, onProgress) }
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    ExportOptionRow(
                        title = "选择外部文件夹…",
                        subtitle = "通过系统文件选择器导出到 SD 卡或其他目录",
                        icon = Icons.Default.FolderOpen,
                        tint = IosPalette.Teal,
                        onClick = {
                            try { treeLauncher.launch(null) } catch (t: Throwable) {
                                error = "无法打开目录选择器：${t.message}"
                            }
                        }
                    )
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        Spacer(Modifier.height(8.dp))
                        Text("Android 8/9 写入公共下载目录需要系统存储权限；无权限时请使用“选择外部文件夹”。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                error?.let {
                    Spacer(Modifier.height(10.dp))
                    InfoBanner("导出失败：$it", warning = true)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("关闭") }
        }
    )
}

@Composable
private fun ExportOptionRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            IosIconBadge(icon, tint, size = 34.dp)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 15.sp)
            }
        }
    }
}
