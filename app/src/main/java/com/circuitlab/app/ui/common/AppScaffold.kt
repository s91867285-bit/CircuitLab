package com.circuitlab.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.circuitlab.app.ui.glass.components.GlassTabs
import com.circuitlab.app.ui.glass.components.glassPressScale
import com.circuitlab.app.ui.glass.components.rememberGlassPressFraction
import com.circuitlab.app.ui.glass.components.glassSurface
import com.circuitlab.app.ui.glass.engine.GlassRole
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens

/**
 * 五项主导航目的地（首页 / 实验室 / 分析 / AI设置 / 我的）。
 * 顺序即底部导航顺序，与 MainActivity 玻璃胶囊五段一致
 * （下标 0/1/2/3/4）；AI设置第 4 段直达一级页（「我的」内
 * 入口指向同一页），实验室同为一级页、底栏常驻不隐藏，
 * 历史/错题/学习记录由首页与「我的·学习」进入记录页。
 */
enum class AppDestination(val label: String, val icon: ImageVector) {
    HOME("首页", Icons.Filled.Home),
    LAB("实验室", Icons.Filled.Science),
    ANALYSIS("分析", Icons.Filled.Assessment),
    AI_SETTINGS("AI设置", Icons.Filled.SmartToy),
    ME("我的", Icons.Filled.Person)
}

/** 底栏标签静态表：每重组 entries.map 新建列表是纯分配。 */
private val AppDestinationLabels: List<String> =
    AppDestination.entries.map { it.label }

/**
 * 统一页面骨架（edge-to-edge 安全区一处处理，页面不再各自拼 insets）：
 * - 顶部 statusBarsPadding，底部 navigationBarsPadding；
 * - 可选 56dp 标题栏（[AppTopBar]，带返回与右侧动作位）；
 * - 可选五项底部导航（[AppBottomNav]），所有一级页（含实验室）
 *   常驻可见，不设沉浸隐藏；
 * - [bottomBar] 非空时用自定义底栏（如主代理继续用玻璃胶囊时传入），
 *   此时忽略 [selected]/[onSelect] 导航参数。
 *
 * 内容通过 [PaddingValues] 拿到水平页边距；纵向滚动/留白由页面自理。
 * 注意：与旧宿主（MainActivity 自带底栏 + 92dp 留白）二选一接入，
 * 不要叠加，否则安全区与底部留白会重复计算。
 */
@Composable
fun AppScaffold(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    topBarActions: (@Composable () -> Unit)? = null,
    selected: AppDestination? = null,
    onSelect: ((AppDestination) -> Unit)? = null,
    showBottomBar: Boolean = selected != null && onSelect != null,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit
) {
    val accent = rememberAccentColor()
    Column(
        modifier.fillMaxSize().background(Tokens.Colors.Background).statusBarsPadding()
    ) {
        if (title != null) {
            AppTopBar(
                title = title,
                subtitle = subtitle,
                onBack = onBack,
                accent = accent,
                actions = topBarActions
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            content(PaddingValues(horizontal = Tokens.Spacing.page))
        }
        when {
            bottomBar != null -> Box(Modifier.navigationBarsPadding()) { bottomBar() }
            showBottomBar && selected != null && onSelect != null -> AppBottomNav(
                selected = selected,
                onSelect = onSelect,
                accent = accent
            )
            else -> Spacer(Modifier.navigationBarsPadding())
        }
    }
}

/**
 * 64dp 标题栏（FlClash 式）：左侧圆形返回钮（44dp 全圆）+ 左对齐
 * 粗体大标题，右上动作位放圆形图标按钮；标题单行省略，
 * 副标题至多 1 行（长说明放页面内容区，不挤标题栏）。
 * 本组件不处理安全区——由 [AppScaffold] 或调用方 statusBarsPadding 负责。
 */
@Composable
fun AppTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    accent: Color? = null,
    actions: (@Composable () -> Unit)? = null
) {
    val accentColor = accent ?: rememberAccentColor()
    Row(
        modifier.fillMaxWidth().heightIn(min = Tokens.Touch.topBar)
            .padding(horizontal = Tokens.Spacing.page, vertical = Tokens.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            // FlClash 式圆形返回钮：全圆实色底 + 粗箭头，触控 44dp
            val backPress = remember { MutableInteractionSource() }
            val backFraction = rememberGlassPressFraction(
                backPress, GlassRole.ICON_BUTTON
            )
            Box(
                Modifier.size(Tokens.Touch.min)
                    .glassPressScale(backFraction, GlassRole.ICON_BUTTON)
                    .clip(CircleShape)
                    .glassSurface(
                        role = GlassRole.ICON_BUTTON, cornerRadiusDp = 999f,
                        pressFraction = { backFraction.value }
                    )
                    .clickable(interactionSource = backPress, indication = null, role = Role.Button) { runCatching { onBack() } }
                    .semantics { contentDescription = "返回" },
                contentAlignment = Alignment.Center
            ) {
                Text("‹", color = accentColor, style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.width(Tokens.Spacing.md))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = LabColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = LabColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (actions != null) {
            Spacer(Modifier.width(Tokens.Spacing.sm))
            actions()
        }
    }
}

/**
 * 五项底部导航（透镜旅行版）：选中透镜在段间弹簧旅行放大、
 * 可拖动擦洗选段，与主玻璃胶囊同一引擎形态。主导航仍以
 * GlassBottomBar 为准，本组件为内容层等价形态，勿同屏叠加。
 */
@Composable
fun AppBottomNav(
    selected: AppDestination,
    onSelect: (AppDestination) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null
) {
    val accentColor = accent ?: rememberAccentColor()
    GlassTabs(
        labels = AppDestinationLabels,
        selectedIndex = selected.ordinal,
        onSelect = { index ->
            AppDestination.entries.getOrNull(index)?.let {
                runCatching { onSelect(it) }
            }
        },
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = Tokens.Spacing.lg),
        accent = accentColor
    )
}
