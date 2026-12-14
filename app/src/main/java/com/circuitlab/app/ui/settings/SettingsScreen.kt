package com.circuitlab.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.circuitlab.app.ui.glass.components.GlassButton
import com.circuitlab.app.ui.glass.components.liquidPress
import com.circuitlab.app.ui.glass.components.rememberGlassPressFraction
import com.circuitlab.app.ui.glass.components.glassSurface
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.glass.engine.GlassSpringKind
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.app.ai.AIConfig
import com.circuitlab.app.ai.AIConfigStore
import com.circuitlab.app.common.CrashLog
import com.circuitlab.app.ui.aisettings.AiSettingsScreen
import com.circuitlab.app.ui.common.TransitionFrameRateVote
import com.circuitlab.app.ui.common.EntryRow
import com.circuitlab.app.ui.common.ExpandableSection
import com.circuitlab.app.ui.theme.LabTextFormat
import com.circuitlab.app.ui.theme.Tokens
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.LabSwitch
import com.circuitlab.app.ui.common.PageTitle
import com.circuitlab.app.ui.common.ScrollHighRefresh
import com.circuitlab.app.ui.common.rememberAccentColor
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.GlassBottomBar
import com.circuitlab.app.ui.glass.GlassSlider
import com.circuitlab.app.ui.glass.PerfGuard
import com.circuitlab.app.ui.glass.ThemeAccent
import com.circuitlab.app.ui.perf.FrameRateManager
import com.circuitlab.app.ui.perf.FrameRatePolicy
import com.circuitlab.app.ui.perf.toDisplayFps
import com.circuitlab.app.ui.theme.LabColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.circuitlab.app.ui.glass.components.glassSpring
import com.circuitlab.app.ui.glass.components.liquidClickable

/** 设置选项动作统一防崩：单选项异常只记录，不带崩设置页。 */
private fun safeSettingsAction(block: () -> Unit) {
    runCatching(block).onFailure { Log.e("SettingsScreen", "settings action failed", it) }
}

/**
 * 设置体系移植自英语助手：主页两个入口卡 -> 二级页（应用外观 / 玻璃效果），
 * 二级页顶部常驻预览（约 35% 高，不随滚动消失）+ 下方滚动调整区；
 * 进出动画统一二级页弹性转场：弹簧滑入/滑出 + 淡入淡出
 * （进入阻尼 0.78 微过冲、退出 0.86，与实验室/记录二级页同参数；
 * AnimatedContent 中途反向由弹簧速度接管，不跳变）。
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
    var page by remember { mutableIntStateOf(0) } // 0 我的 1 应用外观 2 玻璃效果 3 AI 设置 4 动画与性能 5 知识卡片
    // 二级页侧滑/系统返回回一级，不退出 App；一级时不拦截（交给全局）。
    // 与 MainActivity 全局拦截的关系：本 handler 仅二级页 enabled，
    // 且注册晚于根部，按 dispatcher LIFO 优先；A 路全局应只管一级页。
    BackHandler(enabled = visible && page != 0) { page = 0 } // 保活隐藏时不拦截返回
    TransitionFrameRateVote(page) // AnimatedContent 转场按目标帧率投屏刷票
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            // 统一二级页弹性：进入弹簧微过冲、退出弹簧收得利落；
            // 位移与淡入同弹簧参数，内容随页面错峰感由位移差形成
            val enter = glassSpring<Float>(GlassSpringKind.PAGE_ENTER)
            val exit = glassSpring<Float>(GlassSpringKind.PAGE_EXIT)
            val enterOffset = glassSpring<IntOffset>(GlassSpringKind.PAGE_ENTER)
            val exitOffset = glassSpring<IntOffset>(GlassSpringKind.PAGE_EXIT)
            if (targetState != 0) {
                (slideInHorizontally(enterOffset) { it / 5 } + fadeIn(enter)) togetherWith
                    (slideOutHorizontally(exitOffset) { -it / 8 } + fadeOut(exit))
            } else {
                (slideInHorizontally(enterOffset) { -it / 8 } + fadeIn(enter)) togetherWith
                    (slideOutHorizontally(exitOffset) { it / 5 } + fadeOut(exit))
            }
        },
        label = "settingsPages"
    ) { p ->
        when (p) {
            1 -> AppearancePage(onBack = { page = 0 })
            2 -> GlassPage(onBack = { page = 0 })
            3 -> AiSettingsScreen(onBack = { page = 0 })
            4 -> AnimationPerformancePage(onBack = { page = 0 }, visible = visible)
            5 -> KnowledgeCardsPage(onBack = { page = 0 })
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
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.card)
    ) {
        PageTitle("我的", "学习、AI、外观与数据")

        // 区块一：学习
        SectionTitle("学习", accent = accent)
        if (onOpenRecords != null) {
            EntryRow("历史题目", "查看历史题目", accent) { onOpenRecords(0) }
            EntryRow("错题收藏", "重点题目收藏", accent) { onOpenRecords(1) }
            EntryRow("学习记录", "学习进度与练习记录", accent) { onOpenRecords(2) }
        } else {
            GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
                Text(
                    "历史题目、错题收藏与学习记录也可从首页「我的学习」进入。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary,
                    maxLines = 2
                )
            }
        }

        // 区块：知识卡片（九年级电学公式与知识点速查）
        SectionTitle("知识卡片", accent = accent)
        EntryRow("电学公式与知识点", "欧姆定律 · 串并联 · 电功率 · 焦耳定律 · 安全用电", accent) { onOpen(5) }

        // 区块二：AI（默认折叠，掩码显示 Key）
        SectionTitle("AI", accent = accent)
        AiSummarySection(accent = accent, onOpenAiSettings = {
            if (onOpenAiSettings != null) safeSettingsAction { onOpenAiSettings() }
            else onOpen(3)
        })

        // 区块三：外观与玻璃（现有 28 主题/玻璃体系原样保留）
        SectionTitle("外观与玻璃效果", accent = accent)
        EntryRow("应用外观", "28 种主题色 · 配色方案 · 自定义颜色", accent) { onOpen(1) }
        EntryRow("玻璃效果", "玻璃效果强度与参数调节", accent) { onOpen(2) }

        // 区块：动画与性能（自由帧率调节）
        SectionTitle("动画与性能", accent = accent)
        EntryRow("动画帧率", "目标帧率设置，平衡流畅度与功耗", accent) { onOpen(4) }

        // 区块四：关于与数据
        SectionTitle("关于与数据", accent = accent)
        CrashLogCard()
        GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
            Column {
                Text("关于", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(Tokens.Spacing.xs))
                Text(
                    "电路实验室 V30 · 九年级物理电路学习工具",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary,
                    maxLines = 2
                )
                GlassButton(
                    text = "全部恢复默认",
                    contentColor = LabColors.Danger,
                    onClick = { safeSettingsAction { AppSettings.resetAll() } }
                )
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
        cfg == null -> "正在读取本机 AI 设置…"
        cfg.apiKey.isBlank() -> "未填写 API Key · ${cfg.provider.displayName} / ${cfg.model.ifBlank { "未填写模型" }}"
        else -> (if (cfg.enabled) "AI 已启用" else "AI 未启用") +
            " · ${cfg.provider.displayName} / ${cfg.model.ifBlank { "未填写模型" }}" +
            " · API Key ${LabTextFormat.maskSecret(cfg.apiKey)}"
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
                    "API Key：${LabTextFormat.maskSecret(cfg.apiKey)}（仅保存在本机，加密存储）",
                    style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary
                )
            }
            Text(
                "高级设置（Base URL、超时、温度等）位于 AI 设置页，默认折叠，展开后可修改。",
                style = MaterialTheme.typography.bodySmall, color = LabColors.TextTertiary,
                maxLines = 2
            )
            GlassButton(
                text = "打开 AI 设置 ›",
                containerColor = accent,
                contentColor = Tokens.Colors.Background,
                onClick = { safeSettingsAction(onOpenAiSettings) }
            )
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
                if (hasLog) "检测到上次崩溃，可查看或复制日志发送给开发者排查" else "无崩溃日志",
                style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.sm)) {
                GlassButton(
                    text = if (expanded) "收起" else "查看",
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
                                status = if (text.isBlank()) "无崩溃日志" else null
                            }
                        }
                    }
                )
                GlassButton(
                    text = "复制",
                    enabled = hasLog,
                    onClick = {
                        scope.launch {
                            val text = withContext(Dispatchers.IO) {
                                runCatching { CrashLog.read(context) }.getOrDefault("")
                            }
                            if (text.isBlank()) {
                                status = "无崩溃日志"
                            } else {
                                val clipboard = context.getSystemService(
                                    Context.CLIPBOARD_SERVICE
                                ) as? ClipboardManager
                                if (clipboard == null) {
                                    status = "复制失败，请重试"
                                } else {
                                    clipboard.setPrimaryClip(
                                        ClipData.newPlainText("电路实验室崩溃日志", text)
                                    )
                                    status = "已复制，可粘贴发送"
                                }
                            }
                        }
                    }
                )
                GlassButton(
                    text = "清空",
                    contentColor = LabColors.Danger,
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
                )
            }
            AnimatedVisibility(
                visible = status != null,
                enter = expandVertically(glassSpring(GlassSpringKind.POP)) +
                    fadeIn(glassSpring(GlassSpringKind.POP)),
                exit = shrinkVertically(glassSpring(GlassSpringKind.SETTLE)) +
                    fadeOut(glassSpring(GlassSpringKind.SETTLE))
            ) {
                Text(
                    status ?: "",
                    style = MaterialTheme.typography.labelMedium,
                    color = LabColors.TextTertiary
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(glassSpring(GlassSpringKind.POP)) +
                    fadeIn(glassSpring(GlassSpringKind.POP)),
                exit = shrinkVertically(glassSpring(GlassSpringKind.SETTLE)) +
                    fadeOut(glassSpring(GlassSpringKind.SETTLE))
            ) {
              Column {
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier.fillMaxWidth().height(280.dp)
                        .clip(RoundedCornerShape(Tokens.Radius.md))
                        .background(LabColors.SurfaceVariant)
                        .padding(10.dp)
                ) {
                    SelectionContainer {
                        Text(
                            logText.ifBlank { "无崩溃日志" },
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
}

@Composable
private fun SubPageScaffold(title: String, onBack: () -> Unit, preview: @Composable () -> Unit, content: @Composable () -> Unit) {
    val accent = rememberAccentColor()
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = Tokens.Spacing.page)) {
        // 顶栏置顶层（zIndex）防常驻预览/玻璃控件溢出绘制与触控遮挡；
        // 返回区 ≥48dp 高、整块可点（原 TextButton 小且贴顶，易被状态栏/预览盖住点不到）
        Row(
            Modifier.fillMaxWidth().zIndex(2f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // FlClash 式圆形返回钮（44dp 全圆，语义同「返回」）
            val backPress = remember { MutableInteractionSource() }
            val backFraction = rememberGlassPressFraction(
                backPress, GlassRole.ICON_BUTTON
            )
            Box(
                Modifier.size(Tokens.Touch.min)
                    .liquidPress(backPress, GlassRole.ICON_BUTTON)
                    .clip(CircleShape)
                    .glassSurface(
                        role = GlassRole.ICON_BUTTON, cornerRadiusDp = 999f,
                        pressFraction = { backFraction.value }
                    )
                    .clickable(interactionSource = backPress, indication = null, role = Role.Button) { safeSettingsAction(onBack) }
                    .semantics { contentDescription = "返回" },
                contentAlignment = Alignment.Center
            ) {
                Text("‹", color = accent, style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.width(Tokens.Spacing.md))
            Text(
                title, style = MaterialTheme.typography.titleLarge,
                color = LabColors.TextPrimary, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        // 常驻预览：约 35% 高，固定不滚动
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.35f)) { preview() }
        Spacer(Modifier.height(12.dp))
        val scrollState = rememberScrollState()
        ScrollHighRefresh { scrollState.isScrollInProgress }
        Column(
            Modifier.weight(1f).verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.card)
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
            Text("外观预览（常驻）", style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
            Spacer(Modifier.height(10.dp))
            GlassButton(
                text = "主要按钮",
                onClick = {},
                containerColor = accent,
                contentColor = Color(ThemeAccent.paletteFor(accentColor).onAccent)
            )
            Spacer(Modifier.height(12.dp))
            Text("主题色文字示例", color = accent, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            // key(accentColor)：GlassSeekBar onDraw 读 ThemeAccent.current，
            // 但改色无人 invalidate 它；重建 AndroidView 强制按新色重绘填充。
            key(accentColor) {
                GlassSlider(0.6f, 0f..1f, {}, Modifier.fillMaxWidth().height(Tokens.Touch.min))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearancePage(onBack: () -> Unit) {
    val accent = rememberAccentColor()
    SubPageScaffold("应用外观", onBack, preview = { AppearancePreview() }) {
        SectionTitle("主题色", "28 种颜色，点击立即生效", accent = accent)
        PresetGrid()
        SectionTitle("配色方案", "点击同时应用主色与辅色", accent = accent)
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
        SectionTitle("自定义颜色", accent = accent)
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
                val isSelected = accentColor == preset.color
                Box(
                    Modifier.size(Tokens.Touch.min)
                        .liquidClickable(GlassRole.ICON_BUTTON) {
                            safeSettingsAction {
                                AppSettings.update { it.copy(accentColor = preset.color) }
                            }
                        }
                        .semantics {
                            contentDescription = "主题色：${preset.name}"
                            selected = isSelected
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(Color(preset.color))
                            .border(if (isSelected) 3.dp else 1.dp, if (isSelected) Color.White else LabColors.Outline, CircleShape)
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
        Text("颜色 ${hsv[0].toInt()}°", style = MaterialTheme.typography.labelMedium, color = LabColors.TextSecondary)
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
            Text("外观预览 · 拖动玻璃滑块体验", style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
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
                when (glassMode) { 1 -> "完整效果"; 2 -> "简化效果"; 3 -> "关闭"; else -> "自动" },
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
    SectionTitle("玻璃效果强度", accent = accent)
    if (suggestSimplify) {
        GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
            Column {
                Text(
                    "设备性能受限（内存不足、省电模式、发热或帧率不稳定），建议切换至简化效果以提升流畅度。",
                    style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary
                )
                GlassButton(
                    text = "切换至简化效果",
                    containerColor = accent,
                    contentColor = Tokens.Colors.Background,
                    onClick = {
                        safeSettingsAction { AppSettings.update { it.copy(glassMode = 2) } }
                    }
                )
            }
        }
    }
    GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("自动", "完整", "简化", "关闭").forEachIndexed { i, label ->
                val selected = settings.glassMode == i
                Box(
                    Modifier.weight(1f).heightIn(min = Tokens.Touch.min)
                        .liquidClickable(GlassRole.CHIP) {
                            safeSettingsAction {
                                AppSettings.update { it.copy(glassMode = i) }
                            }
                        }
                        .semantics { this.selected = selected }
                        .clip(RoundedCornerShape(Tokens.Radius.pill))
                        .background(if (selected) accent else LabColors.SurfaceVariant)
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
    GlassParam("折射强度", settings.glassRefractionDp, RangeRefraction, "%.1f", accent, onRefraction)
    GlassParam("边缘宽度", settings.glassEdgeBandDp, RangeEdgeBand, "%.1f", accent, onEdgeBand)
    GlassParam("背景模糊", settings.glassBlurDp, RangeBlur, "%.1f", accent, onBlur)
    GlassParam("色散边缘", settings.glassDispersionDp, RangeDispersion, "%.2f", accent, onDispersion)
    GlassParam("不透明度", settings.glassTintOpacity, RangeTint, "%.2f", accent, onTint)
    GlassParam("高光边缘亮度", settings.glassRimStrength, RangeRim, "%.2f ×", accent, onRim)
    GlassParam("中心放大", settings.glassMagnify, RangeMagnify, "%.2f ×", accent, onMagnify)
    GlassParam("弹簧刚度", settings.glassSpringStiffness, RangeStiffness, "%.0f", accent, onStiffness)
    GlassParam("阻尼", settings.glassSpringDamping, RangeDamping, "%.2f", accent, onDamping)
    GlassParam("惯性", settings.glassInertia, RangeInertia, "%.0f%%", accent, onInertia)
    GlassParam("滑块大小", settings.glassLensSize, RangeLensSize, "%.0f%%", accent, onLensSize)
    GlassParam("滑块圆角", settings.glassLensCorner, RangeLensCorner, "%.0f%%", accent, onLensCorner)
    GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
        GlassButton(
            text = "玻璃效果恢复默认",
            contentColor = LabColors.Danger,
            onClick = { safeSettingsAction { AppSettings.resetGlass() } }
        )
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
    }, Modifier.fillMaxWidth().height(Tokens.Touch.min))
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

/**
 * 动画与性能（自由帧率调节）：档位只列这台手机屏幕能显示的；
 * 滑块自由调节、拖动实时显示目标帧率；实际帧率是实测统计
 * （预览小球在动时数真正画出的帧），和目标帧率分开显示，
 * 绝不拿目标值冒充实际值。文案按九年级能懂的话写。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnimationPerformancePage(onBack: () -> Unit, visible: Boolean = true) {
    val accent = rememberAccentColor()
    val context = LocalContext.current
    val frameState by FrameRateManager.state.collectAsStateWithLifecycle()
    // 滑块拖动中的本地值：实时显示，停拖后落盘（选择会保存，下次打开恢复）
    var dragFps by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(Unit) { FrameRateManager.refreshEnvironment(context) }
    LaunchedEffect(dragFps) {
        val v = dragFps ?: return@LaunchedEffect
        delay(150)
        if (dragFps == v) {
            safeSettingsAction { FrameRateManager.setManualFps(v.roundToInt()) }
            dragFps = null
        }
    }
    // 实际帧率每半秒刷新一次实测值（静止时显示没动画在动）；
    // 保活隐藏时停循环（此前切走标签后仍每半秒唤醒发布状态）
    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        while (true) {
            FrameRateManager.refreshActualFps()
            delay(500)
        }
    }
    val sliderMax = FrameRatePolicy.sliderMaxFps(frameState.deviceMaxHz)
    val shownTarget = dragFps?.roundToInt() ?: frameState.targetFps
    SubPageScaffold("动画与性能", onBack, preview = { FrameRatePreview(accent, visible = visible) }) {
        GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.sm)) {
                Text(
                    "帧率即画面每秒刷新次数（fps）：" +
                        "帧率越高动画越流畅，功耗与发热也越高。降低帧率仅减少绘制帧数，" +
                        "不影响电流、电压计算结果。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary
                )
                Text(
                    "本机屏幕最高刷新率约 ${frameState.deviceMaxHz.roundToInt()} Hz，" +
                        "以下仅列出设备支持的档位。",
                    style = MaterialTheme.typography.bodySmall,
                    color = LabColors.TextTertiary
                )
            }
        }
        GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.sm)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "自动模式",
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.TextPrimary
                        )
                        Text(
                            "保持流畅；设备发热、省电模式或粒子负载较高时自动降低帧率",
                            style = MaterialTheme.typography.bodySmall,
                            color = LabColors.TextSecondary
                        )
                    }
                    LabSwitch(
                        checked = frameState.auto,
                        onCheckedChange = { auto ->
                            safeSettingsAction { FrameRateManager.setAuto(auto) }
                        }
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("当前目标帧率", color = LabColors.TextSecondary)
                    Text(
                        "$shownTarget FPS" + if (frameState.auto && dragFps == null) "（自动）" else "",
                        color = accent,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("当前实际帧率（实测）", color = LabColors.TextSecondary)
                    Text(
                        if (frameState.actualFps > 0f) {
                            "${frameState.actualFps.toDisplayFps()} FPS"
                        } else {
                            "当前无动画运行"
                        },
                        color = LabColors.TextPrimary,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
        SectionTitle("选择档位", "点击立即生效并保存", accent = accent)
        GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                frameState.supportedTiers.forEach { tier ->
                    val selected = !frameState.auto && dragFps == null &&
                        frameState.manualFps == tier
                    Box(
                        Modifier.heightIn(min = Tokens.Touch.min)
                            .liquidClickable(GlassRole.CHIP) {
                                safeSettingsAction { FrameRateManager.setManualFps(tier) }
                            }
                            .semantics { this.selected = selected }
                            .clip(RoundedCornerShape(Tokens.Radius.pill))
                            .background(if (selected) accent else LabColors.SurfaceVariant)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "$tier FPS",
                            color = if (selected) {
                                Color(ThemeAccent.paletteFor(AppSettings.current.accentColor).onAccent)
                            } else {
                                LabColors.TextPrimary
                            }
                        )
                    }
                }
            }
        }
        SectionTitle("自定义帧率", "拖动调节，释放后保存", accent = accent)
        GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
            Column {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("目标帧率", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                    Text("$shownTarget FPS", color = accent)
                }
                GlassSlider(
                    value = dragFps ?: frameState.manualFps.toFloat()
                        .coerceIn(FrameRatePolicy.MIN_FPS.toFloat(), sliderMax.toFloat()),
                    valueRange = FrameRatePolicy.MIN_FPS.toFloat()..sliderMax.toFloat(),
                    onValueChange = { dragFps = it },
                    modifier = Modifier.fillMaxWidth().height(Tokens.Touch.min)
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("${FrameRatePolicy.MIN_FPS} 低功耗", style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
                    Text("$sliderMax 最高", style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
                }
            }
        }
    }
}

/**
 * 帧率预览：小球按真实时间来回动，经帧门放行——
 * 选低帧率时能直接看出画面一秒刷新变少，实际帧率数它实测。
 */
@Composable
private fun FrameRatePreview(accent: Color, visible: Boolean = true) {
    // 相位只在 graphicsLayer 绘制期读：此前 phase 是组合期状态，
    // 预览小球每帧重组整张预览卡（BoxWithConstraints+玻璃表面）。
    // 保活隐藏时停帧循环，不再后台逐帧推进。
    val phaseState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        var last = FrameRateManager.withThrottledFrameNanos { it }
        while (true) {
            val now = FrameRateManager.withThrottledFrameNanos { it }
            val dtSec = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
            last = now
            phaseState.floatValue = (phaseState.floatValue + dtSec * 0.9f) % 1f
        }
    }
    GlassCard(Modifier.fillMaxSize(), accentBorder = accent) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "预览：帧率越低，动画跳帧越明显",
                style = MaterialTheme.typography.labelMedium,
                color = LabColors.TextTertiary
            )
            Spacer(Modifier.height(16.dp))
            BoxWithConstraints(Modifier.fillMaxWidth().height(36.dp)) {
                val travelPx = with(androidx.compose.ui.platform.LocalDensity.current) {
                    (maxWidth - 28.dp).toPx().coerceAtLeast(0f)
                }
                Box(
                    Modifier.size(28.dp)
                        .graphicsLayer {
                            translationX = (0.5f + 0.5f *
                                sin(phaseState.floatValue * 6.2831855f)) * travelPx
                        }
                        .clip(CircleShape)
                        .background(accent)
                )
            }
        }
    }
}
