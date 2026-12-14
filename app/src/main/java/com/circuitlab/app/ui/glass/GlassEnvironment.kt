package com.circuitlab.app.ui.glass

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 全应用共享的玻璃环境/降级状态（第四轮审计收编）。
 *
 * 此前 shader 失败与连续掉帧自动降档只记在单个 GlassCapsuleBar
 * 实例里：底栏降了档，Compose 按钮/开关/滑杆/弹窗仍按完整档
 * 模拟折射与过冲；省电/移除动画也只在组合/attach 时读一次，
 * 运行中切换不生效。现在四项环境状态只有这一份：
 * - Compose 侧 rememberGlassMaterial 订阅 [state] 并注册
 *   省电广播 + 动画时长 ContentObserver 实时回写；
 * - View 侧（胶囊/滑杆/按压）在 DOWN/attach/绘制前刷新回写；
 * - shader 失败/自动降档一旦置位全应用同档，进程内不自动恢复
 *   （与旧胶囊行为一致，避免档位来回跳）。
 */
data class GlassEnvironmentState(
    val powerSave: Boolean = false,
    val reducedMotion: Boolean = false,
    val shaderFailed: Boolean = false,
    val autoDowngraded: Boolean = false
) {
    /** 无过冲/无形变：省电或系统移除动画（关闭档由设置另行判定）。 */
    val motionDegraded: Boolean get() = powerSave || reducedMotion
}

object GlassEnvironment {

    private val _state = MutableStateFlow(GlassEnvironmentState())
    val state: StateFlow<GlassEnvironmentState> = _state.asStateFlow()

    /** 当前快照（View 绘制/触摸路径零订阅读取）。 */
    val current: GlassEnvironmentState get() = _state.value

    @Volatile
    private var lastRefreshMs = 0L

    /**
     * 节流刷新：按压 DOWN/UP 等高频路径用，1 秒内只查一次
     * 系统状态（Settings.Global/PowerManager 查询）；省电广播与
     * 动画时长观察者在监听期间会即时回写，不靠这里兜底。
     */
    fun refreshIfStale(context: Context, maxAgeMs: Long = 1_000L) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastRefreshMs < maxAgeMs) return
        lastRefreshMs = now
        refresh(context)
    }

    /** 从 Context 刷新省电/移除动画并回写共享状态，返回最新快照。 */
    fun refresh(context: Context): GlassEnvironmentState {
        lastRefreshMs = android.os.SystemClock.uptimeMillis()
        val powerSave = runCatching {
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                ?.isPowerSaveMode == true
        }.getOrDefault(false)
        val reduced = runCatching {
            AndroidSettings.Global.getFloat(
                context.contentResolver,
                AndroidSettings.Global.ANIMATOR_DURATION_SCALE, 1f
            ) == 0f
        }.getOrDefault(false)
        return update(powerSave = powerSave, reducedMotion = reduced)
    }

    fun update(
        powerSave: Boolean = current.powerSave,
        reducedMotion: Boolean = current.reducedMotion
    ): GlassEnvironmentState {
        val next = current.copy(powerSave = powerSave, reducedMotion = reducedMotion)
        if (next != current) _state.value = next
        return next
    }

    /** shader 编译/绘制失败：全应用降一档（只置位一次）。 */
    fun markShaderFailed() {
        if (!current.shaderFailed) {
            _state.value = current.copy(shaderFailed = true)
        }
    }

    /**
     * 连续掉帧自动降档：返回 true 表示本次是首次置位
     * （调用方据此提示一次，多实例不重复弹）。
     */
    fun markAutoDowngraded(): Boolean {
        if (current.autoDowngraded) return false
        _state.value = current.copy(autoDowngraded = true)
        return true
    }

    /** 关闭档（glassMode=3）或省电：纯色无玻璃、无采样、无过冲。 */
    fun isFlat(settings: Settings, powerSave: Boolean = current.powerSave): Boolean =
        settings.glassMode == 3 || powerSave

    // ---- 环境监听（引用计数，全应用只注册一份）----
    private var watchers = 0
    private var receiver: BroadcastReceiver? = null
    private var observer: ContentObserver? = null
    private var watchedContext: Context? = null

    /**
     * 开始监听省电广播 + 动画时长变化；返回释放函数（须配对调用）。
     * 多个玻璃控件同时组合也只注册一份，计数归零才注销。
     */
    @Synchronized
    fun watch(context: Context): () -> Unit {
        val app = context.applicationContext
        // 只在首个监听者时刷新系统状态：每个玻璃控件组合都会
        // watch，逐个 refresh 是几十次 Settings.Global/PowerManager
        // 查询；后续变化由广播/观察者回写，不靠重复 refresh。
        if (watchers == 0) {
            refresh(app)
            watchedContext = app
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    refresh(app)
                }
            }
            receiver = r
            runCatching {
                app.registerReceiver(
                    r, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                )
            }
            val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    refresh(app)
                }
            }
            observer = o
            runCatching {
                app.contentResolver.registerContentObserver(
                    AndroidSettings.Global.getUriFor(
                        AndroidSettings.Global.ANIMATOR_DURATION_SCALE
                    ),
                    false, o
                )
            }
        }
        watchers++
        var released = false
        return {
            synchronized(this) {
                if (!released) {
                    released = true
                    watchers = (watchers - 1).coerceAtLeast(0)
                    if (watchers == 0) {
                        val ctx = watchedContext
                        receiver?.let { r ->
                            runCatching { ctx?.unregisterReceiver(r) }
                        }
                        observer?.let { o ->
                            runCatching {
                                ctx?.contentResolver?.unregisterContentObserver(o)
                            }
                        }
                        receiver = null; observer = null; watchedContext = null
                    }
                }
            }
        }
    }

    /** 无过冲判定：关闭档/省电/移除动画任一成立。 */
    fun motionDegraded(settings: Settings = AppSettings.current): Boolean =
        settings.glassMode == 3 || current.motionDegraded
}
