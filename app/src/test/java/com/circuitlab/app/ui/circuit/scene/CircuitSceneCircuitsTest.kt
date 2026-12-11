package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.ui.editor.EditorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V5 场景管线 × 6 个测试电路：两种布局模式下布局零相交、标签零重叠且视口内、
 * 导线全部正交，并用现有 MnaCircuitEngine 断言引擎快照数值一致；另含旧存档 JSON 载入。
 */
class CircuitSceneCircuitsTest {
    private val engine = MnaCircuitEngine()
    private val viewport = SceneFixtures.VIEWPORT

    @Test fun sixCircuitsKeepPositionsInvariants() {
        for ((name, state) in SceneFixtures.sixCircuits()) {
            val solution = engine.solve(state.toCircuit())
            val scene = CircuitSceneBuilder.build(
                state, viewport, solution, SceneLayoutMode.KEEP_POSITIONS)
            try {
                SceneFixtures.assertSceneInvariants(scene)
            } catch (e: AssertionError) {
                throw AssertionError("[$name/保留坐标] ${e.message}")
            }
        }
    }

    @Test fun sixCircuitsRectangularLoopInvariants() {
        for ((name, state) in SceneFixtures.sixCircuits()) {
            val solution = engine.solve(state.toCircuit())
            val scene = CircuitSceneBuilder.build(
                state, viewport, solution, SceneLayoutMode.RECTANGULAR_LOOP)
            try {
                SceneFixtures.assertSceneInvariants(scene)
            } catch (e: AssertionError) {
                throw AssertionError("[$name/矩形回路] ${e.message}")
            }
        }
    }

    /** 1 单电阻：I=0.6A、U=6V；导线电流同为 0.6A 且通电色。 */
    @Test fun singleResistorSnapshot() {
        val state = SceneFixtures.singleResistor()
        val solution = engine.solve(state.toCircuit())
        assertEquals(CircuitFault.NONE, solution.fault)
        assertEquals(0.6, solution.results["R1"]!!.current, 1e-6)
        assertEquals(6.0, solution.results["R1"]!!.voltage, 1e-6)
        val scene = CircuitSceneBuilder.build(state, viewport, solution)
        for (w in scene.wires) {
            assertEquals(0.6, kotlin.math.abs(w.current!!), 1e-6)
            assertEquals(WireColorRole.ENERGIZED, w.colorRole)
        }
        // 串联回路每个端子只接 1 条导线 -> 无节点
        assertTrue(scene.junctions.isEmpty())
    }

    /** 2 两电阻串联：I=0.2A，U1=2V、U2=4V。 */
    @Test fun seriesTwoSnapshot() {
        val solution = engine.solve(SceneFixtures.seriesTwo().toCircuit())
        assertEquals(0.2, solution.results["R1"]!!.current, 1e-6)
        assertEquals(0.2, solution.results["R2"]!!.current, 1e-6)
        assertEquals(2.0, solution.results["R1"]!!.voltage, 1e-6)
        assertEquals(4.0, solution.results["R2"]!!.voltage, 1e-6)
    }

    /** 3 两电阻并联：支路 0.6/0.3A、干路 0.9A；电源两端子各接 2 条导线 -> 2 个节点。 */
    @Test fun parallelTwoSnapshotAndJunctions() {
        val state = SceneFixtures.parallelTwo()
        val solution = engine.solve(state.toCircuit())
        assertEquals(0.6, solution.results["R1"]!!.current, 1e-6)
        assertEquals(0.3, solution.results["R2"]!!.current, 1e-6)
        assertEquals(0.9, solution.results["P"]!!.current, 1e-6)
        val scene = CircuitSceneBuilder.build(
            state, viewport, solution, SceneLayoutMode.RECTANGULAR_LOOP)
        // 电源两端子各接 2 条导线（+引线=3）必为节点；同网络导线共干分叉处亦为真实汇合点
        val power = scene.component("P")!!
        assertTrue(scene.junctions.any { it.point == power.terminalA })
        assertTrue(scene.junctions.any { it.point == power.terminalB })
        assertTrue(scene.junctions.all { it.branchCount >= 3 })
    }

    /** 4 混联：干路 0.375A，并联电压 2.25V，I2=0.225A、I3=0.15A。 */
    @Test fun mixedSnapshot() {
        val solution = engine.solve(SceneFixtures.mixed().toCircuit())
        assertEquals(0.375, solution.results["R1"]!!.current, 1e-6)
        assertEquals(2.25, solution.results["R2"]!!.voltage, 1e-6)
        assertEquals(0.225, solution.results["R2"]!!.current, 1e-6)
        assertEquals(0.15, solution.results["R3"]!!.current, 1e-6)
    }

    /** 5 变阻器动态：滑片 25%（5Ω）I=0.4A、变阻器 2V；100%（20Ω）I=0.2A、变阻器 4V。 */
    @Test fun rheostatDynamicSnapshot() {
        val at25 = engine.solve(SceneFixtures.rheostat(0.25).toCircuit())
        val at100 = engine.solve(SceneFixtures.rheostat(1.0).toCircuit())
        assertEquals(0.4, at25.results["R1"]!!.current, 1e-6)
        assertEquals(2.0, at25.results["RP"]!!.voltage, 1e-6)
        assertEquals(0.2, at100.results["R1"]!!.current, 1e-6)
        assertEquals(4.0, at100.results["RP"]!!.voltage, 1e-6)
        // 两种滑片位置下场景不变量都成立，标签文本随接入阻值更新
        for ((state, expectedLabel) in listOf(
            SceneFixtures.rheostat(0.25) to "RP 5Ω",
            SceneFixtures.rheostat(1.0) to "RP 20Ω"
        )) {
            val scene = CircuitSceneBuilder.build(
                state, viewport, engine.solve(state.toCircuit()),
                SceneLayoutMode.RECTANGULAR_LOOP)
            SceneFixtures.assertSceneInvariants(scene)
            assertEquals(expectedLabel, scene.labelFor("RP")!!.text)
        }
    }

    /** 6 多开关：双闭干路 1.2A；S2 开只有 R1 支路 0.6A 且 R2 支路导线未通电。 */
    @Test fun multiSwitchSnapshot() {
        val both = engine.solve(SceneFixtures.multiSwitch(true, true).toCircuit())
        assertEquals(0.6, both.results["R1"]!!.current, 1e-6)
        assertEquals(0.6, both.results["R2"]!!.current, 1e-6)
        assertEquals(1.2, both.results["P"]!!.current, 1e-6)

        val state = SceneFixtures.multiSwitch(s1Closed = true, s2Closed = false)
        val onlyR1 = engine.solve(state.toCircuit())
        assertEquals(0.6, onlyR1.results["R1"]!!.current, 1e-6)
        assertEquals(0.0, onlyR1.results["R2"]!!.current, 1e-9)
        assertEquals(0.6, onlyR1.results["P"]!!.current, 1e-6)
        val scene = CircuitSceneBuilder.build(
            state, viewport, onlyR1, SceneLayoutMode.RECTANGULAR_LOOP)
        SceneFixtures.assertSceneInvariants(scene)
        // S2->R2 导线无电流 -> 未通电色；干路导线通电色
        assertEquals(WireColorRole.UNPOWERED, scene.wire("w4")!!.colorRole)
        assertEquals(WireColorRole.ENERGIZED, scene.wire("w1")!!.colorRole)
    }

    /** 选中导线颜色优先于通电色。 */
    @Test fun selectedWireColorWins() {
        val state = SceneFixtures.seriesTwo()
        val scene = CircuitSceneBuilder.build(
            state, viewport, engine.solve(state.toCircuit()),
            selectedWireId = "w2", selectedComponentId = "R1")
        assertEquals(WireColorRole.SELECTED, scene.wire("w2")!!.colorRole)
        assertTrue(scene.component("R1")!!.selected)
    }

    /** 旧编辑器存档 JSON（EditorState.encode 格式）载入后可建场景、数值一致。 */
    @Test fun legacyEditorJsonLoads() {
        val state = EditorState.decode(SceneFixtures.LEGACY_EDITOR_JSON)
        assertEquals(2, state.components.size)
        assertEquals(2, state.wires.size)
        assertEquals(6.0, state.component("P")!!.voltage, 1e-9)
        assertEquals(10.0, state.component("R1")!!.resistance, 1e-9)
        val solution = engine.solve(state.toCircuit())
        assertEquals(0.6, solution.results["R1"]!!.current, 1e-6)
        val scene = CircuitSceneBuilder.build(state, viewport, solution)
        SceneFixtures.assertSceneInvariants(scene)
    }

    /** 旧 CircuitJson 格式样例载入：混联拓扑/数值一致，Circuit 入口建场景不变量成立。 */
    @Test fun legacyCircuitJsonLoads() {
        val circuit = SceneFixtures.parseCircuitJsonSample(SceneFixtures.LEGACY_CIRCUIT_JSON)
        assertEquals("gnd", circuit.groundNodeId)
        assertEquals(4, circuit.components.size)
        assertEquals(3, circuit.nodes.size)
        val solution = engine.solve(circuit)
        assertEquals(0.375, solution.results["R1"]!!.current, 1e-6)
        assertEquals(2.25, solution.results["R2"]!!.voltage, 1e-6)
        assertEquals(0.15, solution.results["R3"]!!.current, 1e-6)
        val scene = CircuitSceneBuilder.build(circuit, viewport, solution)
        SceneFixtures.assertSceneInvariants(scene)
    }

    /** 空电路与无求解结果不崩，导线未通电色。 */
    @Test fun emptyAndUnsolved() {
        val empty = CircuitSceneBuilder.build(EditorState(), viewport)
        assertTrue(empty.components.isEmpty() && empty.wires.isEmpty() && empty.labels.isEmpty())
        val state = SceneFixtures.seriesTwo()
        val scene = CircuitSceneBuilder.build(state, viewport, solution = null)
        assertTrue(scene.wires.all { it.colorRole == WireColorRole.UNPOWERED && it.current == null })
        SceneFixtures.assertSceneInvariants(scene)
    }
}
