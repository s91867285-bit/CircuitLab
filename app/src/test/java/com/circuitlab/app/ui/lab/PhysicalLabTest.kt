package com.circuitlab.app.ui.lab

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.circuitlab.app.domain.model.ComponentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 实物模式纯几何：接线柱位置、指针角度、滑片换算、导线弧线。 */
class PhysicalLabTest {

    @Test
    fun `横放接线柱左端在左右端在右`() {
        val body = physicalBodySize(ComponentType.RESISTOR, 44f)
        val left = physicalTerminalOffset(ComponentType.RESISTOR, 0, false, body)
        val right = physicalTerminalOffset(ComponentType.RESISTOR, 1, false, body)
        assertTrue(left.x < 0f)
        assertTrue(right.x > 0f)
        assertEquals(0f, left.y, 0.001f)
        assertEquals(0f, right.y, 0.001f)
    }

    @Test
    fun `竖放左端转上端右端转下端`() {
        val body = physicalBodySize(ComponentType.POWER_SOURCE, 44f)
        val top = physicalTerminalOffset(ComponentType.POWER_SOURCE, 0, true, body)
        val bottom = physicalTerminalOffset(ComponentType.POWER_SOURCE, 1, true, body)
        assertTrue(top.y < 0f)
        assertTrue(bottom.y > 0f)
    }

    @Test
    fun `双掷开关三端公共端在左两触点右上右下`() {
        val body = physicalBodySize(ComponentType.SPDT_SWITCH, 44f)
        val common = physicalTerminalOffset(ComponentType.SPDT_SWITCH, 0, false, body)
        val upper = physicalTerminalOffset(ComponentType.SPDT_SWITCH, 1, false, body)
        val lower = physicalTerminalOffset(ComponentType.SPDT_SWITCH, 2, false, body)
        assertTrue(common.x < 0f)
        assertTrue(upper.x > 0f && upper.y < 0f)
        assertTrue(lower.x > 0f && lower.y > 0f)
    }

    @Test
    fun `电表接线柱在下方`() {
        val body = physicalBodySize(ComponentType.AMMETER, 44f)
        val a = physicalTerminalOffset(ComponentType.AMMETER, 0, false, body)
        val b = physicalTerminalOffset(ComponentType.AMMETER, 1, false, body)
        assertTrue(a.y > 0f && b.y > 0f)
        assertTrue(a.x < b.x)
    }

    @Test
    fun `指针角度零读数在左满量程在右`() {
        assertEquals(-50f, meterNeedleDegrees(0.0, 3.0), 0.01f)
        assertEquals(0f, meterNeedleDegrees(1.5, 3.0), 0.01f)
        assertEquals(50f, meterNeedleDegrees(3.0, 3.0), 0.01f)
        // 超量程钳制不飞出表盘
        assertTrue(meterNeedleDegrees(9.0, 3.0) <= 58f)
        assertEquals(-50f, meterNeedleDegrees(Double.NaN, 3.0), 0.01f)
    }

    @Test
    fun `滑片位置由落点换算并钳制`() {
        val body = physicalBodySize(ComponentType.RHEOSTAT, 44f)
        val center = Offset(200f, 200f)
        assertEquals(
            0.5,
            rheostatPositionFromPoint(center, center, false, body),
            0.001
        )
        assertEquals(
            0.0,
            rheostatPositionFromPoint(
                Offset(center.x - body.width, center.y), center, false, body
            ),
            0.001
        )
        assertEquals(
            1.0,
            rheostatPositionFromPoint(
                Offset(center.x + body.width, center.y), center, false, body
            ),
            0.001
        )
        // 竖放按纵向
        assertTrue(
            rheostatPositionFromPoint(
                Offset(center.x, center.y + body.height / 2f),
                center, true, body
            ) > 0.9
        )
    }

    @Test
    fun `导线弧线端点准确中点下垂`() {
        val from = Offset(0f, 0f)
        val to = Offset(200f, 0f)
        assertEquals(from, wireCurvePoint(from, to, 0f))
        assertEquals(to, wireCurvePoint(from, to, 1f))
        val mid = wireCurvePoint(from, to, 0.5f)
        assertEquals(100f, mid.x, 0.01f)
        assertTrue(mid.y > 0f)
    }

    @Test
    fun `器材库条目齐全`() {
        val titles = PhysicalItem.entries.map { it.title }
        for (expected in listOf(
            "干电池", "电池组", "开关", "双掷开关", "灯泡", "滑动变阻器",
            "定值电阻", "电流表", "电压表", "小电机", "电铃", "LED", "导线"
        )) {
            assertTrue(expected in titles)
        }
        assertTrue(PhysicalItem.DRY_CELL.dryCell)
    }
}
