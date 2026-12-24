package com.flowget.app.feature.task

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.core.common.Formatters
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.MainViewModel
import kotlinx.coroutines.launch

@Composable
fun TorrentPreviewDialog(vm: MainViewModel, import: MainViewModel.TorrentImport, onDismiss: () -> Unit, onAdded: () -> Unit) {
    val preview = import.preview
    val scope = rememberCoroutineScope()
    val selections = remember { mutableStateMapOf<Int, Pair<Boolean, Int>>() }
    preview.files.forEach { f -> selections[f.index] = true to 2 }
    var seq by remember { mutableStateOf(vm.settings.value.btSequentialDefault) }
    var dir by remember { mutableStateOf(vm.settings.value.downloadDir) }
    var tags by remember { mutableStateOf("") }
    val selectedCount = selections.values.count { it.first }
    val selectedSize = preview.files.filter { selections[it.index]?.first == true }.sumOf { it.size }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("BT 种子预览", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(preview.name, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                Text("总大小 ${Formatters.bytes(preview.totalSize)} · ${preview.files.size} 个文件 · InfoHash ${preview.infoHash.take(16)}…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (preview.trackers.isNotEmpty()) Text("Tracker ${preview.trackers.size} 个 · 健康度：添加后连接 Tracker/DHT 统计", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                InfoBanner("未勾选的文件不会占用存储；可设置文件优先级（低/普通/高），支持顺序下载用于边下边播预览。")
                Spacer(Modifier.height(8.dp))
                preview.files.forEach { f ->
                    val sel = selections[f.index] ?: (true to 2)
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = sel.first, onCheckedChange = { checked -> selections[f.index] = checked to sel.second })
                        Column(Modifier.weight(1f)) {
                            Text(f.path, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Formatters.bytes(f.size), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = {
                            val order = listOf(2, 1, 3)
                            val next = order[(order.indexOf(sel.second).coerceAtLeast(0) + 1) % order.size]
                            selections[f.index] = sel.first to next
                        }) { Text(priorityLabel(sel.second), fontSize = 11.sp) }
                    }
                    Divider()
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = seq, onCheckedChange = { seq = it })
                    Text("顺序下载（头部分片优先，可边下边播）", fontSize = 12.sp)
                }
                OutlinedTextField(value = dir, onValueChange = { dir = it }, label = { Text("存储目录（留空默认）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("标签") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(6.dp))
                Text("已选择 $selectedCount 个文件，共 ${Formatters.bytes(selectedSize)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = {
            Button(onClick = {
                val selMap = selections.mapValues { it.value }
                vm.addTorrentImport(import, selMap, seq, dir.trim().ifBlank { null }, tags.trim().ifBlank { null }) { id ->
                    if (id != null) { onDismiss(); onAdded() }
                }
            }, enabled = selectedCount > 0) { Text("开始下载") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

private fun priorityLabel(p: Int): String = when (p) { 1 -> "低优先级"; 3 -> "高优先级"; else -> "普通优先级" }
