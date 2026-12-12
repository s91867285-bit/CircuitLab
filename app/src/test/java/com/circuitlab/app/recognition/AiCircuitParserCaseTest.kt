package com.circuitlab.app.recognition

import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.ComponentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 识别大修实机案例回归：电源+开关S+电流表A+R1+滑动变阻器R2 串联，
 * V1 并联 R1、V2 并联 R2。旧识别数值全 0 短路、电压表串进主回路。
 * 模拟 AI 返回三种形态 + 双模式 + 校验器单项，全部离线（不发网络）。
 */
class AiCircuitParserCaseTest {

    // 正确拓扑、数值齐全：P pos-gnd / S pos-n1 / A n1-n2 / R1 n2-n3 /
    // R2 n3-gnd / V1 n2-n3(∥R1) / V2 n3-gnd(∥R2)
    private fun caseJson(
        values: String,
        v1Nodes: Pair<String, String> = "n2" to "n3",
        r2NodeA: String = "n3",
        extra: String = ""
    ): String = """
        {
          "problemText": "如图所示电路，电源电压6V，R1=10Ω，滑动变阻器R2最大阻值20Ω",
          "knownConditions": ["电源电压6V", "R1=10Ω", "R2最大阻值20Ω"],
          "asked": ["电路电流", "V1示数"],
          "groundNodeId": "gnd",
          "components": [
            {"id":"P","type":"POWER_SOURCE","nodeA":"pos","nodeB":"gnd","label":"电源",$values"confidence":0.95},
            {"id":"S","type":"SWITCH","nodeA":"pos","nodeB":"n1","label":"S","closed":true,"confidence":0.95},
            {"id":"A","type":"AMMETER","nodeA":"n1","nodeB":"n2","label":"A","confidence":0.95},
            {"id":"R1","type":"RESISTOR","nodeA":"n2","nodeB":"n3","label":"R1",$values"confidence":0.92},
            {"id":"R2","type":"RHEOSTAT","nodeA":"$r2NodeA","nodeB":"gnd","label":"R2",$values"confidence":0.9},
            {"id":"V1","type":"VOLTMETER","nodeA":"${v1Nodes.first}","nodeB":"${v1Nodes.second}","label":"V1","confidence":0.93},
            {"id":"V2","type":"VOLTMETER","nodeA":"n3","nodeB":"gnd","label":"V2","confidence":0.93}
          ],
          "uncertainties": []
          $extra
        }
    """.trimIndent()

    /** 串联主回路断言：去掉电压表后每个节点度数均为 2（单一闭合回路）。 */
    private fun assertSeriesMainLoop(circuit: Circuit) {
        val backbone = circuit.components.filter { it.type != ComponentType.VOLTMETER }
        val deg = mutableMapOf<String, Int>()
        backbone.forEach {
            deg[it.nodeA] = (deg[it.nodeA] ?: 0) + 1
            deg[it.nodeB] = (deg[it.nodeB] ?: 0) + 1
        }
        assertTrue("主回路节点度数应全为2: $deg", deg.values.all { it == 2 })
        assertEquals(5, backbone.size)
    }

    private fun assertParallel(circuit: Circuit, meterId: String, loadId: String) {
        val m = circuit.component(meterId)!!
        val load = circuit.component(loadId)!!
        assertEquals(
            "$meterId 应并联 $loadId",
            setOf(load.nodeA, load.nodeB), setOf(m.nodeA, m.nodeB)
        )
    }

    private fun assertCaseSolved(circuit: Circuit, expectedCurrent: Double) {
        assertSeriesMainLoop(circuit)
        assertParallel(circuit, "V1", "R1")
        assertParallel(circuit, "V2", "R2")
        // 数值非 0
        assertTrue(circuit.component("P")!!.voltage > 0.0)
        assertTrue(circuit.component("R1")!!.resistance > 0.0)
        assertTrue(circuit.component("R2")!!.maxResistance > 0.0)
        assertTrue((circuit.component("R2")!!.effectiveResistance() ?: 0.0) > 0.0)
        // 无短路且可求解
        val solution = MnaCircuitEngine().solve(circuit)
        assertEquals(CircuitFault.NONE, solution.fault)
        assertEquals(
            expectedCurrent,
            kotlin.math.abs(solution.results["A"]!!.current), 1e-6
        )
    }

    @Test fun correctTopologyWithValues() {
        val values = """"voltage":6,"resistance":10,"maxResistance":20,"sliderPosition":0.5,"""
        val r = AiCircuitParser.parseJson(caseJson(values))
        assertFalse(r.parseFailed)
        assertNotNull(r.circuit)
        assertEquals(7, r.circuit!!.components.size)
        // R1=10 + R2 接入 10，6V/20Ω=0.3A，V1=V2=3V
        assertCaseSolved(r.circuit, 0.3)
        val solution = MnaCircuitEngine().solve(r.circuit)
        assertEquals(3.0, kotlin.math.abs(solution.results["V1"]!!.voltage), 1e-6)
        assertEquals(3.0, kotlin.math.abs(solution.results["V2"]!!.voltage), 1e-6)
        // 数值齐全不应产生默认值提示
        assertFalse(r.uncertainties.any { it.contains("已暂按") })
        // PROBLEM 模式保留已知/所求
        assertEquals(RecognitionMode.PROBLEM, r.mode)
        assertEquals(3, r.knownConditions.size)
        assertEquals(listOf("电路电流", "V1示数"), r.askedQuantities)
        assertTrue(r.problemText.contains("电源电压6V"))
    }

    @Test fun allValuesMissingExtractedFromKnownConditions() {
        // 数值字段全缺失，但已知条件里有：应提取填入而非留 0
        val r = AiCircuitParser.parseJson(caseJson(""))
        assertNotNull(r.circuit)
        val c = r.circuit!!
        assertEquals(6.0, c.component("P")!!.voltage, 1e-9)
        assertEquals(10.0, c.component("R1")!!.resistance, 1e-9)
        assertEquals(20.0, c.component("R2")!!.maxResistance, 1e-9)
        assertEquals(0.5, c.component("R2")!!.sliderPosition, 1e-9)
        assertCaseSolved(c, 0.3)
        // 提取填入也要明说并压低 confidence
        assertTrue(r.uncertainties.any {
            it.contains("已暂按") && it.contains("可在核对区直接修改")
        })
        assertTrue(r.uncertainties.any { it.contains("题目文字") })
        assertTrue(c.component("R1")!!.confidence <= 0.65)
        assertTrue(c.component("R2")!!.confidence <= 0.65)
    }

    @Test fun allValuesZeroFallsBackToDefaults() {
        // 旧提示词产物：数值全 0、无已知条件可提取 -> 默认值兜底，不短路
        val values = """"voltage":0,"resistance":0,"maxResistance":0,"sliderPosition":0,"""
        val json = caseJson(values)
            .replace(
                """"knownConditions": ["电源电压6V", "R1=10Ω", "R2最大阻值20Ω"]""",
                """"knownConditions": []"""
            )
            .replace(
                """"problemText": "如图所示电路，电源电压6V，R1=10Ω，滑动变阻器R2最大阻值20Ω"""",
                """"problemText": "如图所示电路""""
            )
        val r = AiCircuitParser.parseJson(json)
        assertNotNull(r.circuit)
        val c = r.circuit!!
        assertEquals(6.0, c.component("P")!!.voltage, 1e-9)
        assertEquals(10.0, c.component("R1")!!.resistance, 1e-9)
        assertEquals(20.0, c.component("R2")!!.maxResistance, 1e-9)
        assertEquals(0.5, c.component("R2")!!.sliderPosition, 1e-9)
        assertCaseSolved(c, 0.3)
        assertTrue(r.uncertainties.any {
            it.contains("图中未标出") && it.contains("已暂按") &&
                it.contains("可在核对区直接修改")
        })
        assertTrue(c.component("P")!!.confidence <= 0.65)
        assertTrue(c.component("R1")!!.confidence <= 0.65)
        assertTrue(c.component("R2")!!.confidence <= 0.65)
    }

    @Test fun voltmeterSeriesBetweenAmmeterAndR1Fixed() {
        // AI 把 V1 串在 A 与 R1 之间：A n1-n2 / V1 n2-nx / R1 nx-n3
        val values = """"voltage":6,"resistance":10,"maxResistance":20,"sliderPosition":0.5,"""
        val json = caseJson(values, v1Nodes = "n2" to "nx")
            .replace(
                """"id":"R1","type":"RESISTOR","nodeA":"n2","nodeB":"n3"""",
                """"id":"R1","type":"RESISTOR","nodeA":"nx","nodeB":"n3""""
            )
        val r = AiCircuitParser.parseJson(json)
        assertNotNull(r.circuit)
        assertCaseSolved(r.circuit!!, 0.3)
        assertTrue(r.uncertainties.any {
            it.contains("V1") && it.contains("串联") && it.contains("并联在R1两端")
        })
        assertTrue(r.circuit.component("V1")!!.confidence <= 0.65)
    }

    @Test fun voltmeterSeriesBetweenR1AndR2Fixed() {
        // AI 把 V1 串在 R1 与 R2 之间：R1 n2-n3 / V1 n3-n4 / R2 n4-gnd，
        // V2 并联 R2 仍挂在 n3-gnd（n3 度数 3，严格双端<=2 会漏检）
        val values = """"voltage":6,"resistance":10,"maxResistance":20,"sliderPosition":0.5,"""
        val json = caseJson(values, v1Nodes = "n3" to "n4", r2NodeA = "n4")
        val r = AiCircuitParser.parseJson(json)
        assertNotNull(r.circuit)
        assertCaseSolved(r.circuit!!, 0.3)
        assertTrue(r.uncertainties.any {
            it.contains("V1") && it.contains("已自动改接为并联在R1两端")
        })
        assertEquals("gnd", r.circuit.groundNodeId)
    }

    @Test fun circuitOnlyModeDropsProblemFieldsAndPrompts() {
        // AI 在只认电路模式下仍返回题干/已知/所求与题干类提示：全部丢弃/过滤
        val json = caseJson("")
            .replace(
                """"uncertainties": []""",
                """"uncertainties": ["未提供题目文字，无法确定已知条件",
                "已知条件缺失，请补充", "R2滑片位置无法辨认，请核对"]"""
            )
        val r = AiCircuitParser.parseJson(json, mode = RecognitionMode.CIRCUIT_ONLY)
        assertEquals(RecognitionMode.CIRCUIT_ONLY, r.mode)
        assertEquals("", r.problemText)
        assertTrue(r.knownConditions.isEmpty())
        assertTrue(r.askedQuantities.isEmpty())
        assertFalse(r.uncertainties.any { it.contains("未提供题目") })
        assertFalse(r.uncertainties.any { it.contains("已知条件缺失") })
        // 元件类提示与默认值提示保留，电路照常校验求解
        assertTrue(r.uncertainties.any { it.contains("滑片位置无法辨认") })
        assertTrue(r.uncertainties.any { it.contains("已暂按") })
        assertNotNull(r.circuit)
        assertCaseSolved(r.circuit!!, 0.3)
    }

    @Test fun promptsDifferByMode() {
        val problem = AiCircuitParser.systemPromptFor(RecognitionMode.PROBLEM)
        val circuitOnly = AiCircuitParser.systemPromptFor(RecognitionMode.CIRCUIT_ONLY)
        assertTrue(problem.contains("knownConditions"))
        assertTrue(problem.contains("已知条件"))
        assertTrue(circuitOnly.contains("只识别元件"))
        assertTrue(circuitOnly.contains("不要写未提供题目文字"))
        // 共同强化：电压表并联、未知数值不填 0、自检、结构示例
        for (p in listOf(problem, circuitOnly)) {
            assertTrue(p.contains("电压表永远是并联支路"))
            assertTrue(p.contains("绝不填 0"))
            assertTrue(p.contains("输出前逐项自检"))
            assertTrue(p.contains("勿照抄"))
            assertTrue(p.contains("先数元件清单"))
        }
        assertTrue(
            AiCircuitParser.userPromptFor(RecognitionMode.CIRCUIT_ONLY, "R1")
                .contains("不要整理题干")
        )
    }

    // ---------- CircuitValidator 单项 ----------

    private fun comp(
        id: String, type: ComponentType, a: String, b: String,
        label: String = id, resistance: Double = 0.0, voltage: Double = 0.0,
        closed: Boolean = true, slider: Double = 0.5, maxR: Double = 0.0,
        ratedV: Double = 0.0, ratedP: Double = 0.0, conf: Double = 0.95
    ) = CircuitComponent(
        id, type, a, b, label, resistance, voltage, closed,
        slider, maxR, ratedV, ratedP, conf
    )

    @Test fun validatorDedupesAndRemovesSelfLoop() {
        val r = CircuitValidator.validate(
            listOf(
                comp("P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0),
                comp("R1", ComponentType.RESISTOR, "pos", "gnd", resistance = 10.0),
                comp("R1b", ComponentType.RESISTOR, "gnd", "pos", label = "R1", resistance = 10.0),
                comp("W1", ComponentType.WIRE, "pos", "pos")
            ),
            groundNodeId = "gnd"
        )
        assertEquals(listOf("P", "R1"), r.components.map { it.id })
        assertTrue(r.uncertainties.any { it.contains("重复出现") })
        assertTrue(r.uncertainties.any { it.contains("同一位置") })
    }

    @Test fun validatorLampDefaultsAndRatedDerivation() {
        // 额定已知、电阻缺失：按 U²/P 推导
        val derived = CircuitValidator.validate(
            listOf(
                comp("P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0),
                comp("L1", ComponentType.LAMP, "pos", "gnd", ratedV = 6.0, ratedP = 3.0)
            ),
            groundNodeId = "gnd"
        )
        val lamp = derived.components.first { it.id == "L1" }
        assertEquals(12.0, lamp.resistance, 1e-9)
        assertTrue(lamp.confidence <= 0.65)
        // 全缺失但题干标有“6V 3W”：提取额定并推导电阻
        val extracted = CircuitValidator.validate(
            listOf(
                comp("P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0),
                comp("L1", ComponentType.LAMP, "pos", "gnd")
            ),
            groundNodeId = "gnd",
            knownConditions = listOf("小灯泡标有“6V 3W”")
        )
        val lamp2 = extracted.components.first { it.id == "L1" }
        assertEquals(6.0, lamp2.ratedVoltage, 1e-9)
        assertEquals(3.0, lamp2.ratedPower, 1e-9)
        assertEquals(12.0, lamp2.resistance, 1e-9)
        // 全缺失无题干：额定 6V/3W、电阻 10Ω 默认
        val defaulted = CircuitValidator.validate(
            listOf(
                comp("P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0),
                comp("L1", ComponentType.LAMP, "pos", "gnd")
            ),
            groundNodeId = "gnd"
        )
        val lamp3 = defaulted.components.first { it.id == "L1" }
        assertEquals(6.0, lamp3.ratedVoltage, 1e-9)
        assertEquals(3.0, lamp3.ratedPower, 1e-9)
        assertEquals(10.0, lamp3.resistance, 1e-9)
        assertTrue(defaulted.uncertainties.any { it.contains("已暂按") })
    }

    @Test fun validatorRemovesWireAcrossLoadAndPower() {
        val r = CircuitValidator.validate(
            listOf(
                comp("P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0),
                comp("R1", ComponentType.RESISTOR, "pos", "n1", resistance = 10.0),
                comp("R2", ComponentType.RESISTOR, "n1", "gnd", resistance = 10.0),
                comp("W1", ComponentType.WIRE, "pos", "n1"),
                comp("W2", ComponentType.WIRE, "gnd", "pos")
            ),
            groundNodeId = "gnd"
        )
        assertEquals(listOf("P", "R1", "R2"), r.components.map { it.id })
        assertTrue(r.uncertainties.any { it.contains("W1") && it.contains("短接") })
        assertTrue(r.uncertainties.any { it.contains("W2") && it.contains("短路") })
    }

    @Test fun validatorAmmeterParallelAndShortPathPrompts() {
        // 电流表并联 R1
        val parallel = CircuitValidator.validate(
            listOf(
                comp("P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0),
                comp("R1", ComponentType.RESISTOR, "pos", "gnd", resistance = 10.0),
                comp("A", ComponentType.AMMETER, "pos", "gnd")
            ),
            groundNodeId = "gnd"
        )
        assertTrue(parallel.uncertainties.any {
            it.contains("电流表A并联在R1两端") && it.contains("短路")
        })
        // 零电阻通路 S→A→W1（导线不直接跨电源/负载，只点名通路不移除）
        val short = CircuitValidator.validate(
            listOf(
                comp("P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0),
                comp("S", ComponentType.SWITCH, "pos", "n1"),
                comp("A", ComponentType.AMMETER, "n1", "n2"),
                comp("W1", ComponentType.WIRE, "n2", "gnd")
            ),
            groundNodeId = "gnd"
        )
        assertEquals(4, short.components.size)
        assertTrue(short.uncertainties.any {
            it.contains("S→A→W1") && it.contains("短路")
        })
    }

    @Test fun validatorIsolatedDanglingAndOpenLoop() {
        val r = CircuitValidator.validate(
            listOf(
                comp("P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0),
                comp("R1", ComponentType.RESISTOR, "pos", "n1", resistance = 10.0),
                comp("R2", ComponentType.RESISTOR, "x", "y", resistance = 10.0)
            ),
            groundNodeId = "gnd"
        )
        assertTrue(r.uncertainties.any { it.contains("R2") && it.contains("孤立") })
        assertTrue(r.uncertainties.any { it.contains("R1") && it.contains("悬空") })
        assertTrue(r.uncertainties.any { it.contains("没有连成闭合回路") })
    }

    @Test fun validatorVoltmeterAcrossPowerIsLegit() {
        val r = CircuitValidator.validate(
            listOf(
                comp("P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0),
                comp("R1", ComponentType.RESISTOR, "pos", "gnd", resistance = 10.0),
                comp("V", ComponentType.VOLTMETER, "pos", "gnd")
            ),
            groundNodeId = "gnd"
        )
        assertFalse(r.uncertainties.any { it.contains("串联") })
        assertEquals("pos", r.components.first { it.id == "V" }.nodeA)
    }

    @Test fun validatorSeriesVoltmeterWithoutMeasuredLoadOnlyPrompts() {
        // V9 串在主回路但无 R9 对应负载：只点名提示，不乱改接
        val r = CircuitValidator.validate(
            listOf(
                comp("P", ComponentType.POWER_SOURCE, "pos", "gnd", "电源", voltage = 6.0),
                comp("R1", ComponentType.RESISTOR, "pos", "n1", resistance = 10.0),
                comp("V9", ComponentType.VOLTMETER, "n1", "gnd")
            ),
            groundNodeId = "gnd"
        )
        val v = r.components.first { it.id == "V9" }
        assertEquals("n1", v.nodeA)
        assertEquals("gnd", v.nodeB)
        assertTrue(r.uncertainties.any {
            it.contains("V9") && it.contains("似乎串联") && it.contains("请核对")
        })
    }
}
