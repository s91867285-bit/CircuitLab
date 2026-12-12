package com.circuitlab.app.ui.lab

/**
 * 精修 P2 画布内提示（文档 4.5，关闭 L09）。
 *
 * 纯 Kotlin、无 Compose 依赖：LabScreen 只负责渲染与计时，
 * 「文案多长、活多久、什么时候算过期」全在这里判定并单测。
 *
 * 规则：
 * - 单行、≤[LAB_HINT_MAX_CHARS] 字，显示在画布顶部状态胶囊右侧，
 *   永不进入电路区域（旧画布内底部长提示条已删除）；
 * - 普通提示 [LAB_HINT_DISPLAY_MS] 后淡出；模式提示（放置/连线/待连）
 *   在模式存续期间常驻，模式一结束立即清掉；
 * - 每条提示带作用域与属主：选中被清除、导线取消选中、抽屉关闭时
 *   对应提示立即失效，杜绝「已选中电源」而选中已清除的过期文案；
 * - 「已适应视图」「网格已显示」等操作回显不再产生提示（调用方不发）。
 */
const val LAB_HINT_MAX_CHARS: Int = 24
const val LAB_HINT_DISPLAY_MS: Long = 3000L

/** 提示作用域：决定过期条件（见 [isLabHintStale]）。 */
enum class LabHintScope {
    /** 一次性信息（已连接、起始元件已删除等），3 秒淡出。 */
    TRANSIENT,

    /** 绑定某个元件的选中提示，选中清除/抽屉关闭即失效。 */
    SELECTION,

    /** 绑定某条导线的选中提示，取消选中/抽屉关闭即失效。 */
    WIRE_SELECTION,

    /** 放置模式提示，放置结束即失效。 */
    PLACING,

    /** 连线模式提示（「连线模式：拖动端子」），退出模式即失效。 */
    WIRING,

    /** 待连端子提示，待连状态结束即失效。属主编码为「元件id#A/B」。 */
    PENDING,

    /** 短路警告提示，故障存续期间常驻，解除即失效。 */
    WARNING
}

/**
 * 一条画布顶部提示。[token] 单调递增，计时器据此只清自己那条，
 * 新提示顶掉旧提示后旧计时不得误清。文案在构造时已钳到上限。
 */
data class LabHint(
    val text: String,
    val scope: LabHintScope,
    val ownerId: String? = null,
    val token: Long = 0L
) {
    /** 模式类提示在模式存续期间常驻；其余 3 秒淡出。 */
    val persistent: Boolean
        get() = scope == LabHintScope.PLACING ||
            scope == LabHintScope.WIRING ||
            scope == LabHintScope.PENDING ||
            scope == LabHintScope.WARNING
}

/** 构造提示：文案统一走 [shortenLabHint]，调用方写长了也不会盖电路。 */
fun makeLabHint(
    text: String,
    scope: LabHintScope = LabHintScope.TRANSIENT,
    ownerId: String? = null,
    token: Long = 0L
): LabHint = LabHint(shortenLabHint(text), scope, ownerId, token)

/** 压成单行并钳到 [LAB_HINT_MAX_CHARS] 字（超限尾部省略号，总长不超限）。 */
fun shortenLabHint(text: String): String {
    val singleLine = text.replace(Regex("\\s+"), " ").trim()
    if (singleLine.length <= LAB_HINT_MAX_CHARS) return singleLine
    return singleLine.take(LAB_HINT_MAX_CHARS - 1) + "…"
}

/**
 * 提示是否已过期。[pendingOwnerId] 与 [LabHint.ownerId] 同编码
 * （「元件id#A」或「元件id#B」），无待连端子时传 null。
 * 抽屉关闭清选中类提示由调用方在 sheet 关闭时处理（见 LabScreen）。
 */
fun isLabHintStale(
    hint: LabHint,
    selectedId: String?,
    selectedWireId: String?,
    placingActive: Boolean,
    wiringMode: Boolean,
    pendingOwnerId: String?,
    warningActive: Boolean = false
): Boolean = when (hint.scope) {
    LabHintScope.TRANSIENT -> false
    LabHintScope.SELECTION -> hint.ownerId == null || hint.ownerId != selectedId
    LabHintScope.WIRE_SELECTION -> hint.ownerId == null || hint.ownerId != selectedWireId
    LabHintScope.PLACING -> !placingActive
    LabHintScope.WIRING -> !wiringMode
    LabHintScope.PENDING -> hint.ownerId == null || hint.ownerId != pendingOwnerId
    LabHintScope.WARNING -> !warningActive
}

/** 待连端子属主编码（与 [isLabHintStale] 的 pendingOwnerId 对应）。 */
fun pendingHintOwner(componentId: String, isA: Boolean): String =
    "$componentId#${if (isA) "A" else "B"}"

/** 待连端子属主编码（序号版，含单刀双掷 C 端）。 */
fun pendingHintOwner(componentId: String, index: Int): String =
    "$componentId#${when (index) { 0 -> "A"; 2 -> "C"; else -> "B" }}"
