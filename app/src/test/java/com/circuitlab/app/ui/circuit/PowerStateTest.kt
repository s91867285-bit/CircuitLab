package com.circuitlab.app.ui.circuit

import com.circuitlab.app.domain.model.ComponentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

/**
 * 子任务 J：用电器功率状态统一模型离线测试。
 * 覆盖 0 / 半额定 / 额定 / 超额定 / LED 反接，以及平滑收敛与运动积分连续性。
 */
class PowerStateTest {

    private fun lamp(power: Double?, rated: Double = 3.0) =
        powerVisual(ComponentType.LAMP, power, currentFromAToB = 0.5, ratedPower = rated)!!

    @Test
    fun lampZeroHalfRatedOver() {
        val off = lamp(0.0)
        assertEquals(0f, off.level, 0f)
        assertFalse(off.active)
        assertFalse(off.overRated)

        val half = lamp(1.5) // 半额定功率
        assertEquals(0.5f, half.ratio, 1e-6f)
        assertEquals(0.5f.pow(0.72f), half.level, 1e-6f)
        assertTrue(half.active)
        assertFalse(half.overRated)

        val rated = lamp(3.0)
        assertEquals(1f, rated.level, 1e-6f)
        assertFalse(rated.overRated)

        val over = lamp(4.5) // 1.5 倍额定
        assertEquals(1.5f, over.ratio, 1e-6f)
        assertEquals(1f, over.level, 0f) // 亮度钳 1，靠警告色/闪烁提示
        assertTrue(over.overRated)

        // 临界 5% 余量内不警告，防拖动临界闪烁
        assertFalse(lamp(3.1).overRated)
        assertTrue(lamp(3.2).overRated)

        // 无结果/非有限/额定缺失不崩、不误亮
        assertEquals(0f, lamp(null).level, 0f)
        assertEquals(0f, lamp(Double.NaN).level, 0f)
        assertEquals(1f, lamp(3.0, rated = 0.0).level, 1e-6f) // 缺省参考 3W
    }

    @Test
    fun lampMonotonicWithPower() {
        var prev = -1f
        for (p in listOf(0.0, 0.1, 0.5, 1.0, 2.0, 3.0, 6.0)) {
            val level = lamp(p).level
            assertTrue("P=$p level=$level prev=$prev", level >= prev)
            prev = level
        }
    }

    @Test
    fun ledBrightnessAndReverseCutoff() {
        fun led(i: Double) = powerVisual(
            ComponentType.LED, power = abs(i) * 2.0,
            currentFromAToB = i, ratedPower = 0.0
        )!!

        // 反接：电流为负/零绝不亮，哪怕功率读数非零
        assertEquals(0f, led(-0.02).level, 0f)
        assertFalse(led(-0.02).active)
        assertEquals(0f, led(0.0).level, 0f)
        assertFalse(led(0.0).active)

        // 半参考电流 0.01A -> 0.5^0.72；参考 0.02A -> 满亮
        assertEquals(0.5f.pow(0.72f), led(0.01).level, 1e-6f)
        assertEquals(1f, led(0.02).level, 1e-6f)
        assertTrue(led(0.02).active)
        assertFalse(led(0.02).overRated)

        // 过流 >0.05A 警告，亮度仍钳 1
        assertTrue(led(0.06).overRated)
        assertEquals(1f, led(0.06).level, 0f)
    }

    @Test
    fun motorSpeedFollowsPower() {
        fun motor(power: Double, i: Double) = powerVisual(
            ComponentType.MOTOR, power, currentFromAToB = i, ratedPower = 3.0
        )!!

        assertFalse(motor(0.0, 0.0).active)
        assertEquals(0f, motor(0.0, 0.0).revPerSec, 0f)
        // 电流未达起转门槛不转
        assertFalse(motor(0.001, 0.005).active)

        val slow = motor(0.75, 0.27)   // 1/4 参考功率
        val fast = motor(3.0, 0.55)    // 参考功率
        val faster = motor(6.0, 0.77)  // 超参考钳满速
        assertTrue(slow.active && fast.active)
        assertTrue(slow.revPerSec < fast.revPerSec)
        assertEquals(PowerVocab.MOTOR_MAX_REV_PER_SEC, fast.revPerSec, 1e-6f)
        assertEquals(fast.revPerSec, faster.revPerSec, 1e-6f)
        assertFalse(fast.overRated) // 电机无额定标示，不误报警告
    }

    @Test
    fun bellIntensityFollowsPower() {
        fun bell(power: Double, i: Double) = powerVisual(
            ComponentType.BELL, power, currentFromAToB = i, ratedPower = 3.0
        )!!

        assertFalse(bell(0.0, 0.0).active)
        assertFalse(bell(0.004, 0.01).active) // 电流过小不响

        val weak = bell(0.45, 0.15)  // 3V/20Ω
        val strong = bell(1.8, 0.3)  // 6V/20Ω
        assertTrue(weak.active && strong.active)
        assertTrue(weak.level < strong.level)
        assertTrue(weak.bellHz < strong.bellHz)
        assertEquals(0.6f.pow(0.72f), strong.level, 1e-6f)
    }

    @Test
    fun nonApplianceHasNoPowerVisual() {
        for (t in listOf(
            ComponentType.POWER_SOURCE, ComponentType.SWITCH,
            ComponentType.RESISTOR, ComponentType.AMMETER,
            ComponentType.VOLTMETER, ComponentType.RHEOSTAT
        )) {
            assertNull(powerVisual(t, 1.0, 0.5, 3.0))
        }
    }

    @Test
    fun smoothingConvergesAtLowFpsAndSnaps() {
        // 24fps 低档：τ=90ms 平滑过渡看得见，6 帧（250ms）到 90% 以上，
        // 约 12 帧吸附目标（时钟收敛尾巴保帧）
        var level = 0f
        repeat(6) { level = smoothLevel(level, 1f, 1f / 24f) }
        assertTrue(level > 0.9f)
        repeat(6) { level = smoothLevel(level, 1f, 1f / 24f) }
        assertEquals(1f, level, 0f)

        // 60fps：单帧明显跟随，约 30 帧（500ms）收敛吸附
        val oneFrame = smoothLevel(0f, 1f, 1f / 60f)
        assertTrue(oneFrame > 0.15f)
        var l60 = 0f
        repeat(30) { l60 = smoothLevel(l60, 1f, 1f / 60f) }
        assertEquals(1f, l60, 0f)

        // 停拖后目标不变：任意帧率下最终必达，不停在旧值
        var down = 1f
        repeat(30) { down = smoothLevel(down, 0.2f, 1f / 24f) }
        assertEquals(0.2f, down, 0f)

        // 拖动连续改目标：每步朝最新目标单调跟随、不跳格过冲
        var drag = 0f
        var prevTarget = 0f
        for (step in 1..20) {
            val target = step / 20f
            val next = smoothLevel(drag, target, 1f / 60f)
            assertTrue(next >= drag)
            assertTrue(next <= target + 1e-6f)
            drag = next
            prevTarget = target
        }
        assertTrue(prevTarget - drag < 0.35f) // 跟随滞后有限（τ=90ms）

        // dt 异常不崩、不乱跳
        assertEquals(0.5f, smoothLevel(0.5f, 1f, 0f), 0f)
        assertEquals(0.5f, smoothLevel(0.5f, 1f, Float.NaN), 0f)
        assertEquals(1f, smoothLevel(0f, 1f, 10f), 0f) // 长间隔直接达目标
    }

    @Test
    fun motorAngleIntegratesWithoutJumpOnSpeedChange() {
        // 先慢转 1s，再快转：角度连续累加，改速瞬间不跳角
        var angle = 0f
        repeat(60) { angle = advanceMotorAngle(angle, 0.5f, 1f / 60f) }
        assertEquals(180f, angle, 1f)
        val before = angle
        angle = advanceMotorAngle(angle, 1.6f, 1f / 60f)
        assertTrue(angle > before)
        assertTrue(angle - before < 10f) // 一帧增量有限，无跳变

        // 停转保持角度；异常输入不崩
        assertEquals(angle, advanceMotorAngle(angle, 0f, 1f / 60f), 0f)
        assertEquals(0f, advanceMotorAngle(Float.NaN, 0f, 0.1f), 0f) // NaN 角度按 0 处理
    }

    @Test
    fun bellPhaseAndWarningFlash() {
        var phase = 0f
        repeat(60) { phase = advanceBellPhase(phase, 1.5f, 1f / 60f) }
        assertEquals(0.5f, phase, 0.02f) // 1s × 1.5Hz = 1.5 周
        assertEquals(phase, advanceBellPhase(phase, 0f, 1f / 60f), 0f)

        // 闪烁透明度 0.15..1，明暗差明显，周期内有交替
        var min = 1f
        var max = 0f
        for (i in 0..90) {
            val a = warningFlashAlpha(i * 0.01f)
            assertTrue(a in 0.15f..1f)
            min = minOf(min, a); max = maxOf(max, a)
        }
        assertTrue(max - min > 0.4f)
        assertEquals(1f, warningFlashAlpha(Float.NaN), 0f)
    }

    @Test
    fun tiersAndSpreadAreObvious() {
        // 分档随功率明显跳档，读数标签与画布同源
        assertEquals(0, lamp(0.0).tier)
        assertEquals("微弱", lamp(0.15).tierLabel)   // ratio 0.05
        assertEquals("较弱", lamp(0.75).tierLabel)   // ratio 0.25
        assertEquals("中等", lamp(1.65).tierLabel)   // ratio 0.55
        assertEquals("强劲", lamp(2.7).tierLabel)    // ratio 0.9
        assertEquals("过载", lamp(4.5).tierLabel)
        // 低/中/高亮度差距拉开（旧 sqrt 时 0.25->0.5、1->1 挤在一起）
        assertTrue(lamp(2.7).level - lamp(0.75).level > 0.45f)
        assertTrue(lamp(0.75).level - lamp(0.15).level > 0.2f)
        // 电机转速/电铃频率高低档差距明显
        assertTrue(motorRevPerSec(1f) > motorRevPerSec(0.3f) * 3f)
        assertTrue(bellHzForLevel(1f) > bellHzForLevel(0.3f) * 2f)
        // 过载闪烁明暗差拉大
        var mn = 1f; var mx = 0f
        for (i in 0..90) {
            val a = warningFlashAlpha(i * 0.01f)
            mn = minOf(mn, a); mx = maxOf(mx, a)
        }
        assertTrue(mx - mn > 0.8f)
    }
}
