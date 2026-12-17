package com.circuitlab.app.ui.lab

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import com.circuitlab.app.ui.perf.FrameRateManager
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import com.circuitlab.app.data.LAB_AUTOSAVE_DEBOUNCE_MS
import com.circuitlab.app.data.LAB_AUTOSAVE_MAX_WAIT_MS
import com.circuitlab.app.data.LabAutosave
import com.circuitlab.app.data.LabAutosaveStore
import com.circuitlab.app.common.CrashLog
import com.circuitlab.app.domain.analysis.CircuitDiagnostics
import com.circuitlab.app.domain.analysis.CircuitTopology
import com.circuitlab.app.domain.analysis.DynamicAnalyzer
import com.circuitlab.app.domain.engine.CachingCircuitEngine
import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.isSource
import com.circuitlab.app.ui.circuit.CanvasCoordinates
import com.circuitlab.app.ui.circuit.CanvasVec
import com.circuitlab.app.ui.circuit.CanvasWire
import com.circuitlab.app.ui.circuit.CircuitCanvas
import com.circuitlab.app.ui.circuit.CircuitDiagnosticsPanel
import com.circuitlab.app.ui.circuit.diagnosticsBadgeState
import com.circuitlab.app.ui.circuit.diagnosticsSeverityColor
import com.circuitlab.app.ui.circuit.scene.ComponentOrientation
import com.circuitlab.app.ui.circuit.scene.SceneLayoutMode
import com.circuitlab.app.ui.circuit.textbookLabel
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.LabSwitch
import com.circuitlab.app.ui.editor.EditorHistory
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import com.circuitlab.app.ui.editor.connectionWarning
import com.circuitlab.app.ui.editor.hasWireBetween
import com.circuitlab.app.ui.editor.terminalSideName
import com.circuitlab.app.ui.glass.GlassActionBar
import com.circuitlab.app.ui.glass.components.rememberGatedFloatAsState
import com.circuitlab.app.ui.glass.components.GlassCheckbox
import com.circuitlab.app.ui.glass.components.GlassChip
import com.circuitlab.app.ui.glass.components.GlassIconButton
import com.circuitlab.app.ui.glass.components.GlassMenuSurface
import com.circuitlab.app.ui.glass.components.GlassPopover
import com.circuitlab.app.ui.glass.components.GlassSlideToConfirm
import com.circuitlab.app.ui.glass.components.GlassTabs
import com.circuitlab.app.ui.glass.components.GlassTextInput
import com.circuitlab.app.ui.glass.components.glassSurface
import com.circuitlab.app.ui.glass.engine.GlassMorphMath
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.glass.engine.GlassSpringKind
import com.circuitlab.app.ui.glass.GlassActionIcon
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.GlassActionSegment
import com.circuitlab.app.ui.glass.GlassIconCapsule
import com.circuitlab.app.ui.glass.GlassIconSegment
import com.circuitlab.app.ui.circuit.LEGEND_ENTRIES
import com.circuitlab.app.ui.circuit.powerVisual
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.circuitlab.app.ui.glass.components.glassSpring
import com.circuitlab.app.ui.glass.components.liquidClickable
import com.circuitlab.app.ui.glass.components.liquidPress
import com.circuitlab.app.ui.glass.components.rememberGlassPressFraction
import com.circuitlab.app.ui.glass.engine.GlassEngine
import androidx.compose.foundation.interaction.MutableInteractionSource

/**
 * 电路实验室 V5 布局契约：
 * - 56dp 顶栏（左退出玻璃胶囊键 + 标题/实验名 + 右五键玻璃连体胶囊
 *   撤销/重做/警示/AI/三点，警示常驻：没问题绿色对勾、有真故障
 *   变警示+数量角标；搭建中状态不报问题）+
 *   画布铺满剩余空间（≥65%）+ 64dp 底部玻璃连体胶囊操作栏
 *   （主胶囊预留由 MainActivity 外层处理）；顶栏五键/退出/右下
 *   两键/底部栏全部共用 GlassCapsuleBar 真透镜（跟手滑动、静止
 *   90% 拖动弹簧扩大到调节值、松手缩回、点按弹性弹跳微过冲、
 *   松手立即触发，每段触控 ≥44dp）；
 * - 工具箱/参数/导线/实验详情均为覆盖画布的 BottomSheet，打开不改变画布尺寸，
 *   参数 Sheet 三档 peek/half/full，打开时相机平移使选中元件在未遮挡区可见；
 * - 状态胶囊在画布顶部左上，右侧单行提示（≤24 字、3 秒淡出、带作用域
 *   有效期，永不进入电路区域，L09）；右下适应/网格两键玻璃连体胶囊（每段 44dp 触控）；
 * - 导线改为连线模式（工具箱「连线」/底部栏开关）：拖端子橡皮筋吸附或点选两端子，
 *   旧存档中的导线元件（W）仍可显示/求解/删除，只是不再新放置；
 * - 非法连接 Snackbar 警告不阻止（可撤销）；溢出菜单为分组玻璃面板（4.8），
 *   清空二次确认+5 秒撤销；抽屉为近不透明玻璃底（≥97%，画布文字不透出，
 *   4.9/L12）+ 弹簧弹性开合（微过冲/形变/内容错峰，可中断速度连续），
 *   详情读数/说明/仿真（4.10）；
 * - 6 步 CoachMark 首次引导，可跳过、更多菜单可重开。
 *
 * 数据保护：只通过 EditorState 不可变更新 + 历史栈，模型/连接/引擎/存档格式不变。
 */
private enum class LabSheet { NONE, TOOLBOX, PARAM, WIRE, DETAILS }

/**
 * 抽屉开合弹簧（与英语助手面板弹性同级）：阻尼比 0.72 约 3% 微过冲，
 * 过冲只表现为贴底锚定的 scaleY 拉伸/圆角收紧（见 LabBottomSheet），
 * 位移钳制不越过贴底位置，底栏不露幽灵图标。Animatable.animateTo
 * 默认以当前速度为初速度，中途反向打开/收起速度连续、不跳变。
 */
private val LabSheetSpring: androidx.compose.animation.core.SpringSpec<Float>
    get() = glassSpring(GlassSpringKind.POP)

/** 三档高度切换弹簧：阻尼更高、几乎无过冲，避免档位间布局弹跳。 */
private val LabSheetTierSpring: androidx.compose.animation.core.SpringSpec<Float>
    get() = glassSpring(GlassSpringKind.SETTLE)

/**
 * 工具箱高度档位（占整屏高比例，袁总要求）：拖把手只调大小、绝不
 * 下拖关闭，关闭改点画布空白处（或再点工具箱键/放置元件后收起）。
 * 最小档仍容标题+可滚动元件区（网格内部滚动、文字不截断）；最大档
 * 不遮顶栏（顶栏+状态栏约占屏高一成余，0.82 留足）。松手弹簧吸附
 * 最近档；拖动中钳制在 [MIN, MAX] 内跟手实时变化。
 */
private const val TOOLBOX_MIN_FRACTION = 0.38f
private const val TOOLBOX_HALF_FRACTION = 0.55f
private const val TOOLBOX_MAX_FRACTION = 0.82f
private val ToolboxSnapFractions = listOf(
    TOOLBOX_MIN_FRACTION, TOOLBOX_HALF_FRACTION, TOOLBOX_MAX_FRACTION
)

// 静态表顶层化：此前工具箱/详情/速度/读数表头每重组新建列表。
private val ToolboxCommonTypes = listOf(
    ComponentType.POWER_SOURCE, ComponentType.SWITCH, ComponentType.RESISTOR,
    ComponentType.LAMP, ComponentType.RHEOSTAT, ComponentType.AMMETER,
    ComponentType.VOLTMETER
)
private val ToolboxMoreTypes = listOf(
    ComponentType.MOTOR, ComponentType.LED, ComponentType.BELL,
    ComponentType.SPDT_SWITCH, ComponentType.BATTERY_PACK,
    ComponentType.RESISTANCE_BOX
)
private val ToolboxGroups = listOf(
    "常用元件" to ToolboxCommonTypes,
    "更多元件（九年级常见）" to ToolboxMoreTypes
)
private val DetailsTabLabels = listOf("读数", "说明", "运行")
private val AnimSpeedLabels = listOf("0.5×", "1×", "1.75×")
private val AnimSpeedValues = listOf(0.5f, 1f, 1.75f)
private val ReadingsHeadLabels = listOf("电压（V）", "电流（A）", "功率（W）")

/** 工具箱高度持久化 key（与 lab_guide_seen 同一 SharedPreferences）。 */
private const val TOOLBOX_FRACTION_PREF = "toolbox_height_fraction"

@Composable
fun LabScreen(
    onSaveExperiment: (String, String) -> Unit = { _, _ -> },
    experiments: List<Pair<String, String>> = emptyList(),
    initialEditorJson: String? = null,
    // 二级页退出：顶栏退出键触发（系统返回/边缘滑动由上层同效处理）
    onExit: (() -> Unit)? = null,
    // AI 对话窗未配置时的「去 AI 设置」入口；null 时窗内只给文字指引
    onOpenAiSettings: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val engine = remember { CachingCircuitEngine(MnaCircuitEngine()) }
    // 自动保存恢复（任务8）：实验室页不保活、离开即销毁，状态不能只放
    // remember。初始裁决：新转入电路优先；转入值与已消费相同（MainActivity
    // 不清 initialEditorJson 的残留）或无转入时恢复上次自动保存（含清空后
    // 的空状态）；从未保存过才用示例。裁决细节见 data/LabAutosaveStore。
    val autosaveStore = remember { LabAutosaveStore.create(context) }
    val restoredAutosave = remember(initialEditorJson) {
        autosaveStore.resolveInitial(initialEditorJson)
    }
    val editorState = remember(initialEditorJson) {
        mutableStateOf(restoredAutosave?.editor ?: defaultDemo())
    }
    val editor = editorState.value
    val history = remember { EditorHistory() }
    var historyTick by remember { mutableIntStateOf(0) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var selectedWireId by remember { mutableStateOf<String?>(null) }
    // 电路问题面板点条目定位时整组高亮的元件（短路通路等），电路变化即清
    var diagnosticHighlightIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingTerminal by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var placingType by remember { mutableStateOf<ComponentType?>(null) }
    var wiringMode by remember { mutableStateOf(false) }
    // 实物模拟模式（V32）：与符号模式共用 EditorState/引擎/自动保存，
    // 只换画布呈现与器材入口；模式选择持久化，下次进实验室保持。
    var physicalMode by remember {
        mutableStateOf(
            runCatching {
                context.getSharedPreferences("circuit_lab", 0)
                    .getBoolean("lab_physical_mode", false)
            }.getOrDefault(false)
        )
    }
    var physicalDrawerOpen by remember { mutableStateOf(false) }
    var placingItem by remember { mutableStateOf<PhysicalItem?>(null) }
    // 画布顶部单行提示（L09）：带作用域/属主，过期立即清（见 LabHint.kt）
    var hintState by remember { mutableStateOf<LabHint?>(null) }
    var hintToken by remember { mutableLongStateOf(0L) }
    var showLegend by remember { mutableStateOf(false) }
    // AI 对话窗开关（顶栏五键内唯一 AI 入口触发，会话在
    // AiChatPanel 进程内保留）；点一次立即打开/关闭
    var aiChatOpen by remember { mutableStateOf(false) }
    // 电路检查面板开关（顶栏警示段常驻触发，没问题也可点开看）
    var diagnosticsOpen by remember { mutableStateOf(false) }
    var experimentName by remember(initialEditorJson) {
        mutableStateOf(
            restoredAutosave?.name
                ?: if (restoredAutosave != null || initialEditorJson != null) {
                    "打开的实验"
                } else {
                    "示例实验 · 串联"
                }
        )
    }
    var editingName by remember { mutableStateOf(false) }
    var saveFeedback by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf(LabSheet.NONE) }
    var displayedSheet by remember { mutableStateOf(LabSheet.NONE) }
    var sheetTier by remember { mutableIntStateOf(1) } // 0 peek / 1 half / 2 full
    // 工具箱高度（比例）：只在 LabBottomSheet 的 layout 阶段读取，
    // 拖把手逐像素写入只触发抽屉 relayout、不重组整页、不经帧门。
    // 上次档位持久化恢复（读失败回半屏）；会话内开关工具箱不重置。
    val toolboxFractionState = remember {
        mutableFloatStateOf(
            runCatching {
                context.getSharedPreferences("circuit_lab", 0)
                    .getFloat(TOOLBOX_FRACTION_PREF, TOOLBOX_HALF_FRACTION)
            }.getOrDefault(TOOLBOX_HALF_FRACTION)
                .coerceIn(TOOLBOX_MIN_FRACTION, TOOLBOX_MAX_FRACTION)
        )
    }
    val sheetScope = rememberCoroutineScope()
    var toolboxSnapJob by remember { mutableStateOf<Job?>(null) }
    var detailsTab by remember { mutableIntStateOf(0) } // 0 读数 / 1 说明 / 2 仿真（默认读数，4.10）
    var showMoreMenu by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var coachStep by remember {
        mutableStateOf<Int?>(
            if (runCatching {
                    !context.getSharedPreferences("circuit_lab", 0)
                        .getBoolean("lab_guide_seen", false)
                }.getOrDefault(false)
            ) 0 else null
        )
    }
    var showLabels by remember { mutableStateOf(true) }
    var showValues by remember { mutableStateOf(true) }
    // P1 scene 管线：示例/自动整理走矩形回路，整理结果回写坐标+朝向后切回保留坐标；
    // 朝向不进 EditorState 存档格式（格式不变），由本层持有并随自动保存独立
    // key 落盘恢复；旧存档无朝向时为空（横向缺省）。
    var rectangularLayout by remember(initialEditorJson) {
        mutableStateOf(restoredAutosave?.rectangularLayout ?: (initialEditorJson == null))
    }
    // 排版形式（V14）：pendingArrangeMode 为待执行的整理形式（非空时传给
    // 画布，整理结果回写坐标+朝向后清回保留坐标，与原自动排布同一路径）；
    // currentLayoutForm 为菜单打勾的当前形式，手动拖动/撤销/重做后清为空
    // （已不是纯粹的该形式）。rectangularLayout 保留作自动保存兼容标记：
    // 待整理时为 true，回写完成后 false。形式本身不落盘，恢复后以
    // rectangularLayout 推断（true 视为矩形回路待整理，与旧行为一致）。
    var pendingArrangeMode by remember(initialEditorJson) {
        mutableStateOf<SceneLayoutMode?>(
            if (rectangularLayout) SceneLayoutMode.RECTANGULAR_LOOP else null
        )
    }
    var currentLayoutForm by remember(initialEditorJson) {
        mutableStateOf<SceneLayoutMode?>(
            if (rectangularLayout) SceneLayoutMode.RECTANGULAR_LOOP else null
        )
    }
    var orientations by remember(initialEditorJson) {
        mutableStateOf<Map<String, ComponentOrientation>>(
            restoredAutosave?.orientations
                // 识别转入：朝向随元件 vertical 字段进来，按原图朝向显示
                ?: editor.components.filter { it.vertical }
                    .associate { it.id to ComponentOrientation.VERTICAL }
        )
    }
    // 自动保存副作用：编辑器/实验名/朝向/矩形标记任一变更都落盘。
    // 防抖 500ms（拖动、滑杆连续变更不逐帧写盘）+ 节流上限 2s（连续
    // 变更不停也至少存一次）；离开实验室页销毁时 onDispose 立即补存
    // 最新快照，防抖窗口内切走不丢。撤销/重做栈不持久化（恢复后为空）。
    // 保存失败在存储层吞异常降级，不闪退，下一次变更会再存。
    val latestAutosave by rememberUpdatedState(
        LabAutosave(
            editor = editor,
            name = experimentName,
            orientations = orientations,
            rectangularLayout = rectangularLayout,
            // 已消费的转入 JSON 随每次保存一并记录；示例兜底时记录当前
            // 转入值（损坏转入也算消费过），无转入时为 null。
            sourceInitialJson = restoredAutosave?.sourceInitialJson ?: initialEditorJson
        )
    )
    val lastAutosaveAt = remember { longArrayOf(System.currentTimeMillis()) }
    LaunchedEffect(editor, experimentName, orientations, rectangularLayout) {
        val throttleWaitMs = (
            lastAutosaveAt[0] + LAB_AUTOSAVE_MAX_WAIT_MS - System.currentTimeMillis()
            ).coerceAtLeast(0L)
        delay(minOf(LAB_AUTOSAVE_DEBOUNCE_MS, throttleWaitMs))
        lastAutosaveAt[0] = System.currentTimeMillis()
        autosaveStore.save(latestAutosave)
    }
    DisposableEffect(Unit) {
        onDispose { autosaveStore.save(latestAutosave) }
    }
    var unplacedLabelCount by remember { mutableIntStateOf(0) }
    var showGrid by remember { mutableStateOf(true) }
    var animEnabled by remember { mutableStateOf(true) }
    var animRunning by remember { mutableStateOf(true) }
    var animSpeed by remember { mutableFloatStateOf(1f) } // 三档：0.5 / 1 / 1.75
    var stepSignal by remember { mutableIntStateOf(0) }
    var resetSignal by remember { mutableIntStateOf(0) }
    var viewportResetSignal by remember { mutableIntStateOf(0) }
    var fitSignal by remember { mutableIntStateOf(0) }
    var focusSignal by remember { mutableIntStateOf(0) }
    var changedId by remember { mutableStateOf<String?>(null) }
    var changedSignal by remember { mutableIntStateOf(0) }
    var deletingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deletingWireIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 画布几何只在回调/落点换算时读：普通持有者而非快照状态，
    // onGloballyPositioned 写入不触发整页重组（同 canvasCamera）。
    val canvasGeometry = remember {
        object {
            var rootPos = Offset.Zero
            var sizePx = IntSize.Zero
        }
    }
    // 画布相机变换持有者（scale to panPx）：只在工具箱拖放落点换算时读，
    // 不在组合期读取，相机平移/缩放高频回调不触发整页重组。
    val canvasCamera = remember { mutableStateOf(1f to Offset.Zero) }
    var dragHistoryFor by remember { mutableStateOf<String?>(null) }
    // V16 工具箱拖入串线预览：手指画布内坐标（传画布算候选高亮/振动）
    // 与画布回报的候选导线（松手放置时据此串入）；拖动结束清掉。
    // 拖动点以 State 传画布（画布 snapshotFlow 收集），Lab 组合
    // 只读 derived 布尔：拖动每 MOVE 不再重组整个 LabScreen。
    val toolboxDragPointState = remember { mutableStateOf<Offset?>(null) }
    val toolboxDragging by remember {
        derivedStateOf { toolboxDragPointState.value != null }
    }
    // 候选只在松手放置时读：普通持有者，画布回报不触发重组。
    val toolboxDragCandidate = remember {
        object { var value: Pair<String, Boolean>? = null }
    }
    var lastParamKey by remember { mutableStateOf<String?>(null) }
    var lastParamAt by remember { mutableLongStateOf(0L) }
    var snackText by remember { mutableStateOf<String?>(null) }
    var snackAction by remember { mutableStateOf<String?>(null) }
    var snackTick by remember { mutableIntStateOf(0) }
    var snackDurationMs by remember { mutableLongStateOf(3600L) }

    fun showHint(
        text: String,
        scope: LabHintScope = LabHintScope.TRANSIENT,
        ownerId: String? = null
    ) {
        hintToken++
        hintState = makeLabHint(text, scope, ownerId, hintToken)
    }

    /** 清提示；若仍在连线/放置模式，回落到对应模式提示（模式未结束不丢引导）。 */
    fun clearHint() {
        hintToken++
        hintState = when {
            wiringMode -> makeLabHint(
                "连线中：拖动端子", LabHintScope.WIRING, token = hintToken
            )
            placingType != null -> makeLabHint(
                "放置${typeName(placingType!!)}：点击画布",
                LabHintScope.PLACING, token = hintToken
            )
            else -> null
        }
    }

    /** 抽屉关闭时清选中类提示（选中本身保留，文案不得过期，L09）。 */
    fun clearSelectionHints() {
        val scope = hintState?.scope
        if (scope == LabHintScope.SELECTION || scope == LabHintScope.WIRE_SELECTION) {
            clearHint()
        }
    }

    fun showSnack(text: String, action: String? = null, durationMs: Long = 3600L) {
        snackText = text
        snackAction = action
        snackDurationMs = durationMs
        snackTick++
    }
    LaunchedEffect(snackTick) {
        if (snackTick == 0) return@LaunchedEffect
        delay(snackDurationMs)
        snackText = null
        snackAction = null
    }

    // 组合期计算全部降级：引擎/分析器对异常拓扑抛错不能闪退整页
    val circuit = remember(editor) {
        runCatching { editor.toCircuit() }.getOrElse { EditorState().toCircuit() }
    }
    val solution = remember(circuit) {
        runCatching { engine.solve(circuit) }.getOrElse {
            CircuitSolution(
                emptyMap(), emptyMap(), CircuitFault.UNSUPPORTED,
                "当前连接关系无法求解，请检查接线。"
            )
        }
    }
    val showDetails = sheet == LabSheet.DETAILS
    val structureLines = remember(circuit, showDetails) {
        if (!showDetails) emptyList()
        else runCatching { DynamicAnalyzer.analyzeStructure(circuit) }
            .getOrElse { listOf("说明暂不可用，请先检查接线。") }
    }
    val positions = remember(editor) {
        editor.components.associate { it.id to Offset(it.x, it.y) }
    }
    val uncertainIds = remember(editor) {
        editor.components.filter { it.confidence.isFinite() && it.confidence < 0.8 }
            .map { it.id }.toSet()
    }
    val componentIdsHash = editor.components.fold(0) { acc, c -> acc * 31 + c.id.hashCode() }
    val connectedKeys = remember(editor.wires, componentIdsHash) {
        editor.connectedTerminalKeys()
    }
    val canvasWires = remember(editor.wires) {
        editor.wires.map {
            CanvasWire(
                it.id, it.fromComponent, it.fromIndex == 0, it.toComponent, it.toIndex == 0,
                fromTerminalIndex = it.fromIndex, toTerminalIndex = it.toIndex
            )
        }
    }
    val status = remember(circuit, solution) { circuitStatus(editor, solution) }
    // 接线/参数变化后旧的问题定位高亮失效，清掉避免误导
    LaunchedEffect(circuit) { diagnosticHighlightIds = emptySet() }

    var reasoning by remember {
        mutableStateOf(listOf("调节滑片、闭合或断开开关、修改数值后，这里将逐步说明各量变化的原因。"))
    }
    var prevSnapshot by remember { mutableStateOf<Pair<Circuit, CircuitSolution>?>(null) }
    LaunchedEffect(circuit, showDetails) {
        if (!showDetails) return@LaunchedEffect
        delay(180)
        val prev = prevSnapshot
        if (prev != null && prev.first != circuit) {
            reasoning = runCatching {
                DynamicAnalyzer.analyze(prev.first, prev.second, circuit, solution)
            }.getOrElse { listOf("分步说明暂不可用；图中数值已按最新连接重新计算。") }
        }
        prevSnapshot = circuit to solution
    }

    LaunchedEffect(deletingIds, deletingWireIds) {
        if (deletingIds.isEmpty() && deletingWireIds.isEmpty()) return@LaunchedEffect
        delay(240)
        var next = editorState.value
        deletingIds.forEach { next = next.withoutComponent(it) }
        deletingWireIds.forEach { next = next.withoutWire(it) }
        editorState.value = next
        // 朝向表同步清掉已删元件：nextId 会复用 id，残留的 VERTICAL
        // 会让新放置的电源/电池组继承旧元件竖放（撤销时朝向由
        // 历史状态的 vertical 字段重建，不受影响）。
        orientations = orientations - deletingIds
        deletingIds = emptySet()
        deletingWireIds = emptySet()
    }

    // 提示有效期（L09）：普通提示 3 秒淡出；模式提示随模式存续，
    // 选中/待连/模式一结束立即清掉对应提示，杜绝过期文案。
    LaunchedEffect(hintState?.token) {
        val current = hintState ?: return@LaunchedEffect
        if (current.persistent) return@LaunchedEffect
        delay(LAB_HINT_DISPLAY_MS)
        if (hintState?.token == current.token) clearHint()
    }
    LaunchedEffect(selectedId, selectedWireId, placingType, wiringMode, pendingTerminal, solution.fault) {
        val current = hintState ?: return@LaunchedEffect
        val stale = isLabHintStale(
            hint = current,
            selectedId = selectedId,
            selectedWireId = selectedWireId,
            placingActive = placingType != null,
            wiringMode = wiringMode,
            pendingOwnerId = pendingTerminal?.let { pendingHintOwner(it.first, it.second) },
            warningActive = solution.fault == CircuitFault.SHORT_CIRCUIT
        )
        if (stale) clearHint()
    }
    LaunchedEffect(sheet) {
        if (sheet == LabSheet.NONE) clearSelectionHints()
    }
    // 短路警告走顶部单行提示（故障存续常驻、解除即清），不再用画布内长条
    LaunchedEffect(solution.fault) {
        if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
            showHint("⚠ 短路：请先断开开关", LabHintScope.WARNING)
        }
    }

    // Sheet 覆盖画布不改尺寸；参数 Sheet 打开/换档/换元件时平移相机保选中可见
    // 三档（4.9）：0 收起摘要 / 1 半屏（≤50%）/ 2 全屏；工具箱高度
    // 由拖把手调档（toolboxFractionState，只在 layout 阶段读，拖动
    // 不重组整页），此处仅作相机内边距估算、不用其实时值。
    val sheetFraction = when (sheet) {
        LabSheet.PARAM, LabSheet.DETAILS -> when (sheetTier) {
            0 -> 0.30f
            2 -> 0.95f
            else -> 0.50f
        }
        LabSheet.TOOLBOX -> TOOLBOX_HALF_FRACTION
        LabSheet.WIRE -> 0.30f
        LabSheet.NONE -> 0f
    }
    LaunchedEffect(sheet, sheetTier, selectedId) {
        // 参数面板与详情读数点行都把选中元件平移到未遮挡区（4.3/4.10）
        if ((sheet == LabSheet.PARAM || sheet == LabSheet.DETAILS) &&
            selectedId != null
        ) focusSignal++
    }
    LaunchedEffect(sheet) {
        if (sheet != LabSheet.NONE) displayedSheet = sheet
    }

    fun pushHistory() {
        history.push(editorState.value)
        historyTick++
    }

    fun commit(next: EditorState) {
        if (next == editorState.value) return
        pushHistory()
        editorState.value = next
    }

    fun validateSelection() {
        if (selectedId != null && editorState.value.component(selectedId!!) == null) {
            selectedId = null
            if (sheet == LabSheet.PARAM) sheet = LabSheet.NONE
        }
        if (selectedWireId != null &&
            editorState.value.wires.none { it.id == selectedWireId }
        ) {
            selectedWireId = null
            if (sheet == LabSheet.WIRE) sheet = LabSheet.NONE
        }
        if (pendingTerminal != null &&
            editorState.value.component(pendingTerminal!!.first) == null
        ) {
            pendingTerminal = null
        }
    }

    fun undo() {
        val prev = history.undo(editorState.value) ?: return
        editorState.value = prev
        // 朝向表与恢复的坐标同步（排版回写时 vertical 已随坐标入历史，
        // 撤销排版须连朝向一起回退，否则符号朝向与位置对不上）
        orientations = prev.components.filter { it.vertical }
            .associate { it.id to ComponentOrientation.VERTICAL }
        currentLayoutForm = null
        pendingArrangeMode = null
        rectangularLayout = false
        historyTick++
        deletingIds = emptySet(); deletingWireIds = emptySet()
        placingType = null
        validateSelection()
    }

    fun redo() {
        val next = history.redo(editorState.value) ?: return
        editorState.value = next
        orientations = next.components.filter { it.vertical }
            .associate { it.id to ComponentOrientation.VERTICAL }
        currentLayoutForm = null
        pendingArrangeMode = null
        rectangularLayout = false
        historyTick++
        deletingIds = emptySet(); deletingWireIds = emptySet()
        placingType = null
        validateSelection()
    }

    /**
     * AI 指令执行（V15，V16 免确认）：对最新电路逐条校验执行，删除/
     * 清空也直接执行、不再二次确认；变更走 commit 入历史栈可撤销；
     * 排版走与菜单相同的画布整理回写路径；撤销/重做走历史栈。
     */
    fun applyAiCommands(
        commands: List<AiCircuitCommand>
    ): AiCommandExecution {
        val result = executeAiCommands(editorState.value, commands)
        if (result.undoRequested) {
            if (!history.canUndo) {
                return result.copy(
                    applied = emptyList(),
                    rejected = listOf("没有可撤销的操作。"),
                    undoRequested = false
                )
            }
            undo()
            return result
        }
        if (result.redoRequested) {
            if (!history.canRedo) {
                return result.copy(
                    applied = emptyList(),
                    rejected = listOf("没有可重做的操作。"),
                    redoRequested = false
                )
            }
            redo()
            return result
        }
        if (result.editor != editorState.value) {
            val beforeIds = editorState.value.components.map { it.id }.toSet()
            commit(result.editor)
            // AI 新增元件默认横放、删除/清空不留朝向残留：只保留执行
            // 前后都存在的元件朝向，防复用 id 继承旧竖放；同批先删
            // 后加复用 id 时，新元件 vertical=false，清掉竖直残留。
            val afterById = result.editor.components.associateBy { it.id }
            val deletedInBatch = result.applied.any {
                it.startsWith("已删除") || it.startsWith("已清空")
            }
            orientations = orientations.filter { (id, orientation) ->
                val comp = afterById[id]
                comp != null && id in beforeIds &&
                    !(deletedInBatch && !comp.vertical &&
                        orientation == ComponentOrientation.VERTICAL)
            }
            validateSelection()
        }
        val form = result.layoutForm
        if (form != null) {
            if (editorState.value.components.isEmpty()) {
                return result.copy(
                    applied = result.applied.filterNot {
                        it.startsWith("排版换成")
                    },
                    rejected = result.rejected + "画布上还没有元件，不用换排版。",
                    layoutForm = null
                )
            }
            currentLayoutForm = form
            pushHistory()
            pendingArrangeMode = form
            rectangularLayout = true
            viewportResetSignal++
        }
        return result
    }

    /** 参数修改：同一滑杆连续拖动只入一次历史；触发画布 300ms 变化高亮。 */
    fun updateParam(id: String, key: String, transform: (PlacedComponent) -> PlacedComponent) {
        val cur = editorState.value.component(id) ?: return
        val next = transform(cur)
        if (next == cur) return
        val now = System.currentTimeMillis()
        if (key != lastParamKey || now - lastParamAt > 900L) pushHistory()
        lastParamKey = key
        lastParamAt = now
        editorState.value = editorState.value.withComponent(next)
        changedId = id
        changedSignal++
    }

    /**
     * 放置落点（V15 严格落点）：等于手指松开位置，只做防出界钳制
     * （中心离画布边至少半个元件），禁止网格吸附、禁止找空位改位
     * ——被占也照放（重叠由用户自己挪），元件不许自己跳到别处。
     * preferred 为经相机逆变换（缩放/平移）的归一化世界坐标。
     */
    fun resolvePlacement(
        state: EditorState, preferredX: Float, preferredY: Float
    ): Pair<Float, Float> {
        val px = if (preferredX.isFinite()) preferredX else 0.5f
        val py = if (preferredY.isFinite()) preferredY else 0.5f
        if (canvasGeometry.sizePx.width <= 0 || canvasGeometry.sizePx.height <= 0 || density <= 0f) {
            return px.coerceIn(0f, 1f) to py.coerceIn(0f, 1f)
        }
        val vpW = canvasGeometry.sizePx.width / density
        val vpH = canvasGeometry.sizePx.height / density
        val halfW = 36f
        val halfH = 24f
        val cx = if (halfW * 2f < vpW) {
            (px * vpW).coerceIn(halfW, vpW - halfW)
        } else vpW / 2f
        val cy = if (halfH * 2f < vpH) {
            (py * vpH).coerceIn(halfH, vpH - halfH)
        } else vpH / 2f
        return (cx / vpW) to (cy / vpH)
    }

    fun addComponentAt(
        type: ComponentType, preferredX: Float, preferredY: Float,
        insertWireId: String? = null, insertFlip: Boolean = false
    ) {
        // 导线已改连线模式，不再放置导线元件（旧 W 存档仍兼容显示/求解）
        if (type == ComponentType.WIRE) {
            wiringMode = true
            sheet = LabSheet.NONE
            showHint("连线中：拖动端子", LabHintScope.WIRING)
            return
        }
        val state = editorState.value
        if (state.components.size >= EditorState.MAX_COMPONENTS) {
            showSnack("元件数量已达上限（最多 ${EditorState.MAX_COMPONENTS} 个），请先删除部分元件。")
            return
        }
        val (x, y) = resolvePlacement(state, preferredX, preferredY)
        val id = nextId(state.components.map { it.id }, "c")
        val label = nextLabel(state, type)
        val placed = PlacedComponent.create(id = id, type = type, x = x, y = y, label = label)
            .let {
                if (type == ComponentType.LAMP) {
                    it.copy(resistance = it.ratedVoltage * it.ratedVoltage / it.ratedPower)
                } else it
            }
        // V16：落在导线小范围内则放置并串入（断开原线、左右端接上），
        // 一次 commit 一步撤销；串入不合资格时退回普通放置不丢元件。
        val withPlaced = state.copy(components = state.components + placed)
        val inserted = insertWireId?.let { wireId ->
            val w1 = nextId(withPlaced.wires.map { it.id }, "w")
            val w2 = nextId(withPlaced.wires.map { it.id } + w1, "w")
            withPlaced.insertIntoWire(id, wireId, insertFlip, w1, w2)
        }
        // 新放置默认横放（电源/电池组同此，PlacedComponent.vertical
        // 缺省 false）：先清同 id 旧元件残留朝向，工具箱拖入与点选
        // 点放共用此入口，首帧即横放，不继承已删/已清空元件的竖放。
        orientations = orientations - id
        commit(inserted ?: withPlaced)
        // 放置（点选点画布/拖入画布共用此入口）只放置+选中高亮，
        // 不自动打开参数 Sheet/详情抽屉；拖放时一并关掉工具箱露出画布。
        // 用户主动点元件（onComponentClick）或点「详情」键才打开。
        selectedId = id
        selectedWireId = null
        placingType = null
        sheet = LabSheet.NONE
        // 「已添加」是一次性回显（TRANSIENT，3 秒淡出）：若用 SELECTION，
        // 上面 sheet 关闭的副作用会把刚发的提示立即清掉（拖放路径）。
        showHint(
            if (inserted != null) "已添加${typeName(type)} $label 并串入导线"
            else "已添加${typeName(type)} $label"
        )
    }

    /** 实物器材放置：落点即手指松开处（addComponentAt 严格落点）；
     *  干电池放置后电压改 1.5V；导线条目进入连线模式。 */
    fun addPhysicalAt(item: PhysicalItem, preferredX: Float, preferredY: Float) {
        if (item.type == ComponentType.WIRE) {
            wiringMode = true
            physicalDrawerOpen = false
            placingItem = null
            showHint("连线中：点两个接线柱", LabHintScope.WIRING)
            return
        }
        addComponentAt(item.type, preferredX, preferredY)
        if (item.dryCell) {
            val placedId = selectedId
            val placed = placedId?.let { editorState.value.component(it) }
            if (placed != null && placed.type == ComponentType.POWER_SOURCE) {
                editorState.value = editorState.value.withComponent(
                    placed.copy(voltage = 1.5)
                )
                showHint("已添加干电池 ${placed.label} · 1.5 V")
            }
        }
        placingItem = null
        physicalDrawerOpen = false
    }

    /** 实物模式点按开关开合 / 双掷切换（详情长按打开）。 */
    fun togglePhysicalSwitch(id: String) {
        val comp = editorState.value.component(id) ?: return
        when (comp.type) {
            ComponentType.SWITCH -> {
                updateParam(id, "switch-$id") { it.copy(closed = !it.closed) }
                showHint(
                    "${comp.label} ${if (!comp.closed) "已闭合" else "已断开"}"
                )
            }
            ComponentType.SPDT_SWITCH -> {
                val next = if (comp.spdtPosition == 0) 1 else 0
                updateParam(id, "spdt-$id") { it.copy(spdtPosition = next) }
                showHint(
                    "${comp.label} ${if (next == 0) "接右上端" else "接右下端"}"
                )
            }
            else -> Unit
        }
    }

    /**
     * V16 已有未接线元件拖到导线上松手：串入该导线（断开原线、两端接
     * 元件左右端）。与本次拖动移动同一手势：移动已入历史则不重复入栈，
     * 一次撤销同时回退位置与接线。
     */
    fun insertDraggedIntoWire(id: String, wireId: String, flip: Boolean) {
        val cur = editorState.value
        val w1 = nextId(cur.wires.map { it.id }, "w")
        val w2 = nextId(cur.wires.map { it.id } + w1, "w")
        val next = cur.insertIntoWire(id, wireId, flip, w1, w2) ?: return
        if (dragHistoryFor != id) pushHistory()
        editorState.value = next
        selectedId = id
        selectedWireId = null
        val label = cur.component(id)?.label ?: id
        showHint("$label 已串入导线，两端已接上")
    }

    /** 建线统一入口（点选/拖拽共用）：非法只 Snackbar 警告、不阻止。 */
    fun connectTerminals(fromId: String, fromIndex: Int, toId: String, toIndex: Int) {
        val state = editorState.value
        if (state.component(fromId) == null || state.component(toId) == null) {
            pendingTerminal = null
            return
        }
        when {
            state.hasWireBetween(fromId, fromIndex, toId, toIndex) ->
                showSnack("这两个端子之间已有导线连接。")
            state.wires.size >= EditorState.MAX_WIRES ->
                showSnack("导线数量已达上限（最多 ${EditorState.MAX_WIRES} 根），请先删除部分导线。")
            else -> {
                val warning = state.connectionWarning(fromId, fromIndex, toId, toIndex)
                val wire = WireLink.of(
                    id = nextId(state.wires.map { it.id }, "w"),
                    fromComponent = fromId, fromIndex = fromIndex,
                    toComponent = toId, toIndex = toIndex
                )
                commit(state.copy(wires = state.wires + wire))
                val fromLabel = state.component(fromId)?.label ?: fromId
                val toLabel = state.component(toId)?.label ?: toId
                if (warning != null) {
                    showSnack(warning, action = "撤销")
                } else {
                    val fromComp = state.component(fromId)
                    val toComp = state.component(toId)
                    showHint(
                        "已连接 $fromLabel" + terminalSideName(
                            fromIndex,
                            orientations[fromId] == ComponentOrientation.VERTICAL,
                            fromComp?.type == ComponentType.SPDT_SWITCH
                        ) + "—$toLabel" + terminalSideName(
                            toIndex,
                            orientations[toId] == ComponentOrientation.VERTICAL,
                            toComp?.type == ComponentType.SPDT_SWITCH
                        )
                    )
                }
            }
        }
        pendingTerminal = null
    }

    fun onTerminalTap(componentId: String, index: Int) {
        if (editorState.value.component(componentId) == null) {
            pendingTerminal = null
            return
        }
        val pending = pendingTerminal
        if (pending != null && editorState.value.component(pending.first) == null) {
            pendingTerminal = null
            showHint("该元件已删除，请重新选择端子")
            return
        }
        val tappedLabel = editorState.value.component(componentId)?.label ?: componentId
        when {
            pending == null -> {
                pendingTerminal = componentId to index
                val tappedComp = editorState.value.component(componentId)
                showHint(
                    "已选 $tappedLabel" + terminalSideName(
                        index,
                        orientations[componentId] == ComponentOrientation.VERTICAL,
                        tappedComp?.type == ComponentType.SPDT_SWITCH
                    ) + "：请选择另一个端子",
                    LabHintScope.PENDING,
                    pendingHintOwner(componentId, index)
                )
            }
            pending.first == componentId && pending.second == index -> {
                pendingTerminal = null
                clearHint()
            }
            else -> connectTerminals(pending.first, pending.second, componentId, index)
        }
    }

    fun requestDeleteComponent(id: String) {
        val label = editorState.value.component(id)?.label ?: id
        pushHistory()
        deletingIds = deletingIds + id
        if (selectedId == id) {
            selectedId = null
            if (sheet == LabSheet.PARAM) sheet = LabSheet.NONE
        }
        if (pendingTerminal?.first == id) pendingTerminal = null
        showSnack("已删除 $label 及其连接的导线。", action = "撤销")
    }

    fun requestDeleteWire(id: String) {
        pushHistory()
        deletingWireIds = deletingWireIds + id
        if (selectedWireId == id) {
            selectedWireId = null
            if (sheet == LabSheet.WIRE) sheet = LabSheet.NONE
        }
        showSnack("已删除该导线。", action = "撤销")
    }

    fun finishCoach() {
        coachStep = null
        runCatching {
            context.getSharedPreferences("circuit_lab", 0).edit()
                .putBoolean("lab_guide_seen", true).apply()
        }
    }

    // 二级页内返回分层：抽屉/菜单/引导打开时先关它们，
    // 都关了才由上层退出实验室（边缘滑动同效，不直接退 App）
    BackHandler(
        enabled = sheet != LabSheet.NONE || showMoreMenu || coachStep != null ||
            physicalDrawerOpen
    ) {
        when {
            coachStep != null -> finishCoach()
            physicalDrawerOpen -> physicalDrawerOpen = false
            showMoreMenu -> showMoreMenu = false
            else -> { sheet = LabSheet.NONE; clearSelectionHints() }
        }
    }

    fun openSheet(target: LabSheet, tier: Int = 1) {
        // V31 一点展开：同步写 displayedSheet，不等 LaunchedEffect
        // 下一帧才挂内容（此前首点像没展开、要点第二下）；工具箱
        // 打开即至少半屏档，不停在上次拖小的最小档冒充没展开。
        if (sheet == target) {
            sheet = LabSheet.NONE
        } else {
            displayedSheet = target
            sheet = target
            if (target == LabSheet.TOOLBOX &&
                toolboxFractionState.floatValue < TOOLBOX_HALF_FRACTION
            ) {
                toolboxFractionState.floatValue = TOOLBOX_HALF_FRACTION
                runCatching {
                    context.getSharedPreferences("circuit_lab", 0).edit()
                        .putFloat(TOOLBOX_FRACTION_PREF, TOOLBOX_HALF_FRACTION)
                        .apply()
                }
            }
        }
        sheetTier = tier
    }

    // ---- 工具箱高度：拖把手调大小（不关闭），松手吸附档位 ----
    fun persistToolboxFraction(fraction: Float) {
        runCatching {
            context.getSharedPreferences("circuit_lab", 0).edit()
                .putFloat(TOOLBOX_FRACTION_PREF, fraction).apply()
        }
    }

    /** 弹簧吸附到 [target] 档；动画过帧门，中途再拖把手可打断。 */
    fun snapToolboxTo(target: Float) {
        val clamped = target.coerceIn(TOOLBOX_MIN_FRACTION, TOOLBOX_MAX_FRACTION)
        toolboxSnapJob?.cancel()
        val start = toolboxFractionState.floatValue
        if (abs(start - clamped) < 0.001f) {
            toolboxFractionState.floatValue = clamped
            persistToolboxFraction(clamped)
            return
        }
        toolboxSnapJob = sheetScope.launch {
            try {
                FrameRateManager.gated {
                    Animatable(start).animateTo(clamped, LabSheetTierSpring) {
                        toolboxFractionState.floatValue = value
                    }
                }
                toolboxFractionState.floatValue = clamped
                persistToolboxFraction(clamped)
            } catch (e: CancellationException) {
                // 被下一次拖动/吸附打断：高度停在当前值，不落盘未达档位
                throw e
            }
        }
    }

    /** 松手吸附最近档（最小/半屏/大），绝不因下拖关闭工具箱。 */
    fun snapToolboxToNearest() {
        val current = toolboxFractionState.floatValue
        val nearest = ToolboxSnapFractions.minByOrNull { abs(it - current) }
            ?: TOOLBOX_HALF_FRACTION
        snapToolboxTo(nearest)
    }

    /** 点把手：在三档间上行切换，最大档再点回最小档（不关闭）。 */
    fun cycleToolboxFraction() {
        val current = toolboxFractionState.floatValue
        val next = ToolboxSnapFractions.firstOrNull { it > current + 0.01f }
            ?: TOOLBOX_MIN_FRACTION
        snapToolboxTo(next)
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding()
        ) {
            // ================= 56dp 顶栏 =================
            // 窄屏自适应（V12）：退出键 78 + 五键胶囊 220 + 间距边距
            // 已占 334dp，360/393dp 屏上标题只剩 26~59dp 被挤成
            // 「电 / 示…」。窄屏收窄退出键、减小边距间距、标题降
            // 一档字号，标题与胶囊不重叠不截断（实验名仍省略号）。
            val topBarCompact = LocalConfiguration.current.screenWidthDp < 430
            Row(
                Modifier.fillMaxWidth().height(56.dp)
                    .padding(horizontal = if (topBarCompact) 8.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    if (topBarCompact) 4.dp else 6.dp
                )
            ) {
                if (onExit != null) {
                    // 明确退出键：二级页回主页面（实验已自动保存，不丢失）。
                    // 单段玻璃胶囊（与五键/底部栏同 GlassCapsuleBar
                    // 真透镜：按下透镜扩大、点按弹性弹跳、松手立即
                    // 触发），78×50dp 触控。
                    GlassIconCapsule(
                        segments = remember(topBarCompact) { listOf(
                            GlassIconSegment(
                                icon = GlassActionIcon.EXIT,
                                contentDescription = "退出实验室",
                                label = "退出",
                                widthDp = if (topBarCompact) 64 else 78
                            )
                        ) },
                        onSelect = {
                            runCatching { onExit() }
                                .onFailure {
                                    CrashLog.record(context, "LabScreen.exit", it)
                                }
                        },
                        modifier = Modifier.width(
                            if (topBarCompact) 64.dp else 78.dp
                        ).height(50.dp)
                    )
                }
                Column(
                    Modifier.weight(1f).heightIn(min = Tokens.Touch.min)
                        .liquidClickable(GlassRole.CHIP) { editingName = true }
                        .semantics {
                            contentDescription =
                                "修改实验名称：${experimentName.ifBlank { "未命名实验" }}"
                        },
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        "电路实验室",
                        style = if (topBarCompact) {
                            MaterialTheme.typography.titleSmall
                        } else {
                            MaterialTheme.typography.titleMedium
                        },
                        color = LabColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        experimentName.ifBlank { "未命名实验" } + "  ✎",
                        style = MaterialTheme.typography.labelMedium,
                        color = LabColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // 右上五键玻璃连体胶囊（袁总指定排布：撤销/重做/警示/
                // AI/三点，常驻五段、段数恒定）：与底部操作栏共用
                // GlassCapsuleBar 真透镜——滑动跟手、静止 90% 拖动
                // 弹簧扩大到设置调节值、松手缩回，点按弹性弹跳
                // 微过冲、松手按手指所在段立即触发；每段 44×50dp。
                // 警示常驻：没问题绿色对勾，有真故障变警示三角+
                // 数量角标（搭建中未接入/未闭合/无电源/开关断开
                // 不报，见 CircuitDiagnostics）。AI 是全实验室唯一
                // 入口，点一次立即开关对话窗。撤销/重做无历史时
                // 置灰段松手不触发（透镜照常滑动）。
                val canUndo = remember(historyTick) { history.canUndo }
                val canRedo = remember(historyTick) { history.canRedo }
                val diagnosticIssues = remember(circuit, solution) {
                    runCatching { CircuitDiagnostics.diagnose(circuit, solution) }
                        .onFailure {
                            CrashLog.record(context, "LabScreen.diagnose", it)
                        }
                        .getOrDefault(emptyList())
                }
                val diagBadge = diagnosticsBadgeState(diagnosticIssues)
                val diagColor = diagnosticsSeverityColor(diagBadge.worstSeverity)
                val accentInt by AppSettings.accentColors.collectAsStateWithLifecycle()
                GlassIconCapsule(
                    segments = remember(canUndo, canRedo, diagBadge, diagnosticsOpen, diagColor, aiChatOpen, accentInt, showMoreMenu) { listOf(
                        GlassIconSegment(
                            icon = GlassActionIcon.UNDO,
                            contentDescription = "撤销",
                            enabled = canUndo
                        ),
                        GlassIconSegment(
                            icon = GlassActionIcon.REDO,
                            contentDescription = "重做",
                            enabled = canRedo
                        ),
                        GlassIconSegment(
                            icon = if (diagBadge.hasFault) {
                                GlassActionIcon.WARNING
                            } else {
                                GlassActionIcon.CHECK
                            },
                            contentDescription = diagBadge.description,
                            active = diagnosticsOpen,
                            activeColor = diagColor.toArgb(),
                            iconTint = diagColor.toArgb(),
                            badgeCount = diagBadge.count,
                            badgeColor = diagColor.toArgb()
                        ),
                        GlassIconSegment(
                            icon = GlassActionIcon.AI_SPARK,
                            contentDescription = if (aiChatOpen) {
                                "关闭 AI 对话"
                            } else {
                                "AI 问电路"
                            },
                            active = aiChatOpen,
                            activeColor = accentInt,
                            iconTint = accentInt
                        ),
                        GlassIconSegment(
                            icon = GlassActionIcon.MORE_VERT,
                            contentDescription = "更多",
                            active = showMoreMenu
                        )
                    ) },
                    onSelect = { index ->
                        // 松手立即触发（胶囊 performClick），异常只记
                        // CrashLog 不闪退；三个覆盖层互斥打开防叠窗。
                        runCatching {
                            when (index) {
                                0 -> undo()
                                1 -> redo()
                                2 -> {
                                    diagnosticsOpen = !diagnosticsOpen
                                    if (diagnosticsOpen) {
                                        aiChatOpen = false
                                        showMoreMenu = false
                                    }
                                }
                                3 -> {
                                    aiChatOpen = !aiChatOpen
                                    if (aiChatOpen) {
                                        diagnosticsOpen = false
                                        showMoreMenu = false
                                    }
                                }
                                4 -> {
                                    showMoreMenu = !showMoreMenu
                                    if (showMoreMenu) {
                                        diagnosticsOpen = false
                                        aiChatOpen = false
                                    }
                                }
                            }
                        }.onFailure {
                            CrashLog.record(context, "LabScreen.topBar.$index", it)
                        }
                    },
                    modifier = Modifier.width(220.dp).height(50.dp)
                )
                // 电路检查面板：Popup 锚在顶栏下方右端，不参与顶栏
                // 布局、不挤画布；点条目整组高亮+选中第一个+定位。
                // 电路检查面板从警示键液态长出（GlassPopover）
                GlassPopover(
                    visible = diagnosticsOpen,
                    onDismiss = { diagnosticsOpen = false },
                    offsetXDp = -12,
                    offsetYDp = 60
                ) {
                        CircuitDiagnosticsPanel(
                            issues = diagnosticIssues,
                            onDismiss = { diagnosticsOpen = false },
                            onIssueClick = { issue ->
                                diagnosticsOpen = false
                                runCatching {
                                    diagnosticHighlightIds =
                                        issue.componentIds.toSet()
                                    issue.componentIds.firstOrNull()?.let { id ->
                                        selectedId = id
                                        selectedWireId = null
                                        focusSignal++
                                    }
                                }.onFailure {
                                    CrashLog.record(
                                        context, "LabScreen.diagnosticLocate", it
                                    )
                                }
                            }
                        )
                }
            }

            // ================= 画布：铺满剩余空间（≥65%） =================
            Box(
                Modifier.fillMaxWidth().weight(1f)
                    .padding(horizontal = 8.dp)
                    .onGloballyPositioned {
                        canvasGeometry.rootPos = it.positionInRoot()
                        canvasGeometry.sizePx = it.size
                    }
            ) {
                if (physicalMode) {
                    PhysicalLabCanvas(
                        editor = editor,
                        solution = solution,
                        orientations = orientations,
                        selectedId = selectedId,
                        selectedWireId = selectedWireId,
                        pendingTerminal = pendingTerminal,
                        showGrid = showGrid,
                        showLabels = showLabels,
                        showValues = showValues,
                        animationEnabled = animEnabled,
                        animationRunning = animRunning,
                        animationSpeed = animSpeed,
                        modifier = Modifier.fillMaxSize(),
                        onComponentTap = { id ->
                            selectedId = id
                            selectedWireId = null
                            sheetTier = 1
                            displayedSheet = LabSheet.PARAM
                            sheet = LabSheet.PARAM
                            val c = editorState.value.component(id)
                            showHint(
                                "已选中 ${c?.label ?: id}",
                                LabHintScope.SELECTION, id
                            )
                        },
                        onComponentLongPress = { id ->
                            selectedId = id
                            selectedWireId = null
                            sheetTier = 1
                            displayedSheet = LabSheet.PARAM
                            sheet = LabSheet.PARAM
                        },
                        onToggleSwitch = { id -> togglePhysicalSwitch(id) },
                        onTerminalTap = { id, index -> onTerminalTap(id, index) },
                        onTerminalDragConnect = { fromId, fromIndex, toId, toIndex ->
                            connectTerminals(fromId, fromIndex, toId, toIndex)
                        },
                        onComponentDrag = { id, pos ->
                            if (dragHistoryFor != id) {
                                pushHistory()
                                dragHistoryFor = id
                            }
                            if (currentLayoutForm != null) currentLayoutForm = null
                            val cur = editorState.value.component(id)
                            if (cur != null && pos.x.isFinite() && pos.y.isFinite()) {
                                val nx = pos.x.coerceIn(0.02f, 0.98f)
                                val ny = pos.y.coerceIn(0.02f, 0.98f)
                                if (nx != cur.x || ny != cur.y) {
                                    editorState.value =
                                        editorState.value.withComponent(
                                            cur.copy(x = nx, y = ny)
                                        )
                                }
                            }
                        },
                        onComponentDragEnd = { dragHistoryFor = null },
                        onRheostatDrag = { id, value ->
                            if (dragHistoryFor != id) {
                                pushHistory()
                                dragHistoryFor = id
                            }
                            val cur = editorState.value.component(id)
                            if (cur != null && value.isFinite()) {
                                val quantized = (kotlin.math.round(
                                    value.coerceIn(0.0, 1.0) * 500.0
                                ) / 500.0)
                                if (quantized != cur.sliderPosition) {
                                    editorState.value =
                                        editorState.value.withComponent(
                                            cur.copy(sliderPosition = quantized)
                                        )
                                    changedId = id
                                    changedSignal++
                                }
                                if (selectedId != id) selectedId = id
                            }
                        },
                        onWireTap = { id ->
                            selectedWireId = id
                            selectedId = null
                            sheetTier = 0
                            displayedSheet = LabSheet.WIRE
                            sheet = LabSheet.WIRE
                            val w = editorState.value.wires
                                .firstOrNull { it.id == id }
                            val fromLabel = w?.let {
                                editorState.value.component(it.fromComponent)?.label
                            } ?: ""
                            val toLabel = w?.let {
                                editorState.value.component(it.toComponent)?.label
                            } ?: ""
                            showHint(
                                "已选中导线 $fromLabel—$toLabel",
                                LabHintScope.WIRE_SELECTION, id
                            )
                        },
                        onBackgroundTap = { pos ->
                            val item = placingItem
                            when {
                                item != null -> addPhysicalAt(item, pos.x, pos.y)
                                physicalDrawerOpen -> physicalDrawerOpen = false
                                wiringMode -> {
                                    wiringMode = false
                                    pendingTerminal = null
                                    clearHint()
                                }
                                else -> {
                                    selectedId = null
                                    selectedWireId = null
                                    pendingTerminal = null
                                    if (sheet == LabSheet.PARAM ||
                                        sheet == LabSheet.WIRE
                                    ) {
                                        sheet = LabSheet.NONE
                                    }
                                }
                            }
                        }
                    )
                } else CircuitCanvas(
                    circuit = circuit,
                    solution = solution,
                    positions = positions,
                    highlightedIds = remember(uncertainIds, diagnosticHighlightIds) {
                        uncertainIds + diagnosticHighlightIds
                    },
                    selectedId = selectedId,
                    showValues = showValues,
                    showLabels = showLabels,
                    showGrid = showGrid,
                    wiringMode = wiringMode,
                    pendingTerminal = pendingTerminal,
                    explicitWires = canvasWires,
                    selectedWireId = selectedWireId,
                    placementActive = placingType != null,
                    animationEnabled = animEnabled,
                    animationRunning = animRunning,
                    animationSpeed = animSpeed,
                    stepSignal = stepSignal,
                    resetSignal = resetSignal,
                    viewportResetSignal = viewportResetSignal,
                    fitSignal = fitSignal,
                    focusComponentId = selectedId,
                    focusSignal = focusSignal,
                    // Sheet 覆盖画布底部的近似比例（底部栏高度与画布占比大致抵消）
                    focusBottomInsetFraction = sheetFraction.coerceIn(0f, 0.92f),
                    changedComponentId = changedId,
                    changedSignal = changedSignal,
                    // 故障/放置提示由顶部状态胶囊+单行提示承担，不进电路区域（L09）
                    showStatusOverlays = false,
                    layoutMode = pendingArrangeMode
                        ?: SceneLayoutMode.KEEP_POSITIONS,
                    orientations = orientations,
                    onUnplacedLabelsChanged = { unplacedLabelCount = it.size },
                    onRectangularLayoutSync = { syncedPositions, syncedOrientations ->
                        // 排版整理结果回写归一化坐标+朝向（历史已在点选形式时
                        // 入栈，撤销回整理前坐标+朝向；连接/参数不变）
                        orientations = syncedOrientations
                        pendingArrangeMode = null
                        rectangularLayout = false
                        val cur = editorState.value
                        editorState.value = cur.copy(
                            components = cur.components.map { c ->
                                syncedPositions[c.id]?.let { pos ->
                                    c.copy(
                                        x = pos.x, y = pos.y,
                                        vertical = syncedOrientations[c.id] ==
                                            ComponentOrientation.VERTICAL
                                    )
                                } ?: c
                            }
                        )
                    },
                    deletingIds = deletingIds,
                    deletingWireIds = deletingWireIds,
                    connectedTerminalKeys = connectedKeys,
                    onCameraTransformChanged = { scale, pan ->
                        canvasCamera.value = scale to pan
                    },
                    modifier = Modifier.fillMaxSize(),
                    onComponentClick = { id ->
                        selectedId = id
                        selectedWireId = null
                        sheet = LabSheet.PARAM
                        sheetTier = 1
                        val c = editorState.value.component(id)
                        if (c != null && c.confidence.isFinite() && c.confidence < 0.8) {
                            showHint(
                                "${c.label} 识别不确定，请核对",
                                LabHintScope.SELECTION, id
                            )
                        } else {
                            showHint("已选中 ${c?.label ?: id}", LabHintScope.SELECTION, id)
                        }
                    },
                    onTerminalClick = { id, index -> onTerminalTap(id, index) },
                    onTerminalDragConnect = { fromId, fromIndex, toId, toIndex ->
                        connectTerminals(fromId, fromIndex, toId, toIndex)
                    },
                    onComponentDrag = { id, pos ->
                        if (dragHistoryFor != id) {
                            pushHistory()
                            dragHistoryFor = id
                        }
                        // 手动挪过位置后不再是纯粹的排版形式，菜单打勾清除
                        if (currentLayoutForm != null) currentLayoutForm = null
                        if (pos.x.isFinite() && pos.y.isFinite()) {
                            val cur = editorState.value.component(id)
                            if (cur != null) {
                                // 画布松手位置即最终位置（仅防出界钳制），
                                // 此处原样回写，不吸附不改位。
                                val nx = pos.x.coerceIn(0.02f, 0.98f)
                                val ny = pos.y.coerceIn(0.02f, 0.98f)
                                if (nx != cur.x || ny != cur.y) {
                                    editorState.value = editorState.value.withComponent(
                                        cur.copy(x = nx, y = ny)
                                    )
                                }
                            }
                        }
                    },
                    onComponentDragEnd = { dragHistoryFor = null },
                    onInsertIntoWire = { id, wireId, flip ->
                        insertDraggedIntoWire(id, wireId, flip)
                    },
                    onPlacementInsertIntoWire = { wireId, flip, pos ->
                        placingType?.let { type ->
                            addComponentAt(type, pos.x, pos.y, wireId, flip)
                        }
                    },
                    insertPreviewEligible = toolboxDragging ||
                        (placingType != null &&
                            placingType != ComponentType.SPDT_SWITCH &&
                            placingType != ComponentType.WIRE),
                    externalInsertPointState = toolboxDragPointState,
                    onExternalInsertCandidate = { wireId, flip ->
                        toolboxDragCandidate.value = wireId?.let { it to flip }
                    },
                    onRheostatDrag = { id, value ->
                        if (dragHistoryFor != id) {
                            pushHistory()
                            dragHistoryFor = id
                        }
                        val cur = editorState.value.component(id)
                        if (cur != null && value.isFinite()) {
                            val quantized = (kotlin.math.round(
                                value.coerceIn(0.0, 1.0) * 500.0
                            ) / 500.0)
                            if (quantized != cur.sliderPosition) {
                                editorState.value = editorState.value.withComponent(
                                    cur.copy(sliderPosition = quantized)
                                )
                                // 变阻器滑片双向联动：画布拖动同步参数 Sheet 滑杆
                                changedId = id
                                changedSignal++
                                // 接入阻值由画布滑片气泡显示（4.7），不再刷顶部提示
                            }
                            if (selectedId != id) selectedId = id
                        }
                    },
                    onWireClick = { id ->
                        selectedWireId = id
                        selectedId = null
                        sheet = LabSheet.WIRE
                        sheetTier = 0
                        val w = editorState.value.wires.firstOrNull { it.id == id }
                        val fromLabel = w?.let {
                            editorState.value.component(it.fromComponent)?.label
                        } ?: ""
                        val toLabel = w?.let {
                            editorState.value.component(it.toComponent)?.label
                        } ?: ""
                        showHint("已选中导线 $fromLabel—$toLabel", LabHintScope.WIRE_SELECTION, id)
                    },
                    onCanvasTapAt = { pos ->
                        placingType?.let { type -> addComponentAt(type, pos.x, pos.y) }
                    },
                    onBackgroundClick = {
                        // 袁总要求：工具箱改点画布空白处关闭（下拖把手
                        // 只调大小）；连线模式下同点一并退出连线。
                        // 详情抽屉行为不变（点空白不关详情）。
                        if (sheet == LabSheet.TOOLBOX) sheet = LabSheet.NONE
                        if (wiringMode) {
                            // 连线模式：点空白退出（4.6），提示随模式立即清掉
                            wiringMode = false
                            pendingTerminal = null
                            clearHint()
                        } else {
                            selectedId = null
                            selectedWireId = null
                            pendingTerminal = null
                            if (sheet == LabSheet.PARAM || sheet == LabSheet.WIRE) {
                                sheet = LabSheet.NONE
                            }
                        }
                    }
                )

                // 符号/实物模式切换（画布右上，玻璃胶囊两段）
                Row(
                    Modifier.align(Alignment.TopEnd)
                        .padding(top = 10.dp, end = 10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Tokens.Colors.Background.copy(alpha = 0.88f))
                        .border(1.dp, Tokens.Colors.Outline, RoundedCornerShape(999.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    listOf(false to "符号模式", true to "实物模式")
                        .forEach { (isPhysical, label) ->
                            val active = physicalMode == isPhysical
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (active) {
                                            Tokens.Colors.SelectedContainer
                                        } else {
                                            Color.Transparent
                                        }
                                    )
                                    .liquidClickable(GlassRole.CHIP) {
                                        if (physicalMode != isPhysical) {
                                            physicalMode = isPhysical
                                            physicalDrawerOpen = false
                                            placingItem = null
                                            placingType = null
                                            pendingTerminal = null
                                            runCatching {
                                                context.getSharedPreferences(
                                                    "circuit_lab", 0
                                                ).edit().putBoolean(
                                                    "lab_physical_mode", isPhysical
                                                ).apply()
                                            }
                                            showHint(
                                                if (isPhysical) {
                                                    "实物模式：点工具箱打开器材库"
                                                } else {
                                                    "符号模式"
                                                }
                                            )
                                        }
                                    }
                                    .semantics {
                                        contentDescription = label
                                        role = Role.Button
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    label,
                                    color = if (active) {
                                        Tokens.Colors.Selected
                                    } else {
                                        LabColors.TextSecondary
                                    },
                                    style = Tokens.Type.caption,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                }

                // 画布顶部：状态胶囊 + 右侧单行提示（≤24 字、3 秒淡出，
                // 永不进入电路区域，L09）。短路等持续状态由胶囊本身承担。
                Row(
                    Modifier.align(Alignment.TopStart).fillMaxWidth()
                        .padding(start = 10.dp, top = 10.dp, end = 176.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusPill(status)
                    // 全限定调用：Column→Box 嵌套内 ColumnScope 扩展会抢占重载
                    androidx.compose.animation.AnimatedVisibility(
                        visible = hintState != null,
                        enter = scaleIn(
                            glassSpring(GlassSpringKind.POP), initialScale = 0.92f
                        ) + fadeIn(glassSpring(GlassSpringKind.POP)),
                        exit = scaleOut(
                            glassSpring(GlassSpringKind.SETTLE), targetScale = 0.92f
                        ) + fadeOut(glassSpring(GlassSpringKind.SETTLE))
                    ) {
                        val shape = RoundedCornerShape(999.dp)
                        Box(
                            Modifier.clip(shape)
                                .background(Tokens.Colors.Background.copy(alpha = 0.85f))
                                .border(1.dp, Tokens.Colors.Outline, shape)
                                .padding(horizontal = 11.dp, vertical = 7.dp)
                        ) {
                            Text(
                                hintState?.text ?: "",
                                style = Tokens.Type.caption,
                                color = if (hintState?.scope == LabHintScope.WARNING) {
                                    LabColors.Danger
                                } else LabColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                // 串并联标识（V15，V16 改小）：画布左上、状态胶囊下方
                // 的紧凑小胶囊，只一行标题（并联/混联附并联组标号），
                // 不再带说明文字，避免遮电路；拓扑变化实时更新。
                // 全限定调用：外层 ColumnScope 扩展会抢占重载（同上提示胶囊）
                run {
                    val topology = remember(circuit) {
                        DynamicAnalyzer.classifyTopology(circuit)
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = topology.kind != CircuitTopology.NONE,
                        enter = scaleIn(
                            glassSpring(GlassSpringKind.POP), initialScale = 0.92f
                        ) + fadeIn(glassSpring(GlassSpringKind.POP)),
                        exit = scaleOut(
                            glassSpring(GlassSpringKind.SETTLE), targetScale = 0.92f
                        ) + fadeOut(glassSpring(GlassSpringKind.SETTLE)),
                        modifier = Modifier.align(Alignment.TopStart)
                    ) {
                        val topoColor = when (topology.kind) {
                            CircuitTopology.SERIES -> LabColors.Primary
                            CircuitTopology.PARALLEL -> LabColors.Secondary
                            CircuitTopology.MIXED -> Tokens.Colors.Accent
                            else -> LabColors.TextSecondary
                        }
                        val groups = topology.parallelGroups
                            .joinToString("；") { it.joinToString("、") }
                        val shape = RoundedCornerShape(999.dp)
                        Row(
                            Modifier.padding(start = 10.dp, top = 50.dp)
                                .widthIn(max = 210.dp)
                                .clip(shape)
                                .background(
                                    Tokens.Colors.Background.copy(alpha = 0.82f)
                                )
                                .border(1.dp, topoColor.copy(alpha = 0.65f), shape)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                Modifier.size(6.dp).clip(CircleShape)
                                    .background(topoColor)
                            )
                            Text(
                                if (groups.isEmpty()) topology.title
                                else "${topology.title} · $groups 并联",
                                color = topoColor,
                                style = Tokens.Type.caption,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                // 右下适应/网格两键玻璃连体胶囊：与顶栏/底部栏同
                // GlassCapsuleBar 真透镜（跟手滑动、静止 90% 拖动
                // 扩大、松手缩回、点按弹性弹跳、松手立即触发），
                // 每段 44×50dp；网格开启时段高亮。
                if (!physicalMode) GlassIconCapsule(
                    segments = remember(showGrid) { listOf(
                        GlassIconSegment(
                            icon = GlassActionIcon.FIT,
                            contentDescription = "显示完整电路"
                        ),
                        GlassIconSegment(
                            icon = GlassActionIcon.GRID,
                            contentDescription = "网格",
                            active = showGrid
                        )
                    ) },
                    onSelect = { index ->
                        runCatching {
                            if (index == 0) fitSignal++ else showGrid = !showGrid
                        }.onFailure {
                            CrashLog.record(context, "LabScreen.canvasBar.$index", it)
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .padding(end = 10.dp, bottom = 92.dp).width(88.dp).height(50.dp)
                )

                // AI 对话窗覆盖层：必须挂在画布 Box 内（fillMaxSize
                // = 画布区，窗锚左下、底部操作栏之上，遮罩点画布
                // 空白收起）。V10 前误挂在 56dp 顶栏 Row 内被挤成
                // 窄缝，是「两个星星/点一次没反应/闪退」的根因，
                // 见 AiChatPanel 文件头。关闭时不挂载遮罩，不挡
                // 画布放置/拖动。
                LabAiChatOverlay(
                    open = aiChatOpen,
                    onClose = { aiChatOpen = false },
                    editor = editor,
                    circuit = circuit,
                    solution = solution,
                    statusText = status.text,
                    onOpenAiSettings = onOpenAiSettings,
                    onExecuteAiCommands = { commands ->
                        applyAiCommands(commands)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

        }

        // ================= 悬浮底部玻璃操作栏（V29） =================
        // 不再占 Column 高度贴底排布：悬浮覆盖画布底部，左右留边
        // 20dp、距底 16dp + 导航栏避让、玻璃胶囊 + 投影，画布在
        // 其下方完整延展；抽屉覆盖层在其后绘制，打开时仍完整盖住。
            // 四键进玻璃连体胶囊（与主底部胶囊同组件、非常驻动作模式：
            // 透镜滑动跟手、松手瞬时触发、静止 90% 拖动扩大）；等宽分段、
            // 图标 24dp + 12sp 文字；运行·暂停显示当前状态（运行中 ⏸
            // 主色 / 已暂停 ▶，不常驻蓝框），暂停时单步作第五段出现
            // （段数增减只重建段行，胶囊不挤坏），重置在运行键长按
            // 与溢出菜单。悬浮覆盖画布（V29），不占画布高度；
            // 主胶囊在实验室二级页隐藏，此处不重复预留。
            // 抽屉打开时近不透明玻璃抽屉贴底完整覆盖本栏（见下方覆盖层），
            // 本栏不透出、不可点，无幽灵图标。
            val labBarSegments = remember(
                sheet, wiringMode, animRunning, physicalMode, physicalDrawerOpen
            ) { buildList {
                add(
                    GlassActionSegment(
                        label = if (physicalMode) "器材库" else "工具箱",
                        icon = GlassActionIcon.TOOLBOX,
                        active = if (physicalMode) {
                            physicalDrawerOpen
                        } else {
                            sheet == LabSheet.TOOLBOX
                        }
                    )
                )
                add(
                    GlassActionSegment(
                        label = "连线", icon = GlassActionIcon.WIRING,
                        active = wiringMode
                    )
                )
                add(
                    GlassActionSegment(
                        label = if (animRunning) "动画运行中" else "动画已暂停",
                        icon = if (animRunning) {
                            GlassActionIcon.PAUSE
                        } else {
                            GlassActionIcon.PLAY
                        },
                        iconTint = if (animRunning) {
                            LabColors.Primary.toArgb()
                        } else {
                            LabColors.TextPrimary.toArgb()
                        },
                        contentDescription = if (animRunning) {
                            "动画运行中，点击暂停，长按重播"
                        } else {
                            "动画已暂停，点击运行，长按重播"
                        }
                    )
                )
                if (!animRunning) {
                    add(
                        GlassActionSegment(
                            label = "单步", icon = GlassActionIcon.STEP
                        )
                    )
                }
                add(
                    GlassActionSegment(
                        label = "详情", icon = GlassActionIcon.DETAILS,
                        active = sheet == LabSheet.DETAILS
                    )
                )
            } }
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .fillMaxWidth().height(80.dp)
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 16.dp)
                    .shadow(18.dp, RoundedCornerShape(999.dp), clip = false)
            ) {
                GlassActionBar(
                    segments = labBarSegments,
                    onSelect = { index ->
                        when {
                            index == 0 && physicalMode -> {
                                // 器材库一点展开/再点收起
                                physicalDrawerOpen = !physicalDrawerOpen
                                if (physicalDrawerOpen) sheet = LabSheet.NONE
                            }
                            index == 0 -> openSheet(LabSheet.TOOLBOX, tier = 1)
                            index == 1 -> {
                                wiringMode = !wiringMode
                                if (wiringMode) {
                                    showHint(
                                        "连线中：拖动端子", LabHintScope.WIRING
                                    )
                                } else {
                                    pendingTerminal = null
                                    clearHint()
                                }
                            }
                            index == 2 -> animRunning = !animRunning
                            // 暂停时第 4 段是单步、第 5 段详情；
                            // 运行中无单步，第 4 段即详情。
                            !animRunning && index == 3 -> stepSignal++
                            else -> {
                                // 每次打开详情默认进「读数」（4.10）；
                                // 菜单保存/载入直达仿真页
                                if (sheet != LabSheet.DETAILS) detailsTab = 0
                                openSheet(LabSheet.DETAILS, tier = 1)
                            }
                        }
                    },
                    onLongPress = { index ->
                        // 仅运行键长按重置并恢复运行（V6 语义），
                        // 消费长按后松手不再触发运行/暂停切换。
                        if (index == 2) {
                            resetSignal++
                            animRunning = true
                            true
                        } else {
                            false
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

        // ================= 器材库抽屉（实物模式，覆盖画布底部） =================
        if (physicalMode) {
            PhysicalDrawer(
                visible = physicalDrawerOpen,
                onPick = { item ->
                    if (item.type == ComponentType.WIRE) {
                        addPhysicalAt(item, 0.5f, 0.5f)
                    } else {
                        placingItem = item
                        physicalDrawerOpen = false
                        showHint(
                            "放置${item.title}：点击画布",
                            LabHintScope.PLACING
                        )
                    }
                },
                onDragOut = { item, rootPos ->
                    // 拖出落点换算：根坐标 -> 画布归一化，落点即松开处
                    val sizePx = canvasGeometry.sizePx
                    if (sizePx.width > 0 && sizePx.height > 0) {
                        val local = rootPos - canvasGeometry.rootPos
                        if (local.x in 0f..sizePx.width.toFloat() &&
                            local.y in 0f..sizePx.height.toFloat()
                        ) {
                            addPhysicalAt(
                                item,
                                local.x / sizePx.width,
                                local.y / sizePx.height
                            )
                        }
                    }
                },
                onClose = { physicalDrawerOpen = false },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        // ================= BottomSheet 覆盖层（不改变画布尺寸） =================
        // 三档高度：弹簧驱动，State 只在 LabBottomSheet 的 layout 阶段
        // 读取（heightFractionProvider），逐帧不重组整页。
        // 抽屉档位高度：Animatable 过帧门（animateFloatAsState 无法注入帧时钟）
        val sheetFractionTarget = when (displayedSheet) {
            LabSheet.PARAM, LabSheet.DETAILS -> when (sheetTier) {
                0 -> 0.30f
                2 -> 0.95f
                else -> 0.50f
            }
            // 工具箱高度不走此 Animatable（见下方 provider 分流），
            // 此值仅作切到其它抽屉时弹簧起点附近的占位。
            LabSheet.TOOLBOX -> TOOLBOX_HALF_FRACTION
            LabSheet.WIRE -> 0.30f
            LabSheet.NONE -> 0.50f
        }
        val animatedFractionState = remember { Animatable(sheetFractionTarget) }
        LaunchedEffect(sheetFractionTarget) {
            runCatching {
                FrameRateManager.gated {
                    animatedFractionState.animateTo(sheetFractionTarget, LabSheetTierSpring)
                }
            }
        }
        // 开合进度 0→1：单个 Animatable 弹簧驱动全部 transform/alpha
        //（graphicsLayer/drawBehind 内读取，逐帧不重组）。收起动画期间
        // 保持挂载（displayedSheet 内容不变），中途反向打开时新
        // animateTo 继承当前值与速度，平滑衔接不跳变；动画被取消
        //（反向）时 CancellationException 使下方卸载不执行。
        val sheetProgress = remember { Animatable(0f) }
        var sheetMounted by remember { mutableStateOf(false) }
        LaunchedEffect(sheet) {
            // 工具箱/详情抽屉弹性开合过帧门
            FrameRateManager.gated {
                if (sheet != LabSheet.NONE) {
                    sheetMounted = true
                    sheetProgress.animateTo(1f, LabSheetSpring)
                } else if (sheetMounted) {
                    sheetProgress.animateTo(0f, LabSheetSpring)
                    sheetMounted = false
                }
            }
        }
        if (sheetMounted) {
            Box(Modifier.align(Alignment.BottomCenter)) {
            LabBottomSheet(
                // 工具箱：高度=用户拖把手调的档位比例（layout 阶段读，
                // 拖动只 relayout）；其余抽屉：三档弹簧 Animatable。
                // 收起动画期间 displayedSheet 仍为工具箱，高度不跳变。
                heightFractionProvider = {
                    if (displayedSheet == LabSheet.TOOLBOX) {
                        toolboxFractionState.floatValue
                    } else {
                        animatedFractionState.value
                    }
                },
                progressProvider = { sheetProgress.value },
                // 只有工具箱可拖把手调大小；详情/参数/导线保持三档
                // 切档+摘要档下拉关闭的原行为，不回归。
                resizable = displayedSheet == LabSheet.TOOLBOX,
                onResizeStart = { toolboxSnapJob?.cancel() },
                onResizeBy = { deltaFraction ->
                    // 跟手实时写入（不经帧门），钳制最小/最大档；
                    // 下拖到底也只到最小档，绝不关闭。
                    toolboxFractionState.floatValue =
                        (toolboxFractionState.floatValue + deltaFraction)
                            .coerceIn(TOOLBOX_MIN_FRACTION, TOOLBOX_MAX_FRACTION)
                },
                onResizeEnd = { snapToolboxToNearest() },
                onHandleTap = {
                    if (displayedSheet == LabSheet.TOOLBOX) {
                        cycleToolboxFraction()
                    } else {
                        sheetTier = (sheetTier + 1).coerceAtMost(2)
                    }
                },
                onTierDelta = { delta ->
                    when {
                        // 工具箱不走切档/下拉关闭（resizable 分流），
                        // 此分支仅作防御：任何 delta 都不关工具箱。
                        displayedSheet == LabSheet.TOOLBOX -> Unit
                        delta > 0 -> sheetTier = (sheetTier + 1).coerceAtMost(2)
                        delta < 0 && sheetTier > 0 -> sheetTier--
                        delta < 0 -> sheet = LabSheet.NONE
                    }
                },
                onDismiss = { sheet = LabSheet.NONE }
            ) {
                when (displayedSheet) {
                    LabSheet.TOOLBOX -> ToolboxContent(
                        placingType = placingType,
                        wiringMode = wiringMode,
                        onPickType = { type ->
                            if (type == ComponentType.WIRE) {
                                wiringMode = !wiringMode
                                sheet = LabSheet.NONE
                                if (wiringMode) {
                                    showHint("连线中：拖动端子", LabHintScope.WIRING)
                                } else {
                                    pendingTerminal = null
                                    clearHint()
                                }
                            } else {
                                placingType = if (placingType == type) null else type
                                if (placingType != null) {
                                    selectedId = null
                                    selectedWireId = null
                                    sheet = LabSheet.NONE
                                    showHint(
                                        "放置${typeName(type)}：点击画布",
                                        LabHintScope.PLACING
                                    )
                                } else {
                                    clearHint()
                                }
                            }
                        },
                        onDropType = { type, rootPos ->
                            val inCanvas = canvasGeometry.sizePx.width > 0 &&
                                canvasGeometry.sizePx.height > 0 &&
                                rootPos.x >= canvasGeometry.rootPos.x &&
                                rootPos.x <= canvasGeometry.rootPos.x + canvasGeometry.sizePx.width &&
                                rootPos.y >= canvasGeometry.rootPos.y &&
                                rootPos.y <= canvasGeometry.rootPos.y + canvasGeometry.sizePx.height
                            if (inCanvas) {
                                // 手指根坐标 -> 画布内屏幕坐标 -> 经相机逆变换
                                // （scale/pan）到归一化世界坐标；漏掉相机时
                                // 缩放/平移/聚焦后落点系统性偏移（修复前 bug）。
                                val (camScale, camPan) = canvasCamera.value
                                val normalized = CanvasCoordinates.screenToNormalized(
                                    CanvasVec(
                                        rootPos.x - canvasGeometry.rootPos.x,
                                        rootPos.y - canvasGeometry.rootPos.y
                                    ),
                                    canvasGeometry.sizePx.width.toFloat(),
                                    canvasGeometry.sizePx.height.toFloat(),
                                    camScale,
                                    CanvasVec(camPan.x, camPan.y)
                                )
                                // V16：拖动中预览候选的导线（24dp 内）则串入
                                val candidate = toolboxDragCandidate.value
                                addComponentAt(
                                    type, normalized.x, normalized.y,
                                    insertWireId = candidate?.first,
                                    insertFlip = candidate?.second ?: false
                                )
                            } else {
                                // 拖放松手不在画布内 = 取消放置（修复前落到
                                // 画布中心，与手指位置无关、像随机出现）
                                showHint("拖到画布上松手放置元件")
                            }
                        },
                        onDragType = { type, rootPos ->
                            // V16 串线预览：仅两端元件、手指在画布内（容
                            // 24dp 边距）时把画布内坐标传画布算候选；
                            // 其余情况清预览（单刀双掷不串入）。
                            val margin = 24f * density
                            toolboxDragPointState.value = if (rootPos != null &&
                                type != ComponentType.SPDT_SWITCH &&
                                type != ComponentType.WIRE &&
                                canvasGeometry.sizePx.width > 0 && canvasGeometry.sizePx.height > 0 &&
                                rootPos.x >= canvasGeometry.rootPos.x - margin &&
                                rootPos.x <= canvasGeometry.rootPos.x + canvasGeometry.sizePx.width + margin &&
                                rootPos.y >= canvasGeometry.rootPos.y - margin &&
                                rootPos.y <= canvasGeometry.rootPos.y + canvasGeometry.sizePx.height + margin
                            ) {
                                rootPos - canvasGeometry.rootPos
                            } else {
                                null
                            }
                            if (toolboxDragPointState.value == null) toolboxDragCandidate.value = null
                        }
                    )
                    LabSheet.PARAM -> {
                        val selected = selectedId?.let { editor.component(it) }
                        if (selected != null) {
                            ParameterPanel(
                                component = selected,
                                resultVoltage = solution.results[selected.id]?.voltage,
                                resultCurrent = solution.results[selected.id]?.current,
                                resultPower = solution.results[selected.id]?.power,
                                connectedCount = editor.connectedTerminalCount(selected.id),
                                shortCircuit = solution.fault == CircuitFault.SHORT_CIRCUIT,
                                vertical = orientations[selected.id]
                                    ?.let { it == ComponentOrientation.VERTICAL }
                                    ?: selected.vertical,
                                onOrientation = { wantVertical ->
                                    val currentVertical = orientations[selected.id]
                                        ?.let { it == ComponentOrientation.VERTICAL }
                                        ?: selected.vertical
                                    if (wantVertical != currentVertical) {
                                        // 朝向表与元件 vertical 字段同步写：
                                        // 画布按朝向表立即重排端点，字段随
                                        // EditorState 入历史（可撤销）并随
                                        // 保存实验/自动保存落盘；显式写
                                        // HORIZONTAL 防旧 vertical 兜底串回。
                                        commit(
                                            editorState.value.withComponent(
                                                selected.copy(vertical = wantVertical)
                                            )
                                        )
                                        orientations = orientations + (
                                            selected.id to if (wantVertical) {
                                                ComponentOrientation.VERTICAL
                                            } else {
                                                ComponentOrientation.HORIZONTAL
                                            }
                                        )
                                        currentLayoutForm = null
                                        pendingArrangeMode = null
                                        rectangularLayout = false
                                        changedId = selected.id
                                        changedSignal++
                                    }
                                },
                                onParam = { key, transform ->
                                    updateParam(selected.id, key, transform)
                                },
                                onToggleSwitch = {
                                    // 单刀双掷点按切换 B/C 两路；普通开关闭合/断开
                                    val toggled = if (
                                        selected.type == ComponentType.SPDT_SWITCH
                                    ) {
                                        selected.copy(
                                            spdtPosition = 1 - selected.spdtPosition
                                        )
                                    } else {
                                        selected.copy(closed = !selected.closed)
                                    }
                                    commit(editorState.value.withComponent(toggled))
                                    changedId = selected.id
                                    changedSignal++
                                },
                                onDelete = { requestDeleteComponent(selected.id) },
                                onClose = {
                                    selectedId = null
                                    sheet = LabSheet.NONE
                                }
                            )
                        }
                    }
                    LabSheet.WIRE -> {
                        val selectedWire = selectedWireId?.let { id ->
                            editor.wires.firstOrNull { it.id == id }
                        }
                        if (selectedWire != null) {
                            val fromLabel = editor.component(selectedWire.fromComponent)?.label
                                ?: selectedWire.fromComponent
                            val toLabel = editor.component(selectedWire.toComponent)?.label
                                ?: selectedWire.toComponent
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                                    .padding(bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "导线 $fromLabel" + terminalSideName(
                                                selectedWire.fromIndex,
                                                orientations[selectedWire.fromComponent] ==
                                                    ComponentOrientation.VERTICAL,
                                                editor.component(selectedWire.fromComponent)
                                                    ?.type == ComponentType.SPDT_SWITCH
                                            ) + " — $toLabel" + terminalSideName(
                                                selectedWire.toIndex,
                                                orientations[selectedWire.toComponent] ==
                                                    ComponentOrientation.VERTICAL,
                                                editor.component(selectedWire.toComponent)
                                                    ?.type == ComponentType.SPDT_SWITCH
                                            ),
                                            color = LabColors.TextPrimary,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
                                                "这条导线可能造成短路（电流急剧增大）；删除后将重新计算。"
                                            } else {
                                                "导线电阻近似为 0；删除后仅断开此处连接。"
                                            },
                                            color = LabColors.TextSecondary,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                    LabChip("删除导线", danger = true) {
                                        requestDeleteWire(selectedWire.id)
                                    }
                                    IconCircle(Icons.Filled.Close, "关闭导线说明") {
                                        selectedWireId = null
                                        sheet = LabSheet.NONE
                                    }
                                }
                            }
                        }
                    }
                    LabSheet.DETAILS -> DetailsContent(
                        tab = detailsTab,
                        onTab = { detailsTab = it },
                        experimentName = experimentName,
                        status = status,
                        editor = editor,
                        solution = solution,
                        reasoning = reasoning,
                        structureLines = structureLines,
                        animRunning = animRunning,
                        animEnabled = animEnabled,
                        animSpeed = animSpeed,
                        selectedId = selectedId,
                        experiments = experiments,
                        saveFeedback = saveFeedback,
                        onNameChange = { experimentName = it.take(50) },
                        onToggleRunning = { animRunning = !animRunning },
                        onStep = { animRunning = false; stepSignal++ },
                        onResetSim = { resetSignal++; animRunning = true },
                        onToggleAnim = { animEnabled = !animEnabled },
                        onSpeed = { animSpeed = it; animEnabled = true },
                        onSelectComponent = { id ->
                            // 读数点行（4.10）：留在详情页高亮该元件，
                            // 相机平移到抽屉上方未遮挡区（focus 副作用触发）
                            selectedId = id
                            selectedWireId = null
                            focusSignal++
                        },
                        onDeleteWire = { requestDeleteWire(it) },
                        onSave = {
                            val name = experimentName.ifBlank { "我的实验" }
                            runCatching {
                                onSaveExperiment(name, editorState.value.encode())
                            }.onSuccess {
                                saveFeedback = "已保存实验「$name」。"
                                showSnack("已保存实验「$name」。")
                            }.onFailure {
                                saveFeedback = "保存失败，请重试。"
                                showSnack("保存失败，请重试。")
                            }
                        },
                        onLoad = { name, json ->
                            runCatching { EditorState.decode(json) }
                                .onSuccess { loaded ->
                                    commit(loaded)
                                    // 朝向按存档 vertical 还原并清旧残留，
                                    // 同 id 不串到载入的元件上。
                                    orientations = loaded.components
                                        .filter { it.vertical }
                                        .associate {
                                            it.id to ComponentOrientation.VERTICAL
                                        }
                                    selectedId = null
                                    selectedWireId = null
                                    pendingTerminal = null
                                    placingType = null
                                    experimentName = name.take(50)
                                    saveFeedback = "已打开实验「$name」。"
                                    sheet = LabSheet.NONE
                                }
                                .onFailure {
                                    saveFeedback = "实验「$name」数据已损坏，无法打开。"
                                    showSnack("实验「$name」数据已损坏，无法打开。")
                                }
                        },
                        onClose = { sheet = LabSheet.NONE }
                    )
                    LabSheet.NONE -> Unit
                }
            }
            }
        }

        // ================= Snackbar（非法连接警告/保存/删除，可撤销） =================
        AnimatedVisibility(
            visible = snackText != null,
            enter = slideInVertically(
                glassSpring(GlassSpringKind.POP)
            ) { it / 2 } + fadeIn(tween(180)),
            exit = slideOutVertically(
                glassSpring(GlassSpringKind.SETTLE)
            ) { it / 2 } + fadeOut(glassSpring(GlassSpringKind.SETTLE)),
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 68.dp)
        ) {
            val shape = RoundedCornerShape(Tokens.Radius.pill)
            Row(
                Modifier.clip(shape)
                    .glassSurface(role = GlassRole.TOAST, cornerRadiusDp = 999f)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    snackText ?: "",
                    color = LabColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f, fill = false)
                )
                snackAction?.let { action ->
                    Text(
                        action,
                        color = Tokens.Colors.Selected,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.liquidClickable(GlassRole.CHIP) {
                            if (action == "撤销") undo()
                            snackText = null
                            snackAction = null
                        }.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // ================= 溢出菜单（4.8，关闭 L11） =================
        // 分组玻璃/实底圆角面板：圆角 28dp（FlClash 档）、不透明度 0.96、1dp 描边、
        // 宽度 ≤72% 屏宽；开关类用 Switch（不再隐藏/显示文案翻转），
        // 速度三段控件占一行；危险区在分隔线下，清空须二次确认。
        AnimatedVisibility(
            visible = showMoreMenu,
            enter = fadeIn(tween(140)),
            // 退出与菜单缩回同弹簧时长，不再 160ms 截断长出收回
            exit = fadeOut(glassSpring(GlassSpringKind.SETTLE))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { showMoreMenu = false }
                    .padding(top = 64.dp, end = 12.dp, bottom = 12.dp),
                contentAlignment = Alignment.TopEnd
            ) {
                // 菜单从右上三点键液态长出（引擎 GlassMenuSurface：
                // 锚点右上、颈部拉伸、弹簧微过冲，收起缩回按钮处）
                GlassMenuSurface(
                    visible = showMoreMenu,
                    originX = 0.92f,
                    originY = 0.02f
                ) {
                LabOverflowMenu(
                    showLabels = showLabels,
                    showValues = showValues,
                    unplacedLabelCount = unplacedLabelCount,
                    showGrid = showGrid,
                    animEnabled = animEnabled,
                    animSpeed = animSpeed,
                    onToggleLabels = { showLabels = it },
                    onToggleValues = { showValues = it },
                    onToggleGrid = { showGrid = it },
                    onFitView = { showMoreMenu = false; fitSignal++ },
                    onToggleAnim = { animEnabled = it },
                    onSpeed = { animSpeed = it; animEnabled = true },
                    onResetSim = {
                        showMoreMenu = false
                        resetSignal++
                        animRunning = true
                    },
                    currentLayoutForm = currentLayoutForm,
                    onSelectLayoutForm = { mode ->
                        showMoreMenu = false
                        currentLayoutForm = mode
                        if (editorState.value.components.isNotEmpty()) {
                            // 与原自动排布相同：先入历史栈，再触发画布整理
                            // 并回写坐标+朝向，连接/参数不变，可撤销
                            pushHistory()
                            pendingArrangeMode = mode
                            rectangularLayout = true
                            viewportResetSignal++
                        }
                    },
                    onGuide = { showMoreMenu = false; coachStep = 0 },
                    onLegend = { showMoreMenu = false; showLegend = true },
                    onExample = {
                        showMoreMenu = false
                        commit(defaultDemo())
                        // 示例朝向由随后的矩形排版回写，先清旧残留。
                        orientations = emptyMap()
                        pendingArrangeMode = SceneLayoutMode.RECTANGULAR_LOOP
                        currentLayoutForm = SceneLayoutMode.RECTANGULAR_LOOP
                        rectangularLayout = true
                        selectedId = null; selectedWireId = null
                        pendingTerminal = null; placingType = null
                        sheet = LabSheet.NONE
                        experimentName = "示例实验 · 串联"
                    },
                    onSaveLoad = {
                        showMoreMenu = false
                        detailsTab = 2 // 仿真页含保存/载入
                        sheet = LabSheet.DETAILS; sheetTier = 1
                    },
                    onClearRequest = {
                        showMoreMenu = false
                        showClearConfirm = true
                    }
                )
                }
            }
        }

        // ================= 清空二次确认（4.8） =================
        AnimatedVisibility(
            visible = showClearConfirm,
            // 玻璃对话框升起（引擎 POP 弹簧）
            enter = scaleIn(
                animationSpec = glassSpring(GlassSpringKind.POP),
                initialScale = 0.92f
            ) + fadeIn(tween(140)),
            exit = scaleOut(glassSpring(GlassSpringKind.SETTLE), targetScale = 0.92f) +
                fadeOut(glassSpring(GlassSpringKind.SETTLE))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { showClearConfirm = false },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp)
                        .clip(RoundedCornerShape(Tokens.Radius.lg))
                        .glassSurface(role = GlassRole.DIALOG, cornerRadiusDp = 28f)
                        .clickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            },
                            indication = null
                        ) {}
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "清空画布？",
                        style = MaterialTheme.typography.titleLarge,
                        color = LabColors.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "将删除全部元件和导线。清空后 5 秒内可在底部点击「撤销」恢复。",
                        style = Tokens.Type.body,
                        color = LabColors.TextSecondary
                    )
                    // 滑动确认清空（玻璃拇指，防误触；清空后仍可撤销）
                    GlassSlideToConfirm(
                        label = "滑动清空画布",
                        doneLabel = "已清空",
                        onConfirm = {
                            showClearConfirm = false
                            commit(EditorState())
                            // 朝向表一并清空：否则随后放置的电源复用
                            // c1 会继承示例矩形排版的竖直朝向。
                            orientations = emptyMap()
                            selectedId = null; selectedWireId = null
                            pendingTerminal = null; placingType = null
                            sheet = LabSheet.NONE
                            experimentName = "未命名实验"
                            showSnack("已清空画布", action = "撤销", durationMs = 5000L)
                        }
                    )
                    LabChip("取消") { showClearConfirm = false }
                }
            }
        }

        // ================= 改名浮层（不撑高 56dp 顶栏） =================
        AnimatedVisibility(
            visible = editingName,
            enter = scaleIn(
                animationSpec = glassSpring(GlassSpringKind.POP),
                initialScale = 0.92f
            ) + fadeIn(tween(140)),
            exit = scaleOut(glassSpring(GlassSpringKind.SETTLE), targetScale = 0.92f) +
                fadeOut(glassSpring(GlassSpringKind.SETTLE))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { editingName = false },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp)
                        .clip(RoundedCornerShape(Tokens.Radius.lg))
                        .glassSurface(role = GlassRole.DIALOG, cornerRadiusDp = 28f)
                        .clickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            },
                            indication = null
                        ) {}
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "实验名称",
                        style = MaterialTheme.typography.titleLarge,
                        color = LabColors.TextPrimary
                    )
                    GlassTextInput(
                        label = "名称",
                        value = experimentName,
                        onValueChange = { experimentName = it.take(50) }
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LabChip("取消") { editingName = false }
                        Spacer(Modifier.width(8.dp))
                        LabChip("确定") { editingName = false }
                    }
                }
            }
        }

        // ================= 图例（视觉状态词表，菜单入口，P3 菜单精修时保留） =================
        AnimatedVisibility(
            visible = showLegend,
            enter = scaleIn(
                animationSpec = glassSpring(GlassSpringKind.POP),
                initialScale = 0.92f
            ) + fadeIn(tween(140)),
            exit = scaleOut(glassSpring(GlassSpringKind.SETTLE), targetScale = 0.92f) +
                fadeOut(glassSpring(GlassSpringKind.SETTLE))
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { showLegend = false },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp)
                        .clip(RoundedCornerShape(Tokens.Radius.lg))
                        .glassSurface(role = GlassRole.DIALOG, cornerRadiusDp = 28f)
                        .clickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            },
                            indication = null
                        ) {}
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "图例",
                            style = MaterialTheme.typography.titleLarge,
                            color = LabColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconCircle(Icons.Filled.Close, "关闭图例") { showLegend = false }
                    }
                    LEGEND_ENTRIES.forEachIndexed { index, entry ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            LegendSwatch(index)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    entry.title,
                                    style = Tokens.Type.body,
                                    color = LabColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    entry.description,
                                    style = Tokens.Type.caption,
                                    color = LabColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        // ================= 6 步 CoachMark =================
        val coach = coachStep
        AnimatedVisibility(
            visible = coach != null,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(180))
        ) {
            if (coach != null) {
                CoachMarkOverlay(
                    step = coach.coerceIn(0, COACH_STEPS.lastIndex),
                    onSkip = { finishCoach() },
                    onPrev = { coachStep = (coach - 1).coerceAtLeast(0) },
                    onNext = {
                        if (coach >= COACH_STEPS.lastIndex) finishCoach()
                        else coachStep = coach + 1
                    }
                )
            }
        }
    }
}

// ==================== BottomSheet 外壳（覆盖画布，三档拖拽） =================

/** 抽屉顶圆角（dp）：入场 34→24，过冲时再收紧约 2，形变感来源之一。 */
private fun labSheetCornerDp(progress: Float): Float =
    if (progress <= 1f) 34f - 10f * progress.coerceAtLeast(0f)
    else (24f - (progress - 1f) * 40f).coerceAtLeast(18f)

/** 内容错峰进度：抽屉先动、手柄次之、内容延迟 18% 后淡入上浮。 */
private fun labSheetContentProgress(progress: Float): Float =
    ((progress - 0.18f) / 0.82f).coerceIn(0f, 1f)

/**
 * 覆盖式玻璃 BottomSheet（4.9，关闭 L12）：工具箱/详情/参数/导线共用。
 * 玻璃感靠材质而非真透：底为近不透明深墨蓝渐变（alpha 0.97–0.99，
 * 模糊模拟，画布文字与底栏图标不透出、无幽灵图标）+ 顶部柔光带 +
 * 渐变描边/顶边高光，与底部玻璃胶囊同质感；内容区可读性优先。
 * 开合由 [progressProvider] 弹簧进度驱动，只在 graphicsLayer/
 * drawBehind/layout 阶段读取，逐帧只动 transform/alpha/绘制，
 * 不重组整页：位移钳制不越过贴底位置（过冲不露底栏），微过冲
 * 表现为贴底锚定 scaleY 拉伸 + 圆角收紧，手柄/内容错峰淡入。
 * 高度由 [heightFractionProvider] 驱动（layout 阶段读）：详情/参数/
 * 导线三档（收起摘要 / 半屏 / 全屏），拖手柄上/下切档、摘要档再
 * 下拉关闭、点手柄升一档（[onTierDelta]/[onHandleTap]）。
 * [resizable] 时（仅工具箱）：拖把手跟手实时调高度（[onResizeBy]
 * 收到比例增量，正=变高；调用方钳制最小/最大档），松手/取消经
 * [onResizeEnd] 弹簧吸附档位，绝不因下拖关闭；点把手经
 * [onHandleTap] 循环档位。关闭工具箱改点画布空白处。
 * 抽屉贴底且高度恒大于底栏，静止时完整覆盖操作栏。
 */
@Composable
private fun LabBottomSheet(
    heightFractionProvider: () -> Float,
    progressProvider: () -> Float,
    resizable: Boolean = false,
    onResizeStart: () -> Unit = {},
    onResizeBy: (Float) -> Unit = {},
    onResizeEnd: () -> Unit = {},
    onHandleTap: () -> Unit = {},
    onTierDelta: (Int) -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    var dragTotal by remember { mutableFloatStateOf(0f) }
    val latestOnTierDelta by androidx.compose.runtime.rememberUpdatedState(onTierDelta)
    // 把手手势在 pointerInput(Unit) 内不重启，回调/模式一律读最新值，
    // 抽屉内容切换（工具箱↔详情）时手势语义随之切换、不串扰。
    val latestResizable by androidx.compose.runtime.rememberUpdatedState(resizable)
    val latestOnResizeStart by androidx.compose.runtime.rememberUpdatedState(onResizeStart)
    val latestOnResizeBy by androidx.compose.runtime.rememberUpdatedState(onResizeBy)
    val latestOnResizeEnd by androidx.compose.runtime.rememberUpdatedState(onResizeEnd)
    val latestOnHandleTap by androidx.compose.runtime.rememberUpdatedState(onHandleTap)
    val latestHeightFraction by androidx.compose.runtime.rememberUpdatedState(
        heightFractionProvider
    )
    // 位移按抽屉自身高度计算；高度未测得前 alpha=0 防首帧闪现
    var sheetHeightPx by remember { mutableIntStateOf(0) }
    // 玻璃笔刷静态缓存，逐帧绘制不重复分配（路径复用同理）
    val glassBaseBrush = remember {
        Brush.verticalGradient(
            listOf(
                Tokens.Colors.SheetSurfaceTop.copy(alpha = 0.97f),
                Tokens.Colors.Surface.copy(alpha = 0.98f),
                Tokens.Colors.Background.copy(alpha = 0.99f)
            )
        )
    }
    val glassSheenBrush = remember {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.09f),
            0.25f to Color.Transparent,
            1f to Color.Transparent
        )
    }
    val glassRimBrush = remember {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.30f),
                Tokens.Colors.Outline.copy(alpha = 0.90f)
            )
        )
    }
    val glassPath = remember { Path() }
    // 高度在 layout 阶段读比例值：只重新布局抽屉，不重组整页。
    // 工具箱拖把手逐像素改比例即逐帧 relayout 跟手（不经帧门）；
    // 内容区 weight(1f) 随高度伸缩，内部滚动吸收差值、排版不挤坏。
    val sizeModifier = Modifier.fillMaxWidth().layout { measurable, constraints ->
        val fraction = heightFractionProvider().coerceIn(0.15f, 0.97f)
        val h = (constraints.maxHeight * fraction).roundToInt()
            .coerceIn(0, constraints.maxHeight)
        val placeable = measurable.measure(
            constraints.copy(minHeight = h, maxHeight = h)
        )
        layout(placeable.width, h) { placeable.placeRelative(0, 0) }
    }
    Column(
        sizeModifier
            .onSizeChanged { sheetHeightPx = it.height }
            .graphicsLayer {
                val p = progressProvider()
                // 位移钳制 ≥0：过冲（p>1）不抬离底边、不露操作栏
                translationY = (1f - p.coerceAtMost(1f)) * sheetHeightPx
                // 贴底锚定形变：入场轻压（0.97→1），过冲拉伸（→~1.02）
                transformOrigin = TransformOrigin(0.5f, 1f)
                scaleY = if (p <= 1f) {
                    0.97f + 0.03f * p.coerceAtLeast(0f)
                } else {
                    1f + (p - 1f) * 0.55f
                }
                // 快速淡入（前 1/3 完成），避免半透明阶段透出底栏
                alpha = if (sheetHeightPx == 0) {
                    0f
                } else {
                    (p * 3f).coerceIn(0f, 1f)
                }
                val corner = labSheetCornerDp(p).dp
                shape = RoundedCornerShape(topStart = corner, topEnd = corner)
                clip = true
            }
            .drawBehind {
                val radius = labSheetCornerDp(progressProvider()).dp.toPx()
                // 仅顶部圆角的玻璃面（底部方角贴底完整覆盖操作栏）
                glassPath.reset()
                glassPath.moveTo(0f, size.height)
                glassPath.lineTo(0f, radius)
                glassPath.quadraticBezierTo(0f, 0f, radius, 0f)
                glassPath.lineTo(size.width - radius, 0f)
                glassPath.quadraticBezierTo(
                    size.width, 0f, size.width, radius
                )
                glassPath.lineTo(size.width, size.height)
                glassPath.close()
                drawPath(glassPath, glassBaseBrush)
                drawPath(glassPath, glassSheenBrush)
                drawPath(
                    glassPath, glassRimBrush,
                    style = Stroke(width = 1.dp.toPx())
                )
                // 顶边高光线（玻璃边缘反光，避开圆角段）
                drawLine(
                    color = Color.White.copy(alpha = 0.38f),
                    start = Offset(radius * 0.8f, 1.dp.toPx()),
                    end = Offset(size.width - radius * 0.8f, 1.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
            }
            // 抽屉整面消费点按：空白处点按不穿透到下方画布/玻璃
            // 操作栏（子控件点击/拖拽/滚动仍优先，不受影响）。
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource()
                },
                indication = null
            ) {}
    ) {
        val handlePress = remember { MutableInteractionSource() }
        Box(
            Modifier.fillMaxWidth().height(Tokens.Touch.min)
                .liquidPress(handlePress, GlassRole.ACCORDION)
                // 手柄错峰：抽屉动后 5% 起淡入（先于内容）
                .graphicsLayer {
                    val hp = ((progressProvider() - 0.05f) / 0.55f)
                        .coerceIn(0f, 1f)
                    alpha = hp
                    translationY = (1f - hp) * 6.dp.toPx()
                }
                .clickable(
                    interactionSource = handlePress, indication = null,
                    role = Role.Button
                ) { latestOnHandleTap() }
                .semantics { contentDescription = "调整面板高度" }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragTotal = 0f
                            // 工具箱：打断进行中的吸附弹簧，立即跟手
                            if (latestResizable) latestOnResizeStart()
                        },
                        onDragEnd = {
                            if (latestResizable) {
                                // 松手吸附档位，绝不因下拖关闭
                                latestOnResizeEnd()
                            } else {
                                when {
                                    dragTotal < -56f -> latestOnTierDelta(1)
                                    dragTotal > 56f -> latestOnTierDelta(-1)
                                }
                            }
                            dragTotal = 0f
                        },
                        onDragCancel = {
                            // 取消同样吸附回档位（不关闭、不停在半途）
                            if (latestResizable) latestOnResizeEnd()
                            dragTotal = 0f
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            if (latestResizable) {
                                // 像素增量→比例增量：整屏高≈抽屉高/当前
                                // 比例；上拖（dragAmount<0）变高。直接
                                // 写入高度状态，layout 阶段读取跟手。
                                val fraction = latestHeightFraction()
                                if (sheetHeightPx > 0 && fraction > 0.05f &&
                                    fraction.isFinite() && dragAmount.isFinite()
                                ) {
                                    val parentHeightPx = sheetHeightPx / fraction
                                    latestOnResizeBy(-dragAmount / parentHeightPx)
                                }
                            } else {
                                dragTotal += dragAmount
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            // 玻璃手柄：半透明白渐变 + 描边，与玻璃胶囊质感一致
            Box(
                Modifier.width(44.dp).height(5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.45f),
                                Color.White.copy(alpha = 0.18f)
                            )
                        )
                    )
                    .border(
                        0.5.dp, Color.White.copy(alpha = 0.25f),
                        RoundedCornerShape(999.dp)
                    )
            )
        }
        // 内容错峰淡入上浮（延迟于抽屉/手柄）；收起时先于抽屉淡出。
        // 只动本层 transform/alpha，内容本身不重组、不改布局。
        val contentModifier = Modifier.graphicsLayer {
            val cp = labSheetContentProgress(progressProvider())
            alpha = cp
            translationY = (1f - cp) * 14.dp.toPx()
        }
        // 内容区占满把手以下全部高度：工具箱调高/调矮时滚动区随之
        // 伸缩（最小档靠内部滚动看全网格），其余抽屉行为不变。
        Box(
            Modifier.fillMaxWidth().weight(1f).then(contentModifier)
        ) { content() }
    }
}

// ==================== 工具箱（工具一行 + 7 元件 3 列，4.9） =================

@Composable
private fun ToolboxContent(
    placingType: ComponentType?,
    wiringMode: Boolean,
    onPickType: (ComponentType) -> Unit,
    onDropType: (ComponentType, Offset) -> Unit,
    /** V16 拖动中手指根坐标（结束/取消为 null），串线预览用。 */
    onDragType: (ComponentType, Offset?) -> Unit = { _, _ -> }
) {
    Column(
        // 高度跟随抽屉档位（拖把手调大小）：占满内容区、内部滚动，
        // 最小档标题+至少一行元件可见、其余滚动到达，文字不截断；
        // 拉高则一屏多看几行，不再有固定 560dp 上限留空白。
        Modifier.fillMaxWidth().fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column {
            Text(
                "工具箱：添加元件",
                color = LabColors.TextPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                "点选元件后点击画布放置，或将元件直接拖入画布",
                color = LabColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        // 「连线」是模式不是元件：移出网格，单独一行「工具」
        Text(
            "工具",
            color = LabColors.TextTertiary,
            style = Tokens.Type.caption,
            fontWeight = FontWeight.SemiBold
        )
        WiringToolRow(active = wiringMode) { onPickType(ComponentType.WIRE) }
        // 元件分两组（工具箱可滚动，元件增多不挤压画布）：常用 + 九年级常见
        for ((groupTitle, groupTypes) in ToolboxGroups) {
            Text(
                groupTitle,
                color = LabColors.TextTertiary,
                style = Tokens.Type.caption,
                fontWeight = FontWeight.SemiBold
            )
            for (rowTypes in groupTypes.chunked(3)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    for (type in rowTypes) {
                        ToolItem(
                            type = type,
                            active = placingType == type,
                            modifier = Modifier.weight(1f).height(92.dp),
                            onTap = { onPickType(type) },
                            onDropAtRoot = { rootPos -> onDropType(type, rootPos) },
                            onDragAtRoot = { rootPos -> onDragType(type, rootPos) }
                        )
                    }
                    repeat(3 - rowTypes.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        // 示例/自动整理/清空已收进溢出菜单，工具箱不再放快捷按钮（4.9）
    }
}

/** 工具箱「工具」行：连线模式开关（点选进/出连线模式，不拖放）。 */
@Composable
private fun WiringToolRow(active: Boolean, onClick: () -> Unit) {
    val shape = remember { RoundedCornerShape(Tokens.Radius.md) }
    val accent = typeAccent(ComponentType.WIRE)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .liquidClickable(GlassRole.ACCORDION) { onClick() }
            .clip(shape)
            .background(
                if (active) accent.copy(alpha = 0.20f)
                else Tokens.Colors.SurfaceVariant
            )
            .border(
                if (active) 1.6.dp else 1.dp,
                if (active) accent else Tokens.Colors.Outline,
                shape
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToolIcon(ComponentType.WIRE, accent, Modifier.size(width = 64.dp, height = 36.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "连线",
                color = LabColors.TextPrimary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                "拖动或依次点选两个端子进行连线",
                color = LabColors.TextTertiary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            if (active) "已开启" else "未开启",
            color = if (active) accent else LabColors.TextTertiary,
            style = Tokens.Type.caption,
            fontWeight = FontWeight.SemiBold
        )
    }
}

// ==================== 实验详情分段页（读数 / 说明 / 仿真，4.10） =================

/**
 * 详情抽屉三页（关闭 L14–L16）：页签「读数·说明·仿真」默认读数，
 * 页签栏吸顶、内容从其下方 8dp 开始不被压。
 * 取舍：单步/重置与底栏（暂停时单步、长按重置）及菜单「重置模拟」
 * 存在入口重复，但仿真页按规格保留完整控制——底栏是画布操作时的
 * 快捷入口，仿真页是集中设置面，两处共用同一状态不冲突。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsContent(
    tab: Int,
    onTab: (Int) -> Unit,
    experimentName: String,
    status: LabStatus,
    editor: EditorState,
    solution: CircuitSolution,
    reasoning: List<String>,
    structureLines: List<String>,
    animRunning: Boolean,
    animEnabled: Boolean,
    animSpeed: Float,
    selectedId: String?,
    experiments: List<Pair<String, String>>,
    saveFeedback: String?,
    onNameChange: (String) -> Unit,
    onToggleRunning: () -> Unit,
    onStep: () -> Unit,
    onResetSim: () -> Unit,
    onToggleAnim: () -> Unit,
    onSpeed: (Float) -> Unit,
    onSelectComponent: (String) -> Unit,
    onDeleteWire: (String) -> Unit,
    onSave: () -> Unit,
    onLoad: (String, String) -> Unit,
    onClose: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        // 吸顶区：标题 + 页签栏，实底背景，滚动内容从其下方开始
        Column(Modifier.fillMaxWidth().background(Tokens.Colors.Background)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "实验详情",
                        style = MaterialTheme.typography.titleLarge,
                        color = LabColors.TextPrimary
                    )
                    Text(
                        "${experimentName.ifBlank { "未命名实验" }} · ${status.text}",
                        color = status.color,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconCircle(Icons.Filled.Close, "关闭实验详情") { onClose() }
            }
            Spacer(Modifier.height(10.dp))
            SegmentedRow(
                labels = DetailsTabLabels,
                selected = tab,
                onSelect = onTab,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier.fillMaxWidth().weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (tab) {
                0 -> ReadingsTable(
                    editor = editor,
                    solution = solution,
                    selectedId = selectedId,
                    onSelectComponent = onSelectComponent
                )
                1 -> ExplanationCards(
                    reasoning = reasoning,
                    structureLines = structureLines,
                    editor = editor,
                    onDeleteWire = onDeleteWire
                )
                else -> {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column {
                            Text(
                                "电流动画",
                                style = MaterialTheme.typography.titleMedium,
                                color = LabColors.TextPrimary
                            )
                            Spacer(Modifier.height(10.dp))
                            // 按钮行自动换行，不横向溢出、不裁切（L14）
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LabChip(if (animRunning) "暂停" else "运行") {
                                    onToggleRunning()
                                }
                                LabChip("单步") { onStep() }
                                LabChip("重播动画") { onResetSim() }
                            }
                            Spacer(Modifier.height(12.dp))
                            MenuSwitchRow(
                                icon = Icons.Filled.Bolt,
                                label = "电流动画",
                                checked = animEnabled,
                                onCheckedChange = { onToggleAnim() }
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "动画速度",
                                color = LabColors.TextSecondary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.height(6.dp))
                            SegmentedRow(
                                labels = AnimSpeedLabels,
                                selected = when (animSpeed) {
                                    0.5f -> 0
                                    1.75f -> 2
                                    else -> 1
                                },
                                onSelect = { i ->
                                    onSpeed(AnimSpeedValues[i.coerceIn(0, 2)])
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column {
                            Text(
                                "保存 / 打开实验",
                                style = MaterialTheme.typography.titleMedium,
                                color = LabColors.TextPrimary
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                GlassTextInput(
                                    label = "实验名称",
                                    value = experimentName,
                                    onValueChange = onNameChange,
                                    modifier = Modifier.weight(1f),
                                    fillWidth = false
                                )
                                LabChip("保存") { onSave() }
                            }
                            saveFeedback?.let { feedback ->
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    feedback, color = LabColors.Primary,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            if (experiments.isNotEmpty()) {
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    "已保存的实验",
                                    color = LabColors.TextPrimary,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(8.dp))
                                for ((name, json) in experiments.take(100)) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            name.take(50),
                                            color = LabColors.TextSecondary,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        LabChip("打开") { onLoad(name, json) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 读数页（L15）：四列表格「元件 | 电压 V | 电流 A | 功率 W」，
 * 数值右对齐等宽数字，单位只在列头、不拆行；类型用小图标，
 * 不再「电源（电源）」；开关行标闭合/断开，电表行标示数；
 * 点一行高亮画布元件并平移相机到可见处（回调处理）。
 */
@Composable
private fun ReadingsTable(
    editor: EditorState,
    solution: CircuitSolution,
    selectedId: String?,
    onSelectComponent: (String) -> Unit
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column {
            Text(
                "当前计算结果",
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary
            )
            Spacer(Modifier.height(8.dp))
            if (editor.components.isEmpty()) {
                Text("画布上尚无元件。", color = LabColors.TextSecondary)
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "元件",
                        color = LabColors.TextTertiary,
                        style = Tokens.Type.caption,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1.7f)
                    )
                    for (head in ReadingsHeadLabels) {
                        Text(
                            head,
                            color = LabColors.TextTertiary,
                            style = Tokens.Type.caption,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                HorizontalDivider(color = Tokens.Colors.Outline)
                val numberStyle = Tokens.Type.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum"
                )
                for (c in editor.components) {
                    val r = solution.results[c.id]
                    val selected = c.id == selectedId
                    Row(
                        Modifier.fillMaxWidth()
                            .liquidClickable(GlassRole.ACCORDION) {
                                onSelectComponent(c.id)
                            }
                            .clip(RoundedCornerShape(Tokens.Radius.sm))
                            .background(
                                if (selected) Tokens.Colors.SelectedContainer
                                else Color.Transparent
                            )
                            .padding(horizontal = 6.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            Modifier.weight(1.7f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ToolIcon(
                                c.type, typeAccent(c.type),
                                Modifier.size(width = 36.dp, height = 20.dp)
                            )
                            Column {
                                Text(
                                    c.label.ifBlank { typeName(c.type) },
                                    color = LabColors.TextPrimary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = when (c.type) {
                                    ComponentType.SWITCH ->
                                        if (c.closed) "已闭合" else "已断开"
                                    ComponentType.SPDT_SWITCH ->
                                        if (c.spdtPosition == 1) "公共端接右下路" else "公共端接右上路"
                                    ComponentType.MOTOR -> r?.let {
                                        if (abs(it.current) > 0.01) {
                                            "转动中 · 转速与电流相关"
                                        } else "未转动"
                                    }
                                    ComponentType.BELL -> r?.let {
                                        if (abs(it.current) > 0.02) "响铃中" else "未响铃"
                                    }
                                    ComponentType.LED -> r?.let {
                                        if (it.current > 1e-6) "正向导通 · 发光" else "截止（不发光）"
                                    }
                                    ComponentType.BATTERY_PACK ->
                                        "${c.batteryCells} 节 · ${fmt(c.batteryCells * 1.5)} V"
                                    ComponentType.RESISTANCE_BOX ->
                                        "阻值 ${fmt(c.resistance)} Ω"
                                    ComponentType.VOLTMETER -> r?.let {
                                        "读数 ${fmt(abs(it.voltage))} V"
                                    }
                                    ComponentType.AMMETER -> r?.let {
                                        "读数 ${fmt(abs(it.current))} A"
                                    }
                                    else -> null
                                }
                                if (sub != null) {
                                    Text(
                                        sub,
                                        color = when {
                                            c.type == ComponentType.SWITCH && !c.closed ->
                                                Tokens.Colors.Warning
                                            c.type == ComponentType.SWITCH ->
                                                LabColors.Primary
                                            else -> LabColors.Primary
                                        },
                                        style = Tokens.Type.caption,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        val values = listOf(r?.voltage, r?.current, r?.power)
                        values.forEachIndexed { index, value ->
                            val isMeterReading =
                                (c.type == ComponentType.VOLTMETER && index == 0) ||
                                    (c.type == ComponentType.AMMETER && index == 1)
                            Text(
                                value?.let { fmt(abs(it)) } ?: "—",
                                color = if (isMeterReading) {
                                    LabColors.Primary
                                } else LabColors.TextPrimary,
                                style = numberStyle,
                                fontWeight = if (isMeterReading) {
                                    FontWeight.Bold
                                } else FontWeight.Normal,
                                maxLines = 1,
                                softWrap = false,
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            // 只报真故障：断路/无电源是搭建中状态，不在这里 nag
            if (solution.fault == CircuitFault.SHORT_CIRCUIT ||
                solution.fault == CircuitFault.UNSUPPORTED
            ) {
                Spacer(Modifier.height(8.dp))
                Text(
                    when (solution.fault) {
                        CircuitFault.SHORT_CIRCUIT -> "⚠ 短路：${solution.message}"
                        else -> "无法求解：${solution.message}"
                    },
                    color = if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
                        LabColors.Danger
                    } else Tokens.Colors.WireIdle,
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
    }
}

/**
 * 说明页（L16）：拆四张卡「回路类型 / 关键规律 / 电表测量对象 / 导线」，
 * 项目符号悬挂缩进；导线竖直列表每行「电源.A ─ S1.A [删除]」，
 * 删除保留原行为（requestDeleteWire，可撤销）。
 */
@Composable
private fun ExplanationCards(
    reasoning: List<String>,
    structureLines: List<String>,
    editor: EditorState,
    onDeleteWire: (String) -> Unit
) {
    val loopLines = mutableListOf<String>()
    val meterLines = mutableListOf<String>()
    val ruleLines = mutableListOf<String>()
    for (line in structureLines) {
        when {
            line.contains("电流表") || line.contains("电压表") -> meterLines += line
            line.contains("串联电路") || line.contains("并联电路") ||
                line.contains("混联") || line.contains("只有一个用电器") ||
                line.contains("没有电源") || line.contains("没有用电器") ||
                line.contains("电压") && line.contains("电源") &&
                !line.contains("开关") -> loopLines += line
            else -> ruleLines += line
        }
    }
    ExplanationCard("连接方式", loopLines.ifEmpty { listOf("尚未构成完整电路，无法判断连接方式。") })
    GlassCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "电路规律",
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            reasoning.forEachIndexed { i, line ->
                HangingLine(marker = "${i + 1}.", text = line)
            }
            for (line in ruleLines) {
                HangingLine(marker = "·", text = line)
            }
        }
    }
    ExplanationCard(
        "电表测量对象",
        meterLines.ifEmpty { listOf("电路中无电流表或电压表。") }
    )
    GlassCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "导线",
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            if (editor.wires.isEmpty()) {
                Text("尚无导线。", color = LabColors.TextSecondary)
            } else {
                for (wire in editor.wires) {
                    val fromLabel = editor.component(wire.fromComponent)?.label
                        ?: wire.fromComponent
                    val toLabel = editor.component(wire.toComponent)?.label
                        ?: wire.toComponent
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "$fromLabel" + terminalSideName(
                                wire.fromIndex,
                                editor.component(wire.fromComponent)?.vertical == true,
                                editor.component(wire.fromComponent)?.type ==
                                    ComponentType.SPDT_SWITCH
                            ) + " ─ $toLabel" + terminalSideName(
                                wire.toIndex,
                                editor.component(wire.toComponent)?.vertical == true,
                                editor.component(wire.toComponent)?.type ==
                                    ComponentType.SPDT_SWITCH
                            ),
                            color = LabColors.TextSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        LabChip("删除", danger = true) { onDeleteWire(wire.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExplanationCard(title: String, lines: List<String>) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            for (line in lines) {
                HangingLine(marker = "·", text = line)
            }
        }
    }
}

/** 悬挂缩进一行：符号占固定宽，换行与正文首字对齐、不顶格。 */
@Composable
private fun HangingLine(marker: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            marker,
            color = LabColors.TextTertiary,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(22.dp)
        )
        Text(
            text,
            color = LabColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
    }
}

// ==================== 溢出菜单（4.8，关闭 L11） =================

/**
 * 与 App 一致的玻璃/实底圆角面板：圆角 16dp、不透明度 0.96（≥0.92）、
 * 1dp 描边、宽度 ≤72% 屏宽。分组带图标；开关类用 Switch 不翻转文案；
 * 速度三段控件占一行；危险区在分隔线下红图标红字。
 * 「重置模拟」放动画组（与电流动画/速度同属模拟控制）。
 */
@Composable
private fun LabOverflowMenu(
    showLabels: Boolean,
    showValues: Boolean,
    unplacedLabelCount: Int,
    showGrid: Boolean,
    animEnabled: Boolean,
    animSpeed: Float,
    onToggleLabels: (Boolean) -> Unit,
    onToggleValues: (Boolean) -> Unit,
    onToggleGrid: (Boolean) -> Unit,
    onFitView: () -> Unit,
    onToggleAnim: (Boolean) -> Unit,
    onSpeed: (Float) -> Unit,
    onResetSim: () -> Unit,
    currentLayoutForm: SceneLayoutMode?,
    onSelectLayoutForm: (SceneLayoutMode) -> Unit,
    onGuide: () -> Unit,
    onLegend: () -> Unit,
    onExample: () -> Unit,
    onSaveLoad: () -> Unit,
    onClearRequest: () -> Unit
) {
    val shape = RoundedCornerShape(Tokens.Radius.lg)
    Column(
        Modifier.fillMaxWidth(0.72f).widthIn(max = 330.dp)
            .heightIn(max = 620.dp)
            .clip(shape)
            .glassSurface(role = GlassRole.MENU_SURFACE, cornerRadiusDp = 28f)
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource()
                },
                indication = null
            ) {}
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp)
    ) {
        MenuGroupTitle("显示选项")
        MenuSwitchRow(Icons.Filled.Label, "显示名称", showLabels, onToggleLabels)
        MenuSwitchRow(
            Icons.Filled.Visibility, "显示数值", showValues, onToggleValues,
            subtitle = if (unplacedLabelCount > 0) {
                "$unplacedLabelCount 个标签因空间不足未显示"
            } else null
        )
        MenuSwitchRow(Icons.Filled.GridOn, "网格", showGrid, onToggleGrid)
        MenuActionRow(Icons.Filled.CenterFocusStrong, "显示完整电路", onClick = onFitView)
        MenuGroupTitle("动画")
        MenuSwitchRow(Icons.Filled.Bolt, "电流动画", animEnabled, onToggleAnim)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                Icons.Filled.Speed, contentDescription = null,
                tint = LabColors.TextSecondary,
                modifier = Modifier.size(22.dp)
            )
            Text(
                "速度",
                color = LabColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.width(40.dp)
            )
            SegmentedRow(
                labels = AnimSpeedLabels,
                selected = when (animSpeed) {
                    0.5f -> 0
                    1.75f -> 2
                    else -> 1
                },
                onSelect = { i -> onSpeed(AnimSpeedValues[i.coerceIn(0, 2)]) },
                modifier = Modifier.weight(1f)
            )
        }
        MenuActionRow(Icons.Filled.Refresh, "重播动画", onClick = onResetSim)
        MenuGroupTitle("排布")
        // 排版形式多选一：点选即弹性动画切换，连接关系不变；当前形式打勾
        MenuActionRow(
            Icons.Filled.Dashboard, "矩形回路",
            selected = currentLayoutForm == SceneLayoutMode.RECTANGULAR_LOOP,
            checkable = true,
            onClick = { onSelectLayoutForm(SceneLayoutMode.RECTANGULAR_LOOP) }
        )
        MenuActionRow(
            Icons.Filled.Dashboard, "横排",
            subtitle = "上下两行蛇形",
            selected = currentLayoutForm == SceneLayoutMode.HORIZONTAL_ROWS,
            checkable = true,
            onClick = { onSelectLayoutForm(SceneLayoutMode.HORIZONTAL_ROWS) }
        )
        MenuActionRow(
            Icons.Filled.Dashboard, "竖排",
            subtitle = "左右两列蛇形",
            selected = currentLayoutForm == SceneLayoutMode.VERTICAL_COLUMNS,
            checkable = true,
            onClick = { onSelectLayoutForm(SceneLayoutMode.VERTICAL_COLUMNS) }
        )
        MenuActionRow(
            Icons.Filled.Dashboard, "紧凑",
            subtitle = "小间距收拢",
            selected = currentLayoutForm == SceneLayoutMode.COMPACT_LOOP,
            checkable = true,
            onClick = { onSelectLayoutForm(SceneLayoutMode.COMPACT_LOOP) }
        )
        MenuActionRow(
            Icons.Filled.Dashboard, "展开",
            subtitle = "大间距铺满",
            selected = currentLayoutForm == SceneLayoutMode.EXPANDED_LOOP,
            checkable = true,
            onClick = { onSelectLayoutForm(SceneLayoutMode.EXPANDED_LOOP) }
        )
        MenuActionRow(
            Icons.Filled.Dashboard, "原图位置",
            // 编辑器坐标无单独原图字段：识别转入未改动时当前坐标即原图
            // 相对位置；改动过则按当前相对位置铺满重排，故始终可点
            subtitle = "按相对位置铺满（识别转入时为原图）",
            selected = currentLayoutForm == SceneLayoutMode.IMAGE_POSITIONS,
            checkable = true,
            onClick = { onSelectLayoutForm(SceneLayoutMode.IMAGE_POSITIONS) }
        )
        MenuGroupTitle("帮助")
        MenuActionRow(Icons.Filled.Help, "操作说明", onClick = onGuide)
        MenuActionRow(Icons.Filled.Info, "图例", onClick = onLegend)
        MenuGroupTitle("实验")
        MenuActionRow(Icons.Filled.Science, "打开示例电路", onClick = onExample)
        MenuActionRow(Icons.Filled.Save, "保存 / 打开", onClick = onSaveLoad)
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(
            color = Tokens.Colors.Outline,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(4.dp))
        MenuActionRow(
            Icons.Filled.Delete, "清空画布",
            danger = true, onClick = onClearRequest
        )
    }
}

@Composable
private fun MenuGroupTitle(title: String) {
    Text(
        title,
        color = LabColors.TextTertiary,
        style = Tokens.Type.caption,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp)
    )
}

@Composable
private fun MenuSwitchRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .liquidClickable(GlassRole.ACCORDION) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            icon, contentDescription = null,
            tint = LabColors.TextSecondary,
            modifier = Modifier.size(22.dp)
        )
        Column(Modifier.weight(1f)) {
            Text(
                label,
                color = LabColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = Tokens.Colors.Warning,
                    style = Tokens.Type.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        LabSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            accent = Tokens.Colors.Primary
        )
    }
}

@Composable
private fun MenuActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    danger: Boolean = false,
    subtitle: String? = null,
    selected: Boolean = false,
    // 仅单选行（排布形式）显示玻璃盖；普通动作行不挂空心圆
    checkable: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .liquidClickable(GlassRole.ACCORDION) { onClick() }
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            icon, contentDescription = null,
            tint = if (danger) Tokens.Colors.Danger else LabColors.TextSecondary,
            modifier = Modifier.size(22.dp)
        )
        Column(Modifier.weight(1f)) {
            Text(
                label,
                color = if (danger) Tokens.Colors.Danger else LabColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = LabColors.TextTertiary,
                    style = Tokens.Type.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (checkable) {
            GlassCheckbox(
                checked = selected,
                onCheckedChange = { runCatching { onClick() } },
                accent = Tokens.Colors.Selected,
                round = true,
                contentDescription = if (selected) "当前排版" else label
            )
        }
    }
}

/**
 * 分段选择行（读数/说明/仿真、速度三档共用）：透镜旅行 Tabs，
 * 拖动擦洗、松手按最近段立即触发。
 */
@Composable
private fun SegmentedRow(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    GlassTabs(
        labels = labels,
        selectedIndex = selected,
        onSelect = onSelect,
        modifier = modifier,
        accent = Tokens.Colors.Selected
    )
}

// ==================== CoachMark 6 步引导 =================

private data class CoachStepDef(
    val title: String,
    val body: String,
    val ringAlignment: Alignment,
    val ringWidthDp: Int,
    val ringHeightDp: Int
)

private val COACH_STEPS = listOf(
    CoachStepDef(
        "1 · 添加元件",
        "点击底部「工具箱」点选元件（如电源、灯泡）后点击画布放置，也可将元件直接拖入画布。",
        Alignment.BottomStart, 120, 64
    ),
    CoachStepDef(
        "2 · 连接导线",
        "点击底部「连线」：将一个端子拖至另一个端子后释放，接近时自动连接；也可依次点选两个端子。再次点击「连线」或点击空白处退出。",
        Alignment.BottomCenter, 120, 64
    ),
    CoachStepDef(
        "3 · 移动与缩放",
        "单指拖动元件（自动对齐网格），拖动空白处平移画布，双指捏合缩放；右下按钮可显示完整电路、开关网格。",
        Alignment.Center, 180, 120
    ),
    CoachStepDef(
        "4 · 修改数值",
        "点击元件后下方弹出参数面板，可拖动顶部把手调整高度；滑动变阻器滑片也可直接在画布上拖动，数值修改后立即重新计算。",
        Alignment.CenterEnd, 150, 120
    ),
    CoachStepDef(
        "5 · 查看状态",
        "画布顶部状态标识按实际连接计算显示电路状态；颜色含义：青绿色为通电、灰蓝色为未通电、青蓝色为选中、橙色为警告或待连接、红色为短路。可在更多菜单「图例」中查看。",
        Alignment.TopStart, 170, 64
    ),
    CoachStepDef(
        "6 · 动画与详情",
        "底部运行键显示运行/暂停状态，暂停时旁有「单步」，长按重播动画；「详情」含读数、说明、运行三页，并可保存和打开实验。",
        Alignment.BottomEnd, 150, 64
    )
)

@Composable
private fun CoachMarkOverlay(
    step: Int,
    onSkip: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    val def = COACH_STEPS[step]
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
    ) {
        // 高亮环（近似指向对应区域）
        Box(
            Modifier.align(def.ringAlignment)
                .padding(18.dp)
                .size(width = def.ringWidthDp.dp, height = def.ringHeightDp.dp)
                .border(2.dp, Tokens.Colors.Selected, RoundedCornerShape(Tokens.Radius.md))
        )
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (slideInVertically(glassSpring(GlassSpringKind.POP)) {
                    dir * it / 6
                } + fadeIn(glassSpring(GlassSpringKind.POP))) togetherWith
                    (slideOutVertically(glassSpring(GlassSpringKind.SETTLE)) {
                        -dir * it / 8
                    } + fadeOut(glassSpring(GlassSpringKind.SETTLE)))
            },
            label = "coachStep",
            modifier = Modifier.align(Alignment.BottomCenter)
        ) { shownStep ->
        val shownDef = COACH_STEPS[shownStep]
        Column(
            Modifier
                .fillMaxWidth().padding(horizontal = 20.dp, vertical = 76.dp)
                .clip(RoundedCornerShape(Tokens.Radius.lg))
                .glassSurface(role = GlassRole.DIALOG, cornerRadiusDp = 28f)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    shownDef.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = LabColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                LabChip("跳过") { onSkip() }
            }
            Text(
                shownDef.body,
                color = LabColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                COACH_STEPS.indices.forEach { i ->
                    Box(
                        Modifier.size(if (i == step) 9.dp else 7.dp)
                            .clip(CircleShape)
                            .background(
                                if (i == step) Tokens.Colors.Selected
                                else Color.White.copy(alpha = 0.25f)
                            )
                    )
                }
                Spacer(Modifier.weight(1f))
                if (step > 0) LabChip("上一步") { onPrev() }
                LabChip(if (step >= COACH_STEPS.lastIndex) "开始实验" else "下一步") {
                    onNext()
                }
            }
        }
        }
    }
}

// ==================== 参数面板（Sheet 内容） =================

@Composable
private fun ParameterPanel(
    component: PlacedComponent,
    resultVoltage: Double?,
    resultCurrent: Double?,
    resultPower: Double?,
    connectedCount: Int,
    shortCircuit: Boolean,
    vertical: Boolean,
    onOrientation: (Boolean) -> Unit,
    onParam: (String, (PlacedComponent) -> PlacedComponent) -> Unit,
    onToggleSwitch: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit
) {
    val c = component
    val warnings = paramWarnings(c, resultVoltage, resultCurrent, resultPower, shortCircuit)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 18.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${textbookLabel(c.label)} · ${typeName(c.type)}",
                    style = MaterialTheme.typography.titleMedium,
                    color = LabColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    when {
                        shortCircuit -> "短路：请断开开关，或删除造成短接的导线"
                        connectedCount >= c.terminalCount ->
                            "端子均已连接 · 读数按当前连接计算"
                        connectedCount > 0 ->
                            "已连接 $connectedCount/${c.terminalCount} 个端子（空心圆圈为未连接）"
                        else -> "尚未接线：将端子拖至其他元件的端子"
                    },
                    color = if (shortCircuit) LabColors.Danger else LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            LabChip("删除", danger = true) { onDelete() }
            IconCircle(Icons.Filled.Close, "关闭参数面板") { onClose() }
        }
        if (c.confidence.isFinite() && c.confidence < 0.8) {
            Spacer(Modifier.height(6.dp))
            Text(
                "该元件识别不确定，请核对元件类型与数值后再查看计算结果。",
                color = Tokens.Colors.Warning,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        // 读数 Tile 行（电压/电流/功率 + 类型专属）
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReadingTile("电压", resultVoltage?.let { "${fmt(abs(it))} V" } ?: "—", Modifier.weight(1f))
            ReadingTile("电流", resultCurrent?.let { "${fmt(abs(it))} A" } ?: "—", Modifier.weight(1f))
            ReadingTile("功率", resultPower?.let { "${fmt(abs(it))} W" } ?: "—", Modifier.weight(1f))
            when (c.type) {
                ComponentType.RHEOSTAT -> ReadingTile(
                    "接入电路的电阻", "${fmt(c.maxResistance * c.sliderPosition)} Ω",
                    Modifier.weight(1f)
                )
                ComponentType.LAMP -> ReadingTile(
                    "灯丝电阻", "${fmt(c.resistance)} Ω", Modifier.weight(1f)
                )
                ComponentType.AMMETER -> ReadingTile("量程上限", "3 A", Modifier.weight(1f))
                ComponentType.VOLTMETER -> ReadingTile("量程上限", "15 V", Modifier.weight(1f))
                ComponentType.MOTOR -> ReadingTile(
                    "状态",
                    if ((resultCurrent?.let { abs(it) } ?: 0.0) > 0.01) "转动中" else "未转动",
                    Modifier.weight(1f)
                )
                ComponentType.BELL -> ReadingTile(
                    "状态",
                    if ((resultCurrent?.let { abs(it) } ?: 0.0) > 0.02) "响铃中" else "未响铃",
                    Modifier.weight(1f)
                )
                ComponentType.LED -> ReadingTile(
                    "状态",
                    if ((resultCurrent ?: 0.0) > 1e-6) "发光" else "截止",
                    Modifier.weight(1f)
                )
                ComponentType.BATTERY_PACK -> ReadingTile(
                    "节数", "${c.batteryCells} 节", Modifier.weight(1f)
                )
                ComponentType.RESISTANCE_BOX -> ReadingTile(
                    "阻值", "${fmt(c.resistance)} Ω", Modifier.weight(1f)
                )
                ComponentType.SPDT_SWITCH -> ReadingTile(
                    "接通", if (c.spdtPosition == 1) "公共端—右下路" else "公共端—右上路",
                    Modifier.weight(1f)
                )
                else -> Unit
            }
        }
        // 摆放方向（V29：所有元件可调横竖，不只用电器）：切换后
        // 画布符号与接线端点立即随朝向走（横放左端/右端、竖放
        // 上端/下端，单刀双掷公共端位置随之旋转），连接关系不变。
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "摆放方向",
                    color = LabColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (c.type == ComponentType.SPDT_SWITCH) {
                        if (vertical) "竖放：公共端在上，右上/右下路在下"
                        else "横放：公共端在左，右上/右下路在右"
                    } else if (vertical) {
                        "竖放：接线端在上端和下端"
                    } else {
                        "横放：接线端在左端和右端"
                    },
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            GlassChip("横放", filled = !vertical) { onOrientation(false) }
            GlassChip("竖放", filled = vertical) { onOrientation(true) }
        }
        Spacer(Modifier.height(8.dp))
        when (c.type) {
            ComponentType.POWER_SOURCE -> {
                ParamSlider(
                    key = "${c.id}-voltage",
                    title = "电源电压",
                    valueText = "${fmt2(c.voltage)} V",
                    value = c.voltage.toFloat(),
                    range = 0f..24f,
                    step = 0.5f,
                    unit = "V"
                ) { v ->
                    onParam("${c.id}-voltage") {
                        it.copy(voltage = roundStep(v, 0.01).coerceIn(0.0, 24.0))
                    }
                }
                Text(
                    "输出电流 ${resultCurrent?.let { fmt(abs(it)) } ?: "—"} A · " +
                        "输出功率 ${resultPower?.let { fmt(abs(it)) } ?: "—"} W" +
                        "（初中实验常用范围 1.5–12 V）",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.RESISTOR -> {
                ParamSlider(
                    key = "${c.id}-resistance",
                    title = "电阻",
                    valueText = "${fmt2(c.resistance)} Ω",
                    value = c.resistance.toFloat(),
                    range = 1f..100f,
                    step = 1f,
                    unit = "Ω"
                ) { v ->
                    onParam("${c.id}-resistance") {
                        it.copy(resistance = roundStep(v, 0.01).coerceIn(1.0, 100.0))
                    }
                }
                Text(
                    "两端电压 ${resultVoltage?.let { fmt(abs(it)) } ?: "—"} V · " +
                        "通过电流 ${resultCurrent?.let { fmt(abs(it)) } ?: "—"} A。电压不变时，电阻越大，电流越小。",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.LAMP -> {
                ParamSlider(
                    key = "${c.id}-ratedVoltage",
                    title = "额定电压",
                    valueText = "${fmt2(c.ratedVoltage)} V",
                    value = c.ratedVoltage.toFloat(),
                    range = 1f..24f,
                    step = 0.5f,
                    unit = "V"
                ) { v ->
                    onParam("${c.id}-ratedVoltage") {
                        val rv = roundStep(v, 0.01).coerceIn(1.0, 24.0)
                        it.copy(
                            ratedVoltage = rv,
                            resistance = if (it.ratedPower > 0.01) {
                                (rv * rv / it.ratedPower).coerceIn(0.0, 1_000_000.0)
                            } else it.resistance
                        )
                    }
                }
                ParamSlider(
                    key = "${c.id}-ratedPower",
                    title = "额定功率",
                    valueText = "${fmt2(c.ratedPower)} W",
                    value = c.ratedPower.toFloat(),
                    range = 0.5f..25f,
                    step = 0.5f,
                    unit = "W"
                ) { v ->
                    onParam("${c.id}-ratedPower") {
                        val rp = roundStep(v, 0.01).coerceIn(0.5, 25.0)
                        it.copy(
                            ratedPower = rp,
                            resistance = (it.ratedVoltage * it.ratedVoltage / rp)
                                .let { r ->
                                    if (r.isFinite()) r.coerceIn(0.0, 1_000_000.0)
                                    else it.resistance
                                }
                        )
                    }
                }
                val ratio = if (c.ratedPower > 0.01 && resultPower != null) {
                    abs(resultPower) / c.ratedPower
                } else 0.0
                // 亮度百分比与画布柔光同源（powerVisual，子任务 J）
                val lampVisual = powerVisual(
                    c.type, resultPower, resultCurrent ?: 0.0, c.ratedPower
                )
                val brightnessPct = lampVisual?.let { (it.level * 100).toInt() } ?: 0
                val lampTier = lampVisual?.tierLabel ?: "未工作"
                Text(
                    "当前功率 ${resultPower?.let { fmt(abs(it)) } ?: "—"} W，" +
                        "是额定功率的 ${(ratio * 100).toInt()}%，亮度$lampTier 约 $brightnessPct%" +
                        "（实际功率越大，灯泡越亮${if (ratio > 1.05) "，已经超过正常功率了！" else ""}）；" +
                        "灯丝电阻 R=U额²/P额=${fmt(c.resistance)} Ω",
                    color = if (ratio > 1.05) LabColors.Danger else LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.RHEOSTAT -> {
                ParamSlider(
                    key = "${c.id}-slider",
                    title = "滑片位置（也可直接拖动滑片）",
                    valueText = "${fmt2(c.sliderPosition * 100)}% · " +
                        "接入电路 ${fmt2(c.maxResistance * c.sliderPosition)} Ω",
                    value = c.sliderPosition.toFloat(),
                    range = 0f..1f,
                    step = 0.05f,
                    unit = "%",
                    displayScale = 100f
                ) { v ->
                    onParam("${c.id}-slider") {
                        it.copy(
                            sliderPosition = kotlin.math.round(
                                v.toDouble().coerceIn(0.0, 1.0) * 10000.0
                            ) / 10000.0
                        )
                    }
                }
                ParamSlider(
                    key = "${c.id}-maxResistance",
                    title = "滑动变阻器最大电阻",
                    valueText = "${fmt2(c.maxResistance)} Ω",
                    value = c.maxResistance.toFloat(),
                    range = 5f..100f,
                    step = 1f,
                    unit = "Ω"
                ) { v ->
                    onParam("${c.id}-maxResistance") {
                        it.copy(maxResistance = roundStep(v, 0.01).coerceIn(5.0, 100.0))
                    }
                }
                Text(
                    "接入电路的电阻 = 最大电阻 × 滑片位置；滑片移动后电流与电压立即重新计算，面板与画布同步更新。",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.SWITCH -> {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (c.closed) "开关闭合（电路接通）" else "开关断开（电路未接通）",
                        color = if (c.closed) LabColors.Primary else Tokens.Colors.WireIdle,
                        style = MaterialTheme.typography.bodyLarge
                    )
                    LabChip(if (c.closed) "断开开关" else "闭合开关") { onToggleSwitch() }
                }
            }
            ComponentType.AMMETER -> {
                AnimatedReading(
                    label = "电流表读数",
                    value = resultCurrent?.let { abs(it) },
                    unit = "A",
                    rangeText = "量程 0–3 A，应串联接入被测电路；严禁并联在电源两端，否则会造成短路。"
                )
            }
            ComponentType.VOLTMETER -> {
                AnimatedReading(
                    label = "电压表读数",
                    value = resultVoltage?.let { abs(it) },
                    unit = "V",
                    rangeText = "量程 0–15 V，应并联在被测元件两端；通过电压表的电流近似为 0。"
                )
            }
            ComponentType.MOTOR -> {
                ParamSlider(
                    key = "${c.id}-motorResistance",
                    title = "电动机等效电阻",
                    valueText = "${fmt2(c.resistance)} Ω",
                    value = c.resistance.toFloat(),
                    range = 1f..100f,
                    step = 1f,
                    unit = "Ω"
                ) { v ->
                    onParam("${c.id}-motorResistance") {
                        it.copy(resistance = roundStep(v, 0.01).coerceIn(1.0, 100.0))
                    }
                }
                val i = resultCurrent?.let { abs(it) } ?: 0.0
                val motorVisual = powerVisual(
                    c.type, resultPower, resultCurrent ?: 0.0, c.ratedPower
                )
                val speedPct = motorVisual?.let { (it.level * 100).toInt() } ?: 0
                val motorTier = motorVisual?.tierLabel ?: "未工作"
                Text(
                    if (i > 0.01) {
                        "转动中：电流 ${fmt(i)} A，实际功率越大转得越快" +
                            "（转速$motorTier，画布指示约 $speedPct%，相对指示非真实标定）。" +
                            "等效电阻模型：电能一部分转化为机械能。"
                    } else {
                        "未转动：电路未通电或电流过小。等效电阻模型，通电后功率越大转得越快。"
                    },
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.LED -> {
                ParamSlider(
                    key = "${c.id}-ledForwardVoltage",
                    title = "正向导通电压（简化模型）",
                    valueText = "${fmt2(c.ledForwardVoltage)} V",
                    value = c.ledForwardVoltage.toFloat(),
                    range = 0.5f..4f,
                    step = 0.1f,
                    unit = "V"
                ) { v ->
                    onParam("${c.id}-ledForwardVoltage") {
                        it.copy(
                            ledForwardVoltage = roundStep(v, 0.01).coerceIn(0.5, 4.0)
                        )
                    }
                }
                ParamSlider(
                    key = "${c.id}-ledResistance",
                    title = "等效电阻",
                    valueText = "${fmt2(c.resistance)} Ω",
                    value = c.resistance.toFloat(),
                    range = 1f..100f,
                    step = 1f,
                    unit = "Ω"
                ) { v ->
                    onParam("${c.id}-ledResistance") {
                        it.copy(resistance = roundStep(v, 0.01).coerceIn(1.0, 100.0))
                    }
                }
                val i = resultCurrent ?: 0.0
                val ledVisual = powerVisual(c.type, resultPower, i, c.ratedPower)
                val ledPct = ledVisual?.let { (it.level * 100).toInt() } ?: 0
                val ledTier = ledVisual?.tierLabel ?: "未工作"
                Text(
                    "简化模型：正向电压超过导通电压（约 2 V）才导通发光，" +
                        "电流 I=(U−${fmt(c.ledForwardVoltage)} V)/${fmt(c.resistance)} Ω；" +
                        "反向或电压不足时截止，电流为 0。长脚为正极（左端）。" +
                        if (i > 1e-6) {
                            "当前正向导通，电流 ${fmt(i)} A，亮度$ledTier 约 $ledPct%（电流越大越亮）。"
                        } else "当前截止，不发光（检查正负极方向与电压）。",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.BELL -> {
                ParamSlider(
                    key = "${c.id}-bellResistance",
                    title = "电铃等效电阻",
                    valueText = "${fmt2(c.resistance)} Ω",
                    value = c.resistance.toFloat(),
                    range = 1f..100f,
                    step = 1f,
                    unit = "Ω"
                ) { v ->
                    onParam("${c.id}-bellResistance") {
                        it.copy(resistance = roundStep(v, 0.01).coerceIn(1.0, 100.0))
                    }
                }
                val i = resultCurrent?.let { abs(it) } ?: 0.0
                val bellVisual = powerVisual(
                    c.type, resultPower, resultCurrent ?: 0.0, c.ratedPower
                )
                val bellPct = bellVisual?.let { (it.level * 100).toInt() } ?: 0
                val bellTier = bellVisual?.tierLabel ?: "未工作"
                Text(
                    if (i > 0.02) {
                        "响铃中：电流 ${fmt(i)} A，实际功率越大振动和声波越强" +
                            "（振动$bellTier，画布强度约 $bellPct%；等效电阻模型，电流过小则不响）。"
                    } else {
                        "未响铃：电流 ${fmt(i)} A 过小或电路未接通（等效电阻模型）。"
                    },
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.SPDT_SWITCH -> {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (c.spdtPosition == 1) {
                            "公共端接通右下路（右上路断开）"
                        } else {
                            "公共端接通右上路（右下路断开）"
                        },
                        color = LabColors.Primary,
                        style = MaterialTheme.typography.bodyLarge
                    )
                    LabChip(
                        if (c.spdtPosition == 1) "切换到右上路" else "切换到右下路"
                    ) { onToggleSwitch() }
                }
                Text(
                    "三端元件：左边是公共端，右边上下两个触点是两路，任一时刻只接通一路。" +
                        "把两路分别接不同用电器，点按切换即可比较两条支路。",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.BATTERY_PACK -> {
                ParamSlider(
                    key = "${c.id}-batteryCells",
                    title = "干电池节数（每节 1.5 V）",
                    valueText = "${c.batteryCells} 节 · ${fmt2(c.batteryCells * 1.5)} V",
                    value = c.batteryCells.toFloat(),
                    range = 1f..8f,
                    step = 1f,
                    unit = "节",
                    fineAdjustable = false
                ) { v ->
                    onParam("${c.id}-batteryCells") {
                        val cells = roundStep(v, 1.0).toInt().coerceIn(1, 8)
                        it.copy(batteryCells = cells, voltage = cells * 1.5)
                    }
                }
                Text(
                    "电池组电压 = 节数 × 1.5 V = ${fmt(c.batteryCells * 1.5)} V；" +
                        "输出电流 ${resultCurrent?.let { fmt(abs(it)) } ?: "—"} A。" +
                        "串联节数越多，电压越高。",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.RESISTANCE_BOX -> {
                // 档位步进：×1000/×100/×10/×1 四档旋钮式增减（0–9999Ω）
                Text(
                    "当前阻值 ${fmt2(c.resistance)} Ω（档位 0–9999 Ω）",
                    color = LabColors.Primary,
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (stepValue in listOf(1000, 100, 10, 1)) {
                        LabChip("−$stepValue") {
                            onParam("${c.id}-resistanceBox") {
                                it.copy(
                                    resistance = (it.resistance - stepValue)
                                        .coerceIn(0.0, 9999.0)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (stepValue in listOf(1, 10, 100, 1000)) {
                        LabChip("+$stepValue") {
                            onParam("${c.id}-resistanceBox") {
                                it.copy(
                                    resistance = (it.resistance + stepValue)
                                        .coerceIn(0.0, 9999.0)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "精细",
                        color = LabColors.TextSecondary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    for (fine in listOf(-0.1, -0.01, 0.01, 0.1)) {
                        LabChip(if (fine > 0) "+${fmt2(fine)}" else fmt2(fine)) {
                            onParam("${c.id}-resistanceBox") {
                                it.copy(
                                    resistance = (kotlin.math.round(
                                        (it.resistance + fine) * 100.0
                                    ) / 100.0).coerceIn(0.0, 9999.0)
                                )
                            }
                        }
                    }
                }
                Text(
                    "电阻箱靠旋钮档位改变阻值；阻值为 0 Ω 时相当于导线，注意避免短路。" +
                        "通过电流 ${resultCurrent?.let { fmt(abs(it)) } ?: "—"} A。",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            ComponentType.WIRE -> Text(
                "这是旧存档中的导线元件：电阻近似为 0，直接连通两个端子；新建连接请使用「连线」拖动端子。画布上的导线可点选删除。",
                color = LabColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        for (warning in warnings) {
            Spacer(Modifier.height(6.dp))
            Text(
                "⚠ $warning",
                color = LabColors.Danger,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/** 参数范围/超量程检查（真实读数驱动）。 */
private fun paramWarnings(
    c: PlacedComponent,
    voltage: Double?,
    current: Double?,
    power: Double?,
    shortCircuit: Boolean
): List<String> {
    val out = mutableListOf<String>()
    if (shortCircuit) out += "电路短路，读数不可靠，请先拆除造成短接的导线。"
    when (c.type) {
        ComponentType.POWER_SOURCE -> {
            if (c.voltage > 12.0) out += "电源电压 ${fmt(c.voltage)} V，高于初中实验常用上限（12 V）。"
            if (c.voltage <= 0.0) out += "电源电压为 0，电路中不会形成电流。"
            if (current != null && abs(current) > 3.0) {
                out += "输出电流 ${fmt(abs(current))} A 过大，请检查是否短路或电阻过小。"
            }
        }
        ComponentType.RESISTOR -> {
            if (power != null && abs(power) > 5.0) {
                out += "电阻功率 ${fmt(abs(power))} W 偏大，实际实验中会明显发热。"
            }
        }
        ComponentType.LAMP -> {
            if (power != null && c.ratedPower > 0.01 && abs(power) > c.ratedPower * 1.05) {
                out += "实际功率 ${fmt(abs(power))} W 超过额定功率${fmt(c.ratedPower)} W，灯泡可能损坏。"
            }
            if (voltage != null && c.ratedVoltage > 0.01 &&
                abs(voltage) > c.ratedVoltage * 1.2
            ) {
                out += "灯泡两端电压 ${fmt(abs(voltage))} V，明显超过额定电压${fmt(c.ratedVoltage)} V。"
            }
        }
        ComponentType.RHEOSTAT -> {
            if (c.sliderPosition <= 0.001) {
                out += "接入电路的电阻为 0，相当于导线，注意避免短路。"
            }
            if (current != null && abs(current) > 2.0) {
                out += "通过滑动变阻器的电流 ${fmt(abs(current))} A 偏大（一般允许电流约不超过 2 A）。"
            }
        }
        ComponentType.AMMETER -> {
            if (current != null && abs(current) > 3.0) {
                out += "电流 ${fmt(abs(current))} A 超过电流表量程（0–3 A）。"
            }
        }
        ComponentType.VOLTMETER -> {
            if (voltage != null && abs(voltage) > 15.0) {
                out += "电压 ${fmt(abs(voltage))} V 超过电压表量程（0–15 V）。"
            }
        }
        ComponentType.BATTERY_PACK -> {
            if (current != null && abs(current) > 3.0) {
                out += "输出电流 ${fmt(abs(current))} A 过大，请检查是否短路或电阻过小。"
            }
        }
        ComponentType.LED -> {
            if (current != null && current > 0.1) {
                out += "LED 电流 ${fmt(current)} A 偏大（一般不超过约 0.02–0.05 A），" +
                    "实际电路需串联限流电阻。"
            }
            if (voltage != null && voltage < -5.0) {
                out += "LED 反向电压 ${fmt(abs(voltage))} V 过高，实际可能击穿损坏。"
            }
        }
        ComponentType.RESISTANCE_BOX -> {
            if (c.resistance <= 0.0) {
                out += "电阻箱阻值为 0 Ω，相当于导线，注意避免短路。"
            }
        }
        else -> Unit
    }
    return out
}

/** 电表读数：200ms 缓动大数字 + 精确文本（数值以引擎为准）。 */
@Composable
private fun AnimatedReading(label: String, value: Double?, unit: String, rangeText: String) {
    val target = (value ?: 0.0).toFloat().let { if (it.isFinite()) it else 0f }
    // 电表读数过渡过帧门（animateFloatAsState 无法注入帧时钟）
    val animatedState = remember { Animatable(target) }
    LaunchedEffect(target) {
        runCatching { FrameRateManager.gated { animatedState.animateTo(target, tween(200)) } }
    }
    val display by remember {
        derivedStateOf { fmt(animatedState.value.toDouble()) }
    }
    Column {
        Text(
            "$label $display $unit",
            color = LabColors.Primary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            "读数是 ${value?.let { fmt(it) } ?: "—"} $unit · $rangeText",
            color = LabColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

/** 读数 Tile：标签 + 大数值，等宽排布。 */
@Composable
private fun ReadingTile(label: String, value: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.heightIn(min = 58.dp)
            .clip(shape)
            .background(Tokens.Colors.CanvasBackground.copy(alpha = 0.9f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(label, color = LabColors.TextTertiary, fontSize = 12.sp, maxLines = 1)
        Text(
            value, color = LabColors.Primary,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ==================== 参数滑杆（6dp 轨道 / 24dp 白拇指 / 刻度 / 数值输入校验） =================

@Composable
private fun ParamSlider(
    key: String,
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float? = null,
    unit: String = "",
    displayScale: Float = 1f,
    /** 连续量可切 0.01/0.1/1 步进；整数（电池节数）关掉。 */
    fineAdjustable: Boolean = true,
    onValueChange: (Float) -> Unit
) {
    val safeValue = value.let {
        if (it.isFinite()) it.coerceIn(range.start, range.endInclusive) else range.start
    }
    // 步进档位（显示单位）：0.01 精细 / 0.1 常用 / 1 粗调，滑杆与 ± 钮同档
    var displayStep by remember(key) { mutableFloatStateOf(0.1f) }
    val effectiveStep: Float? = when {
        step == null -> null
        fineAdjustable -> displayStep / displayScale
        else -> step
    }
    var inputText by remember(key) {
        mutableStateOf(fmt2((safeValue * displayScale).toDouble()))
    }
    var inputError by remember(key) { mutableStateOf<String?>(null) }
    // 外部变化（画布拖滑片/步进）同步输入框；正在输入且数值一致时不打扰
    LaunchedEffect(safeValue) {
        val parsed = inputText.toFloatOrNull()?.div(displayScale)
        if (parsed == null || abs(parsed - safeValue) > 0.0001f) {
            if (inputError == null) inputText = fmt2((safeValue * displayScale).toDouble())
        }
    }
    Column(Modifier.padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title, color = LabColors.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                valueText, color = LabColors.Primary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.width(8.dp))
            GlassTextInput(
                label = "",
                value = inputText,
                onValueChange = { text ->
                    inputText = text.take(10)
                    val parsed = text.toFloatOrNull()
                    val raw = parsed?.div(displayScale)
                    when {
                        text.isBlank() -> inputError = "不能为空"
                        parsed == null || raw == null || !raw.isFinite() ->
                            inputError = "请输入数字"
                        raw < range.start || raw > range.endInclusive ->
                            inputError = "取值范围 ${fmt2((range.start * displayScale).toDouble())}–" +
                                "${fmt2((range.endInclusive * displayScale).toDouble())} $unit"
                        else -> {
                            inputError = null
                            val snapped = if (fineAdjustable) {
                                (kotlin.math.round(raw * displayScale * 100f) /
                                    (100f * displayScale))
                                    .coerceIn(range.start, range.endInclusive)
                            } else raw
                            runCatching { onValueChange(snapped) }
                        }
                    }
                },
                isError = inputError != null,
                suffix = unit,
                keyboardType = KeyboardType.Decimal,
                modifier = Modifier.width(104.dp),
                fillWidth = false
            )
        }
        inputError?.let { error ->
            Text(
                error, color = LabColors.Danger, fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        if (fineAdjustable && step != null) {
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "步进",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
                for (choice in listOf(0.01f, 0.1f, 1f)) {
                    GlassChip(
                        text = fmt2(choice.toDouble()),
                        filled = displayStep == choice
                    ) { displayStep = choice }
                }
                Text(
                    "$unit · 长按 ± 连调",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (effectiveStep != null) {
                StepRepeatButton("−", "减小$title") {
                    val v = (safeValue - effectiveStep)
                        .coerceIn(range.start, range.endInclusive)
                    if (v.isFinite()) runCatching { onValueChange(v) }
                }
                Spacer(Modifier.width(6.dp))
            }
            LabSlider(
                value = safeValue,
                range = range,
                step = effectiveStep,
                onValueChange = { v ->
                    if (v.isFinite()) runCatching { onValueChange(v) }
                },
                modifier = Modifier.weight(1f).height(Tokens.Touch.min)
            )
            if (effectiveStep != null) {
                Spacer(Modifier.width(6.dp))
                StepRepeatButton("+", "增大$title") {
                    val v = (safeValue + effectiveStep)
                        .coerceIn(range.start, range.endInclusive)
                    if (v.isFinite()) runCatching { onValueChange(v) }
                }
            }
        }
    }
}

/** ± 步进钮：点按一步，长按 400ms 后连调并加速，松手即停。 */
@Composable
private fun StepRepeatButton(
    text: String,
    description: String,
    onStep: () -> Unit
) {
    val latestOnStep by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    val pressSource = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(Tokens.Touch.min)
            .liquidPress(pressSource, GlassRole.CHIP)
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .glassSurface(role = GlassRole.CHIP, cornerRadiusDp = 999f)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        latestOnStep()
                        val job = scope.launch {
                            delay(400)
                            var interval = 120L
                            while (true) {
                                latestOnStep()
                                delay(interval)
                                if (interval > 40L) interval -= 10L
                            }
                        }
                        try {
                            tryAwaitRelease()
                        } finally {
                            job.cancel()
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = LabColors.TextPrimary,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * Material You / FlClash 式滑杆：6dp 全圆轨道、24dp 白色拇指、
 * 按住时拇指弹簧放大到 28dp 并加柔光环、步进刻度。
 * 玻璃滑杆保留在设置页；参数面板用此实色滑杆保证刻度/拇指可读。
 */
@Composable
private fun LabSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float?,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val fraction = if (range.endInclusive > range.start) {
        ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    } else 0f
    val latestRange by androidx.compose.runtime.rememberUpdatedState(range)
    val latestStep by androidx.compose.runtime.rememberUpdatedState(step)
    val latestOnValueChange by androidx.compose.runtime.rememberUpdatedState(onValueChange)
    // 按压态驱动拇指弹簧放大（Material You 手感）；只重组本 Canvas
    var pressed by remember { mutableStateOf(false) }
    // 过帧门且只在 Canvas 绘制期读：按压弹簧逐帧不重组滑杆。
    val thumbScaleState = rememberGatedFloatAsState(
        targetValue = if (pressed) 28f / 24f else 1f,
        animationSpec = glassSpring(
            if (pressed) GlassSpringKind.PRESS_IN
            else GlassSpringKind.PRESS_OUT
        )
    )
    val lensOut = remember { FloatArray(2) }
    val sliderMaterial =
        com.circuitlab.app.ui.glass.components.rememberGlassMaterial()
    Canvas(
        modifier.pointerInput(Unit) {
            val thumbR = 12.dp.toPx()
            fun valueAt(x: Float): Float {
                val r = latestRange
                val st = latestStep
                val usable = (size.width - thumbR * 2).coerceAtLeast(1f)
                val f = ((x - thumbR) / usable).coerceIn(0f, 1f)
                var v = r.start + f * (r.endInclusive - r.start)
                if (st != null && st > 0f) {
                    v = r.start + ((v - r.start) / st).roundToInt() * st
                }
                return v.coerceIn(r.start, r.endInclusive)
            }
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val down = event.changes.filter { it.pressed }
                    pressed = down.isNotEmpty()
                    if (down.isNotEmpty()) {
                        val v = valueAt(down[0].position.x)
                        if (v.isFinite()) runCatching { latestOnValueChange(v) }
                        down.forEach { it.consume() }
                    }
                }
            }
        }
    ) {
        val thumbScale = thumbScaleState.value
        val thumbR = 12.dp.toPx() * thumbScale // 拇指直径 24dp，按住弹簧放大
        val trackH = 6.dp.toPx()  // 轨道 6dp 全圆
        val cy = size.height / 2f
        val left = thumbR
        val right = size.width - thumbR
        val thumbX = left + (right - left) * fraction
        // 轨道底 + 已填段
        drawRoundRect(
            Color.White.copy(alpha = 0.16f),
            Offset(left, cy - trackH / 2f),
            Size(right - left, trackH),
            CornerRadius(trackH / 2f, trackH / 2f)
        )
        if (thumbX > left) {
            drawRoundRect(
                Tokens.Colors.Selected,
                Offset(left, cy - trackH / 2f),
                Size(thumbX - left, trackH),
                CornerRadius(trackH / 2f, trackH / 2f)
            )
        }
        // 刻度（步进档位，上限 20 格防过密）
        if (step != null && step > 0f) {
            val intervals = ((range.endInclusive - range.start) / step)
                .roundToInt().coerceIn(1, 20)
            for (i in 0..intervals) {
                val x = left + (right - left) * i / intervals
                drawLine(
                    Color.White.copy(alpha = 0.45f),
                    Offset(x, cy + 9.dp.toPx()),
                    Offset(x, cy + 13.dp.toPx()),
                    1.4.dp.toPx(), StrokeCap.Round
                )
            }
        }
        // 宽透镜拇指：按下打开成宽透镜（引擎形态），轨道在透镜下弯折
        val pressFraction = if (sliderMaterial.reducedMotion) 0f
            else ((thumbScale - 1f) / (28f / 24f - 1f)).coerceIn(0f, 1f)
        GlassMorphMath.sliderThumbLens(
            pressFraction, 0f,
            openScale = 1f + 0.72f * sliderMaterial.simulationStrength,
            out = lensOut
        )
        val lensW = thumbR * 2f * lensOut[0]
        val lensH = thumbR * 2f * lensOut[1]
        if (!sliderMaterial.flat && thumbScale > 1.01f) {
            drawRoundRect(
                Tokens.Colors.Selected.copy(
                    alpha = 0.22f * sliderMaterial.simulationStrength
                ),
                Offset(thumbX - lensW / 2f - 6.dp.toPx(), cy - lensH / 2f - 6.dp.toPx()),
                Size(lensW + 12.dp.toPx(), lensH + 12.dp.toPx()),
                CornerRadius(lensH / 2f, lensH / 2f)
            )
        }
        drawRoundRect(
            Color.Black.copy(alpha = 0.35f),
            Offset(thumbX - lensW / 2f, cy - lensH / 2f + 1.5.dp.toPx()),
            Size(lensW, lensH),
            CornerRadius(lensH / 2f, lensH / 2f)
        )
        drawRoundRect(
            Color.White.copy(alpha = 0.92f),
            Offset(thumbX - lensW / 2f, cy - lensH / 2f),
            Size(lensW, lensH),
            CornerRadius(lensH / 2f, lensH / 2f)
        )
        drawRoundRect(
            Tokens.Colors.Selected,
            Offset(thumbX - lensW / 2f, cy - lensH / 2f),
            Size(lensW, lensH),
            CornerRadius(lensH / 2f, lensH / 2f),
            style = Stroke(2.dp.toPx())
        )
    }
}

// ==================== 工具箱元件项 =================

@Composable
private fun ToolItem(
    type: ComponentType,
    active: Boolean,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onDropAtRoot: (Offset) -> Unit,
    /** V16 拖动中手指根坐标（结束/取消为 null），串线预览用。 */
    onDragAtRoot: (Offset?) -> Unit = {}
) {
    val density = LocalDensity.current
    // 几何只在拖动回调/graphicsLayer 读：普通持有者，工具箱
    // 滚动时 onGloballyPositioned 写入不触发每项重组。
    val itemGeometry = remember {
        object {
            var rootTopLeft = Offset.Zero
            var itemSize = IntSize.Zero
        }
    }
    // 抓取点在元件项内的偏移：拖动幽灵中心对准手指、落点按手指位置算，
    // 修复前按项中心落点，抓边缘时落点偏离手指达半个项宽。
    var grabOffset by remember { mutableStateOf(Offset.Zero) }
    var dragTotal by remember { mutableStateOf(Offset.Zero) }
    var dragging by remember { mutableStateOf(false) }
    var suppressTapUntil by remember { mutableLongStateOf(0L) }
    // 点按膨胀（拖动时改走拖拽放大 1.08，两者不叠乘防过胀）
    val toolPress = remember { MutableInteractionSource() }
    val toolPressFraction = rememberGlassPressFraction(toolPress, GlassRole.CHIP)
    val chipPressScale = remember {
        GlassEngine.recipe(GlassRole.CHIP).pressScaleX
    }
    val shape = RoundedCornerShape(Tokens.Radius.md)
    val accent = typeAccent(type)
    val isWireMode = type == ComponentType.WIRE
    Column(
        modifier
            .onGloballyPositioned {
                itemGeometry.rootTopLeft = it.positionInRoot()
                itemGeometry.itemSize = it.size
            }
            .graphicsLayer {
                // 幽灵中心对准手指：平移 = 手指位移 + 抓取偏移 - 项中心偏移
                val centerOffset = Offset(itemGeometry.itemSize.width / 2f, itemGeometry.itemSize.height / 2f)
                translationX = if (dragging) {
                    dragTotal.x + grabOffset.x - centerOffset.x
                } else 0f
                translationY = if (dragging) {
                    dragTotal.y + grabOffset.y - centerOffset.y
                } else 0f
                val s = if (dragging &&
                    !com.circuitlab.app.ui.glass.GlassEnvironment
                        .motionDegraded()) {
                    1.08f
                } else if (dragging) {
                    1f
                } else {
GlassMorphMath.swellScale(toolPressFraction.value, chipPressScale)
                }
                scaleX = s; scaleY = s
                alpha = if (dragging) 0.92f else 1f
            }
            .clip(shape)
            .background(
                if (active) accent.copy(alpha = 0.20f)
                else Tokens.Colors.SurfaceVariant.copy(alpha = 0.92f)
            )
            .border(
                if (active) 1.6.dp else 1.dp,
                if (active) accent else Color.White.copy(alpha = 0.10f),
                shape
            )
            .clickable(
                interactionSource = toolPress, indication = null
            ) {
                if (System.currentTimeMillis() >= suppressTapUntil) {
                    runCatching { onTap() }
                }
            }
            .pointerInput(type) {
                // 连线模式项只点选开关，不拖放（不再放置导线元件）
                if (!isWireMode) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            dragTotal = Offset.Zero
                            grabOffset = offset
                            runCatching { onDragAtRoot(itemGeometry.rootTopLeft + offset) }
                        },
                        onDragEnd = {
                            val total = dragTotal
                            val fingerRoot = itemGeometry.rootTopLeft + grabOffset + total
                            dragging = false
                            dragTotal = Offset.Zero
                            val threshold = with(density) { 36.dp.toPx() }
                            if (total.getDistance() > threshold) {
                                suppressTapUntil = System.currentTimeMillis() + 450L
                                // 落点 = 松手手指根坐标（元件中心对准手指）；
                                // 先放置（读串线候选）再清预览，顺序不可换
                                runCatching { onDropAtRoot(fingerRoot) }
                            }
                            runCatching { onDragAtRoot(null) }
                        },
                        onDragCancel = {
                            dragging = false; dragTotal = Offset.Zero
                            runCatching { onDragAtRoot(null) }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragTotal += dragAmount
                            runCatching {
                                onDragAtRoot(itemGeometry.rootTopLeft + grabOffset + dragTotal)
                            }
                        }
                    )
                }
            }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        ToolIcon(type, accent, Modifier.size(width = 64.dp, height = 36.dp))
        Spacer(Modifier.height(4.dp))
        Text(
            if (isWireMode) "连线" else typeName(type),
            color = LabColors.TextPrimary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            if (isWireMode) "拖动/点选端子" else typeSpec(type),
            color = LabColors.TextTertiary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 工具箱小图标：与画布一致的课本标准符号（浅线、无花哨装饰）。 */
@Composable
private fun ToolIcon(type: ComponentType, accent: Color, modifier: Modifier = Modifier) {
    val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    Canvas(modifier) {
        val cy = size.height / 2
        val left = Offset(size.width * 0.06f, cy)
        val right = Offset(size.width * 0.94f, cy)
        val bodyL = Offset(size.width * 0.28f, cy)
        val bodyR = Offset(size.width * 0.72f, cy)
        val ink = LabColors.TextPrimary
        val w = 2.dp.toPx()
        fun leads() {
            drawLine(ink, left, bodyL, w, StrokeCap.Round)
            drawLine(ink, bodyR, right, w, StrokeCap.Round)
        }
        when (type) {
            ComponentType.POWER_SOURCE -> {
                leads()
                drawLine(
                    ink,
                    Offset(size.width * 0.46f, cy - 12.dp.toPx()),
                    Offset(size.width * 0.46f, cy + 12.dp.toPx()), w, StrokeCap.Round
                )
                drawLine(
                    ink,
                    Offset(size.width * 0.56f, cy - 7.dp.toPx()),
                    Offset(size.width * 0.56f, cy + 7.dp.toPx()),
                    4.dp.toPx(), StrokeCap.Round
                )
                drawLine(ink, bodyL, Offset(size.width * 0.46f, cy), w, StrokeCap.Round)
                drawLine(ink, Offset(size.width * 0.56f, cy), bodyR, w, StrokeCap.Round)
            }
            ComponentType.SWITCH -> {
                leads()
                drawCircle(ink, 2.6.dp.toPx(), bodyL)
                drawCircle(ink, 2.6.dp.toPx(), bodyR)
                drawLine(
                    ink, bodyL,
                    Offset(bodyR.x, cy - 12.dp.toPx()), w + 0.6f, StrokeCap.Round
                )
            }
            ComponentType.RESISTOR, ComponentType.RHEOSTAT -> {
                leads()
                val isRheostat = type == ComponentType.RHEOSTAT
                // 变阻器图标与画布同符号（矩形+滑片箭头、无 P 字母），按图标比例缩放；
                // 框体略下移给箭头留位，箭头尖只触框线。
                val rectSize = Size(
                    bodyR.x - bodyL.x,
                    if (isRheostat) 12.dp.toPx() else 15.dp.toPx()
                )
                val rectTopLeft = Offset(
                    bodyL.x,
                    cy - rectSize.height / 2 + if (isRheostat) 2.dp.toPx() else 0f
                )
                drawRect(Tokens.Colors.Surface, rectTopLeft, rectSize)
                drawRect(ink, rectTopLeft, rectSize, style = Stroke(w))
                if (isRheostat) {
                    val sx = (bodyL.x + bodyR.x) / 2
                    val topY = rectTopLeft.y
                    val arrowBaseY = topY - 8.dp.toPx()
                    val handleY = arrowBaseY - 3.dp.toPx()
                    drawLine(
                        ink, Offset(sx - 6.dp.toPx(), handleY),
                        Offset(sx + 6.dp.toPx(), handleY), w, StrokeCap.Round
                    )
                    drawLine(ink, Offset(sx, handleY), Offset(sx, arrowBaseY), w, StrokeCap.Round)
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(sx, topY)
                        lineTo(sx - 4.dp.toPx(), arrowBaseY)
                        lineTo(sx + 4.dp.toPx(), arrowBaseY)
                        close()
                    }
                    drawPath(path, ink)
                }
            }
            ComponentType.LAMP -> {
                leads()
                val r = 12.dp.toPx()
                val center = Offset(size.width / 2, cy)
                drawCircle(Tokens.Colors.CardSurface, r, center)
                drawCircle(ink, r, center, style = Stroke(w))
                val d = r * 0.68f
                drawLine(ink, center + Offset(-d, -d), center + Offset(d, d), w, StrokeCap.Round)
                drawLine(ink, center + Offset(-d, d), center + Offset(d, -d), w, StrokeCap.Round)
            }
            ComponentType.AMMETER, ComponentType.VOLTMETER -> {
                leads()
                val r = 13.dp.toPx()
                val center = Offset(size.width / 2, cy)
                drawCircle(Tokens.Colors.CardSurface, r, center)
                drawCircle(ink, r, center, style = Stroke(w))
                val layout = textMeasurer.measure(
                    if (type == ComponentType.AMMETER) "A" else "V",
                    androidx.compose.ui.text.TextStyle(
                        color = ink, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                    )
                )
                drawText(
                    layout,
                    topLeft = Offset(
                        center.x - layout.size.width / 2f,
                        center.y - layout.size.height / 2f
                    )
                )
            }
            ComponentType.MOTOR -> {
                leads()
                val r = 12.dp.toPx()
                val center = Offset(size.width / 2, cy)
                drawCircle(Tokens.Colors.CardSurface, r, center)
                drawCircle(ink, r, center, style = Stroke(w))
                val layout = textMeasurer.measure(
                    "M",
                    androidx.compose.ui.text.TextStyle(
                        color = ink, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                    )
                )
                drawText(
                    layout,
                    topLeft = Offset(
                        center.x - layout.size.width / 2f,
                        center.y - layout.size.height / 2f
                    )
                )
            }
            ComponentType.LED -> {
                leads()
                val cx = size.width / 2
                val triHalf = 10.dp.toPx()
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(cx - 8.dp.toPx(), cy - triHalf)
                    lineTo(cx - 8.dp.toPx(), cy + triHalf)
                    lineTo(cx + 5.dp.toPx(), cy)
                    close()
                }
                drawPath(path, ink, style = Stroke(w))
                drawLine(
                    ink, Offset(cx + 5.dp.toPx(), cy - triHalf),
                    Offset(cx + 5.dp.toPx(), cy + triHalf), w + 0.6f, StrokeCap.Round
                )
                // 发光箭头
                for (dx in listOf(-4f, 4f)) {
                    val sx = cx + dx.dp.toPx()
                    val sy = cy - 11.dp.toPx()
                    drawLine(
                        ink, Offset(sx, sy),
                        Offset(sx + 6.dp.toPx(), sy - 6.dp.toPx()), w * 0.9f, StrokeCap.Round
                    )
                }
            }
            ComponentType.BELL -> {
                leads()
                val r = 11.dp.toPx()
                val center = Offset(size.width / 2, cy)
                drawArc(
                    color = ink, startAngle = 180f, sweepAngle = 180f,
                    useCenter = false,
                    topLeft = center - Offset(r, r),
                    size = Size(r * 2, r * 2),
                    style = Stroke(w)
                )
                drawLine(
                    ink, center + Offset(-r, 0f), center + Offset(r, 0f),
                    w, StrokeCap.Round
                )
                drawCircle(ink, 2.6.dp.toPx(), center + Offset(0f, 8.dp.toPx()))
            }
            ComponentType.SPDT_SWITCH -> {
                // 公共端左、两触点右上/右下，闸刀接上路示意
                drawLine(ink, left, bodyL, w, StrokeCap.Round)
                val contactB = Offset(bodyR.x, cy - 10.dp.toPx())
                val contactC = Offset(bodyR.x, cy + 10.dp.toPx())
                drawLine(ink, contactB, Offset(right.x, contactB.y), w, StrokeCap.Round)
                drawLine(ink, contactC, Offset(right.x, contactC.y), w, StrokeCap.Round)
                drawCircle(ink, 2.6.dp.toPx(), bodyL)
                drawCircle(ink, 2.6.dp.toPx(), contactB)
                drawCircle(ink, 2.6.dp.toPx(), contactC)
                drawLine(ink, bodyL, contactB, w + 0.6f, StrokeCap.Round)
            }
            ComponentType.BATTERY_PACK -> {
                leads()
                // 三节长短极板示意
                var x = size.width * 0.34f
                repeat(3) {
                    drawLine(
                        ink, Offset(x, cy - 11.dp.toPx()),
                        Offset(x, cy + 11.dp.toPx()), w, StrokeCap.Round
                    )
                    drawLine(
                        ink, Offset(x + 5.dp.toPx(), cy - 6.dp.toPx()),
                        Offset(x + 5.dp.toPx(), cy + 6.dp.toPx()),
                        3.4.dp.toPx(), StrokeCap.Round
                    )
                    x += 11.dp.toPx()
                }
                drawLine(ink, bodyL, Offset(size.width * 0.34f, cy), w, StrokeCap.Round)
                drawLine(ink, Offset(x - 6.dp.toPx(), cy), bodyR, w, StrokeCap.Round)
            }
            ComponentType.RESISTANCE_BOX -> {
                leads()
                val rectSize = Size(bodyR.x - bodyL.x, 16.dp.toPx())
                val rectTopLeft = Offset(bodyL.x, cy - rectSize.height / 2)
                drawRect(Tokens.Colors.Surface, rectTopLeft, rectSize)
                drawRect(ink, rectTopLeft, rectSize, style = Stroke(w))
                val center = Offset(size.width / 2, cy)
                drawCircle(ink, 5.dp.toPx(), center, style = Stroke(w))
                drawLine(
                    ink, center, center + Offset(3.5.dp.toPx(), -3.5.dp.toPx()),
                    w, StrokeCap.Round
                )
            }
            ComponentType.WIRE -> {
                // 连线模式：两端子空心环 + 横平竖直折线
                val midX = size.width / 2
                val topY = cy - 10.dp.toPx()
                drawLine(ink, left, Offset(midX, cy), w, StrokeCap.Round)
                drawLine(ink, Offset(midX, cy), Offset(midX, topY), w, StrokeCap.Round)
                drawLine(ink, Offset(midX, topY), Offset(right.x, topY), w, StrokeCap.Round)
                drawLine(ink, Offset(right.x, topY), right, w, StrokeCap.Round)
                drawCircle(Tokens.Colors.CardSurface, 5.dp.toPx(), left)
                drawCircle(accent, 5.dp.toPx(), left, style = Stroke(2.dp.toPx()))
                drawCircle(Tokens.Colors.CardSurface, 5.dp.toPx(), right)
                drawCircle(accent, 5.dp.toPx(), right, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

// ==================== 通用小组件 ====================

private data class LabStatus(val text: String, val color: Color)

/**
 * 真实电路状态：由连接关系 + 引擎求解共同决定，不做预设。
 * V10 澄清：还没连完整/无电源/刚放一个元件是搭建过程必然状态，
 * 状态胶囊不报「未连接完整/尚无电源」这类废话——空画布不显示
 * 胶囊（空文案），搭建中只安静显示「未通电」；只有真状态才
 * 出声：短路、通电功率、开关断开、已连接未通电。
 */
private fun circuitStatus(editor: EditorState, solution: CircuitSolution): LabStatus {
    if (editor.components.isEmpty()) return LabStatus("", LabColors.TextTertiary)
    if (solution.fault == CircuitFault.SHORT_CIRCUIT) {
        return LabStatus("⚠ 短路", LabColors.Danger)
    }
    val anyCurrent = solution.results.values.any {
        it.current.isFinite() && abs(it.current) > 1e-4
    }
    if (anyCurrent) {
        val totalPower = editor.components
            .filter { it.type.isSource }
            .sumOf { abs(solution.results[it.id]?.power ?: 0.0) }
        return LabStatus(
            if (totalPower > 0.01) "通电 · ${fmt(totalPower)} W" else "通电",
            LabColors.Primary
        )
    }
    val openSwitch = editor.components.any {
        it.type == ComponentType.SWITCH && !it.closed
    }
    val unconnected = runCatching { editor.unconnectedTerminals().size }
        .getOrDefault(0)
    return when {
        unconnected > 0 || editor.components.none { it.type.isSource } ->
            LabStatus("未通电", LabColors.TextSecondary)
        openSwitch -> LabStatus("断开 · 开关未闭合", Tokens.Colors.WireIdle)
        else -> LabStatus("已连接 · 未通电", LabColors.Secondary)
    }
}

/** 图例色样：与画布同一套令牌色，逐条对应 LEGEND_ENTRIES 顺序。 */
@Composable
private fun LegendSwatch(index: Int) {
    Canvas(Modifier.size(width = 52.dp, height = 32.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = 7.dp.toPx()
        when (index) {
            0 -> drawRoundRect( // 选中：青蓝 2dp + 8dp 圆角外框
                color = Tokens.Colors.Selected,
                topLeft = Offset(cx - 20.dp.toPx(), cy - 12.dp.toPx()),
                size = Size(40.dp.toPx(), 24.dp.toPx()),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                style = Stroke(2.dp.toPx())
            )
            1 -> drawCircle( // 空闲端子：灰蓝空心环
                Tokens.Colors.WireIdle, r, Offset(cx, cy), style = Stroke(2.dp.toPx())
            )
            2 -> { // 已连接：青绿实心（有电流）/ 灰蓝实心（无电流）
                drawCircle(Tokens.Colors.WireLive, r, Offset(cx - 13.dp.toPx(), cy))
                drawCircle(Tokens.Colors.WireIdle, r, Offset(cx + 13.dp.toPx(), cy))
            }
            3 -> { // 待连：橙脉冲环 + 实心
                drawCircle(
                    Tokens.Colors.Warning, 12.dp.toPx(), Offset(cx, cy),
                    style = Stroke(2.4.dp.toPx())
                )
                drawCircle(Tokens.Colors.Warning, r, Offset(cx, cy))
            }
            4 -> { // 可吸附：青蓝放大环 + 实心
                drawCircle(
                    Tokens.Colors.Selected, r * 2.2f, Offset(cx, cy),
                    style = Stroke(2.6.dp.toPx())
                )
                drawCircle(Tokens.Colors.Selected, r, Offset(cx, cy))
            }
            5 -> { // 导线四色
                val colors = listOf(
                    Tokens.Colors.WireIdle, Tokens.Colors.WireLive,
                    Tokens.Colors.Selected, LabColors.Danger
                )
                colors.forEachIndexed { i, color ->
                    val y = cy + (i - 1.5f) * 7.dp.toPx()
                    drawLine(
                        color, Offset(4.dp.toPx(), y),
                        Offset(size.width - 4.dp.toPx(), y),
                        if (i == 2) 3.dp.toPx() else 2.dp.toPx(), StrokeCap.Round
                    )
                }
            }
            6 -> { // 灯泡暖黄填充 + 柔光
                drawCircle(
                    Tokens.Colors.LampWarm.copy(alpha = 0.25f),
                    15.dp.toPx(), Offset(cx, cy)
                )
                drawCircle(
                    Tokens.Colors.LampWarm.copy(alpha = 0.55f),
                    10.dp.toPx(), Offset(cx, cy)
                )
                drawCircle(
                    LabColors.TextPrimary, 10.dp.toPx(), Offset(cx, cy),
                    style = Stroke(2.dp.toPx())
                )
            }
            else -> drawCircle(Tokens.Colors.Warning, r, Offset(cx, cy))
        }
    }
}

@Composable
private fun StatusPill(status: LabStatus) {
    if (status.text.isBlank()) return // 空画布不刷存在感
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier.widthIn(max = 170.dp).clip(shape)
            .background(Tokens.Colors.StatusPillSurface.copy(alpha = 0.82f))
            .border(1.dp, status.color.copy(alpha = 0.65f), shape)
            .padding(horizontal = 11.dp, vertical = 7.dp)
    ) {
        Text(
            status.text,
            color = status.color,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun IconCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    GlassIconButton(
        icon = icon,
        contentDescription = description,
        onClick = onClick,
        tint = if (enabled) LabColors.TextPrimary else LabColors.TextTertiary,
        enabled = enabled
    )
}

@Composable
private fun LabChip(text: String, danger: Boolean = false, onClick: () -> Unit) {
    GlassChip(text = text, danger = danger, onClick = onClick)
}

private fun typeName(type: ComponentType): String = when (type) {
    ComponentType.POWER_SOURCE -> "电源"
    ComponentType.SWITCH -> "开关"
    ComponentType.RESISTOR -> "电阻"
    ComponentType.LAMP -> "灯泡"
    ComponentType.RHEOSTAT -> "滑动变阻器"
    ComponentType.AMMETER -> "电流表"
    ComponentType.VOLTMETER -> "电压表"
    ComponentType.WIRE -> "导线"
    ComponentType.MOTOR -> "电动机"
    ComponentType.LED -> "LED发光二极管"
    ComponentType.BELL -> "电铃"
    ComponentType.SPDT_SWITCH -> "单刀双掷开关"
    ComponentType.BATTERY_PACK -> "电池组"
    ComponentType.RESISTANCE_BOX -> "电阻箱"
}

private fun typeSpec(type: ComponentType): String = when (type) {
    ComponentType.POWER_SOURCE -> "默认 6 V"
    ComponentType.SWITCH -> "闭合/断开"
    ComponentType.RESISTOR -> "默认 10 Ω"
    ComponentType.LAMP -> "6 V · 3 W"
    ComponentType.RHEOSTAT -> "0–20 Ω"
    ComponentType.AMMETER -> "量程 0–3 A"
    ComponentType.VOLTMETER -> "量程 0–15 V"
    ComponentType.WIRE -> "电阻近似为 0"
    ComponentType.MOTOR -> "等效电阻 10 Ω"
    ComponentType.LED -> "导通约 2 V · 单向"
    ComponentType.BELL -> "等效电阻 20 Ω"
    ComponentType.SPDT_SWITCH -> "三端 · 切换两路"
    ComponentType.BATTERY_PACK -> "4 节 · 6 V"
    ComponentType.RESISTANCE_BOX -> "0–9999 Ω 档位"
}

private fun typeAccent(type: ComponentType): Color = when (type) {
    // 类型色不占警告橙（词表：橙只表示警告/过载/待连）
    ComponentType.POWER_SOURCE -> LabColors.Secondary
    ComponentType.SWITCH -> LabColors.Primary
    ComponentType.RESISTOR -> LabColors.Secondary
    ComponentType.LAMP -> Tokens.Colors.LampWarm
    ComponentType.RHEOSTAT -> LabColors.Primary
    ComponentType.AMMETER -> LabColors.Primary
    ComponentType.VOLTMETER -> LabColors.Secondary
    ComponentType.WIRE -> Tokens.Colors.Selected
    ComponentType.MOTOR -> LabColors.Primary
    ComponentType.LED -> Tokens.Colors.LampWarm
    ComponentType.BELL -> LabColors.Secondary
    ComponentType.SPDT_SWITCH -> LabColors.Primary
    ComponentType.BATTERY_PACK -> LabColors.Secondary
    ComponentType.RESISTANCE_BOX -> LabColors.Primary
}

private fun labelPrefix(type: ComponentType): String = when (type) {
    ComponentType.POWER_SOURCE -> "电源"
    ComponentType.SWITCH -> "S"
    ComponentType.RESISTOR -> "R"
    ComponentType.LAMP -> "L"
    ComponentType.RHEOSTAT -> "RP"
    ComponentType.AMMETER -> "A"
    ComponentType.VOLTMETER -> "V"
    ComponentType.WIRE -> "W"
    ComponentType.MOTOR -> "M"
    ComponentType.LED -> "LED"
    ComponentType.BELL -> "铃"
    ComponentType.SPDT_SWITCH -> "S"
    ComponentType.BATTERY_PACK -> "电池组"
    ComponentType.RESISTANCE_BOX -> "R箱"
}

private fun nextLabel(state: EditorState, type: ComponentType): String {
    val prefix = labelPrefix(type)
    val existing = state.components.map { it.label }.toSet()
    if (prefix !in existing && type.isSource) return prefix
    var n = 1
    while ("$prefix$n" in existing) n++
    return "$prefix$n"
}

private fun nextId(existing: List<String>, prefix: String): String {
    val set = existing.toSet()
    var n = 1
    while ("$prefix$n" in set) n++
    return "$prefix$n"
}

private fun roundStep(v: Float, step: Double): Double {
    if (!v.isFinite() || step <= 0.0) return 0.0
    return kotlin.math.round(v.toDouble() / step) * step
}

/** 参数数值固定两位小数（6.00 / 0.01），精细调节时看得清变化。 */
private fun fmt2(v: Double): String {
    if (!v.isFinite()) return "—"
    return String.format(Locale.US, "%.2f", v)
}

private fun fmt(v: Double): String {
    if (!v.isFinite()) return "—"
    return String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

/** 示例：电源—开关—电流表—灯泡—滑动变阻器串联，电压表测变阻器两端电压。 */
private fun defaultDemo(): EditorState {
    val components = listOf(
        PlacedComponent("c1", ComponentType.POWER_SOURCE, 0.15f, 0.5f, label = "电源", voltage = 6.0),
        PlacedComponent("c2", ComponentType.SWITCH, 0.375f, 0.175f, label = "S1", closed = true),
        PlacedComponent("c3", ComponentType.AMMETER, 0.625f, 0.175f, label = "A1"),
        PlacedComponent(
            "c4", ComponentType.LAMP, 0.85f, 0.5f, label = "L1",
            resistance = 12.0, ratedVoltage = 6.0, ratedPower = 3.0
        ),
        PlacedComponent(
            "c5", ComponentType.RHEOSTAT, 0.5f, 0.85f, label = "RP1",
            sliderPosition = 0.5, maxResistance = 20.0
        ),
        PlacedComponent("c6", ComponentType.VOLTMETER, 0.5f, 0.575f, label = "V1")
    )
    val wires = listOf(
        WireLink("w1", "c1", true, "c2", true),
        WireLink("w2", "c2", false, "c3", true),
        WireLink("w3", "c3", false, "c4", true),
        WireLink("w4", "c4", false, "c5", false),
        WireLink("w5", "c5", true, "c1", false),
        WireLink("w6", "c6", true, "c5", true),
        WireLink("w7", "c6", false, "c5", false)
    )
    return EditorState(components, wires)
}
