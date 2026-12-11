package com.circuitlab.app.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Room 存储：历史题目 / 错题收藏 / 实验保存 / 学习记录，本地优先、离线可用。
 * 电路与讲解以 JSON 字符串存（见 data/CircuitJson），模型演进不需频繁迁移。
 * 依赖（父任务加入）：room-runtime + room-ktx + ksp room-compiler。
 */

@Entity(tableName = "problems")
data class ProblemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val problemText: String,
    /** CircuitJson.encode(circuit)，无电路时为空串。 */
    val circuitJson: String = "",
    /** CircuitJson.encodeSteps(steps)，未讲解时为空串。 */
    val stepsJson: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val favorite: Boolean = false
)

@Entity(tableName = "experiments")
data class ExperimentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** 编辑器状态 JSON（EditorState.encode）或 CircuitJson，存取双方约定即可。 */
    val stateJson: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "study_records")
data class StudyRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 知识点，如「串联分压」「滑动变阻器动态分析」。 */
    val knowledgePoint: String,
    /** 动作，如「分析题目」「收藏」「复习讲解」。 */
    val action: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface ProblemDao {
    @Query("SELECT * FROM problems ORDER BY createdAt DESC LIMIT 1000")
    fun observeHistory(): Flow<List<ProblemEntity>>

    @Query("SELECT * FROM problems ORDER BY createdAt DESC LIMIT 1000")
    suspend fun history(): List<ProblemEntity>

    @Query("SELECT * FROM problems WHERE favorite = 1 ORDER BY createdAt DESC LIMIT 1000")
    fun observeFavorites(): Flow<List<ProblemEntity>>

    @Query("SELECT * FROM problems WHERE favorite = 1 ORDER BY createdAt DESC LIMIT 1000")
    suspend fun favorites(): List<ProblemEntity>

    @Query("SELECT * FROM problems WHERE id = :id")
    suspend fun byId(id: Long): ProblemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(problem: ProblemEntity): Long

    @Update
    suspend fun update(problem: ProblemEntity)

    @Query("UPDATE problems SET favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Delete
    suspend fun delete(problem: ProblemEntity)

    @Query("DELETE FROM problems WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ExperimentDao {
    @Query("SELECT * FROM experiments ORDER BY createdAt DESC LIMIT 1000")
    fun observeAll(): Flow<List<ExperimentEntity>>

    @Query("SELECT * FROM experiments ORDER BY createdAt DESC LIMIT 1000")
    suspend fun all(): List<ExperimentEntity>

    @Query("SELECT * FROM experiments WHERE id = :id")
    suspend fun byId(id: Long): ExperimentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(experiment: ExperimentEntity): Long

    @Update
    suspend fun update(experiment: ExperimentEntity)

    @Delete
    suspend fun delete(experiment: ExperimentEntity)

    @Query("DELETE FROM experiments WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface StudyRecordDao {
    @Query("SELECT * FROM study_records ORDER BY createdAt DESC LIMIT 1000")
    fun observeAll(): Flow<List<StudyRecordEntity>>

    @Query("SELECT * FROM study_records ORDER BY createdAt DESC LIMIT 1000")
    suspend fun all(): List<StudyRecordEntity>

    @Query("SELECT * FROM study_records WHERE knowledgePoint = :knowledgePoint ORDER BY createdAt DESC LIMIT 1000")
    suspend fun byKnowledgePoint(knowledgePoint: String): List<StudyRecordEntity>

    @Insert
    suspend fun insert(record: StudyRecordEntity): Long

    @Delete
    suspend fun delete(record: StudyRecordEntity)

    @Query("DELETE FROM study_records WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Database(
    entities = [ProblemEntity::class, ExperimentEntity::class, StudyRecordEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun problemDao(): ProblemDao
    abstract fun experimentDao(): ExperimentDao
    abstract fun studyRecordDao(): StudyRecordDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "circuitlab.db"
                )
                    // 降级安装（新版 DB + 旧版 APK）时重建而非抛 IllegalState 闪退；
                    // 正常升级仍走迁移。注意：绝不加 allowMainThreadQueries，
                    // 所有 DAO 均为 suspend/Flow，主线程零查询。
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build().also { instance = it }
            }

        /** 降级版入口：建库失败返回 null，调用方以空数据运行而非闪退。 */
        fun getOrNull(context: Context): AppDatabase? =
            runCatching { get(context) }.getOrNull()

        /** 别名，方便调用方两种命名习惯。 */
        fun getInstance(context: Context): AppDatabase = get(context)
    }
}
