package com.circuitlab.app.ai

/**
 * AI 文本清洗（V12）：模型爱输出 LaTeX/Markdown（$R_{总}$、\frac{U}{R}、
 * \times、**加粗**），App 是纯文本渲染，原样显示就是乱码。
 * 提示词已明令禁止，这里再做客户端兜底：新回答入库前清洗，
 * 历史消息/旧讲解记录显示时同样清洗，不改存储原值。
 *
 * 转换口径（九年级能直接读）：
 * - $...$ / $$...$$ / \(...\) / \[...\] 去定界符留内容
 * - \frac{a}{b} -> a/b（分母/分子是多项式时加括号，如 (U1+U2)/R）
 * - \times -> ×，\div -> ÷，\cdot -> ·，\pm -> ±，\approx -> ≈，
 *   \le/\ge/\neq -> ≤/≥/≠，\Omega -> Ω，\Delta -> Δ，\sqrt{x} -> √x
 * - _{...} 下标：能转 Unicode 下标就转（R₁、U₂、Iₐ），
 *   中文下标直接拼（R_{总} -> R总），其余保留下划线（U_L1、R_RP1）
 * - ^{...} 上标同理（10^3 -> 10³，x^2 -> x²）
 * - \text{...}/\mathrm{...} 等去命令留内容，\left/\right 等直接删
 * - Markdown：加粗/斜体/行内代码去标记，# 标题去 #，
 *   [文字](链接) 只留文字，``` 代码围栏去掉，> 引用去 >
 * 纯函数、无 Android 依赖，可单测。
 */
object AiTextCleaner {

    fun clean(raw: String): String {
        if (raw.isBlank()) return raw.trim()
        var s = raw.replace("\r\n", "\n").replace('\r', '\n')

        // 代码围栏整行去掉（```json 等），行内代码去反引号
        s = s.replace(Regex("(?m)^\\s*```[^\\n]*$"), "")
        s = s.replace(Regex("`([^`\\n]+)`"), "$1")

        // LaTeX 定界符
        s = s.replace("$$", "").replace("\\[", "").replace("\\]", "")
            .replace("\\(", "").replace("\\)", "")
        s = s.replace(Regex("\\$([^$\\n]+)\\$"), "$1")
        s = s.replace("$", "")

        // \frac / \dfrac / \tfrac：迭代处理嵌套（由内向外靠重复匹配）
        repeat(6) {
            val next = FRAC_REGEX.replace(s) { m ->
                val num = m.groupValues[1].trim()
                val den = m.groupValues[2].trim()
                "${wrapIfCompound(num)}/${wrapIfCompound(den)}"
            }
            if (next == s) return@repeat
            s = next
        }
        // \sqrt{x} -> √x（多项式加括号），\sqrt x -> √x
        s = SQRT_BRACE_REGEX.replace(s) { m ->
            val inner = m.groupValues[1].trim()
            if (inner.length > 1 && !inner.all { it.isDigit() }) "√($inner)" else "√$inner"
        }
        s = s.replace(Regex("\\\\sqrt\\s+"), "√")

        // \text{...} 等包裹命令去壳留内容
        repeat(4) {
            val next = WRAP_CMD_REGEX.replace(s) { it.groupValues[1] }
            if (next == s) return@repeat
            s = next
        }

        // 常见符号命令（长名优先，避免 \le 吃掉 \left 的头等误伤靠词界）
        for ((cmd, sym) in SYMBOL_COMMANDS) {
            s = s.replace(Regex("\\\\$cmd(?![a-zA-Z])"), sym)
        }
        // 尺寸/间距命令直接删：\left \right \big \Bigg \, \; \quad 等
        s = s.replace(
            Regex("\\\\(left|right|big|Big|bigg|Bigg|displaystyle|limits|quad|qquad|enspace|thinspace)(?![a-zA-Z])"),
            ""
        )
        s = s.replace(Regex("\\\\[,;:! ]"), " ")
        // 转义字符还原
        s = s.replace("\\%", "%").replace("\\&", "&").replace("\\#", "#")
            .replace("\\{", "{").replace("\\}", "}").replace("\\_", "_")
        // 残余未知命令 \foo 删命令名留后面内容（宁可少个词不留乱码）
        s = s.replace(Regex("\\\\[a-zA-Z]+"), "")

        // 上下标：_{...} / _x 与 ^{...} / ^x
        s = SUB_BRACE_REGEX.replace(s) { subscript(it.groupValues[1].trim()) }
        s = SUP_BRACE_REGEX.replace(s) { superscript(it.groupValues[1].trim()) }
        s = SUB_SINGLE_REGEX.replace(s) { subscript(it.groupValues[1]) }
        s = SUP_SINGLE_REGEX.replace(s) { superscript(it.groupValues[1]) }
        // 清理公式里剩下的花括号
        s = s.replace("{", "").replace("}", "")

        // Markdown 标记
        s = s.replace(Regex("\\*\\*([^*\\n]+)\\*\\*"), "$1")
        s = s.replace(Regex("__([^_\\n]+)__"), "$1")
        // 斜体要求星号内侧无空格，避免误伤 a*b*c 这类乘法写法
        s = s.replace(
            Regex("(?<![A-Za-z0-9*])\\*(\\S(?:[^\\*\\n]*\\S)?)\\*(?![A-Za-z0-9*])"), "$1"
        )
        s = s.replace(Regex("~~([^~\\n]+)~~"), "$1")
        s = s.replace(Regex("\\[([^\\]\\n]+)\\]\\([^)\\n]*\\)"), "$1")
        s = s.replace(Regex("(?m)^\\s{0,3}#{1,6}\\s+"), "")
        s = s.replace(Regex("(?m)^\\s*>\\s?"), "")
        // 表格分隔行 |---|---| 整行删，其余行竖线换空格
        s = s.replace(Regex("(?m)^\\s*\\|[\\s:|-]+\\|\\s*$"), "")
        s = s.replace("|", " ")

        // 端子术语兜底（V15）：A端/B端/C端、标号.A 等改易懂说法，
        // 提示词已禁止，模型仍写时客户端替换（不误伤电流单位 A）
        s = s.replace(Regex("([A-Za-z][A-Za-z0-9]*)\\.A(?![A-Za-z0-9])"), "$1左端")
        s = s.replace(Regex("([A-Za-z][A-Za-z0-9]*)\\.B(?![A-Za-z0-9])"), "$1右端")
        s = s.replace(Regex("([A-Za-z][A-Za-z0-9]*)\\.C(?![A-Za-z0-9])"), "$1右下端")
        s = s.replace(Regex("A\\s*端"), "左端")
            .replace(Regex("B\\s*端"), "右端")
            .replace(Regex("C\\s*端"), "右下端")
            .replace(Regex("A\\s*—\\s*B\\s*路"), "左—右路")
            .replace(Regex("A\\s*—\\s*C\\s*路"), "公共端—右下路")
            .replace(Regex("(?<![A-Za-z])B\\s*路"), "右上路")
            .replace(Regex("(?<![A-Za-z])C\\s*路"), "右下路")

        s = s.replace(Regex("\\s+([，。；：、])"), "$1")
        s = s.replace(Regex("(?<=[\\u4e00-\\u9fff])\\s+(?=[\\u4e00-\\u9fff])"), "")

        // 空白整理：行尾空格、连续空行最多一个、公式两侧多余空格
        s = s.lines().joinToString("\n") { it.trimEnd() }
        s = s.replace(Regex("\n{3,}"), "\n\n")
        s = s.replace(Regex("[ \\t]{2,}"), " ")
        // 公式符号两侧空格收紧：U × I -> U×I，U / R -> U/R
        s = s.replace(Regex("\\s*([×÷])\\s*"), "$1")
        return s.trim()
    }

    /**
     * 清洗并分段（V13）：AI 回答常是一连串长段落，显示时拆成
     * 好读的段落列表——已有空行/换行保留；「1.」「一、」「- 」等
     * 条目各自成段；无换行的长段落按句拆，每段最多约 2 句/90 字。
     * 短回答原样一段，不硬拆。纯函数，可单测。
     */
    fun paragraphs(raw: String): List<String> {
        val cleaned = clean(raw)
        if (cleaned.isBlank()) return emptyList()
        val blocks = mutableListOf<String>()
        for (line in cleaned.lines()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            // 条目行（1. / 1、/ 一、/ - / •）各自成段；
            // 普通行并入上一段（模型硬换行不等于新段落），
            // 但上一段已是条目时普通行另起一段，避免条目被续写吞掉
            val isItem = ITEM_LINE_REGEX.containsMatchIn(t)
            val prevIsItem = blocks.lastOrNull()?.let {
                ITEM_LINE_REGEX.containsMatchIn(it)
            } == true
            if (blocks.isEmpty() || isItem || prevIsItem) {
                blocks += t
            } else {
                blocks[blocks.lastIndex] = blocks.last() + t
            }
        }
        return blocks.flatMap { splitLongBlock(it) }
    }

    /** 长段落按句拆：累计到约 90 字或 2 句就断段，条目段不拆。 */
    private fun splitLongBlock(block: String): List<String> {
        if (block.length <= 90 || ITEM_LINE_REGEX.containsMatchIn(block)) {
            return listOf(block)
        }
        val sentences = SENTENCE_REGEX.findAll(block).map { it.value.trim() }
            .filter { it.isNotEmpty() }.toList()
        if (sentences.size <= 2) return listOf(block)
        val out = mutableListOf<String>()
        var cur = ""
        var count = 0
        for (sentence in sentences) {
            if (cur.isNotEmpty() && (count >= 2 || cur.length + sentence.length > 90)) {
                out += cur
                cur = ""
                count = 0
            }
            cur += sentence
            count++
        }
        if (cur.isNotEmpty()) out += cur
        return out.ifEmpty { listOf(block) }
    }

    private val ITEM_LINE_REGEX =
        Regex("^\\s*(\\d{1,2}[.、)]|[一二三四五六七八九十]+、|[-•·])\\s*\\S")
    private val SENTENCE_REGEX = Regex("[^。！？；]+[。！？；]?")

    /**
     * 清洗并限长：超长时在句末标点处截断（不腰斩半句），
     * 实在找不到标点才硬截加省略号。六步讲解每步限长用。
     */
    fun cleanAndLimit(raw: String, maxChars: Int): String {
        val s = clean(raw)
        if (s.length <= maxChars) return s
        val head = s.take(maxChars)
        val cut = head.lastIndexOfAny(charArrayOf('。', '；', '！', '？', '\n'))
        return if (cut >= maxChars / 2) head.take(cut + 1).trim() else head.trim() + "…"
    }

    private fun wrapIfCompound(part: String): String =
        if (part.any { it in "+-*/=<>≤≥" } && !part.startsWith("(")) "($part)" else part

    private fun subscript(content: String): String {
        if (content.isEmpty()) return ""
        // 全可转 Unicode 下标（数字/符号/部分字母）
        if (content.all { it in SUBSCRIPT_MAP }) {
            return content.map { SUBSCRIPT_MAP.getValue(it) }.joinToString("")
        }
        // 中文下标直接拼：R_{总} -> R总
        if (content.all { it.code in 0x4E00..0x9FFF }) return content
        // 其余保留下划线纯文本：U_{L1} -> U_L1
        return "_$content"
    }

    private fun superscript(content: String): String {
        if (content.isEmpty()) return ""
        if (content.all { it in SUPERSCRIPT_MAP }) {
            return content.map { SUPERSCRIPT_MAP.getValue(it) }.joinToString("")
        }
        if (content.all { it.code in 0x4E00..0x9FFF }) return content
        return "^$content"
    }

    // 分子分母允许一层嵌套花括号（如 \frac{U}{R_{总}}）
    private val FRAC_REGEX =
        Regex("\\\\[dt]?frac\\s*\\{((?:[^{}]|\\{[^{}]*\\})*)\\}\\s*\\{((?:[^{}]|\\{[^{}]*\\})*)\\}")
    private val SQRT_BRACE_REGEX = Regex("\\\\sqrt\\s*\\{([^{}]*)\\}")
    private val WRAP_CMD_REGEX =
        Regex("\\\\(?:text|mathrm|mathbf|mathit|operatorname|mbox|textbf|textit)\\s*\\{([^{}]*)\\}")
    private val SUB_BRACE_REGEX = Regex("_\\{([^{}]*)\\}")
    private val SUP_BRACE_REGEX = Regex("\\^\\{([^{}]*)\\}")
    // 单字符下标只认数字/字母，避免误伤 snake_case 之类普通下划线词：
    // 前面必须是字母或右括号，后面跟的单字符后不能再接字母数字下划线
    private val SUB_SINGLE_REGEX = Regex("(?<=[A-Za-z)）])_([0-9])(?![0-9A-Za-z_])")
    private val SUP_SINGLE_REGEX = Regex("(?<=[A-Za-z0-9)）])\\^([0-9+-])(?![0-9A-Za-z_])")

    private val SYMBOL_COMMANDS: List<Pair<String, String>> = listOf(
        "times" to "×", "div" to "÷", "cdot" to "·", "pm" to "±",
        "mp" to "∓", "approx" to "≈", "leq" to "≤", "le" to "≤",
        "geq" to "≥", "ge" to "≥", "neq" to "≠", "ne" to "≠",
        "Omega" to "Ω", "omega" to "ω", "Delta" to "Δ", "delta" to "δ",
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "theta" to "θ",
        "lambda" to "λ", "mu" to "μ", "pi" to "π", "rho" to "ρ",
        "infty" to "∞", "propto" to "∝", "degree" to "°", "circ" to "°",
        "rightarrow" to "→", "to" to "→", "Rightarrow" to "⇒",
        "uparrow" to "↑", "downarrow" to "↓", "therefore" to "∴",
        "because" to "∵", "angle" to "∠", "parallel" to "∥",
        "perp" to "⊥", "sim" to "∼", "cong" to "≌", "triangle" to "△"
    )

    private val SUBSCRIPT_MAP: Map<Char, Char> = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
        'a' to 'ₐ', 'e' to 'ₑ', 'h' to 'ₕ', 'i' to 'ᵢ', 'j' to 'ⱼ',
        'k' to 'ₖ', 'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ', 'o' to 'ₒ',
        'p' to 'ₚ', 'r' to 'ᵣ', 's' to 'ₛ', 't' to 'ₜ', 'u' to 'ᵤ',
        'v' to 'ᵥ', 'x' to 'ₓ'
    )

    private val SUPERSCRIPT_MAP: Map<Char, Char> = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
        'a' to 'ᵃ', 'b' to 'ᵇ', 'c' to 'ᶜ', 'd' to 'ᵈ', 'e' to 'ᵉ',
        'i' to 'ⁱ', 'n' to 'ⁿ', 'o' to 'ᵒ', 'r' to 'ʳ', 's' to 'ˢ',
        't' to 'ᵗ', 'u' to 'ᵘ', 'v' to 'ᵛ', 'x' to 'ˣ'
    )
}
