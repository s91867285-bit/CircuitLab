package com.circuitlab.app.ui.glass

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Compose 与移植 View 玻璃控件的桥接（AndroidView 嵌入）。
 * 说明：液态玻璃全套为英语助手的自定义 View（Canvas/RuntimeShader 绘制），
 * Compose 无等价实现，故原样移植 View 代码经 AndroidView 嵌入，
 * 透镜弹簧/形变/松手立即响应/不瞬移/惯性/双层裁切/印字压制行为与英语助手一致。
 * 背景采样：第一阶段未接 backdropCapture，透镜用程序化深墨蓝渐变模拟；
 * 接入页面快照采样为后续优化（接口已在 GlassCapsuleBar 预留）。
 */
@Composable
fun GlassBottomBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val bar = remember {
        GlassCapsuleBar(context).apply {
            lensDualLayerFollow = true
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            labels.forEachIndexed { index, label ->
                val tv = TextView(context).apply {
                    text = label
                    textSize = 14f
                    setTextColor(Color.parseColor("#EEF1F8"))
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    setOnClickListener { onSelect(index) }
                }
                row.addView(tv)
            }
            addView(row)
            // 滑动实时切页（不等松手），松手立即触发该段——与英语助手一致
            onDragSegmentChanged = { onSelect(it) }
        }
    }
    AndroidView(factory = { bar }, modifier = modifier, update = { it.setSelectedIndex(selectedIndex) })
}

/** 玻璃参数滑杆（固定参数外观，与英语助手 GlassSeekBar 一致）。 */
@Composable
fun GlassSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val seekBar = remember {
        GlassSeekBar(context).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val f = progress / 1000f
                        onValueChange(valueRange.start + f * (valueRange.endInclusive - valueRange.start))
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
    }
    AndroidView(factory = { seekBar }, modifier = modifier, update = {
        val f = (value - valueRange.start) / (valueRange.endInclusive - valueRange.start)
        val p = (f * 1000).toInt().coerceIn(0, 1000)
        if (it.progress != p) it.progress = p
    })
}
