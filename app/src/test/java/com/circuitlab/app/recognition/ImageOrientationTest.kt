package com.circuitlab.app.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 图片翻正纯逻辑离线测试：给定 OCR 文本行样本（文字 + 角度），
 * 四方向评分须选对修正角；无文字/分数接近时不误转。
 * 角度约定：文本行角度为阅读方向顺时针偏转（正向约 0、横置约 ±90、
 * 倒置约 180）；修正角为把图片顺时针旋转多少度后文字正向。
 */
class ImageOrientationTest {

    private fun lines(angle: Double, vararg texts: String): List<OcrLineSample> =
        texts.map { OcrLineSample(it, angleDegrees = angle, confidence = 0.9) }

    private val labelTexts = arrayOf("R1", "R2", "R3", "S S1 S2", "电源电压6V")

    @Test fun uprightTextScoresHigherThanSideways() {
        val upright = ImageOrientation.scoreLines(lines(0.0, *labelTexts))
        val sideways = ImageOrientation.scoreLines(lines(90.0, *labelTexts))
        val upsideDown = ImageOrientation.scoreLines(lines(180.0, *labelTexts))
        assertTrue(upright > sideways * 3)
        assertTrue(upright > upsideDown * 3)
        assertTrue(ImageOrientation.isUprightConfident(lines(2.0, *labelTexts)))
        assertFalse(ImageOrientation.isUprightConfident(lines(90.0, *labelTexts)))
        assertFalse(ImageOrientation.isUprightConfident(emptyList()))
    }

    @Test fun angleFactorAndVote() {
        assertEquals(1.0, ImageOrientation.angleFactor(0.0), 1e-9)
        assertTrue(ImageOrientation.angleFactor(90.0) < 0.2)
        assertTrue(ImageOrientation.angleFactor(180.0) < 0.2)
        assertEquals(1.0, ImageOrientation.angleFactor(null), 1e-9)
        // 内容被顺时针转 90°（文字方向 +90）-> 逆时针转回，修正角 270
        assertEquals(270, ImageOrientation.angleVoteCorrection(lines(88.0, *labelTexts)))
        // 内容被逆时针转 90°（文字方向 -90）-> 修正角 90
        assertEquals(90, ImageOrientation.angleVoteCorrection(lines(-92.0, *labelTexts)))
        // 倒置 -> 修正角 180
        assertEquals(180, ImageOrientation.angleVoteCorrection(lines(179.0, *labelTexts)))
        // 正向 -> 0
        assertEquals(0, ImageOrientation.angleVoteCorrection(lines(1.0, *labelTexts)))
        // 角度互相矛盾 -> 不猜
        val mixed = lines(0.0, "R1 R2") + lines(90.0, "S1 S2")
        assertNull(ImageOrientation.angleVoteCorrection(mixed))
        assertNull(ImageOrientation.angleVoteCorrection(emptyList()))
    }

    /** 四方向探针：只有正确修正角下文字正向可读，其余方向角度偏转/乱码。 */
    private fun probesFor(correctCorrection: Int): List<OrientationProbe> =
        listOf(0, 90, 180, 270).map { deg ->
            if (deg == correctCorrection) {
                OrientationProbe(deg, lines(0.0, *labelTexts))
            } else {
                // 转错方向：文字仍偏转，且 OCR 多出乱码、丢标号
                val residual = ((correctCorrection - deg + 540) % 360 - 180).toDouble()
                OrientationProbe(
                    deg,
                    lines(residual, "R□", "S|", "电源□□")
                )
            }
        }

    @Test fun chooseCorrectionForSidewaysAndUpsideDown() {
        // 原图横置（需顺时针转 90 翻正）
        val cw = ImageOrientation.chooseCorrection(probesFor(90))
        assertEquals(90, cw.correctionDegrees)
        assertEquals(OrientationReason.ROTATED_BY_OCR, cw.reason)
        // 原图横置另一侧（需顺时针转 270，即逆时针 90）
        val ccw = ImageOrientation.chooseCorrection(probesFor(270))
        assertEquals(270, ccw.correctionDegrees)
        assertEquals(OrientationReason.ROTATED_BY_OCR, ccw.reason)
        // 原图倒置
        val upside = ImageOrientation.chooseCorrection(probesFor(180))
        assertEquals(180, upside.correctionDegrees)
        assertEquals(OrientationReason.ROTATED_BY_OCR, upside.reason)
        // 原图正向：不转
        val upright = ImageOrientation.chooseCorrection(probesFor(0))
        assertEquals(0, upright.correctionDegrees)
        assertEquals(OrientationReason.UPRIGHT, upright.reason)
    }

    @Test fun noTextDoesNotRotate() {
        val decision = ImageOrientation.chooseCorrection(
            listOf(0, 90, 180, 270).map {
                OrientationProbe(it, lines(0.0, "□□", "|~"))
            }
        )
        assertEquals(0, decision.correctionDegrees)
        assertEquals(OrientationReason.NO_TEXT, decision.reason)
        val empty = ImageOrientation.chooseCorrection(emptyList())
        assertEquals(0, empty.correctionDegrees)
        assertEquals(OrientationReason.NO_TEXT, empty.reason)
    }

    @Test fun ambiguousScoresDoNotRotate() {
        // 0° 已读得不错，90° 只略高一点：把握不足，不误转
        val decision = ImageOrientation.chooseCorrection(
            listOf(
                OrientationProbe(0, lines(0.0, *labelTexts)),
                OrientationProbe(90, lines(0.0, *labelTexts, "A")),
                OrientationProbe(180, lines(180.0, *labelTexts)),
                OrientationProbe(270, lines(-90.0, *labelTexts))
            )
        )
        assertEquals(0, decision.correctionDegrees)
        assertEquals(OrientationReason.AMBIGUOUS, decision.reason)
    }

    @Test fun circuitTokensBoostScore() {
        val withLabels = ImageOrientation.scoreLines(lines(0.0, "R1 S2 V1"))
        val plain = ImageOrientation.scoreLines(lines(0.0, "XY ZW Q1"))
        assertTrue(withLabels > plain)
    }

    @Test fun lineDirectionHeuristicOnlySuggestsSideways() {
        // 正向电路：三条长横线（导线）
        val w = 100
        val h = 60
        val horizontal = BooleanArray(w * h)
        for (y in listOf(10, 30, 50)) {
            for (x in 5 until 95) horizontal[y * w + x] = true
        }
        val statsH = ImageOrientation.lineDirectionStats(horizontal, w, h)
        assertTrue(statsH.horizontalRunScore > statsH.verticalRunScore)
        assertFalse(ImageOrientation.looksSideways(statsH))
        // 横置后：长线变竖线
        val vertical = BooleanArray(w * h)
        for (x in listOf(20, 50, 80)) {
            for (y in 5 until 55) vertical[y * w + x] = true
        }
        val statsV = ImageOrientation.lineDirectionStats(vertical, w, h)
        assertTrue(statsV.verticalRunScore > statsV.horizontalRunScore)
        assertTrue(ImageOrientation.looksSideways(statsV))
        // 空图不提示
        assertFalse(
            ImageOrientation.looksSideways(
                ImageOrientation.lineDirectionStats(BooleanArray(w * h), w, h)
            )
        )
    }
}
