package com.circuitlab.app.ui.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自由帧率离线测试：档位过滤、帧门间隔、自动降档、
 * 实际 FPS 实测统计、设置值清洗。真机帧率稳定性不在此列。
 */
class FrameRatePolicyTest {

    // ---- 档位按设备刷新率过滤 ----

    @Test
    fun tiersOn60HzScreenStopAt60() {
        assertEquals(listOf(24, 30, 45, 60), FrameRatePolicy.supportedTiers(60f))
    }

    @Test
    fun tiersOn90And120And144() {
        assertEquals(listOf(24, 30, 45, 60, 90), FrameRatePolicy.supportedTiers(90f))
        assertEquals(
            listOf(24, 30, 45, 60, 90, 120),
            FrameRatePolicy.supportedTiers(120f)
        )
        assertEquals(FrameRatePolicy.TIERS, FrameRatePolicy.supportedTiers(144f))
    }

    @Test
    fun tiersTolerateRealPanelRates() {
        // 59.94Hz 算支持 60 档；89.9 算 90；不支持的绝不出现
        assertTrue(60 in FrameRatePolicy.supportedTiers(59.94f))
        assertTrue(90 in FrameRatePolicy.supportedTiers(89.9f))
        assertFalse(90 in FrameRatePolicy.supportedTiers(60f))
        assertFalse(144 in FrameRatePolicy.supportedTiers(120f))
    }

    @Test
    fun tiersOnUnknownDeviceAreConservative() {
        assertEquals(listOf(24, 30, 45, 60), FrameRatePolicy.supportedTiers(0f))
        assertEquals(listOf(24, 30, 45, 60), FrameRatePolicy.supportedTiers(Float.NaN))
    }

    // ---- 目标钳制 / 滑块上限 ----

    @Test
    fun clampTargetDropsToDeviceCap() {
        assertEquals(60, FrameRatePolicy.clampTargetFps(144, 60f))
        assertEquals(90, FrameRatePolicy.clampTargetFps(120, 90f))
        assertEquals(45, FrameRatePolicy.clampTargetFps(45, 120f))
        assertEquals(24, FrameRatePolicy.clampTargetFps(10, 120f))
        assertEquals(60, FrameRatePolicy.clampTargetFps(0, 120f))
        assertEquals(144, FrameRatePolicy.sliderMaxFps(144f))
        assertEquals(60, FrameRatePolicy.sliderMaxFps(0f))
    }

    // ---- 帧门间隔 ----

    @Test
    fun frameGateRespectsInterval() {
        val t0 = 1_000_000_000L
        // 30fps 间隔约 33.3ms：16ms 后不放行，33ms 后放行
        assertFalse(FrameRatePolicy.shouldRender(t0, t0 + 16_000_000L, 30))
        assertTrue(FrameRatePolicy.shouldRender(t0, t0 + 33_000_000L, 30))
        // 60fps：8ms 不放行，16.7ms 放行
        assertFalse(FrameRatePolicy.shouldRender(t0, t0 + 8_000_000L, 60))
        assertTrue(FrameRatePolicy.shouldRender(t0, t0 + 16_700_000L, 60))
        // 首帧与不限帧恒放行
        assertTrue(FrameRatePolicy.shouldRender(0L, t0, 24))
        assertTrue(FrameRatePolicy.shouldRender(t0, t0 + 1L, 0))
    }

    @Test
    fun frameGateSimulatedVsyncCounts() {
        // 相位累积帧门：任意目标在任意刷新率屏上平均帧数准确
        fun simulate(vsyncHz: Int, targetFps: Int): Int {
            val gate = FrameGate()
            var rendered = 0
            val vsync = 1_000_000_000L / vsyncHz
            for (i in 0 until vsyncHz * 2) {
                val t = 1_000_000_000L + i * vsync
                if (gate.tryAcquire(t, targetFps)) rendered++
            }
            return rendered / 2
        }
        assertTrue(simulate(120, 30) in 29..31)
        assertTrue(simulate(120, 90) in 88..92)
        assertTrue(simulate(120, 45) in 43..47)
        assertTrue(simulate(60, 24) in 23..25)
        assertTrue(simulate(144, 60) in 58..62)
        assertTrue(simulate(90, 60) in 58..62)
    }

    // ---- 自动模式降档 ----

    @Test
    fun autoNormalUsesDeviceMaxTier() {
        val idle = FrameRatePolicy.LoadSignal()
        assertEquals(120, FrameRatePolicy.autoTargetFps(120f, idle))
        assertEquals(60, FrameRatePolicy.autoTargetFps(60f, idle))
        assertEquals(144, FrameRatePolicy.autoTargetFps(144f, idle))
    }

    @Test
    fun autoStepsDownUnderLoad() {
        val base = FrameRatePolicy.LoadSignal(animating = true)
        assertEquals(
            60,
            FrameRatePolicy.autoTargetFps(120f, base.copy(heavyParticles = true))
        )
        assertEquals(
            45,
            FrameRatePolicy.autoTargetFps(120f, base.copy(thermalStatus = 2))
        )
        assertEquals(
            30,
            FrameRatePolicy.autoTargetFps(120f, base.copy(thermalStatus = 3))
        )
        assertEquals(
            30,
            FrameRatePolicy.autoTargetFps(120f, base.copy(powerSave = true))
        )
        // 慢帧占比高：从最高档降一档
        assertEquals(
            90,
            FrameRatePolicy.autoTargetFps(120f, base.copy(slowFrameRatio = 0.5f))
        )
        // 60Hz 设备降档不越界
        assertEquals(
            30,
            FrameRatePolicy.autoTargetFps(60f, base.copy(thermalStatus = 4))
        )
    }

    // ---- 实际 FPS 实测 ----

    @Test
    fun actualFpsMeasuredFromStamps() {
        val meter = ActualFpsMeter()
        val t0 = 5_000_000_000L
        // 60fps 画 30 帧（约 0.5 秒）
        for (i in 0 until 30) meter.record(t0 + i * 16_666_667L)
        val fps = meter.actualFps(t0 + 29 * 16_666_667L)
        assertTrue("fps=$fps", fps in 58f..62f)
    }

    @Test
    fun actualFpsZeroWhenIdleAndDedupesSameFrame() {
        val meter = ActualFpsMeter()
        assertEquals(0f, meter.actualFps(1_000_000_000L), 0.001f)
        val t0 = 5_000_000_000L
        // 同一 vsync 三个循环同帧触发只算一帧
        meter.record(t0)
        meter.record(t0 + 500_000L)
        meter.record(t0 + 1_000_000L)
        assertEquals(0f, meter.actualFps(t0 + 1_000_000L), 0.001f)
        // 停画超过窗口后回到 0（静止），不冒充目标值
        meter.record(t0 + 16_666_667L)
        assertEquals(0f, meter.actualFps(t0 + 3_000_000_000L), 0.001f)
    }

    @Test
    fun actualFpsReflectsLowRate() {
        val meter = ActualFpsMeter()
        val t0 = 5_000_000_000L
        for (i in 0 until 24) meter.record(t0 + i * 41_666_667L)
        val fps = meter.actualFps(t0 + 23 * 41_666_667L)
        assertTrue("fps=$fps", fps in 22f..26f)
    }

    // ---- 设置清洗（持久化往返的纯逻辑部分） ----

    @Test
    fun sanitizeManualFps() {
        assertEquals(24, FrameRatePolicy.sanitizeManualFps(1))
        assertEquals(144, FrameRatePolicy.sanitizeManualFps(999))
        assertEquals(60, FrameRatePolicy.sanitizeManualFps(0))
        assertEquals(60, FrameRatePolicy.sanitizeManualFps(-30))
        assertEquals(90, FrameRatePolicy.sanitizeManualFps(90))
    }

    // ---- 显示 mode 按目标帧率挑档（转场也受帧率设置约束） ----

    @Test
    fun displayModeRatePicksLowestCoveringTier() {
        val rates = listOf(60f, 90f, 120f)
        // 低档真降屏刷，不再无条件投最高 mode
        assertEquals(60f, FrameRatePolicy.displayModeRateForTarget(rates, 30f))
        assertEquals(60f, FrameRatePolicy.displayModeRateForTarget(rates, 60f))
        assertEquals(90f, FrameRatePolicy.displayModeRateForTarget(rates, 61f))
        assertEquals(120f, FrameRatePolicy.displayModeRateForTarget(rates, 120f))
        // 目标超过所有 mode 取最高；容差 0.5Hz（59.94 覆盖 60）
        assertEquals(120f, FrameRatePolicy.displayModeRateForTarget(rates, 144f))
        assertEquals(
            59.94f,
            FrameRatePolicy.displayModeRateForTarget(listOf(59.94f, 120f), 60f)
        )
        // 异常输入：空表/全坏值返回 null，目标异常取最高
        assertEquals(null, FrameRatePolicy.displayModeRateForTarget(emptyList(), 60f))
        assertEquals(
            null,
            FrameRatePolicy.displayModeRateForTarget(listOf(0f, Float.NaN), 60f)
        )
        assertEquals(120f, FrameRatePolicy.displayModeRateForTarget(rates, 0f))
    }
}
