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
    val parseFailed: Boolean = false
)

interface CircuitRecognizer {
    suspend fun recognize(imageBytes: ByteArray): RecognitionResult
}
