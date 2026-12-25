package com.flowget.app.feature.common

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

/** 顶部快捷主题切换：在浅色/深色之间一键切换，并持久化到设置。 */
@Composable
fun ThemeQuickToggle(vm: MainViewModel, modifier: Modifier = Modifier) {
    val settings by vm.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val dark = when (settings.theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    IconButton(
        onClick = {
            scope.launch {
                vm.settingsRepo.update { it.copy(theme = if (dark) "light" else "dark") }
            }
        },
        modifier = modifier
    ) {
        Icon(
            if (dark) Icons.Default.LightMode else Icons.Default.DarkMode,
            contentDescription = if (dark) "切换浅色主题" else "切换深色主题",
            tint = MaterialTheme.colorScheme.primary
        )
    }
}
