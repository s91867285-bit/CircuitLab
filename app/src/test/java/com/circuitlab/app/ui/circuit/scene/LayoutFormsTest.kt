package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * V14 排版形式：矩形回路/横排/竖排/紧凑/展开/原图位置。
 * 各形式零重叠、元件集合与连接顺序不变、横排全横向/竖排全竖直、
 * 电压表支路贴被测元件内侧。只改位置/朝向，不改连接关系。
 */
class LayoutFormsTest {
    private val viewport = SceneFixtures.VIEWPORT
    private val config = SceneConfig()

    private val arrangeModes = listOf(
        SceneLayoutMode.RECTANGULAR_LOOP,
        SceneLayoutMode.HORIZONTAL_ROWS,
        SceneLayoutMode.VERTICAL_COLUMNS,
        SceneLayoutMode.COMPACT_LOOP,
        SceneLayoutMode.EXPANDED_LOOP,
        SceneLayoutMode.IMAGE_POSITIONS
    )

    /** 识别案例：P-S-A-R1-R2 串联，V1∥R1、V2∥R2（与 LayoutEngineTest 同构）。 */
    private fun recognizedWithVoltmeters(): EditorState {
        val specs = listOf(
            Triple("P", ComponentType.POWER_SOURCE, "n0" to "n5"),
            Triple("V2", ComponentType.VOLTMETER, "n3" to "n5"),
            Triple("R2", ComponentType.RHEOSTAT, "n3" to "n5"),
            Triple("V1", ComponentType.VOLTMETER, "n2" to "n3"),
            Triple("A", ComponentType.AMMETER, "n1" to "n2"),
            Triple("R1", ComponentType.RESISTOR, "n2" to "n3"),
            Triple("S", ComponentType.SWITCH, "n0" to "n1")
        )
        val components = specs.mapIndexed { i, (id, type, _) ->
            // 给一组互不重叠的「原图」相对坐标，原图位置形式据此铺满
            PlacedComponent(id, type, 0.15f + 0.12f * (i % 4), 0.25f + 0.3f * (i / 4), id)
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

    private fun assertZeroOverlap(
        placements: Map<String, ComponentPlacement>, label: String
    ) {
        val rects = placements.values.map { it.rect }
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertTrue(
                "$label 元件矩形重叠: ${rects[i]} vs ${rects[j]}",
                !rects[i].intersects(rects[j])
            )
        }
    }

    @Test fun allFormsZeroOverlapAndKeepComponentSet() {
        val states = SceneFixtures.sixCircuits().map { it.second } +
            recognizedWithVoltmeters()
        for (state in states) {
            for (mode in arrangeModes) {
                val placements = LayoutEngine.arrange(
                    mode, state.components, state.wires, viewport, config
                )
                assertEquals(
                    "$mode 元件集合不变",
                    state.components.map { it.id }.toSet(), placements.keys
                )
                // 返回顺序恢复为输入顺序
                assertEquals(
                    state.components.map { it.id }, placements.keys.toList()
                )
                assertZeroOverlap(placements, "$mode")
                for (p in placements.values) {
                    assertTrue("$mode ${p.componentId} 应在视口内", viewport.contains(p.rect))
                }
            }
        }
    }

    @Test fun allFormsKeepConnectionOrder() {
        // 连接顺序是拓扑属性，排版形式不得改变它；各形式主序位置
        // 应与连接顺序一致（横排蛇形/竖排蛇形逐个核对，见下两测）。
        val state = recognizedWithVoltmeters()
        val expected = listOf("P", "S", "A", "R1", "R2", "V1", "V2")
        assertEquals(
            expected,
            LayoutEngine.connectionOrder(state.components, state.wires).map { it.id }
        )
        for (mode in arrangeModes) {
            LayoutEngine.arrange(mode, state.components, state.wires, viewport, config)
            assertEquals(
                "$mode 后连接顺序不变", expected,
                LayoutEngine.connectionOrder(state.components, state.wires).map { it.id }
            )
            // 输入元件/导线未被排版改动（连接关系不变）
            assertEquals(7, state.components.size)
        }
    }

    @Test fun horizontalRowsSnakeAllHorizontal() {
        val state = recognizedWithVoltmeters()
        val p = LayoutEngine.arrange(
            SceneLayoutMode.HORIZONTAL_ROWS, state.components, state.wires, viewport, config
        )
        // 主回路全部横向，电压表与被测同朝向（亦横向）
        for (id in listOf("P", "S", "A", "R1", "R2", "V1", "V2")) {
            assertEquals(
                "$id 应横向", ComponentOrientation.HORIZONTAL, p.getValue(id).orientation
            )
        }
        // 上行 P、S、A 自左向右；下行蛇形 R1 在右、R2 在左（连接顺序自右向左）
        val cy = viewport.center.y
        for (id in listOf("P", "S", "A")) {
            assertTrue("$id 在上行", p.getValue(id).center.y < cy)
        }
        for (id in listOf("R1", "R2")) {
            assertTrue("$id 在下行", p.getValue(id).center.y > cy)
        }
        assertTrue(p.getValue("P").center.x < p.getValue("S").center.x)
        assertTrue(p.getValue("S").center.x < p.getValue("A").center.x)
        assertTrue("下行蛇形 R1 在 R2 右侧", p.getValue("R1").center.x > p.getValue("R2").center.x)
        // 电压表贴被测内侧：V1 在 R1 正上方同列，V2 在 R2 正上方同列
        assertTrue(p.getValue("V1").center.y < p.getValue("R1").center.y)
        assertTrue(abs(p.getValue("V1").center.x - p.getValue("R1").center.x) <= config.gridStepDp)
        assertTrue(p.getValue("V2").center.y < p.getValue("R2").center.y)
        assertTrue(abs(p.getValue("V2").center.x - p.getValue("R2").center.x) <= config.gridStepDp)
    }

    @Test fun verticalColumnsSnakeAllVertical() {
        val state = recognizedWithVoltmeters()
        val p = LayoutEngine.arrange(
            SceneLayoutMode.VERTICAL_COLUMNS, state.components, state.wires, viewport, config
        )
        for (id in listOf("P", "S", "A", "R1", "R2", "V1", "V2")) {
            assertEquals(
                "$id 应竖直", ComponentOrientation.VERTICAL, p.getValue(id).orientation
            )
        }
        // 左列 P、S、A 自上而下；右列蛇形 R1 在下、R2 在上（连接顺序自下而上）
        val cx = viewport.center.x
        for (id in listOf("P", "S", "A")) {
            assertTrue("$id 在左列", p.getValue(id).center.x < cx)
        }
        for (id in listOf("R1", "R2")) {
            assertTrue("$id 在右列", p.getValue(id).center.x > cx)
        }
        assertTrue(p.getValue("P").center.y < p.getValue("S").center.y)
        assertTrue(p.getValue("S").center.y < p.getValue("A").center.y)
        assertTrue("右列蛇形 R1 在 R2 下方", p.getValue("R1").center.y > p.getValue("R2").center.y)
        // 电压表贴被测内侧：V1 在 R1 左侧同行，V2 在 R2 左侧同行
        assertTrue(p.getValue("V1").center.x < p.getValue("R1").center.x)
        assertTrue(abs(p.getValue("V1").center.y - p.getValue("R1").center.y) <= config.gridStepDp)
        assertTrue(p.getValue("V2").center.x < p.getValue("R2").center.x)
        assertTrue(abs(p.getValue("V2").center.y - p.getValue("R2").center.y) <= config.gridStepDp)
    }

    @Test fun compactTighterThanRectangularExpandedWider() {
        val state = recognizedWithVoltmeters()
        fun bboxArea(mode: SceneLayoutMode): Float {
            val placements = LayoutEngine.arrange(
                mode, state.components, state.wires, viewport, config
            )
            var bounds: SceneRect? = null
            for (pl in placements.values) {
                bounds = bounds?.union(pl.rect) ?: pl.rect
            }
            return bounds!!.width * bounds.height
        }
        val rect = bboxArea(SceneLayoutMode.RECTANGULAR_LOOP)
        val compact = bboxArea(SceneLayoutMode.COMPACT_LOOP)
        val expanded = bboxArea(SceneLayoutMode.EXPANDED_LOOP)
        assertTrue("紧凑包围盒应小于矩形回路: $compact < $rect", compact < rect)
        assertTrue("展开包围盒应不小于矩形回路: $expanded >= $rect", expanded >= rect)
    }

    @Test fun smallViewportStillZeroOverlap() {
        val state = recognizedWithVoltmeters()
        val small = SceneRect(0f, 0f, 240f, 320f)
        for (mode in arrangeModes) {
            val placements = LayoutEngine.arrange(
                mode, state.components, state.wires, small, config
            )
            assertEquals(state.components.size, placements.size)
            assertZeroOverlap(placements, "$mode 小视口")
        }
    }

    @Test fun singleAndPairForms() {
        val single = listOf(PlacedComponent("P", ComponentType.POWER_SOURCE, 0.1f, 0.1f, "P"))
        for (mode in arrangeModes) {
            val p = LayoutEngine.arrange(mode, single, emptyList(), viewport, config)
            assertEquals(1, p.size)
            assertTrue(viewport.contains(p.getValue("P").rect))
        }
        val pair = SceneFixtures.singleResistor()
        // 横排一对并排横向；竖排一对上下竖直；紧凑比矩形更靠近
        val rows = LayoutEngine.arrange(
            SceneLayoutMode.HORIZONTAL_ROWS, pair.components, pair.wires, viewport, config
        )
        assertEquals(ComponentOrientation.HORIZONTAL, rows.getValue("P").orientation)
        assertTrue(rows.getValue("P").center.x < rows.getValue("R1").center.x)
        assertEquals(rows.getValue("P").center.y, rows.getValue("R1").center.y, 0.001f)
        val cols = LayoutEngine.arrange(
            SceneLayoutMode.VERTICAL_COLUMNS, pair.components, pair.wires, viewport, config
        )
        assertEquals(ComponentOrientation.VERTICAL, cols.getValue("P").orientation)
        assertTrue(cols.getValue("P").center.y < cols.getValue("R1").center.y)
        assertEquals(cols.getValue("P").center.x, cols.getValue("R1").center.x, 0.001f)
        val compact = LayoutEngine.arrange(
            SceneLayoutMode.COMPACT_LOOP, pair.components, pair.wires, viewport, config
        )
        val rect = LayoutEngine.arrange(
            SceneLayoutMode.RECTANGULAR_LOOP, pair.components, pair.wires, viewport, config
        )
        val compactDist = abs(compact.getValue("R1").center.x - compact.getValue("P").center.x)
        val rectDist = abs(rect.getValue("R1").center.x - rect.getValue("P").center.x)
        assertTrue("紧凑一对更靠近: $compactDist < $rectDist", compactDist < rectDist)
    }

    @Test fun builderAcceptsAllForms() {
        // Builder 接入：每种形式构建场景，元件集合不变、零重叠
        val state = recognizedWithVoltmeters()
        for (mode in arrangeModes + SceneLayoutMode.KEEP_POSITIONS) {
            val scene = CircuitSceneBuilder.build(
                state, viewport, null, mode
            )
            assertEquals(
                "$mode 场景元件集合不变",
                state.components.map { it.id }.toSet(),
                scene.components.map { it.id }.toSet()
            )
            // 排版形式零重叠；保留坐标严格落点，用户放哪显示哪，不推开
            if (mode != SceneLayoutMode.KEEP_POSITIONS) {
                val rects = scene.components.map { it.rect }
                for (i in rects.indices) for (j in i + 1 until rects.size) {
                    assertTrue("$mode 场景零重叠", !rects[i].intersects(rects[j]))
                }
            }
            // 导线集合不变（连接关系不变）
            assertEquals(state.wires.map { it.id }.toSet(), scene.wires.map { it.id }.toSet())
        }
    }
}
