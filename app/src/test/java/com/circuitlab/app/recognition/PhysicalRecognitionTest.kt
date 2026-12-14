package com.circuitlab.app.recognition

import com.circuitlab.app.data.CircuitJson
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.EditorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 实物连接图识别解析层离线回归（不发网络）：
 * 测小灯泡额定功率实物图样例（2 节干电池、刀闸断开、变阻器接 C/B、
 * 电流表 -/0.6 串联、电压表 -/3 并灯泡、灯泡额定 2.5V）的
 * meterRange/terminals/position/closed/batteryCells 解析，
 * 非法量程清零、别名容错、变阻器 A/B 与 C/D 特殊接法、
 * CircuitJson/EditorState 透传与旧 JSON 兼容、PHYSICAL 题干保留。
 */
class PhysicalRecognitionTest {

    private val physicalJson = """
    {
      "problemText": "用如图所示的电路测小灯泡的额定功率，小灯泡的额定电压为2.5V，闭合开关前滑片应移到阻值最大处。",
      "knownConditions": ["小灯泡额定电压2.5V", "电源电压3V"],
      "asked": ["小灯泡的额定功率"],
      "groundNodeId": "gnd",
      "components": [
        {"id":"P","type":"BATTERY_PACK","nodeA":"pos","nodeB":"gnd","label":"电池组","batteryCells":2,"voltage":3,"terminals":"2节串联，正极在左","position":{"x":0.16,"y":0.78},"orientation":"horizontal","confidence":0.95},
        {"id":"S","type":"SWITCH","nodeA":"pos","nodeB":"n1","label":"S","closed":false,"position":{"x":0.30,"y":0.25},"orientation":"horizontal","confidence":0.95},
        {"id":"A","type":"AMMETER","nodeA":"n1","nodeB":"n2","label":"A","meterRange":0.6,"terminals":"-/0.6","position":{"x":0.52,"y":0.25},"orientation":"horizontal","confidence":0.95},
        {"id":"L","type":"LAMP","nodeA":"n2","nodeB":"n3","label":"L","ratedVoltage":2.5,"position":{"x":0.74,"y":0.25},"orientation":"horizontal","confidence":0.95},
        {"id":"R","type":"RHEOSTAT","nodeA":"n3","nodeB":"gnd","label":"R","maxResistance":20,"sliderPosition":0.5,"terminals":"接C和B，滑片P在中间","position":{"x":0.72,"y":0.78},"orientation":"horizontal","confidence":0.95},
        {"id":"V","type":"VOLTMETER","nodeA":"n2","nodeB":"n3","label":"V","meterRange":3,"terminals":"-/3","position":{"x":0.74,"y":0.52},"orientation":"vertical","confidence":0.95}
      ],
      "uncertainties": ["题目文字中滑片初始位置未给出，请核对"]
    }
    """.trimIndent()

    @Test fun physicalSampleParsesRangesTerminalsPositions() {
        val r = AiCircuitParser.parseJson(physicalJson, mode = RecognitionMode.PHYSICAL)
        assertFalse(r.parseFailed)
        assertEquals(RecognitionMode.PHYSICAL, r.mode)
        // PHYSICAL 按有题干处理：题干/已知/所求保留，题干类提示不滤
        assertTrue(r.problemText.contains("额定电压为2.5V"))
        assertTrue(r.knownConditions.any { it.contains("2.5V") })
        assertEquals(listOf("小灯泡的额定功率"), r.askedQuantities)
        assertTrue(r.uncertainties.any { it.contains("滑片初始位置未给出") })
        // 只有电池组也算有电源，不误报
        assertFalse(r.uncertainties.any { it.contains("未识别出电源") })

        val c = r.circuit!!
        val p = c.component("P")!!
        assertEquals(ComponentType.BATTERY_PACK, p.type)
        assertEquals(2, p.batteryCells)
        assertEquals(3.0, p.voltage, 1e-9)
        assertEquals(3.0, p.sourceVoltage(), 1e-9)
        assertEquals("2节串联，正极在左", p.terminals)
        assertEquals(0.16, p.imageX!!, 1e-9)
        assertEquals(0.78, p.imageY!!, 1e-9)

        val s = c.component("S")!!
        assertFalse(s.closed) // 刀闸断开
        assertEquals(0.30, s.imageX!!, 1e-9)
        assertEquals(0.25, s.imageY!!, 1e-9)

        val a = c.component("A")!!
        assertEquals(0.6, a.meterRange, 1e-9)
        assertEquals("-/0.6", a.terminals)
        assertEquals(0.52, a.imageX!!, 1e-9)

        val lamp = c.component("L")!!
        assertEquals(2.5, lamp.ratedVoltage, 1e-9)
        assertEquals(0.74, lamp.imageX!!, 1e-9)
        assertEquals(0.25, lamp.imageY!!, 1e-9)

        val rheostat = c.component("R")!!
        assertEquals("接C和B，滑片P在中间", rheostat.terminals)
        assertEquals(0.5, rheostat.sliderPosition, 1e-9) // 接入段 P-B 占总长一半
        assertEquals(20.0, rheostat.maxResistance, 1e-9)
        assertEquals(0.0, rheostat.meterRange, 1e-9) // 非电表量程恒 0

        val v = c.component("V")!!
        assertEquals(3.0, v.meterRange, 1e-9)
        assertEquals("-/3", v.terminals)
        // 电压表并联灯泡：两端节点与灯泡相同
        assertEquals(lamp.nodeA, v.nodeA)
        assertEquals(lamp.nodeB, v.nodeB)
        assertEquals(true, v.imageVertical)
    }

    @Test fun illegalMeterRangesClearedWithUncertainty() {
        val json = physicalJson
            .replace("\"meterRange\":0.6", "\"meterRange\":\"15A\"")
            .replace("\"meterRange\":3", "\"量程\":\"0.6V\"")
        val r = AiCircuitParser.parseJson(json, mode = RecognitionMode.PHYSICAL)
        val c = r.circuit!!
        // 电流表 15A、电压表 0.6V 都是非法档位：清 0（未识别）并点名核对
        assertEquals(0.0, c.component("A")!!.meterRange, 1e-9)
        assertEquals(0.0, c.component("V")!!.meterRange, 1e-9)
        assertTrue(r.uncertainties.any {
            it.contains("量程识别为15A") && it.contains("请核对它接的是哪两个接线柱")
        })
        assertTrue(r.uncertainties.any {
            it.contains("量程识别为0.6V") && it.contains("请核对它接的是哪两个接线柱")
        })
        // terminals 说明本身保留，供用户对照核对
        assertEquals("-/0.6", c.component("A")!!.terminals)
        assertEquals("-/3", c.component("V")!!.terminals)
    }

    @Test fun meterRangeAliasesAndTerminalsDerivation() {
        val json = """
        {"problemText":"题","knownConditions":[],"asked":[],"groundNodeId":"gnd",
         "components":[
           {"id":"P","type":"POWER_SOURCE","nodeA":"pos","nodeB":"gnd","label":"电源","voltage":3,"confidence":0.95},
           {"id":"A","type":"AMMETER","nodeA":"pos","nodeB":"n1","label":"A","range":"0.6A","接线柱":"-/0.6","confidence":0.95},
           {"id":"L","type":"LAMP","nodeA":"n1","nodeB":"gnd","label":"L","ratedVoltage":2.5,"confidence":0.95},
           {"id":"V","type":"VOLTMETER","nodeA":"n1","nodeB":"gnd","label":"V","terminal":"-/15","confidence":0.95}
         ],"uncertainties":[]}
        """.trimIndent()
        val r = AiCircuitParser.parseJson(json, mode = RecognitionMode.PHYSICAL)
        val c = r.circuit!!
        assertEquals(0.6, c.component("A")!!.meterRange, 1e-9) // range 别名 + 带单位
        assertEquals("-/0.6", c.component("A")!!.terminals) // 接线柱别名
        // meterRange 缺失时由 terminals "-/15" 推导
        assertEquals(15.0, c.component("V")!!.meterRange, 1e-9)
        assertEquals("-/15", c.component("V")!!.terminals) // terminal 别名
        assertFalse(r.uncertainties.any { it.contains("量程未识别") })

        // "0~3V" 式量程写法取上限；terminals 数组拼说明
        val json2 = json
            .replace("\"terminal\":\"-/15\"", "\"range\":\"0~3V\",\"terminals\":[\"-\",\"3\"]")
        val c2 = AiCircuitParser.parseJson(json2, mode = RecognitionMode.PHYSICAL).circuit!!
        assertEquals(3.0, c2.component("V")!!.meterRange, 1e-9)
        assertEquals("-/3", c2.component("V")!!.terminals)
    }

    @Test fun physicalMissingMeterRangeFlaggedButSymbolModeNot() {
        val json = physicalJson
            .replace("\"meterRange\":0.6,\"terminals\":\"-/0.6\",", "")
            .replace("\"meterRange\":3,\"terminals\":\"-/3\",", "")
        val physical = AiCircuitParser.parseJson(json, mode = RecognitionMode.PHYSICAL)
        assertEquals(0.0, physical.circuit!!.component("A")!!.meterRange, 1e-9)
        assertTrue(physical.uncertainties.any {
            it.contains("「A」量程未识别") && it.contains("-/0.6或-/3")
        })
        assertTrue(physical.uncertainties.any {
            it.contains("「V」量程未识别") && it.contains("-/3或-/15")
        })
        // 符号图模式电表常无量程，不打扰
        val problem = AiCircuitParser.parseJson(json, mode = RecognitionMode.PROBLEM)
        assertFalse(problem.uncertainties.any { it.contains("量程未识别") })
    }

    @Test fun rheostatUpperUpperAndLowerLowerCorrected() {
        // 接 C、D 两上柱：相当于导线，slider 置 0 并明确提示接错（不被改回中间）
        val cd = physicalJson.replace(
            "\"sliderPosition\":0.5,\"terminals\":\"接C和B，滑片P在中间\"",
            "\"sliderPosition\":0.5,\"terminals\":\"接C和D两个上接线柱\""
        )
        val rCd = AiCircuitParser.parseJson(cd, mode = RecognitionMode.PHYSICAL)
        assertEquals(0.0, rCd.circuit!!.component("R")!!.sliderPosition, 1e-9)
        assertTrue(rCd.uncertainties.any {
            it.contains("接C、D两个上接线柱") && it.contains("接错了")
        })

        // 接 A、B 两下柱：满阻定值电阻，slider 置 1 并提示滑片不起作用
        val ab = physicalJson.replace(
            "\"sliderPosition\":0.5,\"terminals\":\"接C和B，滑片P在中间\"",
            "\"sliderPosition\":0.5,\"terminals\":\"接A和B两个下接线柱\""
        )
        val rAb = AiCircuitParser.parseJson(ab, mode = RecognitionMode.PHYSICAL)
        assertEquals(1.0, rAb.circuit!!.component("R")!!.sliderPosition, 1e-9)
        assertTrue(rAb.uncertainties.any {
            it.contains("接A、B两个下接线柱") && it.contains("满阻")
        })
    }

    @Test fun batteryCellsDerivedFromVoltageWhenMissing() {
        val json = physicalJson.replace("\"batteryCells\":2,", "")
        val r = AiCircuitParser.parseJson(json, mode = RecognitionMode.PHYSICAL)
        val p = r.circuit!!.component("P")!!
        assertEquals(2, p.batteryCells) // 3V / 1.5V = 2 节，不默认 4 节
        assertEquals(3.0, p.voltage, 1e-9)
    }

    @Test fun terminalsTruncated() {
        val long = "接C和B，" + "滑片P位置说明".repeat(30)
        val json = physicalJson.replace("接C和B，滑片P在中间", long)
        val r = AiCircuitParser.parseJson(json, mode = RecognitionMode.PHYSICAL)
        val terminals = r.circuit!!.component("R")!!.terminals
        assertTrue(terminals.length <= 60)
        assertTrue(terminals.startsWith("接C和B"))
    }

    @Test fun circuitJsonAndEditorRoundTripKeepPhysicalFields() {
        val circuit = AiCircuitParser
            .parseJson(physicalJson, mode = RecognitionMode.PHYSICAL).circuit!!

        val restored = CircuitJson.decode(CircuitJson.encode(circuit))!!
        assertEquals(0.6, restored.component("A")!!.meterRange, 1e-9)
        assertEquals("-/0.6", restored.component("A")!!.terminals)
        assertEquals(3.0, restored.component("V")!!.meterRange, 1e-9)
        assertEquals("接C和B，滑片P在中间", restored.component("R")!!.terminals)

        val editor = EditorState.fromCircuit(circuit)
        val placedA = editor.components.first { it.id == "A" }
        assertEquals(0.6, placedA.meterRange, 1e-9)
        assertEquals("-/0.6", placedA.terminals)
        val editorRestored = EditorState.decode(editor.encode())
        val restoredV = editorRestored.components.first { it.id == "V" }
        assertEquals(3.0, restoredV.meterRange, 1e-9)
        assertEquals("-/3", restoredV.terminals)
        // 编辑器转回引擎模型仍透传
        val back = editorRestored.toCircuit()
        assertEquals(0.6, back.component("A")!!.meterRange, 1e-9)
        assertEquals("接C和B，滑片P在中间", back.component("R")!!.terminals)
    }

    @Test fun legacyJsonWithoutPhysicalFieldsCompatible() {
        val legacyCircuit = CircuitJson.decode(
            """{"groundNodeId":"gnd","nodes":[{"id":"pos"},{"id":"gnd"}],
               "components":[{"id":"A","type":"AMMETER","nodeA":"pos","nodeB":"gnd","label":"A"}]}"""
        )!!
        assertEquals(0.0, legacyCircuit.component("A")!!.meterRange, 1e-9)
        assertEquals("", legacyCircuit.component("A")!!.terminals)

        val legacyEditor = EditorState.decode(
            """{"version":1,"components":[{"id":"A","type":"AMMETER","x":0.5,"y":0.5,"label":"A"}],"wires":[]}"""
        )
        assertEquals(0.0, legacyEditor.components.first().meterRange, 1e-9)
        assertEquals("", legacyEditor.components.first().terminals)
    }

    @Test fun promptsJudgeSymbolVsPhysicalInAllModes() {
        for (mode in RecognitionMode.values()) {
            val p = AiCircuitParser.systemPromptFor(mode)
            assertTrue(p.contains("先判断图片是哪一种"))
            assertTrue(p.contains("电路图符号图"))
            assertTrue(p.contains("实物连接图"))
            // 实物详细规则三模式都在（自动判为实物时生效）
            assertTrue(p.contains("实物连接图规则"))
            assertTrue(p.contains("接C和B"))
            assertTrue(p.contains("P-B 段"))
            assertTrue(p.contains("meterRange"))
            assertTrue(p.contains("terminals"))
            assertTrue(p.contains("-/0.6"))
            assertTrue(p.contains("接 C、D 两个上接线柱"))
            assertTrue(p.contains("正负接反"))
            assertTrue(p.contains("每节 1.5V"))
        }
        val physical = AiCircuitParser.systemPromptFor(RecognitionMode.PHYSICAL)
        assertTrue(physical.contains("实物连接图结构识别器"))
        assertTrue(physical.contains("额定电压 2.5V"))
        assertTrue(physical.contains("ratedVoltage 2.5"))
        assertTrue(
            AiCircuitParser.userPromptFor(RecognitionMode.PHYSICAL, "题干")
                .contains("实物连接图")
        )
        // 只认电路模式即使判为实物也恒空题干
        assertTrue(
            AiCircuitParser.systemPromptFor(RecognitionMode.CIRCUIT_ONLY)
                .contains("problemText/knownConditions/asked\n也恒为空")
        )
        assertNotNull(RecognitionMode.valueOf("PHYSICAL"))
    }
}
