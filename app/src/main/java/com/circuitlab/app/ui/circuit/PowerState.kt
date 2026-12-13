package com.circuitlab.app.ui.circuit

import com.circuitlab.app.domain.model.ComponentResult
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.currentFromAToB
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.pow

/**
 * 用电器功率状态统一模型（子任务 J）：引擎实时求解结果 -> 视觉状态量。
 *
 * 纯 Kotlin、无 Compose 依赖：画布动态层、参数面板读数、单测共用同一份判定，
 * 保证「画布亮度/转速/振动」与「面板百分比」永远同源、不各算各的。
 *
 * 模型（初中电学口径，均为相对指示而非真实标定）：
 * - 灯泡：ratio = P实际 / P额定，亮度 level = ratio^0.72（钳 0..1）
 *   （V15 改明显：旧 sqrt 把中高段压得太近，功率变了亮度看不出；
 *   0.72 次幂拉开分档差距，低功率微光、高功率强光；
 *   ratio > 1.05 超额定，变红 + 闪烁，留 5% 余量防临界闪）；
 * - LED：只认正向电流（A->B > 0），反接/截止 level = 0 不亮；
 *   ratio = I / 0.02A（常用工作电流），level = ratio^0.72，
 *   I > 0.05A 视为过流警告（与参数面板提示阈值一致）；
 * - 电动机：ratio = P实际 / P参考（额定字段，缺省 3W），
 *   转速指示 revPerSec 随 level 单调增（功率越大转得越快）；
 * - 电铃：ratio 同电动机，振动/声波强度 = level，波频随 level 增。
 *
 * [level] 是「目标值」：取最新 solution 即时算出，读数不滞后；
 * 视觉平滑由 [smoothLevel] 在绘制期对 level 做短时插值（见下），
 * 插值只影响画面过渡，不改变目标值本身。
 */
data class PowerVisual(
    /** 视觉强度 0..1：灯泡/LED 亮度、电动机转速指示、电铃振动强度。 */
    val level: Float,
    /** 实际/参考比（灯泡 P/P额定、LED I/0.02A、电机/电铃 P/P参考），可 >1。 */
    val ratio: Float,
    /** 超额定/过流警告（灯泡 ratio>1.05；LED I>0.05A；电机/电铃无额定标示恒 false）。 */
    val overRated: Boolean,
    /** 是否处于工作状态（灯亮/LED 发光/电机转/电铃响的电流或功率门槛）。 */
    val active: Boolean,
    /** 电动机转速指示（转/秒，仅 MOTOR 有意义，其余 0）。 */
    val revPerSec: Float = 0f,
    /** 电铃声波扩散频率（Hz，仅 BELL 有意义，其余 0）。 */
    val bellHz: Float = 0f,
    /** 强度分档 0..5：0 未工作、1 微弱、2 较弱、3 中等、4 强劲、5 过载。 */
    val tier: Int = 0,
    /** 分档中文（读数标签/面板与画布同源显示）。 */
    val tierLabel: String = "未工作"
)

object PowerVocab {
    /** 灯泡超额定阈值（与 [VisualVocab.LAMP_OVER_RATED_RATIO] 同源）。 */
    const val OVER_RATED_RATIO: Float = VisualVocab.LAMP_OVER_RATED_RATIO

    /** LED 常用工作电流 A（亮度参考点）。 */
    const val LED_REF_CURRENT: Double = 0.02

    /** LED 过流警告电流 A（与参数面板文案一致）。 */
    const val LED_OVER_CURRENT: Double = 0.05

    /** 电动机/电铃参考功率缺省 W（额定字段缺失/识别未给时；与编辑器默认额定 3W 一致）。 */
    const val DEFAULT_REF_POWER: Double = 3.0

    /** 电动机满功率转速指示（转/秒，上限防闪烁感）。 */
    const val MOTOR_MAX_REV_PER_SEC: Float = 3.0f

    /** 电动机起转电流门槛 A（与参数面板「转动中」判定一致）。 */
    const val MOTOR_MIN_CURRENT: Double = 0.01

    /** 电铃起响电流门槛 A（与参数面板「响铃中」判定一致）。 */
    const val BELL_MIN_CURRENT: Double = 0.02

    /** 视觉平滑时间常数 s：约 3τ≈270ms 收敛到 95%，变化过程看得见又不拖沓。 */
    const val SMOOTH_TAU_SEC: Float = 0.09f

    /** 平滑吸附阈：差小于此直接达目标（保证停拖/低帧率下必达，不停在旧值）。 */
    const val SMOOTH_SNAP_EPS: Float = 0.005f

    /** 超额定闪烁周期 s（约 1.1Hz，适中不刺眼；24fps 低档每周期约 22 帧仍可辨）。 */
    const val WARNING_FLASH_PERIOD_SEC: Float = 0.9f
}

private fun sanePower(power: Double?): Double =
    power?.takeIf { it.isFinite() }?.let { abs(it) } ?: 0.0

private fun saneRef(ratedPower: Double): Double =
    if (ratedPower.isFinite() && ratedPower > 1e-9) ratedPower
    else PowerVocab.DEFAULT_REF_POWER

private fun levelOf(ratio: Float): Float =
    ratio.coerceIn(0f, 1f).pow(0.72f)

/** 强度分档：按 ratio 切 6 档，画布效果与读数标签共用。 */
fun powerTier(ratio: Float, active: Boolean, overRated: Boolean): Pair<Int, String> = when {
    overRated -> 5 to "过载"
    !active || ratio <= 0.01f -> 0 to "未工作"
    ratio < 0.12f -> 1 to "微弱"
    ratio < 0.40f -> 2 to "较弱"
    ratio < 0.75f -> 3 to "中等"
    else -> 4 to "强劲"
}

private fun PowerVisual.withTier(): PowerVisual {
    val (tier, label) = powerTier(ratio, active, overRated)
    return copy(tier = tier, tierLabel = label)
}

/**
 * 由引擎结果算用电器目标状态；非用电器（电源/开关/电表/电阻等）返回 null。
 *
 * @param power ComponentResult.power（耗电为正；取绝对值防符号口径差异）
 * @param currentFromAToB A->B 有符号电流（LED 靠它判正反接，勿传绝对值）
 * @param ratedPower 额定/参考功率 W（灯泡额定；电机/电铃参考；LED 不用）
 */
fun powerVisual(
    type: ComponentType,
    power: Double?,
    currentFromAToB: Double,
    ratedPower: Double
): PowerVisual? = powerVisualRaw(type, power, currentFromAToB, ratedPower)?.withTier()

private fun powerVisualRaw(
    type: ComponentType,
    power: Double?,
    currentFromAToB: Double,
    ratedPower: Double
): PowerVisual? {
    val i = if (currentFromAToB.isFinite()) currentFromAToB else 0.0
    return when (type) {
        ComponentType.LAMP -> {
            val ratio = (sanePower(power) / saneRef(ratedPower)).toFloat()
                .let { if (it.isFinite()) it.coerceAtLeast(0f) else 0f }
            PowerVisual(
                level = levelOf(ratio),
                ratio = ratio,
                overRated = ratio > PowerVocab.OVER_RATED_RATIO,
                active = ratio > 0.01f
            )
        }
        ComponentType.LED -> {
            // 反接/截止：正向电流为 0 或负，绝不亮（哪怕两端有反向电压/功率读数）
            if (i <= 1e-6) {
                PowerVisual(level = 0f, ratio = 0f, overRated = false, active = false)
            } else {
                val ratio = (i / PowerVocab.LED_REF_CURRENT).toFloat()
                    .let { if (it.isFinite()) it.coerceAtLeast(0f) else 0f }
                PowerVisual(
                    level = levelOf(ratio),
                    ratio = ratio,
                    overRated = i > PowerVocab.LED_OVER_CURRENT,
                    active = true
                )
            }
        }
        ComponentType.MOTOR -> {
            val ratio = (sanePower(power) / saneRef(ratedPower)).toFloat()
                .let { if (it.isFinite()) it.coerceAtLeast(0f) else 0f }
            val level = levelOf(ratio)
            val active = abs(i) > PowerVocab.MOTOR_MIN_CURRENT && level > 0f
            PowerVisual(
                level = if (active) level else 0f,
                ratio = ratio,
                overRated = false,
                active = active,
                // 转速随功率单调增；起转给最低可见转速，避免「在转但看不出」
                revPerSec = if (active) motorRevPerSec(level) else 0f
            )
        }
        ComponentType.BELL -> {
            val ratio = (sanePower(power) / saneRef(ratedPower)).toFloat()
                .let { if (it.isFinite()) it.coerceAtLeast(0f) else 0f }
            val level = levelOf(ratio)
            val active = abs(i) > PowerVocab.BELL_MIN_CURRENT && level > 0f
            PowerVisual(
                level = if (active) level else 0f,
                ratio = ratio,
                overRated = false,
                active = active,
                // 声波扩散频率随强度增（弱响慢而疏、强响快而密）
                bellHz = if (active) bellHzForLevel(level) else 0f
            )
        }
        else -> null
    }
}

/** 元件重载：面板/分析页持有元件 + 结果时用，电流方向口径集中在 [currentFromAToB]。 */
fun powerVisual(
    component: com.circuitlab.app.domain.model.CircuitComponent,
    result: ComponentResult?
): PowerVisual? = powerVisual(
    type = component.type,
    power = result?.power,
    currentFromAToB = currentFromAToB(component, result),
    ratedPower = component.ratedPower
)

/**
 * 视觉平滑一步：指数趋近（与帧率无关，按真实 dt 积分）。
 * - 拖变阻器连续改目标：每帧朝最新目标走一截，连续跟随不跳格；
 * - 低帧率（dt 大）单步比例自动变大，约 3 帧收敛，不滞后多帧；
 * - 差 < [PowerVocab.SMOOTH_SNAP_EPS] 直接吸附目标：停拖后必达，
 *   数值不会错误停留在旧值；
 * - dt 非正/非有限时原地不动（暂停动画时调用方应直接吸附目标，见画布）。
 */
fun smoothLevel(current: Float, target: Float, dtSec: Float): Float {
    val cur = if (current.isFinite()) current.coerceIn(0f, 1f) else 0f
    val tgt = if (target.isFinite()) target.coerceIn(0f, 1f) else 0f
    if (abs(tgt - cur) < PowerVocab.SMOOTH_SNAP_EPS) return tgt
    if (!dtSec.isFinite() || dtSec <= 0f) return cur
    val alpha = 1f - exp(-dtSec / PowerVocab.SMOOTH_TAU_SEC)
    val next = cur + (tgt - cur) * alpha.coerceIn(0f, 1f)
    return if (abs(tgt - next) < PowerVocab.SMOOTH_SNAP_EPS) tgt
    else next.coerceIn(0f, 1f)
}

/**
 * 电动机角度积分：angle += revPerSec * dt（转速变化只改角速度、不改已转角度）。
 * 旧实现 angle = 累计相位 × 当前转速，拖变阻器改转速瞬间角度跳变，已废弃。
 */
fun advanceMotorAngle(angleDeg: Float, revPerSec: Float, dtSec: Float): Float {
    val a = if (angleDeg.isFinite()) angleDeg else 0f
    if (!revPerSec.isFinite() || !dtSec.isFinite() || dtSec <= 0f) {
        return a.mod(360f)
    }
    return (a + revPerSec.coerceAtLeast(0f) * 360f * dtSec).mod(360f)
}

/** 电铃声波相位积分（周）：频率随强度变时相位连续，不跳波。 */
fun advanceBellPhase(phaseCycles: Float, bellHz: Float, dtSec: Float): Float {
    val p = if (phaseCycles.isFinite()) phaseCycles else 0f
    if (!bellHz.isFinite() || !dtSec.isFinite() || dtSec <= 0f) return p.mod(1f)
    return (p + bellHz.coerceAtLeast(0f) * dtSec).mod(1f)
}

/**
 * 超额定警告闪烁透明度 0.35..1（正弦呼吸，非硬开关闪烁，不刺眼）。
 * 周期 [PowerVocab.WARNING_FLASH_PERIOD_SEC]；低帧率档采样仍能分辨明暗交替；
 * 动画暂停时相位冻结，警告环仍以某一透明度常显（不消失）。
 */
fun warningFlashAlpha(phaseSec: Float): Float {
    if (!phaseSec.isFinite()) return 1f
    val s = sin(2f * PI.toFloat() * phaseSec / PowerVocab.WARNING_FLASH_PERIOD_SEC)
    // V15 改明显：明暗差拉大（0.15..1），过载一眼可见
    return 0.575f + 0.425f * s
}

/** 电动机转速指示（转/秒）随强度：起转最低可见转速，满强度钳上限防闪烁。 */
fun motorRevPerSec(level: Float): Float {
    val l = if (level.isFinite()) level.coerceIn(0f, 1f) else 0f
    // 转速随强度加速拉开：弱转慢、高功率明显快（上限 3 转/秒）
    return if (l <= 0f) 0f
    else 0.25f + (PowerVocab.MOTOR_MAX_REV_PER_SEC - 0.25f) * l.pow(1.3f)
}

/** 电铃声波扩散频率（Hz）随强度：弱响慢而疏、强响快而密。 */
fun bellHzForLevel(level: Float): Float {
    val l = if (level.isFinite()) level.coerceIn(0f, 1f) else 0f
    return if (l <= 0f) 0f else 1.2f + 3.3f * l.pow(1.2f)
}
