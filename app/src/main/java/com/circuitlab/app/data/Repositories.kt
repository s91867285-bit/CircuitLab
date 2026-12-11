package com.circuitlab.app.data

import com.circuitlab.app.domain.model.Circuit

/**
 * 数据存储接口（Room 实现见 data/db/AppDatabase.kt）。
 * 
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
