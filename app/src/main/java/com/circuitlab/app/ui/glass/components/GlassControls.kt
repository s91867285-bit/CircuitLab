package com.circuitlab.app.ui.glass.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ui.common.rememberAccentColor
import com.circuitlab.app.ui.glass.engine.GlassMorphMath
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.glass.engine.GlassSpringKind
import com.circuitlab.app.ui.perf.FrameRateManager
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.LabTextFormat
import com.circuitlab.app.ui.theme.Tokens
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * V23 玻璃组件层 · 基础控件：Button 膨胀弯曲、ActionButton 液滴
 * 熔合、Tabs 透镜旅行放大、Badge 文字穿玻璃、SlideToConfirm 玻璃
 * 拇指、Switch 旋钮玻璃化、Checkbox 玻璃盖。全部参数/弹簧/形态
 * 走 [GlassEngine] + [GlassMorphMath]，语义色由调用方 tint 传入、
 * 不被主题色覆盖；点击松手立即触发，动画不阻塞功能。
 */


/**
 * 玻璃按钮：按下膨胀 + 表面折射弯曲增强（pressFraction 驱动
 * rim/反光），松手弹簧回弹。[containerColor] 为空时深墨蓝玻璃，
 * 非空为该色玻璃（主按钮传主题色、危险传危险红，语义保留）。
 */
@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color? = null,
    contentColor: Color = LabColors.TextPrimary,
    role: GlassRole = GlassRole.BUTTON
) {
    val pressSource = remember { MutableInteractionSource() }
    // disabled 点按半幅膨胀（clickable enabled=false 不发按压交互）
    val disabledTouch = remember { mutableStateOf(false) }
    val fraction = rememberGlassPressFraction(pressSource, role, disabledTouch)
    Box(
        modifier
            .heightIn(min = Tokens.Touch.comfortable)
            .widthIn(min = Tokens.Touch.comfortable)
            .glassPressScale(fraction, role)
            .liquidDisabledTouch(enabled, disabledTouch)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .glassSurface(
                role = role,
                cornerRadiusDp = 999f,
                tint = containerColor,
                pressFraction = { fraction.value }
            )
            .clickable(
                interactionSource = pressSource, indication = null,
                enabled = enabled, role = Role.Button
            ) { runCatching { onClick() } }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            color = contentColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * 主行动按钮（视频 ActionButton）：右侧箭头是一颗独立液滴，
 * 完成态 [done] 时液滴靠拢、颈部拉伸、整颗熔进按钮，标签切换
 * 为完成文案 + 对勾；未完成时点按触发 [onClick]（松手立即）。
 */
@Composable
fun GlassActionButton(
    label: String,
    doneLabel: String,
    done: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color? = null,
    contentColor: Color = LabColors.TextPrimary
) {
    val pressSource = remember { MutableInteractionSource() }
    val disabledTouch = remember { mutableStateOf(false) }
    val fraction = rememberGlassPressFraction(
        pressSource, GlassRole.ACTION_BUTTON, disabledTouch
    )
    val melt by rememberGatedFloatAsState(
        targetValue = if (done) 1f else 0f,
        animationSpec = glassSpring(GlassSpringKind.POP)
    )
    val morph = remember { FloatArray(3) }
    val degraded = rememberGlassMotionDegraded()
    Box(
        modifier
            .heightIn(min = Tokens.Touch.comfortable)
            .glassPressScale(fraction, GlassRole.ACTION_BUTTON)
            .liquidDisabledTouch(enabled, disabledTouch)
            .graphicsLayer {
                alpha = if (enabled) 1f else 0.45f
                if (!degraded) {
                    GlassMorphMath.actionDropletMelt(melt, morph)
                    scaleX *= morph[2]
                }
            }
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .glassSurface(
                role = GlassRole.ACTION_BUTTON,
                cornerRadiusDp = 999f,
                tint = containerColor,
                pressFraction = { fraction.value }
            )
            .clickable(
                interactionSource = pressSource, indication = null,
                enabled = enabled, role = Role.Button
            ) { runCatching { onClick() } }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (done) doneLabel else label,
                style = MaterialTheme.typography.titleMedium,
                color = contentColor,
                maxLines = 1
            )
            Spacer(Modifier.width(10.dp))
            // 箭头液滴：独立圆滴 → 靠拢拉颈 → 熔入消失，对勾浮现
            Box(
                Modifier.size(26.dp).graphicsLayer {
                    GlassMorphMath.actionDropletMelt(melt, morph)
                    if (degraded) {
                        // 降级：液滴不靠拢拉颈，只随完成态淡出
                        alpha = 1f - GlassMorphMath.clamp01(melt)
                    } else {
                        translationX = morph[0] * 14.dp.toPx()
                        val s = morph[1].coerceAtLeast(0.001f)
                        scaleX = s
                        scaleY = s
                        alpha = if (morph[1] <= 0.02f) 0f else 1f
                    }
                }
                    .clip(CircleShape)
                    .glassSurface(
                        role = GlassRole.ACTION_BUTTON,
                        cornerRadiusDp = 999f,
                        tint = contentColor.copy(alpha = 0.25f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text("→", color = contentColor, style = MaterialTheme.typography.titleMedium)
            }
            if (melt > 0.55f) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(20.dp).graphicsLayer {
                        val s = ((melt - 0.55f) / 0.45f).coerceIn(0f, 1f)
                        if (!degraded) {
                            scaleX = s
                            scaleY = s
                        }
                        alpha = s
                    }
                )
            }
        }
    }
}

/** 玻璃芯片（实验室操作芯片/建议芯片共用）：语义色 tint 保留。 */
@Composable
fun GlassChip(
    text: String,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    filled: Boolean = false,
    accent: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val themeAccent = rememberAccentColor()
    val tint = when {
        danger -> Tokens.Colors.Danger
        filled -> accent ?: themeAccent
        else -> null
    }
    val pressSource = remember { MutableInteractionSource() }
    val disabledTouch = remember { mutableStateOf(false) }
    val fraction = rememberGlassPressFraction(
        pressSource, GlassRole.CHIP, disabledTouch
    )
    Box(
        modifier
            .heightIn(min = Tokens.Touch.min)
            .widthIn(min = Tokens.Touch.min)
            .glassPressScale(fraction, GlassRole.CHIP)
            .liquidDisabledTouch(enabled, disabledTouch)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .glassSurface(
                role = GlassRole.CHIP,
                cornerRadiusDp = 999f,
                tint = tint?.copy(alpha = if (filled || danger) 1f else 0.35f),
                pressFraction = { fraction.value }
            )
            .clickable(
                interactionSource = pressSource, indication = null,
                enabled = enabled, role = Role.Button
            ) { runCatching { onClick() } }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            // danger 底是实色 Danger（tint alpha=1）：字必须深墨色粗体，
            // 旧版 Danger 红字压同色红底，删除键几乎看不见。filled 同理。
            color = when {
                danger || filled -> Tokens.Colors.Background
                else -> LabColors.TextPrimary
            },
            fontWeight = if (danger || filled) {
                FontWeight.Bold
            } else {
                FontWeight.Medium
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 玻璃圆形图标钮（返回/关闭/清除/发送等）：膨胀最明显一档。 */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    containerColor: Color? = null,
    enabled: Boolean = true,
    sizeDp: Int = 44
) {
    val accent = rememberAccentColor()
    val pressSource = remember { MutableInteractionSource() }
    val disabledTouch = remember { mutableStateOf(false) }
    val fraction = rememberGlassPressFraction(
        pressSource, GlassRole.ICON_BUTTON, disabledTouch
    )
    Box(
        modifier
            .size(sizeDp.dp)
            .glassPressScale(fraction, GlassRole.ICON_BUTTON)
            .liquidDisabledTouch(enabled, disabledTouch)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .clip(CircleShape)
            .glassSurface(
                role = GlassRole.ICON_BUTTON,
                cornerRadiusDp = 999f,
                tint = containerColor,
                pressFraction = { fraction.value }
            )
            .clickable(
                interactionSource = pressSource, indication = null,
                enabled = enabled, role = Role.Button
            ) { runCatching { onClick() } }
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = tint ?: accent,
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * 数量徽标（文字穿玻璃）：胶囊玻璃面 + 逐字边缘弯曲（靠两端
 * 圆弧的字符下沉微缩，中间平直），选中时主题色玻璃。
 */
@Composable
fun GlassBadge(
    count: Int,
    accent: Color,
    modifier: Modifier = Modifier,
    selected: Boolean = false
) {
    val text = LabTextFormat.countBadge(count)
    val bend = remember { FloatArray(2) }
    val degraded = rememberGlassMotionDegraded()
    Box(
        modifier
            .heightIn(min = 20.dp)
            .widthIn(min = 24.dp)
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .glassSurface(
                role = GlassRole.BADGE,
                cornerRadiusDp = 999f,
                tint = if (selected) accent else Tokens.Colors.SelectedContainer
            )
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Row {
            text.forEachIndexed { index, ch ->
                GlassMorphMath.badgeCharBend(index, text.length, bend)
                val bendY = bend[0]
                val bendScale = bend[1]
                Text(
                    ch.toString(),
                    style = Tokens.Type.caption,
                    color = if (selected) Tokens.Colors.Background
                    else LabColors.TextSecondary,
                    maxLines = 1,
                    modifier = Modifier.graphicsLayer {
                        if (!degraded) {
                            translationY = bendY * 12.dp.toPx()
                            scaleX = bendScale
                            scaleY = bendScale
                        }
                    }
                )
            }
        }
    }
}

/**
 * 分段 Tabs（透镜放大旅行）：选中透镜在段间弹簧旅行、经过的
 * 标签被放大、拖动可擦洗选段、松手按最近段立即触发。
 * [badges] 非空时每段带数量徽标（记录页）。
 */
@Composable
fun GlassTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    badges: List<Int>? = null,
    accent: Color? = null
) {
    val themeAccent = accent ?: rememberAccentColor()
    val count = labels.size.coerceAtLeast(1)
    val selected = selectedIndex.coerceIn(0, count - 1)
    val position = remember { Animatable(selected.toFloat()) }
    val degraded = rememberGlassMotionDegraded()
    var dragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val stretch = remember { FloatArray(2) }
    // 拖动 snap 协程只保留最新一份：此前每个 MOVE 新建协程
    // 排队 snap，快速拖动时旧位置逐个执行造成追赶延迟。
    val snapJob = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    LaunchedEffect(selected, dragging) {
        if (!dragging && abs(position.value - selected) > 0.001f) {
            // 透镜旅行同样过帧门（此前裸 animateTo 满帧）
            FrameRateManager.gated {
                position.animateTo(
                    selected.toFloat(), glassSpring(GlassSpringKind.LENS_TRAVEL)
                )
            }
        }
    }
    // 固定栏高：旧版 heightIn(min) + 透镜 fillMaxHeight 在
    // 详情抽屉等高约束父级里把整栏撑满，透镜变巨型圆遮挡。
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(if (badges != null) 68.dp else 52.dp)
            // 整栏按下膨胀（同胶囊栏口径）：点按探测器松手才触发，
            // 静止按住此前无反馈；被动观察不消费，透镜钳制/松手
            // 立即选段/拖动擦洗原样，透镜随整栏一起缩放不越界。
            .liquidTouchPress(GlassRole.CAPSULE_BAR)
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .glassSurface(role = GlassRole.CAPSULE_BAR, cornerRadiusDp = 999f)
            .padding(4.dp)
    ) {
        val density = LocalDensity.current
        val segmentWidth = maxWidth / count
        val segmentPx = with(density) { segmentWidth.toPx() }
        // 旅行透镜：位置/拉伸/放大全部由引擎形态数学驱动
        Box(
            Modifier
                .offset {
                    IntOffset(
                        (position.value * segmentPx).roundToInt(), 0
                    )
                }
                .width(segmentWidth)
                .fillMaxHeight()
                .graphicsLayer {
                    if (!degraded) {
                        GlassMorphMath.lensTravelStretch(position.velocity, out = stretch)
                        scaleX = stretch[0].coerceIn(1f, 1.12f)
                        scaleY = stretch[1].coerceIn(0.92f, 1f)
                    }
                }
                .clip(RoundedCornerShape(Tokens.Radius.pill))
                .glassSurface(
                    role = GlassRole.TABS_LENS,
                    cornerRadiusDp = 999f,
                    tint = themeAccent.copy(alpha = 0.55f)
                )
        )
        Row(
            Modifier.fillMaxWidth()
                // 统一手势：点按松手立即选段；横拖擦洗透镜、松手选
                // 最近段。两探测器并存，拖动过阈值后点按自动取消，
                // 不再与每段 clickable 打架/重复触发。
                .pointerInput(count, segmentPx) {
                    detectTapGestures { offset ->
                        val target = (offset.x / segmentPx).toInt()
                            .coerceIn(0, count - 1)
                        runCatching { onSelect(target) }
                    }
                }
                .pointerInput(count, segmentPx) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            snapJob[0]?.cancel()
                            snapJob[0] = scope.launch {
                                position.snapTo(
                                    (offset.x / segmentPx - 0.5f)
                                        .coerceIn(0f, (count - 1).toFloat())
                                )
                            }
                        },
                        onDragEnd = {
                            dragging = false
                            val target = position.value.roundToInt()
                                .coerceIn(0, count - 1)
                            runCatching { onSelect(target) }
                        },
                        onDragCancel = { dragging = false },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            snapJob[0]?.cancel()
                            snapJob[0] = scope.launch {
                                position.snapTo(
                                    (change.position.x / segmentPx - 0.5f)
                                        .coerceIn(0f, (count - 1).toFloat())
                                )
                            }
                        }
                    )
                }
        ) {
            labels.forEachIndexed { index, label ->
                val isSelected = index == selected
                // 带徽标时标签与徽标纵排：360dp 三段每段约 106dp，
                // 横排「学习记录+徽标」在 1.0x 已挤、1.3x 必截断。
                Column(
                    Modifier
                        .width(segmentWidth)
                        .heightIn(min = Tokens.Touch.min)
                        .semantics {
                            this.selected = isSelected
                            contentDescription = label
                            onClick(label) {
                                runCatching { onSelect(index) }
                                true
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        label,
                        color = if (isSelected) themeAccent else LabColors.TextSecondary,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer {
                            if (degraded) return@graphicsLayer
                            val magnify = GlassMorphMath.lensTravelMagnify(
                                position.value,
                                restMagnify = 1f,
                                travelMagnify = 1.14f
                            )
                            val nearLens = 1f -
                                abs(position.value - index).coerceIn(0f, 1f)
                            val s = 1f + (magnify - 1f) * nearLens
                            scaleX = s
                            scaleY = s
                        }
                    )
                    val badge = badges?.getOrNull(index)
                    if (badge != null) {
                        Spacer(Modifier.height(2.dp))
                        GlassBadge(badge, themeAccent, selected = isSelected)
                    }
                }
            }
        }
    }
}

/**
 * 滑动确认（玻璃拇指）：拖拇指到轨道末端确认，拖动中拇指拉伸
 * 变宽、接近末端被吸住；未过阈值松手弹簧回弹。危险操作专用
 * （清空画布/清除 Key），无障碍提供等价点击动作。
 */
@Composable
fun GlassSlideToConfirm(
    label: String,
    doneLabel: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = true,
    enabled: Boolean = true
) {
    val accent = rememberAccentColor()
    val tint = if (danger) Tokens.Colors.Danger else accent
    val progressState = remember(label) { mutableFloatStateOf(0f) }
    var progress by progressState
    var confirmed by remember(label) { mutableStateOf(false) }
    var dragging by remember(label) { mutableStateOf(false) }
    // 进度只在 layout/draw 阶段读（见下方填充与拇指），
    // 拖动/回弹逐帧不重组整个滑动确认控件。
    val animatedState = rememberGatedFloatAsState(
        targetValue = progress,
        animationSpec = glassSpring(GlassSpringKind.TOGGLE)
    )
    val degraded = rememberGlassMotionDegraded()
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            // 整轨按下膨胀：点轨道/disabled/已确认此前静默无反馈；
            // 被动观察不消费，拇指拖动拉伸与松手确认原样。
            .liquidTouchPress(GlassRole.BUTTON)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .glassSurface(
                role = GlassRole.SLIDE_CONFIRM,
                cornerRadiusDp = 999f,
                tint = tint.copy(alpha = 0.35f)
            )
            .semantics {
                contentDescription = label
                onClick(label) {
                    if (enabled && !confirmed) {
                        confirmed = true
                        progress = 1f
                        runCatching { onConfirm() }
                    }
                    true
                }
            }
    ) {
        val density = LocalDensity.current
        val trackPx = with(density) { maxWidth.toPx() }
        val thumbPx = with(density) { 48.dp.toPx() }
        val travelPx = (trackPx - thumbPx - with(density) { 8.dp.toPx() })
            .coerceAtLeast(1f)
        // 进度填充（拇指身后被点亮的轨道）：宽度在 layout 阶段
        // 按进度状态量取，逐帧只重排不重组，视觉宽度不变。
        Box(
            Modifier
                .fillMaxHeight()
                .layout { measurable, constraints ->
                    val frac = if (dragging) progressState.floatValue
                        else animatedState.value
                    val w = (constraints.maxWidth * frac).roundToInt()
                        .coerceIn(0, constraints.maxWidth)
                    val placeable = measurable.measure(
                        constraints.copy(minWidth = w, maxWidth = w)
                    )
                    layout(w, placeable.height) {
                        placeable.placeRelative(0, 0)
                    }
                }
                .clip(RoundedCornerShape(Tokens.Radius.pill))
                .background(tint.copy(alpha = 0.45f))
        )
        Text(
            if (confirmed) doneLabel else label,
            style = MaterialTheme.typography.titleMedium,
            color = LabColors.TextPrimary,
            modifier = Modifier.align(Alignment.Center)
        )
        // 玻璃拇指：拖动中直接跟手（不经弹簧防拉扯），松手回弹/确认走弹簧
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset {
                    val displayProgress = if (dragging) progressState.floatValue
                        else animatedState.value
                    IntOffset((4.dp.toPx() + displayProgress * travelPx).roundToInt(), 0)
                }
                .size(48.dp)
                .graphicsLayer {
                    if (!degraded) {
                        val displayProgress = if (dragging) progressState.floatValue
                            else animatedState.value
                        val stretch = GlassMorphMath.slideThumbStretch(
                            displayProgress, dragging
                        )
                        scaleX = stretch
                        scaleY = 1f / kotlin.math.sqrt(stretch)
                    }
                }
                .clip(CircleShape)
                .glassSurface(
                    role = GlassRole.SLIDE_CONFIRM,
                    cornerRadiusDp = 999f,
                    tint = tint,
                    pressFraction = { if (dragging) 1f else 0f }
                )
                .pointerInput(enabled, confirmed) {
                    if (!enabled || confirmed) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = {
                            dragging = false
                            if (GlassMorphMath.slideConfirmDone(progress)) {
                                confirmed = true
                                progress = 1f
                                runCatching { onConfirm() }
                            } else {
                                progress = 0f
                            }
                        },
                        onDragCancel = {
                            dragging = false
                            if (!confirmed) progress = 0f
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            progress = (progress + dragAmount / travelPx)
                                .coerceIn(0f, 1f)
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            if (confirmed) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = Tokens.Colors.Background,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                Row {
                    Icon(
                        Icons.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = Tokens.Colors.Background,
                        modifier = Modifier.size(20.dp)
                    )
                    Icon(
                        Icons.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = Tokens.Colors.Background,
                        modifier = Modifier.size(20.dp).offset(x = (-12).dp)
                    )
                }
            }
        }
    }
}

/**
 * 玻璃开关：旋钮穿越时膨胀成清澈玻璃、落定变实心（视频 Switch
 * 「knob swells into clear glass as it crosses, then settles」）。
 * 语义色 [accent] 为开态轨道色（实验室电流青绿等不被主题覆盖）。
 */
@Composable
fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    enabled: Boolean = true
) {
    val themeAccent = rememberAccentColor()
    val track = accent ?: themeAccent
    val progress by rememberGatedFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = glassSpring(GlassSpringKind.TOGGLE)
    )
    val knob = remember { FloatArray(2) }
    val degraded = rememberGlassMotionDegraded()
    val pressSource = remember { MutableInteractionSource() }
    // 触摸区 54×44dp（≥44 下限），视觉轨道仍 54×32dp 居中不放大
    Box(
        modifier
            .size(width = 54.dp, height = Tokens.Touch.min)
            // 整颗开关按下膨胀（旋钮穿越膨胀之外补按压反馈）
            .liquidPress(
                pressSource, GlassRole.CHIP,
                enabled = enabled && onCheckedChange != null
            )
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .toggleable(
                value = checked,
                interactionSource = pressSource,
                indication = null,
                enabled = enabled && onCheckedChange != null,
                role = Role.Switch
            ) { runCatching { onCheckedChange?.invoke(it) } },
        contentAlignment = Alignment.Center
    ) {
      Box(
        Modifier
            .size(width = 54.dp, height = 32.dp)
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .glassSurface(
                role = GlassRole.SWITCH_KNOB,
                cornerRadiusDp = 999f,
                tint = lerp(
                    LabColors.SurfaceVariant, track,
                    GlassMorphMath.clamp01(progress)
                )
            )
            .padding(3.dp)
      ) {
        BoxWithConstraints(Modifier.fillMaxWidth().fillMaxHeight()) {
            val density = LocalDensity.current
            val travelPx = with(density) { (maxWidth - 26.dp).toPx() }
            GlassMorphMath.switchKnobGlass(progress, knob)
            if (degraded) {
                // 降级：旋钮不膨胀玻璃化，实心平移落定
                knob[0] = 0f; knob[1] = 1f
            }
            Box(
                Modifier
                    .offset {
                        IntOffset(
                            (GlassMorphMath.clamp01(progress) * travelPx).roundToInt(), 0
                        )
                    }
                    .size(26.dp)
                    .graphicsLayer {
                        scaleX = knob[1]
                        scaleY = knob[1]
                    }
                    .clip(CircleShape)
                    .glassSurface(
                        role = GlassRole.SWITCH_KNOB,
                        cornerRadiusDp = 999f,
                        tint = lerp(
                            if (checked) Tokens.Colors.Background
                            else LabColors.TextSecondary,
                            Color.White.copy(alpha = 0.35f),
                            knob[0]
                        ),
                        pressFraction = { knob[0] }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (progress > 0.5f) Icons.Filled.Check else Icons.Filled.Close,
                    contentDescription = null,
                    tint = lerp(track, Color.White, knob[0]),
                    modifier = Modifier.size(14.dp)
                )
            }
        }
      }
    }
}

/**
 * 玻璃盖复选框：标记在清澈玻璃盖下两段画出，按下盖子膨胀
 * （视频 Checkbox「mark draws itself beneath a clear cap」）。
 * [round] 为单选圆盖形态（排布形式等单选打勾）。
 */
@Composable
fun GlassCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    enabled: Boolean = true,
    round: Boolean = false,
    contentDescription: String? = null
) {
    val themeAccent = rememberAccentColor()
    val tint = accent ?: themeAccent
    val pressSource = remember { MutableInteractionSource() }
    val disabledTouch = remember { mutableStateOf(false) }
    val fraction = rememberGlassPressFraction(
        pressSource, GlassRole.CHECKBOX_CAP, disabledTouch
    )
    val checkProgress by rememberGatedFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = glassSpring(GlassSpringKind.TOGGLE)
    )
    val cap = remember { FloatArray(3) }
    val degraded = rememberGlassMotionDegraded()
    GlassMorphMath.checkboxCap(fraction.value, checkProgress, cap)
    if (degraded) cap[0] = 1f // 降级：玻璃盖不膨胀
    val corner = if (round) 999f else 8f
    Box(
        modifier
            .size(Tokens.Touch.min)
            // disabled/纯指示（onCheckedChange=null）点按半幅膨胀；
            // 父行 clickable 已消费的触摸不触发（见 liquidDisabledTouch）
            .liquidDisabledTouch(
                enabled && onCheckedChange != null, disabledTouch
            )
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .toggleable(
                value = checked,
                interactionSource = pressSource,
                indication = null,
                enabled = enabled && onCheckedChange != null,
                role = if (round) Role.RadioButton else Role.Checkbox
            ) { runCatching { onCheckedChange?.invoke(it) } }
            .semantics {
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(26.dp)
                .graphicsLayer {
                    scaleX = cap[0]
                    scaleY = cap[0]
                }
                .clip(RoundedCornerShape(corner.dp))
                .glassSurface(
                    role = GlassRole.CHECKBOX_CAP,
                    cornerRadiusDp = corner,
                    tint = lerp(
                        LabColors.SurfaceVariant, tint,
                        GlassMorphMath.clamp01(checkProgress)
                    ),
                    pressFraction = { fraction.value }
                ),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(16.dp)) {
                val stroke = 2.4.dp.toPx()
                val p0 = Offset(size.width * 0.16f, size.height * 0.54f)
                val p1 = Offset(size.width * 0.42f, size.height * 0.80f)
                val p2 = Offset(size.width * 0.86f, size.height * 0.22f)
                if (cap[1] > 0f) {
                    drawLine(
                        color = Tokens.Colors.Background,
                        start = p0,
                        end = Offset(
                            p0.x + (p1.x - p0.x) * cap[1],
                            p0.y + (p1.y - p0.y) * cap[1]
                        ),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }
                if (cap[2] > 0f) {
                    drawLine(
                        color = Tokens.Colors.Background,
                        start = p1,
                        end = Offset(
                            p1.x + (p2.x - p1.x) * cap[2],
                            p1.y + (p2.y - p1.y) * cap[2]
                        ),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}
