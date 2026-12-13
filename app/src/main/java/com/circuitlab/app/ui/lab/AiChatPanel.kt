package com.circuitlab.app.ui.lab

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.circuitlab.app.ui.glass.liquidPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.app.ai.AIConfig
import com.circuitlab.app.ai.AIConfigStore
import com.circuitlab.app.ai.AIError
import com.circuitlab.app.ai.AIRequest
import com.circuitlab.app.ai.AiTextCleaner
import com.circuitlab.app.ai.AIService
import com.circuitlab.app.ai.validateBaseUrl
import com.circuitlab.app.common.CrashLog
import com.circuitlab.app.domain.analysis.CircuitDiagnostics
import com.circuitlab.app.domain.analysis.DynamicAnalyzer
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.isSource
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.terminalSideName
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.perf.FrameRateManager
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
* 实验室 AI 对话（子任务 H）：顶栏五键胶囊内的 AI 星标是全实验室
* 唯一 AI 入口（LabScreen 的 GlassIconCapsule 段），点一次立即在
* 画布左下展开玻璃小对话窗，可就当前电路连续追问。
*
* V10 任务B 根因修复：此前 LabScreen 把 LabAiChatOverlay 误挂在
* 56dp 顶栏 Row 内（本应挂画布 Box），fillMaxSize 覆盖层被 Row
* 挤成顶栏右侧一条 56dp 高的窄缝——窗头星标与顶栏 AI 星标并排
* 出现（袁总看到的「两个星星」），窗体几乎不可见（点一次像没
* 反应），点到右边那个「星标」其实点的是窄缝里的窗体/遮罩；
* 窄缝里 Column+LazyColumn+输入框的极端约束还可能抛布局异常
* 闪退。现覆盖层改挂画布 Box、删窗头星标（只留一个入口），
* 开合/配置/摘要/滚动/发送全链路 runCatching 降级并记 CrashLog。
*
* - 每次发送都带发送时刻的电路摘要快照（元件/参数/连接/串并联结构/
* 引擎读数 U·I·P/故障与诊断），数值以本地引擎为准并在提示词中明示；
* 多轮上下文以对话记录文本形式随请求发出（现有 AIRequest 为单轮
* system+user 结构，不改 AI 层接口）。
* - AI 未启用/无 Key/模型或 Base URL 不完整时窗内明确提示并给「去 AI
* 设置」入口（回调不可达时给文字指引），绝不假装回答；同时可查看
* 本地读数摘要（明确标注非 AI 回答，离线可用）。
* - 会话保存在进程内单例：关闭对话窗、退出实验室再进入都不丢；
* 杀进程后清空（不落盘，避免把对话写进实验存档）。窗内可手动清空。
* - 展开/收起用与工具箱抽屉同级的弹簧（阻尼 0.72 微过冲、过帧门、
* 中途反向速度连续）；点画布空白（遮罩）/关闭键/系统返回收起；
* 输入区随键盘抬升；V13 键盘弹出时窗体占满键盘上方空间、
* 回答分段排版（AiTextCleaner.paragraphs）。
* 键盘跟随修复：此前窗挂画布 Box、画布下方隔着 64dp 底部操作栏，
* imePadding 只把窗抬到「画布底 - 键盘高」，与键盘顶之间恒差一个
* 操作栏高度（截图红圈空隙）；且 imeVisible 布尔一翻转窗体宽高
* 整档跳变，收键盘时等 insets 归零才跳回小窗。现改为按 ime insets
* 动画值连续计算：窗底 = max(静止间隙, ime - 画布下方高度)，键盘
* 升过操作栏后窗底始终贴键盘顶、随键盘逐帧升降；宽高按 ime 比例
* 平滑插值（labAiPanelGeometry），收键盘全程跟手回正、无跳变。
*/

/** 一条对话消息；[failed] 的用户消息带错误说明与重试入口。 */
internal data class LabAiChatMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    /** 本地读数摘要（非 AI 回答），UI 上明确标注。 */
    val local: Boolean = false,
    val failed: Boolean = false,
    val errorText: String? = null
)

/** 进程内会话：实验室页不保活，状态不能只放 remember（同自动保存的理由）。 */
private object LabAiChatSession {
    val messages = mutableStateListOf<LabAiChatMessage>()
    var draft by mutableStateOf("")
    var nextId = 1L
}

internal sealed interface LabAiConfigState {
    data object Checking: LabAiConfigState
    data class Ready(val providerName: String, val model: String): LabAiConfigState
    data class NotReady(val reason: String): LabAiConfigState
}

/** 配置就绪判定（纯逻辑）：与 AIService.validateForRequest 的口径一致。 */
internal fun labAiConfigState(config: AIConfig): LabAiConfigState = when {
    !config.enabled -> LabAiConfigState.NotReady("AI 尚未启用")
    config.apiKey.isBlank() -> LabAiConfigState.NotReady("尚未填写 API Key")
    config.model.isBlank() -> LabAiConfigState.NotReady("尚未填写模型名称")
    validateBaseUrl(config.baseUrl)!= null ->
    LabAiConfigState.NotReady("Base URL 不完整或不正确")
    else -> LabAiConfigState.Ready(config.provider.displayName, config.model.trim())
}

/** 对话窗几何（dp）：宽高、窗底距画布底间隙、键盘升起比例（已平滑）。 */
internal data class LabAiPanelGeometry(
    val widthDp: Float,
    val heightDp: Float,
    val bottomGapDp: Float,
    val imeFraction: Float
)

/**
 * 按 ime insets 动画值连续计算窗体几何（纯函数，可单测）。
 *
 * 坐标：画布底距窗口底 [belowCanvasDp]（底部操作栏 64dp，实测），
 * 键盘顶距窗口底 = [imeBottomDp]。窗底距画布底取
 * max(静止间隙 10, ime - belowCanvas)：键盘未升过操作栏时窗静止在
 * 画布左下；升过后窗底距窗口底恒等于 ime，即严丝合缝贴键盘顶，
 * 随键盘动画逐帧升降。宽高在小窗与「占满键盘上方」之间按
 * ime/260dp 平滑插值（smoothstep），不做布尔整档切换——打开不跳、
 * 收起全程跟手回正，ime 归零时恰好回到静止小窗。
 */
internal fun labAiPanelGeometry(
    imeBottomDp: Float,
    belowCanvasDp: Float,
    maxWidthDp: Float,
    maxHeightDp: Float
): LabAiPanelGeometry {
    val ime = imeBottomDp.coerceAtLeast(0f)
    val below = belowCanvasDp.coerceIn(0f, 240f)
    val raw = (ime / 260f).coerceIn(0f, 1f)
    val eased = raw * raw * (3f - 2f * raw)
    val bottomGap = maxOf(10f, ime - below)
    // 键盘上方可用高：画布顶留 10dp，窗底在 bottomGap 处
    val availHeight = (maxHeightDp - bottomGap - 10f).coerceAtLeast(0f)
    val restHeight = minOf((maxHeightDp - 20f).coerceAtLeast(0f) * 0.86f, 520f)
    val height = minOf(
        restHeight + (availHeight - restHeight) * eased,
        availHeight
    ).coerceAtLeast(0f)
    val restWidth = minOf(maxWidthDp, 380f)
    val width = (restWidth + (maxWidthDp - restWidth) * eased).coerceAtLeast(0f)
    return LabAiPanelGeometry(width, height, bottomGap, eased)
}

/** 学生明确要求展开讲时才放宽输出上限，其余一律短答。 */
internal fun labAiWantsDetail(question: String): Boolean =
    listOf("详细", "展开", "细讲", "一步一步", "分步讲").any { question.contains(it) }

/**
* 对话窗覆盖层：挂在画布 Box 内（fillMaxSize），遮罩点击收起，
* 窗体锚定画布左下、位于底部操作栏之上。
*
* @param statusText 画布顶部状态胶囊文案（通电/短路等），随摘要发出
* @param onOpenAiSettings 去 AI 设置的导航回调；null 时窗内只给文字指引
*/
@Composable
fun LabAiChatOverlay(
    open: Boolean,
    onClose: () -> Unit,
    editor: EditorState,
    circuit: Circuit,
    solution: CircuitSolution,
    statusText: String,
    onOpenAiSettings: (() -> Unit)?,
    /** 执行 AI 指令（LabScreen 对最新电路执行并入历史栈）；null 时只回答不操作。 */
    onExecuteAiCommands: ((List<AiCircuitCommand>) -> AiCommandExecution)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val messages = LabAiChatSession.messages
    var sending by remember { mutableStateOf(false)}
    var sendJob by remember { mutableStateOf<Job?>(null)}
    var configState by remember { mutableStateOf<LabAiConfigState>(LabAiConfigState.Checking)}

    // ---- 语音输入（V15，V17 修忙碌卡死）：系统语音识别，中文，转文字 ----
    // V17 根因：旧实现复用同一个 SpeechRecognizer，识别结束/出错后实例
    // 仍占着识别服务，再点麦克风 startListening 直接报 ERROR_RECOGNIZER_BUSY
    // 且永远不恢复。改法：每次开始都销毁旧实例、新建实例；出错/出结果后
    // 立即销毁并清空引用；忙碌错误自动换新实例重试一次；代次号丢弃旧回调。
    var listening by remember { mutableStateOf(false) }
    var voiceHint by remember { mutableStateOf<String?>(null) }
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var voiceBaseDraft by remember { mutableStateOf("") }
    var voiceGeneration by remember { mutableStateOf(0) }

    fun destroyRecognizer() {
        val old = speechRecognizer
        speechRecognizer = null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
    }

    fun stopListening(cancel: Boolean = false) {
        if (cancel) {
            // 取消才作废回调；正常停止要等最终结果回填输入框
            voiceGeneration++
            destroyRecognizer()
        } else {
            // 正常停止：等最终结果回调，回调里再销毁；先复位按钮状态
            runCatching { speechRecognizer?.stopListening() }
                .onFailure {
                    CrashLog.record(context, "LabAiChat.voice.stop", it)
                    destroyRecognizer()
                }
        }
        listening = false
    }

    fun startListening(retryBusy: Boolean = true) {
        if (listening) {
            stopListening()
            return
        }
        val available = runCatching {
            SpeechRecognizer.isRecognitionAvailable(context)
        }.getOrDefault(false)
        if (!available) {
            voiceHint = "这台手机没有可用的语音识别服务，请打字输入。"
            return
        }
        voiceHint = null
        voiceBaseDraft = LabAiChatSession.draft
        // 每次开始都换全新实例，旧实例的忙碌状态不带进来
        destroyRecognizer()
        val generation = ++voiceGeneration
        val recognizer = runCatching {
            SpeechRecognizer.createSpeechRecognizer(context).also { rec ->
                rec.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (generation == voiceGeneration) listening = true
                    }
                    override fun onBeginningOfSpeech() {
                        if (generation == voiceGeneration) listening = true
                    }
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        // 只表示说完了、还在出结果；不提前复位按钮，
                        // 免得用户再点时撞上仍在处理的识别器报忙碌
                    }
                    override fun onError(error: Int) {
                        if (generation != voiceGeneration) return
                        listening = false
                        destroyRecognizer()
                        if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY &&
                            retryBusy
                        ) {
                            // 识别服务被上一轮占用：稍等后换新实例自动重试一次
                            voiceHint = "语音识别正忙，正在重试…"
                            scope.launch {
                                kotlinx.coroutines.delay(400)
                                if (open && !listening) {
                                    startListening(retryBusy = false)
                                }
                            }
                        } else {
                            voiceHint = voiceErrorText(error)
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        if (generation != voiceGeneration) return
                        listening = false
                        destroyRecognizer()
                        val spoken = pickBestRecognition(
                            results?.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION
                            ),
                            results?.getFloatArray(
                                SpeechRecognizer.CONFIDENCE_SCORES
                            )
                        )
                        if (spoken.isNotBlank()) {
                            LabAiChatSession.draft =
                                appendVoiceText(voiceBaseDraft, spoken)
                            voiceHint = null
                        } else {
                            voiceHint = "没听清，再点麦克风说一次。"
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        if (generation != voiceGeneration) return
                        val spoken = partialResults
                            ?.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION
                            )?.firstOrNull().orEmpty()
                        if (spoken.isNotBlank()) {
                            LabAiChatSession.draft =
                                appendVoiceText(voiceBaseDraft, spoken)
                        }
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }
        }.onFailure { CrashLog.record(context, "LabAiChat.voice.create", it) }
            .getOrNull()
        if (recognizer == null) {
            listening = false
            voiceHint = "语音识别启动失败，再点麦克风重试。"
            return
        }
        speechRecognizer = recognizer
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN")
            // 实时显示正在说的文字：partial 结果逐字填入输入框
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            // 优先离线识别（更快、不依赖网络）；无离线包时系统自动走在线
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            // 静音超时调优：说完约 1 秒就出最终结果，不拖沓等待
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                1000L
            )
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                600L
            )
            if (Build.VERSION.SDK_INT >= 33) {
                // 电路术语热词提示，提高专业词识别准确率
                putStringArrayListExtra(
                    RecognizerIntent.EXTRA_BIASING_STRINGS,
                    arrayListOf(
                        "灯泡", "电阻", "滑动变阻器", "串联", "并联", "滑片",
                        "电流表", "电压表", "开关", "电源", "电动机", "电铃",
                        "欧姆定律", "去掉", "拿掉", "闭合", "断开", "清空"
                    )
                )
                putExtra(
                    RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                    RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY
                )
            }
        }
        runCatching {
            recognizer.startListening(intent)
            listening = true
        }.onFailure {
            CrashLog.record(context, "LabAiChat.voice.start", it)
            listening = false
            destroyRecognizer()
            voiceHint = "语音识别启动失败，再点麦克风重试。"
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startListening()
        else voiceHint = "没有麦克风权限，不能语音输入；可在系统设置里允许后重试。"
    }

    fun onMicClick() {
        if (listening) {
            stopListening()
            return
        }
        val granted = runCatching {
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (granted) startListening()
        else runCatching {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }.onFailure {
            CrashLog.record(context, "LabAiChat.voice.permission", it)
            voiceHint = "麦克风权限申请失败，请打字输入。"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            voiceGeneration++
            destroyRecognizer()
        }
    }
    LaunchedEffect(open) {
        if (!open && listening) stopListening(cancel = true)
    }

    // 弹性开合：与工具箱抽屉同参数弹簧；收起动画期间保持挂载，
    // 中途反向打开 Animatable 继承当前值与速度，不跳变。
    val progress = remember { Animatable(0f)}
    var mounted by remember { mutableStateOf(false)}
    LaunchedEffect(open) {
        if (open) mounted = true
        runCatching {
            FrameRateManager.gated {
                progress.animateTo(
                    if (open) 1f else 0f,
                    spring(dampingRatio = 0.72f, stiffness = 340f)
                )
            }
        }.onFailure { e ->
            if (e is CancellationException) throw e
            // 动画异常直接落定目标状态，窗照样打开/关闭，不闪退
            CrashLog.record(context, "LabAiChatOverlay.animate", e)
            runCatching { progress.snapTo(if (open) 1f else 0f) }
        }
        if (!open) mounted = false
    }
    BackHandler(enabled = open) { runCatching { onClose() } }
    LaunchedEffect(open) {
        if (!open) focusManager.clearFocus()
    }

    // 打开时刷新配置状态（从 AI 设置页回来再打开能立刻反映新配置）
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        configState = LabAiConfigState.Checking
        val config = runCatching { AIConfigStore(context).loadAsync() }
            .onFailure { CrashLog.record(context, "LabAiChatOverlay.loadConfig", it) }
            .getOrDefault(AIConfig())
        // 无配置/未启用只进 NotReady 窗内提示，绝不崩
        configState = runCatching { labAiConfigState(config) }
            .getOrDefault(LabAiConfigState.NotReady("AI 配置读取失败"))
    }

    fun markFailed(id: Long, error: String) {
        val index = messages.indexOfFirst { it.id == id}
        if (index >= 0) {
            messages[index] = messages[index].copy(failed = true, errorText = error)
        }
    }

    /**
    * 发送（或重试）一条用户消息：先复检配置，再带当前电路摘要快照 +
    * 此前对话记录调用已配置的 AIService。失败只标记该条消息可重试，
    * 不编造回答；停止/取消同样标记为可重试。
    */
    fun dispatch(userMsgId: Long, question: String) {
        if (sending) return
        sending = true
        // 快照发送时刻的电路，后续编辑不影响本次请求
        val editorSnap = editor
        val circuitSnap = circuit
        val solutionSnap = solution
        val statusSnap = statusText
        val history = messages
        .filter { it.id != userMsgId && !it.failed && !it.local }
        .takeLast(8)
        .map { it.fromUser to it.text}
        sendJob = scope.launch {
            try {
                val config = runCatching { AIConfigStore(context).loadAsync() }
                    .onFailure { CrashLog.record(context, "LabAiChat.dispatch.loadConfig", it) }
                    .getOrDefault(AIConfig())
                val state = labAiConfigState(config)
                configState = state
                if (state is LabAiConfigState.NotReady) {
                    markFailed(userMsgId, "${state.reason}，请先完成 AI 配置后重试。")
                    return@launch
                }
                val summary = runCatching {
                    withContext(Dispatchers.Default) {
                        buildCircuitSummary(editorSnap, circuitSnap, solutionSnap, statusSnap)
                    }
                }.onFailure { CrashLog.record(context, "LabAiChat.dispatch.summary", it) }
                    .getOrDefault("电路摘要暂不可用，请结合学生问题回答。")
                // 回答简洁：默认短答封顶 300 token（提示词限 2~4 短句），
                // 学生明确说详细讲/展开讲时才放宽，避免长篇大论
                val detailed = labAiWantsDetail(question)
                // 操作指令的 JSON 需要输出空间，封顶放宽到 700
                val wantsOp = labAiWantsOperation(question)
                val result = AIService.chat(
                    AIRequest(
                        systemPrompt = LAB_AI_SYSTEM_PROMPT,
                        userPrompt = buildLabAiUserPrompt(summary, history, question),
                        jsonMode = false,
                        maxTokensCap = if (detailed || wantsOp) 700 else 300,
                        timeoutSecOverride = 60L
                    )
                )
                result.fold(
                    onSuccess = { response ->
                        // 先分离结构化指令块（不显示 JSON），回答部分
                        // 再做 LaTeX/Markdown 清洗 + 限长入库
                        val parsed = parseAiCommands(response.text)
                        val answer = AiTextCleaner.cleanAndLimit(
                            parsed.answer, if (detailed) 1200 else 400
                        )
                        val parts = mutableListOf<String>()
                        if (answer.isNotBlank()) parts += answer
                        when {
                            parsed.parseError != null -> parts += parsed.parseError
                            parsed.commands.isEmpty() &&
                                labAiExplicitOperationIntent(question) -> {
                                // V17 本地兜底：学生明确要改电路、AI 却没给
                                // 指令块（只解释后果）。简单指令本地解析执行；
                                // 解析不了明确提示没改、换个说法重试，不假装已改。
                                val fallback = localFallbackCommands(
                                    question, editorSnap
                                )
                                val executor = onExecuteAiCommands
                                if (fallback.isNotEmpty() && executor != null) {
                                    val execution = runCatching {
                                        executor(fallback)
                                    }.onFailure {
                                        CrashLog.record(
                                            context,
                                            "LabAiChat.fallbackCommands", it
                                        )
                                    }.getOrNull()
                                    if (execution == null) {
                                        parts += "操作执行失败，电路未改动。"
                                    } else {
                                        parts += aiExecutionSummary(execution)
                                    }
                                } else {
                                    parts += "你像是想改电路，但这次没有真正执行，" +
                                        "电路未改动。请换个说法再试，如「去掉灯泡」。"
                                }
                            }
                            parsed.commands.isNotEmpty() -> {
                                val executor = onExecuteAiCommands
                                if (executor == null) {
                                    parts += "当前页面不支持 AI 操作电路，未执行。"
                                } else {
                                    // V16：删除/清空也直接执行，不再二次确认
                                    val execution = runCatching {
                                        executor(parsed.commands)
                                    }.onFailure {
                                        CrashLog.record(
                                            context, "LabAiChat.executeCommands", it
                                        )
                                    }.getOrNull()
                                    if (execution == null) {
                                        parts += "操作执行失败，电路未改动。"
                                    } else {
                                        parts += aiExecutionSummary(execution)
                                    }
                                }
                            }
                        }
                        val text = parts.joinToString("\n\n").trim()
                        if (text.isBlank()) {
                            markFailed(userMsgId, "AI 无响应，请重试。")
                        } else {
                            messages += LabAiChatMessage(
                                id = LabAiChatSession.nextId++,
                                fromUser = false,
                                text = text
                            )
                        }
                    },
                    onFailure = { e ->
                        val raw = (e as? AIError)?.message
                        ?: "发送失败，请检查网络后重试。"
                        // AI 层文案尾缀「或手动搭建电路」是识别场景的话术，
                        // 对话窗里去掉，避免答非所问。
                        markFailed(
                            userMsgId,
                            raw.removeSuffix("，或手动搭建电路")
                            .removeSuffix("或手动搭建电路")
                        )
                    }
                )
            } catch (e: CancellationException) {
                markFailed(userMsgId, "已停止发送，可重试。")
                throw e
            } catch (e: Exception) {
                markFailed(userMsgId, "发送失败，请检查网络后重试。")
            } finally {
                sending = false
                sendJob = null
            }
        }
    }

    fun sendDraft() {
        val question = LabAiChatSession.draft.trim().take(1000)
        if (question.isEmpty() || sending) return
        if (configState!is LabAiConfigState.Ready) return
        LabAiChatSession.draft = ""
        val msg = LabAiChatMessage(
            id = LabAiChatSession.nextId++, fromUser = true, text = question
        )
        messages += msg
        dispatch(msg.id, question)
    }

    fun retry(msg: LabAiChatMessage) {
        if (sending) return
        val index = messages.indexOfFirst { it.id == msg.id}
        if (index >= 0) {
            messages[index] = msg.copy(failed = false, errorText = null)
        }
        dispatch(msg.id, msg.text)
    }

    fun showLocalSummary() {
        if (sending) return
        val editorSnap = editor
        val circuitSnap = circuit
        val solutionSnap = solution
        val statusSnap = statusText
        scope.launch {
            val summary = runCatching {
                withContext(Dispatchers.Default) {
                    buildCircuitSummary(editorSnap, circuitSnap, solutionSnap, statusSnap)
                }
            }.onFailure { CrashLog.record(context, "LabAiChat.localSummary", it) }
                .getOrDefault("本地读数摘要暂不可用，请先检查接线后重试。")
            messages += LabAiChatMessage(
                id = LabAiChatSession.nextId++,
                fromUser = false,
                text = summary,
                local = true
            )
        }
    }

    val accentInt by AppSettings.accentColors.collectAsState()
    val accent = Color(accentInt)
    // 画布底距窗口底的高度（底部操作栏 64dp，含可能的导航栏差异）：
    // 静止时实测，键盘动画期间不更新（窗口不缩放时恒定），
    // 初值 64dp 与 LabScreen 底部操作栏占高一致。
    var belowCanvasDp by remember { mutableFloatStateOf(64f) }

    if (!mounted) return
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val imeBottomDp = with(density) { imeBottomPx.toDp().value }
    Box(
        modifier.fillMaxSize().onGloballyPositioned { coords ->
            // LocalWindowInfo.containerSize 在当前 Compose 版本不可用；
            // 沿父坐标链走到根布局取窗口内容高度，等价替代。
            var root = coords
            while (true) {
                root = root.parentLayoutCoordinates ?: break
            }
            val windowHeightPx = root.size.height
            if (imeBottomPx == 0 && windowHeightPx > 0) {
                val belowPx = windowHeightPx -
                    (coords.positionInWindow().y + coords.size.height)
                val belowDp = with(density) { belowPx.toDp().value }
                if (belowDp in 0f..240f &&
                    kotlin.math.abs(belowDp - belowCanvasDp) > 0.5f
                ) {
                    belowCanvasDp = belowDp
                }
            }
        }
    ) {
        // 遮罩：点画布空白处收起；轻压暗让窗体与电路分层
        Box(
            Modifier.fillMaxSize()
            .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f)}
            .background(Color.Black.copy(alpha = 0.22f))
            .clickable(
                interactionSource = remember { MutableInteractionSource()},
                indication = null,
                enabled = open
            ) { onClose()}
        )
        // 键盘跟随：不用 imePadding（它只抬到画布底-键盘高，与键盘顶
        // 差一个底部操作栏高度），也不用 imeVisible 布尔整档切换宽高
        // （打开跳变、收起等归零才跳回）。窗底/宽高全部由 ime insets
        // 动画值连续插值（labAiPanelGeometry）：键盘升过操作栏后窗底
        // 贴键盘顶逐帧跟随，收键盘全程跟手回正到左下小窗。
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(horizontal = 10.dp)
        ) {
            val geo = labAiPanelGeometry(
                imeBottomDp = imeBottomDp,
                belowCanvasDp = belowCanvasDp,
                maxWidthDp = maxWidth.value,
                maxHeightDp = maxHeight.value
            )
            // 仅用于收起未配置长文案/触发滚到底，不驱动窗体尺寸
            val imeMostlyUp = geo.imeFraction > 0.5f
            val shape = RoundedCornerShape(Tokens.Radius.lg)
            Column(
                Modifier.align(Alignment.BottomStart)
                .padding(bottom = geo.bottomGapDp.dp)
                .size(width = geo.widthDp.dp, height = geo.heightDp.dp)
                .graphicsLayer {
                    val p = progress.value
                    alpha = p.coerceIn(0f, 1f)
                    // 自左下角弹性展开：缩放微过冲 + 上移入场
                    val scale = 0.82f + 0.18f * p
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - p) * 28.dp.toPx()
                    transformOrigin = TransformOrigin(0f, 1f)
                }
                .clip(shape)
                // 近不透明墨蓝玻璃（与抽屉同口径，画布文字不透出）
                .background(Tokens.Colors.Surface.copy(alpha = 0.97f))
                .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
                // 吞掉窗内点击，避免穿透到遮罩误关
                .clickable(
                    interactionSource = remember { MutableInteractionSource()},
                    indication = null
                ) {}
                // 键盘升起时窗底贴键盘顶，底部内边距同步收窄，
                // 输入行紧贴键盘上沿不留空隙
                .padding(
                    start = 14.dp, end = 14.dp, top = 10.dp,
                    bottom = (10f - 4f * geo.imeFraction).dp
                )
            ) {
                // ---- 标题行 ----
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 窗头不再放星标：AI 入口只保留顶栏那一个，
                    // 避免两个星星并排被误认成两个入口（V10）。
                    Column(Modifier.weight(1f)) {
                        Text(
                            "AI 问电路",
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            when (val s = configState) {
                                LabAiConfigState.Checking -> "正在读取 AI 配置…"
                                is LabAiConfigState.Ready -> "${s.providerName} · ${s.model}"
                                is LabAiConfigState.NotReady -> s.reason
                            },
                            style = Tokens.Type.caption,
                            color = LabColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (messages.isNotEmpty()) {
                        val clearPress = remember { MutableInteractionSource() }
                        Box(
                            Modifier.size(44.dp)
                            .liquidPress(clearPress, pressedScaleX = 1.16f, pressedScaleY = 1.14f)
                            .clip(CircleShape)
                            .background(Tokens.Colors.SurfaceVariant)
                            .clickable(interactionSource = clearPress, indication = null, enabled =!sending) {
                                messages.clear()
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.DeleteOutline,
                                contentDescription = "清空对话",
                                tint = LabColors.TextSecondary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    val closePress = remember { MutableInteractionSource() }
                    Box(
                        Modifier.size(44.dp)
                        .liquidPress(closePress, pressedScaleX = 1.16f, pressedScaleY = 1.14f)
                        .clip(CircleShape)
                        .background(Tokens.Colors.SurfaceVariant)
                        .clickable(interactionSource = closePress, indication = null) { onClose()},
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "关闭 AI 对话",
                            tint = LabColors.TextPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                // ---- 未配置提示：给入口/指引 + 本地摘要，不假装回答 ----
                val notReady = configState as? LabAiConfigState.NotReady
                if (notReady!= null) {
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(Tokens.Radius.md))
                        .background(Tokens.Colors.SurfaceVariant.copy(alpha = 0.85f))
                        .border(
                            1.dp, accent.copy(alpha = 0.35f),
                            RoundedCornerShape(Tokens.Radius.md)
                        )
                        .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!imeMostlyUp) Text(
                            "${notReady.reason}，暂时不能向 AI 提问。" +
                            "在「AI 设置」中启用并填写服务商（如 Gemini、" +
                            "DeepSeek、豆包）的 API Key 与模型后即可使用；" +
                            "电路计算与读数不受影响，仍可离线查看。",
                            style = Tokens.Type.bodySmall,
                            color = LabColors.TextPrimary
                        )
                        if (onOpenAiSettings == null) {
                            Text(
                                "入口：退出实验室后，点底部胶囊的「AI设置」。",
                                style = Tokens.Type.caption,
                                color = LabColors.TextSecondary
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (onOpenAiSettings!= null) {
                                LabAiChip("去 AI 设置", accent = accent, filled = true) {
                                    runCatching { onClose() }
                                    runCatching { onOpenAiSettings() }
                                        .onFailure {
                                            CrashLog.record(
                                                context, "LabAiChat.openAiSettings", it
                                            )
                                        }
                                }
                            }
                            LabAiChip("查看本地读数摘要", accent = accent) {
                                showLocalSummary()
                            }
                        }
                    }
                }

                // ---- 消息列表 ----
                val listState = rememberLazyListState()
                LaunchedEffect(messages.size, sending, open, imeMostlyUp) {
                    if (!open) return@LaunchedEffect
                    val count = messages.size + if (sending) 1 else 0
                    if (count > 0) {
                        runCatching { listState.animateScrollToItem(count - 1) }
                            .onFailure {
                                if (it is CancellationException) throw it
                                CrashLog.record(context, "LabAiChat.scroll", it)
                            }
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (messages.isEmpty()) {
                        item(key = "empty") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    if (editor.components.isEmpty()) {
                                        "画布上还没有元件。先放几个元件连成电路，" +
                                        "再来问我这个电路；也可以直接问初中电学问题。"
                                    } else {
                                        "可以问当前电路，也可以直接让我操作：" +
                                        "加元件、改参数、开关通断、移滑片、" +
                                        "连接或断开导线、换排版、撤销。" +
                                        "回答中的数值以本地计算为准。"
                                    },
                                    style = Tokens.Type.bodySmall,
                                    color = LabColors.TextSecondary
                                )
                                if (configState is LabAiConfigState.Ready) {
                                    listOf(
                                        "这个电路是串联还是并联？为什么？",
                                        "把电源电压改成 3V",
                                        "滑片移到最左端",
                                        "加一个 20Ω 电阻",
                                        "换成横排排版",
                                        "撤销上一步"
                                    ).forEach { suggestion ->
                                        LabAiChip(suggestion, accent = accent) {
                                            LabAiChatSession.draft = suggestion
                                            sendDraft()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    items(messages, key = { it.id}) { msg ->
                        LabAiMessageBubble(
                            msg = msg,
                            accent = accent,
                            retryEnabled =!sending,
                            onRetry = { retry(msg)}
                        )
                    }
                    if (sending) {
                        item(key = "sending") {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = accent,
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    "AI 正在结合当前电路思考…",
                                    style = Tokens.Type.caption,
                                    color = LabColors.TextSecondary
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    "停止",
                                    style = Tokens.Type.caption,
                                    color = LabColors.Danger,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clip(RoundedCornerShape(Tokens.Radius.pill))
                                    .clickable { sendJob?.cancel()}
                                    .padding(horizontal = 10.dp, vertical = 12.dp)
                                )
                            }
                        }
                    }
                }

                if (listening || voiceHint != null) {
                    Text(
                        if (listening) "正在听…说完再点麦克风停止"
                        else voiceHint.orEmpty(),
                        style = Tokens.Type.caption,
                        color = if (listening) accent else LabColors.Danger,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }

                // ---- 输入行 ----
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = LabAiChatSession.draft,
                        onValueChange = { LabAiChatSession.draft = it.take(1000)},
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        placeholder = {
                            Text(
                                if (configState is LabAiConfigState.Ready) {
                                    "问电路，或让我改电路…"
                                } else {
                                    "完成 AI 配置后可提问"
                                },
                                style = Tokens.Type.bodySmall,
                                color = LabColors.TextTertiary
                            )
                        },
                        textStyle = Tokens.Type.body,
                        shape = RoundedCornerShape(Tokens.Radius.md),
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { sendDraft()}),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = LabColors.TextPrimary,
                            unfocusedTextColor = LabColors.TextPrimary,
                            focusedContainerColor = Tokens.Colors.SurfaceVariant
                            .copy(alpha = 0.7f),
                            unfocusedContainerColor = Tokens.Colors.SurfaceVariant
                            .copy(alpha = 0.7f),
                            focusedBorderColor = accent.copy(alpha = 0.8f),
                            unfocusedBorderColor = Tokens.Colors.Outline,
                            cursorColor = accent
                        )
                    )
                    // 语音开关：点按开始说话转文字填入输入框，再点停止；
                    // 识别中麦克风呼吸脉动。无识别服务/无权限只提示不闪退。
                    val micTransition = rememberInfiniteTransition(
                        label = "micPulse"
                    )
                    val micPulseRaw = micTransition.animateFloat(
                        initialValue = 1f,
                        targetValue = 1.18f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(450),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "micPulseScale"
                    ).value
                    val micPulse = if (listening) micPulseRaw else 1f
                    Box(
                        Modifier.size(48.dp)
                        .graphicsLayer {
                            scaleX = micPulse
                            scaleY = micPulse
                        }
                        .clip(CircleShape)
                        .background(
                            if (listening) LabColors.Danger
                            else Tokens.Colors.SurfaceVariant.copy(alpha = 0.8f)
                        )
                        .border(
                            1.dp,
                            if (listening) LabColors.Danger
                            else Color.White.copy(alpha = 0.14f),
                            CircleShape
                        )
                        .clickable { onMicClick() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Mic,
                            contentDescription = if (listening) {
                                "停止语音输入"
                            } else "语音输入",
                            tint = if (listening) {
                                Color.White
                            } else LabColors.TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    val canSend = configState is LabAiConfigState.Ready &&
                    !sending && LabAiChatSession.draft.isNotBlank()
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                        .background(
                            if (canSend) accent
                            else Tokens.Colors.SurfaceVariant.copy(alpha = 0.8f)
                        )
                        .clickable(enabled = canSend) { sendDraft()},
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "发送",
                            tint = if (canSend) {
                                Tokens.Colors.Background
                            } else {
                                LabColors.TextTertiary
                            },
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LabAiChip(
    text: String,
    accent: Color,
    filled: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier.clip(shape)
        .background(
            if (filled) accent else Tokens.Colors.SurfaceVariant.copy(alpha = 0.9f)
        )
        .border(
            1.dp,
            if (filled) accent else Color.White.copy(alpha = 0.14f),
            shape
        )
        .clickable { runCatching { onClick()}}
        .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Text(
            text,
            style = Tokens.Type.caption,
            color = if (filled) Tokens.Colors.Background else LabColors.TextPrimary,
            fontWeight = if (filled) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun LabAiMessageBubble(
    msg: LabAiChatMessage,
    accent: Color,
    retryEnabled: Boolean,
    onRetry: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (msg.fromUser) Alignment.End else Alignment.Start
    ) {
        val shape = RoundedCornerShape(
            topStart = 16.dp, topEnd = 16.dp,
            bottomStart = if (msg.fromUser) 16.dp else 4.dp,
            bottomEnd = if (msg.fromUser) 4.dp else 16.dp
        )
        Column(
            Modifier.fillMaxWidth(0.92f)
            .clip(shape)
            .background(
                if (msg.fromUser) {
                    Tokens.Colors.SelectedContainer.copy(alpha = 0.95f)
                } else {
                    Tokens.Colors.SurfaceVariant.copy(alpha = 0.75f)
                }
            )
            .border(
                1.dp,
                if (msg.fromUser) accent.copy(alpha = 0.30f)
                else Color.White.copy(alpha = 0.08f),
                shape
            )
            .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (msg.local) {
                Text(
                    "本地计算摘要（非 AI 回答）",
                    style = Tokens.Type.caption,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            }
            SelectionContainer {
                // 分段排版（V13）：AI 回答拆段落/条目逐段显示，
                // 段间距 + 行距拉开，不再一连串；本地摘要逐行；
                // 用户消息原样。历史消息同样处理，不改存储原值。
                val paragraphs = remember(msg.id, msg.text) {
                    when {
                        msg.fromUser -> listOf(msg.text)
                        msg.local -> msg.text.lines()
                            .map { it.trim() }.filter { it.isNotEmpty() }
                        else -> AiTextCleaner.paragraphs(msg.text)
                            .ifEmpty { listOf(msg.text) }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    paragraphs.forEach { paragraph ->
                        Text(
                            paragraph,
                            style = Tokens.Type.body.copy(lineHeight = 22.sp),
                            color = LabColors.TextPrimary
                        )
                    }
                }
            }
        }
        if (msg.failed) {
            Row(
                Modifier.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    msg.errorText?: "发送失败。",
                    style = Tokens.Type.caption,
                    color = LabColors.Danger,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    "重试",
                    style = Tokens.Type.caption,
                    color = if (retryEnabled) accent else LabColors.TextTertiary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(Tokens.Radius.pill))
                    .clickable(enabled = retryEnabled) { onRetry()}
                    .padding(horizontal = 10.dp, vertical = 12.dp)
                )
            }
        }
    }
}

// ==================== 提示词与电路摘要（纯函数，可单测） ====================

internal const val LAB_AI_SYSTEM_PROMPT: String =
"你是电路实验室的 AI 助手，面向中国九年级学生，只回答与当前电路和初中电学" +
"（电流、电压、电阻、欧姆定律、串并联、电功与电功率、电热、滑动变阻器、" +
"电流表电压表的使用、电路故障）相关的问题；与电路无关的问题用一句话婉拒" +
"并引导回当前电路，不要展开。" +
"用户会给出发送时刻的电路摘要，其中元件、连接关系和电压/电流/功率读数" +
"均由本地电路引擎计算，是唯一可信数值：引用或推导数值时必须以这些读数为准，" +
"不得改动或编造，关键数值后注明「（本地计算）」；摘要没有给出的量不要假装" +
"知道，可说明需要先测什么或改什么再看读数。" +
"只用初中方法讲解（欧姆定律 I=U/R、串联分压、并联分流、P=UI 等），" +
"不用高中或微积分知识，不用幼稚化比喻。" +
"回答必须简洁：默认只说 2~4 句话，每句尽量短（不超过约 30 字），" +
"先给结论，再用一句话说理由；需要列条目时最多 3 条、每条一行短句。" +
"不要长篇大论、不要重复题面、不要把每个量都展开讲、不要客套话；" +
"排版必须分段：结论单独一段，理由或变化逐条换行列出（每条一行、" +
"以「1.」「2.」开头），段与段之间空一行，每段不超过 2 句话，" +
"绝不要把所有话连成一整段；" +
"只有学生明确说详细讲/展开讲时才分步展开。" +
"公式只写纯文本，如 I=U/R、R总=R1+R2、P=UI，下标直接写 R1、U2 或用 R₁、U₂；" +
"严禁 LaTeX（如 $...$、\\frac、\\times、_{}）和 Markdown" +
"（如 **加粗**、# 标题、表格），App 只按纯文本显示，写了就是乱码。" +
"电路存在短路、断路、电表接法错误等故障时先指出故障及改法。不要使用 emoji。" +
"你还能实际操作电路：学生要求改动电路时（加/删元件、改参数、开关通断、" +
"移滑片、连接/断开导线、清空、换排版、撤销），必须真正执行：先用一句话" +
"说明打算怎么做，然后在回复末尾附一个指令块，格式严格如下（指令块外不要再写话）。" +
"口语说法也是指令：「灯泡去了」「把灯泡拿掉」「删了那个电阻」「不要开关了」" +
"都表示删除对应元件，必须输出 remove_component 指令。" +
"严禁只解释改动后的后果、只讲道理而不附指令块——学生要的是动手改，不是听后果分析；" +
"只有假设或询问后果时（如「如果去掉灯泡会怎样」）才只解释、不执行。" +
"\n```circuit-commands\n{\"commands\":[{\"op\":\"set_param\",\"target\":\"R1\"," +
"\"param\":\"resistance\",\"value\":20}]}\n```\n" +
"可用 op：add_component{type,label?,resistance/voltage等参数}、" +
"remove_component{target}、set_param{target,param,value}、" +
"set_switch{target,closed}、move_slider{target?,position为0~1或percent为0~100}、" +
"connect{from:\"R1.A\",to:\"L1.B\"}、disconnect{from,to}或disconnect{target}拆该元件全部导线、" +
"clear{}、layout{form:矩形回路/横排/竖排/紧凑/展开/原图位置}、undo{}、redo{}。" +
"type 用英文枚举：POWER_SOURCE/SWITCH/RESISTOR/LAMP/RHEOSTAT/AMMETER/" +
"VOLTMETER/MOTOR/LED/BELL/SPDT_SWITCH/BATTERY_PACK/RESISTANCE_BOX；" +
"param 用 resistance/voltage/maxResistance/ratedVoltage/ratedPower/" +
"batteryCells/ledForwardVoltage。target 必须用摘要里的标号（如 R1、电源），" +
"指令 JSON 里端子写标号.A（左端/上端）或标号.B（右端/下端），单刀双掷还有 .C（右下端），电源 .A 为正极 .B 为负极；" +
"但回答正文里严禁 A端/B端/C端 说法，一律说左端/右端（竖直说上端/下端，单刀双掷说公共端/右上端/右下端）。" +
"一次最多 20 条指令，按顺序执行，新加的元件可用其 label 在后续指令里接线；" +
"搭完整电路时把加元件和 connect 都写全。删除和清空照常发指令，App 直接执行、不再让学生确认。" +
"不要在回答里声称已经改好（执行结果由 App 确认），不要把指令 JSON 写进正文；" +
"只是提问、没有要求改动时不要附指令块。"

/** 语音常见误识纠正（电路术语），只改无歧义的同音错词。 */
internal fun correctCircuitTerms(spoken: String): String {
    var text = spoken
    listOf(
        "串连" to "串联", "并连" to "并联", "划片" to "滑片",
        "变阻气" to "变阻器", "电组" to "电阻", "灯炮" to "灯泡",
        "电压镖" to "电压表", "电流镖" to "电流表", "开光" to "开关"
    ).forEach { (wrong, right) -> text = text.replace(wrong, right) }
    return text
}

/** 多个识别候选里按置信度选最靠谱的一条；无置信度时取第一条。 */
internal fun pickBestRecognition(
    candidates: List<String>?,
    confidences: FloatArray?
): String {
    val list = candidates.orEmpty().filter { it.isNotBlank() }
    if (list.isEmpty()) return ""
    if (confidences == null || confidences.isEmpty()) return list.first()
    var best = 0
    for (i in list.indices) {
        val score = confidences.getOrElse(i) { -1f }
        val bestScore = confidences.getOrElse(best) { -1f }
        if (score > bestScore) best = i
    }
    return list[best]
}

/** 语音转文字拼到已有草稿后（已有内容不覆盖），含术语纠错。 */
internal fun appendVoiceText(base: String, spoken: String): String {
    val text = correctCircuitTerms(spoken.trim())
    if (text.isEmpty()) return base
    val prefix = base.trimEnd()
    return (if (prefix.isEmpty()) text else "$prefix $text").take(1000)
}

/** 语音识别错误码转学生能懂的话。 */
internal fun voiceErrorText(error: Int): String = when (error) {
    SpeechRecognizer.ERROR_NO_MATCH,
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "没听清，再点麦克风说一次。"
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
        "没有麦克风权限，不能语音输入；可在系统设置里允许后重试。"
    SpeechRecognizer.ERROR_NETWORK,
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
        "语音识别需要网络，现在连不上，请打字输入。"
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音识别正忙，再点麦克风重试。"
    SpeechRecognizer.ERROR_CLIENT -> "语音识别已停止。"
    else -> "语音识别失败，请打字输入。"
}

/** 执行结果简短确认：改了什么、拒绝了什么，一眼看清。 */
internal fun aiExecutionSummary(execution: AiCommandExecution): String {
    val lines = mutableListOf<String>()
    if (execution.applied.isNotEmpty()) {
        val undoable = execution.applied.any {
            it.startsWith("已删除") || it.startsWith("已清空")
        }
        lines += "已操作：" + execution.applied.joinToString("；") +
            if (undoable) "。（可撤销）" else "。"
    }
    execution.rejected.forEach { lines += "未执行：$it" }
    if (lines.isEmpty()) lines += "没有改动电路。"
    return lines.joinToString("\n")
}

internal fun buildLabAiUserPrompt(
    circuitSummary: String,
    history: List<Pair<Boolean, String>>,
    question: String
): String = buildString {
    append("\n")
    append(circuitSummary)
    if (history.isNotEmpty()) {
        append("\n\n\n")
        history.forEach { (fromUser, text) ->
            append(if (fromUser) "学生：" else "AI：")
            append(text.take(600))
            append('\n')
        }
    }
    append("\n\n")
    append(question.take(1000))
}

/**
* 当前电路摘要：状态、元件清单（类型/标号/参数）、导线连接、未连接端子、
* 串并联结构说明、引擎读数、故障与诊断。全部来自本地模型与引擎，
* 任何一环异常只降级该段文字，不抛错。长度封顶防提示词失控。
*/
internal fun buildCircuitSummary(
    editor: EditorState,
    circuit: Circuit,
    solution: CircuitSolution,
    statusText: String
): String {
    val sb = StringBuilder()
    sb.append("电路状态：").append(statusText.ifBlank { "未知"}).append('\n')
    if (editor.components.isEmpty()) {
        sb.append("画布上尚无元件。")
        return sb.toString()
    }
    sb.append("元件清单：\n")
    editor.components.forEach { c ->
        sb.append("- ").append(c.label.ifBlank { c.id})
        .append("（").append(labAiTypeName(c.type)).append("）")
        val param = labAiParamText(c)
        if (param.isNotEmpty()) sb.append("：").append(param)
        sb.append('\n')
    }
    val labelOf = editor.components.associate { it.id to it.label.ifBlank { it.id}}
    val compOf = editor.components.associateBy { it.id }
    fun sideOf(id: String, index: Int): String {
        val comp = compOf[id]
        return terminalSideName(
            index, comp?.vertical == true,
            comp?.type == ComponentType.SPDT_SWITCH
        )
    }
    if (editor.wires.isEmpty()) {
        sb.append("导线连接：无（元件之间尚未用导线连接）。\n")
    } else {
        sb.append("导线连接：")
        sb.append(
            editor.wires.joinToString("；") { w ->
                "${labelOf[w.fromComponent]?: w.fromComponent}" +
                "${sideOf(w.fromComponent, w.fromIndex)}—" +
                "${labelOf[w.toComponent]?: w.toComponent}" +
                sideOf(w.toComponent, w.toIndex)
            }
        )
        sb.append('\n')
    }
    val unconnected = runCatching { editor.unconnectedTerminals()}
    .getOrDefault(emptyList())
    if (unconnected.isNotEmpty()) {
        sb.append("未连接端子：")
        sb.append(
            unconnected.joinToString("、") { (id, index) ->
                "${labelOf[id]?: id}${sideOf(id, index)}"
            }
        )
        sb.append('\n')
    }
    val structure = runCatching { DynamicAnalyzer.analyzeStructure(circuit)}
    .getOrDefault(emptyList())
    if (structure.isNotEmpty()) {
        sb.append("连接结构（本地分析）：\n")
        structure.take(8).forEach { sb.append("- ").append(it).append('\n')}
    }
    when (solution.fault) {
        CircuitFault.NONE -> Unit
        CircuitFault.SHORT_CIRCUIT ->
        sb.append("故障：短路，电流急剧增大，应先断开开关并拆除造成短路的导线。\n")
        CircuitFault.OPEN_CIRCUIT ->
        sb.append("状态：电路还没连成闭合回路，各支路无电流。\n")
        CircuitFault.NO_POWER_SOURCE ->
        sb.append("状态：电路中还没有电源。\n")
        CircuitFault.UNSUPPORTED ->
        sb.append("故障：当前连接关系无法求解，请检查接线。\n")
    }
    if (solution.message.isNotBlank()) {
        sb.append("引擎提示：").append(solution.message).append('\n')
    }
    val issues = runCatching { CircuitDiagnostics.diagnose(circuit, solution)}
    .getOrDefault(emptyList())
    if (issues.isNotEmpty()) {
        sb.append("真故障（本地诊断）：\n")
        issues.take(6).forEach { issue ->
            sb.append("- ").append(issue.title).append("：")
            .append(issue.detail).append('\n')
        }
    }
    sb.append("引擎读数（本地计算，电压为元件两端电压绝对值）：\n")
    var anyReading = false
    editor.components.forEach { c ->
        val r = solution.results[c.id]?: return@forEach
        if (!r.voltage.isFinite() ||!r.current.isFinite() ||!r.power.isFinite()) {
            return@forEach
        }
        anyReading = true
        sb.append("- ").append(c.label.ifBlank { c.id})
        .append("：U=").append(labAiFmt(abs(r.voltage))).append("V，I=")
        .append(labAiFmt(abs(r.current))).append("A，P=")
        .append(labAiFmt(abs(r.power))).append("W")
        if (c.type.isSource) sb.append("（电源输出功率）")
        sb.append('\n')
    }
    if (!anyReading) sb.append("- 暂无读数（电路未求解出数值）。\n")
    val text = sb.toString().trim()
    return if (text.length > 4500) text.take(4500) + "\n（摘要过长，已截断）" else text
}

private fun labAiTypeName(type: ComponentType): String = when (type) {
    ComponentType.POWER_SOURCE -> "电源"
    ComponentType.SWITCH -> "开关"
    ComponentType.RESISTOR -> "定值电阻"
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

private fun labAiParamText(c: PlacedComponent): String = when (c.type) {
    ComponentType.POWER_SOURCE -> "电压 ${labAiFmt(c.voltage)}V"
    ComponentType.BATTERY_PACK ->
    "${c.batteryCells} 节干电池串联，电压 ${labAiFmt(c.batteryCells * 1.5)}V"
    ComponentType.SWITCH -> if (c.closed) "已闭合" else "已断开"
    ComponentType.SPDT_SWITCH ->
    "公共端当前接通${if (c.spdtPosition == 1) "右下" else "右上"}路"
    ComponentType.RESISTOR, ComponentType.RESISTANCE_BOX ->
    "电阻 ${labAiFmt(c.resistance)}Ω"
    ComponentType.LAMP ->
    "额定电压 ${labAiFmt(c.ratedVoltage)}V、额定功率 ${labAiFmt(c.ratedPower)}W，" +
    "电阻约 ${labAiFmt(c.resistance)}Ω"
    ComponentType.RHEOSTAT ->
    "最大阻值 ${labAiFmt(c.maxResistance)}Ω，滑片位置 " +
    "${labAiFmt(c.sliderPosition * 100)}%，接入电阻约 " +
    "${labAiFmt(c.maxResistance * c.sliderPosition)}Ω"
    ComponentType.MOTOR -> "等效电阻 ${labAiFmt(c.resistance)}Ω"
    ComponentType.BELL -> "等效电阻 ${labAiFmt(c.resistance)}Ω"
    ComponentType.LED ->
    "正向导通电压约 ${labAiFmt(c.ledForwardVoltage)}V，单向导通，" +
    "等效电阻 ${labAiFmt(c.resistance)}Ω"
    ComponentType.AMMETER -> "理想电流表，内阻近似为 0，应串联"
    ComponentType.VOLTMETER -> "理想电压表，内阻无穷大，应并联"
    ComponentType.WIRE -> "电阻近似为 0"
}

private fun labAiFmt(v: Double): String {
    if (!v.isFinite()) return "—"
    return String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
    .ifEmpty { "0"}
}
