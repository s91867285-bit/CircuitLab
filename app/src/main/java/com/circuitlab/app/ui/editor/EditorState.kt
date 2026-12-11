package com.circuitlab.app.ui.editor

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 电路编辑器状态（第二阶段自由搭建 + 第五阶段识别结果修正的共同落点）。
 *
 * 坐标 [x]/[y] 为归一化坐标 0..1（相对画布宽高），与屏幕尺寸无关，可直接序列化保存。
 * 每个元件有两个端子 A / B（A 在左、B 在右；电源 A 为正极、B 为负极）。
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
    val confidence: Double = 1.0
) {
    /** 端子键：并查集与导线引用统一用 "元件id#A" / "元件id#B"。 */
    fun terminalKey(isA: Boolean): String = if (isA) "$id#A" else "$id#B"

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
        confidence = confidence.finiteOr(1.0).coerceIn(0.0, 1.0)
    )

    companion object {
        /** 按类型给出初中实验常用默认值，[label] 由调用方按计数生成（如 R1、L1）。 */
        fun create(id: String, type: ComponentType, x: Float, y: Float, label: String): PlacedComponent =
            PlacedComponent(id = id, type = type, x = x, y = y, label = label)
    }
}

/** 导线连接：把 [fromComponent] 的一个端子与 [toComponent] 的一个端子连通（等电势）。 */
data class WireLink(
    val id: String,
    val fromComponent: String,
    val fromTerminalA: Boolean,
    val toComponent: String,
    val toTerminalA: Boolean
)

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

    /** 已被导线连接的端子键集合（"元件id#A/B"）。 */
    fun connectedTerminalKeys(): Set<String> {
        val known = components.map { it.id }.toSet()
        val out = HashSet<String>()
        for (w in wires) {
            if (w.fromComponent in known) out += "${w.fromComponent}#${if (w.fromTerminalA) "A" else "B"}"
            if (w.toComponent in known) out += "${w.toComponent}#${if (w.toTerminalA) "A" else "B"}"
        }
        return out
    }

    /** 尚未连接的端子（元件id to 是否A端），状态反馈/端子着色用。 */
    fun unconnectedTerminals(): List<Pair<String, Boolean>> {
        val connected = connectedTerminalKeys()
        return components.flatMap { c ->
            listOf(true, false).filter { isA -> c.terminalKey(isA) !in connected }
                .map { isA -> c.id to isA }
        }
    }

    /** 某元件已连接端子数 0..2。 */
    fun connectedTerminalCount(id: String): Int {
        val connected = connectedTerminalKeys()
        return listOf(true, false).count { isA -> "$id#${if (isA) "A" else "B"}" in connected }
    }

    /**
     * 一键自动整理：电源在左、其余元件沿圆角矩形回路均匀排布并吸附网格，
     * 连接关系/参数/导线全部不变，只改坐标。元件很多时回路自动加密。
     */
    fun autoArranged(): EditorState {
        if (components.isEmpty()) return this
        val ordered = components.sortedBy {
            when (it.type) {
                ComponentType.POWER_SOURCE -> 0
                ComponentType.SWITCH -> 1
                ComponentType.AMMETER -> 2
                ComponentType.VOLTMETER -> 4
                else -> 3
            }
        }
        val n = ordered.size
        val positions: Map<String, Pair<Float, Float>> = when {
            n == 1 -> mapOf(ordered[0].id to (0.5f to 0.5f))
            n == 2 -> mapOf(
                ordered[0].id to (0.22f to 0.5f),
                ordered[1].id to (0.78f to 0.5f)
            )
            else -> {
                // 矩形回路周长参数化：起点左中，顺时针（上→右→下→左）
                val left = 0.15f; val right = 0.85f; val top = 0.16f; val bottom = 0.84f
                val w = right - left; val h = bottom - top
                val perimeter = 2f * (w + h)
                ordered.mapIndexed { i, c ->
                    var d = perimeter * i / n
                    val pos = when {
                        d < h / 2f -> left to (0.5f - d)                       // 左边上行
                        d < h / 2f + w -> { d -= h / 2f; (left + d) to top }   // 顶边右行
                        d < h / 2f + w + h -> { d -= h / 2f + w; right to (top + d) } // 右边下行
                        d < h / 2f + 2f * w + h -> { d -= h / 2f + w + h; (right - d) to bottom } // 底边左行
                        else -> { d -= h / 2f + 2f * w + h; left to (bottom - d) } // 左边下段
                    }
                    c.id to (snapToGrid(pos.first) to snapToGrid(pos.second))
                }.toMap()
            }
        }
        return copy(components = components.map { c ->
            val pos = positions[c.id] ?: (c.x to c.y)
            c.copy(x = pos.first, y = pos.second).sanitized()
        })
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
            uf.add(c.terminalKey(true)); uf.add(c.terminalKey(false))
        }
        val knownIds = safeComponents.map { it.id }.toSet()
        for (w in wires.take(MAX_WIRES)) {
            if (w.fromComponent !in knownIds || w.toComponent !in knownIds) continue
            uf.union(
                "${w.fromComponent}#${if (w.fromTerminalA) "A" else "B"}",
                "${w.toComponent}#${if (w.toTerminalA) "A" else "B"}"
            )
        }
        fun nodeIdOf(componentId: String, isA: Boolean): String =
            "n_" + uf.find("$componentId#${if (isA) "A" else "B"}").replace('#', '_')

        val circuitComponents = safeComponents.map { c ->
            CircuitComponent(
                id = c.id,
                type = c.type,
                nodeA = nodeIdOf(c.id, true),
                nodeB = nodeIdOf(c.id, false),
                label = c.label,
                resistance = c.resistance,
                voltage = c.voltage,
                closed = c.closed,
                sliderPosition = c.sliderPosition,
                maxResistance = c.maxResistance,
                ratedVoltage = c.ratedVoltage,
                ratedPower = c.ratedPower,
                confidence = c.confidence
            )
        }
        val nodeIds = circuitComponents.flatMap { listOf(it.nodeA, it.nodeB) }.distinct()
        val groundSource = safeComponents.firstOrNull { it.type == ComponentType.POWER_SOURCE }
            ?: safeComponents.first()
        return Circuit(
            nodes = nodeIds.map { CircuitNode(it) },
            components = circuitComponents,
            groundNodeId = nodeIdOf(groundSource.id, false)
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
            sb.append('}')
        }
        sb.append("],\"wires\":[")
        wires.take(MAX_WIRES).forEachIndexed { i, w ->
            if (i > 0) sb.append(',')
            sb.append('{')
            sb.append("\"id\":").append(jsonString(w.id))
            sb.append(",\"fromComponent\":").append(jsonString(w.fromComponent))
            sb.append(",\"fromTerminalA\":").append(w.fromTerminalA)
            sb.append(",\"toComponent\":").append(jsonString(w.toComponent))
            sb.append(",\"toTerminalA\":").append(w.toTerminalA)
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
                if (it.type == ComponentType.POWER_SOURCE) 0 else 1
            }
            val n = ordered.size
            val placed = ordered.mapIndexed { i, c ->
                val (x, y) = if (n == 1) {
                    0.5f to 0.5f
                } else {
                    val angle = PI + i * 2.0 * PI / n // 首个（电源）在左侧
                    (0.5 + 0.34 * cos(angle)).toFloat() to (0.5 + 0.32 * sin(angle)).toFloat()
                }
                PlacedComponent(
                    id = c.id, type = c.type, x = x, y = y, label = c.label,
                    resistance = c.resistance, voltage = c.voltage, closed = c.closed,
                    sliderPosition = c.sliderPosition, maxResistance = c.maxResistance,
                    ratedVoltage = c.ratedVoltage, ratedPower = c.ratedPower,
                    confidence = c.confidence
                ).sanitized()
            }
            // 同一节点的端子链式连线：第一个端子依次连其余端子
            val terminalsByNode = LinkedHashMap<String, MutableList<Pair<String, Boolean>>>()
            for (c in ordered) {
                terminalsByNode.getOrPut(c.nodeA) { mutableListOf() }.add(c.id to true)
                terminalsByNode.getOrPut(c.nodeB) { mutableListOf() }.add(c.id to false)
            }
            val wires = mutableListOf<WireLink>()
            var seq = 0
            for ((_, terminals) in terminalsByNode) {
                if (wires.size >= MAX_WIRES) break
                if (terminals.size < 2) continue
                val first = terminals[0]
                for (t in terminals.drop(1)) {
                    wires += WireLink(
                        id = "w${seq++}",
                        fromComponent = first.first, fromTerminalA = first.second,
                        toComponent = t.first, toTerminalA = t.second
                    )
                }
            }
            return EditorState(placed, wires)
        }

        /** 解析 [encode] 产生的 JSON；字段缺失时用默认值，非法输入抛 [IllegalArgumentException]。 */
        fun decode(json: String): EditorState {
            require(json.length <= 1_000_000) { "实验数据过大" }
            val root = JsonParser(json).parse() as? Map<*, *>
                ?: throw IllegalArgumentException("实验数据格式不正确：根节点不是对象")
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
                    confidence = m.num("confidence", 1.0)
                ).sanitized()
            }.distinctBy { it.id }.take(MAX_COMPONENTS)
            val wireItems = (root["wires"] as? List<*>) ?: emptyList<Any>()
            val knownIds = components.map { it.id }.toSet()
            val wires = wireItems.take(MAX_WIRES * 2).mapNotNull { item ->
                val m = item as? Map<*, *> ?: return@mapNotNull null
                val from = m["fromComponent"] as? String ?: return@mapNotNull null
                val to = m["toComponent"] as? String ?: return@mapNotNull null
                if (from !in knownIds || to !in knownIds) return@mapNotNull null
                val fromA = m["fromTerminalA"] as? Boolean ?: true
                val toA = m["toTerminalA"] as? Boolean ?: true
                if (from == to && fromA == toA) return@mapNotNull null // 同端子自连无意义
                WireLink(
                    id = m["id"] as? String ?: "w_${from}_$to",
                    fromComponent = from,
                    fromTerminalA = fromA,
                    toComponent = to,
                    toTerminalA = toA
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
        if (pos != text.length) throw IllegalArgumentException("实验数据格式不正确：尾部有多余内容")
        return v
    }

    private fun skipWs() { while (pos < text.length && text[pos].isWhitespace()) pos++ }

    private fun peek(): Char {
        skipWs()
        if (pos >= text.length) throw IllegalArgumentException("实验数据格式不正确：意外结束")
        return text[pos]
    }

    private fun readValue(): Any? {
        // 深度上限：深嵌套 JSON（如 [[[[...）递归解析会 StackOverflow 闪退
        if (++depth > 64) throw IllegalArgumentException("实验数据格式不正确：嵌套过深")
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
        if (!text.startsWith(lit, pos)) throw IllegalArgumentException("实验数据格式不正确")
        pos += lit.length
    }

    private fun readObject(): Map<String, Any?> {
        pos++ // {
        val map = LinkedHashMap<String, Any?>()
        if (peek() == '}') { pos++; return map }
        while (true) {
            val key = readString()
            if (peek() != ':') throw IllegalArgumentException("实验数据格式不正确：缺少冒号")
            pos++
            map[key] = readValue()
            when (peek()) {
                ',' -> pos++
                '}' -> { pos++; return map }
                else -> throw IllegalArgumentException("实验数据格式不正确：对象未闭合")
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
                else -> throw IllegalArgumentException("实验数据格式不正确：数组未闭合")
            }
        }
    }

    private fun readString(): String {
        if (peek() != '"') throw IllegalArgumentException("实验数据格式不正确：应为字符串")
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
                                throw IllegalArgumentException("实验数据格式不正确：转义不完整")
                            }
                            val code = text.substring(pos, pos + 4).toIntOrNull(16)
                                ?: throw IllegalArgumentException("实验数据格式不正确：转义非法")
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("实验数据格式不正确：未知转义 \\$esc")
                    }
                }
                else -> sb.append(ch)
            }
        }
        throw IllegalArgumentException("实验数据格式不正确：字符串未闭合")
    }

    private fun readNumber(): Double {
        skipWs()
        val start = pos
        while (pos < text.length && text[pos] in "-+0123456789.eE") pos++
        if (start == pos) throw IllegalArgumentException("实验数据格式不正确：应为数值")
        return text.substring(start, pos).toDoubleOrNull()
            ?: throw IllegalArgumentException("实验数据格式不正确：数值非法")
    }
}

/** 端子三态（V5 画布契约）：空闲 / 已连接 / 连线中（待连起点或拖拽吸附目标）。 */
enum class TerminalState { IDLE, CONNECTED, WIRING }

/** 某端子当前三态；[pending] 为点选连线的起始端子（连线中优先于已连接显示）。 */
fun EditorState.terminalState(
    componentId: String,
    isA: Boolean,
    pending: Pair<String, Boolean>? = null
): TerminalState = when {
    pending != null && pending.first == componentId && pending.second == isA ->
        TerminalState.WIRING
    "$componentId#${if (isA) "A" else "B"}" in connectedTerminalKeys() ->
        TerminalState.CONNECTED
    else -> TerminalState.IDLE
}

/** 两端子之间是否已有导线（任一方向）。 */
fun EditorState.hasWireBetween(
    fromId: String, fromA: Boolean, toId: String, toA: Boolean
): Boolean = wires.any {
    (it.fromComponent == fromId && it.fromTerminalA == fromA &&
        it.toComponent == toId && it.toTerminalA == toA) ||
        (it.fromComponent == toId && it.fromTerminalA == toA &&
            it.toComponent == fromId && it.toTerminalA == fromA)
}

/**
 * 非法/危险连接检查（V5：只警告、不阻止，学生可故意搭错看后果）。
 * 返回警告文案；null 表示无明显问题。连接逻辑本身不变，调用方照常建线。
 * 只做能由这一对端子直接判定的检查，不臆测整图拓扑（整图短路仍由引擎判定）。
 */
fun EditorState.connectionWarning(
    fromId: String, fromA: Boolean, toId: String, toA: Boolean
): String? {
    val from = component(fromId) ?: return null
    val to = component(toId) ?: return null
    if (fromId == toId) {
        return if (from.type == ComponentType.POWER_SOURCE) {
            "警告：导线直接短接电源正负极，会短路（已连接，可撤销）。"
        } else {
            "警告：导线短接了 ${from.label} 两端，该元件被旁路（已连接，可撤销）。"
        }
    }
    val types = setOf(from.type, to.type)
    return when {
        types == setOf(ComponentType.POWER_SOURCE, ComponentType.AMMETER) ->
            "警告：电流表电阻近似为 0，不能直接并联在电源两端（已连接，可撤销）。"
        types == setOf(ComponentType.POWER_SOURCE, ComponentType.WIRE) ->
            "警告：导线元件直接接电源一端时注意另一端不要短接电源（已连接，可撤销）。"
        from.type == ComponentType.POWER_SOURCE &&
            to.type == ComponentType.POWER_SOURCE ->
            "警告：两个电源直接相连，电压不一致时会互相充放电（已连接，可撤销）。"
        from.type == ComponentType.VOLTMETER && to.type == ComponentType.AMMETER ->
            "提醒：电压表应并联在被测元件两端，电流表应串联在支路中（已连接）。"
        else -> null
    }
}
