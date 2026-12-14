package com.circuitlab.app.recognition

import com.circuitlab.app.domain.model.Circuit

/**
 * 图片识别模块接口（OcrEngine ML Kit OCR + AiCircuitParser AI 视觉解析）。
 * 无 AI Key 时如实提示，不编造。
 *
 * 原则：不能只依赖 OCR；电路结构由独立拓扑解析产出；
 * 不确定部分以低 confidence 标记并要求用户确认，禁止编造连接关系。
 */
data class RecognizedText(val text: String, val confidence: Double)

/**
 * 识别模式：
 * - [PROBLEM] 题目模式：提取题干/已知条件/所求量 + 电路结构；
 * - [CIRCUIT_ONLY] 只认电路模式：图片只有电路图（无题干）时只识别元件、
 *   连接与标称数值，[RecognitionResult.problemText] / knownConditions /
 *   askedQuantities 恒为空，不因「未提供题目文字」产生不确定提示；
 * - [PHYSICAL] 实物图模式：图片是实物连接图（干电池、刀闸开关、滑动变阻器
 *   A/B/C/D 接线柱与滑片 P、电流表/电压表实物表盘与量程接线柱、灯座灯泡、
 *   导线逐根连接实物），按实物外形与实际接线柱识别拓扑、量程与滑片接入段；
 *   与 [PROBLEM] 同样保留题干/已知条件/所求量（实物图常带题干，如测小灯泡
 *   额定功率），不清空、不滤题干类不确定提示。
 * 三种模式下提示词都先判断图片是电路图符号图还是实物连接图：用户选错模式
 * 时（如题目模式拍到实物图）仍按实物规则识别连接，只受该模式题干取舍约束。
 */
enum class RecognitionMode { PROBLEM, CIRCUIT_ONLY, PHYSICAL }

data class RecognitionResult(
    val problemText: String,
    val knownConditions: List<String>,
    val askedQuantities: List<String>,
    val circuit: Circuit?,
    /** 无法确定的部分说明，UI 必须展示并引导用户手动修正。 */
    val uncertainties: List<String>,
    /**
     * AI 回复无法解析为电路 JSON（非 JSON/被截断/无有效元件）时为 true。
     * UI 据此与「识别成功但有不确定项」区分提示，并保留手动搭建入口。
     */
    val parseFailed: Boolean = false,
    /** 本次识别模式，默认题目模式（放末尾保既有构造兼容）。 */
    val mode: RecognitionMode = RecognitionMode.PROBLEM
)

interface CircuitRecognizer {
    suspend fun recognize(imageBytes: ByteArray): RecognitionResult
}
