package com.circuitlab.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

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
    // 容器层级同深夜词典色板：弹窗/菜单/卡片底不引入新色相
    surfaceContainerLowest = Tokens.Colors.Background,
    surfaceContainerLow = Tokens.Colors.Surface,
    surfaceContainer = Tokens.Colors.Surface,
    surfaceContainerHigh = Tokens.Colors.SurfaceVariant,
    surfaceContainerHighest = Tokens.Colors.SurfaceVariant,
    surfaceBright = Tokens.Colors.SurfaceVariant,
    surfaceDim = Tokens.Colors.Background,
    outlineVariant = Tokens.Colors.Outline,
    error = Tokens.Colors.Danger
)

// 字号阶梯全部 ≥12sp（Tokens.Type 下限），Material 槽位逐一映射，
// 页面用 MaterialTheme.typography 即可，不再手写 sp。
private val typography = Typography(
    displaySmall = Tokens.Type.headline,
    headlineLarge = Tokens.Type.headline,
    headlineMedium = Tokens.Type.headline,
    headlineSmall = Tokens.Type.titleLarge,
    titleLarge = Tokens.Type.titleLarge,
    titleMedium = Tokens.Type.title,
    titleSmall = Tokens.Type.title,
    bodyLarge = Tokens.Type.bodyLarge,
    bodyMedium = Tokens.Type.body,
    bodySmall = Tokens.Type.bodySmall,
    labelLarge = Tokens.Type.body,
    labelMedium = Tokens.Type.caption,
    labelSmall = Tokens.Type.caption
)

/**
 * FlClash / Material You 圆润形状全档：按钮/输入框/芯片/菜单/弹窗
 * 等 Material 组件默认形状统一走此档（16/20/24/28/32），
 * 不再是 Material 默认的小圆角。胶囊类组件自身用全圆，不受影响。
 */
private val shapes = Shapes(
    extraSmall = RoundedCornerShape(Tokens.Radius.sm),
    small = RoundedCornerShape(20.dp),
    medium = RoundedCornerShape(Tokens.Radius.md),
    large = RoundedCornerShape(Tokens.Radius.lg),
    extraLarge = RoundedCornerShape(Tokens.Radius.xl)
)

@Composable
fun CircuitLabTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = content)
}
