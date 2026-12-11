package com.circuitlab.app.data

import com.circuitlab.app.domain.model.Circuit

/**
 * 数据存储接口（后续阶段以 Room 实现：历史题目/错题收藏/学习记录/实验保存）。
 * 第一阶段仅定义契约，首页对应入口为结构真实的空状态页。
 */
data class ProblemRecord(
    val id: Long,
    val title: String,
    val problemText: String,
    val circuit: Circuit?,
    val createdAt: Long,
    val favorite: Boolean = false
)

interface ProblemRepository {
    suspend fun history(): List<ProblemRecord>
    suspend fun favorites(): List<ProblemRecord>
    suspend fun save(record: ProblemRecord): Long
    suspend fun setFavorite(id: Long, favorite: Boolean)
}

interface LabRepository {
    suspend fun saveExperiment(name: String, circuit: Circuit): Long
    suspend fun experiments(): List<Pair<String, Circuit>>
}
