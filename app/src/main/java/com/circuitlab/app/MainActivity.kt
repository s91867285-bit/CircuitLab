package com.circuitlab.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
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
import com.circuitlab.app.ui.glass.GlassEnvironment
import com.circuitlab.app.ui.glass.ThemeAccent
import com.circuitlab.app.ui.glass.components.GlassSweepOverlay
import com.circuitlab.app.ui.glass.components.GlassToast
import com.circuitlab.app.ui.glass.components.GlassToastHost
import com.circuitlab.app.ui.glass.engine.GlassMorphMath
import com.circuitlab.app.ui.glass.engine.GlassSpringKind
import com.circuitlab.app.ui.home.HomeEntry
import com.circuitlab.app.ui.home.HomeScreen
import com.circuitlab.app.ui.lab.LabScreen
import com.circuitlab.app.ui.perf.FrameRateManager
import com.circuitlab.app.ui.records.RecordsScreen
import com.circuitlab.app.ui.settings.SettingsScreen
import com.circuitlab.app.ui.theme.CircuitLabTheme
import com.circuitlab.app.ui.theme.LabColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlin.math.floor
import com.circuitlab.app.ui.glass.components.glassSpring

/**
 * 单 Activity + Compose；底部导航为英语助手移植的玻璃连体胶囊
 * （滑动实时切页、松手立即触发）。五段：首页/实验室/分析/AI设置/我的（AI设置第 4 段直达一级页，
 * 「我的」内 AI 入口亦指向同一页，不另设二级页副本）。实验室为二级页：
 * 点主胶囊「实验室」段（或首页入口/分析页转入）以弹性转场盖上主页面，
 * 二级页内不显示主胶囊，顶栏有明确退出键，系统返回/边缘滑动同样退回
 * 进入前的一级页、不退出 App；实验室玻璃操作栏在二级页底部保留。
 * 一级页内容区统一留 100dp 底部空间（悬浮胶囊 68dp + 上下各 16dp）避让。
 * Room 数据（历史/收藏/学习记录/实验）在此接线，核心计算离线可用。
 *
 * 加固：崩溃日志最先安装；设置/AI/DB 初始化任一失败都降级运行（记录到
 * CrashLog），DB Flow 异常降级为空列表，所有 DB 写入协程统一捕获，
 * 不让初始化或存储问题闪退整 App。
 *
 * 页面切换（V4，照搬英语助手 MainActivity 的 scrub/showPage 手感）：
 * - 滑动擦洗：胶囊 onDragScrub 连续位置同步驱动相邻两页交叉过渡
 *   （左页 alpha=1-f 左移 28dp、右页 alpha=f 自右 28dp 入、微缩放、
 *   运动方向前页抬升），滑到哪过渡到哪；松手立即按手指区域确认，
 *   透镜弹簧继续 scrub 收尾到目标页（位置钳制在起始与目标之间，
 *   过冲不闪下一页）；滑出/取消回退拖动前页；收尾被新按下打断时
 *   保留当前过渡画面由新触摸/点按接管。擦洗期不叠加整页动画。
 * - 点按 fade-through（英语助手 V7.0）：旧页 90ms 淡出、新页延迟
 *   60ms 后 160ms 淡入 + 方向位移 10dp，PathInterpolator(0.2,0,0,1)
 *   等价 CubicBezier；省电/移除动画降级 50/30/70ms 线性无位移。
 *   点按当前段只确认不重复过渡；快速连点以最后一次为准、旧过渡
 *   代次过期不改写新页。
 * - 帧率：擦洗位置/点按进度只在 graphicsLayer 绘制期读取，逐帧
 *   不重组页面内容；页对变化才重组宿主（derivedStateOf）；已访问
 *   页面保活（隐藏 alpha=0 + 触摸拦截），切回不重建。例外：实验室
 *   页不保活——其电流动画相位在组合期读取，隐藏保活会逐帧重组
 *   拖慢整机，离开页对即释放（与旧版行为一致）；分析页以
 *   analysisSeed 为 key，记录页打开新题时强制刷新初始电路。
 * - 二级页（实验室/记录）统一走 [SecondaryPageHost] 弹性转场：
 *   弹簧驱动进度（进入阻尼 0.72 弹性微过冲、退出 0.86），位移/缩放/淡入
 *   与内容错峰（顶栏先行、主体随后，见 host 内两层 transform）同源
 *   一条进度曲线；中途反向（进到一半退出）Animatable 以当前值与
 *   速度接管不跳变；进度只在 graphicsLayer 绘制期读，逐帧不重组。
 *   设置二级页在 SettingsScreen 内用同参数弹簧 AnimatedContent。
 */
/** 底部胶囊段数与下标（0首页 1实验室 2分析 3AI设置 4我的）。 */
private const val TAB_COUNT = 5
private const val LAST_TAB_INDEX = TAB_COUNT - 1
private const val AI_SETTINGS_TAB = 3
private const val ME_TAB = 4

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 崩溃日志必须最先装，后续任何初始化崩溃都能落盘供设置页查看
        CrashLog.install(this)
        runCatching { AppSettings.init(this) }
            .onFailure { CrashLog.record(this, "AppSettings.init", it) }
        // 自由帧率：读已存设置与屏幕最高刷新率，统一帧时钟接管全部动画
        runCatching { FrameRateManager.init(this) }
            .onFailure { CrashLog.record(this, "FrameRateManager.init", it) }
        runCatching { AIService.init(this) }
            .onFailure { CrashLog.record(this, "AIService.init", it) }
        setContent {
            // 帧率帧门由各动画驱动处显式过门（FrameRateManager.gated /
            // withThrottledFrameNanos），此处不注入时钟
            CircuitLabTheme { DynamicAccentTheme { AppRoot() } }
        }
    }
}

/**
 * 主题色实时驱动 Compose 主题（V4 修复「调色没效果」）：
 * 旧版 CircuitLabTheme 是静态色板、ThemeAccent.current 是普通
 * getter 不是快照状态，改色只落盘不触发任何重组。现在订阅
 * [AppSettings.accentColors] 单独成流，改色即以新强调色重建
 * MaterialTheme colorScheme（primary/tertiary/容器/色调全随），
 * 读 colorScheme 的 Material 组件（主按钮/开关/滑杆/芯片等）
 * 与胶囊 accent（GlassWidgets 同步订阅）即时刷新不重启。
 * 只订阅强调色流：玻璃参数滑动等无关设置变化不重组主题树；
 * content lambda 稳定，非 colorScheme 读者不被连带重组。
 * 注：各页面写死的 LabColors.Primary/Accent 不经 colorScheme，
 * 需页面侧改读 MaterialTheme.colorScheme.primary 才跟随。
 */
@Composable
private fun DynamicAccentTheme(content: @Composable () -> Unit) {
    val accentColor by AppSettings.accentColors.collectAsStateWithLifecycle()
    val palette = remember(accentColor) { ThemeAccent.paletteFor(accentColor) }
    val base = MaterialTheme.colorScheme
    val scheme = remember(palette, base) {
        base.copy(
            primary = Color(palette.accent),
            onPrimary = Color(palette.onAccent),
            primaryContainer = Color(palette.soft),
            onPrimaryContainer = LabColors.TextPrimary,
            secondary = Color(palette.pressed),
            onSecondary = Color(palette.onAccent),
            secondaryContainer = Color(palette.soft),
            onSecondaryContainer = LabColors.TextPrimary,
            tertiary = Color(palette.accent),
            onTertiary = Color(palette.onAccent),
            tertiaryContainer = Color(palette.soft),
            onTertiaryContainer = LabColors.TextPrimary,
            surfaceTint = Color(palette.accent),
            inversePrimary = Color(palette.pressed)
        )
    }
    // 必须透传外层 shapes/typography：只传 colorScheme 会把
    // FlClash 圆角档（Theme.shapes）与字阶重置为 Material 默认。
    MaterialTheme(
        colorScheme = scheme,
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        content = content
    )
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
                    IllegalStateException("存档数据无法打开，已以空电路开始")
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
    // Room 四流不在根部收集：下沉到 RecordsDataHost/LabDataHost
    // 子作用域预收集（打开页面不闪空），DB 写入只重组子作用域，
    // 不再连带 AppRoot 与全部保活页面重组。

    var tab by remember { mutableIntStateOf(0) } // 五项：0首页 1实验室 2分析 3AI设置 4我的
    var recordTab by remember { mutableIntStateOf(-1) }
    // 胶囊选中段（与 tab 分离：擦洗中 tab 跟最近段走，胶囊选中段
    // 只在点按/松手确认/落定时更新，避免 update 抢透镜取消 scrub）
    var capsuleSelected by remember { mutableIntStateOf(0) }
    // 页面动画方向：+1 向右推进（新页自右侧滑入）/ -1 返回（新页自左侧滑入）
    var pageDirection by remember { mutableIntStateOf(1) }
    var labInitialJson by remember { mutableStateOf<String?>(null) }
    // 实验室二级页：labOpen 目标态、labMounted 动画期间保活（含退出中）、
    // labReturnTab 进入前一级页（退出/边缘返回回此页，不退出 App）
    var labOpen by remember { mutableStateOf(false) }
    var labMounted by remember { mutableStateOf(false) }
    var labReturnTab by remember { mutableIntStateOf(0) }
    val labProgress = remember { Animatable(0f) }
    // Toast 页面倾靠进度（动画驱动，不再随 leanProgress 瞬跳）
    val toastLean = remember { Animatable(0f) }
    LaunchedEffect(GlassToast.leanProgress.value) {
        FrameRateManager.gated {
            toastLean.animateTo(
                GlassToast.leanProgress.value,
                glassSpring(GlassSpringKind.POP)
            )
        }
    }
    var analysisCircuit by remember { mutableStateOf<Circuit?>(null) }
    var analysisText by remember { mutableStateOf("") }
    // ---- V4 scrub / 点按过渡状态（英语助手 dragStartPage 等对应物）----
    val motion = remember { NavMotion() }
    /** 擦洗连续位置（段单位）；只在 graphicsLayer 绘制期读，逐帧不重组。 */
    val scrubPos = remember { mutableFloatStateOf(0f) }
    var scrubActive by remember { mutableStateOf(false) }
    /** 擦洗方向（+1 右滑右页在上 / -1 左滑左页在上），变化才重组宿主。 */
    var scrubDir by remember { mutableIntStateOf(1) }
    var tapFrom by remember { mutableIntStateOf(-1) }
    var tapTo by remember { mutableIntStateOf(-1) }
    var tapDirection by remember { mutableIntStateOf(1) }
    var tapDegraded by remember { mutableStateOf(false) }
    /** 点按进度 0..1；只在 graphicsLayer 绘制期读，同步归零防首帧闪。 */
    val tapProgress = remember { mutableFloatStateOf(0f) }
    /** 已访问页位掩码（保活集合；实验室页除外，见类注释）。 */
    var visitedMask by remember { mutableIntStateOf(1) }
    /** 分析页刷新代次：记录页打开新题时递增，强制以新初始电路重建。 */
    var analysisSeed by remember { mutableIntStateOf(0) }
    // 首页拍照/相册直达分析页自动拉起（1=拍照 2=相册，nonce 防重复触发）
    var analysisLaunchKind by remember { mutableIntStateOf(0) }
    var analysisLaunchNonce by remember { mutableIntStateOf(0) }
    val capsuleLabels = remember { listOf("首页", "实验室", "分析", "AI设置", "我的") }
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
                    knowledgePoint = "电路题",
                    action = if (favorite) "收藏题目" else "保存历史题目"
                )
            )
        }
    }

    fun markVisited(index: Int) {
        if (index in 0..LAST_TAB_INDEX) visitedMask = visitedMask or (1 shl index)
    }

    /**
     * 转场降级判定：关闭档/省电/移除动画（与玻璃组件同一判定；
     * 此前漏关闭档，关玻璃后页面仍位移缩放+弹簧过冲）。
     */
    fun degradedTransition(): Boolean = runCatching {
        GlassEnvironment.refreshIfStale(context)
        GlassEnvironment.motionDegraded()
    }.getOrDefault(AppSettings.current.glassMode == 3)

    /** 当前画面中某页的 alpha（打断接管时作点按过渡起点，不跳变）。 */
    fun currentPageAlpha(index: Int): Float {
        if (scrubActive) {
            val pos = scrubPos.floatValue.coerceIn(0f, LAST_TAB_INDEX.toFloat())
            val low = floor(pos).toInt().coerceIn(0, LAST_TAB_INDEX)
            val high = minOf(low + 1, LAST_TAB_INDEX)
            val f = if (high == low) 0f else pos - low
            return when (index) {
                low -> 1f - f
                high -> f
                else -> 0f
            }
        }
        if (tapFrom >= 0) {
            tapAlphas(tapProgress.floatValue, tapDegraded, motion.tapAlphaTmp)
            return when (index) {
                tapFrom -> motion.tapFromAlpha * motion.tapAlphaTmp[0]
                tapTo -> motion.tapToAlpha +
                    (1f - motion.tapToAlpha) * motion.tapAlphaTmp[1]
                else -> 0f
            }
        }
        return if (index == tab) 1f else 0f
    }

    /**
     * 点按/程序化切换（英语助手 showPage）：fade-through 过渡，
     * 最后一次为准（代次过期旧动画不落定改写），打断擦洗/上一
     * 过渡时以当前 alpha 为起点接管不跳变。
     */
    fun startTapTransition(to: Int, directionOverride: Int = 0) {
        val target = to.coerceIn(0, LAST_TAB_INDEX)
        val from = tab
        motion.tapFromAlpha = currentPageAlpha(from)
        motion.tapToAlpha = currentPageAlpha(target)
        motion.dragStart = -1
        motion.settleTarget = -1
        scrubActive = false
        tapDirection = when {
            directionOverride != 0 -> directionOverride
            target > from -> 1
            target < from -> -1
            else -> pageDirection
        }
        pageDirection = tapDirection
        tapDegraded = degradedTransition()
        tapProgress.floatValue = 0f // 先归零再挂过渡，首帧不闪旧进度
        tapFrom = from
        tapTo = target
        tab = target
        capsuleSelected = target
        recordTab = -1
        markVisited(target)
        val generation = ++motion.tapGeneration
        motion.tapJob?.cancel()
        val totalMs = if (tapDegraded) TAP_DEGRADED_TOTAL_MS else TAP_TOTAL_MS
        motion.tapJob = scope.launch {
            // 手写帧循环推进线性进度（缓动在 tapAlphas 内），
            // 与胶囊 Choreographer 同 vsync 节奏，取消即停。
            var startMs = -1L
            while (true) {
                // 点按切页过渡过帧门：按真实时间推进，降帧不改变总时长
                val nowMs = FrameRateManager.withThrottledFrameNanos { it / 1_000_000L }
                if (startMs < 0L) startMs = nowMs
                val p = (nowMs - startMs).toFloat() / totalMs
                if (p >= 1f) {
                    tapProgress.floatValue = 1f
                    break
                }
                tapProgress.floatValue = p
            }
            if (generation == motion.tapGeneration) {
                tapFrom = -1
                tapTo = -1
            }
        }
    }

    /** 切底部五页（点按/程序化）：同页只确认不重复过渡。 */
    fun goTab(newTab: Int, directionOverride: Int = 0) {
        val target = newTab.coerceIn(0, LAST_TAB_INDEX)
        if (target == tab && !scrubActive && tapFrom < 0) {
            // 点按当前段/记录页上点回当前段：只确认、关记录页
            capsuleSelected = target
            if (recordTab in 0..2) pageDirection = -1
            recordTab = -1
            return
        }
        if (target == tab && scrubActive && motion.dragStart < 0) {
            // 擦洗收尾被打断后点回最近段：精确落定，不重启过渡
            scrubActive = false
            scrubPos.floatValue = target.toFloat()
            motion.lastPos = target.toFloat()
            capsuleSelected = target
            recordTab = -1
            return
        }
        startTapTransition(target, directionOverride)
    }

    /** 进实验室二级页：记下来源一级页，弹性盖上；主胶囊随之隐藏。 */
    fun openLab(fromTab: Int = tab) {
        if (fromTab != 1) labReturnTab = fromTab.coerceIn(0, LAST_TAB_INDEX)
        recordTab = -1
        capsuleSelected = 1
        labMounted = true
        labOpen = true
    }

    /** 退实验室二级页：回进入前一级页，胶囊选中段同步恢复。 */
    fun closeLab() {
        if (!labOpen) return
        labOpen = false
        tab = labReturnTab
        capsuleSelected = labReturnTab
        scrubPos.floatValue = labReturnTab.toFloat()
        motion.lastPos = labReturnTab.toFloat()
    }

    /**
     * 胶囊触发（点按松手/滑动松手 performClick，松手立即调用不等弹簧）：
     * 滑动中松手 = 确认收尾目标，页面由透镜弹簧继续 scrub 补完，
     * 不重启整页动画；其余走点按过渡。
     */
    fun onCapsuleSelect(index: Int) {
        val target = index.coerceIn(0, LAST_TAB_INDEX)
        if (target == 1 && motion.dragStart < 0) {
            // 点按实验室段：进二级页（不切一级页 tab，底层保留来源页）
            openLab(tab)
            return
        }
        if (motion.dragStart >= 0) {
            motion.settleTarget = target
            motion.settleFrom = motion.lastPos
            tab = target
            capsuleSelected = target
            recordTab = -1
            markVisited(target)
            return
        }
        goTab(target)
    }

    /** 滑动擦洗（MOVE/收尾弹簧帧同步回调）：连续位置驱动页对交叉。 */
    fun onScrub(position: Float) {
        if (recordTab in 0..2) recordTab = -1
        if (motion.dragStart < 0) {
            motion.dragStart = tab
            // 擦洗接管：在飞点按过渡作废，页面改由手指进度驱动
            motion.tapGeneration++
            motion.tapJob?.cancel()
            tapFrom = -1
            tapTo = -1
        }
        var pos = position.coerceIn(0f, LAST_TAB_INDEX.toFloat())
        if (motion.settleTarget >= 0) {
            // 收尾钳制在起始与目标之间，弹簧过冲不闪到下一页
            val lo = minOf(motion.settleFrom, motion.settleTarget.toFloat())
            val hi = maxOf(motion.settleFrom, motion.settleTarget.toFloat())
            pos = pos.coerceIn(lo, hi)
        }
        scrubActive = true
        if (pos > motion.lastPos + 0.001f && scrubDir != 1) scrubDir = 1
        if (pos < motion.lastPos - 0.001f && scrubDir != -1) scrubDir = -1
        motion.lastPos = pos
        // 位置只写 float 状态：同值自动去重，绘制期读取逐帧不重组；
        // 最近段/页对变化才触发宿主重组（进出页对、导航确认）。
        scrubPos.floatValue = pos
        val nearest = (pos + 0.5f).toInt().coerceIn(0, LAST_TAB_INDEX)
        if (nearest != tab) tab = nearest
        val low = floor(pos).toInt().coerceIn(0, LAST_TAB_INDEX)
        markVisited(low)
        markVisited(minOf(low + 1, LAST_TAB_INDEX))
    }

    /** 滑出松手/取消：收尾目标回拖动前页，弹簧 scrub 平滑回退。 */
    fun onDragReverted() {
        if (motion.dragStart < 0) return
        motion.settleTarget = motion.dragStart
        motion.settleFrom = motion.lastPos
    }

    /** scrub 收尾落定：精确单页，清擦洗状态。 */
    fun onSettleFinished(index: Int) {
        val target = index.coerceIn(0, LAST_TAB_INDEX)
        val scrubFrom = motion.dragStart
        motion.dragStart = -1
        motion.settleTarget = -1
        scrubActive = false
        tab = target
        capsuleSelected = target
        scrubPos.floatValue = target.toFloat()
        motion.lastPos = target.toFloat()
        markVisited(target)
        if (target == 1) {
            // 滑动松手落在实验室段：落定即进二级页，来源为拖动前页
            openLab(if (scrubFrom >= 0) scrubFrom else labReturnTab)
            tab = labReturnTab
        }
    }

    /** 收尾被新按下打断：清收尾状态，保留当前过渡画面待接管。 */
    fun onScrubInterrupted() {
        motion.dragStart = -1
        motion.settleTarget = -1
    }

    /** 进记录页（二级页）：自右侧滑入。 */
    fun openRecords(which: Int) {
        pageDirection = 1
        recordTab = which.coerceIn(0, 2)
    }

    // 系统返回/侧边滑动返回拦截：实验室二级页先退回来源一级页、
    // 记录页先关、非首页标签先回首页，只有首页且无二级页时才放行
    // 退出（enabled=false）。实验室边缘滑动与退出键同效，不退出 App。
    // 设置页内部子页（应用外观/玻璃效果）由其自身 BackHandler 优先
    // 接管（后组合者优先），此处只管标签/记录层级，与擦洗切页不冲突：
    // 回首页走 goTab 点按过渡，擦洗收尾中也会被 startTapTransition 清理。
    BackHandler(enabled = labOpen || recordTab in 0..2 || tab != 0) {
        when {
            labOpen -> closeLab()
            recordTab in 0..2 -> {
                pageDirection = -1
                recordTab = -1
            }
            else -> goTab(0, directionOverride = -1)
        }
    }

    // 实验室二级页弹性转场驱动：目标态变化即以当前进度/速度反向，
    // 进到一半点退出（或反之）速度连续不跳变；退出动画跑完才卸载。
    LaunchedEffect(labOpen) {
        // 实验室二级转场过帧门
        FrameRateManager.gated {
            if (labOpen) {
                labMounted = true
                if (degradedTransition()) {
                    labProgress.animateTo(1f, tween(140))
                } else {
                    labProgress.animateTo(1f, SecondaryEnterSpring)
                }
            } else if (labMounted) {
                if (degradedTransition()) {
                    labProgress.animateTo(0f, tween(120))
                } else {
                    labProgress.animateTo(0f, SecondaryExitSpring)
                }
                labMounted = false
            }
        }
    }

    Box(Modifier.fillMaxSize().background(LabColors.Background)) {
        // 一级页内容区统一留 100dp（悬浮胶囊高 68 + 上下各 16，FlClash 档）；
        // 实验室为二级页盖在上方（全高，含其玻璃操作栏），不占此区。
        // Toast 出现时页面向底部一处微倾靠（视频 Toast 语义），
        // 倾靠量只在 graphicsLayer 绘制期读，不逐帧重组。
        Box(
            Modifier.fillMaxSize().padding(bottom = 100.dp)
                .graphicsLayer {
                    val lean = if (GlassEnvironment.motionDegraded()) 0f
                        else GlassMorphMath.toastPageLean(toastLean.value)
                    // lean 为 0..0.006 的倾靠量：内容微缩并向底部靠
                    scaleX = 1f - lean
                    scaleY = 1f - lean
                    translationY = lean * 3000f
                }
        ) {
            // 五页宿主：擦洗页对交叉 / 点按 fade-through / 保活隐藏
            PageHost(
                tab = tab,
                scrubActive = scrubActive,
                scrubPos = scrubPos,
                scrubDir = scrubDir,
                tapFrom = tapFrom,
                tapTo = tapTo,
                tapDirection = tapDirection,
                tapDegraded = tapDegraded,
                tapFromAlpha = motion.tapFromAlpha,
                tapToAlpha = motion.tapToAlpha,
                tapProgress = tapProgress,
                visitedMask = visitedMask
            ) { index, pageVisible ->
                when (index) {
                    0 -> HomeScreen { entry ->
                        when (entry) {
                            HomeEntry.LAB -> openLab(0)
                            HomeEntry.CAMERA -> {
                                analysisLaunchKind = 1
                                analysisLaunchNonce++
                                goTab(2)
                            }
                            HomeEntry.ALBUM -> {
                                analysisLaunchKind = 2
                                analysisLaunchNonce++
                                goTab(2)
                            }
                            HomeEntry.HISTORY -> openRecords(0)
                            HomeEntry.FAVORITES -> openRecords(1)
                            HomeEntry.RECORDS -> openRecords(2)
                        }
                    }
                    // 实验室段在一级页宿主中只是占位（擦洗经过时淡入淡出），
                    // 真正的实验室是盖在上方的二级页（见下方 labMounted 层）
                    1 -> Box(Modifier.fillMaxSize().background(LabColors.Background))
                    2 -> key(analysisSeed) {
                        AnalysisScreen(
                            initialCircuit = analysisCircuit,
                            initialProblemText = analysisText,
                            onEditCircuit = { circuit ->
                                // 转换失败仍进实验室（示例电路），不闪退
                                labInitialJson = runCatching {
                                    EditorState.fromCircuit(circuit).encode()
                                }.getOrNull()
                                openLab(2)
                            },
                            onSaveHistory = { title, text, circuit, steps ->
                                saveProblem(title, text, circuit, steps, favorite = false)
                            },
                            onFavorite = { title, text, circuit, steps ->
                                saveProblem(title, text, circuit, steps, favorite = true)
                            },
                            autoLaunchKind = analysisLaunchKind,
                            autoLaunchNonce = analysisLaunchNonce,
                            onOpenAiSettings = { goTab(AI_SETTINGS_TAB) },
                            visible = pageVisible
                        )
                    }
                    // AI设置一级页（下标 3）：onBack=null 走内嵌 Tab 标题，
                    // 返回键由全局层级回首页（与其他一级页一致）
                    AI_SETTINGS_TAB -> AiSettingsScreen()
                    // 「我的」（下标 4）：内 AI 入口指向底部第 4 段同一页/
                    // 同一状态，不再走设置页内二级页副本
                    ME_TAB -> SettingsScreen(
                        visible = pageVisible,
                        onOpenRecords = { openRecords(it) },
                        onOpenAiSettings = { goTab(AI_SETTINGS_TAB) }
                    )
                }
            }
            // 记录页叠在标签页之上（单页入场，标签页保活不释放）
            RecordsDataHost(historyFlow, favoritesFlow, studyRecordsFlow) {
                history, favorites, studyRecords ->
            if (recordTab in 0..2) {
                SecondaryPageHost(pageKey = 100 + recordTab, direction = pageDirection) {
                    RecordsScreen(
                        history = history,
                        favorites = favorites,
                        studyRecords = studyRecords,
                        initialTab = recordTab.coerceIn(0, 2),
                        onProblemClick = { problem ->
                            analysisCircuit = runCatching {
                                CircuitJson.decode(problem.circuitJson)
                            }.getOrNull()
                            analysisText = problem.problemText.take(20_000)
                            analysisSeed++ // 新题强制刷新分析页初始电路
                            goTab(2, directionOverride = 1)
                            launchDb("reviewRecord") { database ->
                                database.studyRecordDao().insert(
                                    StudyRecordEntity(
                                        knowledgePoint = "回看讲解",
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
                        onBack = { pageDirection = -1; recordTab = -1 },
                        onEmptyAction = { goTab(2, directionOverride = 1) }
                    )
                }
            }
            }
        }
        // 实验室二级页层：全高盖住一级页与主胶囊，弹性转场进出；
        // 退出动画期间保活，进度归零后卸载（自动保存 onDispose 补存）
        LabDataHost(experimentsFlow) { experimentPairs ->
        if (labMounted) {
            SecondaryPageHost(
                progress = labProgress,
                direction = 1,
                interactive = labOpen
            ) {
                LabScreen(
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
                    experiments = experimentPairs,
                    initialEditorJson = labInitialJson,
                    onExit = { closeLab() },
                    // AI 对话窗未配置时直达 AI 设置一级页（实验已自动保存）
                    onOpenAiSettings = {
                        closeLab()
                        goTab(AI_SETTINGS_TAB)
                    }
                )
            }
        }
        }
        // 主胶囊只在一级页显示；实验室二级页内隐藏（退出回一级页恢复）
        if (!labMounted) GlassBottomBar(
            labels = capsuleLabels,
            selectedIndex = capsuleSelected.coerceIn(0, LAST_TAB_INDEX),
            onSelect = { onCapsuleSelect(it) },
            modifier = Modifier.align(Alignment.BottomCenter)
                // FlClash 式悬浮全圆胶囊：左右留边 20dp、距底 16dp、高 68dp；
                // 透镜贴合胶囊逻辑在 GlassCapsuleBar 内（lensFitsCapsule），勿动。
                .navigationBarsPadding()
                .fillMaxWidth().padding(horizontal = 20.dp)
                .padding(bottom = 16.dp).height(68.dp)
                .shadow(18.dp, RoundedCornerShape(999.dp), clip = false),
            onScrub = { onScrub(it) },
            onDragReverted = { onDragReverted() },
            onSettleFinished = { onSettleFinished(it) },
            onScrubInterrupted = { onScrubInterrupted() }
        )
        // 转场柔光：点按切页与实验室进出时极淡高光缓扫（scrub 擦洗
        // 期不叠加，避免与透镜 scrub 打架）；只绘制不拦截触摸。
        // Sweep 只在转场进行中挂载：静止时不常驻全屏 Canvas 与
        // 材质/主题色订阅（进度在 0/1 两端本就不绘制）。
        val tapSweepActive by remember {
            derivedStateOf { tapProgress.floatValue in 0.001f..0.999f }
        }
        val labSweepActive by remember {
            derivedStateOf { labProgress.value in 0.001f..0.999f }
        }
        if (!scrubActive && tapSweepActive) {
            GlassSweepOverlay(progress = { tapProgress.floatValue })
        }
        if (labSweepActive) {
            GlassSweepOverlay(progress = { labProgress.value })
        }
        // 全局玻璃 Toast：底部居中，避开主胶囊（100dp）与实验室操作栏
        GlassToastHost(
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = if (labMounted) 96.dp else 100.dp)
                .zIndex(10f)
        )
    }
}

/**
 * 记录数据预收集宿主：常驻收集三流（打开记录页不闪空），
 * 但收集作用域独立于 AppRoot，DB 写入只重组本宿主与
 * （可见时的）记录页，不连带保活的一级页面。
 */
@Composable
private fun RecordsDataHost(
    historyFlow: Flow<List<ProblemEntity>>,
    favoritesFlow: Flow<List<ProblemEntity>>,
    studyRecordsFlow: Flow<List<StudyRecordEntity>>,
    content: @Composable (
        List<ProblemEntity>, List<ProblemEntity>, List<StudyRecordEntity>
    ) -> Unit
) {
    val history by historyFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val favorites by favoritesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val studyRecords by studyRecordsFlow.collectAsStateWithLifecycle(
        initialValue = emptyList()
    )
    content(history, favorites, studyRecords)
}

/** 实验数据预收集宿主：同上，映射在子作用域内只随数据变化算。 */
@Composable
private fun LabDataHost(
    experimentsFlow: Flow<List<ExperimentEntity>>,
    content: @Composable (List<Pair<String, String>>) -> Unit
) {
    val experiments by experimentsFlow.collectAsStateWithLifecycle(
        initialValue = emptyList()
    )
    val experimentPairs = remember(experiments) {
        experiments.take(1000).map { it.name to it.stateJson }
    }
    content(experimentPairs)
}

/** 二级页进入弹簧：阻尼 0.72 弹性微过冲（FlClash 式），与玻璃抽屉弹性同级质感。 */
private val SecondaryEnterSpring: androidx.compose.animation.core.SpringSpec<Float>
    get() = glassSpring(GlassSpringKind.PAGE_ENTER)

/** 二级页退出弹簧：阻尼更高、收得利落，不拖泥带水。 */
private val SecondaryExitSpring: androidx.compose.animation.core.SpringSpec<Float>
    get() = glassSpring(GlassSpringKind.PAGE_EXIT)

/**
 * 二级页统一弹性转场宿主（实验室/记录页共用，设置二级页同参数）：
 * 一条弹簧进度 [progress]（0 退场外 / 1 落定，可微过冲 >1）同源驱动
 * 两层错峰 transform——外层整页自 [direction] 侧滑入 + 淡入 + 微缩放，
 * 内层内容以滞后相位（进度映射 0.15..1）再滑一小段并淡入，形成
 * 「页面先到、内容随后跟上」的错峰感；退出时同一曲线反向播放。
 * 进度只在 graphicsLayer 绘制期读取，逐帧不重组页面内容；
 * [interactive]=false（退出动画中）拦截触摸防误触底层/退场页。
 */
@Composable
private fun SecondaryPageHost(
    progress: Animatable<Float, *>,
    direction: Int,
    interactive: Boolean = true,
    content: @Composable () -> Unit
) {
    val dir = direction.coerceIn(-1, 1).let { if (it == 0) 1 else it }
    Box(
        Modifier.fillMaxSize()
            .background(LabColors.Background)
            .graphicsLayer {
                val p = progress.value
                val clamped = p.coerceIn(0f, 1f)
                alpha = clamped
                translationX = dir * (1f - p) * size.width * 0.06f
                val scale = 0.985f + 0.015f * p
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(interactive) {
                if (!interactive) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                                .changes.forEach { it.consume() }
                        }
                    }
                }
            }
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                // 内容错峰：滞后相位，页面落定后内容才完全到位
                val q = ((progress.value - 0.15f) / 0.85f).coerceIn(0f, 1f)
                alpha = 0.55f + 0.45f * q
                translationX = dir * (1f - q) * size.width * 0.015f
                translationY = (1f - q) * 6f * density
            }
        ) {
            content()
        }
    }
}

/**
 * 单页二级入场（记录页）：[pageKey] 变化以新页弹簧入场，
 * 旧页立即释放（key 隔离状态），快速连切以最新页为准；
 * 退出由调用方切回一级页（本宿主只管入场，与旧 AnimatedPage 同责，
 * 但曲线升级为与实验室一致的弹性弹簧 + 内容错峰）。
 */
@Composable
private fun SecondaryPageHost(pageKey: Int, direction: Int, content: @Composable () -> Unit) {
    val progress = remember(pageKey) { Animatable(0f) }
    LaunchedEffect(pageKey) {
        FrameRateManager.gated { progress.animateTo(1f, SecondaryEnterSpring) }
    }
    SecondaryPageHost(progress = progress, direction = direction) {
        key(pageKey) { content() }
    }
}

/** 点按 fade-through 总时长（ms）：旧出 90 / 新延迟 60 后入 160。 */
private const val TAP_TOTAL_MS = 300

/** 降级（省电/移除动画）总时长（ms）：旧出 50 / 新延迟 30 后入 70。 */
private const val TAP_DEGRADED_TOTAL_MS = 120

/** 英语助手 PathInterpolator(0.2,0,0,1) 的 Compose 等价曲线。 */
private val TapEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/**
 * 导航运动状态（非 Compose 状态，帧内读写不触发重组）：
 * 对应英语助手 dragStartPage/scrubSettleTarget/scrubSettleFromPos/
 * lastScrubPos/pageTransitionGeneration。
 */
private class NavMotion {
    /** 擦洗开始前页面；-1 不在擦洗/收尾中。 */
    var dragStart = -1
    /** 收尾目标段；-1 未在收尾。 */
    var settleTarget = -1
    /** 收尾起始连续位置（钳制用）。 */
    var settleFrom = 0f
    /** 上一帧擦洗连续位置（方向判定/收尾起始）。 */
    var lastPos = 0f
    /** 点按过渡代次：旧动画落定回调凭此过期。 */
    var tapGeneration = 0
    var tapJob: Job? = null
    /** 点按过渡起点 alpha（打断接管不跳变）。 */
    var tapFromAlpha = 1f
    var tapToAlpha = 0f
    /** tapAlphas 输出复用数组（绘制帧零分配）。 */
    val tapAlphaTmp = FloatArray(2)
}

/**
 * 点按 fade-through 的旧/新 alpha 因子（进度 [p] 0..1）：
 * 正常旧页前 90/220 淡出、新页 60/220 后 160/220 淡入，
 * 两页不同时 >30% 不透明（文字不叠影）；降级 50/30/70 线性。
 */
private fun tapAlphas(p: Float, degraded: Boolean, out: FloatArray) {
    val progress = p.coerceIn(0f, 1f)
    if (degraded) {
        out[0] = 1f - (progress / (50f / 120f)).coerceIn(0f, 1f)
        out[1] = ((progress - 30f / 120f) / (70f / 120f)).coerceIn(0f, 1f)
    } else {
        val outP = TapEasing.transform((progress / (120f / 300f)).coerceIn(0f, 1f))
        val inP = TapEasing.transform(
            ((progress - 70f / 300f) / (230f / 300f)).coerceIn(0f, 1f)
        )
        out[0] = 1f - outP
        out[1] = inP
    }
}

/**
 * 五页宿主（英语助手 pageViews 数组的 Compose 对应物）：
 * - 擦洗期只显示相邻页对，transform 由连续位置在绘制期算，
 *   逐帧零重组；页对变化（derivedStateOf）才重组宿主进出页面；
 * - 点按期显示 from/to 两页 fade-through，进度同样绘制期读；
 * - 静止只显示当前页；已访问页保活隐藏（alpha=0、触摸拦截、
 *   zIndex 最低），切回不重建；实验室页（1）不保活，离开
 *   页对/过渡即释放，避免隐藏电流动画逐帧重组；
 * - 非静止当前页一律拦截触摸，隐藏/退场页不误触。
 */
@Composable
private fun PageHost(
    tab: Int,
    scrubActive: Boolean,
    scrubPos: State<Float>,
    scrubDir: Int,
    tapFrom: Int,
    tapTo: Int,
    tapDirection: Int,
    tapDegraded: Boolean,
    tapFromAlpha: Float,
    tapToAlpha: Float,
    tapProgress: State<Float>,
    visitedMask: Int,
    content: @Composable (Int, Boolean) -> Unit
) {
    val density = LocalDensity.current.density
    val tapAlphaTmp = remember { FloatArray(2) }
    val shiftPx = 28f * density // 英语助手 pageShiftPx
    val tapInShiftPx = 14f * density
    val tapOutShiftPx = 8f * density
    // 页对（low*10+high，-1 无擦洗）：位置逐帧变、页对不变时不重组
    val pairCode by remember(scrubActive) {
        derivedStateOf {
            if (!scrubActive) -1 else {
                val pos = scrubPos.value.coerceIn(0f, LAST_TAB_INDEX.toFloat())
                val low = floor(pos).toInt().coerceIn(0, LAST_TAB_INDEX)
                low * 10 + minOf(low + 1, LAST_TAB_INDEX)
            }
        }
    }
    val pairLow = if (pairCode >= 0) pairCode / 10 else -1
    val pairHigh = if (pairCode >= 0) pairCode % 10 else -1
    Box(Modifier.fillMaxSize()) {
        for (index in 0..LAST_TAB_INDEX) {
            key(index) {
                val inPair = index == pairLow || index == pairHigh
                val inTap = index == tapFrom || index == tapTo
                val idle = !scrubActive && tapFrom < 0 && index == tab
                val visible = inPair || inTap || idle
                val keepAlive = index != 1 && (visitedMask shr index) and 1 == 1
                if (visible || keepAlive) {
                    val top = when {
                        tapTo == index && tapFrom >= 0 -> true
                        inPair -> index == if (scrubDir >= 0) pairHigh else pairLow
                        else -> idle
                    }
                    Box(
                        Modifier.fillMaxSize()
                            .zIndex(if (top) 2f else if (visible) 1f else 0f)
                            .graphicsLayer {
                                // 绘制期读位置/进度：逐帧只重绘不重组
                                when {
                                    scrubActive -> {
                                        val pos = scrubPos.value.coerceIn(0f, LAST_TAB_INDEX.toFloat())
                                        val low = floor(pos).toInt().coerceIn(0, LAST_TAB_INDEX)
                                        val high = minOf(low + 1, LAST_TAB_INDEX)
                                        val f = if (high == low) 0f else pos - low
                                        when (index) {
                                            low -> {
                                                alpha = 1f - f
                                                translationX = -f * shiftPx
                                                val scale = 1f - 0.004f * f
                                                scaleX = scale; scaleY = scale
                                            }
                                            high -> {
                                                alpha = f
                                                translationX = (1f - f) * shiftPx
                                                val scale = 0.992f + 0.008f * f
                                                scaleX = scale; scaleY = scale
                                            }
                                            else -> alpha = 0f
                                        }
                                    }
                                    tapFrom >= 0 -> {
                                        tapAlphas(
                                            tapProgress.value, tapDegraded, tapAlphaTmp
                                        )
                                        val outAlpha = tapAlphaTmp[0]
                                        val inAlpha = tapAlphaTmp[1]
                                        when (index) {
                                            tapFrom -> {
                                                alpha = tapFromAlpha * outAlpha
                                                translationX = if (tapDegraded) 0f
                                                    else -tapDirection * tapOutShiftPx *
                                                        (1f - outAlpha)
                                                val scale = if (tapDegraded) 1f
                                                    else 0.996f + 0.004f * outAlpha
                                                scaleX = scale; scaleY = scale
                                            }
                                            tapTo -> {
                                                alpha = tapToAlpha +
                                                    (1f - tapToAlpha) * inAlpha
                                                translationX = if (tapDegraded) 0f
                                                    else tapDirection * tapInShiftPx *
                                                        (1f - inAlpha)
                                                val scale = if (tapDegraded) 1f
                                                    else 0.988f + 0.012f * inAlpha
                                                scaleX = scale; scaleY = scale
                                            }
                                            else -> alpha = 0f
                                        }
                                    }
                                    else -> {
                                        alpha = if (index == tab) 1f else 0f
                                        translationX = 0f
                                        scaleX = 1f; scaleY = 1f
                                    }
                                }
                            }
                            .pointerInput(idle) {
                                // 只有静止当前页可触摸；隐藏/退场/擦洗页拦截
                                if (!idle) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent(PointerEventPass.Initial)
                                                .changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            }
                    ) {
                        content(index, visible)
                    }
                }
            }
        }
    }
}
