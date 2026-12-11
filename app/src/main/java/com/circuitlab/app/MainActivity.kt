package com.circuitlab.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ai.AIService
import com.circuitlab.app.data.CircuitJson
import com.circuitlab.app.data.db.AppDatabase
import com.circuitlab.app.data.db.ExperimentEntity
import com.circuitlab.app.data.db.ProblemEntity
import com.circuitlab.app.data.db.StudyRecordEntity
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.ui.aisettings.AiSettingsScreen
import com.circuitlab.app.ui.analysis.AnalysisScreen
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.GlassBottomBar
import com.circuitlab.app.ui.home.HomeEntry
import com.circuitlab.app.ui.home.HomeScreen
import com.circuitlab.app.ui.lab.LabScreen
import com.circuitlab.app.ui.records.RecordsScreen
import com.circuitlab.app.ui.settings.SettingsScreen
import com.circuitlab.app.ui.theme.CircuitLabTheme
import com.circuitlab.app.ui.theme.LabColors
import kotlinx.coroutines.launch

/**
 * 单 Activity + Compose；底部导航为英语助手移植的玻璃连体胶囊
 * （滑动实时切页、松手立即触发）。五段：首页/实验室/分析/AI设置/设置。
 * Room 数据（历史/收藏/学习记录/实验）在此接线，核心计算离线可用。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(this)
        AIService.init(this)
        setContent { CircuitLabTheme { AppRoot() } }
    }
}

@Composable
private fun AppRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.get(context) }
    val history by db.problemDao().observeHistory().collectAsState(initial = emptyList())
    val favorites by db.problemDao().observeFavorites().collectAsState(initial = emptyList())
    val studyRecords by db.studyRecordDao().observeAll().collectAsState(initial = emptyList())
    val experiments by db.experimentDao().observeAll().collectAsState(initial = emptyList())

    var tab by remember { mutableIntStateOf(0) } // 0首页 1实验室 2分析 3AI设置 4设置
    var recordTab by remember { mutableIntStateOf(-1) }
    var labInitialJson by remember { mutableStateOf<String?>(null) }
    var analysisCircuit by remember { mutableStateOf<Circuit?>(null) }
    var analysisText by remember { mutableStateOf("") }

    fun saveProblem(title: String, text: String, circuit: Circuit?, steps: List<com.circuitlab.app.ai.TeachingStep>, favorite: Boolean) {
        scope.launch {
            db.problemDao().insert(
                ProblemEntity(
                    title = title.ifBlank { "电路题" },
                    problemText = text,
                    circuitJson = circuit?.let { CircuitJson.encode(it) } ?: "",
                    stepsJson = CircuitJson.encodeSteps(steps),
                    favorite = favorite
                )
            )
            db.studyRecordDao().insert(
                StudyRecordEntity(
                    knowledgePoint = "电路分析",
                    action = if (favorite) "收藏题目" else "保存历史题目"
                )
            )
        }
    }

    Box(Modifier.fillMaxSize().background(LabColors.Background)) {
        Box(Modifier.fillMaxSize().padding(bottom = 92.dp)) {
            when {
                recordTab >= 0 -> RecordsScreen(
                    history = history,
                    favorites = favorites,
                    studyRecords = studyRecords,
                    initialTab = recordTab,
                    onProblemClick = { problem ->
                        analysisCircuit = CircuitJson.decode(problem.circuitJson)
                        analysisText = problem.problemText
                        recordTab = -1
                        tab = 2
                        scope.launch {
                            db.studyRecordDao().insert(
                                StudyRecordEntity(knowledgePoint = "复习讲解", action = "回看题目：${problem.title}")
                            )
                        }
                    },
                    onToggleFavorite = { problem ->
                        scope.launch { db.problemDao().setFavorite(problem.id, !problem.favorite) }
                    },
                    onDeleteProblem = { problem ->
                        scope.launch { db.problemDao().delete(problem) }
                    },
                    onBack = { recordTab = -1 }
                )
                tab == 0 -> HomeScreen { entry ->
                    when (entry) {
                        HomeEntry.LAB -> tab = 1
                        HomeEntry.CAMERA, HomeEntry.ALBUM -> tab = 2
                        HomeEntry.HISTORY -> recordTab = 0
                        HomeEntry.FAVORITES -> recordTab = 1
                        HomeEntry.RECORDS -> recordTab = 2
                    }
                }
                tab == 1 -> LabScreen(
                    onSaveExperiment = { name, json ->
                        scope.launch {
                            db.experimentDao().insert(ExperimentEntity(name = name, stateJson = json))
                            db.studyRecordDao().insert(
                                StudyRecordEntity(knowledgePoint = "电路实验室", action = "保存实验：$name")
                            )
                        }
                    },
                    experiments = experiments.map { it.name to it.stateJson },
                    initialEditorJson = labInitialJson
                )
                tab == 2 -> AnalysisScreen(
                    initialCircuit = analysisCircuit,
                    initialProblemText = analysisText,
                    onEditCircuit = { circuit ->
                        labInitialJson = EditorState.fromCircuit(circuit).encode()
                        tab = 1
                    },
                    onSaveHistory = { title, text, circuit, steps ->
                        saveProblem(title, text, circuit, steps, favorite = false)
                    },
                    onFavorite = { title, text, circuit, steps ->
                        saveProblem(title, text, circuit, steps, favorite = true)
                    }
                )
                tab == 3 -> AiSettingsScreen()
                else -> SettingsScreen()
            }
        }
        GlassBottomBar(
            labels = listOf("首页", "实验室", "分析", "AI设置", "设置"),
            selectedIndex = tab,
            onSelect = { tab = it; recordTab = -1 },
            modifier = Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).height(64.dp)
        )
    }
}
