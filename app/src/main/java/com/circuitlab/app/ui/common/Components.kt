package com.circuitlab.app.ui.common

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.circuitlab.app.ui.glass.HighRefresh
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.components.GlassBadge
import com.circuitlab.app.ui.glass.components.GlassButton
import com.circuitlab.app.ui.glass.components.GlassIconButton
import com.circuitlab.app.ui.glass.components.GlassSwitch
import com.circuitlab.app.ui.glass.components.glassPressScale
import com.circuitlab.app.ui.glass.components.glassSurface
import com.circuitlab.app.ui.glass.components.liquidPress
import com.circuitlab.app.ui.glass.components.rememberGatedFloatAsState
import com.circuitlab.app.ui.glass.components.rememberGlassPressFraction
import com.circuitlab.app.ui.glass.engine.GlassMorphMath
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.glass.engine.GlassSpringKind
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.LabTextFormat
import com.circuitlab.app.ui.theme.Tokens
import com.circuitlab.app.ui.glass.components.glassSpring
import kotlinx.coroutines.delay

// 静态复用：GlassCard 在列表里每项一个、重组频繁，
// shape 逐次新建是纯分配浪费，提到顶层只建一次；表面走引擎 glassSurface。
private val CardShape = RoundedCornerShape(Tokens.Radius.lg)

/**
 * 订阅主题强调色（AppSettings.accentColor）：改色即重组调用方。
 * 注意 ThemeAccent.current 是普通 getter、不是快照状态，在组合里
 * 读它不会订阅——这是「调了主题色没效果」的根源之一，必须走此流。
 * 只取 accentColor 一个字段，玻璃参数拖动不牵连主题色订阅者。
 */
@Composable
fun rememberAccentColor(): Color {
    // 直接订 AppSettings 已维护的 accentColors 子集流：此前每个
    // 调用方各建一条 map+distinct 流（全仓几十条），现共用一份。
    val accentInt by AppSettings.accentColors
        .collectAsStateWithLifecycle(initialValue = AppSettings.current.accentColor)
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
    // 不可点击卡片不挂按压动画/订阅（列表里大量静态卡）：
    // 静止零状态与按压进度 0 等价，视觉不变。
    val fraction: State<Float> = if (onClick != null) {
        rememberGlassPressFraction(pressSource, GlassRole.CARD)
    } else {
        remember { mutableFloatStateOf(0f) }
    }
    var m = if (onClick != null) {
        modifier.glassPressScale(fraction, GlassRole.CARD)
    } else {
        modifier
    }
    m = m
        .clip(CardShape)
        .then(
            if (accentBorder != null) Modifier.border(
                1.dp, accentBorder.copy(alpha = 0.45f), CardShape
            ) else Modifier
        )
        .glassSurface(
            role = GlassRole.CARD,
            cornerRadiusDp = 28f,
            tint = accentBorder?.copy(alpha = 0.14f),
            pressFraction = { fraction.value }
        )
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
            Text(
                title, style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary, maxLines = 2,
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
    }
}

/** 数量徽标（文字穿玻璃，引擎组件层）：99+ 封顶。 */
@Composable
fun CountBadge(count: Int, accent: Color, selected: Boolean = false) {
    GlassBadge(count = count, accent = accent, selected = selected)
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
                GlassButton(
                    text = actionLabel,
                    onClick = { runCatching { onAction() } },
                    containerColor = accent,
                    contentColor = Tokens.Colors.Background
                )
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
                    .liquidPress(headerPress, GlassRole.ACCORDION)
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
                    Text(
                        title, style = MaterialTheme.typography.titleMedium,
                        color = LabColors.TextPrimary, maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
                val chevronTurn = rememberGatedFloatAsState(
                    targetValue = if (expanded) 90f else 0f,
                    animationSpec = glassSpring(GlassSpringKind.POP)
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
                        modifier = Modifier.graphicsLayer { rotationZ = chevronTurn.value }
                    )
                }
            }
            // 手风琴胶囊展开：展开/收起弹簧走引擎 POP/SETTLE，
            // 内容淡入滞后于高度（胶囊长成卡片的形态曲线）
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(
                    animationSpec = glassSpring(GlassSpringKind.POP)
                ) + fadeIn(glassSpring(GlassSpringKind.POP)),
                exit = shrinkVertically(
                    animationSpec = glassSpring(GlassSpringKind.SETTLE)
                ) + fadeOut(glassSpring(GlassSpringKind.SETTLE))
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
                Text(
                    title, style = MaterialTheme.typography.titleMedium,
                    color = LabColors.TextPrimary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
                    .glassSurface(
                        role = GlassRole.ICON_BUTTON, cornerRadiusDp = 999f,
                        tint = accent.copy(alpha = 0.35f)
                    ),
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
 * 玻璃圆形图标按钮（引擎组件层）：按下膨胀 + 折射弯曲，
 * 触控 44dp，语义色 tint 保留。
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
    GlassIconButton(
        icon = icon,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        tint = tint,
        containerColor = container
    )
}

/**
 * 玻璃开关（引擎组件层）：旋钮穿越时膨胀成清澈玻璃、落定实心；
 * [accent] 非空时覆盖开态轨道色（如实验室电流青绿语义色）。
 */
@Composable
fun LabSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    enabled: Boolean = true
) {
    GlassSwitch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        accent = accent,
        enabled = enabled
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

/**
 * 转场期帧率投票：AnimatedContent/AnimatedVisibility 是 Compose
 * 内部动画，无法注入帧时钟；[key] 变化（切页/切 Tab）时投
 * 窗口帧率票约 700ms（覆盖弹簧转场），使显示 mode 按用户目标
 * 帧率挑档（低档真降屏刷、高档投高刷），落定即释放不常驻。
 * 首次组合不投（进页无转场）。系统是否采纳投票为诚实边界。
 */
@Composable
fun TransitionFrameRateVote(key: Any?) {
    val view = LocalView.current
    val token = remember { Any() }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(key, view, token) {
        if (first[0]) {
            first[0] = false
            return@LaunchedEffect
        }
        HighRefresh.requestVote(token, view)
        delay(700)
        HighRefresh.clearVote(token, view)
    }
    DisposableEffect(view, token) {
        onDispose { HighRefresh.clearVote(token, view) }
    }
}
