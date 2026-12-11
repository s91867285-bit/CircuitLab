package com.circuitlab.app.ui.circuit.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 标签放置：8 候选、零重叠硬约束、视口裁剪、引线、12sp 固定字号与缩放换算。 */
class LabelPlacerTest {
    private val viewport = SceneFixtures.VIEWPORT
    private val config = SceneConfig()

    private fun anchorAt(x: Float, y: Float) =
        SceneRect.fromCenter(ScenePoint(x, y), config.componentSize)

    private fun request(id: String, anchor: SceneRect, text: String = "R1 10Ω") =
        LabelRequest(id, text, LabelPlacer.estimateSize(text), anchor)

    @Test fun prefersNorthWhenFree() {
        val anchor = anchorAt(192f, 288f)
        val result = LabelPlacer.place(
            listOf(request("R1", anchor)), listOf(anchor), emptyList(), viewport, config)
        assertEquals(1, result.labels.size)
        assertTrue(result.unplacedComponentIds.isEmpty())
        val label = result.labels[0]
        // 8 候选偏好序第一位是正北
        assertTrue(label.rect.bottom <= anchor.top)
        assertEquals(anchor.center.x, label.rect.center.x, 0.01f)
        assertNull("近处标签不需要引线", label.leaderStart)
        assertEquals(12f, label.fontSizeSp, 0.001f)
    }

    @Test fun viewportClippingAtCorner() {
        // 锚点贴左上角：北/西候选出界，必须改选视口内的候选
        val anchor = anchorAt(48f, 36f)
        val result = LabelPlacer.place(
            listOf(request("R1", anchor)), listOf(anchor), emptyList(), viewport, config)
        assertEquals(1, result.labels.size)
        assertTrue(viewport.contains(result.labels[0].rect))
        assertTrue(!result.labels[0].rect.intersects(anchor))
    }

    @Test fun zeroOverlapWithWiresAndLabels() {
        // 锚点四周布满导线与另一个标签：结果仍须零重叠
        val anchorA = anchorAt(120f, 192f)
        val anchorB = anchorAt(264f, 192f)
        val wires = listOf(
            listOf(ScenePoint(48f, 144f), ScenePoint(336f, 144f)),
            listOf(ScenePoint(48f, 240f), ScenePoint(336f, 240f)),
            listOf(ScenePoint(192f, 96f), ScenePoint(192f, 288f))
        )
        val result = LabelPlacer.place(
            listOf(request("A", anchorA), request("B", anchorB, "R2 20Ω")),
            listOf(anchorA, anchorB), wires, viewport, config)
        assertEquals(2, result.labels.size)
        for (label in result.labels) {
            assertTrue(viewport.contains(label.rect))
            assertTrue(!label.rect.intersects(anchorA))
            assertTrue(!label.rect.intersects(anchorB))
            for (line in wires) {
                assertTrue(!segmentIntersectsRectInterior(line[0], line[1], label.rect))
            }
        }
        assertTrue(!result.labels[0].rect.intersects(result.labels[1].rect))
    }

    @Test fun leaderLineWhenPushedFar() {
        // 锚点近旁 8 方向全被障碍矩形堵死：标签被推远并带引线指回锚点
        val anchor = anchorAt(192f, 288f)
        val blockers = ArrayList<SceneRect>()
        for (dx in -1..1) for (dy in -1..1) {
            if (dx == 0 && dy == 0) continue
            blockers += SceneRect.fromCenter(
                ScenePoint(anchor.center.x + dx * 84f, anchor.center.y + dy * 60f),
                SceneSize(72f, 48f))
        }
        val result = LabelPlacer.place(
            listOf(request("R1", anchor)), listOf(anchor) + blockers,
            emptyList(), viewport, config)
        assertEquals(1, result.labels.size)
        val label = result.labels[0]
        assertTrue(viewport.contains(label.rect))
        assertTrue(!label.rect.intersects(anchor))
        for (b in blockers) assertTrue(!label.rect.intersects(b))
        assertNotNull("被推远的标签应带引线", label.leaderStart)
        assertNotNull(label.leaderEnd)
    }

    @Test fun unplacedRatherThanOverlap() {
        // 视口被障碍铺满：宁可省略标签也不重叠/出界
        val tiny = SceneRect(0f, 0f, 96f, 96f)
        val anchor = SceneRect.fromCenter(ScenePoint(48f, 48f), SceneSize(72f, 48f))
        val result = LabelPlacer.place(
            listOf(request("R1", anchor)), listOf(anchor), emptyList(), tiny, config)
        assertTrue(result.labels.isEmpty())
        assertEquals(listOf("R1"), result.unplacedComponentIds)
    }

    @Test fun fontSizeScaleCompensation() {
        assertEquals(12f, LabelPlacer.FONT_SIZE_SP, 0.001f)
        assertEquals(12f, LabelPlacer.fontSizeSpForScale(1f), 0.001f)
        assertEquals(6f, LabelPlacer.fontSizeSpForScale(2f), 0.001f)
        assertEquals(24f, LabelPlacer.fontSizeSpForScale(0.5f), 0.001f)
        assertEquals(12f, LabelPlacer.fontSizeSpForScale(0f), 0.001f)
        assertEquals(12f, LabelPlacer.fontSizeSpForScale(Float.NaN), 0.001f)
    }

    @Test fun estimateSizeGrowsWithText() {
        val short = LabelPlacer.estimateSize("R1")
        val long = LabelPlacer.estimateSize("滑动变阻器 20Ω")
        assertTrue(long.width > short.width)
        assertEquals(12f * 1.67f, short.height, 0.01f)
        assertTrue(short.width >= 24f)
    }
}
