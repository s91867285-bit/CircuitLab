package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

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

    /**
     * 识别结果案例：电源+开关+电流表+R1+变阻器 R2 串联，V1∥R1、V2∥R2。
     * 元件顺序故意打乱（电源首位模拟 EditorState.fromCircuit 的排序，其余
     * 为识别顺序），导线按节点链式连线模拟 fromCircuit（同节点首端子依次
     * 连其余端子）——旧导线 DFS 在这种连线下会把电压表穿插进主序。
     */
    private fun recognizedSeriesWithTwoVoltmeters(): EditorState {
        val specs = listOf(
            Triple("P", ComponentType.POWER_SOURCE, "n0" to "n5"),
            Triple("V2", ComponentType.VOLTMETER, "n3" to "n5"),
            Triple("R2", ComponentType.RHEOSTAT, "n3" to "n5"),
            Triple("V1", ComponentType.VOLTMETER, "n2" to "n3"),
            Triple("A", ComponentType.AMMETER, "n1" to "n2"),
            Triple("R1", ComponentType.RESISTOR, "n2" to "n3"),
            Triple("S", ComponentType.SWITCH, "n0" to "n1")
        )
        val components = specs.map { (id, type, _) ->
            PlacedComponent(id, type, 0.5f, 0.5f, id)
        }
        val terminalsByNode = LinkedHashMap<String, MutableList<Pair<String, Boolean>>>()
        for ((id, _, nodes) in specs) {
            terminalsByNode.getOrPut(nodes.first) { mutableListOf() }.add(id to true)
            terminalsByNode.getOrPut(nodes.second) { mutableListOf() }.add(id to false)
        }
        val wires = mutableListOf<WireLink>()
        var seq = 0
        for ((_, terminals) in terminalsByNode) {
            val first = terminals[0]
            for (t in terminals.drop(1)) {
                wires += WireLink("w${seq++}", first.first, first.second, t.first, t.second)
            }
        }
        return EditorState(components, wires)
    }

    @Test fun connectionOrderWalksMainLoopVoltmetersLast() {
        val state = recognizedSeriesWithTwoVoltmeters()
        // 主回路自电源 A 端逐个走：P、S、A、R1、R2；电压表排其后且按
        // 被测元件主序（V1∥R1 先于 V2∥R2，与输入中 V2 在前无关）
        assertEquals(
            listOf("P", "S", "A", "R1", "R2", "V1", "V2"),
            LayoutEngine.connectionOrder(state.components, state.wires).map { it.id }
        )
        // 未连通元件补在电压表之后的最末尾
        val withLoose = state.copy(
            components = state.components +
                PlacedComponent("X", ComponentType.LAMP, 0.1f, 0.1f, "X"))
        assertEquals(
            listOf("P", "S", "A", "R1", "R2", "V1", "V2", "X"),
            LayoutEngine.connectionOrder(withLoose.components, withLoose.wires).map { it.id }
        )
        // 并联分叉成组 DFS：S2 支路不被先回到负极的 R1 抢先，电压表不打断主序
        val multi = SceneFixtures.multiSwitch()
        val withVoltmeter = multi.copy(
            components = multi.components +
                PlacedComponent("V1", ComponentType.VOLTMETER, 0.5f, 0.5f, "V1"),
            wires = multi.wires + listOf(
                WireLink("wv1", "R1", true, "V1", true),
                WireLink("wv2", "R1", false, "V1", false)
            )
        )
        assertEquals(
            listOf("P", "S1", "R1", "S2", "R2", "V1"),
            LayoutEngine.connectionOrder(withVoltmeter.components, withVoltmeter.wires)
                .map { it.id }
        )
    }

    @Test fun rectangularLoopRecognizedVoltmeterCase() {
        val state = recognizedSeriesWithTwoVoltmeters()
        val placements = LayoutEngine.arrangeRectangularLoop(
            state.components, state.wires, viewport, config)
        assertEquals(state.components.size, placements.size)
        // 全部在视口内、吸附网格、零相交且最小净距达标
        val rects = placements.values.map { it.rect }
        for (p in placements.values) {
            assertTrue(viewport.contains(p.rect))
            // 电压表支路内侧轴不吸附网格（保正对面净距精确，V11），其余吸附
            if (p.componentId !in setOf("V1", "V2")) {
                assertEquals(0f, p.center.x % config.gridStepDp, 0.001f)
                assertEquals(0f, p.center.y % config.gridStepDp, 0.001f)
            }
        }
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertTrue(!rects[i].inflated(config.minComponentGapDp / 2f)
                .intersects(rects[j].inflated(config.minComponentGapDp / 2f)))
        }
        // 主回路沿矩形边按主序排布：电源左中竖直、S/A 上边自左向右、
        // R1 右边竖直、R2 下边
        val power = placements.getValue("P")
        assertEquals(ComponentOrientation.VERTICAL, power.orientation)
        assertTrue(power.center.x < viewport.center.x)
        assertEquals(viewport.center.y, power.center.y, config.gridStepDp)
        val s = placements.getValue("S"); val a = placements.getValue("A")
        assertTrue(s.center.y < viewport.center.y && a.center.y < viewport.center.y)
        assertTrue(s.center.x < a.center.x)
        val r1 = placements.getValue("R1"); val r2 = placements.getValue("R2")
        assertEquals(ComponentOrientation.VERTICAL, r1.orientation)
        assertTrue(r1.center.x > viewport.center.x)
        assertTrue(r2.center.y > viewport.center.y)
        // V1 在 R1 内侧（左侧）正对面相邻：同朝向、同高、净距恰为最小净距量级
        val v1 = placements.getValue("V1")
        assertEquals(r1.orientation, v1.orientation)
        assertTrue(v1.center.x < r1.center.x)
        assertTrue(abs(v1.center.y - r1.center.y) <= config.gridStepDp)
        assertTrue(r1.rect.left - v1.rect.right >= 0f)
        assertTrue(r1.rect.left - v1.rect.right <= config.minComponentGapDp + 1f)
        // V2 在 R2 内侧（正上方）正对面相邻：同朝向、同列
        val v2 = placements.getValue("V2")
        assertEquals(r2.orientation, v2.orientation)
        assertTrue(v2.center.y < r2.center.y)
        assertTrue(abs(v2.center.x - r2.center.x) <= config.gridStepDp)
        assertTrue(r2.rect.top - v2.rect.bottom >= 0f)
        assertTrue(r2.rect.top - v2.rect.bottom <= config.minComponentGapDp + 1f)
        // 小视口挤不下时 resolve 螺旋消解，仍保全部零相交、不丢失
        val small = LayoutEngine.arrangeRectangularLoop(
            state.components, state.wires, SceneRect(0f, 0f, 240f, 320f), config)
        assertEquals(state.components.size, small.size)
        val smallRects = small.values.map { it.rect }
        for (i in smallRects.indices) for (j in i + 1 until smallRects.size) {
            assertTrue(!smallRects[i].intersects(smallRects[j]))
        }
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
