package com.circuitlab.app.recognition

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max

/**
 * 图片内容方向检测的纯逻辑（无 Android 依赖，可离线单测）。
 *
 * 背景实机案例：原图内容本身横置（EXIF 方向正常，截图/转发图常见），
 * 旧版只做 EXIF 摆正，横着的图直接送 OCR/AI，标号 S/S1/S2、R1/R2/R3
 * 全部读乱。本文件负责「四方向试探评分」的判定部分：
 * [OcrEngine] 对降采样图按 0/90/180/270 四个候选修正角各跑一次 OCR，
 * 把每方向的文本行样本（文字 + 文本行角度 + 置信度）交给这里评分，
 * 选文字最正的方向；把握不足时宁可不转（[OrientationReason.AMBIGUOUS] /
 * [OrientationReason.NO_TEXT]），由 UI 提供手动旋转兜底，绝不误转。
 *
 * 角度约定：修正角 correctionDegrees = 把图片顺时针旋转多少度后文字正向。
 * 文本行角度 angleDegrees = ML Kit 报告的文字阅读方向相对水平向右的
 * 顺时针夹角（-180..180，正向文字约 0，横置约 ±90，倒置约 180）。
 */
data class OcrLineSample(
    val text: String,
    val angleDegrees: Double? = null,
    val confidence: Double? = null
)

/** 某个候选修正角下的 OCR 探针结果。 */
data class OrientationProbe(
    val correctionDegrees: Int,
    val lines: List<OcrLineSample>
)

enum class OrientationReason {
    /** 0° 方向文字已正向，无需旋转。 */
    UPRIGHT,

    /** 四方向评分明确胜出，已按胜出修正角旋转。 */
    ROTATED_BY_OCR,

    /** 各方向都读不到足够文字，无法判断，不自动旋转（手动旋转兜底）。 */
    NO_TEXT,

    /** 有文字但各方向分数接近，把握不足，不自动旋转（手动旋转兜底）。 */
    AMBIGUOUS
}

data class OrientationDecision(
    /** 应顺时针旋转的度数：0/90/180/270。把握不足时恒为 0。 */
    val correctionDegrees: Int,
    val reason: OrientationReason,
    /** 各候选修正角的评分（便于日志/测试核对）。 */
    val scores: Map<Int, Double>
)

object ImageOrientation {

    /** 判定「读到了足够文字」的最低评分（约几个标号/一行短题干）。 */
    const val MIN_TEXT_SCORE = 6.0

    /** 0° 探针可直接判定正向（跳过其余三方向探针）的评分下限。 */
    private const val UPRIGHT_CONFIDENT_SCORE = 12.0

    /** 无角度信息时，0° 探针凭文字量直接判定正向的评分下限（长题干）。 */
    private const val UPRIGHT_NO_ANGLE_SCORE = 40.0

    private val circuitToken = Regex("""[RSVLA]\d""")
    private val keyword = Regex("电源|电阻|开关|电流|电压|电路|灯泡|变阻器|如图|所示")

    /**
     * 单方向 OCR 样本评分：可读文字越多、电路标号/关键词越多、文本行
     * 越接近水平正向，分越高。横置/倒置方向即使 ML Kit 勉强读出汉字，
     * 也会被角度因子大幅扣分；乱码符号扣分。
     */
    fun scoreLines(lines: List<OcrLineSample>): Double {
        var total = 0.0
        for (line in lines) {
            val text = line.text.trim()
            if (text.isEmpty()) continue
            var score = 0.0
            for (ch in text) {
                score += when {
                    ch in '\u4e00'..'\u9fff' -> 1.5
                    ch.isLetterOrDigit() -> 1.0
                    ch in "，。；：、,.=+-/()Ω°%∶" -> 0.2
                    ch.isWhitespace() -> 0.0
                    else -> -1.0 // □|~^ 等乱码/噪点符号
                }
            }
            // 电路标号（R1/S2/V1…）与电学术语是「读对了」的强信号
            score += circuitToken.findAll(text).count() * 3.0
            score += keyword.findAll(text).count() * 2.0
            val conf = line.confidence
            if (conf != null && conf > 0.0 && conf <= 1.0) {
                score *= 0.5 + 0.5 * conf
            }
            score *= angleFactor(line.angleDegrees)
            total += score
        }
        return total
    }

    /**
     * 文本行角度因子：0°（正向）=1，±90°（横置）≈0.1，180°（倒置）≈0.1。
     * 角度未知（null）按 1 处理，退化为纯文字量评分，不臆测。
     */
    fun angleFactor(angleDegrees: Double?): Double {
        if (angleDegrees == null || angleDegrees.isNaN()) return 1.0
        val c = cos(Math.toRadians(normalizeAngle(angleDegrees)))
        val upright = max(0.0, c)
        return 0.1 + 0.9 * upright * upright
    }

    /** 角度归一到 -180..180。 */
    fun normalizeAngle(degrees: Double): Double {
        var a = degrees % 360.0
        if (a > 180.0) a -= 360.0
        if (a <= -180.0) a += 360.0
        return a
    }

    /**
     * 0° 探针是否已可判定正向（省掉其余三方向 OCR，正常图片只跑一次）。
     * 要求文字量达标且文本行角度整体接近水平；无角度信息时要求
     * 文字量明显更高（长题干读得顺本身就是正向证据）。
     */
    fun isUprightConfident(lines: List<OcrLineSample>): Boolean {
        val score = scoreLines(lines)
        if (score < UPRIGHT_CONFIDENT_SCORE) return false
        val angled = lines.filter {
            it.text.isNotBlank() && it.angleDegrees != null &&
                !it.angleDegrees.isNaN()
        }
        if (angled.isEmpty()) return score >= UPRIGHT_NO_ANGLE_SCORE
        var weight = 0.0
        var weightedAbs = 0.0
        for (line in angled) {
            val w = line.text.trim().length.toDouble().coerceAtLeast(1.0)
            weight += w
            weightedAbs += w * abs(normalizeAngle(line.angleDegrees!!))
        }
        return weight > 0.0 && weightedAbs / weight <= 20.0
    }

    /**
     * 仅凭 0° 探针的文本行角度投票推修正角（四方向探针不可用时的兜底）。
     * 例：文字阅读方向约 +90°（内容被顺时针转了 90°）→ 修正角 270°
     * （逆时针转回）。主导角度桶权重不足 [dominantRatio] 时返回 null 不猜。
     */
    fun angleVoteCorrection(
        lines: List<OcrLineSample>,
        dominantRatio: Double = 0.6
    ): Int? {
        val buckets = mutableMapOf<Int, Double>()
        var total = 0.0
        for (line in lines) {
            val angle = line.angleDegrees ?: continue
            if (angle.isNaN() || line.text.isBlank()) continue
            val w = line.text.trim().length.toDouble().coerceAtLeast(1.0)
            // 角度桶：0/90/180/270（文字方向顺时针偏转量）
            val bucket = ((Math.round(normalizeAngle(angle) / 90.0).toInt() % 4) + 4) % 4 * 90
            buckets[bucket] = (buckets[bucket] ?: 0.0) + w
            total += w
        }
        // 文字量门槛用原始字符数：横置/倒置文字的评分已被角度因子
        // 折扣，不能再用评分挡投票（否则永远投不出来）
        if (total < 8.0) return null
        val (bucket, weight) = buckets.maxByOrNull { it.value } ?: return null
        if (weight / total < dominantRatio) return null
        return (360 - bucket) % 360
    }

    /**
     * 四方向探针评分选向。胜出方向必须明显优于 0° 与次优方向，
     * 否则判 [OrientationReason.AMBIGUOUS] 不旋转——误转一张本来正向的
     * 图比不转更糟（手动旋转按钮可兜底，误转却会让用户困惑）。
     */
    fun chooseCorrection(probes: List<OrientationProbe>): OrientationDecision {
        val scores = probes.associate {
            ((it.correctionDegrees % 360) + 360) % 360 to scoreLines(it.lines)
        }
        val zeroScore = scores[0] ?: 0.0
        val ranked = scores.entries.sortedByDescending { it.value }
        val best = ranked.firstOrNull()
            ?: return OrientationDecision(0, OrientationReason.NO_TEXT, scores)
        if (best.value < MIN_TEXT_SCORE) {
            return OrientationDecision(0, OrientationReason.NO_TEXT, scores)
        }
        if (best.key == 0) {
            return OrientationDecision(0, OrientationReason.UPRIGHT, scores)
        }
        val runnerUp = ranked.getOrNull(1)?.value ?: 0.0
        val beatsZero = best.value > zeroScore * 1.3 + 3.0
        val beatsRunnerUp = best.value > runnerUp * 1.15 + 2.0
        return if (beatsZero && beatsRunnerUp) {
            OrientationDecision(best.key, OrientationReason.ROTATED_BY_OCR, scores)
        } else {
            OrientationDecision(0, OrientationReason.AMBIGUOUS, scores)
        }
    }

    // ==================== 无文字时的线条方向启发式（只提示，不自动转） ====================

    /**
     * 深色像素网格的横/竖长线段统计。电路图导线横平竖直：正向图的
     * 长导线以横向为主，横置 90° 后长导线变竖向。但 90° 与 270°
     * 无法靠线条区分、个别电路本身竖向支路多，故本启发式只用于
     * UI 提示「可能横置，请手动旋转」，绝不据此自动旋转。
     */
    data class LineDirectionStats(
        val horizontalRunScore: Double,
        val verticalRunScore: Double
    )

    /**
     * 由二值网格（true=深色像素，行优先）计算横/竖长线段得分：
     * 每行/列中长度 >= [minRun] 的连续深色段按长度平方计分
     * （长导线权重远高于元件符号的短笔画）。
     */
    fun lineDirectionStats(
        dark: BooleanArray,
        width: Int,
        height: Int,
        minRun: Int = 8
    ): LineDirectionStats {
        if (width <= 0 || height <= 0 || dark.size < width * height) {
            return LineDirectionStats(0.0, 0.0)
        }
        var horizontal = 0.0
        for (y in 0 until height) {
            var run = 0
            for (x in 0 until width) {
                if (dark[y * width + x]) {
                    run++
                } else {
                    if (run >= minRun) horizontal += run.toDouble() * run
                    run = 0
                }
            }
            if (run >= minRun) horizontal += run.toDouble() * run
        }
        var vertical = 0.0
        for (x in 0 until width) {
            var run = 0
            for (y in 0 until height) {
                if (dark[y * width + x]) {
                    run++
                } else {
                    if (run >= minRun) vertical += run.toDouble() * run
                    run = 0
                }
            }
            if (run >= minRun) vertical += run.toDouble() * run
        }
        return LineDirectionStats(horizontal, vertical)
    }

    /** 竖向长线段明显占优 → 图面可能横置（仅提示，见上）。 */
    fun looksSideways(stats: LineDirectionStats): Boolean =
        stats.verticalRunScore > stats.horizontalRunScore * 2.0 &&
            stats.verticalRunScore > 0.0
}
