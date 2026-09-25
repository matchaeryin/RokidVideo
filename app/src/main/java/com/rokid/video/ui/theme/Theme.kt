package com.rokid.video.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

// 眼镜单绿屏：仅 NeonGreen + PitchBlack，其余颜色用 NeonGreen 派生
private val VideoColors = darkColorScheme(
    primary = NeonGreen,
    onPrimary = PitchBlack,
    error = NeonGreen,           // 单绿屏无红色，错误态用闪烁/文字区分
    background = PitchBlack,
    surface = PitchBlack,
    onSurface = NeonGreen,
    onBackground = NeonGreen,
)

@Composable
fun VideoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = VideoColors, content = content)
}