package com.circuitlab.app.recognition

import com.circuitlab.app.ui.editor.EditorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V11 原图位置识别离线回归：提示词要求 position/orientation，
 * 解析器保留归一化坐标与朝向（含百分数/千分标尺容错），
 * 转入编辑器后按原图相对位置摆放。
 */
class RecognitionPositionTest {

    private val json = """
    {
      "problemText": "", "knownConditions": [], "asked": [],
      "groundNodeId": "n5",
      "components": [
        {"id":"R1","type":"RESISTOR","nodeA":"n1","nodeB":"n2","label":"R1","resistance":10,"position":{"x":0.30,"y":0.16},"orientation":"horizontal","confidence":0.95},
        {"id":"R2","type":"RESISTOR","nodeA":"n2","nodeB":"n3","label":"R2","resistance":10,"position":{"x":68,"y":16},"orientation":"horizontal","confidence":0.95},
        {"id":"S1","type":"SWITCH","nodeA":"n1","nodeB":"n6","label":"S1","closed":false,"position":[0.20,0.48],"orientation":"horizontal","confidence":0.95},
        {"id":"R3","type":"RESISTOR","nodeA":"n6","nodeB":"n2","label":"R3","resistance":10,"position":{"x":420,"y":480},"orientation":"horizontal","confidence":0.95},
        {"id":"S2","type":"SWITCH","nodeA":"n2","nodeB":"n3","label":"S2","closed":false,"x":0.66,"y":0.48,"orientation":"horizontal","confidence":0.95},
        {"id":"A","type":"AMMETER","nodeA":"n3","nodeB":"n4","label":"A","position":{"x":0.86,"y":0.55},"orientation":"vertical","confidence":0.95},
        {"id":"S","type":"SWITCH","nodeA":"n5","nodeB":"n4","label":"S","closed":false,"position":{"x":0.62,"y":0.82},"orientation":"horizontal","confidence":0.95},
        {"id":"P","type":"POWER_SOURCE","nodeA":"n1","nodeB":"n5","label":"电源","voltage":6,"position":{"x":0.25,"y":0.82},"orientation":"horizontal","confidence":0.95}
      ],
      "nodes": [
        {"id":"n1","position":{"x":0.12,"y":0.48}},
        {"id":"n2","position":{"x":0.52,"y":0.16}},
        {"id":"n3","position":{"x":0.86,"y":0.30}}
      ],
      "uncertainties": []
    }
    """.trimIndent()

    @Test fun promptRequiresPositionAndOrientation() {
        val prompt = AiCircuitParser.systemPromptFor(RecognitionMode.CIRCUIT_ONLY)
        assertTrue(prompt.contains("position"))
        assertTrue(prompt.contains("orientation"))
        assertTrue(prompt.contains("归一化坐标"))
        assertTrue(prompt.contains("左右/上下次序必须与原图一致"))
    }

    @Test fun parserKeepsNormalizedPositions() {
        val r = AiCircuitParser.parseJson(json, mode = RecognitionMode.CIRCUIT_ONLY)
        assertFalse(r.parseFailed)
        val c = r.circuit!!
        fun comp(id: String) = c.components.first { it.id == id }
        assertEquals(0.30, comp("R1").imageX!!, 0.001)
        assertEquals(0.16, comp("R1").imageY!!, 0.001)
        // 百分数标尺 68/16 -> 0.68/0.16；千分标尺 420/480 -> 0.42/0.48
        assertEquals(0.68, comp("R2").imageX!!, 0.001)
        assertEquals(0.42, comp("R3").imageX!!, 0.001)
        assertEquals(0.48, comp("R3").imageY!!, 0.001)
        assertEquals(false, comp("R1").imageVertical)
        assertEquals(true, comp("A").imageVertical)
        // 节点位置保留
        val n2 = c.nodes.first { it.id == "n2" }
        assertEquals(0.52, n2.imageX!!, 0.001)
        assertNotNull(c.nodes.first { it.id == "n1" }.imageX)
    }

    @Test fun editorKeepsOriginalRelativePositions() {
        val r = AiCircuitParser.parseJson(json, mode = RecognitionMode.CIRCUIT_ONLY)
        val editor = EditorState.fromCircuit(r.circuit!!)
        fun p(id: String) = editor.components.first { it.id == id }
        assertTrue(p("R1").x < p("R2").x)
        assertTrue(p("R1").y < p("S1").y)
        assertTrue(p("S1").y < p("P").y)
        assertTrue(p("S2").x < p("A").x)
        assertTrue(p("A").vertical)
        assertFalse(p("R1").vertical)
        // 存档往返保留朝向与位置
        val restored = EditorState.decode(editor.encode())
        val a = restored.components.first { it.id == "A" }
        assertTrue(a.vertical)
        assertEquals(p("A").x, a.x, 0.001f)
    }
}
