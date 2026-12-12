package com.circuitlab.app.recognition

import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.ComponentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V10 多开关多电阻实机案例离线回归（模拟 AI 返回，不发网络）：
 * 干路 电源+S+电流表A+R3，支路一 S1+R1、支路二 S2+R2 并联。
 * 覆盖：标号不混（S/S1/S2、R1/R2/R3 逐个对应）、开关 closed 状态
 * 与缺省处理、并联支路判定、标号重复/缺失/互换修正、多电阻数值
 * 按号提取（=式/分别为/均为）与异常值核对、提示词强化断言。
 */
class MultiSwitchRecognitionTest {

    private fun caseJson(
        sClosed: String = """"closed":true,""",
        s1Closed: String = """"closed":true,""",
        s2Closed: String = """"closed":false,""",
        values: Boolean = true,
        known: String = """["电源电压6V"]""",
        extra: String = ""
    ): String {
        fun v(x: String) = if (values) x else ""
        return """
        {
          "problemText": "如图所示电路，电源电压6V",
          "knownConditions": $known,
          "asked": ["电流表示数"],
          "groundNodeId": "gnd",
          "components": [
            {"id":"P","type":"POWER_SOURCE","nodeA":"pos","nodeB":"gnd","label":"电源",${v(""""voltage":6,""")}"confidence":0.95},
            {"id":"S","type":"SWITCH","nodeA":"pos","nodeB":"n1","label":"S",$sClosed"confidence":0.95},
            {"id":"A","type":"AMMETER","nodeA":"n1","nodeB":"n2","label":"A","confidence":0.95},
            {"id":"R3","type":"RESISTOR","nodeA":"n2","nodeB":"n3","label":"R3",${v(""""resistance":5,""")}"confidence":0.93},
            {"id":"S1","type":"SWITCH","nodeA":"n3","nodeB":"n4","label":"S1",$s1Closed"confidence":0.93},
            {"id":"R1","type":"RESISTOR","nodeA":"n4","nodeB":"gnd","label":"R1",${v(""""resistance":10,""")}"confidence":0.93},
            {"id":"S2","type":"SWITCH","nodeA":"n3","nodeB":"n5","label":"S2",$s2Closed"confidence":0.93},
            {"id":"R2","type":"RESISTOR","nodeA":"n5","nodeB":"gnd","label":"R2",${v(""""resistance":20,""")}"confidence":0.93}
            $extra
          ],
          "uncertainties": []
        }
        """.trimIndent()
    }

    @Test fun multiSwitchTopologyLabelsAndStates() {
        val r = AiCircuitParser.parseJson(caseJson())
        assertFalse(r.parseFailed)
        val c = r.circuit!!
        assertEquals(8, c.components.size)
        // 标号逐个对应、不混
        assertEquals(
            setOf("电源", "S", "A", "R3", "S1", "R1", "S2", "R2"),
            c.components.map { it.label }.toSet()
        )
        assertEquals(10.0, c.component("R1")!!.resistance, 1e-9)
        assertEquals(20.0, c.component("R2")!!.resistance, 1e-9)
        assertEquals(5.0, c.component("R3")!!.resistance, 1e-9)
        // 开关状态逐只对应：S/S1 闭合、S2 断开
        assertTrue(c.component("S")!!.closed)
        assertTrue(c.component("S1")!!.closed)
        assertFalse(c.component("S2")!!.closed)
        // 并联支路判定：两支路一端同为 n3、另一端同为 gnd；
        // S1 与 R1 串联同支路（共享 n4），不是并联
        assertEquals("n3", c.component("S1")!!.nodeA)
        assertEquals("n3", c.component("S2")!!.nodeA)
        assertEquals(c.component("S1")!!.nodeB, c.component("R1")!!.nodeA)
        assertEquals("gnd", c.component("R1")!!.nodeB)
        assertEquals("gnd", c.component("R2")!!.nodeB)
        // 求解：仅 R1 支路通，干路 5+10=15Ω，6V/15Ω=0.4A；R2 支路无电流
        val solution = MnaCircuitEngine().solve(c)
        assertEquals(CircuitFault.NONE, solution.fault)
        assertEquals(0.4, kotlin.math.abs(solution.results["A"]!!.current), 1e-6)
        assertEquals(0.0, kotlin.math.abs(solution.results["R2"]!!.current), 1e-9)
        // 状态齐全不应产生缺省/全断开提示
        assertFalse(r.uncertainties.any { it.contains("开合状态未识别") })
        assertFalse(r.uncertainties.any { it.contains("所有开关都处于断开") })
    }

    @Test fun bothBranchSwitchesClosedParallelCurrent() {
        val r = AiCircuitParser.parseJson(
            caseJson(s2Closed = """"closed":true,""")
        )
        val c = r.circuit!!
        assertTrue(c.component("S2")!!.closed)
        // R1∥R2 = 20/3 Ω，干路总 5+20/3=35/3，I=6/(35/3)=18/35 A
        val solution = MnaCircuitEngine().solve(c)
        assertEquals(CircuitFault.NONE, solution.fault)
        assertEquals(
            18.0 / 35.0,
            kotlin.math.abs(solution.results["A"]!!.current), 1e-6
        )
    }

    @Test fun missingClosedDefaultsOpenWithPrompt() {
        // AI 省略 S1/S2 的 closed：暂按断开 + 点名核对 + 压低 confidence，
        // 不静默默认闭合；S 明确闭合不受影响
        val r = AiCircuitParser.parseJson(caseJson(s1Closed = "", s2Closed = ""))
        val c = r.circuit!!
        assertTrue(c.component("S")!!.closed)
        assertFalse(c.component("S1")!!.closed)
        assertFalse(c.component("S2")!!.closed)
        assertTrue(c.component("S1")!!.confidence <= 0.65)
        assertTrue(c.component("S2")!!.confidence <= 0.65)
        assertTrue(r.uncertainties.any {
            it.contains("S1") && it.contains("开合状态未识别") &&
                it.contains("暂按断开")
        })
        assertTrue(r.uncertainties.any {
            it.contains("S2") && it.contains("开合状态未识别")
        })
    }

    @Test fun closedStringVariants() {
        val r = AiCircuitParser.parseJson(
            caseJson(
                sClosed = """"closed":"落下",""",
                s1Closed = """"closed":"抬起",""",
                s2Closed = """"closed":"闭合","""
            )
        )
        val c = r.circuit!!
        assertTrue(c.component("S")!!.closed)
        assertFalse(c.component("S1")!!.closed)
        assertTrue(c.component("S2")!!.closed)
        assertFalse(r.uncertainties.any { it.contains("开合状态未识别") })
    }

    @Test fun allSwitchesOpenFlagged() {
        val r = AiCircuitParser.parseJson(
            caseJson(
                sClosed = """"closed":false,""",
                s1Closed = """"closed":false,""",
                s2Closed = """"closed":false,"""
            )
        )
        assertNotNull(r.circuit)
        assertTrue(r.uncertainties.any { it.contains("所有开关都处于断开") })
    }

    @Test fun duplicateAndMissingLabelsFixed() {
        // 两个 R1（不同位置）+ 一个无标号电阻：后者暂记不重名
        val json = """
        {"problemText":"","knownConditions":["电源电压6V"],"asked":[],
         "groundNodeId":"gnd","components":[
          {"id":"P","type":"POWER_SOURCE","nodeA":"pos","nodeB":"gnd","label":"电源","voltage":6,"confidence":0.95},
          {"id":"R1","type":"RESISTOR","nodeA":"pos","nodeB":"n1","label":"R1","resistance":10,"confidence":0.9},
          {"id":"Rx","type":"RESISTOR","nodeA":"n1","nodeB":"n2","label":"R1","resistance":20,"confidence":0.9},
          {"id":"C7","type":"RESISTOR","nodeA":"n2","nodeB":"gnd","label":"","resistance":5,"confidence":0.9}
         ],"uncertainties":[]}
        """.trimIndent()
        val r = AiCircuitParser.parseJson(json)
        val c = r.circuit!!
        val labels = c.components.map { it.label }
        assertEquals(labels.size, labels.toSet().size)
        assertTrue("R1" in labels)
        assertTrue("R1-2" in labels)
        // 无标号电阻暂记未占用编号（R1/R1-2 已占，暂记 R2）
        assertTrue(labels.any { it == "R2" })
        assertTrue(r.uncertainties.any { it.contains("都标为「R1」") })
        assertTrue(r.uncertainties.any { it.contains("标号未识别") })
    }

    @Test fun subscriptAndGenericPrefixedLabelsNormalized() {
        val json = caseJson()
            .replace(""""id":"R1","type":"RESISTOR"""", """"id":"r1","type":"RESISTOR"""")
            .replace(""""label":"R1"""", """"label":"R₁"""")
            .replace(""""label":"S1"""", """"label":"开关S1"""")
            .replace(""""label":"S2"""", """"label":"s2"""")
        val r = AiCircuitParser.parseJson(json)
        val c = r.circuit!!
        assertNotNull(c.component("R1"))
        assertEquals("R1", c.component("R1")!!.label)
        assertEquals("S1", c.components.first { it.id == "S1" }.label)
        assertEquals("S2", c.components.first { it.id == "S2" }.label)
    }

    @Test fun swappedLabelsFlaggedNotRewired() {
        // id/label 互换：R1 的 label 写成 R2、R2 的 label 写成 R1
        val json = caseJson()
            .replace(""""label":"R1"""", """"label":"R2"""")
            .replace(
                """"id":"R2","type":"RESISTOR","nodeA":"n5","nodeB":"gnd","label":"R2"""",
                """"id":"R2","type":"RESISTOR","nodeA":"n5","nodeB":"gnd","label":"R1""""
            )
        val r = AiCircuitParser.parseJson(json)
        val c = r.circuit!!
        // 连接不擅自对调，只点名请核对
        assertEquals("n4", c.component("R1")!!.nodeA)
        assertEquals("n5", c.component("R2")!!.nodeA)
        assertTrue(r.uncertainties.any { it.contains("可能互换") })
    }

    @Test fun switchParallelAcrossResistorFlagged() {
        // AI 把支路开关 S1 误写成并联在 R1 两端
        val json = caseJson().replace(
            """"id":"S1","type":"SWITCH","nodeA":"n3","nodeB":"n4"""",
            """"id":"S1","type":"SWITCH","nodeA":"n4","nodeB":"gnd""""
        )
        val r = AiCircuitParser.parseJson(json)
        assertTrue(r.uncertainties.any {
            it.contains("S1") && it.contains("并联在「R1」两端") &&
                it.contains("短接")
        })
    }

    @Test fun resistorValuesExtractedByLabelNotSwapped() {
        // 数值全缺失，已知条件顺序打乱：仍须按标号对号入座
        val r = AiCircuitParser.parseJson(
            caseJson(
                values = false,
                known = """["R3=5Ω","电源电压6V","R2=20Ω","R1=10Ω"]"""
            )
        )
        val c = r.circuit!!
        assertEquals(6.0, c.component("P")!!.voltage, 1e-9)
        assertEquals(10.0, c.component("R1")!!.resistance, 1e-9)
        assertEquals(20.0, c.component("R2")!!.resistance, 1e-9)
        assertEquals(5.0, c.component("R3")!!.resistance, 1e-9)
    }

    @Test fun resistorValuesRespectivelyAndShared() {
        val respectively = AiCircuitParser.parseJson(
            caseJson(
                values = false,
                known = """["电源电压6V","R1、R2、R3的阻值分别为10Ω、20Ω、5Ω"]"""
            )
        )
        val c1 = respectively.circuit!!
        assertEquals(10.0, c1.component("R1")!!.resistance, 1e-9)
        assertEquals(20.0, c1.component("R2")!!.resistance, 1e-9)
        assertEquals(5.0, c1.component("R3")!!.resistance, 1e-9)

        // R3 有值、R1/R2 缺失且题干说均为 15Ω
        val sharedJson = caseJson(
            values = false,
            known = """["电源电压6V","R3=5Ω","R1与R2的阻值均为15Ω"]"""
        )
        val c2 = AiCircuitParser.parseJson(sharedJson).circuit!!
        assertEquals(15.0, c2.component("R1")!!.resistance, 1e-9)
        assertEquals(15.0, c2.component("R2")!!.resistance, 1e-9)
        assertEquals(5.0, c2.component("R3")!!.resistance, 1e-9)
    }

    @Test fun absurdResistanceFlaggedForCheck() {
        val json = caseJson().replace(
            """"label":"R1","resistance":10""",
            """"label":"R1","resistance":100000"""
        )
        val r = AiCircuitParser.parseJson(json)
        assertTrue(r.uncertainties.any {
            it.contains("R1") && it.contains("数量级")
        })
        // 只提示不改值
        assertEquals(100000.0, r.circuit!!.component("R1")!!.resistance, 1e-9)
    }

    @Test fun promptsCoverMultiSwitchRules() {
        for (mode in RecognitionMode.values()) {
            val p = AiCircuitParser.systemPromptFor(mode)
            assertTrue(p.contains("S、S1、S2 是三个不同的开关"))
            assertTrue(p.contains("R1、R2、R3 是三个不同的电阻"))
            assertTrue(p.contains("刀闸抬起"))
            assertTrue(p.contains("必须输出 closed 字段"))
            assertTrue(p.contains("并联支路判定"))
            assertTrue(p.contains("干路"))
            assertTrue(p.contains("例二（多开关多电阻）"))
            assertTrue(p.contains("closed 必填"))
        }
    }

    @Test fun validatorDirectMultiSwitch() {
        // 校验器直测：重复开关标号 + 缺失电阻标号 + 全断开
        val comps = listOf(
            com.circuitlab.app.domain.model.CircuitComponent(
                "P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0
            ),
            com.circuitlab.app.domain.model.CircuitComponent(
                "S1", ComponentType.SWITCH, "pos", "n1", "S1", closed = false
            ),
            com.circuitlab.app.domain.model.CircuitComponent(
                "Sx", ComponentType.SWITCH, "n1", "n2", "S1", closed = false
            ),
            com.circuitlab.app.domain.model.CircuitComponent(
                "C3", ComponentType.RESISTOR, "n2", "gnd", "", resistance = 10.0
            )
        )
        val r = CircuitValidator.validate(comps, groundNodeId = "gnd")
        val labels = r.components.map { it.label }
        assertEquals(labels.size, labels.toSet().size)
        assertTrue("S1-2" in labels)
        assertTrue("R1" in labels)
        assertTrue(r.uncertainties.any { it.contains("所有开关都处于断开") })
    }
}
