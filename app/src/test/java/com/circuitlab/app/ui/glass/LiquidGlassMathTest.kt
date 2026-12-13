package com.circuitlab.app.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Test

/** V19 透镜贴合胶囊：全圆端半径 + 单键同形基准宽。 */
class LiquidGlassMathTest {

    @Test
    fun fittedLensCornerRadius_fullPillEnds() {
        // 右下两键近方形段：半径=短边一半，不再 55% 方块
        assertEquals(21f, LiquidGlassMath.fittedLensCornerRadius(56f, 42f), 0.001f)
        // 退出键宽胶囊：半径=透镜高一半，与胶囊全圆端同比例
        assertEquals(20f, LiquidGlassMath.fittedLensCornerRadius(70f, 40f), 0.001f)
        // 膨胀 1.24 倍：半径同比例放大（同心同圆角比例）
        assertEquals(24.8f, LiquidGlassMath.fittedLensCornerRadius(86.8f, 49.6f), 0.001f)
        assertEquals(0f, LiquidGlassMath.fittedLensCornerRadius(0f, 40f), 0.001f)
    }

    @Test
    fun fittedLensBaseWidth_singleSegmentSameShape() {
        // 单键：宽=胶囊宽-8（内缩4/边），与高=栏高-8 同形
        assertEquals(70f, LiquidGlassMath.fittedLensBaseWidth(78f, 1, 4f, 6f), 0.001f)
        // 多段：段宽+6 不变
        assertEquals(56f, LiquidGlassMath.fittedLensBaseWidth(50f, 2, 4f, 6f), 0.001f)
        assertEquals(50f, LiquidGlassMath.fittedLensBaseWidth(44f, 5, 4f, 6f), 0.001f)
    }

    @Test
    fun clampLensInsideCapsule_neverExceedsCapsule() {
        val out = FloatArray(3)
        // 按下膨胀 1.24：高 (48-8)*1.24=49.6 > 栏高 48，钳到 48-4=44
        LiquidGlassMath.clampLensInsideCapsule(100f, 70f, 49.6f, 220f, 48f, 2f, out)
        assertEquals(100f, out[0], 0.001f)
        assertEquals(70f, out[1], 0.001f)
        assertEquals(44f, out[2], 0.001f)
        // 滑到左端：中心钳制使左缘 >= 内缩 2
        LiquidGlassMath.clampLensInsideCapsule(10f, 60f, 40f, 220f, 48f, 2f, out)
        assertEquals(32f, out[0], 0.001f)
        // 滑到右端同理
        LiquidGlassMath.clampLensInsideCapsule(215f, 60f, 40f, 220f, 48f, 2f, out)
        assertEquals(188f, out[0], 0.001f)
        // 宽超胶囊：钳到胶囊宽-4 且居中
        LiquidGlassMath.clampLensInsideCapsule(50f, 300f, 40f, 220f, 48f, 2f, out)
        assertEquals(110f, out[0], 0.001f)
        assertEquals(216f, out[1], 0.001f)
    }
}
