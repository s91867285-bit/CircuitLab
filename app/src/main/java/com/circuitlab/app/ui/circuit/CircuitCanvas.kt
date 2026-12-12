package com.circuitlab.app.ui.circuit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.theme.LabColors
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 自动布局：元件沿椭圆排布（电源在左），返回归一化坐标 0..1。
 * 编辑器已有坐标时通过 [CircuitCanvas] 的 positions 参数传入，不用此函数。
 */
fun autoLayoutPositions(circuit: Circuit): Map<String, Offset> {
    val ordered = circuit.components
        .filter { it.id.isNotBlank() }.distinctBy { it.id }.take(200)
        .sortedBy { if (it.type == ComponentType.POWER_SOURCE) 0 else 1 }
    val n = ordered.size
    if (n == 0) return emptyMap()
    if (n == 1) return mapOf(ordered[0].id to Offset(0.5f, 0.5f))
    return ordered.mapIndexed { i, c ->
        val angle = PI + i * 2.0 * PI / n
        c.id to Offset(
            (0.5 + 0.34 * cos(angle)).toFloat(),
            (0.5 + 0.32 * sin(angle)).toFloat()
        )
    }.toMap()
}

/** 画布显式导线（实验室传入，带 id 可点选/删除）；不传时按同节点端子自动连线。 */
data class CanvasWire(
    val id: String,
    val fromComponent: String,
    val fromTerminalA: Boolean,
    val toComponent: String,
    val toTerminalA: Boolean
)

/**
 * 课本标签风格：字母+数字编号转斜体下标形式，如 R1→R₁、V2→V₂、RP1→RP₁、S1→S₁。
 * 中文标签（电源等）原样返回。绘制时再配 FontStyle.Italic。
 */
fun textbookLabel(label: String): String {
    val trimmed = label.trim()
    if (trimmed.length < 2) return trimmed
    var split = trimmed.length
    while (split > 0 && trimmed[split - 1].isDigit()) split--
    if (split == 0 || split == trimmed.length) return trimmed
    val head = trimmed.substring(0, split)
    if (!head.all { it.isLetter() && it.code < 128 }) return trimmed
    val subs = "₀₁₂₃₄₅₆₇₈₉"
    val sb = StringBuilder(head)
    for (i in split until trimmed.length) sb.append(subs[trimmed[i] - '0'])
    return sb.toString()
}

// ==================== 帧率优化：场景缓存 / 静态层 / 文本缓存 ====================

/** 文本测量缓存：同一文本+字号档+字重+颜色+斜体只测一次（缩放时字号按 0.5sp 分档）。 */
private class TextCache {
    private data class Key(
        val text: String, val sizeBucket: Int, val weight: Int,
        val italic: Boolean, val colorValue: ULong
    )

    private val map = HashMap<Key, TextLayoutResult>()

    fun layout(
        measurer: TextMeasurer, text: String, fontSizeSp: Float,
        weight: FontWeight, italic: Boolean, color: Color
    ): TextLayoutResult {
        val bucket = (fontSizeSp * 2f).roundToInt().coerceAtLeast(2)
        val key = Key(text, bucket, weight.weight, italic, color.value)
        map[key]?.let { return it }
        if (map.size > 512) map.clear()
        val layout = measurer.measure(
            text.take(80),
            TextStyle(
                color = color,
                fontSize = (bucket / 2f).sp,
                fontWeight = weight,
                fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal
            )
        )
        map[key] = layout
        return layout
    }
}

/** 一根导线的预计算绘制数据（几何/电流/颜色在场景构建时定版，每帧零计算）。 */
private class SceneWire(
    val points: FloatArray,      // x,y,x,y... 屏幕像素
    val cumLen: FloatArray,      // 每段起点累计长度
    val totalLen: Float,
    val current: Double,
    val forward: Boolean,
    val energized: Boolean,
    val grow: Float,
    val color: Color,
    val width: Float,
    val selected: Boolean
)

/** 一个元件的预计算绘制数据（含标签避让结果、端子状态、数值文本）。 */
private class SceneComponent(
    val comp: CircuitComponent,
    val center: Offset,
    val a: Offset,
    val b: Offset,
    val compScale: Float,
    val alpha: Float,
    val energized: Boolean,
    val connectedCount: Int,
    val resultPower: Double?,
    val resultCurrent: Double?,
    val isSelected: Boolean,
    val isHighlighted: Boolean,
    val uncertain: Boolean,
    val pendingA: Boolean,
    val pendingB: Boolean,
    val termAConnected: Boolean,
    val termBConnected: Boolean,
    val termAWireCount: Int,
    val termBWireCount: Int,
    val valueText: String?,
    val valueCenter: Offset?,
    val nameText: String,
    val nameCenter: Offset?
)

/** 整幅静态场景：拓扑/参数/缩放不变时复用，静态层据此渲染进离屏 Bitmap。 */
private class Scene(
    val wires: List<SceneWire>,
    val crossings: FloatArray,   // x,y,x,y...
    val comps: List<SceneComponent>,
    val shortCircuit: Boolean,
    val bannerText: String?,
    val bannerColor: Color,
    val empty: Boolean,
    val placementActive: Boolean,
    val terminalClickable: Boolean,
    val showGrid: Boolean,
    val wiringMode: Boolean,
    val scale: Float,
    val pan: Offset,
    val strokeScale: Float,
    val fontScale: Float,
    val energizedWireCount: Int
)

/**
 * 画布缓存持有者（remember 一份，跨帧存活）：
 * - scene/bitmap：静态层缓存，输入不变不重建、不重绘；
 * - quality：粒子自适应档位（0=全量 … 3=最省），由帧时钟按帧时间升降；
 * - arrowPath：粒子/滑片箭头复用路径，每帧零分配。
 */
private class CanvasCache {
    var scene: Scene? = null
    var sceneInputs: List<Any?>? = null
    var bitmap: ImageBitmap? = null
    var bitmapCanvas: Canvas? = null
    var bitmapValid: Boolean = false
    var lastRebuildNanos: Long = 0L
    var rebuildStreak: Int = 0
    val textCache = TextCache()
    val arrowPath = Path()
    var quality: Int = 0
    var frameEmaMs: Float = 16f
    var qualityCooldown: Int = 0
}

private val IdleWireColor = Color(0xFF9FB2CC)   // 课本黑线在深底上的浅线
private val LiveWireColor = Color(0xFF35C4B5)   // 通电青（与未通电区分）
private val CanvasBg = Color(0xFF0D1526)
private val DashShort = PathEffect.dashPathEffect(floatArrayOf(10f, 7f))
private val DashBox = PathEffect.dashPathEffect(floatArrayOf(7f, 6f))
private val DashUncertain = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))

/**
 * V5 画布尺寸契约：课本符号（含引线）宽 72dp、高 ≥32dp；
 * 端子视觉直径 10dp、触控直径 44dp；导线/符号线宽 2dp；缩放 0.5–3x。
 * 画布禁用 blur（无 RenderEffect/Modifier.blur，光晕只用实色填充表达亮度）。
 */
private val TerminalHalfDp = 36.dp      // 元件中心到端子：符号总宽 72dp
private val BodyHalfDp = 24.dp          // 符号本体半宽：本体 48dp
private val TerminalVisualRadiusDp = 5.dp   // 端子视觉直径 10dp
private val TerminalTouchRadiusDp = 22.dp   // 端子触控直径 44dp
private val WireSnapRadiusDp = 24.dp        // 拖拽连线吸附半径
private const val MIN_SCALE = 0.5f
private const val MAX_SCALE = 3f
private val SelectedOutline = Color(0xFF38BDF8) // 选中青蓝描边（无绿光晕）

/** 拖拽连线橡皮筋状态（只在绘制期读，拖动不触发重组）。 */
private class WireDragState(
    val fromId: String,
    val fromA: Boolean,
    val current: Offset,
    val snapId: String?,
    val snapA: Boolean
)

/**
 * 电路画布：课本标准符号电路图 + 实时模拟标注 + 编辑手势。
 *
 * 符号（中国初中课本）：电阻=空心矩形框、滑动变阻器=矩形框+滑片 P 箭头、
 * 电灯=圆圈内叉、电表=圆圈 A/V、开关=闸刀斜线、电源=长正短负竖线；
 * 导线横平竖直浅线、连接节点实心圆点、交叉跨线桥、未连接端子空心环；
 * 标签斜体+下标（R₁/V₁/S₁），带底衬自动避让，绝不重叠。
 *
 * 帧率：静态层（网格/导线/符号/标签/光晕）缓存进离屏 Bitmap，
 * 拓扑/参数/缩放/平移不变时每帧只贴图 + 画动态层（电流粒子/待连脉冲）；
 * 相位/缩放/平移状态只在绘制期读取，不触发整页重组；
 * 粒子数量按支路电流与帧时间自适应，掉帧自动减粒子/隔帧推进相位。
 *
 * 手势：双指缩放 0.5–3x（绕双指中心）/平移、单指拖元件、拖变阻器滑片改阻值、
 * 拖端子橡皮筋连线（24dp 吸附）或点选两端子连线、点导线选中、
 * 点空白取消/放置落点、双击空白复位视图。
 * V5 契约：符号 ≥56×32dp（实际 72dp 宽）、线宽 2dp、选中青蓝描边无绿光晕、
 * 端子视觉 10dp/触控 44dp 三态、粒子弧长匀速 speed=clamp(k·I)、
 * 灯泡亮度 sqrt 映射+超额定警告、画布禁 blur、单 Canvas 静态缓存/动态分离。
 *
 * @param animationPhase 外部电流动画相位 0..1；null 时内部单时钟驱动，
 *        [stepSignal] 变化时单步前进，[resetSignal] 变化时相位归零。
 * @param viewportResetSignal 变化时动画复位缩放/平移。
 * @param deletingIds/deletingWireIds 正在删除（缩小淡出动画中）的元件/导线。
 * @param connectedTerminalKeys 已连接端子键集合（"id#A"）；null 时按节点推导。
 */
@Composable
fun CircuitCanvas(
    circuit: Circuit,
    modifier: Modifier = Modifier,
    solution: CircuitSolution? = null,
    positions: Map<String, Offset> = emptyMap(),
    highlightedIds: Set<String> = emptySet(),
    selectedId: String? = null,
    animationPhase: Float? = null,
    showValues: Boolean = true,
    interactive: Boolean = true,
    pendingTerminal: Pair<String, Boolean>? = null,
    explicitWires: List<CanvasWire>? = null,
    selectedWireId: String? = null,
    placementActive: Boolean = false,
    showLabels: Boolean = true,
    animationEnabled: Boolean = true,
    animationRunning: Boolean = true,
    animationSpeed: Float = 1f,
    stepSignal: Int = 0,
    resetSignal: Int = 0,
    viewportResetSignal: Int = 0,
    deletingIds: Set<String> = emptySet(),
    deletingWireIds: Set<String> = emptySet(),
    connectedTerminalKeys: Set<String>? = null,
    showGrid: Boolean = true,
    wiringMode: Boolean = false,
    fitSignal: Int = 0,
    focusComponentId: String? = null,
    focusSignal: Int = 0,
    focusBottomInsetFraction: Float = 0f,
    changedComponentId: String? = null,
    changedSignal: Int = 0,
    onComponentClick: ((String) -> Unit)? = null,
    onTerminalClick: ((String, Boolean) -> Unit)? = null,
    onComponentDrag: ((String, Offset) -> Unit)? = null,
    onComponentDragEnd: ((String) -> Unit)? = null,
    onRheostatDrag: ((String, Double) -> Unit)? = null,
    onWireClick: ((String) -> Unit)? = null,
    onTerminalDragConnect: ((String, Boolean, String, Boolean) -> Unit)? = null,
    onCanvasTapAt: ((Offset) -> Unit)? = null,
    onBackgroundClick: (() -> Unit)? = null
) {
    val cache = remember { CanvasCache() }
    val safeComponents = remember(circuit) {
        circuit.components.filter { it.id.isNotBlank() }.distinctBy { it.id }.take(200)
    }
    val componentIds = remember(safeComponents) { safeComponents.map { it.id } }
    val autoPositions = remember(componentIds) { autoLayoutPositions(circuit) }
    val safeWires = remember(explicitWires) {
        explicitWires?.filter { it.id.isNotBlank() }?.distinctBy { it.id }?.take(500)
    }
    val hasCurrent = remember(solution) {
        solution != null && solution.fault != CircuitFault.SHORT_CIRCUIT &&
            solution.results.values.any { it.current.isFinite() && abs(it.current) > 1e-4 }
    }

    // 缩放/平移只在绘制期与手势回调中读写，不进组合期 → 手势不触发重组
    val scaleState = remember { mutableFloatStateOf(1f) }
    val panState = remember { mutableStateOf(Offset.Zero) }

    // ---- 电流时钟：单时钟 withFrameNanos 累计秒数；只在绘制期读，不重组整页 ----
    // 粒子按弧长匀速：位移 = 时间 × speed(I)，speed=clamp(k·I)（见动态层），
    // 不再用相位×间距（间距变化会让速度跳变）。外部 animationPhase 0..1
    // 按旧 1.6s 一圈换算成秒，保持调用方兼容。
    val phaseAnim = remember { Animatable(0f) }
    val externalPhaseState = rememberUpdatedState(animationPhase)
    val speedSafe = animationSpeed.let { if (it.isFinite()) it.coerceIn(0.1f, 4f) else 1f }
    val useInternalClock = animationPhase == null
    val pulseNeeded = pendingTerminal != null || wiringMode
    LaunchedEffect(
        animationEnabled, animationRunning, speedSafe, hasCurrent,
        useInternalClock, pulseNeeded
    ) {
        if (!useInternalClock || !animationEnabled || !animationRunning ||
            (!hasCurrent && !pulseNeeded)
        ) {
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        var parity = 0
        var pendingAdvance = 0f
        while (true) {
            val now = withFrameNanos { it }
            val dtMs = ((now - last) / 1_000_000f).coerceIn(0f, 100f)
            last = now
            // 帧时间自适应：EMA 超预算降粒子档，恢复流畅再升回（带冷却防抖）
            cache.frameEmaMs = cache.frameEmaMs * 0.92f + dtMs * 0.08f
            if (cache.qualityCooldown > 0) {
                cache.qualityCooldown--
            } else if (cache.frameEmaMs > 26f && cache.quality < 3) {
                cache.quality++
                cache.qualityCooldown = 45
            } else if (cache.frameEmaMs < 13.5f && cache.quality > 0) {
                cache.quality--
                cache.qualityCooldown = 90
            }
            // 累计秒数（速度倍率在此叠加）；最省档隔帧推进，绘制失效减半。
            // 600s 取模防 Float 精度劣化（位移再对间距取模，无跳变可见）。
            pendingAdvance += dtMs / 1000f * speedSafe
            parity++
            if (cache.quality < 3 || parity % 2 == 0) {
                phaseAnim.snapTo((phaseAnim.value + pendingAdvance).mod(600f))
                pendingAdvance = 0f
            }
        }
    }
    var lastStep by remember { mutableStateOf(stepSignal) }
    LaunchedEffect(stepSignal) {
        if (stepSignal != lastStep) {
            lastStep = stepSignal
            runCatching {
                // 单步前进 0.2s 的电流位移
                phaseAnim.animateTo(phaseAnim.value + 0.2f, tween(220))
                phaseAnim.snapTo(phaseAnim.value.mod(600f))
            }
        }
    }
    var lastReset by remember { mutableStateOf(resetSignal) }
    LaunchedEffect(resetSignal) {
        if (resetSignal != lastReset) {
            lastReset = resetSignal
            runCatching { phaseAnim.snapTo(0f) }
        }
    }

    // ---- 选中缩放脉冲 / 删除淡出 / 新导线生成动画（均只在绘制期读） ----
    val selectPulse = remember { Animatable(1f) }
    LaunchedEffect(selectedId) {
        if (selectedId != null) {
            runCatching {
                selectPulse.snapTo(0.9f)
                selectPulse.animateTo(
                    1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)
                )
            }
        }
    }
    val deletingAlpha by animateFloatAsState(
        if (deletingIds.isEmpty() && deletingWireIds.isEmpty()) 1f else 0.15f,
        tween(220), label = "deletingAlpha"
    )
    val newestWireId = safeWires?.lastOrNull()?.id
    val wireGrow = remember { Animatable(1f) }
    var lastWireId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(newestWireId) {
        if (newestWireId != null && lastWireId != null && newestWireId != lastWireId) {
            runCatching {
                wireGrow.snapTo(0f)
                wireGrow.animateTo(1f, tween(320))
            }
        }
        lastWireId = newestWireId
    }

    var lastViewportReset by remember { mutableStateOf(viewportResetSignal) }
    LaunchedEffect(viewportResetSignal) {
        if (viewportResetSignal != lastViewportReset) {
            lastViewportReset = viewportResetSignal
            val startScale = scaleState.value
            val startPan = panState.value
            val anim = Animatable(0f)
            runCatching {
                anim.animateTo(1f, tween(300)) {
                    scaleState.value = startScale + (1f - startScale) * value
                    panState.value = Offset(
                        startPan.x * (1f - value), startPan.y * (1f - value)
                    )
                }
            }
        }
    }

    // 参数变化高亮：300ms 淡出（动态层描环，不进静态缓存指纹）
    val changedAlpha = remember { Animatable(0f) }
    var lastChangedSignal by remember { mutableStateOf(changedSignal) }
    LaunchedEffect(changedSignal) {
        if (changedSignal != lastChangedSignal) {
            lastChangedSignal = changedSignal
            runCatching {
                changedAlpha.snapTo(1f)
                changedAlpha.animateTo(0f, tween(300))
            }
        }
    }
    val wireDragState = remember { mutableStateOf<WireDragState?>(null) }
    val canvasSizeState = remember { mutableStateOf(IntSize.Zero) }

    // 适应视图：按元件包围盒动画缩放/平移到全部可见（缩放钳 0.5–3x）
    var lastFitSignal by remember { mutableStateOf(fitSignal) }
    LaunchedEffect(fitSignal) {
        if (fitSignal == lastFitSignal) return@LaunchedEffect
        lastFitSignal = fitSignal
        val size = canvasSizeState.value
        if (size.width <= 0 || size.height <= 0 || safeComponents.isEmpty()) {
            return@LaunchedEffect
        }
        val pts = safeComponents.mapNotNull { positions[it.id] ?: autoPositions[it.id] }
            .filter { it.x.isFinite() && it.y.isFinite() }
        if (pts.isEmpty()) return@LaunchedEffect
        val minX = pts.minOf { it.x }; val maxX = pts.maxOf { it.x }
        val minY = pts.minOf { it.y }; val maxY = pts.maxOf { it.y }
        // 包围盒留符号半宽/标签余量（归一化近似）
        val spanX = (maxX - minX).coerceAtLeast(0.12f) + 0.22f
        val spanY = (maxY - minY).coerceAtLeast(0.12f) + 0.30f
        val targetScale = minOf(1f / spanX, 1f / spanY)
            .let { if (it.isFinite()) it.coerceIn(MIN_SCALE, MAX_SCALE) else 1f }
        val centerNorm = Offset((minX + maxX) / 2f, (minY + maxY) / 2f)
        val base = Offset(centerNorm.x * size.width, centerNorm.y * size.height)
        val center = Offset(size.width / 2f, size.height / 2f)
        val targetPan = clampPan(
            center - center - (base - center) * targetScale, size.width, size.height
        )
        val startScale = scaleState.value
        val startPan = panState.value
        val anim = Animatable(0f)
        runCatching {
            anim.animateTo(1f, tween(300)) {
                scaleState.value = startScale + (targetScale - startScale) * value
                panState.value = Offset(
                    startPan.x + (targetPan.x - startPan.x) * value,
                    startPan.y + (targetPan.y - startPan.y) * value
                )
            }
        }
    }

    // Sheet 打开时相机平移：选中元件移到未被遮挡区域的中心，保持可见
    var lastFocusSignal by remember { mutableStateOf(focusSignal) }
    LaunchedEffect(focusSignal) {
        if (focusSignal == lastFocusSignal) return@LaunchedEffect
        lastFocusSignal = focusSignal
        val id = focusComponentId ?: return@LaunchedEffect
        val size = canvasSizeState.value
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        val pos = positions[id] ?: autoPositions[id] ?: return@LaunchedEffect
        if (!pos.x.isFinite() || !pos.y.isFinite()) return@LaunchedEffect
        val inset = focusBottomInsetFraction.let {
            if (it.isFinite()) it.coerceIn(0f, 0.9f) else 0f
        }
        val scale = scaleState.value
        val base = Offset(pos.x * size.width, pos.y * size.height)
        val center = Offset(size.width / 2f, size.height / 2f)
        // 目标点：水平居中，垂直位于可见区（扣除底部 Sheet 遮挡）中心
        val target = Offset(
            size.width / 2f,
            size.height * (1f - inset) / 2f
        )
        val targetPan = clampPan(
            target - center - (base - center) * scale, size.width, size.height
        )
        val startPan = panState.value
        val anim = Animatable(0f)
        runCatching {
            anim.animateTo(1f, tween(280)) {
                panState.value = Offset(
                    startPan.x + (targetPan.x - startPan.x) * value,
                    startPan.y + (targetPan.y - startPan.y) * value
                )
            }
        }
    }

    val textMeasurer = rememberTextMeasurer()
    val latestComponents by rememberUpdatedState(safeComponents)
    val latestPositions by rememberUpdatedState(positions)
    val latestAutoPositions by rememberUpdatedState(autoPositions)
    val latestWires by rememberUpdatedState(safeWires)
    val latestPlacement by rememberUpdatedState(placementActive)
    val latestOnComponentClick by rememberUpdatedState(onComponentClick)
    val latestOnTerminalClick by rememberUpdatedState(onTerminalClick)
    val latestOnComponentDrag by rememberUpdatedState(onComponentDrag)
    val latestOnComponentDragEnd by rememberUpdatedState(onComponentDragEnd)
    val latestOnRheostatDrag by rememberUpdatedState(onRheostatDrag)
    val latestOnWireClick by rememberUpdatedState(onWireClick)
    val latestOnTerminalDragConnect by rememberUpdatedState(onTerminalDragConnect)
    val latestOnCanvasTapAt by rememberUpdatedState(onCanvasTapAt)
    val latestOnBackgroundClick by rememberUpdatedState(onBackgroundClick)

    val shape = RoundedCornerShape(20.dp)
    var canvasModifier = modifier
        .onSizeChanged { canvasSizeState.value = it }
        .fillMaxWidth()
        .height(340.dp)
        .clip(shape)
        .background(CanvasBg)
        .border(
            1.dp,
            when {
                solution?.fault == CircuitFault.SHORT_CIRCUIT -> LabColors.Danger
                placementActive -> LabColors.Primary
                else -> Color.White.copy(alpha = 0.10f)
            },
            shape
        )

    if (interactive) {
        canvasModifier = canvasModifier.pointerInput(Unit) {
            val halfPx = TerminalHalfDp.toPx()
            val terminalHitPx = TerminalTouchRadiusDp.toPx() // 触控直径 44dp
            val snapPx = WireSnapRadiusDp.toPx()            // 吸附半径 24dp
            val sliderHitPx = 28.dp.toPx()
            val wireHitPx = 15.dp.toPx()

            fun posOf(id: String): Offset? {
                val pos = latestPositions[id] ?: latestAutoPositions[id] ?: return null
                return Offset(
                    if (pos.x.isFinite()) pos.x.coerceIn(-1f, 2f) else 0.5f,
                    if (pos.y.isFinite()) pos.y.coerceIn(-1f, 2f) else 0.5f
                )
            }
            fun screenCenter(pos: Offset): Offset {
                val base = Offset(pos.x * size.width, pos.y * size.height)
                val center = Offset(size.width / 2f, size.height / 2f)
                return center + (base - center) * scaleState.value + panState.value
            }
            fun terminalPoint(id: String, isA: Boolean): Offset? {
                val pos = posOf(id) ?: return null
                return screenCenter(pos) +
                    Offset((if (isA) -halfPx else halfPx) * scaleState.value, 0f)
            }
            fun hitTerminal(point: Offset): Pair<String, Boolean>? {
                if (latestOnTerminalClick == null &&
                    latestOnTerminalDragConnect == null
                ) return null
                var best: Pair<String, Boolean>? = null
                var bestDist = terminalHitPx
                for (c in latestComponents) {
                    for (isA in listOf(true, false)) {
                        val p = terminalPoint(c.id, isA) ?: continue
                        val d = (point - p).getDistance()
                        if (d <= bestDist) { bestDist = d; best = c.id to isA }
                    }
                }
                return best
            }
            /** 拖拽连线吸附：24dp 内最近的端子（排除起点端子本身）。 */
            fun snapTerminal(
                point: Offset, exclude: Pair<String, Boolean>
            ): Pair<String, Boolean>? {
                var best: Pair<String, Boolean>? = null
                var bestDist = snapPx
                for (c in latestComponents) {
                    for (isA in listOf(true, false)) {
                        if (c.id == exclude.first && isA == exclude.second) continue
                        val p = terminalPoint(c.id, isA) ?: continue
                        val d = (point - p).getDistance()
                        if (d <= bestDist) { bestDist = d; best = c.id to isA }
                    }
                }
                return best
            }
            fun hitSlider(point: Offset): String? {
                if (latestOnRheostatDrag == null) return null
                val scale = scaleState.value
                for (c in latestComponents.asReversed()) {
                    if (c.type != ComponentType.RHEOSTAT) continue
                    val pos = posOf(c.id) ?: continue
                    val center = screenCenter(pos)
                    val bodyHalf = BodyHalfDp.toPx() * scale
                    val sliderX = center.x - bodyHalf + 2f * bodyHalf *
                        c.sliderPosition.toFloat()
                            .let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0.5f }
                    // 滑片 P 箭头在框上方，触控中心对准箭头杆
                    val thumb = Offset(sliderX, center.y - 20.dp.toPx() * scale)
                    if ((point - thumb).getDistance() <= sliderHitPx) return c.id
                }
                return null
            }
            fun hitComponent(point: Offset): String? {
                val scale = scaleState.value
                for (c in latestComponents.asReversed()) {
                    val pos = posOf(c.id) ?: continue
                    val center = screenCenter(pos)
                    if (abs(point.x - center.x) <= 52.dp.toPx() * scale.coerceAtLeast(0.8f) &&
                        abs(point.y - center.y) <= 40.dp.toPx() * scale.coerceAtLeast(0.8f)
                    ) return c.id
                }
                return null
            }
            fun hitWire(point: Offset): String? {
                if (latestOnWireClick == null) return null
                val wires = latestWires ?: return null
                var best: String? = null
                var bestDist = wireHitPx
                for (w in wires) {
                    val from = terminalPoint(w.fromComponent, w.fromTerminalA) ?: continue
                    val to = terminalPoint(w.toComponent, w.toTerminalA) ?: continue
                    val pts = manhattanPoints(from, to, laneOffset(w.id, scaleState.value))
                    for (i in 0 until pts.size - 1) {
                        val d = pointSegmentDistance(point, pts[i], pts[i + 1])
                        if (d <= bestDist) { bestDist = d; best = w.id }
                    }
                }
                return best
            }
            fun sliderPositionAt(id: String, point: Offset): Double? {
                val pos = posOf(id) ?: return null
                val center = screenCenter(pos)
                val bodyHalf = BodyHalfDp.toPx() * scaleState.value
                if (bodyHalf <= 0f) return null
                val f = (point.x - (center.x - bodyHalf)) / (2f * bodyHalf)
                return if (f.isFinite()) f.toDouble().coerceIn(0.0, 1.0) else null
            }

            awaitPointerEventScope {
                var downPos: Offset? = null
                var lastPos = Offset.Zero
                var hitId: String? = null
                var hitTerm: Pair<String, Boolean>? = null
                var hitWireId: String? = null
                var sliderId: String? = null
                var wireDragFrom: Pair<String, Boolean>? = null
                var dragStartPos: Offset? = null
                var moved = false
                var prevCentroid: Offset? = null
                var prevDistance = 0f
                var lastTapAt = 0L
                var lastTapPos = Offset.Zero
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    when {
                        pressed.size >= 2 -> {
                            val centroid = Offset(
                                pressed.sumOf { it.position.x.toDouble() }.toFloat() / pressed.size,
                                pressed.sumOf { it.position.y.toDouble() }.toFloat() / pressed.size
                            )
                            val distance = (pressed[0].position - pressed[1].position).getDistance()
                            if (prevCentroid != null && prevDistance > 0f &&
                                distance.isFinite() && centroid.x.isFinite() && centroid.y.isFinite()
                            ) {
                                val oldScale = scaleState.value
                                val newScale = (oldScale * distance / prevDistance)
                                    .let { if (it.isFinite()) it.coerceIn(MIN_SCALE, MAX_SCALE) else oldScale }
                                // 绕双指中心缩放：中心下方的电路点保持不动，再叠加中心移动
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val ratio = if (oldScale > 0f) newScale / oldScale else 1f
                                val anchored = centroid - center -
                                    (prevCentroid!! - center - panState.value) * ratio
                                scaleState.value = newScale
                                panState.value = clampPan(anchored, size.width, size.height)
                            }
                            prevCentroid = centroid
                            prevDistance = distance
                            downPos = null; hitId = null; hitTerm = null
                            hitWireId = null; sliderId = null; wireDragFrom = null
                            wireDragState.value = null; moved = true
                            pressed.forEach { it.consume() }
                        }
                        pressed.size == 1 -> {
                            prevCentroid = null; prevDistance = 0f
                            val change = pressed[0]
                            if (downPos == null) {
                                downPos = change.position
                                lastPos = change.position
                                moved = false
                                hitTerm = hitTerminal(change.position)
                                sliderId = if (hitTerm == null) hitSlider(change.position) else null
                                hitId = hitComponent(change.position)
                                hitWireId = if (hitId == null && hitTerm == null) {
                                    hitWire(change.position)
                                } else null
                                dragStartPos = hitId?.let { posOf(it) }
                            } else {
                                val delta = change.position - lastPos
                                lastPos = change.position
                                if ((change.position - downPos!!).getDistance() >
                                    viewConfiguration.touchSlop
                                ) moved = true
                                if (moved) {
                                    val scale = scaleState.value
                                    when {
                                        // 从端子拖出：橡皮筋连线，24dp 内吸附目标端子；
                                        // 松手吸附成功才建线，未吸附则取消（点选两端子仍可用）
                                        hitTerm != null &&
                                            latestOnTerminalDragConnect != null -> {
                                            wireDragFrom = hitTerm
                                            val snap = snapTerminal(
                                                change.position, hitTerm!!
                                            )
                                            wireDragState.value = WireDragState(
                                                fromId = hitTerm!!.first,
                                                fromA = hitTerm!!.second,
                                                current = change.position,
                                                snapId = snap?.first,
                                                snapA = snap?.second ?: true
                                            )
                                        }
                                        sliderId != null -> {
                                            sliderPositionAt(sliderId!!, change.position)?.let { v ->
                                                runCatching {
                                                    latestOnRheostatDrag?.invoke(sliderId!!, v)
                                                }
                                            }
                                        }
                                        hitId != null && hitTerm == null &&
                                            latestOnComponentDrag != null &&
                                            size.width > 0 && size.height > 0 &&
                                            scale.isFinite() && scale > 0f -> {
                                            // 绝对坐标拖动：上层吸附网格也不会丢小位移
                                            val start = dragStartPos ?: Offset(0.5f, 0.5f)
                                            val total = change.position - downPos!!
                                            val nx = start.x + total.x / (scale * size.width)
                                            val ny = start.y + total.y / (scale * size.height)
                                            if (nx.isFinite() && ny.isFinite()) {
                                                runCatching {
                                                    latestOnComponentDrag?.invoke(
                                                        hitId!!,
                                                        Offset(
                                                            nx.coerceIn(0.03f, 0.97f),
                                                            ny.coerceIn(0.04f, 0.96f)
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                        delta.x.isFinite() && delta.y.isFinite() ->
                                            panState.value = clampPan(
                                                panState.value + delta, size.width, size.height
                                            )
                                    }
                                }
                            }
                            change.consume()
                        }
                        else -> {
                            prevCentroid = null; prevDistance = 0f
                            val down = downPos
                            if (down != null && moved && wireDragFrom != null) {
                                val drag = wireDragState.value
                                val from = wireDragFrom!!
                                if (drag?.snapId != null) {
                                    runCatching {
                                        latestOnTerminalDragConnect?.invoke(
                                            from.first, from.second,
                                            drag.snapId, drag.snapA
                                        )
                                    }
                                }
                                wireDragState.value = null
                            } else if (down != null && moved) {
                                val endId = sliderId ?: hitId
                                if (endId != null) {
                                    runCatching { latestOnComponentDragEnd?.invoke(endId) }
                                }
                            } else if (down != null) {
                                val scale = scaleState.value
                                runCatching {
                                    when {
                                        latestPlacement && latestOnCanvasTapAt != null &&
                                            size.width > 0 && size.height > 0 && scale > 0f -> {
                                            val center = Offset(
                                                size.width / 2f, size.height / 2f
                                            )
                                            val base = center + (down - center - panState.value) / scale
                                            latestOnCanvasTapAt?.invoke(
                                                Offset(
                                                    (base.x / size.width).coerceIn(0f, 1f),
                                                    (base.y / size.height).coerceIn(0f, 1f)
                                                )
                                            )
                                        }
                                        hitTerm != null -> latestOnTerminalClick
                                            ?.invoke(hitTerm!!.first, hitTerm!!.second)
                                        sliderId != null ->
                                            latestOnComponentClick?.invoke(sliderId!!)
                                        hitId != null ->
                                            latestOnComponentClick?.invoke(hitId!!)
                                        hitWireId != null ->
                                            latestOnWireClick?.invoke(hitWireId!!)
                                        else -> {
                                            val now = System.currentTimeMillis()
                                            if (now - lastTapAt < 320L &&
                                                (down - lastTapPos).getDistance() < 48.dp.toPx()
                                            ) {
                                                // 双击空白复位视图
                                                scaleState.value = 1f
                                                panState.value = Offset.Zero
                                                lastTapAt = 0L
                                            } else {
                                                lastTapAt = now; lastTapPos = down
                                                latestOnBackgroundClick?.invoke()
                                            }
                                        }
                                    }
                                }
                            }
                            downPos = null; hitId = null; hitTerm = null
                            hitWireId = null; sliderId = null; wireDragFrom = null
                            wireDragState.value = null; dragStartPos = null
                            moved = false
                        }
                    }
                }
            }
        }
    }

    Canvas(canvasModifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        // 以下状态只在绘制期读取：变化只失效绘制，不触发组合期重组
        val scale = scaleState.value
        val pan = panState.value
        // 外部相位 0..1 按旧 1.6s/圈换算为秒；内部时钟直接累计秒
        val phase = (externalPhaseState.value?.let { it * 1.6f } ?: phaseAnim.value)
            .let { if (it.isFinite()) it.mod(600f) else 0f }
        val wireDrag = wireDragState.value
        val changedA = changedAlpha.value
        val pulse = selectPulse.value
        val grow = wireGrow.value
        val delAlpha = deletingAlpha

        // 静态层输入指纹：任一变化才重建场景；相位/粒子档位不在内（动态层）
        val inputs: List<Any?> = listOf(
            size.width, size.height, density, fontScale,
            safeComponents, positions, autoPositions, safeWires, solution,
            highlightedIds, selectedId, selectedWireId, pendingTerminal,
            deletingIds, deletingWireIds, connectedTerminalKeys,
            showLabels, showValues, placementActive,
            onTerminalClick != null || onTerminalDragConnect != null || wiringMode,
            showGrid, wiringMode,
            scale, pan,
            (pulse * 200f).roundToInt(), (grow * 100f).roundToInt(), newestWireId,
            (delAlpha * 50f).roundToInt()
        )
        if (cache.scene == null || cache.sceneInputs != inputs) {
            cache.scene = buildScene(
                safeComponents, positions, autoPositions, safeWires, solution,
                highlightedIds, selectedId, selectedWireId, pendingTerminal,
                deletingIds, deletingWireIds, connectedTerminalKeys,
                showLabels, showValues, placementActive,
                onTerminalClick != null || onTerminalDragConnect != null || wiringMode,
                scale, pan, pulse, grow, newestWireId, delAlpha,
                showGrid, wiringMode,
                textMeasurer, cache.textCache
            )
            cache.sceneInputs = inputs
            cache.bitmapValid = false
            val now = System.nanoTime()
            cache.rebuildStreak =
                if (now - cache.lastRebuildNanos < 34_000_000L) cache.rebuildStreak + 1 else 0
            cache.lastRebuildNanos = now
        }
        val scene = cache.scene!!

        // 静态层：优先贴离屏 Bitmap；连续拖动/缩放/拖滑杆期间直绘，
        // 避免每帧渲染+上传整幅位图，停稳后下一帧自动补缓存。
        val pxW = size.width.roundToInt().coerceAtLeast(1)
        val pxH = size.height.roundToInt().coerceAtLeast(1)
        val canCache = pxW.toLong() * pxH <= 8_000_000L
        val settled = System.nanoTime() - cache.lastRebuildNanos > 120_000_000L
        if (canCache && !cache.bitmapValid && (cache.rebuildStreak < 2 || settled)) {
            runCatching {
                var bmp = cache.bitmap
                if (bmp == null || bmp.width != pxW || bmp.height != pxH) {
                    bmp = ImageBitmap(pxW, pxH)
                    cache.bitmap = bmp
                    cache.bitmapCanvas = Canvas(bmp)
                }
                CanvasDrawScope().draw(this, layoutDirection, cache.bitmapCanvas!!, size) {
                    drawRect(Color.Transparent, size = size, blendMode = BlendMode.Clear)
                    drawStaticScene(scene, textMeasurer, cache)
                }
                cache.bitmapValid = true
                cache.rebuildStreak = 0
            }
        }
        if (cache.bitmapValid && cache.bitmap != null &&
            cache.bitmap!!.width == pxW && cache.bitmap!!.height == pxH
        ) {
            drawImage(cache.bitmap!!)
        } else {
            drawStaticScene(scene, textMeasurer, cache)
        }

        // 动态层：电流粒子 + 待连脉冲 + 橡皮筋 + 变化高亮（每帧增量，零分配）
        drawDynamicScene(
            scene, phase, animationEnabled, cache,
            wireDrag = wireDrag,
            changedId = changedComponentId,
            changedAlpha = changedA
        )
    }
}

// ==================== 场景构建（仅输入变化时执行） ====================

private fun DrawScope.buildScene(
    safeComponents: List<CircuitComponent>,
    positions: Map<String, Offset>,
    autoPositions: Map<String, Offset>,
    safeWires: List<CanvasWire>?,
    solution: CircuitSolution?,
    highlightedIds: Set<String>,
    selectedId: String?,
    selectedWireId: String?,
    pendingTerminal: Pair<String, Boolean>?,
    deletingIds: Set<String>,
    deletingWireIds: Set<String>,
    connectedTerminalKeys: Set<String>?,
    showLabels: Boolean,
    showValues: Boolean,
    placementActive: Boolean,
    terminalClickable: Boolean,
    scale: Float,
    pan: Offset,
    selectPulse: Float,
    wireGrow: Float,
    newestWireId: String?,
    deletingAlpha: Float,
    showGrid: Boolean,
    wiringMode: Boolean,
    textMeasurer: TextMeasurer,
    textCache: TextCache
): Scene {
    val halfPx = TerminalHalfDp.toPx()
    val strokeScale = sqrt(scale).coerceIn(0.8f, 1.6f)
    val fontScaleF = sqrt(scale).coerceIn(0.85f, 1.25f)

    fun screenCenter(pos: Offset): Offset {
        val base = Offset(pos.x * size.width, pos.y * size.height)
        val center = Offset(size.width / 2f, size.height / 2f)
        return center + (base - center) * scale + pan
    }
    fun posOf(id: String): Offset {
        val pos = positions[id] ?: autoPositions[id] ?: Offset(0.5f, 0.5f)
        return Offset(
            if (pos.x.isFinite()) pos.x.coerceIn(-1f, 2f) else 0.5f,
            if (pos.y.isFinite()) pos.y.coerceIn(-1f, 2f) else 0.5f
        )
    }

    val centers = HashMap<String, Offset>(safeComponents.size * 2)
    for (c in safeComponents) centers[c.id] = screenCenter(posOf(c.id))
    fun terminalPoint(c: CircuitComponent, isA: Boolean): Offset {
        val center = centers[c.id] ?: Offset.Zero
        val s = scale * if (c.id == selectedId) selectPulse else 1f
        return center + Offset((if (isA) -halfPx else halfPx) * s, 0f)
    }
    val byId = safeComponents.associateBy { it.id }

    val connectedKeys: Set<String> = connectedTerminalKeys ?: run {
        val byNode = HashMap<String, MutableList<String>>()
        for (c in safeComponents) {
            byNode.getOrPut(c.nodeA) { mutableListOf() }.add("${c.id}#A")
            byNode.getOrPut(c.nodeB) { mutableListOf() }.add("${c.id}#B")
        }
        val out = HashSet<String>()
        for (list in byNode.values) if (list.size >= 2) out.addAll(list)
        out
    }
    val terminalWireCount = HashMap<String, Int>()
    safeWires?.forEach { w ->
        val fk = "${w.fromComponent}#${if (w.fromTerminalA) "A" else "B"}"
        val tk = "${w.toComponent}#${if (w.toTerminalA) "A" else "B"}"
        terminalWireCount[fk] = (terminalWireCount[fk] ?: 0) + 1
        terminalWireCount[tk] = (terminalWireCount[tk] ?: 0) + 1
    }

    fun wireCurrent(fromId: String, fromA: Boolean, toId: String, toA: Boolean):
        Pair<Double, Boolean> {
        // 端子流入元件的电流：A 端为 +I（A→B），B 端为 −I。
        fun into(id: String, isA: Boolean): Double {
            val r = solution?.results?.get(id) ?: return 0.0
            if (!r.current.isFinite()) return 0.0
            return if (isA) r.current else -r.current
        }
        val leaveFrom = -into(fromId, fromA)
        val intoTo = into(toId, toA)
        val magnitude = maxOf(abs(leaveFrom), abs(intoTo))
        val forward = when {
            abs(leaveFrom) > 1e-6 -> leaveFrom > 0
            abs(intoTo) > 1e-6 -> intoTo > 0
            else -> true
        }
        return magnitude to forward
    }

    val shortCircuit = solution?.fault == CircuitFault.SHORT_CIRCUIT
    val wireWidth = 2.dp.toPx() * strokeScale // 线宽契约 2dp（缩放时 sqrt 缓变）
    val sceneWires = ArrayList<SceneWire>()
    var energizedWireCount = 0

    fun addWire(
        id: String?, from: Offset, to: Offset, laneKey: String,
        current: Double, forward: Boolean, selected: Boolean,
        deleting: Boolean, grow: Float
    ) {
        val rawPts = manhattanPoints(from, to, laneOffset(laneKey, scale))
        val pts = partialPolyline(rawPts, grow.coerceIn(0f, 1f))
        val flat = FloatArray(pts.size * 2)
        val cum = FloatArray(maxOf(0, pts.size - 1))
        var total = 0f
        for (i in pts.indices) {
            flat[i * 2] = pts[i].x
            flat[i * 2 + 1] = pts[i].y
            if (i > 0) {
                cum[i - 1] = total
                total += (pts[i] - pts[i - 1]).getDistance()
            }
        }
        val energized = !shortCircuit && current > 1e-4
        if (energized) energizedWireCount++
        val color = when {
            shortCircuit -> LabColors.Danger
            selected -> SelectedOutline
            energized -> LiveWireColor
            else -> IdleWireColor
        }.copy(alpha = if (deleting) deletingAlpha else 1f)
        sceneWires += SceneWire(
            points = flat, cumLen = cum, totalLen = total,
            current = current, forward = forward, energized = energized,
            grow = grow, color = color,
            width = if (selected) wireWidth * 1.4f else wireWidth,
            selected = selected
        )
    }

    if (safeWires != null) {
        for (w in safeWires) {
            val fromC = byId[w.fromComponent] ?: continue
            val toC = byId[w.toComponent] ?: continue
            val (current, forward) = wireCurrent(
                w.fromComponent, w.fromTerminalA, w.toComponent, w.toTerminalA
            )
            addWire(
                id = w.id,
                from = terminalPoint(fromC, w.fromTerminalA),
                to = terminalPoint(toC, w.toTerminalA),
                laneKey = w.id, current = current, forward = forward,
                selected = w.id == selectedWireId,
                deleting = w.id in deletingWireIds,
                grow = if (w.id == newestWireId) wireGrow else 1f
            )
        }
    } else {
        val terminalsByNode =
            LinkedHashMap<String, MutableList<Pair<CircuitComponent, Boolean>>>()
        for (c in safeComponents) {
            terminalsByNode.getOrPut(c.nodeA) { mutableListOf() }.add(c to true)
            terminalsByNode.getOrPut(c.nodeB) { mutableListOf() }.add(c to false)
        }
        for ((_, terminals) in terminalsByNode) {
            if (terminals.size < 2) continue
            val first = terminals[0]
            for (t in terminals.drop(1)) {
                val (current, forward) =
                    wireCurrent(first.first.id, first.second, t.first.id, t.second)
                addWire(
                    id = null,
                    from = terminalPoint(first.first, first.second),
                    to = terminalPoint(t.first, t.second),
                    laneKey = "${first.first.id}-${t.first.id}",
                    current = current, forward = forward,
                    selected = false, deleting = false, grow = 1f
                )
            }
        }
    }

    // 交叉跨线桥点（去重用打包整数键，不拼字符串）
    val crossingPts = ArrayList<Float>()
    val seenCross = HashSet<Long>()
    outer@ for (i in sceneWires.indices) {
        for (j in i + 1 until sceneWires.size) {
            val a = sceneWires[i].points
            val b = sceneWires[j].points
            for (x in 0 until a.size / 2 - 1) {
                for (y in 0 until b.size / 2 - 1) {
                    val p = segmentCrossing(
                        a[x * 2], a[x * 2 + 1], a[x * 2 + 2], a[x * 2 + 3],
                        b[y * 2], b[y * 2 + 1], b[y * 2 + 2], b[y * 2 + 3]
                    ) ?: continue
                    val key = ((p.x.toInt() / 6).toLong() shl 32) or
                        (p.y.toInt() / 6).toLong().and(0xFFFFFFFFL)
                    if (seenCross.add(key)) {
                        crossingPts += p.x
                        crossingPts += p.y
                        if (crossingPts.size > 160) break@outer
                    }
                }
            }
        }
    }

    // ---- 标签避让（结果进场景缓存；数值档位/拓扑不变不重算） ----
    val placedRects = ArrayList<Rect>()
    // 导线段展平数组，避让判交零分配
    var segCount = 0
    for (w in sceneWires) segCount += maxOf(0, w.points.size / 2 - 1)
    val wireSegs = FloatArray(segCount * 4)
    var segIdx = 0
    for (w in sceneWires) {
        for (i in 0 until w.points.size / 2 - 1) {
            wireSegs[segIdx++] = w.points[i * 2]
            wireSegs[segIdx++] = w.points[i * 2 + 1]
            wireSegs[segIdx++] = w.points[i * 2 + 2]
            wireSegs[segIdx++] = w.points[i * 2 + 3]
        }
    }
    fun rectFree(rect: Rect): Boolean {
        for (r in placedRects) if (r.overlaps(rect)) return false
        var i = 0
        while (i < wireSegs.size) {
            if (segmentIntersectsRect(
                    wireSegs[i], wireSegs[i + 1], wireSegs[i + 2], wireSegs[i + 3], rect
                )
            ) return false
            i += 4
        }
        return true
    }

    val labelPlan = HashMap<String, Pair<Offset?, Offset?>>()
    val valueTexts = HashMap<String, String?>()
    val nameTexts = HashMap<String, String>()
    if (showLabels || showValues) {
        val labelOrder = safeComponents.sortedByDescending { c ->
            when {
                c.id == selectedId -> 3
                c.id in highlightedIds -> 2
                c.confidence.isFinite() && c.confidence < 0.8 -> 1
                else -> 0
            }
        }
        for (c in labelOrder) {
            val center = centers[c.id] ?: continue
            val name = textbookLabel(c.label.ifBlank { c.id }.take(24))
            nameTexts[c.id] = name
            val value = if (showValues) valueAnnotation(c, solution) else null
            valueTexts[c.id] = value
            val nameLayout = textCache.layout(
                textMeasurer, name, 12f * fontScaleF,
                FontWeight.Medium, italic = true, color = LabColors.TextPrimary
            )
            val nameSize = Size(
                nameLayout.size.width.toFloat(), nameLayout.size.height.toFloat()
            )
            val valueSize = value?.let {
                val l = textCache.layout(
                    textMeasurer, it, 11f * fontScaleF,
                    FontWeight.Medium, italic = false, color = Color(0xFF6FE3C1)
                )
                Size(l.size.width.toFloat(), l.size.height.toFloat())
            }
            val dy = 40.dp.toPx() * scale.coerceIn(0.8f, 1.3f)
            val side = 52.dp.toPx()
            // 候选位（值中心偏移 to 名中心偏移），与旧版一致
            val candVx = floatArrayOf(0f, 0f, 0f, side, -side, 0f, 0f)
            val candVy = floatArrayOf(-dy, -dy * 1.55f, -dy, -dy * 0.8f, -dy * 0.8f, dy * 1.55f, -dy * 2.1f)
            val candNx = floatArrayOf(0f, 0f, 0f, side, -side, 0f, 0f)
            val candNy = floatArrayOf(dy, dy, dy * 1.55f, dy * 0.8f, dy * 0.8f, dy * 2.1f, -dy * 1.55f)
            var chosen: Pair<Offset?, Offset?>? = null
            for (k in candVx.indices) {
                val vCenter = if (value != null && showLabels) {
                    center + Offset(candVx[k], candVy[k])
                } else null
                val nCenter = if (showLabels) {
                    center + Offset(candNx[k], candNy[k])
                } else null
                val vRect = if (vCenter != null && valueSize != null) {
                    pillRect(vCenter, valueSize)
                } else null
                val nRect = if (nCenter != null) pillRect(nCenter, nameSize) else null
                val ok = (vRect == null || rectFree(vRect)) &&
                    (nRect == null || rectFree(nRect)) &&
                    (vRect == null || nRect == null || !vRect.overlaps(nRect))
                if (ok) {
                    if (vRect != null) placedRects += vRect
                    if (nRect != null) placedRects += nRect
                    chosen = vCenter to nCenter
                    break
                }
            }
            if (chosen == null && (c.id == selectedId || c.id in highlightedIds)) {
                val vCenter = if (value != null && showLabels) {
                    center + Offset(0f, -dy)
                } else null
                val nCenter = if (showLabels) center + Offset(0f, dy) else null
                if (vCenter != null && valueSize != null) {
                    placedRects += pillRect(vCenter, valueSize)
                }
                if (nCenter != null) placedRects += pillRect(nCenter, nameSize)
                chosen = vCenter to nCenter
            }
            if (chosen != null) labelPlan[c.id] = chosen
        }
    }

    val sceneComps = ArrayList<SceneComponent>(safeComponents.size)
    for (c in safeComponents) {
        val center = centers[c.id] ?: continue
        val result = solution?.results?.get(c.id)
        val plan = labelPlan[c.id]
        val keyA = "${c.id}#A"
        val keyB = "${c.id}#B"
        val connA = keyA in connectedKeys
        val connB = keyB in connectedKeys
        sceneComps += SceneComponent(
            comp = c,
            center = center,
            a = terminalPoint(c, true),
            b = terminalPoint(c, false),
            compScale = scale * if (c.id == selectedId) selectPulse else 1f,
            alpha = if (c.id in deletingIds) deletingAlpha else 1f,
            energized = !shortCircuit && result != null &&
                result.current.isFinite() && abs(result.current) > 1e-4,
            connectedCount = (if (connA) 1 else 0) + (if (connB) 1 else 0),
            resultPower = result?.power,
            resultCurrent = result?.current,
            isSelected = c.id == selectedId,
            isHighlighted = c.id in highlightedIds,
            uncertain = c.confidence.isFinite() && c.confidence < 0.8,
            pendingA = pendingTerminal?.first == c.id && pendingTerminal.second,
            pendingB = pendingTerminal?.first == c.id && !pendingTerminal.second,
            termAConnected = connA,
            termBConnected = connB,
            termAWireCount = terminalWireCount[keyA] ?: 0,
            termBWireCount = terminalWireCount[keyB] ?: 0,
            valueText = valueTexts[c.id],
            valueCenter = plan?.first,
            nameText = nameTexts[c.id]
                ?: textbookLabel(c.label.ifBlank { c.id }.take(24)),
            nameCenter = plan?.second
        )
    }

    val banner = when (solution?.fault) {
        CircuitFault.SHORT_CIRCUIT -> "短路警告：电流过大，请断开开关检查" to LabColors.Danger
        CircuitFault.OPEN_CIRCUIT -> "断路：未形成闭合回路" to LabColors.Accent
        CircuitFault.NO_POWER_SOURCE ->
            if (safeComponents.isEmpty()) null
            else "无电源：先添加电源并连成回路" to LabColors.TextSecondary
        else -> null
    }
    return Scene(
        wires = sceneWires,
        crossings = crossingPts.toFloatArray(),
        comps = sceneComps,
        shortCircuit = shortCircuit,
        bannerText = banner?.first,
        bannerColor = banner?.second ?: LabColors.TextSecondary,
        empty = safeComponents.isEmpty(),
        placementActive = placementActive,
        terminalClickable = terminalClickable,
        showGrid = showGrid,
        wiringMode = wiringMode,
        scale = scale,
        pan = pan,
        strokeScale = strokeScale,
        fontScale = fontScaleF,
        energizedWireCount = energizedWireCount
    )
}

private fun List<Float>.toFloatArray(): FloatArray {
    val out = FloatArray(size)
    for (i in indices) out[i] = this[i]
    return out
}

// ==================== 静态层绘制（渲染进 Bitmap 或连续手势时直绘） ====================

private fun DrawScope.drawStaticScene(
    scene: Scene, textMeasurer: TextMeasurer, cache: CanvasCache
) {
    val scale = scene.scale
    val pan = scene.pan
    val strokeScale = scene.strokeScale
    val fontScaleF = scene.fontScale
    val textCache = cache.textCache

    fun screenCenter(pos: Offset): Offset {
        val base = Offset(pos.x * size.width, pos.y * size.height)
        val center = Offset(size.width / 2f, size.height / 2f)
        return center + (base - center) * scale + pan
    }

    // 背景网格线（与吸附粒度对齐，放置模式更亮；可关）
    val gridAlpha = if (scene.placementActive) 0.11f else 0.05f
    var step = 0f
    var guard = 0
    while (scene.showGrid && step <= 1.0001f && guard++ < 60) {
        val major = abs(step * 4f - kotlin.math.round(step * 4f)) < 0.001f
        val alpha = if (major) gridAlpha * 1.7f else gridAlpha
        val x = screenCenter(Offset(step, 0f)).x
        if (x in -4f..size.width + 4f) {
            drawLine(Color.White.copy(alpha = alpha), Offset(x, 0f), Offset(x, size.height), 1f)
        }
        val y = screenCenter(Offset(0f, step)).y
        if (y in -4f..size.height + 4f) {
            drawLine(Color.White.copy(alpha = alpha), Offset(0f, y), Offset(size.width, y), 1f)
        }
        step += 0.05f
    }

    // 导线（课本横平竖直浅线；通电青、选中橙、短路红虚线）
    for (wire in scene.wires) {
        if (wire.selected) {
            drawPolyline(wire.points, SelectedOutline.copy(alpha = 0.20f), wire.width * 2.4f, null, cache)
        }
        drawPolyline(
            wire.points, wire.color, wire.width,
            dash = if (scene.shortCircuit) DashShort else null, cache = cache
        )
    }

    // 交叉跨线桥：交叉但未连接处画小弧，与连接节点实心点区分
    val wireWidth = 2.dp.toPx() * strokeScale
    var ci = 0
    while (ci + 1 < scene.crossings.size) {
        val p = Offset(scene.crossings[ci], scene.crossings[ci + 1])
        ci += 2
        val r = 7.dp.toPx() * strokeScale
        drawCircle(CanvasBg, r, p)
        drawArc(
            color = IdleWireColor, startAngle = 180f, sweepAngle = 180f,
            useCenter = false,
            topLeft = p - Offset(r, r), size = Size(r * 2, r * 2),
            style = Stroke(wireWidth, cap = StrokeCap.Round)
        )
    }

    // 元件
    for (sc in scene.comps) {
        val c = sc.comp
        val center = sc.center
        val compScale = sc.compScale
        val alpha = sc.alpha

        // 灯泡亮度 sqrt 映射（人眼感知近似）：实色填充表达，画布禁 blur/大光晕；
        // 超额定（>1.05 倍）加红色警告环。预渲染进静态层。
        if (c.type == ComponentType.LAMP && sc.resultPower != null) {
            val rated = if (c.ratedPower > 1e-9) c.ratedPower else 3.0
            val ratio = (abs(sc.resultPower) / rated).toFloat()
                .let { if (it.isFinite()) it.coerceIn(0f, 1.6f) else 0f }
            if (ratio > 0.01f) {
                val bright = sqrt(ratio.coerceAtMost(1f))
                drawCircle(
                    LabColors.Accent.copy(alpha = 0.16f * bright * alpha),
                    24.dp.toPx() * compScale, center
                )
            }
            if (ratio > 1.05f) {
                drawCircle(
                    LabColors.Danger.copy(alpha = 0.9f * alpha),
                    23.dp.toPx() * compScale, center,
                    style = Stroke(2.dp.toPx())
                )
            }
        }

        // 状态底衬：短路红 / 未连接灰虚线；通电不再铺绿光晕（状态点表达）
        val boxSize = Size(104.dp.toPx() * compScale, 72.dp.toPx() * compScale)
        val boxTopLeft = center - Offset(boxSize.width / 2, boxSize.height / 2)
        when {
            scene.shortCircuit -> drawRoundRect(
                LabColors.Danger.copy(alpha = 0.10f * alpha), boxTopLeft, boxSize,
                CornerRadius(14.dp.toPx(), 14.dp.toPx())
            )
            sc.connectedCount == 0 && scene.comps.size > 1 -> drawRoundRect(
                color = Color.White.copy(alpha = 0.16f * alpha),
                topLeft = boxTopLeft, size = boxSize,
                cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                style = Stroke(1.2.dp.toPx(), pathEffect = DashBox)
            )
        }
        if (sc.isHighlighted || sc.isSelected || sc.uncertain) {
            drawRoundRect(
                color = when {
                    sc.isSelected -> SelectedOutline // 选中青蓝描边，无绿光晕
                    sc.uncertain -> LabColors.Accent
                    else -> SelectedOutline.copy(alpha = 0.75f)
                }.copy(alpha = alpha),
                topLeft = boxTopLeft, size = boxSize,
                cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                style = Stroke(
                    width = if (sc.isSelected) 2.2.dp.toPx() else 1.7.dp.toPx(),
                    pathEffect = if (sc.uncertain && !sc.isSelected) DashUncertain else null
                )
            )
        }
        // 状态点（右上角）：绿=通电 蓝=已连接 灰=未连接 红=短路
        val statusColor = when {
            scene.shortCircuit -> LabColors.Danger
            sc.energized -> LabColors.Primary
            sc.connectedCount == 2 -> LabColors.Secondary
            sc.connectedCount == 1 -> LabColors.Accent
            else -> LabColors.TextTertiary
        }
        val statusPos = center + Offset(
            boxSize.width / 2 - 9.dp.toPx(), -boxSize.height / 2 + 9.dp.toPx()
        )
        drawCircle(CanvasBg, 4.6.dp.toPx(), statusPos)
        drawCircle(statusColor.copy(alpha = alpha), 3.4.dp.toPx(), statusPos)

        drawComponentSymbol(
            sc, strokeScale, textMeasurer, cache
        )

        // 端子：连接节点实心圆点（课本节点）/ 未连接空心环；待连脉冲在动态层
        drawTerminal(sc, isA = true, scene, fontScaleF, textMeasurer, textCache)
        drawTerminal(sc, isA = false, scene, fontScaleF, textMeasurer, textCache)

        // 标签（避让计划；名称斜体+下标，数值正体）
        if (sc.valueCenter != null && sc.valueText != null) {
            drawLabelPill(
                textMeasurer, textCache, sc.valueText, sc.valueCenter,
                fontSizeSp = 11f * fontScaleF, weight = FontWeight.Medium, italic = false,
                color = if (scene.shortCircuit) LabColors.Danger else Color(0xFF6FE3C1),
                alpha = alpha
            )
        }
        if (sc.nameCenter != null) {
            drawLabelPill(
                textMeasurer, textCache, sc.nameText, sc.nameCenter,
                fontSizeSp = 12f * fontScaleF, weight = FontWeight.Medium, italic = true,
                color = LabColors.TextPrimary, alpha = alpha
            )
        }
    }

    if (scene.empty) {
        drawCenteredText(
            textMeasurer, textCache, "画布是空的",
            Offset(size.width / 2, size.height / 2 - 14.dp.toPx()),
            fontSizeSp = 16f, weight = FontWeight.SemiBold, italic = false,
            color = LabColors.TextSecondary
        )
        drawCenteredText(
            textMeasurer, textCache, "展开下方元件工具箱，点选或拖动添加电源与用电器",
            Offset(size.width / 2, size.height / 2 + 14.dp.toPx()),
            fontSizeSp = 12f, weight = FontWeight.Normal, italic = false,
            color = LabColors.TextTertiary
        )
    }

    if (scene.bannerText != null) {
        drawLabelPill(
            textMeasurer, textCache, scene.bannerText,
            Offset(size.width / 2, 20.dp.toPx()),
            fontSizeSp = 12f, weight = FontWeight.Bold, italic = false,
            color = scene.bannerColor, alpha = 1f
        )
    }
    if (scene.placementActive) {
        drawLabelPill(
            textMeasurer, textCache, "点画布任意位置放置元件",
            Offset(size.width / 2, size.height - 20.dp.toPx()),
            fontSizeSp = 12f, weight = FontWeight.Bold, italic = false,
            color = LabColors.Primary, alpha = 1f
        )
    }
}

private fun DrawScope.drawTerminal(
    sc: SceneComponent, isA: Boolean, scene: Scene,
    fontScaleF: Float, textMeasurer: TextMeasurer, textCache: TextCache
) {
    val point = if (isA) sc.a else sc.b
    val connected = if (isA) sc.termAConnected else sc.termBConnected
    val wireCount = if (isA) sc.termAWireCount else sc.termBWireCount
    val pending = if (isA) sc.pendingA else sc.pendingB
    val alpha = sc.alpha
    val r = TerminalVisualRadiusDp.toPx() // 视觉直径 10dp（触控 44dp 在手势层）
    when {
        pending -> Unit // 连线中：脉冲环+实心点在动态层绘制
        connected -> {
            // 已连接：课本节点实心圆点（多线汇合加外环区分）
            drawCircle(CanvasBg, r + 1.6.dp.toPx(), point)
            drawCircle(
                (if (sc.energized) LiveWireColor else IdleWireColor).copy(alpha = alpha),
                r, point
            )
            if (wireCount >= 2) {
                drawCircle(
                    Color.White.copy(alpha = 0.55f * alpha),
                    r + 2.4.dp.toPx(), point, style = Stroke(1.dp.toPx())
                )
            }
        }
        scene.terminalClickable -> {
            // 空闲：空心环+中心点；连线模式下更醒目，提示可拖/可点
            drawCircle(CanvasBg, r + 1.dp.toPx(), point)
            drawCircle(
                (if (scene.wiringMode) SelectedOutline else LabColors.Accent)
                    .copy(alpha = 0.95f * alpha),
                r, point, style = Stroke(2.dp.toPx())
            )
            drawCircle(
                (if (scene.wiringMode) SelectedOutline else LabColors.Accent)
                    .copy(alpha = alpha),
                1.8.dp.toPx(), point
            )
        }
        else -> drawCircle(IdleWireColor, 2.8.dp.toPx() * scene.strokeScale, point)
    }
    if (sc.isSelected || pending) {
        drawCenteredText(
            textMeasurer, textCache, if (isA) "A" else "B",
            point + Offset(0f, -15.dp.toPx() * sc.compScale),
            fontSizeSp = 10f * fontScaleF, weight = FontWeight.Bold, italic = true,
            color = LabColors.Accent
        )
    }
}

// ==================== 动态层绘制（每帧：粒子 + 待连脉冲，零分配） ====================

private fun DrawScope.drawDynamicScene(
    scene: Scene, phase: Float, animationEnabled: Boolean, cache: CanvasCache,
    wireDrag: WireDragState? = null,
    changedId: String? = null,
    changedAlpha: Float = 0f
) {
    // phase 为累计秒数：粒子位移 = 时间 × 速度，沿弧长匀速（cumLen 定位）
    if (animationEnabled) {
        val quality = cache.quality
        // 粒子预算：通电支路越多间距越大；掉帧档位进一步减粒子
        val qualitySpacing = when (quality) {
            0 -> 1f
            1 -> 1.35f
            2 -> 1.8f
            else -> 2.6f
        }
        val budgetSpacing = if (scene.energizedWireCount > 12) {
            sqrt(scene.energizedWireCount / 12f)
        } else 1f
        val spacing = 56.dp.toPx() * qualitySpacing * budgetSpacing
        val drawArrows = quality < 2

        for (wire in scene.wires) {
            if (!wire.energized || wire.grow < 1f) continue
            // speed = clamp(k·I)：电流越大流得越快，间距恒定不随电流跳变
            val speedPx = particleSpeedPx(wire.current)
            drawCurrentParticles(
                wire.points, wire.cumLen, wire.totalLen, wire.forward,
                offset = phase * speedPx, spacing = spacing,
                color = LabColors.Primary, scale = scene.scale,
                yOffset = 0f, drawArrows = drawArrows, cache = cache
            )
        }
        // 元件内部电流粒子（引线段上方，方向真实，速度同公式）
        for (sc in scene.comps) {
            if (!sc.energized || sc.comp.type == ComponentType.VOLTMETER) continue
            val current = abs(sc.resultCurrent ?: 0.0)
            val forward = if (sc.comp.type == ComponentType.POWER_SOURCE) {
                (sc.resultCurrent ?: 0.0) < 0
            } else {
                (sc.resultCurrent ?: 0.0) > 0
            }
            drawLeadParticles(
                sc.a, sc.b, forward, phase * particleSpeedPx(current), spacing,
                LabColors.Primary.copy(alpha = 0.9f * sc.alpha), sc.compScale,
                yOffset = -26.dp.toPx() * sc.compScale,
                drawArrows = drawArrows, cache = cache
            )
        }
    }
    // 待连端子脉冲环（连线中三态）
    for (sc in scene.comps) {
        if (!sc.pendingA && !sc.pendingB) continue
        val pulse = 10.dp.toPx() + 2.5.dp.toPx() *
            sin(phase * 2f * PI.toFloat() / 0.8f).let { if (it.isFinite()) it else 0f }
        if (sc.pendingA) {
            drawCircle(LabColors.Accent, pulse, sc.a, style = Stroke(2.4.dp.toPx()))
            drawCircle(LabColors.Accent, TerminalVisualRadiusDp.toPx(), sc.a)
        }
        if (sc.pendingB) {
            drawCircle(LabColors.Accent, pulse, sc.b, style = Stroke(2.4.dp.toPx()))
            drawCircle(LabColors.Accent, TerminalVisualRadiusDp.toPx(), sc.b)
        }
    }
    // 拖拽连线橡皮筋：起点端子 → 手指/吸附端子，吸附成功变青蓝实线+目标环
    if (wireDrag != null) {
        val from = scene.comps.firstOrNull { it.comp.id == wireDrag.fromId }
        if (from != null) {
            val start = if (wireDrag.fromA) from.a else from.b
            val snapComp = wireDrag.snapId?.let { id ->
                scene.comps.firstOrNull { it.comp.id == id }
            }
            val end = if (snapComp != null) {
                if (wireDrag.snapA) snapComp.a else snapComp.b
            } else wireDrag.current
            val pts = manhattanPoints(start, end, 0f)
            val flat = FloatArray(pts.size * 2)
            for (i in pts.indices) {
                flat[i * 2] = pts[i].x
                flat[i * 2 + 1] = pts[i].y
            }
            drawPolyline(
                flat,
                if (snapComp != null) SelectedOutline else LabColors.Accent,
                2.dp.toPx(),
                dash = if (snapComp != null) null else DashShort,
                cache = cache
            )
            drawCircle(LabColors.Accent, TerminalVisualRadiusDp.toPx(), start)
            drawCircle(
                LabColors.Accent, 10.dp.toPx(), start,
                style = Stroke(2.4.dp.toPx())
            )
            if (snapComp != null) {
                drawCircle(
                    SelectedOutline, 11.dp.toPx(), end,
                    style = Stroke(2.6.dp.toPx())
                )
                drawCircle(SelectedOutline, TerminalVisualRadiusDp.toPx(), end)
            } else {
                drawCircle(
                    LabColors.Accent.copy(alpha = 0.8f), 7.dp.toPx(), end,
                    style = Stroke(2.dp.toPx())
                )
            }
        }
    }
    // 参数变化高亮环（300ms 淡出，Lab 层触发）
    if (changedId != null && changedAlpha > 0.01f) {
        val sc = scene.comps.firstOrNull { it.comp.id == changedId }
        if (sc != null) {
            val boxSize = Size(
                112.dp.toPx() * sc.compScale, 80.dp.toPx() * sc.compScale
            )
            drawRoundRect(
                color = SelectedOutline.copy(alpha = changedAlpha.coerceIn(0f, 1f)),
                topLeft = sc.center - Offset(boxSize.width / 2, boxSize.height / 2),
                size = boxSize,
                cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                style = Stroke(2.4.dp.toPx())
            )
        }
    }
}

/** 电流粒子速度 px/s：speed = clamp(k·I, 36dp/s, 220dp/s)，k=260dp/s 每安培。 */
private fun DrawScope.particleSpeedPx(current: Double): Float {
    val i = if (current.isFinite()) abs(current).toFloat() else 0f
    return (260f * i).coerceIn(36f, 220f).dp.toPx()
}

/** 沿折线流动的电流粒子 + 方向箭头；复用 Path、无中间集合分配。 */
private fun DrawScope.drawCurrentParticles(
    points: FloatArray,
    cumLen: FloatArray,
    totalLen: Float,
    forward: Boolean,
    offset: Float,
    spacing: Float,
    color: Color,
    scale: Float,
    yOffset: Float,
    drawArrows: Boolean,
    cache: CanvasCache
) {
    if (totalLen < 12f || spacing <= 0f) return
    val segCount = points.size / 2 - 1
    if (segCount <= 0) return
    val radius = 3.2.dp.toPx() * scale.coerceIn(0.8f, 1.3f)
    val arrowS = 6.5.dp.toPx() * scale.coerceIn(0.8f, 1.3f)
    var d = offset.mod(spacing)
    var guard = 0
    while (d < totalLen && guard++ < 60) {
        val along = if (forward) d else totalLen - d
        // 定位所在段（段数 ≤3，线性扫描）
        var seg = 0
        while (seg < segCount - 1 && along > cumLen[seg] +
            segmentLength(points, seg)
        ) seg++
        val sx = points[seg * 2]
        val sy = points[seg * 2 + 1]
        val ex = points[seg * 2 + 2]
        val ey = points[seg * 2 + 3]
        val segLen = segmentLength(points, seg).coerceAtLeast(0.001f)
        val t = ((along - cumLen[seg]) / segLen).coerceIn(0f, 1f)
        val px = sx + (ex - sx) * t
        val py = sy + (ey - sy) * t + yOffset
        var dirX = (ex - sx) / segLen
        var dirY = (ey - sy) / segLen
        if (!forward) {
            dirX = -dirX
            dirY = -dirY
        }
        drawCircle(color.copy(alpha = 0.95f), radius, Offset(px, py))
        if (drawArrows && guard % 2 == 1) {
            val path = cache.arrowPath
            path.reset()
            val tipX = px + dirX * arrowS
            val tipY = py + dirY * arrowS
            val baseX = px - dirX * arrowS * 0.6f
            val baseY = py - dirY * arrowS * 0.6f
            val perpX = -dirY
            val perpY = dirX
            path.moveTo(tipX, tipY)
            path.lineTo(baseX + perpX * arrowS * 0.62f, baseY + perpY * arrowS * 0.62f)
            path.lineTo(baseX - perpX * arrowS * 0.62f, baseY - perpY * arrowS * 0.62f)
            path.close()
            drawPath(path, color)
        }
        d += spacing
    }
}

private fun segmentLength(points: FloatArray, seg: Int): Float {
    val dx = points[seg * 2 + 2] - points[seg * 2]
    val dy = points[seg * 2 + 3] - points[seg * 2 + 1]
    return sqrt(dx * dx + dy * dy)
}

/** 元件引线段上的粒子（单段直线版）。 */
private fun DrawScope.drawLeadParticles(
    a: Offset, b: Offset, forward: Boolean, offset: Float, spacing: Float,
    color: Color, scale: Float, yOffset: Float, drawArrows: Boolean,
    cache: CanvasCache
) {
    val total = (b - a).getDistance()
    if (total < 12f || spacing <= 0f) return
    val radius = 3.2.dp.toPx() * scale.coerceIn(0.8f, 1.3f)
    val arrowS = 6.5.dp.toPx() * scale.coerceIn(0.8f, 1.3f)
    val dirSign = if (forward) 1f else -1f
    var d = offset.mod(spacing)
    var guard = 0
    while (d < total && guard++ < 60) {
        val along = if (forward) d else total - d
        val t = along / total
        val px = a.x + (b.x - a.x) * t
        val py = a.y + (b.y - a.y) * t + yOffset
        drawCircle(color.copy(alpha = 0.95f), radius, Offset(px, py))
        if (drawArrows && guard % 2 == 1) {
            val path = cache.arrowPath
            path.reset()
            path.moveTo(px + dirSign * arrowS, py)
            path.lineTo(px - dirSign * arrowS * 0.6f, py + arrowS * 0.62f)
            path.lineTo(px - dirSign * arrowS * 0.6f, py - arrowS * 0.62f)
            path.close()
            drawPath(path, color)
        }
        d += spacing
    }
}

private fun DrawScope.drawPolyline(
    points: FloatArray, color: Color, width: Float, dash: PathEffect?, cache: CanvasCache
) {
    if (points.size < 4) return
    val path = cache.arrowPath
    path.reset()
    path.moveTo(points[0], points[1])
    var i = 2
    while (i + 1 < points.size) {
        path.lineTo(points[i], points[i + 1])
        i += 2
    }
    drawPath(
        path, color,
        style = Stroke(width = width, cap = StrokeCap.Round, pathEffect = dash)
    )
}

// ==================== 课本标准元件符号 ====================

/**
 * 中国初中课本符号（轴线水平、A 左 B 右、浅线深底）：
 * 电源长正短负竖线、开关闸刀、电阻空心矩形框、变阻器矩形框+滑片 P 箭头、
 * 电灯圆圈内叉、电表圆圈 A/V。亮度仍按实际功率（填充+光晕），数值标签不变。
 */
private fun DrawScope.drawComponentSymbol(
    sc: SceneComponent,
    strokeScale: Float,
    textMeasurer: TextMeasurer,
    cache: CanvasCache
) {
    val c = sc.comp
    val center = sc.center
    val a = sc.a
    val b = sc.b
    val scale = sc.compScale
    val alpha = sc.alpha
    val ink = LabColors.TextPrimary.copy(alpha = alpha)
    val lead = (if (sc.energized) LiveWireColor else IdleWireColor).copy(alpha = alpha)
    val w = 2.dp.toPx() * strokeScale // 符号线宽契约 2dp
    val bodyHalf = BodyHalfDp.toPx() * scale // 本体 48dp，引线至端子共 72dp
    val left = center + Offset(-bodyHalf, 0f)
    val right = center + Offset(bodyHalf, 0f)
    val textCache = cache.textCache

    fun leads() {
        drawLine(lead, a, left, w, StrokeCap.Round)
        drawLine(lead, right, b, w, StrokeCap.Round)
    }

    when (c.type) {
        ComponentType.WIRE -> {
            drawLine(lead, a, b, w, StrokeCap.Round)
            drawCircle(lead, 3.dp.toPx() * strokeScale, center)
        }

        ComponentType.POWER_SOURCE -> {
            leads()
            val plateGap = 5.dp.toPx() * scale
            // 长线正极（左/A）、短粗线负极（右/B），课本电池符号
            drawLine(
                ink,
                center + Offset(-plateGap, -19.dp.toPx() * scale),
                center + Offset(-plateGap, 19.dp.toPx() * scale),
                2.2.dp.toPx() * strokeScale, StrokeCap.Round
            )
            drawLine(
                ink,
                center + Offset(plateGap, -10.dp.toPx() * scale),
                center + Offset(plateGap, 10.dp.toPx() * scale),
                5.5.dp.toPx() * strokeScale, StrokeCap.Round
            )
            drawLine(lead, left, center + Offset(-plateGap, 0f), w, StrokeCap.Round)
            drawLine(lead, center + Offset(plateGap, 0f), right, w, StrokeCap.Round)
            drawCenteredText(
                textMeasurer, textCache, "+",
                center + Offset(-plateGap - 10.dp.toPx() * scale, -17.dp.toPx() * scale),
                fontSizeSp = 14f, weight = FontWeight.Bold, italic = false,
                color = LabColors.TextPrimary
            )
            drawCenteredText(
                textMeasurer, textCache, "−",
                center + Offset(plateGap + 10.dp.toPx() * scale, -17.dp.toPx() * scale),
                fontSizeSp = 14f, weight = FontWeight.Bold, italic = false,
                color = LabColors.TextPrimary
            )
        }

        ComponentType.SWITCH -> {
            leads()
            // 两触点小圆 + 闸刀：断开斜起、闭合落下（课本开关符号）
            drawCircle(ink, 3.dp.toPx() * strokeScale, left)
            drawCircle(ink, 3.dp.toPx() * strokeScale, right)
            val bladeEnd = if (c.closed) {
                right
            } else {
                left + Offset((right.x - left.x) * 0.9f, -26.dp.toPx() * scale)
            }
            drawLine(ink, left, bladeEnd, 2.6.dp.toPx() * strokeScale, StrokeCap.Round)
        }

        ComponentType.RESISTOR, ComponentType.RHEOSTAT -> {
            leads()
            // 空心矩形框串在导线上（课本电阻符号），底色填充遮住框内引线
            val rectSize = Size(bodyHalf * 2, 30.dp.toPx() * scale) // 本体 48×30dp
            val rectTopLeft = center - Offset(rectSize.width / 2, rectSize.height / 2)
            drawRect(CanvasBg.copy(alpha = alpha), rectTopLeft, rectSize)
            drawRect(ink, rectTopLeft, rectSize, style = Stroke(w))
            if (c.type == ComponentType.RHEOSTAT) {
                // 滑片 P：箭头压在矩形框上沿，P 斜体标签在旁（课本变阻器符号）
                val pos = c.sliderPosition.toFloat()
                    .let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0.5f }
                val sliderX = left.x + (right.x - left.x) * pos
                val topY = rectTopLeft.y
                val stemTopY = center.y - 28.dp.toPx() * scale
                drawLine(
                    ink, Offset(sliderX, stemTopY), Offset(sliderX, topY),
                    2.4.dp.toPx() * strokeScale, StrokeCap.Round
                )
                // 箭头尖压住框上沿
                val path = cache.arrowPath
                path.reset()
                val s = 5.5.dp.toPx() * scale
                path.moveTo(sliderX, topY + s * 0.4f)
                path.lineTo(sliderX - s * 0.72f, topY - s)
                path.lineTo(sliderX + s * 0.72f, topY - s)
                path.close()
                drawPath(path, ink)
                // 滑片横杆（P 的手柄）
                drawLine(
                    ink,
                    Offset(sliderX - 7.dp.toPx() * scale, stemTopY),
                    Offset(sliderX + 7.dp.toPx() * scale, stemTopY),
                    2.4.dp.toPx() * strokeScale, StrokeCap.Round
                )
                drawCenteredText(
                    textMeasurer, textCache, "P",
                    Offset(sliderX + 13.dp.toPx() * scale, stemTopY - 2.dp.toPx() * scale),
                    fontSizeSp = 13f, weight = FontWeight.Bold, italic = true,
                    color = LabColors.TextPrimary
                )
            }
        }

        ComponentType.LAMP -> {
            leads()
            // 圆圈内叉（课本电灯符号）；亮度按实际功率填充
            val r = 18.dp.toPx() * scale // 直径 36dp
            val rated = if (c.ratedPower > 1e-9) c.ratedPower else 3.0
            val ratio = ((sc.resultPower?.let { abs(it) } ?: 0.0) / rated).toFloat()
                .let { if (it.isFinite()) it.coerceIn(0f, 1.6f) else 0f }
            val lit = ratio > 0.01f
            // 亮度 sqrt 映射：低功率也看得见，超额定不再继续变亮（改红色警告）
            val bright = sqrt(ratio.coerceAtMost(1f))
            drawCircle(
                if (lit) LabColors.Accent.copy(alpha = (0.08f + 0.30f * bright) * alpha)
                else CanvasBg.copy(alpha = alpha),
                r, center
            )
            drawCircle(ink, r, center, style = Stroke(w))
            val cross = if (ratio > 1.05f) {
                LabColors.Danger.copy(alpha = alpha) // 超额定警告色
            } else if (lit) {
                Color(
                    red = 0.85f + 0.15f * bright,
                    green = 0.55f + 0.25f * bright,
                    blue = 0.20f
                ).copy(alpha = alpha)
            } else ink
            val d = r * 0.68f
            drawLine(
                cross, center + Offset(-d, -d), center + Offset(d, d),
                w * 0.95f, StrokeCap.Round
            )
            drawLine(
                cross, center + Offset(-d, d), center + Offset(d, -d),
                w * 0.95f, StrokeCap.Round
            )
            if (ratio > 1.05f) {
                drawCenteredText(
                    textMeasurer, textCache, "!",
                    center + Offset(r * 0.95f, -r * 0.95f),
                    fontSizeSp = 13f, weight = FontWeight.Bold, italic = false,
                    color = LabColors.Danger
                )
            }
        }

        ComponentType.AMMETER, ComponentType.VOLTMETER -> {
            leads()
            // 圆圈 A / 圆圈 V（课本电表符号，斜体字母居中）
            val r = 18.dp.toPx() * scale
            drawCircle(CanvasBg.copy(alpha = alpha), r, center)
            drawCircle(ink, r, center, style = Stroke(w))
            drawCenteredText(
                textMeasurer, textCache,
                if (c.type == ComponentType.AMMETER) "A" else "V",
                center,
                fontSizeSp = 16f, weight = FontWeight.Bold, italic = true,
                color = LabColors.TextPrimary
            )
        }
    }
}

// ==================== 辅助函数 ====================

/** 数值标注文本（统一单位）；导线/开关不标数值。场景构建时算一次并缓存。 */
private fun valueAnnotation(c: CircuitComponent, solution: CircuitSolution?): String? {
    val r = solution?.results?.get(c.id)
    return when (c.type) {
        ComponentType.POWER_SOURCE -> "${fmt(c.voltage)} V"
        ComponentType.AMMETER -> r?.let { "${fmt(abs(it.current))} A" }
        ComponentType.VOLTMETER -> r?.let { "${fmt(abs(it.voltage))} V" }
        ComponentType.RESISTOR, ComponentType.LAMP ->
            r?.let { "U=${fmt(abs(it.voltage))} V · I=${fmt(abs(it.current))} A" }
        ComponentType.RHEOSTAT -> {
            val eff = c.effectiveResistance() ?: 0.0
            if (r != null) "接入 ${fmt(eff)} Ω · I=${fmt(abs(r.current))} A"
            else "接入 ${fmt(eff)} Ω"
        }
        ComponentType.SWITCH, ComponentType.WIRE -> null
    }
}

private fun fmt(v: Double): String {
    if (!v.isFinite()) return "—"
    return String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

/** 并行导线分道偏移：同一对端子附近多根线错开，避免完全重叠。 */
private fun laneOffset(id: String, scale: Float): Float {
    val lane = ((id.hashCode() % 5) + 5) % 5 - 2
    return lane * 7f * scale.coerceIn(0.7f, 1.4f)
}

/**
 * 曼哈顿走线点列：先水平出端子、竖直转折、水平入端子（横平竖直）。
 * 同行直连；竖直段 x 取中点加分道偏移，并保证出线水平段有最小长度。
 */
private fun manhattanPoints(from: Offset, to: Offset, lane: Float): List<Offset> {
    if (abs(from.y - to.y) < 2f) return listOf(from, to)
    if (abs(from.x - to.x) < 2f) {
        val midY = (from.y + to.y) / 2f
        return listOf(from, Offset(from.x, midY), Offset(to.x, midY), to)
            .distinctConsecutive()
    }
    val stub = 18f
    var midX = (from.x + to.x) / 2f + lane
    val lo = minOf(from.x, to.x) + stub
    val hi = maxOf(from.x, to.x) - stub
    midX = if (hi > lo) midX.coerceIn(lo, hi) else (from.x + to.x) / 2f
    return listOf(
        from,
        Offset(midX, from.y),
        Offset(midX, to.y),
        to
    ).distinctConsecutive()
}

private fun List<Offset>.distinctConsecutive(): List<Offset> {
    val out = mutableListOf<Offset>()
    for (p in this) {
        if (out.isEmpty() || (out.last() - p).getDistance() > 1f) out += p
    }
    return if (out.size >= 2) out else this
}

/** 折线前 [fraction] 长度部分（新导线生成动画）。 */
private fun partialPolyline(points: List<Offset>, fraction: Float): List<Offset> {
    if (fraction >= 1f || points.size < 2) return points
    if (fraction <= 0f) return listOf(points.first(), points.first())
    var total = 0f
    for (i in 0 until points.size - 1) total += (points[i + 1] - points[i]).getDistance()
    var remain = total * fraction
    val out = mutableListOf(points.first())
    for (i in 0 until points.size - 1) {
        val seg = (points[i + 1] - points[i]).getDistance()
        if (seg <= remain) {
            out += points[i + 1]; remain -= seg
        } else {
            val t = if (seg > 0f) remain / seg else 0f
            out += points[i] + (points[i + 1] - points[i]) * t
            break
        }
    }
    return out
}

/** 两线段的真交叉点（横竖相交且不在端点）；共线/端点相接返回 null。 */
private fun segmentCrossing(
    a1x: Float, a1y: Float, a2x: Float, a2y: Float,
    b1x: Float, b1y: Float, b2x: Float, b2y: Float
): Offset? {
    val aHoriz = abs(a1y - a2y) < 1.5f
    val aVert = abs(a1x - a2x) < 1.5f
    val bHoriz = abs(b1y - b2y) < 1.5f
    val bVert = abs(b1x - b2x) < 1.5f
    val margin = 9f
    return when {
        aHoriz && bVert -> {
            val x = b1x; val y = a1y
            if (x > minOf(a1x, a2x) + margin && x < maxOf(a1x, a2x) - margin &&
                y > minOf(b1y, b2y) + margin && y < maxOf(b1y, b2y) - margin
            ) Offset(x, y) else null
        }
        aVert && bHoriz -> segmentCrossing(b1x, b1y, b2x, b2y, a1x, a1y, a2x, a2y)
        else -> null
    }
}

private fun pointSegmentDistance(p: Offset, a: Offset, b: Offset): Float {
    val ab = b - a
    val len2 = ab.x * ab.x + ab.y * ab.y
    if (len2 <= 0f) return (p - a).getDistance()
    val t = (((p - a).x * ab.x + (p - a).y * ab.y) / len2).coerceIn(0f, 1f)
    return (p - (a + ab * t)).getDistance()
}

private fun pillRect(center: Offset, textSize: Size): Rect {
    val w = textSize.width + 16f
    val h = textSize.height + 8f
    return Rect(center.x - w / 2, center.y - h / 2, center.x + w / 2, center.y + h / 2)
}

/** 线段与矩形相交（Liang-Barsky 裁剪判交，解析式零采样零分配）。 */
private fun segmentIntersectsRect(
    x1: Float, y1: Float, x2: Float, y2: Float, rect: Rect
): Boolean {
    val dx = x2 - x1
    val dy = y2 - y1
    var t0 = 0f
    var t1 = 1f
    // 四条边依次裁剪
    if (abs(dx) < 1e-6f) {
        if (x1 < rect.left || x1 > rect.right) return false
    } else {
        var ta = (rect.left - x1) / dx
        var tb = (rect.right - x1) / dx
        if (ta > tb) { val tmp = ta; ta = tb; tb = tmp }
        t0 = maxOf(t0, ta); t1 = minOf(t1, tb)
        if (t0 > t1) return false
    }
    if (abs(dy) < 1e-6f) {
        if (y1 < rect.top || y1 > rect.bottom) return false
    } else {
        var ta = (rect.top - y1) / dy
        var tb = (rect.bottom - y1) / dy
        if (ta > tb) { val tmp = ta; ta = tb; tb = tmp }
        t0 = maxOf(t0, ta); t1 = minOf(t1, tb)
        if (t0 > t1) return false
    }
    return true
}

/** 带底衬的标签：不压导线、深色底上可读。文本布局走缓存。 */
private fun DrawScope.drawLabelPill(
    measurer: TextMeasurer, textCache: TextCache, text: String, center: Offset,
    fontSizeSp: Float, weight: FontWeight, italic: Boolean, color: Color, alpha: Float
) {
    if (!center.x.isFinite() || !center.y.isFinite() || text.isEmpty()) return
    runCatching {
        val layout = textCache.layout(measurer, text, fontSizeSp, weight, italic, color)
        val w = layout.size.width + 16f
        val h = layout.size.height + 8f
        val topLeft = Offset(center.x - w / 2, center.y - h / 2)
        drawRoundRect(
            Color(0xFF0B1220).copy(alpha = 0.82f * alpha), topLeft, Size(w, h),
            CornerRadius(h / 2, h / 2)
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.10f * alpha),
            topLeft = topLeft, size = Size(w, h),
            cornerRadius = CornerRadius(h / 2, h / 2),
            style = Stroke(1f)
        )
        drawText(
            layout,
            topLeft = Offset(
                center.x - layout.size.width / 2f,
                center.y - layout.size.height / 2f
            )
        )
    }
}

private fun DrawScope.drawCenteredText(
    measurer: TextMeasurer, textCache: TextCache, text: String, center: Offset,
    fontSizeSp: Float, weight: FontWeight, italic: Boolean, color: Color
) {
    if (!center.x.isFinite() || !center.y.isFinite() || text.isEmpty()) return
    runCatching {
        val layout = textCache.layout(measurer, text, fontSizeSp, weight, italic, color)
        drawText(
            layout,
            topLeft = Offset(
                center.x - layout.size.width / 2f,
                center.y - layout.size.height / 2f
            )
        )
    }
}

private fun clampPan(pan: Offset, width: Int, height: Int): Offset {
    if (!pan.x.isFinite() || !pan.y.isFinite()) return Offset.Zero
    val maxX = (width.coerceAtLeast(1) * 2).toFloat()
    val maxY = (height.coerceAtLeast(1) * 2).toFloat()
    return Offset(pan.x.coerceIn(-maxX, maxX), pan.y.coerceIn(-maxY, maxY))
}
