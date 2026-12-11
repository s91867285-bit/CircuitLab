package com.circuitlab.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.app.common.CrashLog
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.GlassBottomBar
import com.circuitlab.app.ui.glass.GlassSlider
import com.circuitlab.app.ui.glass.Settings
import com.circuitlab.app.ui.glass.ThemeAccent
import com.circuitlab.app.ui.theme.LabColors

/** 设置选项动作统一防崩：单选项异常只记录，不带崩设置页。 */
private fun safeSettingsAction(block: () -> Unit) {
    runCatching(block).onFailure { Log.e("SettingsScreen", "settings action failed", it) }
}

/**
 * 设置体系移植自英语助手：主页两个入口卡 -> 二级页（应用外观 / 玻璃效果），
 * 二级页顶部常驻预览（约 35% 高，不随滚动消失）+ 下方滚动调整区；
 * 进出动画右滑入/左滑出 + 淡入淡出（入场 300ms / 退场 240ms，
 * FastOutSlowIn，与 MainActivity 底部五页/记录页动画统一曲线时长）。
 * 全部参数走移植的 AppSettings（SharedPreferences + StateFlow），玻璃控件实时订阅。
 */
@Composable
fun SettingsScreen() {
    var page by remember { mutableIntStateOf(0) } // 0 主页 1 应用外观 2 玻璃效果
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            // 与主页面动画统一：入场 300ms / 退场 240ms / FastOutSlowIn
            val enter = tween<Float>(300, easing = FastOutSlowInEasing)
            val exit = tween<Float>(240, easing = FastOutSlowInEasing)
            val enterOffset = tween<IntOffset>(300, easing = FastOutSlowInEasing)
            val exitOffset = tween<IntOffset>(240, easing = FastOutSlowInEasing)
            if (targetState > initialState) {
                (slideInHorizontally(enterOffset) { it / 4 } + fadeIn(enter)) togetherWith
                    (slideOutHorizontally(exitOffset) { -it / 6 } + fadeOut(exit))
            } else {
                (slideInHorizontally(enterOffset) { -it / 6 } + fadeIn(enter)) togetherWith
                    (slideOutHorizontally(exitOffset) { it / 4 } + fadeOut(exit))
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
        CrashLogCard()
        GlassCard(Modifier.fillMaxWidth()) {
            Column {
                Text("关于", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text("电路实验室 V3 · 初中物理电路分析助手", style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
                TextButton(onClick = { safeSettingsAction { AppSettings.resetAll() } }) { Text("恢复全部默认", color = LabColors.Danger) }
            }
        }
    }
}

/**
 * 崩溃日志卡（V3）：查看（可滚动/可选中文本）/ 复制到剪贴板 / 清空，
 * 数据走 [CrashLog]（read 只读尾部上限文本，不卡 UI）；无日志显示暂无。
 * 全部动作 safeSettingsAction 防崩，日志读写本身亦不抛异常。
 */
@Composable
private fun CrashLogCard() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val hasLog = remember(refresh) {
        runCatching { CrashLog.hasLog(context) }.getOrDefault(false)
    }
    var expanded by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    GlassCard(Modifier.fillMaxWidth()) {
        Column {
            Text("崩溃日志", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                if (hasLog) "检测到异常日志，可查看或复制回传排查闪退" else "暂无崩溃日志",
                style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    enabled = hasLog,
                    onClick = {
                        safeSettingsAction {
                            if (expanded) {
                                expanded = false
                            } else {
                                logText = CrashLog.read(context)
                                expanded = true
                                status = if (logText.isBlank()) "暂无崩溃日志" else null
                            }
                        }
                    }
                ) { Text(if (expanded) "收起" else "查看") }
                TextButton(
                    enabled = hasLog,
                    onClick = {
                        safeSettingsAction {
                            val text = CrashLog.read(context)
                            if (text.isBlank()) {
                                status = "暂无崩溃日志"
                            } else {
                                val clipboard = context.getSystemService(
                                    Context.CLIPBOARD_SERVICE
                                ) as? ClipboardManager
                                if (clipboard == null) {
                                    status = "复制失败：剪贴板不可用"
                                } else {
                                    clipboard.setPrimaryClip(
                                        ClipData.newPlainText("电路实验室崩溃日志", text)
                                    )
                                    status = "已复制到剪贴板"
                                }
                            }
                        }
                    }
                ) { Text("复制") }
                TextButton(
                    enabled = hasLog,
                    onClick = {
                        safeSettingsAction {
                            CrashLog.clear(context)
                            logText = ""
                            expanded = false
                            status = "已清空"
                            refresh++
                        }
                    }
                ) { Text("清空", color = LabColors.Danger) }
            }
            status?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
            }
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier.fillMaxWidth().height(280.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(LabColors.SurfaceVariant)
                        .padding(10.dp)
                ) {
                    SelectionContainer {
                        Text(
                            logText.ifBlank { "暂无崩溃日志" },
                            modifier = Modifier.fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = LabColors.TextSecondary
                        )
                    }
                }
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
                            .clickable { safeSettingsAction { AppSettings.update { it.copy(accentColor = preset.color) } } }
                    )
                }
            }
        }
        SectionTitle("配色方案", "一键应用主色 + 辅色")
        ThemeAccent.COLOR_SCHEMES.forEach { scheme ->
            GlassCard(Modifier.fillMaxWidth(), onClick = {
                safeSettingsAction {
                    AppSettings.update {
                        it.copy(accentColor = scheme.appAccent, overlayAccentColor = scheme.overlayAccent, overlayFollowApp = false)
                    }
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
                safeSettingsAction {
                    val c = AndroidColor.HSVToColor(floatArrayOf(hue, 0.72f, 0.96f))
                    AppSettings.update { it.copy(accentColor = c) }
                }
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
                            .clickable { safeSettingsAction { AppSettings.update { it.copy(glassMode = i) } } }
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
            TextButton(onClick = { safeSettingsAction { AppSettings.resetGlass() } }) { Text("恢复玻璃默认", color = LabColors.Danger) }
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
            GlassSlider(value, range, { v -> safeSettingsAction { onChange(v) } }, Modifier.fillMaxWidth().height(42.dp))
        }
    }
}
