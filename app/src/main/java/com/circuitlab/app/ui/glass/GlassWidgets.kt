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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

private const val TAG = "GlassWidgets"

/**
 * Compose 与移植 View 玻璃控件的桥接（AndroidView 嵌入）。
 * 说明：液态玻璃全套为英语助手的自定义 View（Canvas/RuntimeShader 绘制），
 * Compose 无等价实现，故原样移植 View 代码经 AndroidView 嵌入，
 * 透镜弹簧/形变/松手立即响应/不瞬移/惯性/双层裁切/印字压制行为与英语助手一致。
 * 背景采样：第一阶段未接 backdropCapture，透镜用程序化深墨蓝渐变模拟；
 * 接入页面快照采样为后续优化（接口已在 GlassCapsuleBar 预留）。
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
    modifier: Modifier = Modifier
) {
    val onSelectState = rememberUpdatedState(onSelect)
    fun selectSafely(index: Int) {
        runCatching { onSelectState.value(index) }
            .onFailure { Log.e(TAG, "GlassBottomBar onSelect failed", it) }
    }
    AndroidView(
        factory = { context ->
            val view: View = runCatching<View> {
                GlassCapsuleBar(context).apply {
                    lensDualLayerFollow = true
                    addView(buildLabelRow(context, labels) { selectSafely(it) })
                    // 滑动实时切页（不等松手），松手立即触发该段——与英语助手一致
                    onDragSegmentChanged = { selectSafely(it) }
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
            runCatching {
                val span = valueRange.endInclusive - valueRange.start
                val f = if (span > 0f) (value - valueRange.start) / span else 0f
                val p = (f * 1000).toInt().coerceIn(0, 1000)
                if (seekBar.progress != p) seekBar.progress = p
            }.onFailure { Log.e(TAG, "GlassSlider update failed", it) }
        }
    )
}
