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
                lines += "新接上了${name(c)}，接法变了，要重新看清是串联（一个接一个排队）还是并联（并排分开走）。"
                causeFound = true
            }
        }
        for (c in before.components) {
            if (c.id !in afterById) {
                lines += "拿掉了${name(c)}，原来经过它的那条支路（分开走的一条路）断开了。"
                causeFound = true
            }
        }

        for (a in common) {
            val b = beforeById.getValue(a.id)
            when (a.type) {
                ComponentType.SWITCH -> if (b.closed != a.closed) {
                    causeFound = true
                    lines += if (a.closed) {
                        "${prefixedName(a, "开关")}由断开变为闭合（合上）：它所在的那条路通了，开始有电流（电荷开始流动）通过。"
                    } else {
                        "${prefixedName(a, "开关")}由闭合（合上）变为断开：它所在的那条路被切断，电流变成 0；" +
                            "如果它是干路（还没分开的那段总路）上的开关，整个电路就断路（连不成一圈），所有用电器都不工作了。"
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
                        lines += "${prefixedName(a, "滑动变阻器")}的滑片动了（位置 $pctB% → $pctA%），" +
                            "连进电路的电阻（阻碍电流的程度）由 ${fmt(rBefore)}Ω 变为 ${fmt(rAfter)}Ω，" +
                            "也就是连进来的电阻${trendWord(rBefore, rAfter)}。"
                    }
                }
                ComponentType.RESISTOR, ComponentType.LAMP -> {
                    if (abs(b.resistance - a.resistance) > EPS) {
                        causeFound = true
                        lines += "${name(a)}的电阻（阻碍电流的程度）由 ${fmt(b.resistance)}Ω 变为 ${fmt(a.resistance)}Ω，" +
                            "电阻${trendWord(b.resistance, a.resistance)}。"
                    }
                }
                ComponentType.POWER_SOURCE -> {
                    if (abs(b.voltage - a.voltage) > EPS) {
                        causeFound = true
                        lines += "${prefixedName(a, "电源")}电压由 ${fmt(b.voltage)}V 变为 ${fmt(a.voltage)}V，" +
                            "电源的电压（推动电荷流动的“劲儿”）${trendWord(b.voltage, a.voltage)}。"
                    }
                }
                else -> Unit
            }
            // 连接关系改变（改接线）
            if (b.nodeA != a.nodeA || b.nodeB != a.nodeB) {
                causeFound = true
                lines += "${name(a)}的接线位置变了，是串联还是并联也要重新看。"
            }
        }

        val faultChanged = beforeSolution.fault != afterSolution.fault
        if (!causeFound && !faultChanged && !solutionsDiffer(beforeSolution, afterSolution)) {
            return listOf("电路没有变，每个元件的电压、电流和电表读数都不变。")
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
                    lines += "电源电压不变，整个电路的总电阻（所有阻碍合起来）由约 ${fmt(rTotalBefore)}Ω 变为约 ${fmt(rTotalAfter)}Ω，" +
                        "总电阻${trendWord(rTotalBefore, rTotalAfter)}。"
                } else if (sliderMoved) {
                    lines += "电源电压不变：连进电路的电阻变大，整个电路的总电阻也变大；连进来的变小，总电阻也变小。"
                }
            }
            if (iBefore != null && iAfter != null && abs(iBefore - iAfter) > 1e-6) {
                lines += "用欧姆定律 I=U/R（电流=电压÷电阻，电源电压不变）算，" +
                    "干路电流（还没分开的总电流）由 ${fmt(iBefore)}A 变为 ${fmt(iAfter)}A，电流${trendWord(iBefore, iAfter)}。"
            } else if (sliderMoved) {
                lines += "用欧姆定律 I=U/R（电流=电压÷电阻）能看出：总电阻变大，电流就变小；总电阻变小，电流就变大。两者正好相反。"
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
                    lines += "${name(a)}两端电压（${fmt(uA)}V）和通过它的电流（${fmt(iA)}A）都不变" +
                        "（并联的各条支路互不影响，或者它两头的电压直接由电源决定）。"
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
                    line += "实际功率（它现在每秒用掉的电能）由 ${fmt(pB)}W 变为 ${fmt(pA)}W，灯泡" +
                        when {
                            pA <= EPS -> "熄灭（无电流通过）"
                            pA > pB + 1e-6 -> "变亮"
                            pA < pB - 1e-6 -> "变暗"
                            else -> "亮度不变"
                        } + "（亮不亮由实际功率决定，功率越大越亮）。"
                    if (a.ratedPower > EPS && pA > a.ratedPower + 1e-6) {
                        line += "注意：实际功率已经超过额定功率（正常工作时的功率）${fmt(a.ratedPower)}W，灯泡可能会烧坏。"
                    } else if (a.ratedPower > EPS && abs(pA - a.ratedPower) <= 1e-6) {
                        line += "这时实际功率正好等于额定功率（正常工作时的功率），灯泡正常发光。"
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
                        "${prefixedName(a, "电流表")}读数不变，还是 ${fmt(vA)}A（量的是${meterTarget(after, a)}）。"
                    } else {
                        "${prefixedName(a, "电流表")}读数由 ${fmt(vB)}A 变为 ${fmt(vA)}A，读数${trendWord(vB, vA)}" +
                            "（量的是${meterTarget(after, a)}）。"
                    }
                } else {
                    val vB = abs(rb.voltage); val vA = abs(ra.voltage)
                    lines += if (abs(vB - vA) <= 1e-6) {
                        "${prefixedName(a, "电压表")}读数不变，还是 ${fmt(vA)}V（量的是${meterTarget(after, a)}）。"
                    } else {
                        "${prefixedName(a, "电压表")}读数由 ${fmt(vB)}V 变为 ${fmt(vA)}V，读数${trendWord(vB, vA)}" +
                            "（量的是${meterTarget(after, a)}）。"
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
        if (comps.isEmpty()) return listOf("电路里还没有元件。先放上电源和用电器（灯泡、电阻这些用电的），再用导线连成一圈（这叫回路）。")

        val sources = comps.filter { it.type == ComponentType.POWER_SOURCE }
        val loads = comps.filter {
            it.type == ComponentType.RESISTOR || it.type == ComponentType.LAMP ||
                it.type == ComponentType.RHEOSTAT
        }
        if (sources.isEmpty()) {
            lines += "电路里没有电源，用电器不会工作。先接上电源，注意正极、负极别接反。"
        } else {
            lines += sources.joinToString("；") {
                "${prefixedName(it, "电源")}电压 ${fmt(it.voltage)}V"
            } + "。电压就是推动电荷流动的“劲儿”，电流就是电荷流动的多少。"
        }
        if (loads.isEmpty()) {
            lines += "电路里没有用电器（电阻、灯泡、滑动变阻器这些用电的）；如果导线直接把电源两头连上，就会短路（电流一下子变得很大，会烧坏电源）。"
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
                lines += "只有一个用电器${name(loads[0])}，它和电源、开关一个接一个排队连在同一圈里，这叫串联；" +
                    "通过它的电流就是干路电流（总电流），它两头的电压等于电源电压（导线和电表分走的那一点点电压先忽略）。"
            loads.size >= 2 && branchNodes.isEmpty() ->
                lines += "各用电器首尾相接、只有一条路可走，属于串联电路（一个接一个排队）：" +
                    "电流处处一样大，总电压等于每个用电器电压加起来，总电阻等于各电阻加起来（" +
                    loads.joinToString(" + ") { "${name(it)} ${fmt(it.effectiveResistance() ?: 0.0)}Ω" } +
                    " = ${fmt(loads.sumOf { it.effectiveResistance() ?: 0.0 })}Ω）。"
            parallelGroups.isNotEmpty() && parallelGroups.sumOf { it.size } == loads.size &&
                loads.all { setOf(it.nodeA, it.nodeB) == setOf(loads[0].nodeA, loads[0].nodeB) } -> {
                val rs = loads.mapNotNull { it.effectiveResistance() }.filter { it > EPS }
                val eq = if (rs.size == loads.size && rs.isNotEmpty()) {
                    "，合起来相当于一个约 ${fmt(1.0 / rs.sumOf { r -> 1.0 / r })}Ω 的电阻（这叫等效电阻）"
                } else ""
                lines += "各用电器两头分别连在一起，属于并联电路（并排分开走）：" +
                    "每条支路两头的电压一样大（都等于电源电压），干路电流（总电流）等于各支路电流加起来$eq。"
            }
            loads.size >= 2 -> {
                lines += "电流有分叉的地方，属于混联电路（串联和并联混在一起）：" +
                    "先把并联的那部分合起来算出它相当于多大的电阻，再和串联部分相加，" +
                    "最后用欧姆定律 I=U/R（电流=电压÷电阻）算干路电流（总电流）。"
                for (g in parallelGroups) {
                    lines += g.joinToString("、") { name(it) } +
                        "两头接在相同的地方，彼此并联（并排分开走），它们两头的电压一样大。"
                }
            }
        }

        // 开关状态
        for (s in comps.filter { it.type == ComponentType.SWITCH }) {
            lines += if (s.closed) "${prefixedName(s, "开关")}闭合（合上了），它所在的那条路通了。"
            else "${prefixedName(s, "开关")}断开，它所在的那条路没有电流；如果它是干路上的开关，整个电路就断路（连不成一圈）。"
        }

        // 电表测量对象 + 接法提醒
        for (m in comps.filter {
            it.type == ComponentType.AMMETER || it.type == ComponentType.VOLTMETER
        }) {
            if (m.type == ComponentType.AMMETER) {
                lines += "${prefixedName(m, "电流表")}串联（一个接一个排队）接在电路里，量的是${meterTarget(circuit, m)}；" +
                    "电流表自己的电阻几乎是 0，千万不能直接并排接在电源或用电器两头，那样会短路。"
                val parallelWith = comps.firstOrNull {
                    it.id != m.id && setOf(it.nodeA, it.nodeB) == setOf(m.nodeA, m.nodeB) &&
                        (it.type == ComponentType.POWER_SOURCE || it in loads)
                }
                if (parallelWith != null) {
                    lines += "警告：${prefixedName(m, "电流表")}和${name(parallelWith)}并联（并排接在一起），" +
                        "电流表几乎不阻碍电流，等于用导线把${name(parallelWith)}短接了，会短路，必须改成串联（排队接）。"
                }
            } else {
                lines += "${prefixedName(m, "电压表")}并联（并排）接上，量的是${meterTarget(circuit, m)}；" +
                    "电压表几乎不让电流通过，它所在的那条路几乎没有电流。"
                // 电压表串联在唯一回路中：去掉它后其两节点在导通图中不再连通，且它与用电器共节点链
                val onlyPath = !connectedWithout(circuit, m.nodeA, m.nodeB, excludeId = m.id)
                val touchesLoad = comps.any {
                    it.id != m.id && it in loads && (it.nodeA == m.nodeA || it.nodeB == m.nodeA ||
                        it.nodeA == m.nodeB || it.nodeB == m.nodeB)
                }
                if (onlyPath && touchesLoad && sources.isNotEmpty()) {
                    lines += "提醒：${prefixedName(m, "电压表")}好像串联（排队）接在回路里了，这样电路几乎是断开的，" +
                        "用电器不工作，电压表读数会接近电源电压。电压表应该并排接在被测元件两头。"
                }
            }
        }

        // 短路预检（与引擎一致的零电阻通路判断，仅作结构提醒）
        for (s in sources) {
            if (zeroResistancePath(circuit, s.nodeA, s.nodeB)) {
                lines += "警告：${prefixedName(s, "电源")}两头被导线、合上的开关或电流表直接连上了，中间几乎没有电阻，" +
                    "这是短路：电流会变得很大，会烧坏电源。马上断开开关，检查接线。"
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
                "出问题了：短路。电源两头被导线（或合上的开关、电流表）直接连上，中间几乎没有电阻，" +
                    "用 I=U/R（电流=电压÷电阻）看，电流会非常大，可能烧坏电源和导线。马上断开开关，把线改对。"
            CircuitFault.OPEN_CIRCUIT -> {
                val openSwitches = after.components.filter {
                    it.type == ComponentType.SWITCH && !it.closed
                }
                lines += "出问题了：断路。电路没有连成一圈，各条支路都没有电流，用电器不工作" +
                    (if (openSwitches.isNotEmpty()) {
                        "（${openSwitches.joinToString("、") { prefixedName(it, "开关") }}还断开着）"
                    } else "（检查导线接好了没有、开关合上了没有）") +
                    "。注意：断路时，如果电压表并排接在电源两头，它的读数还是可以等于电源电压。"
            }
            CircuitFault.NO_POWER_SOURCE ->
                lines += "出问题了：电路里没有电源，没有推动电荷的劲儿，就没有电流。先接上电源，再合上开关。"
            CircuitFault.UNSUPPORTED ->
                lines += "出问题了：现在的接法有点乱，我算不出来（可能有线头没接上，或者接错了地方），检查一下接线全不全。"
            CircuitFault.NONE -> {
                if (beforeSolution.fault != CircuitFault.NONE) {
                    lines += "问题解决了：电路又连成一圈了，每个元件都按欧姆定律 I=U/R（电流=电压÷电阻）工作。"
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
                else -> "它两头（两个接线柱之间）的电压"
            }
        }
        val source = circuit.components.firstOrNull { it.type == ComponentType.POWER_SOURCE }
        if (source != null &&
            !connectedWithout(circuit, source.nodeA, source.nodeB, excludeId = meter.id)
        ) {
            return "干路电流（还没分开的总电流）"
        }
        val neighbours = circuit.components.filter {
            it.id != meter.id &&
                (it.type == ComponentType.RESISTOR || it.type == ComponentType.LAMP ||
                    it.type == ComponentType.RHEOSTAT) &&
                (it.nodeA == meter.nodeA || it.nodeB == meter.nodeA ||
                    it.nodeA == meter.nodeB || it.nodeB == meter.nodeB)
        }.distinctBy { it.id }
        return if (neighbours.size == 1) {
            "通过${name(neighbours[0])}的那条支路的电流"
        } else {
            "它所在的那条支路的电流"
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
