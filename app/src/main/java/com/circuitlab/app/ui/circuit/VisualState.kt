package com.circuitlab.app.ui.circuit

import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 精修 P2 视觉状态词表（文档 4.5/4.7，关闭 L08–L10 的颜色语义部分）。
 *
 * 纯 Kotlin、无 Compose 依赖：画布绘制、图例、单测共用同一份判定，
 * 颜色本身取 ui/theme/Tokens.Colors 的语义令牌（Selected/Warning/
 * WireIdle/WireLive/LampWarm），本文件只决定「哪个状态」。
 *
 * 词表（与菜单「图例」逐条对应，见 [LEGEND_ENTRIES]）：
 * - 选中 = 2dp 青蓝描边 + 8dp 圆角外框；橙色只用于警告/过载/待连端子；
 * - 端子：空闲空心环、已连接实心、待连橙色脉冲环、可吸附目标放大、
 *   灰蓝 = 已连接但无电流（未连接端子不再橙色警告化）；
 * - 导线：未通电灰蓝、通电青绿、选中青蓝加粗、短路红；
 * - 灯泡：暖黄内填充 + 柔光，亮度 sqrt(P/Prated)，超额定转警告橙。
 */
object VisualVocab {
    /** 选中外框描边宽 dp。 */
    const val SELECTED_STROKE_DP: Float = 2f

    /** 选中外框圆角 dp。 */
    const val SELECTED_CORNER_DP: Float = 8f

    /** 选中导线加粗倍率（基础线宽 2dp）。 */
    const val SELECTED_WIRE_WIDTH_FACTOR: Float = 1.5f

    /** 滑动变阻器滑片箭头最小尺寸 dp（箭头长边，文档 4.7）。 */
    const val RHEOSTAT_ARROW_DP: Float = 16f

    /** 滑片画布拖动热区直径 dp（半径 22dp）。 */
    const val RHEOSTAT_HIT_DIAMETER_DP: Float = 44f

    /** 可吸附目标端子的放大倍率（相对空闲端子视觉半径）。 */
    const val SNAP_TERMINAL_SCALE: Float = 2.2f

    /** 灯泡判定超额定的功率比阈值（留 5% 余量防临界闪烁）。 */
    const val LAMP_OVER_RATED_RATIO: Float = 1.05f
}

/** 端子视觉状态（优先级：待连 > 可吸附 > 已连接 > 空闲）。 */
enum class TerminalVisual {
    /** 空闲：灰蓝空心环（不是警告）。 */
    IDLE_HOLLOW,

    /** 已连接且有电流：青绿实心。 */
    CONNECTED_ENERGIZED,

    /** 已连接但无电流：灰蓝实心。 */
    CONNECTED_NO_CURRENT,

    /** 待连（已选起始端子）：警告橙脉冲环 + 实心点。 */
    PENDING_PULSE,

    /** 拖拽连线可吸附目标：青蓝放大环 + 实心点。 */
    SNAP_TARGET
}

fun terminalVisual(
    connected: Boolean,
    energized: Boolean,
    pending: Boolean,
    snapTarget: Boolean = false
): TerminalVisual = when {
    pending -> TerminalVisual.PENDING_PULSE
    snapTarget -> TerminalVisual.SNAP_TARGET
    connected && energized -> TerminalVisual.CONNECTED_ENERGIZED
    connected -> TerminalVisual.CONNECTED_NO_CURRENT
    else -> TerminalVisual.IDLE_HOLLOW
}

/** 灯泡亮度视觉：[brightness] 为 sqrt(P/Prated) 钳 0–1，[overRated] 转警告色。 */
data class LampVisual(val brightness: Float, val overRated: Boolean, val ratio: Float)

fun lampVisual(power: Double?, ratedPower: Double): LampVisual {
    val rated = if (ratedPower.isFinite() && ratedPower > 1e-9) ratedPower else 3.0
    val p = power?.takeIf { it.isFinite() }?.let { abs(it) } ?: 0.0
    val ratio = (p / rated).toFloat().let { if (it.isFinite()) it.coerceAtLeast(0f) else 0f }
    return LampVisual(
        brightness = sqrt(ratio.coerceAtMost(1f)),
        overRated = ratio > VisualVocab.LAMP_OVER_RATED_RATIO,
        ratio = ratio
    )
}

/** 滑片位置钳 0–1（非有限值回中点，与画布/参数面板共用）。 */
fun clampSliderPosition(value: Double): Double =
    if (value.isFinite()) value.coerceIn(0.0, 1.0) else 0.5

fun clampSliderPosition(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0f, 1f) else 0.5f

/**
 * 拖动滑片气泡文案：「接入 10.0 Ω」（数值与单位不换行空格连接）。
 * [maxResistance] 非有限/为负时按 0 处理，绝不显示 NaN。
 */
fun rheostatBubbleText(maxResistance: Double, sliderPosition: Double): String {
    val max = if (maxResistance.isFinite() && maxResistance > 0.0) maxResistance else 0.0
    val eff = max * clampSliderPosition(sliderPosition)
    return "接入 ${String.format(Locale.US, "%.1f", eff)}\u00A0Ω"
}

/** 图例条目（菜单「图例」逐条渲染，顺序即词表顺序）。 */
data class LegendEntry(val title: String, val description: String)

val LEGEND_ENTRIES: List<LegendEntry> = listOf(
    LegendEntry("选中的元件", "青蓝色粗边框围着的，就是选中的"),
    LegendEntry("端子（接线点）还没接线", "灰蓝色空心圆圈，拖动或点它来连线"),
    LegendEntry("端子（接线点）已接线", "实心圆点；青绿色 = 有电流，灰蓝色 = 接上了但没电流"),
    LegendEntry("正等着连的端子", "橙色一闪一闪的圆圈：已经选了这一头，再点另一头就连上"),
    LegendEntry("松手就能连上的地方", "青蓝色大圆圈，松手就连上"),
    LegendEntry("导线", "灰蓝色没通电 · 青绿色通电 · 青蓝色加粗是选中 · 红色是短路"),
    LegendEntry("灯泡亮度", "功率越大越亮；超过正常功率时变橙色，提醒可能烧坏"),
    LegendEntry("橙色", "只表示警告、电流太大或正等着连的端子，不表示选中")
)
