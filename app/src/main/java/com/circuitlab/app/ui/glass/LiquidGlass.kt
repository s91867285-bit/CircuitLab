package com.circuitlab.app.ui.glass

import com.circuitlab.app.ui.glass.engine.GlassEngine
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.glass.engine.GlassSpringKind
import com.circuitlab.app.ui.perf.FrameRateManager

import android.app.Activity
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import android.view.animation.LinearInterpolator
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import java.util.WeakHashMap
import kotlin.math.abs

/**
 * View 侧按压适配层（V23 收编）：按下膨胀（视频 Button「swells
 * under the pointer」，旧版 0.94 收缩已废弃）、松手弹簧过冲回弹。
 * 膨胀倍率与弹簧全部由单一 [GlassEngine] 按 [GlassRole] 派生，
 * 本文件不再散调参。纯 scale 变换，静止零动画零重绘，不消费
 * 触摸事件，点击松手立即触发。移除动画/省电时 120ms 线性。
 * Compose 控件走 components/GlassPress，玻璃栏见 [GlassCapsuleBar]。
 */
fun View.attachLiquidPress(role: GlassRole = GlassRole.BUTTON) {
    val recipe = GlassEngine.recipe(role)
    setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> view.springPressTo(
                recipe.pressScaleX, recipe.pressScaleY
            )
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                view.springPressTo(1f, 1f)
        }
        false
    }
}

/** 给当前界面里所有按钮统一挂上按压反馈。 */
fun Activity.applyLiquidGlassPress() {
    val root = findViewById<ViewGroup>(android.R.id.content) ?: return
    applyToButtons(root)
}

private fun applyToButtons(view: View) {
    if (view is Button) view.attachLiquidPress()
    if (view is ViewGroup) {
        for (i in 0 until view.childCount) applyToButtons(view.getChildAt(i))
    }
}

/** 单个 View 的按压弹簧状态（横纵独立速度，非等比形变）。 */
private class PressSpringState {
    var targetX = 1f
    var targetY = 1f
    var velocityX = 0f
    var velocityY = 0f
    var running = false
    var lastFrameNanos = 0L
    val out = FloatArray(2)
}

/**
 * 按压弹簧状态表：WeakHashMap 避免 View 泄漏；只在主线程触摸/
 * 帧回调里访问。同一 View 的 attachLiquidPress 与 applyPressFeedback
 * 共用同一弹簧，后挂的触摸监听覆盖先挂的（与原行为一致）。
 */
private val pressSprings = WeakHashMap<View, PressSpringState>()

/**
 * 把 View 的 scaleX/scaleY 以液态弹簧趋向目标（按下 >1 膨胀、
 * 松手 1.0 过冲回弹）。帧循环只在弹簧未落定时运行，落定即停，
 * 静止零重绘；View detach 时停循环并复位，避免残留缩放。
 */
fun View.springPressTo(targetX: Float, targetY: Float = targetX) {
    animate().cancel()
    val state = pressSprings.getOrPut(this) { PressSpringState() }
    state.targetX = targetX
    state.targetY = targetY
    if (reducedMotionEnabled() || powerSaveEnabled()) {
        // 移除动画/省电：120ms 线性等比过渡，无弹簧形变
        state.running = false
        state.velocityX = 0f
        state.velocityY = 0f
        animate().scaleX(targetX).scaleY(targetY)
            .setDuration(120L).setInterpolator(LinearInterpolator()).start()
        return
    }
    if (state.running) return
    state.running = true
    state.lastFrameNanos = 0L
    Choreographer.getInstance().postFrameCallback { frameNanos ->
        stepPressSpring(this, state, frameNanos)
    }
}

private fun stepPressSpring(view: View, state: PressSpringState, frameNanos: Long) {
    if (!state.running) return
    // 自由帧率帧门：没到目标间隔跳过，弹簧按真实 dt 推进
    if (!FrameRateManager.tryAcquireFrame(state, frameNanos)) {
        Choreographer.getInstance().postFrameCallback { nextNanos ->
            stepPressSpring(view, state, nextNanos)
        }
        return
    }
    if (!view.isAttachedToWindow) {
        state.running = false
        state.velocityX = 0f
        state.velocityY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        return
    }
    val dtSec = if (state.lastFrameNanos == 0L) {
        1f / 60f
    } else {
        ((frameNanos - state.lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
    }
    state.lastFrameNanos = frameNanos
    val settings = AppSettings.current
    val pressing = state.targetX > 1f || state.targetY > 1f
    val specX = GlassEngine.spring(
        if (pressing) GlassSpringKind.PRESS_IN else GlassSpringKind.PRESS_OUT,
        settings
    )
    val specY = GlassEngine.springY(
        if (pressing) GlassSpringKind.PRESS_IN else GlassSpringKind.PRESS_OUT,
        settings
    )
    LiquidGlassMath.springStep(
        view.scaleX, state.velocityX, state.targetX,
        specX.stiffness, specX.dampingRatio,
        dtSec, state.out
    )
    view.scaleX = state.out[0]
    state.velocityX = state.out[1]
    LiquidGlassMath.springStep(
        view.scaleY, state.velocityY, state.targetY,
        specY.stiffness, specY.dampingRatio,
        dtSec, state.out
    )
    view.scaleY = state.out[0]
    state.velocityY = state.out[1]
    val settled = abs(view.scaleX - state.targetX) < 0.001f &&
        abs(view.scaleY - state.targetY) < 0.001f &&
        abs(state.velocityX) < 0.01f && abs(state.velocityY) < 0.01f
    if (settled) {
        state.running = false
        state.velocityX = 0f
        state.velocityY = 0f
        view.scaleX = state.targetX
        view.scaleY = state.targetY
        return
    }
    Choreographer.getInstance().postFrameCallback { nextNanos ->
        stepPressSpring(view, state, nextNanos)
    }
}

/** 省电模式判定（120ms 线性无形变用）。 */
private fun View.powerSaveEnabled(): Boolean = runCatching {
    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
        ?.isPowerSaveMode == true
}.getOrDefault(false)

/** 系统移除动画（动画时长缩放为 0）时走 120ms 线性。 */
private fun View.reducedMotionEnabled(): Boolean = runCatching {
    Settings.Global.getFloat(
        context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)
