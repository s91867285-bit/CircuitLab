package com.circuitlab.app.ui.glass

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

private const val TAG = "GlassWidgets"

/**
 * Compose 与移植 View 玻璃控件的桥接（AndroidView 嵌入）。
 * 说明：液态玻璃全套为英语助手的自定义 View（Canvas/RuntimeShader 绘制），
 * Compose 无等价实现，故原样移植 View 代码经 AndroidView 嵌入，
 * 透镜弹簧/形变/松手立即响应/不瞬移/惯性/双层裁切/印字压制行为与英语助手一致。
 * 背景采样：未接 backdropCapture（页面与胶囊同属一个 ComposeView，
 * 在胶囊 onDraw 内回绘祖先会递归），透镜用程序化深墨蓝渐变模拟，
 * 位图缓存复用、静止零采样；接口已在 GlassCapsuleBar 预留。
 *
 * V4 切页手感对齐英语助手 MainActivity.setupNavCapsule：
 * - [GlassBottomBar] 默认开启 persistentSelection 常驻透镜（旧版漏开，
 *   setSelectedIndex 直接 return、透镜不常驻、点按无弹簧滑移）；
 * - 接通 onDragScrub 连续位置 / onDragReverted / onDragSettleFinished /
 *   onScrubInterrupted 四回调，页面按手指进度擦洗交叉过渡、松手后
 *   透镜弹簧继续 scrub 收尾、滑出回退、收尾可被新按下接管；
 * - 接了 scrub 就不再接 onDragSegmentChanged 离散切页（英语助手同），
 *   避免滑动中途离散切页与擦洗过渡打架；未接 scrub 的预览栏保留
 *   离散实时切段；
 * - update 去重：selectedIndex 与栏内一致时不调 setSelectedIndex，
 *   滑动/收尾期间 Compose 重组不会取消 scrub 弹簧驱动、不抢透镜。
 *
 * 闪退修复（真机：滑/点 AI 设置崩、设置点任何选项崩）：
 * - 玻璃控件在 AndroidView factory 内新建，不再 remember 预创建同一
 *   View 实例再塞给 factory（旧写法在 AnimatedContent 进出动画/页面
 *   重入时有「child already has a parent」类崩溃风险，且构造异常直接
 *   发生在组合期带崩整页）。
 * - 创建统一 runCatching 降级：玻璃滑杆失败显示普通 SeekBar（主题色
 *   tint）、玻璃胶囊栏失败显示普通可点分段栏，功能可用、绝不闪退。
 * - 回调/更新同样 runCatching 并记录日志，单控件异常不带崩页面。
 * - 回调用 rememberUpdatedState 读最新值，避免旧闭包捕获过期参数。
 */
@Composable
fun GlassBottomBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** 滑动擦洗连续位置（段单位，如 1.7）；非 null 时走英语助手 scrub 切页。 */
    onScrub: ((Float) -> Unit)? = null,
    /** 滑出松手/取消/置灰段松手：页面回退到拖动前（弹簧 scrub 驱动）。 */
    onDragReverted: (() -> Unit)? = null,
    /** scrub 收尾弹簧落定段：页面精确落定单页。 */
    onSettleFinished: ((Int) -> Unit)? = null,
    /** scrub 收尾被新按下打断：保留当前过渡画面由新触摸接管。 */
    onScrubInterrupted: (() -> Unit)? = null
) {
    // 主题色实时桥接：改色即重组本栏并在 update 里刷 accentColor
    // （透镜按压/点按/选中点亮色），不重启、不等下次切页。
    val themeAccent by AppSettings.accentColors.collectAsState()
    val onSelectState = rememberUpdatedState(onSelect)
    val onScrubState = rememberUpdatedState(onScrub)
    val onDragRevertedState = rememberUpdatedState(onDragReverted)
    val onSettleFinishedState = rememberUpdatedState(onSettleFinished)
    val onScrubInterruptedState = rememberUpdatedState(onScrubInterrupted)
    fun selectSafely(index: Int) {
        runCatching { onSelectState.value(index) }
            .onFailure { Log.e(TAG, "GlassBottomBar onSelect failed", it) }
    }
    AndroidView(
        factory = { context ->
            val view: View = runCatching<View> {
                GlassCapsuleBar(context).apply {
                    lensDualLayerFollow = true
                    accentColor = themeAccent
                    addView(buildLabelRow(context, labels) { selectSafely(it) })
                    if (onScrubState.value != null) {
                        // 英语助手 scrub 全套：连续位置擦洗页面、松手弹簧
                        // 继续收尾、滑出回退、收尾可被新按下打断接管。
                        // 不接离散 onDragSegmentChanged，防与擦洗打架。
                        this.onDragScrub = { position ->
                            runCatching { onScrubState.value?.invoke(position) }
                                .onFailure { Log.e(TAG, "GlassBottomBar onScrub failed", it) }
                        }
                        this.onDragReverted = {
                            runCatching { onDragRevertedState.value?.invoke() }
                                .onFailure { Log.e(TAG, "GlassBottomBar onDragReverted failed", it) }
                        }
                        this.onDragSettleFinished = { index ->
                            runCatching { onSettleFinishedState.value?.invoke(index) }
                                .onFailure { Log.e(TAG, "GlassBottomBar onSettleFinished failed", it) }
                        }
                        this.onScrubInterrupted = {
                            runCatching { onScrubInterruptedState.value?.invoke() }
                                .onFailure { Log.e(TAG, "GlassBottomBar onScrubInterrupted failed", it) }
                        }
                    } else {
                        // 预览栏（无页面擦洗）：滑动实时切段，松手立即触发
                        this.onDragSegmentChanged = { selectSafely(it) }
                    }
                    // 常驻选中透镜（英语助手 setupNavCapsule 同）：先定位
                    // 初始段再开启常驻，layout 后透镜直接常驻不飞入。
                    setSelectedIndex(selectedIndex, animate = false)
                    persistentSelection = true
                }
            }.getOrElse { e ->
                Log.e(TAG, "GlassCapsuleBar create failed, fallback to plain bar", e)
                buildLabelRow(context, labels) { selectSafely(it) }.apply {
                    setBackgroundColor(Color.parseColor("#131A2C"))
                }
            }
            view
        },
        modifier = modifier,
        update = { view ->
            if (view is GlassCapsuleBar) {
                // 改色即时刷新透镜/选中色（setter 内已 invalidate）
                if (view.accentColor != themeAccent) view.accentColor = themeAccent
            }
            if (view is GlassCapsuleBar && view.selectedIndex != selectedIndex) {
                // 去重：滑动松手确认时栏内 selectedIndex 已是目标段，
                // 再调 setSelectedIndex 会取消 scrub 收尾弹簧驱动；
                // 仅程序化切页（栏内不一致）才让透镜弹簧滑过去。
                runCatching { view.setSelectedIndex(selectedIndex) }
                    .onFailure { Log.e(TAG, "GlassBottomBar update failed", it) }
            }
        }
    )
}

private fun buildLabelRow(
    context: Context,
    labels: List<String>,
    onSelect: (Int) -> Unit
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    layoutParams = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT,
        FrameLayout.LayoutParams.MATCH_PARENT
    )
    labels.forEachIndexed { index, label ->
        val tv = TextView(context).apply {
            text = label
            textSize = 14f
            setTextColor(Color.parseColor("#EEF1F8"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
            )
            setOnClickListener { onSelect(index) }
        }
        addView(tv)
    }
}

/** 玻璃参数滑杆（固定参数外观，与英语助手 GlassSeekBar 一致）。 */
@Composable
fun GlassSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    // 改色时重组并 invalidate，GlassSeekBar 绘制期重读 ThemeAccent
    val themeAccent by AppSettings.accentColors.collectAsState()
    val onValueChangeState = rememberUpdatedState(onValueChange)
    val rangeState = rememberUpdatedState(valueRange)
    AndroidView(
        factory = { context ->
            val seekBar: SeekBar = runCatching<SeekBar> {
                GlassSeekBar(context)
            }.getOrElse { e ->
                Log.e(TAG, "GlassSeekBar create failed, fallback to plain SeekBar", e)
                SeekBar(context).apply {
                    // 降级外观尽量贴主题色；tint 失败也不影响可用性。
                    runCatching {
                        val accent = ThemeAccent.current.accent
                        progressTintList = ColorStateList.valueOf(accent)
                        thumbTintList = ColorStateList.valueOf(accent)
                    }
                }
            }
            seekBar.apply {
                max = 1000
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(
                        sb: SeekBar?, progress: Int, fromUser: Boolean
                    ) {
                        if (!fromUser) return
                        runCatching {
                            val range = rangeState.value
                            val f = progress / 1000f
                            onValueChangeState.value(
                                range.start + f * (range.endInclusive - range.start)
                            )
                        }.onFailure {
                            Log.e(TAG, "GlassSlider onValueChange failed", it)
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
        },
        modifier = modifier,
        update = { seekBar ->
            // 主题色变化触发重组到此：强制重绘刷强调色
            if (seekBar.tag != themeAccent) {
                seekBar.tag = themeAccent
                seekBar.invalidate()
            }
            runCatching {
                val span = valueRange.endInclusive - valueRange.start
                val f = if (span > 0f) (value - valueRange.start) / span else 0f
                val p = (f * 1000).toInt().coerceIn(0, 1000)
                if (seekBar.progress != p) seekBar.progress = p
            }.onFailure { Log.e(TAG, "GlassSlider update failed", it) }
        }
    )
}
