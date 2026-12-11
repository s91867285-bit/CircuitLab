package com.circuitlab.app.ui.lab

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.app.domain.analysis.DynamicAnalyzer
import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.circuit.CanvasWire
import com.circuitlab.app.ui.circuit.CircuitCanvas
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.editor.EditorHistory
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import com.circuitlab.app.ui.editor.snapToGrid
import com.circuitlab.app.ui.glass.GlassSlider
import com.circuitlab.app.ui.theme.LabColors
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay

/**
 * 电路实验室 V3：顶部状态栏 + 中央大画布 + 底部可展开元件工具箱。
 *
 * - 顶部：名称/实验名（点按改名）/真实电路状态/撤销重做/更多菜单。
 * - 画布：双指缩放拖动、单指移元件（网格吸附）、点端子连线、点导线选中删除、
 *   拖变阻器滑片实时重算、自动整理、横平竖直走线、电流粒子动画可开关调速，
 *   运行/暂停/单步/重置模拟。
 * - 底部：工具箱默认收起，展开后 8 类元件图标+名称；点选后点画布选位置，
 *   也可把元件拖进画布落点添加。点元件在底部弹参数面板（真实读数+范围检查）。
 * - 结果/推理链/结构/保存载入收进「更多 → 实验详情」底部层，不挤占画布。
 * - 首次进入显示操作引导，可关闭且不再打扰（更多里可重看）。
 *
 * 数据保护：只通过 EditorState 不可变更新 + 历史栈，模型/连接/引擎/存档格式不变。
 */
@Composable
fun LabScreen(
    onSaveExperiment: (String, String) -> Unit = { _, _ -> },
    experiments: List<Pair<String, String>> = emptyList(),
    initialEditorJson: String? = null
) {
    val context = LocalContext.current
    val engine = remember { MnaCircuitEngine() }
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
    var hint by remember {
        mutableStateOf("展开工具箱添加元件；依次点两个端子连导线；拖元件移动，拖空白平移，双指缩放。")
    }
    var experimentName by remember {
        mutableStateOf(if (initialEditorJson != null) "载入的实验" else "示例实验 · 串联")
    }
    var editingName by remember { mutableStateOf(false) }
    var saveFeedback by remember { mutableStateOf<String?>(null) }
    var toolboxExpanded by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showGuide by remember {
        mutableStateOf(
            runCatching {
                !context.getSharedPreferences("circuit_lab", 0)
                    .getBoolean("lab_guide_seen", false)
            }.getOrDefault(false)
        )
    }
    var showLabels by remember { mutableStateOf(true) }
    var showValues by remember { mutableStateOf(true) }
    var animEnabled by remember { mutableStateOf(true) }
    var animRunning by remember { mutableStateOf(true) }
    var animSpeed by remember { mutableStateOf(1f) }
    var stepSignal by remember { mutableIntStateOf(0) }
    var resetSignal by remember { mutableIntStateOf(0) }
    var viewportResetSignal by remember { mutableIntStateOf(0) }
    var deletingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deletingWireIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var canvasRootPos by remember { mutableStateOf(Offset.Zero) }
    var canvasSizePx by remember { mutableStateOf(IntSize.Zero) }
    var dragHistoryFor by remember { mutableStateOf<String?>(null) }
    var lastParamKey by remember { mutableStateOf<String?>(null) }
    var lastParamAt by remember { mutableLongStateOf(0L) }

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
    val structureLines = remember(circuit) {
        runCatching { DynamicAnalyzer.analyzeStructure(circuit) }
            .getOrElse { listOf("结构分析暂不可用。") }
    }
    val positions = remember(editor) {
        editor.components.associate { it.id to Offset(it.x, it.y) }
    }
    val uncertainIds = remember(editor) {
        editor.components.filter { it.confidence.isFinite() && it.confidence < 0.8 }
            .map { it.id }.toSet()
    }
    val connectedKeys = remember(editor) { editor.connectedTerminalKeys() }
    val canvasWires = remember(editor) {
        editor.wires.map {
            CanvasWire(it.id, it.fromComponent, it.fromTerminalA, it.toComponent, it.toTerminalA)
        }
    }
    val status = remember(editor, solution) { circuitStatus(editor, solution) }

    var reasoning by remember {
        mutableStateOf(listOf("改变滑片位置、通断开关或改参数后，这里会逐步给出推理链。"))
    }
    var prevSnapshot by remember { mutableStateOf<Pair<Circuit, CircuitSolution>?>(null) }
    LaunchedEffect(circuit) {
        val prev = prevSnapshot
        if (prev != null && prev.first != circuit) {
            reasoning = runCatching {
                DynamicAnalyzer.analyze(prev.first, prev.second, circuit, solution)
            }.getOrElse { listOf("动态分析暂不可用，电路已按最新参数重新求解。") }
        }
        prevSnapshot = circuit to solution
    }

    // 删除动画结束后真正移除（历史已在发起删除时入栈）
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
        }
        if (selectedWireId != null &&
            editorState.value.wires.none { it.id == selectedWireId }
        ) {
            selectedWireId = null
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

    /** 参数修改：同一滑杆连续拖动只在开始时入一次历史，撤销回到拖动前。 */
    fun updateParam(id: String, key: String, transform: (PlacedComponent) -> PlacedComponent) {
        val cur = editorState.value.component(id) ?: return
        val now = System.currentTimeMillis()
        if (key != lastParamKey || now - lastParamAt > 900L) pushHistory()
        lastParamKey = key
        lastParamAt = now
        editorState.value = editorState.value.withComponent(transform(cur))
    }

    fun addComponentAt(type: ComponentType, preferredX: Float, preferredY: Float) {
        val state = editorState.value
        if (state.components.size >= EditorState.MAX_COMPONENTS) {
            hint = "元件数量已达上限（${EditorState.MAX_COMPONENTS}），先删除一些再添加。"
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
        toolboxExpanded = false
        hint = "已添加${typeName(type)} $label：拖动摆位，依次点它的端子与其它元件端子连导线。"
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
                    "再点另一个元件的端子完成连线，点同一端子取消。"
            }
            pending.first == componentId && pending.second == isA -> {
                pendingTerminal = null
                hint = "已取消连线。"
            }
            else -> {
                val state = editorState.value
                val duplicate = state.wires.any {
                    (it.fromComponent == pending.first && it.fromTerminalA == pending.second &&
                        it.toComponent == componentId && it.toTerminalA == isA) ||
                        (it.fromComponent == componentId && it.fromTerminalA == isA &&
                            it.toComponent == pending.first && it.toTerminalA == pending.second)
                }
                when {
                    duplicate -> hint = "这两个端子之间已经有导线了。"
                    state.wires.size >= EditorState.MAX_WIRES ->
                        hint = "导线数量已达上限（${EditorState.MAX_WIRES}）。"
                    else -> {
                        val wire = WireLink(
                            id = nextId(state.wires.map { it.id }, "w"),
                            fromComponent = pending.first, fromTerminalA = pending.second,
                            toComponent = componentId, toTerminalA = isA
                        )
                        commit(state.copy(wires = state.wires + wire))
                        val fromLabel = state.component(pending.first)?.label ?: pending.first
                        hint = "已连接 $fromLabel.${if (pending.second) "A" else "B"} — " +
                            "$tappedLabel.${if (isA) "A" else "B"}，电路已实时重新求解。"
                    }
                }
                pendingTerminal = null
            }
        }
    }

    fun requestDeleteComponent(id: String) {
        val label = editorState.value.component(id)?.label ?: id
        pushHistory()
        deletingIds = deletingIds + id
        if (selectedId == id) selectedId = null
        if (pendingTerminal?.first == id) pendingTerminal = null
        hint = "已删除 $label 及其导线（可撤销）。"
    }

    fun requestDeleteWire(id: String) {
        pushHistory()
        deletingWireIds = deletingWireIds + id
        if (selectedWireId == id) selectedWireId = null
        hint = "已删除导线（可撤销）。"
    }

    fun dismissGuide() {
        showGuide = false
        runCatching {
            context.getSharedPreferences("circuit_lab", 0).edit()
                .putBoolean("lab_guide_seen", true).apply()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // ================= 顶部栏 =================
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "电路实验室",
                        style = MaterialTheme.typography.titleLarge,
                        color = LabColors.TextPrimary,
                        maxLines = 1
                    )
                    if (editingName) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = experimentName,
                                onValueChange = { experimentName = it.take(50) },
                                singleLine = true,
                                label = { Text("实验名称") },
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                            )
                            IconCircle(Icons.Filled.Check, "确定改名") { editingName = false }
                        }
                    } else {
                        Text(
                            experimentName.ifBlank { "未命名实验" } + "  ✎",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LabColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { editingName = true }
                                .padding(vertical = 2.dp)
                        )
                    }
                }
                StatusPill(status)
                // historyTick 参与重组，撤销/重做可用态实时刷新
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
                            text = { Text("实验详情 · 结果 / 推理 / 保存载入") },
                            onClick = { showMoreMenu = false; showDetails = true }
                        )
                        DropdownMenuItem(
                            text = { Text(if (showLabels) "隐藏名称标签" else "显示名称标签") },
                            onClick = { showLabels = !showLabels; showMoreMenu = false }
                        )
                        DropdownMenuItem(
                            text = { Text(if (showValues) "隐藏数值标签" else "显示数值标签") },
                            onClick = { showValues = !showValues; showMoreMenu = false }
                        )
                        DropdownMenuItem(
                            text = { Text(if (animEnabled) "关闭电流动画" else "开启电流动画") },
                            onClick = { animEnabled = !animEnabled; showMoreMenu = false }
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
                            onClick = { showMoreMenu = false; showGuide = true }
                        )
                        DropdownMenuItem(
                            text = { Text("载入示例电路") },
                            onClick = {
                                showMoreMenu = false
                                commit(defaultDemo())
                                selectedId = null; selectedWireId = null
                                pendingTerminal = null; placingType = null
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
                                experimentName = "未命名实验"
                                hint = "画布已清空，从工具箱添加电源和用电器开始搭建。"
                            }
                        )
                    }
                }
            }

            // 状态/提示行（真实状态优先，短路红色警告）
            Text(
                when {
                    placingType != null ->
                        "放置模式：点画布任意位置放下${typeName(placingType!!)}，点下方工具箱可取消。"
                    pendingTerminal != null -> hint
                    solution.fault == CircuitFault.SHORT_CIRCUIT ->
                        "⚠ 短路警告：${solution.message} 立即断开开关或删掉短接导线。"
                    else -> hint
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
                    LabColors.Danger
                } else LabColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // ================= 中央大画布 =================
            Box(
                Modifier.fillMaxWidth().weight(1f)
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
                    deletingIds = deletingIds,
                    deletingWireIds = deletingWireIds,
                    connectedTerminalKeys = connectedKeys,
                    modifier = Modifier.fillMaxSize(),
                    onComponentClick = { id ->
                        selectedId = id
                        selectedWireId = null
                        toolboxExpanded = false
                        val c = editorState.value.component(id)
                        hint = if (c != null && c.confidence.isFinite() && c.confidence < 0.8) {
                            "${c.label} 识别置信度较低（${(c.confidence * 100).toInt()}%），请确认类型与参数。"
                        } else {
                            "已选中 ${c?.label ?: id}，底部面板改参数；点端子圆圈连导线。"
                        }
                    },
                    onTerminalClick = { id, isA -> onTerminalTap(id, isA) },
                    onComponentDrag = { id, pos ->
                        if (dragHistoryFor != id) {
                            pushHistory()
                            dragHistoryFor = id
                        }
                        if (pos.x.isFinite() && pos.y.isFinite()) {
                            val cur = editorState.value.component(id)
                            if (cur != null) {
                                editorState.value = editorState.value.withComponent(
                                    cur.copy(
                                        x = snapToGrid(pos.x).coerceIn(0.04f, 0.96f),
                                        y = snapToGrid(pos.y).coerceIn(0.05f, 0.95f)
                                    )
                                )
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
                            editorState.value = editorState.value.withComponent(
                                cur.copy(sliderPosition = value.coerceIn(0.0, 1.0))
                            )
                            selectedId = id
                            hint = "${cur.label} 滑片 ${(value * 100).toInt()}%，" +
                                "接入 ${fmt(cur.maxResistance * value)} Ω，电路实时重算中。"
                        }
                    },
                    onWireClick = { id ->
                        selectedWireId = id
                        selectedId = null
                        toolboxExpanded = false
                        val w = editorState.value.wires.firstOrNull { it.id == id }
                        val fromLabel = w?.let {
                            editorState.value.component(it.fromComponent)?.label
                        } ?: ""
                        val toLabel = w?.let {
                            editorState.value.component(it.toComponent)?.label
                        } ?: ""
                        hint = "已选中导线 $fromLabel—$toLabel，底部可删除。"
                    },
                    onCanvasTapAt = { pos ->
                        placingType?.let { type -> addComponentAt(type, pos.x, pos.y) }
                    },
                    onBackgroundClick = {
                        selectedId = null
                        selectedWireId = null
                        pendingTerminal = null
                    }
                )

                // 画布左上：整理/复位/标签
                Row(
                    Modifier.align(Alignment.TopStart).padding(10.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OverlayChip("自动整理") {
                        commit(editorState.value.autoArranged())
                        viewportResetSignal++
                        hint = "已自动整理：电源在左，元件沿回路均匀排布，连接不变。"
                    }
                    OverlayChip("复位视图") { viewportResetSignal++ }
                    OverlayChip(if (showValues) "数值开" else "数值关") {
                        showValues = !showValues
                    }
                }
                // 画布左下：模拟运行控制
                Row(
                    Modifier.align(Alignment.BottomStart).padding(10.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OverlayIcon(
                        if (animRunning) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (animRunning) "暂停模拟" else "运行模拟"
                    ) {
                        animRunning = !animRunning
                        hint = if (animRunning) "模拟运行中，电流粒子按真实方向流动。"
                        else "模拟已暂停，可单步观察电流方向。"
                    }
                    OverlayIcon(Icons.Filled.SkipNext, "单步") {
                        animRunning = false
                        stepSignal++
                        hint = "单步：电流前进一格。"
                    }
                    OverlayIcon(Icons.Filled.Refresh, "重置模拟") {
                        resetSignal++
                        animRunning = true
                        hint = "模拟已重置并重新运行（电路连接与参数不变）。"
                    }
                    OverlayChip("${fmt(animSpeed.toDouble())}×") {
                        animSpeed = when (animSpeed) {
                            0.5f -> 1f
                            1f -> 1.5f
                            1.5f -> 2f
                            else -> 0.5f
                        }
                        hint = "电流动画速度 ${fmt(animSpeed.toDouble())}×。"
                    }
                    OverlayChip(if (animEnabled) "电流开" else "电流关") {
                        animEnabled = !animEnabled
                    }
                }
            }

            // ================= 底部参数面板（点元件弹出） =================
            val selected = selectedId?.let { editor.component(it) }
            AnimatedVisibility(
                visible = selected != null && !toolboxExpanded,
                enter = expandVertically(tween(260)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(220)) + fadeOut(tween(160))
            ) {
                if (selected != null) {
                    ParameterPanel(
                        component = selected,
                        resultVoltage = solution.results[selected.id]?.voltage,
                        resultCurrent = solution.results[selected.id]?.current,
                        resultPower = solution.results[selected.id]?.power,
                        connectedCount = editor.connectedTerminalCount(selected.id),
                        shortCircuit = solution.fault == CircuitFault.SHORT_CIRCUIT,
                        onParam = { key, transform -> updateParam(selected.id, key, transform) },
                        onToggleSwitch = {
                            commit(
                                editorState.value.withComponent(
                                    selected.copy(closed = !selected.closed)
                                )
                            )
                            hint = if (selected.closed) {
                                "${selected.label} 已断开，电路重新求解。"
                            } else {
                                "${selected.label} 已闭合，电路重新求解。"
                            }
                        },
                        onDelete = { requestDeleteComponent(selected.id) },
                        onClose = { selectedId = null }
                    )
                }
            }

            // ================= 导线面板 =================
            val selectedWire = selectedWireId?.let { id ->
                editor.wires.firstOrNull { it.id == id }
            }
            AnimatedVisibility(
                visible = selectedWire != null && !toolboxExpanded,
                enter = expandVertically(tween(240)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(140))
            ) {
                if (selectedWire != null) {
                    val fromLabel = editor.component(selectedWire.fromComponent)?.label
                        ?: selectedWire.fromComponent
                    val toLabel = editor.component(selectedWire.toComponent)?.label
                        ?: selectedWire.toComponent
                    SurfacePanel {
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
                            }
                        }
                    }
                }
            }

            // ================= 底部元件工具箱（默认收起） =================
            SurfacePanel(noPadding = true) {
                Column {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                toolboxExpanded = !toolboxExpanded
                                if (!toolboxExpanded) placingType = null
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Filled.Build, contentDescription = null,
                            tint = LabColors.Primary, modifier = Modifier.size(20.dp)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                "元件工具箱",
                                color = LabColors.TextPrimary,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                placingType?.let {
                                    "已选${typeName(it)}：点画布放置，或再点它取消"
                                } ?: "8 类元件 · 点选后点画布放置，或拖进画布",
                                color = LabColors.TextSecondary,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            if (toolboxExpanded) {
                                Icons.Filled.KeyboardArrowDown
                            } else {
                                Icons.Filled.KeyboardArrowUp
                            },
                            contentDescription = if (toolboxExpanded) "收起工具箱" else "展开工具箱",
                            tint = LabColors.TextSecondary
                        )
                    }
                    AnimatedVisibility(
                        visible = toolboxExpanded,
                        enter = expandVertically(tween(300)) + fadeIn(tween(220)),
                        exit = shrinkVertically(tween(240)) + fadeOut(tween(160))
                    ) {
                        Column(
                            Modifier.padding(horizontal = 10.dp)
                                .padding(bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (rowTypes in ComponentType.entries.chunked(4)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    for (type in rowTypes) {
                                        ToolItem(
                                            type = type,
                                            active = placingType == type,
                                            modifier = Modifier.weight(1f),
                                            onTap = {
                                                placingType = if (placingType == type) {
                                                    null
                                                } else type
                                                if (placingType != null) {
                                                    selectedId = null
                                                    selectedWireId = null
                                                    hint = "已选${typeName(type)}，点画布任意位置放置。"
                                                }
                                            },
                                            onDropAtRoot = { rootPos ->
                                                val inCanvas = canvasSizePx.width > 0 &&
                                                    canvasSizePx.height > 0 &&
                                                    rootPos.x >= canvasRootPos.x &&
                                                    rootPos.x <= canvasRootPos.x + canvasSizePx.width &&
                                                    rootPos.y >= canvasRootPos.y &&
                                                    rootPos.y <= canvasRootPos.y + canvasSizePx.height
                                                if (inCanvas) {
                                                    addComponentAt(
                                                        type,
                                                        (rootPos.x - canvasRootPos.x) /
                                                            canvasSizePx.width,
                                                        (rootPos.y - canvasRootPos.y) /
                                                            canvasSizePx.height
                                                    )
                                                } else {
                                                    // 拖出工具箱但没进画布：放到画布空位
                                                    addComponentAt(type, 0.5f, 0.45f)
                                                }
                                            }
                                        )
                                    }
                                    repeat(4 - rowTypes.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LabChip("示例电路") {
                                    commit(defaultDemo())
                                    selectedId = null; selectedWireId = null
                                    pendingTerminal = null; placingType = null
                                    experimentName = "示例实验 · 串联"
                                    hint = "已载入示例电路。"
                                }
                                LabChip("自动整理") {
                                    commit(editorState.value.autoArranged())
                                    viewportResetSignal++
                                }
                                LabChip("实验详情") { showDetails = true }
                                LabChip("清空", danger = true) {
                                    commit(EditorState())
                                    selectedId = null; selectedWireId = null
                                    pendingTerminal = null; placingType = null
                                    experimentName = "未命名实验"
                                    hint = "画布已清空。"
                                }
                            }
                        }
                    }
                }
            }
        }

        // ================= 实验详情层：结果/推理/结构/保存载入 =================
        AnimatedVisibility(
            visible = showDetails,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(160))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable { showDetails = false }
            ) {
                AnimatedVisibility(
                    visible = showDetails,
                    enter = slideInVertically(tween(320)) { it / 2 } + fadeIn(tween(220)),
                    exit = slideOutVertically(tween(240)) { it / 2 } + fadeOut(tween(160)),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    Column(
                        Modifier.fillMaxWidth().fillMaxHeight(0.82f)
                            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                            .background(Color(0xFF10182B))
                            .border(
                                1.dp, Color.White.copy(alpha = 0.10f),
                                RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                            )
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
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
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            IconCircle(Icons.Filled.Close, "关闭实验详情") {
                                showDetails = false
                            }
                        }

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
                                    LabChip(if (animRunning) "暂停" else "运行") {
                                        animRunning = !animRunning
                                    }
                                    LabChip("单步") { animRunning = false; stepSignal++ }
                                    LabChip("重置模拟") {
                                        resetSignal++; animRunning = true
                                    }
                                    LabChip(if (animEnabled) "电流动画：开" else "电流动画：关") {
                                        animEnabled = !animEnabled
                                    }
                                    LabChip(if (showLabels) "名称标签：开" else "名称标签：关") {
                                        showLabels = !showLabels
                                    }
                                    LabChip(if (showValues) "数值标签：开" else "数值标签：关") {
                                        showValues = !showValues
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                ParamSlider(
                                    key = "anim-speed",
                                    title = "电流动画速度",
                                    valueText = "${fmt(animSpeed.toDouble())}×",
                                    value = animSpeed,
                                    range = 0.25f..2.5f
                                ) { v -> animSpeed = (v * 4).toInt() / 4f }
                            }
                        }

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
                                                .clickable {
                                                    selectedId = c.id
                                                    selectedWireId = null
                                                    showDetails = false
                                                    toolboxExpanded = false
                                                }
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
                                        color = if (
                                            solution.fault == CircuitFault.SHORT_CIRCUIT
                                        ) LabColors.Danger else LabColors.Accent,
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                }
                            }
                        }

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
                                            ) { requestDeleteWire(wire.id) }
                                        }
                                    }
                                }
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
                                        onValueChange = { experimentName = it.take(50) },
                                        label = { Text("实验名称") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    LabChip("保存") {
                                        val name = experimentName.ifBlank { "我的实验" }
                                        runCatching {
                                            onSaveExperiment(
                                                name, editorState.value.encode()
                                            )
                                        }.onSuccess {
                                            saveFeedback = "已保存实验「$name」。"
                                        }.onFailure {
                                            saveFeedback = "保存失败，请重试。"
                                        }
                                    }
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
                                            LabChip("载入") {
                                                runCatching { EditorState.decode(json) }
                                                    .onSuccess { loaded ->
                                                        commit(loaded)
                                                        selectedId = null
                                                        selectedWireId = null
                                                        pendingTerminal = null
                                                        placingType = null
                                                        experimentName = name.take(50)
                                                        saveFeedback = "已载入实验「$name」。"
                                                        showDetails = false
                                                        hint = "已载入实验「$name」，可继续搭建。"
                                                    }
                                                    .onFailure {
                                                        saveFeedback =
                                                            "实验「$name」数据损坏，无法载入。"
                                                    }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }

        // ================= 首次操作引导 =================
        AnimatedVisibility(
            visible = showGuide,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(180))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable { dismissGuide() },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 22.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFF131C30))
                        .border(
                            1.dp, Color.White.copy(alpha = 0.12f),
                            RoundedCornerShape(24.dp)
                        )
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "实验室操作引导",
                            style = MaterialTheme.typography.titleLarge,
                            color = LabColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        IconCircle(Icons.Filled.Close, "关闭引导") { dismissGuide() }
                    }
                    GuideStep("1", "添加元件", "展开底部工具箱，点选元件后点画布放下；也可以把元件直接拖进画布。")
                    GuideStep("2", "连接导线", "依次点两个元件的端子（橙色空心环），导线横平竖直自动生成；点导线可删除。")
                    GuideStep("3", "移动与缩放", "单指拖元件（自动吸附网格），拖空白平移画布，双指缩放，双击空白复位。")
                    GuideStep("4", "改参数", "点元件弹出底部参数面板；滑动变阻器的滑片也能直接在画布上拖，实时重算。")
                    GuideStep("5", "看状态", "顶部状态与元件右上角圆点来自真实求解：绿=通电、蓝=已连接、灰=未连接、红=短路。")
                    GuideStep("6", "模拟控制", "画布左下可运行/暂停/单步/重置，电流粒子方向与速度可调；撤销重做在顶部。")
                    LabChip("开始实验") { dismissGuide() }
                }
            }
        }
    }
}

// ==================== 底部参数面板 ====================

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
    SurfacePanel {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 224.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${c.label} · ${typeName(c.type)}",
                        style = MaterialTheme.typography.titleMedium,
                        color = LabColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        when {
                            shortCircuit -> "短路状态：先断开开关或删除短接导线"
                            connectedCount == 2 -> "两端已连接 · 读数来自引擎实时求解"
                            connectedCount == 1 -> "还有一个端子未连接（橙色空心环）"
                            else -> "尚未连接：依次点它的端子与其它元件端子连线"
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
            // 实时读数（准确值；仪表大数字带过渡动画）
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReadingChip("电压", resultVoltage?.let { "${fmt(abs(it))} V" } ?: "—")
                ReadingChip("电流", resultCurrent?.let { "${fmt(abs(it))} A" } ?: "—")
                ReadingChip("功率", resultPower?.let { "${fmt(abs(it))} W" } ?: "—")
                when (c.type) {
                    ComponentType.RHEOSTAT -> ReadingChip(
                        "接入阻值", "${fmt(c.maxResistance * c.sliderPosition)} Ω"
                    )
                    ComponentType.LAMP -> ReadingChip(
                        "灯丝电阻", "${fmt(c.resistance)} Ω"
                    )
                    ComponentType.AMMETER -> ReadingChip("量程", "0–3 A")
                    ComponentType.VOLTMETER -> ReadingChip("量程", "0–15 V")
                    else -> Unit
                }
            }
            Spacer(Modifier.height(6.dp))
            when (c.type) {
                ComponentType.POWER_SOURCE -> {
                    ParamSlider(
                        key = "${c.id}-voltage",
                        title = "电源电压",
                        valueText = "${fmt(c.voltage)} V",
                        value = c.voltage.toFloat(),
                        range = 0f..24f,
                        step = 0.5f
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
                        step = 1f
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
                        step = 0.5f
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
                        step = 0.5f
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
                    val brightness = if (c.ratedPower > 0.01 && resultPower != null) {
                        (abs(resultPower) / c.ratedPower * 100).toInt()
                    } else 0
                    Text(
                        "当前功率 ${resultPower?.let { fmt(abs(it)) } ?: "—"} W，" +
                            "约为额定功率的 $brightness%，亮度按实际功率显示；" +
                            "灯丝电阻 R=U额²/P额=${fmt(c.resistance)} Ω",
                        color = LabColors.TextSecondary,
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
                        step = 0.05f
                    ) { v ->
                        onParam("${c.id}-slider") {
                            it.copy(sliderPosition = v.toDouble().coerceIn(0.0, 1.0))
                        }
                    }
                    ParamSlider(
                        key = "${c.id}-maxResistance",
                        title = "变阻器总阻值",
                        valueText = "${fmt(c.maxResistance)} Ω",
                        value = c.maxResistance.toFloat(),
                        range = 5f..100f,
                        step = 1f
                    ) { v ->
                        onParam("${c.id}-maxResistance") {
                            it.copy(maxResistance = roundStep(v, 1.0).coerceIn(5.0, 100.0))
                        }
                    }
                    Text(
                        "接入阻值 = 总阻值 × 滑片位置；滑片移动时电流/电压实时重算。",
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
                    "导线电阻为 0，把两个端子直接连通；画布上的导线可点选删除。",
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

@Composable
private fun AnimatedReading(label: String, value: Double?, unit: String, rangeText: String) {
    val target = (value ?: 0.0).toFloat().let { if (it.isFinite()) it else 0f }
    val animated by animateFloatAsState(target, tween(380), label = "meterReading")
    Column {
        Text(
            "$label ${fmt(animated.toDouble())} $unit",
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

@Composable
private fun ReadingChip(label: String, value: String) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.clip(shape)
            .background(Color(0xFF0D1526).copy(alpha = 0.85f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(label, color = LabColors.TextTertiary, fontSize = 10.sp)
        Text(
            value, color = LabColors.Primary,
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold
        )
    }
}

// ==================== 工具箱元件项 ====================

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
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        ToolIcon(type, accent, Modifier.size(width = 52.dp, height = 30.dp))
        Text(
            typeName(type),
            color = LabColors.TextPrimary,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1
        )
        Text(
            typeSpec(type),
            color = LabColors.TextTertiary,
            fontSize = 10.sp,
            maxLines = 1
        )
    }
}

/** 工具箱小图标：与画布一致的规范符号简化版。 */
@Composable
private fun ToolIcon(type: ComponentType, accent: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val cy = size.height / 2
        val left = Offset(size.width * 0.08f, cy)
        val right = Offset(size.width * 0.92f, cy)
        val bodyL = Offset(size.width * 0.30f, cy)
        val bodyR = Offset(size.width * 0.70f, cy)
        val ink = LabColors.TextPrimary
        val w = 2.dp.toPx()
        fun leads() {
            drawLine(accent, left, bodyL, w, StrokeCap.Round)
            drawLine(accent, bodyR, right, w, StrokeCap.Round)
            drawCircle(accent, 2.6.dp.toPx(), left)
            drawCircle(accent, 2.6.dp.toPx(), right)
        }
        when (type) {
            ComponentType.POWER_SOURCE -> {
                leads()
                drawLine(
                    LabColors.Danger,
                    Offset(size.width * 0.46f, cy - 11.dp.toPx()),
                    Offset(size.width * 0.46f, cy + 11.dp.toPx()), w, StrokeCap.Round
                )
                drawLine(
                    LabColors.Secondary,
                    Offset(size.width * 0.56f, cy - 6.dp.toPx()),
                    Offset(size.width * 0.56f, cy + 6.dp.toPx()),
                    4.dp.toPx(), StrokeCap.Round
                )
            }
            ComponentType.SWITCH -> {
                leads()
                drawCircle(ink, 2.6.dp.toPx(), bodyL)
                drawCircle(ink, 2.6.dp.toPx(), bodyR)
                drawLine(
                    accent, bodyL,
                    Offset(bodyR.x, cy - 10.dp.toPx()), w + 0.6f, StrokeCap.Round
                )
            }
            ComponentType.RESISTOR, ComponentType.RHEOSTAT -> {
                leads()
                val rectSize = Size(bodyR.x - bodyL.x, 13.dp.toPx())
                drawRect(
                    Color(0xFF131C30),
                    Offset(bodyL.x, cy - rectSize.height / 2), rectSize
                )
                drawRect(
                    ink, Offset(bodyL.x, cy - rectSize.height / 2), rectSize,
                    style = Stroke(w)
                )
                if (type == ComponentType.RHEOSTAT) {
                    val railY = cy - 11.dp.toPx()
                    drawLine(accent, Offset(bodyL.x, railY), Offset(bodyR.x, railY), w)
                    val sx = (bodyL.x + bodyR.x) / 2
                    drawLine(accent, Offset(sx, railY), Offset(sx, cy - 6.dp.toPx()), w)
                    drawCircle(Color(0xFF0D1526), 5.dp.toPx(), Offset(sx, railY))
                    drawCircle(
                        accent, 5.dp.toPx(), Offset(sx, railY), style = Stroke(w)
                    )
                }
            }
            ComponentType.LAMP -> {
                leads()
                val r = 11.dp.toPx()
                val center = Offset(size.width / 2, cy)
                drawCircle(accent.copy(alpha = 0.18f), r, center)
                drawCircle(accent, r, center, style = Stroke(w))
                val d = r * 0.62f
                drawLine(accent, center + Offset(-d, -d), center + Offset(d, d), w)
                drawLine(accent, center + Offset(-d, d), center + Offset(d, -d), w)
            }
            ComponentType.AMMETER, ComponentType.VOLTMETER -> {
                leads()
                val r = 12.dp.toPx()
                val center = Offset(size.width / 2, cy)
                drawCircle(Color(0xFF131C30), r, center)
                drawCircle(accent, r, center, style = Stroke(w))
                // 指针
                drawLine(
                    accent, center,
                    center + Offset(r * 0.45f, -r * 0.55f), w, StrokeCap.Round
                )
                drawCircle(accent, 2.dp.toPx(), center)
            }
            ComponentType.WIRE -> {
                drawLine(accent, left, right, w + 0.6f, StrokeCap.Round)
                drawCircle(accent, 3.dp.toPx(), left)
                drawCircle(accent, 3.dp.toPx(), right)
                drawCircle(accent, 2.6.dp.toPx(), Offset(size.width / 2, cy))
            }
        }
    }
}

// ==================== 通用小组件 ====================

@Composable
private fun SurfacePanel(
    noPadding: Boolean = false,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.fillMaxWidth()
            .background(Color(0xFF151E33).copy(alpha = 0.96f), shape)
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .then(if (noPadding) Modifier else Modifier.padding(14.dp))
    ) { content() }
}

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
        Modifier.widthIn(max = 138.dp).clip(shape)
            .background(status.color.copy(alpha = 0.14f))
            .border(1.dp, status.color.copy(alpha = 0.55f), shape)
            .padding(horizontal = 10.dp, vertical = 6.dp)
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
        Modifier.size(40.dp)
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
private fun OverlayChip(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier.clip(shape)
            .background(Color(0xFF0B1220).copy(alpha = 0.78f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
            .clickable { runCatching { onClick() } }
            .padding(horizontal = 11.dp, vertical = 7.dp)
    ) {
        Text(text, color = LabColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun OverlayIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit
) {
    Box(
        Modifier.size(38.dp)
            .clip(CircleShape)
            .background(Color(0xFF0B1220).copy(alpha = 0.78f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .clickable { runCatching { onClick() } },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon, contentDescription = description,
            tint = LabColors.Primary, modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun GuideStep(number: String, title: String, body: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.size(26.dp).clip(CircleShape)
                .background(LabColors.Primary.copy(alpha = 0.18f))
                .border(1.dp, LabColors.Primary.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                number, color = LabColors.Primary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                title, color = LabColors.TextPrimary,
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                body, color = LabColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/** 参数滑杆行：标题 + 当前值 + 玻璃滑杆 + 可选步进按钮。 */
@Composable
private fun ParamSlider(
    key: String,
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float? = null,
    onValueChange: (Float) -> Unit
) {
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
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (step != null) {
                LabChip("−") {
                    val v = (value - step).coerceIn(range.start, range.endInclusive)
                    if (v.isFinite()) runCatching { onValueChange(v) }
                }
                Spacer(Modifier.width(6.dp))
            }
            Box(Modifier.weight(1f)) {
                key(key) {
                    GlassSlider(
                        value = value.let {
                            if (it.isFinite()) it.coerceIn(range.start, range.endInclusive)
                            else range.start
                        },
                        valueRange = range,
                        onValueChange = { v ->
                            if (v.isFinite()) runCatching { onValueChange(v) }
                        },
                        modifier = Modifier.fillMaxWidth().height(42.dp)
                    )
                }
            }
            if (step != null) {
                Spacer(Modifier.width(6.dp))
                LabChip("+") {
                    val v = (value + step).coerceIn(range.start, range.endInclusive)
                    if (v.isFinite()) runCatching { onValueChange(v) }
                }
            }
        }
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
            .padding(horizontal = 14.dp, vertical = 9.dp)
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
    ComponentType.WIRE -> Color(0xFF9CC3FF)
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
