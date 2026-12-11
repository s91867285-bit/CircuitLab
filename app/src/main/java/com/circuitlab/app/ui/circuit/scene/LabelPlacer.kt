package com.circuitlab.app.ui.circuit.scene

import kotlin.math.max

/** 一个待放置标签：文本 + 尺寸（绘制层实测或 [LabelPlacer.estimateSize] 估算）+ 锚点元件矩形。 */
data class LabelRequest(
    val componentId: String,
    val text: String,
    val size: SceneSize,
    val anchor: SceneRect
)

/** 标签放置结果：已放标签（按请求顺序）+ 放不下而省略的元件 id。 */
data class LabelPlacementResult(
    val labels: List<SceneLabel>,
    val unplacedComponentIds: List<String>
)

/**
 * 标签放置（纯逻辑），硬约束零妥协：
 * - 标签矩形必须完全在视口内（视口裁剪）；
 * - 与元件矩形、导线折线、已放标签零重叠（留小净空）；
 * - 候选为锚点 8 个方向（N/S/E/W/NE/NW/SE/SW），距离由近到远逐档尝试；
 * - 8 方向全被堵时全视口网格扫描兜底找最近空位；仍无空位则省略该标签，
 *   绝不以重叠换放置。被推远的标签带引线指回锚点。
 * 字号固定 12sp；画布缩放时由调用方用 [fontSizeSpForScale] 换算以保持视觉大小不变。
 */
object LabelPlacer {

    /** 标签固定字号 sp。 */
    const val FONT_SIZE_SP = 12f

    /**
     * 缩放保持：场景坐标随画布 scale 放大时，绘制字号应除以 scale，
     * 使标签视觉大小恒为 [baseSp]。scale 非法时回退 [baseSp]。
     */
    fun fontSizeSpForScale(scale: Float, baseSp: Float = FONT_SIZE_SP): Float =
        if (scale.isFinite() && scale > 0.01f) baseSp / scale else baseSp

    /**
     * 纯逻辑文本尺寸估算（绘制层有实测值时应优先传实测）：
     * 汉字约 1.0 字宽、拉丁/数字约 0.58、空格 0.32，另加内边距；高度 1.67 倍字号。
     */
    fun estimateSize(text: String, fontSizeSp: Float = FONT_SIZE_SP): SceneSize {
        var units = 0f
        for (ch in text) {
            units += when {
                ch.code >= 0x2E80 -> 1.0f          // CJK
                ch == 'Ω' || ch == 'ω' -> 0.9f
                ch == ' ' -> 0.32f
                ch == '.' || ch == ',' || ch == ':' -> 0.3f
                ch == '+' || ch == '-' || ch == '=' -> 0.6f
                else -> 0.58f
            }
        }
        val width = max(24f, units * fontSizeSp + 8f)
        return SceneSize(width, fontSizeSp * 1.67f)
    }

    /**
     * 批量放置：大标签先放（更难找位置），结果按请求顺序返回。
     * [componentRects] 为全部元件矩形（障碍），[wirePolylines] 为全部导线折线（障碍）。
     */
    fun place(
        requests: List<LabelRequest>,
        componentRects: List<SceneRect>,
        wirePolylines: List<List<ScenePoint>>,
        viewport: SceneRect,
        config: SceneConfig = SceneConfig()
    ): LabelPlacementResult {
        val placedRects = ArrayList<SceneRect>()
        val byId = HashMap<String, SceneLabel>()
        val unplaced = ArrayList<String>()
        val order = requests.indices.sortedByDescending {
            requests[it].size.width * requests[it].size.height
        }
        for (index in order) {
            val req = requests[index]
            val label = placeOne(req, componentRects, wirePolylines, placedRects, viewport, config)
            if (label == null) {
                unplaced += req.componentId
            } else {
                placedRects += label.rect
                byId[req.componentId] = label
            }
        }
        return LabelPlacementResult(
            labels = requests.mapNotNull { byId[it.componentId] },
            unplacedComponentIds = unplaced
        )
    }

    // ---------------- 内部 ----------------

    /** 8 候选方向（dx, dy），顺序即同距离下的偏好：上、下、右、左、右上、左上、右下、左下。 */
    private val DIRECTIONS = listOf(
        0 to -1, 0 to 1, 1 to 0, -1 to 0,
        1 to -1, -1 to -1, 1 to 1, -1 to 1
    )

    /** 在基础间隔之上逐档外推的距离 dp。 */
    private val EXTRA_DISTANCES = listOf(0f, 12f, 24f, 42f, 66f, 96f, 138f, 192f, 264f)

    /** 超过此额外距离视为「被推远」，需要引线。 */
    private const val LEADER_THRESHOLD = 12f

    private fun placeOne(
        req: LabelRequest,
        componentRects: List<SceneRect>,
        wirePolylines: List<List<ScenePoint>>,
        placedRects: List<SceneRect>,
        viewport: SceneRect,
        config: SceneConfig
    ): SceneLabel? {
        // 1) 8 方向 × 距离档位，由近到远
        for (extra in EXTRA_DISTANCES) {
            for ((dx, dy) in DIRECTIONS) {
                val rect = candidateRect(req, dx, dy, config.labelGapDp + extra)
                if (isValid(rect, componentRects, wirePolylines, placedRects, viewport)) {
                    return makeLabel(req, rect, withLeader = extra > LEADER_THRESHOLD, config)
                }
            }
        }
        // 2) 兜底：全视口网格扫描，取距锚点最近的合法位置（必带引线）
        val step = config.routeStepDp.coerceAtLeast(6f)
        val candidates = ArrayList<SceneRect>()
        var x = viewport.left + 2f
        while (x + req.size.width <= viewport.right - 2f + SceneRect.EPS) {
            var y = viewport.top + 2f
            while (y + req.size.height <= viewport.bottom - 2f + SceneRect.EPS) {
                candidates += SceneRect(x, y, req.size.width, req.size.height)
                y += step
            }
            x += step
        }
        val anchorCenter = req.anchor.center
        candidates.sortBy { rect ->
            val dx = rect.center.x - anchorCenter.x
            val dy = rect.center.y - anchorCenter.y
            dx * dx + dy * dy
        }
        for (rect in candidates) {
            if (isValid(rect, componentRects, wirePolylines, placedRects, viewport)) {
                return makeLabel(req, rect, withLeader = true, config)
            }
        }
        return null // 视口实在放不下：省略，保硬约束
    }

    private fun candidateRect(req: LabelRequest, dx: Int, dy: Int, gap: Float): SceneRect {
        val anchor = req.anchor
        val cx = anchor.center.x + dx * (anchor.width / 2f + req.size.width / 2f + gap)
        val cy = anchor.center.y + dy * (anchor.height / 2f + req.size.height / 2f + gap)
        return SceneRect.fromCenter(ScenePoint(cx, cy), req.size)
    }

    /**
     * 硬约束校验：视口内（留 1dp 边）+ 不压元件（2dp 净空）+ 不压已放标签（2dp 净空）
     * + 导线不穿标签（1dp 净空）。
     */
    private fun isValid(
        rect: SceneRect,
        componentRects: List<SceneRect>,
        wirePolylines: List<List<ScenePoint>>,
        placedRects: List<SceneRect>,
        viewport: SceneRect
    ): Boolean {
        if (!viewport.inflated(-1f).contains(rect)) return false
        val inflated = rect.inflated(2f)
        if (componentRects.any { inflated.intersects(it) }) return false
        if (placedRects.any { inflated.intersects(it) }) return false
        val wireZone = rect.inflated(1f)
        for (line in wirePolylines) {
            for (s in 0 until line.size - 1) {
                if (segmentIntersectsRectInterior(line[s], line[s + 1], wireZone)) return false
            }
        }
        return true
    }

    private fun makeLabel(
        req: LabelRequest,
        rect: SceneRect,
        withLeader: Boolean,
        config: SceneConfig
    ): SceneLabel {
        val anchorPoint = req.anchor.closestPoint(rect.center)
        return SceneLabel(
            componentId = req.componentId,
            text = req.text,
            rect = rect,
            anchorPoint = anchorPoint,
            leaderStart = if (withLeader) anchorPoint else null,
            leaderEnd = if (withLeader) rect.closestPoint(req.anchor.center) else null,
            fontSizeSp = config.labelFontSizeSp
        )
    }

}
