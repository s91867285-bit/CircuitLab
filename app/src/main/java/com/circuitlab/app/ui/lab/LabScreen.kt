package com.circuitlab.app.ui.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.circuitlab.app.domain.analysis.DynamicAnalyzer
import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.circuit.CircuitCanvas
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import com.circuitlab.app.ui.glass.GlassSlider
import com.circuitlab.app.ui.theme.LabColors
import kotlin.math.abs

/**
 * 电路实验室：自由搭建 + 实时模拟 + 动态分析。
 *
 * 操作：元件库点选添加 → 拖动元件摆位 → 依次点两个端子（圆圈）连导线 →
 * 点元件改参数（玻璃滑杆）→ 引擎实时求解，画布标注 U/I、电流箭头、灯泡亮度，
 * 下方给出各元件 U/I/P、结构说明与变化推理链。
 *
 * @param onSaveExperiment 保存实验回调（实验名, EditorState JSON），MainActivity 接 Room；
 *        默认空实现，保持无参可调用。
 * @param experiments 已保存实验列表（实验名 to EditorState JSON），点「载入」恢复。
 */
@Composable
fun LabScreen(
    onSaveExperiment: (String, String) -> Unit = { _, _ -> },
    experiments: List<Pair<String, String>> = emptyList(),
    initialEditorJson: String? = null
) {
    val engine = remember { MnaCircuitEngine() }
    val editorState = remember(initialEditorJson) { mutableStateOf(initialEditorJson?.let { runCatching { EditorState.decode(it) }.getOrNull() } ?: defaultDemo()) }
    val editor = editorState.value
    var selectedId by remember { mutableStateOf<String?>(null) }
    var pendingTerminal by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var hint by remember { mutableStateOf("点元件改参数；依次点两个端子（圆圈）连导线；拖元件移动，拖空白平移，双指缩放。") }
    var experimentName by remember { mutableStateOf("") }
    var saveFeedback by remember { mutableStateOf<String?>(null) }

    val circuit = remember(editor) { editor.toCircuit() }
    val solution = remember(circuit) { engine.solve(circuit) }
    val structureLines = remember(circuit) { DynamicAnalyzer.analyzeStructure(circuit) }
    val positions = remember(editor) {
        editor.components.associate { it.id to androidx.compose.ui.geometry.Offset(it.x, it.y) }
    }
    val uncertainIds = remember(editor) {
        editor.components.filter { it.confidence < 0.8 }.map { it.id }.toSet()
    }

    // 动态推理链：与上一次电路结构/参数快照对比（纯拖动摆位不触发，circuit 值相等）
    var reasoning by remember {
        mutableStateOf(listOf("改变滑片位置、通断开关或改参数后，这里会逐步给出推理链。"))
    }
    var prevSnapshot by remember { mutableStateOf<Pair<Circuit, CircuitSolution>?>(null) }
    LaunchedEffect(circuit) {
        val prev = prevSnapshot
        if (prev != null && prev.first != circuit) {
            reasoning = DynamicAnalyzer.analyze(prev.first, prev.second, circuit, solution)
        }
        prevSnapshot = circuit to solution
    }

    fun updateComponent(id: String, transform: (PlacedComponent) -> PlacedComponent) {
        val cur = editorState.value.component(id) ?: return
        editorState.value = editorState.value.withComponent(transform(cur))
    }

    fun addComponent(type: ComponentType) {
        val state = editorState.value
        val id = nextId(state.components.map { it.id }, "c")
        val label = nextLabel(state, type)
        val count = state.components.size
        val placed = PlacedComponent.create(
            id = id, type = type,
            x = (0.5f + ((count % 5) - 2) * 0.1f).coerceIn(0.08f, 0.92f),
            y = (0.5f + ((count / 5 % 3) - 1) * 0.18f).coerceIn(0.1f, 0.9f),
            label = label
        )
        editorState.value = state.copy(components = state.components + placed)
        selectedId = id
        hint = "已添加${typeName(type)} $label：拖动摆位，再依次点它的端子与其它元件端子连导线。"
    }

    fun onTerminalTap(componentId: String, isA: Boolean) {
        val pending = pendingTerminal
        val tappedLabel = editorState.value.component(componentId)?.label ?: componentId
        when {
            pending == null -> {
                pendingTerminal = componentId to isA
                hint = "已选中 $tappedLabel 的${if (isA) "A" else "B"}端，再点另一个元件的端子完成连线（点同一端子取消）。"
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
                if (duplicate) {
                    hint = "这两个端子之间已经有导线了。"
                } else {
                    val wire = WireLink(
                        id = nextId(state.wires.map { it.id }, "w"),
                        fromComponent = pending.first, fromTerminalA = pending.second,
                        toComponent = componentId, toTerminalA = isA
                    )
                    editorState.value = state.copy(wires = state.wires + wire)
                    val fromLabel = state.component(pending.first)?.label ?: pending.first
                    hint = "已连接 $fromLabel.${if (pending.second) "A" else "B"} — " +
                        "$tappedLabel.${if (isA) "A" else "B"}，电路已实时重新求解。"
                }
                pendingTerminal = null
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle("电路实验室", "自由连接元件，引擎实时求解；改参数看动态推理链")

        // ---------- 元件库 ----------
        GlassCard(Modifier.fillMaxWidth()) {
            Column {
                Text("元件库（点选添加）", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (type in ComponentType.entries) {
                        LabChip(typeName(type)) { addComponent(type) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabChip("示例电路") {
                        editorState.value = defaultDemo()
                        selectedId = null; pendingTerminal = null
                        hint = "已载入示例：电源—开关—电流表—灯泡—滑动变阻器串联，电压表测变阻器电压。"
                    }
                    LabChip("清空") {
                        editorState.value = EditorState()
                        selectedId = null; pendingTerminal = null
                        hint = "画布已清空，从元件库添加电源和用电器开始搭建。"
                    }
                }
            }
        }

        // ---------- 画布 ----------
        CircuitCanvas(
            circuit = circuit,
            solution = solution,
            positions = positions,
            highlightedIds = uncertainIds,
            selectedId = selectedId,
            pendingTerminal = pendingTerminal,
            onComponentClick = { id ->
                selectedId = id
                val c = editorState.value.component(id)
                hint = if (c != null && c.confidence < 0.8) {
                    "${c.label} 识别置信度较低（${(c.confidence * 100).toInt()}%），请确认类型与参数是否正确。"
                } else {
                    "已选中 ${c?.label ?: id}，在下方改参数；点端子圆圈连导线。"
                }
            },
            onTerminalClick = { id, isA -> onTerminalTap(id, isA) },
            onComponentDrag = { id, pos ->
                updateComponent(id) { it.copy(x = pos.x, y = pos.y) }
            },
            onBackgroundClick = {
                selectedId = null
                pendingTerminal = null
            }
        )
        Text(hint, style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)

        // 故障提示
        if (solution.fault != CircuitFault.NONE) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(
                    when (solution.fault) {
                        CircuitFault.SHORT_CIRCUIT -> "⚠ 短路：${solution.message}"
                        CircuitFault.OPEN_CIRCUIT -> "断路：${solution.message}"
                        CircuitFault.NO_POWER_SOURCE -> "无电源：先从元件库添加电源并连成回路。"
                        CircuitFault.UNSUPPORTED -> "无法求解：${solution.message}"
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
                        LabColors.Danger
                    } else LabColors.Accent
                )
            }
        }

        // ---------- 选中元件参数 ----------
        val selected = selectedId?.let { editor.component(it) }
        if (selected != null) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${selected.label} · ${typeName(selected.type)}",
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.TextPrimary
                        )
                        LabChip("删除元件", danger = true) {
                            editorState.value = editorState.value.withoutComponent(selected.id)
                            selectedId = null
                            if (pendingTerminal?.first == selected.id) pendingTerminal = null
                            hint = "已删除 ${selected.label} 及其导线。"
                        }
                    }
                    if (selected.confidence < 0.8) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "识别置信度 ${(selected.confidence * 100).toInt()}%，请核对后再计算。",
                            color = LabColors.Accent,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    when (selected.type) {
                        ComponentType.POWER_SOURCE -> ParamSlider(
                            key = "${selected.id}-voltage",
                            title = "电源电压", valueText = "${fmt(selected.voltage)}V",
                            value = selected.voltage.toFloat(), range = 1.5f..12f
                        ) { v -> updateComponent(selected.id) { it.copy(voltage = round1(v)) } }
                        ComponentType.RESISTOR -> ParamSlider(
                            key = "${selected.id}-resistance",
                            title = "电阻", valueText = "${fmt(selected.resistance)}Ω",
                            value = selected.resistance.toFloat(), range = 1f..50f
                        ) { v -> updateComponent(selected.id) { it.copy(resistance = round1(v)) } }
                        ComponentType.LAMP -> {
                            ParamSlider(
                                key = "${selected.id}-ratedVoltage",
                                title = "额定电压", valueText = "${fmt(selected.ratedVoltage)}V",
                                value = selected.ratedVoltage.toFloat(), range = 2.5f..12f
                            ) { v ->
                                updateComponent(selected.id) {
                                    val rv = round1(v)
                                    it.copy(
                                        ratedVoltage = rv,
                                        resistance = if (it.ratedPower > 0) rv * rv / it.ratedPower
                                        else it.resistance
                                    )
                                }
                            }
                            ParamSlider(
                                key = "${selected.id}-ratedPower",
                                title = "额定功率", valueText = "${fmt(selected.ratedPower)}W",
                                value = selected.ratedPower.toFloat(), range = 0.5f..10f
                            ) { v ->
                                updateComponent(selected.id) {
                                    val rp = round1(v).coerceAtLeast(0.1)
                                    it.copy(
                                        ratedPower = rp,
                                        resistance = it.ratedVoltage * it.ratedVoltage / rp
                                    )
                                }
                            }
                            Text(
                                "灯丝电阻按 R = U额²/P额 自动计算：${fmt(selected.resistance)}Ω",
                                color = LabColors.TextSecondary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        ComponentType.RHEOSTAT -> {
                            ParamSlider(
                                key = "${selected.id}-slider",
                                title = "滑片位置",
                                valueText = "${(selected.sliderPosition * 100).toInt()}% · " +
                                    "接入 ${fmt(selected.maxResistance * selected.sliderPosition)}Ω",
                                value = selected.sliderPosition.toFloat(), range = 0f..1f
                            ) { v ->
                                updateComponent(selected.id) {
                                    it.copy(sliderPosition = v.toDouble().coerceIn(0.0, 1.0))
                                }
                            }
                            ParamSlider(
                                key = "${selected.id}-maxResistance",
                                title = "最大阻值", valueText = "${fmt(selected.maxResistance)}Ω",
                                value = selected.maxResistance.toFloat(), range = 5f..50f
                            ) { v -> updateComponent(selected.id) { it.copy(maxResistance = round1(v)) } }
                        }
                        ComponentType.SWITCH -> {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (selected.closed) "开关状态：闭合（接通）" else "开关状态：断开",
                                    color = LabColors.TextPrimary
                                )
                                LabChip(if (selected.closed) "断开开关" else "闭合开关") {
                                    updateComponent(selected.id) { it.copy(closed = !it.closed) }
                                }
                            }
                        }
                        ComponentType.AMMETER -> Text(
                            "电流表串联使用，测所在支路电流；切勿并联在电源两端（短路）。",
                            color = LabColors.TextSecondary, style = MaterialTheme.typography.bodyMedium
                        )
                        ComponentType.VOLTMETER -> Text(
                            "电压表并联在被测元件两端，测其电压；所在支路几乎无电流。",
                            color = LabColors.TextSecondary, style = MaterialTheme.typography.bodyMedium
                        )
                        ComponentType.WIRE -> Text(
                            "导线电阻为 0，把两个端子直接连通。",
                            color = LabColors.TextSecondary, style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }

        // ---------- 导线管理 ----------
        if (editor.wires.isNotEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    Text("导线（点 ✕ 删除）", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (wire in editor.wires) {
                            val fromLabel = editor.component(wire.fromComponent)?.label ?: wire.fromComponent
                            val toLabel = editor.component(wire.toComponent)?.label ?: wire.toComponent
                            LabChip(
                                "$fromLabel.${if (wire.fromTerminalA) "A" else "B"}—" +
                                    "$toLabel.${if (wire.toTerminalA) "A" else "B"} ✕"
                            ) {
                                editorState.value = editorState.value.withoutWire(wire.id)
                                hint = "已删除导线 $fromLabel—$toLabel。"
                            }
                        }
                    }
                }
            }
        }

        // ---------- 实时结果 ----------
        GlassCard(Modifier.fillMaxWidth()) {
            Column {
                Text("实时计算结果", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(8.dp))
                if (editor.components.isEmpty()) {
                    Text("画布上还没有元件。", color = LabColors.TextSecondary)
                } else {
                    for (c in editor.components) {
                        val r = solution.results[c.id]
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 3.dp),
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
            }
        }

        // ---------- 动态推理链 ----------
        GlassCard(Modifier.fillMaxWidth()) {
            Column {
                Text("动态分析推理链", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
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

        // ---------- 结构说明 ----------
        GlassCard(Modifier.fillMaxWidth()) {
            Column {
                Text("电路结构说明", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(8.dp))
                for (line in structureLines) {
                    Text(
                        "· $line",
                        color = LabColors.TextSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }

        // ---------- 保存 / 载入实验 ----------
        GlassCard(Modifier.fillMaxWidth()) {
            Column {
                Text("保存实验", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = experimentName,
                        onValueChange = { experimentName = it },
                        label = { Text("实验名称") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    LabChip("保存") {
                        val name = experimentName.ifBlank { "我的实验" }
                        onSaveExperiment(name, editorState.value.encode())
                        saveFeedback = "已保存实验「$name」。"
                    }
                }
                saveFeedback?.let { feedback ->
                    Spacer(Modifier.height(8.dp))
                    Text(feedback, color = LabColors.Primary, style = MaterialTheme.typography.bodyMedium)
                }
                if (experiments.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("已保存实验", color = LabColors.TextPrimary, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    for ((name, json) in experiments) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(name, color = LabColors.TextSecondary)
                            LabChip("载入") {
                                runCatching { EditorState.decode(json) }
                                    .onSuccess { loaded ->
                                        editorState.value = loaded
                                        selectedId = null; pendingTerminal = null
                                        saveFeedback = "已载入实验「$name」。"
                                    }
                                    .onFailure {
                                        saveFeedback = "实验「$name」数据损坏，无法载入。"
                                    }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** 参数滑杆行：标题 + 当前值 + 玻璃滑杆。[key] 变化时重建滑杆，避免旧回调闭包。 */
@Composable
private fun ParamSlider(
    key: String,
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, color = LabColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, color = LabColors.Primary, style = MaterialTheme.typography.bodyMedium)
        }
        key(key) {
            GlassSlider(
                value = value.coerceIn(range.start, range.endInclusive),
                valueRange = range,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth().height(42.dp)
            )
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
            .clickable { onClick() }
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
        ComponentType.WIRE, ComponentType.SWITCH -> "U=${fmt(abs(voltage))}V"
        ComponentType.VOLTMETER -> "示数 ${fmt(abs(voltage))}V"
        ComponentType.AMMETER -> "示数 ${fmt(abs(current))}A"
        ComponentType.POWER_SOURCE ->
            "U=${fmt(abs(voltage))}V 输出 I=${fmt(abs(current))}A P=${fmt(abs(power))}W"
        else -> "U=${fmt(abs(voltage))}V I=${fmt(abs(current))}A P=${fmt(abs(power))}W"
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

private fun round1(v: Float): Double = (v * 10).toInt() / 10.0

private fun fmt(v: Double): String {
    if (!v.isFinite()) return "—"
    return String.format("%.2f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

/** 示例：电源—开关—电流表—灯泡—滑动变阻器串联，电压表测变阻器两端电压。 */
private fun defaultDemo(): EditorState {
    val components = listOf(
        PlacedComponent("c1", ComponentType.POWER_SOURCE, 0.14f, 0.52f, label = "电源", voltage = 6.0),
        PlacedComponent("c2", ComponentType.SWITCH, 0.36f, 0.16f, label = "S1", closed = true),
        PlacedComponent("c3", ComponentType.AMMETER, 0.62f, 0.16f, label = "A1"),
        PlacedComponent(
            "c4", ComponentType.LAMP, 0.87f, 0.52f, label = "L1",
            resistance = 12.0, ratedVoltage = 6.0, ratedPower = 3.0
        ),
        PlacedComponent(
            "c5", ComponentType.RHEOSTAT, 0.5f, 0.86f, label = "RP1",
            sliderPosition = 0.5, maxResistance = 20.0
        ),
        PlacedComponent("c6", ComponentType.VOLTMETER, 0.5f, 0.6f, label = "V1")
    )
    val wires = listOf(
        WireLink("w1", "c1", true, "c2", true),    // 电源+ → 开关
        WireLink("w2", "c2", false, "c3", true),   // 开关 → 电流表
        WireLink("w3", "c3", false, "c4", true),   // 电流表 → 灯泡
        WireLink("w4", "c4", false, "c5", false),  // 灯泡 → 变阻器B
        WireLink("w5", "c5", true, "c1", false),   // 变阻器A → 电源−
        WireLink("w6", "c6", true, "c5", true),    // 电压表A → 变阻器A
        WireLink("w7", "c6", false, "c5", false)   // 电压表B → 变阻器B
    )
    return EditorState(components, wires)
}
