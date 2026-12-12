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
            CircuitFault.SHORT_CIRCUIT -> "注意：电源的两头被导线直接连上了，这叫短路，电流（电荷流动的多少）会一下子变得很大，会烧坏电源，要先把这根导线拆掉。"
            CircuitFault.OPEN_CIRCUIT -> "注意：电路还没连成一圈（开关没合上，或者有地方断开了），电流过不去，各条支路（分开走的一条条路）里都没有电流。"
            CircuitFault.NO_POWER_SOURCE -> "注意：电路里没有电源，没有推动电荷流动的劲儿，就没有电流。"
            CircuitFault.UNSUPPORTED -> "注意：现在的接法有点乱，我算不出来，检查一下有没有没接上的线头，或者接错的地方。"
        }

        val resultLines = circuit.components.mapNotNull { c ->
            val r = solution.results[c.id] ?: return@mapNotNull null
            when (c.type) {
                ComponentType.WIRE -> null
                ComponentType.VOLTMETER -> "${name(c)} 读数是 U=${fmt(abs(r.voltage))}V（伏特）"
                ComponentType.AMMETER -> "${name(c)} 读数是 I=${fmt(abs(r.current))}A（安培）"
                ComponentType.POWER_SOURCE -> "电源送出的电流 I=${fmt(abs(r.current))}A（安培）"
                ComponentType.SWITCH -> null
                else -> "${name(c)}：电压 U=${fmt(abs(r.voltage))}V（伏特），电流 I=${fmt(abs(r.current))}A（安培），功率 P=${fmt(abs(r.power))}W（瓦特）"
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
            append("。看图的方法：电流从电源正极出发，顺着导线走一圈再回到负极；" +
                "哪几个元件一个接一个排队走同一条路，就是串联；" +
                "哪几个并排分开走、最后又汇到一起，就是并联；分开走的每一条路叫支路，" +
                "还没分开的那段总路叫干路。")
            if (switches.isNotEmpty()) {
                append(switches.joinToString("；") { "${name(it)} 现在${if (it.closed) "合上了，这条路通了" else "断开了，这条路没有电流"}" })
                append("。")
            }
            if (meters.isNotEmpty()) {
                append("电流表要一个接一个串在电路里量电流（它自己的电阻几乎是 0）；" +
                    "电压表要并排接在被测元件两头量电压（它几乎不让电流通过，所以不会分走电流）。")
            }
        }

        val physics = buildString {
            if (faultNote.isNotEmpty()) append(faultNote)
            else {
                append("先看清是怎么连的再算：串联就是一个接一个排队，电流处处一样大，" +
                    "总电压（推动电荷流动的“劲儿”）等于每个元件分到的电压加起来；")
                append("并联就是并排分开走，每条支路两头的电压一样大，" +
                    "干路（还没分开的那段总路）电流等于各支路电流加起来。")
                if (loads.any { it.type == ComponentType.RHEOSTAT }) {
                    append("滑动变阻器的滑片一动，连进电路的电阻（阻碍电流的程度）就变：" +
                        "先看总电阻变大还是变小，再用欧姆定律 I=U/R（电流=电压÷电阻）判断电流和各处电压怎么变。")
                }
                if (loads.any { it.type == ComponentType.LAMP }) {
                    append("灯泡亮不亮看它实际的电功率（每秒用掉多少电能）：实际功率越大越亮。")
                }
                if (equivalent != null) append("这道题整个电路合起来看，相当于一个约 ${fmt(equivalent)}Ω（欧姆）的电阻，这叫等效电阻。")
            }
        }

        val substitution = if (resultLines.isEmpty()) {
            "现在这样还算不出数值。$faultNote"
        } else {
            buildString {
                if (equivalent != null && sourceCurrent != null) {
                    append("整个电路相当于一个电阻：R=U/I=${fmt(sourceVoltage)}V/${fmt(abs(sourceCurrent))}A=${fmt(equivalent)}Ω（电阻=电压÷电流）。")
                }
                append("按图上真实的接法算出来：")
                append(resultLines.joinToString("；"))
                append("。")
            }
        }

        val answer = if (resultLines.isEmpty()) {
            "答案：${faultNote.ifEmpty { solution.message.ifEmpty { "现在还算不出答案，先检查接线。" } }}"
        } else {
            "答案是：${resultLines.joinToString("；")}。${faultNote}每个数都带了单位，和图上显示的数对得上。"
        }

        return listOf(
            TeachingStep(
                TITLES[0],
                buildString {
                    if (problemText.isNotBlank()) append("题目：${problemText.trim()} ")
                    append("题目给了：${known.ifEmpty { "看电路图上标的数" }}。先圈出题目给了哪些数、要我们求什么，单位都换成 V（伏特）、A（安培）、Ω（欧姆）再算。")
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
                "要用的公式，先说清每个公式是什么意思：欧姆定律 I=U/R，意思是电流=电压÷电阻" +
                    "（也能写成 U=IR、R=U/I）；电功率 P=UI，意思是功率=电压×电流；" +
                    "串联（一个接一个排队）时总电阻 R=R1+R2+…，电阻直接相加；" +
                    "并联（并排分开走）时 1/R=1/R1+1/R2+…，总电阻比每条支路的都小。" +
                    if (loads.any { it.type == ComponentType.LAMP }) "灯泡亮不亮，用实际功率 P=UI 来比，功率越大越亮。" else "",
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
            appendLine("电路里的元件（编号/是什么/两头接在哪里/数值）：两头位置名字相同，就是连在一起。")
            circuit.components.forEach { c ->
                appendLine("- ${c.id} ${typeName(c.type)} ${name(c)} 两头接在 ${c.nodeA} 和 ${c.nodeB} ${paramText(c)}")
            }
            appendLine("软件已经算好的数（讲解只能用这些数，不许自己算、不许改）：")
            appendLine("电路现在的情况：${solution.fault} ${solution.message}")
            circuit.components.forEach { c ->
                val r = solution.results[c.id] ?: return@forEach
                appendLine("- ${c.id} ${name(c)}：U=${fmt(r.voltage)}V，I=${fmt(r.current)}A，P=${fmt(r.power)}W")
            }
            appendLine(
                "请输出 JSON：{\"steps\":[{\"content\":\"...\",\"formula\":\"可选\",\"highlightComponentIds\":[\"R1\"]}]}，" +
                    "恰好 6 步，每步 2~4 句，依次这样讲：" +
                    "第1步题目分析：题目给了哪些数、要我们求什么，先圈出来；" +
                    "第2步电路识别：电流从电源正极出发怎么走一圈，谁和谁串联（一个接一个排队）、" +
                    "谁和谁并联（并排分开走），开关合上还是断开，电表量的是谁；" +
                    "第3步物理分析：一步步说清为什么这样算，先判断什么、再判断什么；" +
                    "第4步公式选择：先讲清公式是什么意思（比如 I=U/R 是电流=电压÷电阻），再说为什么用它；" +
                    "第5步代入计算：把数一个个代进公式，单位写全（V 伏特、A 安培、Ω 欧姆、W 瓦特）；" +
                    "第6步最终答案：一句话说清答案，带上单位。" +
                    "highlightComponentIds 只能用上面出现的元件编号。"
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
            "你是给九年级学生讲初中物理电学的老师。数已经由软件算好并给出，你只负责把道理讲明白，" +
                "严禁改动、自己推算或编造任何数字，只能用给出的数。" +
                "只用九年级学过的方法（欧姆定律、串并联规律、电功率），不用高中和工程里的方法与词，" +
                "比如不要说拓扑、节点、KCL、等效电路变换这类话。" +
                "一步步讲清为什么：每一步先说为什么这样想，再说怎么做。" +
                "公式先讲意思再代入数（比如 I=U/R 先说电流=电压÷电阻），单位要写全" +
                "（V 伏特、A 安培、Ω 欧姆、W 瓦特）。" +
                "专业词第一次出现时带一句通俗解释：电压是推动电荷流动的“劲儿”，" +
                "电流是电荷流动的多少，电阻是阻碍电流的程度，支路是分开走的一条路，" +
                "干路是还没分开的那段总路，串联是一个接一个排队，并联是并排分开走。" +
                "比喻要恰当，不能把物理意思讲错。讲解正文里不要出现 JSON、模型、参数这类词。" +
                "严格只输出 JSON，不要代码块。"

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
                if (c.ratedVoltage > 0) append("，正常工作时电压 ${fmt(c.ratedVoltage)}V")
                if (c.ratedPower > 0) append("/${fmt(c.ratedPower)}W")
            }
            ComponentType.RHEOSTAT ->
                "最大 ${fmt(c.maxResistance)}Ω，现在连进电路的是 ${fmt(c.maxResistance * c.sliderPosition.coerceIn(0.0, 1.0))}Ω"
            ComponentType.SWITCH -> if (c.closed) "合上了" else "断开了"
            else -> ""
        }
    }
}
