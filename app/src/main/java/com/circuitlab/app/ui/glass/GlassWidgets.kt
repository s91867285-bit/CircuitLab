package com.circuitlab.app.ui.glass

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.circuitlab.app.ui.glass.components.liquidTouchPress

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
    val themeAccent by AppSettings.accentColors.collectAsStateWithLifecycle()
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
        // V22 整颗胶囊液态按压（退出键/五键/右下键统一反馈）
        modifier = modifier.liquidTouchPress(),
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
enum class GlassActionIcon {
    TOOLBOX, WIRING, PAUSE, PLAY, STEP, DETAILS,
    // 实验室顶栏五键 / 右下两键 / 退出键（V10 任务B：与底部栏同走
    // GlassCapsuleBar 真透镜，不再用只有背景的 Compose 胶囊冒充）
    UNDO, REDO, WARNING, CHECK, AI_SPARK, MORE_VERT, FIT, GRID, EXIT
}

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
    val themeAccent by AppSettings.accentColors.collectAsStateWithLifecycle()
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
                    // V15 常驻滑块：透镜默认常驻可见（静止 90%、
                    // 拖动弹簧扩大到调节值、松手立即触发并停在该段），
                    // 双层裁切保留各段语义色。
                    lensDualLayerFollow = true
                    residentActionLens = true
                    persistentSelection = true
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
        modifier = modifier.liquidTouchPress(), // V23 整颗胶囊膨胀反馈（退出键/五键/操作栏统一）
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

/**
 * 玻璃图标胶囊一段（实验室顶栏五键 / 右下两键 / 退出键）。
 * [widthDp] 触控宽（≥44dp，退出键带文字更宽）；[label] 非空时图标
 * 右侧横排文字（退出键）；[badgeCount] >0 显示右上数量角标（警示）；
 * [enabled]=false 时段置灰且松手不触发（撤销/重做无历史）；
 * [active] 打开/开启态段底+描边（色取 [activeColor]，缺省青蓝）；
 * [iconTint] 语义色（警示红/黄、正常绿、AI 主题色），透镜双层
 * 裁切保留语义色不统一染色。
 */
data class GlassIconSegment(
    val icon: GlassActionIcon,
    val contentDescription: String,
    val enabled: Boolean = true,
    val active: Boolean = false,
    val activeColor: Int? = null,
    val iconTint: Int? = null,
    val badgeCount: Int = 0,
    val badgeColor: Int? = null,
    val label: String? = null,
    val widthDp: Int = 44
)

private const val ACTION_TEXT_TERTIARY = 0xFF6B7690.toInt()
private const val BADGE_TEXT_DARK = 0xFF0B1020.toInt()

/**
 * 玻璃连体图标胶囊：与底部操作栏 [GlassActionBar] 共用同一
 * [GlassCapsuleBar] 本体（非常驻动作模式），因此透镜/滑块是真
 * 跟手滑动、静止 90% 按下拖动弹簧扩大到设置调节值、松手缩回，
 * 点按段图标弹性弹跳（0.94→1.08→1.0 微过冲）、按下段微亮，
 * 松手按手指所在段立即 performClick 触发（不等弹簧落定）。
 * 此前实验室顶栏/右下/退出用的是 Compose GlassCapsule（只有
 * 渐变背景+高光边、无透镜、只有 0.92 压缩），袁总实机反馈
 * 「只有背景、滑块没有、点击动效没有」，故全部换到本组件。
 *
 * 触控审计：每段宽 ≥44dp、高 = 胶囊高（调用方给 50dp）；
 * GlassCapsuleBar 在 ACTION_DOWN 拦截触摸统一走透镜手势，
 * 子段点击由松手 performClick 触发，不会被透镜层吞掉；
 * 置灰段（enabled=false）松手不触发、透镜回位。
 * 诚实区分：未接 backdropCapture（同树回绘会递归），透镜对
 * 程序化深墨蓝渐变做折射/模糊模拟，非采样真实背景的真折射；
 * 完整档 shader 折射与参数（滑块大小/弹簧/惯性）与底部栏一致。
 * 创建失败降级为普通可点分段行（点按语义不变），绝不闪退。
 */
@Composable
fun GlassIconCapsule(
    segments: List<GlassIconSegment>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val themeAccent by AppSettings.accentColors.collectAsStateWithLifecycle()
    val onSelectState = rememberUpdatedState(onSelect)
    var appliedSegments by remember { mutableStateOf<List<GlassIconSegment>?>(null) }
    fun selectSafely(index: Int) {
        runCatching { onSelectState.value(index) }
            .onFailure { Log.e(TAG, "GlassIconCapsule onSelect failed", it) }
    }
    AndroidView(
        factory = { context ->
            val view: View = runCatching<View> {
                GlassCapsuleBar(context).apply {
                    // V15 常驻滑块：同底部操作栏，透镜默认常驻可见，
                    // 静止 90%、拖动扩大、松手立即触发，保留语义色。
                    lensDualLayerFollow = true
                    residentActionLens = true
                    persistentSelection = true
                    accentColor = themeAccent
                    addView(buildIconRow(context, segments) { selectSafely(it) })
                    applyIconSegments(this, segments)
                }
            }.getOrElse { e ->
                Log.e(TAG, "GlassCapsuleBar create failed, fallback to plain icon row", e)
                buildIconRow(context, segments) { selectSafely(it) }.apply {
                    setBackgroundColor(Color.parseColor("#131A2C"))
                    applyIconSegments(null, segments, row = this)
                }
            }
            appliedSegments = segments
            view
        },
        modifier = modifier.liquidTouchPress(), // V23 整颗胶囊膨胀反馈（退出键/五键/操作栏统一）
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
                        // 结构变化（段数/段宽/有无文字）才重建段行，
                        // 胶囊本体与透镜状态保留；否则只 diff 刷新
                        // 图标/颜色/角标/置灰（警示常驻后段数恒定，
                        // 状态变化走这条，不重建、不丢透镜）。
                        val structureChanged = previous == null ||
                            previous.size != segments.size ||
                            previous.indices.any { i ->
                                previous[i].widthDp != segments[i].widthDp ||
                                    (previous[i].label == null) !=
                                    (segments[i].label == null)
                            }
                        if (structureChanged) {
                            row.removeAllViews()
                            segments.indices.forEach { index ->
                                row.addView(
                                    buildIconSegmentView(
                                        row.context, index, segments[index]
                                    ) { selectSafely(it) }
                                )
                            }
                            applyIconSegments(capsule, segments, row = row)
                        } else {
                            applyIconSegments(
                                capsule, segments, row = row, previous = previous
                            )
                        }
                    }
                    appliedSegments = segments
                }
            }.onFailure { Log.e(TAG, "GlassIconCapsule update failed", it) }
        }
    )
}

private fun buildIconRow(
    context: Context,
    segments: List<GlassIconSegment>,
    onSelect: (Int) -> Unit
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    layoutParams = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT,
        FrameLayout.LayoutParams.MATCH_PARENT
    )
    segments.indices.forEach { index ->
        addView(buildIconSegmentView(context, index, segments[index], onSelect))
    }
}

/**
 * 单段：图标居中（带文字时图标+文字横排居中），角标贴右上。
 * 段宽由 [GlassIconSegment.widthDp] 定（≥44dp），高撑满胶囊。
 */
private fun buildIconSegmentView(
    context: Context,
    index: Int,
    segment: GlassIconSegment,
    onSelect: (Int) -> Unit
): FrameLayout {
    val density = context.resources.displayMetrics.density
    fun dp(v: Float): Int = (v * density).toInt()
    return FrameLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            dp(segment.widthDp.coerceAtLeast(44).toFloat()),
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        isClickable = true
        isFocusable = true
        // 降级普通行靠此点击；玻璃胶囊拦截触摸后由松手
        // performClick 触发同一监听，不重复。置灰段 isEnabled=false
        // 时监听不触发（胶囊侧另有 setSegmentDisabled 拦截）。
        setOnClickListener { if (isEnabled) onSelect(index) }
        val center = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            addView(GlassActionIconView(context).apply {
                val iconDp = if (segment.label != null) 20f else 22f
                layoutParams = LinearLayout.LayoutParams(dp(iconDp), dp(iconDp))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            if (segment.label != null) {
                addView(TextView(context).apply {
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = dp(2f) }
                    importantForAccessibility =
                        View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }
        }
        addView(center)
        // 数量角标（警示）：右上小圆，9+ 封顶
        addView(TextView(context).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(BADGE_TEXT_DARK)
            minWidth = dp(18f)
            layoutParams = FrameLayout.LayoutParams(dp(18f), dp(18f)).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = dp(2f)
                rightMargin = dp(2f)
            }
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    }
}

private fun applyIconSegments(
    capsule: GlassCapsuleBar?,
    segments: List<GlassIconSegment>,
    row: LinearLayout? = capsule?.getChildAt(0) as? LinearLayout,
    previous: List<GlassIconSegment>? = null
) {
    if (row == null) return
    segments.forEachIndexed { index, segment ->
        if (previous != null && previous.getOrNull(index) == segment) {
            return@forEachIndexed
        }
        val segmentView = row.getChildAt(index) as? FrameLayout
            ?: return@forEachIndexed
        segmentView.contentDescription = segment.contentDescription
        segmentView.isEnabled = segment.enabled
        val center = segmentView.getChildAt(0) as? LinearLayout
        val tint = when {
            !segment.enabled -> ACTION_TEXT_TERTIARY
            segment.iconTint != null -> segment.iconTint
            segment.active -> ACTION_SELECTED
            else -> ACTION_TEXT_PRIMARY
        }
        (center?.getChildAt(0) as? GlassActionIconView)?.apply {
            icon = segment.icon
            this.tint = tint
        }
        (center?.getChildAt(1) as? TextView)?.apply {
            if (text?.toString() != segment.label) text = segment.label
            setTextColor(tint)
        }
        (segmentView.getChildAt(1) as? TextView)?.apply {
            if (segment.badgeCount > 0) {
                text = if (segment.badgeCount > 9) "9+" else segment.badgeCount.toString()
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(segment.badgeColor ?: ACTION_SELECTED)
                }
                visibility = View.VISIBLE
            } else {
                visibility = View.GONE
            }
        }
        if (capsule != null) {
            capsule.setSegmentDisabled(index, !segment.enabled)
            if (segment.active) {
                val color = segment.activeColor ?: ACTION_SELECTED
                capsule.setSegmentStyle(
                    index, withAlpha(color, 51), withAlpha(color, 178)
                )
            } else {
                capsule.setSegmentStyle(index, null, null)
            }
        } else {
            segmentView.setBackgroundColor(
                if (segment.active) {
                    withAlpha(segment.activeColor ?: ACTION_SELECTED, 51)
                } else {
                    Color.TRANSPARENT
                }
            )
        }
    }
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
        // 首帧绘制降级：图标画错只缺图标，绝不带崩宿主页面
        runCatching { onDrawInternal(canvas) }
            .onFailure { Log.e(TAG, "GlassActionIconView onDraw failed", it) }
    }

    private fun onDrawInternal(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val unit = minOf(width, height) / 24f
        canvas.save()
        canvas.translate((width - 24f * unit) / 2f, (height - 24f * unit) / 2f)
        canvas.scale(unit, unit)
        strokePaint.color = tint
        strokePaint.strokeWidth = 1.9f // CHECK 分支会加粗，每帧先复位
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
            GlassActionIcon.UNDO -> {
                // 弯折回退箭头（箭头朝左 + 弧线回右下）
                path.reset()
                path.moveTo(10f, 4.5f)
                path.lineTo(4.5f, 10f)
                path.lineTo(10f, 15.5f)
                canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(4.5f, 10f)
                path.lineTo(13.5f, 10f)
                path.quadTo(19.5f, 10f, 19.5f, 15f)
                path.quadTo(19.5f, 20f, 14.5f, 20f)
                path.lineTo(9f, 20f)
                canvas.drawPath(path, strokePaint)
            }
            GlassActionIcon.REDO -> {
                path.reset()
                path.moveTo(14f, 4.5f)
                path.lineTo(19.5f, 10f)
                path.lineTo(14f, 15.5f)
                canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(19.5f, 10f)
                path.lineTo(10.5f, 10f)
                path.quadTo(4.5f, 10f, 4.5f, 15f)
                path.quadTo(4.5f, 20f, 9.5f, 20f)
                path.lineTo(15f, 20f)
                canvas.drawPath(path, strokePaint)
            }
            GlassActionIcon.WARNING -> {
                // 警示三角 + 感叹号（真故障时才出现此图标）
                path.reset()
                path.moveTo(12f, 4f)
                path.lineTo(21f, 19.5f)
                path.lineTo(3f, 19.5f)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(12f, 10f, 12f, 15f, strokePaint)
                canvas.drawCircle(12f, 17.3f, 1.1f, fillPaint)
            }
            GlassActionIcon.CHECK -> {
                // 正常态对勾（警示常驻、无问题时显示）
                strokePaint.strokeWidth = 2.6f
                path.reset()
                path.moveTo(4.5f, 12.5f)
                path.lineTo(9.5f, 17.5f)
                path.lineTo(19.5f, 6.5f)
                canvas.drawPath(path, strokePaint)
            }
            GlassActionIcon.AI_SPARK -> {
                // 四角星（AI 入口，全实验室只此一个）
                path.reset()
                path.moveTo(11f, 3f)
                path.quadTo(12.2f, 9.8f, 19f, 11f)
                path.quadTo(12.2f, 12.2f, 11f, 19f)
                path.quadTo(9.8f, 12.2f, 3f, 11f)
                path.quadTo(9.8f, 9.8f, 11f, 3f)
                path.close()
                canvas.drawPath(path, fillPaint)
                path.reset()
                path.moveTo(18.5f, 3.5f)
                path.quadTo(19.1f, 6.4f, 22f, 7f)
                path.quadTo(19.1f, 7.6f, 18.5f, 10.5f)
                path.quadTo(17.9f, 7.6f, 15f, 7f)
                path.quadTo(17.9f, 6.4f, 18.5f, 3.5f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            GlassActionIcon.MORE_VERT -> {
                canvas.drawCircle(12f, 5.5f, 1.9f, fillPaint)
                canvas.drawCircle(12f, 12f, 1.9f, fillPaint)
                canvas.drawCircle(12f, 18.5f, 1.9f, fillPaint)
            }
            GlassActionIcon.FIT -> {
                // 四角取景框（显示完整电路）
                val l = 3.5f; val t = 3.5f; val r = 20.5f; val b = 20.5f
                val len = 5.5f
                canvas.drawLine(l, t + len, l, t, strokePaint)
                canvas.drawLine(l, t, l + len, t, strokePaint)
                canvas.drawLine(r - len, t, r, t, strokePaint)
                canvas.drawLine(r, t, r, t + len, strokePaint)
                canvas.drawLine(r, b - len, r, b, strokePaint)
                canvas.drawLine(r, b, r - len, b, strokePaint)
                canvas.drawLine(l + len, b, l, b, strokePaint)
                canvas.drawLine(l, b, l, b - len, strokePaint)
            }
            GlassActionIcon.GRID -> {
                rect.set(4f, 4f, 20f, 20f)
                canvas.drawRect(rect, strokePaint)
                canvas.drawLine(9.3f, 4f, 9.3f, 20f, strokePaint)
                canvas.drawLine(14.7f, 4f, 14.7f, 20f, strokePaint)
                canvas.drawLine(4f, 9.3f, 20f, 9.3f, strokePaint)
                canvas.drawLine(4f, 14.7f, 20f, 14.7f, strokePaint)
            }
            GlassActionIcon.EXIT -> {
                // 左箭头（退出键，右侧带「退出」文字）
                canvas.drawLine(20f, 12f, 6f, 12f, strokePaint)
                path.reset()
                path.moveTo(11f, 6f)
                path.lineTo(5f, 12f)
                path.lineTo(11f, 18f)
                canvas.drawPath(path, strokePaint)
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
    val themeAccent by AppSettings.accentColors.collectAsStateWithLifecycle()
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
