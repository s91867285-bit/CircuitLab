package com.circuitlab.app.ui.glass.components

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.circuitlab.app.ui.glass.engine.GlassEngine
import com.circuitlab.app.ui.glass.engine.GlassMaterial
import com.circuitlab.app.ui.glass.engine.GlassMorphMath
import com.circuitlab.app.ui.glass.engine.GlassRole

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
 * 即时重组所有玻璃控件；省电/移除动画在组合时判定一次。
 */
@Composable
fun rememberGlassMaterial(): GlassMaterial {
    val settings by AppSettings.settings.collectAsState()
    val context = LocalContext.current
    val environment = remember(context) {
        val powerSave = runCatching {
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                ?.isPowerSaveMode == true
        }.getOrDefault(false)
        val reduced = runCatching {
            AndroidSettings.Global.getFloat(
                context.contentResolver,
                AndroidSettings.Global.ANIMATOR_DURATION_SCALE, 1f
            ) == 0f
        }.getOrDefault(false)
        powerSave to reduced
    }
    return remember(settings, environment) {
        GlassEngine.material(
            settings = settings,
            sdkInt = Build.VERSION.SDK_INT,
            powerSave = environment.first,
            reducedMotion = environment.second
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
        val alpha = if (material.flat) 0.97f else recipe.surfaceAlpha
        if (tint == null) {
            Brush.verticalGradient(
                listOf(
                    GlassPalette.InkTop.copy(alpha = alpha),
                    GlassPalette.InkMid.copy(alpha = alpha),
                    GlassPalette.InkBottom.copy(alpha = alpha)
                )
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    lerp(tint, Color.White, 0.22f).copy(alpha = alpha),
                    tint.copy(alpha = alpha),
                    lerp(tint, Color.Black, 0.18f).copy(alpha = alpha)
                )
            )
        }
    }
    return this.drawBehind {
        val corner = CornerRadius(
            minOf(cornerRadiusDp.dp.toPx(), size.minDimension / 2f)
        )
        val press = pressFraction()
        val bendGain = GlassMorphMath.pressBendGain(press)
        val strength = material.simulationStrength
        val rimAlpha = (material.rimStrength * recipe.rimStrengthScale * strength)
            .coerceIn(0f, 1.6f)
        // 基面
        drawRoundRect(brush = baseBrush, cornerRadius = corner)
        if (!material.flat) {
            // 顶部 35% 极柔反光（按压弯曲时增强并下探）
            val sheenH = size.height * (0.35f + 0.12f * GlassMorphMath.clamp01(press))
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = (0.10f * rimAlpha * bendGain).coerceIn(0f, 0.30f)),
                        Color.Transparent
                    ),
                    startY = 0f, endY = sheenH
                ),
                size = Size(size.width, sheenH),
                cornerRadius = corner
            )
            // 底内阴影：托住玻璃厚度
            val shadowH = size.height * 0.32f
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.20f * strength)),
                    startY = size.height - shadowH, endY = size.height
                ),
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
        // 角度渐变高光边：左上亮、两侧弱、右下次亮（与 shader 同配方）
        val rimWidth = recipe.rimWidthDp.dp.toPx()
        drawRoundRect(
            brush = Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = (0.70f * rimAlpha * bendGain).coerceIn(0f, 1f)),
                    Color.White.copy(alpha = (0.08f * rimAlpha).coerceIn(0f, 1f)),
                    Color.White.copy(alpha = (0.35f * rimAlpha).coerceIn(0f, 1f))
                ),
                start = Offset(0f, 0f),
                end = Offset(size.width, size.height)
            ),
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
