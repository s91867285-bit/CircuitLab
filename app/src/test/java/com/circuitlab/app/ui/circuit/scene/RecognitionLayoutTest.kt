package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V11 识别重建布局离线回归（袁总截图案例）：
 * 原图 R1 左上、R2 右上、S1/R3 中排、S2 中右、电源左下、S 下、A 右。
 * 按原图归一化坐标布局后必须：零重叠（含最小净距）、相对位置与原图
 * 一致、包围盒铺满可用区、标签全部放得下且在视口内。
 */
class RecognitionLayoutTest {

    private val viewport = SceneRect(0f, 0f, 360f, 460f)
    private val config = SceneConfig()

    private fun placed(
        id: String, type: ComponentType, x: Float, y: Float,
        vertical: Boolean = false
    ) = PlacedComponent(
        id = id, type = type, x = x, y = y, label = id, vertical = vertical
    )

    /** 截图案例：坐标为原图相对位置，导线按节点链式连接。 */
    private fun caseState(): EditorState {
        val comps = listOf(
            placed("P", ComponentType.POWER_SOURCE, 0.25f, 0.82f),
            placed("S", ComponentType.SWITCH, 0.62f, 0.82f),
            placed("A", ComponentType.AMMETER, 0.86f, 0.55f, vertical = true),
            placed("R1", ComponentType.RESISTOR, 0.30f, 0.16f),
            placed("R2", ComponentType.RESISTOR, 0.68f, 0.16f),
            placed("S1", ComponentType.SWITCH, 0.20f, 0.48f),
            placed("R3", ComponentType.RESISTOR, 0.42f, 0.48f),
            placed("S2", ComponentType.SWITCH, 0.66f, 0.48f)
        )
        // 节点：n1=P.A/S1.A/R1.A，n2=R1.B/R3.B/R2.A/S2.A，
        // n3=R2.B/S2.B/A.A，n4=A.B/S.B，n5=S.A/P.B，n6=S1.B/R3.A
        fun w(id: String, f: String, fa: Boolean, t: String, ta: Boolean) =
            WireLink(id, f, fa, t, ta)
        val wires = listOf(
            w("w1", "P", true, "S1", true), w("w2", "P", true, "R1", true),
            w("w3", "R1", false, "R3", false), w("w4", "R1", false, "R2", true),
            w("w5", "R1", false, "S2", true),
            w("w6", "R2", false, "S2", false), w("w7", "R2", false, "A", true),
            w("w8", "A", false, "S", false),
            w("w9", "S", true, "P", false),
            w("w10", "S1", false, "R3", true)
        )
        return EditorState(comps, wires)
    }

    @Test fun imagePositionsKeepOriginalRelativeLayout() {
        val state = caseState()
        val placements = LayoutEngine.layoutFromImagePositions(
            state.components, viewport, config
        )
        assertEquals(8, placements.size)
        fun c(id: String) = placements.getValue(id).center
        // 左右次序与原图一致
        assertTrue(c("R1").x < c("R2").x)
        assertTrue(c("S1").x < c("R3").x && c("R3").x < c("S2").x)
        assertTrue(c("S2").x < c("A").x)
        assertTrue(c("P").x < c("S").x)
        // 上下次序：上排 R1/R2 < 中排 S1/R3/S2 < 下排电源/S
        assertTrue(c("R1").y < c("S1").y && c("R2").y < c("S2").y)
        assertTrue(c("S1").y < c("P").y && c("R3").y < c("S").y)
        // 同行接近：R1/R2 同高、S1/R3/S2 同高（防重叠微调容差内）
        assertTrue(kotlin.math.abs(c("R1").y - c("R2").y) <= 36f)
        assertTrue(kotlin.math.abs(c("S1").y - c("S2").y) <= 36f)
        // 朝向按原图：A 竖直，其余横向
        assertEquals(
            ComponentOrientation.VERTICAL,
            placements.getValue("A").orientation
        )
        assertEquals(
            ComponentOrientation.HORIZONTAL,
            placements.getValue("R1").orientation
        )
        // 零重叠 + 净距（8 元件自适应 20dp）+ 全在视口内
        val rects = placements.values.map { it.rect }
        for (p in placements.values) assertTrue(viewport.contains(p.rect))
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertTrue(
                !rects[i].inflated(10f)
                    .intersects(rects[j].inflated(10f))
            )
        }
        // 包围盒铺满可用区（不再挤中央一小团）
        var bounds = rects.first()
        for (r in rects) bounds = bounds.union(r)
        assertTrue(
            "width utilization ${bounds.width / viewport.width}",
            bounds.width / viewport.width > 0.80f
        )
        assertTrue(
            "height utilization ${bounds.height / viewport.height}",
            bounds.height / viewport.height > 0.72f
        )
    }

    @Test fun sceneLabelsAllPlacedInsideViewport() {
        val state = caseState()
        val scene = CircuitSceneBuilder.build(
            state = state,
            viewport = viewport,
            layoutMode = SceneLayoutMode.IMAGE_POSITIONS,
            labelTexts = state.components.associate { it.id to it.label }
        )
        // 标号标签常驻：全部放得下、不省略、在视口内、互不重叠
        assertTrue(
            "unplaced=${scene.unplacedLabelIds}",
            scene.unplacedLabelIds.isEmpty()
        )
        assertEquals(8, scene.labels.size)
        for (l in scene.labels) assertTrue(viewport.contains(l.rect))
        val rects = scene.labels.map { it.rect }
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertTrue(!rects[i].intersects(rects[j]))
        }
        // 导线正交
        for (wire in scene.wires) {
            for (k in 0 until wire.points.size - 1) {
                val a = wire.points[k]; val b = wire.points[k + 1]
                assertTrue(a.x == b.x || a.y == b.y)
            }
        }
    }

    @Test fun clusteredImagePositionsSpreadToFill() {
        // 原图坐标挤在中央小区域（截图/裁剪图常见）：拉伸铺满但次序不变
        val comps = listOf(
            placed("R1", ComponentType.RESISTOR, 0.42f, 0.40f),
            placed("R2", ComponentType.RESISTOR, 0.58f, 0.40f),
            placed("P", ComponentType.POWER_SOURCE, 0.42f, 0.60f),
            placed("S", ComponentType.SWITCH, 0.58f, 0.60f)
        )
        val placements = LayoutEngine.layoutFromImagePositions(
            comps, viewport, config
        )
        var bounds = placements.values.first().rect
        for (p in placements.values) bounds = bounds.union(p.rect)
        assertTrue(bounds.width / viewport.width > 0.75f)
        assertTrue(bounds.height / viewport.height > 0.65f)
        assertTrue(
            placements.getValue("R1").center.x <
                placements.getValue("R2").center.x
        )
        assertTrue(
            placements.getValue("R1").center.y <
                placements.getValue("P").center.y
        )
    }
}
