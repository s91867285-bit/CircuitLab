package com.circuitlab.app.ai

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitSolution

/**
 * AI 讲解模块接口（AiTutorImpl 实现，可替换服务商）。
 * 无 AI 时本地模板六步离线可用。
 *
 * 约束：讲解数值必须来自本地计算引擎 [CircuitSolution]，AI 只组织语言与步骤；
 * 讲解结构固定六步：题目分析 -> 电路识别 -> 物理分析 -> 公式选择 -> 代入计算 -> 最终答案；
 * 每步可绑定高亮元件/支路 id，与动画同步。
 */
data class TeachingStep(
    val title: String,
    val content: String,
    val highlightComponentIds: List<String> = emptyList(),
    val formula: String? = null
)

interface AiTutor {
    suspend fun explain(
        problemText: String,
        circuit: Circuit,
        solution: CircuitSolution
    ): List<TeachingStep>
}
