package com.jetprint.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * 主题：取打印行业常见的深蓝作为主色，界面保持浅底、高对比，方便在现场（光线差）操作。
 * 只用 Material3 的 colorScheme，不自定义组件样式，避免后续升级 Compose 时踩坑。
 */
private val JetPrintColors = lightColorScheme(
    primary = Color(0xFF1F4E79),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD7E4F3),
    onPrimaryContainer = Color(0xFF0B2440),
    secondary = Color(0xFF3F6FA8),
    background = Color(0xFFF7F9FC),
    surface = Color(0xFFFFFFFF),
    error = Color(0xFFB3261E)
)

@Composable
fun JetPrintTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = JetPrintColors, content = content)
}
