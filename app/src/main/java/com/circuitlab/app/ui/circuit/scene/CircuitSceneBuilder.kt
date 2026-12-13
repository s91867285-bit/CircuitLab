package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.currentFromAToB
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import com.circuitlab.app.ui.editor.terminalLetter
import kotlin.math.abs

/**
 * 场景布局模式：保留编辑器坐标，或按某种排版形式自动整理。
 * 除 [KEEP_POSITIONS] 外均为「排版形式」：只改元件位置/朝向，
 * 连接关系与参数不变，整理结果可回写编辑器坐标后切回保留坐标。
 */
enum class SceneLayoutMode {
    /** 保留编辑器坐标（拖动/存档位置原样显示）。 */
    KEEP_POSITIONS,
    /** 矩形回路：电源左中、其余沿上/右/下三边按连接顺序排布。 */
    RECTANGULAR_LOOP,
    /** 横排：干路上下两行蛇形，元件全部横向（教科书式）。 */
    HORIZONTAL_ROWS,
    /** 竖排：干路左右两列蛇形，元件全部竖直。 */
    VERTICAL_COLUMNS,
    /** 紧凑：小间距小边距的矩形回路，整组向中心收拢。 */
    COMPACT_LOOP,
    /** 展开：大间距矩形回路，沿边铺满视口。 */
    EXPANDED_LOOP,
    /** 原图位置：按元件现有相对坐标铺满视口（识别转入未改动时即原图相对位置）。 */
    IMAGE_POSITIONS
}

/**
 * 场景构建器（V5 渲染管线入口）：EditorState/Circuit -> [CircuitScene]。
 * 流水线：布局（[LayoutEngine]）-> 布线（[WireRouter]）-> 节点 -> 标签（[LabelPlacer]），
 * 并按求解结果给导线定电流与颜色角色。纯 Kotlin、无 Android 依赖，绘制层只读结果。
 */
object CircuitSceneBuilder {

    /**
     * 由编辑器状态构建场景。
     * @param viewport 画布视口（dp），标签必须落在其内
     * @param solution 引擎求解结果；null 时导线一律未通电色
     * @param labelTexts 元件 id -> 标签文本覆盖；缺省用 [defaultLabelText]，空串表示不打标签
     * @param labelSizes 元件 id -> 标签实测尺寸覆盖；缺省用 [LabelPlacer.estimateSize] 估算
     */
    fun build(
        state: EditorState,
        viewport: SceneRect,
        solution: CircuitSolution? = null,
        layoutMode: SceneLayoutMode = SceneLayoutMode.KEEP_POSITIONS,
        selectedComponentId: String? = null,
        selectedWireId: String? = null,
        labelTexts: Map<String, String> = emptyMap(),
        labelSizes: Map<String, SceneSize> = emptyMap(),
        config: SceneConfig = SceneConfig(),
        orientations: Map<String, ComponentOrientation> = emptyMap()
    ): CircuitScene {
        val components = state.components
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .map { it.sanitized() }
        if (components.isEmpty()) return CircuitScene.empty(viewport)
        val knownIds = components.map { it.id }.toSet()
        val wires = state.wires
            .filter { it.fromComponent in knownIds && it.toComponent in knownIds }
            .filter { !(it.fromComponent == it.toComponent && it.fromIndex == it.toIndex) }
            .distinctBy { it.id }

        val placements = LayoutEngine.arrange(
            layoutMode, components, wires, viewport, config, orientations
        )

        val sceneComponents = components.map { c ->
            val p = placements.getValue(c.id)
            if (c.type == ComponentType.SPDT_SWITCH) {
                // 单刀双掷三端几何（不改 LayoutEngine）：A 公共端沿用布局端子，
                // B/C 两触点在另一侧上下（横向）/左右（纵向，符号 rotate90 后一致）分开 36dp。
                val center = p.rect.center
                val (termB, termC) = if (p.orientation == ComponentOrientation.VERTICAL) {
                    ScenePoint(center.x + 18f, p.rect.bottom) to
                        ScenePoint(center.x - 18f, p.rect.bottom)
                } else {
                    ScenePoint(p.rect.right, center.y - 18f) to
                        ScenePoint(p.rect.right, center.y + 18f)
                }
                SceneComponent(
                    id = c.id, type = c.type, label = c.label,
                    rect = p.rect, orientation = p.orientation,
                    terminalA = p.terminalA, terminalB = termB,
                    selected = c.id == selectedComponentId,
                    terminalC = termC
                )
            } else {
                SceneComponent(
                    id = c.id, type = c.type, label = c.label,
                    rect = p.rect, orientation = p.orientation,
                    terminalA = p.terminalA, terminalB = p.terminalB,
                    selected = c.id == selectedComponentId
                )
            }
        }
        val byId = sceneComponents.associateBy { it.id }

        // 等电位网络：并查集合并被导线连通的端子
        val uf = TerminalUnionFind()
        for (c in components) {
            for (idx in 0 until c.terminalCount) uf.add(c.terminalKey(idx))
        }
        for (w in wires) {
            uf.union(
                "${w.fromComponent}#${terminalLetter(w.fromIndex)}",
                "${w.toComponent}#${terminalLetter(w.toIndex)}"
            )
        }
        fun netIdOf(w: WireLink): String =
            uf.find("${w.fromComponent}#${terminalLetter(w.fromIndex)}")

        val requests = wires.map { w ->
            WireRouteRequest(
                id = w.id,
                netId = netIdOf(w),
                from = byId.getValue(w.fromComponent).terminal(w.fromIndex),
                to = byId.getValue(w.toComponent).terminal(w.toIndex)
            )
        }
        val routed = WireRouter.routeAll(
            requests, sceneComponents.map { it.rect }, viewport, config
        )
        val routedById = routed.associateBy { it.id }
        val wireCurrents = computeWireCurrents(components, wires, solution)

        val sceneWires = wires.map { w ->
            val r = routedById.getValue(w.id)
            val current = wireCurrents[w.id]
            val selected = w.id == selectedWireId
            SceneWire(
                id = w.id,
                fromComponentId = w.fromComponent, fromTerminalA = w.fromIndex == 0,
                toComponentId = w.toComponent, toTerminalA = w.toIndex == 0,
                fromTerminalIndex = w.fromIndex, toTerminalIndex = w.toIndex,
                netId = r.netId, points = r.points, crossings = r.crossings,
                colorRole = WireRouter.colorRole(solution?.fault, current, selected),
                current = current, selected = selected
            )
        }

        val terminalPoints = sceneComponents
            .flatMap { listOfNotNull(it.terminalA, it.terminalB, it.terminalC) }.toSet()
        val junctions = WireRouter.computeJunctions(routed, terminalPoints)

        val labelRequests = components.mapNotNull { c ->
            val text = labelTexts[c.id] ?: defaultLabelText(c)
            if (text.isBlank()) null
            else LabelRequest(
                componentId = c.id,
                text = text,
                size = labelSizes[c.id] ?: LabelPlacer.estimateSize(text, config.labelFontSizeSp),
                anchor = byId.getValue(c.id).rect
            )
        }
        val labelResult = LabelPlacer.place(
            labelRequests,
            sceneComponents.map { it.rect },
            sceneWires.map { it.points },
            viewport,
            config
        )

        var bounds = viewport
        for (c in sceneComponents) bounds = bounds.union(c.rect)
        for (w in sceneWires) bounds = bounds.union(SceneRect.bounding(w.points))
        for (l in labelResult.labels) bounds = bounds.union(l.rect)

        return CircuitScene(
            viewport = viewport,
            components = sceneComponents,
            wires = sceneWires,
            labels = labelResult.labels,
            junctions = junctions,
            unplacedLabelIds = labelResult.unplacedComponentIds,
            bounds = bounds
        )
    }

    /**
     * 由引擎模型构建场景（分析页/识别结果）：同节点端子链式连线，矩形回路自动整理。
     * 连接关系与原电路一致（经 [EditorState.fromCircuit]）。
     */
    fun build(
        circuit: Circuit,
        viewport: SceneRect,
        solution: CircuitSolution? = null,
        selectedComponentId: String? = null,
        selectedWireId: String? = null,
        labelTexts: Map<String, String> = emptyMap(),
        labelSizes: Map<String, SceneSize> = emptyMap(),
        config: SceneConfig = SceneConfig()
    ): CircuitScene = build(
        state = EditorState.fromCircuit(circuit),
        viewport = viewport,
        solution = solution,
        layoutMode = SceneLayoutMode.RECTANGULAR_LOOP,
        selectedComponentId = selectedComponentId,
        selectedWireId = selectedWireId,
        labelTexts = labelTexts,
        labelSizes = labelSizes,
        config = config
    )

    /** 默认标签文本：名称 + 关键数值（电阻 Ω、电源 V、变阻器当前接入 Ω、灯泡额定）。 */
    fun defaultLabelText(c: PlacedComponent): String {
        val name = c.label.ifBlank { c.id }
        val value = when (c.type) {
            ComponentType.POWER_SOURCE -> "${trimNum(c.voltage)}V"
            ComponentType.RESISTOR -> "${trimNum(c.resistance)}Ω"
            ComponentType.RHEOSTAT ->
                "${trimNum(c.maxResistance * c.sliderPosition.coerceIn(0.0, 1.0))}Ω"
            ComponentType.LAMP -> "${trimNum(c.ratedVoltage)}V ${trimNum(c.ratedPower)}W"
            ComponentType.MOTOR, ComponentType.BELL -> "${trimNum(c.resistance)}Ω"
            ComponentType.LED -> "${trimNum(c.ledForwardVoltage)}V"
            ComponentType.BATTERY_PACK -> "${c.batteryCells}节 ${trimNum(c.batteryCells * 1.5)}V"
            ComponentType.RESISTANCE_BOX -> "${trimNum(c.resistance)}Ω"
            ComponentType.SPDT_SWITCH -> if (c.spdtPosition == 1) "接右下路" else "接右上路"
            else -> ""
        }
        return if (value.isEmpty()) name else "$name $value"
    }

    // ---------------- 导线电流（KCL 树流） ----------------

    /**
     * 由元件电流推导每条导线的电流：每个等电位网络内，端子注入电流已知
     * （A 端注入 = -I(A->B)，B 端注入 = +I(A->B)；电源结果电流为输出电流，取负得 I(A->B)），
     * 导线图为树时叶剥离可唯一解出各边流量；含环时环上边以网络最大注入近似
     * （仅影响通电着色与粒子速度，不影响引擎数值）。无求解结果/短路/无电源时返回空。
     */
    private fun computeWireCurrents(
        components: List<PlacedComponent>,
        wires: List<WireLink>,
        solution: CircuitSolution?
    ): Map<String, Double> {
        if (solution == null || solution.results.isEmpty()) return emptyMap()
        // 端子注入电流（进入节点的方向为正）
        val injection = HashMap<String, Double>()
        for (c in components) {
            val result = solution.results[c.id] ?: continue
            // 电源符号例外集中在 currentFromAToB（L02），此处不再手工特判
            val iAb = currentFromAToB(c.type, result)
            injection[c.terminalKey(0)] = -iAb
            if (c.type == ComponentType.SPDT_SWITCH) {
                // 电流只经公共端与当前触点，未选触点注入为 0
                injection[c.terminalKey(1)] = if (c.spdtPosition == 0) iAb else 0.0
                injection[c.terminalKey(2)] = if (c.spdtPosition == 1) iAb else 0.0
            } else {
                injection[c.terminalKey(1)] = iAb
            }
        }
        // 按网络分组导线（并查集根）
        val uf = TerminalUnionFind()
        for (w in wires) {
            uf.union(
                "${w.fromComponent}#${terminalLetter(w.fromIndex)}",
                "${w.toComponent}#${terminalLetter(w.toIndex)}"
            )
        }
        val byNet = wires.groupBy {
            uf.find("${it.fromComponent}#${terminalLetter(it.fromIndex)}")
        }
        val currents = HashMap<String, Double>()
        for ((_, netWires) in byNet) {
            solveNetCurrents(netWires, injection, currents)
        }
        return currents
    }

    private fun solveNetCurrents(
        netWires: List<WireLink>,
        injection: Map<String, Double>,
        out: MutableMap<String, Double>
    ) {
        fun keyOf(componentId: String, index: Int) =
            "$componentId#${terminalLetter(index)}"
        val residual = HashMap<String, Double>()
        val adjacency = HashMap<String, MutableList<WireLink>>()
        for (w in netWires) {
            val a = keyOf(w.fromComponent, w.fromIndex)
            val b = keyOf(w.toComponent, w.toIndex)
            residual.putIfAbsent(a, injection[a] ?: 0.0)
            residual.putIfAbsent(b, injection[b] ?: 0.0)
            adjacency.getOrPut(a) { mutableListOf() } += w
            adjacency.getOrPut(b) { mutableListOf() } += w
        }
        val remaining = netWires.toMutableSet()
        // 叶剥离：度为 1 的端子，其唯一导线流量 = 该端子残余注入（离开端子方向）
        var progress = true
        while (progress && remaining.isNotEmpty()) {
            progress = false
            val degree = HashMap<String, Int>()
            for (w in remaining) {
                degree.merge(keyOf(w.fromComponent, w.fromIndex), 1, Int::plus)
                degree.merge(keyOf(w.toComponent, w.toIndex), 1, Int::plus)
            }
            for (w in remaining.toList()) {
                val a = keyOf(w.fromComponent, w.fromIndex)
                val b = keyOf(w.toComponent, w.toIndex)
                when {
                    degree[a] == 1 -> {
                        val flow = residual[a] ?: 0.0 // a -> b
                        out[w.id] = flow
                        residual[b] = (residual[b] ?: 0.0) + flow
                        remaining -= w; progress = true
                    }
                    degree[b] == 1 -> {
                        val flow = residual[b] ?: 0.0 // b -> a，换算为 from->to 方向
                        out[w.id] = -flow
                        residual[a] = (residual[a] ?: 0.0) + flow
                        remaining -= w; progress = true
                    }
                }
            }
        }
        if (remaining.isNotEmpty()) {
            // 环上边流量不唯一：以网络最大注入幅值近似（着色/粒子用）
            val approx = residual.values.maxOfOrNull { abs(it) } ?: 0.0
            for (w in remaining) out[w.id] = approx
        }
    }

    private fun trimNum(v: Double): String {
        if (!v.isFinite()) return "0"
        val rounded = kotlin.math.round(v * 100.0) / 100.0
        return if (rounded == kotlin.math.floor(rounded)) rounded.toLong().toString()
        else rounded.toString().trimEnd('0').trimEnd('.')
    }

    /** 端子并查集（EditorState 内部 UnionFind 不对外暴露，此处自备一份）。 */
    private class TerminalUnionFind {
        private val parent = HashMap<String, String>()
        fun add(key: String) { if (key !in parent) parent[key] = key }
        fun find(key: String): String {
            add(key)
            var root = key
            while (parent[root] != root) root = parent.getValue(root)
            var cur = key
            while (parent[cur] != root) {
                val next = parent.getValue(cur)
                parent[cur] = root
                cur = next
            }
            return root
        }
        fun union(a: String, b: String) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }
    }
}
