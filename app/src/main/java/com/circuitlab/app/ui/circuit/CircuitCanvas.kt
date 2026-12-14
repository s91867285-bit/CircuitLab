package com.circuitlab.app.ui.circuit

import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.circuitlab.app.ui.circuit.scene.SceneComponent
import com.circuitlab.app.ui.circuit.scene.SceneLabel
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
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import com.circuitlab.app.ui.glass.components.glassSpring
import com.circuitlab.app.ui.glass.engine.GlassSpringKind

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
 * 换算唯一来源 [CanvasCoordinates]（绘制/命中/放置/拖动共用，含逆变换）。
 * 元件拖动期间不回写坐标：视觉层在动态层跟手平移被拖元件与相连导线，
 * 静态层只在拖动开始/结束各重建一次，松手吸附 24dp 网格后回写一次
 * [onComponentDrag] + [onComponentDragEnd]（避免逐帧全场景重算卡顿）。
 *
 * @param layoutMode KEEP_POSITIONS 按归一化坐标排布（可带 [orientations]）；
 *        其余为排版形式（矩形回路/横排/竖排/紧凑/展开/原图位置），
 *        整理结果经 [onRectangularLayoutSync] 回写归一化坐标与朝向后由
 *        调用方切回 KEEP；切换时元件自旧位置弹簧滑到新位置（约 500ms
 *        微过冲，导线/标签/粒子实时跟随，见 interpolateScene）。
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
    pendingTerminal: Pair<String, Int>? = null,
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
    /** 画布高度 dp（分析页按元件数适配，实验室传大值铺满）。 */
    heightDp: Float = 340f,
    /** 内容（元件集合）变化时自动适应视图铺满：识别结果/分析页用，
     *  实验室编辑中不开启，避免加元件就跳缩放。 */
    autoFitOnContentChange: Boolean = false,
    orientations: Map<String, ComponentOrientation> = emptyMap(),
    onUnplacedLabelsChanged: ((List<String>) -> Unit)? = null,
    onRectangularLayoutSync: ((Map<String, Offset>, Map<String, ComponentOrientation>) -> Unit)? = null,
    onComponentClick: ((String) -> Unit)? = null,
    onTerminalClick: ((String, Int) -> Unit)? = null,
    onComponentDrag: ((String, Offset) -> Unit)? = null,
    onComponentDragEnd: ((String) -> Unit)? = null,
    /**
     * V16 拖到导线上自动串入：未接线的两端元件拖动中，中心进入某根导线
     * 约 24dp（屏幕距离）内即预览高亮该导线并振动一次；松手回调
     * (元件 id, 导线 id, 左右是否对调)，调用方断开原线、两端接元件左右端。
     * 范围外不触发，严格落点不变。已接线元件/单刀双掷不候选。
     */
    onInsertIntoWire: ((String, String, Boolean) -> Unit)? = null,
    /**
     * 点选放置拖动松手时落在导线 24dp 内：回调 (导线 id, 左右对调, 归一化落点)
     * 代替 [onCanvasTapAt]，调用方放置新元件并串入该导线。
     */
    onPlacementInsertIntoWire: ((String, Boolean, Offset) -> Unit)? = null,
    /** 放置/工具箱拖入的类型是否可串入导线（两端元件为 true，单刀双掷/导线为 false）。 */
    insertPreviewEligible: Boolean = false,
    /** 工具箱拖入时手指在画布内的屏幕坐标 px（不在拖动为 null）：预览高亮+振动同上。 */
    externalInsertPoint: Offset? = null,
    /**
     * 同上但以 State 传入（性能第四轮）：调用方拖动每 MOVE 只写
     * 状态，画布 snapshotFlow 收集算候选，Lab 与画布都不因
     * 拖动点逐帧重组。非空时优先于 [externalInsertPoint]。
     */
    externalInsertPointState: State<Offset?>? = null,
    /** 工具箱拖入候选变化回调 (导线 id 或 null, 左右对调)，松手放置时调用方据此串入。 */
    onExternalInsertCandidate: ((String?, Boolean) -> Unit)? = null,
    onRheostatDrag: ((String, Double) -> Unit)? = null,
    onWireClick: ((String) -> Unit)? = null,
    onTerminalDragConnect: ((String, Int, String, Int) -> Unit)? = null,
    onCanvasTapAt: ((Offset) -> Unit)? = null,
    onBackgroundClick: (() -> Unit)? = null,
    /**
     * 相机变换变化回调（scale, panPx）：画布外入口（工具箱拖放）换算落点时
     * 必须叠加相机逆变换，否则缩放/平移后落点系统性偏移。回调在手势/动画
     * 期间高频触发，调用方应只写不参与组合读取的持有者，避免整页重组。
     */
    onCameraTransformChanged: ((Float, Offset) -> Unit)? = null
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
                // 识别原图坐标优先于中心兜底：按原图相对位置重建
                x = pos?.x?.takeIf { it.isFinite() }
                    ?: c.imageX?.takeIf { it.isFinite() }?.toFloat() ?: 0.5f,
                y = pos?.y?.takeIf { it.isFinite() }
                    ?: c.imageY?.takeIf { it.isFinite() }?.toFloat() ?: 0.5f,
                label = c.label, resistance = c.resistance, voltage = c.voltage,
                closed = c.closed, sliderPosition = c.sliderPosition,
                maxResistance = c.maxResistance, ratedVoltage = c.ratedVoltage,
                ratedPower = c.ratedPower, confidence = c.confidence,
                spdtPosition = c.spdtPosition, batteryCells = c.batteryCells,
                ledForwardVoltage = c.ledForwardVoltage,
                vertical = c.imageVertical ?: false
            )
        }
        val wires = if (safeWires != null) {
            safeWires.map {
                WireLink.of(it.id, it.fromComponent, it.fromIndex, it.toComponent, it.toIndex)
            }
        } else {
            // 无显式导线（分析页）：同节点端子链式连线，与 EditorState.fromCircuit 一致
            val byNode = LinkedHashMap<String, MutableList<Pair<String, Int>>>()
            for (c in safeComponents) {
                byNode.getOrPut(c.nodeA) { mutableListOf() }.add(c.id to 0)
                byNode.getOrPut(c.nodeB) { mutableListOf() }.add(c.id to 1)
                if (c.type == ComponentType.SPDT_SWITCH && c.nodeC != null) {
                    byNode.getOrPut(c.nodeC) { mutableListOf() }.add(c.id to 2)
                }
            }
            val out = mutableListOf<WireLink>()
            var seq = 0
            for ((_, terminals) in byNode) {
                if (terminals.size < 2) continue
                val first = terminals[0]
                for (t in terminals.drop(1)) {
                    out += WireLink.of("w${seq++}", first.first, first.second, t.first, t.second)
                }
            }
            out
        }
        EditorState(placed, wires)
    }
    val hasImagePositions = remember(safeComponents) {
        // 多数元件带原图坐标才按原图布局；零星一两个坐标不代表整幅图
        safeComponents.isNotEmpty() &&
            safeComponents.count { it.imageX != null && it.imageY != null } * 2 >=
            safeComponents.size
    }
    val effectiveLayout = when {
        safeWires == null && positions.isEmpty() && hasImagePositions ->
            SceneLayoutMode.IMAGE_POSITIONS
        safeWires == null && positions.isEmpty() ->
            SceneLayoutMode.RECTANGULAR_LOOP
        else -> layoutMode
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
    // 排版整理结果回写：归一化坐标 + 朝向，调用方随后切回 KEEP_POSITIONS。
    // 所有排版形式（矩形/横排/竖排/紧凑/展开/原图）共用此回写路径，
    // 连接/参数不经此通道，天然不变。
    val latestOnSync by rememberUpdatedState(onRectangularLayoutSync)
    LaunchedEffect(scene, layoutMode) {
        val s = scene ?: return@LaunchedEffect
        val vp = viewportDp ?: return@LaunchedEffect
        if (layoutMode == SceneLayoutMode.KEEP_POSITIONS) return@LaunchedEffect
        if (s.components.isEmpty() || vp.width <= 0f || vp.height <= 0f) return@LaunchedEffect
        val sync = latestOnSync ?: return@LaunchedEffect
        sync(
            s.components.associate {
                it.id to Offset(it.center.x / vp.width, it.center.y / vp.height)
            },
            s.components.associate { it.id to it.orientation }
        )
    }

    // ---- 排版切换弹性动画：layoutMode 由 KEEP 切到任一排版形式时，
    // 以切换前场景为起点、当前场景为终点做位置插值（绘制期读 fraction，
    // 不触发重组；导线端点跟随元件、内部点按沿线权重平滑跟随）。
    // 回写后场景重建为近似终点，动画目标随之更新为最新场景，不跳变；
    // 动画中再次切换则以当前显示位置为新起点。拖动/相机/粒子不受影响：
    // 拖动视觉仍叠加在插值结果之上，相机变换独立，粒子沿插值折线走。
    val layoutTransitionState = remember { mutableStateOf<LayoutTransition?>(null) }
    val layoutFraction = remember { Animatable(1f) }
    val prevSceneRef = remember { mutableStateOf<CircuitScene?>(null) }
    val prevLayoutModeRef = remember { mutableStateOf(layoutMode) }
    LaunchedEffect(scene, layoutMode) {
        val prev = prevSceneRef.value
        val prevMode = prevLayoutModeRef.value
        prevSceneRef.value = scene
        prevLayoutModeRef.value = layoutMode
        val cur = scene ?: return@LaunchedEffect
        // 元件集合变化（增删/换电路）时取消进行中的过渡，避免错位插值
        val active = layoutTransitionState.value
        if (active != null &&
            active.from.components.map { it.id }.toSet() !=
            cur.components.map { it.id }.toSet()
        ) {
            layoutTransitionState.value = null
        }
        if (layoutMode == SceneLayoutMode.KEEP_POSITIONS ||
            prevMode != SceneLayoutMode.KEEP_POSITIONS || prev == null
        ) {
            return@LaunchedEffect
        }
        val prevIds = prev.components.map { it.id }.toSet()
        if (prevIds.isEmpty() || prevIds != cur.components.map { it.id }.toSet()) {
            return@LaunchedEffect
        }
        val moved = cur.components.any { c ->
            val old = prev.component(c.id) ?: return@any false
            abs(old.center.x - c.center.x) > 1f || abs(old.center.y - c.center.y) > 1f
        }
        if (!moved) return@LaunchedEffect
        // 动画中再次切换：以当前插值显示位置为起点，不回跳到上一个终点
        val fromScene = if (active != null && layoutFraction.value < 1f) {
            interpolateScene(active.from, prev, layoutFraction.value)
        } else {
            prev
        }
        // 先归零再发布过渡状态，避免首帧以旧 fraction=1 闪一帧终点位置
        runCatching { layoutFraction.snapTo(0f) }
        layoutTransitionState.value = LayoutTransition(fromScene)
    }
    LaunchedEffect(layoutTransitionState.value) {
        if (layoutTransitionState.value == null) return@LaunchedEffect
        runCatching {
            layoutFraction.snapTo(0f)
            FrameRateManager.gated {
                layoutFraction.animateTo(
                    1f,
                    glassSpring(GlassSpringKind.LAYOUT_SHIFT)
                )
            }
        }
        layoutTransitionState.value = null
    }

    // 缩放/平移只在绘制期与手势回调中读写，不进组合期 -> 手势不触发重组
    val scaleState = remember { mutableFloatStateOf(1f) }
    val panState = remember { mutableStateOf(Offset.Zero) }
    // 相机变换上报（工具箱拖放落点换算用）；snapshotFlow 只在值变化时发，
    // 调用方写入非组合读取的持有者，平移/缩放不因此整页重组。
    val latestOnCameraTransform by rememberUpdatedState(onCameraTransformChanged)
    LaunchedEffect(scaleState, panState) {
        snapshotFlow { scaleState.value to panState.value }.collect { (s, p) ->
            latestOnCameraTransform?.invoke(s, p)
        }
    }

    // ---- 电流时钟（保留 V4 性能成果：单时钟、帧时间自适应粒子档位） ----
    val phaseAnim = remember { Animatable(0f) }
    val externalPhaseState = rememberUpdatedState(animationPhase)
    val speedSafe = animationSpeed.let { if (it.isFinite()) it.coerceIn(0.1f, 4f) else 1f }
    val useInternalClock = animationPhase == null
    val pulseNeeded = pendingTerminal != null || wiringMode
    // 用电器功率状态平滑收敛尾巴（子任务 J）：关开关/停拖变阻器后电流可能
    // 已归零（hasCurrent=false 时钟本会停），但亮度/转速平滑还没到达目标；
    // 只要有元件平滑未收敛就多跑 300ms 帧（>3τ+吸附阈），保证低帧率档下
    // 松手后必达目标、不停留在旧亮度。目标值本身取最新 solution 即时更新，
    // 这里只保画面过渡的帧供给，不延迟读数。
    var powerSettling by remember { mutableStateOf(false) }
    LaunchedEffect(solution, safeComponents) {
        val unsettled = safeComponents.any { c ->
            val target = powerVisual(c, solution?.results?.get(c.id)) ?: return@any false
            val anim = cache.applianceAnims[c.id] ?: return@any false
            // 短路时绘制目标为 0（熄灭），收敛判定与绘制口径一致
            val goal = if (solution?.fault == CircuitFault.SHORT_CIRCUIT) {
                0f
            } else target.level
            abs(anim.level - goal) >= PowerVocab.SMOOTH_SNAP_EPS
        }
        if (unsettled) {
            powerSettling = true
            delay(300)
            powerSettling = false
        } else {
            // 已收敛及时复位，避免上一次尾巴被取消后时钟常跑
            powerSettling = false
        }
    }
    LaunchedEffect(
        animationEnabled, animationRunning, speedSafe, hasCurrent,
        useInternalClock, pulseNeeded, powerSettling
    ) {
        if (!useInternalClock || !animationEnabled || !animationRunning ||
            (!hasCurrent && !pulseNeeded && !powerSettling)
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
                        1f, glassSpring(GlassSpringKind.SELECT_PULSE)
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
    // deletingAlpha 只在 Canvas 绘制期读（见下方 delAlpha）：此前
    // 组合期读 Animatable.value，删除淡出 220ms 内逐帧重组整个
    // CircuitCanvas（手势层/标签计划/场景 remember 全走一遍）。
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
    // 元件拖动视觉状态（只在绘制期读）：拖动中不回写坐标、不重建 scene，
    // 动态层按 deltaBasePx 平移被拖元件与相连导线，静态层排除该元件；
    // 触摸位置更新直达绘制失效，不经帧率门（粒子时钟才过门），跟手不被节流。
    val componentDragState = remember { mutableStateOf<ComponentDragVisual?>(null) }
    // 放置预览标记（按下/拖动中的手指屏幕位置，只在绘制期读）
    val placementMarkerState = remember { mutableStateOf<Offset?>(null) }
    // V16 串入导线候选（拖动/放置/工具箱拖入共用，只在绘制期读高亮）
    val insertCandidateState = remember { mutableStateOf<InsertCandidate?>(null) }
    val hapticFeedback = LocalHapticFeedback.current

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
        val bounds = contentBounds(s).inflated(14f)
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

    // ---- 初始/内容变化自动适应：识别结果一出来就铺满可用区，不挤中央一小团。
    // 以元件 id 集合为签名：同一电路改数值/开关不重跳缩放，新识别结果才重适应。
    val contentSignature = remember(safeComponents) {
        safeComponents.joinToString(",") { it.id }
    }
    var lastAutoFitSignature by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(autoFitOnContentChange, contentSignature, canvasSize, scene) {
        if (!autoFitOnContentChange) return@LaunchedEffect
        if (contentSignature == lastAutoFitSignature) return@LaunchedEffect
        val s = scene ?: return@LaunchedEffect
        val size = canvasSizeState.value
        if (size.width <= 0 || size.height <= 0 || s.components.isEmpty()) {
            return@LaunchedEffect
        }
        lastAutoFitSignature = contentSignature
        val bounds = contentBounds(s).inflated(14f)
        if (bounds.width <= 0f || bounds.height <= 0f) return@LaunchedEffect
        val vpW = size.width / latestDensity
        val vpH = size.height / latestDensity
        val targetScale = min(vpW / bounds.width, vpH / bounds.height)
            .let { if (it.isFinite()) it.coerceIn(MIN_SCALE, MAX_SCALE) else 1f }
        val center = Offset(size.width / 2f, size.height / 2f)
        val baseCenter = Offset(
            bounds.center.x * latestDensity, bounds.center.y * latestDensity
        )
        // 直接落位（首帧即铺满，不播缩放动画让用户先看一团再放大）
        scaleState.value = targetScale
        panState.value = clampPan(
            -(baseCenter - center) * targetScale, size.width, size.height
        )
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
    val latestWiringMode by rememberUpdatedState(wiringMode)
    val latestPendingTerminal by rememberUpdatedState(pendingTerminal)
    val latestOnInsertIntoWire by rememberUpdatedState(onInsertIntoWire)
    val latestOnPlacementInsert by rememberUpdatedState(onPlacementInsertIntoWire)
    val latestInsertEligible by rememberUpdatedState(insertPreviewEligible)
    val latestOnExternalCandidate by rememberUpdatedState(onExternalInsertCandidate)
    val latestConnectedKeys by rememberUpdatedState(connectedKeys)

    /**
     * V16 串入候选更新：候选导线变化（进入范围/换一根）时振动一次，
     * 同一根内移动只更新吸附点不重复震；离开范围清候选。
     */
    fun updateInsertCandidate(next: InsertCandidate?) {
        val prev = insertCandidateState.value
        insertCandidateState.value = next
        if (next != null && prev?.wireId != next.wireId) {
            runCatching {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }

    /**
     * 找中心屏幕点 [center] 约 24dp 内最近的导线（小确定范围，屏幕距离
     * 不随缩放变化手感）；[a]/[b] 为元件左右端屏幕点，按就近决定左右
     * 是否对调；[excludeCompId] 的相连导线不候选。无候选返回 null。
     */
    fun findInsertCandidate(
        center: Offset, a: Offset, b: Offset,
        excludeCompId: String?, canvasW: Int, canvasH: Int
    ): InsertCandidate? {
        val rs = latestRender ?: return null
        if (canvasW <= 0 || canvasH <= 0) return null
        if (!center.x.isFinite() || !center.y.isFinite()) return null
        val scale = scaleState.value
        if (!scale.isFinite() || scale <= 0f) return null
        val canvasCenter = Offset(canvasW / 2f, canvasH / 2f)
        fun toScreen(base: Offset): Offset =
            canvasCenter + (base - canvasCenter) * scale + panState.value
        var best: InsertCandidate? = null
        var bestDist = InsertSnapRadiusDp * densityValue
        for (w in rs.wires) {
            if (w.deleting) continue
            if (excludeCompId != null &&
                (w.fromComponentId == excludeCompId || w.toComponentId == excludeCompId)
            ) continue
            val fromComp = rs.comps.firstOrNull { it.comp.id == w.fromComponentId }
                ?: continue
            val toComp = rs.comps.firstOrNull { it.comp.id == w.toComponentId }
                ?: continue
            for (i in 0 until w.pointsBase.size / 2 - 1) {
                val p1 = toScreen(Offset(w.pointsBase[i * 2], w.pointsBase[i * 2 + 1]))
                val p2 = toScreen(
                    Offset(w.pointsBase[i * 2 + 2], w.pointsBase[i * 2 + 3])
                )
                val ab = p2 - p1
                val len2 = ab.x * ab.x + ab.y * ab.y
                val t = if (len2 > 0f) {
                    (((center - p1).x * ab.x + (center - p1).y * ab.y) / len2)
                        .coerceIn(0f, 1f)
                } else 0f
                val closest = p1 + ab * t
                val d = (center - closest).getDistance()
                if (d <= bestDist) {
                    val fromTerm = toScreen(fromComp.terminalBase(w.fromTerminalIndex))
                    val toTerm = toScreen(toComp.terminalBase(w.toTerminalIndex))
                    val straight = (fromTerm - a).getDistance() +
                        (toTerm - b).getDistance()
                    val flipped = (fromTerm - b).getDistance() +
                        (toTerm - a).getDistance()
                    bestDist = d
                    best = InsertCandidate(w.id, flipped < straight, closest)
                }
            }
        }
        return best
    }

    // 工具箱拖入预览：手指点变化即重算候选（高亮+振动），并报给调用方
    // 供松手放置串入；点为 null（拖动结束/取消）清候选。
    LaunchedEffect(
        externalInsertPointState, externalInsertPoint, insertPreviewEligible
    ) {
        fun handleExternalPoint(point: Offset?) {
            val candidate = if (point != null && insertPreviewEligible &&
                latestOnExternalCandidate != null
            ) {
                val halfLeadPx = 36f * densityValue * scaleState.value
                findInsertCandidate(
                    center = point,
                    a = point - Offset(halfLeadPx, 0f),
                    b = point + Offset(halfLeadPx, 0f),
                    excludeCompId = null,
                    canvasW = canvasSizeState.value.width,
                    canvasH = canvasSizeState.value.height
                )
            } else {
                null
            }
            updateInsertCandidate(candidate)
            latestOnExternalCandidate?.invoke(
                candidate?.wireId, candidate?.flip ?: false
            )
        }
        val pointState = externalInsertPointState
        if (pointState != null) {
            snapshotFlow { pointState.value }.collect { handleExternalPoint(it) }
        } else {
            handleExternalPoint(externalInsertPoint)
        }
    }

    val shape = RoundedCornerShape(Tokens.Radius.lg) // FlClash 外层容器 28dp
    var canvasModifier = modifier
        .onSizeChanged { canvasSizeState.value = it }
        .fillMaxWidth()
        .height(heightDp.coerceIn(220f, 720f).dp)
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
            /** 最近端子及屏幕距离 px（无回调时不命中，距离裁决在 resolveGestureTarget）。 */
            fun nearestTerminal(point: Offset): Pair<Pair<String, Int>, Float>? {
                if (latestOnTerminalClick == null &&
                    latestOnTerminalDragConnect == null
                ) return null
                val rs = latestRender ?: return null
                var best: Pair<String, Int>? = null
                var bestDist = Float.MAX_VALUE
                for (rc in rs.comps) {
                    for (idx in rc.terminalIndices()) {
                        val p = toScreen(rc.terminalBase(idx))
                        val d = (point - p).getDistance()
                        if (d < bestDist) { bestDist = d; best = rc.comp.id to idx }
                    }
                }
                return best?.let { it to bestDist }
            }
            /** 拖拽连线吸附：24dp 内最近的端子（排除起点端子本身）。 */
            fun snapTerminal(
                point: Offset, exclude: Pair<String, Int>
            ): Pair<String, Int>? {
                val rs = latestRender ?: return null
                var best: Pair<String, Int>? = null
                var bestDist = snapPx
                for (rc in rs.comps) {
                    for (idx in rc.terminalIndices()) {
                        if (rc.comp.id == exclude.first && idx == exclude.second) continue
                        val p = toScreen(rc.terminalBase(idx))
                        val d = (point - p).getDistance()
                        if (d <= bestDist) { bestDist = d; best = rc.comp.id to idx }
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
                    (axis * along + perp * 32.dp.toPx()) * scaleState.value
            }
            /** 最近滑片柄及屏幕距离 px。 */
            fun nearestSlider(point: Offset): Pair<String, Float>? {
                if (latestOnRheostatDrag == null) return null
                val rs = latestRender ?: return null
                var best: String? = null
                var bestDist = Float.MAX_VALUE
                for (rc in rs.comps.asReversed()) {
                    if (rc.comp.type != ComponentType.RHEOSTAT) continue
                    val d = (point - sliderThumb(rc)).getDistance()
                    if (d < bestDist) { bestDist = d; best = rc.comp.id }
                }
                return best?.let { it to bestDist }
            }
            /**
             * 元件命中：返回 id to 是否在本体（scene 矩形，与绘制同源）内。
             * 先找本体命中（上层优先），再找外扩区命中；外扩只补足 44dp
             * 最小触控边长（[CanvasCoordinates.hitInflatePx]），不随缩放放大抢邻居。
             */
            fun hitComponent(point: Offset): Pair<String, Boolean>? {
                val rs = latestRender ?: return null
                var inflatedHit: String? = null
                for (rc in rs.comps.asReversed()) {
                    val tl = toScreen(Offset(rc.rectBase.left, rc.rectBase.top))
                    val br = toScreen(Offset(rc.rectBase.right, rc.rectBase.bottom))
                    val left = minOf(tl.x, br.x); val right = maxOf(tl.x, br.x)
                    val top = minOf(tl.y, br.y); val bottom = maxOf(tl.y, br.y)
                    if (point.x in left..right && point.y in top..bottom) {
                        return rc.comp.id to true
                    }
                    if (inflatedHit == null) {
                        val inflateX = CanvasCoordinates.hitInflatePx(right - left, density)
                        val inflateY = CanvasCoordinates.hitInflatePx(bottom - top, density)
                        if (point.x >= left - inflateX && point.x <= right + inflateX &&
                            point.y >= top - inflateY && point.y <= bottom + inflateY
                        ) inflatedHit = rc.comp.id
                    }
                }
                return inflatedHit?.let { it to false }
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

            /** V16 放置预览候选：手指点即新元件中心，左右端按横向引线估。 */
            fun updatePlacementCandidate(point: Offset) {
                if (!latestInsertEligible || latestOnPlacementInsert == null) {
                    updateInsertCandidate(null)
                    return
                }
                val halfLeadPx = 36.dp.toPx() * scaleState.value
                updateInsertCandidate(
                    findInsertCandidate(
                        center = point,
                        a = point - Offset(halfLeadPx, 0f),
                        b = point + Offset(halfLeadPx, 0f),
                        excludeCompId = null,
                        canvasW = size.width, canvasH = size.height
                    )
                )
            }

            /**
             * V16 已有元件拖动候选：仅未接线的两端元件（已接线不乱改
             * 拓扑、单刀双掷无左右端），中心为跟手视觉中心。
             */
            fun updateComponentCandidate(id: String, deltaBase: Offset) {
                val rc = latestRender?.comps?.firstOrNull { it.comp.id == id }
                val eligible = latestOnInsertIntoWire != null && rc != null &&
                    rc.comp.type != ComponentType.SPDT_SWITCH &&
                    latestConnectedKeys.none { it.startsWith("$id#") }
                if (!eligible || rc == null) {
                    updateInsertCandidate(null)
                    return
                }
                updateInsertCandidate(
                    findInsertCandidate(
                        center = toScreen(rc.centerBase + deltaBase),
                        a = toScreen(rc.aBase + deltaBase),
                        b = toScreen(rc.bBase + deltaBase),
                        excludeCompId = id,
                        canvasW = size.width, canvasH = size.height
                    )
                )
            }

            awaitPointerEventScope {
                var downPos: Offset? = null
                var lastPos = Offset.Zero
                // 手势归属在按下时由 CanvasCoordinates.resolveGestureTarget
                // 一次裁决、全程不变：本体拖动不被端子/滑片/平移中途抢走，
                // 也不会因重组/pointerInput 重启丢失（key 恒为 Unit）。
                var target: GestureTarget? = null
                var hitId: String? = null
                var hitTerm: Pair<String, Int>? = null
                var hitWireId: String? = null
                var sliderId: String? = null
                var wireDragFrom: Pair<String, Int>? = null
                var dragStartBase: Offset? = null
                var lastSliderValue = Double.NaN
                var moved = false
                var ignoreUntilAllUp = false
                var prevCentroid: Offset? = null
                var prevDistance = 0f
                var lastTapAt = 0L
                var lastTapPos = Offset.Zero

                fun resetGesture() {
                    downPos = null; target = null; hitId = null; hitTerm = null
                    hitWireId = null; sliderId = null; wireDragFrom = null
                    dragStartBase = null; moved = false
                    lastSliderValue = Double.NaN
                    wireDragState.value = null; sliderDragState.value = null
                    componentDragState.value = null; placementMarkerState.value = null
                    insertCandidateState.value = null
                }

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
                            // 双指接管：取消进行中的单指拖动/放置（不回写），
                            // 且剩余单指抬起前不重新命中，避免松开一指后跳拖。
                            resetGesture()
                            ignoreUntilAllUp = true
                            pressed.forEach { it.consume() }
                        }
                        pressed.size == 1 -> {
                            prevCentroid = null; prevDistance = 0f
                            val change = pressed[0]
                            if (ignoreUntilAllUp) {
                                lastPos = change.position
                                change.consume()
                                continue
                            }
                            if (downPos == null) {
                                downPos = change.position
                                lastPos = change.position
                                moved = false
                                val term = nearestTerminal(change.position)
                                val slider = nearestSlider(change.position)
                                val comp = hitComponent(change.position)
                                val wire = hitWire(change.position)
                                target = CanvasCoordinates.resolveGestureTarget(
                                    placementActive = latestPlacement &&
                                        latestOnCanvasTapAt != null,
                                    wiringOrPending = latestWiringMode ||
                                        latestPendingTerminal != null,
                                    insideComponentBody = comp?.second == true,
                                    terminalDistanceDp = term?.let { it.second / density }
                                        ?: -1f,
                                    sliderDistanceDp = slider?.let { it.second / density }
                                        ?: -1f,
                                    componentHit = comp != null,
                                    wireHit = wire != null,
                                    terminalRadiusDp = terminalHitPx / density,
                                    sliderRadiusDp = sliderHitPx / density
                                )
                                hitTerm = term?.first
                                sliderId = slider?.first
                                hitId = comp?.first
                                hitWireId = wire
                                dragStartBase = hitId?.let { id ->
                                    latestRender?.comps?.firstOrNull { it.comp.id == id }
                                        ?.centerBase
                                }
                                if (target == GestureTarget.PLACEMENT) {
                                    placementMarkerState.value = change.position
                                    updatePlacementCandidate(change.position)
                                }
                            } else {
                                val delta = change.position - lastPos
                                lastPos = change.position
                                // 元件拖动用半个 touchSlop 激活：跟手更早，
                                // 轻微抖动的点选仍判点击（松手吸附回原格）。
                                val slop = if (target == GestureTarget.COMPONENT) {
                                    viewConfiguration.touchSlop * 0.5f
                                } else {
                                    viewConfiguration.touchSlop
                                }
                                if ((change.position - downPos!!).getDistance() > slop) {
                                    moved = true
                                }
                                val scale = scaleState.value
                                when (target) {
                                    GestureTarget.PLACEMENT -> {
                                        placementMarkerState.value = change.position
                                        updatePlacementCandidate(change.position)
                                    }
                                    GestureTarget.TERMINAL -> if (moved) {
                                        if (hitTerm != null &&
                                            latestOnTerminalDragConnect != null
                                        ) {
                                            wireDragFrom = hitTerm
                                            val snap = snapTerminal(
                                                change.position, hitTerm!!
                                            )
                                            wireDragState.value = WireDragState(
                                                fromId = hitTerm!!.first,
                                                fromIndex = hitTerm!!.second,
                                                current = change.position,
                                                snapId = snap?.first,
                                                snapIndex = snap?.second ?: 0
                                            )
                                        } else if (delta.x.isFinite() && delta.y.isFinite()) {
                                            panState.value = clampPan(
                                                panState.value + delta, size.width, size.height
                                            )
                                        }
                                    }
                                    GestureTarget.SLIDER -> if (moved && sliderId != null) {
                                        sliderDragState.value = sliderId
                                        sliderPositionAt(sliderId!!, change.position)?.let { v ->
                                            // 值变化足够大才回写，避免逐像素全场景重算
                                            if (lastSliderValue.isNaN() ||
                                                abs(v - lastSliderValue) >= 0.002
                                            ) {
                                                lastSliderValue = v
                                                runCatching {
                                                    latestOnRheostatDrag?.invoke(sliderId!!, v)
                                                }
                                            }
                                        }
                                    }
                                    GestureTarget.COMPONENT -> if (moved) {
                                        if (hitId != null &&
                                            latestOnComponentDrag != null &&
                                            scale.isFinite() && scale > 0f
                                        ) {
                                            // 只更新绘制期视觉状态：不回写坐标、
                                            // 不重建 scene/整页，位置直达下一帧绘制
                                            // （不经帧率门），松手才吸附回写一次。
                                            val deltaBase =
                                                (change.position - downPos!!) / scale
                                            if (deltaBase.x.isFinite() &&
                                                deltaBase.y.isFinite()
                                            ) {
                                                componentDragState.value =
                                                    ComponentDragVisual(hitId!!, deltaBase)
                                                updateComponentCandidate(
                                                    hitId!!, deltaBase
                                                )
                                            }
                                        } else if (delta.x.isFinite() && delta.y.isFinite()) {
                                            panState.value = clampPan(
                                                panState.value + delta, size.width, size.height
                                            )
                                        }
                                    }
                                    else -> if (moved &&
                                        delta.x.isFinite() && delta.y.isFinite()
                                    ) {
                                        // 空白/导线处拖动 = 画布平移（元件上拖元件）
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
                            if (ignoreUntilAllUp) {
                                ignoreUntilAllUp = false
                                resetGesture()
                                continue
                            }
                            val down = downPos
                            val upPos = event.changes.firstOrNull()?.position ?: lastPos
                            if (down != null) {
                                runCatching {
                                    when (target) {
                                        GestureTarget.PLACEMENT -> {
                                            // 落点 = 松手手指位置经相机逆变换的
                                            // 世界坐标，元件中心对准手指；
                                            // 网格吸附在 Lab 层按 24dp 世界网格做。
                                            val marginPx = 44.dp.toPx()
                                            if (size.width > 0 && size.height > 0 &&
                                                upPos.x >= -marginPx &&
                                                upPos.x <= size.width + marginPx &&
                                                upPos.y >= -marginPx &&
                                                upPos.y <= size.height + marginPx
                                            ) {
                                                val normalized =
                                                    CanvasCoordinates.screenToNormalized(
                                                        CanvasVec(upPos.x, upPos.y),
                                                        size.width.toFloat(),
                                                        size.height.toFloat(),
                                                        scaleState.value,
                                                        CanvasVec(
                                                            panState.value.x,
                                                            panState.value.y
                                                        )
                                                    )
                                                val dropPos = Offset(
                                                    normalized.x.coerceIn(0f, 1f),
                                                    normalized.y.coerceIn(0f, 1f)
                                                )
                                                val candidate =
                                                    insertCandidateState.value
                                                if (candidate != null &&
                                                    latestOnPlacementInsert != null
                                                ) {
                                                    // 落在导线小范围内：放置并串入
                                                    latestOnPlacementInsert?.invoke(
                                                        candidate.wireId,
                                                        candidate.flip, dropPos
                                                    )
                                                } else {
                                                    latestOnCanvasTapAt?.invoke(dropPos)
                                                }
                                            }
                                        }
                                        GestureTarget.TERMINAL -> {
                                            if (moved && wireDragFrom != null) {
                                                val drag = wireDragState.value
                                                val from = wireDragFrom!!
                                                if (drag?.snapId != null) {
                                                    latestOnTerminalDragConnect?.invoke(
                                                        from.first, from.second,
                                                        drag.snapId, drag.snapIndex
                                                    )
                                                }
                                            } else if (!moved && hitTerm != null) {
                                                latestOnTerminalClick?.invoke(
                                                    hitTerm!!.first, hitTerm!!.second
                                                )
                                            }
                                        }
                                        GestureTarget.SLIDER -> {
                                            if (moved && sliderId != null) {
                                                sliderPositionAt(sliderId!!, upPos)?.let { v ->
                                                    latestOnRheostatDrag?.invoke(sliderId!!, v)
                                                }
                                                latestOnComponentDragEnd?.invoke(sliderId!!)
                                            } else if (!moved && sliderId != null) {
                                                latestOnComponentClick?.invoke(sliderId!!)
                                            }
                                        }
                                        GestureTarget.COMPONENT -> {
                                            val visual = componentDragState.value
                                            if (moved && hitId != null && visual != null &&
                                                dragStartBase != null &&
                                                size.width > 0 && size.height > 0
                                            ) {
                                                // 松手位置即最终位置：严格等于
                                                // 手指拖动终点，只夹回视口防出界，
                                                // 禁止吸附/自动排布改位（V15）。
                                                val rc = latestRender?.comps
                                                    ?.firstOrNull { it.comp.id == hitId }
                                                val vpWdp = size.width / density
                                                val vpHdp = size.height / density
                                                val centerBase = CanvasCoordinates
                                                    .dragCenterBasePx(
                                                        CanvasVec(
                                                            dragStartBase!!.x,
                                                            dragStartBase!!.y
                                                        ),
                                                        CanvasVec(down.x, down.y),
                                                        CanvasVec(upPos.x, upPos.y),
                                                        scaleState.value
                                                    )
                                                var world = CanvasVec(
                                                    centerBase.x / density,
                                                    centerBase.y / density
                                                )
                                                val halfW = (rc?.rectBase?.width ?: 0f) /
                                                    density / 2f
                                                val halfH = (rc?.rectBase?.height ?: 0f) /
                                                    density / 2f
                                                world = CanvasVec(
                                                    if (halfW * 2f < vpWdp) {
                                                        world.x.coerceIn(halfW, vpWdp - halfW)
                                                    } else vpWdp / 2f,
                                                    if (halfH * 2f < vpHdp) {
                                                        world.y.coerceIn(halfH, vpHdp - halfH)
                                                    } else vpHdp / 2f
                                                )
                                                val finalNormalized = Offset(
                                                    (world.x / vpWdp).coerceIn(0f, 1f),
                                                    (world.y / vpHdp).coerceIn(0f, 1f)
                                                )
                                                val startNormalized = Offset(
                                                    dragStartBase!!.x / size.width,
                                                    dragStartBase!!.y / size.height
                                                )
                                                if (abs(finalNormalized.x - startNormalized.x) >
                                                    0.001f ||
                                                    abs(finalNormalized.y - startNormalized.y) >
                                                    0.001f
                                                ) {
                                                    latestOnComponentDrag?.invoke(
                                                        hitId!!, finalNormalized
                                                    )
                                                }
                                                // V16：松手时中心在导线小范围内
                                                // 则串入该导线（与移动同一手势、
                                                // 同一撤销步）；范围外严格落点。
                                                insertCandidateState.value?.let { cand ->
                                                    latestOnInsertIntoWire?.invoke(
                                                        hitId!!, cand.wireId, cand.flip
                                                    )
                                                }
                                                latestOnComponentDragEnd?.invoke(hitId!!)
                                            } else if (!moved && hitId != null) {
                                                latestOnComponentClick?.invoke(hitId!!)
                                            }
                                        }
                                        GestureTarget.WIRE -> {
                                            if (!moved && hitWireId != null) {
                                                latestOnWireClick?.invoke(hitWireId!!)
                                            }
                                        }
                                        else -> {
                                            if (!moved) {
                                                val now = System.currentTimeMillis()
                                                if (now - lastTapAt < 320L &&
                                                    (down - lastTapPos).getDistance() <
                                                    48.dp.toPx()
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
                            }
                            resetGesture()
                        }
                    }
                }
            }
        }

    }

    val banner = remember(solution, safeComponents.isEmpty(), showStatusOverlays) {
        if (!showStatusOverlays) return@remember null
        when (solution?.fault) {
            // 只报真故障：搭建中必然的未闭合/无电源不提示（一步步放元件本就如此）
            CircuitFault.SHORT_CIRCUIT -> "短路了：电流太大。断开开关，检查导线" to LabColors.Danger
            else -> null
        }
    }

    Canvas(canvasModifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        // 排版过渡中：绘制期按 fraction 插值场景再像素化（只失效绘制，
        // 不重组）；命中测试仍用终点 renderScene，过渡约 500ms 内
        // 点选按终点位置裁决。过渡结束 fraction=1 直接用缓存 renderScene。
        val transition = layoutTransitionState.value
        val transitionT = layoutFraction.value
        val rs = if (transition != null && transitionT < 1f && scene != null) {
            buildRenderScene(
                transition.interpolate(scene, transitionT),
                safeComponents, solution, connectedKeys, pendingTerminal,
                highlightedIds, deletingIds, deletingWireIds,
                labelPlan.valueLineIndex, densityValue
            )
        } else {
            renderScene ?: return@Canvas
        }
        // 以下状态只在绘制期读取：变化只失效绘制，不触发组合期重组
        val scale = scaleState.value
        val pan = panState.value
        val phase = (externalPhaseState.value?.let { it * 1.6f } ?: phaseAnim.value)
            .let { if (it.isFinite()) it.mod(600f) else 0f }
        val wireDrag = wireDragState.value
        // 拖动视觉/放置标记只在绘制期读：触摸更新只失效绘制、不重组，
        // 且不经帧率门（帧门只管粒子/动画时钟），跟手直达下一 vsync。
        val compDrag = componentDragState.value
        val placementMarker = placementMarkerState.value
        val changedA = changedAlpha.value
        val pulse = selectPulse.value
        val grow = wireGrow.value
        val delAlpha = deletingAlphaAnim.value
        val camera = Camera(scale, pan, Offset(size.width / 2f, size.height / 2f))

        // 静态层输入指纹：任一变化才重绘静态层；相位/粒子档位不在内
        // （动态层）。字段逐个比对（此前每帧 listOf+装箱建指纹表，
        // 粒子动画期每帧一份垃圾）；被拖元件 id 进指纹：拖动开始/
        // 结束各使静态层重建一次（排除/恢复），拖动中 id 不变、
        // delta 不进指纹，静态 Bitmap 全程复用。
        val pulseQ = (pulse * 200f).roundToInt()
        val growQ = (grow * 100f).roundToInt()
        val delQ = (delAlpha * 50f).roundToInt()
        val pxW = size.width.roundToInt().coerceAtLeast(1)
        val pxH = size.height.roundToInt().coerceAtLeast(1)
        val canCache = pxW.toLong() * pxH <= 8_000_000L
        if (!cache.staticKeyMatches(
                rs, size.width, size.height, density, fontScale,
                showGrid, wiringMode, placementActive, terminalClickable,
                banner, scale, pan, pulseQ, growQ, newestWireId, delQ,
                compDrag?.id
            )
        ) {
            cache.storeStaticKey(
                rs, size.width, size.height, density, fontScale,
                showGrid, wiringMode, placementActive, terminalClickable,
                banner, scale, pan, pulseQ, growQ, newestWireId, delQ,
                compDrag?.id
            )
            cache.bitmapValid = false
            val now = System.nanoTime()
            cache.rebuildStreak =
                if (now - cache.lastRebuildNanos < 34_000_000L) cache.rebuildStreak + 1 else 0
            cache.lastRebuildNanos = now
        }
        // 静态层：优先贴离屏 Bitmap；连续拖动/缩放期间直绘，停稳后补缓存
        val settled = System.nanoTime() - cache.lastRebuildNanos > 120_000_000L
        if (canCache && !cache.bitmapValid &&
            (cache.rebuildStreak < 2 || settled || compDrag != null)
        ) {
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
                        textMeasurer, cache, showPlacementPill = showStatusOverlays,
                        excludeCompId = compDrag?.id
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
                textMeasurer, cache, showPlacementPill = showStatusOverlays,
                excludeCompId = compDrag?.id
            )
        }

        // 动态层：电流粒子 + 待连脉冲 + 橡皮筋 + 变化高亮（每帧增量，零分配）
        drawDynamicScene(
            rs, camera, phase, animationEnabled, cache,
            // 用电器功率状态：动画关/暂停时强度直接吸附最新目标（状态即时），
            // 动画开时平滑过渡（子任务 J）
            powerAnimRunning = animationEnabled && animationRunning,
            deletingAlpha = delAlpha,
            selectPulse = pulse,
            wireDrag = wireDrag,
            changedId = changedComponentId,
            changedAlpha = changedA,
            sliderDragId = sliderDragState.value,
            textMeasurer = textMeasurer,
            compDrag = compDrag,
            placementMarker = placementMarker,
            terminalClickable = terminalClickable,
            insertCandidate = insertCandidateState.value
        )
    }
}

/**
 * 排版切换过渡：起点场景（终点为当前场景，绘制期插值）。
 * 查找表与导线沿线权重在过渡开始/终点场景换新时算一次缓存：
 * 此前每帧 interpolateScene 重建三张 associateBy 表、每根导线
 * 重算累计长度数组、且 to.component() 逐导线线性扫描，
 * 500ms 过渡期逐帧 O(元件×导线) + 大量短命分配。
 */
private class LayoutTransition(val from: CircuitScene) {
    private val fromById: Map<String, SceneComponent> =
        from.components.associateBy { it.id }
    private val fromLabelById: Map<String, SceneLabel> =
        from.labels.associateBy { it.componentId }
    private var planTo: CircuitScene? = null
    private var toById: Map<String, SceneComponent> = emptyMap()
    private var wireWeights: Map<String, FloatArray> = emptyMap()
    private var boundsUnion: SceneRect = from.bounds

    fun interpolate(to: CircuitScene, t: Float): CircuitScene {
        if (planTo !== to) {
            planTo = to
            toById = to.components.associateBy { it.id }
            boundsUnion = to.bounds.union(from.bounds)
            val weights = HashMap<String, FloatArray>(to.wires.size)
            for (w in to.wires) {
                if (w.points.size < 2) continue
                val cum = FloatArray(w.points.size)
                var total = 0f
                for (i in 1 until w.points.size) {
                    val dx = w.points[i].x - w.points[i - 1].x
                    val dy = w.points[i].y - w.points[i - 1].y
                    total += sqrt(dx * dx + dy * dy)
                    cum[i] = total
                }
                if (total > 0f) {
                    for (i in cum.indices) cum[i] /= total
                }
                weights[w.id] = cum
            }
            wireWeights = weights
        }
        fun lerp(a: Float, b: Float): Float = a + (b - a) * t
        fun lerpPoint(a: ScenePoint, b: ScenePoint): ScenePoint =
            ScenePoint(lerp(a.x, b.x), lerp(a.y, b.y))
        val comps = to.components.map { c ->
            val old = fromById[c.id] ?: return@map c
            val center = lerpPoint(old.center, c.center)
            val w = lerp(old.rect.width, c.rect.width)
            val h = lerp(old.rect.height, c.rect.height)
            c.copy(
                rect = SceneRect(center.x - w / 2f, center.y - h / 2f, w, h),
                orientation = if (t < 0.5f) old.orientation else c.orientation,
                terminalA = lerpPoint(old.terminalA, c.terminalA),
                terminalB = lerpPoint(old.terminalB, c.terminalB),
                terminalC = if (old.terminalC != null && c.terminalC != null) {
                    lerpPoint(old.terminalC, c.terminalC)
                } else {
                    c.terminalC
                }
            )
        }
        val compById = comps.associateBy { it.id }
        // 每条导线两端位移（插值端子 - 终点端子），内部点按沿线权重混合
        val wires = to.wires.map { w ->
            val fromComp = compById[w.fromComponentId]
            val toComp = compById[w.toComponentId]
            val targetFrom = toById[w.fromComponentId]
            val targetTo = toById[w.toComponentId]
            if (fromComp == null || toComp == null || targetFrom == null ||
                targetTo == null || w.points.size < 2
            ) {
                return@map w
            }
            val offStart = fromComp.terminal(w.fromTerminalIndex) -
                targetFrom.terminal(w.fromTerminalIndex)
            val offEnd = toComp.terminal(w.toTerminalIndex) -
                targetTo.terminal(w.toTerminalIndex)
            val avg = ScenePoint(
                (offStart.x + offEnd.x) / 2f, (offStart.y + offEnd.y) / 2f
            )
            val weights = wireWeights[w.id]
            val points = w.points.mapIndexed { i, p ->
                val weight = weights?.getOrElse(i) { 0f } ?: 0f
                ScenePoint(
                    p.x + offStart.x + (offEnd.x - offStart.x) * weight,
                    p.y + offStart.y + (offEnd.y - offStart.y) * weight
                )
            }
            w.copy(
                points = points,
                crossings = if (w.crossings.isEmpty()) {
                    w.crossings
                } else {
                    w.crossings.map { arc ->
                        arc.copy(point = arc.point + avg)
                    }
                }
            )
        }
        val labels = to.labels.map { label ->
            val old = fromLabelById[label.componentId] ?: return@map label
            val center = lerpPoint(old.rect.center, label.rect.center)
            val dx = center.x - label.rect.center.x
            val dy = center.y - label.rect.center.y
            label.copy(
                rect = SceneRect(
                    label.rect.left + dx, label.rect.top + dy,
                    label.rect.width, label.rect.height
                ),
                anchorPoint = ScenePoint(
                    label.anchorPoint.x + dx, label.anchorPoint.y + dy
                ),
                leaderStart = label.leaderStart?.let {
                    ScenePoint(it.x + dx, it.y + dy)
                },
                leaderEnd = label.leaderEnd?.let {
                    ScenePoint(it.x + dx, it.y + dy)
                }
            )
        }
        return to.copy(
            components = comps,
            wires = wires,
            labels = labels,
            junctions = emptyList(),
            bounds = boundsUnion
        )
    }
}

/**
 * 排版切换位置插值（纯几何）：元件中心/尺寸自 [from] 滑向 [to]
 * （[t] 可微过冲 >1，弹簧弹性即由此而来），朝向在中点翻转；
 * 导线首尾端点精确跟随元件端子，内部点按沿线累计长度权重在
 * 两端位移间平滑跟随（不重新布线，过渡中折线可短暂非正交）；
 * 标签随所属元件平移，跨线弧随所属导线平均位移，节点圆点过渡中
 * 省略（落位后恢复）。连接关系/电流/颜色角色原样保留。
 * 一次性调用（过渡中再切换取当前显示位置）走此入口；逐帧绘制
 * 走 [LayoutTransition.interpolate] 复用缓存计划。
 */
private fun interpolateScene(from: CircuitScene, to: CircuitScene, t: Float): CircuitScene =
    LayoutTransition(from).interpolate(to, t)

/** 画布显式导线（实验室传入，带 id 可点选/删除）；不传时按同节点端子自动连线。 */
data class CanvasWire(
    val id: String,
    val fromComponent: String,
    val fromTerminalA: Boolean,
    val toComponent: String,
    val toTerminalA: Boolean,
    /** 端子序号（0=A、1=B、2=C 单刀双掷）；布尔字段为兼容保留。 */
    val fromTerminalIndex: Int = if (fromTerminalA) 0 else 1,
    val toTerminalIndex: Int = if (toTerminalA) 0 else 1
) {
    val fromIndex: Int get() = fromTerminalIndex.coerceIn(0, 2)
    val toIndex: Int get() = toTerminalIndex.coerceIn(0, 2)
}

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
private const val MIN_SCALE = 0.35f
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
    val fromComponentId: String,
    val fromTerminalA: Boolean,
    val toComponentId: String,
    val toTerminalA: Boolean,
    val fromTerminalIndex: Int = if (fromTerminalA) 0 else 1,
    val toTerminalIndex: Int = if (toTerminalA) 0 else 1,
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
    /** C 端子基础像素（仅单刀双掷；其余为 null）。 */
    val cBase: Offset? = null,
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
    val pendingC: Boolean = false,
    val termAConnected: Boolean,
    val termBConnected: Boolean,
    val termCConnected: Boolean = false,
    val deleting: Boolean,
    val labelText: String?,
    val labelRectBase: Rect?,
    val labelValueLine: Int,
    val leaderStartBase: Offset?,
    val leaderEndBase: Offset?
) {
    /** 端子序号集合（单刀双掷含 C=2）。 */
    fun terminalIndices(): IntRange =
        if (comp.type == ComponentType.SPDT_SWITCH) 0..2 else 0..1

    /** 按序号取端子基础像素（C 不存在时回退 B）。 */
    fun terminalBase(index: Int): Offset = when (index) {
        0 -> aBase
        2 -> cBase ?: bBase
        else -> bBase
    }

    /** 拖动视觉平移副本：全部几何（中心/端子/矩形/标签/引线）同量平移。 */
    fun translated(deltaBasePx: Offset): RenderComp = RenderComp(
        comp = comp, orientation = orientation,
        centerBase = centerBase + deltaBasePx,
        aBase = aBase + deltaBasePx, bBase = bBase + deltaBasePx,
        cBase = cBase?.plus(deltaBasePx),
        rectBase = Rect(
            rectBase.left + deltaBasePx.x, rectBase.top + deltaBasePx.y,
            rectBase.right + deltaBasePx.x, rectBase.bottom + deltaBasePx.y
        ),
        energized = energized, connectedCount = connectedCount,
        resultPower = resultPower, currentFromAToB = currentFromAToB,
        isSelected = isSelected, isHighlighted = isHighlighted,
        uncertain = uncertain, pendingA = pendingA, pendingB = pendingB,
        pendingC = pendingC,
        termAConnected = termAConnected, termBConnected = termBConnected,
        termCConnected = termCConnected,
        deleting = deleting, labelText = labelText,
        labelRectBase = labelRectBase?.let {
            Rect(
                it.left + deltaBasePx.x, it.top + deltaBasePx.y,
                it.right + deltaBasePx.x, it.bottom + deltaBasePx.y
            )
        },
        labelValueLine = labelValueLine,
        leaderStartBase = leaderStartBase?.plus(deltaBasePx),
        leaderEndBase = leaderEndBase?.plus(deltaBasePx)
    )
}

/** 整幅渲染场景：scene 的像素化快照，静态层据此渲染进离屏 Bitmap。 */
private class RenderScene(
    val wires: List<RenderWire>,
    val crossings: List<Triple<Offset, Boolean, String>>, // 基础像素点/是否水平/所属导线 id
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
    // 静态层指纹字段（逐个比对，绘制帧零分配；rs 按引用判等，
    // 与旧 listOf 指纹的 RenderScene 引用相等语义一致）
    private var keyRs: RenderScene? = null
    private var keyW = 0f
    private var keyH = 0f
    private var keyDensity = 0f
    private var keyFontScale = 0f
    private var keyShowGrid = false
    private var keyWiring = false
    private var keyPlacement = false
    private var keyTerminalClickable = false
    private var keyBanner: Pair<String, Color>? = null
    private var keyScale = 0f
    private var keyPan = Offset.Zero
    private var keyPulseQ = 0
    private var keyGrowQ = 0
    private var keyNewestWireId: String? = null
    private var keyDelQ = 0
    private var keyExcludeId: String? = null
    private var keyStored = false

    fun staticKeyMatches(
        rs: RenderScene, w: Float, h: Float, density: Float, fontScale: Float,
        showGrid: Boolean, wiring: Boolean, placement: Boolean,
        terminalClickable: Boolean, banner: Pair<String, Color>?,
        scale: Float, pan: Offset, pulseQ: Int, growQ: Int,
        newestWireId: String?, delQ: Int, excludeId: String?
    ): Boolean = keyStored && keyRs === rs && keyW == w && keyH == h &&
        keyDensity == density && keyFontScale == fontScale &&
        keyShowGrid == showGrid && keyWiring == wiring &&
        keyPlacement == placement && keyTerminalClickable == terminalClickable &&
        keyBanner == banner && keyScale == scale && keyPan == pan &&
        keyPulseQ == pulseQ && keyGrowQ == growQ &&
        keyNewestWireId == newestWireId && keyDelQ == delQ &&
        keyExcludeId == excludeId

    fun storeStaticKey(
        rs: RenderScene, w: Float, h: Float, density: Float, fontScale: Float,
        showGrid: Boolean, wiring: Boolean, placement: Boolean,
        terminalClickable: Boolean, banner: Pair<String, Color>?,
        scale: Float, pan: Offset, pulseQ: Int, growQ: Int,
        newestWireId: String?, delQ: Int, excludeId: String?
    ) {
        keyRs = rs; keyW = w; keyH = h; keyDensity = density
        keyFontScale = fontScale; keyShowGrid = showGrid; keyWiring = wiring
        keyPlacement = placement; keyTerminalClickable = terminalClickable
        keyBanner = banner; keyScale = scale; keyPan = pan
        keyPulseQ = pulseQ; keyGrowQ = growQ; keyNewestWireId = newestWireId
        keyDelQ = delQ; keyExcludeId = excludeId; keyStored = true
    }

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

    /**
     * 用电器功率状态动画持有者（子任务 J，按元件 id）：平滑后的视觉强度、
     * 电机已转角度、电铃声波相位。只在绘制期读写，不进组合期；
     * 目标值每帧由最新 solution 经 [powerVisual] 即时算出，此处只存过渡量。
     */
    val applianceAnims = HashMap<String, ApplianceAnim>()
    /** 上一动态层绘制的相位秒（电机/电铃积分 dt；NaN=首帧）。 */
    var lastPhaseSec: Float = Float.NaN
    /** 上一动态层绘制的真实时刻（亮度平滑按真实 dt，与帧率档/动画倍速无关）。 */
    var lastDrawNanos: Long = 0L
}

/** 单个用电器过渡状态：[level] 为平滑后强度（目标见 [PowerVisual.level]）。 */
private class ApplianceAnim(
    var level: Float,
    var motorAngleDeg: Float = 0f,
    var bellPhaseCycles: Float = 0f
)

/** 拖拽连线橡皮筋状态（只在绘制期读，拖动不触发重组）。 */
private class WireDragState(
    val fromId: String,
    val fromIndex: Int,
    val current: Offset,
    val snapId: String?,
    val snapIndex: Int
)

/**
 * 元件拖动视觉状态（只在绘制期读）：[deltaBasePx] 为相对 scene 中心的
 * 基础像素位移（手指位移 / scale，抓取偏移全程保留）。拖动中不回写坐标，
 * 动态层按此平移绘制，松手吸附后回写一次。
 */
private class ComponentDragVisual(
    val id: String,
    val deltaBasePx: Offset
)

/**
 * V16 串入导线候选：[wireId] 将被断开串入元件，[flip] 左右端是否对调，
 * [snapScreen] 导线上最近点屏幕坐标（预览吸附环位置）。
 */
private class InsertCandidate(
    val wireId: String,
    val flip: Boolean,
    val snapScreen: Offset
)

/** 拖到导线上自动串入的确定范围半径（屏幕 dp，小范围防误吸）。 */
private const val InsertSnapRadiusDp = 24f

/** 把 [CircuitScene]（dp）像素化为 [RenderScene]（基础像素）；不做任何几何推算。 */
private fun buildRenderScene(
    scene: CircuitScene,
    components: List<CircuitComponent>,
    solution: CircuitSolution?,
    connectedKeys: Set<String>,
    pendingTerminal: Pair<String, Int>?,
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
            id = w.id,
            fromComponentId = w.fromComponentId, fromTerminalA = w.fromTerminalA,
            toComponentId = w.toComponentId, toTerminalA = w.toTerminalA,
            fromTerminalIndex = w.fromTerminalIndex, toTerminalIndex = w.toTerminalIndex,
            pointsBase = flat, cumLen = cum, totalLen = total,
            current = w.current, colorRole = w.colorRole,
            selected = w.selected, deleting = w.id in deletingWireIds
        )
    }
    // 跨线弧朝向：按所在导线在该点的走向（水平导线弧朝上，竖直导线弧朝左）。
    // 直接嵌套遍历导线自带弧（与 scene.crossings 的 flatMap 汇总同序），
    // 免每帧过渡重建时再分配一份汇总表；朝向仍按 overWireId 查导线。
    val wireById = scene.wires.associateBy { it.id }
    val crossings = ArrayList<Triple<Offset, Boolean, String>>()
    for (owner in scene.wires) {
        for (arc in owner.crossings) {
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
            crossings += Triple(arc.point.toBase(), horizontal, arc.overWireId)
        }
    }
    // 标签按元件查表（此前逐元件 scene.labelFor 线性扫描）
    val labelById = scene.labels.associateBy { it.componentId }
    val comps = scene.components.mapNotNull { sc ->
        val c = byId[sc.id] ?: return@mapNotNull null
        val result = solution?.results?.get(c.id)
        val iAb = currentFromAToB(c, result)
        val label = labelById[c.id]
        val connA = "${c.id}#A" in connectedKeys
        val connB = "${c.id}#B" in connectedKeys
        val connC = "${c.id}#C" in connectedKeys
        RenderComp(
            comp = c,
            orientation = sc.orientation,
            centerBase = sc.center.toBase(),
            aBase = sc.terminalA.toBase(),
            bBase = sc.terminalB.toBase(),
            cBase = sc.terminalC?.toBase(),
            rectBase = sc.rect.toBase(),
            energized = !shortCircuit && abs(iAb) > 1e-4,
            connectedCount = (if (connA) 1 else 0) + (if (connB) 1 else 0) +
                (if (connC) 1 else 0),
            resultPower = result?.power,
            currentFromAToB = iAb,
            isSelected = sc.selected,
            isHighlighted = c.id in highlightedIds,
            uncertain = c.confidence.isFinite() && c.confidence < 0.8,
            pendingA = pendingTerminal?.first == c.id && pendingTerminal.second == 0,
            pendingB = pendingTerminal?.first == c.id && pendingTerminal.second == 1,
            pendingC = pendingTerminal?.first == c.id && pendingTerminal.second == 2,
            termAConnected = connA,
            termBConnected = connB,
            termCConnected = connC,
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
    ComponentType.MOTOR, ComponentType.BELL, ComponentType.RESISTANCE_BOX ->
        fmtUnit(c.resistance, "Ω", 0)
    ComponentType.LED -> fmtUnit(c.ledForwardVoltage, "V", 1)
    ComponentType.BATTERY_PACK ->
        "${c.batteryCells}节 ${fmtUnit(c.sourceVoltage(), "V", 1)}"
    ComponentType.SPDT_SWITCH -> if (c.spdtPosition == 1) "接右下路" else "接右上路"
    ComponentType.SWITCH, ComponentType.AMMETER,
    ComponentType.VOLTMETER, ComponentType.WIRE -> ""
}

/** 实时读数（实时层）：最多两个量，统一格式；开关/导线不标数值。 */
private fun valueText(c: CircuitComponent, solution: CircuitSolution?): String? {
    val r = solution?.results?.get(c.id)
    return when (c.type) {
        ComponentType.POWER_SOURCE, ComponentType.BATTERY_PACK ->
            r?.let { fmtUnit(abs(it.current), "A", 2) }
        ComponentType.AMMETER -> r?.let { fmtUnit(abs(it.current), "A", 2) }
        ComponentType.VOLTMETER -> r?.let { fmtUnit(abs(it.voltage), "V", 2) }
        ComponentType.RESISTOR, ComponentType.RESISTANCE_BOX -> r?.let {
            "${fmtUnit(abs(it.voltage), "V", 2)} · ${fmtUnit(abs(it.current), "A", 2)}"
        }
        // 用电器读数标签同步强度分档+百分比，与画布效果同源（powerVisual）
        ComponentType.LAMP, ComponentType.MOTOR, ComponentType.BELL -> r?.let {
            val v = powerVisual(c, it)
            val state = if (v != null && v.active) {
                "${v.tierLabel} ${(v.level * 100).roundToInt()}% · "
            } else ""
            state + "${fmtUnit(abs(it.voltage), "V", 2)} · " +
                fmtUnit(abs(it.current), "A", 2)
        }
        ComponentType.LED -> r?.let {
            // 亮度百分比与画布发光强度同源（powerVisual），反接/截止不亮
            val v = powerVisual(c, it)
            if (v != null && v.active) {
                "${v.tierLabel} ${(v.level * 100).roundToInt()}% · " +
                    fmtUnit(abs(it.current), "A", 2)
            } else {
                "截止 ${fmtUnit(abs(it.voltage), "V", 2)}"
            }
        }
        ComponentType.SPDT_SWITCH -> r?.let { fmtUnit(abs(it.current), "A", 2) }
        ComponentType.RHEOSTAT -> {
            val eff = c.effectiveResistance() ?: 0.0
            if (r != null) "${fmtUnit(eff, "Ω", 1)} · ${fmtUnit(abs(r.current), "A", 2)}"
            else fmtUnit(eff, "Ω", 1)
        }
        ComponentType.SWITCH -> if (c.closed) "已闭合" else "已断开"
        ComponentType.WIRE -> null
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
    showPlacementPill: Boolean = true,
    /** 拖动中的元件 id：静态层排除它与相连导线，由动态层跟手绘制。 */
    excludeCompId: String? = null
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

    // 拖动排除集：被拖元件的相连导线改由动态层按跟手位置重绘
    val excludedWireIds: Set<String> = if (excludeCompId == null) emptySet() else {
        rs.wires.filter {
            it.fromComponentId == excludeCompId || it.toComponentId == excludeCompId
        }.map { it.id }.toSet()
    }

    // 导线（颜色角色来自 scene：未通电灰蓝/通电青绿/选中青蓝加粗/短路红）
    val wireWidth = 2.dp.toPx() * strokeScale
    for (wire in rs.wires) {
        if (wire.id in excludedWireIds) continue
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
    for ((base, horizontal, wireId) in rs.crossings) {
        if (wireId in excludedWireIds) continue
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

    // 连接节点：仅 ≥3 线汇合处实心圆点（scene 已判定，课本节点）。
    // 拖动期间相连导线已排除，节点位置暂时失真，整层隐藏、松手恢复。
    for (base in if (excludeCompId == null) rs.junctions else emptyList()) {
        val p = camera.toScreen(base)
        drawCircle(CanvasBg, 5.6.dp.toPx() * strokeScale, p)
        drawCircle(IdleWireColor, 4.2.dp.toPx() * strokeScale, p)
    }

    // 元件（被拖元件由动态层跟手绘制，静态层排除）
    for (rc in rs.comps) {
        if (rc.comp.id == excludeCompId) continue
        drawRenderComp(
            rc, rs, camera, selectPulse, deletingAlpha,
            terminalClickable, textMeasurer, cache
        )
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

/**
 * 单个元件的完整绘制（符号/端子/标签/状态框）：静态层与拖动动态层共用，
 * 保证拖动中看到的与静止时完全一致（只是几何平移）。
 */
private fun DrawScope.drawRenderComp(
    rc: RenderComp,
    rs: RenderScene,
    camera: Camera,
    selectPulse: Float,
    deletingAlpha: Float,
    terminalClickable: Boolean,
    textMeasurer: TextMeasurer,
    cache: CanvasCache,
    forceSelectedOutline: Boolean = false
) {
    val scale = camera.scale
    val strokeScale = sqrt(scale).coerceIn(0.8f, 1.6f)
    val textCache = cache.textCache
    val selected = rc.isSelected || forceSelectedOutline
    val c = rc.comp
    val alpha = if (rc.deleting) deletingAlpha else 1f
    val compScale = scale * if (selected) selectPulse else 1f

    // 灯泡/LED 亮度柔光与填充在动态层绘制（子任务 J）：静态层进离屏 Bitmap
    // 缓存，若亮度画在这里，拖变阻器时要么逐帧重建 Bitmap、要么亮度滞后；
    // 动态层每帧按最新 solution 的目标值平滑跟随（见 drawApplianceStates）。
    // 静态层只画未点亮符号本体 + 超额定「!」（solution 变化即重建，警告即时）。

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
    if (rc.isHighlighted || selected || rc.uncertain) {
        // 选中词表：2dp 青蓝描边 + 8dp 圆角外框；识别不确定 = 警告橙虚线。
        val corner = VisualVocab.SELECTED_CORNER_DP.dp.toPx()
        drawRoundRect(
            color = when {
                selected -> SelectedOutline
                rc.uncertain -> Tokens.Colors.Warning
                else -> SelectedOutline.copy(alpha = 0.75f)
            }.copy(alpha = alpha),
            topLeft = boxTopLeft, size = boxSize,
            cornerRadius = CornerRadius(corner, corner),
            style = Stroke(
                width = if (selected) {
                    VisualVocab.SELECTED_STROKE_DP.dp.toPx()
                } else 1.7.dp.toPx(),
                pathEffect = if (rc.uncertain && !selected) DashUncertain else null
            )
        )
    }

    drawComponentSymbol(rc, camera, compScale, alpha, strokeScale, textMeasurer, cache)

    // 端子：已连接实心 / 空闲空心环 / 待连脉冲在动态层（单刀双掷含 C 端）
    for (idx in rc.terminalIndices()) {
        drawTerminal(rc, idx, camera, alpha, terminalClickable,
            strokeScale, textMeasurer, textCache)
    }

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

private fun DrawScope.drawTerminal(
    rc: RenderComp, index: Int, camera: Camera, alpha: Float,
    terminalClickable: Boolean,
    strokeScale: Float, textMeasurer: TextMeasurer, textCache: TextCache
) {
    val point = camera.toScreen(rc.terminalBase(index))
    val connected = when (index) {
        0 -> rc.termAConnected; 2 -> rc.termCConnected; else -> rc.termBConnected
    }
    val pending = when (index) {
        0 -> rc.pendingA; 2 -> rc.pendingC; else -> rc.pendingB
    }
    // 单刀双掷未选触点无电流：即使已连接也不画通电色
    val terminalEnergized = rc.energized &&
        (rc.comp.type != ComponentType.SPDT_SWITCH ||
            index == 0 || index == rc.comp.spdtPosition + 1)
    val r = TerminalVisualRadiusDp.toPx() // 视觉直径 10dp（触控 44dp 在手势层）
    // 端子词表（4.5）：空闲灰蓝空心环（不再橙色警告化）、已连接实心
    // （青绿有电流/灰蓝无电流）、待连橙脉冲在动态层、吸附放大在动态层。
    when (terminalVisual(connected, terminalEnergized, pending)) {
        TerminalVisual.PENDING_PULSE -> Unit // 脉冲环+实心点在动态层绘制
        TerminalVisual.CONNECTED_ENERGIZED, TerminalVisual.CONNECTED_NO_CURRENT -> {
            drawCircle(CanvasBg, r + 1.6.dp.toPx(), point)
            drawCircle(
                (if (terminalEnergized) LiveWireColor else IdleWireColor).copy(alpha = alpha),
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
            textMeasurer, textCache,
            when (index) { 0 -> "A"; 2 -> "C"; else -> "B" },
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
            // V15 醒目区分：状态色底座+粗闸刀+手柄，闭合琥珀/断开紫色，
            // 与通电导线青绿、未通电灰蓝、符号白都不混，一眼分清通断
            val stateColor = (if (c.closed) {
                Tokens.Colors.SwitchClosed
            } else {
                Tokens.Colors.SwitchOpen
            }).copy(alpha = alpha)
            val baseSize = Size(58.dp.toPx() * scale, 36.dp.toPx() * scale)
            val baseTopLeft = center - Offset(baseSize.width / 2, baseSize.height / 2)
            drawRoundRect(
                stateColor.copy(alpha = 0.20f * alpha), baseTopLeft, baseSize,
                CornerRadius(9.dp.toPx() * scale)
            )
            drawRoundRect(
                stateColor, baseTopLeft, baseSize,
                CornerRadius(9.dp.toPx() * scale),
                style = Stroke(1.8.dp.toPx() * strokeScale)
            )
            leads()
            val bladeEnd = if (c.closed) {
                right
            } else {
                left + Offset((right.x - left.x) * 0.9f, -26.dp.toPx() * scale)
            }
            drawLine(
                stateColor, left, bladeEnd,
                4.2.dp.toPx() * strokeScale, StrokeCap.Round
            )
            // 触点：状态色实心大圆+白环；手柄圆钮在闸刀末端
            for (contact in listOf(left, right)) {
                drawCircle(stateColor, 5.dp.toPx() * strokeScale, contact)
                drawCircle(
                    ink, 5.dp.toPx() * strokeScale, contact,
                    style = Stroke(1.4.dp.toPx() * strokeScale)
                )
            }
            drawCircle(stateColor, 5.5.dp.toPx() * strokeScale, bladeEnd)
            drawCircle(
                ink, 5.5.dp.toPx() * strokeScale, bladeEnd,
                style = Stroke(1.4.dp.toPx() * strokeScale)
            )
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
            // 未点亮底图（静态层）：暖黄填充/柔光/灯丝着色由动态层按
            // 功率状态平滑叠加（子任务 J）；超额定「!」在此即时标示。
            val lamp = lampVisual(rc.resultPower, c.ratedPower)
            drawCircle(CanvasBg.copy(alpha = alpha), r, center)
            drawCircle(ink, r, center, style = Stroke(w))
            val d = r * 0.68f
            drawLine(
                ink, center + Offset(-d, -d), center + Offset(d, d),
                w * 0.95f, StrokeCap.Round
            )
            drawLine(
                ink, center + Offset(-d, d), center + Offset(d, -d),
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

        ComponentType.MOTOR -> {
            // 课本符号：圆圈内 M；通电时动态层画与电流成正比转速的旋转指示
            leads()
            val r = 18.dp.toPx() * scale
            drawCircle(CanvasBg.copy(alpha = alpha), r, center)
            drawCircle(ink, r, center, style = Stroke(w))
            if (drawText) {
                drawCenteredText(
                    textMeasurer, textCache, "M", center,
                    fontSizeSp = 16f * textScale, weight = FontWeight.Bold, italic = true,
                    color = LabColors.TextPrimary
                )
            }
        }

        ComponentType.LED -> {
            // 二极管符号：三角形（阳极 A）指向竖线（阴极 B）+ 两支发光箭头。
            // 未点亮底图（静态层）：发光晕/三角形暖黄填充/箭头着色由动态层
            // 按正向电流亮度平滑叠加（子任务 J）；反接/截止动态层不叠加。
            leads()
            val triHalf = 13.dp.toPx() * scale
            val tipX = center.x + 6.dp.toPx() * scale
            val baseX = center.x - 10.dp.toPx() * scale
            val path = cache.arrowPath
            path.reset()
            path.moveTo(baseX, center.y - triHalf)
            path.lineTo(baseX, center.y + triHalf)
            path.lineTo(tipX, center.y)
            path.close()
            drawPath(path, ink, style = Stroke(w))
            drawLine(
                ink, Offset(tipX, center.y - triHalf),
                Offset(tipX, center.y + triHalf), w + 0.6f, StrokeCap.Round
            )
            drawLine(lead, left, Offset(baseX, center.y), w, StrokeCap.Round)
            drawLine(lead, Offset(tipX, center.y), right, w, StrokeCap.Round)
            // 发光箭头（右上两支斜箭头，课本 LED 符号）
            val arrowInk = ink
            for (dx in listOf(-2f, 8f)) {
                val sx = center.x + dx.dp.toPx() * scale
                val sy = center.y - 14.dp.toPx() * scale
                val ex = sx + 7.dp.toPx() * scale
                val ey = sy - 7.dp.toPx() * scale
                drawLine(arrowInk, Offset(sx, sy), Offset(ex, ey), w * 0.9f, StrokeCap.Round)
                drawLine(
                    arrowInk, Offset(ex, ey),
                    Offset(ex - 5.dp.toPx() * scale, ey), w * 0.9f, StrokeCap.Round
                )
                drawLine(
                    arrowInk, Offset(ex, ey),
                    Offset(ex, ey + 5.dp.toPx() * scale), w * 0.9f, StrokeCap.Round
                )
            }
        }

        ComponentType.BELL -> {
            // 电铃符号：半圆铃罩 + 铃锤；通电响铃时动态层画声波弧
            leads()
            val r = 15.dp.toPx() * scale
            drawArc(
                color = ink,
                startAngle = 180f, sweepAngle = 180f, useCenter = false,
                topLeft = center - Offset(r, r),
                size = Size(r * 2, r * 2),
                style = Stroke(w)
            )
            drawLine(
                ink, center + Offset(-r, 0f), center + Offset(r, 0f),
                w, StrokeCap.Round
            )
            drawLine(
                ink, center, center + Offset(0f, 9.dp.toPx() * scale),
                w, StrokeCap.Round
            )
            drawCircle(ink, 3.4.dp.toPx() * strokeScale,
                center + Offset(0f, 12.dp.toPx() * scale))
            drawLine(lead, left, center + Offset(-r, 0f), w, StrokeCap.Round)
            drawLine(lead, center + Offset(r, 0f), right, w, StrokeCap.Round)
        }

        ComponentType.SPDT_SWITCH -> {
            // 单刀双掷：公共端（左）闸刀切换接通右上/右下触点；
            // V15 同普通开关：琥珀底座+粗闸刀，接通触点实心、未接通空心灰
            val stateColor = Tokens.Colors.SwitchClosed.copy(alpha = alpha)
            val baseSize = Size(62.dp.toPx() * scale, 52.dp.toPx() * scale)
            val baseTopLeft = center - Offset(baseSize.width / 2, baseSize.height / 2)
            drawRoundRect(
                stateColor.copy(alpha = 0.16f * alpha), baseTopLeft, baseSize,
                CornerRadius(9.dp.toPx() * scale)
            )
            drawRoundRect(
                stateColor, baseTopLeft, baseSize,
                CornerRadius(9.dp.toPx() * scale),
                style = Stroke(1.8.dp.toPx() * strokeScale)
            )
            drawLine(lead, a, left, w, StrokeCap.Round)
            val contactB = right + Offset(0f, -18.dp.toPx() * scale)
            val contactC = right + Offset(0f, 18.dp.toPx() * scale)
            drawLine(
                lead, contactB,
                center + Offset(halfPx, -18.dp.toPx() * scale), w, StrokeCap.Round
            )
            drawLine(
                lead, contactC,
                center + Offset(halfPx, 18.dp.toPx() * scale), w, StrokeCap.Round
            )
            val bladeEnd = if (c.spdtPosition == 1) contactC else contactB
            drawLine(
                stateColor, left, bladeEnd,
                4.2.dp.toPx() * strokeScale, StrokeCap.Round
            )
            drawCircle(stateColor, 5.dp.toPx() * strokeScale, left)
            drawCircle(
                ink, 5.dp.toPx() * strokeScale, left,
                style = Stroke(1.4.dp.toPx() * strokeScale)
            )
            for (contact in listOf(contactB, contactC)) {
                if (contact == bladeEnd) {
                    drawCircle(stateColor, 5.5.dp.toPx() * strokeScale, contact)
                    drawCircle(
                        ink, 5.5.dp.toPx() * strokeScale, contact,
                        style = Stroke(1.4.dp.toPx() * strokeScale)
                    )
                } else {
                    drawCircle(
                        IdleWireColor.copy(alpha = alpha),
                        4.5.dp.toPx() * strokeScale, contact,
                        style = Stroke(1.8.dp.toPx() * strokeScale)
                    )
                }
            }
        }

        ComponentType.BATTERY_PACK -> {
            // 电池组：多节长（正）短（负）极板串联，节数多时最多画 4 节示意（标签标实际节数）
            leads()
            val cellsShown = c.batteryCells.coerceIn(1, 4)
            val span = 34.dp.toPx() * scale
            val step = span / cellsShown
            var x = center.x - span / 2
            drawLine(lead, left, Offset(x, center.y), w, StrokeCap.Round)
            repeat(cellsShown) {
                drawLine(
                    ink, Offset(x, center.y - 17.dp.toPx() * scale),
                    Offset(x, center.y + 17.dp.toPx() * scale),
                    2.2.dp.toPx() * strokeScale, StrokeCap.Round
                )
                val shortX = x + step * 0.45f
                drawLine(
                    ink, Offset(shortX, center.y - 9.dp.toPx() * scale),
                    Offset(shortX, center.y + 9.dp.toPx() * scale),
                    5.dp.toPx() * strokeScale, StrokeCap.Round
                )
                drawLine(
                    lead, Offset(x, center.y), Offset(shortX, center.y),
                    w, StrokeCap.Round
                )
                x += step
                drawLine(
                    lead, Offset(shortX, center.y), Offset(x, center.y),
                    w, StrokeCap.Round
                )
            }
            drawLine(lead, Offset(center.x + span / 2, center.y), right, w, StrokeCap.Round)
            if (drawText) {
                drawCenteredText(
                    textMeasurer, textCache, "+",
                    center + Offset(-span / 2 - 9.dp.toPx() * scale, -15.dp.toPx() * scale),
                    fontSizeSp = 14f * textScale, weight = FontWeight.Bold, italic = false,
                    color = LabColors.TextPrimary
                )
                drawCenteredText(
                    textMeasurer, textCache, "−",
                    center + Offset(span / 2 + 9.dp.toPx() * scale, -15.dp.toPx() * scale),
                    fontSizeSp = 14f * textScale, weight = FontWeight.Bold, italic = false,
                    color = LabColors.TextPrimary
                )
            }
        }

        ComponentType.RESISTANCE_BOX -> {
            // 电阻箱：矩形框 + 旋钮圆盘与刻度（阻值在标签/参数面板，档位可调）
            leads()
            val rectSize = Size(bodyHalf * 2, 32.dp.toPx() * scale)
            val rectTopLeft = center - Offset(rectSize.width / 2, rectSize.height / 2)
            drawRect(CanvasBg.copy(alpha = alpha), rectTopLeft, rectSize)
            drawRect(ink, rectTopLeft, rectSize, style = Stroke(w))
            val dialR = 9.dp.toPx() * scale
            drawCircle(ink, dialR, center, style = Stroke(w))
            drawLine(
                ink, center,
                center + Offset(dialR * 0.7f, -dialR * 0.7f), w, StrokeCap.Round
            )
            for (tick in -2..2) {
                val tx = center.x + tick * 7.dp.toPx() * scale
                drawLine(
                    ink, Offset(tx, rectTopLeft.y + 3.dp.toPx() * scale),
                    Offset(tx, rectTopLeft.y + 7.dp.toPx() * scale),
                    w * 0.8f, StrokeCap.Round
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
        ComponentType.MOTOR -> drawCenteredText(
            textMeasurer, textCache, "M", center,
            fontSizeSp = 16f * textScale, weight = FontWeight.Bold, italic = true,
            color = LabColors.TextPrimary
        )
        ComponentType.POWER_SOURCE, ComponentType.BATTERY_PACK -> {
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
    powerAnimRunning: Boolean = true,
    deletingAlpha: Float = 1f,
    selectPulse: Float = 1f,
    wireDrag: WireDragState? = null,
    changedId: String? = null,
    changedAlpha: Float = 0f,
    sliderDragId: String? = null,
    textMeasurer: TextMeasurer? = null,
    compDrag: ComponentDragVisual? = null,
    placementMarker: Offset? = null,
    terminalClickable: Boolean = false,
    insertCandidate: InsertCandidate? = null
) {
    // 用电器状态 dt（子任务 J）：亮度平滑按真实流逝时间（与帧率档/动画
    // 倍速无关，低帧率单步比例自动变大）；电机/电铃运动按相位时间
    // （随动画倍速、暂停即冻结）。两者都在此统一取一次，常规层与拖动
    // 覆盖层共用，避免同帧两次绘制把 dt 吃掉。
    val nowNanos = System.nanoTime()
    val dtRealSec = if (cache.lastDrawNanos == 0L) 0f else {
        ((nowNanos - cache.lastDrawNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
    }
    cache.lastDrawNanos = nowNanos
    val dtPhaseSec = if (cache.lastPhaseSec.isNaN()) 0f else {
        var d = phase - cache.lastPhaseSec
        if (d < -300f) d += 600f // phase mod 600 回绕
        d.coerceIn(0f, 0.25f)
    }
    cache.lastPhaseSec = phase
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
            // 被拖元件的相连导线改由下方覆盖层跟手绘制，粒子不在旧位置残留
            if (compDrag != null &&
                (wire.fromComponentId == compDrag.id || wire.toComponentId == compDrag.id)
            ) continue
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
            // 单刀双掷引线为三端，A->B 引线粒子会误示未选路，跳过（导线粒子仍真实显示）
            if (rc.comp.type == ComponentType.SPDT_SWITCH) continue
            if (compDrag != null && rc.comp.id == compDrag.id) continue
            drawLeadParticles(
                rc, camera, forward = rc.currentFromAToB > 0,
                offsetBase = phase * particleSpeedPx(rc.currentFromAToB) / scale,
                spacingBase = spacingPx / scale,
                color = LabColors.Primary.copy(alpha = 0.9f),
                drawArrows = drawArrows, cache = cache
            )
        }
    }
    // 用电器功率状态（子任务 J）：灯泡/LED 亮度、电动机转速、电铃振动
    // 全部由最新 solution 的功率/电流经 powerVisual 实时驱动；动画关/暂停
    // 时也绘制（强度吸附目标、运动冻结），不随粒子层一起消失。
    drawApplianceStates(
        rs, camera, phase, cache,
        powerAnimRunning = powerAnimRunning,
        deletingAlpha = deletingAlpha,
        compDrag = compDrag,
        onlyDragged = false,
        selectPulse = selectPulse,
        dtRealSec = dtRealSec,
        dtPhaseSec = dtPhaseSec
    )
    // 待连端子脉冲环（连线中三态）
    for (rc in rs.comps) {
        if (!rc.pendingA && !rc.pendingB && !rc.pendingC) continue
        if (compDrag != null && rc.comp.id == compDrag.id) continue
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
        if (rc.pendingC && rc.cBase != null) {
            val p = camera.toScreen(rc.cBase)
            drawCircle(Tokens.Colors.Warning, pulse, p, style = Stroke(2.4.dp.toPx()))
            drawCircle(Tokens.Colors.Warning, TerminalVisualRadiusDp.toPx(), p)
        }
    }
    // 拖拽连线橡皮筋：起点端子 -> 手指/吸附端子（正交折线），吸附成功变青蓝
    if (wireDrag != null) {
        val from = rs.comps.firstOrNull { it.comp.id == wireDrag.fromId }
        if (from != null) {
            val start = camera.toScreen(from.terminalBase(wireDrag.fromIndex))
            val snapComp = wireDrag.snapId?.let { id ->
                rs.comps.firstOrNull { it.comp.id == id }
            }
            val end = if (snapComp != null) {
                camera.toScreen(snapComp.terminalBase(wireDrag.snapIndex))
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
    if (changedId != null && changedAlpha > 0.01f && changedId != compDrag?.id) {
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
            val thumbBase = rc.centerBase + axis * along + perp * 32.dp.toPx()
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
    // ---- V16 串入预览高亮：将连接的导线发光加粗 + 最近点吸附环 ----
    if (insertCandidate != null) {
        val wire = rs.wires.firstOrNull { it.id == insertCandidate.wireId }
        if (wire != null && !wire.deleting) {
            val strokeScale = sqrt(camera.scale).coerceIn(0.8f, 1.6f)
            drawPolyline(
                wire.pointsBase, camera,
                SelectedOutline.copy(alpha = 0.30f),
                9.dp.toPx() * strokeScale, null, cache
            )
            drawPolyline(
                wire.pointsBase, camera, SelectedOutline,
                3.6.dp.toPx() * strokeScale, null, cache
            )
            drawCircle(
                SelectedOutline, 11.dp.toPx(),
                insertCandidate.snapScreen, style = Stroke(2.6.dp.toPx())
            )
            drawCircle(
                SelectedOutline, TerminalVisualRadiusDp.toPx(),
                insertCandidate.snapScreen
            )
        }
    }
    // ---- 元件拖动覆盖层：跟手元件 + 相连导线 + 吸附落点幽灵框 ----
    // 静态层已排除被拖元件与相连导线（Bitmap 复用），此处每帧只重绘
    // 被拖元件与受影响导线；位置来自触摸直达的绘制期状态，不经帧率门。
    if (compDrag != null && textMeasurer != null) {
        val rc = rs.comps.firstOrNull { it.comp.id == compDrag.id }
        if (rc != null) {
            val delta = compDrag.deltaBasePx
            val strokeScale = sqrt(camera.scale).coerceIn(0.8f, 1.6f)
            // 落点框：与手指拖动终点严格一致（不吸附），松手就落在这里
            val ghostDelta = delta
            val ghostTl = camera.toScreen(
                Offset(rc.rectBase.left + ghostDelta.x, rc.rectBase.top + ghostDelta.y)
            )
            val ghostBr = camera.toScreen(
                Offset(rc.rectBase.right + ghostDelta.x, rc.rectBase.bottom + ghostDelta.y)
            )
            drawRoundRect(
                color = SelectedOutline.copy(alpha = 0.55f),
                topLeft = Offset(minOf(ghostTl.x, ghostBr.x), minOf(ghostTl.y, ghostBr.y)),
                size = Size(abs(ghostBr.x - ghostTl.x), abs(ghostBr.y - ghostTl.y)),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                style = Stroke(1.6.dp.toPx(), pathEffect = DashBox)
            )
            // 相连导线：被拖端子 -> 肘点 -> 对端端子（先沿元件轴向出线）
            val wireWidth = 2.dp.toPx() * strokeScale
            for (wire in rs.wires) {
                val dragIsFrom = wire.fromComponentId == compDrag.id
                val dragIsTo = wire.toComponentId == compDrag.id
                if (!dragIsFrom && !dragIsTo) continue
                val otherId = if (dragIsFrom) wire.toComponentId else wire.fromComponentId
                val other = rs.comps.firstOrNull { it.comp.id == otherId } ?: continue
                val dragTerm = rc.terminalBase(
                    if (dragIsFrom) wire.fromTerminalIndex else wire.toTerminalIndex
                ) + delta
                val otherTerm = other.terminalBase(
                    if (dragIsFrom) wire.toTerminalIndex else wire.fromTerminalIndex
                )
                val elbow = if (rc.orientation == ComponentOrientation.VERTICAL) {
                    Offset(dragTerm.x, otherTerm.y)
                } else {
                    Offset(otherTerm.x, dragTerm.y)
                }
                val color = when (wire.colorRole) {
                    WireColorRole.SELECTED -> SelectedOutline
                    WireColorRole.SHORT_CIRCUIT -> LabColors.Danger
                    WireColorRole.ENERGIZED -> LiveWireColor
                    WireColorRole.UNPOWERED -> IdleWireColor
                }
                drawPolyline(
                    floatArrayOf(
                        dragTerm.x, dragTerm.y, elbow.x, elbow.y,
                        otherTerm.x, otherTerm.y
                    ),
                    camera, color,
                    if (wire.selected) {
                        wireWidth * VisualVocab.SELECTED_WIRE_WIDTH_FACTOR
                    } else wireWidth,
                    dash = if (rs.shortCircuit) DashShort else null, cache = cache
                )
            }
            // 被拖元件本体（与静态层同绘制函数，几何平移、选中描边）
            drawRenderComp(
                rc.translated(delta), rs, camera,
                selectPulse = 1f, deletingAlpha = 1f,
                terminalClickable = terminalClickable,
                textMeasurer = textMeasurer, cache = cache,
                forceSelectedOutline = true
            )
            // 被拖用电器功率状态叠加在本体之上（亮度/转速跟手，子任务 J）
            drawApplianceStates(
                rs, camera, phase, cache,
                powerAnimRunning = powerAnimRunning,
                deletingAlpha = deletingAlpha,
                compDrag = compDrag,
                onlyDragged = true,
                selectPulse = 1f,
                dtRealSec = dtRealSec,
                dtPhaseSec = dtPhaseSec
            )
        }
    }

    // ---- 放置预览标记：手指十字 + 元件占位框（中心严格对准手指） ----
    if (placementMarker != null) {
        val world = CanvasCoordinates.screenToWorldDp(
            CanvasVec(placementMarker.x, placementMarker.y),
            size.width, size.height, density, camera.scale,
            CanvasVec(camera.pan.x, camera.pan.y)
        )
        val snappedScreen = CanvasCoordinates.worldDpToScreen(
            world, size.width, size.height, density, camera.scale,
            CanvasVec(camera.pan.x, camera.pan.y)
        ).let { Offset(it.x, it.y) }
        val boxW = 72.dp.toPx() * camera.scale
        val boxH = 48.dp.toPx() * camera.scale
        drawRoundRect(
            color = LabColors.Primary.copy(alpha = 0.75f),
            topLeft = snappedScreen - Offset(boxW / 2f, boxH / 2f),
            size = Size(boxW, boxH),
            cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
            style = Stroke(1.8.dp.toPx(), pathEffect = DashBox)
        )
        drawCircle(LabColors.Primary, 3.5.dp.toPx(), snappedScreen)
        val arm = 10.dp.toPx()
        drawLine(
            LabColors.Primary.copy(alpha = 0.9f),
            placementMarker - Offset(arm, 0f), placementMarker + Offset(arm, 0f),
            1.8.dp.toPx(), StrokeCap.Round
        )
        drawLine(
            LabColors.Primary.copy(alpha = 0.9f),
            placementMarker - Offset(0f, arm), placementMarker + Offset(0f, arm),
            1.8.dp.toPx(), StrokeCap.Round
        )
    }
}

/**
 * 用电器功率状态动态绘制（子任务 J，分析页与实验室共用 CircuitCanvas 一并生效）：
 * 灯泡暖黄填充+柔光、LED 发光晕、电动机旋转弧、电铃振动声波，强度全部来自
 * [powerVisual] 对最新 solution 的即时目标值；视觉强度经 [smoothLevel] 按真实
 * dt 平滑（拖变阻器/改电压连续跟随不跳格，低帧率单步比例自动变大、停拖后
 * 由时钟收敛尾巴保帧必达目标）。动画关/暂停时强度直接吸附目标、运动冻结，
 * 状态值永不滞后于读数。短路时不画状态（红色故障框已示警，避免误导亮度）。
 *
 * [onlyDragged] 区分常规层（跳过被拖元件）与拖动覆盖层（只画被拖元件、
 * 中心跟手平移），保证拖动中亮度不被静态符号底图盖住。
 */
private fun DrawScope.drawApplianceStates(
    rs: RenderScene,
    camera: Camera,
    phase: Float,
    cache: CanvasCache,
    powerAnimRunning: Boolean,
    deletingAlpha: Float,
    compDrag: ComponentDragVisual?,
    onlyDragged: Boolean,
    selectPulse: Float,
    dtRealSec: Float,
    dtPhaseSec: Float
) {
    // 已删除元件的过渡状态及时回收（id 长期累积防泄漏）
    if (cache.applianceAnims.size > rs.comps.size + 16) {
        val alive = rs.comps.mapTo(HashSet()) { it.comp.id }
        cache.applianceAnims.keys.retainAll(alive)
    }
    val dtMotion = if (powerAnimRunning) dtPhaseSec else 0f
    for (rc in rs.comps) {
        val isDragged = compDrag != null && rc.comp.id == compDrag.id
        if (onlyDragged != isDragged) continue
        val target = powerVisual(
            rc.comp.type,
            power = rc.resultPower,
            currentFromAToB = rc.currentFromAToB,
            ratedPower = rc.comp.ratedPower
        ) ?: continue
        // 首次出现直接吸附目标（进页面/新放元件不从 0 淡入）；之后平滑跟随
        val anim = cache.applianceAnims.getOrPut(rc.comp.id) {
            ApplianceAnim(level = target.level)
        }
        val goal = if (rs.shortCircuit) 0f else target.level
        anim.level = if (powerAnimRunning) {
            smoothLevel(anim.level, goal, dtRealSec)
        } else {
            goal
        }
        val level = anim.level
        val alpha = if (rc.deleting) deletingAlpha else 1f
        if (alpha <= 0.01f) continue
        val center = camera.toScreen(rc.centerBase) +
            if (isDragged) compDrag!!.deltaBasePx * camera.scale else Offset.Zero
        val compScale = camera.scale *
            if (rc.isSelected && !onlyDragged) selectPulse else 1f
        val strokeScale = sqrt(camera.scale).coerceIn(0.8f, 1.6f)
        when (rc.comp.type) {
            ComponentType.LAMP -> {
                if (level > 0.01f) {
                    val over = target.overRated && !rs.shortCircuit
                    val warm = if (over) Tokens.Colors.Danger
                    else Tokens.Colors.LampWarm
                    // V15 改明显：三层光晕半径/透明度随功率大幅变化，
                    // 低功率只有微光、高功率强光扩散，过载变红并闪烁
                    val flash = if (over) warningFlashAlpha(phase) else 1f
                    drawCircle(
                        warm.copy(alpha = 0.16f * level * flash * alpha),
                        (24f + 30f * level).dp.toPx() * compScale, center
                    )
                    drawCircle(
                        warm.copy(alpha = 0.28f * level * flash * alpha),
                        (20f + 16f * level).dp.toPx() * compScale, center
                    )
                    val r = 18.dp.toPx() * compScale
                    drawCircle(
                        warm.copy(
                            alpha = (0.08f + 0.80f * level) * flash * alpha
                        ), r, center
                    )
                    // 强光光芒：亮度过半后出现，长度/粗细随功率长
                    if (level > 0.45f) {
                        val rayIn = 21.dp.toPx() * compScale
                        val rayOut = rayIn +
                            (6f + 16f * (level - 0.45f) / 0.55f)
                                .dp.toPx() * compScale
                        val rayW = (1.6f + 1.6f * level).dp.toPx() * strokeScale
                        for (k in 0 until 8) {
                            val ang = k * PI.toFloat() / 4f + PI.toFloat() / 8f
                            val dir = Offset(cos(ang), sin(ang))
                            drawLine(
                                warm.copy(
                                    alpha = (0.35f + 0.60f * level) * flash * alpha
                                ),
                                center + dir * rayIn, center + dir * rayOut,
                                rayW, StrokeCap.Round
                            )
                        }
                    }
                    val d = r * 0.68f
                    val w = (1.6f + 1.8f * level).dp.toPx() * strokeScale
                    drawLine(
                        warm.copy(alpha = alpha),
                        center + Offset(-d, -d), center + Offset(d, d),
                        w, StrokeCap.Round
                    )
                    drawLine(
                        warm.copy(alpha = alpha),
                        center + Offset(-d, d), center + Offset(d, -d),
                        w, StrokeCap.Round
                    )
                }
                // 超额定警告环：目标即时判定 + 呼吸闪烁（暂停时冻结常显）
                if (target.overRated && !rs.shortCircuit) {
                    drawCircle(
                        Tokens.Colors.Danger.copy(
                            alpha = warningFlashAlpha(phase) * alpha
                        ),
                        24.dp.toPx() * compScale, center,
                        style = Stroke(3.dp.toPx())
                    )
                }
            }
            ComponentType.LED -> {
                // 反接/截止 target.level=0：平滑熄灭后不叠加任何发光
                if (level > 0.01f) {
                    val warm = if (target.overRated) {
                        Tokens.Colors.Danger
                    } else Tokens.Colors.LampWarm
                    val flash = if (target.overRated) {
                        warningFlashAlpha(phase)
                    } else 1f
                    drawCircle(
                        warm.copy(alpha = 0.18f * level * flash * alpha),
                        (18f + 24f * level).dp.toPx() * compScale, center
                    )
                    drawCircle(
                        warm.copy(alpha = 0.32f * level * flash * alpha),
                        (15f + 12f * level).dp.toPx() * compScale, center
                    )
                    val drawLedLit: DrawScope.() -> Unit = {
                        val triHalf = 13.dp.toPx() * compScale
                        val tipX = center.x + 6.dp.toPx() * compScale
                        val baseX = center.x - 10.dp.toPx() * compScale
                        val path = cache.arrowPath
                        path.reset()
                        path.moveTo(baseX, center.y - triHalf)
                        path.lineTo(baseX, center.y + triHalf)
                        path.lineTo(tipX, center.y)
                        path.close()
                        drawPath(
                            path,
                            warm.copy(alpha = (0.10f + 0.80f * level) * flash * alpha)
                        )
                        // 发光箭头着色随亮度（静态层为墨色底图）
                        val w = 2.dp.toPx() * strokeScale * 0.9f
                        val arrowInk = warm.copy(
                            alpha = (0.35f + 0.65f * level) * alpha
                        )
                        for (dx in listOf(-2f, 8f)) {
                            val sx = center.x + dx.dp.toPx() * compScale
                            val sy = center.y - 14.dp.toPx() * compScale
                            val ex = sx + 7.dp.toPx() * compScale
                            val ey = sy - 7.dp.toPx() * compScale
                            drawLine(arrowInk, Offset(sx, sy), Offset(ex, ey), w, StrokeCap.Round)
                            drawLine(
                                arrowInk, Offset(ex, ey),
                                Offset(ex - 5.dp.toPx() * compScale, ey), w, StrokeCap.Round
                            )
                            drawLine(
                                arrowInk, Offset(ex, ey),
                                Offset(ex, ey + 5.dp.toPx() * compScale), w, StrokeCap.Round
                            )
                        }
                    }
                    if (rc.orientation == ComponentOrientation.VERTICAL) {
                        rotate(90f, center) { drawLedLit() }
                    } else {
                        drawLedLit()
                    }
                }
                if (target.overRated && !rs.shortCircuit) {
                    drawCircle(
                        Tokens.Colors.Danger.copy(
                            alpha = warningFlashAlpha(phase) * alpha
                        ),
                        22.dp.toPx() * compScale, center,
                        style = Stroke(2.8.dp.toPx())
                    )
                }
            }
            ComponentType.MOTOR -> {
                // 转速由平滑后强度驱动：改功率时角速度渐变、角度积分连续，
                // 关开关后随强度衰减自然停转（不瞬停、不跳角）
                val revPerSec = if (level > 0.02f) motorRevPerSec(level) else 0f
                anim.motorAngleDeg = advanceMotorAngle(
                    anim.motorAngleDeg, revPerSec, dtMotion
                )
                if (level > 0.02f) {
                    // V15：弧半径/扫角/粗细随功率明显长大，转速本身也拉开
                    val r = (22f + 7f * level).dp.toPx() * compScale
                    val sweep = 40f + 110f * level
                    val width = (2f + 2.4f * level).dp.toPx()
                    drawArc(
                        color = LabColors.Primary.copy(
                            alpha = (0.35f + 0.65f * level) * alpha
                        ),
                        startAngle = anim.motorAngleDeg, sweepAngle = sweep,
                        useCenter = false,
                        topLeft = center - Offset(r, r),
                        size = Size(r * 2, r * 2),
                        style = Stroke(width, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = LabColors.Primary.copy(
                            alpha = (0.18f + 0.45f * level) * alpha
                        ),
                        startAngle = anim.motorAngleDeg + 180f, sweepAngle = sweep,
                        useCenter = false,
                        topLeft = center - Offset(r, r),
                        size = Size(r * 2, r * 2),
                        style = Stroke(width, cap = StrokeCap.Round)
                    )
                }
            }
            ComponentType.BELL -> {
                val bellHz = if (level > 0.02f) bellHzForLevel(level) else 0f
                anim.bellPhaseCycles = advanceBellPhase(
                    anim.bellPhaseCycles, bellHz, dtMotion
                )
                if (level > 0.02f) {
                    val drawBellWaves: DrawScope.() -> Unit = {
                        // 振动偏移：声波弧心随相位左右摆，幅度随强度
                        val shake = sin(
                            anim.bellPhaseCycles * 2f * PI.toFloat()
                        ) * 6f * level
                        val waveCenter = center + Offset(
                            shake.dp.toPx() * compScale, 0f
                        )
                        for (i in 0..2) {
                            val frac = (anim.bellPhaseCycles + i / 3f) % 1f
                            // 扩散幅度随强度：弱响弧小而淡，强响三重弧大而亮
                            val r = (18f + frac * (8f + 26f * level))
                                .dp.toPx() * compScale
                            drawArc(
                                color = LabColors.Primary.copy(
                                    alpha = (1f - frac) *
                                        (0.20f + 0.80f * level) * alpha
                                ),
                                startAngle = -55f, sweepAngle = 110f,
                                useCenter = false,
                                topLeft = waveCenter - Offset(r, r),
                                size = Size(r * 2, r * 2),
                                style = Stroke(
                                    (1.8f + 2.2f * level).dp.toPx(),
                                    cap = StrokeCap.Round
                                )
                            )
                        }
                    }
                    if (rc.orientation == ComponentOrientation.VERTICAL) {
                        rotate(90f, center) { drawBellWaves() }
                    } else {
                        drawBellWaves()
                    }
                }
            }
            else -> Unit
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
