package com.circuitlab.app.ui.editor

import com.circuitlab.app.domain.model.ComponentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** V16：元件拖放到导线上自动串入（纯逻辑）。 */
class EditorStateInsertTest {

    /** 电源 c1 —开关 c2 —电阻 c3 回路，另有一个未接线灯泡 c4。 */
    private fun editor(lampType: ComponentType = ComponentType.LAMP): EditorState {
        val components = listOf(
            PlacedComponent("c1", ComponentType.POWER_SOURCE, 0.15f, 0.5f, label = "电源"),
            PlacedComponent("c2", ComponentType.SWITCH, 0.5f, 0.2f, label = "S1"),
            PlacedComponent("c3", ComponentType.RESISTOR, 0.85f, 0.5f, label = "R1"),
            PlacedComponent("c4", lampType, 0.5f, 0.5f, label = "L1")
        )
        val wires = listOf(
            WireLink.of("w1", "c1", 0, "c2", 0),
            WireLink.of("w2", "c2", 1, "c3", 0),
            WireLink.of("w3", "c3", 1, "c1", 1)
        )
        return EditorState(components, wires)
    }

    @Test
    fun insertSplitsWireAndConnectsBothEnds() {
        val next = editor().insertIntoWire("c4", "w2", flip = false, "w4", "w5")
        assertTrue(next != null)
        val wires = next!!.wires
        // 原 w2 断开，净增一根
        assertEquals(4, wires.size)
        assertTrue(wires.none { it.id == "w2" })
        // 原线 from 端（c2 右端）接灯泡左端，灯泡右端接原线 to 端（c3 左端）
        assertTrue(next.hasWireBetween("c2", 1, "c4", 0))
        assertTrue(next.hasWireBetween("c4", 1, "c3", 0))
        // 其余导线原样保留
        assertTrue(next.hasWireBetween("c1", 0, "c2", 0))
        assertTrue(next.hasWireBetween("c3", 1, "c1", 1))
        // 灯泡两端都已连接
        assertEquals(2, next.connectedTerminalCount("c4"))
    }

    @Test
    fun insertFlipSwapsLeftRight() {
        val next = editor().insertIntoWire("c4", "w2", flip = true, "w4", "w5")!!
        assertTrue(next.hasWireBetween("c2", 1, "c4", 1))
        assertTrue(next.hasWireBetween("c4", 0, "c3", 0))
    }

    @Test
    fun insertKeepsCircuitSolvableInSeries() {
        // 串入后灯泡与电阻同处一条回路：引擎模型里灯泡两端节点不同
        val next = editor().insertIntoWire("c4", "w2", flip = false, "w4", "w5")!!
        val lamp = next.toCircuit().components.first { it.id == "c4" }
        assertTrue(lamp.nodeA != lamp.nodeB)
    }

    @Test
    fun alreadyWiredComponentIsRejected() {
        // c3 已接线，拖到 w1 上不自动改拓扑
        assertNull(editor().insertIntoWire("c3", "w1", flip = false, "w4", "w5"))
    }

    @Test
    fun spdtIsRejected() {
        val state = editor(lampType = ComponentType.SPDT_SWITCH)
        assertNull(state.insertIntoWire("c4", "w2", flip = false, "w4", "w5"))
    }

    @Test
    fun unknownComponentOrWireIsRejected() {
        assertNull(editor().insertIntoWire("nope", "w2", flip = false, "w4", "w5"))
        assertNull(editor().insertIntoWire("c4", "nope", flip = false, "w4", "w5"))
    }

    @Test
    fun collidingNewWireIdsAreRejected() {
        assertNull(editor().insertIntoWire("c4", "w2", flip = false, "w1", "w5"))
        assertNull(editor().insertIntoWire("c4", "w2", flip = false, "w4", "w4"))
    }
}
