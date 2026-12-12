package com.circuitlab.app.ui.glass

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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

/** 实验室玻璃操作栏段图标（线性手绘，与深夜词典无 emoji 图标一致）。 */
enum class GlassActionIcon { TOOLBOX, WIRING, PAUSE, PLAY, STEP, DETAILS }

/**
 * 玻璃操作栏一段：图标 + 文字竖排（与 V6 底部键同规格）。
 * [active] 为模式/抽屉开关高亮（青蓝段底+描边，词表选中色）；
 * [iconTint] 非空时覆盖图标色（如运行中主色），不表选中。
 */
data class GlassActionSegment(
    val label: String,
    val icon: GlassActionIcon,
    val active: Boolean = false,
    val iconTint: Int? = null,
    val contentDescription: String = label
)

// 与 Tokens.Colors 同值（玻璃桥接层直写，与 buildLabelRow 同例）
private const val ACTION_SELECTED = 0xFF38BDF8.toInt()
private const val ACTION_TEXT_PRIMARY = 0xFFEEF1F8.toInt()
private const val ACTION_TEXT_SECONDARY = 0xFFA3ADC4.toInt()

private fun withAlpha(color: Int, alpha: Int): Int =
    (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

/**
 * 玻璃连体胶囊操作栏（实验室底部四键）：与主导航 [GlassBottomBar]
 * 共用 [GlassCapsuleBar]，但非常驻选中模式——四键是动作/开关不是
 * 页面选择，透镜只在滑动/弹簧期间出现、落定淡出（英语助手悬浮窗
 * 操作栏语义）：透镜滑动真跟手、松手按手指所在段瞬时触发
 * （不等弹簧落定）、点按即时触发、惯性/静止 90% 扩大同主胶囊。
 * 段数可变（暂停时单步作第五段出现），update 按段数增减重建段行、
 * 按内容 diff 刷新图标/文字/高亮，不重建胶囊本体。
 * [onLongPress] 返回 true 表示消费长按（运行键长按重置），
 * 松手不再触发该段；返回 false/未设置则按住松手仍触发点按。
 * 创建失败降级为普通可点分段栏（点按/长按语义不变），绝不闪退。
 */
@Composable
fun GlassActionBar(
    segments: List<GlassActionSegment>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: ((Int) -> Boolean)? = null
) {
    val themeAccent by AppSettings.accentColors.collectAsState()
    val onSelectState = rememberUpdatedState(onSelect)
    val onLongPressState = rememberUpdatedState(onLongPress)
    // 已应用到 View 的段内容：update 只 diff 刷新，避免每次重组
    // 都 setSegmentStyle 触发整段重绘（实验室重组频繁）。
    var appliedSegments by remember { mutableStateOf<List<GlassActionSegment>?>(null) }
    fun selectSafely(index: Int) {
        runCatching { onSelectState.value(index) }
            .onFailure { Log.e(TAG, "GlassActionBar onSelect failed", it) }
    }
    fun longPressSafely(index: Int): Boolean =
        runCatching { onLongPressState.value?.invoke(index) == true }
            .getOrElse { e ->
                Log.e(TAG, "GlassActionBar onLongPress failed", e)
                false
            }
    AndroidView(
        factory = { context ->
            val view: View = runCatching<View> {
                GlassCapsuleBar(context).apply {
                    // 非常驻：透镜滑动时出现、落定淡出；双层裁切让
                    // 透镜内图标文字放大点亮且保留各段语义色。
                    lensDualLayerFollow = true
                    accentColor = themeAccent
                    onSegmentLongPress = { longPressSafely(it) }
                    addView(
                        buildActionRow(context, segments.size,
                            { selectSafely(it) }, { longPressSafely(it) })
                    )
                    applyActionSegments(this, segments)
                }
            }.getOrElse { e ->
                Log.e(TAG, "GlassCapsuleBar create failed, fallback to plain bar", e)
                buildActionRow(context, segments.size,
                    { selectSafely(it) }, { longPressSafely(it) }).apply {
                    setBackgroundColor(Color.parseColor("#131A2C"))
                    applyActionSegments(null, segments, row = this)
                }
            }
            appliedSegments = segments
            view
        },
        modifier = modifier,
        update = { view ->
            runCatching {
                if (view is GlassCapsuleBar && view.accentColor != themeAccent) {
                    view.accentColor = themeAccent
                }
                val previous = appliedSegments
                if (previous != segments) {
                    val capsule = view as? GlassCapsuleBar
                    val row = if (capsule != null) {
                        capsule.getChildAt(0) as? LinearLayout
                    } else {
                        view as? LinearLayout
                    }
                    if (row != null) {
                        if (row.childCount != segments.size) {
                            // 段数变化（单步出现/消失）：只重建段行，
                            // 胶囊本体/透镜状态保留；段宽等分自动重排。
                            row.removeAllViews()
                            segments.indices.forEach { index ->
                                row.addView(
                                    buildActionSegmentView(
                                        row.context, index,
                                        { selectSafely(it) },
                                        { longPressSafely(it) }
                                    )
                                )
                            }
                            applyActionSegments(capsule, segments, row = row)
                        } else {
                            applyActionSegments(
                                capsule, segments, row = row, previous = previous
                            )
                        }
                    }
                    appliedSegments = segments
                }
            }.onFailure { Log.e(TAG, "GlassActionBar update failed", it) }
        }
    )
}

/** 操作栏段行：等宽分段（weight 1），段数由调用方决定。 */
private fun buildActionRow(
    context: Context,
    count: Int,
    onSelect: (Int) -> Unit,
    onLongPress: (Int) -> Boolean
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    layoutParams = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT,
        FrameLayout.LayoutParams.MATCH_PARENT
    )
    repeat(count) { index ->
        addView(buildActionSegmentView(context, index, onSelect, onLongPress))
    }
}

/** 单段：图标 24dp + 12sp 文字竖排居中，整段可点/可长按。 */
private fun buildActionSegmentView(
    context: Context,
    index: Int,
    onSelect: (Int) -> Unit,
    onLongPress: (Int) -> Boolean
): LinearLayout {
    val density = context.resources.displayMetrics.density
    fun dp(v: Float): Int = (v * density).toInt()
    return LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
        )
        setPadding(0, dp(3f), 0, dp(3f))
        isClickable = true
        isFocusable = true
        setOnClickListener { onSelect(index) }
        // 降级普通栏靠此长按；玻璃胶囊拦截触摸走 onSegmentLongPress，
        // 子段收不到触摸不会重复触发。返回 false 时松手仍触发点按。
        setOnLongClickListener { onLongPress(index) }
        addView(GlassActionIconView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24f), dp(24f))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        addView(TextView(context).apply {
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    }
}

/**
 * 把段内容应用到段行（图标/文字/颜色/无障碍）与胶囊段样式
 * （active 青蓝段底 20% + 描边 70%，与 V6 高亮同值）。
 * [previous] 非空时只刷新变化的段；[capsule] 为 null 是降级
 * 普通栏，active 改用段背景色表达。
 */
private fun applyActionSegments(
    capsule: GlassCapsuleBar?,
    segments: List<GlassActionSegment>,
    row: LinearLayout? = capsule?.getChildAt(0) as? LinearLayout,
    previous: List<GlassActionSegment>? = null
) {
    if (row == null) return
    segments.forEachIndexed { index, segment ->
        if (previous != null && previous.getOrNull(index) == segment) return@forEachIndexed
        val segmentView = row.getChildAt(index) as? LinearLayout ?: return@forEachIndexed
        segmentView.contentDescription = segment.contentDescription
        (segmentView.getChildAt(0) as? GlassActionIconView)?.apply {
            icon = segment.icon
            tint = segment.iconTint
                ?: if (segment.active) ACTION_SELECTED else ACTION_TEXT_PRIMARY
        }
        (segmentView.getChildAt(1) as? TextView)?.apply {
            if (text?.toString() != segment.label) text = segment.label
            setTextColor(
                if (segment.active) ACTION_TEXT_PRIMARY else ACTION_TEXT_SECONDARY
            )
            typeface = if (segment.active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (capsule != null) {
            if (segment.active) {
                capsule.setSegmentStyle(
                    index,
                    withAlpha(ACTION_SELECTED, 51),
                    withAlpha(ACTION_SELECTED, 178)
                )
            } else {
                capsule.setSegmentStyle(index, null, null)
            }
        } else {
            segmentView.setBackgroundColor(
                if (segment.active) withAlpha(ACTION_SELECTED, 51)
                else Color.TRANSPARENT
            )
        }
    }
}

/** 操作栏段图标：24 单位坐标系线性手绘，tint 决定颜色。 */
private class GlassActionIconView(context: Context) : View(context) {
    var icon: GlassActionIcon = GlassActionIcon.TOOLBOX
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    var tint: Int = ACTION_TEXT_PRIMARY
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val unit = minOf(width, height) / 24f
        canvas.save()
        canvas.translate((width - 24f * unit) / 2f, (height - 24f * unit) / 2f)
        canvas.scale(unit, unit)
        strokePaint.color = tint
        strokePaint.strokeWidth = 1.9f
        fillPaint.color = tint
        when (icon) {
            GlassActionIcon.TOOLBOX -> {
                // 工具箱：箱体 + 提手 + 横档 + 锁扣
                rect.set(3f, 9f, 21f, 20f)
                canvas.drawRoundRect(rect, 2f, 2f, strokePaint)
                path.reset()
                path.moveTo(9f, 9f)
                path.lineTo(9f, 6.5f)
                path.quadTo(9f, 5f, 10.5f, 5f)
                path.lineTo(13.5f, 5f)
                path.quadTo(15f, 5f, 15f, 6.5f)
                path.lineTo(15f, 9f)
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(3f, 13.5f, 21f, 13.5f, strokePaint)
                rect.set(10.5f, 12f, 13.5f, 15f)
                canvas.drawRoundRect(rect, 0.8f, 0.8f, fillPaint)
            }
            GlassActionIcon.WIRING -> {
                // 连线：三节点 + 连线（与 V6 Share 图标同义）
                canvas.drawLine(8.2f, 10.8f, 14.8f, 6.7f, strokePaint)
                canvas.drawLine(8.2f, 13.2f, 14.8f, 17.3f, strokePaint)
                canvas.drawCircle(6f, 12f, 2.6f, strokePaint)
                canvas.drawCircle(17f, 5.5f, 2.6f, strokePaint)
                canvas.drawCircle(17f, 18.5f, 2.6f, strokePaint)
            }
            GlassActionIcon.PAUSE -> {
                rect.set(7f, 5f, 10f, 19f)
                canvas.drawRoundRect(rect, 1f, 1f, fillPaint)
                rect.set(14f, 5f, 17f, 19f)
                canvas.drawRoundRect(rect, 1f, 1f, fillPaint)
            }
            GlassActionIcon.PLAY -> {
                path.reset()
                path.moveTo(8f, 5f)
                path.lineTo(8f, 19f)
                path.lineTo(19f, 12f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            GlassActionIcon.STEP -> {
                path.reset()
                path.moveTo(5f, 5f)
                path.lineTo(5f, 19f)
                path.lineTo(15f, 12f)
                path.close()
                canvas.drawPath(path, fillPaint)
                rect.set(17f, 5f, 19.5f, 19f)
                canvas.drawRoundRect(rect, 0.8f, 0.8f, fillPaint)
            }
            GlassActionIcon.DETAILS -> {
                // 详情列表：三圆点 + 三横线
                canvas.drawCircle(5f, 7f, 1.4f, fillPaint)
                canvas.drawLine(9.5f, 7f, 20f, 7f, strokePaint)
                canvas.drawCircle(5f, 12f, 1.4f, fillPaint)
                canvas.drawLine(9.5f, 12f, 20f, 12f, strokePaint)
                canvas.drawCircle(5f, 17f, 1.4f, fillPaint)
                canvas.drawLine(9.5f, 17f, 20f, 17f, strokePaint)
            }
        }
        canvas.restore()
    }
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
