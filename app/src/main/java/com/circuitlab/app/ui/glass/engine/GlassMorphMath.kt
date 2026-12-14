package com.circuitlab.app.ui.glass.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * V23 液态玻璃形态数学（纯函数、无 Android 依赖，可单测）。
 *
 * 对应 LiquidGlass v3.4 视频逐控件的形变语义：所有控件共用同一套
 * 形态曲线（液滴颈部融合 / 从锚点长出 / 透镜旅行放大 / 拇指拉伸 /
 * 玻璃盖膨胀 / 胶囊展开 / 升起 / 扫掠波前），组件层只把这里的
 * 进度映射到各自的尺寸/透明度/圆角，不再各处散写曲线与阈值。
 * 输入进度一律先钳到合法域，弹簧过冲（>1 / <0）由调用方决定是否
 * 保留（scale 类保留过冲，alpha/比例类钳制）。
 */
object GlassMorphMath {

    fun clamp01(v: Float): Float = v.coerceIn(0f, 1f)

    /** 三次方衰减（与 shader bendFactor 同公式）：边缘 1、深入带宽后 0。 */
    fun bend(distance: Float, edgeBand: Float): Float {
        if (edgeBand <= 0f) return 0f
        val t = clamp01(1f + distance / edgeBand)
        return t * t * t
    }

    /** 平滑阶梯（Hermite）：0..1 内两端斜率 0，中段最陡。 */
    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = clamp01((x - edge0) / (edge1 - edge0))
        return t * t * (3f - 2f * t)
    }

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    // ---------------- Button：按下膨胀 + 背景折射弯曲 ----------------

    /**
     * 按下膨胀倍率：[press] 0..1（弹簧驱动，可过冲）映射到
     * 1..[maxScale]；过冲时线性外推保留果冻回弹，负压（回弹 undershoot）
     * 钳到不低于 0.96 防按钮塌陷。
     */
    fun swellScale(press: Float, maxScale: Float): Float =
        max(0.96f, 1f + (maxScale - 1f) * press)

    /**
     * 按下时背景折射弯曲增益：静止 1.0，按满 [peak]（视频里按钮
     * 膨胀时身后页面被弯得更厉害）；松手随 press 回落同步收回。
     */
    fun pressBendGain(press: Float, peak: Float = 1.45f): Float =
        1f + (peak - 1f) * clamp01(press)

    // ---------------- ActionButton / ButtonGroup：液滴融合 ----------------

    /**
     * 两液滴之间的颈部半宽（metaball 近似）：[gap] 为两圆边缘间距
     * （负=重叠），[radius] 为较小液滴半径。重叠时颈宽=半径（完全
     * 融合），间距超过 1.2×半径时颈断开（0），中间按圆弧几何收细
     * ——视频里箭头液滴被按下时颈先拉长变细、再整颗熔进按钮。
     */
    fun dropletNeckHalfWidth(gap: Float, radius: Float): Float {
        if (radius <= 0f) return 0f
        if (gap <= 0f) return radius
        val reach = radius * 1.2f
        if (gap >= reach) return 0f
        val t = gap / reach
        return radius * sqrt(max(0f, 1f - t * t)) * (1f - 0.35f * t)
    }

    /**
     * ActionButton 熔合进度映射：[progress] 0=箭头液滴独立在按钮外，
     * 1=完全熔入。返回 [液滴中心偏移比例, 液滴半径比例, 按钮宽度比例]：
     * 前 60% 液滴向按钮靠拢且颈部拉伸（半径微缩），后 40% 半径
     * 快速收进按钮、按钮宽度先涨后落定到完成态宽度。
     */
    fun actionDropletMelt(progress: Float, out: FloatArray) {
        val p = clamp01(progress)
        val approach = smoothstep(0f, 0.6f, p)
        val melt = smoothstep(0.55f, 1f, p)
        out[0] = 1f - approach // 偏移：1=原位，0=贴到按钮边缘
        out[1] = (1f - 0.18f * approach) * (1f - melt) // 半径比例
        // 按钮宽度：熔入时先膨胀 6% 再落定（体积守恒的视觉补偿）
        out[2] = 1f + 0.06f * kotlin.math.sin(melt * Math.PI.toFloat())
    }

    // ---------------- Tabs：透镜放大旅行 ----------------

    /**
     * 透镜旅行中的速度拉伸：|速度| 越大横向越拉长（上限 [maxStretch]），
     * 纵向按体积守恒收缩。返回 [scaleX, scaleY]。
     */
    fun lensTravelStretch(velocityPxPerSec: Float, maxStretch: Float = 0.22f): FloatArray {
        val s = 1f + (abs(velocityPxPerSec) / 2400f).coerceIn(0f, maxStretch)
        return floatArrayOf(s, 1f / s)
    }

    /** 零分配版：结果写入调用方复用的 [out]（绘制期逐帧调用）。 */
    fun lensTravelStretch(
        velocityPxPerSec: Float,
        maxStretch: Float = 0.22f,
        out: FloatArray
    ) {
        val s = 1f + (abs(velocityPxPerSec) / 2400f).coerceIn(0f, maxStretch)
        out[0] = s
        out[1] = 1f / s
    }

    /**
     * 透镜下内容放大倍率随旅行进度：静止 [restMagnify]，旅行中段
     * （两段之间）升到 [travelMagnify]，落定回落——视频里选中透镜
     * 经过的文字被放大、停稳后恢复清晰。
     */
    fun lensTravelMagnify(
        fractionalPos: Float,
        restMagnify: Float,
        travelMagnify: Float
    ): Float {
        val frac = abs(fractionalPos - kotlin.math.round(fractionalPos))
        val mid = (frac * 2f).coerceIn(0f, 1f) // 段中心 0、段界 1
        return lerp(restMagnify, travelMagnify, mid * mid)
    }

    // ---------------- Badge：文字穿玻璃 ----------------

    /**
     * 徽标内第 [index]/[count] 个字符的边缘弯曲偏移（dp 比例）：
     * 靠近胶囊两端圆弧的字符被「弯」向内侧并微缩，中间字符平直
     * ——视频里文字流过玻璃、边缘逐字弯折。返回 [yOffsetRatio, scale]，
     * yOffsetRatio 以字号为单位（正=下沉）。
     */
    fun badgeCharBend(index: Int, count: Int, out: FloatArray) {
        if (count <= 1) {
            out[0] = 0f; out[1] = 1f; return
        }
        val t = index.toFloat() / (count - 1).toFloat() // 0..1
        val edge = abs(t - 0.5f) * 2f // 中心 0、两端 1
        val bendAmt = edge * edge * edge
        out[0] = 0.10f * bendAmt
        out[1] = 1f - 0.14f * bendAmt
    }

    // ---------------- SlideToConfirm：玻璃拇指 ----------------

    /** 滑动确认完成阈值：拖过轨道 88% 松手即确认（视频拇指近末端才触发），未满弹簧回弹。 */
    const val SLIDE_CONFIRM_THRESHOLD = 0.88f

    fun slideConfirmDone(progress: Float): Boolean =
        progress >= SLIDE_CONFIRM_THRESHOLD

    /**
     * 玻璃拇指拖动拉伸：进度越接近末端拇指越宽（液滴被轨道末端
     * 吸住拉长），松手未确认时随回弹进度同步收回。返回宽度倍率。
     */
    fun slideThumbStretch(progress: Float, dragging: Boolean): Float {
        val p = clamp01(progress)
        val base = if (dragging) 1.18f else 1f
        return base + 0.22f * smoothstep(0.55f, 1f, p)
    }

    // ---------------- Slider：宽透镜拇指 ----------------

    /**
     * 滑杆拇指宽透镜：按下/拖动时拇指打开成宽透镜（宽倍率
     * [openScale]），拖动速度再叠加横向拉伸；静止收回圆拇指。
     * 返回 [widthScale, heightScale]，高度纵向同胀（视频宽透镜高约 ×1.86/静止拇指）。
     */
    fun sliderThumbLens(
        press: Float,
        velocityPxPerSec: Float,
        openScale: Float = 1.72f,
        out: FloatArray
    ) {
        val open = 1f + (openScale - 1f) * clamp01(press)
        val stretch = (abs(velocityPxPerSec) / 3200f).coerceIn(0f, 0.14f)
        val w = open * (1f + stretch)
        out[0] = w
        // 视频宽透镜纵向同胀（高约 ×1.86/静止拇指，本体基数已高，
        // 此处 ×1.08），不再体积守恒压扁；速度拉伸只轻微压高。
        out[1] = ((1f + 0.08f * clamp01(press)) / (1f + stretch * 0.35f))
            .coerceIn(0.92f, 1.10f)
    }

    // ---------------- Switch：旋钮玻璃化 ----------------

    /**
     * 开关旋钮玻璃化程度：穿越中段（progress≈0.5）最清澈膨胀，
     * 两端落定为实心。返回 [clearAmount 0..1, swellScale]。
     */
    fun switchKnobGlass(progress: Float, out: FloatArray) {
        val p = clamp01(progress)
        val mid = 1f - abs(p - 0.5f) * 2f
        val clear = mid * mid * (3f - 2f * mid)
        out[0] = clear
        out[1] = 1f + 0.36f * clear
    }

    // ---------------- Checkbox：玻璃盖 ----------------

    /**
     * 复选框玻璃盖：按下膨胀 [press]、勾选标记在盖下绘制的比例
     * 随 [checkedProgress] 0..1 两段画出（短划 0..0.4、长划 0.4..1）。
     * 返回 [capScale, shortStroke, longStroke]。
     */
    fun checkboxCap(press: Float, checkedProgress: Float, out: FloatArray) {
        out[0] = swellScale(press, 1.26f)
        val p = clamp01(checkedProgress)
        out[1] = clamp01(p / 0.4f)
        out[2] = clamp01((p - 0.4f) / 0.6f)
    }

    // ---------------- Select/Menu/Popover：从按钮液态长出 ----------------

    /**
     * 从锚点按钮长出的形态：[progress] 0=与按钮同形同位，
     * 1=完整菜单。返回 [scaleX, scaleY, alpha, cornerRatio]：
     * 纵向比横向长得慢（颈部拉伸感），圆角从胶囊（1）收到菜单
     * 大圆角（[endCornerRatio]），alpha 前段快速跟上防「空壳」。
     * 变换原点由调用方设在锚点侧（上/下/左/右）。
     */
    fun growFromAnchor(progress: Float, endCornerRatio: Float = 0.16f, out: FloatArray) {
        val p = progress // 允许弹簧过冲，scale 保留弹性
        val pc = clamp01(p)
        out[0] = lerp(0.42f, 1f, p)
        out[1] = lerp(0.30f, 1f, smoothstep(0f, 1f, pc) * 0.35f + p * 0.65f)
        out[2] = smoothstep(0.08f, 0.55f, pc)
        out[3] = lerp(1f, endCornerRatio, pc)
    }

    /** 长出过程中的颈部（按钮与菜单之间的液颈）可见度：中段最明显。 */
    fun growNeckAlpha(progress: Float): Float {
        val p = clamp01(progress)
        return kotlin.math.sin(p * Math.PI.toFloat()).coerceIn(0f, 1f) * 0.70f
    }

    // ---------------- Search：分层液滴 ----------------

    /**
     * 搜索框分层液滴：聚焦时放大镜液滴、输入区、清除液滴三层
     * 依次错峰膨胀（stagger）。[layer] 0/1/2，返回该层 scale。
     */
    fun searchLayerScale(focusProgress: Float, layer: Int): Float {
        val start = layer.coerceIn(0, 2) * 0.14f
        val local = smoothstep(start, start + 0.64f, clamp01(focusProgress))
        return 1f + 0.05f * local
    }

    // ---------------- Input：清除钮液滴 ----------------

    /**
     * 清除钮液滴出现：有文字时液滴从输入框右缘「挤」出来
     * （scale 弹簧过冲由调用方弹簧提供），无文字缩回消失。
     * 返回 [scale, alpha]，alpha 略滞后于 scale 防闪烁。
     */
    fun clearDroplet(visibleProgress: Float, out: FloatArray) {
        out[0] = max(0f, visibleProgress)
        out[1] = smoothstep(0.25f, 1f, clamp01(visibleProgress))
    }

    // ---------------- Dialog：玻璃升起 ----------------

    /**
     * 对话框升起：[progress] 0..1（弹簧可过冲）映射
     * [translationYRatio（以对话框高为单位）, scale, alpha, scrimAlpha]：
     * 自下方升起 + 微放大落定，遮罩同步压暗（页面在玻璃后等待）。
     */
    fun dialogRise(progress: Float, out: FloatArray) {
        val p = progress
        val pc = clamp01(p)
        out[0] = (1f - p) * 0.14f
        out[1] = lerp(0.94f, 1f, p)
        out[2] = smoothstep(0f, 0.5f, pc)
        out[3] = 0.45f * pc
    }

    // ---------------- Accordion：胶囊展开 ----------------

    /**
     * 手风琴胶囊展开：折叠时是胶囊（圆角=高/2），展开时圆角收到
     * 卡片大圆角、内容区高度比例随进度。返回 [cornerRatio, contentAlpha]，
     * cornerRatio 以当前高度一半为 1。
     */
    fun accordionCapsule(progress: Float, out: FloatArray) {
        val pc = clamp01(progress)
        out[0] = lerp(1f, 0.30f, smoothstep(0f, 0.7f, pc))
        out[1] = smoothstep(0.25f, 0.9f, pc)
    }

    // ---------------- Toast：页面倾靠 + 升起 ----------------

    /**
     * Toast 升起：[progress] 0..1 映射 [translationYRatio, scale, alpha]，
     * 自底部浮出并微过冲落定；页面倾靠（lean）由调用方对内容层
     * 施加 [toastPageLean] 的微缩放/位移。
     */
    fun toastRise(progress: Float, out: FloatArray) {
        val p = progress
        val pc = clamp01(p)
        out[0] = (1f - p) * 0.9f
        out[1] = lerp(0.93f, 1f, p)
        out[2] = smoothstep(0f, 0.4f, pc)
    }

    /** Toast 出现时页面向 Toast 方向倾靠的量（内容 scale 增量）。 */
    fun toastPageLean(progress: Float): Float = 0.008f * clamp01(progress)

    // ---------------- Sweep：色彩波扫掠转场 ----------------

    /**
     * 扫掠波前位置（以屏宽为单位，-0.25..1.25）：波带宽 0.5 屏，
     * 新页在波后显现。返回 [waveCenter, bandAlpha]，两端 alpha 归零
     * 防转场首尾闪色带。
     */
    fun sweepWave(progress: Float, out: FloatArray) {
        val pc = clamp01(progress)
        out[0] = lerp(-0.25f, 1.25f, pc)
        out[1] = kotlin.math.sin(pc * Math.PI.toFloat()).coerceIn(0f, 1f)
    }

    /** 扫掠波带内某点（xRatio 0..1）的强度：波前中心最强、边缘衰减。 */
    fun sweepIntensityAt(xRatio: Float, waveCenter: Float, bandWidth: Float = 0.62f): Float {
        val d = abs(xRatio - waveCenter) / max(bandWidth, 0.01f)
        return exp(-d * d * 2.2f)
    }

    // ---------------- Card：边缘折射 ----------------

    /**
     * 卡片边缘折射带强度随按压/滚动速度：静止保留基础边缘弯曲
     * （[base]），按压时边缘折射增强，内容滑过卡片边缘时弯曲。
     */
    fun cardEdgeRefraction(press: Float, base: Float = 0.55f): Float =
        (base + 0.45f * clamp01(press)).coerceIn(0f, 1f)

    /** 指数衰减跟随（帧率无关）：current 向 target 靠拢，rate 越大越快。 */
    fun expFollow(current: Float, target: Float, rate: Float, dtSec: Float): Float {
        val k = 1f - exp(-rate * dtSec.coerceIn(0f, 0.05f))
        return current + (target - current) * k
    }
}
