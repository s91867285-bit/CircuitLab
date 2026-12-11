package com.circuitlab.app.domain.engine

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 任务书第七节场景 1-6、8、9 的引擎核对（预期值按初中物理公式手算）。 */
class MnaCircuitEngineTest {
    private val engine = MnaCircuitEngine()
    private fun n(vararg ids: String) = ids.map { CircuitNode(it) }
    private fun power(v: Double = 6.0) =
        CircuitComponent("P", ComponentType.POWER_SOURCE, "pos", "gnd", voltage = v)
    private fun resistor(id: String, a: String, b: String, r: Double) =
        CircuitComponent(id, ComponentType.RESISTOR, a, b, resistance = r)

    @Test fun singleResistor() { // 6V / 10Ω = 0.6A
        val c = Circuit(n("pos", "gnd"), listOf(power(), resistor("R1", "pos", "gnd", 10.0)), "gnd")
        val s = engine.solve(c)
        assertEquals(0.6, s.results["R1"]!!.current, 1e-6)
        assertEquals(6.0, s.results["R1"]!!.voltage, 1e-6)
    }

    @Test fun seriesTwo() { // 6V/(10+20)=0.2A，U1=2V U2=4V
        val c = Circuit(n("pos", "mid", "gnd"),
            listOf(power(), resistor("R1", "pos", "mid", 10.0), resistor("R2", "mid", "gnd", 20.0)), "gnd")
        val s = engine.solve(c)
        assertEquals(0.2, s.results["R1"]!!.current, 1e-6)
        assertEquals(2.0, s.results["R1"]!!.voltage, 1e-6)
        assertEquals(4.0, s.results["R2"]!!.voltage, 1e-6)
    }

    @Test fun parallelTwo() { // 支路 0.6A / 0.3A，干路 0.9A
        val c = Circuit(n("pos", "gnd"),
            listOf(power(), resistor("R1", "pos", "gnd", 10.0), resistor("R2", "pos", "gnd", 20.0)), "gnd")
        val s = engine.solve(c)
        assertEquals(0.6, s.results["R1"]!!.current, 1e-6)
        assertEquals(0.3, s.results["R2"]!!.current, 1e-6)
        assertEquals(0.9, s.results["P"]!!.current, 1e-6)
    }

    @Test fun mixedSeriesParallel() { // R1=10 串 (R2=10 ∥ R3=10)=5，总 15Ω，I=0.4A，U并=2V
        val c = Circuit(n("pos", "mid", "gnd"), listOf(
            power(), resistor("R1", "pos", "mid", 10.0),
            resistor("R2", "mid", "gnd", 10.0), resistor("R3", "mid", "gnd", 10.0)), "gnd")
        val s = engine.solve(c)
        assertEquals(0.4, s.results["R1"]!!.current, 1e-6)
        assertEquals(2.0, s.results["R2"]!!.voltage, 1e-6)
        assertEquals(0.2, s.results["R2"]!!.current, 1e-6)
    }

    @Test fun rheostatDynamic() { // 滑片右移接入电阻变大 -> 电流变小
        fun circuitAt(pos: Double) = Circuit(n("pos", "mid", "gnd"), listOf(
            power(), resistor("R1", "pos", "mid", 10.0),
            CircuitComponent("RP", ComponentType.RHEOSTAT, "mid", "gnd",
                maxResistance = 20.0, sliderPosition = pos)), "gnd")
        val i1 = engine.solve(circuitAt(0.25)).results["R1"]!!.current // 6/(10+5)=0.4
        val i2 = engine.solve(circuitAt(1.0)).results["R1"]!!.current  // 6/(10+20)=0.2
        assertEquals(0.4, i1, 1e-6); assertEquals(0.2, i2, 1e-6)
        assertTrue(i2 < i1)
    }

    @Test fun switchOpenAndVoltmeter() { // 开关断开电流 0；电压表测电源电压 6V
        val c = Circuit(n("pos", "mid", "gnd"), listOf(
            power(),
            CircuitComponent("S", ComponentType.SWITCH, "pos", "mid", closed = false),
            resistor("R1", "mid", "gnd", 10.0),
            CircuitComponent("V", ComponentType.VOLTMETER, "pos", "gnd")), "gnd")
        val s = engine.solve(c)
        assertEquals(0.0, s.results["R1"]!!.current, 1e-9)
        assertEquals(6.0, s.results["V"]!!.voltage, 1e-6)
        assertEquals(CircuitFault.OPEN_CIRCUIT, s.fault)
    }

    @Test fun shortCircuit() { // 导线直接跨接电源
        val c = Circuit(n("pos", "gnd"), listOf(
            power(), CircuitComponent("W", ComponentType.WIRE, "pos", "gnd"),
            resistor("R1", "pos", "gnd", 10.0)), "gnd")
        assertEquals(CircuitFault.SHORT_CIRCUIT, engine.solve(c).fault)
    }

    @Test fun seriesParallelTools() {
        assertEquals(30.0, SeriesParallel.seriesResistance(listOf(10.0, 20.0)), 1e-9)
        assertEquals(5.0, SeriesParallel.parallelResistance(listOf(10.0, 10.0)), 1e-9)
        assertEquals(0.6, SeriesParallel.current(6.0, 10.0), 1e-9)
    }
}
