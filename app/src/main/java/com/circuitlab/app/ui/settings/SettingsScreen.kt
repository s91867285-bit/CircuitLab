package com.circuitlab.app.ui.settings

import android.graphics.Color as AndroidColor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.GlassBottomBar
import com.circuitlab.app.ui.glass.GlassSlider
import com.circuitlab.app.ui.glass.Settings
import com.circuitlab.app.ui.glass.ThemeAccent
import com.circuitlab.app.ui.theme.LabColors

/**
 * 设置体系移植自英语助手：主页两个入口卡 -> 二级页（应用外观 / 玻璃效果），
 * 二级页顶部常驻预览（约 35% 高，不随滚动消失）+ 下方滚动调整区；
 * 进出动画右滑入/左滑出 + 淡入淡出（320ms，与英语助手 V8.6 一致）。
 * 全部参数走移植的 AppSettings（SharedPreferences + StateFlow），玻璃控件实时订阅。
 */
@Composable
fun SettingsScreen() {
    var page by remember { mutableIntStateOf(0) } // 0 主页 1 应用外观 2 玻璃效果
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            if (targetState > initialState) {
                (slideInHorizontally(tween(320)) { it / 4 } + fadeIn(tween(320))) togetherWith
                    (slideOutHorizontally(tween(240)) { -it / 6 } + fadeOut(tween(240)))
            } else {
                (slideInHorizontally(tween(320)) { -it / 6 } + fadeIn(tween(320))) togetherWith
                    (slideOutHorizontally(tween(240)) { it / 4 } + fadeOut(tween(240)))
            }
        },
        label = "settingsPages"
    ) { p ->
        when (p) {
            1 -> AppearancePage(onBack = { page = 0 })
            2 -> GlassPage(onBack = { page = 0 })
            else -> SettingsHome(onOpen = { page = it })
        }
    }
}

@Composable
private fun SettingsHome(onOpen: (Int) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle("设置", "应用外观与玻璃效果")
        GlassCard(Modifier.fillMaxWidth(), onClick = { onOpen(1) }) {
            Column {
                Text("应用外观", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text("主题色 28 预设 · 配色方案 · 自定义色相", style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
            }
        }
        GlassCard(Modifier.fillMaxWidth(), onClick = { onOpen(2) }) {
            Column {
                Text("玻璃效果", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text("档位 · 折射 · 模糊 · 色散 · 弹簧 · 惯性 · 滑块大小与圆弧度", style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
            }
        }
        GlassCard(Modifier.fillMaxWidth()) {
            Column {
                Text("关于", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text("电路实验室 V1 · 第一阶段（架构与基础 UI）", style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
                TextButton(onClick = { AppSettings.resetAll() }) { Text("恢复全部默认", color = LabColors.Danger) }
            }
        }
    }
}

@Composable
private fun SubPageScaffold(title: String, onBack: () -> Unit, preview: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ 返回", color = Color(ThemeAccent.current.accent)) }
            Text(title, style = MaterialTheme.typography.titleLarge, color = LabColors.TextPrimary)
        }
        // 常驻预览：约 35% 高，固定不滚动
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.35f)) { preview() }
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            content()
            Spacer(Modifier.height(90.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearancePage(onBack: () -> Unit) {
    val settings by AppSettings.settings.collectAsState()
    val accent = Color(settings.accentColor)
    SubPageScaffold("应用外观", onBack, preview = {
        GlassCard(Modifier.fillMaxSize()) {
            Column(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxSize()) {
                Text("常驻预览", style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(16.dp)).background(accent)
                        .padding(horizontal = 22.dp, vertical = 12.dp)
                ) { Text("主按钮", color = Color(ThemeAccent.current.onAccent)) }
                Spacer(Modifier.height(12.dp))
                Text("强调色文字示例", color = accent, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                GlassSlider(0.6f, 0f..1f, {}, Modifier.fillMaxWidth().height(42.dp))
            }
        }
    }) {
        SectionTitle("主题色", "28 预设，点击即时生效")
        GlassCard(Modifier.fillMaxWidth()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ThemeAccent.PRESETS.forEach { preset ->
                    val selected = settings.accentColor == preset.color
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(Color(preset.color))
                            .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else LabColors.Outline, CircleShape)
                            .clickable { AppSettings.update { it.copy(accentColor = preset.color) } }
                    )
                }
            }
        }
        SectionTitle("配色方案", "一键应用主色 + 辅色")
        ThemeAccent.COLOR_SCHEMES.forEach { scheme ->
            GlassCard(Modifier.fillMaxWidth(), onClick = {
                AppSettings.update {
                    it.copy(accentColor = scheme.appAccent, overlayAccentColor = scheme.overlayAccent, overlayFollowApp = false)
                }
            }) {
                Column {
                    Text(scheme.name, style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        scheme.colors.forEach { c ->
                            Box(Modifier.size(22.dp).clip(CircleShape).background(Color(c)))
                        }
                    }
                }
            }
        }
        SectionTitle("自定义色相")
        GlassCard(Modifier.fillMaxWidth()) {
            val hsv = FloatArray(3)
            AndroidColor.colorToHSV(settings.accentColor, hsv)
            GlassSlider(hsv[0], 0f..360f, { hue ->
                val c = AndroidColor.HSVToColor(floatArrayOf(hue, 0.72f, 0.96f))
                AppSettings.update { it.copy(accentColor = c) }
            }, Modifier.fillMaxWidth().height(42.dp))
            Text("色相 ${hsv[0].toInt()}°", style = MaterialTheme.typography.labelMedium, color = LabColors.TextSecondary)
        }
    }
}

@Composable
private fun GlassPage(onBack: () -> Unit) {
    val settings by AppSettings.settings.collectAsState()
    var previewTab by remember { mutableIntStateOf(0) }
    SubPageScaffold("玻璃效果", onBack, preview = {
        GlassCard(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                Text("常驻预览 · 拖动透镜试手感", style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
                Spacer(Modifier.height(14.dp))
                GlassBottomBar(
                    labels = listOf("首页", "实验室", "记录", "设置"),
                    selectedIndex = previewTab,
                    onSelect = { previewTab = it },
                    modifier = Modifier.fillMaxWidth().height(64.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    when (settings.glassMode) { 1 -> "完整档"; 2 -> "简化档"; 3 -> "关闭（兜底）"; else -> "自动档" },
                    style = MaterialTheme.typography.labelMedium, color = Color(ThemeAccent.current.accent)
                )
            }
        }
    }) {
        SectionTitle("玻璃档位")
        GlassCard(Modifier.fillMaxWidth()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("自动", "完整", "简化", "关闭").forEachIndexed { i, label ->
                    val selected = settings.glassMode == i
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (selected) Color(ThemeAccent.current.accent) else LabColors.SurfaceVariant)
                            .clickable { AppSettings.update { it.copy(glassMode = i) } }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = if (selected) Color(ThemeAccent.current.onAccent) else LabColors.TextPrimary)
                    }
                }
            }
        }
        GlassParam("折射强度", settings.glassRefractionDp, 0f..24f, "%.1f dp") { v -> AppSettings.update { it.copy(glassRefractionDp = v) } }
        GlassParam("边缘带宽", settings.glassEdgeBandDp, 6f..32f, "%.1f dp") { v -> AppSettings.update { it.copy(glassEdgeBandDp = v) } }
        GlassParam("背景模糊", settings.glassBlurDp, 0f..20f, "%.1f dp") { v -> AppSettings.update { it.copy(glassBlurDp = v) } }
        GlassParam("色散", settings.glassDispersionDp, 0f..0.8f, "%.2f dp") { v -> AppSettings.update { it.copy(glassDispersionDp = v) } }
        GlassParam("色调不透明度", settings.glassTintOpacity, 0f..0.30f, "%.2f") { v -> AppSettings.update { it.copy(glassTintOpacity = v) } }
        GlassParam("高光边强度", settings.glassRimStrength, 0f..2f, "%.2f ×") { v -> AppSettings.update { it.copy(glassRimStrength = v) } }
        GlassParam("中心放大", settings.glassMagnify, 1f..1.16f, "%.2f ×") { v -> AppSettings.update { it.copy(glassMagnify = v) } }
        GlassParam("弹簧刚度", settings.glassSpringStiffness, 120f..700f, "%.0f") { v -> AppSettings.update { it.copy(glassSpringStiffness = v) } }
        GlassParam("弹簧阻尼", settings.glassSpringDamping, 0.35f..1f, "%.2f") { v -> AppSettings.update { it.copy(glassSpringDamping = v) } }
        GlassParam("惯性", settings.glassInertia, 0f..1.5f, "%.0f%%") { v -> AppSettings.update { it.copy(glassInertia = v) } }
        GlassParam("滑块大小", settings.glassLensSize, 0.70f..1.80f, "%.0f%%") { v -> AppSettings.update { it.copy(glassLensSize = v) } }
        GlassParam("滑块圆弧度", settings.glassLensCorner, 0.10f..1f, "%.0f%%") { v -> AppSettings.update { it.copy(glassLensCorner = v) } }
        GlassCard(Modifier.fillMaxWidth()) {
            TextButton(onClick = { AppSettings.resetGlass() }) { Text("恢复玻璃默认", color = LabColors.Danger) }
        }
    }
}

@Composable
private fun GlassParam(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: String,
    onChange: (Float) -> Unit
) {
    // 百分比类参数显示时乘 100（惯性/滑块大小/圆弧度以 % 标注）
    val display = if (format.contains("%%") && value <= 1.81f) value * 100 else value
    GlassCard(Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Text(String.format(format, display), color = Color(ThemeAccent.current.accent))
            }
            GlassSlider(value, range, onChange, Modifier.fillMaxWidth().height(42.dp))
        }
    }
}
