package com.circuitlab.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/**
 * 深色科技感实验室风：深墨蓝底 + 青绿/冰蓝/黄铜点缀，文字辨识优先，
 * 玻璃只做卡片层。色值与字号全部取自 [Tokens]（单一来源）；
 * [LabColors] 保留为兼容别名，旧页面（实验室/分析/画布）无需改调用。
 */
object LabColors {
    val Background = Tokens.Colors.Background
    val Surface = Tokens.Colors.Surface
    val SurfaceVariant = Tokens.Colors.SurfaceVariant
    val Outline = Tokens.Colors.Outline
    val Primary = Tokens.Colors.Primary
    val Secondary = Tokens.Colors.Secondary
    val Accent = Tokens.Colors.Accent
    val Danger = Tokens.Colors.Danger
    val TextPrimary = Tokens.Colors.TextPrimary
    val TextSecondary = Tokens.Colors.TextSecondary
    val TextTertiary = Tokens.Colors.TextTertiary
}

private val scheme = darkColorScheme(
    primary = Tokens.Colors.Primary,
    secondary = Tokens.Colors.Secondary,
    tertiary = Tokens.Colors.Accent,
    background = Tokens.Colors.Background,
    surface = Tokens.Colors.Surface,
    surfaceVariant = Tokens.Colors.SurfaceVariant,
    outline = Tokens.Colors.Outline,
    onBackground = Tokens.Colors.TextPrimary,
    onSurface = Tokens.Colors.TextPrimary,
    onSurfaceVariant = Tokens.Colors.TextSecondary,
    error = Tokens.Colors.Danger
)

// 字号阶梯全部 ≥12sp（Tokens.Type 下限），Material 槽位逐一映射，
// 页面用 MaterialTheme.typography 即可，不再手写 sp。
private val typography = Typography(
    headlineMedium = Tokens.Type.headline,
    titleLarge = Tokens.Type.titleLarge,
    titleMedium = Tokens.Type.title,
    bodyLarge = Tokens.Type.bodyLarge,
    bodyMedium = Tokens.Type.body,
    bodySmall = Tokens.Type.bodySmall,
    labelLarge = Tokens.Type.body,
    labelMedium = Tokens.Type.caption,
    labelSmall = Tokens.Type.caption
)

@Composable
fun CircuitLabTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
