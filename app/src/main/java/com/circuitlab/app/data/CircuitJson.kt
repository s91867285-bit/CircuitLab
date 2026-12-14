package com.circuitlab.app.data

import com.circuitlab.app.ai.TeachingStep
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import org.json.JSONArray
import org.json.JSONObject

/**
 * Circuit <-> JSON（org.json，无额外依赖）。
 * 供 Room 的 circuitJson / stepsJson 字段与导入导出共用。
 * 解码容错：字段缺失用模型默认值；整体损坏返回 null，绝不编造电路。
 */
object CircuitJson {

    fun encode(circuit: Circuit): String {
        val root = JSONObject()
        root.put("groundNodeId", circuit.groundNodeId)
        root.put("nodes", JSONArray().apply {
            circuit.nodes.forEach { put(JSONObject().put("id", it.id)) }
        })
        root.put("components", JSONArray().apply {
            circuit.components.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id)
                    put("type", c.type.name)
                    put("nodeA", c.nodeA)
                    put("nodeB", c.nodeB)
                    put("label", c.label)
                    put("resistance", c.resistance)
                    put("voltage", c.voltage)
                    put("closed", c.closed)
                    put("sliderPosition", c.sliderPosition)
                    put("maxResistance", c.maxResistance)
                    put("ratedVoltage", c.ratedVoltage)
                    put("ratedPower", c.ratedPower)
                    put("confidence", c.confidence)
                    if (c.nodeC != null) put("nodeC", c.nodeC)
                    put("spdtPosition", c.spdtPosition)
                    put("batteryCells", c.batteryCells)
                    put("ledForwardVoltage", c.ledForwardVoltage)
                    // 实物图量程/接线柱透传（旧版解码忽略未知字段，向后兼容）
                    put("meterRange", c.meterRange.takeIf { it.isFinite() } ?: 0.0)
                    put("terminals", c.terminals.take(60))
                })
            }
        })
        return root.toString()
    }

    /** 别名，与 encode/decode 命名习惯兼容。 */
    fun toJson(circuit: Circuit): String = encode(circuit)
    fun fromJson(json: String): Circuit? = decode(json)

    fun decode(json: String): Circuit? {
        if (json.isBlank()) return null
        return try {
            val root = JSONObject(json)
            val nodes = mutableListOf<CircuitNode>()
            val nodeArr = root.optJSONArray("nodes") ?: JSONArray()
            for (i in 0 until nodeArr.length()) {
                val o = nodeArr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isNotBlank()) nodes += CircuitNode(id)
            }
            val components = mutableListOf<CircuitComponent>()
            val compArr = root.optJSONArray("components") ?: JSONArray()
            for (i in 0 until compArr.length()) {
                val o = compArr.optJSONObject(i) ?: continue
                val type = runCatching { ComponentType.valueOf(o.optString("type")) }.getOrNull()
                    ?: continue // 未知元件类型跳过，不猜测
                val id = o.optString("id")
                val a = o.optString("nodeA")
                val b = o.optString("nodeB")
                if (id.isBlank() || a.isBlank() || b.isBlank()) continue
                components += CircuitComponent(
                    id = id,
                    type = type,
                    nodeA = a,
                    nodeB = b,
                    label = o.optString("label"),
                    resistance = o.optDouble("resistance", 0.0),
                    voltage = o.optDouble("voltage", 0.0),
                    closed = o.optBoolean("closed", true),
                    sliderPosition = o.optDouble("sliderPosition", 0.5),
                    maxResistance = o.optDouble("maxResistance", 0.0),
                    ratedVoltage = o.optDouble("ratedVoltage", 0.0),
                    ratedPower = o.optDouble("ratedPower", 0.0),
                    confidence = o.optDouble("confidence", 1.0),
                    nodeC = o.optString("nodeC").takeIf { it.isNotBlank() },
                    spdtPosition = o.optInt("spdtPosition", 0),
                    batteryCells = o.optInt("batteryCells", 4),
                    ledForwardVoltage = o.optDouble("ledForwardVoltage", 2.0),
                    // 旧 JSON 无此二字段：量程 0（未识别）、接线柱空串
                    meterRange = o.optDouble("meterRange", 0.0)
                        .takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
                    terminals = o.optString("terminals").trim().take(60)
                )
                // 元件引用的节点若未声明，补入节点表（保持连接关系原样）
                if (nodes.none { it.id == a }) nodes += CircuitNode(a)
                if (nodes.none { it.id == b }) nodes += CircuitNode(b)
                val cNode = components.last().nodeC
                if (cNode != null && nodes.none { it.id == cNode }) {
                    nodes += CircuitNode(cNode)
                }
            }
            val ground = root.optString("groundNodeId").ifBlank {
                // 电源类含电池组（实物图常只有电池组，无 POWER_SOURCE）
                components.firstOrNull {
                    it.type == ComponentType.POWER_SOURCE ||
                        it.type == ComponentType.BATTERY_PACK
                }?.nodeB ?: nodes.firstOrNull()?.id ?: return null
            }
            if (nodes.none { it.id == ground }) nodes += CircuitNode(ground)
            Circuit(nodes, components, ground)
        } catch (e: Exception) {
            null
        }
    }

    /** 六步讲解 <-> JSON（ProblemEntity.stepsJson）。 */
    fun encodeSteps(steps: List<TeachingStep>): String =
        JSONArray().apply {
            steps.forEach { s ->
                put(JSONObject().apply {
                    put("title", s.title)
                    put("content", s.content)
                    put("highlightComponentIds", JSONArray(s.highlightComponentIds))
                    if (s.formula != null) put("formula", s.formula)
                })
            }
        }.toString()

    fun decodeSteps(json: String): List<TeachingStep> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val ids = mutableListOf<String>()
                    val idArr = o.optJSONArray("highlightComponentIds")
                    if (idArr != null) for (j in 0 until idArr.length()) {
                        idArr.optString(j).takeIf { it.isNotBlank() }?.let { ids += it }
                    }
                    add(
                        TeachingStep(
                            title = o.optString("title"),
                            content = o.optString("content"),
                            highlightComponentIds = ids,
                            formula = o.optString("formula").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
