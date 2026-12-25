package com.flowget.app.feature.files

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowget.app.feature.common.InfoBanner
import com.flowget.app.feature.common.MainViewModel
import com.flowget.app.feature.player.findActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 移入私密空间时的内联解锁/首次设置密码弹窗。
 * 解锁成功后直接回调继续移入，不需要用户先跳到私密空间页面再回来。
 */
@Composable
fun VaultUnlockDialog(
    vm: MainViewModel,
    title: String = "解锁并移入私密空间",
    confirmText: String = "解锁并移入",
    onUnlocked: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val scope = rememberCoroutineScope()
    val auth = remember { vm.container.vaultStore.auth }
    var hasPassword by remember { mutableStateOf(auth.hasPassword()) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
                Spacer(Modifier.size(8.dp))
                Text(if (hasPassword) title else "设置私密空间密码", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (!hasPassword) {
                    InfoBanner("首次使用私密空间，请先设置至少 4 位密码；创建后会继续移入当前文件。")
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; error = null },
                        label = { Text("设置密码（至少 4 位）") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it; error = null },
                        label = { Text("确认密码") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; error = null },
                        label = { Text("输入私密空间密码") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (auth.isLockedOut()) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "失败次数过多，请 ${auth.lockoutRemainingSec()} 秒后再试（失败 ${auth.failedAttemptCount()} 次）",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (auth.biometricAvailable(context)) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                val a = activity
                                if (a == null) { error = "当前界面无法启动生物识别，请使用密码" ; return@OutlinedButton }
                                auth.authenticateBiometric(a, "验证身份移入私密空间") { ok ->
                                    a.runOnUiThread {
                                        if (ok) {
                                            vm.container.vaultStore.unlockAfterBiometric(true)
                                            error = null
                                            onUnlocked()
                                        } else {
                                            error = "生物识别未通过，可使用密码"
                                        }
                                    }
                                }
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("使用指纹 / 面容解锁") }
                    }
                }
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (busy) return@Button
                    if (!hasPassword) {
                        if (password.length < 4) { error = "密码至少 4 位"; return@Button }
                        if (password != confirmPassword) { error = "两次输入的密码不一致"; return@Button }
                        scope.launch {
                            busy = true
                            try {
                                withContext(Dispatchers.Default) { vm.container.vaultStore.setupPassword(password) }
                                error = null
                                onUnlocked()
                            } catch (t: Throwable) {
                                error = "创建私密空间失败：${t.message ?: "未知错误"}"
                            } finally {
                                busy = false
                            }
                        }
                    } else {
                        if (password.isBlank()) { error = "请输入密码"; return@Button }
                        scope.launch {
                            busy = true
                            try {
                                val ok = withContext(Dispatchers.Default) {
                                    vm.container.vaultStore.unlockWithPassword(password)
                                }
                                if (ok) {
                                    error = null
                                    onUnlocked()
                                } else {
                                    error = if (auth.isLockedOut()) "验证失败次数过多，已临时锁定" else "密码错误（连续失败 ${auth.failedAttemptCount()} 次）"
                                }
                            } catch (t: Throwable) {
                                error = "解锁失败：${t.message ?: "未知错误"}"
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
                enabled = !busy,
                shape = RoundedCornerShape(12.dp)
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else if (!hasPassword) Text("创建并继续") else Text(confirmText)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } }
    )
}
