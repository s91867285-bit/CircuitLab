package com.circuitlab.app.ui.glass

import com.circuitlab.app.ui.glass.engine.GlassEngine
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.glass.engine.GlassSpringKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V23 单一玻璃引擎单测：材质档位、弹簧派生、角色配方、胶囊栏/透镜
 * 采样参数与 V22 数值一致（含防印字下限，运动期不破）。
 */
class GlassEngineTest {

    private val defaults = Settings()

    @Test
    fun material_tiers() {
        // 自动 + API33 = 完整；API31 = 简化；API30 = 兜底
        assertEquals(
            GlassTier.FULL,
            GlassEngine.material(defaults, sdkInt = 33).tier
        )
        assertEquals(
            GlassTier.SIMPLIFIED,
            GlassEngine.material(defaults, sdkInt = 31).tier
        )
        assertEquals(
            GlassTier.FALLBACK,
            GlassEngine.material(defaults, sdkInt = 30).tier
        )
        // 关闭档 flat + 兜底；省电兜底 + reducedMotion
        val off = GlassEngine.material(defaults.copy(glassMode = 3), sdkInt = 34)
        assertEquals(GlassTier.FALLBACK, off.tier)
        assertTrue(off.flat)
        assertTrue(off.reducedMotion)
        // 省电与关闭同为纯色 flat（此前省电仍模拟反光/色散）
        val save = GlassEngine.material(defaults, sdkInt = 34, powerSave = true)
        assertEquals(GlassTier.FALLBACK, save.tier)
        assertTrue(save.flat)
        assertTrue(save.reducedMotion)
        // 移除动画：只禁过冲/形变，玻璃面保留（flat=false）
        val reduced = GlassEngine.material(
            defaults, sdkInt = 34, reducedMotion = true
        )
        assertFalse(reduced.flat)
        assertTrue(reduced.reducedMotion)
        // shader 失败降简化；自动降档再降一档
        assertEquals(
            GlassTier.SIMPLIFIED,
            GlassEngine.material(defaults, sdkInt = 34, shaderFailed = true).tier
        )
        assertEquals(
            GlassTier.SIMPLIFIED,
            GlassEngine.material(defaults, sdkInt = 34, autoDowngraded = true).tier
        )
        assertEquals(
            GlassTier.FALLBACK,
            GlassEngine.material(
                defaults, sdkInt = 31, autoDowngraded = true
            ).tier
        )
        // 简化档显式选择
        assertEquals(
            GlassTier.SIMPLIFIED,
            GlassEngine.material(defaults.copy(glassMode = 2), sdkInt = 34).tier
        )
        assertFalse(GlassEngine.material(defaults, sdkInt = 34).flat)
    }

    @Test
    fun material_simulationStrength() {
        assertEquals(
            1f,
            GlassEngine.material(defaults, sdkInt = 34).simulationStrength,
            0.001f
        )
        assertEquals(
            0.65f,
            GlassEngine.material(defaults, sdkInt = 31).simulationStrength,
            0.001f
        )
        // 关闭/省电纯色档模拟强度恒 0（无反光/色散/渐变高光边）
        assertEquals(
            0f,
            GlassEngine.material(
                defaults.copy(glassMode = 3), sdkInt = 34
            ).simulationStrength,
            0.001f
        )
        assertEquals(
            0f,
            GlassEngine.material(
                defaults, sdkInt = 34, powerSave = true
            ).simulationStrength,
            0.001f
        )
    }

    @Test
    fun spring_defaultsAlignV22Feel() {
        // 默认设置 380/0.72 下与 LiquidGlass v3.4 校准值对齐
        val pressIn = GlassEngine.spring(GlassSpringKind.PRESS_IN, defaults)
        assertEquals(440.8f, pressIn.stiffness, 1f)
        assertEquals(0.6192f, pressIn.dampingRatio, 0.001f)
        val pressOut = GlassEngine.spring(GlassSpringKind.PRESS_OUT, defaults)
        assertEquals(399f, pressOut.stiffness, 1f)
        assertEquals(0.648f, pressOut.dampingRatio, 0.001f)
        val travel = GlassEngine.spring(GlassSpringKind.LENS_TRAVEL, defaults)
        assertEquals(380f, travel.stiffness, 0.001f)
        assertEquals(0.72f, travel.dampingRatio, 0.001f)
        val pop = GlassEngine.spring(GlassSpringKind.POP, defaults)
        assertEquals(361f, pop.stiffness, 1f)
        val settle = GlassEngine.spring(GlassSpringKind.SETTLE, defaults)
        assertTrue(settle.dampingRatio >= 0.80f)
        val enter = GlassEngine.spring(GlassSpringKind.PAGE_ENTER, defaults)
        assertEquals(334.4f, enter.stiffness, 1f)
        assertEquals(0.6768f, enter.dampingRatio, 0.001f)
        val exit = GlassEngine.spring(GlassSpringKind.PAGE_EXIT, defaults)
        assertEquals(349.6f, exit.stiffness, 1f)
        assertTrue(exit.dampingRatio >= 0.82f)
    }

    @Test
    fun spring_followsSettingsAndClamps() {
        val stiff = defaults.copy(
            glassSpringStiffness = 700f, glassSpringDamping = 0.35f
        )
        val spec = GlassEngine.spring(GlassSpringKind.PRESS_IN, stiff)
        assertEquals(812f, spec.stiffness, 0.001f) // 700*1.16，未触 900 钳制
        assertEquals(0.35f, spec.dampingRatio, 0.001f) // 0.35*0.86 钳到下限
        val soft = defaults.copy(
            glassSpringStiffness = 120f, glassSpringDamping = 1f
        )
        GlassSpringKind.values().forEach { kind ->
            val s = GlassEngine.spring(kind, soft)
            assertTrue(s.stiffness in 80f..900f)
            assertTrue(s.dampingRatio in 0.35f..1f)
            val y = GlassEngine.springY(kind, soft)
            assertTrue(y.dampingRatio >= s.dampingRatio)
            assertTrue(y.dampingRatio <= 1f)
        }
    }

    @Test
    fun recipe_everyRoleSane() {
        GlassRole.values().forEach { role ->
            val r = GlassEngine.recipe(role)
            assertTrue("$role pressScaleX", r.pressScaleX >= 1f)
            assertTrue("$role refractionScale", r.refractionScale > 0f)
            assertTrue("$role edgeBandScale", r.edgeBandScale > 0f)
            assertTrue("$role suppressBase", r.suppressBase in 0f..1f)
            assertTrue("$role surfaceAlpha", r.surfaceAlpha in 0f..1f)
            assertTrue("$role rimWidthDp", r.rimWidthDp > 0f)
        }
        // 按下膨胀而非收缩（视频 Button swells，旧 0.94 已废弃）
        assertTrue(GlassEngine.recipe(GlassRole.BUTTON).pressScaleX > 1f)
        assertTrue(GlassEngine.recipe(GlassRole.ICON_BUTTON).pressScaleX > 1.1f)
        // 滑杆拇指宽透镜：横向大胀、纵向微胀（v3.4 校准）
        val thumb = GlassEngine.recipe(GlassRole.SLIDER_THUMB)
        assertTrue(thumb.pressScaleX > 1.4f)
        assertTrue(thumb.pressScaleY > 1f)
    }

    @Test
    fun drawParams_capsuleBarMatchesV22() {
        val material = GlassEngine.material(defaults, sdkInt = 34)
        val p = GlassEngine.drawParams(
            GlassRole.CAPSULE_BAR, material, density = 2f
        )
        // 折射 12dp、边缘 16dp、模糊 10dp、色散 0.35dp（×density）
        assertEquals(24f, p.refractionPx, 0.001f)
        assertEquals(32f, p.edgeBandPx, 0.001f)
        assertEquals(20f, p.blurPx, 0.001f)
        assertEquals(0.7f, p.dispersionPx, 0.001f)
        assertEquals(1f, p.magnify, 0.001f)
        assertEquals(1.6f, p.saturation, 0.001f)
        // 防印字 suppress = 0.62 + tint 0.07*0.5
        assertEquals(0.655f, p.suppress, 0.001f)
        assertFalse(p.fastBlur)
    }

    @Test
    fun drawParams_lensMatchesV22AndAntiImprint() {
        val material = GlassEngine.material(defaults, sdkInt = 34)
        val p = GlassEngine.drawParams(
            GlassRole.CAPSULE_LENS, material, density = 2f
        )
        // 透镜折射 ×1.5 = 18dp；边缘带下限 20dp；放大读设置 1.11
        assertEquals(36f, p.refractionPx, 0.001f)
        assertEquals(40f, p.edgeBandPx, 0.001f)
        assertEquals(1.11f, p.magnify, 0.001f)
        assertEquals(0.10f, p.fillWhite, 0.001f)
        // 防印字：模糊下限 1.6dp（默认 blur 10*0.2=2 钳到 2）
        assertEquals(4f, p.blurPx, 0.001f)
        assertEquals(0.485f, p.suppress, 0.001f)
        // 模糊设置调到 0 也不破 1.6dp 下限
        val noBlur = GlassEngine.material(
            defaults.copy(glassBlurDp = 0f), sdkInt = 34
        )
        val p2 = GlassEngine.drawParams(
            GlassRole.CAPSULE_LENS, noBlur, density = 2f
        )
        assertEquals(3.2f, p2.blurPx, 0.001f)
        // 抬起保留一半模糊
        val lifted = GlassEngine.drawParams(
            GlassRole.CAPSULE_LENS, material, density = 2f, lift = 1f
        )
        assertEquals(2f, lifted.blurPx, 0.001f)
        assertEquals(46.8f, lifted.refractionPx, 0.01f) // 18*1.3*2
    }

    @Test
    fun drawParams_degradedKeepsSuppress() {
        val material = GlassEngine.material(defaults, sdkInt = 34)
        val normal = GlassEngine.drawParams(
            GlassRole.CAPSULE_LENS, material, density = 2f
        )
        val degraded = GlassEngine.drawParams(
            GlassRole.CAPSULE_LENS, material, density = 2f, degraded = true
        )
        // 运动期：折射 ×0.65、色散关、快速模糊；suppress 不降（防印字）
        assertEquals(normal.refractionPx * 0.65f, degraded.refractionPx, 0.001f)
        assertEquals(0f, degraded.dispersionPx, 0.001f)
        assertTrue(degraded.fastBlur)
        assertEquals(normal.suppress, degraded.suppress, 0.001f)
        // 降档模糊仍不破下限：max(2*0.6, 1.6)=1.6dp
        assertEquals(3.2f, degraded.blurPx, 0.001f)
    }

    @Test
    fun simplifiedDivisor_lensFixedQuarter() {
        val material = GlassEngine.material(defaults, sdkInt = 34)
        assertEquals(
            4, GlassEngine.simplifiedDivisor(GlassRole.CAPSULE_LENS, material)
        )
        assertEquals(
            4, GlassEngine.simplifiedDivisor(GlassRole.SLIDER_THUMB, material)
        )
        // 栏随模糊：10dp -> 1/8；2dp -> 1/2；6dp -> 1/4
        assertEquals(
            8, GlassEngine.simplifiedDivisor(GlassRole.CAPSULE_BAR, material)
        )
        assertEquals(
            2,
            GlassEngine.simplifiedDivisor(
                GlassRole.CAPSULE_BAR,
                GlassEngine.material(defaults.copy(glassBlurDp = 2f), sdkInt = 34)
            )
        )
        assertEquals(
            4,
            GlassEngine.simplifiedDivisor(
                GlassRole.CAPSULE_BAR,
                GlassEngine.material(defaults.copy(glassBlurDp = 6f), sdkInt = 34)
            )
        )
    }

    @Test
    fun spring_canvasKindsMatchLegacyHardcoded() {
        // 第二轮审计收编：画布旧硬编码 260/0.68 与 StiffnessMedium(1500)/0.55
        val layout = GlassEngine.spring(GlassSpringKind.LAYOUT_SHIFT, defaults)
        assertEquals(258.4f, layout.stiffness, 1f)
        assertEquals(0.6768f, layout.dampingRatio, 0.001f)
        val pulse = GlassEngine.spring(GlassSpringKind.SELECT_PULSE, defaults)
        assertEquals(1501f, pulse.stiffness, 1f)
        assertEquals(0.5472f, pulse.dampingRatio, 0.001f)
        // 选中脉冲钳制上限 1600，其余种类仍 900
        val stiff = defaults.copy(glassSpringStiffness = 700f)
        assertEquals(
            1600f,
            GlassEngine.spring(GlassSpringKind.SELECT_PULSE, stiff).stiffness,
            0.001f
        )
        assertEquals(
            812f,
            GlassEngine.spring(GlassSpringKind.PRESS_IN, stiff).stiffness,
            0.001f
        )
    }

    @Test
    fun lensDragAndSettleSprings() {
        // 拖动追赶下限 720/0.90（旧胶囊栏 maxOf 散写收编）
        val drag = GlassEngine.lensDragSpring(defaults)
        assertEquals(720f, drag.stiffness, 0.001f)
        assertEquals(0.90f, drag.dampingRatio, 0.001f)
        // 用户调硬/调阻尼后跟随设置（下限不再压制）
        val hard = defaults.copy(
            glassSpringStiffness = 700f, glassSpringDamping = 1f
        )
        val dragHard = GlassEngine.lensDragSpring(hard)
        assertEquals(720f, dragHard.stiffness, 0.001f) // travel 700 < 下限
        assertEquals(1f, dragHard.dampingRatio, 0.001f)
        // 松手吸附：旅行刚度 + 惯性修正阻尼（默认惯性 45%）
        val settle = GlassEngine.lensSettleSpring(defaults)
        assertEquals(380f, settle.stiffness, 0.001f)
        assertEquals(
            LiquidGlassMath.inertiaDampingRatio(0.72f, defaults.glassInertia),
            settle.dampingRatio, 0.001f
        )
        // 惯性越大阻尼越低（过冲滑行越远）
        val moreInertia = GlassEngine.lensSettleSpring(
            defaults.copy(glassInertia = 1.5f)
        )
        assertTrue(moreInertia.dampingRatio < settle.dampingRatio)
    }

    @Test
    fun degradedSprings_neverOvershoot() {
        // 关闭/省电/移除动画：所有弹簧临界阻尼（阻尼比 1），无过冲
        GlassSpringKind.values().forEach { kind ->
            assertEquals(
                1f,
                GlassEngine.spring(kind, defaults, degraded = true)
                    .dampingRatio,
                0.001f
            )
            assertEquals(
                1f,
                GlassEngine.springY(kind, defaults, degraded = true)
                    .dampingRatio,
                0.001f
            )
        }
        assertEquals(
            1f,
            GlassEngine.lensDragSpring(defaults, degraded = true)
                .dampingRatio,
            0.001f
        )
        // 降级松手吸附：惯性不再换过冲滑行
        assertEquals(
            1f,
            GlassEngine.lensSettleSpring(
                defaults.copy(glassInertia = 1.5f), degraded = true
            ).dampingRatio,
            0.001f
        )
    }

    @Test
    fun drawParams_flatAndFallbackZeroSampling() {
        // 关闭/省电/兜底：采样参数全归零，误走采样路径也不折射
        val materials = listOf(
            GlassEngine.material(defaults.copy(glassMode = 3), sdkInt = 34),
            GlassEngine.material(defaults, sdkInt = 34, powerSave = true),
            GlassEngine.material(defaults, sdkInt = 30)
        )
        materials.forEach { m ->
            val p = GlassEngine.drawParams(
                GlassRole.CAPSULE_LENS, m, density = 2f, lift = 1f
            )
            assertEquals(0f, p.refractionPx, 0.001f)
            assertEquals(0f, p.edgeBandPx, 0.001f)
            assertEquals(0f, p.blurPx, 0.001f)
            assertEquals(0f, p.dispersionPx, 0.001f)
            assertEquals(0f, p.fillWhite, 0.001f)
            assertEquals(0f, p.rimStrength, 0.001f)
            assertEquals(1f, p.magnify, 0.001f)
            assertEquals(1f, p.saturation, 0.001f)
            assertEquals(0f, p.suppress, 0.001f)
        }
    }

    @Test
    fun drawParams_simplifiedNoRefractionDispersionMagnify() {
        val m = GlassEngine.material(defaults.copy(glassMode = 2), sdkInt = 34)
        val p = GlassEngine.drawParams(
            GlassRole.CAPSULE_LENS, m, density = 2f, lift = 1f
        )
        assertEquals(0f, p.refractionPx, 0.001f)
        assertEquals(0f, p.dispersionPx, 0.001f)
        assertEquals(1f, p.magnify, 0.001f)
        // 简化档仍采样模糊（防印字下限保留）
        assertTrue(p.blurPx > 0f)
        assertTrue(p.suppress > 0f)
    }
}
