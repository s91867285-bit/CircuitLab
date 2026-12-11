package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.PlacedComponent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 布局引擎：网格吸附、最小间距、螺旋找空位、矩形回路按连接顺序排布。 */
class LayoutEngineTest {
    private val viewport = SceneFixtures.VIEWPORT
    private val config = SceneConfig()

    @Test fun snapTo24Grid() {
        assertEquals(24f, LayoutEngine.snapValue(30f), 0.001f)
        assertEquals(48f, LayoutEngine.snapValue(37f), 0.001f)
        assertEquals(0f, LayoutEngine.snapValue(11f), 0.001f)
        assertEquals(ScenePoint(96f, 120f), LayoutEngine.snap(ScenePoint(100f, 115f)))
        assertEquals(0f, LayoutEngine.snapValue(Float.NaN), 0.001f)
    }

    @Test fun layoutFromPositionsSnapsAndSeparates() {
        // 三个元件挤在同一点：输出中心都在网格上、矩形零相交且净距达标、在视口内
        val comps = listOf("A", "B", "C").map {
            PlacedComponent(it, ComponentType.RESISTOR, 0.5f, 0.5f, it)
        }
        val placements = LayoutEngine.layoutFromPositions(comps, viewport, config)
        assertEquals(3, placements.size)
        for (p in placements.values) {
            assertEquals(0f, p.center.x % config.gridStepDp, 0.001f)
            assertEquals(0f, p.center.y % config.gridStepDp, 0.001f)
            assertTrue(viewport.contains(p.rect))
            assertEquals(ComponentOrientation.HORIZONTAL, p.orientation)
            // 端子在矩形左右边中点
            assertEquals(p.rect.left, p.terminalA.x, 0.001f)
            assertEquals(p.rect.right, p.terminalB.x, 0.001f)
            assertEquals(p.center.y, p.terminalA.y, 0.001f)
        }
        val rects = placements.values.map { it.rect }
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertTrue(!rects[i].inflated(config.minComponentGapDp / 2f)
                .intersects(rects[j].inflated(config.minComponentGapDp / 2f)))
        }
    }

    @Test fun findFreePositionSpiralsOut() {
        val size = config.componentSize
        val center = ScenePoint(192f, 288f)
        val existing = listOf(SceneRect.fromCenter(center, size))
        // 首选点被占用 -> 螺旋到最近空位（吸附网格、净距达标、视口内）
        val found = LayoutEngine.findFreePosition(existing, center, size, viewport, config)
        assertTrue(found != center)
        assertEquals(0f, found.x % config.gridStepDp, 0.001f)
        assertEquals(0f, found.y % config.gridStepDp, 0.001f)
        val rect = SceneRect.fromCenter(found, size)
        assertTrue(viewport.contains(rect))
        assertTrue(!rect.inflated(config.minComponentGapDp / 2f)
            .intersects(existing[0].inflated(config.minComponentGapDp / 2f)))
        // 空位充足时原地返回（吸附后）
        val free = LayoutEngine.findFreePosition(emptyList(), ScenePoint(100f, 100f), size, viewport, config)
        assertEquals(ScenePoint(96f, 96f), free)
    }

    @Test fun connectionOrderFollowsWires() {
        val state = SceneFixtures.seriesTwo()
        val ordered = LayoutEngine.connectionOrder(state.components, state.wires)
        assertEquals(listOf("P", "R1", "R2"), ordered.map { it.id })
        // 未连通元件补在末尾，不丢失
        val withLoose = state.copy(
            components = state.components +
                PlacedComponent("X", ComponentType.LAMP, 0.1f, 0.1f, "X"))
        val ordered2 = LayoutEngine.connectionOrder(withLoose.components, withLoose.wires)
        assertEquals(listOf("P", "R1", "R2", "X"), ordered2.map { it.id })
    }

    @Test fun rectangularLoopArrangement() {
        val state = SceneFixtures.multiSwitch()
        val placements = LayoutEngine.arrangeRectangularLoop(
            state.components, state.wires, viewport, config)
        assertEquals(state.components.size, placements.size)
        // 电源在左中（连接顺序起点），纵向
        val power = placements.getValue("P")
        assertEquals(ComponentOrientation.VERTICAL, power.orientation)
        assertTrue(power.center.x < viewport.center.x)
        assertEquals(viewport.center.y, power.center.y, config.gridStepDp)
        // 纵向端子在上下边中点，A 在上
        assertEquals(power.rect.top, power.terminalA.y, 0.001f)
        assertEquals(power.rect.bottom, power.terminalB.y, 0.001f)
        // 全部在视口内、吸附网格、零相交
        val rects = placements.values.map { it.rect }
        for (p in placements.values) {
            assertTrue(viewport.contains(p.rect))
            assertEquals(0f, p.center.x % config.gridStepDp, 0.001f)
            assertEquals(0f, p.center.y % config.gridStepDp, 0.001f)
        }
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertTrue(!rects[i].intersects(rects[j]))
        }
    }

    @Test fun rectangularLoopSingleAndPair() {
        val single = listOf(PlacedComponent("P", ComponentType.POWER_SOURCE, 0.1f, 0.1f, "P"))
        val one = LayoutEngine.arrangeRectangularLoop(single, emptyList(), viewport, config)
        assertEquals(viewport.center.x, one.getValue("P").center.x, config.gridStepDp)
        assertEquals(viewport.center.y, one.getValue("P").center.y, config.gridStepDp)

        val pairState = SceneFixtures.singleResistor()
        val pair = LayoutEngine.arrangeRectangularLoop(
            pairState.components, pairState.wires, viewport, config)
        assertTrue(pair.getValue("P").center.x < pair.getValue("R1").center.x)
        assertTrue(!pair.getValue("P").rect.intersects(pair.getValue("R1").rect))
    }

    /** 坐标由输入推导：同一拓扑换视口，布局随之缩放（无写死坐标）。 */
    @Test fun layoutScalesWithViewport() {
        val state = SceneFixtures.seriesTwo()
        val small = LayoutEngine.arrangeRectangularLoop(
            state.components, state.wires, SceneRect(0f, 0f, 288f, 384f), config)
        val large = LayoutEngine.arrangeRectangularLoop(
            state.components, state.wires, SceneRect(0f, 0f, 576f, 768f), config)
        assertTrue(large.getValue("R2").center.x > small.getValue("R2").center.x ||
            large.getValue("R2").center.y > small.getValue("R2").center.y)
    }
}
