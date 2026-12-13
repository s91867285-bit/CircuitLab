package com.circuitlab.app.ui.circuit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/** 精修 P2 / L08–L10：视觉状态词表、灯泡亮度、滑片钳位与气泡。 */
class VisualStateTest {

    @Test
    fun terminalVocabulary() {
        // 空闲 = 空心环（不再橙色警告化）
        assertEquals(
            TerminalVisual.IDLE_HOLLOW,
            terminalVisual(connected = false, energized = false, pending = false)
        )
        // 已连接但无电流 = 灰蓝实心；有电流 = 青绿实心
        assertEquals(
            TerminalVisual.CONNECTED_NO_CURRENT,
            terminalVisual(connected = true, energized = false, pending = false)
        )
        assertEquals(
            TerminalVisual.CONNECTED_ENERGIZED,
            terminalVisual(connected = true, energized = true, pending = false)
        )
        // 待连优先级最高；可吸附目标次之
        assertEquals(
            TerminalVisual.PENDING_PULSE,
            terminalVisual(connected = true, energized = true, pending = true, snapTarget = true)
        )
        assertEquals(
            TerminalVisual.SNAP_TARGET,
            terminalVisual(connected = false, energized = false, pending = false, snapTarget = true)
        )
    }

    @Test
    fun vocabConstantsMatchSpec() {
        assertEquals(2f, VisualVocab.SELECTED_STROKE_DP, 0f)
        assertEquals(8f, VisualVocab.SELECTED_CORNER_DP, 0f)
        assertTrue(VisualVocab.RHEOSTAT_ARROW_DP >= 16f)
        assertEquals(44f, VisualVocab.RHEOSTAT_HIT_DIAMETER_DP, 0f)
        assertTrue(VisualVocab.SNAP_TERMINAL_SCALE > 1f)
        assertTrue(LEGEND_ENTRIES.size >= 8)
        assertTrue(LEGEND_ENTRIES.all { it.title.isNotBlank() && it.description.isNotBlank() })
    }

    @Test
    fun lampBrightnessIsSqrtOfPowerRatio() {
        val quarter = lampVisual(power = 0.75, ratedPower = 3.0)
        assertEquals(0.25f.pow(0.72f), quarter.brightness, 1e-6f)
        assertFalse(quarter.overRated)

        val full = lampVisual(power = 3.0, ratedPower = 3.0)
        assertEquals(1f, full.brightness, 1e-6f)
        assertFalse(full.overRated)

        val over = lampVisual(power = 4.5, ratedPower = 3.0)
        assertEquals(1f, over.brightness, 1e-6f) // 亮度钳 1，颜色转警告
        assertTrue(over.overRated)

        val off = lampVisual(power = null, ratedPower = 3.0)
        assertEquals(0f, off.brightness, 0f)
        assertFalse(off.overRated)
    }

    @Test
    fun sliderPositionClampedToUnitRange() {
        assertEquals(0.0, clampSliderPosition(-0.5), 0.0)
        assertEquals(1.0, clampSliderPosition(1.5), 0.0)
        assertEquals(0.5, clampSliderPosition(Double.NaN), 0.0)
        assertEquals(0.25f, clampSliderPosition(0.25f), 0f)
        assertEquals(0.5f, clampSliderPosition(Float.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun rheostatBubbleText() {
        assertEquals("接入 10.0\u00A0Ω", rheostatBubbleText(20.0, 0.5))
        assertEquals("接入 0.0\u00A0Ω", rheostatBubbleText(20.0, 0.0))
        assertEquals("接入 20.0\u00A0Ω", rheostatBubbleText(20.0, 2.0)) // 钳 1
        assertEquals("接入 0.0\u00A0Ω", rheostatBubbleText(Double.NaN, 0.5))
    }
}
