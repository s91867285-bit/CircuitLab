package com.circuitlab.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 设计令牌：全应用唯一的颜色 / 间距 / 圆角 / 字号 / 触控 / 线宽来源。
 * V20 按 FlClash（Material You 圆润）档位复刻：外层容器 28dp、内卡
 * 24dp、小件 16dp、卡间距 14–16dp、页边距 16dp、大标题左对齐粗体；
 * 配色仍为深夜词典（深墨蓝 + 黄铜/青绿），功能与文案不变。
 *
 * 约定（硬性下限，改令牌时不得突破）：
 * - 字号一律 ≥12sp（[Type.caption] 为最小档）；
 * - 可点击区域一律 ≥44dp（[Touch.min]），常用行高 [Touch.comfortable]；
 * - 标题栏 56dp（[Touch.topBar]）；电路导线线宽 2dp（[Stroke.wire]），
 *   供画布/图例统一取用，不在各页面写死。
 * 玻璃与 28 主题色体系不在本令牌管辖内（ui/glass 原样保留），
 * 这里只沉淀内容层的静态色板与度量；主题强调色仍走
 * AppSettings.accentColor 订阅（rememberAccentColor）。
 */
object Tokens {

    /** 内容层色板：深墨蓝底 + 青绿/冰蓝/黄铜点缀（与旧 LabColors 同值）。 */
    object Colors {
        val Background = Color(0xFF0A0F1E)
        val Surface = Color(0xFF131A2C)
        val SurfaceVariant = Color(0xFF1A2238)
        val Outline = Color(0xFF2A3550)
        val Primary = Color(0xFF4FD1A1)      // 电流青绿
        val Secondary = Color(0xFF9CC3FF)    // 冰蓝
        val Accent = Color(0xFFF5B94C)       // 黄铜（灯泡/强调）
        val Danger = Color(0xFFFF7A7A)
        // ---- 精修 P2 视觉状态词表（4.5）：全画布/图例/底栏共用，不再散写 ----
        /** 选中：青蓝描边（元件外框、选中导线、吸附目标、模式高亮）。 */
        val Selected = Color(0xFF38BDF8)
        /** 警告橙：只用于警告/过载/待连端子，禁止用于选中与未连接状态。 */
        val Warning = Color(0xFFFF9F43)
        /** 导线未通电 / 已连接但无电流：灰蓝。 */
        val WireIdle = Color(0xFF9FB2CC)
        /** 导线通电：青绿。 */
        val WireLive = Color(0xFF35C4B5)
        /** 灯泡亮度暖黄（内填充+柔光，超额定改 [Warning]）。 */
        val LampWarm = Color(0xFFFFC766)
        /** 开关闭合：琥珀闸刀+底座（与通电导线青绿、未通电灰蓝都不同）。 */
        val SwitchClosed = Color(0xFFFFB020)
        /** 开关断开：紫色闸刀+底座，一眼与闭合/导线分清。 */
        val SwitchOpen = Color(0xFFC792FF)
        /** 电路画布底色。 */
        val CanvasBackground = Color(0xFF0D1526)
        val TextPrimary = Color(0xFFEEF1F8)
        val TextSecondary = Color(0xFFA3ADC4)
        val TextTertiary = Color(0xFF7B86A0)
        /** 选中胶囊/徽标的半透明底（叠在 Surface 上）。 */
        val SelectedContainer = Color(0xFF22304F)
        // ---- 精修 P4（L18）：实验室页存量散色收编，色值与原直写一致，视觉不回归 ----
        /** Snackbar 浮层底（实验室页底部提示条）。 */
        val SnackbarSurface = Color(0xFF1E2A44)
        /** 对话框/引导卡/工具箱符号衬底（略亮于 Surface 的卡面）。 */
        val CardSurface = Color(0xFF131C30)
        /** 画布状态胶囊底（近黑墨蓝，叠 alpha 用）。 */
        val StatusPillSurface = Color(0xFF0B1220)
        /** 分析页当前步卡底（略亮于 Surface，第三轮审计收编散色）。 */
        val StepCurrentSurface = Color(0xFF16223C)
        /** 实验室抽屉渐变顶色（第三轮审计收编散色，色值不变）。 */
        val SheetSurfaceTop = Color(0xFF1B2742)
    }

    /** 间距阶梯：只允许取这几档，页面边距统一 [page]。 */
    object Spacing {
        val xs = 4.dp
        val sm = 8.dp
        val md = 14.dp
        val lg = 16.dp
        val xl = 20.dp
        val xxl = 24.dp
        /** 页面左右边距（FlClash 档 16dp）。 */
        val page = 16.dp
        /** 卡片间距（FlClash 档 12–16dp，取 14）。 */
        val card = 14.dp
        /** 底部悬浮胶囊（68dp）+ 上下各 16dp 的页面底部留白。 */
        val bottomClearance = 100.dp
    }

    /** FlClash 圆角档：小件/芯片内层 16、内卡 24、外层容器/弹窗 28。 */
    object Radius {
        val sm = 16.dp
        val md = 24.dp
        val lg = 28.dp
        val xl = 32.dp
        val pill = 999.dp
    }

    /** 字号阶梯：最小 12sp；正文 14sp 起，说明文字不得小于 caption。 */
    object Type {
        val caption = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)
        val bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp)
        val body = TextStyle(fontSize = 14.sp, lineHeight = 21.sp)
        val bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp)
        val title = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
        val titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold)
        /** FlClash 式大标题：左对齐、32sp 特粗。 */
        val headline = TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraBold)
    }

    object Touch {
        /** 可点击区域最小边长（硬性下限）。 */
        val min = 44.dp
        /** 列表行/按钮的舒适高度（FlClash 圆润大按钮档）。 */
        val comfortable = 52.dp
        /** 标题栏高度。 */
        val topBar = 64.dp
        /** 底部悬浮胶囊导航高度（不含 navigationBars 安全区）。 */
        val bottomNav = 68.dp
        val icon = 24.dp
        val iconLarge = 30.dp
    }

    object Stroke {
        val hairline = 1.dp
        /** 电路导线/连接线统一线宽。 */
        val wire = 2.dp
        val emphasis = 2.dp
        /** 选中描边（精修 4.5：2dp 青蓝 + 8dp 圆角外框）。 */
        val selected = 2.dp
    }
}

/**
 * 文本格式工具：数值与单位之间统一用不换行空格（U+00A0）连接，
 * 保证「3.0 V」永不被断行拆开；数值格式全应用一处定义。
 */
object LabTextFormat {

    /** 不换行空格。 */
    const val NBSP: String = "\u00A0"

    /**
     * 统一数值格式：非有限值显示「—」；整数不带小数；
     * 其余最多保留 2 位小数并去掉尾随零（如 0.50 -> 0.5）。
     * [decimals] 非空时固定保留该位数（如电流表读数固定 2 位）。
     */
    fun number(value: Double, decimals: Int? = null): String {
        if (value.isNaN() || value.isInfinite()) return "—"
        if (decimals != null) {
            return String.format(Locale.US, "%.${decimals.coerceIn(0, 6)}f", value)
        }
        val rounded = value.roundToLong()
        if (abs(value - rounded) < 1e-9 && abs(value) < 1e15) return rounded.toString()
        val text = String.format(Locale.US, "%.2f", value)
            .trimEnd('0').trimEnd('.')
        return if (text.isEmpty() || text == "-0") "0" else text
    }

    fun number(value: Float, decimals: Int? = null): String = number(value.toDouble(), decimals)

    /** 数值 + 不换行空格 + 单位，如 `3\u00A0V`、`0.5\u00A0A`、`10\u00A0Ω`。 */
    fun valueUnit(value: Double, unit: String, decimals: Int? = null): String =
        if (unit.isBlank()) number(value, decimals) else number(value, decimals) + NBSP + unit

    fun valueUnit(value: Float, unit: String, decimals: Int? = null): String =
        valueUnit(value.toDouble(), unit, decimals)

    /** 已是文本的数值（如 AI 返回的读数）同样走不换行空格拼接。 */
    fun valueUnit(value: String, unit: String): String {
        val v = value.trim()
        return if (v.isEmpty() || unit.isBlank()) v else v + NBSP + unit
    }

    // 初中电学常用量：单位符号只在这里写一遍，页面不得手拼。
    fun volts(value: Double, decimals: Int? = null): String = valueUnit(value, "V", decimals)
    fun amps(value: Double, decimals: Int? = null): String = valueUnit(value, "A", decimals)
    fun ohms(value: Double, decimals: Int? = null): String = valueUnit(value, "Ω", decimals)
    fun watts(value: Double, decimals: Int? = null): String = valueUnit(value, "W", decimals)
    fun percent(ratio: Double): String = valueUnit(ratio * 100.0, "%", decimals = 0)

    /** 数量徽标：0 不显示由调用方决定；超过 99 显示 99+。 */
    fun countBadge(count: Int): String = when {
        count <= 0 -> "0"
        count > 99 -> "99+"
        else -> count.toString()
    }

    /**
     * 密钥掩码显示：只露首尾各至多 3 位，中间固定 6 个圆点，
     * 不泄露真实长度；空密钥显示「未配置」。
     */
    fun maskSecret(secret: String): String {
        val s = secret.trim()
        if (s.isEmpty()) return "未填写"
        if (s.length <= 6) return "••••••"
        return s.take(3) + "••••••" + s.takeLast(3)
    }
}
