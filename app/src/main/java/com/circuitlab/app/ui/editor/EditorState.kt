package com.circuitlab.app.ui.editor

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.isSource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 电路编辑器状态（第二阶段自由搭建 + 第五阶段识别结果修正的共同落点）。
 *
 * 坐标 [x]/[y] 为归一化坐标 0..1（相对画布宽高），与屏幕尺寸无关，可直接序列化保存。
 * 每个元件有两个端子 A / B（A 在左、B 在右；电源 A 为正极、B 为负极）；
 * 单刀双掷开关有三个端子：A 公共端（左）、B/C 两路触点（右上/右下），
 * 端子序号 0=A、1=B、2=C（见 [PlacedComponent.terminalCount]）。
 * 导线连接用 [WireLink] 表达端子之间的连接；[EditorState.toCircuit] 用并查集把
 * 被导线连通的端子合并为同一电路节点，交给引擎求解。
 */
data class PlacedComponent(
    val id: String,
    val type: ComponentType,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val label: String = "",
    val resistance: Double = 10.0,
    val voltage: Double = 6.0,
    val closed: Boolean = true,
    val sliderPosition: Double = 0.5,
    val maxResistance: Double = 20.0,
    val ratedVoltage: Double = 6.0,
    val ratedPower: Double = 3.0,
    val confidence: Double = 1.0,
    /** 单刀双掷位置：0 = 公共端 A 接通 B，1 = 接通 C。 */
    val spdtPosition: Int = 0,
    /** 电池组节数（每节 1.5V，电压 = 节数 × 1.5）。 */
    val batteryCells: Int = 4,
    /** LED 正向导通电压 V（简化模型，约 2V）。 */
    val ledForwardVoltage: Double = 2.0,
    /** 符号是否竖直放置（识别原图朝向/矩形整理结果）；旧存档缺失为横向。 */
    val vertical: Boolean = false,
    /** 电表所选量程（电流表 0.6/3 A、电压表 3/15 V，实物图识别）；0.0 = 未识别/非电表。放末尾保既有构造兼容。 */
    val meterRange: Double = 0.0,
    /** 实际接线柱说明（实物图识别），如 "-/3"、"接C和B，滑片P在中间"；空串 = 未识别。 */
    val terminals: String = ""
) {
    /** 端子数：单刀双掷 3 个（A 公共/B/C 触点），其余 2 个。 */
    val terminalCount: Int get() = if (type == ComponentType.SPDT_SWITCH) 3 else 2

    /** 端子键：并查集与导线引用统一用 "元件id#A" / "#B" / "#C"（序号 0/1/2）。 */
    fun terminalKey(index: Int): String = "$id#${terminalLetter(index)}"
    fun terminalKey(isA: Boolean): String = terminalKey(if (isA) 0 else 1)

    /**
     * 数值净化：NaN/Infinity/越界值一律收敛到安全范围。
     * 识别结果、损坏的存档 JSON、滑杆异常回调都可能带入非有限值，
     * 若直达 Canvas/引擎/encode 会画崩、算崩或写出非法 JSON（NaN 字面量）。
     */
    fun sanitized(): PlacedComponent = copy(
        x = x.finiteOr(0.5f).coerceIn(0f, 1f),
        y = y.finiteOr(0.5f).coerceIn(0f, 1f),
        label = label.take(100),
        resistance = resistance.finiteOr(10.0).coerceIn(0.0, 1_000_000.0),
        voltage = voltage.finiteOr(6.0).coerceIn(0.0, 10_000.0),
        sliderPosition = sliderPosition.finiteOr(0.5).coerceIn(0.0, 1.0),
        maxResistance = maxResistance.finiteOr(20.0).coerceIn(0.0, 1_000_000.0),
        ratedVoltage = ratedVoltage.finiteOr(6.0).coerceIn(0.0, 10_000.0),
        ratedPower = ratedPower.finiteOr(3.0).coerceIn(0.0, 100_000.0),
        confidence = confidence.finiteOr(1.0).coerceIn(0.0, 1.0),
        spdtPosition = spdtPosition.coerceIn(0, 1),
        batteryCells = batteryCells.coerceIn(1, 16),
        ledForwardVoltage = ledForwardVoltage.finiteOr(2.0).coerceIn(0.0, 10.0),
        // 量程合法性（0.6/3、3/15）由识别解析层把关，这里只防非有限/负数/超长说明
        meterRange = meterRange.finiteOr(0.0).coerceIn(0.0, 1000.0),
        terminals = terminals.trim().take(60)
    ).let { c ->
        // 电池组电压与节数同步（显示/旧字段一致）；电阻箱阻值钳到档位范围 0–9999Ω
        when (c.type) {
            ComponentType.BATTERY_PACK -> c.copy(voltage = c.batteryCells * 1.5)
            ComponentType.RESISTANCE_BOX ->
                c.copy(resistance = c.resistance.coerceIn(0.0, 9999.0))
            else -> c
        }
    }

    companion object {
        /** 按类型给出初中实验常用默认值，[label] 由调用方按计数生成（如 R1、L1）。 */
        fun create(id: String, type: ComponentType, x: Float, y: Float, label: String): PlacedComponent {
            val base = PlacedComponent(id = id, type = type, x = x, y = y, label = label)
            return when (type) {
                // 电动机等效电阻约 10Ω；电铃线圈等效电阻约 20Ω
                ComponentType.MOTOR -> base.copy(resistance = 10.0)
                ComponentType.BELL -> base.copy(resistance = 20.0)
                // LED：导通电压约 2V + 等效电阻 10Ω（简化模型）
                ComponentType.LED -> base.copy(resistance = 10.0, ledForwardVoltage = 2.0)
                ComponentType.SPDT_SWITCH -> base.copy(spdtPosition = 0)
                // 电池组默认 4 节干电池 = 6V（与电源默认值一致）
                ComponentType.BATTERY_PACK -> base.copy(batteryCells = 4, voltage = 6.0)
                // 电阻箱默认 100Ω（档位 0–9999Ω）
                ComponentType.RESISTANCE_BOX -> base.copy(resistance = 100.0)
                else -> base
            }
        }
    }
}

/** 端子序号 -> 字母（0=A、1=B、2=C）。 */
fun terminalLetter(index: Int): String = when (index) {
    0 -> "A"; 2 -> "C"; else -> "B"
}

/**
 * 端子易懂说法（V15，界面/AI 文案统一）：不用 A端/B端 术语，
 * 按朝向说左端/右端（竖直时上端/下端）；单刀双掷说公共端/右上端/右下端。
 * 内部端子序号与 JSON 协议不变，只改给人看的说法。
 */
fun terminalSideName(index: Int, vertical: Boolean = false, spdt: Boolean = false): String =
    when {
        spdt && index == 0 -> "公共端"
        spdt && index == 2 -> "右下端"
        spdt -> "右上端"
        index == 0 -> if (vertical) "上端" else "左端"
        index == 2 -> "右下端"
        else -> if (vertical) "下端" else "右端"
    }

/**
 * 导线连接：把 [fromComponent] 的一个端子与 [toComponent] 的一个端子连通（等电势）。
 * 端子以序号为准（0=A、1=B、2=C，C 仅单刀双掷）；[fromTerminalA]/[toTerminalA]
 * 为旧存档兼容字段（序号 0 时为 true），新代码读 [fromIndex]/[toIndex]。
 */
data class WireLink(
    val id: String,
    val fromComponent: String,
    val fromTerminalA: Boolean,
    val toComponent: String,
    val toTerminalA: Boolean,
    val fromTerminalIndex: Int = if (fromTerminalA) 0 else 1,
    val toTerminalIndex: Int = if (toTerminalA) 0 else 1
) {
    val fromIndex: Int get() = fromTerminalIndex.coerceIn(0, 2)
    val toIndex: Int get() = toTerminalIndex.coerceIn(0, 2)

    companion object {
        /** 按端子序号建线（布尔兼容字段同步写出）。 */
        fun of(
            id: String, fromComponent: String, fromIndex: Int,
            toComponent: String, toIndex: Int
        ): WireLink = WireLink(
            id = id,
            fromComponent = fromComponent, fromTerminalA = fromIndex == 0,
            toComponent = toComponent, toTerminalA = toIndex == 0,
            fromTerminalIndex = fromIndex.coerceIn(0, 2),
            toTerminalIndex = toIndex.coerceIn(0, 2)
        )
    }
}

/** 并查集（路径压缩 + 按大小合并），端子分组用。 */
internal class UnionFind {
    private val parent = HashMap<String, String>()
    private val size = HashMap<String, Int>()

    fun add(key: String) {
        if (key !in parent) { parent[key] = key; size[key] = 1 }
    }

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
        if (ra == rb) return
        val sa = size[ra] ?: 1; val sb = size[rb] ?: 1
        if (sa < sb) {
            parent[ra] = rb; size[rb] = sa + sb
        } else {
            parent[rb] = ra; size[ra] = sa + sb
        }
    }
}

data class EditorState(
    val components: List<PlacedComponent> = emptyList(),
    val wires: List<WireLink> = emptyList()
) {
    fun component(id: String): PlacedComponent? = components.firstOrNull { it.id == id }

    fun withComponent(updated: PlacedComponent): EditorState {
        val safe = updated.sanitized()
        return copy(components = components.map { if (it.id == safe.id) safe else it })
    }

    /** 删除元件时同时删除与它相连的导线，避免悬空引用。 */
    fun withoutComponent(id: String): EditorState = copy(
        components = components.filter { it.id != id },
        wires = wires.filter { it.fromComponent != id && it.toComponent != id }
    )

    fun withoutWire(id: String): EditorState = copy(wires = wires.filter { it.id != id })

    /**
     * 把未接线的两端元件串入一根已有导线（V16 拖放到导线上自动连上）：
     * 原导线断开，其两端分别接元件左端（序号 0）与右端（序号 1）；
     * [flip] 为真时左右对调（画布按几何就近决定，避免导线交叉绕行）。
     * 不合资格返回 null、原状态不变：元件/导线不存在、单刀双掷（三端，
     * 无左右端语义）、元件已有任何导线（已接线的不乱改拓扑，防误短路）、
     * 导线端点就是该元件、导线数将超上限（净增一根）。
     * 新导线 id 由调用方生成（[newWireId1]/[newWireId2]，须互不相同且不撞现有）。
     */
    fun insertIntoWire(
        componentId: String,
        wireId: String,
        flip: Boolean,
        newWireId1: String,
        newWireId2: String
    ): EditorState? {
        val comp = component(componentId) ?: return null
        if (comp.terminalCount != 2) return null
        if (wires.any { it.fromComponent == componentId || it.toComponent == componentId }) {
            return null
        }
        val wire = wires.firstOrNull { it.id == wireId } ?: return null
        if (wire.fromComponent == componentId || wire.toComponent == componentId) return null
        if (component(wire.fromComponent) == null || component(wire.toComponent) == null) {
            return null
        }
        if (wires.size + 1 > MAX_WIRES) return null
        if (newWireId1.isBlank() || newWireId2.isBlank() || newWireId1 == newWireId2) return null
        if (wires.any { it.id == newWireId1 || it.id == newWireId2 }) return null
        val nearIndex = if (flip) 1 else 0
        val farIndex = if (flip) 0 else 1
        val replaced = wires.filter { it.id != wireId } + listOf(
            WireLink.of(
                newWireId1, wire.fromComponent, wire.fromIndex, componentId, nearIndex
            ),
            WireLink.of(
                newWireId2, componentId, farIndex, wire.toComponent, wire.toIndex
            )
        )
        return copy(wires = replaced)
    }

    /** 已被导线连接的端子键集合（"元件id#A/B"）。 */
    fun connectedTerminalKeys(): Set<String> {
        val known = components.map { it.id }.toSet()
        val out = HashSet<String>()
        for (w in wires) {
            if (w.fromComponent in known) out += "${w.fromComponent}#${terminalLetter(w.fromIndex)}"
            if (w.toComponent in known) out += "${w.toComponent}#${terminalLetter(w.toIndex)}"
        }
        return out
    }

    /** 尚未连接的端子（元件id to 端子序号），状态反馈/端子着色用。 */
    fun unconnectedTerminals(): List<Pair<String, Int>> {
        val connected = connectedTerminalKeys()
        return components.flatMap { c ->
            (0 until c.terminalCount).filter { idx -> c.terminalKey(idx) !in connected }
                .map { idx -> c.id to idx }
        }
    }

    /** 某元件已连接端子数（单刀双掷上限 3，其余 2）。 */
    fun connectedTerminalCount(id: String): Int {
        val connected = connectedTerminalKeys()
        val count = component(id)?.terminalCount ?: 2
        return (0 until count).count { idx -> "$id#${terminalLetter(idx)}" in connected }
    }

    /**
     * 找一个不与现有元件重叠的空位（点击/拖动添加时落点被占用或未指定位置用）。
     * 在网格候选点中按距[preferred]由近到远挑第一个不重叠的；全满时回退到 preferred 附近。
     */
    fun findFreePosition(preferredX: Float = 0.5f, preferredY: Float = 0.5f): Pair<Float, Float> {
        val px = preferredX.finiteOr(0.5f).coerceIn(0.08f, 0.92f)
        val py = preferredY.finiteOr(0.5f).coerceIn(0.1f, 0.9f)
        fun overlaps(x: Float, y: Float): Boolean = components.any { c ->
            val dx = (c.x - x) / 0.16f; val dy = (c.y - y) / 0.18f
            dx * dx + dy * dy < 1f
        }
        if (!overlaps(px, py)) return snapToGrid(px) to snapToGrid(py)
        val candidates = mutableListOf<Pair<Float, Float>>()
        var gx = 0.12f
        while (gx <= 0.9f) {
            var gy = 0.14f
            while (gy <= 0.88f) { candidates += gx to gy; gy += 0.12f }
            gx += 0.095f
        }
        val best = candidates
            .sortedBy { (x, y) -> (x - px) * (x - px) + (y - py) * (y - py) }
            .firstOrNull { (x, y) -> !overlaps(x, y) }
        return best ?: (snapToGrid(px) to snapToGrid(py))
    }

    /**
     * 转为引擎模型：并查集把被导线连通的端子合并为节点。
     * ground 取电源 B 端所在组（负极）；无电源时取首个元件 B 端组；空电路给占位地节点。
     * 未连接的端子自成节点（悬空支路，引擎按断路处理，不编造连接）。
     */
    fun toCircuit(): Circuit {
        // 去重（同 id 只留首个）+ 限量 + 净化：损坏存档/识别结果不拖垮引擎
        val safeComponents = components
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .take(MAX_COMPONENTS)
            .map { it.sanitized() }
        if (safeComponents.isEmpty()) {
            return Circuit(listOf(CircuitNode("gnd")), emptyList(), "gnd")
        }
        val uf = UnionFind()
        for (c in safeComponents) {
            for (idx in 0 until c.terminalCount) uf.add(c.terminalKey(idx))
        }
        val byId = safeComponents.associateBy { it.id }
        for (w in wires.take(MAX_WIRES)) {
            val from = byId[w.fromComponent] ?: continue
            val to = byId[w.toComponent] ?: continue
            // C 端导线只对单刀双掷有意义，其余忽略（防损坏存档造出孤立节点）
            if (w.fromIndex >= from.terminalCount || w.toIndex >= to.terminalCount) continue
            uf.union(
                "${w.fromComponent}#${terminalLetter(w.fromIndex)}",
                "${w.toComponent}#${terminalLetter(w.toIndex)}"
            )
        }
        fun nodeIdOf(componentId: String, index: Int): String =
            "n_" + uf.find("$componentId#${terminalLetter(index)}").replace('#', '_')

        val circuitComponents = safeComponents.map { c ->
            CircuitComponent(
                id = c.id,
                type = c.type,
                nodeA = nodeIdOf(c.id, 0),
                nodeB = nodeIdOf(c.id, 1),
                label = c.label,
                resistance = c.resistance,
                voltage = c.voltage,
                closed = c.closed,
                sliderPosition = c.sliderPosition,
                maxResistance = c.maxResistance,
                ratedVoltage = c.ratedVoltage,
                ratedPower = c.ratedPower,
                confidence = c.confidence,
                nodeC = if (c.type == ComponentType.SPDT_SWITCH) nodeIdOf(c.id, 2) else null,
                spdtPosition = c.spdtPosition,
                batteryCells = c.batteryCells,
                ledForwardVoltage = c.ledForwardVoltage,
                imageX = c.x.toDouble(), imageY = c.y.toDouble(),
                imageVertical = c.vertical,
                meterRange = c.meterRange,
                terminals = c.terminals
            )
        }
        val nodeIds = circuitComponents
            .flatMap { listOfNotNull(it.nodeA, it.nodeB, it.nodeC) }.distinct()
        val groundSource = safeComponents.firstOrNull { it.type.isSource }
            ?: safeComponents.first()
        return Circuit(
            nodes = nodeIds.map { CircuitNode(it) },
            components = circuitComponents,
            groundNodeId = nodeIdOf(groundSource.id, 1)
        )
    }

    // ---------------- JSON 序列化（手写，纯 Kotlin，可单测；保存实验用） ----------------

    fun encode(): String {
        val sb = StringBuilder()
        sb.append("{\"version\":1,\"components\":[")
        components.filter { it.id.isNotBlank() }.distinctBy { it.id }
            .take(MAX_COMPONENTS).map { it.sanitized() }
            .forEachIndexed { i, c ->
            if (i > 0) sb.append(',')
            sb.append('{')
            sb.append("\"id\":").append(jsonString(c.id))
            sb.append(",\"type\":").append(jsonString(c.type.name))
            sb.append(",\"x\":").append(c.x)
            sb.append(",\"y\":").append(c.y)
            sb.append(",\"label\":").append(jsonString(c.label))
            sb.append(",\"resistance\":").append(c.resistance)
            sb.append(",\"voltage\":").append(c.voltage)
            sb.append(",\"closed\":").append(c.closed)
            sb.append(",\"sliderPosition\":").append(c.sliderPosition)
            sb.append(",\"maxResistance\":").append(c.maxResistance)
            sb.append(",\"ratedVoltage\":").append(c.ratedVoltage)
            sb.append(",\"ratedPower\":").append(c.ratedPower)
            sb.append(",\"confidence\":").append(c.confidence)
            sb.append(",\"spdtPosition\":").append(c.spdtPosition)
            sb.append(",\"batteryCells\":").append(c.batteryCells)
            sb.append(",\"ledForwardVoltage\":").append(c.ledForwardVoltage)
            sb.append(",\"vertical\":").append(c.vertical)
            sb.append(",\"meterRange\":").append(c.meterRange)
            sb.append(",\"terminals\":").append(jsonString(c.terminals))
            sb.append('}')
        }
        sb.append("],\"wires\":[")
        wires.take(MAX_WIRES).forEachIndexed { i, w ->
            if (i > 0) sb.append(',')
            sb.append('{')
            sb.append("\"id\":").append(jsonString(w.id))
            sb.append(",\"fromComponent\":").append(jsonString(w.fromComponent))
            sb.append(",\"fromTerminalA\":").append(w.fromIndex == 0)
            sb.append(",\"fromTerminalIndex\":").append(w.fromIndex)
            sb.append(",\"toComponent\":").append(jsonString(w.toComponent))
            sb.append(",\"toTerminalA\":").append(w.toIndex == 0)
            sb.append(",\"toTerminalIndex\":").append(w.toIndex)
            sb.append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    companion object {
        /** 元件/导线数量上限：防损坏数据或连点添加把画布与引擎拖到 OOM/卡死。 */
        const val MAX_COMPONENTS = 200
        const val MAX_WIRES = 500

        /**
         * 由引擎模型反建编辑器状态（识别结果 / 示例电路载入编辑器用）：
         * 元件沿椭圆自动布局（电源在左），同一节点的端子用导线链式连通，
         * 保证再 [toCircuit] 后连接关系与原电路一致。
         */
        fun fromCircuit(circuit: Circuit): EditorState {
            val ordered = circuit.components
                .filter { it.id.isNotBlank() }
                .distinctBy { it.id }
                .take(MAX_COMPONENTS)
                .sortedBy {
                if (it.type.isSource) 0 else 1
            }
            val n = ordered.size
            val placed = ordered.mapIndexed { i, c ->
                // 识别给出了原图位置就按原图相对位置摆放（与原图对照一致），
                // 未给出的才沿椭圆兜底，不把整幅图自动排成另一副样子。
                val (x, y) = when {
                    c.imageX != null && c.imageY != null &&
                        c.imageX.isFinite() && c.imageY.isFinite() ->
                        c.imageX.toFloat().coerceIn(0f, 1f) to
                            c.imageY.toFloat().coerceIn(0f, 1f)
                    n == 1 -> 0.5f to 0.5f
                    else -> {
                        val angle = PI + i * 2.0 * PI / n // 首个（电源）在左侧
                        (0.5 + 0.34 * cos(angle)).toFloat() to
                            (0.5 + 0.32 * sin(angle)).toFloat()
                    }
                }
                PlacedComponent(
                    id = c.id, type = c.type, x = x, y = y, label = c.label,
                    resistance = c.resistance, voltage = c.voltage, closed = c.closed,
                    sliderPosition = c.sliderPosition, maxResistance = c.maxResistance,
                    ratedVoltage = c.ratedVoltage, ratedPower = c.ratedPower,
                    confidence = c.confidence,
                    spdtPosition = c.spdtPosition,
                    batteryCells = c.batteryCells,
                    ledForwardVoltage = c.ledForwardVoltage,
                    vertical = c.imageVertical ?: false,
                    meterRange = c.meterRange,
                    terminals = c.terminals
                ).sanitized()
            }
            // 同一节点的端子链式连线：第一个端子依次连其余端子（含单刀双掷 C 端）
            val terminalsByNode = LinkedHashMap<String, MutableList<Pair<String, Int>>>()
            for (c in ordered) {
                terminalsByNode.getOrPut(c.nodeA) { mutableListOf() }.add(c.id to 0)
                terminalsByNode.getOrPut(c.nodeB) { mutableListOf() }.add(c.id to 1)
                if (c.type == ComponentType.SPDT_SWITCH && c.nodeC != null) {
                    terminalsByNode.getOrPut(c.nodeC) { mutableListOf() }.add(c.id to 2)
                }
            }
            val wires = mutableListOf<WireLink>()
            var seq = 0
            for ((_, terminals) in terminalsByNode) {
                if (wires.size >= MAX_WIRES) break
                if (terminals.size < 2) continue
                val first = terminals[0]
                for (t in terminals.drop(1)) {
                    wires += WireLink.of(
                        id = "w${seq++}",
                        fromComponent = first.first, fromIndex = first.second,
                        toComponent = t.first, toIndex = t.second
                    )
                }
            }
            return EditorState(placed, wires)
        }

        /** 解析 [encode] 产生的 JSON；字段缺失时用默认值，非法输入抛 [IllegalArgumentException]。 */
        fun decode(json: String): EditorState {
            require(json.length <= 1_000_000) { "实验数据过大，无法打开" }
            val root = JsonParser(json).parse() as? Map<*, *>
                ?: throw IllegalArgumentException("实验无法打开，数据已损坏")
            val comps = (root["components"] as? List<*>) ?: emptyList<Any>()
            val components = comps.take(MAX_COMPONENTS * 2).mapNotNull { item ->
                val m = item as? Map<*, *> ?: return@mapNotNull null
                val id = (m["id"] as? String)?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val type = (m["type"] as? String)?.let {
                    runCatching { ComponentType.valueOf(it) }.getOrNull()
                } ?: return@mapNotNull null
                PlacedComponent(
                    id = id, type = type,
                    x = m.num("x", 0.5).toFloat(), y = m.num("y", 0.5).toFloat(),
                    label = m["label"] as? String ?: "",
                    resistance = m.num("resistance", 10.0),
                    voltage = m.num("voltage", 6.0),
                    closed = m["closed"] as? Boolean ?: true,
                    sliderPosition = m.num("sliderPosition", 0.5),
                    maxResistance = m.num("maxResistance", 20.0),
                    ratedVoltage = m.num("ratedVoltage", 6.0),
                    ratedPower = m.num("ratedPower", 3.0),
                    confidence = m.num("confidence", 1.0),
                    // 新字段缺失（旧存档）用默认值：单刀双掷接 B 路、电池组 4 节、LED 2V
                    spdtPosition = m.num("spdtPosition", 0.0).toInt(),
                    batteryCells = m.num("batteryCells", 4.0).toInt(),
                    ledForwardVoltage = m.num("ledForwardVoltage", 2.0),
                    vertical = m["vertical"] as? Boolean ?: false,
                    // 旧存档无量程/接线柱：0（未识别）/空串
                    meterRange = m.num("meterRange", 0.0),
                    terminals = m["terminals"] as? String ?: ""
                ).sanitized()
            }.distinctBy { it.id }.take(MAX_COMPONENTS)
            val wireItems = (root["wires"] as? List<*>) ?: emptyList<Any>()
            val knownIds = components.map { it.id }.toSet()
            val typeById = components.associate { it.id to it.type }
            val wires = wireItems.take(MAX_WIRES * 2).mapNotNull { item ->
                val m = item as? Map<*, *> ?: return@mapNotNull null
                val from = m["fromComponent"] as? String ?: return@mapNotNull null
                val to = m["toComponent"] as? String ?: return@mapNotNull null
                if (from !in knownIds || to !in knownIds) return@mapNotNull null
                // 端子序号优先；旧存档只有布尔字段时按 A=0/B=1 还原
                val fromIdx = (m["fromTerminalIndex"] as? Number)?.toInt()
                    ?: if (m["fromTerminalA"] as? Boolean ?: true) 0 else 1
                val toIdx = (m["toTerminalIndex"] as? Number)?.toInt()
                    ?: if (m["toTerminalA"] as? Boolean ?: true) 0 else 1
                if (fromIdx !in 0..2 || toIdx !in 0..2) return@mapNotNull null
                if (fromIdx == 2 && typeById[from] != ComponentType.SPDT_SWITCH) {
                    return@mapNotNull null
                }
                if (toIdx == 2 && typeById[to] != ComponentType.SPDT_SWITCH) {
                    return@mapNotNull null
                }
                if (from == to && fromIdx == toIdx) return@mapNotNull null // 同端子自连无意义
                WireLink.of(
                    id = m["id"] as? String ?: "w_${from}_$to",
                    fromComponent = from, fromIndex = fromIdx,
                    toComponent = to, toIndex = toIdx
                )
            }.distinctBy { it.id }.take(MAX_WIRES)
            return EditorState(components, wires)
        }

        private fun Map<*, *>.num(key: String, default: Double): Double =
            (this[key] as? Number)?.toDouble()?.finiteOr(default) ?: default

        private fun jsonString(s: String): String {
            val sb = StringBuilder("\"")
            for (ch in s) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (ch.code < 0x20) sb.append(String.format("\\u%04x", ch.code))
                    else sb.append(ch)
                }
            }
            return sb.append('"').toString()
        }
    }
}

/** 网格吸附步长（归一化坐标）：画布网格线与拖动吸附共用同一粒度。 */
const val GRID_STEP = 0.025f

/** 把归一化坐标吸附到网格；非有限值回退到画布中心。 */
fun snapToGrid(v: Float, step: Float = GRID_STEP): Float {
    if (!v.isFinite() || !step.isFinite() || step <= 0f) return 0.5f
    return (kotlin.math.round(v / step) * step).coerceIn(0f, 1f)
}

/**
 * 撤销/重做历史栈（纯逻辑，UI 层持有并用版本号触发重组）。
 * [push] 记录变更前的状态；连续相同状态不重复入栈；上限防内存膨胀。
 */
class EditorHistory(private val capacity: Int = 80) {
    private val undoStack = ArrayDeque<EditorState>()
    private val redoStack = ArrayDeque<EditorState>()
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun push(previous: EditorState) {
        if (undoStack.lastOrNull() == previous) return
        undoStack.addLast(previous)
        while (undoStack.size > capacity.coerceAtLeast(1)) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo(current: EditorState): EditorState? {
        val prev = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        return prev
    }

    fun redo(current: EditorState): EditorState? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        return next
    }

    fun clear() { undoStack.clear(); redoStack.clear() }
}

internal fun Double.finiteOr(default: Double): Double = if (isFinite()) this else default
internal fun Float.finiteOr(default: Float): Float = if (isFinite()) this else default

/** 极简 JSON 解析器（对象/数组/字符串/数字/布尔/null），仅供 [EditorState.decode] 使用。 */
private class JsonParser(private val text: String) {
    private var pos = 0
    private var depth = 0

    fun parse(): Any? {
        val v = readValue()
        skipWs()
        if (pos != text.length) throw IllegalArgumentException("这个实验打不开，存的数据坏了")
        return v
    }

    private fun skipWs() { while (pos < text.length && text[pos].isWhitespace()) pos++ }

    private fun peek(): Char {
        skipWs()
        if (pos >= text.length) throw IllegalArgumentException("这个实验打不开，存的数据不完整")
        return text[pos]
    }

    private fun readValue(): Any? {
        // 深度上限：深嵌套 JSON（如 [[[[...）递归解析会 StackOverflow 闪退
        if (++depth > 64) throw IllegalArgumentException("这个实验打不开，存的数据坏了")
        try {
            return when (peek()) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> readNumber()
            }
        } finally {
            depth--
        }
    }

    private fun expect(lit: String) {
        if (!text.startsWith(lit, pos)) throw IllegalArgumentException("实验无法打开，数据已损坏")
        pos += lit.length
    }

    private fun readObject(): Map<String, Any?> {
        pos++ // {
        val map = LinkedHashMap<String, Any?>()
        if (peek() == '}') { pos++; return map }
        while (true) {
            val key = readString()
            if (peek() != ':') throw IllegalArgumentException("实验无法打开，数据已损坏")
            pos++
            map[key] = readValue()
            when (peek()) {
                ',' -> pos++
                '}' -> { pos++; return map }
                else -> throw IllegalArgumentException("实验无法打开，数据不完整")
            }
        }
    }

    private fun readArray(): List<Any?> {
        pos++ // [
        val list = mutableListOf<Any?>()
        if (peek() == ']') { pos++; return list }
        while (true) {
            list += readValue()
            when (peek()) {
                ',' -> pos++
                ']' -> { pos++; return list }
                else -> throw IllegalArgumentException("实验无法打开，数据不完整")
            }
        }
    }

    private fun readString(): String {
        if (peek() != '"') throw IllegalArgumentException("这个实验打不开，存的数据坏了")
        pos++
        val sb = StringBuilder()
        while (pos < text.length) {
            val ch = text[pos++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= text.length) break
                    when (val esc = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> {
                            if (pos + 4 > text.length) {
                                throw IllegalArgumentException("实验无法打开，数据已损坏")
                            }
                            val code = text.substring(pos, pos + 4).toIntOrNull(16)
                                ?: throw IllegalArgumentException("实验无法打开，数据已损坏")
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("实验无法打开，数据已损坏")
                    }
                }
                else -> sb.append(ch)
            }
        }
        throw IllegalArgumentException("实验无法打开，数据不完整")
    }

    private fun readNumber(): Double {
        skipWs()
        val start = pos
        while (pos < text.length && text[pos] in "-+0123456789.eE") pos++
        if (start == pos) throw IllegalArgumentException("实验无法打开，数据已损坏")
        return text.substring(start, pos).toDoubleOrNull()
            ?: throw IllegalArgumentException("实验无法打开，数据已损坏")
    }
}

/** 端子三态（V5 画布契约）：空闲 / 已连接 / 连线中（待连起点或拖拽吸附目标）。 */
enum class TerminalState { IDLE, CONNECTED, WIRING }

/** 某端子当前三态；[pending] 为点选连线的起始端子（连线中优先于已连接显示）。 */
fun EditorState.terminalState(
    componentId: String,
    index: Int,
    pending: Pair<String, Int>? = null
): TerminalState = when {
    pending != null && pending.first == componentId && pending.second == index ->
        TerminalState.WIRING
    "$componentId#${terminalLetter(index)}" in connectedTerminalKeys() ->
        TerminalState.CONNECTED
    else -> TerminalState.IDLE
}

/** 两端子之间是否已有导线（任一方向）。 */
fun EditorState.hasWireBetween(
    fromId: String, fromIndex: Int, toId: String, toIndex: Int
): Boolean = wires.any {
    (it.fromComponent == fromId && it.fromIndex == fromIndex &&
        it.toComponent == toId && it.toIndex == toIndex) ||
        (it.fromComponent == toId && it.fromIndex == toIndex &&
            it.toComponent == fromId && it.toIndex == fromIndex)
}

/**
 * 非法/危险连接检查（V5：只警告、不阻止，学生可故意搭错看后果）。
 * 返回警告文案；null 表示无明显问题。连接逻辑本身不变，调用方照常建线。
 * 只做能由这一对端子直接判定的检查，不臆测整图拓扑（整图短路仍由引擎判定）。
 */
fun EditorState.connectionWarning(
    fromId: String, fromIndex: Int, toId: String, toIndex: Int
): String? {
    val from = component(fromId) ?: return null
    val to = component(toId) ?: return null
    if (fromId == toId) {
        return if (from.type.isSource) {
            "警告：这根导线直接连接电源正、负极，会造成短路（电流急剧增大）。连接已建立，可撤销。"
        } else {
            "警告：这根导线将 ${from.label} 两端直接短接，电流将绕过该元件使其不工作。连接已建立，可撤销。"
        }
    }
    val types = setOf(from.type, to.type)
    return when {
        from.type.isSource && to.type == ComponentType.AMMETER ||
            to.type.isSource && from.type == ComponentType.AMMETER ->
            "警告：电流表内阻近似为 0，不能直接并联在电源两端，否则会造成短路。连接已建立，可撤销。"
        from.type.isSource && to.type == ComponentType.WIRE ||
            to.type.isSource && from.type == ComponentType.WIRE ->
            "警告：导线一端接电源一极时，另一端不得再接回电源另一极，否则会造成短路。连接已建立，可撤销。"
        from.type.isSource && to.type.isSource ->
            "警告：两个电源直接相连，电压不一致时可能损坏电源。连接已建立，可撤销。"
        from.type == ComponentType.VOLTMETER && to.type == ComponentType.AMMETER ->
            "提醒：电压表应并联在被测元件两端，电流表应串联接入被测支路。连接已建立。"
        else -> null
    }
}
