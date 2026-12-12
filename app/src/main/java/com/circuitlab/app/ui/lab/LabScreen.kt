package com.circuitlab.app.ui.lab

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.app.domain.analysis.DynamicAnalyzer
import com.circuitlab.app.domain.engine.CachingCircuitEngine
import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.circuit.CanvasWire
import com.circuitlab.app.ui.circuit.CircuitCanvas
import com.circuitlab.app.ui.circuit.scene.ComponentOrientation
import com.circuitlab.app.ui.circuit.scene.SceneLayoutMode
import com.circuitlab.app.ui.circuit.textbookLabel
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.editor.EditorHistory
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import com.circuitlab.app.ui.editor.connectionWarning
import com.circuitlab.app.ui.editor.hasWireBetween
import com.circuitlab.app.ui.editor.snapToGrid
import com.circuitlab.app.ui.circuit.LEGEND_ENTRIES
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * 电路实验室 V5 布局契约：
 * - 56dp 顶栏（标题/实验名/撤销重做/更多）+ 画布铺满剩余空间（≥65%）+ 56dp 底部操作栏；
 * - 工具箱/参数/导线/实验详情均为覆盖画布的 BottomSheet，打开不改变画布尺寸，
 *   参数 Sheet 三档 peek/half/full，打开时相机平移使选中元件在未遮挡区可见；
 * - 状态胶囊在画布顶部左上，右侧单行提示（≤24 字、3 秒淡出、带作用域
 *   有效期，永不进入电路区域，L09）；右下适应/网格小图标按钮（44dp 触控）；
 * - 导线改为连线模式（工具箱「连线」/底部栏开关）：拖端子橡皮筋吸附或点选两端子，
 *   旧存档中的导线元件（W）仍可显示/求解/删除，只是不再新放置；
 * - 非法连接 Snackbar 警告不阻止（可撤销）；溢出菜单为分组玻璃面板（4.8），
 *   清空二次确认+5 秒撤销；抽屉实底不透（4.9），详情读数/说明/仿真（4.10）；
 * - 6 步 CoachMark 首次引导，可跳过、更多菜单可重开。
 *
 * 数据保护：只通过 EditorState 不可变更新 + 历史栈，模型/连接/引擎/存档格式不变。
 */
private enum class LabSheet { NONE, TOOLBOX, PARAM, WIRE, DETAILS }

@Composable
fun LabScreen(
    onSaveExperiment: (String, String) -> Unit = { _, _ -> },
    experiments: List<Pair<String, String>> = emptyList(),
    initialEditorJson: String? = null
) {
    val context = LocalContext.current
    val engine = remember { CachingCircuitEngine(MnaCircuitEngine()) }
    val editorState = remember(initialEditorJson) {
        mutableStateOf(
            initialEditorJson?.let { runCatching { EditorState.decode(it) }.getOrNull() }
                ?: defaultDemo()
        )
    }
    val editor = editorState.value
    val history = remember { EditorHistory() }
    var historyTick by remember { mutableIntStateOf(0) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var selectedWireId by remember { mutableStateOf<String?>(null) }
    var pendingTerminal by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var placingType by remember { mutableStateOf<ComponentType?>(null) }
    var wiringMode by remember { mutableStateOf(false) }
    // 画布顶部单行提示（L09）：带作用域/属主，过期立即清（见 LabHint.kt）
    var hintState by remember { mutableStateOf<LabHint?>(null) }
    var hintToken by remember { mutableLongStateOf(0L) }
    var showLegend by remember { mutableStateOf(false) }
    var experimentName by remember {
        mutableStateOf(if (initialEditorJson != null) "载入的实验" else "示例实验 · 串联")
    }
    var editingName by remember { mutableStateOf(false) }
    var saveFeedback by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf(LabSheet.NONE) }
    var displayedSheet by remember { mutableStateOf(LabSheet.NONE) }
    var sheetTier by remember { mutableIntStateOf(1) } // 0 peek / 1 half / 2 full
    var detailsTab by remember { mutableIntStateOf(0) } // 0 读数 / 1 说明 / 2 仿真（默认读数，4.10）
    var showMoreMenu by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var coachStep by remember {
        mutableStateOf<Int?>(
            if (runCatching {
                    !context.getSharedPreferences("circuit_lab", 0)
                        .getBoolean("lab_guide_seen", false)
                }.getOrDefault(false)
            ) 0 else null
        )
    }
    var showLabels by remember { mutableStateOf(true) }
    var showValues by remember { mutableStateOf(true) }
    // P1 scene 管线：示例/自动整理走矩形回路，整理结果回写坐标+朝向后切回保留坐标；
    // 朝向不进存档（格式不变），由本层持有；载入旧存档时朝向为空（横向缺省）。
    var rectangularLayout by remember(initialEditorJson) {
        mutableStateOf(initialEditorJson == null)
    }
    var orientations by remember {
        mutableStateOf<Map<String, ComponentOrientation>>(emptyMap())
    }
    var unplacedLabelCount by remember { mutableIntStateOf(0) }
    var showGrid by remember { mutableStateOf(true) }
    var animEnabled by remember { mutableStateOf(true) }
    var animRunning by remember { mutableStateOf(true) }
    var animSpeed by remember { mutableFloatStateOf(1f) } // 三档：0.5 / 1 / 1.75
    var stepSignal by remember { mutableIntStateOf(0) }
    var resetSignal by remember { mutableIntStateOf(0) }
    var viewportResetSignal by remember { mutableIntStateOf(0) }
    var fitSignal by remember { mutableIntStateOf(0) }
    var focusSignal by remember { mutableIntStateOf(0) }
    var changedId by remember { mutableStateOf<String?>(null) }
    var changedSignal by remember { mutableIntStateOf(0) }
    var deletingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deletingWireIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var canvasRootPos by remember { mutableStateOf(Offset.Zero) }
    var canvasSizePx by remember { mutableStateOf(IntSize.Zero) }
    var dragHistoryFor by remember { mutableStateOf<String?>(null) }
    var lastParamKey by remember { mutableStateOf<String?>(null) }
    var lastParamAt by remember { mutableLongStateOf(0L) }
    var snackText by remember { mutableStateOf<String?>(null) }
    var snackAction by remember { mutableStateOf<String?>(null) }
    var snackTick by remember { mutableIntStateOf(0) }
    var snackDurationMs by remember { mutableLongStateOf(3600L) }

    fun showHint(
        text: String,
        scope: LabHintScope = LabHintScope.TRANSIENT,
        ownerId: String? = null
    ) {
        hintToken++
        hintState = makeLabHint(text, scope, ownerId, hintToken)
    }

    /** 清提示；若仍在连线/放置模式，回落到对应模式提示（模式未结束不丢引导）。 */
    fun clearHint() {
        hintToken++
        hintState = when {
            wiringMode -> makeLabHint(
                "连线模式：拖动端子", LabHintScope.WIRING, token = hintToken
            )
            placingType != null -> makeLabHint(
                "放置${typeName(placingType!!)}：点画布",
                LabHintScope.PLACING, token = hintToken
            )
            else -> null
        }
    }

    /** 抽屉关闭时清选中类提示（选中本身保留，文案不得过期，L09）。 */
    fun clearSelectionHints() {
        val scope = hintState?.scope
        if (scope == LabHintScope.SELECTION || scope == LabHintScope.WIRE_SELECTION) {
            clearHint()
        }
    }

    fun showSnack(text: String, action: String? = null, durationMs: Long = 3600L) {
        snackText = text
        snackAction = action
        snackDurationMs = durationMs
        snackTick++
    }
    LaunchedEffect(snackTick) {
        if (snackTick == 0) return@LaunchedEffect
        delay(snackDurationMs)
        snackText = null
        snackAction = null
    }

    // 组合期计算全部降级：引擎/分析器对异常拓扑抛错不能闪退整页
    val circuit = remember(editor) {
        runCatching { editor.toCircuit() }.getOrElse { EditorState().toCircuit() }
    }
    val solution = remember(circuit) {
        runCatching { engine.solve(circuit) }.getOrElse {
            CircuitSolution(
                emptyMap(), emptyMap(), CircuitFault.UNSUPPORTED,
                "电路求解失败，请检查连接后重试。"
            )
        }
    }
    val showDetails = sheet == LabSheet.DETAILS
    val structureLines = remember(circuit, showDetails) {
        if (!showDetails) emptyList()
        else runCatching { DynamicAnalyzer.analyzeStructure(circuit) }
            .getOrElse { listOf("结构分析暂不可用。") }
    }
    val positions = remember(editor) {
        editor.components.associate { it.id to Offset(it.x, it.y) }
    }
    val uncertainIds = remember(editor) {
        editor.components.filter { it.confidence.isFinite() && it.confidence < 0.8 }
            .map { it.id }.toSet()
    }
    val componentIdsHash = editor.components.fold(0) { acc, c -> acc * 31 + c.id.hashCode() }
    val connectedKeys = remember(editor.wires, componentIdsHash) {
        editor.connectedTerminalKeys()
    }
    val canvasWires = remember(editor.wires) {
        editor.wires.map {
            CanvasWire(it.id, it.fromComponent, it.fromTerminalA, it.toComponent, it.toTerminalA)
        }
    }
    val status = remember(circuit, solution) { circuitStatus(editor, solution) }

    var reasoning by remember {
        mutableStateOf(listOf("改变滑片位置、通断开关或改参数后，这里会逐步给出推理链。"))
    }
    var prevSnapshot by remember { mutableStateOf<Pair<Circuit, CircuitSolution>?>(null) }
    LaunchedEffect(circuit, showDetails) {
        if (!showDetails) return@LaunchedEffect
        delay(180)
        val prev = prevSnapshot
        if (prev != null && prev.first != circuit) {
            reasoning = runCatching {
                DynamicAnalyzer.analyze(prev.first, prev.second, circuit, solution)
            }.getOrElse { listOf("动态分析暂不可用，电路已按最新参数重新求解。") }
        }
        prevSnapshot = circuit to solution
    }

    LaunchedEffect(deletingIds, deletingWireIds) {
        if (deletingIds.isEmpty() && deletingWireIds.isEmpty()) return@LaunchedEffect
        delay(240)
        var next = editorState.value
        deletingIds.forEach { next = next.withoutComponent(it) }
        deletingWireIds.forEach { next = next.withoutWire(it) }
        editorState.value = next
        deletingIds = emptySet()
        deletingWireIds = emptySet()
    }

    // 提示有效期（L09）：普通提示 3 秒淡出；模式提示随模式存续，
    // 选中/待连/模式一结束立即清掉对应提示，杜绝过期文案。
    LaunchedEffect(hintState?.token) {
        val current = hintState ?: return@LaunchedEffect
        if (current.persistent) return@LaunchedEffect
        delay(LAB_HINT_DISPLAY_MS)
        if (hintState?.token == current.token) clearHint()
    }
    LaunchedEffect(selectedId, selectedWireId, placingType, wiringMode, pendingTerminal, solution.fault) {
        val current = hintState ?: return@LaunchedEffect
        val stale = isLabHintStale(
            hint = current,
            selectedId = selectedId,
            selectedWireId = selectedWireId,
            placingActive = placingType != null,
            wiringMode = wiringMode,
            pendingOwnerId = pendingTerminal?.let { pendingHintOwner(it.first, it.second) },
            warningActive = solution.fault == CircuitFault.SHORT_CIRCUIT
        )
        if (stale) clearHint()
    }
    LaunchedEffect(sheet) {
        if (sheet == LabSheet.NONE) clearSelectionHints()
    }
    // 短路警告走顶部单行提示（故障存续常驻、解除即清），不再用画布内长条
    LaunchedEffect(solution.fault) {
        if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
            showHint("⚠ 短路：断开开关或删导线", LabHintScope.WARNING)
        }
    }

    // Sheet 覆盖画布不改尺寸；参数 Sheet 打开/换档/换元件时平移相机保选中可见
    // 三档（4.9）：0 收起摘要 / 1 半屏（≤50%）/ 2 全屏；工具箱高度随内容
    // 自适应（见 LabBottomSheet wrapContent），此处仅作相机内边距估算。
    val sheetFraction = when (sheet) {
        LabSheet.PARAM, LabSheet.DETAILS -> when (sheetTier) {
            0 -> 0.30f
            2 -> 0.95f
            else -> 0.50f
        }
        LabSheet.TOOLBOX -> 0.55f
        LabSheet.WIRE -> 0.30f
        LabSheet.NONE -> 0f
    }
    LaunchedEffect(sheet, sheetTier, selectedId) {
        // 参数面板与详情读数点行都把选中元件平移到未遮挡区（4.3/4.10）
        if ((sheet == LabSheet.PARAM || sheet == LabSheet.DETAILS) &&
            selectedId != null
        ) focusSignal++
    }
    LaunchedEffect(sheet) {
        if (sheet != LabSheet.NONE) displayedSheet = sheet
    }

    fun pushHistory() {
        history.push(editorState.value)
        historyTick++
    }

    fun commit(next: EditorState) {
        if (next == editorState.value) return
        pushHistory()
        editorState.value = next
    }

    fun validateSelection() {
        if (selectedId != null && editorState.value.component(selectedId!!) == null) {
            selectedId = null
            if (sheet == LabSheet.PARAM) sheet = LabSheet.NONE
        }
        if (selectedWireId != null &&
            editorState.value.wires.none { it.id == selectedWireId }
        ) {
            selectedWireId = null
            if (sheet == LabSheet.WIRE) sheet = LabSheet.NONE
        }
        if (pendingTerminal != null &&
            editorState.value.component(pendingTerminal!!.first) == null
        ) {
            pendingTerminal = null
        }
    }

    fun undo() {
        val prev = history.undo(editorState.value) ?: return
        editorState.value = prev
        historyTick++
        deletingIds = emptySet(); deletingWireIds = emptySet()
        placingType = null
        validateSelection()
    }

    fun redo() {
        val next = history.redo(editorState.value) ?: return
        editorState.value = next
        historyTick++
        deletingIds = emptySet(); deletingWireIds = emptySet()
        placingType = null
        validateSelection()
    }

    /** 参数修改：同一滑杆连续拖动只入一次历史；触发画布 300ms 变化高亮。 */
    fun updateParam(id: String, key: String, transform: (PlacedComponent) -> PlacedComponent) {
        val cur = editorState.value.component(id) ?: return
        val next = transform(cur)
        if (next == cur) return
        val now = System.currentTimeMillis()
        if (key != lastParamKey || now - lastParamAt > 900L) pushHistory()
        lastParamKey = key
        lastParamAt = now
        editorState.value = editorState.value.withComponent(next)
        changedId = id
        changedSignal++
    }

    fun addComponentAt(type: ComponentType, preferredX: Float, preferredY: Float) {
        // 导线已改连线模式，不再放置导线元件（旧 W 存档仍兼容显示/求解）
        if (type == ComponentType.WIRE) {
            wiringMode = true
            sheet = LabSheet.NONE
            showHint("连线模式：拖动端子", LabHintScope.WIRING)
            return
        }
        val state = editorState.value
        if (state.components.size >= EditorState.MAX_COMPONENTS) {
            showSnack("元件数量已达上限（${EditorState.MAX_COMPONENTS}），先删除一些再添加。")
            return
        }
        val (x, y) = state.findFreePosition(preferredX, preferredY)
        val id = nextId(state.components.map { it.id }, "c")
        val label = nextLabel(state, type)
        val placed = PlacedComponent.create(id = id, type = type, x = x, y = y, label = label)
            .let {
                if (type == ComponentType.LAMP) {
                    it.copy(resistance = it.ratedVoltage * it.ratedVoltage / it.ratedPower)
                } else it
            }
        commit(state.copy(components = state.components + placed))
        selectedId = id
        selectedWireId = null
        placingType = null
        sheet = LabSheet.PARAM
        sheetTier = 1
        showHint("已添加${typeName(type)} $label", LabHintScope.SELECTION, id)
    }

    /** 建线统一入口（点选/拖拽共用）：非法只 Snackbar 警告、不阻止。 */
    fun connectTerminals(fromId: String, fromA: Boolean, toId: String, toA: Boolean) {
        val state = editorState.value
        if (state.component(fromId) == null || state.component(toId) == null) {
            pendingTerminal = null
            return
        }
        when {
            state.hasWireBetween(fromId, fromA, toId, toA) ->
                showSnack("这两个端子之间已经有导线了。")
            state.wires.size >= EditorState.MAX_WIRES ->
                showSnack("导线数量已达上限（${EditorState.MAX_WIRES}）。")
            else -> {
                val warning = state.connectionWarning(fromId, fromA, toId, toA)
                val wire = WireLink(
                    id = nextId(state.wires.map { it.id }, "w"),
                    fromComponent = fromId, fromTerminalA = fromA,
                    toComponent = toId, toTerminalA = toA
                )
                commit(state.copy(wires = state.wires + wire))
                val fromLabel = state.component(fromId)?.label ?: fromId
                val toLabel = state.component(toId)?.label ?: toId
                if (warning != null) {
                    showSnack(warning, action = "撤销")
                } else {
                    showHint(
                        "已连接 $fromLabel.${if (fromA) "A" else "B"}—" +
                            "$toLabel.${if (toA) "A" else "B"}"
                    )
                }
            }
        }
        pendingTerminal = null
    }

    fun onTerminalTap(componentId: String, isA: Boolean) {
        if (editorState.value.component(componentId) == null) {
            pendingTerminal = null
            return
        }
        val pending = pendingTerminal
        if (pending != null && editorState.value.component(pending.first) == null) {
            pendingTerminal = null
            showHint("起始元件已删除，重新选端子")
            return
        }
        val tappedLabel = editorState.value.component(componentId)?.label ?: componentId
        when {
            pending == null -> {
                pendingTerminal = componentId to isA
                showHint(
                    "待连 $tappedLabel.${if (isA) "A" else "B"}：点另一端子",
                    LabHintScope.PENDING,
                    pendingHintOwner(componentId, isA)
                )
            }
            pending.first == componentId && pending.second == isA -> {
                pendingTerminal = null
                clearHint()
            }
            else -> connectTerminals(pending.first, pending.second, componentId, isA)
        }
    }

    fun requestDeleteComponent(id: String) {
        val label = editorState.value.component(id)?.label ?: id
        pushHistory()
        deletingIds = deletingIds + id
        if (selectedId == id) {
            selectedId = null
            if (sheet == LabSheet.PARAM) sheet = LabSheet.NONE
        }
        if (pendingTerminal?.first == id) pendingTerminal = null
        showSnack("已删除 $label 及其导线。", action = "撤销")
    }

    fun requestDeleteWire(id: String) {
        pushHistory()
        deletingWireIds = deletingWireIds + id
        if (selectedWireId == id) {
            selectedWireId = null
            if (sheet == LabSheet.WIRE) sheet = LabSheet.NONE
        }
        showSnack("已删除导线。", action = "撤销")
    }

    fun finishCoach() {
        coachStep = null
        runCatching {
            context.getSharedPreferences("circuit_lab", 0).edit()
                .putBoolean("lab_guide_seen", true).apply()
        }
    }

    fun openSheet(target: LabSheet, tier: Int = 1) {
        sheet = if (sheet == target) LabSheet.NONE else target
        sheetTier = tier
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding()
        ) {
            // ================= 56dp 顶栏 =================
            Row(
                Modifier.fillMaxWidth().height(56.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "电路实验室",
                        style = MaterialTheme.typography.titleMedium,
                        color = LabColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(
                        experimentName.ifBlank { "未命名实验" } + "  ✎",
                        style = MaterialTheme.typography.labelMedium,
                        color = LabColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { editingName = true }
                            .padding(vertical = 2.dp)
                    )
                }
                key(historyTick) {
                    IconCircle(Icons.AutoMirrored.Filled.Undo, "撤销", enabled = history.canUndo) { undo() }
                    IconCircle(Icons.AutoMirrored.Filled.Redo, "重做", enabled = history.canRedo) { redo() }
                }
                IconCircle(Icons.Filled.MoreVert, "更多") { showMoreMenu = !showMoreMenu }
            }

            // ================= 画布：铺满剩余空间（≥65%） =================
            Box(
                Modifier.fillMaxWidth().weight(1f)
                    .padding(horizontal = 8.dp)
                    .onGloballyPositioned {
                        canvasRootPos = it.positionInRoot()
                        canvasSizePx = it.size
                    }
            ) {
                CircuitCanvas(
                    circuit = circuit,
                    solution = solution,
                    positions = positions,
                    highlightedIds = uncertainIds,
                    selectedId = selectedId,
                    showValues = showValues,
                    showLabels = showLabels,
                    showGrid = showGrid,
                    wiringMode = wiringMode,
                    pendingTerminal = pendingTerminal,
                    explicitWires = canvasWires,
                    selectedWireId = selectedWireId,
                    placementActive = placingType != null,
                    animationEnabled = animEnabled,
                    animationRunning = animRunning,
                    animationSpeed = animSpeed,
                    stepSignal = stepSignal,
                    resetSignal = resetSignal,
                    viewportResetSignal = viewportResetSignal,
                    fitSignal = fitSignal,
                    focusComponentId = selectedId,
                    focusSignal = focusSignal,
                    // Sheet 覆盖画布底部的近似比例（底部栏高度与画布占比大致抵消）
                    focusBottomInsetFraction = sheetFraction.coerceIn(0f, 0.92f),
                    changedComponentId = changedId,
                    changedSignal = changedSignal,
                    // 故障/放置提示由顶部状态胶囊+单行提示承担，不进电路区域（L09）
                    showStatusOverlays = false,
                    layoutMode = if (rectangularLayout) {
                        SceneLayoutMode.RECTANGULAR_LOOP
                    } else {
                        SceneLayoutMode.KEEP_POSITIONS
                    },
                    orientations = orientations,
                    onUnplacedLabelsChanged = { unplacedLabelCount = it.size },
                    onRectangularLayoutSync = { syncedPositions, syncedOrientations ->
                        // 矩形整理结果回写归一化坐标+朝向（不进历史栈，撤销仍回整理前）
                        orientations = syncedOrientations
                        rectangularLayout = false
                        val cur = editorState.value
                        editorState.value = cur.copy(
                            components = cur.components.map { c ->
                                syncedPositions[c.id]?.let { pos ->
                                    c.copy(x = pos.x, y = pos.y)
                                } ?: c
                            }
                        )
                    },
                    deletingIds = deletingIds,
                    deletingWireIds = deletingWireIds,
                    connectedTerminalKeys = connectedKeys,
                    modifier = Modifier.fillMaxSize(),
                    onComponentClick = { id ->
                        selectedId = id
                        selectedWireId = null
                        sheet = LabSheet.PARAM
                        sheetTier = 1
                        val c = editorState.value.component(id)
                        if (c != null && c.confidence.isFinite() && c.confidence < 0.8) {
                            showHint(
                                "${c.label} 识别待确认（${(c.confidence * 100).toInt()}%）",
                                LabHintScope.SELECTION, id
                            )
                        } else {
                            showHint("已选中 ${c?.label ?: id}", LabHintScope.SELECTION, id)
                        }
                    },
                    onTerminalClick = { id, isA -> onTerminalTap(id, isA) },
                    onTerminalDragConnect = { fromId, fromA, toId, toA ->
                        connectTerminals(fromId, fromA, toId, toA)
                    },
                    onComponentDrag = { id, pos ->
                        if (dragHistoryFor != id) {
                            pushHistory()
                            dragHistoryFor = id
                        }
                        if (pos.x.isFinite() && pos.y.isFinite()) {
                            val cur = editorState.value.component(id)
                            if (cur != null) {
                                val nx = snapToGrid(pos.x).coerceIn(0.04f, 0.96f)
                                val ny = snapToGrid(pos.y).coerceIn(0.05f, 0.95f)
                                if (nx != cur.x || ny != cur.y) {
                                    editorState.value = editorState.value.withComponent(
                                        cur.copy(x = nx, y = ny)
                                    )
                                }
                            }
                        }
                    },
                    onComponentDragEnd = { dragHistoryFor = null },
                    onRheostatDrag = { id, value ->
                        if (dragHistoryFor != id) {
                            pushHistory()
                            dragHistoryFor = id
                        }
                        val cur = editorState.value.component(id)
                        if (cur != null && value.isFinite()) {
                            val quantized = (kotlin.math.round(
                                value.coerceIn(0.0, 1.0) * 500.0
                            ) / 500.0)
                            if (quantized != cur.sliderPosition) {
                                editorState.value = editorState.value.withComponent(
                                    cur.copy(sliderPosition = quantized)
                                )
                                // 变阻器滑片双向联动：画布拖动同步参数 Sheet 滑杆
                                changedId = id
                                changedSignal++
                                // 接入阻值由画布滑片气泡显示（4.7），不再刷顶部提示
                            }
                            if (selectedId != id) selectedId = id
                        }
                    },
                    onWireClick = { id ->
                        selectedWireId = id
                        selectedId = null
                        sheet = LabSheet.WIRE
                        sheetTier = 0
                        val w = editorState.value.wires.firstOrNull { it.id == id }
                        val fromLabel = w?.let {
                            editorState.value.component(it.fromComponent)?.label
                        } ?: ""
                        val toLabel = w?.let {
                            editorState.value.component(it.toComponent)?.label
                        } ?: ""
                        showHint("已选中导线 $fromLabel—$toLabel", LabHintScope.WIRE_SELECTION, id)
                    },
                    onCanvasTapAt = { pos ->
                        placingType?.let { type -> addComponentAt(type, pos.x, pos.y) }
                    },
                    onBackgroundClick = {
                        if (wiringMode) {
                            // 连线模式：点空白退出（4.6），提示随模式立即清掉
                            wiringMode = false
                            pendingTerminal = null
                            clearHint()
                        } else {
                            selectedId = null
                            selectedWireId = null
                            pendingTerminal = null
                            if (sheet == LabSheet.PARAM || sheet == LabSheet.WIRE) {
                                sheet = LabSheet.NONE
                            }
                        }
                    }
                )

                // 画布顶部：状态胶囊 + 右侧单行提示（≤24 字、3 秒淡出，
                // 永不进入电路区域，L09）。短路等持续状态由胶囊本身承担。
                Row(
                    Modifier.align(Alignment.TopStart).fillMaxWidth()
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusPill(status)
                    // 全限定调用：Column→Box 嵌套内 ColumnScope 扩展会抢占重载
                    androidx.compose.animation.AnimatedVisibility(
                        visible = hintState != null,
                        enter = fadeIn(tween(200)),
                        exit = fadeOut(tween(300))
                    ) {
                        val shape = RoundedCornerShape(999.dp)
                        Box(
                            Modifier.clip(shape)
                                .background(Tokens.Colors.Background.copy(alpha = 0.85f))
                                .border(1.dp, Tokens.Colors.Outline, shape)
                                .padding(horizontal = 11.dp, vertical = 7.dp)
                        ) {
                            Text(
                                hintState?.text ?: "",
                                style = Tokens.Type.caption,
                                color = if (hintState?.scope == LabHintScope.WARNING) {
                                    LabColors.Danger
                                } else LabColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                // 右下适应/网格小图标按钮（44dp 触控）
                Row(
                    Modifier.align(Alignment.BottomEnd).padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 操作回显不再提示（L09）：适应/网格结果本身可见
                    CanvasIconButton("适应视图", active = false) { fitSignal++ }
                    CanvasIconButton("网格", active = showGrid) { showGrid = !showGrid }
                }
            }

            // ================= 底部操作栏（4.6，关闭 L10） =================
            // 四键等宽、触控 ≥48dp、图标 24dp + 12sp 文字；运行·暂停显示
            // 当前状态（运行中 ⏸ 主色 / 已暂停 ▶，不常驻蓝框），暂停时
            // 旁边出现单步（五键等宽），重置在长按与溢出菜单。
            Row(
                Modifier.fillMaxWidth().height(64.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomAction(
                    icon = Icons.Filled.Build, label = "工具箱",
                    active = sheet == LabSheet.TOOLBOX,
                    modifier = Modifier.weight(1f)
                ) { openSheet(LabSheet.TOOLBOX, tier = 1) }
                BottomAction(
                    icon = Icons.Filled.Share, label = "连线",
                    active = wiringMode,
                    modifier = Modifier.weight(1f)
                ) {
                    wiringMode = !wiringMode
                    if (wiringMode) {
                        showHint("连线模式：拖动端子", LabHintScope.WIRING)
                    } else {
                        pendingTerminal = null
                        clearHint()
                    }
                }
                BottomAction(
                    icon = if (animRunning) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    label = if (animRunning) "运行中" else "已暂停",
                    active = false,
                    iconTint = if (animRunning) LabColors.Primary else LabColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                    onLongClick = {
                        resetSignal++
                        animRunning = true
                    }
                ) { animRunning = !animRunning }
                if (!animRunning) {
                    BottomAction(
                        icon = Icons.Filled.SkipNext, label = "单步",
                        active = false,
                        modifier = Modifier.weight(1f)
                    ) { stepSignal++ }
                }
                BottomAction(
                    icon = Icons.Filled.List, label = "详情",
                    active = sheet == LabSheet.DETAILS,
                    modifier = Modifier.weight(1f)
                ) {
                    // 每次打开详情默认进「读数」（4.10）；菜单保存/载入直达仿真页
                    if (sheet != LabSheet.DETAILS) detailsTab = 0
                    openSheet(LabSheet.DETAILS, tier = 1)
                }
            }
        }

        // ================= BottomSheet 覆盖层（不改变画布尺寸） =================
        val animatedFraction by animateFloatAsState(
            targetValue = when (displayedSheet) {
                LabSheet.PARAM, LabSheet.DETAILS -> when (sheetTier) {
                    0 -> 0.30f
                    2 -> 0.95f
                    else -> 0.50f
                }
                LabSheet.TOOLBOX -> 0.55f
                LabSheet.WIRE -> 0.30f
                LabSheet.NONE -> 0.50f
            },
            animationSpec = tween(280),
            label = "sheetFraction"
        )
        AnimatedVisibility(
            visible = sheet != LabSheet.NONE,
            enter = slideInVertically(tween(300)) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            LabBottomSheet(
                heightFraction = animatedFraction,
                // 工具箱高度随内容自适应、去底部空白（4.9）；其余抽屉三档
                wrapContent = displayedSheet == LabSheet.TOOLBOX,
                onTierDelta = { delta ->
                    when {
                        // 工具箱已是内容全高：上拉无更高档，下拉直接关闭
                        displayedSheet == LabSheet.TOOLBOX && delta < 0 ->
                            sheet = LabSheet.NONE
                        displayedSheet == LabSheet.TOOLBOX -> Unit
                        delta > 0 -> sheetTier = (sheetTier + 1).coerceAtMost(2)
                        delta < 0 && sheetTier > 0 -> sheetTier--
                        delta < 0 -> sheet = LabSheet.NONE
                    }
                },
                onDismiss = { sheet = LabSheet.NONE }
            ) {
                when (displayedSheet) {
                    LabSheet.TOOLBOX -> ToolboxContent(
                        placingType = placingType,
                        wiringMode = wiringMode,
                        onPickType = { type ->
                            if (type == ComponentType.WIRE) {
                                wiringMode = !wiringMode
                                sheet = LabSheet.NONE
                                if (wiringMode) {
                                    showHint("连线模式：拖动端子", LabHintScope.WIRING)
                                } else {
                                    pendingTerminal = null
                                    clearHint()
                                }
                            } else {
                                placingType = if (placingType == type) null else type
                                if (placingType != null) {
                                    selectedId = null
                                    selectedWireId = null
                                    sheet = LabSheet.NONE
                                    showHint(
                                        "放置${typeName(type)}：点画布",
                                        LabHintScope.PLACING
                                    )
                                } else {
                                    clearHint()
                                }
                            }
                        },
                        onDropType = { type, rootPos ->
                            val inCanvas = canvasSizePx.width > 0 &&
                                canvasSizePx.height > 0 &&
                                rootPos.x >= canvasRootPos.x &&
                                rootPos.x <= canvasRootPos.x + canvasSizePx.width &&
                                rootPos.y >= canvasRootPos.y &&
                                rootPos.y <= canvasRootPos.y + canvasSizePx.height
                            if (inCanvas) {
                                addComponentAt(
                                    type,
                                    (rootPos.x - canvasRootPos.x) / canvasSizePx.width,
                                    (rootPos.y - canvasRootPos.y) / canvasSizePx.height
                                )
                            } else {
                                addComponentAt(type, 0.5f, 0.45f)
                            }
                        },
                    )
                    LabSheet.PARAM -> {
                        val selected = selectedId?.let { editor.component(it) }
                        if (selected != null) {
                            ParameterPanel(
                                component = selected,
                                resultVoltage = solution.results[selected.id]?.voltage,
                                resultCurrent = solution.results[selected.id]?.current,
                                resultPower = solution.results[selected.id]?.power,
                                connectedCount = editor.connectedTerminalCount(selected.id),
                                shortCircuit = solution.fault == CircuitFault.SHORT_CIRCUIT,
                                onParam = { key, transform ->
                                    updateParam(selected.id, key, transform)
                                },
                                onToggleSwitch = {
                                    commit(
                                        editorState.value.withComponent(
                                            selected.copy(closed = !selected.closed)
                                        )
                                    )
                                    changedId = selected.id
                                    changedSignal++
                                },
                                onDelete = { requestDeleteComponent(selected.id) },
                                onClose = {
                                    selectedId = null
                                    sheet = LabSheet.NONE
                                }
                            )
                        }
                    }
                    LabSheet.WIRE -> {
                        val selectedWire = selectedWireId?.let { id ->
                            editor.wires.firstOrNull { it.id == id }
                        }
                        if (selectedWire != null) {
                            val fromLabel = editor.component(selectedWire.fromComponent)?.label
                                ?: selectedWire.fromComponent
                            val toLabel = editor.component(selectedWire.toComponent)?.label
                                ?: selectedWire.toComponent
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                                    .padding(bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "导线 $fromLabel.${if (selectedWire.fromTerminalA) "A" else "B"} — " +
                                                "$toLabel.${if (selectedWire.toTerminalA) "A" else "B"}",
                                            color = LabColors.TextPrimary,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
                                                "这条导线可能参与短接，删除后重新求解。"
                                            } else {
                                                "导线电阻为 0，两端等电势；删除只断开这一处连接。"
                                            },
                                            color = LabColors.TextSecondary,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                    LabChip("删除导线", danger = true) {
                                        requestDeleteWire(selectedWire.id)
                                    }
                                    IconCircle(Icons.Filled.Close, "关闭导线面板") {
                                        selectedWireId = null
                                        sheet = LabSheet.NONE
                                    }
                                }
                            }
                        }
                    }
                    LabSheet.DETAILS -> DetailsContent(
                        tab = detailsTab,
                        onTab = { detailsTab = it },
                        experimentName = experimentName,
                        status = status,
                        editor = editor,
                        solution = solution,
                        reasoning = reasoning,
                        structureLines = structureLines,
                        animRunning = animRunning,
                        animEnabled = animEnabled,
                        animSpeed = animSpeed,
                        selectedId = selectedId,
                        experiments = experiments,
                        saveFeedback = saveFeedback,
                        onNameChange = { experimentName = it.take(50) },
                        onToggleRunning = { animRunning = !animRunning },
                        onStep = { animRunning = false; stepSignal++ },
                        onResetSim = { resetSignal++; animRunning = true },
                        onToggleAnim = { animEnabled = !animEnabled },
                        onSpeed = { animSpeed = it; animEnabled = true },
                        onSelectComponent = { id ->
                            // 读数点行（4.10）：留在详情页高亮该元件，
                            // 相机平移到抽屉上方未遮挡区（focus 副作用触发）
                            selectedId = id
                            selectedWireId = null
                            focusSignal++
                        },
                        onDeleteWire = { requestDeleteWire(it) },
                        onSave = {
                            val name = experimentName.ifBlank { "我的实验" }
                            runCatching {
                                onSaveExperiment(name, editorState.value.encode())
                            }.onSuccess {
                                saveFeedback = "已保存实验「$name」。"
                                showSnack("已保存实验「$name」。")
                            }.onFailure {
                                saveFeedback = "保存失败，请重试。"
                                showSnack("保存失败，请重试。")
                            }
                        },
                        onLoad = { name, json ->
                            runCatching { EditorState.decode(json) }
                                .onSuccess { loaded ->
                                    commit(loaded)
                                    selectedId = null
                                    selectedWireId = null
                                    pendingTerminal = null
                                    placingType = null
                                    experimentName = name.take(50)
                                    saveFeedback = "已载入实验「$name」。"
                                    sheet = LabSheet.NONE
                                }
                                .onFailure {
                                    saveFeedback = "实验「$name」数据损坏，无法载入。"
                                    showSnack("实验「$name」数据损坏，无法载入。")
                                }
                        },
                        onClose = { sheet = LabSheet.NONE }
                    )
                    LabSheet.NONE -> Unit
                }
            }
        }

        // ================= Snackbar（非法连接警告/保存/删除，可撤销） =================
        AnimatedVisibility(
            visible = snackText != null,
            enter = slideInVertically(tween(240)) { it / 2 } + fadeIn(tween(180)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 68.dp)
        ) {
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.clip(shape)
                    .background(Tokens.Colors.SnackbarSurface.copy(alpha = 0.97f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), shape)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    snackText ?: "",
                    color = LabColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f, fill = false)
                )
                snackAction?.let { action ->
                    Text(
                        action,
                        color = Tokens.Colors.Selected,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable {
                            if (action == "撤销") undo()
                            snackText = null
                            snackAction = null
                        }.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // ================= 溢出菜单（4.8，关闭 L11） =================
        // 分组玻璃/实底圆角面板：圆角 16dp、不透明度 0.96、1dp 描边、
        // 宽度 ≤72% 屏宽；开关类用 Switch（不再隐藏/显示文案翻转），
        // 速度三段控件占一行；危险区在分隔线下，清空须二次确认。
        AnimatedVisibility(
            visible = showMoreMenu,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(120))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable { showMoreMenu = false }
                    .padding(top = 64.dp, end = 12.dp, bottom = 12.dp),
                contentAlignment = Alignment.TopEnd
            ) {
                LabOverflowMenu(
                    showLabels = showLabels,
                    showValues = showValues,
                    unplacedLabelCount = unplacedLabelCount,
                    showGrid = showGrid,
                    animEnabled = animEnabled,
                    animSpeed = animSpeed,
                    onToggleLabels = { showLabels = it },
                    onToggleValues = { showValues = it },
                    onToggleGrid = { showGrid = it },
                    onFitView = { showMoreMenu = false; fitSignal++ },
                    onToggleAnim = { animEnabled = it },
                    onSpeed = { animSpeed = it; animEnabled = true },
                    onResetSim = {
                        showMoreMenu = false
                        resetSignal++
                        animRunning = true
                    },
                    onAutoArrange = {
                        showMoreMenu = false
                        pushHistory()
                        rectangularLayout = true
                        viewportResetSignal++
                    },
                    onGuide = { showMoreMenu = false; coachStep = 0 },
                    onLegend = { showMoreMenu = false; showLegend = true },
                    onExample = {
                        showMoreMenu = false
                        commit(defaultDemo())
                        rectangularLayout = true
                        selectedId = null; selectedWireId = null
                        pendingTerminal = null; placingType = null
                        sheet = LabSheet.NONE
                        experimentName = "示例实验 · 串联"
                    },
                    onSaveLoad = {
                        showMoreMenu = false
                        detailsTab = 2 // 仿真页含保存/载入
                        sheet = LabSheet.DETAILS; sheetTier = 1
                    },
                    onClearRequest = {
                        showMoreMenu = false
                        showClearConfirm = true
                    }
                )
            }
        }

        // ================= 清空二次确认（4.8） =================
        AnimatedVisibility(
            visible = showClearConfirm,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(120))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable { showClearConfirm = false },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Tokens.Colors.Surface)
                        .border(1.dp, Tokens.Colors.Outline, RoundedCornerShape(16.dp))
                        .clickable(
                            interactionSource = remember {
                                androidx.compose.foundation.interaction.MutableInteractionSource()
                            },
                            indication = null
                        ) {}
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "清空画布？",
                        style = MaterialTheme.typography.titleMedium,
                        color = LabColors.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "将删除全部元件和导线。清空后 5 秒内可在底部撤销。",
                        style = Tokens.Type.body,
                        color = LabColors.TextSecondary
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LabChip("取消") { showClearConfirm = false }
                        Spacer(Modifier.width(8.dp))
                        LabChip("清空", danger = true) {
                            showClearConfirm = false
                            commit(EditorState())
                            selectedId = null; selectedWireId = null
                            pendingTerminal = null; placingType = null
                            sheet = LabSheet.NONE
                            experimentName = "未命名实验"
                            showSnack("已清空画布", action = "撤销", durationMs = 5000L)
                        }
                    }
                }
            }
        }

        // ================= 改名浮层（不撑高 56dp 顶栏） =================
        AnimatedVisibility(
            visible = editingName,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable { editingName = false },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Tokens.Colors.CardSurface)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = remember {
                                androidx.compose.foundation.interaction.MutableInteractionSource()
                            },
                            indication = null
                        ) {}
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "实验名称",
                        style = MaterialTheme.typography.titleMedium,
                        color = LabColors.TextPrimary
                    )
                    OutlinedTextField(
                        value = experimentName,
                        onValueChange = { experimentName = it.take(50) },
                        singleLine = true,
                        label = { Text("名称") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LabChip("取消") { editingName = false }
                        Spacer(Modifier.width(8.dp))
                        LabChip("确定") { editingName = false }
                    }
                }
            }
        }

        // ================= 图例（视觉状态词表，菜单入口，P3 菜单精修时保留） =================
        AnimatedVisibility(
            visible = showLegend,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable { showLegend = false },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Tokens.Colors.Surface)
                        .border(1.dp, Tokens.Colors.Outline, RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = remember {
                                androidx.compose.foundation.interaction.MutableInteractionSource()
                            },
                            indication = null
                        ) {}
                        .padding(18.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "图例",
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconCircle(Icons.Filled.Close, "关闭图例") { showLegend = false }
                    }
                    LEGEND_ENTRIES.forEachIndexed { index, entry ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            LegendSwatch(index)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    entry.title,
                                    style = Tokens.Type.body,
                                    color = LabColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    entry.description,
                                    style = Tokens.Type.caption,
                                    color = LabColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        // ================= 6 步 CoachMark =================
        val coach = coachStep
        AnimatedVisibility(
            visible = coach != null,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(180))
        ) {
            if (coach != null) {
                CoachMarkOverlay(
                    step = coach.coerceIn(0, COACH_STEPS.lastIndex),
                    onSkip = { finishCoach() },
                    onPrev = { coachStep = (coach - 1).coerceAtLeast(0) },
                    onNext = {
                        if (coach >= COACH_STEPS.lastIndex) finishCoach()
                        else coachStep = coach + 1
                    }
                )
            }
        }
    }
}

// ==================== BottomSheet 外壳（覆盖画布，三档拖拽） =================

/**
 * 覆盖式 BottomSheet（4.9，关闭 L12）：背景不透明实底，画布文字与底栏
 * 图标一律不透出；抽屉贴底打开且高度恒大于底栏，底栏被完整覆盖，
 * 不出现幽灵图标。高度三档：收起摘要 / 半屏（≤50%）/ 全屏，由
 * [heightFraction] 驱动；[wrapContent] 时（工具箱）高度随内容自适应、
 * 去底部空白。拖手柄上/下切档，摘要档再下拉关闭；点手柄升一档。
 */
@Composable
private fun LabBottomSheet(
    heightFraction: Float,
    wrapContent: Boolean = false,
    onTierDelta: (Int) -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    var dragTotal by remember { mutableFloatStateOf(0f) }
    val latestOnTierDelta by androidx.compose.runtime.rememberUpdatedState(onTierDelta)
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val sizeModifier = if (wrapContent) {
        Modifier.fillMaxWidth()
    } else {
        Modifier.fillMaxWidth().fillMaxHeight(heightFraction.coerceIn(0.15f, 0.97f))
    }
    Column(
        sizeModifier
            .clip(shape)
            .background(Tokens.Colors.Background)
            .border(1.dp, Tokens.Colors.Outline, shape)
    ) {
        Box(
            Modifier.fillMaxWidth().height(30.dp)
                .clickable { latestOnTierDelta(1) }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { dragTotal = 0f },
                        onDragEnd = {
                            when {
                                dragTotal < -56f -> latestOnTierDelta(1)
                                dragTotal > 56f -> latestOnTierDelta(-1)
                            }
                            dragTotal = 0f
                        },
                        onDragCancel = { dragTotal = 0f },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            dragTotal += dragAmount
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.width(44.dp).height(5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Tokens.Colors.TextTertiary.copy(alpha = 0.6f))
            )
        }
        if (wrapContent) {
            Box(Modifier.fillMaxWidth()) { content() }
        } else {
            Box(Modifier.fillMaxWidth().weight(1f)) { content() }
        }
    }
}

// ==================== 工具箱（工具一行 + 7 元件 3 列，4.9） =================

@Composable
private fun ToolboxContent(
    placingType: ComponentType?,
    wiringMode: Boolean,
    onPickType: (ComponentType) -> Unit,
    onDropType: (ComponentType, Offset) -> Unit
) {
    Column(
        Modifier.fillMaxWidth().heightIn(max = 560.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column {
            Text(
                "元件工具箱",
                color = LabColors.TextPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                "点选后在画布放置，或拖进画布",
                color = LabColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        // 「连线」是模式不是元件：移出网格，单独一行「工具」
        Text(
            "工具",
            color = LabColors.TextTertiary,
            style = Tokens.Type.caption,
            fontWeight = FontWeight.SemiBold
        )
        WiringToolRow(active = wiringMode) { onPickType(ComponentType.WIRE) }
        Text(
            "元件",
            color = LabColors.TextTertiary,
            style = Tokens.Type.caption,
            fontWeight = FontWeight.SemiBold
        )
        val componentTypes = ComponentType.entries.filter { it != ComponentType.WIRE }
        for (rowTypes in componentTypes.chunked(3)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (type in rowTypes) {
                    ToolItem(
                        type = type,
                        active = placingType == type,
                        modifier = Modifier.weight(1f).height(92.dp),
                        onTap = { onPickType(type) },
                        onDropAtRoot = { rootPos -> onDropType(type, rootPos) }
                    )
                }
                repeat(3 - rowTypes.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        // 示例/自动整理/清空已收进溢出菜单，工具箱不再放快捷按钮（4.9）
    }
}

/** 工具箱「工具」行：连线模式开关（点选进/出连线模式，不拖放）。 */
@Composable
private fun WiringToolRow(active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val accent = typeAccent(ComponentType.WIRE)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .clip(shape)
            .background(
                if (active) accent.copy(alpha = 0.20f)
                else Tokens.Colors.SurfaceVariant
            )
            .border(
                if (active) 1.6.dp else 1.dp,
                if (active) accent else Tokens.Colors.Outline,
                shape
            )
            .clickable { runCatching { onClick() } }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToolIcon(ComponentType.WIRE, accent, Modifier.size(width = 64.dp, height = 36.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "连线",
                color = LabColors.TextPrimary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                "拖动或点选两个端子",
                color = LabColors.TextTertiary,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
        Text(
            if (active) "已开启" else "未开启",
            color = if (active) accent else LabColors.TextTertiary,
            style = Tokens.Type.caption,
            fontWeight = FontWeight.SemiBold
        )
    }
}

// ==================== 实验详情分段页（读数 / 说明 / 仿真，4.10） =================

/**
 * 详情抽屉三页（关闭 L14–L16）：页签「读数·说明·仿真」默认读数，
 * 页签栏吸顶、内容从其下方 8dp 开始不被压。
 * 取舍：单步/重置与底栏（暂停时单步、长按重置）及菜单「重置模拟」
 * 存在入口重复，但仿真页按规格保留完整控制——底栏是画布操作时的
 * 快捷入口，仿真页是集中设置面，两处共用同一状态不冲突。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsContent(
    tab: Int,
    onTab: (Int) -> Unit,
    experimentName: String,
    status: LabStatus,
    editor: EditorState,
    solution: CircuitSolution,
    reasoning: List<String>,
    structureLines: List<String>,
    animRunning: Boolean,
    animEnabled: Boolean,
    animSpeed: Float,
    selectedId: String?,
    experiments: List<Pair<String, String>>,
    saveFeedback: String?,
    onNameChange: (String) -> Unit,
    onToggleRunning: () -> Unit,
    onStep: () -> Unit,
    onResetSim: () -> Unit,
    onToggleAnim: () -> Unit,
    onSpeed: (Float) -> Unit,
    onSelectComponent: (String) -> Unit,
    onDeleteWire: (String) -> Unit,
    onSave: () -> Unit,
    onLoad: (String, String) -> Unit,
    onClose: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        // 吸顶区：标题 + 页签栏，实底背景，滚动内容从其下方开始
        Column(Modifier.fillMaxWidth().background(Tokens.Colors.Background)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "实验详情",
                        style = MaterialTheme.typography.titleLarge,
                        color = LabColors.TextPrimary
                    )
                    Text(
                        "${experimentName.ifBlank { "未命名实验" }} · ${status.text}",
                        color = status.color,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconCircle(Icons.Filled.Close, "关闭实验详情") { onClose() }
            }
            Spacer(Modifier.height(10.dp))
            SegmentedRow(
                labels = listOf("读数", "说明", "仿真"),
                selected = tab,
                onSelect = onTab,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier.fillMaxWidth().weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (tab) {
                0 -> ReadingsTable(
                    editor = editor,
                    solution = solution,
                    selectedId = selectedId,
                    onSelectComponent = onSelectComponent
                )
                1 -> ExplanationCards(
                    reasoning = reasoning,
                    structureLines = structureLines,
                    editor = editor,
                    onDeleteWire = onDeleteWire
                )
                else -> {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column {
                            Text(
                                "模拟控制",
                                style = MaterialTheme.typography.titleMedium,
                                color = LabColors.TextPrimary
                            )
                            Spacer(Modifier.height(10.dp))
                            // 按钮行自动换行，不横向溢出、不裁切（L14）
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LabChip(if (animRunning) "暂停" else "运行") {
                                    onToggleRunning()
                                }
                                LabChip("单步") { onStep() }
                                LabChip("重置模拟") { onResetSim() }
                            }
                            Spacer(Modifier.height(12.dp))
                            MenuSwitchRow(
                                icon = Icons.Filled.Bolt,
                                label = "电流动画",
                                checked = animEnabled,
                                onCheckedChange = { onToggleAnim() }
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "动画速度",
                                color = LabColors.TextSecondary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.height(6.dp))
                            SegmentedRow(
                                labels = listOf("0.5×", "1×", "1.75×"),
                                selected = when (animSpeed) {
                                    0.5f -> 0
                                    1.75f -> 2
                                    else -> 1
                                },
                                onSelect = { i ->
                                    onSpeed(listOf(0.5f, 1f, 1.75f)[i.coerceIn(0, 2)])
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column {
                            Text(
                                "保存 / 载入实验",
                                style = MaterialTheme.typography.titleMedium,
                                color = LabColors.TextPrimary
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = experimentName,
                                    onValueChange = onNameChange,
                                    label = { Text("实验名称") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                LabChip("保存") { onSave() }
                            }
                            saveFeedback?.let { feedback ->
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    feedback, color = LabColors.Primary,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            if (experiments.isNotEmpty()) {
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    "已保存实验",
                                    color = LabColors.TextPrimary,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(8.dp))
                                for ((name, json) in experiments.take(100)) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            name.take(50),
                                            color = LabColors.TextSecondary,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        LabChip("载入") { onLoad(name, json) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 读数页（L15）：四列表格「元件 | 电压 V | 电流 A | 功率 W」，
 * 数值右对齐等宽数字，单位只在列头、不拆行；类型用小图标，
 * 不再「电源（电源）」；开关行标闭合/断开，电表行标示数；
 * 点一行高亮画布元件并平移相机到可见处（回调处理）。
 */
@Composable
private fun ReadingsTable(
    editor: EditorState,
    solution: CircuitSolution,
    selectedId: String?,
    onSelectComponent: (String) -> Unit
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column {
            Text(
                "实时计算结果",
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary
            )
            Spacer(Modifier.height(8.dp))
            if (editor.components.isEmpty()) {
                Text("画布上还没有元件。", color = LabColors.TextSecondary)
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "元件",
                        color = LabColors.TextTertiary,
                        style = Tokens.Type.caption,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1.7f)
                    )
                    for (head in listOf("电压 V", "电流 A", "功率 W")) {
                        Text(
                            head,
                            color = LabColors.TextTertiary,
                            style = Tokens.Type.caption,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                HorizontalDivider(color = Tokens.Colors.Outline)
                val numberStyle = Tokens.Type.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum"
                )
                for (c in editor.components) {
                    val r = solution.results[c.id]
                    val selected = c.id == selectedId
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) Tokens.Colors.SelectedContainer
                                else Color.Transparent
                            )
                            .clickable { onSelectComponent(c.id) }
                            .padding(horizontal = 6.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            Modifier.weight(1.7f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ToolIcon(
                                c.type, typeAccent(c.type),
                                Modifier.size(width = 36.dp, height = 20.dp)
                            )
                            Column {
                                Text(
                                    c.label.ifBlank { typeName(c.type) },
                                    color = LabColors.TextPrimary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = when (c.type) {
                                    ComponentType.SWITCH ->
                                        if (c.closed) "闭合" else "断开"
                                    ComponentType.VOLTMETER -> r?.let {
                                        "示数 ${fmt(abs(it.voltage))} V"
                                    }
                                    ComponentType.AMMETER -> r?.let {
                                        "示数 ${fmt(abs(it.current))} A"
                                    }
                                    else -> null
                                }
                                if (sub != null) {
                                    Text(
                                        sub,
                                        color = when {
                                            c.type == ComponentType.SWITCH && !c.closed ->
                                                Tokens.Colors.Warning
                                            c.type == ComponentType.SWITCH ->
                                                LabColors.Primary
                                            else -> LabColors.Primary
                                        },
                                        style = Tokens.Type.caption,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        val values = listOf(r?.voltage, r?.current, r?.power)
                        values.forEachIndexed { index, value ->
                            val isMeterReading =
                                (c.type == ComponentType.VOLTMETER && index == 0) ||
                                    (c.type == ComponentType.AMMETER && index == 1)
                            Text(
                                value?.let { fmt(abs(it)) } ?: "—",
                                color = if (isMeterReading) {
                                    LabColors.Primary
                                } else LabColors.TextPrimary,
                                style = numberStyle,
                                fontWeight = if (isMeterReading) {
                                    FontWeight.Bold
                                } else FontWeight.Normal,
                                maxLines = 1,
                                softWrap = false,
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            if (solution.fault != CircuitFault.NONE) {
                Spacer(Modifier.height(8.dp))
                Text(
                    when (solution.fault) {
                        CircuitFault.SHORT_CIRCUIT -> "⚠ 短路：${solution.message}"
                        CircuitFault.OPEN_CIRCUIT -> "断路：${solution.message}"
                        CircuitFault.NO_POWER_SOURCE -> "无电源：先添加电源并连成回路。"
                        CircuitFault.UNSUPPORTED -> "无法求解：${solution.message}"
                        else -> ""
                    },
                    color = if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
                        LabColors.Danger
                    } else Tokens.Colors.WireIdle,
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
    }
}

/**
 * 说明页（L16）：拆四张卡「回路类型 / 关键规律 / 电表测量对象 / 导线」，
 * 项目符号悬挂缩进；导线竖直列表每行「电源.A ─ S1.A [删除]」，
 * 删除保留原行为（requestDeleteWire，可撤销）。
 */
@Composable
private fun ExplanationCards(
    reasoning: List<String>,
    structureLines: List<String>,
    editor: EditorState,
    onDeleteWire: (String) -> Unit
) {
    val loopLines = mutableListOf<String>()
    val meterLines = mutableListOf<String>()
    val ruleLines = mutableListOf<String>()
    for (line in structureLines) {
        when {
            line.contains("电流表") || line.contains("电压表") -> meterLines += line
            line.contains("串联电路") || line.contains("并联电路") ||
                line.contains("混联") || line.contains("只有一个用电器") ||
                line.contains("没有电源") || line.contains("没有用电器") ||
                line.contains("电压") && line.contains("电源") &&
                !line.contains("开关") -> loopLines += line
            else -> ruleLines += line
        }
    }
    ExplanationCard("回路类型", loopLines.ifEmpty { listOf("暂无回路判断，先连成完整回路。") })
    GlassCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "关键规律",
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            reasoning.forEachIndexed { i, line ->
                HangingLine(marker = "${i + 1}.", text = line)
            }
            for (line in ruleLines) {
                HangingLine(marker = "·", text = line)
            }
        }
    }
    ExplanationCard(
        "电表测量对象",
        meterLines.ifEmpty { listOf("电路中没有电流表或电压表。") }
    )
    GlassCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "导线",
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            if (editor.wires.isEmpty()) {
                Text("还没有导线。", color = LabColors.TextSecondary)
            } else {
                for (wire in editor.wires) {
                    val fromLabel = editor.component(wire.fromComponent)?.label
                        ?: wire.fromComponent
                    val toLabel = editor.component(wire.toComponent)?.label
                        ?: wire.toComponent
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "$fromLabel.${if (wire.fromTerminalA) "A" else "B"} ─ " +
                                "$toLabel.${if (wire.toTerminalA) "A" else "B"}",
                            color = LabColors.TextSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        LabChip("删除", danger = true) { onDeleteWire(wire.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExplanationCard(title: String, lines: List<String>) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            for (line in lines) {
                HangingLine(marker = "·", text = line)
            }
        }
    }
}

/** 悬挂缩进一行：符号占固定宽，换行与正文首字对齐、不顶格。 */
@Composable
private fun HangingLine(marker: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            marker,
            color = LabColors.TextTertiary,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(22.dp)
        )
        Text(
            text,
            color = LabColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
    }
}

// ==================== 溢出菜单（4.8，关闭 L11） =================

/**
 * 与 App 一致的玻璃/实底圆角面板：圆角 16dp、不透明度 0.96（≥0.92）、
 * 1dp 描边、宽度 ≤72% 屏宽。分组带图标；开关类用 Switch 不翻转文案；
 * 速度三段控件占一行；危险区在分隔线下红图标红字。
 * 「重置模拟」放动画组（与电流动画/速度同属模拟控制）。
 */
@Composable
private fun LabOverflowMenu(
    showLabels: Boolean,
    showValues: Boolean,
    unplacedLabelCount: Int,
    showGrid: Boolean,
    animEnabled: Boolean,
    animSpeed: Float,
    onToggleLabels: (Boolean) -> Unit,
    onToggleValues: (Boolean) -> Unit,
    onToggleGrid: (Boolean) -> Unit,
    onFitView: () -> Unit,
    onToggleAnim: (Boolean) -> Unit,
    onSpeed: (Float) -> Unit,
    onResetSim: () -> Unit,
    onAutoArrange: () -> Unit,
    onGuide: () -> Unit,
    onLegend: () -> Unit,
    onExample: () -> Unit,
    onSaveLoad: () -> Unit,
    onClearRequest: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth(0.72f).widthIn(max = 330.dp)
            .heightIn(max = 620.dp)
            .clip(shape)
            .background(Tokens.Colors.Surface.copy(alpha = 0.96f))
            .border(1.dp, Tokens.Colors.Outline, shape)
            .clickable(
                interactionSource = remember {
                    androidx.compose.foundation.interaction.MutableInteractionSource()
                },
                indication = null
            ) {}
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp)
    ) {
        MenuGroupTitle("视图")
        MenuSwitchRow(Icons.Filled.Label, "名称标签", showLabels, onToggleLabels)
        MenuSwitchRow(
            Icons.Filled.Visibility, "数值标签", showValues, onToggleValues,
            subtitle = if (unplacedLabelCount > 0) {
                "$unplacedLabelCount 个标签放不下"
            } else null
        )
        MenuSwitchRow(Icons.Filled.GridOn, "网格", showGrid, onToggleGrid)
        MenuActionRow(Icons.Filled.CenterFocusStrong, "适应视图", onClick = onFitView)
        MenuGroupTitle("动画")
        MenuSwitchRow(Icons.Filled.Bolt, "电流动画", animEnabled, onToggleAnim)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                Icons.Filled.Speed, contentDescription = null,
                tint = LabColors.TextSecondary,
                modifier = Modifier.size(22.dp)
            )
            Text(
                "速度",
                color = LabColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.width(40.dp)
            )
            SegmentedRow(
                labels = listOf("0.5×", "1×", "1.75×"),
                selected = when (animSpeed) {
                    0.5f -> 0
                    1.75f -> 2
                    else -> 1
                },
                onSelect = { i -> onSpeed(listOf(0.5f, 1f, 1.75f)[i.coerceIn(0, 2)]) },
                modifier = Modifier.weight(1f)
            )
        }
        MenuActionRow(Icons.Filled.Refresh, "重置模拟", onClick = onResetSim)
        MenuGroupTitle("布局")
        MenuActionRow(Icons.Filled.Dashboard, "自动整理排布", onClick = onAutoArrange)
        MenuGroupTitle("帮助")
        MenuActionRow(Icons.Filled.Help, "操作引导", onClick = onGuide)
        MenuActionRow(Icons.Filled.Info, "图例", onClick = onLegend)
        MenuGroupTitle("实验")
        MenuActionRow(Icons.Filled.Science, "载入示例电路", onClick = onExample)
        MenuActionRow(Icons.Filled.Save, "保存 / 载入", onClick = onSaveLoad)
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(
            color = Tokens.Colors.Outline,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(4.dp))
        MenuActionRow(
            Icons.Filled.Delete, "清空画布",
            danger = true, onClick = onClearRequest
        )
    }
}

@Composable
private fun MenuGroupTitle(title: String) {
    Text(
        title,
        color = LabColors.TextTertiary,
        style = Tokens.Type.caption,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp)
    )
}

@Composable
private fun MenuSwitchRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable { runCatching { onCheckedChange(!checked) } }
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            icon, contentDescription = null,
            tint = LabColors.TextSecondary,
            modifier = Modifier.size(22.dp)
        )
        Column(Modifier.weight(1f)) {
            Text(
                label,
                color = LabColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = Tokens.Colors.Warning,
                    style = Tokens.Type.caption,
                    maxLines = 1
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = { runCatching { onCheckedChange(it) } },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Tokens.Colors.TextPrimary,
                checkedTrackColor = Tokens.Colors.Primary,
                uncheckedThumbColor = Tokens.Colors.TextSecondary,
                uncheckedTrackColor = Tokens.Colors.SurfaceVariant,
                uncheckedBorderColor = Tokens.Colors.Outline
            )
        )
    }
}

@Composable
private fun MenuActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable { runCatching { onClick() } }
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            icon, contentDescription = null,
            tint = if (danger) Tokens.Colors.Danger else LabColors.TextSecondary,
            modifier = Modifier.size(22.dp)
        )
        Text(
            label,
            color = if (danger) Tokens.Colors.Danger else LabColors.TextPrimary,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
    }
}

/** 分段选择行（读数/说明/仿真、速度三档共用）。 */
@Composable
private fun SegmentedRow(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.clip(shape)
            .background(Tokens.Colors.CanvasBackground.copy(alpha = 0.9f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        labels.forEachIndexed { i, label ->
            val active = i == selected
            Box(
                Modifier.weight(1f).height(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (active) Tokens.Colors.Selected.copy(alpha = 0.22f)
                        else Color.Transparent
                    )
                    .border(
                        1.dp,
                        if (active) Tokens.Colors.Selected.copy(alpha = 0.7f)
                        else Color.Transparent,
                        RoundedCornerShape(10.dp)
                    )
                    .clickable { runCatching { onSelect(i) } },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    color = if (active) LabColors.TextPrimary else LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }
    }
}

// ==================== CoachMark 6 步引导 =================

private data class CoachStepDef(
    val title: String,
    val body: String,
    val ringAlignment: Alignment,
    val ringWidthDp: Int,
    val ringHeightDp: Int
)

private val COACH_STEPS = listOf(
    CoachStepDef(
        "1 · 添加元件",
        "点底部「工具箱」，点选元件后点画布放下，也可以把元件直接拖进画布。",
        Alignment.BottomStart, 120, 64
    ),
    CoachStepDef(
        "2 · 连接导线",
        "点底部「连线」进入连线模式：拖动端子到目标端子松手（靠近自动吸附），或依次点两个端子；再点连线或点空白退出。",
        Alignment.BottomCenter, 120, 64
    ),
    CoachStepDef(
        "3 · 移动与缩放",
        "单指拖元件（自动吸附网格），拖空白平移画布，双指缩放 0.5–3 倍；右下按钮可适应视图、开关网格。",
        Alignment.Center, 180, 120
    ),
    CoachStepDef(
        "4 · 改参数",
        "点元件从底部弹出参数面板，可拖手柄在三档高度间切换；滑动变阻器的滑片也能直接在画布上拖，面板与画布双向联动、实时重算。",
        Alignment.CenterEnd, 150, 120
    ),
    CoachStepDef(
        "5 · 看状态",
        "画布顶部状态胶囊来自真实求解；颜色词表：青绿通电、灰蓝未通电、青蓝选中、橙警告/待连、红短路，更多菜单「图例」可查。",
        Alignment.TopStart, 170, 64
    ),
    CoachStepDef(
        "6 · 模拟与详情",
        "底部运行键显示当前状态，暂停时旁边有单步、长按重置；「详情」里有读数、说明、仿真三页和保存载入。",
        Alignment.BottomEnd, 150, 64
    )
)

@Composable
private fun CoachMarkOverlay(
    step: Int,
    onSkip: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    val def = COACH_STEPS[step]
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
    ) {
        // 高亮环（近似指向对应区域）
        Box(
            Modifier.align(def.ringAlignment)
                .padding(18.dp)
                .size(width = def.ringWidthDp.dp, height = def.ringHeightDp.dp)
                .border(2.dp, Tokens.Colors.Selected, RoundedCornerShape(18.dp))
        )
        Column(
            Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth().padding(horizontal = 20.dp, vertical = 76.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Tokens.Colors.CardSurface)
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(24.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    def.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = LabColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "跳过",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.clickable { onSkip() }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
            Text(
                def.body,
                color = LabColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                COACH_STEPS.indices.forEach { i ->
                    Box(
                        Modifier.size(if (i == step) 9.dp else 7.dp)
                            .clip(CircleShape)
                            .background(
                                if (i == step) Tokens.Colors.Selected
                                else Color.White.copy(alpha = 0.25f)
                            )
                    )
                }
                Spacer(Modifier.weight(1f))
                if (step > 0) LabChip("上一步") { onPrev() }
                LabChip(if (step >= COACH_STEPS.lastIndex) "开始实验" else "下一步") {
                    onNext()
                }
            }
        }
    }
}

// ==================== 底部操作栏 / 画布图标按钮 =================

/**
 * 底部操作键（4.6）：等宽由调用方 weight 保证，触控高 56dp（≥48dp），
 * 图标 24dp + 12sp 文字竖排。[active] 只用于模式/抽屉开关高亮
 * （青蓝，词表选中色）；运行·暂停不传 active，靠图标+文案+主色表状态，
 * 不常驻蓝框。[onLongClick] 供运行键长按重置。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BottomAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    iconTint: Color? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.height(56.dp)
            .clip(shape)
            .background(
                if (active) Tokens.Colors.Selected.copy(alpha = 0.20f)
                else Tokens.Colors.SurfaceVariant.copy(alpha = 0.92f)
            )
            .border(
                1.dp,
                if (active) Tokens.Colors.Selected.copy(alpha = 0.7f)
                else Tokens.Colors.Outline,
                shape
            )
            .combinedClickable(
                onClick = { runCatching { onClick() } },
                onLongClick = onLongClick?.let { { runCatching { it() } } }
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            icon, contentDescription = label,
            tint = iconTint ?: if (active) Tokens.Colors.Selected else LabColors.TextPrimary,
            modifier = Modifier.size(Tokens.Touch.icon)
        )
        Text(
            label,
            color = if (active) LabColors.TextPrimary else LabColors.TextSecondary,
            style = Tokens.Type.caption,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

/** 画布右下小图标按钮：44dp 触控，图标手绘（适应=四角框，网格=井字线）。 */
@Composable
private fun CanvasIconButton(
    description: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        Modifier.size(44.dp)
            .clip(CircleShape)
            .background(Tokens.Colors.Background.copy(alpha = 0.85f))
            .border(
                1.dp,
                if (active) Tokens.Colors.Selected.copy(alpha = 0.8f)
                else Color.White.copy(alpha = 0.14f),
                CircleShape
            )
            .clickable { runCatching { onClick() } },
        contentAlignment = Alignment.Center
    ) {
        val tint = if (active) Tokens.Colors.Selected else LabColors.TextPrimary
        Canvas(Modifier.size(22.dp)) {
            val w = 2.dp.toPx()
            if (description == "网格") {
                val step = size.width / 3f
                for (i in 1..2) {
                    drawLine(tint, Offset(step * i, 2.dp.toPx()), Offset(step * i, size.height - 2.dp.toPx()), w, StrokeCap.Round)
                    drawLine(tint, Offset(2.dp.toPx(), step * i), Offset(size.width - 2.dp.toPx(), step * i), w, StrokeCap.Round)
                }
                drawRect(
                    tint,
                    Offset(2.dp.toPx(), 2.dp.toPx()),
                    Size(size.width - 4.dp.toPx(), size.height - 4.dp.toPx()),
                    style = Stroke(w)
                )
            } else {
                // 适应：四角取景框
                val len = 7.dp.toPx()
                val l = 2.dp.toPx(); val t = 2.dp.toPx()
                val r = size.width - 2.dp.toPx(); val b = size.height - 2.dp.toPx()
                drawLine(tint, Offset(l, t + len), Offset(l, t), w, StrokeCap.Round)
                drawLine(tint, Offset(l, t), Offset(l + len, t), w, StrokeCap.Round)
                drawLine(tint, Offset(r - len, t), Offset(r, t), w, StrokeCap.Round)
                drawLine(tint, Offset(r, t), Offset(r, t + len), w, StrokeCap.Round)
                drawLine(tint, Offset(r, b - len), Offset(r, b), w, StrokeCap.Round)
                drawLine(tint, Offset(r, b), Offset(r - len, b), w, StrokeCap.Round)
                drawLine(tint, Offset(l + len, b), Offset(l, b), w, StrokeCap.Round)
                drawLine(tint, Offset(l, b), Offset(l, b - len), w, StrokeCap.Round)
            }
        }
    }
}

// ==================== 参数面板（Sheet 内容） =================

@Composable
private fun ParameterPanel(
    component: PlacedComponent,
    resultVoltage: Double?,
    resultCurrent: Double?,
    resultPower: Double?,
    connectedCount: Int,
    shortCircuit: Boolean,
    onParam: (String, (PlacedComponent) -> PlacedComponent) -> Unit,
    onToggleSwitch: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit
) {
    val c = component
    val warnings = paramWarnings(c, resultVoltage, resultCurrent, resultPower, shortCircuit)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 18.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${textbookLabel(c.label)} · ${typeName(c.type)}",
                    style = MaterialTheme.typography.titleMedium,
                    color = LabColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    when {
                        shortCircuit -> "短路状态：先断开开关或删除短接导线"
                        connectedCount == 2 -> "两端已连接 · 读数来自引擎实时求解"
                        connectedCount == 1 -> "还有一个端子未连接（空心环）"
                        else -> "尚未连接：拖它的端子到其它元件端子连线"
                    },
                    color = if (shortCircuit) LabColors.Danger else LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            LabChip("删除", danger = true) { onDelete() }
            IconCircle(Icons.Filled.Close, "关闭参数面板") { onClose() }
        }
        if (c.confidence.isFinite() && c.confidence < 0.8) {
            Spacer(Modifier.height(6.dp))
            Text(
                "识别置信度 ${(c.confidence * 100).toInt()}%，请核对类型与参数后再计算。",
                color = Tokens.Colors.Warning,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        // 读数 Tile 行（电压/电流/功率 + 类型专属）
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReadingTile("电压", resultVoltage?.let { "${fmt(abs(it))} V" } ?: "—", Modifier.weight(1f))
            ReadingTile("电流", resultCurrent?.let { "${fmt(abs(it))} A" } ?: "—", Modifier.weight(1f))
            ReadingTile("功率", resultPower?.let { "${fmt(abs(it))} W" } ?: "—", Modifier.weight(1f))
            when (c.type) {
                ComponentType.RHEOSTAT -> ReadingTile(
                    "接入阻值", "${fmt(c.maxResistance * c.sliderPosition)} Ω",
                    Modifier.weight(1f)
                )
                ComponentType.LAMP -> ReadingTile(
                    "灯丝电阻", "${fmt(c.resistance)} Ω", Modifier.weight(1f)
                )
                ComponentType.AMMETER -> ReadingTile("量程", "0–3 A", Modifier.weight(1f))
                ComponentType.VOLTMETER -> ReadingTile("量程", "0–15 V", Modifier.weight(1f))
                else -> Unit
            }
        }
        Spacer(Modifier.height(8.dp))
        when (c.type) {
            ComponentType.POWER_SOURCE -> {
                ParamSlider(
                    key = "${c.id}-voltage",
                    title = "电源电压",
                    valueText = "${fmt(c.voltage)} V",
                    value = c.voltage.toFloat(),
                    range = 0f..24f,
                    step = 0.5f,
                    unit = "V"
                ) { v ->
                    onParam("${c.id}-voltage") {
                        it.copy(voltage = roundStep(v, 0.5).coerceIn(0.0, 24.0))
                    }
                }
                Text(
                    "输出电流 ${resultCurrent?.let { fmt(abs(it)) } ?: "—"} A · " +
                        "输出功率 ${resultPower?.let { fmt(abs(it)) } ?: "—"} W" +
                        "（初中实验常用 1.5–12 V）",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.RESISTOR -> {
                ParamSlider(
                    key = "${c.id}-resistance",
                    title = "电阻阻值",
                    valueText = "${fmt(c.resistance)} Ω",
                    value = c.resistance.toFloat(),
                    range = 1f..100f,
                    step = 1f,
                    unit = "Ω"
                ) { v ->
                    onParam("${c.id}-resistance") {
                        it.copy(resistance = roundStep(v, 1.0).coerceIn(1.0, 100.0))
                    }
                }
                Text(
                    "两端电压 ${resultVoltage?.let { fmt(abs(it)) } ?: "—"} V · " +
                        "通过电流 ${resultCurrent?.let { fmt(abs(it)) } ?: "—"} A",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.LAMP -> {
                ParamSlider(
                    key = "${c.id}-ratedVoltage",
                    title = "额定电压",
                    valueText = "${fmt(c.ratedVoltage)} V",
                    value = c.ratedVoltage.toFloat(),
                    range = 1f..24f,
                    step = 0.5f,
                    unit = "V"
                ) { v ->
                    onParam("${c.id}-ratedVoltage") {
                        val rv = roundStep(v, 0.5).coerceIn(1.0, 24.0)
                        it.copy(
                            ratedVoltage = rv,
                            resistance = if (it.ratedPower > 0.01) {
                                (rv * rv / it.ratedPower).coerceIn(0.0, 1_000_000.0)
                            } else it.resistance
                        )
                    }
                }
                ParamSlider(
                    key = "${c.id}-ratedPower",
                    title = "额定功率",
                    valueText = "${fmt(c.ratedPower)} W",
                    value = c.ratedPower.toFloat(),
                    range = 0.5f..25f,
                    step = 0.5f,
                    unit = "W"
                ) { v ->
                    onParam("${c.id}-ratedPower") {
                        val rp = roundStep(v, 0.5).coerceIn(0.5, 25.0)
                        it.copy(
                            ratedPower = rp,
                            resistance = (it.ratedVoltage * it.ratedVoltage / rp)
                                .let { r ->
                                    if (r.isFinite()) r.coerceIn(0.0, 1_000_000.0)
                                    else it.resistance
                                }
                        )
                    }
                }
                val ratio = if (c.ratedPower > 0.01 && resultPower != null) {
                    abs(resultPower) / c.ratedPower
                } else 0.0
                Text(
                    "当前功率 ${resultPower?.let { fmt(abs(it)) } ?: "—"} W，" +
                        "约为额定功率的 ${(ratio * 100).toInt()}%" +
                        "（亮度按 sqrt 映射显示${if (ratio > 1.05) "，已超额定！" else ""}）；" +
                        "灯丝电阻 R=U额²/P额=${fmt(c.resistance)} Ω",
                    color = if (ratio > 1.05) LabColors.Danger else LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.RHEOSTAT -> {
                ParamSlider(
                    key = "${c.id}-slider",
                    title = "滑片位置（也可直接拖画布上的滑片）",
                    valueText = "${(c.sliderPosition * 100).toInt()}% · " +
                        "接入 ${fmt(c.maxResistance * c.sliderPosition)} Ω",
                    value = c.sliderPosition.toFloat(),
                    range = 0f..1f,
                    step = 0.05f,
                    unit = "%",
                    displayScale = 100f
                ) { v ->
                    onParam("${c.id}-slider") {
                        it.copy(
                            sliderPosition = kotlin.math.round(
                                v.toDouble().coerceIn(0.0, 1.0) * 500.0
                            ) / 500.0
                        )
                    }
                }
                ParamSlider(
                    key = "${c.id}-maxResistance",
                    title = "变阻器总阻值",
                    valueText = "${fmt(c.maxResistance)} Ω",
                    value = c.maxResistance.toFloat(),
                    range = 5f..100f,
                    step = 1f,
                    unit = "Ω"
                ) { v ->
                    onParam("${c.id}-maxResistance") {
                        it.copy(maxResistance = roundStep(v, 1.0).coerceIn(5.0, 100.0))
                    }
                }
                Text(
                    "接入阻值 = 总阻值 × 滑片位置；滑片移动时电流/电压实时重算，面板与画布双向联动。",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.SWITCH -> {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (c.closed) "开关状态：闭合（接通）" else "开关状态：断开",
                        color = if (c.closed) LabColors.Primary else Tokens.Colors.WireIdle,
                        style = MaterialTheme.typography.bodyLarge
                    )
                    LabChip(if (c.closed) "断开开关" else "闭合开关") { onToggleSwitch() }
                }
            }
            ComponentType.AMMETER -> {
                AnimatedReading(
                    label = "电流表示数",
                    value = resultCurrent?.let { abs(it) },
                    unit = "A",
                    rangeText = "量程 0–3 A，串联使用；切勿并联在电源两端（短路）。"
                )
            }
            ComponentType.VOLTMETER -> {
                AnimatedReading(
                    label = "电压表示数",
                    value = resultVoltage?.let { abs(it) },
                    unit = "V",
                    rangeText = "量程 0–15 V，并联在被测元件两端；所在支路几乎无电流。"
                )
            }
            ComponentType.WIRE -> Text(
                "旧存档导线元件：电阻为 0，把两个端子直接连通；新连线请用连线模式拖端子。画布上的导线可点选删除。",
                color = LabColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        for (warning in warnings) {
            Spacer(Modifier.height(6.dp))
            Text(
                "⚠ $warning",
                color = LabColors.Danger,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/** 参数范围/超量程检查（真实读数驱动）。 */
private fun paramWarnings(
    c: PlacedComponent,
    voltage: Double?,
    current: Double?,
    power: Double?,
    shortCircuit: Boolean
): List<String> {
    val out = mutableListOf<String>()
    if (shortCircuit) out += "电路短路，读数不可信，先排除短接。"
    when (c.type) {
        ComponentType.POWER_SOURCE -> {
            if (c.voltage > 12.0) out += "电源电压 ${fmt(c.voltage)} V 超过初中实验常用范围（≤12 V）。"
            if (c.voltage <= 0.0) out += "电源电压为 0，电路不会通电。"
            if (current != null && abs(current) > 3.0) {
                out += "输出电流 ${fmt(abs(current))} A 过大，检查是否短路或负载过小。"
            }
        }
        ComponentType.RESISTOR -> {
            if (power != null && abs(power) > 5.0) {
                out += "电阻功率 ${fmt(abs(power))} W 偏大，实际实验中会发热。"
            }
        }
        ComponentType.LAMP -> {
            if (power != null && c.ratedPower > 0.01 && abs(power) > c.ratedPower * 1.05) {
                out += "实际功率 ${fmt(abs(power))} W 超过额定 ${fmt(c.ratedPower)} W，灯泡可能烧坏。"
            }
            if (voltage != null && c.ratedVoltage > 0.01 &&
                abs(voltage) > c.ratedVoltage * 1.2
            ) {
                out += "灯泡两端电压 ${fmt(abs(voltage))} V 明显超过额定 ${fmt(c.ratedVoltage)} V。"
            }
        }
        ComponentType.RHEOSTAT -> {
            if (c.sliderPosition <= 0.001) {
                out += "接入阻值为 0，相当于导线，注意不要造成短路。"
            }
            if (current != null && abs(current) > 2.0) {
                out += "通过变阻器的电流 ${fmt(abs(current))} A 偏大（常见允许最大值约 2 A）。"
            }
        }
        ComponentType.AMMETER -> {
            if (current != null && abs(current) > 3.0) {
                out += "电流 ${fmt(abs(current))} A 超过电流表量程 3 A。"
            }
        }
        ComponentType.VOLTMETER -> {
            if (voltage != null && abs(voltage) > 15.0) {
                out += "电压 ${fmt(abs(voltage))} V 超过电压表量程 15 V。"
            }
        }
        else -> Unit
    }
    return out
}

/** 电表读数：200ms 缓动大数字 + 精确文本（数值以引擎为准）。 */
@Composable
private fun AnimatedReading(label: String, value: Double?, unit: String, rangeText: String) {
    val target = (value ?: 0.0).toFloat().let { if (it.isFinite()) it else 0f }
    val animatedState = animateFloatAsState(target, tween(200), label = "meterReading")
    val display by remember {
        derivedStateOf { fmt(animatedState.value.toDouble()) }
    }
    Column {
        Text(
            "$label $display $unit",
            color = LabColors.Primary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            "准确读数 ${value?.let { fmt(it) } ?: "—"} $unit · $rangeText",
            color = LabColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

/** 读数 Tile：标签 + 大数值，等宽排布。 */
@Composable
private fun ReadingTile(label: String, value: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.heightIn(min = 58.dp)
            .clip(shape)
            .background(Tokens.Colors.CanvasBackground.copy(alpha = 0.9f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(label, color = LabColors.TextTertiary, fontSize = 12.sp, maxLines = 1)
        Text(
            value, color = LabColors.Primary,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ==================== 参数滑杆（4dp 轨道 / 20dp 白拇指 / 刻度 / 数值输入校验） =================

@Composable
private fun ParamSlider(
    key: String,
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float? = null,
    unit: String = "",
    displayScale: Float = 1f,
    onValueChange: (Float) -> Unit
) {
    val safeValue = value.let {
        if (it.isFinite()) it.coerceIn(range.start, range.endInclusive) else range.start
    }
    var inputText by remember(key) { mutableStateOf(fmt((safeValue * displayScale).toDouble())) }
    var inputError by remember(key) { mutableStateOf<String?>(null) }
    // 外部变化（画布拖滑片/步进）同步输入框；正在输入且数值一致时不打扰
    LaunchedEffect(safeValue) {
        val parsed = inputText.toFloatOrNull()?.div(displayScale)
        if (parsed == null || abs(parsed - safeValue) > 0.0001f) {
            if (inputError == null) inputText = fmt((safeValue * displayScale).toDouble())
        }
    }
    Column(Modifier.padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title, color = LabColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                valueText, color = LabColors.Primary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = inputText,
                onValueChange = { text ->
                    inputText = text.take(10)
                    val parsed = text.toFloatOrNull()
                    val raw = parsed?.div(displayScale)
                    when {
                        text.isBlank() -> inputError = "不能为空"
                        parsed == null || raw == null || !raw.isFinite() ->
                            inputError = "请输入数字"
                        raw < range.start || raw > range.endInclusive ->
                            inputError = "范围 ${fmt((range.start * displayScale).toDouble())}–" +
                                "${fmt((range.endInclusive * displayScale).toDouble())} $unit"
                        else -> {
                            inputError = null
                            runCatching { onValueChange(raw) }
                        }
                    }
                },
                singleLine = true,
                isError = inputError != null,
                suffix = { Text(unit, fontSize = 12.sp) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.width(104.dp).heightIn(min = 48.dp)
            )
        }
        inputError?.let { error ->
            Text(
                error, color = LabColors.Danger, fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (step != null) {
                LabChip("−") {
                    val v = (safeValue - step).coerceIn(range.start, range.endInclusive)
                    if (v.isFinite()) runCatching { onValueChange(v) }
                }
                Spacer(Modifier.width(6.dp))
            }
            LabSlider(
                value = safeValue,
                range = range,
                step = step,
                onValueChange = { v ->
                    if (v.isFinite()) runCatching { onValueChange(v) }
                },
                modifier = Modifier.weight(1f).height(40.dp)
            )
            if (step != null) {
                Spacer(Modifier.width(6.dp))
                LabChip("+") {
                    val v = (safeValue + step).coerceIn(range.start, range.endInclusive)
                    if (v.isFinite()) runCatching { onValueChange(v) }
                }
            }
        }
    }
}

/**
 * 规格滑杆：4dp 轨道、20dp 白色拇指、步进刻度。
 * 玻璃滑杆保留在设置页；参数面板按 V5 规格用此实色滑杆保证刻度/拇指可读。
 */
@Composable
private fun LabSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float?,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val fraction = if (range.endInclusive > range.start) {
        ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    } else 0f
    val latestRange by androidx.compose.runtime.rememberUpdatedState(range)
    val latestStep by androidx.compose.runtime.rememberUpdatedState(step)
    val latestOnValueChange by androidx.compose.runtime.rememberUpdatedState(onValueChange)
    Canvas(
        modifier.pointerInput(Unit) {
            val thumbR = 10.dp.toPx()
            fun valueAt(x: Float): Float {
                val r = latestRange
                val st = latestStep
                val usable = (size.width - thumbR * 2).coerceAtLeast(1f)
                val f = ((x - thumbR) / usable).coerceIn(0f, 1f)
                var v = r.start + f * (r.endInclusive - r.start)
                if (st != null && st > 0f) {
                    v = r.start + ((v - r.start) / st).roundToInt() * st
                }
                return v.coerceIn(r.start, r.endInclusive)
            }
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isNotEmpty()) {
                        val v = valueAt(pressed[0].position.x)
                        if (v.isFinite()) runCatching { latestOnValueChange(v) }
                        pressed.forEach { it.consume() }
                    }
                }
            }
        }
    ) {
        val thumbR = 10.dp.toPx() // 拇指直径 20dp
        val trackH = 4.dp.toPx()  // 轨道 4dp
        val cy = size.height / 2f
        val left = thumbR
        val right = size.width - thumbR
        val thumbX = left + (right - left) * fraction
        // 轨道底 + 已填段
        drawRoundRect(
            Color.White.copy(alpha = 0.16f),
            Offset(left, cy - trackH / 2f),
            Size(right - left, trackH),
            CornerRadius(trackH / 2f, trackH / 2f)
        )
        if (thumbX > left) {
            drawRoundRect(
                Tokens.Colors.Selected,
                Offset(left, cy - trackH / 2f),
                Size(thumbX - left, trackH),
                CornerRadius(trackH / 2f, trackH / 2f)
            )
        }
        // 刻度（步进档位，上限 20 格防过密）
        if (step != null && step > 0f) {
            val intervals = ((range.endInclusive - range.start) / step)
                .roundToInt().coerceIn(1, 20)
            for (i in 0..intervals) {
                val x = left + (right - left) * i / intervals
                drawLine(
                    Color.White.copy(alpha = 0.45f),
                    Offset(x, cy + 7.dp.toPx()),
                    Offset(x, cy + 11.dp.toPx()),
                    1.4.dp.toPx(), StrokeCap.Round
                )
            }
        }
        // 白色拇指
        drawCircle(Color.Black.copy(alpha = 0.35f), thumbR, Offset(thumbX, cy + 1.5.dp.toPx()))
        drawCircle(Color.White, thumbR, Offset(thumbX, cy))
        drawCircle(
            Tokens.Colors.Selected, thumbR, Offset(thumbX, cy),
            style = Stroke(2.dp.toPx())
        )
    }
}

// ==================== 工具箱元件项 =================

@Composable
private fun ToolItem(
    type: ComponentType,
    active: Boolean,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onDropAtRoot: (Offset) -> Unit
) {
    val density = LocalDensity.current
    var rootCenter by remember { mutableStateOf(Offset.Zero) }
    var dragTotal by remember { mutableStateOf(Offset.Zero) }
    var dragging by remember { mutableStateOf(false) }
    var suppressTapUntil by remember { mutableLongStateOf(0L) }
    val shape = RoundedCornerShape(16.dp)
    val accent = typeAccent(type)
    val isWireMode = type == ComponentType.WIRE
    Column(
        modifier
            .onGloballyPositioned {
                rootCenter = it.positionInRoot() +
                    Offset(it.size.width / 2f, it.size.height / 2f)
            }
            .graphicsLayer {
                translationX = if (dragging) dragTotal.x else 0f
                translationY = if (dragging) dragTotal.y else 0f
                val s = if (dragging) 1.08f else 1f
                scaleX = s; scaleY = s
                alpha = if (dragging) 0.92f else 1f
            }
            .clip(shape)
            .background(
                if (active) accent.copy(alpha = 0.20f)
                else Tokens.Colors.SurfaceVariant.copy(alpha = 0.92f)
            )
            .border(
                if (active) 1.6.dp else 1.dp,
                if (active) accent else Color.White.copy(alpha = 0.10f),
                shape
            )
            .clickable { if (System.currentTimeMillis() >= suppressTapUntil) runCatching { onTap() } }
            .pointerInput(type) {
                // 连线模式项只点选开关，不拖放（不再放置导线元件）
                if (!isWireMode) {
                    detectDragGestures(
                        onDragStart = { dragging = true; dragTotal = Offset.Zero },
                        onDragEnd = {
                            val total = dragTotal
                            dragging = false
                            dragTotal = Offset.Zero
                            val threshold = with(density) { 36.dp.toPx() }
                            if (total.getDistance() > threshold) {
                                suppressTapUntil = System.currentTimeMillis() + 450L
                                runCatching { onDropAtRoot(rootCenter + total) }
                            }
                        },
                        onDragCancel = { dragging = false; dragTotal = Offset.Zero },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragTotal += dragAmount
                        }
                    )
                }
            }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        ToolIcon(type, accent, Modifier.size(width = 64.dp, height = 36.dp))
        Spacer(Modifier.height(4.dp))
        Text(
            if (isWireMode) "连线" else typeName(type),
            color = LabColors.TextPrimary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Text(
            if (isWireMode) "拖/点端子" else typeSpec(type),
            color = LabColors.TextTertiary,
            fontSize = 12.sp,
            maxLines = 1
        )
    }
}

/** 工具箱小图标：与画布一致的课本标准符号（浅线、无花哨装饰）。 */
@Composable
private fun ToolIcon(type: ComponentType, accent: Color, modifier: Modifier = Modifier) {
    val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    Canvas(modifier) {
        val cy = size.height / 2
        val left = Offset(size.width * 0.06f, cy)
        val right = Offset(size.width * 0.94f, cy)
        val bodyL = Offset(size.width * 0.28f, cy)
        val bodyR = Offset(size.width * 0.72f, cy)
        val ink = LabColors.TextPrimary
        val w = 2.dp.toPx()
        fun leads() {
            drawLine(ink, left, bodyL, w, StrokeCap.Round)
            drawLine(ink, bodyR, right, w, StrokeCap.Round)
        }
        when (type) {
            ComponentType.POWER_SOURCE -> {
                leads()
                drawLine(
                    ink,
                    Offset(size.width * 0.46f, cy - 12.dp.toPx()),
                    Offset(size.width * 0.46f, cy + 12.dp.toPx()), w, StrokeCap.Round
                )
                drawLine(
                    ink,
                    Offset(size.width * 0.56f, cy - 7.dp.toPx()),
                    Offset(size.width * 0.56f, cy + 7.dp.toPx()),
                    4.dp.toPx(), StrokeCap.Round
                )
                drawLine(ink, bodyL, Offset(size.width * 0.46f, cy), w, StrokeCap.Round)
                drawLine(ink, Offset(size.width * 0.56f, cy), bodyR, w, StrokeCap.Round)
            }
            ComponentType.SWITCH -> {
                leads()
                drawCircle(ink, 2.6.dp.toPx(), bodyL)
                drawCircle(ink, 2.6.dp.toPx(), bodyR)
                drawLine(
                    ink, bodyL,
                    Offset(bodyR.x, cy - 12.dp.toPx()), w + 0.6f, StrokeCap.Round
                )
            }
            ComponentType.RESISTOR, ComponentType.RHEOSTAT -> {
                leads()
                val isRheostat = type == ComponentType.RHEOSTAT
                // 变阻器图标与画布同符号（矩形+滑片箭头、无 P 字母），按图标比例缩放；
                // 框体略下移给箭头留位，箭头尖只触框线。
                val rectSize = Size(
                    bodyR.x - bodyL.x,
                    if (isRheostat) 12.dp.toPx() else 15.dp.toPx()
                )
                val rectTopLeft = Offset(
                    bodyL.x,
                    cy - rectSize.height / 2 + if (isRheostat) 2.dp.toPx() else 0f
                )
                drawRect(Tokens.Colors.Surface, rectTopLeft, rectSize)
                drawRect(ink, rectTopLeft, rectSize, style = Stroke(w))
                if (isRheostat) {
                    val sx = (bodyL.x + bodyR.x) / 2
                    val topY = rectTopLeft.y
                    val arrowBaseY = topY - 8.dp.toPx()
                    val handleY = arrowBaseY - 3.dp.toPx()
                    drawLine(
                        ink, Offset(sx - 6.dp.toPx(), handleY),
                        Offset(sx + 6.dp.toPx(), handleY), w, StrokeCap.Round
                    )
                    drawLine(ink, Offset(sx, handleY), Offset(sx, arrowBaseY), w, StrokeCap.Round)
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(sx, topY)
                        lineTo(sx - 4.dp.toPx(), arrowBaseY)
                        lineTo(sx + 4.dp.toPx(), arrowBaseY)
                        close()
                    }
                    drawPath(path, ink)
                }
            }
            ComponentType.LAMP -> {
                leads()
                val r = 12.dp.toPx()
                val center = Offset(size.width / 2, cy)
                drawCircle(Tokens.Colors.CardSurface, r, center)
                drawCircle(ink, r, center, style = Stroke(w))
                val d = r * 0.68f
                drawLine(ink, center + Offset(-d, -d), center + Offset(d, d), w, StrokeCap.Round)
                drawLine(ink, center + Offset(-d, d), center + Offset(d, -d), w, StrokeCap.Round)
            }
            ComponentType.AMMETER, ComponentType.VOLTMETER -> {
                leads()
                val r = 13.dp.toPx()
                val center = Offset(size.width / 2, cy)
                drawCircle(Tokens.Colors.CardSurface, r, center)
                drawCircle(ink, r, center, style = Stroke(w))
                val layout = textMeasurer.measure(
                    if (type == ComponentType.AMMETER) "A" else "V",
                    androidx.compose.ui.text.TextStyle(
                        color = ink, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                    )
                )
                drawText(
                    layout,
                    topLeft = Offset(
                        center.x - layout.size.width / 2f,
                        center.y - layout.size.height / 2f
                    )
                )
            }
            ComponentType.WIRE -> {
                // 连线模式：两端子空心环 + 横平竖直折线
                val midX = size.width / 2
                val topY = cy - 10.dp.toPx()
                drawLine(ink, left, Offset(midX, cy), w, StrokeCap.Round)
                drawLine(ink, Offset(midX, cy), Offset(midX, topY), w, StrokeCap.Round)
                drawLine(ink, Offset(midX, topY), Offset(right.x, topY), w, StrokeCap.Round)
                drawLine(ink, Offset(right.x, topY), right, w, StrokeCap.Round)
                drawCircle(Tokens.Colors.CardSurface, 5.dp.toPx(), left)
                drawCircle(accent, 5.dp.toPx(), left, style = Stroke(2.dp.toPx()))
                drawCircle(Tokens.Colors.CardSurface, 5.dp.toPx(), right)
                drawCircle(accent, 5.dp.toPx(), right, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

// ==================== 通用小组件 ====================

private data class LabStatus(val text: String, val color: Color)

/** 真实电路状态：由连接关系 + 引擎求解共同决定，不做预设。 */
private fun circuitStatus(editor: EditorState, solution: CircuitSolution): LabStatus {
    if (editor.components.isEmpty()) return LabStatus("未连接", LabColors.TextTertiary)
    if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
        return LabStatus("⚠ 短路警告", LabColors.Danger)
    }
    val anyCurrent = solution.results.values.any {
        it.current.isFinite() && abs(it.current) > 1e-4
    }
    if (anyCurrent) {
        val totalPower = editor.components
            .filter { it.type == ComponentType.POWER_SOURCE }
            .sumOf { abs(solution.results[it.id]?.power ?: 0.0) }
        return LabStatus(
            if (totalPower > 0.01) "通电中 · ${fmt(totalPower)} W" else "通电中",
            LabColors.Primary
        )
    }
    if (editor.components.none { it.type == ComponentType.POWER_SOURCE }) {
        return LabStatus("无电源", LabColors.TextSecondary)
    }
    val openSwitch = editor.components.any {
        it.type == ComponentType.SWITCH && !it.closed
    }
    val unconnected = editor.unconnectedTerminals().size
    return when {
        openSwitch && unconnected == 0 -> LabStatus("断开 · 开关未闭合", Tokens.Colors.WireIdle)
        unconnected > 0 -> LabStatus("未连接完整 · $unconnected 个端子", Tokens.Colors.WireIdle)
        openSwitch -> LabStatus("断开 · 开关未闭合", Tokens.Colors.WireIdle)
        else -> LabStatus("已连接 · 未通电", LabColors.Secondary)
    }
}

/** 图例色样：与画布同一套令牌色，逐条对应 LEGEND_ENTRIES 顺序。 */
@Composable
private fun LegendSwatch(index: Int) {
    Canvas(Modifier.size(width = 52.dp, height = 32.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = 7.dp.toPx()
        when (index) {
            0 -> drawRoundRect( // 选中：青蓝 2dp + 8dp 圆角外框
                color = Tokens.Colors.Selected,
                topLeft = Offset(cx - 20.dp.toPx(), cy - 12.dp.toPx()),
                size = Size(40.dp.toPx(), 24.dp.toPx()),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                style = Stroke(2.dp.toPx())
            )
            1 -> drawCircle( // 空闲端子：灰蓝空心环
                Tokens.Colors.WireIdle, r, Offset(cx, cy), style = Stroke(2.dp.toPx())
            )
            2 -> { // 已连接：青绿实心（有电流）/ 灰蓝实心（无电流）
                drawCircle(Tokens.Colors.WireLive, r, Offset(cx - 13.dp.toPx(), cy))
                drawCircle(Tokens.Colors.WireIdle, r, Offset(cx + 13.dp.toPx(), cy))
            }
            3 -> { // 待连：橙脉冲环 + 实心
                drawCircle(
                    Tokens.Colors.Warning, 12.dp.toPx(), Offset(cx, cy),
                    style = Stroke(2.4.dp.toPx())
                )
                drawCircle(Tokens.Colors.Warning, r, Offset(cx, cy))
            }
            4 -> { // 可吸附：青蓝放大环 + 实心
                drawCircle(
                    Tokens.Colors.Selected, r * 2.2f, Offset(cx, cy),
                    style = Stroke(2.6.dp.toPx())
                )
                drawCircle(Tokens.Colors.Selected, r, Offset(cx, cy))
            }
            5 -> { // 导线四色
                val colors = listOf(
                    Tokens.Colors.WireIdle, Tokens.Colors.WireLive,
                    Tokens.Colors.Selected, LabColors.Danger
                )
                colors.forEachIndexed { i, color ->
                    val y = cy + (i - 1.5f) * 7.dp.toPx()
                    drawLine(
                        color, Offset(4.dp.toPx(), y),
                        Offset(size.width - 4.dp.toPx(), y),
                        if (i == 2) 3.dp.toPx() else 2.dp.toPx(), StrokeCap.Round
                    )
                }
            }
            6 -> { // 灯泡暖黄填充 + 柔光
                drawCircle(
                    Tokens.Colors.LampWarm.copy(alpha = 0.25f),
                    15.dp.toPx(), Offset(cx, cy)
                )
                drawCircle(
                    Tokens.Colors.LampWarm.copy(alpha = 0.55f),
                    10.dp.toPx(), Offset(cx, cy)
                )
                drawCircle(
                    LabColors.TextPrimary, 10.dp.toPx(), Offset(cx, cy),
                    style = Stroke(2.dp.toPx())
                )
            }
            else -> drawCircle(Tokens.Colors.Warning, r, Offset(cx, cy))
        }
    }
}

@Composable
private fun StatusPill(status: LabStatus) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier.widthIn(max = 170.dp).clip(shape)
            .background(Tokens.Colors.StatusPillSurface.copy(alpha = 0.82f))
            .border(1.dp, status.color.copy(alpha = 0.65f), shape)
            .padding(horizontal = 11.dp, vertical = 7.dp)
    ) {
        Text(
            status.text,
            color = status.color,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun IconCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        Modifier.size(44.dp)
            .clip(CircleShape)
            .background(Tokens.Colors.SurfaceVariant.copy(alpha = if (enabled) 0.92f else 0.45f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), CircleShape)
            .clickable(enabled = enabled) { runCatching { onClick() } },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon, contentDescription = description,
            tint = if (enabled) LabColors.TextPrimary else LabColors.TextTertiary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun LabChip(text: String, danger: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .clip(shape)
            .background(Tokens.Colors.SurfaceVariant.copy(alpha = 0.92f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            .clickable { runCatching { onClick() } }
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text,
            color = if (danger) LabColors.Danger else LabColors.TextPrimary,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

private fun typeName(type: ComponentType): String = when (type) {
    ComponentType.POWER_SOURCE -> "电源"
    ComponentType.SWITCH -> "开关"
    ComponentType.RESISTOR -> "电阻"
    ComponentType.LAMP -> "灯泡"
    ComponentType.RHEOSTAT -> "滑动变阻器"
    ComponentType.AMMETER -> "电流表"
    ComponentType.VOLTMETER -> "电压表"
    ComponentType.WIRE -> "导线"
}

private fun typeSpec(type: ComponentType): String = when (type) {
    ComponentType.POWER_SOURCE -> "默认 6 V"
    ComponentType.SWITCH -> "通断控制"
    ComponentType.RESISTOR -> "默认 10 Ω"
    ComponentType.LAMP -> "6 V · 3 W"
    ComponentType.RHEOSTAT -> "0–20 Ω"
    ComponentType.AMMETER -> "量程 3 A"
    ComponentType.VOLTMETER -> "量程 15 V"
    ComponentType.WIRE -> "电阻为 0"
}

private fun typeAccent(type: ComponentType): Color = when (type) {
    // 类型色不占警告橙（词表：橙只表示警告/过载/待连）
    ComponentType.POWER_SOURCE -> LabColors.Secondary
    ComponentType.SWITCH -> LabColors.Primary
    ComponentType.RESISTOR -> LabColors.Secondary
    ComponentType.LAMP -> Tokens.Colors.LampWarm
    ComponentType.RHEOSTAT -> LabColors.Primary
    ComponentType.AMMETER -> LabColors.Primary
    ComponentType.VOLTMETER -> LabColors.Secondary
    ComponentType.WIRE -> Tokens.Colors.Selected
}

private fun labelPrefix(type: ComponentType): String = when (type) {
    ComponentType.POWER_SOURCE -> "电源"
    ComponentType.SWITCH -> "S"
    ComponentType.RESISTOR -> "R"
    ComponentType.LAMP -> "L"
    ComponentType.RHEOSTAT -> "RP"
    ComponentType.AMMETER -> "A"
    ComponentType.VOLTMETER -> "V"
    ComponentType.WIRE -> "W"
}

private fun nextLabel(state: EditorState, type: ComponentType): String {
    val prefix = labelPrefix(type)
    val existing = state.components.map { it.label }.toSet()
    if (prefix !in existing && type == ComponentType.POWER_SOURCE) return prefix
    var n = 1
    while ("$prefix$n" in existing) n++
    return "$prefix$n"
}

private fun nextId(existing: List<String>, prefix: String): String {
    val set = existing.toSet()
    var n = 1
    while ("$prefix$n" in set) n++
    return "$prefix$n"
}

private fun roundStep(v: Float, step: Double): Double {
    if (!v.isFinite() || step <= 0.0) return 0.0
    return kotlin.math.round(v.toDouble() / step) * step
}

private fun fmt(v: Double): String {
    if (!v.isFinite()) return "—"
    return String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

/** 示例：电源—开关—电流表—灯泡—滑动变阻器串联，电压表测变阻器两端电压。 */
private fun defaultDemo(): EditorState {
    val components = listOf(
        PlacedComponent("c1", ComponentType.POWER_SOURCE, 0.15f, 0.5f, label = "电源", voltage = 6.0),
        PlacedComponent("c2", ComponentType.SWITCH, 0.375f, 0.175f, label = "S1", closed = true),
        PlacedComponent("c3", ComponentType.AMMETER, 0.625f, 0.175f, label = "A1"),
        PlacedComponent(
            "c4", ComponentType.LAMP, 0.85f, 0.5f, label = "L1",
            resistance = 12.0, ratedVoltage = 6.0, ratedPower = 3.0
        ),
        PlacedComponent(
            "c5", ComponentType.RHEOSTAT, 0.5f, 0.85f, label = "RP1",
            sliderPosition = 0.5, maxResistance = 20.0
        ),
        PlacedComponent("c6", ComponentType.VOLTMETER, 0.5f, 0.575f, label = "V1")
    )
    val wires = listOf(
        WireLink("w1", "c1", true, "c2", true),
        WireLink("w2", "c2", false, "c3", true),
        WireLink("w3", "c3", false, "c4", true),
        WireLink("w4", "c4", false, "c5", false),
        WireLink("w5", "c5", true, "c1", false),
        WireLink("w6", "c6", true, "c5", true),
        WireLink("w7", "c6", false, "c5", false)
    )
    return EditorState(components, wires)
}
