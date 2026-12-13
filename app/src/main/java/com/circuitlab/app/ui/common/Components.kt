package com.circuitlab.app.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.HighRefresh
import com.circuitlab.app.ui.glass.liquidPress
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.LabTextFormat
import com.circuitlab.app.ui.theme.Tokens
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// 静态复用：GlassCard 在列表里每项一个、重组频繁，
// shape/brush/border 色逐次新建是纯分配浪费，提到顶层只建一次。
private val CardShape = RoundedCornerShape(Tokens.Radius.lg)
private val CardBrush = Brush.linearGradient(
    listOf(Color(0xFF1B2742).copy(alpha = 0.92f), Color(0xFF111A2E).copy(alpha = 0.92f))
)
private val CardBorder = Color.White.copy(alpha = 0.10f)

/**
 * 订阅主题强调色（AppSettings.accentColor）：改色即重组调用方。
 * 注意 ThemeAccent.current 是普通 getter、不是快照状态，在组合里
 * 读它不会订阅——这是「调了主题色没效果」的根源之一，必须走此流。
 * 只取 accentColor 一个字段，玻璃参数拖动不牵连主题色订阅者。
 */
@Composable
fun rememberAccentColor(): Color {
    val accentInt by remember {
        AppSettings.settings.map { it.accentColor }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = AppSettings.current.accentColor)
    return Color(accentInt)
}

/** 玻璃质感卡片：半透明渐变 + 发丝描边，内容层保持高对比。
 *  [accentBorder] 非空时描边染主题色（设置页等需实时变色处传入）。
 *  可点击时保证触控高度 ≥44dp 并声明 Button 角色（无障碍）。 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    accentBorder: Color? = null,
    content: @Composable () -> Unit
) {
    val pressSource = remember { MutableInteractionSource() }
    var m = modifier
        .liquidPress(pressSource, pressedScaleX = 1.02f, pressedScaleY = 1.03f)
        .clip(CardShape)
        .background(CardBrush)
        .border(Tokens.Stroke.hairline, accentBorder?.copy(alpha = 0.45f) ?: CardBorder, CardShape)
    if (onClick != null) {
        m = m.heightIn(min = Tokens.Touch.min)
            .clickable(interactionSource = pressSource, indication = null, role = Role.Button) { onClick() }
    }
    Box(m.padding(horizontal = 20.dp, vertical = 18.dp)) { content() }
}

/** 区块标题：可选主题色竖条 + 标题 + ≤2 行副标题（文案须短到不截断）。 */
@Composable
fun SectionTitle(title: String, subtitle: String? = null, accent: Color? = null) {
    Row {
        if (accent != null) {
            // 主题色竖条：改色时标题区一眼可见地跟随
            Box(
                Modifier.padding(top = 2.dp).width(5.dp).height(24.dp)
                    .clip(RoundedCornerShape(Tokens.Radius.pill)).background(accent)
            )
            Spacer(Modifier.width(Tokens.Spacing.md))
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
            if (subtitle != null) {
                Spacer(Modifier.height(Tokens.Spacing.xs))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** 数量徽标（Tab/入口共用）：99+ 封顶，高度随字号但不小于 20dp。 */
@Composable
fun CountBadge(count: Int, accent: Color, selected: Boolean = false) {
    Box(
        Modifier.heightIn(min = 20.dp).widthIn(min = 24.dp)
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .background(if (selected) accent else Tokens.Colors.SelectedContainer)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            LabTextFormat.countBadge(count),
            style = Tokens.Type.caption,
            color = if (selected) Tokens.Colors.Background else LabColors.TextSecondary,
            maxLines = 1
        )
    }
}

/**
 * 空状态卡：标题 + 说明 + 可选行动按钮（≥48dp）。
 * 无行动回调时不渲染按钮，绝不留点了没反应的假按钮。
 */
@Composable
fun EmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val accent = rememberAccentColor()
    GlassCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.sm)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = LabColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (actionLabel != null && onAction != null) {
                Button(
                    onClick = { runCatching { onAction() } },
                    modifier = Modifier.heightIn(min = Tokens.Touch.comfortable),
                    shape = RoundedCornerShape(Tokens.Radius.pill),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = Tokens.Colors.Background
                    )
                ) { Text(actionLabel, style = Tokens.Type.body) }
            }
        }
    }
}

/**
 * 可折叠区块（「我的」AI 区块 / AI 高级设置共用）：
 * 头部整行可点（≥48dp），展开内容带高度动画；
 * [summary] 折叠时也显示（如服务商/掩码 Key），不必展开才看得到状态。
 */
@Composable
fun ExpandableSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    accent: Color? = null,
    content: @Composable () -> Unit
) {
    GlassCard(modifier.fillMaxWidth(), accentBorder = accent) {
        Column {
            val headerPress = remember { MutableInteractionSource() }
            Row(
                Modifier.fillMaxWidth().heightIn(min = Tokens.Touch.comfortable)
                    .liquidPress(headerPress, pressedScaleX = 1.015f, pressedScaleY = 1.05f)
                    .clip(RoundedCornerShape(Tokens.Radius.md))
                    .clickable(
                        interactionSource = headerPress, indication = null,
                        role = Role.Button
                    ) { runCatching { onToggle() } }
                    .padding(vertical = Tokens.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                    if (summary != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = LabColors.TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(Tokens.Spacing.sm))
                // FlClash 式：箭头随展开弹簧旋转 90°，文案不变
                val chevronTurn by animateFloatAsState(
                    targetValue = if (expanded) 90f else 0f,
                    animationSpec = spring(dampingRatio = 0.62f, stiffness = 420f),
                    label = "expandChevron"
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (expanded) "收起" else "展开",
                        style = Tokens.Type.body,
                        color = accent ?: LabColors.Secondary,
                        maxLines = 1
                    )
                    Spacer(Modifier.width(2.dp))
                    Text(
                        "›",
                        style = Tokens.Type.title,
                        color = accent ?: LabColors.Secondary,
                        maxLines = 1,
                        modifier = Modifier.rotate(chevronTurn)
                    )
                }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(
                    animationSpec = spring(dampingRatio = 0.80f, stiffness = 380f)
                ) + fadeIn(spring(dampingRatio = 0.80f, stiffness = 380f)),
                exit = shrinkVertically(
                    animationSpec = spring(dampingRatio = 0.88f, stiffness = 460f)
                ) + fadeOut(spring(dampingRatio = 0.88f, stiffness = 460f))
            ) {
                Column(Modifier.padding(top = Tokens.Spacing.md)) { content() }
            }
        }
    }
}

/** 设置/学习入口行：标题 + ≤2 行说明 + 右侧箭头，整行 ≥56dp 可点。 */
@Composable
fun EntryRow(
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    GlassCard(modifier.fillMaxWidth(), onClick = { runCatching { onClick() } }, accentBorder = accent) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Tokens.Touch.min),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(Tokens.Spacing.sm))
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(Tokens.Colors.SurfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Text("›", style = Tokens.Type.titleLarge, color = accent)
            }
        }
    }
}

/**
 * FlClash 式页面大标题：左对齐 32sp 特粗 + 副标题，
 * 右上可选圆形图标按钮区（[actions]，一般放 [CircularIconButton]）。
 * 一级页（首页/我的/AI设置/分析）统一走此头，不再各写标题排版。
 */
@Composable
fun PageTitle(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.headlineMedium,
                color = LabColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Spacer(Modifier.height(Tokens.Spacing.xs))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (actions != null) {
            Spacer(Modifier.width(Tokens.Spacing.md))
            actions()
        }
    }
}

/**
 * FlClash 式右上圆形图标按钮：44dp 全圆实色底 + 粗实心图标，
 * 按压走液态玻璃 press 形变（与卡片同手感）。
 */
@Composable
fun CircularIconButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    container: Color = Tokens.Colors.SurfaceVariant,
    onClick: () -> Unit
) {
    val accent = rememberAccentColor()
    val pressSource = remember { MutableInteractionSource() }
    Box(
        modifier.size(Tokens.Touch.min)
            .liquidPress(pressSource, pressedScaleX = 1.14f, pressedScaleY = 1.12f)
            .clip(CircleShape)
            .background(container)
            .border(Tokens.Stroke.hairline, CardBorder, CircleShape)
            .clickable(
                interactionSource = pressSource, indication = null, role = Role.Button
            ) { runCatching { onClick() } },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = tint ?: accent,
            modifier = Modifier.size(Tokens.Touch.icon)
        )
    }
}

/**
 * Material You / FlClash 式开关：全圆轨道、拇指带 ✓/× 图标、
 * 拇指滑动与图标切换由 Material3 弹簧驱动；配色沿深夜词典
 * （开=主题色轨道 + 深底拇指，关=墨蓝轨道 + 灰蓝拇指）。
 * [accent] 非空时覆盖开态轨道色（如实验室菜单的电流青绿语义色）。
 */
@Composable
fun LabSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    enabled: Boolean = true
) {
    val track = accent ?: rememberAccentColor()
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange?.let { cb -> { v: Boolean -> runCatching { cb(v) } } },
        modifier = modifier,
        enabled = enabled,
        thumbContent = {
            Icon(
                if (checked) Icons.Filled.Check else Icons.Filled.Close,
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
        },
        colors = SwitchDefaults.colors(
            checkedThumbColor = Tokens.Colors.Background,
            checkedTrackColor = track,
            checkedIconColor = track,
            checkedBorderColor = track,
            uncheckedThumbColor = LabColors.TextSecondary,
            uncheckedTrackColor = LabColors.SurfaceVariant,
            uncheckedIconColor = LabColors.SurfaceVariant,
            uncheckedBorderColor = LabColors.Outline
        )
    )
}

/**
 * 滚动期高刷投票：滚动（含惯性）期间投窗口高刷票，停下即释放，
 * 静止不常驻。用法：ScrollHighRefresh { scrollState.isScrollInProgress }
 * 或 LazyListState 同名字段。
 *
 * [isScrolling] 只在 snapshotFlow 里读，不进组合期——滚动起停不会
 * 触发调用方重组。lambda 捕获的应是稳定的 ScrollState/LazyListState
 * 对象本身（首次组合的 lambda 被长期持有，捕获状态对象无过期问题）。
 * token 每组合实例独立，与胶囊等其它投票者互不清除；离开组合
 * （切页）时 DisposableEffect 兜底释放，防投票泄漏常驻高刷。
 */
@Composable
fun ScrollHighRefresh(isScrolling: () -> Boolean) {
    val view = LocalView.current
    val token = remember { Any() }
    LaunchedEffect(view, token) {
        snapshotFlow { isScrolling() }.collect { scrolling ->
            if (scrolling) HighRefresh.requestVote(token, view)
            else HighRefresh.clearVote(token, view)
        }
    }
    DisposableEffect(view, token) {
        onDispose { HighRefresh.clearVote(token, view) }
    }
}
