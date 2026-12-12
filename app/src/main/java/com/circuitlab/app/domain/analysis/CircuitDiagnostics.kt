package com.circuitlab.app.domain.analysis

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.isLoad
import com.circuitlab.app.domain.model.isSource
import kotlin.math.abs
import kotlin.math.round

/**
 * 电路运行时诊断（纯 Kotlin，无 Android 依赖，可离线单测）。
 *
 * 与 recognition/CircuitValidator 的分工：校验器在识别后兜底、会做把握大的
 * 自动修正；本诊断器只读当前 [Circuit] 与引擎 [CircuitSolution]（可空），
 * 逐条指出问题并给出九年级能照着做的解决办法，绝不自动改接线、改数值。
 * 判据尽量与校验器一致（零电阻通路、电压表串联强/弱判据、电流表并联、
 * 悬空/孤立、主回路闭合性），并补上运行时才有的过载与 LED 反接判断
 * （依赖 solution 的实际电压/电流/功率；solution 为空时只做结构诊断）。
 *
 * 新元件（电动机/LED/电铃/单刀双掷/电池组/电阻箱）已适配；所有 when
 * 都带 else 分支，后续再加元件类型也不会让本文件编译失败——未知类型
 * 按普通二端元件参与拓扑判断，不臆测它的额定值。
 */
enum class DiagnosticSeverity {
    /** 严重：短路、电表接法错误、明显超额定，可能损坏元件。UI 红色。 */
    ERROR,

    /** 警告：回路不闭合、悬空、孤立、被短接等，电路不能正常工作。UI 黄色。 */
    WARNING,

    /** 提示：不是错误，如开关断开。UI 黄色，与警告同色但文案明确区分。 */
    HINT
}

enum class DiagnosticKind {
    SHORT_CIRCUIT,      // 电源正负极间零电阻通路
    SOURCE_SHORTED,     // 电源正负极被直接连到同一点
    LOAD_SHORTED,       // 用电器被导线/零电阻支路短接
    OPEN_CIRCUIT,       // 主回路不闭合
    DANGLING_TERMINAL,  // 元件一端悬空
    ISOLATED,           // 元件未接入电源所在回路
    VOLTMETER_SERIES,   // 电压表串联
    AMMETER_PARALLEL,   // 电流表并联
    OVERLOAD,           // 超额定/超量程
    SWITCH_OPEN,        // 开关断开（提示级）
    LED_REVERSED,       // LED 反接不亮
    NO_POWER_SOURCE     // 无电源
}

/**
 * 一条诊断问题。
 * @param componentIds 相关元件（点条目时定位高亮这些元件，第一个为选中项）
 * @param wireIds 相关导线（实验室导线不进 [Circuit] 模型，当前恒为空；
 *        保留字段供调用方将来把导线 id 映射进来时使用）
 */
data class CircuitIssue(
    val kind: DiagnosticKind,
    val severity: DiagnosticSeverity,
    val title: String,
    val detail: String,
    val solution: String,
    val componentIds: List<String> = emptyList(),
    val wireIds: List<String> = emptyList()
)

object CircuitDiagnostics {

    // 常见初中实验器材量程/允许值假设（文案中明说，铭牌不同以铭牌为准）。
    private const val AMMETER_RANGE_A = 3.0     // 电流表常用量程 0–3A
    private const val VOLTMETER_RANGE_V = 15.0  // 电压表常用量程 0–15V
    private const val RHEOSTAT_MAX_CURRENT_A = 2.0 // 滑动变阻器常见允许电流约 2A
    private const val RESISTOR_MAX_POWER_W = 5.0   // 定值电阻明显发热阈值（与参数面板一致）
    private const val LED_MAX_CURRENT_A = 0.1      // LED 电流上限（与参数面板一致）
    private const val SOURCE_MAX_CURRENT_A = 3.0   // 电源输出电流过大阈值（与参数面板一致）

    private const val EPS = 1e-9

    /** 一条拓扑边：元件在两个节点之间的连接（单刀双掷取当前接通的一路）。 */
    private data class Edge(val comp: CircuitComponent, val a: String, val b: String)

    fun diagnose(circuit: Circuit, solution: CircuitSolution? = null): List<CircuitIssue> {
        val comps = circuit.components
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
        if (comps.isEmpty()) return emptyList()

        val issues = mutableListOf<CircuitIssue>()
        val sources = comps.filter { it.type.isSource }
        val peers = nodePeers(comps)
        val connectionEdges = connectionEdges(comps)
        val zeroEdges = zeroEdges(comps)

        // ---- 孤立/悬空先算好，后面多处要用它抑制重复报错 ----
        val groups = connectedGroups(comps)
        val groupOf = HashMap<String, Int>()
        groups.forEachIndexed { index, group -> group.forEach { groupOf[it.id] = index } }
        val groupsWithSource = groups.indices
            .filter { index -> groups[index].any { it.type.isSource } }
            .toSet()
        val isolatedIds = isolatedComponentIds(comps, peers, groups, groupOf, groupsWithSource, sources)
        val danglingByComp = danglingTerminals(comps, peers)
            .filterKeys { it !in isolatedIds }

        // ---- 电源被直接短接（正负极连到同一点，实验室里导线直接跨电源即如此） ----
        var hasSourceShort = false
        for (source in sources) {
            if (source.nodeA == source.nodeB) {
                hasSourceShort = true
                issues += CircuitIssue(
                    kind = DiagnosticKind.SOURCE_SHORTED,
                    severity = DiagnosticSeverity.ERROR,
                    title = "${name(source)}被直接短接",
                    detail = "${name(source)}的正、负极被导线直接连通，中间没有任何用电器，" +
                        "电流会急剧增大，可能损坏电源和导线。",
                    solution = "先断开开关，拆除直接连接正、负极的那根导线，" +
                        "让电流必须经过用电器再回到电源负极。",
                    componentIds = listOf(source.id)
                )
            }
        }

        // ---- 短路：电源正负极间零电阻通路，点名整条通路 ----
        val reportedPaths = mutableSetOf<List<String>>()
        for (source in sources) {
            if (source.nodeA == source.nodeB) continue
            val path = findPath(zeroEdges, source.nodeA, source.nodeB) ?: continue
            if (!reportedPaths.add(path.map { it.id })) continue
            hasSourceShort = true
            val zeroLoad = path.firstOrNull {
                (it.type == ComponentType.RHEOSTAT || it.type == ComponentType.RESISTANCE_BOX) &&
                    (it.effectiveResistance() ?: 1.0) <= EPS
            }
            issues += CircuitIssue(
                kind = DiagnosticKind.SHORT_CIRCUIT,
                severity = DiagnosticSeverity.ERROR,
                title = "电路短路",
                detail = "${name(source)}正、负极之间有一条只经过" +
                    path.joinToString("→") { name(it) } +
                    "的通路，中间没有用电器限制电流，电流会急剧增大，可能损坏电源、导线和电表。",
                solution = "先断开开关，沿这条通路逐段检查，拆除或改接造成短接的导线，" +
                    "确保电流必须经过用电器再回到电源负极。" +
                    if (zeroLoad != null) {
                        "另外注意：${name(zeroLoad)}当前接入电阻为 0，相当于一根导线，" +
                            "闭合开关前先把它的阻值调大。"
                    } else {
                        ""
                    },
                componentIds = path.map { it.id } + source.id
            )
        }

        // ---- 电流表并联 ----
        issues += checkAmmeterParallel(comps, zeroEdges)

        // ---- 电压表串联（判据与 CircuitValidator 一致，但只提示不改接） ----
        val voltmeterSeries = checkVoltmeterSeries(comps, sources, peers, danglingByComp)
        issues += voltmeterSeries

        // ---- 用电器被短接（有电源短路时已被短路条目覆盖，不重复报） ----
        if (!hasSourceShort) {
            issues += checkLoadShorted(comps, zeroEdges)
        }

        // ---- 孤立元件 ----
        for (c in comps) {
            if (c.id !in isolatedIds) continue
            val alone = terminalsOf(c).all { (peers[it] ?: emptySet()).size <= 1 }
            issues += CircuitIssue(
                kind = DiagnosticKind.ISOLATED,
                severity = DiagnosticSeverity.WARNING,
                title = "${name(c)}未接入电路",
                detail = if (alone) {
                    "${name(c)}的两端都没有连到其他元件，它不在任何回路里，不会有电流通过。"
                } else {
                    "${name(c)}与电源所在的回路没有连接，不会有电流通过它。"
                },
                solution = "把${name(c)}的两端分别接入回路（串联进支路，或并联到相应元件两端）；" +
                    "如果不需要它，可以直接删除。",
                componentIds = listOf(c.id)
            )
        }

        // ---- 悬空端 ----
        for (c in comps) {
            val dangling = danglingByComp[c.id] ?: continue
            val spdtDeadThrow = c.type == ComponentType.SPDT_SWITCH &&
                dangling.any { it == selectedTerminalIndex(c) }
            issues += CircuitIssue(
                kind = DiagnosticKind.DANGLING_TERMINAL,
                severity = DiagnosticSeverity.WARNING,
                title = "${name(c)}有一端悬空",
                detail = if (spdtDeadThrow) {
                    "${name(c)}当前接通的触点没有接线，这条支路在这里断开，电路中没有电流。"
                } else {
                    "${name(c)}有一端没有连到其他元件，这条支路在这里断开，电流无法通过。"
                },
                solution = if (spdtDeadThrow) {
                    "给当前接通的触点补接导线，或者把开关拨到已经接好的另一路。"
                } else {
                    "沿导线检查到${name(c)}的悬空端，把它连到回路中相邻元件的端子上，" +
                        "注意不要把导线直接跨到电源两端。"
                },
                componentIds = listOf(c.id)
            )
        }

        // ---- 主回路不闭合 ----
        if (sources.isNotEmpty() && voltmeterSeries.isEmpty()) {
            for (source in sources) {
                if (source.nodeA == source.nodeB) continue
                // 电源本身孤立时孤立条目已说明，不再叠加一条回路不闭合。
                if (source.id in isolatedIds) continue
                // 只有电源+电压表（测电源电压）没有用电器，不算回路故障。
                val sourceGroup = groups.getOrNull(groupOf[source.id] ?: -1) ?: emptyList()
                if (sourceGroup.none { it.type.isLoad }) continue
                if (reachable(connectionEdges, source.nodeA).contains(source.nodeB)) continue
                val danglingNames = comps
                    .filter { it.id in danglingByComp && groupOf[it.id] == groupOf[source.id] }
                    .map { name(it) }
                issues += CircuitIssue(
                    kind = DiagnosticKind.OPEN_CIRCUIT,
                    severity = DiagnosticSeverity.WARNING,
                    title = "主回路没有闭合",
                    detail = "从${name(source)}正极出发，沿导线走不到负极，电路处于断路状态，" +
                        "用电器不会工作。" +
                        if (danglingNames.isNotEmpty()) {
                            "悬空的位置在：" + danglingNames.joinToString("、") + "。"
                        } else {
                            ""
                        },
                    solution = "从电源正极开始沿导线逐段检查，确认每个元件两端都已连接、" +
                        "导线没有接错端子，直到能回到电源负极为止。",
                    componentIds = listOf(source.id) +
                        comps.filter {
                            it.id in danglingByComp && groupOf[it.id] == groupOf[source.id]
                        }.map { it.id }
                )
            }
        }

        // ---- 无电源（回路本身完整时才报；还在搭建中由孤立/悬空条目说明） ----
        if (sources.isEmpty() && isolatedIds.isEmpty() && danglingByComp.isEmpty()) {
            issues += CircuitIssue(
                kind = DiagnosticKind.NO_POWER_SOURCE,
                severity = DiagnosticSeverity.WARNING,
                title = "电路中没有电源",
                detail = "当前连接里没有电源或电池组，即使回路闭合也不会形成电流。",
                solution = "添加一个电源或电池组接入回路，注意正、负极方向，" +
                    "并确认开关和用电器都在同一条回路里。",
                componentIds = comps.map { it.id }
            )
        }

        // ---- 开关断开（提示级；孤立/悬空的开关已由上面条目说明） ----
        for (c in comps) {
            if (c.type != ComponentType.SWITCH || c.closed) continue
            if (c.id in isolatedIds || c.id in danglingByComp) continue
            issues += CircuitIssue(
                kind = DiagnosticKind.SWITCH_OPEN,
                severity = DiagnosticSeverity.HINT,
                title = "开关${name(c)}断开",
                detail = "开关${name(c)}处于断开状态，它所在的支路电流为 0。" +
                    "这不是故障，只是电路还没有接通。",
                solution = "需要用电器工作时闭合开关${name(c)}；闭合前先确认回路中" +
                    "没有短路、滑动变阻器阻值在较大位置。",
                componentIds = listOf(c.id)
            )
        }

        // ---- 依赖求解结果的判断：过载 / LED 反接 ----
        if (solution != null && solution.fault != CircuitFault.SHORT_CIRCUIT) {
            issues += checkOverloads(comps, solution)
            issues += checkLedReversed(comps, solution)
        }

        return issues
            .distinctBy { it.kind to it.componentIds }
            .sortedBy { it.severity.ordinal }
    }

    // ==================== 电流表并联 ====================

    private fun checkAmmeterParallel(
        comps: List<CircuitComponent>,
        zeroEdges: List<Edge>
    ): List<CircuitIssue> {
        val out = mutableListOf<CircuitIssue>()
        for (a in comps.filter { it.type == ComponentType.AMMETER }) {
            if (a.nodeA == a.nodeB) continue // 两端同一点由短接类判断处理
            val nodes = setOf(a.nodeA, a.nodeB)
            val directLoad = comps.firstOrNull {
                it.id != a.id && it.type.isLoad && setOf(it.nodeA, it.nodeB) == nodes
            }
            val directSource = comps.firstOrNull {
                it.type.isSource && setOf(it.nodeA, it.nodeB) == nodes
            }
            // 并联在一条零电阻支路（导线/闭合开关等）两端，同样把那段电路短接。
            val zeroPath = if (directLoad == null && directSource == null) {
                findPath(zeroEdges.filter { it.comp.id != a.id }, a.nodeA, a.nodeB)
            } else {
                null
            }
            when {
                directSource != null -> out += CircuitIssue(
                    kind = DiagnosticKind.AMMETER_PARALLEL,
                    severity = DiagnosticSeverity.ERROR,
                    title = "电流表${name(a)}直接接在电源两端",
                    detail = "电流表内阻近似为 0，直接并联在${name(directSource)}两端" +
                        "相当于把电源短路，电流会急剧增大，可能烧坏电流表和电源。",
                    solution = "把电流表${name(a)}从电源两端拆下，串联接入要测电流的支路，" +
                        "电流从正接线柱流入、负接线柱流出。",
                    componentIds = listOf(a.id, directSource.id)
                )
                directLoad != null -> out += CircuitIssue(
                    kind = DiagnosticKind.AMMETER_PARALLEL,
                    severity = DiagnosticSeverity.ERROR,
                    title = "电流表${name(a)}并联在${name(directLoad)}两端",
                    detail = "电流表内阻近似为 0，并联后电流几乎全部从电流表通过，" +
                        "${name(directLoad)}被短接不能工作，电流表也可能因电流过大损坏。",
                    solution = "把电流表${name(a)}改成与${name(directLoad)}串联，" +
                        "让被测电流全部流过电流表，电流从正接线柱流入、负接线柱流出。",
                    componentIds = listOf(a.id, directLoad.id)
                )
                zeroPath != null -> out += CircuitIssue(
                    kind = DiagnosticKind.AMMETER_PARALLEL,
                    severity = DiagnosticSeverity.ERROR,
                    title = "电流表${name(a)}并联在零电阻支路两端",
                    detail = "电流表${name(a)}两端还连着一条只经过" +
                        zeroPath.joinToString("→") { name(it) } +
                        "的零电阻通路，这段电路被短接，电流分配也不再代表被测支路的电流。",
                    solution = "检查电流表${name(a)}两端的接线，拆除多余的并联导线，" +
                        "让电流表只串联在要测电流的支路中。",
                    componentIds = listOf(a.id) + zeroPath.map { it.id }
                )
            }
        }
        return out
    }

    // ==================== 电压表串联 ====================

    /**
     * 判据与 CircuitValidator.fixSeriesVoltmeters 一致（强/弱判据），
     * 区别是运行时只点名提示，不自动改接。电压表直接并联在电源两端
     * 是合法接法；一端悬空的电压表由悬空条目说明，不在这里重复报。
     */
    private fun checkVoltmeterSeries(
        comps: List<CircuitComponent>,
        sources: List<CircuitComponent>,
        peers: Map<String, Set<String>>,
        danglingByComp: Map<String, List<Int>>
    ): List<CircuitIssue> {
        if (sources.isEmpty()) return emptyList()
        val out = mutableListOf<CircuitIssue>()
        val backbone = connectionEdges(comps.filter {
            it.type != ComponentType.VOLTMETER && !it.type.isSource
        })
        val posNodes = sources.map { it.nodeA }.toSet()
        val negNodes = sources.map { it.nodeB }.toSet()
        for (v in comps.filter { it.type == ComponentType.VOLTMETER }) {
            if (v.nodeA == v.nodeB) continue
            if (v.id in danglingByComp) continue
            if (sources.any { setOf(it.nodeA, it.nodeB) == setOf(v.nodeA, v.nodeB) }) continue
            val sideA = reachable(backbone, v.nodeA)
            if (v.nodeB in sideA) continue // 两端另有通路：并联在某元件/网络两端，合法
            val sideB = reachable(backbone, v.nodeB)
            val strong = (sideA.any { it in posNodes } && sideB.any { it in negNodes }) ||
                (sideA.any { it in negNodes } && sideB.any { it in posNodes })
            val degA = (peers[v.nodeA] ?: emptySet()).size
            val degB = (peers[v.nodeB] ?: emptySet()).size
            val weak = degA <= 2 && degB <= 2 && sideA.size > 1 && sideB.size > 1 &&
                (sideA + sideB).any { it in posNodes || it in negNodes }
            if (!strong && !weak) continue
            if (strong && degA > 2 && degB > 2) continue
            out += CircuitIssue(
                kind = DiagnosticKind.VOLTMETER_SERIES,
                severity = DiagnosticSeverity.WARNING,
                title = "电压表${name(v)}串联在电路中",
                detail = "电压表内阻很大，近似断路。串联进回路后电路电流近似为 0，" +
                    "用电器不会工作，电压表示数接近电源电压。",
                solution = "把电压表${name(v)}从回路中拆下，改成并联在被测元件两端，" +
                    "正接线柱接在靠近电源正极的一侧，负接线柱接在靠近电源负极的一侧。",
                componentIds = listOf(v.id)
            )
        }
        return out
    }

    // ==================== 用电器被短接 ====================

    private fun checkLoadShorted(
        comps: List<CircuitComponent>,
        zeroEdges: List<Edge>
    ): List<CircuitIssue> {
        val out = mutableListOf<CircuitIssue>()
        for (c in comps) {
            if (!c.type.isLoad) continue
            // 本身就是零电阻状态（变阻器滑到 0、电阻箱 0Ω）不算被短接，
            // 它造成的短路已由短路条目点名。
            val own = c.effectiveResistance()
            if (own != null && own <= EPS) continue
            val path = if (c.nodeA == c.nodeB) {
                emptyList()
            } else {
                findPath(zeroEdges.filter { it.comp.id != c.id }, c.nodeA, c.nodeB)
            } ?: continue
            // 被电流表并联短接的已由电流表并联条目说明，不重复报。
            if (path.isNotEmpty() && path.all { it.type == ComponentType.AMMETER }) continue
            out += CircuitIssue(
                kind = DiagnosticKind.LOAD_SHORTED,
                severity = DiagnosticSeverity.WARNING,
                title = "${name(c)}被短接",
                detail = if (path.isEmpty()) {
                    "${name(c)}两端被导线直接连通，电流全部从导线绕过它，" +
                        "${name(c)}不会工作。"
                } else {
                    "${name(c)}两端连着一条只经过" +
                        path.joinToString("→") { name(it) } +
                        "的零电阻通路，电流全部从这条通路绕过，${name(c)}不会工作。"
                },
                solution = "拆除直接并联在${name(c)}两端的导线（或把并联支路的阻值调大），" +
                    "让电流真正流过${name(c)}。",
                componentIds = listOf(c.id) + path.map { it.id }
            )
        }
        return out
    }

    // ==================== 过载 ====================

    private fun checkOverloads(
        comps: List<CircuitComponent>,
        solution: CircuitSolution
    ): List<CircuitIssue> {
        val out = mutableListOf<CircuitIssue>()
        for (c in comps) {
            val r = solution.results[c.id] ?: continue
            if (!r.voltage.isFinite() || !r.current.isFinite() || !r.power.isFinite()) continue
            val u = abs(r.voltage)
            val i = abs(r.current)
            val p = abs(r.power)
            when (c.type) {
                ComponentType.LAMP -> {
                    val overPower = c.ratedPower > EPS && p > c.ratedPower * 1.05
                    val overVoltage = c.ratedVoltage > EPS && u > c.ratedVoltage * 1.2
                    if (overPower || overVoltage) {
                        out += CircuitIssue(
                            kind = DiagnosticKind.OVERLOAD,
                            severity = DiagnosticSeverity.ERROR,
                            title = "灯泡${name(c)}超过额定值",
                            detail = "灯泡${name(c)}额定电压 ${fmt(c.ratedVoltage)}V、" +
                                "额定功率 ${fmt(c.ratedPower)}W，现在两端电压 ${fmt(u)}V、" +
                                "实际功率 ${fmt(p)}W，明显超过额定值，灯丝可能烧断。",
                            solution = "降低电源电压，或串联一个电阻（或把滑动变阻器阻值调大）" +
                                "分走一部分电压，使灯泡两端电压不超过额定电压。",
                            componentIds = listOf(c.id)
                        )
                    }
                }
                ComponentType.AMMETER -> if (i > AMMETER_RANGE_A) {
                    out += CircuitIssue(
                        kind = DiagnosticKind.OVERLOAD,
                        severity = DiagnosticSeverity.ERROR,
                        title = "电流表${name(c)}超过量程",
                        detail = "通过电流表${name(c)}的电流为 ${fmt(i)}A。按初中实验常用" +
                            "0–${fmt(AMMETER_RANGE_A)}A 量程估算已经超量程，指针会打满甚至损坏电表" +
                            "（实际量程以电表铭牌和所选接线柱为准）。",
                        solution = "先断开开关，检查是否有短路或总电阻太小；" +
                            "确认接线无误后增大回路电阻（如调大滑动变阻器）再闭合开关。",
                        componentIds = listOf(c.id)
                    )
                }
                ComponentType.VOLTMETER -> if (u > VOLTMETER_RANGE_V) {
                    out += CircuitIssue(
                        kind = DiagnosticKind.OVERLOAD,
                        severity = DiagnosticSeverity.ERROR,
                        title = "电压表${name(c)}超过量程",
                        detail = "电压表${name(c)}两端电压为 ${fmt(u)}V。按初中实验常用" +
                            "0–${fmt(VOLTMETER_RANGE_V)}V 量程估算已经超量程，可能损坏电表" +
                            "（实际量程以电表铭牌和所选接线柱为准）。",
                        solution = "先断开开关，降低被测电压（减小电源电压或改测电压较小的元件）；" +
                            "若电表有更大量程接线柱，改用更大量程再测。",
                        componentIds = listOf(c.id)
                    )
                }
                ComponentType.RHEOSTAT -> if (i > RHEOSTAT_MAX_CURRENT_A) {
                    out += CircuitIssue(
                        kind = DiagnosticKind.OVERLOAD,
                        severity = DiagnosticSeverity.WARNING,
                        title = "滑动变阻器${name(c)}电流过大",
                        detail = "通过滑动变阻器${name(c)}的电流为 ${fmt(i)}A。" +
                            "初中实验常用滑动变阻器允许电流一般约不超过 " +
                            "${fmt(RHEOSTAT_MAX_CURRENT_A)}A（以铭牌标注为准），" +
                            "电流过大时电阻丝会明显发热甚至烧断。",
                        solution = "把滑片移到阻值较大的位置，或降低电源电压，" +
                            "使通过变阻器的电流降到允许值以内再实验。",
                        componentIds = listOf(c.id)
                    )
                }
                ComponentType.RESISTOR -> if (p > RESISTOR_MAX_POWER_W) {
                    out += CircuitIssue(
                        kind = DiagnosticKind.OVERLOAD,
                        severity = DiagnosticSeverity.WARNING,
                        title = "电阻${name(c)}功率过大",
                        detail = "电阻${name(c)}消耗的功率为 ${fmt(p)}W，实际实验中会明显发热，" +
                            "阻值可能漂移甚至损坏。",
                        solution = "降低电源电压，或换用阻值更大、额定功率更大的电阻，" +
                            "使它消耗的功率降下来。",
                        componentIds = listOf(c.id)
                    )
                }
                ComponentType.LED -> if (r.current > LED_MAX_CURRENT_A) {
                    out += CircuitIssue(
                        kind = DiagnosticKind.OVERLOAD,
                        severity = DiagnosticSeverity.WARNING,
                        title = "LED ${name(c)}电流过大",
                        detail = "通过 LED ${name(c)}的电流为 ${fmt(r.current)}A，" +
                            "一般 LED 允许电流只有约 0.02–0.05A，电流过大可能烧坏 LED。",
                        solution = "给 LED 串联一个限流电阻（阻值按电源电压估算），" +
                            "不要把 LED 直接接在电源两端。",
                        componentIds = listOf(c.id)
                    )
                }
                ComponentType.POWER_SOURCE, ComponentType.BATTERY_PACK ->
                    if (i > SOURCE_MAX_CURRENT_A) {
                        out += CircuitIssue(
                            kind = DiagnosticKind.OVERLOAD,
                            severity = DiagnosticSeverity.WARNING,
                            title = "${name(c)}输出电流过大",
                            detail = "${name(c)}输出电流为 ${fmt(i)}A，已经偏大，" +
                                "说明回路总电阻太小或存在接近短路的接法，电源会明显发热。",
                            solution = "断开开关检查接线，确认没有短接；" +
                                "增大回路电阻（如调大滑动变阻器）后再闭合开关。",
                            componentIds = listOf(c.id)
                        )
                    }
                else -> Unit // 电动机/电铃/电阻箱/开关/导线等无额定数据，不臆测过载
            }
        }
        return out
    }

    // ==================== LED 反接 ====================

    private fun checkLedReversed(
        comps: List<CircuitComponent>,
        solution: CircuitSolution
    ): List<CircuitIssue> {
        val out = mutableListOf<CircuitIssue>()
        for (c in comps.filter { it.type == ComponentType.LED }) {
            val r = solution.results[c.id] ?: continue
            if (!r.voltage.isFinite() || !r.current.isFinite()) continue
            // A 端为正极（阳极）：电压为负且几乎无电流，说明接反了。
            if (r.voltage < -0.3 && abs(r.current) < 1e-3) {
                out += CircuitIssue(
                    kind = DiagnosticKind.LED_REVERSED,
                    severity = DiagnosticSeverity.WARNING,
                    title = "LED ${name(c)}接反了",
                    detail = "LED 只能单向导电。现在 LED ${name(c)}正极一端电势更低，" +
                        "处于反向截止状态，电流近似为 0，所以不会发光。" +
                        if (r.voltage < -5.0) {
                            "反向电压已达 ${fmt(abs(r.voltage))}V，实际 LED 还可能被击穿损坏。"
                        } else {
                            ""
                        },
                    solution = "交换 LED ${name(c)}两端的接线，让正极（长脚一端）朝向" +
                        "电源正极方向，并串联一个限流电阻再通电。",
                    componentIds = listOf(c.id)
                )
            }
        }
        return out
    }

    // ==================== 拓扑工具 ====================

    /** 元件的全部端子节点（单刀双掷三端，其余两端；未知新类型按两端处理）。 */
    private fun terminalsOf(c: CircuitComponent): List<String> = when (c.type) {
        ComponentType.SPDT_SWITCH -> listOfNotNull(c.nodeA, c.nodeB, c.nodeC)
        else -> listOf(c.nodeA, c.nodeB)
    }

    /** 单刀双掷当前接通的触点端子序号（0=A 公共端、1=B、2=C）。 */
    private fun selectedTerminalIndex(c: CircuitComponent): Int =
        if (c.spdtPosition == 1) 2 else 1

    /** 节点 -> 触及该节点的元件 id 集合（判断端子是否悬空）。 */
    private fun nodePeers(comps: List<CircuitComponent>): Map<String, Set<String>> {
        val peers = HashMap<String, MutableSet<String>>()
        for (c in comps) {
            for (node in terminalsOf(c)) {
                peers.getOrPut(node) { mutableSetOf() }.add(c.id)
            }
        }
        return peers
    }

    /**
     * 连接边：判断回路是否连通时用的拓扑。电压表近似断路不算连接；
     * 开关断开也算已连接（断开本身是提示级，不叠加断路报错）；
     * 单刀双掷只算当前接通的一路；电源本身不算边（正负极靠外部回路连通）。
     */
    private fun connectionEdges(comps: List<CircuitComponent>): List<Edge> =
        comps.mapNotNull { c ->
            when {
                c.type.isSource || c.type == ComponentType.VOLTMETER -> null
                c.type == ComponentType.SPDT_SWITCH ->
                    c.spdtConnectedNode()?.let { Edge(c, c.nodeA, it) }
                else -> Edge(c, c.nodeA, c.nodeB)
            }
        }.filter { it.a != it.b }

    /** 零电阻边：等效电阻为 0 的导通支路（闭合开关/电流表/导线/滑到 0 的变阻器等）。 */
    private fun zeroEdges(comps: List<CircuitComponent>): List<Edge> =
        comps.mapNotNull { c ->
            val r = c.effectiveResistance()
            when {
                c.type.isSource || c.type == ComponentType.VOLTMETER -> null
                r == null || !r.isFinite() || r > EPS -> null
                c.type == ComponentType.SPDT_SWITCH ->
                    c.spdtConnectedNode()?.let { Edge(c, c.nodeA, it) }
                else -> Edge(c, c.nodeA, c.nodeB)
            }
        }.filter { it.a != it.b }

    /** 按共享节点划分的连通组（元件为顶点、共享节点即相邻，含电压表/未选触点）。 */
    private fun connectedGroups(comps: List<CircuitComponent>): List<List<CircuitComponent>> {
        val peers = nodePeers(comps)
        val byId = comps.associateBy { it.id }
        val visited = mutableSetOf<String>()
        val groups = mutableListOf<List<CircuitComponent>>()
        for (start in comps) {
            if (!visited.add(start.id)) continue
            val group = mutableListOf<CircuitComponent>()
            val queue = mutableListOf(start)
            var head = 0
            while (head < queue.size) {
                val cur = queue[head++]
                group += cur
                for (node in terminalsOf(cur)) {
                    for (peerId in peers[node] ?: emptySet()) {
                        if (visited.add(peerId)) byId[peerId]?.let { queue += it }
                    }
                }
            }
            groups += group
        }
        return groups
    }

    /**
     * 孤立元件：两端都无人相连；或整组与电源不在同一连通组（浮空子电路）。
     * 无电源时只认前者（整组无电源由无电源条目说明，避免逐个报孤立）。
     * 两端连到同一点的元件是被短接，不是孤立。
     */
    private fun isolatedComponentIds(
        comps: List<CircuitComponent>,
        peers: Map<String, Set<String>>,
        groups: List<List<CircuitComponent>>,
        groupOf: Map<String, Int>,
        groupsWithSource: Set<Int>,
        sources: List<CircuitComponent>
    ): Set<String> {
        val out = mutableSetOf<String>()
        for (c in comps) {
            if (c.nodeA == c.nodeB && c.type != ComponentType.SPDT_SWITCH) continue
            val alone = terminalsOf(c).all { (peers[it] ?: emptySet()).size <= 1 }
            val floatingGroup = sources.isNotEmpty() &&
                groupOf[c.id] !in groupsWithSource &&
                (groups.getOrNull(groupOf[c.id] ?: -1)?.size ?: 0) > 1
            if (alone || floatingGroup) out += c.id
        }
        return out
    }

    /**
     * 悬空端子：元件 id -> 悬空端子序号列表。单刀双掷只看公共端与当前
     * 接通的触点（未选触点没接线是正常用法，不报）；位置指向未接的
     * C 端（nodeC 为空）也算悬空。
     */
    private fun danglingTerminals(
        comps: List<CircuitComponent>,
        peers: Map<String, Set<String>>
    ): Map<String, List<Int>> {
        val out = HashMap<String, MutableList<Int>>()
        for (c in comps) {
            if (c.nodeA == c.nodeB && c.type != ComponentType.SPDT_SWITCH) continue
            val indices = if (c.type == ComponentType.SPDT_SWITCH) {
                listOf(0, selectedTerminalIndex(c))
            } else {
                listOf(0, 1)
            }
            for (index in indices) {
                val node = when (index) {
                    0 -> c.nodeA
                    2 -> c.nodeC
                    else -> c.nodeB
                }
                val dangling = node == null || (peers[node] ?: emptySet()).size <= 1
                if (dangling) out.getOrPut(c.id) { mutableListOf() }.add(index)
            }
        }
        return out
    }

    private fun reachable(edges: List<Edge>, start: String): Set<String> {
        val visited = mutableSetOf(start)
        val queue = mutableListOf(start)
        var head = 0
        while (head < queue.size) {
            val cur = queue[head++]
            for (e in edges) {
                val next = when (cur) {
                    e.a -> e.b
                    e.b -> e.a
                    else -> continue
                }
                if (visited.add(next)) queue += next
            }
        }
        return visited
    }

    /** BFS 找两节点间的一条通路，返回通路上的元件序列（无则 null）。 */
    private fun findPath(
        edges: List<Edge>,
        start: String,
        target: String
    ): List<CircuitComponent>? {
        if (start == target) return emptyList()
        val prev = HashMap<String, Pair<String, CircuitComponent>>()
        val visited = mutableSetOf(start)
        val queue = mutableListOf(start)
        var head = 0
        while (head < queue.size) {
            val cur = queue[head++]
            for (e in edges) {
                val next = when (cur) {
                    e.a -> e.b
                    e.b -> e.a
                    else -> continue
                }
                if (!visited.add(next)) continue
                prev[next] = cur to e.comp
                if (next == target) {
                    val path = mutableListOf<CircuitComponent>()
                    var node = target
                    while (node != start) {
                        val step = prev.getValue(node)
                        path += step.second
                        node = step.first
                    }
                    return path.reversed()
                }
                queue += next
            }
        }
        return null
    }

    /** 显示名：优先标号，标号为空时用类型名+id，避免文案里出现裸 id。 */
    private fun name(c: CircuitComponent): String {
        val label = c.label.trim()
        return if (label.isNotEmpty()) label else typeName(c.type)
    }

    private fun typeName(type: ComponentType): String = when (type) {
        ComponentType.POWER_SOURCE -> "电源"
        ComponentType.BATTERY_PACK -> "电池组"
        ComponentType.SWITCH -> "开关"
        ComponentType.SPDT_SWITCH -> "单刀双掷开关"
        ComponentType.RESISTOR -> "电阻"
        ComponentType.LAMP -> "灯泡"
        ComponentType.RHEOSTAT -> "滑动变阻器"
        ComponentType.AMMETER -> "电流表"
        ComponentType.VOLTMETER -> "电压表"
        ComponentType.WIRE -> "导线"
        ComponentType.MOTOR -> "电动机"
        ComponentType.LED -> "LED"
        ComponentType.BELL -> "电铃"
        ComponentType.RESISTANCE_BOX -> "电阻箱"
        else -> "元件"
    }

    private fun fmt(v: Double): String {
        if (!v.isFinite()) return "—"
        val rounded = round(v * 100.0) / 100.0
        return if (abs(rounded - rounded.toLong()) < 1e-9) {
            rounded.toLong().toString()
        } else {
            rounded.toString().trimEnd('0').trimEnd('.')
        }
    }
}
