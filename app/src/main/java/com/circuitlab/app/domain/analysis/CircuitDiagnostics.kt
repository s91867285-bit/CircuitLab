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
 * 逐条指出真故障并给出九年级能照着做的解决办法，绝不自动改接线、改数值。
 *
 * 只报真故障（袁总 V10 澄清）：刚放一个元件必然「未接入电路」，一步步
 * 放元件、连导线本来就是搭建过程，未接入/孤立/悬空/回路未闭合/无电源/
 * 开关断开这类搭建中必然状态一律不进问题列表、不触发警示。警示只报
 * 形成电路后的真故障：短路、电压表串联、电流表并联、用电器被短接、
 * 过载超量程、LED 接反。文案一眼懂：一句话说清问题 + 一句话怎么办，
 * 不堆术语（如「短路了：电流太大。断开开关，检查导线有没有直接连在
 * 电源两端」）。
 * 判据尽量与校验器一致（零电阻通路、电压表串联强/弱判据、电流表并联），
 * 并补上运行时才有的过载与 LED 反接判断
 * （依赖 solution 的实际电压/电流/功率；solution 为空时只做结构诊断）。
 *
 * 新元件（电动机/LED/电铃/单刀双掷/电池组/电阻箱）已适配；所有 when
 * 都带 else 分支，后续再加元件类型也不会让本文件编译失败——未知类型
 * 按普通二端元件参与拓扑判断，不臆测它的额定值。
 */
enum class DiagnosticSeverity {
    /** 严重：短路、电表接法错误、明显超额定，可能损坏元件。UI 红色。 */
    ERROR,

    /** 警告：电压表串联、用电器被短接、LED 接反等真故障。UI 黄色。 */
    WARNING,

    /** 提示级（V10 起诊断器不再产生，仅保留兼容）。 */
    HINT
}

enum class DiagnosticKind {
    SHORT_CIRCUIT,      // 真故障：电源正负极间零电阻通路
    SOURCE_SHORTED,     // 真故障：电源正负极被直接连到同一点
    LOAD_SHORTED,       // 真故障：用电器被导线/零电阻支路短接
    VOLTMETER_SERIES,   // 真故障：电压表串联
    AMMETER_PARALLEL,   // 真故障：电流表并联
    OVERLOAD,           // 真故障：超额定/超量程
    LED_REVERSED,       // 真故障：LED 反接不亮

    // 以下为搭建中必然状态，V10 起不再产生（保留枚举值只为兼容
    // 旧引用）：未接入、悬空、回路未闭合、无电源、开关断开都
    // 不是问题，绝不进诊断列表、不触发警示。
    OPEN_CIRCUIT,
    DANGLING_TERMINAL,
    ISOLATED,
    SWITCH_OPEN,
    NO_POWER_SOURCE
}

/** 会触发警示的真故障种类集合（与搭建中状态严格区分）。 */
val DIAGNOSTIC_FAULT_KINDS: Set<DiagnosticKind> = setOf(
    DiagnosticKind.SHORT_CIRCUIT,
    DiagnosticKind.SOURCE_SHORTED,
    DiagnosticKind.LOAD_SHORTED,
    DiagnosticKind.VOLTMETER_SERIES,
    DiagnosticKind.AMMETER_PARALLEL,
    DiagnosticKind.OVERLOAD,
    DiagnosticKind.LED_REVERSED
)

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

        // 悬空只作电压表串联判据的内部抑制（一端没接上的电压表
        // 还在搭建中，不报串联），本身永不进问题列表。
        val danglingByComp = danglingTerminals(comps, peers)

        // ---- 电源被直接短接（正负极连到同一点，实验室里导线直接跨电源即如此） ----
        var hasSourceShort = false
        for (source in sources) {
            if (source.nodeA == source.nodeB) {
                hasSourceShort = true
                issues += CircuitIssue(
                    kind = DiagnosticKind.SOURCE_SHORTED,
                    severity = DiagnosticSeverity.ERROR,
                    title = "短路了",
                    detail = "导线直接连在${name(source)}的正、负极上，中间没有用电器，电流会太大。",
                    solution = "断开开关，把直接连在电源两端的那根导线拆掉。",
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
                title = "短路了",
                detail = "电流从${name(source)}正极经" +
                    path.joinToString("→") { name(it) } +
                    "直接回到负极，中间没有用电器，电流会太大。",
                solution = "断开开关，检查导线有没有直接连在电源两端，把它拆掉或改接到用电器上。" +
                    if (zeroLoad != null) {
                        "另外，${name(zeroLoad)}现在电阻是 0，相当于一根导线，先把阻值调大。"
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

        // 未接入/孤立/悬空/回路未闭合/无电源/开关断开：搭建中
        // 必然状态，一律不报（见文件头）。此处故意不生成任何条目。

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
                    title = "电流表${name(a)}接错了",
                    detail = "电流表直接接在${name(directSource)}两端，等于把电源短路，电流会太大。",
                    solution = "把电流表拆下来，串联进要测电流的那条支路里。",
                    componentIds = listOf(a.id, directSource.id)
                )
                directLoad != null -> out += CircuitIssue(
                    kind = DiagnosticKind.AMMETER_PARALLEL,
                    severity = DiagnosticSeverity.ERROR,
                    title = "电流表${name(a)}接错了",
                    detail = "电流表并联在${name(directLoad)}两端，电流都从电流表走，${name(directLoad)}不会工作。",
                    solution = "把电流表改成和${name(directLoad)}串联，让电流先流过电流表再进${name(directLoad)}。",
                    componentIds = listOf(a.id, directLoad.id)
                )
                zeroPath != null -> out += CircuitIssue(
                    kind = DiagnosticKind.AMMETER_PARALLEL,
                    severity = DiagnosticSeverity.ERROR,
                    title = "电流表${name(a)}接错了",
                    detail = "电流表两端还连着" +
                        zeroPath.joinToString("→") { name(it) } +
                        "，这段被短路了，测出的电流不对。",
                    solution = "拆掉电流表两端多余的并联导线，只让它串联在要测的那条支路里。",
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
     * 是合法接法；一端还没接上的电压表还在搭建中，不报串联。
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
                title = "电压表${name(v)}接错了",
                detail = "电压表串联在电路里，电流几乎过不去，用电器不会工作。",
                solution = "把电压表拆下来，并联到要测的那个元件两端。",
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
                title = "${name(c)}被导线绕过去了",
                detail = if (path.isEmpty()) {
                    "导线直接连在${name(c)}两端，电流都从导线走，${name(c)}不会工作。"
                } else {
                    "电流从" + path.joinToString("→") { name(it) } +
                        "绕过了${name(c)}，${name(c)}不会工作。"
                },
                solution = "拆掉并联在${name(c)}两端的那根导线，让电流流过${name(c)}。",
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
                            title = "灯泡${name(c)}电压太高了",
                            detail = "灯泡两端现在 ${fmt(u)}V，超过额定 ${fmt(c.ratedVoltage)}V，可能烧坏。",
                            solution = "把电源电压调低，或串联一个电阻分掉一部分电压。",
                            componentIds = listOf(c.id)
                        )
                    }
                }
                ComponentType.AMMETER -> if (i > AMMETER_RANGE_A) {
                    out += CircuitIssue(
                        kind = DiagnosticKind.OVERLOAD,
                        severity = DiagnosticSeverity.ERROR,
                        title = "电流表${name(c)}电流太大了",
                        detail = "现在电流 ${fmt(i)}A，超过常用量程 0–${fmt(AMMETER_RANGE_A)}A，指针会打满。",
                        solution = "断开开关，检查有没有短路，再把电路里的电阻调大。",
                        componentIds = listOf(c.id)
                    )
                }
                ComponentType.VOLTMETER -> if (u > VOLTMETER_RANGE_V) {
                    out += CircuitIssue(
                        kind = DiagnosticKind.OVERLOAD,
                        severity = DiagnosticSeverity.ERROR,
                        title = "电压表${name(c)}电压太高了",
                        detail = "现在电压 ${fmt(u)}V，超过常用量程 0–${fmt(VOLTMETER_RANGE_V)}V，可能损坏电表。",
                        solution = "断开开关，把电源电压调低，或改用更大量程再测。",
                        componentIds = listOf(c.id)
                    )
                }
                ComponentType.RHEOSTAT -> if (i > RHEOSTAT_MAX_CURRENT_A) {
                    out += CircuitIssue(
                        kind = DiagnosticKind.OVERLOAD,
                        severity = DiagnosticSeverity.WARNING,
                        title = "滑动变阻器${name(c)}电流太大了",
                        detail = "现在电流 ${fmt(i)}A，超过常用允许值约 ${fmt(RHEOSTAT_MAX_CURRENT_A)}A（看铭牌），电阻丝会发热。",
                        solution = "把滑片移到阻值较大的位置，或把电源电压调低。",
                        componentIds = listOf(c.id)
                    )
                }
                ComponentType.RESISTOR -> if (p > RESISTOR_MAX_POWER_W) {
                    out += CircuitIssue(
                        kind = DiagnosticKind.OVERLOAD,
                        severity = DiagnosticSeverity.WARNING,
                        title = "电阻${name(c)}太热了",
                        detail = "电阻现在消耗 ${fmt(p)}W，会明显发热，可能损坏。",
                        solution = "把电源电压调低，或换一个阻值更大的电阻。",
                        componentIds = listOf(c.id)
                    )
                }
                ComponentType.LED -> if (r.current > LED_MAX_CURRENT_A) {
                    out += CircuitIssue(
                        kind = DiagnosticKind.OVERLOAD,
                        severity = DiagnosticSeverity.WARNING,
                        title = "LED ${name(c)}电流太大了",
                        detail = "现在电流 ${fmt(r.current)}A，LED 一般只能过约 0.02–0.05A，可能烧坏。",
                        solution = "给 LED 串联一个电阻，不要直接接在电源两端。",
                        componentIds = listOf(c.id)
                    )
                }
                ComponentType.POWER_SOURCE, ComponentType.BATTERY_PACK ->
                    if (i > SOURCE_MAX_CURRENT_A) {
                        out += CircuitIssue(
                            kind = DiagnosticKind.OVERLOAD,
                            severity = DiagnosticSeverity.WARNING,
                            title = "${name(c)}电流太大了",
                            detail = "现在电流 ${fmt(i)}A，电路里的电阻太小，或者接近短路了。",
                            solution = "断开开关检查接线，再把电路里的电阻调大。",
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
                    detail = "LED 只能一个方向通电，现在接反了，所以不会亮。" +
                        if (r.voltage < -5.0) {
                            "反向电压 ${fmt(abs(r.voltage))}V 太高，还可能损坏 LED。"
                        } else {
                            ""
                        },
                    solution = "把 LED 两端的线交换过来，长脚一端朝向电源正极。",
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
     * 开关断开也算已连接（断开是正常状态，不报问题）；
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
