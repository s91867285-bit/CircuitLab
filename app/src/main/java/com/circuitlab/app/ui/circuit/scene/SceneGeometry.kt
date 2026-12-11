package com.circuitlab.app.ui.circuit.scene

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 渲染管线纯几何层（V5 重构）：坐标单位一律 dp（Float），无 Android / Compose 依赖，
 * 可在 JVM 上单测。绘制层只负责把这里算出的场景按 scale/pan 映射到像素。
 */

/** 场景坐标点（dp）。 */
data class ScenePoint(val x: Float, val y: Float) {
    operator fun plus(other: ScenePoint) = ScenePoint(x + other.x, y + other.y)
    operator fun minus(other: ScenePoint) = ScenePoint(x - other.x, y - other.y)
    fun isFinite(): Boolean = x.isFinite() && y.isFinite()

    companion object { val ZERO = ScenePoint(0f, 0f) }
}

/** 场景尺寸（dp）。 */
data class SceneSize(val width: Float, val height: Float) {
    init {
        require(width.isFinite() && height.isFinite() && width >= 0f && height >= 0f) {
            "SceneSize 必须为有限非负值: $width x $height"
        }
    }
}

/**
 * 轴对齐矩形（dp）。[intersects] 只判面积重叠（贴边不算相交），
 * 这是「元件零相交 / 标签零重叠」硬约束的判定口径。
 */
data class SceneRect(val left: Float, val top: Float, val width: Float, val height: Float) {
    init {
        require(left.isFinite() && top.isFinite() && width.isFinite() && height.isFinite()) {
            "SceneRect 坐标必须有限: ($left,$top,$width,$height)"
        }
        require(width >= 0f && height >= 0f) { "SceneRect 尺寸不能为负: $width x $height" }
    }

    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val center: ScenePoint get() = ScenePoint(left + width / 2f, top + height / 2f)
    val size: SceneSize get() = SceneSize(width, height)

    /** 向外扩张 [amount] dp（负值收缩，但不小于零尺寸）。 */
    fun inflated(amount: Float): SceneRect {
        val w = max(0f, width + 2f * amount)
        val h = max(0f, height + 2f * amount)
        return SceneRect(center.x - w / 2f, center.y - h / 2f, w, h)
    }

    /** 面积重叠判定（贴边/贴角不算）。 */
    fun intersects(other: SceneRect, eps: Float = EPS): Boolean =
        left < other.right - eps && other.left < right - eps &&
            top < other.bottom - eps && other.top < bottom - eps

    /** [other] 是否完全落在自身内（含贴边）。 */
    fun contains(other: SceneRect, eps: Float = EPS): Boolean =
        other.left >= left - eps && other.top >= top - eps &&
            other.right <= right + eps && other.bottom <= bottom + eps

    /** 点是否在矩形内部（严格，不含边界）。 */
    fun containsStrict(p: ScenePoint, eps: Float = EPS): Boolean =
        p.x > left + eps && p.x < right - eps && p.y > top + eps && p.y < bottom - eps

    /** 矩形内距 [p] 最近的点（p 在外部时落在边界上，引线端点用）。 */
    fun closestPoint(p: ScenePoint): ScenePoint =
        ScenePoint(p.x.coerceIn(left, right), p.y.coerceIn(top, bottom))

    /** 与 [other] 的并集包围盒。 */
    fun union(other: SceneRect): SceneRect {
        val l = min(left, other.left); val t = min(top, other.top)
        val r = max(right, other.right); val b = max(bottom, other.bottom)
        return SceneRect(l, t, r - l, b - t)
    }

    companion object {
        const val EPS = 0.01f

        fun fromCenter(center: ScenePoint, size: SceneSize): SceneRect =
            SceneRect(center.x - size.width / 2f, center.y - size.height / 2f, size.width, size.height)

        fun bounding(points: List<ScenePoint>): SceneRect {
            if (points.isEmpty()) return SceneRect(0f, 0f, 0f, 0f)
            var l = points[0].x; var t = points[0].y; var r = l; var b = t
            for (p in points) {
                l = min(l, p.x); t = min(t, p.y); r = max(r, p.x); b = max(b, p.y)
            }
            return SceneRect(l, t, r - l, b - t)
        }
    }
}

/** 正交线段是否穿过矩形内部（贴边行走不算穿过，导线沿元件边缘走是允许的）。 */
internal fun segmentIntersectsRectInterior(a: ScenePoint, b: ScenePoint, rect: SceneRect): Boolean {
    val eps = SceneRect.EPS
    return if (abs(a.y - b.y) <= eps) { // 水平段
        val y = a.y
        if (y <= rect.top + eps || y >= rect.bottom - eps) false
        else max(min(a.x, b.x), rect.left) < min(max(a.x, b.x), rect.right) - eps
    } else if (abs(a.x - b.x) <= eps) { // 垂直段
        val x = a.x
        if (x <= rect.left + eps || x >= rect.right - eps) false
        else max(min(a.y, b.y), rect.top) < min(max(a.y, b.y), rect.bottom) - eps
    } else {
        // 非正交段（兜底路径）：采样中点 + 端点近似判定
        rect.containsStrict(a) || rect.containsStrict(b) ||
            rect.containsStrict(ScenePoint((a.x + b.x) / 2f, (a.y + b.y) / 2f))
    }
}

/**
 * 两条正交线段的真交叉点：一条水平一条垂直，且交点严格位于两段内部。
 * 端点相接 / T 形相接不算真交叉（分别由节点与跨线逻辑另行处理）。
 */
internal fun properCrossing(a1: ScenePoint, a2: ScenePoint, b1: ScenePoint, b2: ScenePoint): ScenePoint? {
    val eps = SceneRect.EPS
    val aHoriz = abs(a1.y - a2.y) <= eps
    val bHoriz = abs(b1.y - b2.y) <= eps
    if (aHoriz == bHoriz) return null
    val h1 = if (aHoriz) a1 else b1; val h2 = if (aHoriz) a2 else b2
    val v1 = if (aHoriz) b1 else a1; val v2 = if (aHoriz) b2 else a2
    val x = v1.x; val y = h1.y
    val inH = x > min(h1.x, h2.x) + eps && x < max(h1.x, h2.x) - eps
    val inV = y > min(v1.y, v2.y) + eps && y < max(v1.y, v2.y) - eps
    return if (inH && inV) ScenePoint(x, y) else null
}

/** 点是否严格位于正交线段内部（不含端点）。 */
internal fun pointOnSegmentInterior(p: ScenePoint, a: ScenePoint, b: ScenePoint): Boolean {
    val eps = SceneRect.EPS
    return if (abs(a.y - b.y) <= eps) {
        abs(p.y - a.y) <= eps && p.x > min(a.x, b.x) + eps && p.x < max(a.x, b.x) - eps
    } else if (abs(a.x - b.x) <= eps) {
        abs(p.x - a.x) <= eps && p.y > min(a.y, b.y) + eps && p.y < max(a.y, b.y) - eps
    } else false
}

/** 两条共线正交线段的重叠长度（>0 表示叠线行走）。 */
internal fun collinearOverlap(a1: ScenePoint, a2: ScenePoint, b1: ScenePoint, b2: ScenePoint): Float {
    val eps = SceneRect.EPS
    return when {
        abs(a1.y - a2.y) <= eps && abs(b1.y - b2.y) <= eps && abs(a1.y - b1.y) <= eps ->
            max(0f, min(max(a1.x, a2.x), max(b1.x, b2.x)) - max(min(a1.x, a2.x), min(b1.x, b2.x)))
        abs(a1.x - a2.x) <= eps && abs(b1.x - b2.x) <= eps && abs(a1.x - b1.x) <= eps ->
            max(0f, min(max(a1.y, a2.y), max(b1.y, b2.y)) - max(min(a1.y, a2.y), min(b1.y, b2.y)))
        else -> 0f
    }
}

/** 折线总长（dp）。 */
internal fun polylineLength(points: List<ScenePoint>): Float {
    var sum = 0f
    for (i in 0 until points.size - 1) {
        sum += abs(points[i + 1].x - points[i].x) + abs(points[i + 1].y - points[i].y)
    }
    return sum
}

/** 去掉重复点与共线中间点，得到最简折线（保持正交性不变）。 */
internal fun simplifyPolyline(points: List<ScenePoint>): List<ScenePoint> {
    val eps = SceneRect.EPS
    val out = ArrayList<ScenePoint>(points.size)
    for (p in points) {
        if (out.isEmpty() || abs(out.last().x - p.x) > eps || abs(out.last().y - p.y) > eps) out += p
    }
    var i = 1
    while (i < out.size - 1) {
        val a = out[i - 1]; val b = out[i]; val c = out[i + 1]
        val collinear = (abs(a.x - b.x) <= eps && abs(b.x - c.x) <= eps) ||
            (abs(a.y - b.y) <= eps && abs(b.y - c.y) <= eps)
        if (collinear) out.removeAt(i) else i++
    }
    return out
}
