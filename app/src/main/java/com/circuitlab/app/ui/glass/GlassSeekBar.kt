package com.circuitlab.app.ui.glass

import com.circuitlab.app.ui.perf.FrameRateManager
import com.circuitlab.app.ui.glass.engine.GlassEngine
import com.circuitlab.app.ui.glass.engine.GlassMorphMath
import com.circuitlab.app.ui.glass.engine.GlassSpringKind

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.widget.SeekBar
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * V8.7 玻璃滑杆（重造）：全部参数滑杆与底部胶囊同族玻璃——
 * 深墨蓝玻璃胶囊轨道（内阴影凹槽 + 上下高光边 + 顶部反光）、
 * 主题色玻璃进度填充（纵向渐变 + 反光 + 末端光晕）、圆角透镜
 * 拇指（对角玻璃渐变 + 内柔光 + 双层高光边 + 镜面反光带 +
 * 中心环点）。按下透镜弹簧抬起放大、拖动速度形变（横拉伸/
 * 纵压缩体积守恒）、松手弹簧回落，跟手判定仍走原生 SeekBar。
 *
 * 按用户要求外观参数固定写死，不读 AppSettings 玻璃设置、
 * 调玻璃参数不与滑杆互通；仅填充/透镜色调跟随应用主题色。
 * [hueSpectrum] 时轨道内嵌彩虹色谱条（色相滑杆），透镜本体
 * 染当前色相色，位置与颜色一一对应不靠数值猜。
 *
 * 闪退修复：原移植照搬英语助手的 AppCompatSeekBar +
 * androidx.appcompat.R.attr.seekBarStyle，但 CircuitLab 窗口主题不是
 * AppCompat 后代（英语助手是 MaterialComponents），该属性在主题中
 * 未定义，AI 设置/设置二级页新建滑杆时真机闪退。本控件外观全部由
 * onDraw 自绘、thumb/progressDrawable 均为透明占位，不用 AppCompat
 * 的 tint/样式，故改继承框架 [SeekBar] 并用框架 seekBarStyle，
 * 彻底不依赖 AppCompat 主题，玻璃外观与参数不变。主题同时已改回
 * AppCompat 后代（见 themes.xml）双保险。
 */
class GlassSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.seekBarStyle
) : SeekBar(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    /** 色相模式：轨道内嵌彩虹色谱，透镜染当前色。设置页开启。 */
    var hueSpectrum: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRect = RectF()
    private val innerRect = RectF()
    private val fillRect = RectF()
    private val lensRect = RectF()
    private val sheenRect = RectF()
    private val clipPath = Path()
    private val hsv = FloatArray(3)

    // 渐变缓存（性能第四轮）：此前每帧新建约 8 个 LinearGradient
    // 及颜色/位置数组。改为单位渐变 + Matrix 映射几何，颜色
    // 不变时零新建；拖动中透镜位置变化只改矩阵，视觉不变。
    private class GradientSlot {
        var key: Long = Long.MIN_VALUE
        var shader: LinearGradient? = null
    }
    private val gradientMatrix = Matrix()
    private val trackGradient = GradientSlot()
    private val grooveGradient = GradientSlot()
    private val hueGradient = GradientSlot()
    private val hueSheenGradient = GradientSlot()
    private val fillGradient = GradientSlot()
    private val fillSheenGradient = GradientSlot()
    private val trackSheenGradient = GradientSlot()
    private val lensGradient = GradientSlot()
    private val lensSheenGradient = GradientSlot()
    private val lensShadowGradient = GradientSlot()

    private fun gradientKey(c0: Int, c1: Int, c2: Int, mid: Float): Long {
        var h = c0.toLong()
        h = h * 31 + c1
        h = h * 31 + c2
        h = h * 31 + mid.toBits()
        return h
    }

    /** 纵向双色渐变（单位渐变映射到 [top]..[bottom]）。 */
    private fun vGradient(
        slot: GradientSlot, top: Float, bottom: Float, c0: Int, c1: Int
    ): Shader {
        val key = gradientKey(c0, c1, 0, 0f)
        if (slot.key != key || slot.shader == null) {
            slot.key = key
            slot.shader = LinearGradient(
                0f, 0f, 0f, 1f, c0, c1, Shader.TileMode.CLAMP
            )
        }
        gradientMatrix.setScale(1f, bottom - top)
        gradientMatrix.postTranslate(0f, top)
        slot.shader!!.setLocalMatrix(gradientMatrix)
        return slot.shader!!
    }

    /** 纵向三色渐变，中点位置 [mid]。 */
    private fun vGradient3(
        slot: GradientSlot, top: Float, bottom: Float,
        c0: Int, c1: Int, c2: Int, mid: Float
    ): Shader {
        val key = gradientKey(c0, c1, c2, mid)
        if (slot.key != key || slot.shader == null) {
            slot.key = key
            slot.shader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(c0, c1, c2), floatArrayOf(0f, mid, 1f),
                Shader.TileMode.CLAMP
            )
        }
        gradientMatrix.setScale(1f, bottom - top)
        gradientMatrix.postTranslate(0f, top)
        slot.shader!!.setLocalMatrix(gradientMatrix)
        return slot.shader!!
    }

    /** 横向多色渐变（色谱条，颜色表静态）。 */
    private fun hGradient(
        slot: GradientSlot, left: Float, right: Float, colors: IntArray
    ): Shader {
        val key = colors.contentHashCode().toLong()
        if (slot.key != key || slot.shader == null) {
            slot.key = key
            slot.shader = LinearGradient(
                0f, 0f, 1f, 0f, colors, null, Shader.TileMode.CLAMP
            )
        }
        gradientMatrix.setScale(right - left, 1f)
        gradientMatrix.postTranslate(left, 0f)
        slot.shader!!.setLocalMatrix(gradientMatrix)
        return slot.shader!!
    }

    /** 对角三色渐变（透镜本体，映射到透镜矩形）。 */
    private fun diagGradient3(
        slot: GradientSlot, rect: RectF,
        c0: Int, c1: Int, c2: Int, mid: Float
    ): Shader {
        val key = gradientKey(c0, c1, c2, mid)
        if (slot.key != key || slot.shader == null) {
            slot.key = key
            slot.shader = LinearGradient(
                0f, 0f, 1f, 1f,
                intArrayOf(c0, c1, c2), floatArrayOf(0f, mid, 1f),
                Shader.TileMode.CLAMP
            )
        }
        gradientMatrix.setScale(rect.width(), rect.height())
        gradientMatrix.postTranslate(rect.left, rect.top)
        slot.shader!!.setLocalMatrix(gradientMatrix)
        return slot.shader!!
    }

    // ---- 弹簧状态（固定参数：抬起 k=500/ζ=0.6，落下 k=350/ζ=0.55）----
    private var pressScale = 1f
    private var pressVelocity = 0f
    private var pressTarget = 1f
    /** 拖动速度形变：横向拉伸量（弹簧衰减回 0）。 */
    private var stretch = 0f
    private var stretchVelocity = 0f
    private var lastTouchX = 0f
    private var lastTouchMs = 0L
    /** 最近拖动速度 px/s（宽透镜横向拉伸用，帧内衰减）。 */
    private var dragVelocityPxPerSec = 0f
    private val thumbLensOut = FloatArray(2)
    private var framePosted = false
    private var lastFrameNs = 0L
    private val springOut = FloatArray(2)

    private val frameCallback = Choreographer.FrameCallback { ns ->
        // 弹簧帧异常绝不带崩页面：记录后停帧，滑杆本体仍可拖动。
        runCatching { onSpringFrame(ns) }
            .onFailure {
                Log.e(TAG, "spring frame failed", it)
                framePosted = false
                lastFrameNs = 0L
            }
    }

    private fun onSpringFrame(ns: Long) {
        framePosted = false
        // 自由帧率帧门：没到目标间隔跳过，弹簧按真实 dt 推进不改变落点
        if (!FrameRateManager.tryAcquireFrame(this, ns)) {
            postFrame()
            return
        }
        val dt = if (lastFrameNs == 0L) 1f / 60f
            else ((ns - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = ns
        val lifting = pressTarget > 1f
        val degraded = material().reducedMotion
        val spec = GlassEngine.spring(
            if (lifting) GlassSpringKind.PRESS_IN else GlassSpringKind.PRESS_OUT,
            AppSettings.current, degraded = degraded
        )
        LiquidGlassMath.springStep(
            pressScale, pressVelocity, pressTarget,
            spec.stiffness, spec.dampingRatio, dt, springOut
        )
        pressScale = springOut[0]; pressVelocity = springOut[1]
        val travel = GlassEngine.spring(
            GlassSpringKind.LENS_TRAVEL, AppSettings.current,
            degraded = degraded
        )
        LiquidGlassMath.springStep(
            stretch, stretchVelocity, 0f,
            travel.stiffness, travel.dampingRatio, dt, springOut
        )
        // 拖动速度衰减（宽透镜拉伸随速度，停手收回）
        dragVelocityPxPerSec *= 0.82f
        stretch = springOut[0]; stretchVelocity = springOut[1]
        invalidate()
        val settled = abs(pressScale - pressTarget) < 0.002f &&
            abs(pressVelocity) < 0.02f && abs(stretch) < 0.002f &&
            abs(stretchVelocity) < 0.02f
        if (settled) {
            pressScale = pressTarget; pressVelocity = 0f
            stretch = 0f; stretchVelocity = 0f
            lastFrameNs = 0L
            invalidate()
        } else {
            postFrame()
        }
    }

    private fun postFrame() {
        if (framePosted) return
        framePosted = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    init {
        progressDrawable = TransparentDrawable(dp(48f).roundToInt(), dp(36f).roundToInt())
        thumb = TransparentDrawable(dp(48f).roundToInt(), dp(36f).roundToInt())
        splitTrack = false
        thumbOffset = 0
        // 宽透镜按满宽 48×1.72≈83dp，padding 容纳半宽防两端裁切
        val minPad = dp(44f).roundToInt()
        setPaddingRelative(
            maxOf(paddingStart, minPad), maxOf(paddingTop, dp(5f).roundToInt()),
            maxOf(paddingEnd, minPad), maxOf(paddingBottom, dp(5f).roundToInt())
        )
        minimumHeight = dp(46f).roundToInt()
    }

    private class TransparentDrawable(
        private val w: Int, private val h: Int
    ) : Drawable() {
        override fun draw(canvas: Canvas) = Unit
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSPARENT
        override fun getIntrinsicWidth(): Int = w
        override fun getIntrinsicHeight(): Int = h
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // 期望最小高 46dp，但必须尊重父级规格：Compose AndroidView 以
        // 固定 42dp 高度测量时若回报 46dp，属违反 EXACTLY 规格，
        // 个别机型/版本 interop 校验会抛异常。42dp 内透镜（36dp×1.14
        // 抬起 ≈41dp）仍完整显示，外观不变。
        val minH = dp(46f).roundToInt()
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val size = MeasureSpec.getSize(heightMeasureSpec)
        val targetH = when (mode) {
            MeasureSpec.EXACTLY -> size
            MeasureSpec.AT_MOST -> minOf(maxOf(measuredHeight, minH), size)
            else -> maxOf(measuredHeight, minH)
        }
        if (targetH != measuredHeight) setMeasuredDimension(measuredWidth, targetH)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 自有形变逻辑异常不带崩页面；跟手判定仍交原生 SeekBar。
        runCatching { onGlassTouch(event) }
            .onFailure { Log.e(TAG, "glass touch handling failed", it) }
        return try {
            super.onTouchEvent(event)
        } catch (t: Throwable) {
            Log.e(TAG, "super onTouchEvent failed", t)
            true
        }
    }

    private fun onGlassTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                GlassEnvironment.refresh(context)
                val m = material()
                pressTarget = if (m.reducedMotion) 1f
                    else 1f + 0.14f * m.simulationStrength
                lastTouchX = event.x
                lastTouchMs = event.eventTime
                postFrame()
            }
            MotionEvent.ACTION_MOVE -> {
                val dtMs = (event.eventTime - lastTouchMs).coerceAtLeast(1L)
                val velocity = (event.x - lastTouchX) / dtMs * 1000f // px/s
                val degraded = material().reducedMotion
                dragVelocityPxPerSec = if (degraded) 0f else velocity
                // 速度形变：快拖横拉伸上限 10%，弹簧衰减，不跳变；
                // 降级档不拉伸
                if (!degraded) {
                    stretchVelocity +=
                        (velocity / dp(900f)).coerceIn(-0.6f, 0.6f)
                }
                lastTouchX = event.x
                lastTouchMs = event.eventTime
                postFrame()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressTarget = 1f
                postFrame()
            }
        }
    }

    private fun reducedMotion(): Boolean =
        GlassEnvironment.refresh(context).reducedMotion

    /**
     * 当前材质（与胶囊/组件同档）：关闭/省电纯色、简化/自动降档
     * 模拟强度降低、降级无过冲。此前滑杆固定全玻璃外观，
     * 关闭档仍渐变反光+宽透镜拉伸，与全应用不一致。
     */
    // 材质缓存：设置/环境对象不变时复用（触摸 MOVE 与弹簧帧
    // 此前每帧多次新建 GlassMaterial）。对象引用变化即失效。
    private var cachedMaterialSettings: Settings? = null
    private var cachedMaterialEnv: GlassEnvironmentState? = null
    private var cachedMaterial:
        com.circuitlab.app.ui.glass.engine.GlassMaterial? = null

    private fun material():
        com.circuitlab.app.ui.glass.engine.GlassMaterial {
        val settings = AppSettings.current
        val env = GlassEnvironment.current
        val cached = cachedMaterial
        if (cached != null && cachedMaterialSettings === settings &&
            cachedMaterialEnv === env
        ) return cached
        val built = GlassEngine.material(
            settings, android.os.Build.VERSION.SDK_INT,
            powerSave = env.powerSave,
            shaderFailed = env.shaderFailed,
            autoDowngraded = env.autoDowngraded,
            reducedMotion = env.reducedMotion
        )
        cachedMaterialSettings = settings
        cachedMaterialEnv = env
        cachedMaterial = built
        return built
    }

    override fun onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        framePosted = false
        lastFrameNs = 0L
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        // 绘制异常绝不带崩页面（与 GlassCapsuleBar 同策）：记录后
        // 恢复画布保存栈，本帧空白、下一帧照常尝试。
        val saveCount = canvas.saveCount
        try {
            drawGlass(canvas)
        } catch (t: Throwable) {
            Log.e(TAG, "onDraw failed", t)
        } finally {
            if (canvas.saveCount > saveCount) canvas.restoreToCount(saveCount)
        }
    }

    private fun drawGlass(canvas: Canvas) {
        val mat = material()
        val flat = mat.flat
        val strength = mat.simulationStrength
        val accent = ThemeAccent.current.accent
        val accentPressed = ThemeAccent.current.pressed
        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        val range = (right - left).coerceAtLeast(1f)
        val centerY = height / 2f
        val fraction = if (max > 0) (progress.toFloat() / max).coerceIn(0f, 1f) else 0f
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val lensCx = if (rtl) right - fraction * range else left + fraction * range
        // 启用态 alpha=255 不需要离屏层：此前无条件全尺寸
        // saveLayer，拖动每帧多一次离屏合成；禁用态才用。
        val save = if (isEnabled) canvas.save()
            else canvas.saveLayerAlpha(
                0f, 0f, width.toFloat(), height.toFloat(), 115
            )

        // ---------- 玻璃胶囊轨道 ----------
        val trackH = dp(30f)
        trackRect.set(left - dp(7f), centerY - trackH / 2f, right + dp(7f), centerY + trackH / 2f)
        val trackRadius = trackH / 2f
        // 轨道投影
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = if (flat) 0x00000000 else 0x38000000
        innerRect.set(trackRect); innerRect.offset(0f, dp(1.5f))
        canvas.drawRoundRect(innerRect, trackRadius, trackRadius, paint)
        // 轨道本体：深墨蓝纵向玻璃渐变
        if (flat) {
            paint.shader = null
            paint.color = 0xFF1B2742.toInt()
        } else {
            paint.shader = vGradient3(
                trackGradient, trackRect.top, trackRect.bottom,
                0xF22E3D57.toInt(), 0xF21A2438.toInt(), 0xF20B1020.toInt(), 0.5f
            )
        }
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, paint)
        paint.shader = null
        // 凹槽内阴影：顶部内侧暗带，显凹陷
        clipPath.reset()
        clipPath.addRoundRect(trackRect, trackRadius, trackRadius, Path.Direction.CW)
        val clipSave = canvas.save()
        canvas.clipPath(clipPath)
        if (!flat) {
            paint.shader = vGradient(
                grooveGradient, trackRect.top, trackRect.top + trackH * 0.45f,
                0x59000000, 0x00000000
            )
            canvas.drawRect(trackRect, paint)
        }
        paint.shader = null

        if (hueSpectrum) {
            // 色谱条内嵌玻璃轨道：彩虹渐变 + 上下玻璃反光压层
            val barH = dp(16f)
            fillRect.set(
                trackRect.left + dp(5f), centerY - barH / 2f,
                trackRect.right - dp(5f), centerY + barH / 2f
            )
            paint.shader = hGradient(
                hueGradient, fillRect.left, fillRect.right, HUE_COLORS
            )
            canvas.drawRoundRect(fillRect, barH / 2f, barH / 2f, paint)
            if (!flat) {
                paint.shader = vGradient3(
                    hueSheenGradient, fillRect.top, fillRect.bottom,
                    0x4DFFFFFF, 0x00FFFFFF, 0x33000000, 0.45f
                )
                canvas.drawRoundRect(fillRect, barH / 2f, barH / 2f, paint)
                paint.shader = null
            }
        } else {
            // ---------- 进度填充：主题色玻璃 ----------
            val fillH = dp(20f)
            val fillLeft = if (rtl) lensCx else trackRect.left + dp(5f)
            val fillRight = if (rtl) trackRect.right - dp(5f) else lensCx
            if (fillRight - fillLeft > dp(3f)) {
                fillRect.set(fillLeft, centerY - fillH / 2f, fillRight, centerY + fillH / 2f)
                if (flat) {
                    paint.shader = null
                    paint.color = ColorUtils.setAlphaComponent(accent, 0xE6)
                    canvas.drawRoundRect(fillRect, fillH / 2f, fillH / 2f, paint)
                } else {
                paint.shader = vGradient3(
                    fillGradient, fillRect.top, fillRect.bottom,
                    ColorUtils.setAlphaComponent(
                        ColorUtils.blendARGB(accent, Color.WHITE, 0.35f), 0xE6),
                    ColorUtils.setAlphaComponent(accent, 0xD9),
                    ColorUtils.setAlphaComponent(accentPressed, 0xE6),
                    0.5f
                )
                canvas.drawRoundRect(fillRect, fillH / 2f, fillH / 2f, paint)
                paint.shader = null
                // 填充顶部镜面反光
                sheenRect.set(
                    fillRect.left + dp(5f), fillRect.top + dp(1.5f),
                    fillRect.right - dp(5f), fillRect.top + fillH * 0.40f
                )
                if (sheenRect.width() > dp(6f)) {
                    paint.shader = vGradient(
                        fillSheenGradient, sheenRect.top, sheenRect.bottom,
                        0x66FFFFFF, 0x00FFFFFF
                    )
                    canvas.drawRoundRect(
                        sheenRect, sheenRect.height() / 2f, sheenRect.height() / 2f, paint)
                    paint.shader = null
                }
                // 填充末端光晕（透镜下透出）
                paint.color = ColorUtils.setAlphaComponent(
                    accent, (0x40 * strength).toInt()
                )
                canvas.drawCircle(lensCx, centerY, dp(15f), paint)
                }
            }
        }
        canvas.restoreToCount(clipSave)
        // 轨道高光边：上亮下暗双线（玻璃厚度）
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.color = ColorUtils.setAlphaComponent(
            Color.WHITE, if (flat) 0x24 else (0x40 * strength).toInt()
        )
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, paint)
        innerRect.set(trackRect); innerRect.inset(dp(1.2f), dp(1.2f))
        paint.color = ColorUtils.setAlphaComponent(
            Color.WHITE, (0x1A * strength).toInt()
        )
        canvas.drawRoundRect(innerRect, trackRadius - dp(1.2f), trackRadius - dp(1.2f), paint)
        // 轨道顶部反光带
        paint.style = Paint.Style.FILL
        if (!flat) {
            sheenRect.set(
                trackRect.left + dp(12f), trackRect.top + dp(2f),
                trackRect.right - dp(12f), trackRect.top + trackH * 0.34f
            )
            paint.shader = vGradient(
                trackSheenGradient, sheenRect.top, sheenRect.bottom,
                ColorUtils.setAlphaComponent(
                    Color.WHITE, (0x2E * strength).toInt()
                ), 0x00FFFFFF
            )
            canvas.drawRoundRect(
                sheenRect, sheenRect.height() / 2f, sheenRect.height() / 2f, paint
            )
            paint.shader = null
        }

        // ---------- 透镜拇指（宽透镜：按下打开、拖动拉伸） ----------
        val pressFraction = ((pressScale - 1f) / 0.14f).coerceIn(0f, 1f)
        GlassMorphMath.sliderThumbLens(
            pressFraction, dragVelocityPxPerSec,
            openScale = 1f + 0.72f * strength, out = thumbLensOut
        )
        val stretchX = 1f + stretch.coerceIn(-0.10f, 0.10f)
        val lensW = dp(48f) * thumbLensOut[0] * stretchX
        val lensH = dp(36f) * (1f + 0.02f * pressFraction) * thumbLensOut[1]
        lensRect.set(
            lensCx - lensW / 2f, centerY - lensH / 2f,
            lensCx + lensW / 2f, centerY + lensH / 2f
        )
        val lensRadius = lensH / 2f * 0.62f
        val lensTint = if (hueSpectrum) {
Color.HSVToColor(hsv.apply {
                this[0] = fraction * 360f; this[1] = 0.60f; this[2] = 0.97f
            })
        } else accent
        // 投影（抬起加深下移）
        val lift = ((pressScale - 1f) / 0.14f).coerceIn(0f, 1f)
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(
            Color.BLACK, if (flat) 0 else (64 + 40 * lift).toInt()
        )
        innerRect.set(lensRect); innerRect.offset(0f, dp(2f + 2f * lift))
        canvas.drawRoundRect(innerRect, lensRadius, lensRadius, paint)
        // 本体：对角玻璃渐变（左上亮 → 色调 → 右下暗）；纯色档实色
        if (flat) {
            paint.shader = null
            paint.color = ColorUtils.setAlphaComponent(lensTint, 0xE6)
            canvas.drawRoundRect(lensRect, lensRadius, lensRadius, paint)
        } else {
        paint.shader = diagGradient3(
            lensGradient, lensRect,
            0x73FFFFFF,
            ColorUtils.setAlphaComponent(lensTint, 0x66),
            0x40000000, 0.55f
        )
        canvas.drawRoundRect(lensRect, lensRadius, lensRadius, paint)
        paint.shader = null
        }
        // 内柔光：贴边宽描边低 alpha（纯色档跳过）
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(3f)
        paint.color = ColorUtils.setAlphaComponent(
            Color.WHITE, (0x26 * strength).toInt()
        )
        innerRect.set(lensRect); innerRect.inset(dp(1.8f), dp(1.8f))
        canvas.drawRoundRect(
            innerRect, (lensRadius - dp(1.8f)).coerceAtLeast(0f),
            (lensRadius - dp(1.8f)).coerceAtLeast(0f), paint)
        // 镜面反光带：顶部斜切亮带（裁在透镜内）
        val lensClipSave = canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(lensRect, lensRadius, lensRadius, Path.Direction.CW)
        canvas.clipPath(clipPath)
        paint.style = Paint.Style.FILL
        sheenRect.set(
            lensRect.left + dp(6f), lensRect.top + dp(2f),
            lensRect.right - dp(6f), lensRect.top + lensH * 0.42f
        )
        paint.shader = vGradient(
            lensSheenGradient, sheenRect.top, sheenRect.bottom,
            ColorUtils.setAlphaComponent(
                Color.WHITE, (0x80 * strength).toInt()
            ), 0x00FFFFFF
        )
        canvas.drawRoundRect(sheenRect, sheenRect.height() / 2f, sheenRect.height() / 2f, paint)
        paint.shader = null
        // 底内阴影
        sheenRect.set(
            lensRect.left, lensRect.bottom - lensH * 0.32f,
            lensRect.right, lensRect.bottom
        )
        paint.shader = vGradient(
            lensShadowGradient, sheenRect.top, sheenRect.bottom,
            0x00000000, ColorUtils.setAlphaComponent(
                Color.BLACK, (0x2E * strength).toInt()
            )
        )
        canvas.drawRect(sheenRect, paint)
        paint.shader = null
        canvas.restoreToCount(lensClipSave)
        // 高光边：外白边 + 内色调边
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.2f)
        paint.color = ColorUtils.setAlphaComponent(
            Color.WHITE, if (flat) 0x40 else (0xB3 * strength).toInt()
        )
        canvas.drawRoundRect(lensRect, lensRadius, lensRadius, paint)
        innerRect.set(lensRect); innerRect.inset(dp(1.6f), dp(1.6f))
        paint.strokeWidth = dp(1f)
        paint.color = ColorUtils.setAlphaComponent(
            lensTint, if (flat) 0x66 else (0xB3 * strength).toInt()
        )
        canvas.drawRoundRect(
            innerRect, (lensRadius - dp(1.6f)).coerceAtLeast(0f),
            (lensRadius - dp(1.6f)).coerceAtLeast(0f), paint)
        // 中心环点：外环 + 实心点，标示当前值
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.4f)
        paint.color = 0xCCFFFFFF.toInt()
        canvas.drawCircle(lensCx, centerY, dp(5f) * pressScale, paint)
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(
            if (hueSpectrum) lensTint else accentPressed, 0xF2)
        canvas.drawCircle(lensCx, centerY, dp(3f) * pressScale, paint)
        paint.color = Color.TRANSPARENT

        canvas.restoreToCount(save)
    }

    private companion object {
        const val TAG = "GlassSeekBar"
        private val HUE_COLORS = intArrayOf(
            0xFFFF5A5A.toInt(), 0xFFFFB84D.toInt(), 0xFFFFE14D.toInt(),
            0xFF6FE07A.toInt(), 0xFF4DC9E0.toInt(), 0xFF5A7BFF.toInt(),
            0xFFB45AFF.toInt(), 0xFFFF5A8A.toInt(), 0xFFFF5A5A.toInt()
        )
    }
}
