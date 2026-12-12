package com.circuitlab.app.ui.lab

import com.circuitlab.app.ai.AIConfig
import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 子任务 H：AI 对话的电路摘要/提示词/配置判定（纯函数，不发真实请求）。 */
class AiChatPanelTest {

    private fun seriesEditor(): EditorState {
        val components = listOf(
            PlacedComponent(
                "c1", ComponentType.POWER_SOURCE, 0.15f, 0.5f,
                label = "电源", voltage = 6.0
            ),
            PlacedComponent(
                "c2", ComponentType.RESISTOR, 0.5f, 0.2f,
                label = "R1", resistance = 10.0
            ),
            PlacedComponent(
                "c3", ComponentType.LAMP, 0.85f, 0.5f,
                label = "L1", resistance = 20.0,
                ratedVoltage = 6.0, ratedPower = 1.8
            )
        )
        val wires = listOf(
            WireLink.of("w1", "c1", 0, "c2", 0),
            WireLink.of("w2", "c2", 1, "c3", 0),
            WireLink.of("w3", "c3", 1, "c1", 1)
        )
        return EditorState(components, wires)
    }

    @Test
    fun summaryContainsComponentsWiresStructureAndReadings() {
        val editor = seriesEditor()
        val circuit = editor.toCircuit()
        val solution = MnaCircuitEngine().solve(circuit)
        val summary = buildCircuitSummary(editor, circuit, solution, "通电")
        assertTrue(summary.contains("电源（电源）：电压 6V"))
        assertTrue(summary.contains("R1（定值电阻）：电阻 10Ω"))
        assertTrue(summary.contains("电源.A—R1.A"))
        assertTrue(summary.contains("串联"))
        // 6V / (10+20)Ω = 0.2A，本地引擎读数必须原样进入摘要
        assertTrue(summary.contains("I=0.2A"))
        assertTrue(summary.contains("引擎读数（本地计算"))
    }

    @Test
    fun summaryHandlesEmptyCircuit() {
        val editor = EditorState()
        val circuit = editor.toCircuit()
        val solution = MnaCircuitEngine().solve(circuit)
        val summary = buildCircuitSummary(editor, circuit, solution, "未连接完整")
        assertTrue(summary.contains("尚无元件"))
    }

    @Test
    fun summarySingleComponentDoesNotCallBuildingStateAFault() {
        // 刚放一个元件：摘要只陈述状态，不称故障、不报未接入
        val editor = EditorState(
            listOf(
                PlacedComponent(
                    "c1", ComponentType.LAMP, 0.5f, 0.5f,
                    label = "L1", resistance = 12.0
                )
            ),
            emptyList()
        )
        val circuit = editor.toCircuit()
        val solution = MnaCircuitEngine().solve(circuit)
        val summary = buildCircuitSummary(editor, circuit, solution, "未通电")
        assertFalse(summary.contains("未接入"))
        assertFalse(summary.contains("真故障"))
    }

    @Test
    fun userPromptCarriesSummaryHistoryAndQuestion() {
        val prompt = buildLabAiUserPrompt(
            circuitSummary = "摘要X",
            history = listOf(true to "问题一", false to "回答一"),
            question = "追问二"
        )
        assertTrue(prompt.contains("摘要X"))
        assertTrue(prompt.contains("学生：问题一"))
        assertTrue(prompt.contains("AI：回答一"))
        assertTrue(prompt.contains("追问二"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("本地计算"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("九年级"))
        // V12：简洁 + 禁 LaTeX/Markdown 纯文本公式
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("3~6 句话"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("严禁 LaTeX"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("I=U/R"))
        // V13：分段排版要求
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("排版必须分段"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("逐条换行"))
    }

    @Test
    fun configStateDistinguishesNotReadyReasons() {
        assertTrue(
            labAiConfigState(AIConfig(enabled = false)) is LabAiConfigState.NotReady
        )
        val noKey = labAiConfigState(AIConfig(enabled = true, apiKey = ""))
        assertTrue(noKey is LabAiConfigState.NotReady)
        assertTrue((noKey as LabAiConfigState.NotReady).reason.contains("API Key"))
        val ready = labAiConfigState(
            AIConfig(enabled = true, apiKey = "test-key")
        )
        assertTrue(ready is LabAiConfigState.Ready)
        assertFalse(ready is LabAiConfigState.NotReady)
    }
}
