package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.math.abs

/**
 * V5 场景测试夹具：6 个测试电路 + 场景不变量断言 + 旧存档 JSON 样例。
 * V15 起保留坐标严格落点（不吸附不推开），夹具位置本身须不重叠；
 * 排版形式仍须整理到零相交。
 */
object SceneFixtures {

    /** 测试视口：典型手机竖屏画布（dp）。 */
    val VIEWPORT = SceneRect(0f, 0f, 384f, 576f)

    private fun placed(
        id: String, type: ComponentType, x: Float, y: Float, label: String,
        resistance: Double = 10.0, voltage: Double = 6.0, closed: Boolean = true,
        sliderPosition: Double = 0.5, maxResistance: Double = 20.0
    ) = PlacedComponent(
        id = id, type = type, x = x, y = y, label = label,
        resistance = resistance, voltage = voltage, closed = closed,
        sliderPosition = sliderPosition, maxResistance = maxResistance
    )

    private fun wire(id: String, from: String, fromA: Boolean, to: String, toA: Boolean) =
        WireLink(id, from, fromA, to, toA)

    /** 1 单电阻串联：6V / 10Ω = 0.6A。保留坐标严格落点，位置本身不重叠。 */
    fun singleResistor() = EditorState(
        components = listOf(
            placed("P", ComponentType.POWER_SOURCE, 0.25f, 0.75f, "电源"),
            placed("R1", ComponentType.RESISTOR, 0.75f, 0.25f, "R1", resistance = 10.0)
        ),
        wires = listOf(
            wire("w1", "P", true, "R1", true),
            wire("w2", "R1", false, "P", false)
        )
    )

    /** 2 两电阻串联：6V/(10+20)=0.2A，U1=2V、U2=4V。 */
    fun seriesTwo() = EditorState(
        components = listOf(
            placed("P", ComponentType.POWER_SOURCE, 0.2f, 0.8f, "电源"),
            placed("R1", ComponentType.RESISTOR, 0.8f, 0.2f, "R1", resistance = 10.0),
            placed("R2", ComponentType.RESISTOR, 0.5f, 0.5f, "R2", resistance = 20.0)
        ),
        wires = listOf(
            wire("w1", "P", true, "R1", true),
            wire("w2", "R1", false, "R2", true),
            wire("w3", "R2", false, "P", false)
        )
    )

    /** 3 两电阻并联：支路 0.6A / 0.3A，干路 0.9A。 */
    fun parallelTwo() = EditorState(
        components = listOf(
            placed("P", ComponentType.POWER_SOURCE, 0.5f, 0.9f, "电源"),
            placed("R1", ComponentType.RESISTOR, 0.3f, 0.3f, "R1", resistance = 10.0),
            placed("R2", ComponentType.RESISTOR, 0.7f, 0.3f, "R2", resistance = 20.0)
        ),
        wires = listOf(
            wire("w1", "P", true, "R1", true),
            wire("w2", "P", true, "R2", true),
            wire("w3", "R1", false, "P", false),
            wire("w4", "R2", false, "P", false)
        )
    )

    /** 4 混联：R1=10 串 (R2=10 ∥ R3=15=6)，总 16Ω，干路 0.375A，并联电压 2.25V。 */
    fun mixed() = EditorState(
        components = listOf(
            placed("P", ComponentType.POWER_SOURCE, 0.15f, 0.5f, "电源"),
            placed("R1", ComponentType.RESISTOR, 0.45f, 0.5f, "R1", resistance = 10.0),
            placed("R2", ComponentType.RESISTOR, 0.75f, 0.3f, "R2", resistance = 10.0),
            placed("R3", ComponentType.RESISTOR, 0.75f, 0.7f, "R3", resistance = 15.0)
        ),
        wires = listOf(
            wire("w1", "P", true, "R1", true),
            wire("w2", "R1", false, "R2", true),
            wire("w3", "R1", false, "R3", true),
            wire("w4", "R2", false, "P", false),
            wire("w5", "R3", false, "P", false)
        )
    )

    /** 5 变阻器动态：R1=10 串变阻器（最大 20Ω），滑片位置可变。 */
    fun rheostat(sliderPosition: Double = 0.25) = EditorState(
        components = listOf(
            placed("P", ComponentType.POWER_SOURCE, 0.2f, 0.2f, "电源"),
            placed("R1", ComponentType.RESISTOR, 0.8f, 0.2f, "R1", resistance = 10.0),
            placed("RP", ComponentType.RHEOSTAT, 0.5f, 0.8f, "RP",
                sliderPosition = sliderPosition, maxResistance = 20.0)
        ),
        wires = listOf(
            wire("w1", "P", true, "R1", true),
            wire("w2", "R1", false, "RP", true),
            wire("w3", "RP", false, "P", false)
        )
    )

    /** 6 多开关：S1 干路，S2 控制 R2 并联支路（R1=R2=10Ω）。 */
    fun multiSwitch(s1Closed: Boolean = true, s2Closed: Boolean = true) = EditorState(
        components = listOf(
            placed("P", ComponentType.POWER_SOURCE, 0.15f, 0.5f, "电源"),
            placed("S1", ComponentType.SWITCH, 0.4f, 0.2f, "S1", closed = s1Closed),
            placed("R1", ComponentType.RESISTOR, 0.7f, 0.2f, "R1", resistance = 10.0),
            placed("S2", ComponentType.SWITCH, 0.4f, 0.8f, "S2", closed = s2Closed),
            placed("R2", ComponentType.RESISTOR, 0.7f, 0.8f, "R2", resistance = 10.0)
        ),
        wires = listOf(
            wire("w1", "P", true, "S1", true),
            wire("w2", "S1", false, "R1", true),
            wire("w3", "S1", false, "S2", true),
            wire("w4", "S2", false, "R2", true),
            wire("w5", "R1", false, "P", false),
            wire("w6", "R2", false, "P", false)
        )
    )

    /** 6 个测试电路（名称 -> 状态），不变量批量断言用。 */
    fun sixCircuits(): List<Pair<String, EditorState>> = listOf(
        "单电阻串联" to singleResistor(),
        "两电阻串联" to seriesTwo(),
        "两电阻并联" to parallelTwo(),
        "混联" to mixed(),
        "变阻器动态" to rheostat(),
        "多开关" to multiSwitch()
    )

    /**
     * 场景硬不变量（6 电路 × 两种布局模式共用）：
     * 元件矩形零相交且净距达标、标签零重叠且全在视口内且无一省略、
     * 导线全部正交且不穿元件内部、节点分支数 ≥3、跨线弧只出现在不同网络之间。
     */
    fun assertSceneInvariants(scene: CircuitScene, config: SceneConfig = SceneConfig()) {
        val comps = scene.components
        for (i in comps.indices) {
            for (j in i + 1 until comps.size) {
                assertTrue(
                    "元件 ${comps[i].id} 与 ${comps[j].id} 相交/净距不足: ${comps[i].rect} vs ${comps[j].rect}",
                    !comps[i].rect.inflated(config.minComponentGapDp / 2f)
                        .intersects(comps[j].rect.inflated(config.minComponentGapDp / 2f))
                )
            }
        }
        assertEquals("不应有放不下的标签", emptyList<String>(), scene.unplacedLabelIds)
        assertEquals("每个元件都应有标签", comps.size, scene.labels.size)
        for (label in scene.labels) {
            assertTrue("标签 ${label.componentId} 超出视口: ${label.rect}",
                scene.viewport.contains(label.rect))
            assertEquals(LabelPlacer.FONT_SIZE_SP, label.fontSizeSp, 0.001f)
            for (c in comps) {
                assertTrue("标签 ${label.componentId} 压住元件 ${c.id}",
                    !label.rect.intersects(c.rect))
            }
            for (w in scene.wires) {
                for (s in 0 until w.points.size - 1) {
                    assertTrue("标签 ${label.componentId} 压住导线 ${w.id}",
                        !segmentIntersectsRectInterior(w.points[s], w.points[s + 1], label.rect))
                }
            }
        }
        for (i in scene.labels.indices) {
            for (j in i + 1 until scene.labels.size) {
                assertTrue("标签 ${scene.labels[i].componentId} 与 ${scene.labels[j].componentId} 重叠",
                    !scene.labels[i].rect.intersects(scene.labels[j].rect))
            }
        }
        val netByWire = scene.wires.associate { it.id to it.netId }
        for (w in scene.wires) {
            assertTrue("导线 ${w.id} 至少两个点", w.points.size >= 2)
            for (s in 0 until w.points.size - 1) {
                val a = w.points[s]; val b = w.points[s + 1]
                assertTrue("导线 ${w.id} 第 $s 段不正交: $a -> $b",
                    abs(a.x - b.x) <= 0.01f || abs(a.y - b.y) <= 0.01f)
                for (c in comps) {
                    assertTrue("导线 ${w.id} 穿过元件 ${c.id} 内部",
                        !segmentIntersectsRectInterior(a, b, c.rect))
                }
            }
            for (arc in w.crossings) {
                assertTrue("跨线弧应在不同网络之间",
                    netByWire[arc.overWireId] != netByWire[arc.underWireId])
            }
        }
        for (junction in scene.junctions) {
            assertTrue("节点分支数应 ≥3，实际 ${junction.branchCount}", junction.branchCount >= 3)
        }
    }

    // ---------------- 旧存档 JSON 样例 ----------------

    /** EditorState.encode 的旧存档格式样例（version=1，串联电路）。 */
    val LEGACY_EDITOR_JSON: String =
        """{"version":1,"components":[""" +
        """{"id":"P","type":"POWER_SOURCE","x":0.2,"y":0.5,"label":"电源","resistance":10.0,"voltage":6.0,"closed":true,"sliderPosition":0.5,"maxResistance":20.0,"ratedVoltage":6.0,"ratedPower":3.0,"confidence":1.0},""" +
        """{"id":"R1","type":"RESISTOR","x":0.8,"y":0.5,"label":"R1","resistance":10.0,"voltage":6.0,"closed":true,"sliderPosition":0.5,"maxResistance":20.0,"ratedVoltage":6.0,"ratedPower":3.0,"confidence":1.0}""" +
        """],"wires":[""" +
        """{"id":"w1","fromComponent":"P","fromTerminalA":true,"toComponent":"R1","toTerminalA":true},""" +
        """{"id":"w2","fromComponent":"R1","fromTerminalA":false,"toComponent":"P","toTerminalA":false}""" +
        """]}"""

    /**
     * data/CircuitJson.encode 的格式样例（groundNodeId/nodes/components，混联电路）。
     * 本地 kotlinc 跑测试时 org.json 不在 classpath，故夹具按同一字段格式逐字段解析
     * （与 CircuitJson.decode 的容错口径一致：未知类型跳过、缺失字段用模型默认值）。
     */
    val LEGACY_CIRCUIT_JSON: String =
        """{"groundNodeId":"gnd","nodes":[{"id":"pos"},{"id":"mid"},{"id":"gnd"}],"components":[""" +
        """{"id":"P","type":"POWER_SOURCE","nodeA":"pos","nodeB":"gnd","label":"电源","resistance":0.0,"voltage":6.0,"closed":true,"sliderPosition":0.5,"maxResistance":0.0,"ratedVoltage":0.0,"ratedPower":0.0,"confidence":1.0},""" +
        """{"id":"R1","type":"RESISTOR","nodeA":"pos","nodeB":"mid","label":"R1","resistance":10.0,"voltage":0.0,"closed":true,"sliderPosition":0.5,"maxResistance":0.0,"ratedVoltage":0.0,"ratedPower":0.0,"confidence":1.0},""" +
        """{"id":"R2","type":"RESISTOR","nodeA":"mid","nodeB":"gnd","label":"R2","resistance":10.0,"voltage":0.0,"closed":true,"sliderPosition":0.5,"maxResistance":0.0,"ratedVoltage":0.0,"ratedPower":0.0,"confidence":1.0},""" +
        """{"id":"R3","type":"RESISTOR","nodeA":"mid","nodeB":"gnd","label":"R3","resistance":15.0,"voltage":0.0,"closed":true,"sliderPosition":0.5,"maxResistance":0.0,"ratedVoltage":0.0,"ratedPower":0.0,"confidence":1.0}""" +
        """]}"""

    /** 按 CircuitJson 格式逐字段解析样例为 [Circuit]（仅测试夹具用，非生产解析器）。 */
    fun parseCircuitJsonSample(json: String): Circuit {
        fun stringField(obj: String, key: String): String? =
            Regex(""""$key"\s*:\s*"([^"]*)"""").find(obj)?.groupValues?.get(1)
        fun numberField(obj: String, key: String, default: Double): Double =
            Regex(""""$key"\s*:\s*(-?[0-9.eE+-]+)""").find(obj)?.groupValues?.get(1)
                ?.toDoubleOrNull() ?: default
        fun boolField(obj: String, key: String, default: Boolean): Boolean =
            Regex(""""$key"\s*:\s*(true|false)""").find(obj)?.groupValues?.get(1)
                ?.toBooleanStrictOrNull() ?: default

        val ground = stringField(json, "groundNodeId") ?: "gnd"
        val nodesSection = json.substringAfter("\"nodes\"").substringBefore("\"components\"")
        val nodes = Regex(""""id"\s*:\s*"([^"]+)"""").findAll(nodesSection)
            .map { CircuitNode(it.groupValues[1]) }.toMutableList()
        val componentsSection = json.substringAfter("\"components\"")
        val components = Regex("""\{[^{}]*\}""").findAll(componentsSection).mapNotNull { m ->
            val obj = m.value
            val type = stringField(obj, "type")
                ?.let { runCatching { ComponentType.valueOf(it) }.getOrNull() }
                ?: return@mapNotNull null
            val id = stringField(obj, "id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val a = stringField(obj, "nodeA")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val b = stringField(obj, "nodeB")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (nodes.none { it.id == a }) nodes += CircuitNode(a)
            if (nodes.none { it.id == b }) nodes += CircuitNode(b)
            CircuitComponent(
                id = id, type = type, nodeA = a, nodeB = b,
                label = stringField(obj, "label") ?: "",
                resistance = numberField(obj, "resistance", 0.0),
                voltage = numberField(obj, "voltage", 0.0),
                closed = boolField(obj, "closed", true),
                sliderPosition = numberField(obj, "sliderPosition", 0.5),
                maxResistance = numberField(obj, "maxResistance", 0.0),
                ratedVoltage = numberField(obj, "ratedVoltage", 0.0),
                ratedPower = numberField(obj, "ratedPower", 0.0),
                confidence = numberField(obj, "confidence", 1.0)
            )
        }.toList()
        if (nodes.none { it.id == ground }) nodes += CircuitNode(ground)
        return Circuit(nodes, components, ground)
    }
}
