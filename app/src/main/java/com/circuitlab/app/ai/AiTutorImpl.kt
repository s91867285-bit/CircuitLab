package com.circuitlab.app.ai

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/**
 * 六步讲题实现：题目分析 -> 电路识别 -> 物理分析 -> 公式选择 -> 代入计算 -> 最终答案。
 *
 * 数值权威在本地引擎：[CircuitSolution] 的真实数值注入 prompt，AI 只组织语言；
 * AI 未启用/无 Key/调用或解析失败时，自动降级为本地模板六步（同样用引擎真实数值），
 * 保证离线可用、绝不出现与动画/计算不一致的数字。
 *
 * 不确定调用点（子任务 A 并行实现，整合时对齐）：AIService.config()/chat() 与
 * AIRequest(systemPrompt,userPrompt,jsonMode,imageBase64,imageMime) 按约定签名；
 * AIResponse 正文按 `text` 字段读取（已核对子任务 A 实现）；讲题不发图，imageBase64 传 null。
 */
class AiTutorImpl : AiTutor {

    override suspend fun explain(
        problemText: String,
        circuit: Circuit,
        solution: CircuitSolution
    ): List<TeachingStep> {
        // 本地模板拼装/JSON 解析是纯 CPU 活，移 Default 不占主线程
        val local = withContext(Dispatchers.Default) {
            localExplain(problemText, circuit, solution)
        }
        val config = withContext(Dispatchers.Default) {
            runCatching { AIService.config() }.getOrNull()
        } ?: return local
        if (!config.enabled || config.apiKey.isBlank()) return local
        val response = runCatching {
            AIService.chat(
                AIRequest(
                    systemPrompt = SYSTEM_PROMPT,
                    userPrompt = withContext(Dispatchers.Default) {
                        buildUserPrompt(problemText, circuit, solution)
                    },
                    jsonMode = true,
                    imageBase64 = null
                )
            )
        }.getOrNull() ?: return local
        val content = response.getOrNull()?.text ?: return local
        return withContext(Dispatchers.Default) { parseAiSteps(content, circuit) } ?: local
    }

    // ---------- 本地模板六步（离线保底，数值全部来自引擎） ----------

    fun localExplain(
        problemText: String,
        circuit: Circuit,
        solution: CircuitSolution
    ): List<TeachingStep> {
        val loads = circuit.components.filter {
            it.type in setOf(ComponentType.RESISTOR, ComponentType.LAMP, ComponentType.RHEOSTAT)
        }
        val sources = circuit.components.filter { it.type == ComponentType.POWER_SOURCE }
        val switches = circuit.components.filter { it.type == ComponentType.SWITCH }
        val meters = circuit.components.filter {
            it.type == ComponentType.AMMETER || it.type == ComponentType.VOLTMETER
        }
        val loadIds = loads.map { it.id }
        val allIds = circuit.components.map { it.id }

        val known = buildString {
            sources.forEach { append("电源电压 ${fmt(it.voltage)}V；") }
            loads.forEach { append("${name(it)} ${paramText(it)}；") }
            switches.forEach { append("${name(it)}${if (it.closed) "闭合" else "断开"}；") }
            meters.forEach {
                append("${name(it)}（${if (it.type == ComponentType.AMMETER) "电流表" else "电压表"}）；")
            }
        }.trimEnd('；')

        val faultNote = when (solution.fault) {
            CircuitFault.NONE -> ""
            CircuitFault.SHORT_CIRCUIT -> "注意：当前电路电源被短路，电流会过大、损坏电源，必须先排除短路。"
            CircuitFault.OPEN_CIRCUIT -> "注意：当前电路未形成通路（开关断开或断路），各支路电流为 0。"
            CircuitFault.NO_POWER_SOURCE -> "注意：电路中没有电源，无法形成电流。"
            CircuitFault.UNSUPPORTED -> "注意：当前连接结构无法求解，请检查是否有悬空或冲突连接。"
        }

        val resultLines = circuit.components.mapNotNull { c ->
            val r = solution.results[c.id] ?: return@mapNotNull null
            when (c.type) {
                ComponentType.WIRE -> null
                ComponentType.VOLTMETER -> "${name(c)} 示数 U=${fmt(abs(r.voltage))}V"
                ComponentType.AMMETER -> "${name(c)} 示数 I=${fmt(abs(r.current))}A"
                ComponentType.POWER_SOURCE -> "电源输出电流 I=${fmt(abs(r.current))}A"
                ComponentType.SWITCH -> null
                else -> "${name(c)}：U=${fmt(abs(r.voltage))}V，I=${fmt(abs(r.current))}A，P=${fmt(abs(r.power))}W"
            }
        }
        val sourceCurrent = sources.firstNotNullOfOrNull { solution.results[it.id]?.current }
        val sourceVoltage = sources.firstOrNull()?.voltage ?: 0.0
        val equivalent = if (sourceCurrent != null && abs(sourceCurrent) > 1e-9 && sourceVoltage > 0) {
            sourceVoltage / abs(sourceCurrent)
        } else null

        val topology = buildString {
            append("共 ${circuit.components.size} 个元件：")
            append(circuit.components.joinToString("、") { "${name(it)}(${typeName(it.type)})" })
            append("。连接关系以电路图为准：")
            append(circuit.components.joinToString("；") { "${name(it)} 接在节点 ${it.nodeA} 与 ${it.nodeB} 之间" })
            append("。")
            if (switches.isNotEmpty()) {
                append(switches.joinToString("；") { "${name(it)} 当前${if (it.closed) "闭合，支路导通" else "断开，所在支路无电流"}" })
                append("。")
            }
            if (meters.isNotEmpty()) {
                append("理想电流表电阻为 0、串联测电流；理想电压表电阻无穷大、并联测电压且不分流。")
            }
        }

        val physics = buildString {
            if (faultNote.isNotEmpty()) append(faultNote)
            else {
                append("先判连接方式再算：串联电流处处相等、总电压等于各部分电压之和；")
                append("并联各支路电压相等、干路电流等于各支路电流之和。")
                if (loads.any { it.type == ComponentType.RHEOSTAT }) {
                    append("滑动变阻器滑片移动时接入电阻变化，先看总电阻变化，再用欧姆定律判断电流与各部分电压变化。")
                }
                if (loads.any { it.type == ComponentType.LAMP }) {
                    append("灯泡亮度由实际功率决定，实际功率越大越亮。")
                }
                if (equivalent != null) append("本题等效总电阻约 ${fmt(equivalent)}Ω。")
            }
        }

        val substitution = if (resultLines.isEmpty()) {
            "当前状态无可计算的支路数值。$faultNote"
        } else {
            buildString {
                if (equivalent != null && sourceCurrent != null) {
                    append("等效总电阻 R=U/I=${fmt(sourceVoltage)}V/${fmt(abs(sourceCurrent))}A=${fmt(equivalent)}Ω。")
                }
                append("本地引擎按真实连接关系求解：")
                append(resultLines.joinToString("；"))
                append("。")
            }
        }

        val answer = if (resultLines.isEmpty()) {
            "结论：${faultNote.ifEmpty { solution.message.ifEmpty { "当前电路无有效数值结果。" } }}"
        } else {
            "结论：${resultLines.joinToString("；")}。${faultNote}单位与数量级已核对，与电路图动画数值一致。"
        }

        return listOf(
            TeachingStep(
                TITLES[0],
                buildString {
                    if (problemText.isNotBlank()) append("题目：${problemText.trim()} ")
                    append("已知：${known.ifEmpty { "见电路图参数" }}。先圈出已知量与所求量，注意单位统一为 V、A、Ω。")
                },
                (sources + loads).map { it.id }
            ),
            TeachingStep(TITLES[1], topology, allIds),
            TeachingStep(
                TITLES[2], physics,
                (loads + switches).map { it.id }.ifEmpty { allIds }
            ),
            TeachingStep(
                TITLES[3],
                "核心公式：欧姆定律 I=U/R（变形 U=IR、R=U/I）；电功率 P=UI；" +
                    "串联 R=R1+R2+…，并联 1/R=1/R1+1/R2+…。" +
                    if (loads.any { it.type == ComponentType.LAMP }) "灯泡用实际功率 P=UI 判断亮度。" else "",
                loadIds.ifEmpty { allIds },
                formula = "I = U / R，P = U · I"
            ),
            TeachingStep(TITLES[4], substitution, (loads + meters).map { it.id }.ifEmpty { allIds }),
            TeachingStep(TITLES[5], answer, (loads + meters + sources).map { it.id }.ifEmpty { allIds })
        )
    }

    // ---------- AI 组织语言（数值注入，禁止改数） ----------

    private fun buildUserPrompt(problemText: String, circuit: Circuit, solution: CircuitSolution): String =
        buildString {
            appendLine("题目：${problemText.ifBlank { "（见电路结构）" }}")
            appendLine("电路元件（id/类型/连接/参数）：")
            circuit.components.forEach { c ->
                appendLine("- ${c.id} ${typeName(c.type)} ${name(c)} 节点 ${c.nodeA}-${c.nodeB} ${paramText(c)}")
            }
            appendLine("本地引擎计算结果（权威数值，讲解只能引用这些数字，禁止自行计算或改动）：")
            appendLine("故障状态：${solution.fault} ${solution.message}")
            circuit.components.forEach { c ->
                val r = solution.results[c.id] ?: return@forEach
                appendLine("- ${c.id} ${name(c)}：U=${fmt(r.voltage)}V，I=${fmt(r.current)}A，P=${fmt(r.power)}W")
            }
            appendLine(
                "请输出 JSON：{\"steps\":[{\"content\":\"...\",\"formula\":\"可选\",\"highlightComponentIds\":[\"R1\"]}]}，" +
                    "恰好 6 步，依次为题目分析、电路识别、物理分析、公式选择、代入计算、最终答案。" +
                    "highlightComponentIds 只能用上面出现的元件 id。用初中生能懂的话，每步 2~4 句。"
            )
        }

    private fun parseAiSteps(content: String, circuit: Circuit): List<TeachingStep>? {
        val validIds = circuit.components.map { it.id }.toSet()
        return try {
            val start = content.indexOf('{')
            val end = content.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val arr: JSONArray = JSONObject(content.substring(start, end + 1))
                .optJSONArray("steps") ?: return null
            if (arr.length() != 6) return null
            val steps = (0 until 6).map { i ->
                val o = arr.optJSONObject(i) ?: return null
                val text = o.optString("content").trim()
                if (text.isEmpty()) return null
                val ids = mutableListOf<String>()
                val idArr = o.optJSONArray("highlightComponentIds")
                if (idArr != null) for (j in 0 until idArr.length()) {
                    idArr.optString(j).takeIf { it in validIds }?.let { ids += it }
                }
                TeachingStep(
                    title = TITLES[i], // 标题固定，保证六步结构不被 AI 改乱
                    content = text,
                    highlightComponentIds = ids,
                    formula = o.optString("formula").trim().takeIf { it.isNotEmpty() }
                )
            }
            steps
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        val TITLES = listOf(
            "第一步：题目分析", "第二步：电路识别", "第三步：物理分析",
            "第四步：公式选择", "第五步：代入计算", "第六步：最终答案"
        )

        private const val SYSTEM_PROMPT =
            "你是初中物理电学讲题老师。数值已由本地引擎算好并给出，你只组织讲解语言，" +
                "严禁改动、推算或编造任何数字；只能引用用户给出的数值。严格只输出 JSON，不要代码块。"

        fun fmt(v: Double): String {
            if (abs(v) < 1e-12) return "0"
            val s = String.format(Locale.US, "%.3f", v)
            return s.trimEnd('0').trimEnd('.').ifEmpty { "0" }
        }

        fun typeName(type: ComponentType): String = when (type) {
            ComponentType.POWER_SOURCE -> "电源"
            ComponentType.SWITCH -> "开关"
            ComponentType.RESISTOR -> "定值电阻"
            ComponentType.LAMP -> "灯泡"
            ComponentType.RHEOSTAT -> "滑动变阻器"
            ComponentType.AMMETER -> "电流表"
            ComponentType.VOLTMETER -> "电压表"
            ComponentType.WIRE -> "导线"
        }

        private fun name(c: com.circuitlab.app.domain.model.CircuitComponent): String =
            c.label.ifBlank { c.id }

        private fun paramText(c: com.circuitlab.app.domain.model.CircuitComponent): String = when (c.type) {
            ComponentType.POWER_SOURCE -> "${fmt(c.voltage)}V"
            ComponentType.RESISTOR -> "${fmt(c.resistance)}Ω"
            ComponentType.LAMP -> buildString {
                append("${fmt(c.resistance)}Ω")
                if (c.ratedVoltage > 0) append("，额定 ${fmt(c.ratedVoltage)}V")
                if (c.ratedPower > 0) append("/${fmt(c.ratedPower)}W")
            }
            ComponentType.RHEOSTAT ->
                "最大 ${fmt(c.maxResistance)}Ω，当前接入 ${fmt(c.maxResistance * c.sliderPosition.coerceIn(0.0, 1.0))}Ω"
            ComponentType.SWITCH -> if (c.closed) "闭合" else "断开"
            else -> ""
        }
    }
}
