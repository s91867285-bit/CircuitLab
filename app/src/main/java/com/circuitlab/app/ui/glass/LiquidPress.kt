package com.circuitlab.app.ui.glass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * V18 液态玻璃按压形变（对齐 FlClash 视频）：按下时控件像液滴一样
 * 膨胀放大（非等比，横纵幅度可不同），松手以低阻尼弹簧回弹并微过冲
 * 收回；只动 graphicsLayer 缩放，不改布局、不挡触摸、不延迟点击
 * （clickable 仍由调用方同一 [interactionSource] 触发，松手立即反应）。
 * 小按钮默认放大明显（1.12/1.10），大卡片传小幅度（约 1.02）。
 */
@Composable
fun Modifier.liquidPress(
    interactionSource: InteractionSource,
    pressedScaleX: Float = 1.12f,
    pressedScaleY: Float = 1.10f
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scaleX by animateFloatAsState(
        targetValue = if (pressed) pressedScaleX else 1f,
        animationSpec = spring(dampingRatio = 0.52f, stiffness = 520f),
        label = "liquidPressX"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (pressed) pressedScaleY else 1f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 460f),
        label = "liquidPressY"
    )
    return this.graphicsLayer {
        this.scaleX = scaleX
        this.scaleY = scaleY
    }
}

/**
 * V22 被动触摸版液态按压：给内部自己处理触摸的控件（GlassCapsuleBar
 * AndroidView，如实验室退出键/顶栏五键/右下两键）用。只观察
 * Initial pass 的按下/抬起/取消，绝不消费事件，透镜跟随与松手
 * 立即触发原样；整颗胶囊按下膨胀形变（单段退出键透镜被钳在
 * 胶囊内、自身形变看不见，靠整颗膨胀给反馈），松手弹簧回弹。
 */
@Composable
fun Modifier.liquidTouchPress(
    pressedScaleX: Float = 1.07f,
    pressedScaleY: Float = 1.10f
): Modifier {
    var pressed by remember { mutableStateOf(false) }
    val scaleX by animateFloatAsState(
        targetValue = if (pressed) pressedScaleX else 1f,
        animationSpec = spring(dampingRatio = 0.52f, stiffness = 520f),
        label = "liquidTouchPressX"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (pressed) pressedScaleY else 1f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 460f),
        label = "liquidTouchPressY"
    )
    return this
        .graphicsLayer {
            this.scaleX = scaleX
            this.scaleY = scaleY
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
