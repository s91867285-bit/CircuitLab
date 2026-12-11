package com.circuitlab.app.recognition

import com.circuitlab.app.domain.model.Circuit

/**
 * 图片识别模块接口（第五阶段实现：CameraX + ML Kit OCR + 电路结构解析）。
 * 第一阶段仅定义契约，未接入实现，UI 不得假装已识别。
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
    val uncertainties: List<String>
)

interface CircuitRecognizer {
    suspend fun recognize(imageBytes: ByteArray): RecognitionResult
}
