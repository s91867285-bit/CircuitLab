package com.circuitlab.app.data

import com.circuitlab.app.domain.model.Circuit

/**
 * 数据存储接口（Room 实现见 data/db/AppDatabase.kt）。
 * 约定：全部 suspend，调用方在协程中调用并自行捕获异常降级；
 * 实现不得在主线程做同步查询，不得把 DB 异常抛到 UI 组合期。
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
