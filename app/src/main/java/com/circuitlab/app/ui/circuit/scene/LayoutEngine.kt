package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/** 一个元件的布局结果：中心、矩形、朝向与端子点（全部由输入位置/拓扑推导，无写死坐标）。 */
data class ComponentPlacement(
    val componentId: String,
    val center: ScenePoint,
    val rect: SceneRect,
    val orientation: ComponentOrientation,
    val terminalA: ScenePoint,
    val terminalB: ScenePoint
)

/**
 * 布局引擎（纯逻辑）：
 * - 24dp 网格吸附（[SceneConfig.gridStepDp]）；
 * - 元件最小间距 [SceneConfig.minComponentGapDp]，重叠时螺旋找空位推开，保零相交；
 * - 矩形回路自动整理：按连接顺序（自电源出发沿主回路行走，电压表支路
 *   不穿插主序）沿矩形周长排布，电压表贴被测元件内侧正对面；
 * - 新增元件螺旋找空位 [findFreePosition]。
 * 所有坐标都由输入位置/拓扑/视口推导，不写死任何元件坐标。
 */
object LayoutEngine {

    /** 单值吸附到网格；非有限值回退 0。 */
    fun snapValue(v: Float, step: Float = SceneConfig().gridStepDp): Float {
        if (!v.isFinite() || !step.isFinite() || step <= 0f) return 0f
        return round(v / step) * step
    }

    fun snap(point: ScenePoint, step: Float = SceneConfig().gridStepDp): ScenePoint =
        ScenePoint(snapValue(point.x, step), snapValue(point.y, step))

    /** 朝向对应的占位尺寸（纵向宽高互换）。 */
    fun sizeFor(orientation: ComponentOrientation, config: SceneConfig = SceneConfig()): SceneSize =
        if (orientation == ComponentOrientation.HORIZONTAL) config.componentSize
        else SceneSize(config.componentSize.height, config.componentSize.width)

    /** 由中心+朝向生成完整放置（矩形与端子点）。 */
    fun placement(
        componentId: String,
        center: ScenePoint,
        orientation: ComponentOrientation,
        config: SceneConfig = SceneConfig()
    ): ComponentPlacement {
        val size = sizeFor(orientation, config)
        val rect = SceneRect.fromCenter(center, size)
        val halfLong = max(size.width, size.height) / 2f
        val (a, b) = if (orientation == ComponentOrientation.HORIZONTAL) {
            ScenePoint(center.x - halfLong, center.y) to ScenePoint(center.x + halfLong, center.y)
        } else {
            ScenePoint(center.x, center.y - halfLong) to ScenePoint(center.x, center.y + halfLong)
        }
        return ComponentPlacement(componentId, center, rect, orientation, a, b)
    }

    /**
     * 按编辑器归一化坐标（0..1）布局：映射到视口 dp、吸附网格、夹回视口内，
     * 再逐个消解重叠（先到者保留位置，后到者螺旋推开）。
     * 朝向缺省横向（A 左 B 右，与编辑器语义一致）；[orientations] 可为指定元件
     * 给出竖直朝向（A 上 B 下）——存档格式不含朝向，矩形回路整理后由接入层
     * 持有朝向表传入，拖动/重开画布时符号朝向不丢失。返回 id -> 放置。
     */
    fun layoutFromPositions(
        components: List<PlacedComponent>,
        viewport: SceneRect,
        config: SceneConfig = SceneConfig(),
        orientations: Map<String, ComponentOrientation> = emptyMap()
    ): Map<String, ComponentPlacement> {
        val desired = components.map { c ->
            val safe = c.sanitized()
            val center = ScenePoint(
                viewport.left + safe.x * viewport.width,
                viewport.top + safe.y * viewport.height
            )
            Desired(
                c.id, snap(center, config.gridStepDp),
                orientations[c.id] ?: ComponentOrientation.HORIZONTAL
            )
        }
        return resolve(desired, viewport, config)
    }

    /**
     * 连接顺序：沿主回路行走，而不是沿导线做元件图 DFS——后者会把并联
     * 电压表支路穿插进主序（如 …R1、V1、R2、V2…），矩形排布随之错位。
     *
     * 行走模型：等电位节点（导线并查集合并的端子组）为图节点、非电压表
     * 元件为边。自电源（无电源取首个非电压表元件）出发，先走 A 端所在
     * 节点、再走 B 端，逐个取共享当前节点的下一元件做 DFS；回到已访
     * 节点（如电源 B 端）时不继续深入而是回溯到分叉节点，故并联支路
     * 按支路成组出现（S2 支路不会被 R2 抢先）。电压表（理想断路）不
     * 参与行走，排在主回路之后——并联被测元件在主序中越靠前，其电压表
     * 越靠前（V1∥R1 在 V2∥R2 之前，与输入顺序无关）；仅靠电压表才连通
     * 的非电压表元件仍算主回路（电压表作透明桥接判定可达性）。与主回路
     * 完全不连通的元件（游离元件/独立小簇）按输入顺序补在末尾。
     */
    fun connectionOrder(
        components: List<PlacedComponent>,
        wires: List<WireLink>
    ): List<PlacedComponent> {
        val comps = components.distinctBy { it.id }
        if (comps.isEmpty()) return emptyList()
        val byId = comps.associateBy { it.id }
        val nets = terminalNets(comps, wires)
        fun netOf(c: PlacedComponent, isA: Boolean): String = nets.getValue(c.terminalKey(isA))

        // 节点 -> 挂在该节点上的非电压表元件（输入顺序；两端同节点只记一次）
        val incident = HashMap<String, MutableList<String>>()
        for (c in comps) {
            if (c.type == ComponentType.VOLTMETER) continue
            for (net in setOf(netOf(c, true), netOf(c, false))) {
                incident.getOrPut(net) { mutableListOf() } += c.id
            }
        }

        val visited = LinkedHashSet<String>()
        val ordered = mutableListOf<PlacedComponent>()
        fun append(c: PlacedComponent) {
            if (visited.add(c.id)) ordered += c
        }
        val visitedNets = HashSet<String>()

        // 节点 DFS：帧 = 待扫描的节点及其候选元件；取一条未访边走过去，
        // 对端节点未访过才深入，已访过（如回电源负极）则留在本帧继续
        // 扫描下一条边，帧扫完回溯——并联分叉由此成组、不串支路。
        class Frame(val net: String, val candidates: List<String>, var index: Int = 0)
        fun walk(initialNetsByPriority: List<String>) {
            val stack = ArrayDeque<Frame>()
            for (net in initialNetsByPriority.asReversed()) {
                visitedNets += net
                stack.addLast(Frame(net, incident[net].orEmpty()))
            }
            while (stack.isNotEmpty()) {
                val frame = stack.last()
                var advanced = false
                while (frame.index < frame.candidates.size) {
                    val id = frame.candidates[frame.index++]
                    if (id in visited) continue
                    val c = byId.getValue(id)
                    append(c)
                    advanced = true
                    val other = if (netOf(c, true) == frame.net) netOf(c, false) else netOf(c, true)
                    if (other != frame.net && other !in visitedNets) {
                        visitedNets += other
                        stack.addLast(Frame(other, incident[other].orEmpty()))
                    }
                    break
                }
                if (!advanced) stack.removeLast()
            }
        }

        val start = comps.firstOrNull { it.type == ComponentType.POWER_SOURCE }
            ?: comps.firstOrNull { it.type != ComponentType.VOLTMETER }
            ?: comps.first()
        append(start)
        if (start.type != ComponentType.VOLTMETER) {
            // A 端优先：串联回路自正极出发得到 S、A、R1、R2… 的电流方向顺序；
            // B 端帧压在栈底，回溯后拾取只挂在负极侧的剩余支路。
            walk(listOf(netOf(start, true), netOf(start, false)))
        }

        // 已访元件的节点集合，透过电压表扩展（电压表只作桥接、不入主序）：
        // 桥式/已访节点后方滞留、或仅经电压表连通的非电压表元件仍属主回路。
        fun reachableNets(): Set<String> {
            val reached = HashSet<String>()
            for (c in ordered) {
                reached += netOf(c, true)
                reached += netOf(c, false)
            }
            var grew = true
            while (grew) {
                grew = false
                for (c in comps) {
                    if (c.type != ComponentType.VOLTMETER) continue
                    val a = netOf(c, true); val b = netOf(c, false)
                    if (a in reached && reached.add(b)) grew = true
                    if (b in reached && reached.add(a)) grew = true
                }
            }
            return reached
        }
        while (true) {
            val reached = reachableNets()
            val seed = comps.firstOrNull { c ->
                c.id !in visited && c.type != ComponentType.VOLTMETER &&
                    (netOf(c, true) in reached || netOf(c, false) in reached)
            } ?: break
            append(seed)
            // 自进入端穿出：对端节点优先深入，进入端帧垫底拾遗
            val entryIsA = netOf(seed, true) in reached
            walk(listOf(netOf(seed, !entryIsA), netOf(seed, entryIsA)))
        }

        // 电压表排主回路之后：按被测元件的主序位置排序（无明确被测者靠后），
        // 同级保持输入顺序；与主回路不连通的电压表随未连通者补末尾。
        val reached = reachableNets()
        val branchOf = voltmeterBranches(comps, nets)
        val mainIndex = ordered.withIndex().associate { it.value.id to it.index }
        val inputIndex = comps.withIndex().associate { it.value.id to it.index }
        comps.filter { c ->
            c.type == ComponentType.VOLTMETER && c.id !in visited &&
                (netOf(c, true) in reached || netOf(c, false) in reached)
        }.sortedWith(compareBy(
            { c: PlacedComponent -> branchOf[c.id]?.let { mainIndex[it] } ?: Int.MAX_VALUE },
            { c: PlacedComponent -> inputIndex.getValue(c.id) }
        )).forEach { append(it) }

        // 未连通者补末尾，不丢失
        for (c in comps) append(c)
        return ordered
    }

    /** 端子键 -> 等电位节点 id（导线并查集；未知元件的导线忽略）。 */
    private fun terminalNets(
        components: List<PlacedComponent>,
        wires: List<WireLink>
    ): Map<String, String> {
        val parent = HashMap<String, String>()
        fun find(key: String): String {
            var root = key
            while ((parent[root] ?: root) != root) root = parent.getValue(root)
            var cur = key
            while ((parent[cur] ?: cur) != root) {
                val next = parent.getValue(cur)
                parent[cur] = root
                cur = next
            }
            return root
        }
        for (c in components) {
            parent.putIfAbsent(c.terminalKey(true), c.terminalKey(true))
            parent.putIfAbsent(c.terminalKey(false), c.terminalKey(false))
        }
        val known = components.map { it.id }.toSet()
        for (w in wires) {
            if (w.fromComponent !in known || w.toComponent !in known) continue
            val ra = find("${w.fromComponent}#${if (w.fromTerminalA) "A" else "B"}")
            val rb = find("${w.toComponent}#${if (w.toTerminalA) "A" else "B"}")
            if (ra != rb) parent[ra] = rb
        }
        return components
            .flatMap { listOf(it.terminalKey(true), it.terminalKey(false)) }
            .associateWith { find(it) }
    }

    /**
     * 矩形回路自动整理（精修 4.1，不写死任何元件坐标）：
     * - 主回路按 [connectionOrder] 排布：首个（电源）左中竖直（A 上 B 下），
     *   其余依次分到上边（横向）-> 右边（竖直）-> 下边（横向），边内均匀分布
     *   且中心距不小于元件长边+最小净距（等分太挤时按保底间距居中展开，
     *   不靠螺旋把元件推离边）；示例电路即电源左、上 S1/A1、右灯泡、下 RP1。
     * - 电压表一律不占主回路边：并联单元件者放在被测元件朝向回路内侧的
     *   正对面（RP1 在下边时 V1 在其正上方、引线竖直），朝向与被测一致；
     *   正对面被占时沿内侧横移/加深一排找最近空位，仍贴被测元件内侧。
     *   跨多个元件（无单一被测）者放回路内侧、靠近其两端所连主元件。
     * - 主回路先定版、支路后放且避让已放矩形；位置吸附网格；视口太小
     *   挤在一起时螺旋消解重叠保零相交（[resolve]）。
     */
    fun arrangeRectangularLoop(
        components: List<PlacedComponent>,
        wires: List<WireLink>,
        viewport: SceneRect,
        config: SceneConfig = SceneConfig()
    ): Map<String, ComponentPlacement> {
        if (components.isEmpty()) return emptyMap()
        val ordered = connectionOrder(components, wires)
        val n = ordered.size
        val halfW = config.componentSize.width / 2f
        val halfH = config.componentSize.height / 2f
        if (n == 1) {
            val desired = listOf(
                Desired(ordered[0].id, snap(viewport.center, config.gridStepDp),
                    ComponentOrientation.HORIZONTAL)
            )
            return resolve(desired, viewport, config)
        }
        val marginX = loopMargin(viewport.width, halfW, config)
        val marginY = loopMargin(viewport.height, halfH, config)
        val left = viewport.left + marginX
        val right = viewport.right - marginX
        val top = viewport.top + marginY
        val bottom = viewport.bottom - marginY
        val midY = (top + bottom) / 2f
        if (n == 2) {
            val desired = listOf(
                Desired(ordered[0].id,
                    ScenePoint(snapValue(left, config.gridStepDp), snapValue(midY, config.gridStepDp)),
                    ComponentOrientation.HORIZONTAL),
                Desired(ordered[1].id,
                    ScenePoint(snapValue(right, config.gridStepDp), snapValue(midY, config.gridStepDp)),
                    ComponentOrientation.HORIZONTAL)
            )
            val resolved = resolve(desired, viewport, config)
            return reorder(components, resolved)
        }

        // 电压表不占主回路边（跨多元件者同样如此）；全是电压表时退回全排主边
        val nets = terminalNets(ordered, wires)
        val branchOf = voltmeterBranches(ordered, nets)
        val main = ordered.filter { it.type != ComponentType.VOLTMETER }
            .ifEmpty { ordered }
        val mainIds = main.map { it.id }.toSet()
        val branches = ordered.filter { it.id !in mainIds }

        // 主回路：首个左中竖直，其余分上/右/下三边（数量尽量均分，上边优先多一个）
        val rest = main.drop(1)
        val m = rest.size
        val topCount = if (m == 0) 0 else (m + 2) / 3
        val rightCount = if (m - topCount <= 0) 0 else (m - topCount + 1) / 2
        val bottomCount = m - topCount - rightCount
        // 边内中心距保底 = 元件长边 + 最小净距：等分间距不足时不再挤成一团
        val minSpacing = max(config.componentSize.width, config.componentSize.height) +
            config.minComponentGapDp
        val mainDesired = mutableListOf(
            Desired(
                main[0].id,
                ScenePoint(snapValue(left, config.gridStepDp), snapValue(midY, config.gridStepDp)),
                ComponentOrientation.VERTICAL
            )
        )
        var idx = 0
        for (x in edgePositions(left, right, topCount, minSpacing, config.gridStepDp)) {
            mainDesired += Desired(
                rest[idx++].id,
                ScenePoint(x, snapValue(top, config.gridStepDp)),
                ComponentOrientation.HORIZONTAL
            )
        }
        for (y in edgePositions(top, bottom, rightCount, minSpacing, config.gridStepDp)) {
            mainDesired += Desired(
                rest[idx++].id,
                ScenePoint(snapValue(right, config.gridStepDp), y),
                ComponentOrientation.VERTICAL
            )
        }
        // 下边按回路走向自右向左排（与上边镜像），单个时居中
        for (x in edgePositions(left, right, bottomCount, minSpacing, config.gridStepDp).asReversed()) {
            mainDesired += Desired(
                rest[idx++].id,
                ScenePoint(x, snapValue(bottom, config.gridStepDp)),
                ComponentOrientation.HORIZONTAL
            )
        }
        // 主回路先定版：支路位置以定版后的被测元件为准（小视口主元件被
        // 螺旋推开时，电压表仍贴着它内侧，而不是贴着原计划位置）
        val resolvedMain = resolve(mainDesired, viewport, config)
        if (branches.isEmpty()) return reorder(components, resolvedMain)

        // 电压表支路：逐个在被测元件内侧候选位中挑第一个空位
        val placedRects = resolvedMain.values.map { it.rect }.toMutableList()
        val branchDesired = mutableListOf<Desired>()
        for (branch in branches) {
            val measured = branchOf[branch.id]?.let { resolvedMain[it] }
            val desired = if (measured != null) {
                branchDesiredOpposite(branch.id, measured, viewport, placedRects, config)
            } else {
                // 无单一被测（跨多元件/未连通）：锚点取其两端所连主元件
                // 中心向回路中心拉一半，周围按距离找空位，横向放置
                val branchNets = setOf(
                    nets.getValue(branch.terminalKey(true)),
                    nets.getValue(branch.terminalKey(false))
                )
                val anchors = main.filter { c ->
                    nets.getValue(c.terminalKey(true)) in branchNets ||
                        nets.getValue(c.terminalKey(false)) in branchNets
                }.mapNotNull { resolvedMain[it.id]?.center }
                val anchor = if (anchors.isEmpty()) viewport.center else ScenePoint(
                    (anchors.map { it.x }.average().toFloat() + viewport.center.x) / 2f,
                    (anchors.map { it.y }.average().toFloat() + viewport.center.y) / 2f
                )
                val orientation = ComponentOrientation.HORIZONTAL
                val size = sizeFor(orientation, config)
                val base = snap(anchor, config.gridStepDp)
                val candidates = (-8..8).flatMap { dx ->
                    (-8..8).map { dy -> dx to dy }
                }.sortedWith(compareBy({ it.first * it.first + it.second * it.second },
                    { it.second }, { it.first }))
                    .map { (dx, dy) ->
                        ScenePoint(base.x + dx * config.gridStepDp, base.y + dy * config.gridStepDp)
                    }
                val center = candidates.firstOrNull { c ->
                    val rect = SceneRect.fromCenter(c, size)
                    viewport.contains(rect) && isFree(rect, placedRects, config)
                } ?: base
                Desired(branch.id, center, orientation)
            }
            branchDesired += desired
            placedRects += SceneRect.fromCenter(
                desired.center, sizeFor(desired.orientation, config))
        }
        val resolvedBranches = resolve(
            branchDesired, viewport, config,
            prePlaced = resolvedMain.values.map { it.rect }
        )
        return reorder(components, resolvedMain + resolvedBranches)
    }

    /** 返回顺序恢复为输入顺序，方便调用方与元件列表对齐。 */
    private fun reorder(
        components: List<PlacedComponent>,
        resolved: Map<String, ComponentPlacement>
    ): Map<String, ComponentPlacement> {
        val out = LinkedHashMap<String, ComponentPlacement>()
        for (c in components) resolved[c.id]?.let { out[c.id] = it }
        return out
    }

    /**
     * 一条边上 [count] 个元件的中心坐标：等分间距与保底间距取大者、整组
     * 居中，吸附网格后逐个校正到保底间距（吸附可能把间距压小）。整组
     * 超出边长时仍居中溢出，交给 [resolve] 螺旋消解保零相交。
     */
    private fun edgePositions(
        from: Float,
        to: Float,
        count: Int,
        minSpacing: Float,
        grid: Float
    ): List<Float> {
        if (count <= 0) return emptyList()
        if (count == 1) return listOf(snapValue((from + to) / 2f, grid))
        val spacing = max(minSpacing, (to - from) / (count + 1))
        val start = (from + to) / 2f - spacing * (count - 1) / 2f
        val pos = (0 until count)
            .map { snapValue(start + it * spacing, grid) }
            .toMutableList()
        if (!grid.isFinite() || grid <= 0f) return pos
        for (i in 1 until count) {
            if (pos[i] - pos[i - 1] < minSpacing) {
                pos[i] = ceil((pos[i - 1] + minSpacing) / grid) * grid
            }
        }
        if (pos.last() > to && pos.last() - pos.first() <= to - from) {
            val shift = ceil((pos.last() - to) / grid) * grid
            for (i in pos.indices) pos[i] -= shift
        }
        return pos
    }

    /**
     * 电压表支路落点：被测元件朝回路中心一侧的正对面（间距 = 两半宽/半高
     * + 最小净距、朝向与被测一致）为首选；被占时按「横移步数 + 加深排数×3」
     * 由近到远试内侧候选位（同测两表时第二只加深一排仍正对被测），取第一个
     * 在视口内且与已放矩形保持净距者；全无空位时回首选位，[resolve] 螺旋消解。
     */
    private fun branchDesiredOpposite(
        branchId: String,
        measured: ComponentPlacement,
        viewport: SceneRect,
        placedRects: List<SceneRect>,
        config: SceneConfig
    ): Desired {
        val orientation = measured.orientation
        val mc = measured.center
        val inward = if (orientation == ComponentOrientation.HORIZONTAL) {
            ScenePoint(0f, if (mc.y <= viewport.center.y) 1f else -1f)
        } else {
            ScenePoint(if (mc.x <= viewport.center.x) 1f else -1f, 0f)
        }
        val lateral = ScenePoint(abs(inward.y), abs(inward.x))
        val size = sizeFor(orientation, config)
        val extentInward = if (inward.y != 0f) size.height else size.width
        val dist = extentInward / 2f + config.minComponentGapDp + extentInward / 2f
        val candidates = (0..2).flatMap { depth ->
            (-8..8).map { steps -> depth to steps }
        }.sortedWith(compareBy({ abs(it.second) + it.first * 3 }, { it.first }, { it.second }))
            .map { (depth, steps) ->
                val d = dist + depth * (extentInward + config.minComponentGapDp)
                snap(
                    ScenePoint(
                        mc.x + inward.x * d + lateral.x * steps * config.gridStepDp,
                        mc.y + inward.y * d + lateral.y * steps * config.gridStepDp
                    ), config.gridStepDp
                )
            }
        val center = candidates.firstOrNull { c ->
            val rect = SceneRect.fromCenter(c, size)
            viewport.contains(rect) && isFree(rect, placedRects, config)
        } ?: candidates.first()
        return Desired(branchId, center, orientation)
    }

    /**
     * 并联电压表支路识别：电压表两端子所在等电位节点，恰与另一元件两端
     * 所在节点成对相同 -> 该电压表测的就是那个元件。返回 支路id -> 被测id。
     * 只认电压表（理想断路支路）；并联电阻等仍按主回路顺序排布。
     */
    private fun voltmeterBranches(
        components: List<PlacedComponent>,
        nets: Map<String, String>
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (v in components) {
            if (v.type != ComponentType.VOLTMETER) continue
            val va = nets.getValue(v.terminalKey(true))
            val vb = nets.getValue(v.terminalKey(false))
            if (va == vb) continue
            val measured = components.firstOrNull { c ->
                c.id != v.id && c.type != ComponentType.VOLTMETER &&
                    setOf(nets.getValue(c.terminalKey(true)), nets.getValue(c.terminalKey(false))) ==
                    setOf(va, vb)
            }
            if (measured != null) out[v.id] = measured.id
        }
        // 全部元件都是支路时不成立（主回路至少留一个）
        return if (out.size >= components.size) emptyMap() else out
    }

    /**
     * 螺旋找空位（新增元件落点）：自 [preferred]（先吸附）起按网格环由近到远搜索，
     * 第一个与 [existing] 全部保持最小间距且矩形在视口内的中心；视口内实在放不下时
     * 放宽到视口外继续螺旋（零相交优先于在视口内）。返回吸附后的中心点。
     */
    fun findFreePosition(
        existing: List<SceneRect>,
        preferred: ScenePoint,
        size: SceneSize,
        viewport: SceneRect,
        config: SceneConfig = SceneConfig()
    ): ScenePoint {
        val start = snap(
            ScenePoint(
                if (preferred.x.isFinite()) preferred.x else viewport.center.x,
                if (preferred.y.isFinite()) preferred.y else viewport.center.y
            ), config.gridStepDp
        )
        return spiralSearch(start, size, existing, viewport, config)
    }

    // ---------------- 内部 ----------------

    private data class Desired(val id: String, val center: ScenePoint, val orientation: ComponentOrientation)

    private fun loopMargin(viewportExtent: Float, halfComponent: Float, config: SceneConfig): Float {
        val upper = max(halfComponent, viewportExtent / 2f - config.gridStepDp / 2f)
        return min(config.loopMarginDp, upper).coerceAtLeast(halfComponent)
    }

    /**
     * 逐个放置：夹回视口 -> 与已放者冲突则螺旋推开。[prePlaced] 为已定版
     * 不可动的矩形（支路放置时避让主回路）。保证输出两两零相交且净距
     * 达标（视口放得下时；放不下螺旋到视口外仍保零相交）。
     */
    private fun resolve(
        desired: List<Desired>,
        viewport: SceneRect,
        config: SceneConfig,
        prePlaced: List<SceneRect> = emptyList()
    ): Map<String, ComponentPlacement> {
        val placedRects = ArrayList(prePlaced)
        val out = LinkedHashMap<String, ComponentPlacement>()
        for (d in desired) {
            val size = sizeFor(d.orientation, config)
            val clamped = clampCenterInside(d.center, size, viewport)
            val rect = SceneRect.fromCenter(clamped, size)
            val center = if (isFree(rect, placedRects, config)) clamped
                else spiralSearch(clamped, size, placedRects, viewport, config)
            val placement = placement(d.id, center, d.orientation, config)
            placedRects += placement.rect
            out[d.id] = placement
        }
        return out
    }

    private fun clampCenterInside(center: ScenePoint, size: SceneSize, viewport: SceneRect): ScenePoint {
        val minX = viewport.left + size.width / 2f
        val maxX = viewport.right - size.width / 2f
        val minY = viewport.top + size.height / 2f
        val maxY = viewport.bottom - size.height / 2f
        return ScenePoint(
            if (minX <= maxX) center.x.coerceIn(minX, maxX) else viewport.center.x,
            if (minY <= maxY) center.y.coerceIn(minY, maxY) else viewport.center.y
        )
    }

    /** 矩形与全部已放矩形保持最小净距（各外扩 gap/2 后不相交）。 */
    private fun isFree(rect: SceneRect, existing: List<SceneRect>, config: SceneConfig): Boolean {
        val inflated = rect.inflated(config.minComponentGapDp / 2f)
        return existing.none { inflated.intersects(it.inflated(config.minComponentGapDp / 2f)) }
    }

    /**
     * 网格螺旋搜索：环 r = 0,1,2,...，环内按距起点距离升序（再按 dy、dx 定序，结果确定）。
     * 第一遍要求矩形在视口内；搜满 [MAX_RING] 仍无果则第二遍允许视口外。
     */
    private fun spiralSearch(
        start: ScenePoint,
        size: SceneSize,
        existing: List<SceneRect>,
        viewport: SceneRect,
        config: SceneConfig
    ): ScenePoint {
        for (requireInside in listOf(true, false)) {
            for (ring in 0..MAX_RING) {
                val offsets = ringOffsets(ring)
                    .sortedWith(compareBy({ it.first * it.first + it.second * it.second }, { it.second }, { it.first }))
                for ((ox, oy) in offsets) {
                    val candidate = ScenePoint(
                        start.x + ox * config.gridStepDp,
                        start.y + oy * config.gridStepDp
                    )
                    val rect = SceneRect.fromCenter(candidate, size)
                    if (requireInside && !viewport.contains(rect)) continue
                    if (isFree(rect, existing, config)) return candidate
                }
                // 环半径已远超视口对角线且要求在内：再搜也无意义，提前进入放宽遍
                if (requireInside && ring * config.gridStepDp >
                    max(viewport.width, viewport.height) + max(size.width, size.height)) break
            }
        }
        return start // 理论不可达：第二遍无界螺旋必然找到空位（MAX_RING 足够大）
    }

    /** 切比雪夫环上的网格偏移（ring=0 只有原点）。 */
    private fun ringOffsets(ring: Int): List<Pair<Int, Int>> {
        if (ring == 0) return listOf(0 to 0)
        val out = ArrayList<Pair<Int, Int>>(ring * 8)
        for (x in -ring..ring) { out += x to -ring; out += x to ring }
        for (y in -ring + 1 until ring) { out += -ring to y; out += ring to y }
        return out
    }

    private const val MAX_RING = 200

}
