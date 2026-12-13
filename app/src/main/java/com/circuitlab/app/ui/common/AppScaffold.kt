package com.circuitlab.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import com.circuitlab.app.ui.perf.FrameRateManager
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.circuitlab.app.ui.glass.liquidPress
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
            Box(
                Modifier.size(Tokens.Touch.min)
                    .liquidPress(backPress, pressedScaleX = 1.16f, pressedScaleY = 1.14f)
                    .clip(CircleShape)
                    .background(Tokens.Colors.SurfaceVariant)
                    .border(Tokens.Stroke.hairline, Tokens.Colors.Outline, CircleShape)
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
 * 五项底部导航（首页 / 实验室 / 分析 / AI设置 / 我的）：图标 + 标签，
 * 每项等宽、触控 ≥44dp；选中胶囊宽度按实测文字宽计算
 * （TextMeasurer 量标签宽，取图标/文字较大者 + 水平内边距），
 * 切换时宽度平滑过渡，不按固定值猜。所有一级页常驻，不隐藏。
 *
 * 这是内容层实色导航；玻璃胶囊（GlassBottomBar）体系保留不动，
 * 主代理二选一接入，勿与本组件同屏叠加。
 */
@Composable
fun AppBottomNav(
    selected: AppDestination,
    onSelect: (AppDestination) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null
) {
    val accentColor = accent ?: rememberAccentColor()
    // FlClash 式底部悬浮全圆胶囊：左右留边 20dp、距底 16dp，
    // 选中段全圆浅色填充（见 BottomNavItem）；玻璃胶囊仍为主导航，
    // 本组件为内容层等价形态，两者勿同屏叠加。
    Row(
        modifier.fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = Tokens.Spacing.lg)
            .height(Tokens.Touch.bottomNav)
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .background(Tokens.Colors.Surface)
            .border(
                Tokens.Stroke.hairline, Tokens.Colors.Outline,
                RoundedCornerShape(Tokens.Radius.pill)
            )
            .padding(horizontal = Tokens.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppDestination.entries.forEach { destination ->
            BottomNavItem(
                destination = destination,
                isSelected = destination == selected,
                accent = accentColor,
                modifier = Modifier.weight(1f),
                onClick = { runCatching { onSelect(destination) } }
            )
        }
    }
}

@Composable
private fun BottomNavItem(
    destination: AppDestination,
    isSelected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val labelStyle = Tokens.Type.caption
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // 选中胶囊按实测文字宽：量当前字号下标签的真实像素宽，
    // 与图标宽取大，再加左右各 14dp 内边距；字号/语言变化自动跟随。
    val capsuleWidth = remember(destination.label, labelStyle, density) {
        val textWidthPx = textMeasurer.measure(destination.label, labelStyle).size.width
        val textWidthDp = with(density) { textWidthPx.toDp() }
        maxOf(textWidthDp, Tokens.Touch.icon) + 28.dp
    }
    // 选中胶囊宽度过渡过帧门（animateDpAsState 无法注入帧时钟）
    val widthTargetDp = (if (isSelected) capsuleWidth else Tokens.Touch.min).value
    val animatedWidthAnim = remember { Animatable(widthTargetDp) }
    LaunchedEffect(widthTargetDp) {
        runCatching {
            FrameRateManager.gated {
                animatedWidthAnim.animateTo(
                    widthTargetDp,
                    spring(dampingRatio = 0.72f, stiffness = 420f)
                )
            }
        }
    }
    val animatedWidth = animatedWidthAnim.value.dp
    Box(
        modifier.heightIn(min = Tokens.Touch.min)
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .clickable(role = Role.Tab) { onClick() }
            .semantics {
                selected = isSelected
                contentDescription = destination.label
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier.width(animatedWidth).height(36.dp)
                    .clip(RoundedCornerShape(Tokens.Radius.pill))
                    .background(
                        if (isSelected) accent.copy(alpha = 0.28f) else Color.Transparent
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    destination.icon,
                    contentDescription = null,
                    tint = if (isSelected) accent else LabColors.TextSecondary,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                destination.label,
                style = labelStyle,
                color = if (isSelected) accent else LabColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
