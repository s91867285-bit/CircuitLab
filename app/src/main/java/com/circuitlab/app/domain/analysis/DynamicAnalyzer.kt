package com.circuitlab.app.domain.analysis

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.currentFromAToB
import kotlin.math.abs

/**
 * 动态电路分析（纯 Kotlin，不依赖 Android / AI）：把「变化前 / 变化后」的电路与引擎求解结果
 * 对比，生成初中物理推理链。所有数值均来自引擎 [CircuitSolution]，本类只做解释，
 * 不重新求解、不编造数值；求解无效（短路等）时只做定性判断并明确说明。
 *
 * 推理顺序（与初中动态电路题解题步骤一致）：
 * 变化原因（开关通断 / 滑片移动 / 电阻、电源变化）
 *   → 接入电阻变化 → 总电阻变化 → 欧姆定律 I=U/R → 电流变化
 *   → 各元件电压 / 灯泡亮度变化 → 电表示数变化 → 故障判断。
 */
object DynamicAnalyzer {

    private const val EPS = 1e-9

    /**
     * 变化推理链。
     * @param before 变化前电路，[beforeSolution] 其引擎求解结果
     * @param after  变化后电路，[afterSolution] 其引擎求解结果
     * @return 逐条推理（每条一句，可直接逐行展示）；无变化时返回一条说明。
     */
    fun analyze(
        before: Circuit,
        beforeSolution: CircuitSolution,
        after: Circuit,
        afterSolution: CircuitSolution
    ): List<String> {
        val lines = mutableListOf<String>()
        val beforeById = before.components.associateBy { it.id }
        val afterById = after.components.associateBy { it.id }
        val common = after.components.filter { it.id in beforeById }

        // ---------- 1. 变化原因 ----------
        var sliderMoved = false
        var causeFound = false

        for (c in after.components) {
            if (c.id !in beforeById) {
                lines += "接入了${name(c)}，电路连接关系发生改变，需重新判断串并联关系。"
                causeFound = true
            }
        }
        for (c in before.components) {
            if (c.id !in afterById) {
                lines += "移除了${name(c)}，原来经过它的支路被断开。"
                causeFound = true
            }
        }

        for (a in common) {
            val b = beforeById.getValue(a.id)
            when (a.type) {
                ComponentType.SWITCH -> if (b.closed != a.closed) {
                    causeFound = true
                    lines += if (a.closed) {
                        "${prefixedName(a, "开关")}由断开变为闭合：它所在的支路被接通，该支路开始有电流通过。"
                    } else {
                        "${prefixedName(a, "开关")}由闭合变为断开：它所在的支路被切断，该支路电流变为 0；" +
                            "若它是干路开关，则整个电路断路，所有用电器停止工作。"
                    }
                }
                ComponentType.RHEOSTAT -> {
                    val rBefore = b.effectiveResistance() ?: 0.0
                    val rAfter = a.effectiveResistance() ?: 0.0
                    if (abs(b.sliderPosition - a.sliderPosition) > EPS || abs(rBefore - rAfter) > EPS) {
                        sliderMoved = true
                        causeFound = true
                        val pctB = (b.sliderPosition * 100).toInt()
                        val pctA = (a.sliderPosition * 100).toInt()
                        lines += "${prefixedName(a, "滑动变阻器")}的滑片移动（位置 $pctB% → $pctA%），" +
                            "接入电路的电阻由 ${fmt(rBefore)}Ω 变为 ${fmt(rAfter)}Ω，" +
                            "即接入电阻${trendWord(rBefore, rAfter)}。"
                    }
                }
                ComponentType.RESISTOR, ComponentType.LAMP -> {
                    if (abs(b.resistance - a.resistance) > EPS) {
                        causeFound = true
                        lines += "${name(a)}的电阻由 ${fmt(b.resistance)}Ω 变为 ${fmt(a.resistance)}Ω，" +
                            "电阻${trendWord(b.resistance, a.resistance)}。"
                    }
                }
                ComponentType.POWER_SOURCE -> {
                    if (abs(b.voltage - a.voltage) > EPS) {
                        causeFound = true
                        lines += "${prefixedName(a, "电源")}电压由 ${fmt(b.voltage)}V 变为 ${fmt(a.voltage)}V，" +
                            "电源电压${trendWord(b.voltage, a.voltage)}。"
                    }
                }
                else -> Unit
            }
            // 连接关系改变（改接线）
            if (b.nodeA != a.nodeA || b.nodeB != a.nodeB) {
                causeFound = true
                lines += "${name(a)}的接线位置改变，电路的串并联结构随之改变。"
            }
        }

        val faultChanged = beforeSolution.fault != afterSolution.fault
        if (!causeFound && !faultChanged && !solutionsDiffer(beforeSolution, afterSolution)) {
            return listOf("电路没有发生变化，各元件的电压、电流和电表示数保持不变。")
        }

        // ---------- 2. 总电阻 → 欧姆定律 → 干路电流 ----------
        val bothUsable = beforeSolution.fault != CircuitFault.SHORT_CIRCUIT &&
            afterSolution.fault != CircuitFault.SHORT_CIRCUIT &&
            beforeSolution.results.isNotEmpty() && afterSolution.results.isNotEmpty()
        if (bothUsable) {
            val rTotalBefore = totalResistance(before, beforeSolution)
            val rTotalAfter = totalResistance(after, afterSolution)
            val iBefore = mainCurrent(before, beforeSolution)
            val iAfter = mainCurrent(after, afterSolution)
            if (sliderMoved || rTotalBefore != null || rTotalAfter != null) {
                if (rTotalBefore != null && rTotalAfter != null &&
                    abs(rTotalBefore - rTotalAfter) > 1e-6
                ) {
                    lines += "电源电压不变，电路的总电阻由约 ${fmt(rTotalBefore)}Ω 变为约 ${fmt(rTotalAfter)}Ω，" +
                        "总电阻${trendWord(rTotalBefore, rTotalAfter)}。"
                } else if (sliderMoved) {
                    lines += "电源电压不变，接入电阻的变化会使电路总电阻同方向变化。"
                }
            }
            if (iBefore != null && iAfter != null && abs(iBefore - iAfter) > 1e-6) {
                lines += "由欧姆定律 I = U/R（电源电压 U 不变），干路电流由 ${fmt(iBefore)}A 变为 ${fmt(iAfter)}A，" +
                    "电流${trendWord(iBefore, iAfter)}。"
            } else if (sliderMoved) {
                lines += "由欧姆定律 I = U/R 可判断电流的变化方向与总电阻的变化方向相反。"
            }
        }

        // ---------- 3. 各元件电压 / 电流 / 灯泡亮度 ----------
        if (bothUsable) {
            for (a in common) {
                if (a.type == ComponentType.POWER_SOURCE ||
                    a.type == ComponentType.AMMETER || a.type == ComponentType.VOLTMETER ||
                    a.type == ComponentType.WIRE || a.type == ComponentType.SWITCH
                ) continue
                val rb = beforeSolution.results[a.id] ?: continue
                val ra = afterSolution.results[a.id] ?: continue
                val uB = abs(rb.voltage); val uA = abs(ra.voltage)
                val iB = abs(rb.current); val iA = abs(ra.current)
                if (abs(uB - uA) <= 1e-6 && abs(iB - iA) <= 1e-6) {
                    lines += "${name(a)}两端电压（${fmt(uA)}V）和通过它的电流（${fmt(iA)}A）不变" +
                        "（并联支路互不影响，或它两端电压由电源直接决定）。"
                    continue
                }
                val parts = mutableListOf<String>()
                if (abs(uB - uA) > 1e-6) {
                    parts += "两端电压由 ${fmt(uB)}V 变为 ${fmt(uA)}V（${trendWord(uB, uA)}）"
                }
                if (abs(iB - iA) > 1e-6) {
                    parts += "电流由 ${fmt(iB)}A 变为 ${fmt(iA)}A（${trendWord(iB, iA)}）"
                }
                var line = "${name(a)}：" + parts.joinToString("，") + "。"
                if (a.type == ComponentType.LAMP) {
                    val pB = abs(rb.power); val pA = abs(ra.power)
                    line += "实际功率由 ${fmt(pB)}W 变为 ${fmt(pA)}W，灯泡" +
                        when {
                            pA <= EPS -> "熄灭（无电流通过）"
                            pA > pB + 1e-6 -> "变亮"
                            pA < pB - 1e-6 -> "变暗"
                            else -> "亮度不变"
                        } + "（亮度由实际功率决定）。"
                    if (a.ratedPower > EPS && pA > a.ratedPower + 1e-6) {
                        line += "注意：实际功率已超过额定功率 ${fmt(a.ratedPower)}W，灯泡可能被烧坏。"
                    } else if (a.ratedPower > EPS && abs(pA - a.ratedPower) <= 1e-6) {
                        line += "此时实际功率等于额定功率，灯泡正常发光。"
                    }
                }
                lines += line
            }
        }

        // ---------- 4. 电表示数 ----------
        if (bothUsable) {
            for (a in common) {
                if (a.type != ComponentType.AMMETER && a.type != ComponentType.VOLTMETER) continue
                val rb = beforeSolution.results[a.id] ?: continue
                val ra = afterSolution.results[a.id] ?: continue
                if (a.type == ComponentType.AMMETER) {
                    val vB = abs(rb.current); val vA = abs(ra.current)
                    lines += if (abs(vB - vA) <= 1e-6) {
                        "${prefixedName(a, "电流表")}示数不变，仍为 ${fmt(vA)}A（测${meterTarget(after, a)}）。"
                    } else {
                        "${prefixedName(a, "电流表")}示数由 ${fmt(vB)}A 变为 ${fmt(vA)}A，示数${trendWord(vB, vA)}" +
                            "（测${meterTarget(after, a)}）。"
                    }
                } else {
                    val vB = abs(rb.voltage); val vA = abs(ra.voltage)
                    lines += if (abs(vB - vA) <= 1e-6) {
                        "${prefixedName(a, "电压表")}示数不变，仍为 ${fmt(vA)}V（测${meterTarget(after, a)}）。"
                    } else {
                        "${prefixedName(a, "电压表")}示数由 ${fmt(vB)}V 变为 ${fmt(vA)}V，示数${trendWord(vB, vA)}" +
                            "（测${meterTarget(after, a)}）。"
                    }
                }
            }
        }

        // ---------- 5. 故障判断 ----------
        lines += faultLines(before, beforeSolution, after, afterSolution)
        return lines
    }

    /**
     * 结构说明：串并联判断 + 电表测量对象 + 接法提醒。
     * 只看连接关系（不依赖求解结果），识别/编辑后可先展示结构再展示数值。
     */
    fun analyzeStructure(circuit: Circuit): List<String> {
        val lines = mutableListOf<String>()
        val comps = circuit.components
        if (comps.isEmpty()) return listOf("电路中还没有元件。先添加电源和用电器，再用导线连接成回路。")

        val sources = comps.filter { it.type == ComponentType.POWER_SOURCE }
        val loads = comps.filter {
            it.type == ComponentType.RESISTOR || it.type == ComponentType.LAMP ||
                it.type == ComponentType.RHEOSTAT
        }
        if (sources.isEmpty()) {
            lines += "电路中没有电源，用电器不会工作。先接入电源（注意正负极）。"
        } else {
            lines += sources.joinToString("；") {
                "${prefixedName(it, "电源")}电压 ${fmt(it.voltage)}V"
            } + "。"
        }
        if (loads.isEmpty()) {
            lines += "电路中没有用电器（电阻/灯泡/滑动变阻器）；若导线直接连通电源两极，将造成短路。"
        }

        // 串并联判断：以导通支路（电压表、断开的开关视为断开）建图
        val conducting = comps.filter { it.effectiveResistance() != null }
        val degree = HashMap<String, Int>()
        for (c in conducting) {
            degree[c.nodeA] = (degree[c.nodeA] ?: 0) + 1
            degree[c.nodeB] = (degree[c.nodeB] ?: 0) + 1
        }
        val branchNodes = degree.filterValues { it >= 3 }.keys
        // 并联组：用电器接在同一对节点之间
        val parallelGroups = loads.groupBy { setOf(it.nodeA, it.nodeB) }
            .values.filter { it.size >= 2 }

        when {
            loads.size == 1 ->
                lines += "只有一个用电器${name(loads[0])}，它与电源、开关等串联在同一条回路中，" +
                    "通过它的电流就是干路电流，它两端电压等于电源电压（忽略导线/电表分压）。"
            loads.size >= 2 && branchNodes.isEmpty() ->
                lines += "各用电器首尾相接、只有一条电流路径，属于串联电路：" +
                    "电流处处相等，总电压等于各用电器电压之和，总电阻等于各电阻之和（" +
                    loads.joinToString(" + ") { "${name(it)} ${fmt(it.effectiveResistance() ?: 0.0)}Ω" } +
                    " = ${fmt(loads.sumOf { it.effectiveResistance() ?: 0.0 })}Ω）。"
            parallelGroups.isNotEmpty() && parallelGroups.sumOf { it.size } == loads.size &&
                loads.all { setOf(it.nodeA, it.nodeB) == setOf(loads[0].nodeA, loads[0].nodeB) } -> {
                val rs = loads.mapNotNull { it.effectiveResistance() }.filter { it > EPS }
                val eq = if (rs.size == loads.size && rs.isNotEmpty()) {
                    "，等效电阻约 ${fmt(1.0 / rs.sumOf { r -> 1.0 / r })}Ω"
                } else ""
                lines += "各用电器两端分别连在一起，属于并联电路：" +
                    "各支路电压相等（等于电源电压），干路电流等于各支路电流之和$eq。"
            }
            loads.size >= 2 -> {
                lines += "电路中存在电流分叉点，属于混联（串并联混合）电路：" +
                    "先找出并联部分求等效电阻，再与串联部分相加，最后用欧姆定律求干路电流。"
                for (g in parallelGroups) {
                    lines += g.joinToString("、") { name(it) } +
                        "接在相同的两个节点之间，彼此并联，它们两端电压相等。"
                }
            }
        }

        // 开关状态
        for (s in comps.filter { it.type == ComponentType.SWITCH }) {
            lines += if (s.closed) "${prefixedName(s, "开关")}闭合，它所在的支路接通。"
            else "${prefixedName(s, "开关")}断开，它所在的支路无电流；若为干路开关，整个电路断路。"
        }

        // 电表测量对象 + 接法提醒
        for (m in comps.filter {
            it.type == ComponentType.AMMETER || it.type == ComponentType.VOLTMETER
        }) {
            if (m.type == ComponentType.AMMETER) {
                lines += "${prefixedName(m, "电流表")}串联在电路中，测${meterTarget(circuit, m)}；" +
                    "电流表电阻近似为 0，绝不能直接并联在电源或用电器两端，否则短路。"
                val parallelWith = comps.firstOrNull {
                    it.id != m.id && setOf(it.nodeA, it.nodeB) == setOf(m.nodeA, m.nodeB) &&
                        (it.type == ComponentType.POWER_SOURCE || it in loads)
                }
                if (parallelWith != null) {
                    lines += "警告：${prefixedName(m, "电流表")}与${name(parallelWith)}并联，相当于导线短接，" +
                        "会造成短路，必须改成串联。"
                }
            } else {
                lines += "${prefixedName(m, "电压表")}并联接入，测${meterTarget(circuit, m)}；" +
                    "电压表电阻近似无穷大，所在支路几乎无电流。"
                // 电压表串联在唯一回路中：去掉它后其两节点在导通图中不再连通，且它与用电器共节点链
                val onlyPath = !connectedWithout(circuit, m.nodeA, m.nodeB, excludeId = m.id)
                val touchesLoad = comps.any {
                    it.id != m.id && it in loads && (it.nodeA == m.nodeA || it.nodeB == m.nodeA ||
                        it.nodeA == m.nodeB || it.nodeB == m.nodeB)
                }
                if (onlyPath && touchesLoad && sources.isNotEmpty()) {
                    lines += "提醒：${prefixedName(m, "电压表")}似乎串联在回路中，此时电路近似断路，" +
                        "用电器不工作，电压表示数接近电源电压。"
                }
            }
        }

        // 短路预检（与引擎一致的零电阻通路判断，仅作结构提醒）
        for (s in sources) {
            if (zeroResistancePath(circuit, s.nodeA, s.nodeB)) {
                lines += "警告：${prefixedName(s, "电源")}两极之间存在零电阻通路（导线/闭合开关/电流表直接连通），" +
                    "这是短路，电流会过大并损坏电源，应立即断开并检查接线。"
            }
        }
        return lines
    }

    // ---------------- 内部工具 ----------------

    private fun faultLines(
        before: Circuit,
        beforeSolution: CircuitSolution,
        after: Circuit,
        afterSolution: CircuitSolution
    ): List<String> {
        val lines = mutableListOf<String>()
        when (afterSolution.fault) {
            CircuitFault.SHORT_CIRCUIT -> lines +=
                "故障判断：短路。电源两极被导线（或闭合开关、电流表）直接连通，" +
                    "回路电阻近似为 0，由 I = U/R 电流会非常大，可能烧坏电源和导线，应立即断开开关并改正接线。"
            CircuitFault.OPEN_CIRCUIT -> {
                val openSwitches = after.components.filter {
                    it.type == ComponentType.SWITCH && !it.closed
                }
                lines += "故障判断：断路。电路没有形成闭合回路，各支路电流为 0，用电器不工作" +
                    (if (openSwitches.isNotEmpty()) {
                        "（${openSwitches.joinToString("、") { prefixedName(it, "开关") }}处于断开状态）"
                    } else "（检查导线是否接好、开关是否闭合）") +
                    "。注意：断路时电压表若并联在电源两端，示数仍可为电源电压。"
            }
            CircuitFault.NO_POWER_SOURCE ->
                lines += "故障判断：电路中没有电源，无法形成电流。先接入电源再闭合开关。"
            CircuitFault.UNSUPPORTED ->
                lines += "故障判断：当前连接无法求解（可能有悬空支路或冲突连接），请检查接线是否完整。"
            CircuitFault.NONE -> {
                if (beforeSolution.fault != CircuitFault.NONE) {
                    lines += "故障已消除：电路恢复正常通路，各元件按欧姆定律工作。"
                }
            }
        }
        return lines
    }

    /** 干路电流：取第一个电源的输出电流绝对值；无电源/无结果返回 null。 */
    private fun mainCurrent(circuit: Circuit, solution: CircuitSolution): Double? {
        val source = circuit.components.firstOrNull { it.type == ComponentType.POWER_SOURCE }
            ?: return null
        val r = solution.results[source.id] ?: return null
        // 方向统一走 currentFromAToB（电源结果为输出电流，例外集中处理，见 L02）
        return abs(currentFromAToB(source, r))
    }

    /** 总电阻 = 电源电压 / 干路电流（单电源且有电流时）；否则 null（不编造）。 */
    private fun totalResistance(circuit: Circuit, solution: CircuitSolution): Double? {
        val sources = circuit.components.filter { it.type == ComponentType.POWER_SOURCE }
        if (sources.size != 1) return null
        val i = mainCurrent(circuit, solution) ?: return null
        if (i <= 1e-9) return null
        return abs(sources[0].voltage) / i
    }

    /**
     * 电表测量对象：
     * - 电压表：与它接在相同两节点间的元件（并联对象）；没有则描述为两接线柱间电压。
     * - 电流表：去掉它后电源两极不连通 → 干路电流；否则看相邻用电器 → 该支路电流。
     */
    private fun meterTarget(circuit: Circuit, meter: CircuitComponent): String {
        if (meter.type == ComponentType.VOLTMETER) {
            val parallel = circuit.components.filter {
                it.id != meter.id && setOf(it.nodeA, it.nodeB) == setOf(meter.nodeA, meter.nodeB)
            }
            return when {
                parallel.any { it.type == ComponentType.POWER_SOURCE } -> "电源电压"
                parallel.isNotEmpty() ->
                    parallel.joinToString("、") { name(it) } + "两端的电压"
                else -> "它两个接线柱之间的电压"
            }
        }
        val source = circuit.components.firstOrNull { it.type == ComponentType.POWER_SOURCE }
        if (source != null &&
            !connectedWithout(circuit, source.nodeA, source.nodeB, excludeId = meter.id)
        ) {
            return "干路（总）电流"
        }
        val neighbours = circuit.components.filter {
            it.id != meter.id &&
                (it.type == ComponentType.RESISTOR || it.type == ComponentType.LAMP ||
                    it.type == ComponentType.RHEOSTAT) &&
                (it.nodeA == meter.nodeA || it.nodeB == meter.nodeA ||
                    it.nodeA == meter.nodeB || it.nodeB == meter.nodeB)
        }.distinctBy { it.id }
        return if (neighbours.size == 1) {
            "通过${name(neighbours[0])}的支路电流"
        } else {
            "它所在支路的电流"
        }
    }

    /** 去掉指定元件后，两节点在导通支路（有效电阻非 null）中是否连通。 */
    private fun connectedWithout(
        circuit: Circuit, start: String, target: String, excludeId: String
    ): Boolean {
        if (start == target) return true
        val visited = HashSet<String>(); val queue = ArrayDeque<String>()
        queue.add(start); visited.add(start)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (c in circuit.components) {
                if (c.id == excludeId) continue
                if (c.type == ComponentType.POWER_SOURCE) continue // 电源本身不算外电路通路
                if (c.effectiveResistance() == null) continue
                val next = when (cur) { c.nodeA -> c.nodeB; c.nodeB -> c.nodeA; else -> null }
                    ?: continue
                if (next == target) return true
                if (visited.add(next)) queue.add(next)
            }
        }
        return false
    }

    /** 两节点间是否存在全零电阻通路（导线/闭合开关/电流表），短路判断。 */
    private fun zeroResistancePath(circuit: Circuit, start: String, target: String): Boolean {
        if (start == target) return true
        val visited = HashSet<String>(); val queue = ArrayDeque<String>()
        queue.add(start); visited.add(start)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (c in circuit.components) {
                if (c.type == ComponentType.POWER_SOURCE) continue
                val r = c.effectiveResistance() ?: continue
                if (r > EPS) continue
                val next = when (cur) { c.nodeA -> c.nodeB; c.nodeB -> c.nodeA; else -> null }
                    ?: continue
                if (next == target) return true
                if (visited.add(next)) queue.add(next)
            }
        }
        return false
    }

    private fun solutionsDiffer(a: CircuitSolution, b: CircuitSolution): Boolean {
        if (a.results.keys != b.results.keys) return true
        return a.results.any { (id, r) ->
            val o = b.results[id] ?: return@any true
            abs(r.voltage - o.voltage) > 1e-6 || abs(r.current - o.current) > 1e-6
        }
    }

    private fun trendWord(before: Double, after: Double): String = when {
        after > before + EPS -> "变大"
        after < before - EPS -> "变小"
        else -> "不变"
    }

    /** 元件显示名：优先 label，否则「类型名+id」。 */
    private fun name(c: CircuitComponent): String {
        if (c.label.isNotBlank()) return c.label
        val typeName = when (c.type) {
            ComponentType.POWER_SOURCE -> "电源"
            ComponentType.SWITCH -> "开关"
            ComponentType.RESISTOR -> "电阻"
            ComponentType.LAMP -> "灯泡"
            ComponentType.RHEOSTAT -> "滑动变阻器"
            ComponentType.AMMETER -> "电流表"
            ComponentType.VOLTMETER -> "电压表"
            ComponentType.WIRE -> "导线"
        }
        return "$typeName ${c.id}"
    }

    /**
     * 带类型词的显示名（L16）：label 已含类型词时不再重复前缀，
     * 如 label「电源」→「电源」、「电源1」→「电源1」，label「E」→「电源E」。
     * label 为空时 [name] 已是「类型名 id」，同样不重复。
     */
    private fun prefixedName(c: CircuitComponent, typeWord: String): String {
        val n = name(c)
        return if (n.startsWith(typeWord)) n else typeWord + n
    }

    /** 数值格式化：保留至多 2 位小数，去掉无意义的尾零。 */
    private fun fmt(v: Double): String {
        if (!v.isFinite()) return "—"
        val s = String.format("%.2f", v)
        return s.trimEnd('0').trimEnd('.').ifEmpty { "0" }
    }
}
