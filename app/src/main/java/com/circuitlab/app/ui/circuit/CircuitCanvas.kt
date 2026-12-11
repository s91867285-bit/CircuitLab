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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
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
 * 电路画布：标准化电路图 + 实时模拟标注 + 编辑手势。
 *
 * 视觉：深墨蓝科技玻璃底、网格吸附线、横平竖直（曼哈顿）走线；
 * 未通电导线蓝灰、通电导线强调色 + 电流粒子/箭头沿真实电流方向流动；
 * 交叉导线画跨线桥、连接节点画实心点、未连接端子画空心环，三者可区分；
 * 数值标签带底衬并自动避让（选中优先，避不开的低优先级标签不画，绝不重叠）。
 *
 * 手势：双指缩放（绕双指中心）/平移、单指拖元件（绝对坐标+网格吸附由上层做）、
 * 拖变阻器滑片实时改接入阻值、点端子连线、点导线选中、点空白取消/放置模式落点、
 * 双击空白复位视图。触控范围：端子/滑片 ≥52dp、元件 ≥92×72dp、导线 ±14dp。
 *
 * @param animationPhase 外部电流动画相位 0..1；null 时内部按 [animationRunning]/
 *        [animationSpeed]/[animationEnabled] 驱动，[stepSignal] 变化时单步前进，
 *        [resetSignal] 变化时相位归零。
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
    onComponentClick: ((String) -> Unit)? = null,
    onTerminalClick: ((String, Boolean) -> Unit)? = null,
    onComponentDrag: ((String, Offset) -> Unit)? = null,
    onComponentDragEnd: ((String) -> Unit)? = null,
    onRheostatDrag: ((String, Double) -> Unit)? = null,
    onWireClick: ((String) -> Unit)? = null,
    onCanvasTapAt: ((Offset) -> Unit)? = null,
    onBackgroundClick: (() -> Unit)? = null
) {
    val safeComponents = remember(circuit) {
        circuit.components.filter { it.id.isNotBlank() }.distinctBy { it.id }.take(200)
    }
    val autoPositions = remember(safeComponents.map { it.id }) { autoLayoutPositions(circuit) }
    val effectivePositions = remember(positions, autoPositions) {
        (autoPositions + positions).mapValues { (_, pos) ->
            Offset(
                if (pos.x.isFinite()) pos.x.coerceIn(-1f, 2f) else 0.5f,
                if (pos.y.isFinite()) pos.y.coerceIn(-1f, 2f) else 0.5f
            )
        }
    }
    val safeWires = remember(explicitWires) {
        explicitWires?.filter { it.id.isNotBlank() }?.distinctBy { it.id }?.take(500)
    }
    val hasCurrent = remember(solution) {
        solution != null && solution.fault != CircuitFault.SHORT_CIRCUIT &&
            solution.results.values.any { it.current.isFinite() && abs(it.current) > 1e-4 }
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }

    // ---- 电流相位：运行/暂停/调速/单步/重置 ----
    val phaseAnim = remember { Animatable(0f) }
    val speedSafe = animationSpeed.let { if (it.isFinite()) it.coerceIn(0.1f, 4f) else 1f }
    LaunchedEffect(animationEnabled, animationRunning, speedSafe, hasCurrent, animationPhase) {
        if (animationPhase != null || !animationEnabled || !animationRunning || !hasCurrent) {
            return@LaunchedEffect
        }
        var last = withFrameMillis { it }
        while (true) {
            val now = withFrameMillis { it }
            val dt = (now - last).coerceIn(0L, 100L)
            last = now
            // 一圈约 1.6s（速度 1×），与粒子间距配合
            phaseAnim.snapTo((phaseAnim.value + dt / 1600f * speedSafe).mod(1f))
        }
    }
    var lastStep by remember { mutableStateOf(stepSignal) }
    LaunchedEffect(stepSignal) {
        if (stepSignal != lastStep) {
            lastStep = stepSignal
            runCatching {
                phaseAnim.animateTo(phaseAnim.value + 0.125f, tween(220))
                phaseAnim.snapTo(phaseAnim.value.mod(1f))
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
    val phase = (animationPhase ?: phaseAnim.value)
        .let { if (it.isFinite()) it.mod(1f) else 0f }

    // ---- 选中缩放脉冲 / 删除淡出 / 新导线生成动画 ----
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

    // ---- 仪表指针平滑（文本读数仍为引擎准确值） ----
    val meterNeedle = remember { mutableStateMapOf<String, Float>() }
    for (c in safeComponents) {
        if (c.type == ComponentType.AMMETER || c.type == ComponentType.VOLTMETER) {
            key(c.id) {
                val r = solution?.results?.get(c.id)
                val raw = if (c.type == ComponentType.AMMETER) {
                    abs(r?.current ?: 0.0) / 3.0
                } else {
                    abs(r?.voltage ?: 0.0) / 15.0
                }
                val target = raw.toFloat().let { if (it.isFinite()) it.coerceIn(0f, 1.15f) else 0f }
                val animated by animateFloatAsState(target, tween(380), label = "needle")
                SideEffect {
                    if (meterNeedle[c.id] != animated) meterNeedle[c.id] = animated
                }
            }
        }
    }

    var lastViewportReset by remember { mutableStateOf(viewportResetSignal) }
    LaunchedEffect(viewportResetSignal) {
        if (viewportResetSignal != lastViewportReset) {
            lastViewportReset = viewportResetSignal
            val startScale = scale
            val startPan = pan
            val anim = Animatable(0f)
            runCatching {
                anim.animateTo(1f, tween(300)) {
                    scale = startScale + (1f - startScale) * value
                    pan = Offset(
                        startPan.x * (1f - value), startPan.y * (1f - value)
                    )
                }
            }
        }
    }

    val textMeasurer = rememberTextMeasurer()
    val latestComponents by rememberUpdatedState(safeComponents)
    val latestPositions by rememberUpdatedState(effectivePositions)
    val latestWires by rememberUpdatedState(safeWires)
    val latestPlacement by rememberUpdatedState(placementActive)
    val latestOnComponentClick by rememberUpdatedState(onComponentClick)
    val latestOnTerminalClick by rememberUpdatedState(onTerminalClick)
    val latestOnComponentDrag by rememberUpdatedState(onComponentDrag)
    val latestOnComponentDragEnd by rememberUpdatedState(onComponentDragEnd)
    val latestOnRheostatDrag by rememberUpdatedState(onRheostatDrag)
    val latestOnWireClick by rememberUpdatedState(onWireClick)
    val latestOnCanvasTapAt by rememberUpdatedState(onCanvasTapAt)
    val latestOnBackgroundClick by rememberUpdatedState(onBackgroundClick)

    val shape = RoundedCornerShape(20.dp)
    var canvasModifier = modifier
        .fillMaxWidth()
        .height(340.dp)
        .clip(shape)
        .background(Color(0xFF0D1526))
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
            val halfPx = 34.dp.toPx()
            val terminalHitPx = 27.dp.toPx()
            val sliderHitPx = 28.dp.toPx()
            val wireHitPx = 15.dp.toPx()

            fun screenCenter(pos: Offset): Offset {
                val base = Offset(pos.x * size.width, pos.y * size.height)
                val center = Offset(size.width / 2f, size.height / 2f)
                return center + (base - center) * scale + pan
            }
            fun terminalPoint(id: String, isA: Boolean): Offset? {
                val pos = latestPositions[id] ?: return null
                return screenCenter(pos) + Offset((if (isA) -halfPx else halfPx) * scale, 0f)
            }
            fun hitTerminal(point: Offset): Pair<String, Boolean>? {
                if (latestOnTerminalClick == null) return null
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
            fun hitSlider(point: Offset): String? {
                if (latestOnRheostatDrag == null) return null
                for (c in latestComponents.asReversed()) {
                    if (c.type != ComponentType.RHEOSTAT) continue
                    val pos = latestPositions[c.id] ?: continue
                    val center = screenCenter(pos)
                    val bodyHalf = 20.dp.toPx() * scale
                    val sliderX = center.x - bodyHalf + 2f * bodyHalf *
                        c.sliderPosition.toFloat()
                            .let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0.5f }
                    val thumb = Offset(sliderX, center.y - 16.dp.toPx() * scale)
                    if ((point - thumb).getDistance() <= sliderHitPx) return c.id
                }
                return null
            }
            fun hitComponent(point: Offset): String? {
                for (c in latestComponents.asReversed()) {
                    val pos = latestPositions[c.id] ?: continue
                    val center = screenCenter(pos)
                    if (abs(point.x - center.x) <= 48.dp.toPx() * scale.coerceAtLeast(0.8f) &&
                        abs(point.y - center.y) <= 38.dp.toPx() * scale.coerceAtLeast(0.8f)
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
                    val pts = manhattanPoints(from, to, laneOffset(w.id, scale))
                    for (i in 0 until pts.size - 1) {
                        val d = pointSegmentDistance(point, pts[i], pts[i + 1])
                        if (d <= bestDist) { bestDist = d; best = w.id }
                    }
                }
                return best
            }
            fun sliderPositionAt(id: String, point: Offset): Double? {
                val pos = latestPositions[id] ?: return null
                val center = screenCenter(pos)
                val bodyHalf = 20.dp.toPx() * scale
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
                                val oldScale = scale
                                val newScale = (scale * distance / prevDistance)
                                    .let { if (it.isFinite()) it.coerceIn(0.45f, 3.2f) else scale }
                                // 绕双指中心缩放：中心下方的电路点保持不动，再叠加中心移动
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val ratio = if (oldScale > 0f) newScale / oldScale else 1f
                                val anchored = centroid - center -
                                    (prevCentroid!! - center - pan) * ratio
                                scale = newScale
                                pan = clampPan(anchored, size.width, size.height)
                            }
                            prevCentroid = centroid
                            prevDistance = distance
                            downPos = null; hitId = null; hitTerm = null
                            hitWireId = null; sliderId = null; moved = true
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
                                dragStartPos = hitId?.let { latestPositions[it] }
                            } else {
                                val delta = change.position - lastPos
                                lastPos = change.position
                                if ((change.position - downPos!!).getDistance() >
                                    viewConfiguration.touchSlop
                                ) moved = true
                                if (moved) {
                                    when {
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
                                            pan = clampPan(pan + delta, size.width, size.height)
                                    }
                                }
                            }
                            change.consume()
                        }
                        else -> {
                            prevCentroid = null; prevDistance = 0f
                            val down = downPos
                            if (down != null && moved) {
                                val endId = sliderId ?: hitId
                                if (endId != null) {
                                    runCatching { latestOnComponentDragEnd?.invoke(endId) }
                                }
                            } else if (down != null) {
                                runCatching {
                                    when {
                                        latestPlacement && latestOnCanvasTapAt != null &&
                                            size.width > 0 && size.height > 0 && scale > 0f -> {
                                            val center = Offset(
                                                size.width / 2f, size.height / 2f
                                            )
                                            val base = center + (down - center - pan) / scale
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
                                                scale = 1f; pan = Offset.Zero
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
                            hitWireId = null; sliderId = null; dragStartPos = null
                            moved = false
                        }
                    }
                }
            }
        }
    }

    Canvas(canvasModifier) {
        val halfPx = 34.dp.toPx()
        val strokeScale = sqrt(scale).coerceIn(0.8f, 1.6f)
        val fontScale = sqrt(scale).coerceIn(0.85f, 1.25f)

        fun screenCenter(pos: Offset): Offset {
            val base = Offset(pos.x * size.width, pos.y * size.height)
            val center = Offset(size.width / 2f, size.height / 2f)
            return center + (base - center) * scale + pan
        }

        // ---- 背景：网格线（与吸附粒度对齐，放置模式更亮） ----
        if (size.width > 0f && size.height > 0f) {
            val gridAlpha = if (placementActive) 0.11f else 0.05f
            var step = 0f
            var guard = 0
            while (step <= 1.0001f && guard++ < 60) {
                val major = abs(step * 4f - kotlin.math.round(step * 4f)) < 0.001f
                val x = screenCenter(Offset(step, 0f)).x
                if (x in -4f..size.width + 4f) {
                    drawLine(
                        Color.White.copy(alpha = if (major) gridAlpha * 1.7f else gridAlpha),
                        Offset(x, 0f), Offset(x, size.height), 1f
                    )
                }
                val y = screenCenter(Offset(0f, step)).y
                if (y in -4f..size.height + 4f) {
                    drawLine(
                        Color.White.copy(alpha = if (major) gridAlpha * 1.7f else gridAlpha),
                        Offset(0f, y), Offset(size.width, y), 1f
                    )
                }
                step += 0.05f
            }
        }

        val centers = HashMap<String, Offset>()
        for (c in safeComponents) {
            centers[c.id] = screenCenter(effectivePositions[c.id] ?: Offset(0.5f, 0.5f))
        }
        fun terminalPoint(c: CircuitComponent, isA: Boolean): Offset {
            val center = centers[c.id] ?: Offset.Zero
            val s = scale * if (c.id == selectedId) selectPulse.value else 1f
            return center + Offset((if (isA) -halfPx else halfPx) * s, 0f)
        }
        val byId = safeComponents.associateBy { it.id }

        // 连接端子集合：上层传入优先，否则同节点多端子视为已连接
        val connectedKeys: Set<String> = connectedTerminalKeys ?: run {
            val byNode = HashMap<String, MutableList<String>>()
            for (c in safeComponents) {
                byNode.getOrPut(c.nodeA) { mutableListOf() }.add("${c.id}#A")
                byNode.getOrPut(c.nodeB) { mutableListOf() }.add("${c.id}#B")
            }
            byNode.values.filter { it.size >= 2 }.flatten().toSet()
        }
        val terminalWireCount = HashMap<String, Int>()
        safeWires?.forEach { w ->
            val fk = "${w.fromComponent}#${if (w.fromTerminalA) "A" else "B"}"
            val tk = "${w.toComponent}#${if (w.toTerminalA) "A" else "B"}"
            terminalWireCount[fk] = (terminalWireCount[fk] ?: 0) + 1
            terminalWireCount[tk] = (terminalWireCount[tk] ?: 0) + 1
        }

        // ---- 导线绘制数据（曼哈顿折线 + 真实电流方向/大小） ----
        data class WireDraw(
            val id: String?,
            val points: List<Offset>,
            val current: Double,
            val forward: Boolean,
            val selected: Boolean,
            val deleting: Boolean,
            val grow: Float
        )
        fun wireCurrent(fromId: String, fromA: Boolean, toId: String, toA: Boolean):
            Pair<Double, Boolean> {
            // 端子流入元件的电流：A 端为 +I（A→B），B 端为 −I。
            // 导线电流方向 = 离开 from 元件、进入 to 元件的方向。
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
        val wireDraws = mutableListOf<WireDraw>()
        if (safeWires != null) {
            for (w in safeWires) {
                val fromC = byId[w.fromComponent] ?: continue
                val toC = byId[w.toComponent] ?: continue
                val from = terminalPoint(fromC, w.fromTerminalA)
                val to = terminalPoint(toC, w.toTerminalA)
                val (current, forward) = wireCurrent(
                    w.fromComponent, w.fromTerminalA, w.toComponent, w.toTerminalA
                )
                wireDraws += WireDraw(
                    id = w.id,
                    points = manhattanPoints(from, to, laneOffset(w.id, scale)),
                    current = current,
                    forward = forward,
                    selected = w.id == selectedWireId,
                    deleting = w.id in deletingWireIds,
                    grow = if (w.id == newestWireId) wireGrow.value else 1f
                )
            }
        } else {
            val terminalsByNode = LinkedHashMap<String, MutableList<Pair<CircuitComponent, Boolean>>>()
            for (c in safeComponents) {
                terminalsByNode.getOrPut(c.nodeA) { mutableListOf() }.add(c to true)
                terminalsByNode.getOrPut(c.nodeB) { mutableListOf() }.add(c to false)
            }
            for ((_, terminals) in terminalsByNode) {
                if (terminals.size < 2) continue
                val first = terminals[0]
                for (t in terminals.drop(1)) {
                    val (current, forward) = wireCurrent(first.first.id, first.second, t.first.id, t.second)
                    wireDraws += WireDraw(
                        id = null,
                        points = manhattanPoints(
                            terminalPoint(first.first, first.second),
                            terminalPoint(t.first, t.second),
                            laneOffset("${first.first.id}-${t.first.id}", scale)
                        ),
                        current = current, forward = forward,
                        selected = false, deleting = false, grow = 1f
                    )
                }
            }
        }

        val shortCircuit = solution?.fault == CircuitFault.SHORT_CIRCUIT
        val idleWire = Color(0xFF7E93B8)          // 未通电蓝灰
        val liveWire = Color(0xFF35C4B5)          // 通电青
        val wireWidth = 2.4.dp.toPx() * strokeScale

        for (wire in wireDraws) {
            val energized = !shortCircuit && wire.current > 1e-4
            val color = when {
                shortCircuit -> LabColors.Danger
                wire.selected -> LabColors.Accent
                energized -> liveWire
                else -> idleWire
            }.copy(alpha = if (wire.deleting) deletingAlpha else 1f)
            val width = if (wire.selected) wireWidth * 1.7f else wireWidth
            val pts = partialPolyline(wire.points, wire.grow.coerceIn(0f, 1f))
            if (wire.selected) {
                drawPolyline(pts, LabColors.Accent.copy(alpha = 0.22f), width * 2.6f)
            }
            drawPolyline(
                pts, color, width,
                dash = if (shortCircuit) PathEffect.dashPathEffect(floatArrayOf(10f, 7f)) else null
            )
            // 电流粒子 + 箭头：沿真实方向，间距/速度随电流大小
            if (energized && animationEnabled && wire.grow >= 1f) {
                val spacing = 52.dp.toPx()
                val speedFactor = (0.55f + min(1.6f, (wire.current * 1.2f).toFloat()))
                val offset = phase * spacing * speedFactor
                drawCurrentParticles(
                    wire.points, wire.forward, offset, spacing,
                    LabColors.Primary, scale
                )
            }
        }

        // ---- 交叉跨线桥：交叉但未连接处画小弧，与连接节点实心点区分 ----
        val crossings = mutableListOf<Offset>()
        for (i in wireDraws.indices) {
            for (j in i + 1 until wireDraws.size) {
                val a = wireDraws[i].points
                val b = wireDraws[j].points
                for (x in 0 until a.size - 1) {
                    for (y in 0 until b.size - 1) {
                        segmentCrossing(a[x], a[x + 1], b[y], b[y + 1])?.let { crossings += it }
                    }
                }
                if (crossings.size > 80) break
            }
            if (crossings.size > 80) break
        }
        for (p in crossings.distinctBy { "${it.x.toInt() / 6},${it.y.toInt() / 6}" }) {
            val r = 7.dp.toPx() * strokeScale
            drawCircle(Color(0xFF0D1526), r, p)
            drawArc(
                color = idleWire, startAngle = 180f, sweepAngle = 180f,
                useCenter = false,
                topLeft = p - Offset(r, r), size = Size(r * 2, r * 2),
                style = Stroke(wireWidth, cap = StrokeCap.Round)
            )
        }

        // ---- 元件 ----
        val placedLabelRects = mutableListOf<Rect>()
        val wireSegments = wireDraws.flatMap { w ->
            (0 until w.points.size - 1).map { w.points[it] to w.points[it + 1] }
        }
        // 标签优先级：选中 > 高亮/不确定 > 其余
        val labelOrder = safeComponents.sortedByDescending { c ->
            when {
                c.id == selectedId -> 3
                c.id in highlightedIds -> 2
                c.confidence.isFinite() && c.confidence < 0.8 -> 1
                else -> 0
            }
        }
        val labelPlan = HashMap<String, Pair<Offset?, Offset?>>() // value中心 to name中心
        if (showLabels || showValues) {
            for (c in labelOrder) {
                val center = centers[c.id] ?: continue
                val name = c.label.ifBlank { c.id }.take(24)
                val value = if (showValues) valueAnnotation(c, solution) else null
                val nameSize = measureTextSize(textMeasurer, name, 12f * fontScale, true)
                val valueSize = value?.let { measureTextSize(textMeasurer, it, 11f * fontScale, false) }
                val dy = 40.dp.toPx() * scale.coerceIn(0.8f, 1.3f)
                val candidates = listOf(
                    Offset(0f, -dy) to Offset(0f, dy),
                    Offset(0f, -dy * 1.55f) to Offset(0f, dy),
                    Offset(0f, -dy) to Offset(0f, dy * 1.55f),
                    Offset(52.dp.toPx(), -dy * 0.8f) to Offset(52.dp.toPx(), dy * 0.8f),
                    Offset(-52.dp.toPx(), -dy * 0.8f) to Offset(-52.dp.toPx(), dy * 0.8f),
                    Offset(0f, dy * 1.55f) to Offset(0f, dy * 2.1f),
                    Offset(0f, -dy * 2.1f) to Offset(0f, -dy * 1.55f)
                )
                var chosen: Pair<Offset?, Offset?>? = null
                for ((vOff, nOff) in candidates) {
                    val rects = mutableListOf<Rect>()
                    if (value != null && valueSize != null && showLabels) {
                        rects += pillRect(center + vOff, valueSize)
                    }
                    if (showLabels) rects += pillRect(center + nOff, nameSize)
                    val ok = rects.all { rect ->
                        placedLabelRects.none { it.overlaps(rect) } &&
                            wireSegments.none { (s, e) -> rectTouchesSegment(rect, s, e) }
                    }
                    if (ok) {
                        chosen = (if (value != null && showLabels) center + vOff else null) to
                            (if (showLabels) center + nOff else null)
                        placedLabelRects += rects
                        break
                    }
                }
                if (chosen == null && (c.id == selectedId || c.id in highlightedIds)) {
                    // 选中/高亮必须可见：放默认位（其余标签已为它让路的概率最高）
                    val vCenter = if (value != null && showLabels) center + Offset(0f, -dy) else null
                    val nCenter = if (showLabels) center + Offset(0f, dy) else null
                    if (vCenter != null && valueSize != null) {
                        placedLabelRects += pillRect(vCenter, valueSize)
                    }
                    if (nCenter != null) placedLabelRects += pillRect(nCenter, nameSize)
                    chosen = vCenter to nCenter
                }
                if (chosen != null) labelPlan[c.id] = chosen
            }
        }

        for (c in safeComponents) {
            val center = centers[c.id] ?: continue
            val compScale = scale * if (c.id == selectedId) selectPulse.value else 1f
            val a = terminalPoint(c, true)
            val b = terminalPoint(c, false)
            val result = solution?.results?.get(c.id)
            val isHighlighted = c.id in highlightedIds
            val isSelected = c.id == selectedId
            val uncertain = c.confidence.isFinite() && c.confidence < 0.8
            val deleting = c.id in deletingIds
            val alpha = if (deleting) deletingAlpha else 1f
            val energized = !shortCircuit && result != null &&
                result.current.isFinite() && abs(result.current) > 1e-4
            val connectedCount = listOf(true, false).count { isA ->
                "${c.id}#${if (isA) "A" else "B"}" in connectedKeys
            }

            // 灯泡光晕按实际功率（克制，不外溢成光污染）
            if (c.type == ComponentType.LAMP && result != null) {
                val rated = if (c.ratedPower > 1e-9) c.ratedPower else 3.0
                val ratio = (abs(result.power) / rated).toFloat()
                    .let { if (it.isFinite()) it.coerceIn(0f, 1.25f) else 0f }
                if (ratio > 0.01f) {
                    val glowR = (26f + 34f * ratio) * compScale
                    drawCircle(
                        LabColors.Accent.copy(alpha = 0.09f * ratio * alpha), glowR, center
                    )
                    drawCircle(
                        LabColors.Accent.copy(alpha = 0.13f * ratio * alpha),
                        glowR * 0.6f, center
                    )
                }
            }

            // 状态底衬：通电青绿微光 / 未连接灰虚线 / 短路红
            val boxSize = Size(100.dp.toPx() * compScale, 68.dp.toPx() * compScale)
            val boxTopLeft = center - Offset(boxSize.width / 2, boxSize.height / 2)
            when {
                shortCircuit -> drawRoundRect(
                    LabColors.Danger.copy(alpha = 0.10f * alpha), boxTopLeft, boxSize,
                    CornerRadius(14.dp.toPx(), 14.dp.toPx())
                )
                energized -> drawRoundRect(
                    LabColors.Primary.copy(alpha = 0.07f * alpha), boxTopLeft, boxSize,
                    CornerRadius(14.dp.toPx(), 14.dp.toPx())
                )
                connectedCount == 0 && safeComponents.size > 1 -> drawRoundRect(
                    color = Color.White.copy(alpha = 0.16f * alpha),
                    topLeft = boxTopLeft, size = boxSize,
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                    style = Stroke(
                        1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 6f))
                    )
                )
            }
            if (isHighlighted || isSelected || uncertain) {
                drawRoundRect(
                    color = when {
                        isSelected -> LabColors.Primary
                        uncertain -> LabColors.Accent
                        else -> LabColors.Secondary
                    }.copy(alpha = alpha),
                    topLeft = boxTopLeft, size = boxSize,
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                    style = Stroke(
                        width = if (isSelected) 2.2.dp.toPx() else 1.7.dp.toPx(),
                        pathEffect = if (uncertain && !isSelected) {
                            PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                        } else null
                    )
                )
            }
            // 状态点（右上角）：绿=通电 蓝=已连接 灰=未连接 红=短路
            val statusColor = when {
                shortCircuit -> LabColors.Danger
                energized -> LabColors.Primary
                connectedCount == 2 -> LabColors.Secondary
                connectedCount == 1 -> LabColors.Accent
                else -> LabColors.TextTertiary
            }
            val statusPos = center + Offset(boxSize.width / 2 - 9.dp.toPx(), -boxSize.height / 2 + 9.dp.toPx())
            drawCircle(Color(0xFF0D1526), 4.6.dp.toPx(), statusPos)
            drawCircle(statusColor.copy(alpha = alpha), 3.4.dp.toPx(), statusPos)

            drawComponentSymbol(
                c, center, a, b, compScale, strokeScale,
                actualPower = result?.power,
                energized = energized,
                needleFraction = meterNeedle[c.id],
                alpha = alpha,
                textMeasurer = textMeasurer
            )

            // 元件内部电流粒子（引线段上，方向真实）
            if (energized && animationEnabled && c.type != ComponentType.VOLTMETER) {
                val forward = if (c.type == ComponentType.POWER_SOURCE) {
                    (result?.current ?: 0.0) < 0
                } else {
                    (result?.current ?: 0.0) > 0
                }
                val spacing = 52.dp.toPx()
                drawCurrentParticles(
                    listOf(a, b), forward, phase * spacing, spacing,
                    LabColors.Primary.copy(alpha = 0.9f * alpha), compScale,
                    yOffset = -24.dp.toPx() * compScale
                )
            }

            // 端子：连接节点实心点 / 未连接空心环 / 待连脉冲环；选中时标 A/B
            for ((isA, point) in listOf(true to a, false to b)) {
                val key = "${c.id}#${if (isA) "A" else "B"}"
                val isPending = pendingTerminal?.first == c.id && pendingTerminal.second == isA
                val wireCount = terminalWireCount[key] ?: 0
                when {
                    isPending -> {
                        val pulse = 10.dp.toPx() + 2.5.dp.toPx() *
                            sin(phase * 2f * PI.toFloat()).let { if (it.isFinite()) it else 0f }
                        drawCircle(
                            LabColors.Accent, pulse, point,
                            style = Stroke(2.4.dp.toPx())
                        )
                        drawCircle(LabColors.Accent, 4.dp.toPx(), point)
                    }
                    key in connectedKeys -> {
                        val r = if (wireCount >= 2) 4.6.dp.toPx() else 3.6.dp.toPx()
                        drawCircle(Color(0xFF0D1526), r + 1.6.dp.toPx(), point)
                        drawCircle(
                            (if (energized) liveWire else idleWire).copy(alpha = alpha),
                            r, point
                        )
                        if (wireCount >= 2) {
                            drawCircle(
                                Color.White.copy(alpha = 0.55f * alpha),
                                r + 2.2.dp.toPx(), point, style = Stroke(1.dp.toPx())
                            )
                        }
                    }
                    onTerminalClick != null -> {
                        drawCircle(Color(0xFF0D1526), 6.dp.toPx(), point)
                        drawCircle(
                            LabColors.Accent.copy(alpha = 0.9f * alpha),
                            6.dp.toPx(), point, style = Stroke(1.9.dp.toPx())
                        )
                        drawCircle(LabColors.Accent.copy(alpha = alpha), 2.dp.toPx(), point)
                    }
                    else -> drawCircle(idleWire, 2.8.dp.toPx() * strokeScale, point)
                }
                if (isSelected || isPending) {
                    drawCenteredText(
                        textMeasurer, if (isA) "A" else "B",
                        point + Offset(0f, -15.dp.toPx() * compScale),
                        TextStyle(
                            color = LabColors.Accent,
                            fontSize = (10f * fontScale).sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }

            // 标签（避让计划）
            val plan = labelPlan[c.id]
            if (plan != null) {
                val (valueCenter, nameCenter) = plan
                if (valueCenter != null) {
                    valueAnnotation(c, solution)?.let { text ->
                        drawLabelPill(
                            textMeasurer, text, valueCenter,
                            TextStyle(
                                color = if (shortCircuit) LabColors.Danger else Color(0xFF6FE3C1),
                                fontSize = (11f * fontScale).sp,
                                fontWeight = FontWeight.Medium
                            ), alpha
                        )
                    }
                }
                if (nameCenter != null) {
                    drawLabelPill(
                        textMeasurer, c.label.ifBlank { c.id }.take(24), nameCenter,
                        TextStyle(
                            color = LabColors.TextPrimary,
                            fontSize = (12f * fontScale).sp,
                            fontWeight = FontWeight.Medium
                        ), alpha
                    )
                }
            }
        }

        if (safeComponents.isEmpty()) {
            drawCenteredText(
                textMeasurer, "画布是空的",
                Offset(size.width / 2, size.height / 2 - 14.dp.toPx()),
                TextStyle(
                    color = LabColors.TextSecondary, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            )
            drawCenteredText(
                textMeasurer, "展开下方元件工具箱，点选或拖动添加电源与用电器",
                Offset(size.width / 2, size.height / 2 + 14.dp.toPx()),
                TextStyle(color = LabColors.TextTertiary, fontSize = 12.sp)
            )
        }

        // 故障横幅（顶部居中底衬，不遮元件区太多）
        val banner = when (solution?.fault) {
            CircuitFault.SHORT_CIRCUIT -> "短路警告：电流过大，请断开开关检查" to LabColors.Danger
            CircuitFault.OPEN_CIRCUIT -> "断路：未形成闭合回路" to LabColors.Accent
            CircuitFault.NO_POWER_SOURCE ->
                if (safeComponents.isEmpty()) null else "无电源：先添加电源并连成回路" to LabColors.TextSecondary
            else -> null
        }
        if (banner != null) {
            drawLabelPill(
                textMeasurer, banner.first,
                Offset(size.width / 2, 20.dp.toPx()),
                TextStyle(
                    color = banner.second, fontSize = 12.sp, fontWeight = FontWeight.Bold
                ), 1f
            )
        }
        if (placementActive) {
            drawLabelPill(
                textMeasurer, "点画布任意位置放置元件",
                Offset(size.width / 2, size.height - 20.dp.toPx()),
                TextStyle(
                    color = LabColors.Primary, fontSize = 12.sp, fontWeight = FontWeight.Bold
                ), 1f
            )
        }
    }
}

/** 数值标注文本（统一单位）；导线/开关不标数值。 */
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
    // 竖直段不要贴端子太近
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
    val total = polylineLength(points)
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

private fun polylineLength(points: List<Offset>): Float {
    var total = 0f
    for (i in 0 until points.size - 1) total += (points[i + 1] - points[i]).getDistance()
    return total
}

private fun DrawScope.drawPolyline(
    points: List<Offset>, color: Color, width: Float, dash: PathEffect? = null
) {
    if (points.size < 2) return
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (p in points.drop(1)) lineTo(p.x, p.y)
    }
    drawPath(
        path, color,
        style = Stroke(width = width, cap = StrokeCap.Round, pathEffect = dash)
    )
}

/** 沿折线流动的电流粒子 + 方向箭头（forward=false 时逆向流动）。 */
private fun DrawScope.drawCurrentParticles(
    points: List<Offset>,
    forward: Boolean,
    offset: Float,
    spacing: Float,
    color: Color,
    scale: Float,
    yOffset: Float = 0f
) {
    val total = polylineLength(points)
    if (total < 12f || spacing <= 0f) return
    var d = offset.mod(spacing)
    var guard = 0
    while (d < total && guard++ < 60) {
        val along = if (forward) d else total - d
        val (pos, dir) = pointAlong(points, along)
        val at = pos + Offset(0f, yOffset)
        val facing = if (forward) dir else Offset(-dir.x, -dir.y)
        drawCircle(color.copy(alpha = 0.95f), 3.2.dp.toPx() * scale.coerceIn(0.8f, 1.3f), at)
        // 每隔一个粒子画箭头尖，方向一目了然
        if (guard % 2 == 1) {
            val s = 6.5.dp.toPx() * scale.coerceIn(0.8f, 1.3f)
            val perp = Offset(-facing.y, facing.x)
            val tip = at + facing * s
            val base = at - facing * s * 0.6f
            val path = Path().apply {
                moveTo(tip.x, tip.y)
                lineTo(base.x + perp.x * s * 0.62f, base.y + perp.y * s * 0.62f)
                lineTo(base.x - perp.x * s * 0.62f, base.y - perp.y * s * 0.62f)
                close()
            }
            drawPath(path, color)
        }
        d += spacing
    }
}

/** 折线上距起点 [distance] 处的点与方向（单位向量）。 */
private fun pointAlong(points: List<Offset>, distance: Float): Pair<Offset, Offset> {
    var remain = distance.coerceAtLeast(0f)
    for (i in 0 until points.size - 1) {
        val segVec = points[i + 1] - points[i]
        val seg = segVec.getDistance()
        if (seg <= 0f) continue
        if (remain <= seg) {
            return (points[i] + segVec * (remain / seg)) to (segVec / seg)
        }
        remain -= seg
    }
    val lastVec = points.last() - points[points.size - 2]
    val len = lastVec.getDistance().coerceAtLeast(1f)
    return points.last() to (lastVec / len)
}

/** 两线段的真交叉点（横竖相交且不在端点）；共线/端点相接返回 null。 */
private fun segmentCrossing(a1: Offset, a2: Offset, b1: Offset, b2: Offset): Offset? {
    val aHoriz = abs(a1.y - a2.y) < 1.5f
    val aVert = abs(a1.x - a2.x) < 1.5f
    val bHoriz = abs(b1.y - b2.y) < 1.5f
    val bVert = abs(b1.x - b2.x) < 1.5f
    val margin = 9f
    return when {
        aHoriz && bVert -> {
            val x = b1.x; val y = a1.y
            if (x > minOf(a1.x, a2.x) + margin && x < maxOf(a1.x, a2.x) - margin &&
                y > minOf(b1.y, b2.y) + margin && y < maxOf(b1.y, b2.y) - margin
            ) Offset(x, y) else null
        }
        aVert && bHoriz -> segmentCrossing(b1, b2, a1, a2)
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

private fun measureTextSize(
    measurer: TextMeasurer, text: String, fontSizeSp: Float, medium: Boolean
): Size = runCatching {
    val layout = measurer.measure(
        text.take(80),
        TextStyle(
            fontSize = fontSizeSp.sp,
            fontWeight = if (medium) FontWeight.Medium else FontWeight.Normal
        )
    )
    Size(layout.size.width.toFloat(), layout.size.height.toFloat())
}.getOrElse { Size(text.length * fontSizeSp * 0.7f, fontSizeSp * 1.4f) }

private fun pillRect(center: Offset, textSize: Size): Rect {
    val w = textSize.width + 16f
    val h = textSize.height + 8f
    return Rect(center.x - w / 2, center.y - h / 2, center.x + w / 2, center.y + h / 2)
}

private fun rectTouchesSegment(rect: Rect, a: Offset, b: Offset): Boolean {
    // 沿线段采样判交（标签避让用，足够且便宜）
    val steps = 8
    for (i in 0..steps) {
        val p = a + (b - a) * (i.toFloat() / steps)
        if (p.x in rect.left..rect.right && p.y in rect.top..rect.bottom) return true
    }
    return false
}

/** 带底衬的标签：不压导线、深色底上可读。 */
private fun DrawScope.drawLabelPill(
    measurer: TextMeasurer, text: String, center: Offset, style: TextStyle, alpha: Float
) {
    if (!center.x.isFinite() || !center.y.isFinite() || text.isEmpty()) return
    runCatching {
        val layout = measurer.measure(text.take(80), style)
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
    measurer: TextMeasurer, text: String, center: Offset, style: TextStyle
) {
    if (!center.x.isFinite() || !center.y.isFinite() || text.isEmpty()) return
    runCatching {
        val layout = measurer.measure(text.take(80), style)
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

/**
 * 标准化元件符号（初中教材画法），轴线水平、A 左 B 右：
 * 电池长线正极/短粗线负极、开关闸刀开合、电阻矩形、灯泡灯丝线圈、
 * 变阻器滑杆+大滑片+接入段高亮、电表圆+刻度+平滑指针。
 */
private fun DrawScope.drawComponentSymbol(
    c: CircuitComponent,
    center: Offset,
    a: Offset,
    b: Offset,
    scale: Float,
    strokeScale: Float,
    actualPower: Double?,
    energized: Boolean,
    needleFraction: Float?,
    alpha: Float,
    textMeasurer: TextMeasurer
) {
    val ink = LabColors.TextPrimary.copy(alpha = alpha)
    val lead = (if (energized) Color(0xFF35C4B5) else Color(0xFF7E93B8)).copy(alpha = alpha)
    val w = 2.3.dp.toPx() * strokeScale
    val bodyHalf = 20.dp.toPx() * scale
    val left = center + Offset(-bodyHalf, 0f)
    val right = center + Offset(bodyHalf, 0f)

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
            // 正极长细线（左/A）、负极短粗线（右/B）
            drawLine(
                LabColors.Danger.copy(alpha = alpha),
                center + Offset(-plateGap, -19.dp.toPx() * scale),
                center + Offset(-plateGap, 19.dp.toPx() * scale),
                2.2.dp.toPx() * strokeScale, StrokeCap.Round
            )
            drawLine(
                LabColors.Secondary.copy(alpha = alpha),
                center + Offset(plateGap, -10.dp.toPx() * scale),
                center + Offset(plateGap, 10.dp.toPx() * scale),
                5.5.dp.toPx() * strokeScale, StrokeCap.Round
            )
            drawLine(lead, left, center + Offset(-plateGap, 0f), w, StrokeCap.Round)
            drawLine(lead, center + Offset(plateGap, 0f), right, w, StrokeCap.Round)
            drawCenteredText(
                textMeasurer, "+",
                center + Offset(-plateGap - 10.dp.toPx() * scale, -17.dp.toPx() * scale),
                TextStyle(
                    color = LabColors.Danger, fontSize = 14.sp, fontWeight = FontWeight.Bold
                )
            )
            drawCenteredText(
                textMeasurer, "−",
                center + Offset(plateGap + 10.dp.toPx() * scale, -17.dp.toPx() * scale),
                TextStyle(
                    color = LabColors.Secondary, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            )
        }

        ComponentType.SWITCH -> {
            leads()
            drawCircle(ink, 3.4.dp.toPx() * strokeScale, left)
            drawCircle(ink, 3.4.dp.toPx() * strokeScale, right)
            drawCircle(Color(0xFF0D1526), 1.6.dp.toPx() * strokeScale, left)
            drawCircle(Color(0xFF0D1526), 1.6.dp.toPx() * strokeScale, right)
            if (!c.closed) {
                // 断开弧线提示闸刀抬起轨迹
                drawArc(
                    color = LabColors.TextTertiary.copy(alpha = 0.6f * alpha),
                    startAngle = -38f, sweepAngle = 38f, useCenter = false,
                    topLeft = left - Offset(bodyHalf * 0.92f, bodyHalf * 0.92f),
                    size = Size(bodyHalf * 1.84f, bodyHalf * 1.84f),
                    style = Stroke(
                        1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 5f))
                    )
                )
            }
            val bladeEnd = if (c.closed) {
                right
            } else {
                left + Offset((right.x - left.x) * 0.9f, -23.dp.toPx() * scale)
            }
            drawLine(
                (if (c.closed) LabColors.Primary else LabColors.Accent).copy(alpha = alpha),
                left, bladeEnd, 3.dp.toPx() * strokeScale, StrokeCap.Round
            )
            drawCircle(
                (if (c.closed) LabColors.Primary else LabColors.TextTertiary)
                    .copy(alpha = alpha),
                3.dp.toPx() * strokeScale, bladeEnd
            )
        }

        ComponentType.RESISTOR, ComponentType.RHEOSTAT -> {
            leads()
            val rectSize = Size(bodyHalf * 2, 19.dp.toPx() * scale)
            val rectTopLeft = center - Offset(rectSize.width / 2, rectSize.height / 2)
            drawRect(Color(0xFF1A2238).copy(alpha = alpha), rectTopLeft, rectSize)
            if (c.type == ComponentType.RHEOSTAT) {
                // 接入段（A 端到滑片）高亮，一眼看出接入长度
                val pos = c.sliderPosition.toFloat()
                    .let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0.5f }
                drawRect(
                    LabColors.Accent.copy(alpha = 0.30f * alpha),
                    rectTopLeft,
                    Size(rectSize.width * pos, rectSize.height)
                )
            } else {
                // 电阻色环式竖纹（装饰但克制）
                for (i in 1..3) {
                    val x = rectTopLeft.x + rectSize.width * i / 4f
                    drawLine(
                        Color.White.copy(alpha = 0.14f * alpha),
                        Offset(x, rectTopLeft.y + 2f),
                        Offset(x, rectTopLeft.y + rectSize.height - 2f),
                        2.dp.toPx() * strokeScale
                    )
                }
            }
            drawRect(ink, rectTopLeft, rectSize, style = Stroke(w))
            if (c.type == ComponentType.RHEOSTAT) {
                val railY = center.y - 17.dp.toPx() * scale
                drawLine(
                    LabColors.TextSecondary.copy(alpha = alpha),
                    Offset(left.x, railY), Offset(right.x, railY),
                    2.dp.toPx() * strokeScale, StrokeCap.Round
                )
                drawCircle(ink, 2.6.dp.toPx() * strokeScale, Offset(left.x, railY))
                drawCircle(ink, 2.6.dp.toPx() * strokeScale, Offset(right.x, railY))
                val pos = c.sliderPosition.toFloat()
                    .let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0.5f }
                val sliderX = left.x + (right.x - left.x) * pos
                // 滑片杆 + 箭头
                drawLine(
                    LabColors.Accent.copy(alpha = alpha),
                    Offset(sliderX, railY),
                    Offset(sliderX, center.y - 9.5.dp.toPx() * scale),
                    2.6.dp.toPx() * strokeScale, StrokeCap.Round
                )
                val arrow = Path().apply {
                    val ay = center.y - 9.5.dp.toPx() * scale
                    val s = 5.dp.toPx() * scale
                    moveTo(sliderX, ay + s)
                    lineTo(sliderX - s * 0.72f, ay - s * 0.6f)
                    lineTo(sliderX + s * 0.72f, ay - s * 0.6f)
                    close()
                }
                drawPath(arrow, LabColors.Accent.copy(alpha = alpha))
                // 大滑片手柄（触控目标）
                drawCircle(Color(0xFF0D1526), 8.5.dp.toPx() * scale, Offset(sliderX, railY))
                drawCircle(
                    LabColors.Accent.copy(alpha = alpha),
                    8.5.dp.toPx() * scale, Offset(sliderX, railY),
                    style = Stroke(2.4.dp.toPx() * strokeScale)
                )
                drawCircle(
                    LabColors.Accent.copy(alpha = alpha),
                    3.dp.toPx() * scale, Offset(sliderX, railY)
                )
            }
        }

        ComponentType.LAMP -> {
            leads()
            val r = 17.dp.toPx() * scale
            val rated = if (c.ratedPower > 1e-9) c.ratedPower else 3.0
            val ratio = ((actualPower?.let { abs(it) } ?: 0.0) / rated).toFloat()
                .let { if (it.isFinite()) it.coerceIn(0f, 1.25f) else 0f }
            val lit = ratio > 0.01f
            drawCircle(
                if (lit) LabColors.Accent.copy(alpha = (0.10f + 0.22f * ratio) * alpha)
                else Color(0xFF1A2238).copy(alpha = alpha),
                r, center
            )
            drawCircle(
                (if (lit) LabColors.Accent else ink).copy(alpha = alpha),
                r, center, style = Stroke(w)
            )
            // 灯丝线圈：三段小弧 + 两侧支架，亮度颜色随实际功率
            val filament = if (lit) {
                Color(
                    red = 0.85f + 0.15f * ratio,
                    green = 0.55f + 0.25f * ratio,
                    blue = 0.20f
                ).copy(alpha = alpha)
            } else {
                LabColors.TextSecondary.copy(alpha = alpha)
            }
            val coilW = r * 0.95f
            val coilY = center.y + r * 0.12f
            drawLine(
                filament, center + Offset(-r * 0.72f, r * 0.62f),
                Offset(center.x - coilW / 2, coilY), w * 0.85f, StrokeCap.Round
            )
            drawLine(
                filament, center + Offset(r * 0.72f, r * 0.62f),
                Offset(center.x + coilW / 2, coilY), w * 0.85f, StrokeCap.Round
            )
            val loops = 3
            val loopW = coilW / loops
            for (i in 0 until loops) {
                drawArc(
                    color = filament,
                    startAngle = 180f, sweepAngle = 180f, useCenter = false,
                    topLeft = Offset(
                        center.x - coilW / 2 + i * loopW,
                        coilY - loopW * 0.55f
                    ),
                    size = Size(loopW, loopW * 1.1f),
                    style = Stroke(w * 0.95f, cap = StrokeCap.Round)
                )
            }
            if (ratio > 1.02f) {
                // 超额定功率警示小三角
                drawCenteredText(
                    textMeasurer, "!",
                    center + Offset(r * 0.95f, -r * 0.95f),
                    TextStyle(
                        color = LabColors.Danger, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }

        ComponentType.AMMETER, ComponentType.VOLTMETER -> {
            leads()
            val r = 18.dp.toPx() * scale
            val meterColor = if (c.type == ComponentType.AMMETER) {
                LabColors.Primary
            } else {
                LabColors.Secondary
            }
            drawCircle(Color(0xFF131C30).copy(alpha = alpha), r, center)
            drawCircle(meterColor.copy(alpha = alpha), r, center, style = Stroke(w))
            // 刻度弧与刻度线
            drawArc(
                color = Color.White.copy(alpha = 0.25f * alpha),
                startAngle = 150f, sweepAngle = 240f, useCenter = false,
                topLeft = center - Offset(r * 0.78f, r * 0.78f),
                size = Size(r * 1.56f, r * 1.56f),
                style = Stroke(1.2.dp.toPx())
            )
            for (i in 0..6) {
                val ang = Math.toRadians((150 + i * 40).toDouble())
                val inner = center + Offset(
                    (cos(ang) * r * 0.66f).toFloat(), (sin(ang) * r * 0.66f).toFloat()
                )
                val outer = center + Offset(
                    (cos(ang) * r * 0.78f).toFloat(), (sin(ang) * r * 0.78f).toFloat()
                )
                drawLine(
                    Color.White.copy(alpha = 0.4f * alpha), inner, outer, 1.2.dp.toPx()
                )
            }
            // 平滑指针（needleFraction 已由 animateFloatAsState 平滑）
            val frac = (needleFraction ?: 0f)
                .let { if (it.isFinite()) it.coerceIn(0f, 1.15f) else 0f }
            val needleAng = Math.toRadians((150 + frac * 240f).toDouble())
            val needleEnd = center + Offset(
                (cos(needleAng) * r * 0.72f).toFloat(),
                (sin(needleAng) * r * 0.72f).toFloat()
            )
            val overRange = frac > 1f
            drawLine(
                (if (overRange) LabColors.Danger else meterColor).copy(alpha = alpha),
                center, needleEnd, 2.dp.toPx() * strokeScale, StrokeCap.Round
            )
            drawCircle(meterColor.copy(alpha = alpha), 2.6.dp.toPx() * strokeScale, center)
            drawCenteredText(
                textMeasurer,
                if (c.type == ComponentType.AMMETER) "A" else "V",
                center + Offset(0f, r * 0.52f),
                TextStyle(
                    color = meterColor, fontSize = 12.sp, fontWeight = FontWeight.Bold
                )
            )
        }
    }
}
