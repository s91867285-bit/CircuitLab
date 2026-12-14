package com.circuitlab.app.ui.perf

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 自由帧率调节的纯逻辑层（无 Android 依赖，可离线单测）。
 *
 * 帧率只决定「画面一秒刷新多少次」：所有动画都按真实流逝时间
 * （dt）推进，降帧只是少画几帧，动画总时长与物理计算结果不变。
 * MNA 求解与帧率完全解耦，本文件不碰任何电路计算。
 */
object FrameRatePolicy {

    /** 可选档位（FPS）。144 仅设备屏幕支持时才出现。 */
    val TIERS: List<Int> = listOf(24, 30, 45, 60, 90, 120, 144)

    const val MIN_FPS: Int = 24
    const val MAX_FPS: Int = 144

    /**
     * 设备实际能显示的档位：不超过屏幕最高刷新率的档位才可用。
     * 容差 1Hz：59.94Hz 的屏算支持 60 档，89.9 算 90 档；
     * 60Hz 屏绝不显示 90/120/144 为可用。设备信息异常（<=0）
     * 时只给到 60，避免把不支持的档位摆出来。
     */
    fun supportedTiers(deviceMaxHz: Float): List<Int> {
        if (!deviceMaxHz.isFinite() || deviceMaxHz <= 0f) {
            return TIERS.filter { it <= 60 }
        }
        val tiers = TIERS.filter { it <= deviceMaxHz + 1.0f }
        return tiers.ifEmpty { listOf(MIN_FPS) }
    }

    /** 自由滑块上限：设备最高刷新率向下取整，钳在 24–144。 */
    fun sliderMaxFps(deviceMaxHz: Float): Int {
        if (!deviceMaxHz.isFinite() || deviceMaxHz <= 0f) return 60
        return floor(deviceMaxHz + 0.5f).toInt().coerceIn(MIN_FPS, MAX_FPS)
    }

    /**
     * 把用户选的目标帧率钳到设备能显示的范围：超过屏幕最高
     * 刷新率时自动降到可用上限（滑块上限），低于 24 抬到 24。
     * 损坏值（NaN/负数）回退 60 再钳制。
     */
    fun clampTargetFps(requestedFps: Int, deviceMaxHz: Float): Int {
        val sane = if (requestedFps <= 0) 60 else requestedFps
        return sane.coerceIn(MIN_FPS, sliderMaxFps(deviceMaxHz))
    }

    /** 目标帧间隔（纳秒）。fps<=0 视为不限帧，返回 0。 */
    fun frameIntervalNanos(targetFps: Int): Long =
        if (targetFps <= 0) 0L else 1_000_000_000L / targetFps

    /**
     * 帧门判定：距上一帧真正画出的时间是否已到目标间隔。
     * 容差 1.5ms 吸收 vsync 抖动，避免 90fps 在 120Hz 屏上
     * 因差零点几毫秒被推迟到下一 vsync 而实际掉到 60。
     * 动画按真实 dt 推进，提前/推迟一帧不改变总时长。
     */
    fun shouldRender(lastRenderNanos: Long, frameNanos: Long, targetFps: Int): Boolean {
        if (targetFps <= 0) return true
        if (lastRenderNanos <= 0L) return true
        val interval = frameIntervalNanos(targetFps)
        val tolerance = 1_500_000L
        return frameNanos - lastRenderNanos >= interval - tolerance
    }

    /** 负载信号（自动模式输入）。thermalStatus 与 PowerManager 常量同值。 */
    data class LoadSignal(
        /** 是否有持续动画在跑（电流粒子等）；静止时帧循环本就停转。 */
        val animating: Boolean = false,
        /** 粒子/导线很多、画布负担重。 */
        val heavyParticles: Boolean = false,
        /** 0 无 / 1 轻微 / 2 中等 / 3 严重 / 4+ 更严重（THERMAL_STATUS_*）。 */
        val thermalStatus: Int = 0,
        val powerSave: Boolean = false,
        /** 最近动画慢帧占比 0..1，-1 表示无样本。 */
        val slowFrameRatio: Float = -1f
    )

    /**
     * 自动模式目标帧率：平时给设备能显示的最高档保持流畅；
     * 发热/省电/粒子很重/实测慢帧多时逐级降档。降的只是
     * 画面刷新，物理结果不受影响。静止时所有帧循环停转
     * （零重绘），不需要靠降目标帧率省电，故静止不降档，
     * 免得下一次页面切换动画被拖慢。
     */
    fun autoTargetFps(deviceMaxHz: Float, load: LoadSignal): Int {
        val tiers = supportedTiers(deviceMaxHz)
        var index = tiers.lastIndex
        fun stepDownTo(fps: Int) {
            val i = tiers.indexOfLast { it <= fps }
            if (i in 0 until index) index = i
        }
        if (load.powerSave) stepDownTo(30)
        when {
            load.thermalStatus >= 3 -> stepDownTo(30)
            load.thermalStatus == 2 -> stepDownTo(45)
            load.thermalStatus == 1 -> stepDownTo(60)
        }
        if (load.heavyParticles) stepDownTo(60)
        if (load.slowFrameRatio > 0.35f && index > 0) index--
        return tiers[index]
    }

    /** 设置值清洗：自动开关原样，手动帧率钳到 24–144（设备上限另行钳）。 */
    fun sanitizeManualFps(fps: Int): Int =
        if (fps <= 0) 60 else fps.coerceIn(MIN_FPS, MAX_FPS)

    /**
     * 为目标帧率挑显示 mode 的刷新率：取能覆盖目标的最低一档
     * （容差 0.5Hz，59.94/89.9 这类面板实际值覆盖 60/90 档；
     * 容差再大 61fps 会误选 60Hz mode 被屏刷封顶），
     * 没有覆盖档时取最高档。
     * 此前窗口投票无条件投同分辨率最高 mode：用户选 30fps 时
     * preferredRefreshRate=30 却同时投 120Hz mode，Compose 内部
     * 转场（AnimatedVisibility/AnimatedContent，无法注入帧时钟）
     * 仍按 120Hz 跑，帧率设置对转场不生效且白耗电。按目标挑
     * mode 后低档真降屏刷、高档（自动=设备最高）与旧行为一致。
     * [rates] 为同分辨率 mode 刷新率表；空/全异常返回 null。
     */
    fun displayModeRateForTarget(rates: List<Float>, targetFps: Float): Float? {
        val sane = rates.filter { it.isFinite() && it > 0f }
        if (sane.isEmpty()) return null
        if (!targetFps.isFinite() || targetFps <= 0f) return sane.max()
        return sane.filter { it >= targetFps - 0.5f }.minOrNull() ?: sane.max()
    }
}

/**
 * 实际帧率实测统计（滑动窗口）：只数真正画出的帧时间戳，
 * 与目标帧率严格分开——绝不拿目标值冒充实际值。
 * 同一 vsync 内多个动画循环同帧触发只算一帧（2ms 内去重）。
 */
class ActualFpsMeter(private val windowNanos: Long = 1_000_000_000L) {

    private val stamps = ArrayDeque<Long>()

    /** 记录一帧真正画出的时刻（单调纳秒，如 Choreographer 帧时间）。 */
    @Synchronized
    fun record(frameNanos: Long) {
        if (frameNanos <= 0L) return
        val last = stamps.lastOrNull()
        if (last != null && frameNanos - last < 2_000_000L) return // 同帧去重
        stamps.addLast(frameNanos)
        prune(frameNanos)
    }

    /**
     * 最近窗口内的实际 FPS：(帧数-1)/首尾时间差。
     * 窗口内不足 2 帧（没动画在动）返回 0，表示静止而非目标值。
     */
    @Synchronized
    fun actualFps(nowNanos: Long): Float {
        prune(nowNanos)
        if (stamps.size < 2) return 0f
        val span = stamps.last() - stamps.first()
        if (span <= 0L) return 0f
        return (stamps.size - 1) * 1_000_000_000f / span
    }

    @Synchronized
    fun reset() = stamps.clear()

    private fun prune(nowNanos: Long) {
        while (stamps.isNotEmpty() && nowNanos - stamps.first() > windowNanos) {
            stamps.removeFirst()
        }
    }
}

/** 实际 FPS 显示取整（0 显示为静止，见设置页文案）。 */
fun Float.toDisplayFps(): Int = if (isFinite() && this > 0f) roundToInt() else 0

/**
 * 相位累积帧门（单个动画循环一份）：按目标间隔累计到期时刻，
 * vsync 到期才放行。任意目标帧率在任意刷新率屏上平均帧数准确
 * （如 90fps 在 120Hz 屏上靠 8.3/16.7ms 交替间隔平均到 90，
 * 而不是被 vsync 整除关系压到 60）。动画按真实 dt 推进，
 * 间隔不均匀不改变总时长。长时间停顿（切后台）后重置相位，
 * 不补画一串追赶帧。
 */
class FrameGate {
    private var nextDueNanos: Long = 0L

    @Synchronized
    fun tryAcquire(frameNanos: Long, targetFps: Int): Boolean {
        if (targetFps <= 0) return true
        val interval = FrameRatePolicy.frameIntervalNanos(targetFps)
        if (nextDueNanos == 0L || frameNanos - nextDueNanos > interval * 2) {
            nextDueNanos = frameNanos + interval
            return true
        }
        if (frameNanos < nextDueNanos - 1_500_000L) return false
        nextDueNanos = maxOf(nextDueNanos + interval, frameNanos + interval / 2)
        return true
    }

    @Synchronized
    fun reset() {
        nextDueNanos = 0L
    }
}
