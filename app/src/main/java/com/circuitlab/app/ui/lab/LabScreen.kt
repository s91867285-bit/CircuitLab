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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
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
import com.circuitlab.app.ui.circuit.textbookLabel
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.editor.EditorHistory
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import com.circuitlab.app.ui.editor.connectionWarning
import com.circuitlab.app.ui.editor.hasWireBetween
import com.circuitlab.app.ui.editor.snapToGrid
import com.circuitlab.app.ui.theme.LabColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * 电路实验室 V5 布局契约：
 * - 56dp 顶栏（标题/实验名/撤销重做/更多）+ 画布铺满剩余空间（≥65%）+ 56dp 底部操作栏；
 * - 工具箱/参数/导线/实验详情均为覆盖画布的 BottomSheet，打开不改变画布尺寸，
 *   参数 Sheet 三档 peek/half/full，打开时相机平移使选中元件在未遮挡区可见；
 * - 状态胶囊在画布内左上，右下适应/网格小图标按钮（44dp 触控），单行提示淡出；
 * - 导线改为连线模式（工具箱「连线」/底部栏开关）：拖端子橡皮筋吸附或点选两端子，
 *   旧存档中的导线元件（W）仍可显示/求解/删除，只是不再新放置；
 * - 非法连接 Snackbar 警告不阻止（可撤销）；动画开关+速度三档在更多菜单；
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
    var hint by remember {
        mutableStateOf("点底部「工具箱」添加元件；拖端子或依次点两个端子连线；拖元件移动，双指缩放。")
    }
    var hintVisible by remember { mutableStateOf(true) }
    var experimentName by remember {
        mutableStateOf(if (initialEditorJson != null) "载入的实验" else "示例实验 · 串联")
    }
    var editingName by remember { mutableStateOf(false) }
    var saveFeedback by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf(LabSheet.NONE) }
    var displayedSheet by remember { mutableStateOf(LabSheet.NONE) }
    var sheetTier by remember { mutableIntStateOf(1) } // 0 peek / 1 half / 2 full
    var detailsTab by remember { mutableIntStateOf(0) } // 0 参数 / 1 读数 / 2 说明
    var showMoreMenu by remember { mutableStateOf(false) }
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

    fun showSnack(text: String, action: String? = null) {
        snackText = text
        snackAction = action
        snackTick++
    }
    LaunchedEffect(snackTick) {
        if (snackTick == 0) return@LaunchedEffect
        delay(3600)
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

    // 单行提示淡出：普通提示 4s 后淡出；放置/连线/短路等持续状态常驻
    val hintPersistent = placingType != null || pendingTerminal != null ||
        wiringMode || solution.fault == CircuitFault.SHORT_CIRCUIT
    LaunchedEffect(hint, hintPersistent) {
        hintVisible = true
        if (!hintPersistent) {
            delay(4000)
            hintVisible = false
        }
    }

    // Sheet 覆盖画布不改尺寸；参数 Sheet 打开/换档/换元件时平移相机保选中可见
    val sheetFraction = when (sheet) {
        LabSheet.PARAM, LabSheet.DETAILS -> when (sheetTier) {
            0 -> 0.30f
            2 -> 0.88f
            else -> 0.55f
        }
        LabSheet.TOOLBOX -> 0.62f
        LabSheet.WIRE -> 0.30f
        LabSheet.NONE -> 0f
    }
    LaunchedEffect(sheet, sheetTier, selectedId) {
        if (sheet == LabSheet.PARAM && selectedId != null) focusSignal++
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
        hint = "已撤销。"
    }

    fun redo() {
        val next = history.redo(editorState.value) ?: return
        editorState.value = next
        historyTick++
        deletingIds = emptySet(); deletingWireIds = emptySet()
        placingType = null
        validateSelection()
        hint = "已重做。"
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
            hint = "连线模式：拖一个端子到另一个端子松手，或依次点两个端子。"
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
        hint = "已添加${typeName(type)} $label：拖动摆位，拖端子到其它元件端子连线。"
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
                    hint = "已连接 $fromLabel.${if (fromA) "A" else "B"} — " +
                        "$toLabel.${if (toA) "A" else "B"}，电路已实时重新求解。"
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
            hint = "起始元件已被删除，请重新点选端子连线。"
            return
        }
        val tappedLabel = editorState.value.component(componentId)?.label ?: componentId
        when {
            pending == null -> {
                pendingTerminal = componentId to isA
                hint = "已选中 $tappedLabel 的${if (isA) "A" else "B"}端（橙色环），" +
                    "再点另一个端子完成连线，点同一端子取消；也可直接拖端子连线。"
            }
            pending.first == componentId && pending.second == isA -> {
                pendingTerminal = null
                hint = "已取消连线。"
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
                Box {
                    IconCircle(Icons.Filled.MoreVert, "更多") { showMoreMenu = true }
                    DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("实验详情 · 参数 / 读数 / 说明") },
                            onClick = {
                                showMoreMenu = false
                                sheet = LabSheet.DETAILS; sheetTier = 1
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (animEnabled) "关闭电流动画" else "开启电流动画") },
                            onClick = { animEnabled = !animEnabled; showMoreMenu = false }
                        )
                        // 动画速度三档
                        listOf(0.5f to "慢", 1f to "中", 1.75f to "快").forEach { (speed, label) ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        (if (animSpeed == speed) "✓ " else "　") +
                                            "动画速度：$label（${fmt(speed.toDouble())}×）"
                                    )
                                },
                                onClick = {
                                    animSpeed = speed
                                    animEnabled = true
                                    showMoreMenu = false
                                    hint = "电流动画速度 $label（${fmt(speed.toDouble())}×）。"
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (showLabels) "隐藏名称标签" else "显示名称标签") },
                            onClick = { showLabels = !showLabels; showMoreMenu = false }
                        )
                        DropdownMenuItem(
                            text = { Text(if (showValues) "隐藏数值标签" else "显示数值标签") },
                            onClick = { showValues = !showValues; showMoreMenu = false }
                        )
                        DropdownMenuItem(
                            text = { Text(if (showGrid) "隐藏网格" else "显示网格") },
                            onClick = { showGrid = !showGrid; showMoreMenu = false }
                        )
                        DropdownMenuItem(
                            text = { Text("自动整理排布") },
                            onClick = {
                                showMoreMenu = false
                                commit(editorState.value.autoArranged())
                                viewportResetSignal++
                                hint = "已自动整理：电源在左，元件沿回路均匀排布，连接不变。"
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("操作引导") },
                            onClick = { showMoreMenu = false; coachStep = 0 }
                        )
                        DropdownMenuItem(
                            text = { Text("载入示例电路") },
                            onClick = {
                                showMoreMenu = false
                                commit(defaultDemo())
                                selectedId = null; selectedWireId = null
                                pendingTerminal = null; placingType = null
                                sheet = LabSheet.NONE
                                experimentName = "示例实验 · 串联"
                                hint = "已载入示例：电源—开关—电流表—灯泡—滑动变阻器串联。"
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("清空画布") },
                            onClick = {
                                showMoreMenu = false
                                commit(EditorState())
                                selectedId = null; selectedWireId = null
                                pendingTerminal = null; placingType = null
                                sheet = LabSheet.NONE
                                experimentName = "未命名实验"
                                hint = "画布已清空，从工具箱添加电源和用电器开始搭建。"
                            }
                        )
                    }
                }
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
                        hint = if (c != null && c.confidence.isFinite() && c.confidence < 0.8) {
                            "${c.label} 识别置信度较低（${(c.confidence * 100).toInt()}%），请确认类型与参数。"
                        } else {
                            "已选中 ${c?.label ?: id}，下方改参数；拖端子连线，拖滑片调阻值。"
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
                                hint = "${cur.label} 滑片 ${(quantized * 100).toInt()}%，" +
                                    "接入 ${fmt(cur.maxResistance * quantized)} Ω，电路实时重算中。"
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
                        hint = "已选中导线 $fromLabel—$toLabel，下方可删除。"
                    },
                    onCanvasTapAt = { pos ->
                        placingType?.let { type -> addComponentAt(type, pos.x, pos.y) }
                    },
                    onBackgroundClick = {
                        selectedId = null
                        selectedWireId = null
                        pendingTerminal = null
                        if (sheet == LabSheet.PARAM || sheet == LabSheet.WIRE) {
                            sheet = LabSheet.NONE
                        }
                    }
                )

                // 状态胶囊在画布内左上
                Box(Modifier.align(Alignment.TopStart).padding(10.dp)) {
                    StatusPill(status)
                }
                // 单行淡出提示（画布内左下，给右下按钮留位）
                Box(
                    Modifier.align(Alignment.BottomStart)
                        .padding(start = 10.dp, bottom = 10.dp, end = 112.dp)
                ) {
                // 全限定调用：此处在 Column→Box 嵌套内，ColumnScope.AnimatedVisibility
                // 扩展会抢占重载并因 LayoutScopeMarker 报错，必须强制顶层版本
                androidx.compose.animation.AnimatedVisibility(
                    visible = hintVisible,
                    enter = fadeIn(tween(200)),
                    exit = fadeOut(tween(350))
                ) {
                    val shape = RoundedCornerShape(999.dp)
                    Box(
                        Modifier.clip(shape)
                            .background(Color(0xFF0B1220).copy(alpha = 0.80f))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                    ) {
                        Text(
                            when {
                                placingType != null ->
                                    "放置模式：点画布放下${typeName(placingType!!)}，再点工具箱取消。"
                                pendingTerminal != null -> hint
                                solution.fault == CircuitFault.SHORT_CIRCUIT ->
                                    "⚠ 短路警告：${solution.message} 立即断开开关或删掉短接导线。"
                                else -> hint
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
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
                    CanvasIconButton("适应视图", active = false) {
                        fitSignal++
                        hint = "已适应视图：全部元件可见。"
                    }
                    CanvasIconButton("网格", active = showGrid) {
                        showGrid = !showGrid
                        hint = if (showGrid) "网格已显示（拖动自动吸附）。" else "网格已隐藏。"
                    }
                }
            }

            // ================= 56dp 底部操作栏 =================
            Row(
                Modifier.fillMaxWidth().height(56.dp)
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
                    if (!wiringMode) pendingTerminal = null
                    hint = if (wiringMode) {
                        "连线模式：拖一个端子到另一个端子松手（24dp 内吸附），或依次点两个端子。"
                    } else "已退出连线模式。"
                }
                BottomAction(
                    icon = if (animRunning) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    label = if (animRunning) "暂停" else "运行",
                    active = animRunning && animEnabled,
                    modifier = Modifier.weight(1f)
                ) {
                    animRunning = !animRunning
                    hint = if (animRunning) "模拟运行中，电流粒子按真实方向与电流大小流动。"
                    else "模拟已暂停，可在实验详情单步观察。"
                }
                BottomAction(
                    icon = Icons.Filled.List, label = "详情",
                    active = sheet == LabSheet.DETAILS,
                    modifier = Modifier.weight(1f)
                ) { openSheet(LabSheet.DETAILS, tier = 1) }
            }
        }

        // ================= BottomSheet 覆盖层（不改变画布尺寸） =================
        val animatedFraction by animateFloatAsState(
            targetValue = when (displayedSheet) {
                LabSheet.PARAM, LabSheet.DETAILS -> when (sheetTier) {
                    0 -> 0.30f
                    2 -> 0.88f
                    else -> 0.55f
                }
                LabSheet.TOOLBOX -> 0.62f
                LabSheet.WIRE -> 0.30f
                LabSheet.NONE -> 0.55f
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
                onTierDelta = { delta ->
                    when {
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
                                if (!wiringMode) pendingTerminal = null
                                sheet = LabSheet.NONE
                                hint = if (wiringMode) {
                                    "连线模式：拖端子到目标端子松手，或依次点两个端子。"
                                } else "已退出连线模式。"
                            } else {
                                placingType = if (placingType == type) null else type
                                if (placingType != null) {
                                    selectedId = null
                                    selectedWireId = null
                                    sheet = LabSheet.NONE
                                    hint = "已选${typeName(type)}，点画布任意位置放置。"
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
                        onExample = {
                            commit(defaultDemo())
                            selectedId = null; selectedWireId = null
                            pendingTerminal = null; placingType = null
                            sheet = LabSheet.NONE
                            experimentName = "示例实验 · 串联"
                            hint = "已载入示例电路。"
                        },
                        onAutoArrange = {
                            commit(editorState.value.autoArranged())
                            viewportResetSignal++
                            sheet = LabSheet.NONE
                        },
                        onClear = {
                            commit(EditorState())
                            selectedId = null; selectedWireId = null
                            pendingTerminal = null; placingType = null
                            sheet = LabSheet.NONE
                            experimentName = "未命名实验"
                            hint = "画布已清空。"
                        }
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
                                    hint = if (selected.closed) {
                                        "${selected.label} 已断开，电路重新求解。"
                                    } else {
                                        "${selected.label} 已闭合，电路重新求解。"
                                    }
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
                        showLabels = showLabels,
                        showValues = showValues,
                        showGrid = showGrid,
                        experiments = experiments,
                        saveFeedback = saveFeedback,
                        onNameChange = { experimentName = it.take(50) },
                        onToggleRunning = { animRunning = !animRunning },
                        onStep = { animRunning = false; stepSignal++ },
                        onResetSim = { resetSignal++; animRunning = true },
                        onToggleAnim = { animEnabled = !animEnabled },
                        onSpeed = { animSpeed = it; animEnabled = true },
                        onToggleLabels = { showLabels = !showLabels },
                        onToggleValues = { showValues = !showValues },
                        onToggleGrid = { showGrid = !showGrid },
                        onSelectComponent = { id ->
                            selectedId = id
                            selectedWireId = null
                            sheet = LabSheet.PARAM
                            sheetTier = 1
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
                                    hint = "已载入实验「$name」，可继续搭建。"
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
                    .background(Color(0xFF1E2A44).copy(alpha = 0.97f))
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
                        color = Color(0xFF38BDF8),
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
                        .background(Color(0xFF131C30))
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
 * 覆盖式 BottomSheet：高度按 [heightFraction] 占屏，画布尺寸不变；
 * 拖手柄上/下切换 peek/half/full 档位，peek 再下拉关闭；点手柄升一档。
 */
@Composable
private fun LabBottomSheet(
    heightFraction: Float,
    onTierDelta: (Int) -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    var dragTotal by remember { mutableFloatStateOf(0f) }
    val latestOnTierDelta by androidx.compose.runtime.rememberUpdatedState(onTierDelta)
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    Column(
        Modifier.fillMaxWidth().fillMaxHeight(heightFraction.coerceIn(0.15f, 0.95f))
            .clip(shape)
            .background(Color(0xFF10182B).copy(alpha = 0.98f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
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
                    .background(Color.White.copy(alpha = 0.35f))
            )
        }
        Box(Modifier.fillMaxWidth().weight(1f)) { content() }
    }
}

// ==================== 工具箱（3 列网格，每项 ≥88dp） =================

@Composable
private fun ToolboxContent(
    placingType: ComponentType?,
    wiringMode: Boolean,
    onPickType: (ComponentType) -> Unit,
    onDropType: (ComponentType, Offset) -> Unit,
    onExample: () -> Unit,
    onAutoArrange: () -> Unit,
    onClear: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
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
                placingType?.let { "已选${typeName(it)}：点画布放置，或再点它取消" }
                    ?: "点选后点画布放置，或拖进画布；「连线」进入连线模式",
                color = LabColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        for (rowTypes in ComponentType.entries.chunked(3)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (type in rowTypes) {
                    ToolItem(
                        type = type,
                        active = if (type == ComponentType.WIRE) {
                            wiringMode
                        } else placingType == type,
                        modifier = Modifier.weight(1f).height(92.dp),
                        onTap = { onPickType(type) },
                        onDropAtRoot = { rootPos -> onDropType(type, rootPos) }
                    )
                }
                repeat(3 - rowTypes.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LabChip("示例电路") { onExample() }
            LabChip("自动整理") { onAutoArrange() }
            LabChip("清空", danger = true) { onClear() }
        }
    }
}

// ==================== 实验详情分段页（参数 / 读数 / 说明） =================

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
    showLabels: Boolean,
    showValues: Boolean,
    showGrid: Boolean,
    experiments: List<Pair<String, String>>,
    saveFeedback: String?,
    onNameChange: (String) -> Unit,
    onToggleRunning: () -> Unit,
    onStep: () -> Unit,
    onResetSim: () -> Unit,
    onToggleAnim: () -> Unit,
    onSpeed: (Float) -> Unit,
    onToggleLabels: () -> Unit,
    onToggleValues: () -> Unit,
    onToggleGrid: () -> Unit,
    onSelectComponent: (String) -> Unit,
    onDeleteWire: (String) -> Unit,
    onSave: () -> Unit,
    onLoad: (String, String) -> Unit,
    onClose: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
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
            labels = listOf("参数", "读数", "说明"),
            selected = tab,
            onSelect = onTab,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.fillMaxWidth().weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (tab) {
                0 -> {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column {
                            Text(
                                "模拟设置",
                                style = MaterialTheme.typography.titleMedium,
                                color = LabColors.TextPrimary
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LabChip(if (animRunning) "暂停" else "运行") { onToggleRunning() }
                                LabChip("单步") { onStep() }
                                LabChip("重置模拟") { onResetSim() }
                                LabChip(if (animEnabled) "电流动画：开" else "电流动画：关") {
                                    onToggleAnim()
                                }
                                LabChip(if (showLabels) "名称标签：开" else "名称标签：关") {
                                    onToggleLabels()
                                }
                                LabChip(if (showValues) "数值标签：开" else "数值标签：关") {
                                    onToggleValues()
                                }
                                LabChip(if (showGrid) "网格：开" else "网格：关") {
                                    onToggleGrid()
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "动画速度",
                                color = LabColors.TextSecondary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.height(6.dp))
                            SegmentedRow(
                                labels = listOf("慢 0.5×", "中 1×", "快 1.75×"),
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
                1 -> {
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
                                for (c in editor.components) {
                                    val r = solution.results[c.id]
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable { onSelectComponent(c.id) }
                                            .padding(vertical = 5.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            "${c.label}（${typeName(c.type)}）",
                                            color = LabColors.TextPrimary,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            resultText(c, r?.voltage, r?.current, r?.power),
                                            color = LabColors.Primary,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                }
                            }
                            if (solution.fault != CircuitFault.NONE) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    when (solution.fault) {
                                        CircuitFault.SHORT_CIRCUIT ->
                                            "⚠ 短路：${solution.message}"
                                        CircuitFault.OPEN_CIRCUIT ->
                                            "断路：${solution.message}"
                                        CircuitFault.NO_POWER_SOURCE ->
                                            "无电源：先添加电源并连成回路。"
                                        CircuitFault.UNSUPPORTED ->
                                            "无法求解：${solution.message}"
                                        else -> ""
                                    },
                                    color = if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
                                        LabColors.Danger
                                    } else LabColors.Accent,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                        }
                    }
                }
                else -> {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column {
                            Text(
                                "动态分析推理链",
                                style = MaterialTheme.typography.titleMedium,
                                color = LabColors.TextPrimary
                            )
                            Spacer(Modifier.height(8.dp))
                            reasoning.forEachIndexed { i, line ->
                                Text(
                                    "${i + 1}. $line",
                                    color = LabColors.TextSecondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                            }
                        }
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column {
                            Text(
                                "电路结构说明",
                                style = MaterialTheme.typography.titleMedium,
                                color = LabColors.TextPrimary
                            )
                            Spacer(Modifier.height(8.dp))
                            for (line in structureLines) {
                                Text(
                                    "· $line",
                                    color = LabColors.TextSecondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                            }
                            if (editor.wires.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    "导线（点按删除）",
                                    color = LabColors.TextPrimary,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    Modifier.fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    for (wire in editor.wires) {
                                        val fromLabel = editor
                                            .component(wire.fromComponent)?.label
                                            ?: wire.fromComponent
                                        val toLabel = editor
                                            .component(wire.toComponent)?.label
                                            ?: wire.toComponent
                                        LabChip(
                                            "$fromLabel.${if (wire.fromTerminalA) "A" else "B"}—" +
                                                "$toLabel.${if (wire.toTerminalA) "A" else "B"} ✕"
                                        ) { onDeleteWire(wire.id) }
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

/** 分段选择行（参数/读数/说明、速度三档共用）。 */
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
            .background(Color(0xFF0D1526).copy(alpha = 0.9f))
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
                        if (active) Color(0xFF38BDF8).copy(alpha = 0.22f)
                        else Color.Transparent
                    )
                    .border(
                        1.dp,
                        if (active) Color(0xFF38BDF8).copy(alpha = 0.7f)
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
        "点底部「连线」进入连线模式：拖一个端子到另一个端子松手（靠近自动吸附），或依次点两个端子。非法连接只警告、不阻止。",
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
        "画布左上状态胶囊与元件右上角圆点来自真实求解：绿=通电、蓝=已连接、灰=未连接、红=短路。",
        Alignment.TopStart, 170, 64
    ),
    CoachStepDef(
        "6 · 模拟与详情",
        "底部可运行/暂停；「详情」里有参数、读数、说明三页和保存载入；动画开关与速度三档在右上更多菜单。",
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
                .border(2.dp, Color(0xFF38BDF8), RoundedCornerShape(18.dp))
        )
        Column(
            Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth().padding(horizontal = 20.dp, vertical = 76.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF131C30))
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
                                if (i == step) Color(0xFF38BDF8)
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

@Composable
private fun BottomAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.height(48.dp)
            .clip(shape)
            .background(
                if (active) Color(0xFF38BDF8).copy(alpha = 0.20f)
                else Color(0xFF1A2238).copy(alpha = 0.92f)
            )
            .border(
                1.dp,
                if (active) Color(0xFF38BDF8).copy(alpha = 0.7f)
                else Color.White.copy(alpha = 0.10f),
                shape
            )
            .clickable { runCatching { onClick() } },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon, contentDescription = label,
            tint = if (active) Color(0xFF38BDF8) else LabColors.TextPrimary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            color = if (active) LabColors.TextPrimary else LabColors.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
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
            .background(Color(0xFF0B1220).copy(alpha = 0.82f))
            .border(
                1.dp,
                if (active) Color(0xFF38BDF8).copy(alpha = 0.8f)
                else Color.White.copy(alpha = 0.14f),
                CircleShape
            )
            .clickable { runCatching { onClick() } },
        contentAlignment = Alignment.Center
    ) {
        val tint = if (active) Color(0xFF38BDF8) else LabColors.TextPrimary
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
                color = LabColors.Accent,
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
                        color = if (c.closed) LabColors.Primary else LabColors.Accent,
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
            .background(Color(0xFF0D1526).copy(alpha = 0.9f))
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
                Color(0xFF38BDF8),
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
            Color(0xFF38BDF8), thumbR, Offset(thumbX, cy),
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
                else Color(0xFF1A2238).copy(alpha = 0.92f)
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
                val rectSize = Size(bodyR.x - bodyL.x, 15.dp.toPx())
                val rectTopLeft = Offset(bodyL.x, cy - rectSize.height / 2)
                drawRect(Color(0xFF131C30), rectTopLeft, rectSize)
                drawRect(ink, rectTopLeft, rectSize, style = Stroke(w))
                if (type == ComponentType.RHEOSTAT) {
                    val sx = (bodyL.x + bodyR.x) / 2
                    val topY = rectTopLeft.y
                    val stemTopY = cy - 15.dp.toPx()
                    drawLine(ink, Offset(sx, stemTopY), Offset(sx, topY), w, StrokeCap.Round)
                    val path = androidx.compose.ui.graphics.Path().apply {
                        val ah = 4.5.dp.toPx()
                        moveTo(sx, topY + ah * 0.4f)
                        lineTo(sx - ah * 0.72f, topY - ah)
                        lineTo(sx + ah * 0.72f, topY - ah)
                        close()
                    }
                    drawPath(path, ink)
                    drawLine(
                        ink, Offset(sx - 5.dp.toPx(), stemTopY),
                        Offset(sx + 5.dp.toPx(), stemTopY), w, StrokeCap.Round
                    )
                    val layout = textMeasurer.measure(
                        "P",
                        androidx.compose.ui.text.TextStyle(
                            color = ink, fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                        )
                    )
                    drawText(
                        layout,
                        topLeft = Offset(
                            sx + 7.dp.toPx(),
                            stemTopY - layout.size.height / 2f
                        )
                    )
                }
            }
            ComponentType.LAMP -> {
                leads()
                val r = 12.dp.toPx()
                val center = Offset(size.width / 2, cy)
                drawCircle(Color(0xFF131C30), r, center)
                drawCircle(ink, r, center, style = Stroke(w))
                val d = r * 0.68f
                drawLine(ink, center + Offset(-d, -d), center + Offset(d, d), w, StrokeCap.Round)
                drawLine(ink, center + Offset(-d, d), center + Offset(d, -d), w, StrokeCap.Round)
            }
            ComponentType.AMMETER, ComponentType.VOLTMETER -> {
                leads()
                val r = 13.dp.toPx()
                val center = Offset(size.width / 2, cy)
                drawCircle(Color(0xFF131C30), r, center)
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
                drawCircle(Color(0xFF131C30), 5.dp.toPx(), left)
                drawCircle(accent, 5.dp.toPx(), left, style = Stroke(2.dp.toPx()))
                drawCircle(Color(0xFF131C30), 5.dp.toPx(), right)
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
        return LabStatus("无电源", LabColors.Accent)
    }
    val openSwitch = editor.components.any {
        it.type == ComponentType.SWITCH && !it.closed
    }
    val unconnected = editor.unconnectedTerminals().size
    return when {
        openSwitch && unconnected == 0 -> LabStatus("断开 · 开关未闭合", LabColors.Accent)
        unconnected > 0 -> LabStatus("未连接完整 · $unconnected 个端子", LabColors.Accent)
        openSwitch -> LabStatus("断开 · 开关未闭合", LabColors.Accent)
        else -> LabStatus("已连接 · 未通电", LabColors.Secondary)
    }
}

@Composable
private fun StatusPill(status: LabStatus) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier.widthIn(max = 170.dp).clip(shape)
            .background(Color(0xFF0B1220).copy(alpha = 0.82f))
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
            .background(Color(0xFF1A2238).copy(alpha = if (enabled) 0.92f else 0.45f))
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
            .background(Color(0xFF1A2238).copy(alpha = 0.92f))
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

private fun resultText(
    c: PlacedComponent, voltage: Double?, current: Double?, power: Double?
): String {
    if (voltage == null || current == null || power == null) return "—"
    return when (c.type) {
        ComponentType.WIRE, ComponentType.SWITCH -> "U=${fmt(abs(voltage))} V"
        ComponentType.VOLTMETER -> "示数 ${fmt(abs(voltage))} V"
        ComponentType.AMMETER -> "示数 ${fmt(abs(current))} A"
        ComponentType.POWER_SOURCE ->
            "U=${fmt(abs(voltage))} V · I=${fmt(abs(current))} A · P=${fmt(abs(power))} W"
        else -> "U=${fmt(abs(voltage))} V · I=${fmt(abs(current))} A · P=${fmt(abs(power))} W"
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
    ComponentType.POWER_SOURCE -> Color(0xFFFF9F5A)
    ComponentType.SWITCH -> LabColors.Primary
    ComponentType.RESISTOR -> LabColors.Secondary
    ComponentType.LAMP -> LabColors.Accent
    ComponentType.RHEOSTAT -> Color(0xFFFFB35C)
    ComponentType.AMMETER -> Color(0xFF4FD1A1)
    ComponentType.VOLTMETER -> Color(0xFF6FB7FF)
    ComponentType.WIRE -> Color(0xFF38BDF8)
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
