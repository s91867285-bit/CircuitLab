package com.circuitlab.app.ui.glass.components

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.GlassEnvironment
import com.circuitlab.app.ui.glass.engine.GlassEngine
import com.circuitlab.app.ui.glass.engine.GlassMaterial
import com.circuitlab.app.ui.glass.engine.GlassMorphMath
import com.circuitlab.app.ui.glass.engine.GlassRole
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * V23 玻璃组件层 · 表面：所有 Compose 玻璃控件共用同一表面绘制，
 * 参数全部来自 [GlassEngine]（角色配方 + 设置材质），控件不再自写
 * 渐变/描边/高光数值。
 *
 * 诚实区分：Compose 控件无法采样同树背景（回绘祖先会递归），
 * 这里是引擎统一参数的模拟折射——边缘弯曲高光（角度渐变 rim）、
 * 色散边（红/蓝微偏移描边）、内柔光、顶部反光、底内阴影，
 * 按压时 rim 与反光随 [GlassMorphMath.pressBendGain] 增强，
 * 模拟视频里「膨胀时身后页面被弯折」。真折射采样只在
 * GlassCapsuleBar 家族（backdropCapture）与 GlassDialog 窗口
 * blurBehind 处发生，见 GlassEngine 文件头。
 */

/** 深夜词典玻璃基色（与 Tokens/胶囊程序化渐变同源）。 */
object GlassPalette {
    val InkTop = Color(0xFF2E3D57)
    val InkMid = Color(0xFF1B2742)
    val InkBottom = Color(0xFF10182B)
    val InkDeep = Color(0xFF0B1020)
}

/**
 * 订阅设置并派生当前材质：玻璃参数滑动、改主题色、档位切换
 * 即时重组所有玻璃控件；省电/移除动画/shader 失败/自动降档
 * 走 [GlassEnvironment] 共享状态，与胶囊/滑杆/弹窗同档。
 */
@Composable
fun rememberGlassMaterial(): GlassMaterial {
    // 只订玻璃子集流：改主题色/帧率/口令等无关字段不重组
    // 全屏玻璃控件（此前订整份 Settings，任一字段变化全重组）。
    val glass by AppSettings.glassSettings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // 共享环境状态：shader 失败/自动降档全应用同档；省电广播与
    // 动画时长变化实时回写，运行中切换省电/移除动画立即生效
    // （旧版组合时读一次，切换后胶囊与组件档位不一致）。
    val environment by GlassEnvironment.state.collectAsStateWithLifecycle()
    DisposableEffect(context) {
        val release = GlassEnvironment.watch(context)
        onDispose { release() }
    }
    return remember(glass, environment) {
        GlassEngine.material(
            glass = glass,
            sdkInt = Build.VERSION.SDK_INT,
            powerSave = environment.powerSave,
            shaderFailed = environment.shaderFailed,
            autoDowngraded = environment.autoDowngraded,
            reducedMotion = environment.reducedMotion
        )
    }
}

/**
 * 玻璃表面修饰符：[tint] 为语义/容器色（主题色、危险红、通电
 * 青绿等），非空时表面以该色为基调做玻璃渐变，语义不被主题
 * 覆盖；为空时深墨蓝玻璃。形状圆角由 [cornerRadiusDp] 给
 * （胶囊传大值），内容裁切由调用方 clip 同一形状。
 * [pressFraction] 在绘制期读取（0 静止..1 按满，可过冲），
 * 驱动折射弯曲增益，不触发重组。
 */
@Composable
fun Modifier.glassSurface(
    role: GlassRole,
    cornerRadiusDp: Float,
    tint: Color? = null,
    pressFraction: () -> Float = { 0f }
): Modifier {
    val material = rememberGlassMaterial()
    val recipe = remember(role) { GlassEngine.recipe(role) }
    val baseBrush = remember(material, recipe, tint) {
        if (material.flat) {
            // 纯色档：tint 按其 alpha 混入墨蓝（alpha=1 的填充钮/
            // 徽标保持实色；卡片 0.14 只作点缀，不整片染主题色）
            val solid = if (tint == null) GlassPalette.InkMid
                else lerp(GlassPalette.InkMid, tint, tint.alpha)
            Brush.verticalGradient(listOf(solid, solid))
        } else if (tint == null) {
            val alpha = recipe.surfaceAlpha
            Brush.verticalGradient(
                listOf(
                    GlassPalette.InkTop.copy(alpha = alpha),
                    GlassPalette.InkMid.copy(alpha = alpha),
                    GlassPalette.InkBottom.copy(alpha = alpha)
                )
            )
        } else {
            // tint.alpha 是混合比而非被 surfaceAlpha 覆盖：旧版
            // 卡片传 accent 0.35 却整片主题黄、图标副标题看不见。
            // 现按 alpha 混入墨蓝渐变，alpha=1 的语义填充不变。
            val alpha = recipe.surfaceAlpha
            val mix = tint.alpha.coerceIn(0f, 1f)
            Brush.verticalGradient(
                listOf(
                    lerp(GlassPalette.InkTop, lerp(tint, Color.White, 0.22f), mix)
                        .copy(alpha = alpha),
                    lerp(GlassPalette.InkMid, tint, mix).copy(alpha = alpha),
                    lerp(GlassPalette.InkBottom, lerp(tint, Color.Black, 0.18f), mix)
                        .copy(alpha = alpha)
                )
            )
        }
    }
    // 反光/底影/高光边笔刷缓存：参数不变的静止重绘（滚动等）
    // 不再每帧新建 Brush+颜色列表；按压动画期参数逐帧变则
    // 自然 miss 重建，与旧行为一致、数值不变。
    val brushCache = remember { GlassSurfaceBrushCache() }
    return this.drawBehind {
        val corner = CornerRadius(
            minOf(cornerRadiusDp.dp.toPx(), size.minDimension / 2f)
        )
        val press = pressFraction()
        val bendGain = if (material.reducedMotion) 1f
            else GlassMorphMath.pressBendGain(press)
        val strength = material.simulationStrength
        val rimAlpha = (material.rimStrength * recipe.rimStrengthScale * strength)
            .coerceIn(0f, 1.6f)
        // 基面
        drawRoundRect(brush = baseBrush, cornerRadius = corner)
        if (material.reducedMotion && press > 0.01f) {
            // 降级按压反馈：不膨胀/不弯曲，只叠一层均匀微亮
            drawRoundRect(
                color = Color.White.copy(
                    alpha = 0.10f * GlassMorphMath.clamp01(press)
                ),
                cornerRadius = corner
            )
        }
        if (!material.flat) {
            // 顶部 35% 极柔反光（按压弯曲时增强并下探）
            val sheenH = size.height * (0.35f + 0.12f * GlassMorphMath.clamp01(press))
            drawRoundRect(
                brush = brushCache.sheen(
                    sheenH, (0.10f * rimAlpha * bendGain).coerceIn(0f, 0.30f)
                ),
                size = Size(size.width, sheenH),
                cornerRadius = corner
            )
            // 底内阴影：托住玻璃厚度
            val shadowH = size.height * 0.32f
            drawRoundRect(
                brush = brushCache.shadow(size.height, shadowH, 0.20f * strength),
                topLeft = Offset(0f, size.height - shadowH),
                size = Size(size.width, shadowH),
                cornerRadius = corner
            )
            // 内柔光：贴边宽描边低 alpha（折射边缘带模拟）
            val glowInset = 1.8.dp.toPx()
            drawRoundRect(
                color = Color.White.copy(
                    alpha = (0.10f * rimAlpha * bendGain).coerceIn(0f, 0.28f)
                ),
                topLeft = Offset(glowInset, glowInset),
                size = Size(
                    (size.width - glowInset * 2).coerceAtLeast(0f),
                    (size.height - glowInset * 2).coerceAtLeast(0f)
                ),
                cornerRadius = CornerRadius(
                    (corner.x - glowInset).coerceAtLeast(0f)
                ),
                style = Stroke(width = 3.dp.toPx())
            )
            // 色散边：红外蓝内微偏移描边（约 1px 上限，不彩虹）
            val dispersionPx = (material.dispersionDp * recipe.dispersionScale)
                .coerceIn(0f, 0.8f).dp.toPx() * strength
            if (dispersionPx > 0.2f) {
                val dispAlpha = (0.16f * rimAlpha).coerceIn(0f, 0.30f)
                drawRoundRect(
                    color = Color(0xFFFF6B6B).copy(alpha = dispAlpha),
                    topLeft = Offset(-dispersionPx, -dispersionPx),
                    size = size,
                    cornerRadius = corner,
                    style = Stroke(width = 1.dp.toPx())
                )
                drawRoundRect(
                    color = Color(0xFF6BB8FF).copy(alpha = dispAlpha),
                    topLeft = Offset(dispersionPx, dispersionPx),
                    size = size,
                    cornerRadius = corner,
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }
        if (material.flat) {
            // 纯色档只留均匀发丝描边（可辨边界），无渐变高光边
            val hairline = 1.dp.toPx()
            drawRoundRect(
                color = Color.White.copy(alpha = 0.14f),
                topLeft = Offset(hairline / 2f, hairline / 2f),
                size = Size(
                    (size.width - hairline).coerceAtLeast(0f),
                    (size.height - hairline).coerceAtLeast(0f)
                ),
                cornerRadius = CornerRadius(
                    (corner.x - hairline / 2f).coerceAtLeast(0f)
                ),
                style = Stroke(width = hairline)
            )
            return@drawBehind
        }
        // 角度渐变高光边：左上亮、两侧弱、右下次亮（与 shader 同配方）
        val rimWidth = recipe.rimWidthDp.dp.toPx()
        drawRoundRect(
            brush = brushCache.rim(size.width, size.height, rimAlpha, bendGain),
            topLeft = Offset(rimWidth / 2f, rimWidth / 2f),
            size = Size(
                (size.width - rimWidth).coerceAtLeast(0f),
                (size.height - rimWidth).coerceAtLeast(0f)
            ),
            cornerRadius = CornerRadius((corner.x - rimWidth / 2f).coerceAtLeast(0f)),
            style = Stroke(width = rimWidth)
        )
    }
}

/**
 * 玻璃表面三支渐变笔刷的单槽缓存（每控件一份，绘制期用）：
 * 键为全部数值参数，静止重绘命中零分配；按压动画期参数
 * 逐帧变化则重建，视觉数值与逐帧新建完全一致。
 */
private class GlassSurfaceBrushCache {
    private var sheenKey = Long.MIN_VALUE
    private var sheenBrush: Brush? = null
    private var shadowKey = Long.MIN_VALUE
    private var shadowBrush: Brush? = null
    private var rimKey = Long.MIN_VALUE
    private var rimBrush: Brush? = null

    private fun key(a: Float, b: Float, c: Float = 0f, d: Float = 0f): Long {
        var h = a.toBits().toLong()
        h = h * 31 + b.toBits()
        h = h * 31 + c.toBits()
        h = h * 31 + d.toBits()
        return h
    }

    fun sheen(heightPx: Float, alpha: Float): Brush {
        val k = key(heightPx, alpha)
        if (k != sheenKey || sheenBrush == null) {
            sheenKey = k
            sheenBrush = Brush.verticalGradient(
                listOf(Color.White.copy(alpha = alpha), Color.Transparent),
                startY = 0f, endY = heightPx
            )
        }
        return sheenBrush!!
    }

    fun shadow(totalHeightPx: Float, shadowHeightPx: Float, alpha: Float): Brush {
        val k = key(totalHeightPx, shadowHeightPx, alpha)
        if (k != shadowKey || shadowBrush == null) {
            shadowKey = k
            shadowBrush = Brush.verticalGradient(
                listOf(Color.Transparent, Color.Black.copy(alpha = alpha)),
                startY = totalHeightPx - shadowHeightPx, endY = totalHeightPx
            )
        }
        return shadowBrush!!
    }

    fun rim(widthPx: Float, heightPx: Float, rimAlpha: Float, bendGain: Float): Brush {
        val k = key(widthPx, heightPx, rimAlpha, bendGain)
        if (k != rimKey || rimBrush == null) {
            rimKey = k
            rimBrush = Brush.linearGradient(
                listOf(
                    Color.White.copy(
                        alpha = (0.70f * rimAlpha * bendGain).coerceIn(0f, 1f)
                    ),
                    Color.White.copy(alpha = (0.08f * rimAlpha).coerceIn(0f, 1f)),
                    Color.White.copy(alpha = (0.35f * rimAlpha).coerceIn(0f, 1f))
                ),
                start = Offset(0f, 0f),
                end = Offset(widthPx, heightPx)
            )
        }
        return rimBrush!!
    }
}

/**
 * 只订「是否降级」（关闭档/省电/移除动画）一个布尔：
 * 按压缩放/进度只需要它，此前每个按压控件都订整份材质，
 * 玻璃参数滑动时全屏按压控件跟着重组。布尔 distinct 后
 * 只有真正翻转降级时才重组。
 */
@Composable
fun rememberGlassMotionDegraded(): Boolean {
    val environment by GlassEnvironment.state.collectAsStateWithLifecycle()
    val flat by remember {
        AppSettings.glassSettings
            .map { it.glassMode == 3 }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = AppSettings.current.glassMode == 3
    )
    val context = LocalContext.current
    DisposableEffect(context) {
        val release = GlassEnvironment.watch(context)
        onDispose { release() }
    }
    return flat || environment.motionDegraded
}
