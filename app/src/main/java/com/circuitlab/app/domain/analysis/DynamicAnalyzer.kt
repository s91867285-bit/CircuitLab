package com.circuitlab.app.domain.analysis

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.isLoad
import com.circuitlab.app.domain.model.isSource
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
/** 电路连接方式（画布标识用）。 */
enum class CircuitTopology { NONE, INCOMPLETE, SERIES, PARALLEL, MIXED }

/** 串并联标识：标题 + 一句易懂说明 + 并联组（标号列表）。 */
data class TopologyInfo(
    val kind: CircuitTopology,
    val title: String,
    val detail: String,
    val parallelGroups: List<List<String>> = emptyList()
)

object DynamicAnalyzer {

    /**
     * 实时判断串联/并联/混联（V15 画布标识）：只看连接关系，
     * 拓扑一变即重算。没接成回路时明确说还没接通，不硬判串并联；
     * 搭建中必然的未闭合不报故障，只说明状态。
     */
    fun classifyTopology(circuit: Circuit): TopologyInfo {
        val comps = circuit.components
        val loads = comps.filter { it.type.isLoad }
        val sources = comps.filter { it.type.isSource }
        if (comps.isEmpty() || loads.isEmpty()) {
            return TopologyInfo(
                CircuitTopology.NONE, "还没搭电路",
                "放上电源和用电器，再用导线连起来"
            )
        }
        // 导通支路建图（电压表/断开开关视为断开，同 analyzeStructure 口径）
        val conducting = comps.filter { it.effectiveResistance() != null }
        val degree = HashMap<String, Int>()
        val adjacency = HashMap<String, MutableSet<String>>()
        for (c in conducting) {
            val other = if (c.type == ComponentType.SPDT_SWITCH) {
                c.spdtConnectedNode() ?: continue
            } else c.nodeB
            degree[c.nodeA] = (degree[c.nodeA] ?: 0) + 1
            degree[other] = (degree[other] ?: 0) + 1
            adjacency.getOrPut(c.nodeA) { mutableSetOf() } += other
            adjacency.getOrPut(other) { mutableSetOf() } += c.nodeA
        }
        // 回路是否接通：电源两端经导通支路连通，且每个用电器两端都接了线
        val source = sources.firstOrNull()
        val loopClosed = source != null && run {
            val seen = mutableSetOf(source.nodeA)
            val queue = ArrayDeque(listOf(source.nodeA))
            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                for (next in adjacency[node].orEmpty()) {
                    if (seen.add(next)) queue.addLast(next)
                }
            }
            source.nodeB in seen
        }
        val danglingLoad = loads.any {
            (degree[it.nodeA] ?: 0) < 2 || (degree[it.nodeB] ?: 0) < 2
        }
        if (source == null || !loopClosed || danglingLoad) {
            return TopologyInfo(
                CircuitTopology.INCOMPLETE, "还没接成回路",
                if (source == null) "先放上电源，再把用电器连成一圈"
                else "导线还没连成一圈，连通后这里会显示串联还是并联"
            )
        }
        val branchNodes = degree.filterValues { it >= 3 }.keys
        val parallelGroups = loads.groupBy { setOf(it.nodeA, it.nodeB) }
            .values.filter { it.size >= 2 }
        val groupLabels = parallelGroups.map { g -> g.map { name(it) } }
        return when {
            loads.size == 1 -> TopologyInfo(
                CircuitTopology.SERIES, "串联电路",
                "只有一个用电器，电流只有一条路，各处电流相等"
            )
            branchNodes.isEmpty() -> TopologyInfo(
                CircuitTopology.SERIES, "串联电路",
                "首尾相接，电流只有一条路，各处电流相等"
            )
            parallelGroups.isNotEmpty() &&
                loads.all {
                    setOf(it.nodeA, it.nodeB) == setOf(loads[0].nodeA, loads[0].nodeB)
                } -> TopologyInfo(
                CircuitTopology.PARALLEL, "并联电路",
                "各支路两端电压相等，干路电流等于各支路之和",
                groupLabels
            )
            else -> TopologyInfo(
                CircuitTopology.MIXED, "混联电路",
                "既有串联又有并联，先看并联部分再看串联部分",
                groupLabels
            )
        }
    }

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
                lines += "已接入${name(c)}，连接方式已改变，需重新判断串联或并联关系。"
                causeFound = true
            }
        }
        for (c in before.components) {
            if (c.id !in afterById) {
                lines += "已移除${name(c)}，原经过它的支路已断开。"
                causeFound = true
            }
        }

        for (a in common) {
            val b = beforeById.getValue(a.id)
            when (a.type) {
                ComponentType.SWITCH -> if (b.closed != a.closed) {
                    causeFound = true
                    lines += if (a.closed) {
                        "${prefixedName(a, "开关")}由断开变为闭合：该支路接通，开始有电流通过。"
                    } else {
                        "${prefixedName(a, "开关")}由闭合变为断开：该支路被切断，电流为 0；" +
                            "如果它是干路上的开关，整个电路断路，所有用电器均无法工作。"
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
                        lines += "${prefixedName(a, "滑动变阻器")}的滑片位置：$pctB% → $pctA%，" +
                            "接入电路的电阻由 ${fmt(rBefore)}Ω 变为 ${fmt(rAfter)}Ω，" +
                            "即接入电阻${trendWord(rBefore, rAfter)}。"
                    }
                }
                ComponentType.SPDT_SWITCH -> if (b.spdtPosition != a.spdtPosition) {
                    causeFound = true
                    lines += "${prefixedName(a, "单刀双掷开关")}由接通" +
                        "${if (b.spdtPosition == 1) "C" else "B"}路切换为接通" +
                        "${if (a.spdtPosition == 1) "C" else "B"}路：" +
                        "公共端改接另一条支路，原支路电流为 0，新支路开始有电流通过。"
                }
                ComponentType.BATTERY_PACK -> {
                    if (b.batteryCells != a.batteryCells) {
                        causeFound = true
                        lines += "${prefixedName(a, "电池组")}由 ${b.batteryCells} 节" +
                            "（${fmt(b.sourceVoltage())}V）变为 ${a.batteryCells} 节" +
                            "（${fmt(a.sourceVoltage())}V）：电源电压" +
                            "${trendWord(b.sourceVoltage(), a.sourceVoltage())}。"
                    }
                }
                ComponentType.RESISTOR, ComponentType.LAMP, ComponentType.MOTOR,
                ComponentType.BELL, ComponentType.RESISTANCE_BOX, ComponentType.LED -> {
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
            if (b.nodeA != a.nodeA || b.nodeB != a.nodeB || b.nodeC != a.nodeC) {
                causeFound = true
                lines += "${name(a)}的连接位置已改变，需重新判断串联或并联关系。"
            }
        }

        val faultChanged = beforeSolution.fault != afterSolution.fault
        if (!causeFound && !faultChanged && !solutionsDiffer(beforeSolution, afterSolution)) {
            return listOf("电路未发生变化，各元件的电压、电流及电表读数均不变。")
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
                    lines += "电源电压不变，电路总电阻由约 ${fmt(rTotalBefore)}Ω 变为约 ${fmt(rTotalAfter)}Ω，" +
                        "总电阻${trendWord(rTotalBefore, rTotalAfter)}。"
                } else if (sliderMoved) {
                    lines += "电源电压不变：接入电路的电阻增大时总电阻增大，减小时总电阻减小。"
                }
            }
            if (iBefore != null && iAfter != null && abs(iBefore - iAfter) > 1e-6) {
                lines += "由欧姆定律 I=U/R（电源电压不变），" +
                    "干路电流由 ${fmt(iBefore)}A 变为 ${fmt(iAfter)}A，电流${trendWord(iBefore, iAfter)}。"
            } else if (sliderMoved) {
                lines += "由欧姆定律 I=U/R 可知：电源电压不变时，总电阻增大则电流减小，总电阻减小则电流增大。"
            }
        }

        // ---------- 3. 各元件电压 / 电流 / 灯泡亮度 ----------
        if (bothUsable) {
            for (a in common) {
                if (a.type.isSource ||
                    a.type == ComponentType.AMMETER || a.type == ComponentType.VOLTMETER ||
                    a.type == ComponentType.WIRE || a.type == ComponentType.SWITCH ||
                    a.type == ComponentType.SPDT_SWITCH
                ) continue
                val rb = beforeSolution.results[a.id] ?: continue
                val ra = afterSolution.results[a.id] ?: continue
                val uB = abs(rb.voltage); val uA = abs(ra.voltage)
                val iB = abs(rb.current); val iA = abs(ra.current)
                if (abs(uB - uA) <= 1e-6 && abs(iB - iA) <= 1e-6) {
                    lines += "${name(a)}两端电压（${fmt(uA)}V）和通过它的电流（${fmt(iA)}A）都不变" +
                        "（并联各支路互不影响，或其两端电压由电源直接决定）。"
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
                        } + "（亮度由实际功率决定，实际功率越大越亮）。"
                    if (a.ratedPower > EPS && pA > a.ratedPower + 1e-6) {
                        line += "注意：实际功率已超过额定功率${fmt(a.ratedPower)}W，灯泡可能损坏。"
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
                        "${prefixedName(a, "电流表")}读数不变，仍为 ${fmt(vA)}A（测量对象：${meterTarget(after, a)}）。"
                    } else {
                        "${prefixedName(a, "电流表")}读数由 ${fmt(vB)}A 变为 ${fmt(vA)}A，读数${trendWord(vB, vA)}" +
                            "（测量对象：${meterTarget(after, a)}）。"
                    }
                } else {
                    val vB = abs(rb.voltage); val vA = abs(ra.voltage)
                    lines += if (abs(vB - vA) <= 1e-6) {
                        "${prefixedName(a, "电压表")}读数不变，仍为 ${fmt(vA)}V（测量对象：${meterTarget(after, a)}）。"
                    } else {
                        "${prefixedName(a, "电压表")}读数由 ${fmt(vB)}V 变为 ${fmt(vA)}V，读数${trendWord(vB, vA)}" +
                            "（测量对象：${meterTarget(after, a)}）。"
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
        if (comps.isEmpty()) return listOf("电路中尚无元件。请先添加电源和用电器（如灯泡、电阻），再用导线连接成闭合回路。")

        val sources = comps.filter { it.type.isSource }
        val loads = comps.filter { it.type.isLoad }
        if (sources.isEmpty()) {
            lines += "电路中没有电源，用电器无法工作。请接入电源，并注意正、负极不要接反。"
        } else {
            lines += sources.joinToString("；") {
                "${prefixedName(it, "电源")}电压 ${fmt(it.sourceVoltage())}V"
            } + "。电压是使电路中形成电流的原因，电流是电荷定向移动形成的。"
        }
        if (loads.isEmpty()) {
            lines += "电路中没有用电器（如电阻、灯泡、滑动变阻器）；若导线直接连接电源两端，将造成短路，电流急剧增大并可能损坏电源。"
        }

        // 串并联判断：以导通支路（电压表、断开的开关视为断开）建图
        val conducting = comps.filter { it.effectiveResistance() != null }
        val degree = HashMap<String, Int>()
        for (c in conducting) {
            // 单刀双掷只算公共端与当前触点这一条导通支路
            val other = if (c.type == ComponentType.SPDT_SWITCH) {
                c.spdtConnectedNode() ?: continue
            } else c.nodeB
            degree[c.nodeA] = (degree[c.nodeA] ?: 0) + 1
            degree[other] = (degree[other] ?: 0) + 1
        }
        val branchNodes = degree.filterValues { it >= 3 }.keys
        // 并联组：用电器接在同一对节点之间
        val parallelGroups = loads.groupBy { setOf(it.nodeA, it.nodeB) }
            .values.filter { it.size >= 2 }

        when {
            loads.size == 1 ->
                lines += "只有一个用电器${name(loads[0])}，它与电源、开关首尾相接、只有一条电流路径，属于串联；" +
                    "通过它的电流即干路电流，其两端电压等于电源电压（忽略导线和电表的微小电压降）。"
            loads.size >= 2 && branchNodes.isEmpty() ->
                lines += "各用电器首尾相接、只有一条电流路径，属于串联电路：" +
                    "电流处处相等，总电压等于各用电器两端电压之和，总电阻等于各电阻之和（" +
                    loads.joinToString(" + ") { "${name(it)} ${fmt(it.effectiveResistance() ?: 0.0)}Ω" } +
                    " = ${fmt(loads.sumOf { it.effectiveResistance() ?: 0.0 })}Ω）。"
            parallelGroups.isNotEmpty() && parallelGroups.sumOf { it.size } == loads.size &&
                loads.all { setOf(it.nodeA, it.nodeB) == setOf(loads[0].nodeA, loads[0].nodeB) } -> {
                val rs = loads.mapNotNull { it.effectiveResistance() }.filter { it > EPS }
                val eq = if (rs.size == loads.size && rs.isNotEmpty()) {
                    "，等效为一个约 ${fmt(1.0 / rs.sumOf { r -> 1.0 / r })}Ω 的电阻（等效电阻）"
                } else ""
                lines += "各用电器两端分别相连，属于并联电路：" +
                    "各支路两端电压相等（等于电源电压），干路电流等于各支路电流之和$eq。"
            }
            loads.size >= 2 -> {
                lines += "电路中同时存在串联与并联，属于混联电路：" +
                    "先求并联部分的等效电阻，再与串联部分电阻相加，" +
                    "最后由欧姆定律 I=U/R 求干路电流。"
                for (g in parallelGroups) {
                    lines += g.joinToString("、") { name(it) } +
                        "两端接在相同两点之间，彼此并联，两端电压相等。"
                }
            }
        }

        // 开关状态
        for (s in comps.filter { it.type == ComponentType.SWITCH }) {
            lines += if (s.closed) "${prefixedName(s, "开关")}闭合，该支路接通。"
            else "${prefixedName(s, "开关")}断开，该支路无电流；若该开关位于干路，整个电路断路。"
        }
        for (s in comps.filter { it.type == ComponentType.SPDT_SWITCH }) {
            lines += "${prefixedName(s, "单刀双掷开关")}公共端接通" +
                "${if (s.spdtPosition == 1) "右下" else "右上"}路，另一路断开无电流。"
        }
        for (led in comps.filter { it.type == ComponentType.LED }) {
            lines += "${prefixedName(led, "LED")}为单向导通元件（简化模型：" +
                "正向电压超过约 ${fmt(led.ledForwardVoltage)}V 才发光，反向截止）。"
        }

        // 电表测量对象 + 接法提醒
        for (m in comps.filter {
            it.type == ComponentType.AMMETER || it.type == ComponentType.VOLTMETER
        }) {
            if (m.type == ComponentType.AMMETER) {
                lines += "${prefixedName(m, "电流表")}串联接入电路，测量对象是${meterTarget(circuit, m)}；" +
                    "电流表内阻近似为 0，严禁直接并联在电源或用电器两端，否则会造成短路。"
                val parallelWith = comps.firstOrNull {
                    it.id != m.id && setOf(it.nodeA, it.nodeB) == setOf(m.nodeA, m.nodeB) &&
                        (it.type.isSource || it in loads)
                }
                if (parallelWith != null) {
                    lines += "警告：${prefixedName(m, "电流表")}和${name(parallelWith)}并联，" +
                        "电流表内阻近似为 0，相当于用导线将${name(parallelWith)}短接，会造成短路，必须改为串联接入。"
                }
            } else {
                lines += "${prefixedName(m, "电压表")}并联接入，测量对象是${meterTarget(circuit, m)}；" +
                    "电压表内阻很大，通过它的电流近似为 0。"
                // 电压表串联在唯一回路中：去掉它后其两节点在导通图中不再连通，且它与用电器共节点链
                val onlyPath = !connectedWithout(circuit, m.nodeA, m.nodeB, excludeId = m.id)
                val touchesLoad = comps.any {
                    it.id != m.id && it in loads && (it.nodeA == m.nodeA || it.nodeB == m.nodeA ||
                        it.nodeA == m.nodeB || it.nodeB == m.nodeB)
                }
                if (onlyPath && touchesLoad && sources.isNotEmpty()) {
                    lines += "提醒：${prefixedName(m, "电压表")}串联接入了回路，电路近似断路，" +
                        "用电器无法工作，电压表读数接近电源电压。电压表应并联在被测元件两端。"
                }
            }
        }

        // 短路预检（与引擎一致的零电阻通路判断，仅作结构提醒）
        for (s in sources) {
            if (zeroResistancePath(circuit, s.nodeA, s.nodeB)) {
                lines += "警告：${prefixedName(s, "电源")}两端被导线、闭合的开关或电流表直接连接，中间电阻近似为 0，" +
                    "形成短路：电流将急剧增大，可能损坏电源。请立即断开开关并检查接线。"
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
                "故障：短路。电源两端被导线（或闭合的开关、电流表）直接连接，中间电阻近似为 0，" +
                    "由 I=U/R 可知电流将非常大，可能损坏电源和导线。请立即断开开关并改正接线。"
            CircuitFault.OPEN_CIRCUIT -> {
                val openSwitches = after.components.filter {
                    it.type == ComponentType.SWITCH && !it.closed
                }
                lines += "故障：断路。电路未构成闭合回路，各支路均无电流，用电器无法工作" +
                    (if (openSwitches.isNotEmpty()) {
                        "（${openSwitches.joinToString("、") { prefixedName(it, "开关") }}仍处于断开状态）"
                    } else "（请检查导线连接与开关状态）") +
                    "。注意：断路时，若电压表并联在电源两端，其读数仍可等于电源电压。"
            }
            CircuitFault.NO_POWER_SOURCE ->
                lines += "故障：电路中没有电源，无法形成电流。请先接入电源，再闭合开关。"
            CircuitFault.UNSUPPORTED ->
                lines += "故障：当前连接关系无法求解（可能存在未连接的端子或接线错误），请检查接线是否完整。"
            CircuitFault.NONE -> {
                if (beforeSolution.fault != CircuitFault.NONE) {
                    lines += "故障已排除：电路已构成闭合回路，各元件工作状态符合欧姆定律 I=U/R。"
                }
            }
        }
        return lines
    }

    /** 干路电流：取第一个电源的输出电流绝对值；无电源/无结果返回 null。 */
    private fun mainCurrent(circuit: Circuit, solution: CircuitSolution): Double? {
        val source = circuit.components.firstOrNull { it.type.isSource }
            ?: return null
        val r = solution.results[source.id] ?: return null
        // 方向统一走 currentFromAToB（电源结果为输出电流，例外集中处理，见 L02）
        return abs(currentFromAToB(source, r))
    }

    /** 总电阻 = 电源电压 / 干路电流（单电源且有电流时）；否则 null（不编造）。 */
    private fun totalResistance(circuit: Circuit, solution: CircuitSolution): Double? {
        val sources = circuit.components.filter { it.type.isSource }
        if (sources.size != 1) return null
        val i = mainCurrent(circuit, solution) ?: return null
        if (i <= 1e-9) return null
        return abs(sources[0].sourceVoltage()) / i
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
                parallel.any { it.type.isSource } -> "电源电压"
                parallel.isNotEmpty() ->
                    parallel.joinToString("、") { name(it) } + "两端的电压"
                else -> "其两接线柱之间的电压"
            }
        }
        val source = circuit.components.firstOrNull { it.type.isSource }
        if (source != null &&
            !connectedWithout(circuit, source.nodeA, source.nodeB, excludeId = meter.id)
        ) {
            return "干路电流"
        }
        val neighbours = circuit.components.filter {
            it.id != meter.id && it.type.isLoad &&
                (it.nodeA == meter.nodeA || it.nodeB == meter.nodeA ||
                    it.nodeA == meter.nodeB || it.nodeB == meter.nodeB)
        }.distinctBy { it.id }
        return if (neighbours.size == 1) {
            "通过${name(neighbours[0])}所在支路的电流"
        } else {
            "其所在支路的电流"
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
                if (c.type.isSource) continue // 电源本身不算外电路通路
                if (c.effectiveResistance() == null) continue
                val other = if (c.type == ComponentType.SPDT_SWITCH) {
                    c.spdtConnectedNode() ?: continue
                } else c.nodeB
                val next = when (cur) { c.nodeA -> other; other -> c.nodeA; else -> null }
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
                if (c.type.isSource) continue
                val r = c.effectiveResistance() ?: continue
                if (r > EPS) continue
                val other = if (c.type == ComponentType.SPDT_SWITCH) {
                    c.spdtConnectedNode() ?: continue
                } else c.nodeB
                val next = when (cur) { c.nodeA -> other; other -> c.nodeA; else -> null }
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
            ComponentType.MOTOR -> "电动机"
            ComponentType.LED -> "LED发光二极管"
            ComponentType.BELL -> "电铃"
            ComponentType.SPDT_SWITCH -> "单刀双掷开关"
            ComponentType.BATTERY_PACK -> "电池组"
            ComponentType.RESISTANCE_BOX -> "电阻箱"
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
