package com.circuitlab.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 深色科技感实验室风：深墨蓝底 + 青绿/冰蓝/黄铜点缀，文字辨识优先，玻璃只做卡片层。 */
object LabColors {
    val Background = Color(0xFF0A0F1E)
    val Surface = Color(0xFF131A2C)
    val SurfaceVariant = Color(0xFF1A2238)
    val Outline = Color(0xFF2A3550)
    val Primary = Color(0xFF4FD1A1)      // 电流青绿
    val Secondary = Color(0xFF9CC3FF)    // 冰蓝
    val Accent = Color(0xFFF5B94C)       // 黄铜（灯泡/强调）
    val Danger = Color(0xFFFF7A7A)
    val TextPrimary = Color(0xFFEEF1F8)
    val TextSecondary = Color(0xFFA3ADC4)
    val TextTertiary = Color(0xFF7B86A0)
}

private val scheme = darkColorScheme(
    primary = LabColors.Primary,
    secondary = LabColors.Secondary,
    tertiary = LabColors.Accent,
    background = LabColors.Background,
    surface = LabColors.Surface,
    surfaceVariant = LabColors.SurfaceVariant,
    outline = LabColors.Outline,
    onBackground = LabColors.TextPrimary,
    onSurface = LabColors.TextPrimary,
    onSurfaceVariant = LabColors.TextSecondary,
    error = LabColors.Danger
)

private val typography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun CircuitLabTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
