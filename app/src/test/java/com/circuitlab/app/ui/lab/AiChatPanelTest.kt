package com.circuitlab.app.ui.lab

import com.circuitlab.app.ai.AIConfig
import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertEquals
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
        assertTrue(summary.contains("电源左端—R1左端"))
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
        // 简洁：2~4 短句、先结论、条目最多 3 条 + 禁 LaTeX/Markdown
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("2~4 句话"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("先给结论"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("最多 3 条"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("严禁 LaTeX"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("I=U/R"))
        // V13：分段排版要求
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("排版必须分段"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("逐条换行"))
    }

    @Test
    fun panelGeometryRestAndKeyboardFlush() {
        // 静止：左下小窗，窗底在悬浮底栏上方（64+16+10=90dp）
        val rest = labAiPanelGeometry(0f, 64f, 400f, 700f)
        assertEquals(90f, rest.bottomGapDp, 0.01f)
        assertEquals(380f, rest.widthDp, 0.01f)
        assertEquals(520f, rest.heightDp, 0.01f)
        assertEquals(0f, rest.imeFraction, 0.01f)
        // 键盘升起 300dp、画布下方操作栏 64dp：窗底距窗口底
        // = 64 + 236 = 300 = ime，严丝合缝贴键盘顶，无操作栏空隙
        val up = labAiPanelGeometry(300f, 64f, 400f, 700f)
        assertEquals(236f, up.bottomGapDp, 0.01f)
        assertEquals(300f, 64f + up.bottomGapDp, 0.01f)
        assertEquals(400f, up.widthDp, 0.01f)
        assertEquals(454f, up.heightDp, 0.01f)
        assertEquals(1f, up.imeFraction, 0.01f)
        // 画布下方高度不同（导航栏差异）时仍贴键盘顶
        val nav = labAiPanelGeometry(300f, 88f, 400f, 700f)
        assertEquals(300f, 88f + nav.bottomGapDp, 0.01f)
        // 小屏高键盘：窗高钳制在键盘上方可用区内，窗顶不溢出画布
        val small = labAiPanelGeometry(360f, 64f, 360f, 560f)
        assertEquals(254f, small.heightDp, 0.01f)
        assertTrue(small.bottomGapDp + small.heightDp <= 560f - 10f + 0.01f)
    }

    @Test
    fun panelGeometryContinuousAcrossImeAnimation() {
        // 打开/收起全程连续：ime 每变 4dp，宽高/窗底只小步变化，
        // 不存在旧 imeVisible 布尔翻转的整档跳变，收尾不迟滞跳回
        var prev = labAiPanelGeometry(0f, 64f, 400f, 700f)
        var ime = 4f
        while (ime <= 320f) {
            val cur = labAiPanelGeometry(ime, 64f, 400f, 700f)
            assertTrue(kotlin.math.abs(cur.widthDp - prev.widthDp) <= 1f)
            assertTrue(kotlin.math.abs(cur.heightDp - prev.heightDp) <= 4.1f)
            assertTrue(kotlin.math.abs(cur.bottomGapDp - prev.bottomGapDp) <= 4.01f)
            // 键盘升过操作栏后窗底恒贴键盘顶（逐帧跟手）
            if (ime >= 154f) assertEquals(ime, 64f + cur.bottomGapDp, 0.01f)
            prev = cur
            ime += 4f
        }
        // 收键盘末段已基本回正：ime 还剩 8dp 时与静止小窗几乎无差
        val nearRest = labAiPanelGeometry(8f, 64f, 400f, 700f)
        val rest = labAiPanelGeometry(0f, 64f, 400f, 700f)
        assertEquals(rest.bottomGapDp, nearRest.bottomGapDp, 0.01f)
        assertTrue(kotlin.math.abs(nearRest.widthDp - rest.widthDp) < 1f)
        assertTrue(kotlin.math.abs(nearRest.heightDp - rest.heightDp) < 2f)
    }

    @Test
    fun wantsDetailOnlyOnExplicitRequest() {
        assertFalse(labAiWantsDetail("这个电路是串联还是并联？为什么？"))
        assertTrue(labAiWantsDetail("详细讲一下滑片移动的影响"))
        assertTrue(labAiWantsDetail("展开说说"))
    }

    @Test
    fun promptDocumentsCommandProtocol() {
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("circuit-commands"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("add_component"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("remove_component"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("不要在回答里声称已经改好"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("只是提问"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("严禁 A端/B端/C端"))
        // V17：口语指令必须真执行，禁止只解释后果
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("灯泡去了"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("严禁只解释改动后的后果"))
        assertTrue(LAB_AI_SYSTEM_PROMPT.contains("必须真正执行"))
    }

    @Test
    fun voiceTextCorrectionAndBestCandidate() {
        // 电路术语同音误识纠正，partial/最终结果都经 appendVoiceText
        assertEquals("把灯泡去掉", appendVoiceText("", "把灯炮去掉"))
        assertEquals("串联还是并联", appendVoiceText("", "串连还是并连"))
        assertEquals("已有 滑片移到中间", appendVoiceText("已有", "划片移到中间"))
        // 按置信度选候选；无置信度取第一条
        assertEquals(
            "去掉灯泡",
            pickBestRecognition(
                listOf("去掉灯炮", "去掉灯泡"), floatArrayOf(0.3f, 0.9f)
            )
        )
        assertEquals(
            "第一条", pickBestRecognition(listOf("第一条", "第二条"), null)
        )
        assertEquals("", pickBestRecognition(null, null))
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
