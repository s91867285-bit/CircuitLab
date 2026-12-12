package com.circuitlab.app.ui.circuit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.currentFromAToB
import com.circuitlab.app.ui.circuit.scene.CircuitScene
import com.circuitlab.app.ui.circuit.scene.CircuitSceneBuilder
import com.circuitlab.app.ui.circuit.scene.ComponentOrientation
import com.circuitlab.app.ui.circuit.scene.SceneLayoutMode
import com.circuitlab.app.ui.circuit.scene.ScenePoint
import com.circuitlab.app.ui.circuit.scene.SceneRect
import com.circuitlab.app.ui.circuit.scene.SceneSize
import com.circuitlab.app.ui.circuit.scene.WireColorRole
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.perf.FrameRateManager
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 电路画布（精修 P1）：只消费 [CircuitSceneBuilder.build] 输出的 [CircuitScene]。
 *
 * 几何/布线/标签/电流方向的唯一来源是 scene 管线（dp 世界坐标）：
 * 绘制层（静态离屏 Bitmap + 动态粒子层）、手势命中（端子/元件/导线/滑片）、
 * 适应视图与相机聚焦读同一个 scene，画布内不再有第二份几何逻辑
 * （旧折线/旧电流/旧标签候选已删除，见 P0 复现报告 L01–L06、L17）。
 *
 * 坐标换算在接入层完成：EditorState/存档仍是归一化 0..1（格式不变），
 * 本层把归一化坐标 + 显式导线组装成 EditorState 交给 builder，
 * 拖动回调再把 scene 世界坐标换算回归一化坐标。
 * 相机变换：screenPx = canvasCenter + (worldDp * density - canvasCenter) * scale + pan。
 *
 * @param layoutMode KEEP_POSITIONS 按归一化坐标排布（可带 [orientations]）；
 *        RECTANGULAR_LOOP 矩形回路自动整理（示例/自动整理），整理结果经
 *        [onRectangularLayoutSync] 回写归一化坐标与朝向后由调用方切回 KEEP。
 *        未传 positions 与 explicitWires 时（分析页）自动用 RECTANGULAR_LOOP。
 * @param onUnplacedLabelsChanged 放不下的标签 id 变化回调（数值按钮角标用）。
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
    /** 画布内故障横幅/放置提示：实验室页由顶部状态胶囊+单行提示替代（L09），传 false。 */
    showStatusOverlays: Boolean = true,
    layoutMode: SceneLayoutMode = SceneLayoutMode.KEEP_POSITIONS,
    orientations: Map<String, ComponentOrientation> = emptyMap(),
    onUnplacedLabelsChanged: ((List<String>) -> Unit)? = null,
    onRectangularLayoutSync: ((Map<String, Offset>, Map<String, ComponentOrientation>) -> Unit)? = null,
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
    val densityValue = LocalDensity.current.density
    val fontScaleValue = LocalDensity.current.fontScale
    val textMeasurer = rememberTextMeasurer()
    val canvasSizeState = remember { mutableStateOf(IntSize.Zero) }

    val safeComponents = remember(circuit) {
        circuit.components.filter { it.id.isNotBlank() }.distinctBy { it.id }.take(200)
    }
    val safeWires = remember(explicitWires) {
        explicitWires?.filter { it.id.isNotBlank() }?.distinctBy { it.id }?.take(500)
    }
    val hasCurrent = remember(solution) {
        solution != null && solution.fault != CircuitFault.SHORT_CIRCUIT &&
            solution.results.values.any { it.current.isFinite() && abs(it.current) > 1e-4 }
    }

    // 自动帧率负载上报：粒子在跑/导线很多时让自动模式酌情降档；
    // 只影响画面刷新，MNA 计算与结果不受帧率影响。
    val wireCount = safeWires?.size ?: safeComponents.size
    LaunchedEffect(animationEnabled, animationRunning, hasCurrent, wireCount) {
        FrameRateManager.reportLoad(
            animating = animationEnabled && animationRunning && hasCurrent,
            heavyParticles = hasCurrent && wireCount >= 12
        )
    }

    // ---- 接入层组装 EditorState（归一化坐标原样透传，存档格式不变） ----
    val editorState = remember(safeComponents, positions, safeWires) {
        val placed = safeComponents.map { c ->
            val pos = positions[c.id]
            PlacedComponent(
                id = c.id, type = c.type,
                x = pos?.x?.takeIf { it.isFinite() } ?: 0.5f,
                y = pos?.y?.takeIf { it.isFinite() } ?: 0.5f,
                label = c.label, resistance = c.resistance, voltage = c.voltage,
                closed = c.closed, sliderPosition = c.sliderPosition,
                maxResistance = c.maxResistance, ratedVoltage = c.ratedVoltage,
                ratedPower = c.ratedPower, confidence = c.confidence
            )
        }
        val wires = if (safeWires != null) {
            safeWires.map {
                WireLink(it.id, it.fromComponent, it.fromTerminalA, it.toComponent, it.toTerminalA)
            }
        } else {
            // 无显式导线（分析页）：同节点端子链式连线，与 EditorState.fromCircuit 一致
            val byNode = LinkedHashMap<String, MutableList<Pair<String, Boolean>>>()
            for (c in safeComponents) {
                byNode.getOrPut(c.nodeA) { mutableListOf() }.add(c.id to true)
                byNode.getOrPut(c.nodeB) { mutableListOf() }.add(c.id to false)
            }
            val out = mutableListOf<WireLink>()
            var seq = 0
            for ((_, terminals) in byNode) {
                if (terminals.size < 2) continue
                val first = terminals[0]
                for (t in terminals.drop(1)) {
                    out += WireLink("w${seq++}", first.first, first.second, t.first, t.second)
                }
            }
            out
        }
        EditorState(placed, wires)
    }
    val effectiveLayout = if (safeWires == null && positions.isEmpty()) {
        SceneLayoutMode.RECTANGULAR_LOOP
    } else {
        layoutMode
    }

    // ---- 标签文本与实测尺寸（常驻名称+标称 / 实时读数两层，见 labelPlan） ----
    val labelPlan = remember(
        safeComponents, solution, showLabels, showValues, selectedId,
        densityValue, fontScaleValue
    ) {
        buildLabelPlan(
            safeComponents, solution, showLabels, showValues, selectedId,
            textMeasurer, densityValue
        )
    }

    // ---- 唯一场景快照：拓扑/参数/视口/标签开关变化时重建并缓存 ----
    val canvasSize = canvasSizeState.value
    val viewportDp = remember(canvasSize, densityValue) {
        if (canvasSize.width > 0 && canvasSize.height > 0 && densityValue > 0f) {
            SceneRect(
                0f, 0f,
                canvasSize.width / densityValue,
                canvasSize.height / densityValue
            )
        } else {
            null
        }
    }
    val scene: CircuitScene? = remember(
        editorState, viewportDp, solution, effectiveLayout,
        selectedId, selectedWireId, labelPlan, orientations
    ) {
        val vp = viewportDp ?: return@remember null
        runCatching {
            CircuitSceneBuilder.build(
                state = editorState,
                viewport = vp,
                solution = solution,
                layoutMode = effectiveLayout,
                selectedComponentId = selectedId,
                selectedWireId = selectedWireId,
                labelTexts = labelPlan.texts,
                labelSizes = labelPlan.sizes,
                orientations = orientations
            )
        }.getOrElse { CircuitScene.empty(vp) }
    }

    val connectedKeys = remember(connectedTerminalKeys, editorState) {
        connectedTerminalKeys ?: editorState.connectedTerminalKeys()
    }
    val terminalClickable =
        onTerminalClick != null || onTerminalDragConnect != null || wiringMode
    val renderScene = remember(
        scene, canvasSize, densityValue, safeComponents, solution,
        connectedKeys, pendingTerminal, highlightedIds, deletingIds, deletingWireIds,
        labelPlan
    ) {
        val s = scene ?: return@remember null
        if (canvasSize.width <= 0 || canvasSize.height <= 0) return@remember null
        buildRenderScene(
            s, safeComponents, solution, connectedKeys, pendingTerminal,
            highlightedIds, deletingIds, deletingWireIds, labelPlan.valueLineIndex,
            densityValue
        )
    }

    // 放不下的标签 -> 调用方角标（宁可省略也不重叠，须有 UI 反馈）
    val latestOnUnplaced by rememberUpdatedState(onUnplacedLabelsChanged)
    LaunchedEffect(scene?.unplacedLabelIds) {
        latestOnUnplaced?.invoke(scene?.unplacedLabelIds ?: emptyList())
    }
    // 矩形回路整理结果回写：归一化坐标 + 朝向，调用方随后切回 KEEP_POSITIONS
    val latestOnSync by rememberUpdatedState(onRectangularLayoutSync)
    LaunchedEffect(scene, layoutMode) {
        val s = scene ?: return@LaunchedEffect
        val vp = viewportDp ?: return@LaunchedEffect
        if (layoutMode != SceneLayoutMode.RECTANGULAR_LOOP) return@LaunchedEffect
        if (s.components.isEmpty() || vp.width <= 0f || vp.height <= 0f) return@LaunchedEffect
        val sync = latestOnSync ?: return@LaunchedEffect
        sync(
            s.components.associate {
                it.id to Offset(it.center.x / vp.width, it.center.y / vp.height)
            },
            s.components.associate { it.id to it.orientation }
        )
    }

    // 缩放/平移只在绘制期与手势回调中读写，不进组合期 -> 手势不触发重组
    val scaleState = remember { mutableFloatStateOf(1f) }
    val panState = remember { mutableStateOf(Offset.Zero) }

    // ---- 电流时钟（保留 V4 性能成果：单时钟、帧时间自适应粒子档位） ----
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
        var last = FrameRateManager.withThrottledFrameNanos { it }
        var parity = 0
        var pendingAdvance = 0f
        while (true) {
            val now = FrameRateManager.withThrottledFrameNanos { it }
            val dtMs = ((now - last) / 1_000_000f).coerceIn(0f, 100f)
            last = now
            cache.frameEmaMs = cache.frameEmaMs * 0.92f + dtMs * 0.08f
            // 质量自适应按目标帧间隔判定：用户选低帧率时帧间隔大是
            // 主动选择，不是卡顿，不能因此降粒子质量。
            val expectedMs = 1000f / FrameRateManager.currentTargetFps().coerceAtLeast(1)
            if (cache.qualityCooldown > 0) {
                cache.qualityCooldown--
            } else if (cache.frameEmaMs > maxOf(26f, expectedMs * 1.8f) && cache.quality < 3) {
                cache.quality++
                cache.qualityCooldown = 45
            } else if (cache.frameEmaMs < expectedMs * 1.15f && cache.quality > 0) {
                cache.quality--
                cache.qualityCooldown = 90
            }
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
                FrameRateManager.gated {
                    phaseAnim.animateTo(phaseAnim.value + 0.2f, tween(220))
                }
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
                FrameRateManager.gated {
                    selectPulse.animateTo(
                        1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)
                    )
                }
            }
        }
    }
    // 删除淡出：Animatable 过帧门（animateFloatAsState 无法注入帧时钟）
    val deletingAlphaAnim = remember { Animatable(1f) }
    val deletingAlphaTarget =
        if (deletingIds.isEmpty() && deletingWireIds.isEmpty()) 1f else 0.15f
    LaunchedEffect(deletingAlphaTarget) {
        runCatching {
            FrameRateManager.gated { deletingAlphaAnim.animateTo(deletingAlphaTarget, tween(220)) }
        }
    }
    val deletingAlpha = deletingAlphaAnim.value
    val newestWireId = safeWires?.lastOrNull()?.id
    val wireGrow = remember { Animatable(1f) }
    var lastWireId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(newestWireId) {
        if (newestWireId != null && lastWireId != null && newestWireId != lastWireId) {
            runCatching {
                wireGrow.snapTo(0f)
                FrameRateManager.gated { wireGrow.animateTo(1f, tween(320)) }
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
                FrameRateManager.gated {
                    anim.animateTo(1f, tween(300)) {
                        scaleState.value = startScale + (1f - startScale) * value
                        panState.value = Offset(
                            startPan.x * (1f - value), startPan.y * (1f - value)
                        )
                    }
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
                FrameRateManager.gated { changedAlpha.animateTo(0f, tween(300)) }
            }
        }
    }
    val wireDragState = remember { mutableStateOf<WireDragState?>(null) }
    // 滑片拖动气泡（4.7）：拖动中的变阻器 id，只在绘制期读
    val sliderDragState = remember { mutableStateOf<String?>(null) }

    // ---- 适应视图（L05）：内容包围盒（元件 ∪ 导线 ∪ 标签）+ 24dp，缩放钳 0.5–3 ----
    val latestScene by rememberUpdatedState(scene)
    val latestDensity by rememberUpdatedState(densityValue)
    var lastFitSignal by remember { mutableStateOf(fitSignal) }
    LaunchedEffect(fitSignal) {
        if (fitSignal == lastFitSignal) return@LaunchedEffect
        lastFitSignal = fitSignal
        val s = latestScene ?: return@LaunchedEffect
        val size = canvasSizeState.value
        if (size.width <= 0 || size.height <= 0 || s.components.isEmpty()) {
            return@LaunchedEffect
        }
        val bounds = contentBounds(s).inflated(24f)
        if (bounds.width <= 0f || bounds.height <= 0f) return@LaunchedEffect
        val vpW = size.width / latestDensity
        val vpH = size.height / latestDensity
        val targetScale = min(vpW / bounds.width, vpH / bounds.height)
            .let { if (it.isFinite()) it.coerceIn(MIN_SCALE, MAX_SCALE) else 1f }
        val center = Offset(size.width / 2f, size.height / 2f)
        val baseCenter = Offset(
            bounds.center.x * latestDensity, bounds.center.y * latestDensity
        )
        val targetPan = clampPan(
            -(baseCenter - center) * targetScale, size.width, size.height
        )
        val startScale = scaleState.value
        val startPan = panState.value
        val anim = Animatable(0f)
        runCatching {
            FrameRateManager.gated {
                anim.animateTo(1f, tween(300)) {
                    scaleState.value = startScale + (targetScale - startScale) * value
                    panState.value = Offset(
                        startPan.x + (targetPan.x - startPan.x) * value,
                        startPan.y + (targetPan.y - startPan.y) * value
                    )
                }
            }
        }
    }

    // ---- 抽屉打开相机聚焦：选中元件平移到未遮挡区中心，必要时缩小（不低于 0.6） ----
    var lastFocusSignal by remember { mutableStateOf(focusSignal) }
    LaunchedEffect(focusSignal) {
        if (focusSignal == lastFocusSignal) return@LaunchedEffect
        lastFocusSignal = focusSignal
        val id = focusComponentId ?: return@LaunchedEffect
        val s = latestScene ?: return@LaunchedEffect
        val comp = s.component(id) ?: return@LaunchedEffect
        val size = canvasSizeState.value
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        val inset = focusBottomInsetFraction.let {
            if (it.isFinite()) it.coerceIn(0f, 0.9f) else 0f
        }
        // 元件矩形 ∪ 其标签，保证完整可见
        var rect = comp.rect
        s.labelFor(id)?.let { rect = rect.union(it.rect) }
        val vpW = size.width / latestDensity
        val vpH = size.height / latestDensity
        val visibleH = vpH * (1f - inset)
        val fitScale = min(
            vpW / (rect.width + 48f), visibleH / (rect.height + 48f)
        )
        val current = scaleState.value
        val targetScale = when {
            !fitScale.isFinite() -> current
            fitScale < current -> maxOf(fitScale, 0.6f).coerceIn(MIN_SCALE, MAX_SCALE)
            else -> current
        }
        val center = Offset(size.width / 2f, size.height / 2f)
        val base = Offset(rect.center.x * latestDensity, rect.center.y * latestDensity)
        val target = Offset(size.width / 2f, size.height * (1f - inset) / 2f)
        val targetPan = clampPan(
            target - center - (base - center) * targetScale, size.width, size.height
        )
        val startScale = scaleState.value
        val startPan = panState.value
        val anim = Animatable(0f)
        runCatching {
            FrameRateManager.gated {
                anim.animateTo(1f, tween(280)) {
                    scaleState.value = startScale + (targetScale - startScale) * value
                    panState.value = Offset(
                        startPan.x + (targetPan.x - startPan.x) * value,
                        startPan.y + (targetPan.y - startPan.y) * value
                    )
                }
            }
        }
    }

    // ---- 手势层：命中测试只读同一个 scene（L17，看到的即点到的） ----
    val latestRender by rememberUpdatedState(renderScene)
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
            val terminalHitPx = TerminalTouchRadiusDp.toPx() // 触控直径 44dp
            val snapPx = WireSnapRadiusDp.toPx()            // 吸附半径 24dp
            val sliderHitPx = (VisualVocab.RHEOSTAT_HIT_DIAMETER_DP / 2f).dp.toPx() // 热区直径 44dp（4.7）
            val wireHitPx = 15.dp.toPx()

            fun toScreen(base: Offset): Offset {
                val center = Offset(size.width / 2f, size.height / 2f)
                return center + (base - center) * scaleState.value + panState.value
            }
            fun hitTerminal(point: Offset): Pair<String, Boolean>? {
                if (latestOnTerminalClick == null &&
                    latestOnTerminalDragConnect == null
                ) return null
                val rs = latestRender ?: return null
                var best: Pair<String, Boolean>? = null
                var bestDist = terminalHitPx
                for (rc in rs.comps) {
                    for (isA in listOf(true, false)) {
                        val p = toScreen(if (isA) rc.aBase else rc.bBase)
                        val d = (point - p).getDistance()
                        if (d <= bestDist) { bestDist = d; best = rc.comp.id to isA }
                    }
                }
                return best
            }
            /** 拖拽连线吸附：24dp 内最近的端子（排除起点端子本身）。 */
            fun snapTerminal(
                point: Offset, exclude: Pair<String, Boolean>
            ): Pair<String, Boolean>? {
                val rs = latestRender ?: return null
                var best: Pair<String, Boolean>? = null
                var bestDist = snapPx
                for (rc in rs.comps) {
                    for (isA in listOf(true, false)) {
                        if (rc.comp.id == exclude.first && isA == exclude.second) continue
                        val p = toScreen(if (isA) rc.aBase else rc.bBase)
                        val d = (point - p).getDistance()
                        if (d <= bestDist) { bestDist = d; best = rc.comp.id to isA }
                    }
                }
                return best
            }
            fun axisOf(rc: RenderComp): Offset =
                if (rc.orientation == ComponentOrientation.VERTICAL) {
                    Offset(0f, 1f)
                } else {
                    Offset(1f, 0f)
                }
            fun sliderThumb(rc: RenderComp): Offset {
                val axis = axisOf(rc)
                val perp = Offset(axis.y, -axis.x)
                val pos = clampSliderPosition(rc.comp.sliderPosition.toFloat())
                val along = (pos - 0.5f) * 2f * BodyHalfDp.toPx()
                return toScreen(rc.centerBase) +
                    (axis * along + perp * 28.dp.toPx()) * scaleState.value
            }
            fun hitSlider(point: Offset): String? {
                if (latestOnRheostatDrag == null) return null
                val rs = latestRender ?: return null
                for (rc in rs.comps.asReversed()) {
                    if (rc.comp.type != ComponentType.RHEOSTAT) continue
                    if ((point - sliderThumb(rc)).getDistance() <= sliderHitPx) {
                        return rc.comp.id
                    }
                }
                return null
            }
            fun hitComponent(point: Offset): String? {
                val rs = latestRender ?: return null
                val inflate = 14.dp.toPx() * scaleState.value.coerceAtLeast(0.8f)
                for (rc in rs.comps.asReversed()) {
                    val tl = toScreen(Offset(rc.rectBase.left, rc.rectBase.top))
                    val br = toScreen(Offset(rc.rectBase.right, rc.rectBase.bottom))
                    if (point.x >= minOf(tl.x, br.x) - inflate &&
                        point.x <= maxOf(tl.x, br.x) + inflate &&
                        point.y >= minOf(tl.y, br.y) - inflate &&
                        point.y <= maxOf(tl.y, br.y) + inflate
                    ) return rc.comp.id
                }
                return null
            }
            fun hitWire(point: Offset): String? {
                if (latestOnWireClick == null) return null
                val rs = latestRender ?: return null
                var best: String? = null
                var bestDist = wireHitPx
                for (w in rs.wires) {
                    for (i in 0 until w.pointsBase.size / 2 - 1) {
                        val a = toScreen(Offset(w.pointsBase[i * 2], w.pointsBase[i * 2 + 1]))
                        val b = toScreen(
                            Offset(w.pointsBase[i * 2 + 2], w.pointsBase[i * 2 + 3])
                        )
                        val d = pointSegmentDistance(point, a, b)
                        if (d <= bestDist) { bestDist = d; best = w.id }
                    }
                }
                return best
            }
            fun sliderPositionAt(id: String, point: Offset): Double? {
                val rc = latestRender?.comps?.firstOrNull { it.comp.id == id }
                    ?: return null
                val axis = axisOf(rc)
                val center = toScreen(rc.centerBase)
                val bodyHalfPx = BodyHalfDp.toPx() * scaleState.value
                if (bodyHalfPx <= 0f) return null
                val along = (point.x - center.x) * axis.x + (point.y - center.y) * axis.y
                val f = along / (2f * bodyHalfPx) + 0.5f
                return if (f.isFinite()) clampSliderPosition(f.toDouble()) else null
            }

            awaitPointerEventScope {
                var downPos: Offset? = null
                var lastPos = Offset.Zero
                var hitId: String? = null
                var hitTerm: Pair<String, Boolean>? = null
                var hitWireId: String? = null
                var sliderId: String? = null
                var wireDragFrom: Pair<String, Boolean>? = null
                var dragStartBase: Offset? = null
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
                            wireDragState.value = null; sliderDragState.value = null; moved = true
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
                                dragStartBase = hitId?.let { id ->
                                    latestRender?.comps?.firstOrNull { it.comp.id == id }
                                        ?.centerBase
                                }
                            } else {
                                val delta = change.position - lastPos
                                lastPos = change.position
                                if ((change.position - downPos!!).getDistance() >
                                    viewConfiguration.touchSlop
                                ) moved = true
                                if (moved) {
                                    val scale = scaleState.value
                                    when {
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
                                            sliderDragState.value = sliderId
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
                                            // scene 世界坐标拖动，回调换算回归一化（存档不变）
                                            val start = dragStartBase
                                                ?: Offset(size.width / 2f, size.height / 2f)
                                            val total = change.position - downPos!!
                                            val newBase = start + total / scale
                                            val nx = newBase.x / size.width
                                            val ny = newBase.y / size.height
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
                                            val base = center +
                                                (down - center - panState.value) / scale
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
                            wireDragState.value = null; sliderDragState.value = null
                            dragStartBase = null
                            moved = false
                        }
                    }
                }
            }
        }
    }

    val banner = remember(solution, safeComponents.isEmpty(), showStatusOverlays) {
        if (!showStatusOverlays) return@remember null
        when (solution?.fault) {
            CircuitFault.SHORT_CIRCUIT -> "短路：电流过大，请先断开开关并检查接线" to LabColors.Danger
            CircuitFault.OPEN_CIRCUIT -> "断路：未构成闭合回路" to Tokens.Colors.WireIdle
            CircuitFault.NO_POWER_SOURCE ->
                if (safeComponents.isEmpty()) null
                else "尚无电源：请先添加电源，再连接成闭合回路" to LabColors.TextSecondary
            else -> null
        }
    }

    Canvas(canvasModifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val rs = renderScene ?: return@Canvas
        // 以下状态只在绘制期读取：变化只失效绘制，不触发组合期重组
        val scale = scaleState.value
        val pan = panState.value
        val phase = (externalPhaseState.value?.let { it * 1.6f } ?: phaseAnim.value)
            .let { if (it.isFinite()) it.mod(600f) else 0f }
        val wireDrag = wireDragState.value
        val changedA = changedAlpha.value
        val pulse = selectPulse.value
        val grow = wireGrow.value
        val delAlpha = deletingAlpha
        val camera = Camera(scale, pan, Offset(size.width / 2f, size.height / 2f))

        // 静态层输入指纹：任一变化才重绘静态层；相位/粒子档位不在内（动态层）
        val inputs: List<Any?> = listOf(
            rs, size.width, size.height, density, fontScale,
            showGrid, wiringMode, placementActive, terminalClickable, banner,
            scale, pan,
            (pulse * 200f).roundToInt(), (grow * 100f).roundToInt(), newestWireId,
            (delAlpha * 50f).roundToInt()
        )
        val pxW = size.width.roundToInt().coerceAtLeast(1)
        val pxH = size.height.roundToInt().coerceAtLeast(1)
        val canCache = pxW.toLong() * pxH <= 8_000_000L
        if (cache.staticInputs != inputs) {
            cache.staticInputs = inputs
            cache.bitmapValid = false
            val now = System.nanoTime()
            cache.rebuildStreak =
                if (now - cache.lastRebuildNanos < 34_000_000L) cache.rebuildStreak + 1 else 0
            cache.lastRebuildNanos = now
        }
        // 静态层：优先贴离屏 Bitmap；连续拖动/缩放期间直绘，停稳后补缓存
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
                    drawStaticScene(
                        rs, camera, banner, showGrid, wiringMode, placementActive,
                        terminalClickable, pulse, grow, newestWireId, delAlpha,
                        textMeasurer, cache, showPlacementPill = showStatusOverlays
                    )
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
            drawStaticScene(
                rs, camera, banner, showGrid, wiringMode, placementActive,
                terminalClickable, pulse, grow, newestWireId, delAlpha,
                textMeasurer, cache, showPlacementPill = showStatusOverlays
            )
        }

        // 动态层：电流粒子 + 待连脉冲 + 橡皮筋 + 变化高亮（每帧增量，零分配）
        drawDynamicScene(
            rs, camera, phase, animationEnabled, cache,
            wireDrag = wireDrag,
            changedId = changedComponentId,
            changedAlpha = changedA,
            sliderDragId = sliderDragState.value,
            textMeasurer = textMeasurer
        )
    }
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

/** 内容包围盒：元件矩形 ∪ 导线折线 ∪ 标签矩形（不含视口，适应视图用，L05）。 */
private fun contentBounds(scene: CircuitScene): SceneRect {
    var bounds: SceneRect? = null
    fun include(r: SceneRect) {
        bounds = bounds?.union(r) ?: r
    }
    for (c in scene.components) include(c.rect)
    for (w in scene.wires) include(SceneRect.bounding(w.points))
    for (l in scene.labels) include(l.rect)
    return bounds ?: scene.viewport
}

// ==================== 渲染数据（scene dp -> 基础像素，相机变换在绘制期叠加） ====================

// 视觉状态词表颜色（精修 4.5）：唯一来源 Tokens.Colors，图例同源。
private val IdleWireColor = Tokens.Colors.WireIdle   // 未通电/已连接无电流：灰蓝
private val LiveWireColor = Tokens.Colors.WireLive   // 通电：青绿
private val CanvasBg = Tokens.Colors.CanvasBackground
private val DashShort = PathEffect.dashPathEffect(floatArrayOf(10f, 7f))
private val DashBox = PathEffect.dashPathEffect(floatArrayOf(7f, 6f))
private val DashUncertain = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))

/**
 * V5 画布尺寸契约：课本符号（含引线）72×48dp（scene 元件矩形），
 * 端子视觉直径 10dp、触控直径 44dp；导线/符号线宽 2dp；缩放 0.5–3x。
 * 画布禁用 blur（光晕只用实色填充表达亮度）。
 */
private val BodyHalfDp = 24.dp          // 符号本体半长：本体 48dp，引线至端子共 72dp
private val TerminalVisualRadiusDp = 5.dp   // 端子视觉直径 10dp
private val TerminalTouchRadiusDp = 22.dp   // 端子触控直径 44dp
private val WireSnapRadiusDp = 24.dp        // 拖拽连线吸附半径
private const val MIN_SCALE = 0.5f
private const val MAX_SCALE = 3f
private val SelectedOutline = Tokens.Colors.Selected // 选中青蓝（橙色不用于选中）

/** 相机：基础像素（worldDp*density）-> 屏幕像素。 */
private class Camera(val scale: Float, val pan: Offset, val center: Offset) {
    fun toScreen(base: Offset): Offset = center + (base - center) * scale + pan
}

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

/** 一根导线的预计算绘制数据（几何/电流/颜色来自 scene，每帧零计算）。 */
private class RenderWire(
    val id: String,
    val pointsBase: FloatArray,  // x,y,x,y... 基础像素
    val cumLen: FloatArray,      // 每段起点累计长度（基础像素）
    val totalLen: Float,
    val current: Double?,        // 方向 from -> to（scene 唯一来源）
    val colorRole: WireColorRole,
    val selected: Boolean,
    val deleting: Boolean
)

/** 一个元件的预计算绘制数据（位置/朝向/端子/标签全部来自 scene）。 */
private class RenderComp(
    val comp: CircuitComponent,
    val orientation: ComponentOrientation,
    val centerBase: Offset,
    val aBase: Offset,
    val bBase: Offset,
    val rectBase: Rect,
    val energized: Boolean,
    val connectedCount: Int,
    val resultPower: Double?,
    /** A->B 有符号电流（currentFromAToB，电源例外已集中处理）。 */
    val currentFromAToB: Double,
    val isSelected: Boolean,
    val isHighlighted: Boolean,
    val uncertain: Boolean,
    val pendingA: Boolean,
    val pendingB: Boolean,
    val termAConnected: Boolean,
    val termBConnected: Boolean,
    val deleting: Boolean,
    val labelText: String?,
    val labelRectBase: Rect?,
    val labelValueLine: Int,
    val leaderStartBase: Offset?,
    val leaderEndBase: Offset?
)

/** 整幅渲染场景：scene 的像素化快照，静态层据此渲染进离屏 Bitmap。 */
private class RenderScene(
    val wires: List<RenderWire>,
    val crossings: List<Pair<Offset, Boolean>>, // 基础像素点 to 导线是否水平
    val junctions: List<Offset>,
    val comps: List<RenderComp>,
    val shortCircuit: Boolean,
    val empty: Boolean,
    val viewportDp: SceneRect,
    val energizedWireCount: Int
)

/**
 * 画布缓存持有者（remember 一份，跨帧存活）：静态层 Bitmap 缓存、
 * 粒子自适应档位、复用 Path（每帧零分配）。保留 V4 性能成果。
 */
private class CanvasCache {
    var staticInputs: List<Any?>? = null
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

/** 拖拽连线橡皮筋状态（只在绘制期读，拖动不触发重组）。 */
private class WireDragState(
    val fromId: String,
    val fromA: Boolean,
    val current: Offset,
    val snapId: String?,
    val snapA: Boolean
)

/** 把 [CircuitScene]（dp）像素化为 [RenderScene]（基础像素）；不做任何几何推算。 */
private fun buildRenderScene(
    scene: CircuitScene,
    components: List<CircuitComponent>,
    solution: CircuitSolution?,
    connectedKeys: Set<String>,
    pendingTerminal: Pair<String, Boolean>?,
    highlightedIds: Set<String>,
    deletingIds: Set<String>,
    deletingWireIds: Set<String>,
    labelValueLineIndex: Map<String, Int>,
    density: Float
): RenderScene {
    fun ScenePoint.toBase(): Offset = Offset(x * density, y * density)
    fun SceneRect.toBase(): Rect =
        Rect(left * density, top * density, right * density, bottom * density)

    val byId = components.associateBy { it.id }
    val shortCircuit = solution?.fault == CircuitFault.SHORT_CIRCUIT
    var energizedWireCount = 0
    val wires = scene.wires.map { w ->
        val flat = FloatArray(w.points.size * 2)
        val cum = FloatArray(maxOf(0, w.points.size - 1))
        var total = 0f
        for (i in w.points.indices) {
            val p = w.points[i].toBase()
            flat[i * 2] = p.x
            flat[i * 2 + 1] = p.y
            if (i > 0) {
                cum[i - 1] = total
                val dx = flat[i * 2] - flat[(i - 1) * 2]
                val dy = flat[i * 2 + 1] - flat[(i - 1) * 2 + 1]
                total += sqrt(dx * dx + dy * dy)
            }
        }
        if (!shortCircuit && w.current != null && abs(w.current) > 1e-6) {
            energizedWireCount++
        }
        RenderWire(
            id = w.id, pointsBase = flat, cumLen = cum, totalLen = total,
            current = w.current, colorRole = w.colorRole,
            selected = w.selected, deleting = w.id in deletingWireIds
        )
    }
    // 跨线弧朝向：按所在导线在该点的走向（水平导线弧朝上，竖直导线弧朝左）
    val wireById = scene.wires.associateBy { it.id }
    val crossings = scene.crossings.map { arc ->
        val wire = wireById[arc.overWireId]
        var horizontal = true
        if (wire != null) {
            for (i in 0 until wire.points.size - 1) {
                val a = wire.points[i]
                val b = wire.points[i + 1]
                val onSeg = arc.point.x >= minOf(a.x, b.x) - 0.01f &&
                    arc.point.x <= maxOf(a.x, b.x) + 0.01f &&
                    arc.point.y >= minOf(a.y, b.y) - 0.01f &&
                    arc.point.y <= maxOf(a.y, b.y) + 0.01f
                if (onSeg) {
                    horizontal = abs(a.y - b.y) <= abs(a.x - b.x)
                    break
                }
            }
        }
        arc.point.toBase() to horizontal
    }
    val comps = scene.components.mapNotNull { sc ->
        val c = byId[sc.id] ?: return@mapNotNull null
        val result = solution?.results?.get(c.id)
        val iAb = currentFromAToB(c, result)
        val label = scene.labelFor(c.id)
        val connA = "${c.id}#A" in connectedKeys
        val connB = "${c.id}#B" in connectedKeys
        RenderComp(
            comp = c,
            orientation = sc.orientation,
            centerBase = sc.center.toBase(),
            aBase = sc.terminalA.toBase(),
            bBase = sc.terminalB.toBase(),
            rectBase = sc.rect.toBase(),
            energized = !shortCircuit && abs(iAb) > 1e-4,
            connectedCount = (if (connA) 1 else 0) + (if (connB) 1 else 0),
            resultPower = result?.power,
            currentFromAToB = iAb,
            isSelected = sc.selected,
            isHighlighted = c.id in highlightedIds,
            uncertain = c.confidence.isFinite() && c.confidence < 0.8,
            pendingA = pendingTerminal?.first == c.id && pendingTerminal.second,
            pendingB = pendingTerminal?.first == c.id && !pendingTerminal.second,
            termAConnected = connA,
            termBConnected = connB,
            deleting = c.id in deletingIds,
            labelText = label?.text,
            labelRectBase = label?.rect?.toBase(),
            labelValueLine = labelValueLineIndex[c.id] ?: -1,
            leaderStartBase = label?.leaderStart?.toBase(),
            leaderEndBase = label?.leaderEnd?.toBase()
        )
    }
    return RenderScene(
        wires = wires,
        crossings = crossings,
        junctions = scene.junctions.map { it.point.toBase() },
        comps = comps,
        shortCircuit = shortCircuit,
        empty = scene.components.isEmpty(),
        viewportDp = scene.viewport,
        energizedWireCount = energizedWireCount
    )
}

// ==================== 标签文本（常驻层 + 实时层，统一格式 L06/L07） ====================

/** 标签计划：文本（空串=不打标签）、实测尺寸 dp、实时读数所在行号（-1 无）。 */
private class LabelPlan(
    val texts: Map<String, String>,
    val sizes: Map<String, SceneSize>,
    val valueLineIndex: Map<String, Int>
)

/**
 * 标签两层（精修 4.4）：
 * - 常驻层 = 名称 + 标称值（S₁、L₁ 12.0 Ω、RP₁ 0–20.0 Ω、电源 6.00 V），
 *   [showLabels] 开启时显示；
 * - 实时层 = 读数，仅 [showValues] 开启或元件被选中时显示，最多两个量。
 * 两层拼成一至两行交给 LabelPlacer（零重叠/视口 clamp/引线），超宽改两行不裁切。
 * 格式统一：0.00 V / 0.00 A / 0.0 Ω / 0.00 W，数值与单位间不换行空格。
 */
private fun buildLabelPlan(
    components: List<CircuitComponent>,
    solution: CircuitSolution?,
    showLabels: Boolean,
    showValues: Boolean,
    selectedId: String?,
    textMeasurer: TextMeasurer,
    density: Float
): LabelPlan {
    val texts = HashMap<String, String>()
    val sizes = HashMap<String, SceneSize>()
    val valueLine = HashMap<String, Int>()
    for (c in components) {
        val lines = mutableListOf<String>()
        var valueIdx = -1
        if (showLabels) {
            val name = textbookLabel(c.label.ifBlank { c.id }.take(24))
            val nominal = nominalText(c)
            lines += if (nominal.isEmpty()) name else "$name $nominal"
        }
        if (showValues || c.id == selectedId) {
            valueText(c, solution)?.let {
                valueIdx = lines.size
                lines += it
            }
        }
        if (lines.isEmpty()) {
            texts[c.id] = ""
            continue
        }
        val text = lines.joinToString("\n")
        texts[c.id] = text
        if (valueIdx >= 0) valueLine[c.id] = valueIdx
        // 实测尺寸（12sp）：LabelPlacer 按此避让，绘制字号随相机缩放与矩形一致
        var maxW = 0f
        var totalH = 0f
        for ((i, line) in lines.withIndex()) {
            val layout = runCatching {
                textMeasurer.measure(
                    line,
                    TextStyle(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        fontStyle = if (i == valueIdx) FontStyle.Normal else FontStyle.Italic
                    )
                )
            }.getOrNull()
            if (layout != null && density > 0f) {
                maxW = maxOf(maxW, layout.size.width / density)
                totalH += layout.size.height / density
            } else {
                maxW = maxOf(maxW, line.length * 7f)
                totalH += 20f
            }
        }
        sizes[c.id] = SceneSize(maxW + 16f, totalH + 8f)
    }
    return LabelPlan(texts, sizes, valueLine)
}

/** 标称值（常驻层）：电源电压、电阻/灯泡阻值、变阻器量程；电表/开关无标称。 */
private fun nominalText(c: CircuitComponent): String = when (c.type) {
    ComponentType.POWER_SOURCE -> fmtUnit(c.voltage, "V", 2)
    ComponentType.RESISTOR -> fmtUnit(c.resistance, "Ω", 1)
    ComponentType.LAMP ->
        if (c.resistance > 0.0) fmtUnit(c.resistance, "Ω", 1)
        else "${fmtUnit(c.ratedVoltage, "V", 2)} · ${fmtUnit(c.ratedPower, "W", 2)}"
    ComponentType.RHEOSTAT ->
        "0–${fmtNum(c.maxResistance, 1)}\u00A0Ω"
    ComponentType.SWITCH, ComponentType.AMMETER,
    ComponentType.VOLTMETER, ComponentType.WIRE -> ""
}

/** 实时读数（实时层）：最多两个量，统一格式；开关/导线不标数值。 */
private fun valueText(c: CircuitComponent, solution: CircuitSolution?): String? {
    val r = solution?.results?.get(c.id)
    return when (c.type) {
        ComponentType.POWER_SOURCE -> r?.let { fmtUnit(abs(it.current), "A", 2) }
        ComponentType.AMMETER -> r?.let { fmtUnit(abs(it.current), "A", 2) }
        ComponentType.VOLTMETER -> r?.let { fmtUnit(abs(it.voltage), "V", 2) }
        ComponentType.RESISTOR, ComponentType.LAMP -> r?.let {
            "${fmtUnit(abs(it.voltage), "V", 2)} · ${fmtUnit(abs(it.current), "A", 2)}"
        }
        ComponentType.RHEOSTAT -> {
            val eff = c.effectiveResistance() ?: 0.0
            if (r != null) "${fmtUnit(eff, "Ω", 1)} · ${fmtUnit(abs(r.current), "A", 2)}"
            else fmtUnit(eff, "Ω", 1)
        }
        ComponentType.SWITCH, ComponentType.WIRE -> null
    }
}

private fun fmtNum(v: Double, decimals: Int): String {
    if (!v.isFinite()) return "—"
    return String.format(Locale.US, "%.${decimals}f", v)
}

/** 数值 + 不换行空格 + 单位（如 0.27 A、10.0 Ω）。 */
private fun fmtUnit(v: Double, unit: String, decimals: Int): String =
    "${fmtNum(v, decimals)}\u00A0$unit"

// ==================== 静态层绘制（渲染进 Bitmap 或连续手势时直绘） ====================

private fun DrawScope.drawStaticScene(
    rs: RenderScene,
    camera: Camera,
    banner: Pair<String, Color>?,
    showGrid: Boolean,
    wiringMode: Boolean,
    placementActive: Boolean,
    terminalClickable: Boolean,
    selectPulse: Float,
    wireGrow: Float,
    newestWireId: String?,
    deletingAlpha: Float,
    textMeasurer: TextMeasurer,
    cache: CanvasCache,
    showPlacementPill: Boolean = true
) {
    val scale = camera.scale
    val strokeScale = sqrt(scale).coerceIn(0.8f, 1.6f)
    val textCache = cache.textCache

    // 背景网格线（24dp 世界网格，与 scene 吸附粒度对齐；放置模式更亮，可关）
    if (showGrid) {
        val gridAlpha = if (placementActive) 0.11f else 0.05f
        val stepDp = 24f
        var gx = 0f
        var guard = 0
        while (gx <= rs.viewportDp.width + 0.01f && guard++ < 80) {
            val x = camera.toScreen(Offset(gx * density, 0f)).x
            if (x in -4f..size.width + 4f) {
                val major = (gx / stepDp).roundToInt() % 4 == 0
                drawLine(
                    Color.White.copy(alpha = if (major) gridAlpha * 1.7f else gridAlpha),
                    Offset(x, 0f), Offset(x, size.height), 1f
                )
            }
            gx += stepDp
        }
        var gy = 0f
        guard = 0
        while (gy <= rs.viewportDp.height + 0.01f && guard++ < 80) {
            val y = camera.toScreen(Offset(0f, gy * density)).y
            if (y in -4f..size.height + 4f) {
                val major = (gy / stepDp).roundToInt() % 4 == 0
                drawLine(
                    Color.White.copy(alpha = if (major) gridAlpha * 1.7f else gridAlpha),
                    Offset(0f, y), Offset(size.width, y), 1f
                )
            }
            gy += stepDp
        }
    }

    // 导线（颜色角色来自 scene：未通电灰蓝/通电青绿/选中青蓝加粗/短路红）
    val wireWidth = 2.dp.toPx() * strokeScale
    for (wire in rs.wires) {
        val alpha = if (wire.deleting) deletingAlpha else 1f
        val color = when (wire.colorRole) {
            WireColorRole.SELECTED -> SelectedOutline
            WireColorRole.SHORT_CIRCUIT -> LabColors.Danger
            WireColorRole.ENERGIZED -> LiveWireColor
            WireColorRole.UNPOWERED -> IdleWireColor
        }.copy(alpha = alpha)
        val pts = if (wire.id == newestWireId && wireGrow < 1f) {
            partialPolylineBase(wire.pointsBase, wireGrow.coerceIn(0f, 1f))
        } else {
            wire.pointsBase
        }
        if (wire.selected) {
            drawPolyline(pts, camera, SelectedOutline.copy(alpha = 0.20f * alpha),
                wireWidth * 2.4f, null, cache)
        }
        drawPolyline(
            pts, camera, color,
            if (wire.selected) wireWidth * VisualVocab.SELECTED_WIRE_WIDTH_FACTOR else wireWidth,
            dash = if (rs.shortCircuit) DashShort else null, cache = cache
        )
    }

    // 交叉跨线弧：不同电位交叉处后布导线跳过（scene 已标记）
    for ((base, horizontal) in rs.crossings) {
        val p = camera.toScreen(base)
        val r = 7.dp.toPx() * strokeScale
        drawCircle(CanvasBg, r, p)
        drawArc(
            color = IdleWireColor,
            startAngle = if (horizontal) 180f else 90f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = p - Offset(r, r), size = Size(r * 2, r * 2),
            style = Stroke(wireWidth, cap = StrokeCap.Round)
        )
    }

    // 连接节点：仅 ≥3 线汇合处实心圆点（scene 已判定，课本节点）
    for (base in rs.junctions) {
        val p = camera.toScreen(base)
        drawCircle(CanvasBg, 5.6.dp.toPx() * strokeScale, p)
        drawCircle(IdleWireColor, 4.2.dp.toPx() * strokeScale, p)
    }

    // 元件
    for (rc in rs.comps) {
        val c = rc.comp
        val center = camera.toScreen(rc.centerBase)
        val alpha = if (rc.deleting) deletingAlpha else 1f
        val compScale = scale * if (rc.isSelected) selectPulse else 1f

        // 灯泡亮度（词表 4.5）：暖黄柔光 sqrt(P/Prated)，实色填充表达（画布禁 blur）；
        // 超额定柔光与警告环转警告橙（红色只留短路）。
        if (c.type == ComponentType.LAMP && rc.resultPower != null) {
            val lamp = lampVisual(rc.resultPower, c.ratedPower)
            if (lamp.ratio > 0.01f) {
                val glow = if (lamp.overRated) Tokens.Colors.Warning else Tokens.Colors.LampWarm
                drawCircle(
                    glow.copy(alpha = 0.22f * lamp.brightness * alpha),
                    (20f + 10f * lamp.brightness).dp.toPx() * compScale, center
                )
            }
            if (lamp.overRated) {
                drawCircle(
                    Tokens.Colors.Warning.copy(alpha = 0.9f * alpha),
                    23.dp.toPx() * compScale, center,
                    style = Stroke(2.dp.toPx())
                )
            }
        }

        // 状态底衬框：scene 元件矩形外扩（短路红 / 未连接灰虚线 / 选中青蓝描边）
        // 不再画右上角状态点（L04 蓝色孤点来源，已删除）
        val rectTl = camera.toScreen(Offset(rc.rectBase.left, rc.rectBase.top))
        val rectBr = camera.toScreen(Offset(rc.rectBase.right, rc.rectBase.bottom))
        val boxTopLeft = Offset(
            minOf(rectTl.x, rectBr.x) - 16.dp.toPx() * scale,
            minOf(rectTl.y, rectBr.y) - 12.dp.toPx() * scale
        )
        val boxSize = Size(
            abs(rectBr.x - rectTl.x) + 32.dp.toPx() * scale,
            abs(rectBr.y - rectTl.y) + 24.dp.toPx() * scale
        )
        when {
            rs.shortCircuit -> drawRoundRect(
                LabColors.Danger.copy(alpha = 0.10f * alpha), boxTopLeft, boxSize,
                CornerRadius(14.dp.toPx(), 14.dp.toPx())
            )
            rc.connectedCount == 0 && rs.comps.size > 1 -> drawRoundRect(
                color = Color.White.copy(alpha = 0.16f * alpha),
                topLeft = boxTopLeft, size = boxSize,
                cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                style = Stroke(1.2.dp.toPx(), pathEffect = DashBox)
            )
        }
        if (rc.isHighlighted || rc.isSelected || rc.uncertain) {
            // 选中词表：2dp 青蓝描边 + 8dp 圆角外框；识别不确定 = 警告橙虚线。
            val corner = VisualVocab.SELECTED_CORNER_DP.dp.toPx()
            drawRoundRect(
                color = when {
                    rc.isSelected -> SelectedOutline
                    rc.uncertain -> Tokens.Colors.Warning
                    else -> SelectedOutline.copy(alpha = 0.75f)
                }.copy(alpha = alpha),
                topLeft = boxTopLeft, size = boxSize,
                cornerRadius = CornerRadius(corner, corner),
                style = Stroke(
                    width = if (rc.isSelected) {
                        VisualVocab.SELECTED_STROKE_DP.dp.toPx()
                    } else 1.7.dp.toPx(),
                    pathEffect = if (rc.uncertain && !rc.isSelected) DashUncertain else null
                )
            )
        }

        drawComponentSymbol(rc, camera, compScale, alpha, strokeScale, textMeasurer, cache)

        // 端子：已连接实心 / 空闲空心环 / 待连脉冲在动态层
        drawTerminal(rc, isA = true, camera, alpha, terminalClickable,
            strokeScale, textMeasurer, textCache)
        drawTerminal(rc, isA = false, camera, alpha, terminalClickable,
            strokeScale, textMeasurer, textCache)

        // 标签（LabelPlacer 输出：矩形即绘制区，引线指回锚点）
        if (rc.labelText != null && rc.labelRectBase != null) {
            if (rc.leaderStartBase != null && rc.leaderEndBase != null) {
                drawLine(
                    LabColors.TextTertiary.copy(alpha = 0.7f * alpha),
                    camera.toScreen(rc.leaderStartBase),
                    camera.toScreen(rc.leaderEndBase),
                    1.dp.toPx(), StrokeCap.Round
                )
            }
            drawSceneLabel(
                textMeasurer, textCache, rc.labelText, rc.labelValueLine,
                rc.labelRectBase, camera, alpha,
                shortCircuit = rs.shortCircuit
            )
        }
    }

    if (rs.empty) {
        drawCenteredText(
            textMeasurer, textCache, "画布为空",
            Offset(size.width / 2, size.height / 2 - 14.dp.toPx()),
            fontSizeSp = 16f, weight = FontWeight.SemiBold, italic = false,
            color = LabColors.TextSecondary
        )
        drawCenteredText(
            textMeasurer, textCache, "打开下方工具箱，点选或拖动添加电源和用电器（如灯泡、电阻）",
            Offset(size.width / 2, size.height / 2 + 14.dp.toPx()),
            fontSizeSp = 12f, weight = FontWeight.Normal, italic = false,
            color = LabColors.TextTertiary
        )
    }

    if (banner != null) {
        drawLabelPill(
            textMeasurer, textCache, banner.first,
            Offset(size.width / 2, 20.dp.toPx()),
            fontSizeSp = 12f, weight = FontWeight.Bold, italic = false,
            color = banner.second, alpha = 1f
        )
    }
    if (placementActive && showPlacementPill) {
        drawLabelPill(
            textMeasurer, textCache, "点击画布任意位置放置元件",
            Offset(size.width / 2, size.height - 20.dp.toPx()),
            fontSizeSp = 12f, weight = FontWeight.Bold, italic = false,
            color = LabColors.Primary, alpha = 1f
        )
    }
}

private fun DrawScope.drawTerminal(
    rc: RenderComp, isA: Boolean, camera: Camera, alpha: Float,
    terminalClickable: Boolean,
    strokeScale: Float, textMeasurer: TextMeasurer, textCache: TextCache
) {
    val point = camera.toScreen(if (isA) rc.aBase else rc.bBase)
    val connected = if (isA) rc.termAConnected else rc.termBConnected
    val pending = if (isA) rc.pendingA else rc.pendingB
    val r = TerminalVisualRadiusDp.toPx() // 视觉直径 10dp（触控 44dp 在手势层）
    // 端子词表（4.5）：空闲灰蓝空心环（不再橙色警告化）、已连接实心
    // （青绿有电流/灰蓝无电流）、待连橙脉冲在动态层、吸附放大在动态层。
    when (terminalVisual(connected, rc.energized, pending)) {
        TerminalVisual.PENDING_PULSE -> Unit // 脉冲环+实心点在动态层绘制
        TerminalVisual.CONNECTED_ENERGIZED, TerminalVisual.CONNECTED_NO_CURRENT -> {
            drawCircle(CanvasBg, r + 1.6.dp.toPx(), point)
            drawCircle(
                (if (rc.energized) LiveWireColor else IdleWireColor).copy(alpha = alpha),
                r, point
            )
        }
        TerminalVisual.IDLE_HOLLOW -> {
            if (terminalClickable) {
                drawCircle(CanvasBg, r + 1.dp.toPx(), point)
                drawCircle(
                    IdleWireColor.copy(alpha = 0.95f * alpha),
                    r, point, style = Stroke(2.dp.toPx())
                )
            } else {
                drawCircle(IdleWireColor, 2.8.dp.toPx() * strokeScale, point)
            }
        }
        TerminalVisual.SNAP_TARGET -> Unit // 仅拖拽连线时在动态层绘制
    }
    if (rc.isSelected || pending) {
        // A/B 字母在端子侧方（横向在上方、竖向在右方），不压导线
        val axis = if (rc.orientation == ComponentOrientation.VERTICAL) {
            Offset(0f, 1f)
        } else {
            Offset(1f, 0f)
        }
        val perp = Offset(axis.y, -axis.x)
        drawCenteredText(
            textMeasurer, textCache, if (isA) "A" else "B",
            point + perp * 15.dp.toPx() * camera.scale,
            fontSizeSp = 10f * camera.scale.coerceIn(0.8f, 1.5f),
            weight = FontWeight.Bold, italic = true,
            // 待连端子字母警告橙，选中端子字母青蓝（与词表一致）
            color = if (pending) Tokens.Colors.Warning else SelectedOutline
        )
    }
}

/** scene 标签绘制：底衬填满标签矩形，文本行居中（常驻行斜体、实时行青绿正体）。 */
private fun DrawScope.drawSceneLabel(
    measurer: TextMeasurer, textCache: TextCache, text: String, valueLine: Int,
    rectBase: Rect, camera: Camera, alpha: Float, shortCircuit: Boolean
) {
    val tl = camera.toScreen(Offset(rectBase.left, rectBase.top))
    val br = camera.toScreen(Offset(rectBase.right, rectBase.bottom))
    val topLeft = Offset(minOf(tl.x, br.x), minOf(tl.y, br.y))
    val boxSize = Size(abs(br.x - tl.x), abs(br.y - tl.y))
    if (boxSize.width <= 0f || boxSize.height <= 0f) return
    val radius = minOf(10.dp.toPx(), boxSize.height / 2f)
    drawRoundRect(
        Tokens.Colors.Background.copy(alpha = 0.85f * alpha), topLeft, boxSize,
        CornerRadius(radius, radius)
    )
    drawRoundRect(
        color = Color.White.copy(alpha = 0.10f * alpha),
        topLeft = topLeft, size = boxSize,
        cornerRadius = CornerRadius(radius, radius),
        style = Stroke(1f)
    )
    val lines = text.split("\n")
    val fontSp = 12f * camera.scale
    val layouts = lines.mapIndexed { i, line ->
        textCache.layout(
            measurer, line, fontSp, FontWeight.Medium,
            italic = i != valueLine,
            color = when {
                i == valueLine && shortCircuit -> LabColors.Danger
                i == valueLine -> LabColors.Primary
                else -> LabColors.TextPrimary
            }
        )
    }
    val totalH = layouts.sumOf { it.size.height }
    var y = topLeft.y + (boxSize.height - totalH) / 2f
    for (layout in layouts) {
        runCatching {
            drawText(
                layout,
                topLeft = Offset(
                    topLeft.x + (boxSize.width - layout.size.width) / 2f, y
                )
            )
        }
        y += layout.size.height
    }
}

// ==================== 课本标准元件符号 ====================

/**
 * 中国初中课本符号：电源长正短负、开关闸刀、电阻空心矩形框、
 * 变阻器矩形框+滑片箭头、电灯圆圈内叉、电表圆圈 A/V、节点实心点、下标标签。
 * 横向 A 左 B 右；竖直（VERTICAL）A 上 B 下——符号本体 rotate(90°) 绘制，
 * 字母（A/V/+/-）随后正向绘制不旋转。引线段与端子点来自 scene。
 */
private fun DrawScope.drawComponentSymbol(
    rc: RenderComp,
    camera: Camera,
    compScale: Float,
    alpha: Float,
    strokeScale: Float,
    textMeasurer: TextMeasurer,
    cache: CanvasCache
) {
    val center = camera.toScreen(rc.centerBase)
    if (rc.orientation == ComponentOrientation.VERTICAL) {
        rotate(90f, center) {
            drawSymbolHorizontal(rc, center, compScale, alpha, strokeScale,
                textMeasurer, cache, drawText = false)
        }
        drawSymbolUprightText(rc, center, compScale, textMeasurer, cache)
    } else {
        drawSymbolHorizontal(rc, center, compScale, alpha, strokeScale,
            textMeasurer, cache, drawText = true)
    }
}

/** 水平符号本体（轴线水平、A 左 B 右）；竖直时由调用方 rotate(90°) 后复用。 */
private fun DrawScope.drawSymbolHorizontal(
    rc: RenderComp,
    center: Offset,
    scale: Float,
    alpha: Float,
    strokeScale: Float,
    textMeasurer: TextMeasurer,
    cache: CanvasCache,
    drawText: Boolean
) {
    val c = rc.comp
    val ink = LabColors.TextPrimary.copy(alpha = alpha)
    val lead = (if (rc.energized) LiveWireColor else IdleWireColor).copy(alpha = alpha)
    val w = 2.dp.toPx() * strokeScale // 符号线宽契约 2dp
    val halfPx = 36.dp.toPx() * scale
    val a = center + Offset(-halfPx, 0f)
    val b = center + Offset(halfPx, 0f)
    val bodyHalf = BodyHalfDp.toPx() * scale // 本体 48dp，引线至端子共 72dp
    val left = center + Offset(-bodyHalf, 0f)
    val right = center + Offset(bodyHalf, 0f)
    val textCache = cache.textCache
    val textScale = scale.coerceIn(0.7f, 1.6f)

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
            if (drawText) {
                drawCenteredText(
                    textMeasurer, textCache, "+",
                    center + Offset(-plateGap - 10.dp.toPx() * scale, -17.dp.toPx() * scale),
                    fontSizeSp = 14f * textScale, weight = FontWeight.Bold, italic = false,
                    color = LabColors.TextPrimary
                )
                drawCenteredText(
                    textMeasurer, textCache, "−",
                    center + Offset(plateGap + 10.dp.toPx() * scale, -17.dp.toPx() * scale),
                    fontSizeSp = 14f * textScale, weight = FontWeight.Bold, italic = false,
                    color = LabColors.TextPrimary
                )
            }
        }

        ComponentType.SWITCH -> {
            leads()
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
            val rectSize = Size(bodyHalf * 2, 30.dp.toPx() * scale) // 本体 48×30dp
            val rectTopLeft = center - Offset(rectSize.width / 2, rectSize.height / 2)
            drawRect(CanvasBg.copy(alpha = alpha), rectTopLeft, rectSize)
            drawRect(ink, rectTopLeft, rectSize, style = Stroke(w))
            if (c.type == ComponentType.RHEOSTAT) {
                // 滑片（4.7）：矩形框 + 清晰箭头（长边 ≥16dp），去掉 P 字母
                // （名称在标签 RP₁ 里）；箭头尖只触框线不穿入，柄/箭头/框线互不相交。
                // 几何（dp，相对中心）：框上沿 y=-15，箭头尖 y=-15、底 y=-31
                // （高 16、底宽 16），滑柄横条 y=-35，短杆连接柄与箭头底。
                val pos = clampSliderPosition(c.sliderPosition.toFloat())
                val sliderX = left.x + (right.x - left.x) * pos
                val topY = rectTopLeft.y
                val arrowDp = VisualVocab.RHEOSTAT_ARROW_DP
                val arrowBaseY = topY - arrowDp.dp.toPx() * scale
                val handleY = arrowBaseY - 4.dp.toPx() * scale
                val sliderInk = if (rc.isSelected) {
                    SelectedOutline.copy(alpha = alpha)
                } else ink
                // 滑柄横条（可拖暗示）+ 短杆
                drawLine(
                    sliderInk,
                    Offset(sliderX - 10.dp.toPx() * scale, handleY),
                    Offset(sliderX + 10.dp.toPx() * scale, handleY),
                    3.dp.toPx() * strokeScale, StrokeCap.Round
                )
                drawLine(
                    sliderInk, Offset(sliderX, handleY), Offset(sliderX, arrowBaseY),
                    2.4.dp.toPx() * strokeScale, StrokeCap.Round
                )
                val path = cache.arrowPath
                path.reset()
                val halfArrow = (arrowDp / 2f).dp.toPx() * scale
                path.moveTo(sliderX, topY)
                path.lineTo(sliderX - halfArrow, arrowBaseY)
                path.lineTo(sliderX + halfArrow, arrowBaseY)
                path.close()
                drawPath(path, sliderInk)
            }
        }

        ComponentType.LAMP -> {
            leads()
            val r = 18.dp.toPx() * scale // 直径 36dp
            // 暖黄内填充 + 柔光（静态层）同源 sqrt(P/Prated)；超额定转警告橙。
            val lamp = lampVisual(rc.resultPower, c.ratedPower)
            val lit = lamp.ratio > 0.01f
            val warm = if (lamp.overRated) Tokens.Colors.Warning else Tokens.Colors.LampWarm
            drawCircle(
                if (lit) warm.copy(alpha = (0.12f + 0.45f * lamp.brightness) * alpha)
                else CanvasBg.copy(alpha = alpha),
                r, center
            )
            drawCircle(ink, r, center, style = Stroke(w))
            val cross = if (lit) warm.copy(alpha = alpha) else ink
            val d = r * 0.68f
            drawLine(
                cross, center + Offset(-d, -d), center + Offset(d, d),
                w * 0.95f, StrokeCap.Round
            )
            drawLine(
                cross, center + Offset(-d, d), center + Offset(d, -d),
                w * 0.95f, StrokeCap.Round
            )
            if (drawText && lamp.overRated) {
                drawCenteredText(
                    textMeasurer, textCache, "!",
                    center + Offset(r * 0.95f, -r * 0.95f),
                    fontSizeSp = 13f * textScale, weight = FontWeight.Bold, italic = false,
                    color = Tokens.Colors.Warning
                )
            }
        }

        ComponentType.AMMETER, ComponentType.VOLTMETER -> {
            leads()
            val r = 18.dp.toPx() * scale
            drawCircle(CanvasBg.copy(alpha = alpha), r, center)
            drawCircle(ink, r, center, style = Stroke(w))
            if (drawText) {
                drawCenteredText(
                    textMeasurer, textCache,
                    if (c.type == ComponentType.AMMETER) "A" else "V",
                    center,
                    fontSizeSp = 16f * textScale, weight = FontWeight.Bold, italic = true,
                    color = LabColors.TextPrimary
                )
            }
        }
    }
}

/** 竖直符号的正向字母（rotate 后补画，位置按旋转后的符号几何）。 */
private fun DrawScope.drawSymbolUprightText(
    rc: RenderComp,
    center: Offset,
    scale: Float,
    textMeasurer: TextMeasurer,
    cache: CanvasCache
) {
    val c = rc.comp
    val textCache = cache.textCache
    val textScale = scale.coerceIn(0.7f, 1.6f)
    when (c.type) {
        ComponentType.AMMETER, ComponentType.VOLTMETER -> drawCenteredText(
            textMeasurer, textCache,
            if (c.type == ComponentType.AMMETER) "A" else "V",
            center,
            fontSizeSp = 16f * textScale, weight = FontWeight.Bold, italic = true,
            color = LabColors.TextPrimary
        )
        ComponentType.POWER_SOURCE -> {
            // A 正极在上、B 负极在下，+/− 标在右侧
            drawCenteredText(
                textMeasurer, textCache, "+",
                center + Offset(17.dp.toPx() * scale, -15.dp.toPx() * scale),
                fontSizeSp = 14f * textScale, weight = FontWeight.Bold, italic = false,
                color = LabColors.TextPrimary
            )
            drawCenteredText(
                textMeasurer, textCache, "−",
                center + Offset(17.dp.toPx() * scale, 15.dp.toPx() * scale),
                fontSizeSp = 14f * textScale, weight = FontWeight.Bold, italic = false,
                color = LabColors.TextPrimary
            )
        }
        // 变阻器无 P 字母（4.7）：滑片箭头随符号旋转，名称在标签里。
        ComponentType.RHEOSTAT -> Unit
        ComponentType.LAMP -> {
            if (lampVisual(rc.resultPower, c.ratedPower).overRated) {
                drawCenteredText(
                    textMeasurer, textCache, "!",
                    center + Offset(17.dp.toPx() * scale, -17.dp.toPx() * scale),
                    fontSizeSp = 13f * textScale, weight = FontWeight.Bold, italic = false,
                    color = Tokens.Colors.Warning
                )
            }
        }
        else -> Unit
    }
}

// ==================== 动态层绘制（每帧：粒子 + 待连脉冲，零分配） ====================

private fun DrawScope.drawDynamicScene(
    rs: RenderScene, camera: Camera, phase: Float, animationEnabled: Boolean,
    cache: CanvasCache,
    wireDrag: WireDragState? = null,
    changedId: String? = null,
    changedAlpha: Float = 0f,
    sliderDragId: String? = null,
    textMeasurer: TextMeasurer? = null
) {
    // phase 为累计秒数：粒子位移 = 时间 × 速度，沿弧长匀速（cumLen 定位）
    if (animationEnabled && !rs.shortCircuit) {
        val quality = cache.quality
        val qualitySpacing = when (quality) {
            0 -> 1f
            1 -> 1.35f
            2 -> 1.8f
            else -> 2.6f
        }
        val budgetSpacing = if (rs.energizedWireCount > 12) {
            sqrt(rs.energizedWireCount / 12f)
        } else 1f
        val spacingPx = 56.dp.toPx() * qualitySpacing * budgetSpacing
        val drawArrows = quality < 2
        val scale = camera.scale.coerceAtLeast(0.01f)

        // 导线粒子：方向与大小只来自 SceneWire.current（from -> to，符号定方向）。
        // 电压表支路 |I| < 1e-6 不画粒子/箭头（L03），开关断开支路 I=0 静止。
        for (wire in rs.wires) {
            val current = wire.current ?: continue
            if (abs(current) <= 1e-6 || wire.deleting) continue
            drawCurrentParticles(
                wire.pointsBase, wire.cumLen, wire.totalLen,
                forward = current > 0,
                offsetBase = phase * particleSpeedPx(current) / scale,
                spacingBase = spacingPx / scale,
                color = LabColors.Primary, camera = camera,
                drawArrows = drawArrows, cache = cache
            )
        }
        // 元件引线粒子：沿元件自身两段引线（端子 <-> 本体边缘）流动，
        // 位置与导线一致、不偏移（删除旧 -26dp 孤立粒子，L04）；
        // 方向由 currentFromAToB 决定（电源内部 B->A，与外电路同绕向）。
        for (rc in rs.comps) {
            if (rc.deleting || abs(rc.currentFromAToB) <= 1e-6) continue
            drawLeadParticles(
                rc, camera, forward = rc.currentFromAToB > 0,
                offsetBase = phase * particleSpeedPx(rc.currentFromAToB) / scale,
                spacingBase = spacingPx / scale,
                color = LabColors.Primary.copy(alpha = 0.9f),
                drawArrows = drawArrows, cache = cache
            )
        }
    }
    // 待连端子脉冲环（连线中三态）
    for (rc in rs.comps) {
        if (!rc.pendingA && !rc.pendingB) continue
        val pulse = 10.dp.toPx() + 2.5.dp.toPx() *
            sin(phase * 2f * PI.toFloat() / 0.8f).let { if (it.isFinite()) it else 0f }
        if (rc.pendingA) {
            val p = camera.toScreen(rc.aBase)
            drawCircle(Tokens.Colors.Warning, pulse, p, style = Stroke(2.4.dp.toPx()))
            drawCircle(Tokens.Colors.Warning, TerminalVisualRadiusDp.toPx(), p)
        }
        if (rc.pendingB) {
            val p = camera.toScreen(rc.bBase)
            drawCircle(Tokens.Colors.Warning, pulse, p, style = Stroke(2.4.dp.toPx()))
            drawCircle(Tokens.Colors.Warning, TerminalVisualRadiusDp.toPx(), p)
        }
    }
    // 拖拽连线橡皮筋：起点端子 -> 手指/吸附端子（正交折线），吸附成功变青蓝
    if (wireDrag != null) {
        val from = rs.comps.firstOrNull { it.comp.id == wireDrag.fromId }
        if (from != null) {
            val start = camera.toScreen(if (wireDrag.fromA) from.aBase else from.bBase)
            val snapComp = wireDrag.snapId?.let { id ->
                rs.comps.firstOrNull { it.comp.id == id }
            }
            val end = if (snapComp != null) {
                camera.toScreen(if (wireDrag.snapA) snapComp.aBase else snapComp.bBase)
            } else wireDrag.current
            val corner = Offset(end.x, start.y)
            val path = cache.arrowPath
            path.reset()
            path.moveTo(start.x, start.y)
            path.lineTo(corner.x, corner.y)
            path.lineTo(end.x, end.y)
            drawPath(
                path,
                if (snapComp != null) SelectedOutline else Tokens.Colors.Warning,
                style = Stroke(
                    width = 2.dp.toPx(), cap = StrokeCap.Round,
                    pathEffect = if (snapComp != null) null else DashShort
                )
            )
            drawCircle(Tokens.Colors.Warning, TerminalVisualRadiusDp.toPx(), start)
            drawCircle(Tokens.Colors.Warning, 10.dp.toPx(), start, style = Stroke(2.4.dp.toPx()))
            if (snapComp != null) {
                // 可吸附目标：青蓝放大环（词表 SNAP_TARGET）
                drawCircle(
                    SelectedOutline,
                    TerminalVisualRadiusDp.toPx() * VisualVocab.SNAP_TERMINAL_SCALE,
                    end, style = Stroke(2.6.dp.toPx())
                )
                drawCircle(SelectedOutline, TerminalVisualRadiusDp.toPx(), end)
            } else {
                drawCircle(
                    Tokens.Colors.Warning.copy(alpha = 0.8f), 7.dp.toPx(), end,
                    style = Stroke(2.dp.toPx())
                )
            }
        }
    }
    // 参数变化高亮环（300ms 淡出，Lab 层触发）
    if (changedId != null && changedAlpha > 0.01f) {
        val rc = rs.comps.firstOrNull { it.comp.id == changedId }
        if (rc != null) {
            val tl = camera.toScreen(Offset(rc.rectBase.left, rc.rectBase.top))
            val br = camera.toScreen(Offset(rc.rectBase.right, rc.rectBase.bottom))
            val topLeft = Offset(
                minOf(tl.x, br.x) - 20.dp.toPx() * camera.scale,
                minOf(tl.y, br.y) - 16.dp.toPx() * camera.scale
            )
            val boxSize = Size(
                abs(br.x - tl.x) + 40.dp.toPx() * camera.scale,
                abs(br.y - tl.y) + 32.dp.toPx() * camera.scale
            )
            drawRoundRect(
                color = SelectedOutline.copy(alpha = changedAlpha.coerceIn(0f, 1f)),
                topLeft = topLeft, size = boxSize,
                cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                style = Stroke(2.4.dp.toPx())
            )
        }
    }
    // 滑片拖动气泡「接入 x Ω」（4.7）：跟随滑柄外侧，钳在画布内；
    // 数值与参数面板滑块同源 sliderPosition，双向联动实时更新。
    if (sliderDragId != null && textMeasurer != null) {
        val rc = rs.comps.firstOrNull {
            it.comp.id == sliderDragId && it.comp.type == ComponentType.RHEOSTAT
        }
        if (rc != null) {
            val axis = if (rc.orientation == ComponentOrientation.VERTICAL) {
                Offset(0f, 1f)
            } else {
                Offset(1f, 0f)
            }
            val perp = Offset(axis.y, -axis.x) // 横向朝上、竖向朝右（滑柄一侧）
            val pos = clampSliderPosition(rc.comp.sliderPosition.toFloat())
            val along = (pos - 0.5f) * 2f * BodyHalfDp.toPx()
            val thumbBase = rc.centerBase + axis * along + perp * 28.dp.toPx()
            val thumb = camera.toScreen(thumbBase)
            val bubble = thumb + perp * 30.dp.toPx()
            val margin = 58.dp.toPx()
            drawLabelPill(
                textMeasurer, cache.textCache,
                rheostatBubbleText(rc.comp.maxResistance, rc.comp.sliderPosition),
                Offset(
                    bubble.x.coerceIn(margin, (size.width - margin).coerceAtLeast(margin)),
                    bubble.y.coerceIn(20.dp.toPx(), (size.height - 20.dp.toPx()).coerceAtLeast(20.dp.toPx()))
                ),
                fontSizeSp = 12f, weight = FontWeight.Bold, italic = false,
                color = SelectedOutline, alpha = 1f
            )
        }
    }
}

/** 电流粒子速度 px/s：speed = clamp(k·I, 36dp/s, 220dp/s)，k=260dp/s 每安培。 */
private fun DrawScope.particleSpeedPx(current: Double): Float {
    val i = if (current.isFinite()) abs(current).toFloat() else 0f
    return (260f * i).coerceIn(36f, 220f).dp.toPx()
}

/** 沿折线流动的电流粒子 + 方向箭头（基础像素弧长定位，屏幕绘制）。 */
private fun DrawScope.drawCurrentParticles(
    pointsBase: FloatArray,
    cumLen: FloatArray,
    totalLen: Float,
    forward: Boolean,
    offsetBase: Float,
    spacingBase: Float,
    color: Color,
    camera: Camera,
    drawArrows: Boolean,
    cache: CanvasCache
) {
    if (totalLen < 12f || spacingBase <= 0f) return
    val segCount = pointsBase.size / 2 - 1
    if (segCount <= 0) return
    val radius = 3.2.dp.toPx() * camera.scale.coerceIn(0.8f, 1.3f)
    val arrowS = 6.5.dp.toPx() * camera.scale.coerceIn(0.8f, 1.3f)
    var d = offsetBase.mod(spacingBase)
    var guard = 0
    while (d < totalLen && guard++ < 60) {
        val along = if (forward) d else totalLen - d
        var seg = 0
        while (seg < segCount - 1 && along > cumLen[seg] +
            segmentLength(pointsBase, seg)
        ) seg++
        val sx = pointsBase[seg * 2]
        val sy = pointsBase[seg * 2 + 1]
        val ex = pointsBase[seg * 2 + 2]
        val ey = pointsBase[seg * 2 + 3]
        val segLen = segmentLength(pointsBase, seg).coerceAtLeast(0.001f)
        val t = ((along - cumLen[seg]) / segLen).coerceIn(0f, 1f)
        val p = camera.toScreen(Offset(sx + (ex - sx) * t, sy + (ey - sy) * t))
        var dirX = (ex - sx) / segLen
        var dirY = (ey - sy) / segLen
        if (!forward) {
            dirX = -dirX
            dirY = -dirY
        }
        drawCircle(color.copy(alpha = 0.95f), radius, p)
        if (drawArrows && guard % 2 == 1) {
            drawArrowHead(p, dirX, dirY, arrowS, color, cache)
        }
        d += spacingBase
    }
}

/**
 * 元件引线段粒子：两段引线（A 端子->本体边缘、本体边缘->B 端子）拼成一条
 * 连续路径，粒子沿真实引线流动，方向与回路一致，不偏移到元件外（L04）。
 */
private fun DrawScope.drawLeadParticles(
    rc: RenderComp, camera: Camera, forward: Boolean, offsetBase: Float,
    spacingBase: Float, color: Color, drawArrows: Boolean, cache: CanvasCache
) {
    val axis = if (rc.orientation == ComponentOrientation.VERTICAL) {
        Offset(0f, 1f)
    } else {
        Offset(1f, 0f)
    }
    val bodyHalfBase = BodyHalfDp.toPx()
    val edgeA = rc.centerBase - axis * bodyHalfBase
    val edgeB = rc.centerBase + axis * bodyHalfBase
    // 路径点（基础像素）：A 端子 -> 本体 A 边缘 -> 本体 B 边缘 -> B 端子，
    // 中间段穿过本体不画粒子，只在两段引线上取点
    val leadA = (edgeA - rc.aBase).getDistance()
    val leadB = (rc.bBase - edgeB).getDistance()
    val total = leadA + leadB
    if (total < 8f || spacingBase <= 0f) return
    val radius = 3.2.dp.toPx() * camera.scale.coerceIn(0.8f, 1.3f)
    val arrowS = 6.5.dp.toPx() * camera.scale.coerceIn(0.8f, 1.3f)
    val dirSign = if (forward) 1f else -1f
    var d = offsetBase.mod(spacingBase)
    var guard = 0
    while (d < total && guard++ < 20) {
        val along = if (forward) d else total - d
        val base = if (along <= leadA) {
            val t = if (leadA > 0f) along / leadA else 0f
            rc.aBase + (edgeA - rc.aBase) * t
        } else {
            val t = if (leadB > 0f) (along - leadA) / leadB else 0f
            edgeB + (rc.bBase - edgeB) * t
        }
        val p = camera.toScreen(base)
        drawCircle(color.copy(alpha = 0.95f), radius, p)
        if (drawArrows && guard % 2 == 1) {
            drawArrowHead(p, axis.x * dirSign, axis.y * dirSign, arrowS, color, cache)
        }
        d += spacingBase
    }
}

private fun DrawScope.drawArrowHead(
    p: Offset, dirX: Float, dirY: Float, arrowS: Float, color: Color, cache: CanvasCache
) {
    val path = cache.arrowPath
    path.reset()
    val tipX = p.x + dirX * arrowS
    val tipY = p.y + dirY * arrowS
    val baseX = p.x - dirX * arrowS * 0.6f
    val baseY = p.y - dirY * arrowS * 0.6f
    val perpX = -dirY
    val perpY = dirX
    path.moveTo(tipX, tipY)
    path.lineTo(baseX + perpX * arrowS * 0.62f, baseY + perpY * arrowS * 0.62f)
    path.lineTo(baseX - perpX * arrowS * 0.62f, baseY - perpY * arrowS * 0.62f)
    path.close()
    drawPath(path, color)
}

private fun segmentLength(points: FloatArray, seg: Int): Float {
    val dx = points[seg * 2 + 2] - points[seg * 2]
    val dy = points[seg * 2 + 3] - points[seg * 2 + 1]
    return sqrt(dx * dx + dy * dy)
}

private fun DrawScope.drawPolyline(
    pointsBase: FloatArray, camera: Camera, color: Color, width: Float,
    dash: PathEffect?, cache: CanvasCache
) {
    if (pointsBase.size < 4) return
    val path = cache.arrowPath
    path.reset()
    val first = camera.toScreen(Offset(pointsBase[0], pointsBase[1]))
    path.moveTo(first.x, first.y)
    var i = 2
    while (i + 1 < pointsBase.size) {
        val p = camera.toScreen(Offset(pointsBase[i], pointsBase[i + 1]))
        path.lineTo(p.x, p.y)
        i += 2
    }
    drawPath(
        path, color,
        style = Stroke(width = width, cap = StrokeCap.Round, pathEffect = dash)
    )
}

// ==================== 辅助函数 ====================

/** 折线前 [fraction] 长度部分（新导线生成动画，基础像素）。 */
private fun partialPolylineBase(points: FloatArray, fraction: Float): FloatArray {
    if (fraction >= 1f || points.size < 4) return points
    if (fraction <= 0f) return floatArrayOf(points[0], points[1], points[0], points[1])
    var total = 0f
    for (i in 0 until points.size / 2 - 1) total += segmentLength(points, i)
    var remain = total * fraction
    val out = mutableListOf(points[0], points[1])
    for (i in 0 until points.size / 2 - 1) {
        val seg = segmentLength(points, i)
        if (seg <= remain) {
            out += points[(i + 1) * 2]
            out += points[(i + 1) * 2 + 1]
            remain -= seg
        } else {
            val t = if (seg > 0f) remain / seg else 0f
            out += points[i * 2] + (points[(i + 1) * 2] - points[i * 2]) * t
            out += points[i * 2 + 1] + (points[(i + 1) * 2 + 1] - points[i * 2 + 1]) * t
            break
        }
    }
    return out.toFloatArray()
}

private fun pointSegmentDistance(p: Offset, a: Offset, b: Offset): Float {
    val ab = b - a
    val len2 = ab.x * ab.x + ab.y * ab.y
    if (len2 <= 0f) return (p - a).getDistance()
    val t = (((p - a).x * ab.x + (p - a).y * ab.y) / len2).coerceIn(0f, 1f)
    return (p - (a + ab * t)).getDistance()
}

/** 带底衬的单行提示标签（横幅/放置提示用，电路标签走 scene 标签矩形）。 */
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
            Tokens.Colors.Background.copy(alpha = 0.85f * alpha), topLeft, Size(w, h),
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
