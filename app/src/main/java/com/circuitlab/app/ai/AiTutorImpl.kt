package com.circuitlab.app.ai

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.isLoad
import com.circuitlab.app.domain.model.isSource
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
                    // 六步讲解每步限长，输出封顶防长篇大论（V12）
                    maxTokensCap = 1000,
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
        val loads = circuit.components.filter { it.type.isLoad }
        val sources = circuit.components.filter { it.type.isSource }
        val switches = circuit.components.filter { it.type == ComponentType.SWITCH }
        val meters = circuit.components.filter {
            it.type == ComponentType.AMMETER || it.type == ComponentType.VOLTMETER
        }
        val loadIds = loads.map { it.id }
        val allIds = circuit.components.map { it.id }

        val known = buildString {
            sources.forEach { append("电源电压 ${fmt(it.sourceVoltage())}V；") }
            loads.forEach { append("${name(it)} ${paramText(it)}；") }
            switches.forEach { append("${name(it)}${if (it.closed) "闭合" else "断开"}；") }
            meters.forEach {
                append("${name(it)}（${if (it.type == ComponentType.AMMETER) "电流表" else "电压表"}）；")
            }
        }.trimEnd('；')

        val faultNote = when (solution.fault) {
            CircuitFault.NONE -> ""
            CircuitFault.SHORT_CIRCUIT -> "注意：电源两端被导线直接连接，形成短路，电流将急剧增大并可能损坏电源，应先拆除该导线。"
            CircuitFault.OPEN_CIRCUIT -> "注意：电路未构成闭合回路（开关未闭合或存在断开处），各支路均无电流。"
            CircuitFault.NO_POWER_SOURCE -> "注意：电路中没有电源，无法形成电流。"
            CircuitFault.UNSUPPORTED -> "注意：当前连接关系无法求解，请检查是否存在未连接的端子或接线错误。"
        }

        val resultLines = circuit.components.mapNotNull { c ->
            val r = solution.results[c.id] ?: return@mapNotNull null
            when (c.type) {
                ComponentType.WIRE -> null
                ComponentType.VOLTMETER -> "${name(c)} 读数 U=${fmt(abs(r.voltage))}V（伏特）"
                ComponentType.AMMETER -> "${name(c)} 读数 I=${fmt(abs(r.current))}A（安培）"
                ComponentType.POWER_SOURCE, ComponentType.BATTERY_PACK ->
                    "电源输出电流 I=${fmt(abs(r.current))}A（安培）"
                ComponentType.SWITCH, ComponentType.SPDT_SWITCH -> null
                ComponentType.LED -> if (r.current > 1e-6) {
                    "${name(c)} 正向导通发光：电压 U=${fmt(abs(r.voltage))}V，" +
                        "电流 I=${fmt(abs(r.current))}A（简化模型，导通电压约 ${fmt(c.ledForwardVoltage)}V）"
                } else {
                    "${name(c)} 截止不发光：两端电压 U=${fmt(r.voltage)}V，电流为 0" +
                        "（LED 单向导通，反向或电压不足时截止）"
                }
                ComponentType.MOTOR -> "${name(c)}：电压 U=${fmt(abs(r.voltage))}V，" +
                    "电流 I=${fmt(abs(r.current))}A，功率 P=${fmt(abs(r.power))}W" +
                    if (abs(r.current) > 0.01) "，电动机转动中" else "，电动机未转动"
                ComponentType.BELL -> "${name(c)}：电压 U=${fmt(abs(r.voltage))}V，" +
                    "电流 I=${fmt(abs(r.current))}A" +
                    if (abs(r.current) > 0.02) "，电铃响铃中" else "，电铃未响铃"
                else -> "${name(c)}：电压 U=${fmt(abs(r.voltage))}V（伏特），电流 I=${fmt(abs(r.current))}A（安培），功率 P=${fmt(abs(r.power))}W（瓦特）"
            }
        }
        val sourceCurrent = sources.firstNotNullOfOrNull { solution.results[it.id]?.current }
        val sourceVoltage = sources.firstOrNull()?.sourceVoltage() ?: 0.0
        val equivalent = if (sourceCurrent != null && abs(sourceCurrent) > 1e-9 && sourceVoltage > 0) {
            sourceVoltage / abs(sourceCurrent)
        } else null

        val topology = buildString {
            append("共 ${circuit.components.size} 个元件：")
            append(circuit.components.joinToString("、") { "${name(it)}(${typeName(it.type)})" })
            append("。分析方法：电流从电源正极出发，经外电路回到负极；" +
                "首尾相接、处于同一条电流路径上的元件为串联；" +
                "两端分别相连的元件为并联；并联电路中每一条分支电路叫支路，" +
                "各支路汇合前的主干部分叫干路。")
            if (switches.isNotEmpty()) {
                append(switches.joinToString("；") { "${name(it)} 现在${if (it.closed) "合上了，这条路通了" else "断开了，这条路没有电流"}" })
                append("。")
            }
            if (meters.isNotEmpty()) {
                append("电流表应串联接入被测电路测量电流（其内阻近似为 0）；" +
                    "电压表应并联在被测元件两端测量电压（其内阻很大，通过的电流近似为 0）。")
            }
        }

        val physics = buildString {
            if (faultNote.isNotEmpty()) append(faultNote)
            else {
                append("先判断连接方式再计算：串联电路中各元件首尾相接、只有一条电流路径，电流处处相等，" +
                    "总电压等于各元件两端电压之和；")
                append("并联电路中各支路两端电压相等，" +
                    "干路电流等于各支路电流之和。")
                if (loads.any { it.type == ComponentType.RHEOSTAT }) {
                    append("滑动变阻器滑片移动时，接入电路的电阻随之改变：" +
                        "先判断总电阻增大或减小，再由欧姆定律 I=U/R 判断电流与各处电压的变化。")
                }
                if (loads.any { it.type == ComponentType.LAMP }) {
                    append("灯泡亮度由实际功率决定：实际功率越大越亮。")
                }
                if (equivalent != null) append("整个电路等效为一个约 ${fmt(equivalent)}Ω（欧姆）的电阻（等效电阻）。")
            }
        }

        val substitution = if (resultLines.isEmpty()) {
            "当前状态无法计算数值。$faultNote"
        } else {
            buildString {
                if (equivalent != null && sourceCurrent != null) {
                    append("整个电路的等效电阻：R=U/I=${fmt(sourceVoltage)}V/${fmt(abs(sourceCurrent))}A=${fmt(equivalent)}Ω（电阻=电压÷电流）。")
                }
                append("按图中实际连接计算：")
                append(resultLines.joinToString("；"))
                append("。")
            }
        }

        val answer = if (resultLines.isEmpty()) {
            "答案：${faultNote.ifEmpty { solution.message.ifEmpty { "现在还算不出答案，先检查接线。" } }}"
        } else {
            "答案：${resultLines.joinToString("；")}。${faultNote}各数值均带单位，与图中显示一致。"
        }

        return listOf(
            TeachingStep(
                TITLES[0],
                buildString {
                    if (problemText.isNotBlank()) append("题目：${problemText.trim()} ")
                    append("已知条件：${known.ifEmpty { "看电路图上标的数" }}。先明确已知量与所求量，单位统一换算为 V、A、Ω 后再计算。")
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
                "所用公式及其物理意义：欧姆定律 I=U/R，表示电流等于电压除以电阻" +
                    "（也可写为 U=IR、R=U/I）；电功率 P=UI，表示功率等于电压与电流的乘积；" +
                    "串联时总电阻 R=R1+R2+…；" +
                    "并联时 1/R=1/R1+1/R2+…，总电阻小于任一支路电阻。" +
                    if (loads.any { it.type == ComponentType.LAMP }) "灯泡亮度以实际功率 P=UI 比较，实际功率越大越亮。" else "",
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
            appendLine("题目：${problemText.ifBlank { "（看下面的电路图说明）" }}")
            appendLine("电路元件（编号/类型/两端连接位置/数值）：连接位置名称相同表示相连。")
            circuit.components.forEach { c ->
                appendLine("- ${c.id} ${typeName(c.type)} ${name(c)} 两端接于 ${c.nodeA} 和 ${c.nodeB} ${paramText(c)}")
            }
            appendLine("软件已计算的数值（讲解只能使用这些数值，不得自行计算或修改）：")
            appendLine("电路当前状态：${solution.fault} ${solution.message}")
            circuit.components.forEach { c ->
                val r = solution.results[c.id] ?: return@forEach
                appendLine("- ${c.id} ${name(c)}：U=${fmt(r.voltage)}V，I=${fmt(r.current)}A，P=${fmt(r.power)}W")
            }
            appendLine(
                "请输出 JSON：{\"steps\":[{\"content\":\"...\",\"formula\":\"可选\",\"highlightComponentIds\":[\"R1\"]}]}，" +
                    "恰好 6 步，每步 1~2 句、80 字以内，先结论后一句理由，依次为：" +
                    "第1步题目分析：明确已知量与所求量；" +
                    "第2步电路识别：说明电流路径，哪些元件串联、" +
                    "哪些元件并联，开关处于闭合还是断开状态，电表的测量对象是什么；" +
                    "第3步物理分析：逐步说明计算依据与判断顺序；" +
                    "第4步公式选择：先说明公式的物理意义（如 I=U/R 表示电流等于电压除以电阻），再说明选用理由；" +
                    "第5步代入计算：将数值代入公式，单位齐全（V、A、Ω、W）；" +
                    "第6步最终答案：给出带单位的结论。" +
                    "highlightComponentIds 只能使用上文出现的元件编号。"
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
                // LaTeX/Markdown 清洗 + 每步限长（V12），超长在句末截断
                val text = AiTextCleaner.cleanAndLimit(o.optString("content"), 160)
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
                    formula = AiTextCleaner.cleanAndLimit(o.optString("formula"), 60)
                        .takeIf { it.isNotEmpty() }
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
            "你是面向九年级学生的初中物理电学讲解者。数值已由软件计算给出，你只负责讲清物理原理，" +
                "严禁改动、自行推算或编造任何数值，只能使用给出的数值。" +
                "只使用九年级已学方法（欧姆定律、串并联规律、电功率），不使用高中或工程方法与术语，" +
                "如不使用拓扑、节点、KCL、等效电路变换等表述。" +
                "逐步讲清依据：每一步先说明判断理由，再说明做法。" +
                "公式先说明物理意义再代入数值（如 I=U/R 表示电流等于电压除以电阻），单位齐全" +
                "（V、A、Ω、W）。" +
                "术语使用规范：电压是使电路中形成电流的原因，" +
                "电流是电荷定向移动形成的，电阻表示导体对电流的阻碍作用，支路是并联电路中每一条分支电路，" +
                "干路是各支路汇合前的主干部分，串联是各元件首尾相接、只有一条电流路径，并联是各元件两端分别相连。" +
                "不用幼儿化比喻；较难的概念可用一句话简短解释，但不得改变物理含义。讲解正文中不出现 JSON、模型、参数等词。" +
                "端子一律说左端/右端（竖直放置说上端/下端，单刀双掷说公共端/右上端/右下端），严禁 A端/B端/C端 这类说法。" +
                "每步简洁：1~2 句、80 字以内，先结论后一句理由，不要长篇大论。" +
                "公式只写纯文本，如 I=U/R、R总=R1+R2，下标直接写 R1、U2 或用 R₁、U₂；" +
                "严禁 LaTeX（如 $...$、\\frac、\\times、_{}）和 Markdown（如 **加粗**、# 标题），" +
                "App 只按纯文本显示，写了就是乱码。" +
                "严格只输出 JSON，不使用代码块。"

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
            ComponentType.MOTOR -> "电动机"
            ComponentType.LED -> "LED发光二极管"
            ComponentType.BELL -> "电铃"
            ComponentType.SPDT_SWITCH -> "单刀双掷开关"
            ComponentType.BATTERY_PACK -> "电池组"
            ComponentType.RESISTANCE_BOX -> "电阻箱"
        }

        private fun name(c: com.circuitlab.app.domain.model.CircuitComponent): String =
            c.label.ifBlank { c.id }

        private fun paramText(c: com.circuitlab.app.domain.model.CircuitComponent): String = when (c.type) {
            ComponentType.POWER_SOURCE -> "${fmt(c.voltage)}V"
            ComponentType.RESISTOR -> "${fmt(c.resistance)}Ω"
            ComponentType.LAMP -> buildString {
                append("${fmt(c.resistance)}Ω")
                if (c.ratedVoltage > 0) append("，额定电压 ${fmt(c.ratedVoltage)}V")
                if (c.ratedPower > 0) append("/${fmt(c.ratedPower)}W")
            }
            ComponentType.RHEOSTAT ->
                "最大电阻 ${fmt(c.maxResistance)}Ω，当前接入电阻 ${fmt(c.maxResistance * c.sliderPosition.coerceIn(0.0, 1.0))}Ω"
            ComponentType.SWITCH -> if (c.closed) "已闭合" else "已断开"
            ComponentType.MOTOR, ComponentType.BELL, ComponentType.RESISTANCE_BOX ->
                "等效电阻 ${fmt(c.resistance)}Ω"
            ComponentType.LED ->
                "导通电压约 ${fmt(c.ledForwardVoltage)}V，等效电阻 ${fmt(c.resistance)}Ω（简化模型）"
            ComponentType.SPDT_SWITCH ->
                if (c.spdtPosition == 1) "公共端接通右下路" else "公共端接通右上路"
            ComponentType.BATTERY_PACK -> "${c.batteryCells} 节干电池，${fmt(c.sourceVoltage())}V"
            else -> ""
        }
    }
}
