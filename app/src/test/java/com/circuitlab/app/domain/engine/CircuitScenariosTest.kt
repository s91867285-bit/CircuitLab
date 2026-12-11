package com.circuitlab.app.domain.engine

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务书 10 场景核对 MnaCircuitEngine（预期值按初中物理公式手算，电源默认 6V）。
 * 1 单电阻 2 串联 3 并联 4 混联 5 变阻器动态 6 电流表支路 7 电压表位置
 * 8 开关通断 9 短路/断路 10 多开关
 */
class CircuitScenariosTest {
    private val engine = MnaCircuitEngine()
    private fun n(vararg ids: String) = ids.map { CircuitNode(it) }
    private fun power(v: Double = 6.0) =
        CircuitComponent("P", ComponentType.POWER_SOURCE, "pos", "gnd", voltage = v)
    private fun resistor(id: String, a: String, b: String, r: Double) =
        CircuitComponent(id, ComponentType.RESISTOR, a, b, resistance = r)
    private fun switch(id: String, a: String, b: String, closed: Boolean) =
        CircuitComponent(id, ComponentType.SWITCH, a, b, closed = closed)

    /** 场景1 单电阻：I=U/R=6/10=0.6A，P=UI=3.6W。 */
    @Test fun scenario01SingleResistor() {
        val s = engine.solve(Circuit(n("pos", "gnd"),
            listOf(power(), resistor("R1", "pos", "gnd", 10.0)), "gnd"))
        assertEquals(CircuitFault.NONE, s.fault)
        assertEquals(0.6, s.results["R1"]!!.current, 1e-6)
        assertEquals(6.0, s.results["R1"]!!.voltage, 1e-6)
        assertEquals(3.6, s.results["R1"]!!.power, 1e-6)
    }

    /** 场景2 串联：R=10+20=30Ω，I=0.2A，U1=2V、U2=4V（分压与阻值成正比）。 */
    @Test fun scenario02Series() {
        val s = engine.solve(Circuit(n("pos", "mid", "gnd"), listOf(
            power(), resistor("R1", "pos", "mid", 10.0), resistor("R2", "mid", "gnd", 20.0)), "gnd"))
        assertEquals(0.2, s.results["R1"]!!.current, 1e-6)
        assertEquals(0.2, s.results["R2"]!!.current, 1e-6)
        assertEquals(2.0, s.results["R1"]!!.voltage, 1e-6)
        assertEquals(4.0, s.results["R2"]!!.voltage, 1e-6)
    }

    /** 场景3 并联：各支路电压 6V，I1=0.6A、I2=0.3A，干路 0.9A。 */
    @Test fun scenario03Parallel() {
        val s = engine.solve(Circuit(n("pos", "gnd"), listOf(
            power(), resistor("R1", "pos", "gnd", 10.0), resistor("R2", "pos", "gnd", 20.0)), "gnd"))
        assertEquals(0.6, s.results["R1"]!!.current, 1e-6)
        assertEquals(0.3, s.results["R2"]!!.current, 1e-6)
        assertEquals(0.9, s.results["P"]!!.current, 1e-6)
    }

    /**
     * 场景4 混联：R1=10Ω 串联 (R2=10Ω ∥ R3=15Ω=6Ω)，总电阻 16Ω，
     * 干路 I=6/16=0.375A，并联部分电压 2.25V，I2=0.225A、I3=0.15A。
     */
    @Test fun scenario04Mixed() {
        val s = engine.solve(Circuit(n("pos", "mid", "gnd"), listOf(
            power(), resistor("R1", "pos", "mid", 10.0),
            resistor("R2", "mid", "gnd", 10.0), resistor("R3", "mid", "gnd", 15.0)), "gnd"))
        assertEquals(0.375, s.results["R1"]!!.current, 1e-6)
        assertEquals(2.25, s.results["R2"]!!.voltage, 1e-6)
        assertEquals(0.225, s.results["R2"]!!.current, 1e-6)
        assertEquals(0.15, s.results["R3"]!!.current, 1e-6)
    }

    /**
     * 场景5 变阻器动态：R1=10Ω 串联变阻器（最大 20Ω）。
     * 滑片 25%（接入 5Ω）：I=6/15=0.4A，变阻器电压 2V；
     * 滑片 100%（接入 20Ω）：I=6/30=0.2A，变阻器电压 4V。
     * 接入电阻变大 -> 电流变小、变阻器分压变大。
     */
    @Test fun scenario05RheostatDynamic() {
        fun at(pos: Double) = engine.solve(Circuit(n("pos", "mid", "gnd"), listOf(
            power(), resistor("R1", "pos", "mid", 10.0),
            CircuitComponent("RP", ComponentType.RHEOSTAT, "mid", "gnd",
                maxResistance = 20.0, sliderPosition = pos)), "gnd"))
        val s1 = at(0.25); val s2 = at(1.0)
        assertEquals(0.4, s1.results["R1"]!!.current, 1e-6)
        assertEquals(2.0, s1.results["RP"]!!.voltage, 1e-6)
        assertEquals(0.2, s2.results["R1"]!!.current, 1e-6)
        assertEquals(4.0, s2.results["RP"]!!.voltage, 1e-6)
        assertTrue(s2.results["R1"]!!.current < s1.results["R1"]!!.current)
        assertTrue(s2.results["RP"]!!.voltage > s1.results["RP"]!!.voltage)
    }

    /**
     * 场景6 电流表支路：R1=10Ω 支路串电流表，R2=20Ω 支路并联。
     * 电流表只测 R1 支路 0.6A（不是干路 0.9A），理想电流表两端电压约 0。
     */
    @Test fun scenario06AmmeterBranch() {
        val s = engine.solve(Circuit(n("pos", "a", "gnd"), listOf(
            power(),
            CircuitComponent("A", ComponentType.AMMETER, "pos", "a"),
            resistor("R1", "a", "gnd", 10.0),
            resistor("R2", "pos", "gnd", 20.0)), "gnd"))
        assertEquals(0.6, s.results["A"]!!.current, 1e-6)
        assertEquals(0.0, s.results["A"]!!.voltage, 1e-6)
        assertEquals(0.3, s.results["R2"]!!.current, 1e-6)
        assertEquals(0.9, s.results["P"]!!.current, 1e-6)
    }

    /**
     * 场景7 电压表位置：R1=10Ω、R2=20Ω 串联 I=0.2A。
     * 电压表并 R2 示数 4V、并 R1 示数 2V、并电源示数 6V；理想电压表不分流。
     */
    @Test fun scenario07VoltmeterPosition() {
        fun withVoltmeter(a: String, b: String) = engine.solve(Circuit(n("pos", "mid", "gnd"), listOf(
            power(), resistor("R1", "pos", "mid", 10.0), resistor("R2", "mid", "gnd", 20.0),
            CircuitComponent("V", ComponentType.VOLTMETER, a, b)), "gnd"))
        val acrossR2 = withVoltmeter("mid", "gnd")
        assertEquals(4.0, acrossR2.results["V"]!!.voltage, 1e-6)
        assertEquals(0.0, acrossR2.results["V"]!!.current, 1e-9)
        assertEquals(0.2, acrossR2.results["R1"]!!.current, 1e-6)
        assertEquals(2.0, withVoltmeter("pos", "mid").results["V"]!!.voltage, 1e-6)
        assertEquals(6.0, withVoltmeter("pos", "gnd").results["V"]!!.voltage, 1e-6)
    }

    /** 场景8 开关通断：闭合 I=6/10=0.6A；断开 I=0 且判 OPEN_CIRCUIT。 */
    @Test fun scenario08SwitchOnOff() {
        fun at(closed: Boolean) = engine.solve(Circuit(n("pos", "mid", "gnd"), listOf(
            power(), switch("S", "pos", "mid", closed),
            resistor("R1", "mid", "gnd", 10.0)), "gnd"))
        val on = at(true); val off = at(false)
        assertEquals(0.6, on.results["R1"]!!.current, 1e-6)
        assertEquals(CircuitFault.NONE, on.fault)
        assertEquals(0.0, off.results["R1"]!!.current, 1e-9)
        assertEquals(0.0, off.results["R1"]!!.voltage, 1e-9)
        assertEquals(CircuitFault.OPEN_CIRCUIT, off.fault)
    }

    /**
     * 场景9 短路/断路：
     * 短路：导线直接跨接电源 -> SHORT_CIRCUIT；
     * 断路：电阻一端悬空未构成回路 -> 电流 0、OPEN_CIRCUIT；
     * 无电源 -> NO_POWER_SOURCE。
     */
    @Test fun scenario09ShortAndOpen() {
        val short = engine.solve(Circuit(n("pos", "gnd"), listOf(
            power(), CircuitComponent("W", ComponentType.WIRE, "pos", "gnd"),
            resistor("R1", "pos", "gnd", 10.0)), "gnd"))
        assertEquals(CircuitFault.SHORT_CIRCUIT, short.fault)

        val open = engine.solve(Circuit(n("pos", "mid", "gnd"), listOf(
            power(), resistor("R1", "pos", "mid", 10.0)), "gnd"))
        assertEquals(0.0, open.results["R1"]!!.current, 1e-9)
        assertEquals(CircuitFault.OPEN_CIRCUIT, open.fault)

        val noSource = engine.solve(Circuit(n("pos", "gnd"),
            listOf(resistor("R1", "pos", "gnd", 10.0)), "gnd"))
        assertEquals(CircuitFault.NO_POWER_SOURCE, noSource.fault)
    }

    /**
     * 场景10 多开关：S1 干路开关，R1=10Ω 支路；S2 控制 R2=10Ω 并联支路。
     * S1 闭 S2 开：只有 R1，干路 0.6A；
     * S1、S2 都闭：R1∥R2=5Ω，干路 1.2A，各支路 0.6A；
     * S1 开（S2 闭）：全电路无电流，OPEN_CIRCUIT。
     */
    @Test fun scenario10MultiSwitch() {
        fun at(s1: Boolean, s2: Boolean) = engine.solve(Circuit(n("pos", "a", "b", "gnd"), listOf(
            power(), switch("S1", "pos", "a", s1),
            resistor("R1", "a", "gnd", 10.0),
            switch("S2", "a", "b", s2),
            resistor("R2", "b", "gnd", 10.0)), "gnd"))

        val onlyR1 = at(s1 = true, s2 = false)
        assertEquals(0.6, onlyR1.results["R1"]!!.current, 1e-6)
        assertEquals(0.0, onlyR1.results["R2"]!!.current, 1e-9)
        assertEquals(0.6, onlyR1.results["P"]!!.current, 1e-6)

        val both = at(s1 = true, s2 = true)
        assertEquals(0.6, both.results["R1"]!!.current, 1e-6)
        assertEquals(0.6, both.results["R2"]!!.current, 1e-6)
        assertEquals(1.2, both.results["P"]!!.current, 1e-6)

        val mainOff = at(s1 = false, s2 = true)
        assertEquals(0.0, mainOff.results["R1"]!!.current, 1e-9)
        assertEquals(0.0, mainOff.results["R2"]!!.current, 1e-9)
        assertEquals(CircuitFault.OPEN_CIRCUIT, mainOff.fault)
    }
}
