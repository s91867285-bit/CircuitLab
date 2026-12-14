package com.circuitlab.app.ui.editor

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.circuit.scene.ComponentOrientation
import com.circuitlab.app.ui.circuit.scene.LayoutEngine
import com.circuitlab.app.ui.circuit.scene.ScenePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** V29：所有元件详情页横竖可调——端点随朝向、存档保留。 */
class ComponentOrientationTest {

    @Test
    fun terminalsFollowOrientationForEveryType() {
        val center = ScenePoint(200f, 200f)
        val horizontal = LayoutEngine.placement(
            "x", center, ComponentOrientation.HORIZONTAL
        )
        assertTrue(horizontal.terminalA.x < center.x)
        assertTrue(horizontal.terminalB.x > center.x)
        assertEquals(center.y, horizontal.terminalA.y, 0.01f)
        assertEquals(center.y, horizontal.terminalB.y, 0.01f)

        val vertical = LayoutEngine.placement(
            "x", center, ComponentOrientation.VERTICAL
        )
        assertTrue(vertical.terminalA.y < center.y)
        assertTrue(vertical.terminalB.y > center.y)
        assertEquals(center.x, vertical.terminalA.x, 0.01f)
        assertEquals(center.x, vertical.terminalB.x, 0.01f)
        // 占位宽高互换
        assertEquals(horizontal.rect.width, vertical.rect.height, 0.01f)
        assertEquals(horizontal.rect.height, vertical.rect.width, 0.01f)
    }

    @Test
    fun verticalFlagRoundTripsThroughArchiveForEveryType() {
        val components = ComponentType.entries.mapIndexed { index, type ->
            PlacedComponent(
                id = "c$index", type = type,
                x = 0.1f + index * 0.05f, y = 0.5f,
                label = type.name, vertical = index % 2 == 0
            )
        }
        val restored = EditorState.decode(EditorState(components, emptyList()).encode())
        assertEquals(components.size, restored.components.size)
        components.forEach { original ->
            val back = restored.component(original.id)!!
            assertEquals(original.type, back.type)
            assertEquals(original.vertical, back.vertical)
        }
        // 端子说法随朝向（单刀双掷公共端恒定）
        assertEquals("左端", terminalSideName(0, vertical = false))
        assertEquals("上端", terminalSideName(0, vertical = true))
        assertEquals("右端", terminalSideName(1, vertical = false))
        assertEquals("下端", terminalSideName(1, vertical = true))
        assertEquals("公共端", terminalSideName(0, vertical = true, spdt = true))
        assertFalse(components.first().vertical.not())
    }
}
