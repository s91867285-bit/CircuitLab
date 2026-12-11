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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.app.ai.AIConfig
import com.circuitlab.app.ai.AIConfigStore
import com.circuitlab.app.common.CrashLog
import com.circuitlab.app.ui.aisettings.AiSettingsScreen
import com.circuitlab.app.ui.common.EntryRow
import com.circuitlab.app.ui.common.ExpandableSection
import com.circuitlab.app.ui.theme.LabTextFormat
import com.circuitlab.app.ui.theme.Tokens
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.ScrollHighRefresh
import com.circuitlab.app.ui.common.rememberAccentColor
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.GlassBottomBar
import com.circuitlab.app.ui.glass.GlassSlider
import com.circuitlab.app.ui.glass.PerfGuard
import com.circuitlab.app.ui.glass.ThemeAccent
import com.circuitlab.app.ui.theme.LabColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
fun SettingsScreen(
    visible: Boolean = true,
    // 「我的·学习」入口：参数为记录页 Tab（0 历史 / 1 收藏 / 2 学习记录）；
    // 未接线时学习区块只显示说明，不渲染点了没反应的假入口。
    onOpenRecords: ((Int) -> Unit)? = null,
    // 「我的·AI」打开完整 AI 设置；未接线时在本页内以二级页打开（功能不丢）。
    onOpenAiSettings: (() -> Unit)? = null
) {
    var page by remember { mutableIntStateOf(0) } // 0 我的 1 应用外观 2 玻璃效果 3 AI 设置
    // 二级页侧滑/系统返回回一级，不退出 App；一级时不拦截（交给全局）。
    // 与 MainActivity 全局拦截的关系：本 handler 仅二级页 enabled，
    // 且注册晚于根部，按 dispatcher LIFO 优先；A 路全局应只管一级页。
    BackHandler(enabled = visible && page != 0) { page = 0 } // 保活隐藏时不拦截返回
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
            3 -> AiSettingsScreen(onBack = { page = 0 })
            else -> SettingsHome(
                onOpen = { page = it },
                onOpenRecords = onOpenRecords,
                onOpenAiSettings = onOpenAiSettings
            )
        }
    }
}

/**
 * 「我的」主页四区块：学习 / AI（默认折叠）/ 外观与玻璃（原有保留）/
 * 关于与数据。AI 折叠头直接显示服务商·模型·掩码 Key 状态，
 * 展开后进入完整 AI 设置（二级页或上层回调）；高级项在 AI 页内再折叠。
 */
@Composable
private fun SettingsHome(
    onOpen: (Int) -> Unit,
    onOpenRecords: ((Int) -> Unit)? = null,
    onOpenAiSettings: (() -> Unit)? = null
) {
    val accent = rememberAccentColor()
    val scrollState = rememberScrollState()
    ScrollHighRefresh { scrollState.isScrollInProgress }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(scrollState)
            .padding(horizontal = Tokens.Spacing.page, vertical = Tokens.Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.lg)
    ) {
        SectionTitle("我的", "学习、AI、外观与数据", accent = accent)

        // 区块一：学习
        SectionTitle("学习", accent = accent)
        if (onOpenRecords != null) {
            EntryRow("历史题目", "查看分析过的题", accent) { onOpenRecords(0) }
            EntryRow("错题收藏", "收藏的重点题", accent) { onOpenRecords(1) }
            EntryRow("学习记录", "知识点掌握与练习进度", accent) { onOpenRecords(2) }
        } else {
            GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
                Text(
                    "历史题目、错题收藏与学习记录可从首页「我的学习」进入。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary,
                    maxLines = 2
                )
            }
        }

        // 区块二：AI（默认折叠，掩码显示 Key）
        SectionTitle("AI", accent = accent)
        AiSummarySection(accent = accent, onOpenAiSettings = {
            if (onOpenAiSettings != null) safeSettingsAction { onOpenAiSettings() }
            else onOpen(3)
        })

        // 区块三：外观与玻璃（现有 28 主题/玻璃体系原样保留）
        SectionTitle("外观与玻璃", accent = accent)
        EntryRow("应用外观", "主题色 28 预设 · 配色方案 · 自定义色相", accent) { onOpen(1) }
        EntryRow("玻璃效果", "档位 · 折射 · 模糊 · 色散 · 弹簧 · 惯性", accent) { onOpen(2) }

        // 区块四：关于与数据
        SectionTitle("关于与数据", accent = accent)
        CrashLogCard()
        GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
            Column {
                Text("关于", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(Tokens.Spacing.xs))
                Text(
                    "电路实验室 V5 · 初中物理电路分析助手",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary,
                    maxLines = 2
                )
                TextButton(
                    onClick = { safeSettingsAction { AppSettings.resetAll() } },
                    modifier = Modifier.heightIn(min = Tokens.Touch.min)
                ) { Text("恢复全部默认", color = LabColors.Danger) }
            }
        }
        Spacer(Modifier.height(Tokens.Spacing.sm))
    }
}

/**
 * AI 摘要折叠区：默认折叠；折叠头显示启用状态、服务商/模型与掩码 Key
 * （只露首尾，见 LabTextFormat.maskSecret），展开后可进入完整设置。
 * 配置异步加载（加密存储），未加载完显示读取中，不阻塞「我的」页。
 */
@Composable
private fun AiSummarySection(accent: Color, onOpenAiSettings: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AIConfigStore(context) }
    var config by remember { mutableStateOf(store.peekCached()) }
    LaunchedEffect(store) {
        if (config == null) {
            config = runCatching { store.loadAsync() }.getOrDefault(AIConfig())
        }
    }
    var expanded by remember { mutableStateOf(false) } // AI 默认折叠
    val cfg = config
    val summary = when {
        cfg == null -> "正在读取本机加密配置…"
        cfg.apiKey.isBlank() -> "未配置 Key · ${cfg.provider.displayName} / ${cfg.model.ifBlank { "未填写模型" }}"
        else -> (if (cfg.enabled) "已启用" else "未启用") +
            " · ${cfg.provider.displayName} / ${cfg.model.ifBlank { "未填写模型" }}" +
            " · Key ${LabTextFormat.maskSecret(cfg.apiKey)}"
    }
    ExpandableSection(
        title = "AI 设置",
        summary = summary,
        expanded = expanded,
        onToggle = { expanded = !expanded },
        accent = accent
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.sm)) {
            if (cfg != null) {
                Text(
                    "服务商：${cfg.provider.displayName}",
                    style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary
                )
                Text(
                    "模型：${cfg.model.ifBlank { "未填写" }}",
                    style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary
                )
                Text(
                    "API Key：${LabTextFormat.maskSecret(cfg.apiKey)}（只存本机加密存储）",
                    style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary
                )
            }
            Text(
                "高级项（Base URL、超时、温度等）在 AI 设置页内折叠，默认不展开。",
                style = MaterialTheme.typography.bodySmall, color = LabColors.TextTertiary,
                maxLines = 2
            )
            TextButton(
                onClick = { safeSettingsAction(onOpenAiSettings) },
                modifier = Modifier.heightIn(min = Tokens.Touch.comfortable)
            ) { Text("打开 AI 设置 ›", color = accent, style = MaterialTheme.typography.titleMedium) }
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
    val accent = rememberAccentColor()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    // 文件 stat/读/删全部 IO：原在组合期与点击回调主线程同步做
    var hasLog by remember { mutableStateOf(false) }
    LaunchedEffect(refresh) {
        hasLog = withContext(Dispatchers.IO) {
            runCatching { CrashLog.hasLog(context) }.getOrDefault(false)
        }
    }
    var expanded by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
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
                        if (expanded) {
                            expanded = false
                        } else {
                            scope.launch {
                                val text = withContext(Dispatchers.IO) {
                                    runCatching { CrashLog.read(context) }.getOrDefault("")
                                }
                                logText = text
                                expanded = true
                                status = if (text.isBlank()) "暂无崩溃日志" else null
                            }
                        }
                    }
                ) { Text(if (expanded) "收起" else "查看") }
                TextButton(
                    enabled = hasLog,
                    onClick = {
                        scope.launch {
                            val text = withContext(Dispatchers.IO) {
                                runCatching { CrashLog.read(context) }.getOrDefault("")
                            }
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
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching { CrashLog.clear(context) }
                            }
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
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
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
    val accent = rememberAccentColor()
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 20.dp)) {
        // 顶栏置顶层（zIndex）防常驻预览/玻璃控件溢出绘制与触控遮挡；
        // 返回区 ≥48dp 高、整块可点（原 TextButton 小且贴顶，易被状态栏/预览盖住点不到）
        Row(
            Modifier.fillMaxWidth().zIndex(2f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.heightIn(min = Tokens.Touch.topBar).widthIn(min = 88.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { safeSettingsAction(onBack) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("‹ 返回", color = accent, style = MaterialTheme.typography.titleMedium)
            }
            Text(title, style = MaterialTheme.typography.titleLarge, color = LabColors.TextPrimary)
        }
        // 常驻预览：约 35% 高，固定不滚动
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.35f)) { preview() }
        Spacer(Modifier.height(12.dp))
        val scrollState = rememberScrollState()
        ScrollHighRefresh { scrollState.isScrollInProgress }
        Column(
            Modifier.weight(1f).verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            content()
            Spacer(Modifier.height(90.dp))
        }
    }
}

private val RangeRefraction = 0f..24f
private val RangeEdgeBand = 6f..32f
private val RangeBlur = 0f..20f
private val RangeDispersion = 0f..0.8f
private val RangeTint = 0f..0.30f
private val RangeRim = 0f..2f
private val RangeMagnify = 1f..1.16f
private val RangeStiffness = 120f..700f
private val RangeDamping = 0.35f..1f
private val RangeInertia = 0f..1.5f
private val RangeLensSize = 0.70f..1.80f
private val RangeLensCorner = 0.10f..1f

/**
 * 重组隔离（V4）：预览与参数列表各自订阅设置流、只取自己需要的字段
 * （map+distinctUntilChanged）。拖玻璃参数滑杆时预览包装层不重组、
 * 未变的 GlassParam 行靠稳定 lambda 跳过重组；原实现整页 collect
 * 全量 Settings，每 tick 全页（含 28 色板/12 滑杆）重组。
 * 注：预览内的 GlassBottomBar/GlassSlider 自身仍订阅设置实时渲染，
 * 那是预览本职，不在此隔离范围。
 */
@Composable
private fun AppearancePreview() {
    val accentColor by remember {
        AppSettings.settings.map { it.accentColor }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = AppSettings.current.accentColor)
    val accent = Color(accentColor)
    GlassCard(Modifier.fillMaxSize(), accentBorder = accent) {
        Column(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxSize()) {
            Text("常驻预览", style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.clip(RoundedCornerShape(16.dp)).background(accent)
                    .padding(horizontal = 22.dp, vertical = 12.dp)
            ) { Text("主按钮", color = Color(ThemeAccent.paletteFor(accentColor).onAccent)) }
            Spacer(Modifier.height(12.dp))
            Text("强调色文字示例", color = accent, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            // key(accentColor)：GlassSeekBar onDraw 读 ThemeAccent.current，
            // 但改色无人 invalidate 它；重建 AndroidView 强制按新色重绘填充。
            key(accentColor) {
                GlassSlider(0.6f, 0f..1f, {}, Modifier.fillMaxWidth().height(42.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearancePage(onBack: () -> Unit) {
    val accent = rememberAccentColor()
    SubPageScaffold("应用外观", onBack, preview = { AppearancePreview() }) {
        SectionTitle("主题色", "28 预设，点击即时生效", accent = accent)
        PresetGrid()
        SectionTitle("配色方案", "一键应用主色 + 辅色", accent = accent)
        ThemeAccent.COLOR_SCHEMES.forEach { scheme ->
            GlassCard(Modifier.fillMaxWidth(), accentBorder = accent, onClick = {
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
        SectionTitle("自定义色相", accent = accent)
        HueSlider()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetGrid() {
    val accentColor by remember {
        AppSettings.settings.map { it.accentColor }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = AppSettings.current.accentColor)
    GlassCard(Modifier.fillMaxWidth(), accentBorder = Color(accentColor)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemeAccent.PRESETS.forEach { preset ->
                val selected = accentColor == preset.color
                Box(
                    Modifier.size(Tokens.Touch.min)
                        .clickable { safeSettingsAction { AppSettings.update { it.copy(accentColor = preset.color) } } },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(Color(preset.color))
                            .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else LabColors.Outline, CircleShape)
                    )
                }
            }
        }
    }
}

@Composable
private fun HueSlider() {
    val accentColor by remember {
        AppSettings.settings.map { it.accentColor }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = AppSettings.current.accentColor)
    val hsv = remember(accentColor) { FloatArray(3).also { AndroidColor.colorToHSV(accentColor, it) } }
    val onHue = remember {
        { hue: Float ->
            safeSettingsAction {
                val c = AndroidColor.HSVToColor(floatArrayOf(hue, 0.72f, 0.96f))
                AppSettings.update { it.copy(accentColor = c) }
            }
        }
    }
    GlassCard(Modifier.fillMaxWidth(), accentBorder = Color(accentColor)) {
        // 色相滑杆拖动中自带 invalidate 按新色重绘，不 key 重建（防拇指重置）
        ThrottledSlider(hsv[0], 0f..360f, onHue, recreateOnAccentChange = false)
        Text("色相 ${hsv[0].toInt()}°", style = MaterialTheme.typography.labelMedium, color = LabColors.TextSecondary)
    }
}

@Composable
private fun GlassPreview() {
    val glassMode by remember {
        AppSettings.settings.map { it.glassMode }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = AppSettings.current.glassMode)
    var previewTab by remember { mutableIntStateOf(0) }
    val accent = rememberAccentColor()
    GlassCard(Modifier.fillMaxSize(), accentBorder = accent) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            Text("常驻预览 · 拖动透镜试手感", style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
            Spacer(Modifier.height(14.dp))
            // 改主题色后重建预览胶囊，强制按新 accent 重绘（胶囊内部订阅由 A 路负责）
            key(accent) {
            GlassBottomBar(
                labels = listOf("首页", "实验室", "记录", "设置"),
                selectedIndex = previewTab,
                onSelect = { previewTab = it },
                modifier = Modifier.fillMaxWidth().height(64.dp)
            )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                when (glassMode) { 1 -> "完整档"; 2 -> "简化档"; 3 -> "关闭（兜底）"; else -> "自动档" },
                style = MaterialTheme.typography.labelMedium, color = accent
            )
        }
    }
}

@Composable
private fun GlassPage(onBack: () -> Unit) {
    SubPageScaffold("玻璃效果", onBack, preview = { GlassPreview() }) {
        GlassParamList()
    }
}

@Composable
private fun GlassParamList() {
    val settings by AppSettings.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // 低端/过热/慢帧时在自动档给出降级建议（不擅自改用户设置）
    val suggestSimplify = remember(settings.glassMode) {
        settings.glassMode == 0 && PerfGuard.suggestSimplifiedGlass(context)
    }
    val accent = Color(settings.accentColor)
    SectionTitle("玻璃档位", accent = accent)
    if (suggestSimplify) {
        GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
            Column {
                Text(
                    "检测到设备负载较高（低内存/省电/过热或近期动画慢帧较多），建议切到简化档保持流畅。",
                    style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary
                )
                TextButton(onClick = {
                    safeSettingsAction { AppSettings.update { it.copy(glassMode = 2) } }
                }) { Text("一键切到简化档", color = accent) }
            }
        }
    }
    GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("自动", "完整", "简化", "关闭").forEachIndexed { i, label ->
                val selected = settings.glassMode == i
                Box(
                    Modifier.weight(1f).heightIn(min = Tokens.Touch.min).clip(RoundedCornerShape(14.dp))
                        .background(if (selected) accent else LabColors.SurfaceVariant)
                        .clickable { safeSettingsAction { AppSettings.update { it.copy(glassMode = i) } } }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, color = if (selected) Color(ThemeAccent.paletteFor(settings.accentColor).onAccent) else LabColors.TextPrimary)
                }
            }
        }
    }
    // onChange 全部 remember 稳定化：拖一根滑杆时其余 11 行参数未变，
    // GlassParam 可跳过重组（原每 tick 新 lambda 使整列重组）。
    val onRefraction = remember { { v: Float -> AppSettings.update { it.copy(glassRefractionDp = v) } } }
    val onEdgeBand = remember { { v: Float -> AppSettings.update { it.copy(glassEdgeBandDp = v) } } }
    val onBlur = remember { { v: Float -> AppSettings.update { it.copy(glassBlurDp = v) } } }
    val onDispersion = remember { { v: Float -> AppSettings.update { it.copy(glassDispersionDp = v) } } }
    val onTint = remember { { v: Float -> AppSettings.update { it.copy(glassTintOpacity = v) } } }
    val onRim = remember { { v: Float -> AppSettings.update { it.copy(glassRimStrength = v) } } }
    val onMagnify = remember { { v: Float -> AppSettings.update { it.copy(glassMagnify = v) } } }
    val onStiffness = remember { { v: Float -> AppSettings.update { it.copy(glassSpringStiffness = v) } } }
    val onDamping = remember { { v: Float -> AppSettings.update { it.copy(glassSpringDamping = v) } } }
    val onInertia = remember { { v: Float -> AppSettings.update { it.copy(glassInertia = v) } } }
    val onLensSize = remember { { v: Float -> AppSettings.update { it.copy(glassLensSize = v) } } }
    val onLensCorner = remember { { v: Float -> AppSettings.update { it.copy(glassLensCorner = v) } } }
    GlassParam("折射强度", settings.glassRefractionDp, RangeRefraction, "%.1f dp", accent, onRefraction)
    GlassParam("边缘带宽", settings.glassEdgeBandDp, RangeEdgeBand, "%.1f dp", accent, onEdgeBand)
    GlassParam("背景模糊", settings.glassBlurDp, RangeBlur, "%.1f dp", accent, onBlur)
    GlassParam("色散", settings.glassDispersionDp, RangeDispersion, "%.2f dp", accent, onDispersion)
    GlassParam("色调不透明度", settings.glassTintOpacity, RangeTint, "%.2f", accent, onTint)
    GlassParam("高光边强度", settings.glassRimStrength, RangeRim, "%.2f ×", accent, onRim)
    GlassParam("中心放大", settings.glassMagnify, RangeMagnify, "%.2f ×", accent, onMagnify)
    GlassParam("弹簧刚度", settings.glassSpringStiffness, RangeStiffness, "%.0f", accent, onStiffness)
    GlassParam("弹簧阻尼", settings.glassSpringDamping, RangeDamping, "%.2f", accent, onDamping)
    GlassParam("惯性", settings.glassInertia, RangeInertia, "%.0f%%", accent, onInertia)
    GlassParam("滑块大小", settings.glassLensSize, RangeLensSize, "%.0f%%", accent, onLensSize)
    GlassParam("滑块圆弧度", settings.glassLensCorner, RangeLensCorner, "%.0f%%", accent, onLensCorner)
    GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
        TextButton(onClick = { safeSettingsAction { AppSettings.resetGlass() } }) { Text("恢复玻璃默认", color = LabColors.Danger) }
    }
}

/**
 * 滑杆提交节流：本地 pending 即时显示（拇指不回弹），
 * AppSettings.update（34 字段写 prefs + 全局 StateFlow 发流）
 * 合并到至多约 30 次/秒 + 松手尾随提交最终值。
 * 原实现拖动每 tick 全量写盘+发流，是设置页掉帧主因之一。
 */
@Composable
private fun ThrottledSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onCommit: (Float) -> Unit,
    recreateOnAccentChange: Boolean = true
) {
    val accent = rememberAccentColor()
    var pending by remember { mutableStateOf<Float?>(null) }
    var lastCommitMs by remember { mutableLongStateOf(0L) }
    val shown = pending ?: value
    // 外部值追上 pending 后清掉本地覆盖（恢复默认等外部变更能生效）
    LaunchedEffect(value) { if (pending == value) pending = null }
    // 尾随提交：停拖 48ms 后把最终值落盘并清覆盖
    LaunchedEffect(pending) {
        val v = pending ?: return@LaunchedEffect
        delay(48)
        if (pending == v) {
            if (v != value) safeSettingsAction { onCommit(v) }
            pending = null
        }
    }
    // 改主题色重建滑杆强制按新 accent 重绘填充（SeekBar 无人 invalidate）；
    // 色相滑杆传 false（拖动中自绘，避免拇指重置）。
    key(if (recreateOnAccentChange) accent else Unit) {
    GlassSlider(shown, range, { v ->
        pending = v
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastCommitMs >= 32) {
            lastCommitMs = now
            safeSettingsAction { onCommit(v) }
        }
    }, Modifier.fillMaxWidth().height(42.dp))
    }
}

@Composable
private fun GlassParam(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: String,
    accent: Color,
    onChange: (Float) -> Unit
) {
    // 百分比类参数显示时乘 100（惯性/滑块大小/圆弧度以 % 标注）
    val display = if (format.contains("%%") && value <= 1.81f) value * 100 else value
    GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Text(String.format(format, display), color = accent)
            }
            ThrottledSlider(value, range, onChange)
        }
    }
}
