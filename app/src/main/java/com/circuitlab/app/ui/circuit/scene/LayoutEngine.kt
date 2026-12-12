package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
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
 * - 矩形回路自动整理：按连接顺序（自电源出发沿导线遍历）沿矩形周长排布；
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
     * 连接顺序：自电源（无电源取首个元件）出发，沿导线做 DFS 前序遍历；
     * 未连通的元件按输入顺序补在末尾。串联回路得到的就是回路顺序。
     */
    fun connectionOrder(
        components: List<PlacedComponent>,
        wires: List<WireLink>
    ): List<PlacedComponent> {
        if (components.isEmpty()) return emptyList()
        val byId = components.associateBy { it.id }
        val adjacency = HashMap<String, MutableList<String>>()
        for (w in wires) {
            if (w.fromComponent !in byId || w.toComponent !in byId) continue
            adjacency.getOrPut(w.fromComponent) { mutableListOf() } += w.toComponent
            adjacency.getOrPut(w.toComponent) { mutableListOf() } += w.fromComponent
        }
        val start = components.firstOrNull { it.type == ComponentType.POWER_SOURCE } ?: components.first()
        val visited = LinkedHashSet<String>()
        val stack = ArrayDeque<String>()
        stack.addLast(start.id)
        while (stack.isNotEmpty()) {
            val id = stack.removeLast()
            if (!visited.add(id)) continue
            // 逆序入栈，使先出现的邻居先被访问（保持导线输入顺序）
            val neighbors = adjacency[id].orEmpty()
            for (i in neighbors.indices.reversed()) {
                if (neighbors[i] !in visited) stack.addLast(neighbors[i])
            }
        }
        val ordered = visited.mapNotNull { byId[it] }.toMutableList()
        for (c in components) if (c.id !in visited) ordered += c
        return ordered
    }

    /**
     * 矩形回路自动整理（精修 4.1，不写死任何元件坐标）：
     * - 主回路按 [connectionOrder] 排布：首个（电源）左中竖直（A 上 B 下），
     *   其余依次分到上边（横向）-> 右边（竖直）-> 下边（横向），边内均匀分布；
     *   示例电路即电源左、上 S1/A1、右灯泡、下 RP1。
     * - 并联电压表支路不占主回路边：放在被测元件朝向回路内侧的正对面
     *   （RP1 在下边时 V1 在其正上方、引线竖直），朝向与被测元件一致。
     * - 位置吸附网格；挤在一起时螺旋消解重叠保零相交（[resolve]）。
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

        // 并联电压表支路：两端子与另一元件两端同网 -> 支路元件，不占主回路边
        val branchOf = voltmeterBranches(components, wires)
        val main = ordered.filter { it.id !in branchOf }
        val desiredById = LinkedHashMap<String, Desired>()

        // 主回路：首个左中竖直，其余分上/右/下三边（数量尽量均分，上边优先多一个）
        val rest = main.drop(1)
        val m = rest.size
        val topCount = if (m == 0) 0 else (m + 2) / 3
        val rightCount = if (m - topCount <= 0) 0 else (m - topCount + 1) / 2
        val bottomCount = m - topCount - rightCount
        desiredById[main[0].id] = Desired(
            main[0].id,
            ScenePoint(snapValue(left, config.gridStepDp), snapValue(midY, config.gridStepDp)),
            ComponentOrientation.VERTICAL
        )
        var idx = 0
        for (i in 0 until topCount) {
            val c = rest[idx++]
            val x = left + (right - left) * (i + 1) / (topCount + 1)
            desiredById[c.id] = Desired(
                c.id,
                ScenePoint(snapValue(x, config.gridStepDp), snapValue(top, config.gridStepDp)),
                ComponentOrientation.HORIZONTAL
            )
        }
        for (i in 0 until rightCount) {
            val c = rest[idx++]
            val y = top + (bottom - top) * (i + 1) / (rightCount + 1)
            desiredById[c.id] = Desired(
                c.id,
                ScenePoint(snapValue(right, config.gridStepDp), snapValue(y, config.gridStepDp)),
                ComponentOrientation.VERTICAL
            )
        }
        for (i in 0 until bottomCount) {
            val c = rest[idx++]
            // 下边按回路走向自右向左排（与上边镜像），单个时居中
            val x = right - (right - left) * (i + 1) / (bottomCount + 1)
            desiredById[c.id] = Desired(
                c.id,
                ScenePoint(snapValue(x, config.gridStepDp), snapValue(bottom, config.gridStepDp)),
                ComponentOrientation.HORIZONTAL
            )
        }

        // 电压表支路：被测元件朝回路内侧正对面，间距 = 两半高/半宽 + 最小净距
        val gap = config.minComponentGapDp
        for ((branchId, measuredId) in branchOf) {
            val measured = desiredById[measuredId]
            if (measured == null) {
                // 被测元件本身也是支路（罕见）：退回回路中心附近，resolve 消解
                desiredById[branchId] = Desired(
                    branchId, snap(viewport.center, config.gridStepDp),
                    ComponentOrientation.HORIZONTAL
                )
                continue
            }
            val mc = measured.center
            val inward = when {
                mc.y >= bottom - 1f -> ScenePoint(0f, -1f)   // 下边 -> 正上方
                mc.y <= top + 1f -> ScenePoint(0f, 1f)       // 上边 -> 正下方
                mc.x <= left + 1f -> ScenePoint(1f, 0f)      // 左边 -> 正右方
                mc.x >= right - 1f -> ScenePoint(-1f, 0f)    // 右边 -> 正左方
                else -> ScenePoint(0f, -1f)
            }
            val measuredSize = sizeFor(measured.orientation, config)
            val branchSize = sizeFor(measured.orientation, config)
            val dist = if (inward.y != 0f) {
                measuredSize.height / 2f + gap + branchSize.height / 2f
            } else {
                measuredSize.width / 2f + gap + branchSize.width / 2f
            }
            desiredById[branchId] = Desired(
                branchId,
                snap(ScenePoint(mc.x + inward.x * dist, mc.y + inward.y * dist), config.gridStepDp),
                measured.orientation
            )
        }

        // resolve 按输入顺序逐个放置：主回路先定版，支路后放（被挤时只推支路）
        val desired = (main.map { it.id } + branchOf.keys)
            .mapNotNull { desiredById[it] }
        val resolved = resolve(desired, viewport, config)
        return reorder(components, resolved)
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
     * 并联电压表支路识别：电压表两端子所在等电位网络，恰与另一元件两端
     * 所在网络成对相同 -> 该电压表测的就是那个元件。返回 支路id -> 被测id。
     * 只认电压表（理想断路支路）；并联电阻等仍按主回路顺序排布。
     */
    private fun voltmeterBranches(
        components: List<PlacedComponent>,
        wires: List<WireLink>
    ): Map<String, String> {
        val voltmeters = components.filter { it.type == ComponentType.VOLTMETER }
        if (voltmeters.isEmpty()) return emptyMap()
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
        fun union(a: String, b: String) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }
        for (c in components) {
            parent.putIfAbsent(c.terminalKey(true), c.terminalKey(true))
            parent.putIfAbsent(c.terminalKey(false), c.terminalKey(false))
        }
        val known = components.map { it.id }.toSet()
        for (w in wires) {
            if (w.fromComponent in known && w.toComponent in known) {
                union(
                    "${w.fromComponent}#${if (w.fromTerminalA) "A" else "B"}",
                    "${w.toComponent}#${if (w.toTerminalA) "A" else "B"}"
                )
            }
        }
        val out = LinkedHashMap<String, String>()
        for (v in voltmeters) {
            val va = find(v.terminalKey(true))
            val vb = find(v.terminalKey(false))
            if (va == vb) continue
            val measured = components.firstOrNull { c ->
                c.id != v.id && c.type != ComponentType.VOLTMETER &&
                    setOf(find(c.terminalKey(true)), find(c.terminalKey(false))) == setOf(va, vb)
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

    /** 逐个放置：夹回视口 -> 与已放者冲突则螺旋推开。保证输出两两零相交且净距达标（视口放得下时）。 */
    private fun resolve(
        desired: List<Desired>,
        viewport: SceneRect,
        config: SceneConfig
    ): Map<String, ComponentPlacement> {
        val placedRects = ArrayList<SceneRect>()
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
