package com.circuitlab.app.ui.circuit

import kotlin.math.abs
import kotlin.math.round

/**
 * 画布坐标换算纯函数层（拖放修复 D）：无 Android / Compose 依赖，可 JVM 单测。
 *
 * 坐标系约定（全画布唯一口径，绘制/命中/放置/拖动共用）：
 * - 屏幕坐标 screenPx：画布布局节点内的像素坐标（pointerInput 的 position、
 *   Canvas 绘制坐标），原点在画布左上角，与画布在页面中的位置无关；
 * - 基础坐标 basePx：世界 dp × density，未叠加相机缩放/平移的像素坐标；
 * - 世界坐标 worldDp：scene 管线坐标（dp），视口左上角为原点；
 * - 归一化坐标 normalized：EditorState 存档坐标，x = worldDp.x / 视口宽 dp，
 *   y = worldDp.y / 视口高 dp（等价 basePx / 画布像素尺寸）。
 *
 * 相机变换：screenPx = centerPx + (basePx - centerPx) * scale + panPx，
 * 其中 centerPx 为画布像素中心。逆变换必须先减 pan 再除 scale；
 * 工具箱拖放等画布外入口若漏掉 scale/pan，落点会系统性偏移（修复前 bug）。
 */
data class CanvasVec(val x: Float, val y: Float) {
    operator fun plus(other: CanvasVec) = CanvasVec(x + other.x, y + other.y)
    operator fun minus(other: CanvasVec) = CanvasVec(x - other.x, y - other.y)
    operator fun times(factor: Float) = CanvasVec(x * factor, y * factor)
    operator fun div(divisor: Float) = CanvasVec(x / divisor, y / divisor)
    fun isFinite(): Boolean = x.isFinite() && y.isFinite()

    companion object { val ZERO = CanvasVec(0f, 0f) }
}

/** 一次单指手势的归属裁决结果（命中优先级，见 [CanvasCoordinates.resolveGestureTarget]）。 */
enum class GestureTarget { PLACEMENT, TERMINAL, SLIDER, COMPONENT, WIRE, BACKGROUND }

object CanvasCoordinates {

    /** scene 网格步长 dp（与 SceneConfig.gridStepDp / 背景网格一致）。 */
    const val GRID_STEP_DP = 24f

    /** 元件最小触控边长 dp（命中区下限）。 */
    const val MIN_TOUCH_DP = 44f

    /**
     * 端子/滑片「精确命中」半径 dp：手指落在此半径内才允许它们抢占元件本体拖动；
     * 本体内部其余区域一律拖元件（修复前 22dp 热区盖住本体两端、只剩中段可拖）。
     * 本体外仍用完整 22dp 热区（触控直径 44dp）。
     */
    const val PRECISE_HIT_RADIUS_DP = 13f

    private fun safeScale(scale: Float): Float =
        if (scale.isFinite() && scale > 0f) scale else 1f

    private fun safeDensity(density: Float): Float =
        if (density.isFinite() && density > 0f) density else 1f

    private fun centerPx(canvasWidthPx: Float, canvasHeightPx: Float) =
        CanvasVec(canvasWidthPx / 2f, canvasHeightPx / 2f)

    /** 基础像素 -> 屏幕像素（相机正变换，绘制用）。 */
    fun basePxToScreen(
        basePx: CanvasVec, canvasWidthPx: Float, canvasHeightPx: Float,
        scale: Float, panPx: CanvasVec
    ): CanvasVec {
        val center = centerPx(canvasWidthPx, canvasHeightPx)
        return center + (basePx - center) * safeScale(scale) + panPx
    }

    /** 屏幕像素 -> 基础像素（相机逆变换，命中/放置/拖动用）。 */
    fun screenToBasePx(
        screenPx: CanvasVec, canvasWidthPx: Float, canvasHeightPx: Float,
        scale: Float, panPx: CanvasVec
    ): CanvasVec {
        val center = centerPx(canvasWidthPx, canvasHeightPx)
        return center + (screenPx - center - panPx) / safeScale(scale)
    }

    /** 世界 dp -> 屏幕像素。 */
    fun worldDpToScreen(
        worldDp: CanvasVec, canvasWidthPx: Float, canvasHeightPx: Float,
        density: Float, scale: Float, panPx: CanvasVec
    ): CanvasVec = basePxToScreen(
        worldDp * safeDensity(density), canvasWidthPx, canvasHeightPx, scale, panPx
    )

    /** 屏幕像素 -> 世界 dp（落点中心对准手指：返回值即元件中心应落的世界坐标）。 */
    fun screenToWorldDp(
        screenPx: CanvasVec, canvasWidthPx: Float, canvasHeightPx: Float,
        density: Float, scale: Float, panPx: CanvasVec
    ): CanvasVec = screenToBasePx(
        screenPx, canvasWidthPx, canvasHeightPx, scale, panPx
    ) / safeDensity(density)

    /** 屏幕像素 -> 归一化存档坐标（放置落点；含相机逆变换）。 */
    fun screenToNormalized(
        screenPx: CanvasVec, canvasWidthPx: Float, canvasHeightPx: Float,
        scale: Float, panPx: CanvasVec
    ): CanvasVec {
        if (canvasWidthPx <= 0f || canvasHeightPx <= 0f) return CanvasVec(0.5f, 0.5f)
        val base = screenToBasePx(screenPx, canvasWidthPx, canvasHeightPx, scale, panPx)
        return CanvasVec(base.x / canvasWidthPx, base.y / canvasHeightPx)
    }

    /** 归一化存档坐标 -> 屏幕像素（与 [screenToNormalized] 互逆）。 */
    fun normalizedToScreen(
        normalized: CanvasVec, canvasWidthPx: Float, canvasHeightPx: Float,
        scale: Float, panPx: CanvasVec
    ): CanvasVec = basePxToScreen(
        CanvasVec(normalized.x * canvasWidthPx, normalized.y * canvasHeightPx),
        canvasWidthPx, canvasHeightPx, scale, panPx
    )

    /**
     * 拖动中的元件中心（基础像素）：起始中心 + 手指位移 / scale。
     * 保留抓取偏移（手指按下时相对中心的偏移全程不变，中心不跳到手指处），
     * 且屏幕位移与元件屏幕位移严格 1:1 跟手（位移先除 scale 回基础坐标）。
     */
    fun dragCenterBasePx(
        startCenterBasePx: CanvasVec, downScreenPx: CanvasVec,
        currentScreenPx: CanvasVec, scale: Float
    ): CanvasVec = startCenterBasePx + (currentScreenPx - downScreenPx) / safeScale(scale)

    /** 单值吸附到最近网格点；偏移恒 ≤ 半格，非有限值原样返回。 */
    fun snapWorldDp(valueDp: Float, stepDp: Float = GRID_STEP_DP): Float {
        if (!valueDp.isFinite() || !stepDp.isFinite() || stepDp <= 0f) return valueDp
        return round(valueDp / stepDp) * stepDp
    }

    /** 世界坐标吸附到最近网格点（每轴偏移 ≤ 半格）。 */
    fun snapWorldDp(pointDp: CanvasVec, stepDp: Float = GRID_STEP_DP): CanvasVec =
        CanvasVec(snapWorldDp(pointDp.x, stepDp), snapWorldDp(pointDp.y, stepDp))

    /**
     * 归一化坐标按世界网格吸附：先换算到世界 dp 吸附再换回，
     * 避免旧版归一化步长（0.025）与 24dp 世界网格双重吸附叠加偏移。
     */
    fun snapNormalized(
        normalized: CanvasVec, viewportWidthDp: Float, viewportHeightDp: Float,
        stepDp: Float = GRID_STEP_DP
    ): CanvasVec {
        if (viewportWidthDp <= 0f || viewportHeightDp <= 0f) return normalized
        val world = CanvasVec(
            normalized.x * viewportWidthDp, normalized.y * viewportHeightDp
        )
        val snapped = snapWorldDp(world, stepDp)
        return CanvasVec(snapped.x / viewportWidthDp, snapped.y / viewportHeightDp)
    }

    /**
     * 元件命中区单侧外扩（屏幕像素）：与绘制同源的 scene 矩形外扩，
     * 只补足到最小触控边长 [MIN_TOUCH_DP]，且外扩不随缩放无限放大
     * （修复前 14dp×scale 在放大时抢占邻居、缩小时又不足 44dp）。
     * @param rectScreenSizePx 元件矩形在屏幕上的边长（已含 scale）
     */
    fun hitInflatePx(rectScreenSizePx: Float, density: Float): Float {
        val minTouchPx = MIN_TOUCH_DP * safeDensity(density)
        val needed = (minTouchPx - rectScreenSizePx) / 2f
        val cap = 22f * safeDensity(density)
        return needed.coerceIn(0f, cap)
    }

    /**
     * 单指手势归属裁决（按下时定一次，拖动全程不变）：
     * 1. 放置模式：整幅画布都是放置落点（按下拖动预览、松手落点），不拖元件/不平移；
     * 2. 连线模式或已有待连端子：端子优先（连线意图明确），其次滑片/元件；
     * 3. 普通模式：手指在元件本体（scene 矩形）内时拖元件优先，
     *    只有精确压中端子点/滑片柄（≤[PRECISE_HIT_RADIUS_DP]）才抢占；
     *    本体外依次端子（44dp 热区）> 滑片（44dp 热区）> 元件外扩区 > 导线 > 背景平移。
     * 距离为负表示未命中该对象。
     */
    fun resolveGestureTarget(
        placementActive: Boolean,
        wiringOrPending: Boolean,
        insideComponentBody: Boolean,
        terminalDistanceDp: Float,
        sliderDistanceDp: Float,
        componentHit: Boolean,
        wireHit: Boolean,
        terminalRadiusDp: Float = MIN_TOUCH_DP / 2f,
        sliderRadiusDp: Float = MIN_TOUCH_DP / 2f
    ): GestureTarget {
        if (placementActive) return GestureTarget.PLACEMENT
        val terminalHit = terminalDistanceDp in 0f..terminalRadiusDp
        val sliderHit = sliderDistanceDp in 0f..sliderRadiusDp
        if (wiringOrPending) {
            return when {
                terminalHit -> GestureTarget.TERMINAL
                sliderHit -> GestureTarget.SLIDER
                componentHit -> GestureTarget.COMPONENT
                wireHit -> GestureTarget.WIRE
                else -> GestureTarget.BACKGROUND
            }
        }
        if (insideComponentBody) {
            return when {
                terminalDistanceDp in 0f..PRECISE_HIT_RADIUS_DP -> GestureTarget.TERMINAL
                sliderDistanceDp in 0f..PRECISE_HIT_RADIUS_DP -> GestureTarget.SLIDER
                else -> GestureTarget.COMPONENT
            }
        }
        return when {
            terminalHit -> GestureTarget.TERMINAL
            sliderHit -> GestureTarget.SLIDER
            componentHit -> GestureTarget.COMPONENT
            wireHit -> GestureTarget.WIRE
            else -> GestureTarget.BACKGROUND
        }
    }

    /** 两点距离（dp 或 px 均可，调用方保证同单位）。 */
    fun distance(a: CanvasVec, b: CanvasVec): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    /** 吸附偏移是否在半格内（测试/断言用）。 */
    fun snapOffsetWithinHalfCell(valueDp: Float, stepDp: Float = GRID_STEP_DP): Boolean =
        abs(snapWorldDp(valueDp, stepDp) - valueDp) <= stepDp / 2f + 0.001f
}
