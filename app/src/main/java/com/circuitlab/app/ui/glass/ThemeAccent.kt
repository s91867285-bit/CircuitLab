package com.circuitlab.app.ui.glass

import android.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 主题强调色（移植自英语助手 ThemeAccent 的色板推导部分）。
 * 英语助手的全树换色遍历依赖 XML 视图树；CircuitLab 为 Compose，
 * 换色由 Compose 状态驱动，故只移植色板推导，玻璃控件读 [current]。
 */
data class AccentPalette(val accent: Int, val pressed: Int, val soft: Int, val onAccent: Int)


data class AccentPreset(val name: String, val color: Int)
data class ColorScheme(val name: String, val description: String, val colors: List<Int>, val appAccent: Int, val overlayAccent: Int)

object ThemeAccent {
    val DEFAULT_PALETTE = AccentPalette(
        accent = 0xFFF5B94C.toInt(), pressed = 0xFFFFC766.toInt(),
        soft = 0x24F5B94C, onAccent = 0xFF1A1204.toInt()
    )
    val PRESETS: List<AccentPreset> = listOf(
        AccentPreset("黄铜", 0xFFF5B94C.toInt()),
        AccentPreset("冰蓝", 0xFF6FB7FF.toInt()),
        AccentPreset("薄荷", 0xFF4FD1A1.toInt()),
        AccentPreset("樱粉", 0xFFFF8FB5.toInt()),
        AccentPreset("紫罗兰", 0xFFA78BFA.toInt()),
        AccentPreset("琥珀橙", 0xFFFF9F43.toInt()),
        AccentPreset("青绿", 0xFF2DD4BF.toInt()),
        AccentPreset("珊瑚红", 0xFFFF7A7A.toInt()),
        // V7.7 新增指定色
        AccentPreset("蒂芙尼蓝", 0xFF81D8D0.toInt()),
        AccentPreset("克莱因蓝", 0xFF002FA7.toInt()),
        AccentPreset("经典蓝", 0xFF0F4C81.toInt()),
        AccentPreset("活珊瑚", 0xFFFF6F61.toInt()),
        AccentPreset("洋红", 0xFFBB2649.toInt()),
        AccentPreset("蜜桃粉", 0xFFFFBE98.toInt()),
        // V7.7 配色组合单色
        AccentPreset("Nord深灰", 0xFF2E3440.toInt()),
        AccentPreset("Nord冰蓝", 0xFF88C0D0.toInt()),
        AccentPreset("Nord雾蓝", 0xFF81A1C1.toInt()),
        AccentPreset("Nord苔绿", 0xFFA3BE8C.toInt()),
        AccentPreset("Nord暖黄", 0xFFEBCB8B.toInt()),
        AccentPreset("莫兰迪灰褐", 0xFFB8A99A.toInt()),
        AccentPreset("莫兰迪奶咖", 0xFFC9B6A9.toInt()),
        AccentPreset("莫兰迪灰绿", 0xFF9CAF9F.toInt()),
        AccentPreset("莫兰迪灰蓝", 0xFF8F9BA8.toInt()),
        AccentPreset("莫兰迪米白", 0xFFE3D9CF.toInt()),
        AccentPreset("近白", 0xFFF5F5F5.toInt()),
        AccentPreset("炭黑", 0xFF1A1A1A.toInt()),
        AccentPreset("雾白", 0xFFF7F7F7.toInt()),
        AccentPreset("浅灰", 0xFFE5E5E5.toInt())
    )

    /** V7.7 一键配色方案：主色落应用主题、辅色落辅色强调。 */
    val COLOR_SCHEMES: List<ColorScheme> = listOf(
        ColorScheme(
            "Nord 冷静风", "应用 Nord冰蓝 · 辅色 Nord苔绿",
            listOf(0xFF2E3440.toInt(), 0xFF88C0D0.toInt(), 0xFF81A1C1.toInt(),
                0xFFA3BE8C.toInt(), 0xFFEBCB8B.toInt()),
            appAccent = 0xFF88C0D0.toInt(), overlayAccent = 0xFFA3BE8C.toInt()
        ),
        ColorScheme(
            "莫兰迪低饱和", "应用 莫兰迪奶咖 · 辅色 莫兰迪灰绿",
            listOf(0xFFB8A99A.toInt(), 0xFFC9B6A9.toInt(), 0xFF9CAF9F.toInt(),
                0xFF8F9BA8.toInt(), 0xFFE3D9CF.toInt()),
            appAccent = 0xFFC9B6A9.toInt(), overlayAccent = 0xFF9CAF9F.toInt()
        ),
        ColorScheme(
            "蓝配橙", "应用 活珊瑚 · 辅色 经典蓝",
            listOf(0xFF0F4C81.toInt(), 0xFFFF6F61.toInt(), 0xFFF5F5F5.toInt()),
            appAccent = 0xFFFF6F61.toInt(), overlayAccent = 0xFF0F4C81.toInt()
        ),
        ColorScheme(
            "黑白灰加亮色", "应用 活珊瑚 · 辅色 雾白",
            listOf(0xFF1A1A1A.toInt(), 0xFFF7F7F7.toInt(), 0xFFE5E5E5.toInt(),
                0xFFFF6F61.toInt()),
            appAccent = 0xFFFF6F61.toInt(), overlayAccent = 0xFFF7F7F7.toInt()
        )
    )

    val current: AccentPalette get() = paletteFor(AppSettings.current.accentColor)

    fun paletteFor(accentColor: Int): AccentPalette {
        val accent = accentColor or 0xFF000000.toInt()
        if (accent == DEFAULT_PALETTE.accent) return DEFAULT_PALETTE
        return AccentPalette(accent, lighten(accent), withAlpha(accent, 0x24), onAccentFor(accent))
    }

    private fun lighten(color: Int): Int {
        val hsv = FloatArray(3); Color.colorToHSV(color, hsv)
        hsv[1] = (hsv[1] * 0.85f).coerceIn(0f, 1f)
        hsv[2] = min(1f, hsv[2] * 1.06f + 0.02f)
        return Color.HSVToColor(hsv)
    }

    private fun onAccentFor(accent: Int): Int {
        val dark = 0xFF171208.toInt()
        return if (contrastRatio(accent, dark) >= contrastRatio(accent, Color.WHITE)) dark else Color.WHITE
    }

    private fun contrastRatio(a: Int, b: Int): Double {
        val la = relativeLuminance(a); val lb = relativeLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun relativeLuminance(color: Int): Double {
        fun channel(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(Color.red(color)) + 0.7152 * channel(Color.green(color)) +
            0.0722 * channel(Color.blue(color))
    }

    fun withAlpha(color: Int, alpha: Int): Int =
        (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)
}
