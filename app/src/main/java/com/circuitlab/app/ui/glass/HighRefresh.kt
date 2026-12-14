package com.circuitlab.app.ui.glass

import com.circuitlab.app.ui.perf.FrameRateManager
import com.circuitlab.app.ui.perf.FrameRatePolicy

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Looper
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.Process
import android.view.Display
import android.view.View
import android.view.Window
import android.view.WindowManager
import java.util.WeakHashMap
import kotlin.math.min

/**
 * 高刷新率投票（V4 全局帧率优化 C 路）。
 *
 * 之前的问题（实查）：[applyPreferredRefreshRate] 全工程无人调用，
 * 主窗口从未投过票；唯一生效路径是胶囊动画期
 * View.setRequestedFrameRate，而该 API 35 才有——API<35 设备上
 * requestSurfaceFrameRate 是空操作，屏幕一直停在系统默认档
 * （很多机型默认 60Hz），这正是「帧率太低」的全局性原因之一。
 *
 * 现在的投票组合（全部是正规公开 API，只是「投票」，系统可拒绝）：
 * 1. 窗口级：动画/滚动期间给宿主 Activity 窗口同时设置
 *    preferredRefreshRate + preferredDisplayModeId（同分辨率下
 *    最高刷新率的 mode）。preferredDisplayModeId 自 API 23 起可用，
 *    在 vivo/OriginOS 等 OEM 上通常比只投 preferredRefreshRate
 *    更容易被采纳；只选与当前 mode 同分辨率的 mode，避免切分辨率
 *    引起的 relayout/黑闪。投票经 [requestVote]/[clearVote] 按
 *    token 幂等计数：多个投票者（胶囊、列表滚动、设置滚动）互不
 *    清除对方，全部释放后恢复窗口原值，静止不常驻高刷耗电。
 *    窗口 attributes 只在 0→1 / 1→0 跳变时改一次，不逐帧改
 *    （逐次 setAttributes 会触发 relayout，反而掉帧）。
 * 2. View 级：API 35+ 叠加 setRequestedFrameRate。
 * 3. ADPF：[AnimationHint] 动画期上报帧耗时（API 31+）。
 *
 * vivo/OriginOS 适配说明（诚实边界）：若用户在系统设置里把刷新率
 * 锁成 60Hz 固定档，或省电模式/温控介入，任何应用投票都不会生效，
 * 需用户把刷新率设为「智能切换/高」；OriginOS 还可能按应用白名单
 * 限帧，投票只能提高被采纳概率，不能保证 120/144。最终帧率以
 * 真机实测为准，本文件不虚构 fps。
 */
object HighRefresh {

    /** 期望帧率上限；实际申请值 = min(144, 设备最高刷新率)。 */
    const val TARGET_FPS = 144f

    /** 同分辨率最高刷 mode 的缓存（mode 集合进程内基本不变）。 */
    @Volatile
    private var cachedModeId: Int = 0

    @Volatile
    private var cachedRate: Float = 0f

    /** 同分辨率全部 mode（modeId to 刷新率），按目标帧率挑档用。 */
    @Volatile
    private var cachedModes: List<Pair<Int, Float>> = emptyList()

    @Volatile
    private var cachedModeRates: List<Float> = emptyList()

    /**
     * 设备最高刷新率（与当前 mode 同分辨率优先）与 144 取小。
     * 结果缓存：胶囊构造、每次滚动投票都不再查 DisplayManager。
     */
    fun targetFps(context: Context): Float {
        val cached = cachedRate
        val deviceCap = if (cached > 0f) {
            min(TARGET_FPS, cached)
        } else {
            resolveBestMode(context)
            val rate = cachedRate
            if (rate > 0f) min(TARGET_FPS, rate) else TARGET_FPS
        }
        // 自由帧率：用户选了低帧率就不必把屏幕投到高刷档费电；
        // 投票值 = 设备上限与当前目标帧率取小（目标已钳到设备上限内）。
        return min(deviceCap, FrameRateManager.currentTargetFps().toFloat())
    }

    /** 解析并缓存最佳 mode；失败时缓存保持 0，投票退化为纯 refreshRate。 */
    private fun resolveBestMode(context: Context) {
        runCatching {
            val dm = context.getSystemService(DisplayManager::class.java) ?: return
            val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return
            val modes = display.supportedModes ?: return
            if (modes.isEmpty()) return
            val current = display.mode
            // 同分辨率组内取最高刷；无同分辨率组（异常数据）退回全体最高刷。
            val sameRes = modes.filter {
                current == null ||
                    (it.physicalWidth == current.physicalWidth &&
                        it.physicalHeight == current.physicalHeight)
            }
            val pool = sameRes.ifEmpty { modes.toList() }
            val best = pool.maxByOrNull { it.refreshRate } ?: return
            cachedModeId = best.modeId
            cachedRate = best.refreshRate
            cachedModes = pool.map { it.modeId to it.refreshRate }
            cachedModeRates = cachedModes.map { it.second }
        }
    }

    /**
     * 按目标帧率挑 modeId：能覆盖目标的最低一档（见
     * [FrameRatePolicy.displayModeRateForTarget]）。用户选低帧率时
     * 不再投最高刷 mode——否则无法注入帧时钟的 Compose 内部
     * 转场仍满刷跑，帧率设置对转场不生效。无缓存返回 0（不投）。
     */
    private fun modeIdFor(fps: Float): Int {
        val modes = cachedModes
        if (modes.isEmpty()) return cachedModeId
        val rate = FrameRatePolicy.displayModeRateForTarget(
            cachedModeRates, fps
        ) ?: return 0
        return modes.firstOrNull { it.second == rate }?.first ?: cachedModeId
    }

    /**
     * 给窗口参数投高刷票（悬浮窗等自建窗口用；主窗口走 [requestVote]）。
     * preferredDisplayModeId + preferredRefreshRate 双投。
     */
    fun applyPreferredRefreshRate(
        params: WindowManager.LayoutParams,
        context: Context
    ) {
        val fps = targetFps(context)
        params.preferredRefreshRate = fps
        val modeId = modeIdFor(fps)
        if (modeId != 0) params.preferredDisplayModeId = modeId
    }

    // ---- 窗口级投票（token 幂等计数）----

    /** token -> (其投票的窗口, 目标帧率)。弱键：投票者被回收时不泄漏。 */
    private val voters = WeakHashMap<Any, Pair<Window, Float>>()

    /** 窗口 -> 投票前的原值与当前已投帧率（全部释放后恢复原值）。 */
    private class WindowVote(
        val origRate: Float,
        val origModeId: Int,
        var appliedFps: Float
    )

    private val windowVotes = WeakHashMap<Window, WindowVote>()

    /**
     * 把窗口投票刷到当前全部投票者的最高目标帧率；与已投值相同
     * 时不动 attributes（逐次 setAttributes 会触发 relayout）。
     * 此前首个投票者定档、后续投票与帧率设置变更都不更新窗口：
     * 滚动中改帧率、或低档投票者先到时，转场/滚动仍按旧档跑。
     * 调用方须持 voters 锁。
     */
    private fun applyWindowVoteLocked(window: Window) {
        val vote = windowVotes[window] ?: return
        var fps = 0f
        for ((w, f) in voters.values) if (w === window && f > fps) fps = f
        if (fps <= 0f || fps == vote.appliedFps) return
        vote.appliedFps = fps
        runCatching {
            val attrs = window.attributes
            attrs.preferredRefreshRate = fps
            val modeId = modeIdFor(fps)
            if (modeId != 0) attrs.preferredDisplayModeId = modeId
            window.attributes = attrs
        }
    }

    /**
     * 以 [token] 为身份为 [view] 所在窗口投帧率票。同一 token 重复
     * 调用只更新其目标帧率、不重复计数（胶囊每帧 MOVE 都会 begin）；
     * 窗口实际档位取全部投票者最高目标，设置变更下一次 begin 即
     * 生效。必须最终配对 [clearVote]（同一 token）；静止释放不常驻。
     */
    fun requestVote(token: Any, view: View, fps: Float = targetFps(view.context)) {
        runOnMain(view) {
            setViewFrameRate(view, fps)
            val window = findWindow(view) ?: return@runOnMain
            synchronized(voters) {
                val prev = voters[token]
                if (prev != null && prev.first === window && prev.second == fps) {
                    return@runOnMain // 同票重复 begin：零副作用
                }
                if (windowVotes[window] == null) {
                    val attrs = window.attributes
                    windowVotes[window] = WindowVote(
                        origRate = attrs.preferredRefreshRate,
                        origModeId = attrs.preferredDisplayModeId,
                        appliedFps = 0f
                    )
                }
                voters[token] = window to fps
                applyWindowVoteLocked(window)
                // token 换窗（极少）：旧窗按剩余投票者重算/释放
                if (prev != null && prev.first !== window) {
                    releaseWindowIfEmptyLocked(prev.first)
                }
            }
        }
    }

    /** 窗口已无投票者时恢复原值并清票；否则按剩余最高目标重投。持锁调用。 */
    private fun releaseWindowIfEmptyLocked(window: Window) {
        val vote = windowVotes[window] ?: return
        if (voters.values.any { it.first === window }) {
            // 最高目标可能因离开者下降：强制重投一次
            vote.appliedFps = 0f
            applyWindowVoteLocked(window)
            return
        }
        windowVotes.remove(window)
        runCatching {
            val attrs = window.attributes
            attrs.preferredRefreshRate = vote.origRate
            attrs.preferredDisplayModeId = vote.origModeId
            window.attributes = attrs
        }
    }

    /** 释放 [token] 的投票；最后一个投票者离开时恢复窗口原值。 */
    fun clearVote(token: Any, view: View? = null) {
        val runner: () -> Unit = {
            if (view != null) setViewFrameRate(view, 0f)
            synchronized(voters) {
                val window = voters.remove(token)?.first ?: return@synchronized
                releaseWindowIfEmptyLocked(window)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) runner()
        else view?.post(runner)
    }

    /**
     * 动画期间对 [view] 投帧率票（既有调用点：玻璃胶囊）。
     * token 即 view 本身，重复 begin 幂等，end 一次即释放。
     */
    fun requestSurfaceFrameRate(view: View, fps: Float) = requestVote(view, view, fps)

    /** 恢复默认帧率投票（收起/静止时调用，避免常驻高刷耗电）。 */
    fun clearSurfaceFrameRate(view: View) = clearVote(view, view)

    private fun setViewFrameRate(view: View, fps: Float) {
        if (Build.VERSION.SDK_INT < 35) return // API 35 以下无 setRequestedFrameRate
        runCatching { view.setRequestedFrameRate(fps) }
    }

    /** 从 view 的 Context 链解出宿主 Activity 窗口（Compose/AndroidView 均适用）。 */
    private fun findWindow(view: View): Window? {
        var ctx: Context? = view.context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx.window
            ctx = ctx.baseContext
        }
        return (ctx as? Activity)?.window
    }

    private fun runOnMain(view: View, block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else view.post(block)
    }

    // ---- 掉帧观测（供低端降级建议，不常驻采样）----

    /** 最近一次动画的慢帧占比（0..1）；-1 表示尚无样本。 */
    @Volatile
    var lastAnimationSlowRatio: Float = -1f
        private set

    internal fun noteAnimationSlowRatio(ratio: Float) {
        if (ratio in 0f..1f) lastAnimationSlowRatio = ratio
    }
}

/**
 * 低端/过热降级建议：只读系统状态 + 最近动画慢帧占比，
 * 给设置页在「自动」档时提示一键切简化档；不擅自改用户设置。
 * 玻璃控件内部已有连续慢帧自动降档（胶囊），此处补的是
 * 进页即可见的静态判定（低内存/省电/温控）。
 */
object PerfGuard {

    /** 是否建议降到简化档（glassMode=2）。 */
    fun suggestSimplifiedGlass(context: Context): Boolean {
        if (HighRefresh.lastAnimationSlowRatio > 0.35f) return true
        return runCatching {
            val am = context.getSystemService(ActivityManager::class.java)
            if (am?.isLowRamDevice == true) return true
            val pm = context.getSystemService(PowerManager::class.java) ?: return false
            if (pm.isPowerSaveMode) return true
            // API 29+ 温控状态：SEVERE(3) 及以上建议降档。
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        }.getOrDefault(false)
    }
}

/**
 * ADPF 动画性能提示会话（API 31+）：胶囊滑动等玻璃动画期间创建，
 * 每帧上报实际绘制耗时，系统据此给主线程升频/选大核；动画结束关闭。
 * 不支持的设备 createHintSession 返回 null，静默跳过。不用 sustained
 * performance mode（那是降频保稳），不用 WakeLock 常驻。
 *
 * 同时统计慢帧占比（耗时 > 2×目标帧时长），close 时写入
 * [HighRefresh.lastAnimationSlowRatio] 供降级建议；零常驻采样。
 *
 * session 以 Any 持有、仅在 API 31+ 分支内强转，避免低版本设备
 * 加载本类时解析 PerformanceHintManager.Session 类型。
 */
class AnimationHint(private val context: Context, fps: Float) {

    /** 目标帧时长：144fps ≈ 6.94ms；低刷设备按其最高帧率放宽。 */
    private var targetWorkDurationNanos: Long =
        (1_000_000_000.0 / fps.coerceAtLeast(30f)).toLong()

    /**
     * 用户改目标帧率后刷新（胶囊构造时捕获的旧值会让 ADPF
     * 一直按旧帧时长升频/判慢帧）。活跃会话同步更新目标。
     */
    fun updateTargetFps(fps: Float) {
        val next = (1_000_000_000.0 / fps.coerceAtLeast(30f)).toLong()
        if (next == targetWorkDurationNanos) return
        targetWorkDurationNanos = next
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val s = session as? PerformanceHintManager.Session ?: return
            runCatching { s.updateTargetWorkDuration(next) }
        }
    }

    private var session: Any? = null
    private var counting = false
    private var frames = 0
    private var slowFrames = 0

    val isActive: Boolean get() = session != null

    /** 动画开始时调用（主线程）；重复调用无副作用。 */
    fun start() {
        if (counting) return // API<31 无 session，靠 counting 判幂等
        counting = true
        frames = 0
        slowFrames = 0
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return // API 31 以下无 ADPF
        session = runCatching {
            val manager = context.getSystemService(PerformanceHintManager::class.java)
            manager?.createHintSession(
                intArrayOf(Process.myTid()),
                targetWorkDurationNanos
            )
        }.getOrNull()
    }

    /** 每帧绘制结束后上报实际耗时（纳秒，必须为正）。 */
    fun reportFrame(frameStartNanos: Long) {
        val duration = System.nanoTime() - frameStartNanos
        if (duration <= 0L) return
        frames++
        if (duration > targetWorkDurationNanos * 2) slowFrames++
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val s = session as? PerformanceHintManager.Session ?: return
        runCatching { s.reportActualWorkDuration(duration) }
    }

    /** 动画结束/视图 detach 时关闭会话，释放升频提示。 */
    fun close() {
        if (frames >= 20) {
            HighRefresh.noteAnimationSlowRatio(slowFrames.toFloat() / frames)
        }
        frames = 0
        slowFrames = 0
        counting = false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            session = null
            return
        }
        val s = session as? PerformanceHintManager.Session
        session = null
        if (s != null) runCatching { s.close() }
    }
}
