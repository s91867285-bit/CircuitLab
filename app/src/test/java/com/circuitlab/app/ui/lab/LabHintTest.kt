package com.circuitlab.app.ui.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 精修 P2 / L09：顶部单行提示的长度、有效期与过期判定。 */
class LabHintTest {

    @Test
    fun hintTextIsSingleLineAndCappedAt24Chars() {
        val hint = makeLabHint("已选中电源，下面改数值；\n拖端子连线，拖滑片调电阻，继续写很长很长")
        assertTrue(hint.text.length <= LAB_HINT_MAX_CHARS)
        assertFalse(hint.text.contains("\n"))
        assertEquals("连线中：拖一个端子（接线点）", makeLabHint("连线中：拖一个端子（接线点）").text)
        assertEquals(3000L, LAB_HINT_DISPLAY_MS)
    }

    @Test
    fun selectionHintExpiresWhenSelectionCleared() {
        val hint = makeLabHint("已选中 电源", LabHintScope.SELECTION, ownerId = "c1")
        assertFalse(isLabHintStale(hint, "c1", null, false, false, null))
        // 选中被清除（点空白/删除/撤销）后不得再显示「已选中电源」
        assertTrue(isLabHintStale(hint, null, null, false, false, null))
        assertTrue(isLabHintStale(hint, "c2", null, false, false, null))
    }

    @Test
    fun wireSelectionHintExpiresWhenWireDeselected() {
        val hint = makeLabHint("已选中导线 电源—S1", LabHintScope.WIRE_SELECTION, ownerId = "w1")
        assertFalse(isLabHintStale(hint, null, "w1", false, false, null))
        assertTrue(isLabHintStale(hint, null, null, false, false, null))
    }

    @Test
    fun modeHintsPersistOnlyWhileModeActive() {
        val wiring = makeLabHint("连线中：拖一个端子（接线点）", LabHintScope.WIRING)
        assertTrue(wiring.persistent)
        assertFalse(isLabHintStale(wiring, null, null, false, true, null))
        assertTrue(isLabHintStale(wiring, null, null, false, false, null))

        val placing = makeLabHint("放置电源：点画布", LabHintScope.PLACING)
        assertTrue(placing.persistent)
        assertFalse(isLabHintStale(placing, null, null, true, false, null))
        assertTrue(isLabHintStale(placing, null, null, false, false, null))
    }

    @Test
    fun pendingHintBoundToTerminal() {
        val owner = pendingHintOwner("c1", isA = true)
        val hint = makeLabHint("待连 电源.A：点另一端子", LabHintScope.PENDING, owner)
        assertTrue(hint.persistent)
        assertFalse(isLabHintStale(hint, null, null, false, false, owner))
        assertTrue(isLabHintStale(hint, null, null, false, false, null))
        assertTrue(
            isLabHintStale(hint, null, null, false, false, pendingHintOwner("c1", false))
        )
    }

    @Test
    fun warningHintExpiresWhenFaultClears() {
        val hint = makeLabHint("⚠ 短路：断开开关或删导线", LabHintScope.WARNING)
        assertTrue(hint.persistent)
        assertTrue(hint.text.length <= LAB_HINT_MAX_CHARS)
        assertFalse(
            isLabHintStale(hint, null, null, false, false, null, warningActive = true)
        )
        assertTrue(
            isLabHintStale(hint, null, null, false, false, null, warningActive = false)
        )
    }

    @Test
    fun transientHintNotStaleAndNotPersistent() {
        val hint = makeLabHint("已连接 电源.A—S1.A")
        assertFalse(hint.persistent)
        assertFalse(isLabHintStale(hint, null, null, false, false, null))
    }
}
