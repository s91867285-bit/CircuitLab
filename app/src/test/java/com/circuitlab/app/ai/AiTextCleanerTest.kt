package com.circuitlab.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** V12：AI 输出 LaTeX/Markdown 清洗（截图乱码回归）。 */
class AiTextCleanerTest {

    @Test
    fun screenshotLatexBecomesPlainText() {
        val raw = "之和（\$R_{总} = R_{L1} + R_{RP1}\$）、欧姆定律" +
            "（\$I = \\frac{U}{R_{总}}\$）以及串联分压原理"
        val cleaned = AiTextCleaner.clean(raw)
        assertEquals("之和（R总 = R_L1 + R_RP1）、欧姆定律（I = U/R总）以及串联分压原理", cleaned)
        assertFalse(cleaned.contains('$'))
        assertFalse(cleaned.contains('\\'))
    }

    @Test
    fun fracTimesAndSubscripts() {
        assertEquals("I=U/R", AiTextCleaner.clean("\$I=\\frac{U}{R}\$"))
        assertEquals("P=U×I", AiTextCleaner.clean("P=U \\times I"))
        assertEquals("U₁=2V，U₂=4V", AiTextCleaner.clean("\$U_1=2V，U_{2}=4V\$"))
        assertEquals("R₁+R₂", AiTextCleaner.clean("\$R_1+R_2\$"))
        assertEquals("(U₁+U₂)/R", AiTextCleaner.clean("\\frac{U_1+U_2}{R}"))
        assertEquals("10³", AiTextCleaner.clean("\$10^3\$"))
        assertEquals("x²", AiTextCleaner.clean("x^{2}"))
        assertEquals("√3", AiTextCleaner.clean("\\sqrt{3}"))
        assertEquals("R=5Ω", AiTextCleaner.clean("\$R=5\\Omega\$"))
        assertEquals("I≈0.27A", AiTextCleaner.clean("\$I\\approx0.27A\$"))
    }

    @Test
    fun markdownStrippedButMultiplicationKept() {
        assertEquals("结论：电流变小", AiTextCleaner.clean("**结论**：电流变小"))
        assertEquals("注意量程", AiTextCleaner.clean("## 注意量程"))
        assertEquals("公式 I=U/R", AiTextCleaner.clean("公式 `I=U/R`"))
        assertEquals("a*b*c 不变", AiTextCleaner.clean("a*b*c 不变"))
        assertEquals("看这里", AiTextCleaner.clean("[看这里](https://example.com)"))
    }

    @Test
    fun displayMathAndTextCommand() {
        assertEquals("R总=R₁+R₂", AiTextCleaner.clean("\$\$R_{总}=R_1+R_2\$\$"))
        assertEquals("U_L1 变小", AiTextCleaner.clean("\$U_{L1}\$ 变小"))
        assertEquals("总电阻", AiTextCleaner.clean("\\text{总电阻}"))
        assertEquals("I=U/R", AiTextCleaner.clean("\\(I=\\dfrac{U}{R}\\)"))
    }

    @Test
    fun plainTextUnchanged() {
        val plain = "电流变小，灯泡变暗。I=U/R，R总=R1+R2。"
        assertEquals(plain, AiTextCleaner.clean(plain))
        assertEquals("", AiTextCleaner.clean("  "))
    }

    @Test
    fun cleanAndLimitCutsAtSentenceEnd() {
        val long = "第一句结论先说清。" + "第二句补充理由说明为什么会这样变化。".repeat(10)
        val limited = AiTextCleaner.cleanAndLimit(long, 60)
        assertTrue(limited.length <= 61)
        assertTrue(limited.endsWith("。"))
        assertEquals("短句。", AiTextCleaner.cleanAndLimit("短句。", 60))
    }

    @Test
    fun paragraphsSplitLongRunOnAnswer() {
        // V13：无换行长回答按句拆段，不再一连串
        val raw = "结论是电流变小。因为总电阻变大了，根据 I=U/R 可知电流减小。" +
            "灯泡两端电压也随之减小，所以灯泡变暗。滑动变阻器分得的电压反而变大。" +
            "电流表示数减小，电压表示数要看它测的是哪一部分。"
        val paras = AiTextCleaner.paragraphs(raw)
        assertTrue(paras.size >= 2)
        assertTrue(paras.all { it.length <= 95 })
        assertEquals(raw, paras.joinToString(""))
    }

    @Test
    fun paragraphsKeepItemsSeparate() {
        val raw = "结论：灯变暗。\n1. 总电阻变大。\n2. 电流变小。\n所以灯泡变暗。"
        assertEquals(
            listOf("结论：灯变暗。", "1. 总电阻变大。", "2. 电流变小。", "所以灯泡变暗。"),
            AiTextCleaner.paragraphs(raw)
        )
    }

    @Test
    fun paragraphsShortAnswerUntouched() {
        assertEquals(
            listOf("电流变小，灯泡变暗。"),
            AiTextCleaner.paragraphs("电流变小，灯泡变暗。")
        )
        assertEquals(emptyList<String>(), AiTextCleaner.paragraphs("  "))
    }

    @Test
    fun terminalTermsBecomeSideNames() {
        assertEquals(
            "把 R1左端接到电源右端，电流 0.5A 不变",
            AiTextCleaner.clean("把 R1.A 接到电源 B 端，电流 0.5A 不变")
        )
        assertEquals(
            "公共端接通右下路",
            AiTextCleaner.clean("公共端接通 C 路")
        )
    }
}
