package com.circuitlab.app.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Science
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
 * V5 四项主导航目的地（首页 / 实验室 / 分析 / 我的）。
 * 顺序即底部导航顺序；AI 设置与外观/玻璃收进「我的」，
 * 历史/错题/学习记录由首页与「我的·学习」进入记录页。
 */
enum class AppDestination(val label: String, val icon: ImageVector) {
    HOME("首页", Icons.Filled.Home),
    LAB("实验室", Icons.Filled.Science),
    ANALYSIS("分析", Icons.Filled.Assessment),
    ME("我的", Icons.Filled.Person)
}

/**
 * 统一页面骨架（edge-to-edge 安全区一处处理，页面不再各自拼 insets）：
 * - 顶部 statusBarsPadding，底部 navigationBarsPadding；
 * - 可选 56dp 标题栏（[AppTopBar]，带返回与右侧动作位）；
 * - 可选四项底部导航（[AppBottomNav]）；[hideBottomBar] 为实验室
 *   沉浸模式预留：隐藏时内容区自动吃满底部安全区；
 * - [bottomBar] 非空时用自定义底栏（如主代理继续用玻璃胶囊时传入），
 *   此时忽略 [selected]/[onSelect]/[hideBottomBar] 之外的导航参数。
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
    hideBottomBar: Boolean = false,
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
                visible = !hideBottomBar,
                accent = accent
            )
            else -> Spacer(Modifier.navigationBarsPadding())
        }
    }
}

/**
 * 56dp 标题栏：返回区 ≥44dp 整块可点，标题单行省略，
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
            Box(
                Modifier.heightIn(min = Tokens.Touch.min)
                    .clip(RoundedCornerShape(Tokens.Radius.md))
                    .clickable(role = Role.Button) { runCatching { onBack() } }
                    .semantics { contentDescription = "返回" }
                    .padding(horizontal = Tokens.Spacing.md, vertical = Tokens.Spacing.sm),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("‹ 返回", color = accentColor, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.width(Tokens.Spacing.sm))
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
 * 四项底部导航（首页 / 实验室 / 分析 / 我的）：图标 + 标签，
 * 每项等宽、触控 ≥44dp；选中胶囊宽度按实测文字宽计算
 * （TextMeasurer 量标签宽，取图标/文字较大者 + 水平内边距），
 * 切换时宽度平滑过渡，不按固定值猜。
 * [visible]=false 时滑出隐藏（实验室沉浸），不占布局高度。
 *
 * 这是内容层实色导航；玻璃胶囊（GlassBottomBar）体系保留不动，
 * 主代理二选一接入，勿与本组件同屏叠加。
 */
@Composable
fun AppBottomNav(
    selected: AppDestination,
    onSelect: (AppDestination) -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    accent: Color? = null
) {
    val accentColor = accent ?: rememberAccentColor()
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(tween(220)) { it } + fadeIn(tween(220)),
        exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(180))
    ) {
        Row(
            modifier.fillMaxWidth()
                .background(Tokens.Colors.Surface)
                .border(Tokens.Stroke.hairline, Tokens.Colors.Outline)
                .navigationBarsPadding()
                .height(Tokens.Touch.bottomNav)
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
    val animatedWidth by animateDpAsState(
        targetValue = if (isSelected) capsuleWidth else Tokens.Touch.min,
        animationSpec = tween(220),
        label = "bottomNavCapsule"
    )
    Box(
        modifier.heightIn(min = Tokens.Touch.min)
            .clip(RoundedCornerShape(Tokens.Radius.md))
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
                Modifier.width(animatedWidth).height(30.dp)
                    .clip(RoundedCornerShape(Tokens.Radius.pill))
                    .background(
                        if (isSelected) accent.copy(alpha = 0.22f) else Color.Transparent
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    destination.icon,
                    contentDescription = null,
                    tint = if (isSelected) accent else LabColors.TextSecondary,
                    modifier = Modifier.size(Tokens.Touch.icon)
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
