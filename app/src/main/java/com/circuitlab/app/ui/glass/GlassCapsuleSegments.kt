package com.circuitlab.app.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ui.perf.FrameRateManager

/**
 * Compose 玻璃连体胶囊 + 弹性按键段（轻量兜底组件）。
 *
 * V10 任务B：实验室顶栏五键 / 右下两键 / 退出键已全部改走
 * GlassWidgets.GlassIconCapsule（与底部栏共用 GlassCapsuleBar
 * 真透镜：跟手滑动、静止 90% 拖动扩大、松手缩回），不再用本
 * 组件——袁总实机反馈本组件「只有背景、滑块没有、点击动效
 * 没有」属实：它只有渐变背景+高光边与 0.92 压缩，没有透镜。
 * 本文件保留作无需透镜场景的轻量玻璃段，勿再拿它冒充实验室
 * 玻璃键。
 *
 * 材质与 [GlassCapsuleBar] 的兜底档（drawFallbackGlass/drawCanvasRim）
 * 同配方：88% 墨蓝纵向渐变底（#2E3D57→#141E30）、对角高光边
 * （左上白 70%→两侧 8%→右下 35%，1.2dp × glassRimStrength）、
 * 顶部 35% 极柔反光、底部内阴影。Compose 内无法采样同树背景做
 * 真折射（GlassWidgets 已说明回绘祖先会递归），故此处是染色玻璃
 * 模拟、非真折射；顶栏底为纯色、右下压画布，半透明渐变 + 高光边
 * 即玻璃感。玻璃关闭档（glassMode=3）提高不透明度、去反光，
 * 与胶囊栏兜底语义一致；参数订阅 [AppSettings.settings] 实时生效。
 *
 * 弹性点击：按下即弹簧压缩到 0.92 并提亮段内高光，松手弹簧回弹
 * 微过冲（刚度读 glassSpringStiffness，阻尼读 glassSpringDamping
 * 并钳到 ≤0.80 保证过冲，与 LiquidGlass 按压弹簧同源）；动画过
 * [FrameRateManager] 帧门。触发时机不延迟：clickable 松手立即执行
 * 原功能，动画只跟随按压状态、不阻塞触发；缩放走 graphicsLayer
 * 不改布局，触控区恒 44dp、邻键不被挤动。静止零动画。
 */

/** 按下压缩目标（袁总指定约 0.92）。 */
private const val PRESSED_SCALE = 0.92f

private val CapsuleShape = RoundedCornerShape(999.dp)

/**
 * 按压弹性缩放状态：pressed 变化即弹簧趋向 0.92 / 1.0，中途反向
 * Animatable 继承当前值与速度不跳变。返回 Animatable 本身，
 * 调用方在 graphicsLayer/drawBehind 里读 value（绘制期失效，
 * 不触发重组）。
 */
@Composable
private fun rememberElasticPressScale(pressed: Boolean, enabled: Boolean): Animatable<Float, *> {
    val settings by AppSettings.settings.collectAsState()
    val scale = remember { Animatable(1f) }
    LaunchedEffect(pressed, enabled) {
        FrameRateManager.gated {
            scale.animateTo(
                if (pressed && enabled) PRESSED_SCALE else 1f,
                spring(
                    dampingRatio = settings.glassSpringDamping.coerceIn(0.55f, 0.80f),
                    stiffness = settings.glassSpringStiffness
                )
            )
        }
    }
    return scale
}

/** 由缩放反推按压程度 0..1（过冲 >1 时为 0），驱动高光提亮。 */
private fun pressFraction(scale: Float): Float =
    ((1f - scale) / (1f - PRESSED_SCALE)).coerceIn(0f, 1f)

/** 玻璃胶囊表面：渐变底 + 对角高光边（配方见文件头）。 */
private fun Modifier.glassCapsuleSurface(settings: Settings): Modifier {
    val flat = settings.glassMode == 3
    val baseAlpha = if (flat) 0.97f else 0.88f
    val rim = settings.glassRimStrength.coerceIn(0f, 2f)
    return this
        .shadow(10.dp, CapsuleShape, clip = false)
        .clip(CapsuleShape)
        .background(
            Brush.verticalGradient(
                listOf(
                    Color(0xFF2E3D57).copy(alpha = baseAlpha),
                    Color(0xFF141E30).copy(alpha = baseAlpha)
                )
            )
        )
        .border(
            1.2.dp,
            Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = (0.70f * rim).coerceIn(0f, 1f)),
                    Color.White.copy(alpha = (0.08f * rim).coerceIn(0f, 1f)),
                    Color.White.copy(alpha = (0.35f * rim).coerceIn(0f, 1f))
                )
            ),
            CapsuleShape
        )
}

/** 顶部反光 + 底内阴影叠层；[press] 非空时按下整面提亮。 */
@Composable
private fun BoxScope.GlassSheen(settings: Settings, press: Animatable<Float, *>? = null) {
    if (settings.glassMode == 3 && press == null) return
    val rim = settings.glassRimStrength.coerceIn(0f, 2f)
    Box(
        Modifier.matchParentSize().drawBehind {
            if (settings.glassMode != 3) {
                // 顶部 35% 极柔反光（白 10%→0，×高光边强度）
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = (0.10f * rim).coerceIn(0f, 1f)),
                            Color.Transparent
                        ),
                        startY = 0f,
                        endY = size.height * 0.35f
                    ),
                    size = Size(size.width, size.height * 0.35f)
                )
                // 底部 30% 内阴影渐暗
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.18f)),
                        startY = size.height * 0.7f,
                        endY = size.height
                    ),
                    topLeft = Offset(0f, size.height * 0.7f),
                    size = Size(size.width, size.height * 0.3f)
                )
            }
            // 按下高光变化：整面叠白随压缩程度提亮
            val fraction = press?.let { pressFraction(it.value) } ?: 0f
            if (fraction > 0f) {
                drawRect(Color.White.copy(alpha = 0.12f * fraction))
            }
        }
    )
}

/**
 * 玻璃连体胶囊容器：内含 [GlassCapsuleSegment] 段行（3dp 内边距，
 * 段 44dp → 胶囊高 50dp）。段数增减（如警示段出现）由段自身的
 * AnimatedVisibility 弹簧扩缩，胶囊宽度随布局弹性跟随。
 */
@Composable
fun GlassCapsule(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    val settings by AppSettings.settings.collectAsState()
    Box(modifier.glassCapsuleSurface(settings)) {
        GlassSheen(settings)
        Row(
            Modifier.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

/**
 * 胶囊内一段按键：44×44dp 触控，弹性压缩 + 段内高光（见文件头）。
 * [active] 为打开/开启态（段底 [activeColor] 20% + 描边 85%，
 * 与旧 AI 打开态同值）；禁用态不响应按压、由调用方弱化图标色，
 * 仍留在玻璃胶囊内。[showDivider] 在段左缘画发丝分隔线
 * （首段传 false）。[content] 居中铺满段，可叠角标（BoxScope）。
 */
@Composable
fun GlassCapsuleSegment(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    activeColor: Color = Color.White,
    showDivider: Boolean = false,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = rememberElasticPressScale(pressed, enabled)
    var boxModifier = modifier.size(44.dp)
    if (contentDescription != null) {
        boxModifier = boxModifier.semantics { this.contentDescription = contentDescription }
    }
    Box(
        boxModifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = Role.Button
        ) { runCatching { onClick() } }
    ) {
        if (showDivider) {
            Box(
                Modifier.align(Alignment.CenterStart)
                    .width(1.dp).height(22.dp)
                    .background(Color.White.copy(alpha = 0.09f))
            )
        }
        // 段内高光 + 内容一起弹性缩放；布局/触控区不变
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    val s = scale.value
                    scaleX = s
                    scaleY = s
                }
                .drawBehind {
                    val fraction = pressFraction(scale.value)
                    val inset = 2.dp.toPx()
                    val corner = CornerRadius(size.minDimension / 2f - inset)
                    val fillAlpha = (if (active) 0.20f else 0f) + 0.24f * fraction
                    if (fillAlpha > 0f) {
                        drawRoundRect(
                            color = (if (active) activeColor else Color.White)
                                .copy(alpha = fillAlpha.coerceIn(0f, 1f)),
                            topLeft = Offset(inset, inset),
                            size = Size(size.width - inset * 2, size.height - inset * 2),
                            cornerRadius = corner
                        )
                    }
                    val borderColor = when {
                        active -> activeColor.copy(alpha = 0.85f)
                        fraction > 0f -> Color.White.copy(alpha = 0.28f * fraction)
                        else -> null
                    }
                    if (fraction > 0f) {
                        // 按压透镜式反光：上半部柔光随压缩程度提亮
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.22f * fraction),
                                    Color.Transparent
                                ),
                                startY = inset,
                                endY = size.height / 2f
                            ),
                            topLeft = Offset(inset, inset),
                            size = Size(
                                size.width - inset * 2,
                                size.height / 2f - inset
                            ),
                            cornerRadius = corner
                        )
                    }
                    if (borderColor != null) {
                        drawRoundRect(
                            color = borderColor,
                            topLeft = Offset(inset, inset),
                            size = Size(size.width - inset * 2, size.height - inset * 2),
                            cornerRadius = corner,
                            style = Stroke(1.dp.toPx())
                        )
                    }
                },
            contentAlignment = Alignment.Center,
            content = content
        )
    }
}

/**
 * 独立玻璃胶囊键（退出键）：整颗胶囊弹性压缩 + 高光提亮，
 * 高度与连体胶囊一致（50dp，触控 ≥44dp），宽度随内容。
 */
@Composable
fun GlassCapsulePillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    content: @Composable RowScope.() -> Unit
) {
    val settings by AppSettings.settings.collectAsState()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = rememberElasticPressScale(pressed, enabled = true)
    var boxModifier = modifier
        .heightIn(min = 50.dp)
        .graphicsLayer {
            val s = scale.value
            scaleX = s
            scaleY = s
        }
        .glassCapsuleSurface(settings)
    if (contentDescription != null) {
        boxModifier = boxModifier.semantics { this.contentDescription = contentDescription }
    }
    Box(
        boxModifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button
        ) { runCatching { onClick() } }
    ) {
        GlassSheen(settings, press = scale)
        Row(
            Modifier.height(50.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}
