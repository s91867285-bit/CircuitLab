package com.circuitlab.app.ui.lab

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.circuit.scene.SceneLayoutMode
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** V15：AI 指令解析/校验/执行（纯逻辑，不发真实请求）。 */
class AiCircuitCommandsTest {

    private fun demoEditor(): EditorState {
        val components = listOf(
            PlacedComponent(
                "c1", ComponentType.POWER_SOURCE, 0.15f, 0.5f,
                label = "电源", voltage = 6.0
            ),
            PlacedComponent(
                "c2", ComponentType.SWITCH, 0.4f, 0.2f,
                label = "S1", closed = true
            ),
            PlacedComponent(
                "c3", ComponentType.RESISTOR, 0.65f, 0.2f,
                label = "R1", resistance = 10.0
            ),
            PlacedComponent(
                "c4", ComponentType.RHEOSTAT, 0.5f, 0.85f,
                label = "RP1", sliderPosition = 0.5, maxResistance = 20.0
            )
        )
        val wires = listOf(
            WireLink.of("w1", "c1", 0, "c2", 0),
            WireLink.of("w2", "c2", 1, "c3", 0),
            WireLink.of("w3", "c3", 1, "c4", 1),
            WireLink.of("w4", "c4", 0, "c1", 1)
        )
        return EditorState(components, wires)
    }

    private fun parseAndRun(
        editor: EditorState,
        response: String,
        confirmed: Boolean = false
    ): AiCommandExecution {
        val parsed = parseAiCommands(response)
        assertNull(parsed.parseError)
        return executeAiCommands(editor, parsed.commands, confirmed)
    }

    @Test
    fun parseSeparatesAnswerAndCommands() {
        val parsed = parseAiCommands(
            "好的，把 R1 改大。\n```circuit-commands\n" +
                "{\"commands\":[{\"op\":\"set_param\",\"target\":\"R1\"," +
                "\"param\":\"resistance\",\"value\":20}]}\n```"
        )
        assertEquals("好的，把 R1 改大。", parsed.answer)
        assertEquals(1, parsed.commands.size)
        assertEquals("set_param", parsed.commands[0].op)
        assertFalse(parsed.answer.contains("circuit-commands"))
    }

    @Test
    fun parseWithoutBlockKeepsAnswer() {
        val parsed = parseAiCommands("串联，因为电流只有一条路径。")
        assertEquals("串联，因为电流只有一条路径。", parsed.answer)
        assertTrue(parsed.commands.isEmpty())
        assertNull(parsed.parseError)
    }

    @Test
    fun parseMalformedBlockExecutesNothing() {
        val parsed = parseAiCommands(
            "好的。\n```circuit-commands\n{not json}\n```"
        )
        assertNotNull(parsed.parseError)
        assertTrue(parsed.commands.isEmpty())
    }

    @Test
    fun setParamSwitchAndSlider() {
        val result = parseAndRun(
            demoEditor(),
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"set_param\",\"target\":\"电源\",\"param\":\"voltage\",\"value\":3}," +
                "{\"op\":\"set_switch\",\"target\":\"S1\",\"closed\":false}," +
                "{\"op\":\"move_slider\",\"percent\":0}" +
                "]}\n```"
        )
        assertEquals(3, result.applied.size)
        assertTrue(result.rejected.isEmpty())
        val byLabel = result.editor.components.associateBy { it.label }
        assertEquals(3.0, byLabel.getValue("电源").voltage, 0.001)
        assertFalse(byLabel.getValue("S1").closed)
        assertEquals(0.0, byLabel.getValue("RP1").sliderPosition, 0.001)
    }

    @Test
    fun addComponentThenConnectInSameBatch() {
        val result = parseAndRun(
            demoEditor(),
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"add_component\",\"type\":\"LAMP\",\"label\":\"L1\"," +
                "\"ratedVoltage\":6,\"ratedPower\":3}," +
                "{\"op\":\"connect\",\"from\":\"R1.B\",\"to\":\"L1.A\"}" +
                "]}\n```"
        )
        assertEquals(2, result.applied.size)
        val lamp = result.editor.components.first { it.label == "L1" }
        assertEquals(12.0, lamp.resistance, 0.001)
        assertTrue(
            result.editor.wires.any {
                it.fromComponent == "c3" && it.toComponent == lamp.id
            }
        )
    }

    @Test
    fun invalidCommandsRejectedValidStillApply() {
        val result = parseAndRun(
            demoEditor(),
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"set_param\",\"target\":\"R9\",\"param\":\"resistance\",\"value\":20}," +
                "{\"op\":\"set_param\",\"target\":\"R1\",\"param\":\"resistance\",\"value\":999999}," +
                "{\"op\":\"set_param\",\"target\":\"R1\",\"param\":\"resistance\",\"value\":20}," +
                "{\"op\":\"fly_to_moon\"}" +
                "]}\n```"
        )
        assertEquals(1, result.applied.size)
        assertEquals(3, result.rejected.size)
        assertEquals(
            20.0,
            result.editor.components.first { it.label == "R1" }.resistance,
            0.001
        )
    }

    @Test
    fun duplicateWireAndSelfConnectRejected() {
        val result = parseAndRun(
            demoEditor(),
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"connect\",\"from\":\"电源.A\",\"to\":\"S1.A\"}," +
                "{\"op\":\"connect\",\"from\":\"R1.A\",\"to\":\"R1.A\"}" +
                "]}\n```"
        )
        assertTrue(result.applied.isEmpty())
        assertEquals(2, result.rejected.size)
        assertEquals(4, result.editor.wires.size)
    }

    @Test
    fun disconnectPairAndWholeComponent() {
        val pair = parseAndRun(
            demoEditor(),
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"disconnect\",\"from\":\"R1.B\",\"to\":\"RP1.B\"}]}\n```"
        )
        assertEquals(3, pair.editor.wires.size)
        val whole = parseAndRun(
            demoEditor(),
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"disconnect\",\"target\":\"R1\"}]}\n```"
        )
        assertEquals(2, whole.editor.wires.size)
    }

    @Test
    fun removeAndClearNeedConfirmation() {
        val editor = demoEditor()
        val pending = parseAndRun(
            editor,
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"remove_component\",\"target\":\"R1\"}]}\n```"
        )
        assertTrue(pending.needsConfirmation)
        assertEquals(editor, pending.editor)
        val confirmed = parseAndRun(
            editor,
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"remove_component\",\"target\":\"R1\"}]}\n```",
            confirmed = true
        )
        assertFalse(confirmed.needsConfirmation)
        assertTrue(confirmed.editor.components.none { it.label == "R1" })
        // 删除元件同时删其导线
        assertEquals(2, confirmed.editor.wires.size)

        val clearPending = parseAndRun(
            editor,
            "```circuit-commands\n{\"commands\":[{\"op\":\"clear\"}]}\n```"
        )
        assertTrue(clearPending.needsConfirmation)
        assertEquals(editor, clearPending.editor)
        val cleared = parseAndRun(
            editor,
            "```circuit-commands\n{\"commands\":[{\"op\":\"clear\"}]}\n```",
            confirmed = true
        )
        assertTrue(cleared.editor.components.isEmpty())
        assertTrue(cleared.editor.wires.isEmpty())
    }

    @Test
    fun layoutAndUndoEffects() {
        val layout = parseAndRun(
            demoEditor(),
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"layout\",\"form\":\"横排\"}]}\n```"
        )
        assertEquals(SceneLayoutMode.HORIZONTAL_ROWS, layout.layoutForm)
        val undo = parseAndRun(
            demoEditor(),
            "```circuit-commands\n{\"commands\":[{\"op\":\"undo\"}]}\n```"
        )
        assertTrue(undo.undoRequested)
        val mixed = parseAndRun(
            demoEditor(),
            "```circuit-commands\n{\"commands\":[{\"op\":\"undo\"}," +
                "{\"op\":\"clear\"}]}\n```",
            confirmed = true
        )
        assertFalse(mixed.undoRequested)
        assertEquals(1, mixed.rejected.size)
    }

    @Test
    fun ambiguousTypeTargetRejected() {
        val editor = demoEditor().let { state ->
            state.copy(
                components = state.components + PlacedComponent(
                    "c9", ComponentType.RESISTOR, 0.8f, 0.8f,
                    label = "R2", resistance = 5.0
                )
            )
        }
        val result = parseAndRun(
            editor,
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"set_param\",\"target\":\"电阻\",\"param\":\"resistance\",\"value\":20}" +
                "]}\n```"
        )
        assertTrue(result.applied.isEmpty())
        assertTrue(result.rejected[0].contains("R1"))
    }

    @Test
    fun operationIntentDetection() {
        assertTrue(labAiWantsOperation("把电源电压改成3V"))
        assertTrue(labAiWantsOperation("撤销上一步"))
        assertFalse(labAiWantsOperation("这个电路是串联还是并联？"))
    }

    @Test
    fun connectBySideNamesAndDescriptionsUseSideNames() {
        val result = parseAndRun(
            demoEditor(),
            "```circuit-commands\n{\"commands\":[" +
                "{\"op\":\"disconnect\",\"from\":\"R1右端\",\"to\":\"RP1右端\"}]}\n```"
        )
        assertEquals(3, result.editor.wires.size)
        assertTrue(result.applied[0].contains("R1右端"))
        assertFalse(result.applied[0].contains(".B"))
    }
}
