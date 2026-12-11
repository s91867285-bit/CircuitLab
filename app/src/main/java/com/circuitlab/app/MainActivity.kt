package com.circuitlab.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ai.AIService
import com.circuitlab.app.common.CrashLog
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * 单 Activity + Compose；底部导航为英语助手移植的玻璃连体胶囊
 * （滑动实时切页、松手立即触发）。五段：首页/实验室/分析/AI设置/设置。
 * Room 数据（历史/收藏/学习记录/实验）在此接线，核心计算离线可用。
 *
 * 加固：崩溃日志最先安装；设置/AI/DB 初始化任一失败都降级运行（记录到
 * CrashLog），DB Flow 异常降级为空列表，所有 DB 写入协程统一捕获，
 * 不让初始化或存储问题闪退整 App。
 *
 * 页面动画（V3）：底部胶囊五页 + 记录页统一走 [AnimatedPage] 方向感知
 * 滑入淡入（入场 300ms / FastOutSlowIn，与设置二级页的 300/240ms 同曲线
 * 同时长基准）。只组合最新一页、不保留退场页：胶囊滑动实时切页时若用
 * AnimatedContent 双页同存，连滑会叠加实验室/分析/AI设置等重页面与
 * AndroidView 玻璃控件，既卡又易串页；单页入场动画快速连滑以最新为准、
 * 旧动画直接丢弃，松手立即响应与滑动实时切页语义不变。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 崩溃日志必须最先装，后续任何初始化崩溃都能落盘供设置页查看
        CrashLog.install(this)
        runCatching { AppSettings.init(this) }
            .onFailure { CrashLog.record(this, "AppSettings.init", it) }
        runCatching { AIService.init(this) }
            .onFailure { CrashLog.record(this, "AIService.init", it) }
        setContent { CircuitLabTheme { AppRoot() } }
    }
}

@Composable
private fun AppRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 建库失败降级为无 DB 运行（空列表、写入跳过），不闪退
    val db = remember {
        AppDatabase.getOrNull(context).also {
            if (it == null) {
                CrashLog.record(
                    context, "AppDatabase.get",
                    IllegalStateException("数据库初始化失败，已降级为空数据运行")
                )
            }
        }
    }
    // Flow 记住实例 + catch 降级：Room 查询异常（如库损坏）只让列表变空，
    // 不能把异常抛进组合期闪退；也避免每次重组新建 Flow 反复订阅
    val historyFlow = remember(db) {
        db?.problemDao()?.observeHistory()
            ?.catch { e ->
                CrashLog.record(context, "observeHistory", e)
                emit(emptyList())
            } ?: flowOf(emptyList())
    }
    val favoritesFlow = remember(db) {
        db?.problemDao()?.observeFavorites()
            ?.catch { e ->
                CrashLog.record(context, "observeFavorites", e)
                emit(emptyList())
            } ?: flowOf(emptyList())
    }
    val studyRecordsFlow = remember(db) {
        db?.studyRecordDao()?.observeAll()
            ?.catch { e ->
                CrashLog.record(context, "observeStudyRecords", e)
                emit(emptyList())
            } ?: flowOf(emptyList())
    }
    val experimentsFlow = remember(db) {
        db?.experimentDao()?.observeAll()
            ?.catch { e ->
                CrashLog.record(context, "observeExperiments", e)
                emit(emptyList())
            } ?: flowOf(emptyList())
    }
    val history by historyFlow.collectAsState(initial = emptyList())
    val favorites by favoritesFlow.collectAsState(initial = emptyList())
    val studyRecords by studyRecordsFlow.collectAsState(initial = emptyList())
    val experiments by experimentsFlow.collectAsState(initial = emptyList())

    var tab by remember { mutableIntStateOf(0) } // 0首页 1实验室 2分析 3AI设置 4设置
    var recordTab by remember { mutableIntStateOf(-1) }
    // 页面动画方向：+1 向右推进（新页自右侧滑入）/ -1 返回（新页自左侧滑入）
    var pageDirection by remember { mutableIntStateOf(1) }
    var labInitialJson by remember { mutableStateOf<String?>(null) }
    var analysisCircuit by remember { mutableStateOf<Circuit?>(null) }
    var analysisText by remember { mutableStateOf("") }

    /** DB 写入统一入口：异常只记录不闪退；取消异常照常上抛。 */
    fun launchDb(tag: String, block: suspend (AppDatabase) -> Unit) {
        val database = db ?: return
        scope.launch {
            try {
                block(database)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashLog.record(context, tag, e)
            }
        }
    }

    fun saveProblem(title: String, text: String, circuit: Circuit?, steps: List<com.circuitlab.app.ai.TeachingStep>, favorite: Boolean) {
        launchDb("saveProblem") { database ->
            database.problemDao().insert(
                ProblemEntity(
                    title = title.ifBlank { "电路题" }.take(100),
                    problemText = text.take(20_000),
                    // 编码失败（如参数含 NaN）只丢电路 JSON，题目本身照常保存
                    circuitJson = circuit?.let {
                        runCatching { CircuitJson.encode(it) }.getOrDefault("")
                    } ?: "",
                    stepsJson = runCatching {
                        CircuitJson.encodeSteps(steps.take(100))
                    }.getOrDefault(""),
                    favorite = favorite
                )
            )
            database.studyRecordDao().insert(
                StudyRecordEntity(
                    knowledgePoint = "电路分析",
                    action = if (favorite) "收藏题目" else "保存历史题目"
                )
            )
        }
    }

    /** 切底部五页：先定动画方向再切页，同一帧生效；胶囊滑动/松手均立即调用。 */
    fun goTab(newTab: Int) {
        val target = newTab.coerceIn(0, 4)
        pageDirection = when {
            target > tab -> 1
            target < tab -> -1
            recordTab in 0..2 -> -1 // 记录页上点回当前段 = 关闭记录页返回
            else -> pageDirection
        }
        tab = target
        recordTab = -1
    }

    /** 进记录页（二级页）：自右侧滑入。 */
    fun openRecords(which: Int) {
        pageDirection = 1
        recordTab = which.coerceIn(0, 2)
    }

    // 页面标识：记录页与五页互斥，key 变化即新页（旧页立即释放，不串页）
    val pageKey = if (recordTab in 0..2) 100 + recordTab else tab

    Box(Modifier.fillMaxSize().background(LabColors.Background)) {
        Box(Modifier.fillMaxSize().padding(bottom = 92.dp)) {
          AnimatedPage(pageKey = pageKey, direction = pageDirection) {
            when {
                recordTab in 0..2 -> RecordsScreen(
                    history = history,
                    favorites = favorites,
                    studyRecords = studyRecords,
                    initialTab = recordTab.coerceIn(0, 2),
                    onProblemClick = { problem ->
                        analysisCircuit = runCatching {
                            CircuitJson.decode(problem.circuitJson)
                        }.getOrNull()
                        analysisText = problem.problemText.take(20_000)
                        pageDirection = 1 // 记录页进分析页为向前推进
                        goTab(2)
                        launchDb("reviewRecord") { database ->
                            database.studyRecordDao().insert(
                                StudyRecordEntity(
                                    knowledgePoint = "复习讲解",
                                    action = "回看题目：${problem.title.take(100)}"
                                )
                            )
                        }
                    },
                    onToggleFavorite = { problem ->
                        launchDb("toggleFavorite") { database ->
                            database.problemDao().setFavorite(problem.id, !problem.favorite)
                        }
                    },
                    onDeleteProblem = { problem ->
                        launchDb("deleteProblem") { database ->
                            database.problemDao().delete(problem)
                        }
                    },
                    onBack = { pageDirection = -1; recordTab = -1 }
                )
                tab == 0 -> HomeScreen { entry ->
                    when (entry) {
                        HomeEntry.LAB -> goTab(1)
                        HomeEntry.CAMERA, HomeEntry.ALBUM -> goTab(2)
                        HomeEntry.HISTORY -> openRecords(0)
                        HomeEntry.FAVORITES -> openRecords(1)
                        HomeEntry.RECORDS -> openRecords(2)
                    }
                }
                tab == 1 -> LabScreen(
                    onSaveExperiment = { name, json ->
                        if (json.length <= 1_000_000) {
                            launchDb("saveExperiment") { database ->
                                val safeName = name.ifBlank { "我的实验" }.take(50)
                                database.experimentDao().insert(
                                    ExperimentEntity(name = safeName, stateJson = json)
                                )
                                database.studyRecordDao().insert(
                                    StudyRecordEntity(
                                        knowledgePoint = "电路实验室",
                                        action = "保存实验：$safeName"
                                    )
                                )
                            }
                        }
                    },
                    experiments = experiments.take(1000).map { it.name to it.stateJson },
                    initialEditorJson = labInitialJson
                )
                tab == 2 -> AnalysisScreen(
                    initialCircuit = analysisCircuit,
                    initialProblemText = analysisText,
                    onEditCircuit = { circuit ->
                        // 转换失败仍进实验室（示例电路），不闪退
                        labInitialJson = runCatching {
                            EditorState.fromCircuit(circuit).encode()
                        }.getOrNull()
                        goTab(1)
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
        }
        GlassBottomBar(
            labels = listOf("首页", "实验室", "分析", "AI设置", "设置"),
            selectedIndex = tab.coerceIn(0, 4),
            onSelect = { goTab(it) },
            modifier = Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).height(64.dp)
        )
    }
}

/** 页面入场时长（ms）：与设置二级页 AnimatedContent 入场统一 300ms。 */
private const val PAGE_ENTER_MS = 300

/**
 * 单页方向感知入场：新页自 [direction] 侧滑入 + 淡入 + 轻微缩放，
 * 300ms FastOutSlowIn（与设置二级页同曲线）。
 *
 * - 只组合最新页：[pageKey] 变化时旧页立即释放（key 隔离状态/AndroidView），
 *   快速连滑不叠加退场页、不串页，动画以最新页为准重新起步；
 * - 记录页进（+1）/出（-1 返回页自左侧滑入）共用同一机制；
 * - 进度只在 graphicsLayer 绘制期读取，逐帧不重组页面内容，不拖慢切页；
 * - alpha 起点保留 0.35，避免连滑时每页从全透明闪烁。
 */
@Composable
private fun AnimatedPage(pageKey: Int, direction: Int, content: @Composable () -> Unit) {
    // 每页独立 Animatable：切页首帧即处于入场起点，无上一页进度残留闪帧
    val progress = remember(pageKey) { Animatable(0f) }
    LaunchedEffect(pageKey) {
        progress.animateTo(1f, tween(PAGE_ENTER_MS, easing = FastOutSlowInEasing))
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val p = progress.value
            alpha = 0.35f + 0.65f * p
            translationX = direction.coerceIn(-1, 1) * (1f - p) * size.width * 0.07f
            val scale = 0.99f + 0.01f * p
            scaleX = scale
            scaleY = scale
        }
    ) {
        key(pageKey) { content() }
    }
}
