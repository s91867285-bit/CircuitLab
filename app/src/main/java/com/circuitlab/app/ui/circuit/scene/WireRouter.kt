package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.CircuitFault
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 一条待布导线：两端子点 + 等电位网络 id。 */
data class WireRouteRequest(
    val id: String,
    val netId: String,
    val from: ScenePoint,
    val to: ScenePoint
)

/** 布线结果：正交折线 + 跨线弧标记（跳过不同网络的已有导线处）。 */
data class RoutedWire(
    val id: String,
    val netId: String,
    val points: List<ScenePoint>,
    val crossings: List<CrossingArc> = emptyList()
)

/**
 * 导线布线（纯逻辑）：正交 A* 网格布线。
 * - lattice 步长 [SceneConfig.routeStepDp]，状态含方向，转弯有惩罚；
 * - 避开元件矩形（节点不得进入外扩净空区，线段不得穿矩形内部；端子桩是唯一例外，
 *   且只能沿端子外法线方向离开/进入）；
 * - 与已有导线交叉、T 触、叠线都有惩罚（偏好绕开，但不禁止交叉）；
 * - 交叉处若两线不同网络 -> 跨线弧标记（后布的线跳过先布的线）；
 *   同一网络交叉/汇合且 ≥3 条线 -> 节点，见 [computeJunctions]。
 * 全部输出折线严格正交（每段水平或垂直）。
 */
object WireRouter {

    /**
     * 顺序布线：后布的导线把先布的视为软障碍（交叉/叠线惩罚），
     * 跨线弧标记在后布导线上。[bounds] 为首选布线范围（通常视口），
     * 无路时自动外扩重试，保证总能给出一条正交折线。
     */
    fun routeAll(
        requests: List<WireRouteRequest>,
        obstacles: List<SceneRect>,
        bounds: SceneRect,
        config: SceneConfig = SceneConfig()
    ): List<RoutedWire> {
        val routed = ArrayList<RoutedWire>(requests.size)
        for (req in requests) {
            routed += routeOne(req, obstacles, routed, bounds, config)
        }
        return routed
    }

    /** 布单条导线，[existing] 为已布导线（软障碍 + 跨线弧判定对象）。 */
    fun routeOne(
        request: WireRouteRequest,
        obstacles: List<SceneRect>,
        existing: List<RoutedWire>,
        bounds: SceneRect,
        config: SceneConfig = SceneConfig()
    ): RoutedWire {
        val points = routePoints(request.from, request.to, obstacles, existing, bounds, config)
        val self = RoutedWire(request.id, request.netId, points)
        val arcs = ArrayList<CrossingArc>()
        for (other in existing) {
            if (other.netId == request.netId) continue // 同电位交叉是节点，不是跨线
            for (p in crossingPoints(points, other.points)) {
                arcs += CrossingArc(p, request.id, other.id, config.crossingArcRadiusDp)
            }
        }
        return self.copy(crossings = dedupeArcs(arcs))
    }

    /**
     * 两条折线之间应标跨线弧的交点：真交叉（段内交段内）与 T 触（端点落在对方段内）。
     * 端点对端点相接不标（那是汇合）。调用方负责先判网络不同。
     */
    fun crossingPoints(a: List<ScenePoint>, b: List<ScenePoint>): List<ScenePoint> {
        val out = ArrayList<ScenePoint>()
        for (i in 0 until a.size - 1) {
            for (j in 0 until b.size - 1) {
                val a1 = a[i]; val a2 = a[i + 1]; val b1 = b[j]; val b2 = b[j + 1]
                val crossing = properCrossing(a1, a2, b1, b2)
                if (crossing != null) {
                    out += crossing
                } else {
                    // T 触：a 的端点落在 b 段内，或 b 的端点落在 a 段内
                    if (pointOnSegmentInterior(a1, b1, b2)) out += a1
                    if (pointOnSegmentInterior(a2, b1, b2)) out += a2
                    if (pointOnSegmentInterior(b1, a1, a2)) out += b1
                    if (pointOnSegmentInterior(b2, a1, a2)) out += b2
                }
            }
        }
        return out.distinctBy { keyOf(it) }
    }

    /**
     * 节点计算：仅 ≥3 条线汇合处生成（计数口径见 [SceneJunction]）。
     * 不同网络的交叉点是跨线弧、绝不生成节点；[terminalPoints] 为元件端子点集合
     * （端子引线计 1 条）。同网络真交叉（4 条分支）与 T 汇合（3 条）都会生成节点。
     */
    fun computeJunctions(
        wires: List<RoutedWire>,
        terminalPoints: Set<ScenePoint> = emptySet()
    ): List<SceneJunction> {
        // 候选点：全部折线顶点 + 同网络交叉/T 触点
        val candidates = LinkedHashMap<Long, ScenePoint>()
        fun addCandidate(p: ScenePoint) { candidates.putIfAbsent(keyOf(p), p) }
        for (w in wires) for (p in w.points) addCandidate(p)
        val diffNetCrossings = HashSet<Long>()
        for (i in wires.indices) {
            for (j in i + 1 until wires.size) {
                val pts = crossingPoints(wires[i].points, wires[j].points)
                if (wires[i].netId == wires[j].netId) pts.forEach { addCandidate(it) }
                else pts.forEach { diffNetCrossings += keyOf(it) }
            }
        }
        val junctions = ArrayList<SceneJunction>()
        for ((key, point) in candidates) {
            val isTerminal = terminalPoints.any { samePoint(it, point) }
            if (key in diffNetCrossings && !isTerminal) continue // 跨线处不打节点
            var branches = if (isTerminal) 1 else 0
            var netId: String? = null
            for (w in wires) {
                var touched = false
                for (s in 0 until w.points.size - 1) {
                    val a = w.points[s]; val b = w.points[s + 1]
                    when {
                        pointOnSegmentInterior(point, a, b) -> { branches += 2; touched = true }
                        samePoint(point, a) || samePoint(point, b) -> { branches += 1; touched = true }
                    }
                }
                if (touched && netId == null) netId = w.netId
            }
            if (branches >= 3 && netId != null) {
                junctions += SceneJunction(point, netId, branches)
            }
        }
        return junctions.sortedWith(compareBy({ it.point.y }, { it.point.x }))
    }

    /**
     * 导线颜色规则：选中最优先（用户焦点），其次短路报警，
     * 其次有电流（|I| > 1e-9 A）为通电，其余未通电（无求解结果亦然）。
     */
    fun colorRole(fault: CircuitFault?, current: Double?, selected: Boolean): WireColorRole = when {
        selected -> WireColorRole.SELECTED
        fault == CircuitFault.SHORT_CIRCUIT -> WireColorRole.SHORT_CIRCUIT
        current != null && abs(current) > 1e-6 -> WireColorRole.ENERGIZED // 电压表支路 |I|<1e-6 未通电色（L03）
        else -> WireColorRole.UNPOWERED
    }

    // ---------------- A* ----------------

    private fun routePoints(
        from: ScenePoint,
        to: ScenePoint,
        obstacles: List<SceneRect>,
        existing: List<RoutedWire>,
        bounds: SceneRect,
        config: SceneConfig
    ): List<ScenePoint> {
        if (samePoint(from, to)) return listOf(from)
        val step = config.routeStepDp.coerceAtLeast(1f)
        // 端子不在 lattice 上时先正交引出到 lattice，保证全程正交。
        // V15 严格落点后中心不再吸附网格，端子取整可能落进元件
        // 矩形内部使 A* 目标不可达、退化 L 形穿障；故 lattice 点
        // 必须选在所有元件矩形之外且引出桩不穿障（向外引出）。
        val startLattice = latticePointOutside(from, step, obstacles)
        val goalLattice = latticePointOutside(to, step, obstacles)
        val prefix = orthogonalStub(from, startLattice)
        val suffix = orthogonalStub(to, goalLattice).reversed()

        var expand = 4f * step
        repeat(MAX_EXPANSIONS) {
            val area = bounds.union(SceneRect.bounding(listOf(from, to))).inflated(expand)
            val path = aStar(startLattice, goalLattice, obstacles, existing, area, config, step)
            if (path != null) return simplifyPolyline(prefix + path + suffix)
            expand += 8f * step
        }
        // 最后兜底（端子被完全围死等极端情况）：L 形正交折线，宁可穿障也不给斜线
        val mid = ScenePoint(to.x, from.y)
        return simplifyPolyline(listOf(from, mid, to))
    }

    /** 从精确点正交走到 lattice 点的桩（至多一个拐点）。 */
    private fun orthogonalStub(exact: ScenePoint, lattice: ScenePoint): List<ScenePoint> = when {
        samePoint(exact, lattice) -> listOf(exact)
        abs(exact.x - lattice.x) <= SceneRect.EPS || abs(exact.y - lattice.y) <= SceneRect.EPS ->
            listOf(exact, lattice)
        else -> listOf(exact, ScenePoint(lattice.x, exact.y), lattice)
    }

    private fun latticePoint(p: ScenePoint, step: Float): ScenePoint = ScenePoint(
        (p.x / step).roundToInt() * step,
        (p.y / step).roundToInt() * step
    )

    /**
     * 端子附近的 lattice 点：四角候选（floor/ceil 组合）中选不在
     * 任一元件矩形内部、且正交引出桩不穿矩形内部、距离最近者；
     * 都不满足时退回最近取整（极端围死情况由 A* 外扩/L 形兜底）。
     */
    private fun latticePointOutside(
        p: ScenePoint,
        step: Float,
        obstacles: List<SceneRect>
    ): ScenePoint {
        val xs = listOf(
            floor(p.x / step).toInt() * step,
            ceil(p.x / step).toInt() * step
        ).distinct()
        val ys = listOf(
            floor(p.y / step).toInt() * step,
            ceil(p.y / step).toInt() * step
        ).distinct()
        val candidates = xs.flatMap { x -> ys.map { y -> ScenePoint(x, y) } }
            .sortedBy { abs(it.x - p.x) + abs(it.y - p.y) }
        return candidates.firstOrNull { cand ->
            obstacles.none { it.containsStrict(cand) } &&
                orthogonalStub(p, cand).zipWithNext().all { (a, b) ->
                    obstacles.none { segmentIntersectsRectInterior(a, b, it) }
                }
        } ?: latticePoint(p, step)
    }

    /**
     * A* 本体：节点为 lattice 点，状态 = (节点, 进入方向)，方向 0..3，起点方向 4。
     * 代价 = 步长 + 转弯惩罚 + 与已有导线的交叉/T 触/叠线惩罚；启发 = 曼哈顿距离（可采纳）。
     */
    private fun aStar(
        start: ScenePoint,
        goal: ScenePoint,
        obstacles: List<SceneRect>,
        existing: List<RoutedWire>,
        area: SceneRect,
        config: SceneConfig,
        step: Float
    ): List<ScenePoint>? {
        val minIx = floor(area.left / step).toInt()
        val maxIx = ceil(area.right / step).toInt()
        val minIy = floor(area.top / step).toInt()
        val maxIy = ceil(area.bottom / step).toInt()
        val width = maxIx - minIx + 1
        val height = maxIy - minIy + 1
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_GRID_NODES) return null

        fun pointOf(ix: Int, iy: Int) = ScenePoint(ix * step, iy * step)
        val startIx = (start.x / step).roundToInt(); val startIy = (start.y / step).roundToInt()
        val goalIx = (goal.x / step).roundToInt(); val goalIy = (goal.y / step).roundToInt()
        if (startIx !in minIx..maxIx || startIy !in minIy..maxIy ||
            goalIx !in minIx..maxIx || goalIy !in minIy..maxIy) return null

        val inflatedObstacles = obstacles.map { it.inflated(config.obstacleClearanceDp) }
        fun nodeBlocked(ix: Int, iy: Int): Boolean {
            if ((ix == startIx && iy == startIy) || (ix == goalIx && iy == goalIy)) return false
            val p = pointOf(ix, iy)
            return inflatedObstacles.any { it.containsStrict(p) }
        }

        val existingSegments = ArrayList<Pair<ScenePoint, ScenePoint>>()
        for (w in existing) for (s in 0 until w.points.size - 1) {
            existingSegments += w.points[s] to w.points[s + 1]
        }

        fun movePenalty(a: ScenePoint, b: ScenePoint): Float {
            var penalty = 0f
            for ((c, d) in existingSegments) {
                // 包围盒快速排除
                if (max(min(a.x, b.x), min(c.x, d.x)) > min(max(a.x, b.x), max(c.x, d.x)) + SceneRect.EPS) continue
                if (max(min(a.y, b.y), min(c.y, d.y)) > min(max(a.y, b.y), max(c.y, d.y)) + SceneRect.EPS) continue
                when {
                    collinearOverlap(a, b, c, d) > SceneRect.EPS -> penalty += config.overlapPenaltyDp
                    properCrossing(a, b, c, d) != null -> penalty += config.crossingPenaltyDp
                    pointOnSegmentInterior(a, c, d) || pointOnSegmentInterior(b, c, d) ||
                        pointOnSegmentInterior(c, a, b) || pointOnSegmentInterior(d, a, b) ->
                        penalty += config.crossingPenaltyDp
                }
            }
            return penalty
        }

        fun stateKey(ix: Int, iy: Int, dir: Int): Int =
            (((iy - minIy) * width + (ix - minIx)) * 5 + dir)

        val gScore = HashMap<Int, Float>()
        val cameFrom = HashMap<Int, Int>()
        // (f 值, 状态键) 最小堆
        val open = PriorityQueue<Pair<Float, Int>>(compareBy { it.first })
        val startKey = stateKey(startIx, startIy, DIR_NONE)
        gScore[startKey] = 0f
        open += heuristic(startIx, startIy, goalIx, goalIy, step) to startKey
        val dirs = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

        var goalKey = -1
        while (open.isNotEmpty()) {
            val (_, key) = open.poll()
            val dir = key % 5
            val nodeIndex = key / 5
            val ix = nodeIndex % width + minIx
            val iy = nodeIndex / width + minIy
            if (ix == goalIx && iy == goalIy) { goalKey = key; break }
            val g = gScore[key] ?: continue
            val fromPoint = pointOf(ix, iy)
            for (nd in dirs.indices) {
                val nx = ix + dirs[nd].first
                val ny = iy + dirs[nd].second
                if (nx !in minIx..maxIx || ny !in minIy..maxIy) continue
                if (nodeBlocked(nx, ny)) continue
                val toPoint = pointOf(nx, ny)
                // 线段不得穿元件矩形内部（贴边/端子桩触边允许）
                if (obstacles.any { segmentIntersectsRectInterior(fromPoint, toPoint, it) }) continue
                var cost = g + step + movePenalty(fromPoint, toPoint)
                if (dir != DIR_NONE && dir != nd) cost += config.turnPenaltyDp
                val nKey = stateKey(nx, ny, nd)
                if (cost < (gScore[nKey] ?: Float.POSITIVE_INFINITY) - 1e-4f) {
                    gScore[nKey] = cost
                    cameFrom[nKey] = key
                    open += (cost + heuristic(nx, ny, goalIx, goalIy, step)) to nKey
                }
            }
        }
        if (goalKey < 0) return null

        val reversed = ArrayList<ScenePoint>()
        var key = goalKey
        while (true) {
            val nodeIndex = key / 5
            reversed += pointOf(nodeIndex % width + minIx, nodeIndex / width + minIy)
            key = cameFrom[key] ?: break
        }
        return reversed.reversed()
    }

    private fun heuristic(ix: Int, iy: Int, goalIx: Int, goalIy: Int, step: Float): Float =
        (abs(ix - goalIx) + abs(iy - goalIy)) * step

    private fun dedupeArcs(arcs: List<CrossingArc>): List<CrossingArc> =
        arcs.distinctBy { keyOf(it.point) to it.underWireId }

    private fun samePoint(a: ScenePoint, b: ScenePoint): Boolean =
        abs(a.x - b.x) <= SceneRect.EPS && abs(a.y - b.y) <= SceneRect.EPS

    /** 点的量化键（0.5dp 粒度去重）。 */
    private fun keyOf(p: ScenePoint): Long {
        val qx = (p.x * 2f).roundToInt().toLong()
        val qy = (p.y * 2f).roundToInt().toLong()
        return (qx shl 32) or (qy and 0xFFFFFFFFL)
    }

    private const val DIR_NONE = 4
    private const val MAX_EXPANSIONS = 5
    private const val MAX_GRID_NODES = 400_000L
}
