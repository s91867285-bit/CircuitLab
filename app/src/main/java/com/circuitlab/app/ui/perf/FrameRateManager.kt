package com.circuitlab.app.ui.perf

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.view.Choreographer
import android.view.Display
import androidx.compose.runtime.MonotonicFrameClock
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.HighRefresh
import java.util.WeakHashMap
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** 帧率状态快照：目标帧率与实际帧率严格分开，实际值来自实测统计。 */
data class FrameRateState(
    val auto: Boolean = true,
    /** 用户手动选的帧率（自动模式下保留，下次切回手动恢复）。 */
    val manualFps: Int = 60,
    /** 当前生效的目标帧率（自动算出或手动钳到设备上限后）。 */
    val targetFps: Int = 60,
    /** 屏幕最高刷新率 Hz（同分辨率模式内取最高）。 */
    val deviceMaxHz: Float = 60f,
    /** 设备能显示的档位，不支持的档位不在内。 */
    val supportedTiers: List<Int> = FrameRatePolicy.supportedTiers(60f),
    /** 实测实际帧率（滑动窗口）；0 表示现在没动画在动。 */
    val actualFps: Float = 0f
)

/**
 * 统一帧率管理（自由帧率调节）：
 *
 * - Compose 动画经 [clock] 这一道帧时钟：当前 Compose 版本的
 *   LocalMonotonicFrameClock 是 internal 无法注入，改由各动画驱动
 *   处显式过门——手写帧循环用 [withThrottledFrameNanos]，
 *   Animatable.animateTo 用 [gated] 把帧时钟放进协程上下文
 *   （animate 内部按上下文的 MonotonicFrameClock 取帧）。
 *   动画按真实流逝时间推进，降帧只是少画几帧，总时长不变，
 *   更不改变 MNA 计算结果。AnimatedVisibility/AnimatedContent
 *   等 Compose 内部动画无法注入时钟，不受帧门控制（多为短时
 *   UI 过渡）；主要动画（粒子/抽屉/转场/读数/玻璃循环）全过门。
 * - 玻璃 View 自有 Choreographer 循环（胶囊/滑杆/滚动条/按压
 *   弹簧）经 [tryAcquireFrame] 过同一道帧门，弹簧按真实 dt 积分。
 * - 只有一个调度入口在数帧：实际帧率由 [ActualFpsMeter] 实测，
 *   同一 vsync 多循环同帧只算一帧；无动画时无任何帧回调常驻，
 *   静止零重绘。
 * - 设置存 AppSettings（SharedPreferences），下次打开自动恢复；
 *   目标超过屏幕最高刷新率时自动降到可用上限。
 */
object FrameRateManager {

    private val meter = ActualFpsMeter()
    private val lock = Any()
    private var load = FrameRatePolicy.LoadSignal()
    private var thermalStatus = 0
    private var powerSave = false
    private var lastActualPublishNanos = 0L

    private var tiersCacheHz = Float.NaN
    private var tiersCache: List<Int> = emptyList()

    private val _state = MutableStateFlow(FrameRateState())
    val state: StateFlow<FrameRateState> = _state.asStateFlow()

    /** 统一帧时钟（稳定单例，勿每次重组新建）。 */
    val clock: MonotonicFrameClock = ThrottledFrameClock()

    /** 手写帧循环过帧门取下一帧时刻（与 withFrameNanos 同义）。 */
    suspend fun <R> withThrottledFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R =
        clock.withFrameNanos(onFrame)

    /**
     * 把帧时钟放进协程上下文跑 [block]：Animatable.animateTo 等
     * 按上下文 MonotonicFrameClock 取帧的动画由此过帧门。
     */
    suspend fun <R> gated(block: suspend () -> R): R = withContext(clock) { block() }

    fun currentTargetFps(): Int = _state.value.targetFps

    /** 启动时调用（AppSettings.init 之后）：读设备刷新率与已存设置。 */
    fun init(context: Context) {
        val deviceMax = deviceMaxHz(context)
        synchronized(lock) {
            refreshEnvironmentLocked(context)
            recomputeLocked(deviceMaxHz = deviceMax)
        }
    }

    /** 设置页进入/负载变化时刷新发热、省电、慢帧占比并重算自动档。 */
    fun refreshEnvironment(context: Context) {
        synchronized(lock) {
            refreshEnvironmentLocked(context)
            recomputeLocked()
        }
    }

    fun setAuto(auto: Boolean) {
        AppSettings.update { it.copy(animationFpsAuto = auto) }
        synchronized(lock) { recomputeLocked() }
    }

    /** 手动选帧率（档位或滑块）：自动关掉并保存，目标钳到设备上限。 */
    fun setManualFps(fps: Int) {
        val sane = FrameRatePolicy.sanitizeManualFps(fps)
        AppSettings.update { it.copy(animationFpsAuto = false, animationFps = sane) }
        synchronized(lock) { recomputeLocked() }
    }

    /**
     * 画布上报负载（自动模式用）：电流粒子在跑/粒子很多时调用，
     * 离开实验室上报 animating=false。只影响目标帧率，不碰计算。
     */
    fun reportLoad(animating: Boolean, heavyParticles: Boolean) {
        synchronized(lock) {
            val next = load.copy(animating = animating, heavyParticles = heavyParticles)
            if (next == load) return
            load = next
            recomputeLocked()
        }
    }

    /** 设置页定时调用：把实测实际帧率发到状态流（静止时为 0）。 */
    fun refreshActualFps() {
        val now = System.nanoTime()
        val actual = meter.actualFps(now)
        synchronized(lock) {
            lastActualPublishNanos = now
            if (_state.value.actualFps != actual) {
                _state.value = _state.value.copy(actualFps = actual)
            }
        }
    }

    // ---- 玻璃 View 帧循环的帧门（每循环以自身为 token 记上一帧） ----

    private val gateByToken = WeakHashMap<Any, FrameGate>()

    /**
     * View 动画循环每帧先问这里：到了目标间隔才放行画这一帧，
     * 没到就跳过（调用方重新投递下一 vsync）。放行即记入实测。
     * 弹簧/动画按真实 dt 推进，跳帧不改变总时长与落点。
     */
    fun tryAcquireFrame(token: Any, frameNanos: Long): Boolean {
        val target = currentTargetFps()
        synchronized(lock) {
            val gate = gateByToken.getOrPut(token) { FrameGate() }
            if (!gate.tryAcquire(frameNanos, target)) return false
        }
        noteRenderedFrame(frameNanos)
        return true
    }

    /** 一帧真正画出后记入实测统计，并节流发布实际帧率。 */
    internal fun noteRenderedFrame(frameNanos: Long) {
        meter.record(frameNanos)
        if (frameNanos - lastActualPublishNanos >= 250_000_000L) {
            refreshActualFps()
        }
    }

    private fun refreshEnvironmentLocked(context: Context) {
        runCatching {
            val pm = context.getSystemService(PowerManager::class.java)
            powerSave = pm?.isPowerSaveMode == true
            thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                pm?.currentThermalStatus ?: 0
            } else {
                0
            }
        }
        load = load.copy(
            thermalStatus = thermalStatus,
            powerSave = powerSave,
            slowFrameRatio = HighRefresh.lastAnimationSlowRatio
        )
    }

    private fun recomputeLocked(deviceMaxHz: Float = _state.value.deviceMaxHz) {
        val settings = AppSettings.current
        val auto = settings.animationFpsAuto
        val manual = FrameRatePolicy.sanitizeManualFps(settings.animationFps)
        val target = if (auto) {
            FrameRatePolicy.autoTargetFps(deviceMaxHz, load)
        } else {
            FrameRatePolicy.clampTargetFps(manual, deviceMaxHz)
        }
        // 档位表按设备上限缓存；状态无变化不发布，避免设置页
        // 订阅者被同值 copy 反复重组。
        if (tiersCacheHz != deviceMaxHz) {
            tiersCacheHz = deviceMaxHz
            tiersCache = FrameRatePolicy.supportedTiers(deviceMaxHz)
        }
        val next = _state.value.copy(
            auto = auto,
            manualFps = manual,
            targetFps = target,
            deviceMaxHz = deviceMaxHz,
            supportedTiers = tiersCache
        )
        if (next != _state.value) _state.value = next
    }

    /** 屏幕最高刷新率：与当前模式同分辨率的模式里取最高，避免切分辨率。 */
    private fun deviceMaxHz(context: Context): Float = runCatching {
        val dm = context.getSystemService(DisplayManager::class.java)
            ?: return@runCatching 60f
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return@runCatching 60f
        val modes = display.supportedModes ?: return@runCatching display.refreshRate
        if (modes.isEmpty()) return@runCatching display.refreshRate
        val current = display.mode
        val sameRes = modes.filter {
            current == null ||
                (it.physicalWidth == current.physicalWidth &&
                    it.physicalHeight == current.physicalHeight)
        }
        (sameRes.ifEmpty { modes.toList() }).maxOf { it.refreshRate }
    }.getOrDefault(60f).let { if (it.isFinite() && it > 0f) it else 60f }

    /**
     * 受目标帧率约束的 Compose 帧时钟：所有等待帧的动画在同一
     * vsync 批量放行（单 Choreographer 回调，不重复占用 CPU）；
     * 没到目标间隔的 vsync 直接跳过并等下一帧。无等待者时不投递
     * 任何回调，静止零负担。放行时刻记入实际帧率实测。
     */
    private class ThrottledFrameClock : MonotonicFrameClock {
        // 双缓冲等待表：放行时整表交换，免每帧 toList() 拷贝；
        // 放行后清空旧表留作下一轮等待表。
        private var waiters = mutableListOf<CancellableContinuation<Long>>()
        private var spare = mutableListOf<CancellableContinuation<Long>>()
        private val gate = FrameGate()
        private var callbackPosted = false

        private val frameCallback = Choreographer.FrameCallback { frameNanos ->
            val toResume: MutableList<CancellableContinuation<Long>>
            synchronized(lock) {
                callbackPosted = false
                if (waiters.isEmpty()) return@FrameCallback
                if (!gate.tryAcquire(frameNanos, currentTargetFps())) {
                    postLocked()
                    return@FrameCallback
                }
                toResume = waiters
                waiters = spare
                spare = toResume
            }
            noteRenderedFrame(frameNanos)
            toResume.forEach { if (it.isActive) it.resume(frameNanos) }
            synchronized(lock) { toResume.clear() }
        }

        override suspend fun <R> withFrameNanos(
            onFrame: (frameTimeNanos: Long) -> R
        ): R {
            val frameNanos = suspendCancellableCoroutine<Long> { cont ->
                synchronized(lock) {
                    waiters.add(cont)
                    postLocked()
                }
                cont.invokeOnCancellation {
                    synchronized(lock) { waiters.remove(cont) }
                }
            }
            return onFrame(frameNanos)
        }

        private fun postLocked() {
            if (callbackPosted) return
            callbackPosted = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }
}
