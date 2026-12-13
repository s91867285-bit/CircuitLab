package com.circuitlab.app.domain.analysis

import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 电路运行时诊断离线测试（V10 任务B）：只报真故障——短路/电表接错/
 * 用电器被绕过/过载/LED 接反；搭建中必然状态（空画布、单元件、
 * 未接入、悬空、回路未闭合、无电源、开关断开）一律无警示。
 * 文案大白话：一句话问题 + 一句话怎么办。
 */
class CircuitDiagnosticsTest {

    private val engine = MnaCircuitEngine()

    private fun circuit(vararg comps: CircuitComponent): Circuit {
        val nodes = comps.flatMap { listOfNotNull(it.nodeA, it.nodeB, it.nodeC) }
            .distinct().map { CircuitNode(it) }
        return Circuit(nodes, comps.toList(), "gnd")
    }

    private fun power(v: Double = 6.0, a: String = "pos", b: String = "gnd") =
        CircuitComponent("P", ComponentType.POWER_SOURCE, a, b, label = "电源", voltage = v)

    private fun comp(
        id: String, type: ComponentType, a: String, b: String,
        label: String = id, resistance: Double = 0.0, closed: Boolean = true
    ) = CircuitComponent(
        id, type, a, b, label = label, resistance = resistance, closed = closed
    )

    private fun kinds(issues: List<CircuitIssue>) = issues.map { it.kind }

    /** 正常电路：电源+开关+电流表+R1+R2 串联，电压表并 R2，无任何问题。 */
    @Test fun normalCircuitHasNoIssues() {
        val c = circuit(
            power(),
            comp("S1", ComponentType.SWITCH, "pos", "n1"),
            comp("A1", ComponentType.AMMETER, "n1", "n2"),
            comp("R1", ComponentType.RESISTOR, "n2", "n3", resistance = 10.0),
            comp("R2", ComponentType.RESISTOR, "n3", "gnd", resistance = 20.0),
            comp("V1", ComponentType.VOLTMETER, "n3", "gnd")
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue("正常电路不应报问题: $issues", issues.isEmpty())
    }

    /** 空画布不报问题（还没开始搭建）。 */
    @Test fun emptyCircuitHasNoIssues() {
        assertTrue(
            CircuitDiagnostics.diagnose(Circuit(emptyList(), emptyList(), "gnd"), null)
                .isEmpty()
        )
    }

    /** 开关断开是正常状态，不算问题、无警示。 */
    @Test fun switchOpenIsNotAProblem() {
        val c = circuit(
            power(),
            comp("S1", ComponentType.SWITCH, "pos", "n1", closed = false),
            comp("R1", ComponentType.RESISTOR, "n1", "gnd", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue("开关断开不应报问题: $issues", issues.isEmpty())
    }

    /** 刚放一个元件（还没接线）不报「未接入电路」——搭建必然状态。 */
    @Test fun singleComponentIsNotAProblem() {
        val singles = listOf(
            circuit(comp("L1", ComponentType.LAMP, "x1", "x2", resistance = 12.0)),
            circuit(power()),
            circuit(comp("R1", ComponentType.RESISTOR, "x1", "x2", resistance = 10.0)),
            circuit(comp("S1", ComponentType.SWITCH, "x1", "x2", closed = false)),
            circuit(comp("V1", ComponentType.VOLTMETER, "x1", "x2")),
            circuit(comp("A1", ComponentType.AMMETER, "x1", "x2"))
        )
        for (c in singles) {
            val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
            assertTrue("单元件不应报问题: $issues", issues.isEmpty())
        }
    }

    /** 搭建中：连了一半的链、无电源的闭合环，都不报问题。 */
    @Test fun buildingInProgressIsNotAProblem() {
        val halfBuilt = circuit(
            power(),
            comp("S1", ComponentType.SWITCH, "pos", "n1"),
            comp("R1", ComponentType.RESISTOR, "n1", "n2", resistance = 10.0)
            // R1 另一端还没连回负极：正在搭建
        )
        assertTrue(
            CircuitDiagnostics.diagnose(halfBuilt, engine.solve(halfBuilt)).isEmpty()
        )
        val noSource = circuit(
            comp("R1", ComponentType.RESISTOR, "n1", "n2", resistance = 10.0),
            comp("R2", ComponentType.RESISTOR, "n2", "n1", resistance = 20.0)
        )
        assertTrue(
            "无电源不应报问题",
            CircuitDiagnostics.diagnose(noSource, engine.solve(noSource)).isEmpty()
        )
    }

    /** 短路：开关+电流表+导线构成零电阻通路，点名整条通路。 */
    @Test fun shortCircuitNamesZeroResistancePath() {
        val c = circuit(
            power(),
            comp("S1", ComponentType.SWITCH, "pos", "n1"),
            comp("A1", ComponentType.AMMETER, "n1", "n2"),
            comp("W1", ComponentType.WIRE, "n2", "gnd", label = "导线")
        )
        // 结构诊断不依赖求解结果
        val issues = CircuitDiagnostics.diagnose(c, null)
        val short = issues.firstOrNull { it.kind == DiagnosticKind.SHORT_CIRCUIT }
        assertTrue("应报短路: $issues", short != null)
        assertEquals(DiagnosticSeverity.ERROR, short!!.severity)
        assertTrue(short.componentIds.containsAll(listOf("S1", "A1", "W1")))
        assertTrue(short.detail.contains("S1") && short.detail.contains("A1"))
        // 一眼懂：标题点明短路，怎么办第一步断开开关
        assertEquals("短路了", short.title)
        assertTrue(short.detail.contains("电流会太大"))
        assertTrue(short.solution.contains("断开开关"))
    }

    /** 电源正负极连到同一点（实验室导线直接跨电源）单独报电源被短接。 */
    @Test fun sourceDirectlyShorted() {
        val c = circuit(
            power(a = "n1", b = "n1"),
            comp("R1", ComponentType.RESISTOR, "n1", "gnd", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, null)
        assertTrue(kinds(issues).contains(DiagnosticKind.SOURCE_SHORTED))
    }

    /** 电阻箱调到 0Ω 直接跨电源同样是短路通路（新元件适配）。 */
    @Test fun resistanceBoxZeroShortsSource() {
        val c = circuit(
            power(),
            comp("RB1", ComponentType.RESISTANCE_BOX, "pos", "gnd", resistance = 0.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, null)
        assertTrue(kinds(issues).contains(DiagnosticKind.SHORT_CIRCUIT))
    }

    /** 电阻一端还没连上（回路未闭合）是搭建中，不报问题。 */
    @Test fun danglingTerminalAndOpenCircuitAreNotProblems() {
        val c = circuit(
            power(),
            comp("R1", ComponentType.RESISTOR, "pos", "mid", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue("未连完整不应报问题: $issues", issues.isEmpty())
    }

    /** 电压表串联是真故障，要报；文案大白话。 */
    @Test fun voltmeterInSeries() {
        val c = circuit(
            power(),
            comp("V1", ComponentType.VOLTMETER, "pos", "mid"),
            comp("R1", ComponentType.RESISTOR, "mid", "gnd", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue(kinds(issues).contains(DiagnosticKind.VOLTMETER_SERIES))
        val issue = issues.first { it.kind == DiagnosticKind.VOLTMETER_SERIES }
        assertEquals(listOf("V1"), issue.componentIds)
        assertTrue(issue.title.contains("接错了"))
        assertTrue(issue.solution.contains("并联"))
        assertFalse(issue.detail.contains("内阻"))
    }

    /** 电压表直接并联在电源两端是合法接法，不报串联/断路。 */
    @Test fun voltmeterAcrossSourceIsLegal() {
        val c = circuit(
            power(),
            comp("V1", ComponentType.VOLTMETER, "pos", "gnd")
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue("测电源电压不应报问题: $issues", issues.isEmpty())
    }

    /** 电流表并联在灯泡两端（干路有电阻限流，不是电源短路）。 */
    @Test fun ammeterInParallelWithLamp() {
        val c = circuit(
            power(),
            comp("R1", ComponentType.RESISTOR, "pos", "mid", resistance = 10.0),
            CircuitComponent(
                "L1", ComponentType.LAMP, "mid", "gnd", label = "L1",
                resistance = 12.0, ratedVoltage = 6.0, ratedPower = 3.0
            ),
            comp("A1", ComponentType.AMMETER, "mid", "gnd")
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        val issue = issues.firstOrNull { it.kind == DiagnosticKind.AMMETER_PARALLEL }
        assertTrue("应报电流表并联: $issues", issue != null)
        assertEquals(DiagnosticSeverity.ERROR, issue!!.severity)
        assertTrue(issue.componentIds.containsAll(listOf("A1", "L1")))
        assertFalse(kinds(issues).contains(DiagnosticKind.SHORT_CIRCUIT))
        // 被电流表短接的灯泡不再重复报被短接
        assertFalse(kinds(issues).contains(DiagnosticKind.LOAD_SHORTED))
    }

    /** 灯泡被导线直接短接（两端同一点），干路电阻限流。 */
    @Test fun lampShortedByWire() {
        val c = circuit(
            power(),
            comp("R1", ComponentType.RESISTOR, "pos", "mid", resistance = 10.0),
            CircuitComponent(
                "L1", ComponentType.LAMP, "mid", "mid", label = "L1",
                resistance = 12.0, ratedVoltage = 6.0, ratedPower = 3.0
            ),
            comp("W1", ComponentType.WIRE, "mid", "gnd", label = "导线")
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue(kinds(issues).contains(DiagnosticKind.LOAD_SHORTED))
    }

    /** 灯泡超额定：12V 直接加在额定 6V/3W 灯泡上。 */
    @Test fun lampOverload() {
        val c = circuit(
            power(12.0),
            CircuitComponent(
                "L1", ComponentType.LAMP, "pos", "gnd", label = "L1",
                resistance = 12.0, ratedVoltage = 6.0, ratedPower = 3.0
            )
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        val issue = issues.firstOrNull {
            it.kind == DiagnosticKind.OVERLOAD && it.componentIds == listOf("L1")
        }
        assertTrue("应报灯泡过载: $issues", issue != null)
        assertEquals(DiagnosticSeverity.ERROR, issue!!.severity)
        // 无求解结果时不臆测过载
        assertFalse(
            kinds(CircuitDiagnostics.diagnose(c, null)).contains(DiagnosticKind.OVERLOAD)
        )
    }

    /** 电流表超量程：6V/1Ω=6A > 常用 3A 量程，文案说明量程假设。 */
    @Test fun ammeterOverRange() {
        val c = circuit(
            power(),
            comp("A1", ComponentType.AMMETER, "pos", "mid"),
            comp("R1", ComponentType.RESISTOR, "mid", "gnd", resistance = 1.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        val issue = issues.firstOrNull {
            it.kind == DiagnosticKind.OVERLOAD && it.componentIds == listOf("A1")
        }
        assertTrue("应报电流表超量程: $issues", issue != null)
        assertTrue(issue!!.detail.contains("量程"))
    }

    /** 电压表超量程：24V > 常用 15V 量程，文案说明量程假设。 */
    @Test fun voltmeterOverRange() {
        val c = circuit(
            power(24.0),
            comp("R1", ComponentType.RESISTOR, "pos", "gnd", resistance = 100.0),
            comp("V1", ComponentType.VOLTMETER, "pos", "gnd")
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        val issue = issues.firstOrNull {
            it.kind == DiagnosticKind.OVERLOAD && it.componentIds == listOf("V1")
        }
        assertTrue("应报电压表超量程: $issues", issue != null)
        assertTrue(issue!!.detail.contains("量程"))
    }

    /** 变阻器电流过大：接入 2Ω 时电流 3A > 常见允许约 2A。 */
    @Test fun rheostatOverCurrent() {
        val c = circuit(
            power(),
            CircuitComponent(
                "RP1", ComponentType.RHEOSTAT, "pos", "gnd", label = "RP1",
                maxResistance = 20.0, sliderPosition = 0.1
            )
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        val issue = issues.firstOrNull {
            it.kind == DiagnosticKind.OVERLOAD && it.componentIds == listOf("RP1")
        }
        assertTrue("应报变阻器电流过大: $issues", issue != null)
        assertTrue(issue!!.detail.contains("铭牌"))
    }

    /** 正常回路外多放一个没接线的电阻：还没接入是搭建状态，不报。 */
    @Test fun isolatedComponentIsNotAProblem() {
        val c = circuit(
            power(),
            comp("R1", ComponentType.RESISTOR, "pos", "gnd", resistance = 10.0),
            comp("R2", ComponentType.RESISTOR, "x1", "x2", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue("未接入的元件不应报问题: $issues", issues.isEmpty())
    }

    /** 还没接进主回路的一组元件（搭建中）不报问题。 */
    @Test fun floatingSubcircuitIsNotAProblem() {
        val c = circuit(
            power(),
            comp("R1", ComponentType.RESISTOR, "pos", "gnd", resistance = 10.0),
            comp("R2", ComponentType.RESISTOR, "x1", "x2", resistance = 10.0),
            comp("V1", ComponentType.VOLTMETER, "x1", "x2")
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue("未接入的一组元件不应报问题: $issues", issues.isEmpty())
    }

    /** LED 反接不亮；正接+限流电阻正常无问题。 */
    @Test fun ledReversedAndForward() {
        val reversed = circuit(
            power(),
            comp("R1", ComponentType.RESISTOR, "pos", "mid", resistance = 100.0),
            CircuitComponent(
                "D1", ComponentType.LED, "gnd", "mid", label = "D1",
                resistance = 10.0, ledForwardVoltage = 2.0
            )
        )
        val issues = CircuitDiagnostics.diagnose(reversed, engine.solve(reversed))
        assertTrue(kinds(issues).contains(DiagnosticKind.LED_REVERSED))

        val forward = circuit(
            power(),
            comp("R1", ComponentType.RESISTOR, "pos", "mid", resistance = 200.0),
            CircuitComponent(
                "D1", ComponentType.LED, "mid", "gnd", label = "D1",
                resistance = 10.0, ledForwardVoltage = 2.0
            )
        )
        val forwardIssues = CircuitDiagnostics.diagnose(forward, engine.solve(forward))
        assertTrue("LED 正接限流不应报问题: $forwardIssues", forwardIssues.isEmpty())
    }

    /** 单刀双掷：接通已接线的一路正常；拨到没接线的一路也不报（未连完整）。 */
    @Test fun spdtSwitchPositions() {
        fun spdt(position: Int) = CircuitComponent(
            "S1", ComponentType.SPDT_SWITCH, "pos", "mid", label = "S1",
            nodeC = "dead", spdtPosition = position
        )
        val ok = circuit(
            power(), spdt(0),
            comp("R1", ComponentType.RESISTOR, "mid", "gnd", resistance = 10.0)
        )
        val okIssues = CircuitDiagnostics.diagnose(ok, engine.solve(ok))
        assertTrue("单刀双掷接通已接线一路不应报问题: $okIssues", okIssues.isEmpty())

        val dead = circuit(
            power(), spdt(1),
            comp("R1", ComponentType.RESISTOR, "mid", "gnd", resistance = 10.0)
        )
        val deadIssues = CircuitDiagnostics.diagnose(dead, engine.solve(dead))
        assertTrue("拨到未接线一路不应报问题: $deadIssues", deadIssues.isEmpty())
    }

    /** 电池组+电动机正常电路无问题（新元件适配）。 */
    @Test fun batteryPackAndMotorNormal() {
        val c = circuit(
            CircuitComponent(
                "BT1", ComponentType.BATTERY_PACK, "pos", "gnd", label = "电池组",
                batteryCells = 4
            ),
            comp("M1", ComponentType.MOTOR, "pos", "gnd", label = "电动机", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue("电池组带电动机不应报问题: $issues", issues.isEmpty())
    }

    /** 闭合回路但还没有电源：搭建中，不报问题。 */
    @Test fun noPowerSourceIsNotAProblem() {
        val c = circuit(
            comp("R1", ComponentType.RESISTOR, "n1", "n2", resistance = 10.0),
            comp("R2", ComponentType.RESISTOR, "n2", "n1", resistance = 20.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue("无电源不应报问题: $issues", issues.isEmpty())
    }

    /** 每条真故障都必须有标题/说明/怎么办，只含真故障种类，严重排前面。 */
    @Test fun issuesAreCompleteAndSorted() {
        val c = circuit(
            power(),
            comp("S1", ComponentType.SWITCH, "pos", "n1", closed = false),
            // 电流表直接并联在电源两端 = 真故障（短路风险）
            comp("A1", ComponentType.AMMETER, "pos", "gnd"),
            comp("R9", ComponentType.RESISTOR, "x1", "x2", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue(issues.isNotEmpty())
        for (issue in issues) {
            assertTrue(issue.title.isNotBlank())
            assertTrue(issue.detail.isNotBlank())
            assertTrue(issue.solution.isNotBlank())
            // 只报真故障：搭建中种类与 nag 文案绝不出现
            assertTrue(issue.kind in DIAGNOSTIC_FAULT_KINDS)
            val text = issue.title + issue.detail + issue.solution
            assertFalse(text.contains("未接入"))
            assertFalse(text.contains("未连接完整"))
            assertFalse(text.contains("孤立"))
            assertFalse(text.contains("悬空"))
        }
        val severities = issues.map { it.severity.ordinal }
        assertEquals(severities.sorted(), severities)
    }
}
