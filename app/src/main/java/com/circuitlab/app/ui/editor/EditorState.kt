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

    fun withComponent(updated: PlacedComponent): EditorState =
        copy(components = components.map { if (it.id == updated.id) updated else it })

    /** 删除元件时同时删除与它相连的导线，避免悬空引用。 */
    fun withoutComponent(id: String): EditorState = copy(
        components = components.filter { it.id != id },
        wires = wires.filter { it.fromComponent != id && it.toComponent != id }
    )

    fun withoutWire(id: String): EditorState = copy(wires = wires.filter { it.id != id })

    /**
     * 转为引擎模型：并查集把被导线连通的端子合并为节点。
     * ground 取电源 B 端所在组（负极）；无电源时取首个元件 B 端组；空电路给占位地节点。
     * 未连接的端子自成节点（悬空支路，引擎按断路处理，不编造连接）。
     */
    fun toCircuit(): Circuit {
        if (components.isEmpty()) {
            return Circuit(listOf(CircuitNode("gnd")), emptyList(), "gnd")
        }
        val uf = UnionFind()
        for (c in components) {
            uf.add(c.terminalKey(true)); uf.add(c.terminalKey(false))
        }
        val knownIds = components.map { it.id }.toSet()
        for (w in wires) {
            if (w.fromComponent !in knownIds || w.toComponent !in knownIds) continue
            uf.union(
                "${w.fromComponent}#${if (w.fromTerminalA) "A" else "B"}",
                "${w.toComponent}#${if (w.toTerminalA) "A" else "B"}"
            )
        }
        fun nodeIdOf(componentId: String, isA: Boolean): String =
            "n_" + uf.find("$componentId#${if (isA) "A" else "B"}").replace('#', '_')

        val circuitComponents = components.map { c ->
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
        val groundSource = components.firstOrNull { it.type == ComponentType.POWER_SOURCE }
            ?: components.first()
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
        components.forEachIndexed { i, c ->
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
        wires.forEachIndexed { i, w ->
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
        /**
         * 由引擎模型反建编辑器状态（识别结果 / 示例电路载入编辑器用）：
         * 元件沿椭圆自动布局（电源在左），同一节点的端子用导线链式连通，
         * 保证再 [toCircuit] 后连接关系与原电路一致。
         */
        fun fromCircuit(circuit: Circuit): EditorState {
            val ordered = circuit.components.sortedBy {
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
                )
            }
            // 同一节点的端子链式连线：第一个端子依次连其余端子
            val terminalsByNode = LinkedHashMap<String, MutableList<Pair<String, Boolean>>>()
            for (c in circuit.components) {
                terminalsByNode.getOrPut(c.nodeA) { mutableListOf() }.add(c.id to true)
                terminalsByNode.getOrPut(c.nodeB) { mutableListOf() }.add(c.id to false)
            }
            val wires = mutableListOf<WireLink>()
            var seq = 0
            for ((_, terminals) in terminalsByNode) {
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
            val root = JsonParser(json).parse() as? Map<*, *>
                ?: throw IllegalArgumentException("实验数据格式不正确：根节点不是对象")
            val comps = (root["components"] as? List<*>) ?: emptyList<Any>()
            val components = comps.mapNotNull { item ->
                val m = item as? Map<*, *> ?: return@mapNotNull null
                val id = m["id"] as? String ?: return@mapNotNull null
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
                )
            }
            val wireItems = (root["wires"] as? List<*>) ?: emptyList<Any>()
            val knownIds = components.map { it.id }.toSet()
            val wires = wireItems.mapNotNull { item ->
                val m = item as? Map<*, *> ?: return@mapNotNull null
                val from = m["fromComponent"] as? String ?: return@mapNotNull null
                val to = m["toComponent"] as? String ?: return@mapNotNull null
                if (from !in knownIds || to !in knownIds) return@mapNotNull null
                WireLink(
                    id = m["id"] as? String ?: "w_${from}_$to",
                    fromComponent = from,
                    fromTerminalA = m["fromTerminalA"] as? Boolean ?: true,
                    toComponent = to,
                    toTerminalA = m["toTerminalA"] as? Boolean ?: true
                )
            }
            return EditorState(components, wires)
        }

        private fun Map<*, *>.num(key: String, default: Double): Double =
            (this[key] as? Number)?.toDouble() ?: default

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

/** 极简 JSON 解析器（对象/数组/字符串/数字/布尔/null），仅供 [EditorState.decode] 使用。 */
private class JsonParser(private val text: String) {
    private var pos = 0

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

    private fun readValue(): Any? = when (peek()) {
        '{' -> readObject()
        '[' -> readArray()
        '"' -> readString()
        't' -> { expect("true"); true }
        'f' -> { expect("false"); false }
        'n' -> { expect("null"); null }
        else -> readNumber()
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
                            sb.append(text.substring(pos, pos + 4).toInt(16).toChar())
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
