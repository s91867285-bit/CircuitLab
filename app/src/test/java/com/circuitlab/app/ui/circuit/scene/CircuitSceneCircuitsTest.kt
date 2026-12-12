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

    /**
     * 精修 6.1：6 电路导线方向与「电源正极 -> 外电路 -> 负极」同向。
     * 夹具导线均按电流实际流向定义 from->to，故闭合状态下每根导线
     * SceneWire.current 必须为正；并联/混联各支路方向由节点电压差决定，
     * 支路电流大小亦应与理论分流一致（并联 0.6/0.3A）。
     */
    @Test fun sixCircuitsWireCurrentsFollowLoopDirection() {
        for ((name, state) in SceneFixtures.sixCircuits()) {
            val scene = CircuitSceneBuilder.build(
                state, viewport, engine.solve(state.toCircuit()))
            for (w in scene.wires) {
                assertTrue("[$name] 导线 ${w.id} 应有电流值", w.current != null)
                assertTrue(
                    "[$name] 导线 ${w.id} 方向应与回路同向（正），实际 ${w.current}",
                    w.current!! > 1e-9
                )
            }
        }
        val parallel = SceneFixtures.parallelTwo()
        val scene = CircuitSceneBuilder.build(
            parallel, viewport, engine.solve(parallel.toCircuit()))
        assertEquals(0.6, scene.wire("w1")!!.current!!, 1e-6)
        assertEquals(0.6, scene.wire("w3")!!.current!!, 1e-6)
        assertEquals(0.3, scene.wire("w2")!!.current!!, 1e-6)
        assertEquals(0.3, scene.wire("w4")!!.current!!, 1e-6)
    }

    /**
     * 精修 6.1：干路开关断开后全部支路 I = 0（导线与元件读数皆然），
     * 绘制层据此全支路静止、未通电色。
     */
    @Test fun mainSwitchOpenAllBranchCurrentsZero() {
        val state = SceneFixtures.multiSwitch(s1Closed = false, s2Closed = true)
        val solution = engine.solve(state.toCircuit())
        for (id in listOf("P", "R1", "R2")) {
            assertEquals("元件 $id 电流应为 0", 0.0,
                kotlin.math.abs(solution.results[id]!!.current), 1e-6)
        }
        val scene = CircuitSceneBuilder.build(
            state, viewport, solution, SceneLayoutMode.RECTANGULAR_LOOP)
        SceneFixtures.assertSceneInvariants(scene)
        for (w in scene.wires) {
            assertTrue("导线 ${w.id} 应有电流值", w.current != null)
            assertEquals("导线 ${w.id} 电流应为 0", 0.0,
                kotlin.math.abs(w.current!!), 1e-6)
            assertEquals(WireColorRole.UNPOWERED, w.colorRole)
        }
    }

    /**
     * 精修 6.1：旧存档归一化坐标（P 在 x=0.2、R1 在 x=0.8、同高）载入后
     * 保留坐标布局的相对位置不变（P 仍在 R1 左侧）且元件不重叠。
     */
    @Test fun legacyNormalizedPositionsKeepRelativeOrder() {
        val state = EditorState.decode(SceneFixtures.LEGACY_EDITOR_JSON)
        assertTrue(state.component("P")!!.x < state.component("R1")!!.x)
        val scene = CircuitSceneBuilder.build(
            state, viewport, engine.solve(state.toCircuit()),
            SceneLayoutMode.KEEP_POSITIONS)
        SceneFixtures.assertSceneInvariants(scene)
        val p = scene.component("P")!!
        val r1 = scene.component("R1")!!
        assertTrue(
            "载入后 P 应仍在 R1 左侧: P=${p.center} R1=${r1.center}",
            p.center.x < r1.center.x
        )
        assertTrue("载入后元件矩形不得重叠", !p.rect.intersects(r1.rect))
    }
}
