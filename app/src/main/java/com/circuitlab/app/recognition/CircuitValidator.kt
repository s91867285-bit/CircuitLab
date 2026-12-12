package com.circuitlab.app.recognition

import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.ComponentType
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.round

/**
 * 识别结果校验/修正（纯 Kotlin，无 Android 依赖，可离线单测）。
 *
 * 背景实机案例：电源+开关S+电流表A+R1+滑动变阻器R2 串联，V1 并联 R1、
 * V2 并联 R2；旧识别数值全 0（旧提示词要求未知数值填 0）导致短路、
 * 电压表被串进主回路拓扑乱。本校验器在 AI 解析后兜底：
 *
 * 1. 数值：缺失/<=0 先从已知条件/题干提取对应标号数值，提取不到用
 *    初中常用默认值（电源 6V、定值电阻 10Ω、变阻器最大 20Ω 滑片中间、
 *    灯泡额定 6V/3W），绝不留 0 造成假短路；凡填入必压低 confidence
 *    并在 uncertainties 中明说暂按值，请用户在核对区修改——不冒充识别值。
 * 2. 拓扑：去重、去自环、电压表误串联自动改接为并联被测元件、
 *    导线直接跨电源/跨负载移除、电流表并联/零电阻短路通路/孤立元件/
 *    悬空端/主回路不闭合逐项点名提示。自动修正只做把握大的，
 *    其余只提示不乱改连接关系。
 */
object CircuitValidator {

    data class Result(
        val components: List<CircuitComponent>,
        val groundNodeId: String,
        val uncertainties: List<String>
    )

    /** 提取/默认填入或自动改接后 confidence 上限（低于 0.8 需核对阈值）。 */
    private const val FILLED_CONFIDENCE_CAP = 0.65

    private const val DEFAULT_POWER_VOLTAGE = 6.0
    private const val DEFAULT_RESISTANCE = 10.0
    private const val DEFAULT_RHEOSTAT_MAX = 20.0
    private const val DEFAULT_SLIDER = 0.5
    private const val DEFAULT_LAMP_RATED_VOLTAGE = 6.0
    private const val DEFAULT_LAMP_RATED_POWER = 3.0
    private const val DEFAULT_LAMP_RESISTANCE = 10.0

    /**
     * @param groundNodeId AI 给出的参考点（通常电源负极），节点合并时同步更新
     * @param knownConditions / problemText 仅作数值提取来源，不改写原文
     */
    fun validate(
        components: List<CircuitComponent>,
        groundNodeId: String,
        knownConditions: List<String> = emptyList(),
        problemText: String = ""
    ): Result {
        val uncertainties = mutableListOf<String>()
        var comps = dedupe(components, uncertainties)
        comps = removeSelfLoops(comps, uncertainties)
        // 数值先补齐：0Ω 电阻会让后面的短路检测误报零电阻通路。
        val text = normalizeText((knownConditions + problemText).joinToString("；"))
        comps = fillMissingValues(comps, text, uncertainties)
        val fixed = fixSeriesVoltmeters(comps, groundNodeId, uncertainties)
        comps = fixed.first
        var ground = fixed.second
        // 节点合并可能产生新的重复/自环，再清一遍。
        comps = dedupe(comps, uncertainties)
        comps = removeSelfLoops(comps, uncertainties)
        comps = removeShortingWires(comps, uncertainties)
        val flaggedAmmeters = checkAmmeterParallel(comps, uncertainties)
        checkShortPaths(comps, flaggedAmmeters, uncertainties)
        checkIsolatedDanglingOpen(comps, uncertainties)
        if (comps.isNotEmpty() && (ground.isBlank() || comps.none {
                it.nodeA == ground || it.nodeB == ground
            })
        ) {
            ground = comps.firstOrNull { it.type == ComponentType.POWER_SOURCE }?.nodeB
                ?: comps.first().nodeA
        }
        return Result(comps, ground, uncertainties.distinct())
    }

    // ==================== 去重 / 自环 ====================

    private fun dedupe(
        components: List<CircuitComponent>,
        uncertainties: MutableList<String>
    ): List<CircuitComponent> {
        val seen = mutableSetOf<String>()
        val out = mutableListOf<CircuitComponent>()
        for (c in components) {
            val nodes = listOf(c.nodeA, c.nodeB).sorted().joinToString("|")
            // 同类型+同节点对+同标号视为重复识别；导线无标号含义，同节点对即重复连接。
            val key = if (c.type == ComponentType.WIRE) {
                "${c.type}|$nodes"
            } else {
                "${c.type}|$nodes|${displayName(c).lowercase()}"
            }
            if (seen.add(key)) {
                out += c
            } else {
                uncertainties += "「${displayName(c)}」重复出现，已去掉重复的一个，请核对"
            }
        }
        return out
    }

    private fun removeSelfLoops(
        components: List<CircuitComponent>,
        uncertainties: MutableList<String>
    ): List<CircuitComponent> {
        val out = mutableListOf<CircuitComponent>()
        for (c in components) {
            if (c.nodeA == c.nodeB) {
                uncertainties += "「${displayName(c)}」两端接在同一位置，已移除，请核对接线"
            } else {
                out += c
            }
        }
        return out
    }

    // ==================== 数值提取 / 默认 ====================

    private fun fillMissingValues(
        components: List<CircuitComponent>,
        text: String,
        uncertainties: MutableList<String>
    ): List<CircuitComponent> = components.map { c ->
        val notes = mutableListOf<String>()
        var filled = c
        when (c.type) {
            ComponentType.POWER_SOURCE -> if (c.voltage <= 0.0 || c.voltage.isNaN()) {
                val extracted = extractPowerVoltage(text)
                val v = extracted ?: DEFAULT_POWER_VOLTAGE
                notes += if (extracted != null) {
                    "题目文字中的电压${fmt(v)}V"
                } else {
                    "电压${fmt(v)}V"
                }
                filled = c.copy(voltage = v)
            }
            ComponentType.RESISTOR -> if (c.resistance <= 0.0 || c.resistance.isNaN()) {
                val extracted = extractLabelValue(text, labelCandidates(c), OHM)
                    ?: genericResistorValue(text, components)
                val r = extracted ?: DEFAULT_RESISTANCE
                notes += if (extracted != null) {
                    "题目文字中的阻值${fmt(r)}Ω"
                } else {
                    "阻值${fmt(r)}Ω"
                }
                filled = c.copy(resistance = r)
            }
            ComponentType.LAMP -> {
                var ratedV = c.ratedVoltage
                var ratedP = c.ratedPower
                var resistance = c.resistance
                val extracted = if (ratedV <= 0.0 || ratedP <= 0.0) {
                    extractLampRated(text, labelCandidates(c))
                } else {
                    null
                }
                val ratedKnown = ratedV > 0.0 || ratedP > 0.0 ||
                    extracted?.first != null || extracted?.second != null
                if (ratedV <= 0.0 || ratedV.isNaN()) {
                    ratedV = extracted?.first ?: DEFAULT_LAMP_RATED_VOLTAGE
                    notes += if (extracted?.first != null) {
                        "题目文字中的额定电压${fmt(ratedV)}V"
                    } else {
                        "额定电压${fmt(ratedV)}V"
                    }
                }
                if (ratedP <= 0.0 || ratedP.isNaN()) {
                    ratedP = extracted?.second ?: DEFAULT_LAMP_RATED_POWER
                    notes += if (extracted?.second != null) {
                        "题目文字中的额定功率${fmt(ratedP)}W"
                    } else {
                        "额定功率${fmt(ratedP)}W"
                    }
                }
                if (resistance <= 0.0 || resistance.isNaN()) {
                    resistance = if (ratedKnown && ratedP > 0.0) {
                        ratedV * ratedV / ratedP
                    } else {
                        DEFAULT_LAMP_RESISTANCE
                    }
                    notes += if (ratedKnown) {
                        "按额定值推导的电阻${fmt(resistance)}Ω"
                    } else {
                        "电阻${fmt(resistance)}Ω"
                    }
                }
                filled = c.copy(
                    resistance = resistance, ratedVoltage = ratedV, ratedPower = ratedP
                )
            }
            ComponentType.RHEOSTAT -> {
                var maxR = c.maxResistance
                var slider = c.sliderPosition
                if (maxR <= 0.0 || maxR.isNaN()) {
                    val extracted = extractRheostatMax(text, labelCandidates(c))
                    maxR = extracted ?: DEFAULT_RHEOSTAT_MAX
                    notes += if (extracted != null) {
                        "题目文字中的最大阻值${fmt(maxR)}Ω"
                    } else {
                        "最大阻值${fmt(maxR)}Ω"
                    }
                }
                // 滑片 0 既可能是真在端点，也可能是旧提示词「未知填 0」；
                // 识别场景按未标出处理，暂按中间位置并提示可改。
                if (slider <= 0.0 || slider > 1.0 || slider.isNaN()) {
                    slider = DEFAULT_SLIDER
                    notes += "滑片在中间位置（接入${fmt(maxR * slider)}Ω）"
                }
                filled = c.copy(maxResistance = maxR, sliderPosition = slider)
            }
            ComponentType.MOTOR, ComponentType.BELL, ComponentType.LED,
            ComponentType.RESISTANCE_BOX -> if (c.resistance <= 0.0 || c.resistance.isNaN()) {
                // 新元件等效电阻未标出：暂按常用值并提示核对（电阻箱 0Ω 是合法档位，
                // 但识别缺失与真 0 无法区分，同样暂按 100Ω 提示改）
                val r = when (c.type) {
                    ComponentType.BELL -> 20.0
                    ComponentType.RESISTANCE_BOX -> 100.0
                    else -> DEFAULT_RESISTANCE
                }
                notes += "等效电阻${fmt(r)}Ω"
                filled = c.copy(resistance = r)
            }
            ComponentType.BATTERY_PACK -> {
                val cells = c.batteryCells.coerceIn(1, 16)
                if (c.voltage <= 0.0 || c.voltage.isNaN()) {
                    notes += "${cells}节干电池电压${fmt(cells * 1.5)}V"
                }
                filled = c.copy(batteryCells = cells, voltage = cells * 1.5)
            }
            else -> Unit
        }
        if (notes.isEmpty()) {
            filled
        } else {
            uncertainties += "${displayName(c)}图中未标出，已暂按" +
                notes.joinToString("、") + "，可在核对区直接修改"
            filled.copy(confidence = min(filled.confidence, FILLED_CONFIDENCE_CAP))
        }
    }

    // ---- 文本数值提取 ----

    private const val NUM = """(\d+(?:\.\d+)?)"""
    private const val OHM = """\s*(?:Ω|欧姆|欧)"""
    private const val VOLT = """\s*(?:V|伏特|伏)"""
    private const val WATT = """\s*(?:W|瓦特|瓦)"""
    private const val GAP = """[^0-9；;。\n]"""

    /** 下标数字/全角字符归一：R₁=10Ω、Ｒ１＝１０Ω 等写法统一后再匹配。 */
    private fun normalizeText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            sb.append(
                when (ch) {
                    in '₀'..'₉' -> '0' + (ch - '₀')
                    in '０'..'９' -> '0' + (ch - '０')
                    in 'Ａ'..'Ｚ' -> 'A' + (ch - 'Ａ')
                    in 'ａ'..'ｚ' -> 'a' + (ch - 'ａ')
                    'Ω' -> 'Ω'
                    '＝' -> '='
                    '：' -> ':'
                    else -> ch
                }
            )
        }
        // "R 1" -> "R1"（标号字母与数字间空格）
        return sb.toString().replace(Regex("""([A-Za-z])\s+(\d)"""), "$1$2")
    }

    private val genericLabels = setOf(
        "电源", "电阻", "定值电阻", "灯泡", "小灯泡", "滑动变阻器", "变阻器",
        "开关", "电流表", "电压表", "导线"
    )

    /**
     * 可用于文本匹配的标号候选：label/id 本身及其中 R1/L2 式标号。
     * 通用名称（电阻/灯泡…）不用作标号，避免多个元件抢同一个数值。
     */
    private fun labelCandidates(c: CircuitComponent): List<String> {
        val out = linkedSetOf<String>()
        for (raw in listOf(c.label, c.id)) {
            val s = raw.trim()
            if (s.isEmpty() || s in genericLabels) continue
            if (s.any { it.isDigit() } || s.length >= 2) out += s
            Regex("""[A-Za-z]+\d+""").find(s)?.value?.let { out += it }
        }
        return out.toList()
    }

    /**
     * 按标号提取数值：R1=10Ω / R1的阻值是10Ω / 10Ω的电阻R1。
     * 中间间隔不许跨数字，避免 R1 抢到 R2 的数值；单位必须对上，
     * 避免把 R1 两端电压 2V 当成阻值。
     */
    private fun extractLabelValue(
        text: String,
        labels: List<String>,
        unit: String
    ): Double? {
        if (text.isBlank()) return null
        for (label in labels) {
            val esc = Regex.escape(label)
            val patterns = listOf(
                Regex("""$esc$GAP{0,10}?$NUM$unit"""),
                Regex("""$NUM$unit$GAP{0,6}?$esc""")
            )
            for (p in patterns) {
                val v = p.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                if (v != null && v > 0.0) return v
            }
        }
        return null
    }

    private fun firstMatch(text: String, patterns: List<Regex>): Double? {
        if (text.isBlank()) return null
        for (p in patterns) {
            val v = p.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            if (v != null && v > 0.0) return v
        }
        return null
    }

    private fun extractPowerVoltage(text: String): Double? = firstMatch(
        text,
        listOf(
            Regex("""电源电压$GAP{0,6}?$NUM$VOLT"""),
            Regex("""总电压$GAP{0,6}?$NUM$VOLT"""),
            Regex("""电源$GAP{0,8}?$NUM$VOLT"""),
            Regex("""(?<![A-Za-z])U\s*=\s*$NUM$VOLT""")
        )
    )

    /** 只有一个定值电阻且无变阻器时，「电阻为10Ω」式泛称也可对应。 */
    private fun genericResistorValue(
        text: String,
        components: List<CircuitComponent>
    ): Double? {
        if (components.count { it.type == ComponentType.RESISTOR } != 1) return null
        if (components.any { it.type == ComponentType.RHEOSTAT }) return null
        return firstMatch(
            text,
            listOf(Regex("""(?:定值)?电阻$GAP{0,6}?$NUM$OHM"""))
        )
    }

    private fun extractRheostatMax(text: String, labels: List<String>): Double? {
        if (text.isBlank()) return null
        for (label in labels) {
            val esc = Regex.escape(label)
            firstMatch(
                text,
                listOf(
                    // R2最大阻值20Ω / R2的最大电阻为20Ω
                    Regex("""$esc$GAP{0,12}?最大$GAP{0,8}?$NUM$OHM"""),
                    // 铭牌式：R2标有“20Ω 1A”
                    Regex("""$esc$GAP{0,12}?$NUM$OHM\s*\d+(?:\.\d+)?\s*A""")
                )
            )?.let { return it }
        }
        return firstMatch(
            text,
            listOf(
                Regex("""(?:滑动)?变阻器$GAP{0,12}?最大$GAP{0,8}?$NUM$OHM"""),
                Regex("""最大(?:阻值|电阻)$GAP{0,6}?$NUM$OHM"""),
                Regex("""(?:滑动)?变阻器$GAP{0,12}?$NUM$OHM\s*\d+(?:\.\d+)?\s*A""")
            )
        )
    }

    /** 灯泡额定值：标有“6V 3W” / 额定电压6V、额定功率3W。返回 (额定电压, 额定功率)。 */
    private fun extractLampRated(
        text: String,
        labels: List<String>
    ): Pair<Double?, Double?>? {
        if (text.isBlank()) return null
        val pairPatterns = mutableListOf<Regex>()
        for (label in labels) {
            val esc = Regex.escape(label)
            pairPatterns += Regex("""$esc$GAP{0,12}?$NUM$VOLT[\s,，、/]*$NUM$WATT""")
        }
        pairPatterns += Regex("""(?:小灯泡|灯泡)$GAP{0,12}?$NUM$VOLT[\s,，、/]*$NUM$WATT""")
        pairPatterns += Regex("""$NUM$VOLT[\s,，、/]+$NUM$WATT""")
        for (p in pairPatterns) {
            val m = p.find(text) ?: continue
            val v = m.groupValues.getOrNull(1)?.toDoubleOrNull()
            val w = m.groupValues.getOrNull(2)?.toDoubleOrNull()
            if (v != null && v > 0.0 && w != null && w > 0.0) return v to w
        }
        val v = firstMatch(
            text, listOf(Regex("""额定电压$GAP{0,6}?$NUM$VOLT"""))
        )
        val w = firstMatch(
            text, listOf(Regex("""额定功率$GAP{0,6}?$NUM$WATT"""))
        )
        return if (v == null && w == null) null else v to w
    }

    // ==================== 电压表误串联修正 ====================

    /**
     * 电压表串联检测与修正。
     *
     * 判据：电压表两端在「去掉所有电压表和电源」的图里不连通（即它不是
     * 并联在任何元件/网络两端，而是桥接在通路中间），且两端所在侧分别
     * 含电源正/负极（强判据，主回路被它截断）；或两端节点度数均 <=2、
     * 至少一侧含电源极、两侧都连着其他元件（弱判据，两只电压表同时
     * 误串联时中间段不含电源极）。强判据只要求至少一端度数 <=2：
     * 案例中 V1 串在 R1 与 R2 之间时，R2 侧节点还挂着并联的 V2，
     * 度数为 3，严格双端 <=2 会漏检。
     *
     * 修正：按标号数字找被测负载（V1->R1），合并电压表原两端节点恢复
     * 主回路，电压表改接被测元件两端；找不到被测元件只点名提示。
     * 电压表直接并联在电源两端是合法接法，不处理。
     */
    private fun fixSeriesVoltmeters(
        components: List<CircuitComponent>,
        groundNodeId: String,
        uncertainties: MutableList<String>
    ): Pair<List<CircuitComponent>, String> {
        var comps = components
        var ground = groundNodeId
        val voltmeterIds = comps.filter { it.type == ComponentType.VOLTMETER }.map { it.id }
        for (id in voltmeterIds) {
            val v = comps.firstOrNull { it.id == id } ?: continue
            if (v.nodeA == v.nodeB) continue
            val powers = comps.filter { it.type == ComponentType.POWER_SOURCE }
            if (powers.isEmpty()) break
            if (powers.any { setOf(it.nodeA, it.nodeB) == setOf(v.nodeA, v.nodeB) }) continue
            val deg = degrees(comps)
            val degA = deg[v.nodeA] ?: 0
            val degB = deg[v.nodeB] ?: 0
            val backbone = comps.filter {
                it.type != ComponentType.VOLTMETER && it.type != ComponentType.POWER_SOURCE
            }
            val sideA = reachable(backbone, v.nodeA)
            if (v.nodeB in sideA) continue // 两端另有通路：并联在某元件/网络两端，合法
            val sideB = reachable(backbone, v.nodeB)
            val posNodes = powers.map { it.nodeA }.toSet()
            val negNodes = powers.map { it.nodeB }.toSet()
            val strong = (sideA.any { it in posNodes } && sideB.any { it in negNodes }) ||
                (sideA.any { it in negNodes } && sideB.any { it in posNodes })
            val weak = degA <= 2 && degB <= 2 && sideA.size > 1 && sideB.size > 1 &&
                (sideA + sideB).any { it in posNodes || it in negNodes }
            if (!strong && !weak) continue
            if (strong && degA > 2 && degB > 2) continue
            val load = findMeasuredLoad(comps, v)
            if (load == null) {
                uncertainties += "${displayName(v)}似乎串联在电路中，" +
                    "电压表应并联在被测元件两端，请核对它的接法"
                continue
            }
            // 合并电压表原两端节点，恢复被它截断的主回路（ground 优先作保留名）。
            val canonical = when {
                v.nodeA == ground -> v.nodeA
                v.nodeB == ground -> v.nodeB
                else -> v.nodeA
            }
            val other = if (canonical == v.nodeA) v.nodeB else v.nodeA
            comps = comps.map { c ->
                c.copy(
                    nodeA = if (c.nodeA == other) canonical else c.nodeA,
                    nodeB = if (c.nodeB == other) canonical else c.nodeB
                )
            }
            if (ground == other) ground = canonical
            val loadAfter = comps.first { it.id == load.id }
            comps = comps.map { c ->
                if (c.id == v.id) {
                    c.copy(
                        nodeA = loadAfter.nodeA,
                        nodeB = loadAfter.nodeB,
                        confidence = min(c.confidence, FILLED_CONFIDENCE_CAP)
                    )
                } else {
                    c
                }
            }
            uncertainties += "${displayName(v)}原先串联在电路中，已自动改接为并联在" +
                "${displayName(load)}两端，请核对"
        }
        return comps to ground
    }

    /** 按标号数字找被测负载：V1->R1（优先同数字定值电阻，其次同数字灯泡/变阻器）。 */
    private fun findMeasuredLoad(
        components: List<CircuitComponent>,
        voltmeter: CircuitComponent
    ): CircuitComponent? {
        val loads = components.filter {
            it.type == ComponentType.RESISTOR ||
                it.type == ComponentType.LAMP ||
                it.type == ComponentType.RHEOSTAT
        }
        val digit = Regex("""\d+""")
            .findAll(voltmeter.label + " " + voltmeter.id)
            .lastOrNull()?.value
        if (digit == null) return loads.singleOrNull()
        return loads.firstOrNull {
            it.label.equals("R$digit", ignoreCase = true) ||
                it.id.equals("R$digit", ignoreCase = true)
        } ?: loads.firstOrNull { load ->
            Regex("""\d+""").findAll(load.label + " " + load.id)
                .lastOrNull()?.value == digit
        }
    }

    // ==================== 短路类检查 ====================

    /** 导线直接跨电源/跨负载：移除并提示（其余短路通路只提示，见 [checkShortPaths]）。 */
    private fun removeShortingWires(
        components: List<CircuitComponent>,
        uncertainties: MutableList<String>
    ): List<CircuitComponent> {
        val powers = components.filter { it.type == ComponentType.POWER_SOURCE }
        val loads = components.filter {
            it.type == ComponentType.RESISTOR ||
                it.type == ComponentType.LAMP ||
                it.type == ComponentType.RHEOSTAT
        }
        val out = mutableListOf<CircuitComponent>()
        for (c in components) {
            if (c.type != ComponentType.WIRE) {
                out += c
                continue
            }
            val nodes = setOf(c.nodeA, c.nodeB)
            val acrossPower = powers.any { setOf(it.nodeA, it.nodeB) == nodes }
            val acrossLoad = loads.firstOrNull { setOf(it.nodeA, it.nodeB) == nodes }
            when {
                acrossPower -> uncertainties +=
                    "导线${displayName(c)}直接连接在电源两端，会造成短路，已移除，请核对"
                acrossLoad != null -> uncertainties +=
                    "导线${displayName(c)}直接并联在${displayName(acrossLoad)}两端，" +
                    "会把${displayName(acrossLoad)}短接，已移除，请核对"
                else -> out += c
            }
        }
        return out
    }

    /** 电流表并联在负载/电源两端：只点名提示短路风险，不自动改接。返回已提示的电流表 id。 */
    private fun checkAmmeterParallel(
        components: List<CircuitComponent>,
        uncertainties: MutableList<String>
    ): Set<String> {
        val flagged = mutableSetOf<String>()
        val loads = components.filter {
            it.type == ComponentType.RESISTOR ||
                it.type == ComponentType.LAMP ||
                it.type == ComponentType.RHEOSTAT
        }
        val powers = components.filter { it.type == ComponentType.POWER_SOURCE }
        for (a in components.filter { it.type == ComponentType.AMMETER }) {
            val nodes = setOf(a.nodeA, a.nodeB)
            val load = loads.firstOrNull { setOf(it.nodeA, it.nodeB) == nodes }
            when {
                load != null -> {
                    flagged += a.id
                    uncertainties += "电流表${displayName(a)}并联在${displayName(load)}两端，" +
                        "会造成短路，请核对接法（电流表应串联在电路中）"
                }
                powers.any { setOf(it.nodeA, it.nodeB) == nodes } -> {
                    flagged += a.id
                    uncertainties += "电流表${displayName(a)}直接连接在电源两端，" +
                        "会造成短路，请核对接法（电流表应串联在电路中）"
                }
            }
        }
        return flagged
    }

    /**
     * 电源正负极间零电阻通路（闭合开关/电流表/导线/0Ω 元件）：
     * 导线直接跨接的已在 [removeShortingWires] 移除，这里对其余通路
     * 点名整条通路请用户检查；已由电流表并联提示解释的不重复报。
     */
    private fun checkShortPaths(
        components: List<CircuitComponent>,
        flaggedAmmeters: Set<String>,
        uncertainties: MutableList<String>
    ) {
        val zero = components.filter { c ->
            c.type != ComponentType.POWER_SOURCE &&
                c.type != ComponentType.VOLTMETER &&
                c.effectiveResistance() == 0.0
        }
        val reported = mutableSetOf<List<String>>()
        for (power in components.filter { it.type == ComponentType.POWER_SOURCE }) {
            val path = zeroPath(zero, power.nodeA, power.nodeB) ?: continue
            if (path.any { it.id in flaggedAmmeters }) continue
            if (!reported.add(path.map { it.id })) continue
            uncertainties += "电源正负极之间存在只经过" +
                path.joinToString("→") { displayName(it) } +
                "的通路，会造成短路，请检查这条通路的接线"
        }
    }

    /** BFS 找两节点间的零电阻通路，返回通路上的元件序列（无则 null）。 */
    private fun zeroPath(
        zero: List<CircuitComponent>,
        start: String,
        target: String
    ): List<CircuitComponent>? {
        if (start == target) return emptyList()
        val prev = mutableMapOf<String, Pair<String, CircuitComponent>>()
        val queue = ArrayDeque<String>()
        queue.add(start)
        val visited = mutableSetOf(start)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (c in zero) {
                val next = when (cur) {
                    c.nodeA -> c.nodeB
                    c.nodeB -> c.nodeA
                    else -> continue
                }
                if (!visited.add(next)) continue
                prev[next] = cur to c
                if (next == target) {
                    val path = mutableListOf<CircuitComponent>()
                    var node = target
                    while (node != start) {
                        val (p, comp) = prev.getValue(node)
                        path += comp
                        node = p
                    }
                    return path.reversed()
                }
                queue.add(next)
            }
        }
        return null
    }

    // ==================== 孤立 / 悬空 / 回路不闭合 ====================

    private fun checkIsolatedDanglingOpen(
        components: List<CircuitComponent>,
        uncertainties: MutableList<String>
    ) {
        val deg = degrees(components)
        for (c in components) {
            val degA = deg[c.nodeA] ?: 0
            val degB = deg[c.nodeB] ?: 0
            when {
                degA <= 1 && degB <= 1 -> uncertainties +=
                    "「${displayName(c)}」两端都没有连到其他元件，似乎孤立在电路外，请核对"
                degA <= 1 || degB <= 1 -> uncertainties +=
                    "「${displayName(c)}」有一端悬空，没有连到其他元件，请核对接线"
            }
        }
        // 主回路闭合性：电源正负极经非电压表元件（开关断开也算已连接）是否连通。
        val backbone = components.filter {
            it.type != ComponentType.VOLTMETER && it.type != ComponentType.POWER_SOURCE
        }
        val powers = components.filter { it.type == ComponentType.POWER_SOURCE }
        if (powers.any { it.nodeB !in reachable(backbone, it.nodeA) }) {
            uncertainties += "电源正极到负极没有连成闭合回路，请检查各元件连接是否完整"
        }
    }

    // ==================== 工具 ====================

    private fun degrees(components: List<CircuitComponent>): Map<String, Int> {
        val deg = mutableMapOf<String, Int>()
        for (c in components) {
            deg[c.nodeA] = (deg[c.nodeA] ?: 0) + 1
            deg[c.nodeB] = (deg[c.nodeB] ?: 0) + 1
        }
        return deg
    }

    private fun reachable(
        components: List<CircuitComponent>,
        start: String
    ): Set<String> {
        val visited = mutableSetOf(start)
        val queue = ArrayDeque<String>()
        queue.add(start)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (c in components) {
                val next = when (cur) {
                    c.nodeA -> c.nodeB
                    c.nodeB -> c.nodeA
                    else -> continue
                }
                if (visited.add(next)) queue.add(next)
            }
        }
        return visited
    }

    private fun displayName(c: CircuitComponent): String =
        c.label.ifBlank { c.id }

    private fun fmt(v: Double): String {
        val rounded = round(v * 100.0) / 100.0
        return if (abs(rounded - rounded.toLong()) < 1e-9) {
            rounded.toLong().toString()
        } else {
            rounded.toString().trimEnd('0').trimEnd('.')
        }
    }
}
