package com.circuitlab.app.domain.engine

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 子任务 E 新元件（电动机/LED/电铃/单刀双掷/电池组/电阻箱）引擎与编辑器核对。
 * 预期值按初中公式手算：等效电阻 I=U/R；LED 简化模型 I=(U-Vf)/R（正向）、反向截止；
 * 电池组 U=节数×1.5V；单刀双掷公共端只接通一路。
 */
class NewComponentsEngineTest {
    private val engine = MnaCircuitEngine()
    private fun n(vararg ids: String) = ids.map { CircuitNode(it) }
    private fun power(v: Double = 6.0) =
        CircuitComponent("P", ComponentType.POWER_SOURCE, "pos", "gnd", voltage = v)

    @Test fun motorCurrent() { // 6V / 10Ω = 0.6A，P=3.6W
        val c = Circuit(
            n("pos", "gnd"),
            listOf(
                power(),
                CircuitComponent("M1", ComponentType.MOTOR, "pos", "gnd", resistance = 10.0)
            ),
            "gnd"
        )
        val s = engine.solve(c)
        assertEquals(0.6, s.results["M1"]!!.current, 1e-6)
        assertEquals(3.6, s.results["M1"]!!.power, 1e-6)
        assertEquals(CircuitFault.NONE, s.fault)
    }

    @Test fun bellCurrent() { // 6V / 20Ω = 0.3A（>响铃阈值 0.02A）
        val c = Circuit(
            n("pos", "gnd"),
            listOf(
                power(),
                CircuitComponent("B1", ComponentType.BELL, "pos", "gnd", resistance = 20.0)
            ),
            "gnd"
        )
        val s = engine.solve(c)
        assertEquals(0.3, s.results["B1"]!!.current, 1e-6)
        assertTrue(s.results["B1"]!!.current > 0.02)
    }

    @Test fun ledForward() {
        // 6V 电源串 10Ω 电阻 + LED(Vf=2V, 等效 10Ω)：I=(6-2)/(10+10)=0.2A
        // LED 两端电压 = Vf + I*R = 2 + 2 = 4V
        val c = Circuit(
            n("pos", "mid", "gnd"),
            listOf(
                power(),
                CircuitComponent("R1", ComponentType.RESISTOR, "pos", "mid", resistance = 10.0),
                CircuitComponent(
                    "LED1", ComponentType.LED, "mid", "gnd",
                    resistance = 10.0, ledForwardVoltage = 2.0
                )
            ),
            "gnd"
        )
        val s = engine.solve(c)
        assertEquals(0.2, s.results["LED1"]!!.current, 1e-6)
        assertEquals(4.0, s.results["LED1"]!!.voltage, 1e-6)
        assertEquals(0.2, s.results["R1"]!!.current, 1e-6)
    }

    @Test fun ledReverseCutoff() {
        // LED 反接（阳极接负极侧）：截止，电流 0，电阻无压降，LED 承受 -6V 反向电压
        val c = Circuit(
            n("pos", "mid", "gnd"),
            listOf(
                power(),
                CircuitComponent("R1", ComponentType.RESISTOR, "pos", "mid", resistance = 10.0),
                CircuitComponent(
                    "LED1", ComponentType.LED, "gnd", "mid",
                    resistance = 10.0, ledForwardVoltage = 2.0
                )
            ),
            "gnd"
        )
        val s = engine.solve(c)
        assertEquals(0.0, s.results["LED1"]!!.current, 1e-9)
        assertEquals(0.0, s.results["R1"]!!.current, 1e-9)
        assertEquals(-6.0, s.results["LED1"]!!.voltage, 1e-6)
        assertEquals(CircuitFault.OPEN_CIRCUIT, s.fault)
    }

    @Test fun ledBelowForwardVoltage() {
        // 电源 1.5V < Vf 2V：不导通
        val c = Circuit(
            n("pos", "gnd"),
            listOf(
                power(1.5),
                CircuitComponent(
                    "LED1", ComponentType.LED, "pos", "gnd",
                    resistance = 10.0, ledForwardVoltage = 2.0
                )
            ),
            "gnd"
        )
        val s = engine.solve(c)
        assertEquals(0.0, s.results["LED1"]!!.current, 1e-9)
        assertEquals(1.5, s.results["LED1"]!!.voltage, 1e-6)
    }

    @Test fun ledParallelBranches() {
        // 两支 LED 并联（各 Vf=2V、等效 10Ω）直连 6V：每支 I=(6-2)/10=0.4A，干路 0.8A
        val c = Circuit(
            n("pos", "gnd"),
            listOf(
                power(),
                CircuitComponent(
                    "LED1", ComponentType.LED, "pos", "gnd",
                    resistance = 10.0, ledForwardVoltage = 2.0
                ),
                CircuitComponent(
                    "LED2", ComponentType.LED, "pos", "gnd",
                    resistance = 10.0, ledForwardVoltage = 2.0
                )
            ),
            "gnd"
        )
        val s = engine.solve(c)
        assertEquals(0.4, s.results["LED1"]!!.current, 1e-6)
        assertEquals(0.4, s.results["LED2"]!!.current, 1e-6)
        assertEquals(0.8, s.results["P"]!!.current, 1e-6)
    }

    @Test fun spdtSwitchesTwoBranches() {
        // 公共端接电源正极；B 路灯泡等效 12Ω，C 路电铃 20Ω，两路另一端回负极。
        fun circuitAt(position: Int) = Circuit(
            n("pos", "bNode", "cNode", "gnd"),
            listOf(
                power(),
                CircuitComponent(
                    "S1", ComponentType.SPDT_SWITCH, "pos", "bNode",
                    nodeC = "cNode", spdtPosition = position
                ),
                CircuitComponent("L1", ComponentType.LAMP, "bNode", "gnd", resistance = 12.0),
                CircuitComponent("B1", ComponentType.BELL, "cNode", "gnd", resistance = 20.0)
            ),
            "gnd"
        )
        val toB = engine.solve(circuitAt(0)) // 6/12=0.5A，电铃支路无电流
        assertEquals(0.5, toB.results["L1"]!!.current, 1e-6)
        assertEquals(0.0, toB.results["B1"]!!.current, 1e-9)
        assertEquals(0.5, toB.results["S1"]!!.current, 1e-4)

        val toC = engine.solve(circuitAt(1)) // 6/20=0.3A，灯泡支路无电流
        assertEquals(0.0, toC.results["L1"]!!.current, 1e-9)
        assertEquals(0.3, toC.results["B1"]!!.current, 1e-6)
        assertEquals(0.3, toC.results["S1"]!!.current, 1e-4)
    }

    @Test fun spdtUnconnectedCIsOpen() {
        // 切到 C 路但 nodeC 未接：断路，不假装接通 B 路
        val c = Circuit(
            n("pos", "bNode", "gnd"),
            listOf(
                power(),
                CircuitComponent(
                    "S1", ComponentType.SPDT_SWITCH, "pos", "bNode",
                    nodeC = null, spdtPosition = 1
                ),
                CircuitComponent("L1", ComponentType.LAMP, "bNode", "gnd", resistance = 12.0)
            ),
            "gnd"
        )
        val s = engine.solve(c)
        assertEquals(0.0, s.results["L1"]!!.current, 1e-9)
        assertEquals(0.0, s.results["S1"]!!.current, 1e-9)
    }

    @Test fun batteryPackVoltage() {
        // 4 节 = 6V，接 10Ω 电阻 I=0.6A；2 节 = 3V，I=0.3A
        fun circuitWithCells(cells: Int) = Circuit(
            n("pos", "gnd"),
            listOf(
                CircuitComponent(
                    "E1", ComponentType.BATTERY_PACK, "pos", "gnd", batteryCells = cells
                ),
                CircuitComponent("R1", ComponentType.RESISTOR, "pos", "gnd", resistance = 10.0)
            ),
            "gnd"
        )
        val four = engine.solve(circuitWithCells(4))
        assertEquals(6.0, four.results["E1"]!!.voltage, 1e-6)
        assertEquals(0.6, four.results["R1"]!!.current, 1e-6)
        assertEquals(0.6, four.results["E1"]!!.current, 1e-6)
        val two = engine.solve(circuitWithCells(2))
        assertEquals(3.0, two.results["E1"]!!.voltage, 1e-6)
        assertEquals(0.3, two.results["R1"]!!.current, 1e-6)
    }

    @Test fun resistanceBoxValue() {
        // 电阻箱 100Ω 与 20Ω 电阻串联：I=6/120=0.05A，电阻箱两端 5V
        val c = Circuit(
            n("pos", "mid", "gnd"),
            listOf(
                power(),
                CircuitComponent(
                    "RB1", ComponentType.RESISTANCE_BOX, "pos", "mid", resistance = 100.0
                ),
                CircuitComponent("R1", ComponentType.RESISTOR, "mid", "gnd", resistance = 20.0)
            ),
            "gnd"
        )
        val s = engine.solve(c)
        assertEquals(0.05, s.results["RB1"]!!.current, 1e-6)
        assertEquals(5.0, s.results["RB1"]!!.voltage, 1e-6)
    }

    @Test fun resistanceBoxZeroShorts() {
        // 电阻箱调到 0Ω 直连电源两端：短路
        val c = Circuit(
            n("pos", "gnd"),
            listOf(
                power(),
                CircuitComponent(
                    "RB1", ComponentType.RESISTANCE_BOX, "pos", "gnd", resistance = 0.0
                )
            ),
            "gnd"
        )
        assertEquals(CircuitFault.SHORT_CIRCUIT, engine.solve(c).fault)
    }

    @Test fun editorRoundTripSpdtAndNewFields() {
        // 编辑器三端接线 -> 引擎模型 -> 序列化往返，C 端导线与新字段不丢
        val state = EditorState(
            components = listOf(
                PlacedComponent.create("c1", ComponentType.BATTERY_PACK, 0.15f, 0.5f, "电池组"),
                PlacedComponent.create("c2", ComponentType.SPDT_SWITCH, 0.4f, 0.3f, "S1")
                    .copy(spdtPosition = 1),
                PlacedComponent.create("c3", ComponentType.MOTOR, 0.7f, 0.2f, "M1"),
                PlacedComponent.create("c4", ComponentType.LED, 0.7f, 0.8f, "LED1")
            ),
            wires = listOf(
                WireLink.of("w1", "c1", 0, "c2", 0),
                WireLink.of("w2", "c2", 1, "c3", 0),
                WireLink.of("w3", "c3", 1, "c1", 1),
                WireLink.of("w4", "c2", 2, "c4", 0),
                WireLink.of("w5", "c4", 1, "c1", 1)
            )
        )
        // 切到 C 路：LED 支路通（6V，Vf2+10Ω 等效，I=0.4A），电动机支路无电流
        val solution = engine.solve(state.toCircuit())
        assertEquals(0.4, solution.results["c4"]!!.current, 1e-6)
        assertEquals(0.0, solution.results["c3"]!!.current, 1e-9)

        val decoded = EditorState.decode(state.encode())
        assertEquals(1, decoded.component("c2")!!.spdtPosition)
        assertEquals(4, decoded.component("c1")!!.batteryCells)
        assertEquals(2.0, decoded.component("c4")!!.ledForwardVoltage, 1e-9)
        assertTrue(decoded.wires.any { it.fromComponent == "c2" && it.fromIndex == 2 })
        val solution2 = engine.solve(decoded.toCircuit())
        assertEquals(0.4, solution2.results["c4"]!!.current, 1e-6)
    }

    @Test fun editorOldSaveDefaults() {
        // 旧存档（无新字段、导线只有布尔端子）可正常打开，新字段取默认值
        val oldJson = """{"version":1,"components":[
            {"id":"c1","type":"POWER_SOURCE","x":0.15,"y":0.5,"label":"电源","voltage":6.0},
            {"id":"c2","type":"RESISTOR","x":0.7,"y":0.5,"label":"R1","resistance":10.0}],
            "wires":[
            {"id":"w1","fromComponent":"c1","fromTerminalA":true,"toComponent":"c2","toTerminalA":true},
            {"id":"w2","fromComponent":"c2","fromTerminalA":false,"toComponent":"c1","toTerminalA":false}]}"""
        val decoded = EditorState.decode(oldJson)
        assertEquals(2, decoded.components.size)
        assertEquals(0, decoded.wires[0].fromIndex)
        assertEquals(0, decoded.wires[0].toIndex)
        assertEquals(1, decoded.wires[1].fromIndex)
        assertEquals(0.6, engine.solve(decoded.toCircuit()).results["c2"]!!.current, 1e-6)
    }
}
