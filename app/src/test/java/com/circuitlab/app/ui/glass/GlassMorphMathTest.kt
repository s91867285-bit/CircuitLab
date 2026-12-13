package com.circuitlab.app.ui.glass

import com.circuitlab.app.ui.glass.engine.GlassMorphMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V23 液态玻璃形态数学单测：逐控件对应 LiquidGlass v3.4 视频语义
 * （膨胀/液滴融合/透镜旅行/徽标弯曲/滑动确认/宽透镜/玻璃化/
 * 玻璃盖/长出/分层/清除液滴/升起/胶囊展开/倾靠/扫掠/卡片边缘）。
 */
class GlassMorphMathTest {

    @Test
    fun button_swellAndBendGain() {
        assertEquals(1f, GlassMorphMath.swellScale(0f, 1.10f), 0.001f)
        assertEquals(1.10f, GlassMorphMath.swellScale(1f, 1.10f), 0.001f)
        // 弹簧过冲保留果冻外推；回弹 undershoot 不塌陷
        assertTrue(GlassMorphMath.swellScale(1.2f, 1.10f) > 1.10f)
        assertEquals(0.96f, GlassMorphMath.swellScale(-1f, 1.10f), 0.001f)
        assertEquals(1f, GlassMorphMath.pressBendGain(0f), 0.001f)
        assertEquals(1.45f, GlassMorphMath.pressBendGain(1f), 0.001f)
        assertEquals(1.45f, GlassMorphMath.pressBendGain(2f), 0.001f)
    }

    @Test
    fun droplet_neckFuseAndBreak() {
        // 重叠完全融合；间距超 1.2R 颈断开；中间收细
        assertEquals(10f, GlassMorphMath.dropletNeckHalfWidth(-2f, 10f), 0.001f)
        assertEquals(10f, GlassMorphMath.dropletNeckHalfWidth(0f, 10f), 0.001f)
        assertEquals(0f, GlassMorphMath.dropletNeckHalfWidth(12f, 10f), 0.001f)
        assertEquals(0f, GlassMorphMath.dropletNeckHalfWidth(30f, 10f), 0.001f)
        val mid = GlassMorphMath.dropletNeckHalfWidth(6f, 10f)
        assertTrue(mid in 0.1f..9.9f)
        assertEquals(0f, GlassMorphMath.dropletNeckHalfWidth(0f, 0f), 0.001f)
    }

    @Test
    fun actionButton_meltStartEnd() {
        val out = FloatArray(3)
        GlassMorphMath.actionDropletMelt(0f, out)
        assertEquals(1f, out[0], 0.001f) // 液滴原位
        assertEquals(1f, out[1], 0.001f) // 半径完整
        assertEquals(1f, out[2], 0.001f)
        GlassMorphMath.actionDropletMelt(1f, out)
        assertEquals(0f, out[0], 0.001f) // 贴到按钮
        assertEquals(0f, out[1], 0.001f) // 完全熔入
        assertEquals(1f, out[2], 0.001f) // 宽度落定
        GlassMorphMath.actionDropletMelt(0.8f, out)
        assertTrue(out[2] > 1f) // 熔入中按钮先涨
    }

    @Test
    fun tabs_lensTravelStretchAndMagnify() {
        val rest = GlassMorphMath.lensTravelStretch(0f)
        assertEquals(1f, rest[0], 0.001f)
        assertEquals(1f, rest[1], 0.001f)
        val fast = GlassMorphMath.lensTravelStretch(4800f)
        assertEquals(1.22f, fast[0], 0.001f) // 拉伸钳制
        assertTrue(fast[1] < 1f) // 体积守恒收缩
        // 段中心静止放大、段界旅行放大
        assertEquals(
            1.08f, GlassMorphMath.lensTravelMagnify(2f, 1.08f, 1.20f), 0.001f
        )
        assertEquals(
            1.20f, GlassMorphMath.lensTravelMagnify(2.5f, 1.08f, 1.20f), 0.001f
        )
    }

    @Test
    fun badge_charBendEdges() {
        val out = FloatArray(2)
        GlassMorphMath.badgeCharBend(0, 1, out)
        assertEquals(0f, out[0], 0.001f)
        assertEquals(1f, out[1], 0.001f)
        GlassMorphMath.badgeCharBend(2, 5, out) // 中间字平直
        assertEquals(0f, out[0], 0.001f)
        assertEquals(1f, out[1], 0.001f)
        GlassMorphMath.badgeCharBend(0, 5, out) // 边缘字下沉微缩
        assertEquals(0.10f, out[0], 0.001f)
        assertEquals(0.86f, out[1], 0.001f)
        GlassMorphMath.badgeCharBend(4, 5, out)
        assertEquals(0.10f, out[0], 0.001f)
    }

    @Test
    fun slideConfirm_thresholdAndStretch() {
        assertEquals(0.88f, GlassMorphMath.SLIDE_CONFIRM_THRESHOLD, 0.001f)
        assertFalse(GlassMorphMath.slideConfirmDone(0.87f))
        assertTrue(GlassMorphMath.slideConfirmDone(0.88f))
        assertTrue(GlassMorphMath.slideConfirmDone(1f))
        assertEquals(1f, GlassMorphMath.slideThumbStretch(0f, false), 0.001f)
        assertEquals(1.18f, GlassMorphMath.slideThumbStretch(0f, true), 0.001f)
        assertEquals(1.40f, GlassMorphMath.slideThumbStretch(1f, true), 0.001f)
    }

    @Test
    fun slider_wideLensThumb() {
        val out = FloatArray(2)
        GlassMorphMath.sliderThumbLens(0f, 0f, out = out)
        assertEquals(1f, out[0], 0.001f)
        assertEquals(1f, out[1], 0.001f)
        GlassMorphMath.sliderThumbLens(1f, 0f, out = out)
        assertEquals(1.72f, out[0], 0.001f) // 按下打开成宽透镜（视频宽约 ×1.9）
        assertTrue(out[1] > 1f) // 纵向同胀，不压扁
        GlassMorphMath.sliderThumbLens(1f, 5200f, out = out)
        assertEquals(1.72f * 1.14f, out[0], 0.001f) // 速度拉伸钳制
        assertTrue(out[1] >= 0.92f)
    }

    @Test
    fun switch_knobGlassMidTravel() {
        val out = FloatArray(2)
        GlassMorphMath.switchKnobGlass(0f, out)
        assertEquals(0f, out[0], 0.001f) // 落定实心
        assertEquals(1f, out[1], 0.001f)
        GlassMorphMath.switchKnobGlass(0.5f, out)
        assertEquals(1f, out[0], 0.001f) // 中段最清澈
        assertEquals(1.36f, out[1], 0.001f) // 膨胀
        GlassMorphMath.switchKnobGlass(1f, out)
        assertEquals(0f, out[0], 0.001f)
        assertEquals(1f, out[1], 0.001f)
    }

    @Test
    fun checkbox_capAndMarkStrokes() {
        val out = FloatArray(3)
        GlassMorphMath.checkboxCap(0f, 0f, out)
        assertEquals(1f, out[0], 0.001f)
        assertEquals(0f, out[1], 0.001f)
        assertEquals(0f, out[2], 0.001f)
        GlassMorphMath.checkboxCap(1f, 0.4f, out)
        assertEquals(1.26f, out[0], 0.001f) // 按下盖子膨胀
        assertEquals(1f, out[1], 0.001f) // 短划画完
        assertEquals(0f, out[2], 0.001f) // 长划未开始
        GlassMorphMath.checkboxCap(0f, 1f, out)
        assertEquals(1f, out[1], 0.001f)
        assertEquals(1f, out[2], 0.001f)
    }

    @Test
    fun growFromAnchor_andNeck() {
        val out = FloatArray(4)
        GlassMorphMath.growFromAnchor(0f, out = out)
        assertEquals(0.42f, out[0], 0.001f)
        assertEquals(0f, out[2], 0.001f) // alpha 0 防空壳
        assertEquals(1f, out[3], 0.001f) // 胶囊圆角
        GlassMorphMath.growFromAnchor(1f, out = out)
        assertEquals(1f, out[0], 0.001f)
        assertEquals(1f, out[1], 0.001f)
        assertEquals(1f, out[2], 0.001f)
        assertEquals(0.16f, out[3], 0.001f) // 菜单大圆角
        assertEquals(0f, GlassMorphMath.growNeckAlpha(0f), 0.001f)
        assertTrue(GlassMorphMath.growNeckAlpha(0.5f) > 0.5f)
        assertEquals(0f, GlassMorphMath.growNeckAlpha(1f), 0.001f)
    }

    @Test
    fun search_layersStaggerAndClearDroplet() {
        // 聚焦完成三层都膨胀；中途前层先行
        assertEquals(1f, GlassMorphMath.searchLayerScale(0f, 0), 0.001f)
        assertEquals(1.05f, GlassMorphMath.searchLayerScale(1f, 2), 0.001f)
        assertTrue(
            GlassMorphMath.searchLayerScale(0.4f, 0) >
                GlassMorphMath.searchLayerScale(0.4f, 2)
        )
        val out = FloatArray(2)
        GlassMorphMath.clearDroplet(0f, out)
        assertEquals(0f, out[0], 0.001f)
        assertEquals(0f, out[1], 0.001f)
        GlassMorphMath.clearDroplet(1f, out)
        assertEquals(1f, out[0], 0.001f)
        assertEquals(1f, out[1], 0.001f)
        // alpha 滞后于 scale
        GlassMorphMath.clearDroplet(0.3f, out)
        assertTrue(out[1] < out[0])
    }

    @Test
    fun dialog_accordion_toast_rise() {
        val out = FloatArray(4)
        GlassMorphMath.dialogRise(0f, out)
        assertEquals(0.14f, out[0], 0.001f)
        assertEquals(0.94f, out[1], 0.001f)
        assertEquals(0f, out[2], 0.001f)
        assertEquals(0f, out[3], 0.001f)
        GlassMorphMath.dialogRise(1f, out)
        assertEquals(0f, out[0], 0.001f)
        assertEquals(1f, out[1], 0.001f)
        assertEquals(1f, out[2], 0.001f)
        assertEquals(0.45f, out[3], 0.001f)
        val acc = FloatArray(2)
        GlassMorphMath.accordionCapsule(0f, acc)
        assertEquals(1f, acc[0], 0.001f) // 折叠胶囊
        assertEquals(0f, acc[1], 0.001f)
        GlassMorphMath.accordionCapsule(1f, acc)
        assertEquals(0.30f, acc[0], 0.001f) // 展开卡片圆角
        assertEquals(1f, acc[1], 0.001f)
        val toast = FloatArray(3)
        GlassMorphMath.toastRise(0f, toast)
        assertEquals(0.9f, toast[0], 0.001f)
        assertEquals(0f, toast[2], 0.001f)
        GlassMorphMath.toastRise(1f, toast)
        assertEquals(0f, toast[0], 0.001f)
        assertEquals(1f, toast[1], 0.001f)
        assertEquals(1f, toast[2], 0.001f)
        assertEquals(0f, GlassMorphMath.toastPageLean(0f), 0.001f)
        assertEquals(0.008f, GlassMorphMath.toastPageLean(1f), 0.001f)
    }

    @Test
    fun sweep_waveAndIntensity() {
        val out = FloatArray(2)
        GlassMorphMath.sweepWave(0f, out)
        assertEquals(-0.25f, out[0], 0.001f)
        assertEquals(0f, out[1], 0.001f) // 首尾不闪色带
        GlassMorphMath.sweepWave(0.5f, out)
        assertEquals(0.5f, out[0], 0.001f)
        assertEquals(1f, out[1], 0.001f)
        GlassMorphMath.sweepWave(1f, out)
        assertEquals(1.25f, out[0], 0.001f)
        assertEquals(0f, out[1], 0.001f)
        assertEquals(
            1f, GlassMorphMath.sweepIntensityAt(0.5f, 0.5f), 0.001f
        )
        assertTrue(
            GlassMorphMath.sweepIntensityAt(0f, 0.5f) <
                GlassMorphMath.sweepIntensityAt(0.4f, 0.5f)
        )
    }

    @Test
    fun card_edgeRefractionAndBasics() {
        assertEquals(0.55f, GlassMorphMath.cardEdgeRefraction(0f), 0.001f)
        assertEquals(1f, GlassMorphMath.cardEdgeRefraction(1f), 0.001f)
        assertEquals(1f, GlassMorphMath.bend(0f, 16f), 0.001f)
        assertEquals(0f, GlassMorphMath.bend(-16f, 16f), 0.001f)
        assertEquals(0f, GlassMorphMath.bend(0f, 0f), 0.001f)
        assertEquals(0f, GlassMorphMath.smoothstep(0f, 1f, 0f), 0.001f)
        assertEquals(0.5f, GlassMorphMath.smoothstep(0f, 1f, 0.5f), 0.001f)
        assertEquals(1f, GlassMorphMath.smoothstep(0f, 1f, 1f), 0.001f)
        // expFollow 帧率无关：dt 越大越接近目标
        val near = GlassMorphMath.expFollow(0f, 1f, 10f, 0.05f)
        val far = GlassMorphMath.expFollow(0f, 1f, 10f, 0.001f)
        assertTrue(near > far)
        assertTrue(near < 1f)
    }
}
