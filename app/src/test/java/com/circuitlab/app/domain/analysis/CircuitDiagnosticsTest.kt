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
 * 电路运行时诊断离线测试：结构判断（短路/断路/电表接法/孤立/悬空）不依赖
 * 求解结果，过载/LED 反接用真实引擎求解结果。正常电路必须无问题，
 * 开关断开只能是提示级。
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

    /** 开关断开是唯一问题时也显示，但只能是提示级，不叠加断路报错。 */
    @Test fun switchOpenIsHintOnly() {
        val c = circuit(
            power(),
            comp("S1", ComponentType.SWITCH, "pos", "n1", closed = false),
            comp("R1", ComponentType.RESISTOR, "n1", "gnd", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertEquals(listOf(DiagnosticKind.SWITCH_OPEN), kinds(issues))
        assertEquals(DiagnosticSeverity.HINT, issues[0].severity)
        assertEquals(listOf("S1"), issues[0].componentIds)
        assertTrue(issues[0].detail.contains("不是故障"))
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
        assertTrue(short.solution.isNotBlank())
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

    /** 断路：电阻一端悬空，悬空点名 + 主回路不闭合。 */
    @Test fun danglingTerminalAndOpenCircuit() {
        val c = circuit(
            power(),
            comp("R1", ComponentType.RESISTOR, "pos", "mid", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue(kinds(issues).contains(DiagnosticKind.DANGLING_TERMINAL))
        val open = issues.firstOrNull { it.kind == DiagnosticKind.OPEN_CIRCUIT }
        assertTrue("应报主回路不闭合: $issues", open != null)
        assertTrue(open!!.detail.contains("R1"))
    }

    /** 电压表串联：报电压表串联，不再叠加主回路不闭合。 */
    @Test fun voltmeterInSeries() {
        val c = circuit(
            power(),
            comp("V1", ComponentType.VOLTMETER, "pos", "mid"),
            comp("R1", ComponentType.RESISTOR, "mid", "gnd", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue(kinds(issues).contains(DiagnosticKind.VOLTMETER_SERIES))
        assertFalse(kinds(issues).contains(DiagnosticKind.OPEN_CIRCUIT))
        val issue = issues.first { it.kind == DiagnosticKind.VOLTMETER_SERIES }
        assertEquals(listOf("V1"), issue.componentIds)
        assertTrue(issue.solution.contains("并联"))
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

    /** 孤立元件：正常回路外多放一个没接线的电阻。 */
    @Test fun isolatedComponent() {
        val c = circuit(
            power(),
            comp("R1", ComponentType.RESISTOR, "pos", "gnd", resistance = 10.0),
            comp("R2", ComponentType.RESISTOR, "x1", "x2", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        val issue = issues.firstOrNull { it.kind == DiagnosticKind.ISOLATED }
        assertTrue("应报孤立元件: $issues", issue != null)
        assertEquals(listOf("R2"), issue!!.componentIds)
        // 孤立元件不再叠加悬空条目
        assertFalse(
            issues.any {
                it.kind == DiagnosticKind.DANGLING_TERMINAL &&
                    it.componentIds.contains("R2")
            }
        )
    }

    /** 浮空子电路（电阻+电压表并联但没接进主回路）整组算未接入。 */
    @Test fun floatingSubcircuitIsIsolated() {
        val c = circuit(
            power(),
            comp("R1", ComponentType.RESISTOR, "pos", "gnd", resistance = 10.0),
            comp("R2", ComponentType.RESISTOR, "x1", "x2", resistance = 10.0),
            comp("V1", ComponentType.VOLTMETER, "x1", "x2")
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        val isolatedIds = issues.filter { it.kind == DiagnosticKind.ISOLATED }
            .flatMap { it.componentIds }
        assertTrue(isolatedIds.containsAll(listOf("R2", "V1")))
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

    /** 单刀双掷：接通已接线的一路正常；拨到没接线的一路报悬空/断路。 */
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
        assertTrue(kinds(deadIssues).contains(DiagnosticKind.DANGLING_TERMINAL))
        assertTrue(kinds(deadIssues).contains(DiagnosticKind.OPEN_CIRCUIT))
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

    /** 闭合回路但没有电源。 */
    @Test fun noPowerSource() {
        val c = circuit(
            comp("R1", ComponentType.RESISTOR, "n1", "n2", resistance = 10.0),
            comp("R2", ComponentType.RESISTOR, "n2", "n1", resistance = 20.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertEquals(listOf(DiagnosticKind.NO_POWER_SOURCE), kinds(issues))
    }

    /** 每条问题都必须有标题/说明/解决办法，且严重排在提示前面。 */
    @Test fun issuesAreCompleteAndSorted() {
        val c = circuit(
            power(),
            comp("S1", ComponentType.SWITCH, "pos", "n1", closed = false),
            comp("A1", ComponentType.AMMETER, "n1", "gnd"),
            comp("R9", ComponentType.RESISTOR, "x1", "x2", resistance = 10.0)
        )
        val issues = CircuitDiagnostics.diagnose(c, engine.solve(c))
        assertTrue(issues.isNotEmpty())
        for (issue in issues) {
            assertTrue(issue.title.isNotBlank())
            assertTrue(issue.detail.isNotBlank())
            assertTrue(issue.solution.isNotBlank())
        }
        val severities = issues.map { it.severity.ordinal }
        assertEquals(severities.sorted(), severities)
    }
}
