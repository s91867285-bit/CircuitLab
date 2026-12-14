package com.circuitlab.app.ui.glass.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.GlassEnvironment
import com.circuitlab.app.ui.glass.engine.GlassEngine
import com.circuitlab.app.ui.glass.engine.GlassMorphMath
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.glass.engine.GlassSpringKind
import com.circuitlab.app.ui.perf.FrameRateManager

/**
 * V23 液态按压（引擎统一）：按下膨胀（视频 Button「swells under
 * the pointer」）、松手低阻尼弹簧回弹微过冲；膨胀幅度与弹簧
 * 全部由 [GlassEngine] 按角色派生，调用处只声明角色。
 * 只动 graphicsLayer 缩放，不改布局、不挡触摸、不延迟点击
 * （clickable 松手立即触发，动画只跟随按压状态）。
 */

/**
 * 引擎弹簧的 Compose 桥接（全仓唯一转换处）：调用处只声明
 * [GlassSpringKind]，禁止再散写
 * `GlassEngine.spring(...).let { spring(dampingRatio=..., stiffness=...) }`
 * 样板或硬编码 stiffness/dampingRatio 数值。泛型覆盖 Float/
 * IntOffset/IntSize 等 AnimatedVisibility 位移与淡入规格。
 * 读 [AppSettings.current]（与旧散写一致：动画启动时取最新设置）。
 */
fun <T> glassSpring(kind: GlassSpringKind): SpringSpec<T> {
    // 关闭/省电/移除动画：临界阻尼无过冲（全应用同一判定，
    // 菜单长出/弹窗升起/开关穿越/页面转场一并降级）。
    val spec = GlassEngine.spring(
        kind, AppSettings.current,
        degraded = GlassEnvironment.motionDegraded()
    )
    return spring(dampingRatio = spec.dampingRatio, stiffness = spec.stiffness)
}

/**
 * 过帧门的 animateFloatAsState 等价物（性能第四轮）：
 * animateFloatAsState 无法注入帧时钟，用户把目标帧率调低后
 * 按压/开关/芯片等小动画仍按屏幕满帧跑。改 Animatable +
 * [FrameRateManager.gated] 后与抽屉/转场同过一道帧门，
 * 弹簧按真实时间推进、总时长与落点不变，静止零帧回调。
 * 规格对象每重组新建，故以规格参数为键：参数不变不重启
 * 动画（与 animateFloatAsState 的规格等值判定同义）；
 * 目标/规格变化时 animateTo 继承当前值与速度不跳变。
 * 调用方应在 graphicsLayer/draw/layout 阶段读返回值，
 * 逐帧不重组（个别需按进度切换图标/文案处除外）。
 */
@Composable
fun rememberGatedFloatAsState(
    targetValue: Float,
    animationSpec: AnimationSpec<Float>
): State<Float> {
    val animatable = remember { Animatable(targetValue) }
    val specKey = when (animationSpec) {
        is SpringSpec<*> -> "spring:${animationSpec.stiffness}:" +
            "${animationSpec.dampingRatio}:${animationSpec.visibilityThreshold}"
        is TweenSpec<*> -> "tween:${animationSpec.durationMillis}:" +
            "${animationSpec.easing.hashCode()}"
        else -> "spec:${animationSpec.hashCode()}"
    }
    LaunchedEffect(targetValue, specKey) {
        if (animatable.value != targetValue) {
            FrameRateManager.gated {
                animatable.animateTo(targetValue, animationSpec)
            }
        }
    }
    // Animatable 非 State（asState 在当前 BOM 不可用），派生包装
    return remember { derivedStateOf { animatable.value } }
}

/** disabled 点按的目标按压进度：半幅膨胀，与可用态按满区分。 */
private const val DISABLED_PRESS_FRACTION = 0.45f

/**
 * 按压进度状态（0 静止..1 按满，弹簧可过冲 >1）：供表面折射
 * 弯曲增益与缩放共用同一进度。按下/松手分别走引擎
 * PRESS_IN / PRESS_OUT 弹簧；省电/移除动画降级 120ms 线性。
 * [disabledTouchPressed] 为 disabled 态被动触摸观察结果（见
 * [liquidDisabledTouch]）：clickable/toggleable 在 enabled=false
 * 时不发 PressInteraction、进度恒 0、点按静默，故 disabled 时
 * 改由触摸观察驱动半幅膨胀，松手同弹簧回弹；可用态仍只认
 * interactionSource，观察结果不参与、不叠加。
 */
@Composable
fun rememberGlassPressFraction(
    interactionSource: InteractionSource,
    role: GlassRole = GlassRole.BUTTON,
    disabledTouchPressed: State<Boolean>? = null
): State<Float> {
    val pressed by interactionSource.collectIsPressedAsState()
    val disabledPressed = disabledTouchPressed?.value == true
    val target = when {
        pressed -> 1f
        disabledPressed -> DISABLED_PRESS_FRACTION
        else -> 0f
    }
    val degraded = rememberGlassMotionDegraded()
    val settings = AppSettings.current
    val spec = remember(target > 0f, settings.glassSpringStiffness, settings.glassSpringDamping, degraded) {
        GlassEngine.spring(
            if (target > 0f) GlassSpringKind.PRESS_IN else GlassSpringKind.PRESS_OUT,
            settings, degraded = degraded
        )
    }
    return rememberGatedFloatAsState(
        targetValue = target,
        animationSpec = if (degraded) {
            tween(durationMillis = 120)
        } else {
            spring(dampingRatio = spec.dampingRatio, stiffness = spec.stiffness)
        }
    )
}

/** 按角色膨胀倍率把按压进度映射为 graphicsLayer 非等比缩放。 */
@Composable
fun Modifier.glassPressScale(
    fraction: State<Float>,
    role: GlassRole = GlassRole.BUTTON
): Modifier {
    val recipe = remember(role) { GlassEngine.recipe(role) }
    val degraded = rememberGlassMotionDegraded()
    return this.graphicsLayer {
        if (degraded) {
            // 关闭/省电/移除动画：不膨胀变形（反馈靠表面高亮/语义色）
            scaleX = 1f; scaleY = 1f
        } else {
            val p = fraction.value
            scaleX = GlassMorphMath.swellScale(p, recipe.pressScaleX)
            scaleY = GlassMorphMath.swellScale(p, recipe.pressScaleY)
        }
    }
}

/**
 * disabled 态被动触摸观察：只在 Final pass 看按下/抬起，绝不
 * 消费事件、不触发动作，clickable/toggleable 的 enabled=false
 * 语义（disabled 状态可感知、onClick 不执行）原样保留。
 * 已被祖先消费的触摸（滚动接管、父行 clickable 触发）不算
 * 本控件按压，防滚动/父行点按时 disabled 子件跟着膨胀；
 * 手指滑出控件范围同样收回反馈。可用态恒写 false。
 */
@Composable
fun Modifier.liquidDisabledTouch(
    enabled: Boolean,
    touchPressed: MutableState<Boolean>
): Modifier {
    val enabledState = rememberUpdatedState(enabled)
    return this.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                touchPressed.value = !enabledState.value &&
                    event.changes.any { change ->
                        change.pressed && !change.isConsumed &&
                            change.position.x >= 0f &&
                            change.position.x <= size.width &&
                            change.position.y >= 0f &&
                            change.position.y <= size.height
                    }
            }
        }
    }
}

/**
 * 便捷版：自带按压进度，只做膨胀缩放（表面弯曲另用状态版）。
 * [enabled]=false 时点按走半幅膨胀反馈（见 [liquidDisabledTouch]），
 * 动作仍由调用方 clickable/toggleable 的 enabled 拦截。
 */
@Composable
fun Modifier.liquidPress(
    interactionSource: InteractionSource,
    role: GlassRole = GlassRole.BUTTON,
    enabled: Boolean = true
): Modifier {
    val disabledTouch = remember { mutableStateOf(false) }
    val fraction = rememberGlassPressFraction(
        interactionSource, role, disabledTouch
    )
    return this.glassPressScale(fraction, role)
        .liquidDisabledTouch(enabled, disabledTouch)
}

/**
 * 被动触摸版：给内部自己处理触摸的控件（GlassCapsuleBar
 * AndroidView，如实验室退出键/顶栏五键/右下两键）用。只观察
 * Initial pass 的按下/抬起/取消，绝不消费事件，透镜跟随与松手
 * 立即触发原样；整颗胶囊按下膨胀（单段透镜被钳在胶囊内、
 * 自身形变看不见，靠整颗膨胀给反馈），松手弹簧回弹。
 */
@Composable
fun Modifier.liquidTouchPress(
    role: GlassRole = GlassRole.CAPSULE_BAR
): Modifier {
    var pressed by remember { mutableStateOf(false) }
    val degraded = rememberGlassMotionDegraded()
    val settings = AppSettings.current
    val spec = remember(pressed, settings.glassSpringStiffness, settings.glassSpringDamping, degraded) {
        GlassEngine.spring(
            if (pressed) GlassSpringKind.PRESS_IN else GlassSpringKind.PRESS_OUT,
            settings, degraded = degraded
        )
    }
    val fraction by rememberGatedFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = if (degraded) {
            tween(durationMillis = 120)
        } else {
            spring(dampingRatio = spec.dampingRatio, stiffness = spec.stiffness)
        }
    )
    val recipe = remember(role) { GlassEngine.recipe(role) }
    return this
        .graphicsLayer {
            if (degraded) {
                scaleX = 1f; scaleY = 1f
            } else {
                scaleX = GlassMorphMath.swellScale(fraction, recipe.pressScaleX)
                scaleY = GlassMorphMath.swellScale(fraction, recipe.pressScaleY)
            }
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    pressed = event.changes.any { it.pressed }
                }
            }
        }
}

/**
 * 液态可点行/卡/芯片的统一入口（补齐裸 clickable 的唯一写法）：
 * 按下按 [role] 配方膨胀、松手弹簧回弹且立即触发（动画不阻塞
 * 点击）。enabled=false 时半幅膨胀反馈、不触发动作。须放在
 * clip/background/glassSurface 之前，整面一起
 * 膨胀；padding 放在其后则触控区含内边距（与旧 clickable 语义
 * 一致）。遮罩关闭/吞点击类不可见点击不要用本入口（无形膨胀
 * 只会误导），保持 indication=null 的裸 clickable 并注明。
 */
@Composable
fun Modifier.liquidClickable(
    role: GlassRole = GlassRole.CHIP,
    enabled: Boolean = true,
    semanticsRole: Role = Role.Button,
    onClick: () -> Unit
): Modifier {
    val pressSource = remember { MutableInteractionSource() }
    return this
        .liquidPress(pressSource, role, enabled = enabled)
        .clickable(
            interactionSource = pressSource, indication = null,
            enabled = enabled, role = semanticsRole
        ) { runCatching { onClick() } }
}
