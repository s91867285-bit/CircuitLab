package com.circuitlab.app.ui.analysis

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ai.AIService
import com.circuitlab.app.ai.AiTextCleaner
import com.circuitlab.app.ai.AiTutorImpl
import com.circuitlab.app.ai.TeachingStep
import com.circuitlab.app.ai.VisionSupport
import com.circuitlab.app.domain.engine.CachingCircuitEngine
import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.recognition.AiCircuitParser
import com.circuitlab.app.recognition.OcrEngine
import com.circuitlab.app.recognition.OrientationReason
import com.circuitlab.app.recognition.RecognitionMode
import com.circuitlab.app.recognition.RecognitionResult
import com.circuitlab.app.ui.circuit.CircuitCanvas
import com.circuitlab.app.ui.circuit.CircuitDiagnosticsOverlay
import com.circuitlab.app.ui.circuit.textbookLabel
import com.circuitlab.app.ui.perf.FrameRateManager
import com.circuitlab.app.ui.common.EmptyState
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.LabSwitch
import com.circuitlab.app.ui.common.PageTitle
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.common.rememberAccentColor
import com.circuitlab.app.ui.glass.components.GlassButton
import com.circuitlab.app.ui.glass.components.GlassCheckbox
import com.circuitlab.app.ui.glass.components.GlassChip
import com.circuitlab.app.ui.glass.components.GlassIconButton
import com.circuitlab.app.ui.glass.components.GlassTextInput
import com.circuitlab.app.ui.glass.components.GlassToast
import com.circuitlab.app.ui.glass.components.glassSurface
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.glass.engine.GlassSpringKind
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.circuitlab.app.ui.glass.components.glassSpring
import com.circuitlab.app.ui.glass.components.liquidClickable

/**
 * 题目分析页 V5：步骤条（导入→确认→电路→讲解）+ 空状态主次按钮 +
 * 内置离线例题（无 AI 可完整走完六步）+ Snackbar 提示 +
 * 六步折叠卡（点开哪步，电路图同步高亮哪步元件）。
 *
 * 流程：先选识别方式（识别题目 / 只识别电路图）-> 拍照/相册 -> 本地 OCR ->
 * （用户主动点击才）AI 视觉解析 -> 核对区直改数值/不确定确认 ->
 * 交互电路图（本地引擎）-> 分步讲解 -> 保存/收藏。
 * 例题数值与讲解全部来自本地引擎+本地模板，不发网络、不依赖 AI 配置。
 */
@Composable
fun AnalysisScreen(
    modifier: Modifier = Modifier,
    initialCircuit: Circuit? = null,
    initialProblemText: String = "",
    onEditCircuit: (Circuit) -> Unit = {},
    onSaveHistory: (String, String, Circuit?, List<TeachingStep>) -> Unit = { _, _, _, _ -> },
    onFavorite: (String, String, Circuit?, List<TeachingStep>) -> Unit = { _, _, _, _ -> },
    /** 首页「拍照分析/相册选图」直达请求：1=拍照 2=相册，nonce 变化即执行一次。 */
    autoLaunchKind: Int = 0,
    autoLaunchNonce: Int = 0,
    /** AI 未配置/模型不支持图片时直达 AI 设置页。 */
    onOpenAiSettings: () -> Unit = {},
    /**
     * 本页是否可见（一级页保活隐藏时 false）：隐藏时停交互画布
     * 粒子时钟——此前保活的分析页在其他标签/实验室下仍逐帧
     * 推进相位并重绘 alpha=0 的画布层，纯耗电抢帧。
     */
    visible: Boolean = true
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { CachingCircuitEngine(MnaCircuitEngine()) }
    val tutor = remember { AiTutorImpl() }

    // 识别方式：先选模式再选图；切换时清旧识别结果防串台，图片保留可重识别
    var recognitionMode by remember { mutableStateOf(RecognitionMode.PROBLEM) }
    val isProblemMode = recognitionMode != RecognitionMode.CIRCUIT_ONLY
    val isPhysicalMode = recognitionMode == RecognitionMode.PHYSICAL
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    // 图片方向说明（自动翻正/无法判断/手动旋转），显示在预览图下方
    var orientationNote by remember { mutableStateOf("") }
    var ocrText by remember { mutableStateOf("") }
    var problemText by remember { mutableStateOf(initialProblemText) }
    var recognition by remember { mutableStateOf<RecognitionResult?>(null) }
    var circuit by remember { mutableStateOf(initialCircuit) }
    var uncertainConfirmed by remember {
        mutableStateOf(initialCircuit?.uncertainComponents().isNullOrEmpty())
    }
    var steps by remember { mutableStateOf<List<TeachingStep>>(emptyList()) }
    var stepIndex by remember { mutableIntStateOf(0) }
    var expandedStep by remember { mutableIntStateOf(0) } // -1 全折叠
    var playing by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    // 电路问题面板点条目定位时整组高亮的元件（短路通路等），电路变化即清
    var diagnosticHighlightIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var status by remember { mutableStateOf("") }
    val accent = rememberAccentColor()
    var busy by remember { mutableStateOf(false) }
    // 本地 OCR/方向检测忙碌与 AI 识别忙碌分开：OCR 卡住（已加超时兜底）
    // 不再连带禁用 AI 识别按钮，用户随时能点且得到明确反馈。
    var ocrBusy by remember { mutableStateOf(false) }
    // AI 配置前置提示（未启用/无 Key/纯文本模型）：选图后即查，不等点了识别才报错
    var aiConfigHint by remember { mutableStateOf<String?>(null) }
    // AI 解析失败的常驻错误卡（Snackbar 3 秒消失，换模型引导必须留得住）
    var parseError by remember { mutableStateOf<String?>(null) }
    // 全分辨率拍照的目标 Uri（MediaStore），回调时取用
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    fun showSnack(text: String) {
        // 玻璃 Toast 升起提示（引擎组件层），状态行同步保留
        GlassToast.show(text)
        status = text
    }

    /** 切换识别方式：清旧 recognition/parseError（及由其得出的电路/讲解），保留图片可重新识别。 */
    fun switchMode(mode: RecognitionMode) {
        if (mode == recognitionMode) return
        if (busy || ocrBusy) { showSnack("正在识别中，识别完成后再切换方式。"); return }
        recognitionMode = mode
        if (recognition != null) {
            circuit = null
            selectedId = null
            uncertainConfirmed = true
        }
        recognition = null
        parseError = null
        steps = emptyList(); stepIndex = 0; playing = false
        status = if (bitmap != null) {
            when (mode) {
                RecognitionMode.PROBLEM ->
                    "已切换为「识别题目」，可直接点击下方按钮用当前图片重新识别。"
                RecognitionMode.PHYSICAL ->
                    "已切换为「识别实物图」，可直接点击下方按钮用当前图片重新识别实物连接。"
                RecognitionMode.CIRCUIT_ONLY ->
                    "已切换为「只识别电路图」，可直接点击下方按钮用当前图片重新识别，不需要题干。"
            }
        } else ""
    }

    /** 内置离线例题：串联分压，本地引擎求解 + 本地模板六步，无 AI 完整体验。 */
    fun loadOfflineExample() {
        if (busy) { showSnack("AI 正在识别中，请稍等。"); return }
        recognitionMode = RecognitionMode.PROBLEM // 示例题是完整题目
        parseError = null
        val example = offlineExampleCircuit()
        val exampleText = "如图所示，电源电压为 6V，R1=10Ω，R2=20Ω，两电阻串联，" +
            "电流表测电路电流，电压表测 R2 两端电压。求：(1) 电路中的电流；" +
            "(2) R2 两端的电压；(3) R1 消耗的电功率。"
        val solved = runCatching { engine.solve(example) }.getOrNull()
        circuit = example
        problemText = exampleText
        ocrText = ""
        bitmap = null
        orientationNote = ""
        recognition = null
        uncertainConfirmed = true
        selectedId = null
        playing = false
        stepIndex = 0
        steps = if (solved != null) {
            runCatching { tutor.localExplain(exampleText, example, solved) }
                .getOrDefault(emptyList())
        } else emptyList()
        showSnack(
            if (steps.isNotEmpty()) {
                "已打开示例题（无需联网）：点击下方六步卡片逐步查看，电路图将同步高亮。"
            } else "已打开示例题（无需联网），点击「生成六步讲解」查看。"
        )
    }

    /** 对已翻正图片跑本地 OCR 并更新状态文案（选图/手动旋转共用）。 */
    suspend fun ocrAndUpdateStatus(bmp: Bitmap) {
        val text = OcrEngine.recognize(bmp)
        ocrText = text
        // 只识别电路图时 OCR 仅作数值标签参考，不回填题干
        if (isProblemMode && problemText.isBlank()) problemText = text
        val lowResHint = if (maxOf(bmp.width, bmp.height) < 800) {
            "注意：图片分辨率较低（${bmp.width}×${bmp.height}），电路细节可能不清晰，建议从相册选择原图。"
        } else ""
        status = (when {
            isPhysicalMode ->
                "实物图已就绪。确认方向无误后点击「AI 识别实物连接」，才会将图片发送给 AI 服务，" +
                    "识别实物元件、接线柱、量程与导线连接；没标的数值会先给默认值，可在核对区修改。"
            !isProblemMode ->
                "图片已就绪。确认方向无误后点击「AI 识别电路图」，才会将图片发送给 AI 服务，" +
                    "识别元件、连接和数值；图上没标的数值会先给默认值，可在核对区修改。"
            text.isBlank() ->
                "未识别到题目文字，可手动输入题目；确认方向无误后点击「AI 识别题目与电路」，才会将图片发送给 AI 服务。"
            else ->
                "题目文字识别完成。确认方向无误后点击「AI 识别题目与电路」，才会将图片发送给 AI 服务，" +
                    "提取已知条件、所求并识别电路结构。"
        }) + lowResHint
    }

    fun onImageReady(bmp: Bitmap) {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            showSnack("图片无法打开，请重新拍摄或更换图片。")
            return
        }
        bitmap = bmp
        orientationNote = ""
        parseError = null
        recognition = null
        steps = emptyList(); stepIndex = 0; playing = false
        status = "正在本地判断图片方向并识别文字（OCR，图片不上传）…"
        scope.launch {
            ocrBusy = true
            try {
                // 内容方向检测：EXIF 正常但画面横置/倒置（截图、转发图）
                // 时四方向 OCR 评分自动翻正；无文字/把握不足不误转，
                // 提示用户用预览图下方旋转按钮手动翻正后再识别。
                val oriented = try {
                    OcrEngine.autoOrient(bmp)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    null
                }
                val upright = oriented?.bitmap ?: bmp
                if (upright !== bmp) bitmap = upright
                orientationNote = when (oriented?.reason) {
                    OrientationReason.ROTATED_BY_OCR ->
                        "图片原为横置/倒置，已自动翻正（旋转 ${oriented?.correctionDegrees ?: 0}°）。" +
                            "如方向仍不对，可用下方按钮手动旋转后再识别。"
                    OrientationReason.NO_TEXT ->
                        if (oriented?.looksSideways == true) {
                            "未识别到足够文字自动判断方向，图面线条看起来可能横置：" +
                                "请检查预览图，横置时用下方按钮旋转翻正后再识别。"
                        } else {
                            "未识别到足够文字自动判断方向：请检查预览图，" +
                                "横置/倒置时用下方按钮旋转翻正后再识别。"
                        }
                    OrientationReason.AMBIGUOUS ->
                        "图片方向把握不足，未自动旋转：请检查预览图，" +
                            "横置/倒置时用下方按钮旋转翻正后再识别。"
                    else -> "图片方向已确认。如仍横置，可用下方按钮手动旋转。"
                }
                ocrAndUpdateStatus(upright)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                status = if (isProblemMode) {
                    "题目文字识别失败，可手动输入题目。"
                } else {
                    "图上文字读取失败，不影响识别电路图，可直接点击「AI 识别电路图」。"
                }
            } finally {
                ocrBusy = false
            }
        }
    }

    /**
     * 手动旋转预览图 90°（自动翻正失败/误判时兜底）：旋转后旧识别
     * 结果与图片不再对应，一并清掉并重跑 OCR，用户确认方向后再点
     * AI 识别。原图不回收（可能正被 Compose 显示），由 GC 回收。
     */
    fun manualRotate(degreesClockwise: Int) {
        val bmp = bitmap ?: return
        if (busy || ocrBusy) { showSnack("正在识别中，请稍等。"); return }
        scope.launch {
            ocrBusy = true
            try {
                val rotated = withContext(Dispatchers.Default) {
                    OcrEngine.rotateBitmap(bmp, degreesClockwise)
                }
                if (rotated === bmp) {
                    showSnack("旋转失败，请重试。")
                    return@launch
                }
                bitmap = rotated
                orientationNote = "已手动旋转 ${((degreesClockwise % 360) + 360) % 360}°，" +
                    "请确认文字正向后再点击 AI 识别。"
                parseError = null
                recognition = null
                circuit = null
                selectedId = null
                uncertainConfirmed = true
                steps = emptyList(); stepIndex = 0; playing = false
                status = "正在本地重新识别文字（OCR，图片不上传）…"
                ocrAndUpdateStatus(rotated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                status = "旋转后文字识别失败，可直接点击 AI 识别按钮重试。"
            } finally {
                ocrBusy = false
            }
        }
    }

    // 旧版 TakePicturePreview 只回缩略图（常 <800px），电路细节全糊，是识别
    // 失败主因之一。改全分辨率：MediaStore 预建 Uri + TakePicture（API 29+
    // 无需存储权限），解码走 OcrEngine（采样+EXIF 摆正）；低版本/建 Uri 失败
    // 回退缩略图并由 onImageReady 提示分辨率低。
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (!success || uri == null) {
            if (uri != null) {
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
            status = "已取消拍摄。"
        } else {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val values = ContentValues().apply {
                                put(MediaStore.Images.Media.IS_PENDING, 0)
                            }
                            runCatching {
                                context.contentResolver.update(uri, values, null, null)
                            }
                        }
                        OcrEngine.decodeImageUri(context, uri)
                    }
                }.onSuccess { result ->
                    result.onSuccess { onImageReady(it) }
                        .onFailure { showSnack("图片无法打开，请重新拍摄或更换图片。") }
                }.onFailure {
                    if (it !is CancellationException) {
                        showSnack("拍摄的图片无法打开，请重拍或从相册选图。")
                    }
                }
            }
        }
    }

    val cameraPreviewLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        runCatching {
            if (bmp != null) onImageReady(bmp) else status = "已取消拍摄。"
        }.onFailure {
            showSnack("图片处理失败，请重拍。")
        }
    }

    fun launchCamera() {
        if (busy) { showSnack("AI 正在识别中，请稍等或等识别完成再拍照。"); return }
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val values = ContentValues().apply {
                    put(
                        MediaStore.Images.Media.DISPLAY_NAME,
                        "circuit_${System.currentTimeMillis()}.jpg"
                    )
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                context.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                )
            }.getOrNull()
        } else null
        runCatching {
            if (uri != null) {
                pendingCameraUri = uri
                cameraLauncher.launch(uri)
            } else {
                cameraPreviewLauncher.launch(null)
            }
        }.onFailure {
            pendingCameraUri = null
            if (uri != null) {
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
            showSnack(
"无法打开相机。请确认设备有可用相机，或从相册选图。"
            )
        }
    }

    val albumLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) {
            status = "已取消选图。"
        } else {
            scope.launch {
                runCatching {
                    // 采样+EXIF 摆正统一走 OcrEngine（旧页内解码无 EXIF，
                    // 竖拍图横着发给 OCR/AI 必识别失败）；错误已分类可直接展示。
                    withContext(Dispatchers.IO) { OcrEngine.decodeImageUri(context, uri) }
                }.onSuccess { result ->
                    result.onSuccess { onImageReady(it) }
                        .onFailure { showSnack("图片无法打开，请更换图片。") }
                }.onFailure {
                    if (it !is CancellationException)
                        showSnack("图片无法打开，请更换图片。")
                }
            }
        }
    }

    // 首页「拍照分析/相册选图」直达：切到本页后自动打开相机/相册，
    // 不再只是切页让用户再点一次（旧版点首页拍照像没反应）。
    LaunchedEffect(autoLaunchNonce) {
        if (autoLaunchNonce <= 0) return@LaunchedEffect
        delay(400) // 等切页过渡基本完成再拉起系统界面
        when (autoLaunchKind) {
            1 -> launchCamera()
            2 -> runCatching { albumLauncher.launch("image/*") }
                .onFailure { showSnack("无法打开相册，请重试。") }
        }
    }

    // 选图后前置检查 AI 配置：未启用/无 Key/模型不支持图片时立刻给出
    // 常驻提示卡（去 AI 设置 / 手动搭建），不等用户点了识别才发现。
    LaunchedEffect(bitmap) {
        if (bitmap == null) { aiConfigHint = null; return@LaunchedEffect }
        aiConfigHint = withContext(Dispatchers.Default) {
            val cfg = runCatching { AIService.config() }.getOrNull()
            when {
                cfg == null -> "AI 尚未配置完成：请先在「AI 设置」中配置支持图片输入的模型，或手动搭建电路。"
                !cfg.enabled -> "AI 未启用：请在「AI 设置」中开启并填写 Key，或手动搭建电路。"
                cfg.apiKey.isBlank() -> "AI 还没填写 Key：请在「AI 设置」中补全，或手动搭建电路。"
                cfg.model.isBlank() -> "AI 还没填写模型：请在「AI 设置」中补全，或手动搭建电路。"
                else -> VisionSupport.blockMessage(cfg.provider, cfg.model, cfg.baseUrl)
            }
        }
    }

    // 播放/上下步时展开卡跟随当前步；手动折叠不影响高亮步
    LaunchedEffect(stepIndex) { expandedStep = stepIndex }
    LaunchedEffect(playing, stepIndex, steps) {
        if (playing && steps.isNotEmpty()) {
            delay(3500)
            if (stepIndex < steps.lastIndex) stepIndex++ else playing = false
        }
    }

    val solution = remember(circuit) { circuit?.let { engine.solve(it) } }
    // 电路变化后旧的问题定位高亮失效，清掉避免误导
    LaunchedEffect(circuit) { diagnosticHighlightIds = emptySet() }
    val highlightIds = remember(steps, stepIndex, selectedId, diagnosticHighlightIds) {
        (steps.getOrNull(stepIndex)?.highlightComponentIds
            ?: listOfNotNull(selectedId)).toSet() + diagnosticHighlightIds
    }
    // 步骤条当前阶段：0 导入 / 1 确认 / 2 电路 / 3 讲解
    val stage = when {
        steps.isNotEmpty() -> 3
        circuit != null && uncertainConfirmed -> 2
        circuit != null || bitmap != null -> 1
        else -> 0
    }

    Box(modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = Tokens.Spacing.page, vertical = Tokens.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.card)
        ) {
            PageTitle(
                when {
                    isPhysicalMode -> "实物图分析"
                    isProblemMode -> "题目分析"
                    else -> "电路图分析"
                },
                when {
                    isPhysicalMode ->
                        "选识别方式 → 拍照/相册 → 识别实物、接线柱、量程与导线 → 核对 → 电路讲解"
                    isProblemMode ->
                        "选识别方式 → 拍照/相册 → 提取已知与所求、识别电路 → 核对 → 针对所求讲解"
                    else ->
                        "选识别方式 → 拍照/相册 → 识别元件、连接和数值 → 核对改值 → 电路讲解"
                }
            )
            StepBar(stage = stage)
            ModeSelector(
                mode = recognitionMode,
                enabled = true,
                onSelect = { switchMode(it) }
            )

            // 空状态主次按钮：主=拍照，次=相册，例题为离线入口
            if (bitmap == null && circuit == null) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            when {
                                isPhysicalMode -> "从实物连接图开始"
                                isProblemMode -> "从电路题开始"
                                else -> "从电路图开始"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            when {
                                isPhysicalMode ->
                                    "拍照或从相册选择实物连接图（如测小灯泡额定功率的实物接线），" +
                                        "识别电源、开关、滑动变阻器接线柱、电表量程与导线连接。"
                                isProblemMode ->
                                    "拍照或从相册选择带题干的电路题图片，先在本地识别题目文字，不上传；" +
                                        "也可使用示例题，无需联网完成六步讲解。"
                                else ->
                                    "拍照或从相册选择只有电路图的图片，不需要题干；" +
                                        "识别出的元件数值可在核对区直接修改。"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = LabColors.TextSecondary
                        )
                        GlassButton(
                            text = "拍照分析",
                            containerColor = accent,
                            contentColor = Tokens.Colors.Background,
                            onClick = { launchCamera() },
                            enabled = true,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            GlassButton(
                                text = "相册选图",
                                onClick = {
                                    if (busy) showSnack("AI 正在识别中，请稍等。")
                                    else runCatching { albumLauncher.launch("image/*") }
                                        .onFailure {
                                            showSnack(
                                                "无法打开相册，请重试。"
                                            )
                                        }
                                },
                                enabled = true,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            )
                            GlassButton(
                                text = "示例题（无需联网）",
                                onClick = { loadOfflineExample() },
                                enabled = true,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            )
                        }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassButton(
                        text = "拍照",
                        onClick = { launchCamera() },
                        enabled = true,
                        modifier = Modifier.weight(1f)
                    )
                    GlassButton(
                        text = "相册选图",
                        onClick = {
                            if (busy) showSnack("AI 正在识别中，请稍等。")
                            else runCatching { albumLauncher.launch("image/*") }
                                .onFailure {
                                    showSnack(
                                        "无法打开相册，请重试。"
                                    )
                                }
                        },
                        enabled = true,
                        modifier = Modifier.weight(1f)
                    )
                    GlassButton(
                        text = "示例题",
                        onClick = { loadOfflineExample() },
                        enabled = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            val bmp = bitmap
            if (bmp != null) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text(
                            when { isPhysicalMode -> "实物图图片"; isProblemMode -> "题目图片"; else -> "电路图图片" },
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.TextPrimary
                        )
                        Spacer(Modifier.height(8.dp))
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = when { isPhysicalMode -> "实物图图片"; isProblemMode -> "题目图片"; else -> "电路图图片" },
                            modifier = Modifier.fillMaxWidth().height(240.dp),
                            contentScale = ContentScale.Fit
                        )
                        // 识别前预览确认：方向说明 + 手动旋转 90° 兜底，
                        // 确认文字正向后再点下方 AI 识别按钮。
                        if (orientationNote.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                orientationNote,
                                style = MaterialTheme.typography.bodyMedium,
                                color = LabColors.TextSecondary
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            GlassButton(
                                text = "向左旋转90°",
                                onClick = { manualRotate(270) },
                                enabled = true,
                                modifier = Modifier.weight(1f)
                            )
                            GlassButton(
                                text = "向右旋转90°",
                                onClick = { manualRotate(90) },
                                enabled = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            } else if (circuit == null) {
                EmptyState(
                    when { isPhysicalMode -> "尚无实物图图片"; isProblemMode -> "尚无题目图片"; else -> "尚无电路图图片" },
                    if (isProblemMode) {
                        "先选识别方式，再拍照或从相册选择电路题图片；先在本地识别题目文字，不上传。"
                    } else {
                        "先选识别方式，再拍照或从相册选择电路图图片；不需要题干。"
                    }
                )
            }
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodyMedium, color = LabColors.Secondary)
            }
            // 只识别电路图时不展示 OCR 题干卡（OCR 仅辅助数值标签）
            if (isProblemMode && ocrText.isNotBlank()) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text("识别到的题目文字", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                        Spacer(Modifier.height(6.dp))
                        Text(ocrText, style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
                    }
                }
            }
            if (isProblemMode) {
                GlassTextInput(
                    label = "题目（可修正识别错误）",
                    value = problemText,
                    onValueChange = { problemText = it },
                    singleLine = false,
                    minLines = 2
                )
            }

            aiConfigHint?.let { hint ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "AI 还不能识别图片",
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.Danger,
                            fontWeight = FontWeight.Bold
                        )
                        Text(hint, style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            GlassButton(
                                text = "去 AI 设置",
                                containerColor = accent,
                                contentColor = Tokens.Colors.Background,
                                onClick = { onOpenAiSettings() },
                                modifier = Modifier.weight(1f)
                            )
                            GlassButton(
                                text = "手动搭建电路",
                                onClick = {
                                    onEditCircuit(circuit ?: Circuit(emptyList(), emptyList(), "gnd"))
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            GlassButton(
                text = when {
                    busy -> "AI 识别中…（请稍等）"
                    ocrBusy -> "AI 识别（本地读字中，可直接点）"
                    isPhysicalMode -> "AI 识别实物连接（图片将发送给 AI 服务）"
                    isProblemMode -> "AI 识别题目与电路（图片将发送给 AI 服务）"
                    else -> "AI 识别电路图（图片将发送给 AI 服务）"
                },
                containerColor = accent,
                contentColor = Tokens.Colors.Background,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    if (busy) { showSnack("AI 正在识别中，请稍等，不要重复点击。"); return@GlassButton }
                    val img = bitmap ?: run {
                        showSnack("还没选图片：先点上方「拍照分析」或「相册选图」，选好图再识别。")
                        return@GlassButton
                    }
                    val modeAtStart = recognitionMode
                    scope.launch {
                        busy = true
                        parseError = null
                        try {
                            status = when (modeAtStart) {
                                RecognitionMode.PROBLEM ->
                                    "正在将图片发送给 AI 服务，提取已知条件、所求并识别电路结构…"
                                RecognitionMode.PHYSICAL ->
                                    "正在将图片发送给 AI 服务，识别实物元件、接线柱、量程与导线连接…"
                                RecognitionMode.CIRCUIT_ONLY ->
                                    "正在将图片发送给 AI 服务，识别电路图中的元件、连接和数值…"
                            }
                            AiCircuitParser.parse(img, ocrText, modeAtStart)
                                .onSuccess { result ->
                                    recognition = result
                                    circuit = result.circuit
                                    // 只识别电路图不回填题干，避免与题目模式串台
                                    if (modeAtStart == RecognitionMode.PROBLEM &&
                                        result.problemText.isNotBlank()
                                    ) {
                                        problemText = result.problemText
                                    }
                                    uncertainConfirmed =
                                        result.circuit?.uncertainComponents().isNullOrEmpty()
                                    steps = emptyList(); stepIndex = 0; playing = false
                                    if (result.circuit == null) {
                                        parseError = if (result.parseFailed) {
                                            "AI 已返回，但未能识别电路结构（见下方说明）。" +
                                                "请更换清晰图片重试；也可能是当前模型不支持图像输入。或手动搭建电路。"
                                        } else {
                                            "未能识别电路结构（见下方说明），请手动搭建或更换清晰图片。"
                                        }
                                    }
                                    showSnack(
                                        when {
                                            result.circuit == null ->
                                                "未能识别电路结构（见下方说明），请手动搭建或更换清晰图片。"
                                            !uncertainConfirmed ->
                                                "电路识别完成，但部分元件识别不确定，请核对后再查看讲解。"
                                            else -> "电路识别完成，可查看电路图与分步讲解。"
                                        }
                                    )
                                }
                                .onFailure {
                                    // 失败已在解析层分类（未启用/无 Key/模型不支持图片/
                                    // 网络/HTTP+服务端摘要/解析失败），常驻展示不消失。
                                    val msg = it.message ?: "识别失败，请更换清晰图片重试，或手动搭建电路。"
                                    parseError = msg
                                    showSnack("识别失败，见下方说明。")
                                }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            parseError = e.message ?: "识别失败，请更换清晰图片重试，或手动搭建电路。"
                            showSnack("识别失败，见下方说明。")
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = true
            )

            parseError?.let { err ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text(
                            "识别失败",
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.Danger,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            err,
                            style = MaterialTheme.typography.bodyMedium,
                            color = LabColors.TextSecondary
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            GlassButton(
                                text = "手动搭建电路",
                                onClick = {
                                    onEditCircuit(
                                        circuit ?: Circuit(emptyList(), emptyList(), "gnd")
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                            GlassButton(
                                text = "去 AI 设置",
                                onClick = { onOpenAiSettings() },
                                modifier = Modifier.weight(1f)
                            )
                            GlassButton(
                                text = "确定",
                                onClick = { parseError = null },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            recognition?.let { r ->
                if (r.mode == RecognitionMode.PROBLEM &&
                    (r.knownConditions.isNotEmpty() || r.askedQuantities.isNotEmpty())
                ) {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column {
                            if (r.knownConditions.isNotEmpty()) {
                                Text("已知条件", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                                r.knownConditions.forEach {
                                    Text("· $it", color = LabColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            if (r.askedQuantities.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text("所求量", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                                r.askedQuantities.forEach {
                                    Text("· $it", color = LabColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                // 对照界面：翻正后原图与识别电路上下对照 + 逐项核对清单
                // （开关只数/开合、电阻标号/阻值、支路接法一目了然）
                val compareCircuit = circuit
                val compareBmp = bitmap
                if (compareCircuit != null && compareBmp != null &&
                    solution != null
                ) {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "对照原图核对",
                                style = MaterialTheme.typography.titleMedium,
                                color = LabColors.TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "上图为翻正后的原图，下图为识别出的电路。逐项核对：" +
                                    "开关有几只、每只闭合还是断开；电阻标号与阻值是否对号；" +
                                    "并联支路接法是否一致。标「请核对」的是识别不确定或暂按默认值填的。",
                                color = LabColors.TextSecondary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                "原图（翻正后）",
                                style = MaterialTheme.typography.labelMedium,
                                color = LabColors.TextTertiary,
                                fontWeight = FontWeight.Bold
                            )
                            Image(
                                bitmap = compareBmp.asImageBitmap(),
                                contentDescription = "翻正后的原图",
                                modifier = Modifier.fillMaxWidth().height(220.dp),
                                contentScale = ContentScale.Fit
                            )
                            Text(
                                "识别电路",
                                style = MaterialTheme.typography.labelMedium,
                                color = LabColors.TextTertiary,
                                fontWeight = FontWeight.Bold
                            )
                            CircuitCanvas(
                                circuit = compareCircuit,
                                solution = solution,
                                highlightedIds = emptySet(),
                                selectedId = selectedId,
                                onComponentClick = { id -> selectedId = id },
                                animationEnabled = false,
                                // 卡片高度随元件数适配 + 初始铺满，不挤中央
                                heightDp = analysisCanvasHeightDp(
                                    compareCircuit.components.size
                                ),
                                autoFitOnContentChange = true
                            )
                            Text(
                                "核对清单",
                                style = MaterialTheme.typography.labelMedium,
                                color = LabColors.TextTertiary,
                                fontWeight = FontWeight.Bold
                            )
                            checklistLines(compareCircuit).forEach { (line, needCheck) ->
                                Text(
                                    "· $line" + if (needCheck) "（请核对）" else "",
                                    color = if (needCheck) {
                                        LabColors.Danger
                                    } else LabColors.TextSecondary,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
                // 核对区：不确定项 + 可直接修改的数值（改完本页实时重算，不跳实验室）
                val verifyCircuit = circuit
                if (r.uncertainties.isNotEmpty() ||
                    (verifyCircuit != null &&
                        (!uncertainConfirmed ||
                            verifyCircuit.components.any { it.isValueEditable() }))
                ) {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (r.uncertainties.isNotEmpty()) {
                                    "核对识别结果（不确定项请核对，不作推测）"
                                } else {
                                    "核对识别结果"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = if (r.uncertainties.isNotEmpty()) {
                                    LabColors.Danger
                                } else LabColors.TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            r.uncertainties.forEach {
                                Text(
                                    "· $it",
                                    color = LabColors.TextSecondary,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            if (verifyCircuit != null) Text(
                                "对照原图检查下面的数值与开关开合状态，标有「请核对」的是识别不确定或图上未标、" +
                                    "先用默认值填的。直接改数字或拨动开关即可，下方电路图会马上重新计算；" +
                                    "改错了再改回来就行。",
                                color = LabColors.TextSecondary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (verifyCircuit != null) VerifyValueFields(
                                circuit = verifyCircuit,
                                keyPrefix = System.identityHashCode(r).toString(),
                                onCircuitChange = { fixed ->
                                    // 核对直改只更新本页电路并清旧讲解，不跳实验室
                                    circuit = fixed
                                    steps = emptyList(); stepIndex = 0; playing = false
                                }
                            )
                            if (!uncertainConfirmed && verifyCircuit != null) {
                                GlassButton(
                                    text = "已核对，无误",
                                    onClick = {
                                    circuit = circuit?.let { c ->
                                        c.copy(
                                            components = c.components.map {
                                                it.copy(confidence = 1.0)
                                            }
                                        )
                                    }
                                    uncertainConfirmed = true
                                    showSnack("核对完成，可生成讲解。")
                                }
                                )
                            }
                        }
                    }
                }
            }

            SectionTitle("交互电路图", "图中数值按实际连接本地计算；点击元件可查看和修改，讲解进度与图中高亮同步")
            val cur = circuit
            if (cur != null && solution != null) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        // 画布右上角电路问题警示（无问题不显示），点条目定位高亮
                        Box {
                            CircuitCanvas(
                                circuit = cur,
                                solution = solution,
                                highlightedIds = highlightIds,
                                selectedId = selectedId,
                                onComponentClick = { id -> selectedId = id },
                                animationRunning = visible,
                                heightDp = analysisCanvasHeightDp(cur.components.size),
                                autoFitOnContentChange = true
                            )
                            CircuitDiagnosticsOverlay(
                                circuit = cur,
                                solution = solution,
                                modifier = Modifier.align(Alignment.TopEnd)
                                    .padding(10.dp)
                            ) { issue ->
                                diagnosticHighlightIds = issue.componentIds.toSet()
                                issue.componentIds.firstOrNull()?.let { selectedId = it }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (!solution.isValid && solution.message.isNotBlank()) {
                            Text(
                                solution.message, color = LabColors.Danger,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        cur.components.forEach { c ->
                            val r = solution.results[c.id]
                            val mark = if (c.confidence < 0.8) {
                                "（识别不确定）"
                            } else ""
                            Text(
                                "${textbookLabel(c.label.ifBlank { c.id })} ${AiTutorImpl.typeName(c.type)}$mark" +
                                    if (r != null && c.type != ComponentType.WIRE) {
                                        "：电压 U=${AiTutorImpl.fmt(abs(r.voltage))}V，电流 I=${AiTutorImpl.fmt(abs(r.current))}A"
                                    } else "",
                                color = if (c.id == selectedId) {
                                    MaterialTheme.colorScheme.primary
                                } else LabColors.TextSecondary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassButton(
                        text = "手动编辑电路",
                        onClick = { onEditCircuit(cur) }
                    )
                }
                ComponentQuickEdit(
                    circuit = cur,
                    selectedId = selectedId,
                    onSelect = { selectedId = it },
                    onApply = { fixed ->
                        // 页内改参只更新本页并重算，不跳实验室（手动编辑按钮才跳）
                        circuit = fixed
                        steps = emptyList(); stepIndex = 0; playing = false
                        showSnack("电路已修改并重新计算，请重新生成讲解。")
                    }
                )
            } else {
                EmptyState(
                    "尚无电路",
                    "AI 识别、手动搭建或打开示例题后，这里将显示交互电路图。"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassButton(
                        text = "手动搭建电路",
                        onClick = {
                            onEditCircuit(Circuit(emptyList(), emptyList(), "gnd"))
                        },
                        modifier = Modifier.weight(1f)
                    )
                    GlassButton(
                        text = "打开示例题（无需联网）",
                        onClick = { loadOfflineExample() },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            SectionTitle(
                "分步讲解",
                if (isProblemMode) {
                    "针对题目所求讲解；数值以本地计算为准，AI 未启用时使用本地分步讲解"
                } else {
                    "讲解该电路的连接与各元件电压、电流；数值以本地计算为准"
                }
            )
            GlassButton(
                text = if (isProblemMode) "生成六步讲解" else "生成电路讲解",
                containerColor = accent,
                contentColor = Tokens.Colors.Background,
                onClick = {
                    if (busy) { showSnack("正在处理中，请稍等。"); return@GlassButton }
                    val c = circuit ?: run {
                        showSnack("还没有电路：先拍照识别、手动搭建或打开示例题。")
                        return@GlassButton
                    }
                    if (!uncertainConfirmed) {
                        showSnack("请先核对识别不确定的元件，再生成讲解。")
                        return@GlassButton
                    }
                    val s = solution ?: run {
                        showSnack("电路还不能计算，请检查连接后再试。")
                        return@GlassButton
                    }
                    scope.launch {
                        busy = true
                        try {
                            val aiOn = runCatching {
                                val cfg = AIService.config()
                                cfg.enabled && cfg.apiKey.isNotBlank()
                            }.getOrDefault(false)
                            // PROBLEM 针对所求；CIRCUIT_ONLY 不传空串/旧题干，给中性描述
                            val effectiveProblemText = when {
                                !isProblemMode ->
                                    "分析该电路中各元件的电压、电流和电功率，并说明连接方式。"
                                problemText.isBlank() ->
                                    "分析该电路中各元件的电压、电流和电功率，并说明连接方式。"
                                else -> {
                                    val asked = recognition?.askedQuantities.orEmpty()
                                        .filter { it.isNotBlank() && it !in problemText }
                                    if (asked.isEmpty()) problemText
                                    else problemText + "\n所求：" + asked.joinToString("；")
                                }
                            }
                            steps = tutor.explain(effectiveProblemText, c, s)
                            stepIndex = 0; playing = false
                            showSnack(
                                if (aiOn) "AI 讲解已生成（数值由本地计算）。"
                                else "本地分步讲解已生成（无需联网）。"
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            showSnack(
                                "讲解生成失败，请重试。"
                            )
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = true
            )
            if (circuit != null && !uncertainConfirmed) {
                Text(
                    "请先核对识别不确定的元件，再生成讲解，避免讲解错误。",
                    color = LabColors.Danger, style = MaterialTheme.typography.bodyMedium
                )
                GlassButton(
                    text = "已核对，无误",
                    onClick = {
                    circuit = circuit?.let { c ->
                        c.copy(components = c.components.map { it.copy(confidence = 1.0) })
                    }
                    uncertainConfirmed = true
                    showSnack("核对完成，可生成分步讲解。")
                }
                )
            }

            if (steps.isNotEmpty()) {
                // 六步折叠卡：展开哪步 = 当前步，电路图同步高亮该步元件
                steps.forEachIndexed { i, step ->
                    StepCard(
                        index = i,
                        total = steps.size,
                        step = step,
                        expanded = i == expandedStep,
                        current = i == stepIndex,
                        onToggle = {
                            playing = false
                            if (expandedStep == i) {
                                expandedStep = -1 // 折叠当前卡，高亮步不变
                            } else {
                                expandedStep = i
                                stepIndex = i // 展开即设为当前步，同步高亮
                            }
                        }
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassIconButton(
                        icon = Icons.Filled.SkipPrevious,
                        contentDescription = "上一步",
                        tint = LabColors.TextPrimary,
                        onClick = {
                            playing = false
                            stepIndex = (stepIndex - 1).coerceAtLeast(0)
                        }
                    )
                    GlassIconButton(
                        icon = if (playing) Icons.Filled.Pause
                        else Icons.Filled.PlayArrow,
                        contentDescription = if (playing) "暂停" else "播放",
                        tint = accent,
                        onClick = {
                            if (!playing && stepIndex >= steps.lastIndex) stepIndex = 0
                            playing = !playing
                        }
                    )
                    GlassIconButton(
                        icon = Icons.Filled.SkipNext,
                        contentDescription = "下一步",
                        tint = LabColors.TextPrimary,
                        onClick = {
                            playing = false
                            stepIndex = (stepIndex + 1).coerceAtMost(steps.lastIndex)
                        }
                    )
                    GlassIconButton(
                        icon = Icons.Filled.Replay,
                        contentDescription = "重新播放",
                        tint = LabColors.TextPrimary,
                        onClick = { stepIndex = 0; playing = true }
                    )
                }
            }

            val saveTitle = if (isProblemMode) titleOf(problemText) else "电路图分析"
            val saveText = if (isProblemMode) problemText else ""
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassButton(
                    modifier = Modifier.weight(1f),
                    text = "保存历史",
                    onClick = {
                        if (circuit == null && saveText.isBlank()) {
                            showSnack("还没有可保存的内容：先识别或搭建电路。")
                        } else {
                            onSaveHistory(saveTitle, saveText, circuit, steps)
                            showSnack("已保存到历史题目。")
                        }
                    },
                    enabled = true
                )
                GlassButton(
                    modifier = Modifier.weight(1f),
                    text = "收藏",
                    onClick = {
                        if (circuit == null && saveText.isBlank()) {
                            showSnack("还没有可收藏的内容：先识别或搭建电路。")
                        } else {
                            onFavorite(saveTitle, saveText, circuit, steps)
                            showSnack("已加入错题收藏。")
                        }
                    },
                    enabled = true
                )
            }
            Spacer(Modifier.height(24.dp))
        }

    }
}

// ==================== 步骤条 / 六步折叠卡 =================

/** 四阶段步骤条：导入 → 确认 → 电路 → 讲解（已完成打勾，当前高亮）。 */
@Composable
private fun StepBar(stage: Int) {
    val labels = listOf("选图", "核对", "电路", "讲解")
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        labels.forEachIndexed { i, label ->
            val done = i < stage
            val current = i == stage
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(30.dp).clip(CircleShape)
                        .background(
                            when {
                                done -> LabColors.Primary.copy(alpha = 0.25f)
                                current -> Tokens.Colors.Selected.copy(alpha = 0.25f)
                                else -> Color.White.copy(alpha = 0.06f)
                            }
                        )
                        .border(
                            1.5.dp,
                            when {
                                done -> LabColors.Primary
                                current -> Tokens.Colors.Selected
                                else -> Color.White.copy(alpha = 0.18f)
                            },
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (done) {
                        Icon(
                            Icons.Filled.Check, contentDescription = "已完成",
                            tint = LabColors.Primary, modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Text(
                            "${i + 1}",
                            color = if (current) Tokens.Colors.Selected else LabColors.TextTertiary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    label,
                    color = if (current || done) {
                        LabColors.TextPrimary
                    } else LabColors.TextTertiary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Normal
                )
            }
            if (i < labels.lastIndex) {
                Box(
                    Modifier.weight(1f).padding(horizontal = 6.dp)
                        .padding(bottom = 20.dp)
                        .height(2.dp)
                        .clip(RoundedCornerShape(Tokens.Radius.pill))
                        .background(
                            if (done) LabColors.Primary.copy(alpha = 0.7f)
                            else Color.White.copy(alpha = 0.14f)
                        )
                )
            }
        }
    }
}

/** 六步折叠卡：点标题展开并设为当前步（电路图同步高亮），当前卡青蓝描边。 */
@Composable
private fun StepCard(
    index: Int,
    total: Int,
    step: TeachingStep,
    expanded: Boolean,
    current: Boolean = expanded,
    onToggle: () -> Unit
) {
    val shape = RoundedCornerShape(Tokens.Radius.lg)
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .glassSurface(
                role = GlassRole.ACCORDION,
                cornerRadiusDp = 28f,
                tint = if (current) {
                    Tokens.Colors.Selected.copy(alpha = 0.35f)
                } else null
            )
            .border(
                if (current) 1.5.dp else 1.dp,
                if (current) Tokens.Colors.Selected.copy(alpha = 0.8f)
                else Color.White.copy(alpha = 0.10f),
                shape
            )
    ) {
        Row(
            Modifier.fillMaxWidth()
                .liquidClickable(GlassRole.ACCORDION) { onToggle() }
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier.size(28.dp).clip(CircleShape)
                    .background(
                        if (expanded) Tokens.Colors.Selected.copy(alpha = 0.25f)
                        else Color.White.copy(alpha = 0.07f)
                    )
                    .border(
                        1.dp,
                        if (expanded) Tokens.Colors.Selected
                        else Color.White.copy(alpha = 0.18f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "${index + 1}",
                    color = if (expanded) Tokens.Colors.Selected else LabColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    step.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = LabColors.TextPrimary,
                    fontWeight = if (expanded) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "第 ${index + 1} / $total 步" +
                        if (step.highlightComponentIds.isNotEmpty()) {
                            " · 图中高亮 ${step.highlightComponentIds.size} 个元件"
                        } else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = LabColors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // 箭头弹簧旋转（此前上下图标瞬时互换）
            val chevron = remember { Animatable(0f) }
            LaunchedEffect(expanded) {
                // 过帧门：此前全工程唯一裸 animateTo，低帧率档下
                // 折叠箭头仍按屏幕满帧跑，与其余动画不一致
                FrameRateManager.gated {
                    chevron.animateTo(
                        if (expanded) 180f else 0f,
                        glassSpring(GlassSpringKind.POP)
                    )
                }
            }
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = LabColors.TextSecondary,
                modifier = Modifier.graphicsLayer { rotationZ = chevron.value }
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(
                    glassSpring(GlassSpringKind.POP)
                ) + fadeIn(tween(200)),
            exit = shrinkVertically(
                    glassSpring(GlassSpringKind.SETTLE)
                ) + fadeOut(tween(160))
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp)
            ) {
                Text(
                    // 历史讲解同样清洗 LaTeX/Markdown 显示（V12）
                    AiTextCleaner.clean(step.content),
                    style = MaterialTheme.typography.bodyLarge,
                    color = LabColors.TextPrimary
                )
                step.formula?.let { formula ->
                    Spacer(Modifier.height(10.dp))
                    val formulaShape = RoundedCornerShape(Tokens.Radius.sm)
                    Box(
                        Modifier.clip(formulaShape)
                            .background(Tokens.Colors.CanvasBackground.copy(alpha = 0.9f))
                            .border(
                                1.dp, LabColors.Accent.copy(alpha = 0.45f),
                                formulaShape
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            AiTextCleaner.clean(formula),
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.Accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/**
 * 内置离线例题电路：电源 6V — 开关 — 电流表 — R1(10Ω) — R2(20Ω) 串联回路，
 * 电压表并联 R2。节点：gnd=电源负极，n1..n4 沿回路。
 * 预期（引擎验证）：I=6/(10+20)=0.2A，U_R2=4V，P_R1=0.4W。
 */
private fun offlineExampleCircuit(): Circuit {
    val components = listOf(
        CircuitComponent(
            id = "src", type = ComponentType.POWER_SOURCE,
            nodeA = "n1", nodeB = "gnd", label = "电源", voltage = 6.0
        ),
        CircuitComponent(
            id = "s1", type = ComponentType.SWITCH,
            nodeA = "n1", nodeB = "n2", label = "S1", closed = true
        ),
        CircuitComponent(
            id = "a1", type = ComponentType.AMMETER,
            nodeA = "n2", nodeB = "n3", label = "A1"
        ),
        CircuitComponent(
            id = "r1", type = ComponentType.RESISTOR,
            nodeA = "n3", nodeB = "n4", label = "R1", resistance = 10.0
        ),
        CircuitComponent(
            id = "r2", type = ComponentType.RESISTOR,
            nodeA = "n4", nodeB = "gnd", label = "R2", resistance = 20.0
        ),
        CircuitComponent(
            id = "v1", type = ComponentType.VOLTMETER,
            nodeA = "n4", nodeB = "gnd", label = "V1"
        )
    )
    return Circuit(
        nodes = listOf("gnd", "n1", "n2", "n3", "n4").map { CircuitNode(it) },
        components = components,
        groundNodeId = "gnd"
    )
}

private fun titleOf(problemText: String): String =
    problemText.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(30)
        ?.takeIf { it.isNotEmpty() } ?: "电路题"


// ==================== 识别方式选择 / 核对区直改数值 ====================

/**
 * 识别方式入口（在拍照/相册之前二选一，选中态描边+底色+对勾）：
 * 识别题目 = 题干+电路图，提取已知/所求再识别电路，讲解针对所求；
 * 只识别电路图 = 只有电路图，识别元件/连接/数值，未知先给默认值可改，不要求题干。
 */
@Composable
private fun ModeSelector(
    mode: RecognitionMode,
    enabled: Boolean,
    onSelect: (RecognitionMode) -> Unit
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "先选识别方式",
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary,
                fontWeight = FontWeight.Bold
            )
            // V31：三卡纵排全宽（此前三列挤压标题截断成「..」、
            // 按压膨胀互相重叠错位）
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ModeOption(
                    modifier = Modifier.fillMaxWidth(),
                    title = "识别题目",
                    description = "有题干和电路图：提取已知与所求，再识别电路。",
                    selected = mode == RecognitionMode.PROBLEM,
                    enabled = enabled,
                    onClick = { onSelect(RecognitionMode.PROBLEM) }
                )
                ModeOption(
                    modifier = Modifier.fillMaxWidth(),
                    title = "只识别电路图",
                    description = "只有电路图符号：识别元件、连接和数值。",
                    selected = mode == RecognitionMode.CIRCUIT_ONLY,
                    enabled = enabled,
                    onClick = { onSelect(RecognitionMode.CIRCUIT_ONLY) }
                )
                ModeOption(
                    modifier = Modifier.fillMaxWidth(),
                    title = "识别实物图",
                    description = "实物接线图：认接线柱、电表量程与导线连接。",
                    selected = mode == RecognitionMode.PHYSICAL,
                    enabled = enabled,
                    onClick = { onSelect(RecognitionMode.PHYSICAL) }
                )
            }
            Text(
                "选好后再拍照或从相册选图；切换方式会清掉上一次识别结果，图片保留可重新识别。",
                style = MaterialTheme.typography.bodyMedium,
                color = LabColors.TextSecondary
            )
        }
    }
}

@Composable
private fun ModeOption(
    modifier: Modifier = Modifier,
    title: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(Tokens.Radius.md)
    val accent = Tokens.Colors.Selected
    Column(
        modifier
            .liquidClickable(GlassRole.CARD, enabled = enabled) { onClick() }
            .clip(shape)
            .glassSurface(
                role = GlassRole.CARD,
                cornerRadiusDp = 24f,
                tint = if (selected) accent.copy(alpha = 0.45f) else null
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassCheckbox(
                checked = selected,
                onCheckedChange = if (enabled) ({ onClick() }) else null,
                accent = accent,
                round = true,
                contentDescription = if (selected) "已选" else "未选"
            )
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = LabColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Text(
                    description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary
                )
            }
        }
    }
}

/** 核对区可直改的元件：电源电压、定值电阻/灯泡阻值、变阻器最大+接入阻值、开关开合。 */
private fun CircuitComponent.isValueEditable(): Boolean = when (type) {
    ComponentType.POWER_SOURCE, ComponentType.RESISTOR,
    ComponentType.LAMP, ComponentType.RHEOSTAT,
    ComponentType.SWITCH, ComponentType.AMMETER,
    ComponentType.VOLTMETER, ComponentType.BATTERY_PACK -> true
    else -> false
}

/**
 * 对照核对清单：按电源→开关→电阻→变阻器→电表→其他分组逐项列出
 * 标号与状态/数值，识别不确定项标记请核对。多开关逐只列开合状态，
 * 多电阻逐只列阻值，与原图逐项对号。
 */
private fun checklistLines(circuit: Circuit): List<Pair<String, Boolean>> {
    val order = listOf(
        ComponentType.POWER_SOURCE, ComponentType.BATTERY_PACK,
        ComponentType.SWITCH, ComponentType.SPDT_SWITCH,
        ComponentType.RESISTOR, ComponentType.RHEOSTAT,
        ComponentType.RESISTANCE_BOX, ComponentType.LAMP,
        ComponentType.AMMETER, ComponentType.VOLTMETER,
        ComponentType.MOTOR, ComponentType.LED, ComponentType.BELL,
        ComponentType.WIRE
    )
    return circuit.components
        .sortedWith(
            compareBy(
                { order.indexOf(it.type).takeIf { i -> i >= 0 } ?: order.size },
                { it.label.ifBlank { it.id } }
            )
        )
        .map { c ->
            val name = textbookLabel(c.label.ifBlank { c.id })
            val type = AiTutorImpl.typeName(c.type)
            val detail = when (c.type) {
                ComponentType.POWER_SOURCE ->
                    "电源电压 ${AiTutorImpl.fmt(c.voltage)}V"
                ComponentType.BATTERY_PACK ->
                    "${c.batteryCells}节干电池，${AiTutorImpl.fmt(c.sourceVoltage())}V"
                ComponentType.SWITCH ->
                    if (c.closed) "闭合（刀闸落下）" else "断开（刀闸抬起）"
                ComponentType.SPDT_SWITCH ->
                    if (c.spdtPosition == 1) "倒向一侧触点" else "倒向另一侧触点"
                ComponentType.RESISTOR, ComponentType.RESISTANCE_BOX ->
                    "阻值 ${AiTutorImpl.fmt(c.resistance)}Ω"
                ComponentType.RHEOSTAT ->
                    "最大阻值 ${AiTutorImpl.fmt(c.maxResistance)}Ω，" +
                        "接入 ${AiTutorImpl.fmt(c.maxResistance * c.sliderPosition.coerceIn(0.0, 1.0))}Ω" +
                        if (c.terminals.isNotBlank()) "，接线柱 ${c.terminals}" else ""
                ComponentType.AMMETER ->
                    (if (c.meterRange > 0.0) "量程 0–${AiTutorImpl.fmt(c.meterRange)}A" else "量程未识别") +
                        if (c.terminals.isNotBlank()) "，接线柱 ${c.terminals}" else ""
                ComponentType.VOLTMETER ->
                    (if (c.meterRange > 0.0) "量程 0–${AiTutorImpl.fmt(c.meterRange)}V" else "量程未识别") +
                        if (c.terminals.isNotBlank()) "，接线柱 ${c.terminals}" else ""
                ComponentType.LAMP ->
                    "额定 ${AiTutorImpl.fmt(c.ratedVoltage)}V " +
                        "${AiTutorImpl.fmt(c.ratedPower)}W"
                else -> ""
            }
            val head = if (name == type) name else "$name $type"
            val line = if (detail.isEmpty()) head else "$head：$detail"
            line to (c.confidence < 0.8)
        }
}

private fun verifyTitle(c: CircuitComponent): String {
    val name = textbookLabel(c.label.ifBlank { c.id })
    val type = AiTutorImpl.typeName(c.type)
    return if (name == type) name else "$name $type"
}

/**
 * 核对区数值直改：每个可改数值一个输入框，合法输入即时回调更新 circuit
 * （solution 已 remember(circuit) 重算）；非法输入只提示、不应用。
 * 改过的元件 confidence 置 1（该数值已由用户确认，「请核对」标记消失）。
 */
@Composable
private fun VerifyValueFields(
    circuit: Circuit,
    keyPrefix: String,
    onCircuitChange: (Circuit) -> Unit
) {
    fun update(id: String, change: (CircuitComponent) -> CircuitComponent) {
        onCircuitChange(
            circuit.copy(
                components = circuit.components.map {
                    if (it.id == id) change(it).copy(confidence = 1.0) else it
                }
            )
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        circuit.components.filter { it.isValueEditable() }.forEach { c ->
            val needCheck = c.confidence < 0.8
            when (c.type) {
                ComponentType.POWER_SOURCE -> VerifyValueField(
                    fieldKey = "$keyPrefix:${c.id}:voltage",
                    title = verifyTitle(c),
                    label = "电源电压",
                    unit = "V",
                    value = c.voltage,
                    maxValue = 1000.0,
                    needCheck = needCheck || c.voltage <= 0.0,
                    onValidChange = { v -> update(c.id) { it.copy(voltage = v) } }
                )
                ComponentType.RESISTOR, ComponentType.LAMP -> VerifyValueField(
                    fieldKey = "$keyPrefix:${c.id}:resistance",
                    title = verifyTitle(c),
                    label = if (c.type == ComponentType.LAMP) "灯泡阻值" else "电阻值",
                    unit = "Ω",
                    value = c.resistance,
                    maxValue = 100_000.0,
                    needCheck = needCheck || c.resistance <= 0.0,
                    onValidChange = { v -> update(c.id) { it.copy(resistance = v) } }
                )
                ComponentType.RHEOSTAT -> {
                    val inserted = c.maxResistance * c.sliderPosition.coerceIn(0.0, 1.0)
                    VerifyValueField(
                        fieldKey = "$keyPrefix:${c.id}:maxResistance",
                        title = verifyTitle(c),
                        label = "最大阻值（铭牌上的数值）",
                        unit = "Ω",
                        value = c.maxResistance,
                        maxValue = 100_000.0,
                        needCheck = needCheck || c.maxResistance <= 0.0,
                        onValidChange = { v ->
                            // 改最大值时尽量保持接入阻值不变（超过新最大值则滑到最大）
                            update(c.id) {
                                val oldInserted = it.maxResistance *
                                    it.sliderPosition.coerceIn(0.0, 1.0)
                                it.copy(
                                    maxResistance = v,
                                    sliderPosition = if (v > 0.0) {
                                        (oldInserted / v).coerceIn(0.0, 1.0)
                                    } else it.sliderPosition
                                )
                            }
                        }
                    )
                    VerifyValueField(
                        fieldKey = "$keyPrefix:${c.id}:insertedResistance",
                        title = verifyTitle(c),
                        label = "接入电路的阻值（滑片位置）",
                        unit = "Ω",
                        value = inserted,
                        maxValue = 100_000.0,
                        needCheck = needCheck || c.maxResistance <= 0.0,
                        hint = if (c.maxResistance > 0.0) {
                            "滑片约在 ${AiTutorImpl.fmt(c.sliderPosition.coerceIn(0.0, 1.0) * 100)}% 处" +
                                "（0% 接入为 0，100% 为最大阻值 ${AiTutorImpl.fmt(c.maxResistance)}Ω）"
                        } else {
                            "请先填写上面的最大阻值，再填接入阻值。"
                        },
                        extraError = { v ->
                            when {
                                c.maxResistance <= 0.0 ->
                                    "请先填写最大阻值，再填接入阻值，未应用。"
                                v > c.maxResistance + 1e-9 ->
                                    "接入阻值不能超过最大阻值 " +
                                        "${AiTutorImpl.fmt(c.maxResistance)}Ω，未应用。"
                                else -> null
                            }
                        },
                        onValidChange = { v ->
                            update(c.id) {
                                it.copy(
                                    sliderPosition = if (it.maxResistance > 0.0) {
                                        (v / it.maxResistance).coerceIn(0.0, 1.0)
                                    } else it.sliderPosition
                                )
                            }
                        }
                    )
                }
                // 开关逐只核对开合：拨杆即改状态并实时重算
                // （识别缺省暂按断开的开关带「请核对」标记）
                ComponentType.SWITCH -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        verifyTitle(c) +
                            if (c.closed) "：闭合" else "：断开",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LabColors.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    if (needCheck) {
                        val badgeShape = RoundedCornerShape(Tokens.Radius.pill)
                        Box(
                            Modifier.clip(badgeShape)
                                .background(LabColors.Danger.copy(alpha = 0.16f))
                                .border(
                                    1.dp,
                                    LabColors.Danger.copy(alpha = 0.6f),
                                    badgeShape
                                )
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                "请核对",
                                style = MaterialTheme.typography.labelMedium,
                                color = LabColors.Danger,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    LabSwitch(
                        checked = c.closed,
                        onCheckedChange = { closed ->
                            update(c.id) { it.copy(closed = closed) }
                        }
                    )
                }
                ComponentType.AMMETER, ComponentType.VOLTMETER -> VerifyValueField(
                    fieldKey = "$keyPrefix:${c.id}:meterRange",
                    title = verifyTitle(c) +
                        if (c.terminals.isNotBlank()) "（接线柱 ${c.terminals}）" else "",
                    label = if (c.type == ComponentType.AMMETER) {
                        "电流表量程（0.6 或 3）"
                    } else {
                        "电压表量程（3 或 15）"
                    },
                    unit = if (c.type == ComponentType.AMMETER) "A" else "V",
                    value = c.meterRange,
                    maxValue = 100.0,
                    needCheck = needCheck || c.meterRange <= 0.0,
                    onValidChange = { v -> update(c.id) { it.copy(meterRange = v) } }
                )
                ComponentType.BATTERY_PACK -> VerifyValueField(
                    fieldKey = "$keyPrefix:${c.id}:batteryCells",
                    title = verifyTitle(c),
                    label = "干电池节数（每节 1.5V）",
                    unit = "节",
                    value = c.batteryCells.toDouble(),
                    maxValue = 16.0,
                    needCheck = needCheck,
                    onValidChange = { v ->
                        update(c.id) {
                            val cells = v.toInt().coerceIn(1, 16)
                            it.copy(batteryCells = cells, voltage = cells * 1.5)
                        }
                    }
                )
                else -> Unit
            }
        }
    }
}

/**
 * 单个数值输入框：输入合法（非空、数字、>0、不过大）才实时应用；
 * 空/负/0/过大/非数字只在框下提示且不应用，电路保持原值。
 * 外部改值（如页内快速修正）会同步回输入框，自己输入触发的回写不打断打字。
 */
@Composable
private fun VerifyValueField(
    fieldKey: String,
    title: String,
    label: String,
    unit: String,
    value: Double,
    maxValue: Double,
    needCheck: Boolean,
    hint: String? = null,
    extraError: (Double) -> String? = { null },
    onValidChange: (Double) -> Unit
) {
    var text by remember(fieldKey) { mutableStateOf(AiTutorImpl.fmt(value)) }
    var error by remember(fieldKey) { mutableStateOf<String?>(null) }
    var lastApplied by remember(fieldKey) { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != lastApplied) {
            lastApplied = value
            text = AiTutorImpl.fmt(value)
            error = null
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                color = LabColors.TextPrimary,
                fontWeight = FontWeight.Bold
            )
            if (needCheck) {
                val badgeShape = RoundedCornerShape(Tokens.Radius.pill)
                Box(
                    Modifier.clip(badgeShape)
                        .background(LabColors.Danger.copy(alpha = 0.16f))
                        .border(1.dp, LabColors.Danger.copy(alpha = 0.6f), badgeShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        "请核对",
                        style = MaterialTheme.typography.labelMedium,
                        color = LabColors.Danger,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        GlassTextInput(
            label = label,
            value = text,
            onValueChange = { input ->
                text = input
                val v = input.trim().toDoubleOrNull()
                error = when {
                    input.isBlank() -> "不能为空，未应用，电路保持原值。"
                    v == null || !v.isFinite() -> "请输入数字，未应用，电路保持原值。"
                    v <= 0.0 -> "数值须大于 0，未应用，电路保持原值。"
                    v > maxValue ->
                        "数值过大（上限 ${AiTutorImpl.fmt(maxValue)}$unit），" +
                            "请检查单位，未应用。"
                    else -> extraError(v)
                }
                if (error == null && v != null) {
                    lastApplied = v
                    onValidChange(v)
                }
            },
            suffix = unit,
            isError = error != null,
            supportingText = error ?: hint,
            keyboardType = KeyboardType.Decimal
        )
    }
}

/** 页内快速修正：选元件 -> 改主参数/开关状态 -> 应用后重算。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComponentQuickEdit(
    circuit: Circuit,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onApply: (Circuit) -> Unit
) {
    val selected = circuit.components.firstOrNull { it.id == selectedId }
    var paramText by remember(selectedId, circuit) {
        mutableStateOf(
            when (selected?.type) {
                ComponentType.POWER_SOURCE -> AiTutorImpl.fmt(selected.voltage)
                ComponentType.RHEOSTAT -> AiTutorImpl.fmt(selected.maxResistance)
                ComponentType.RESISTOR, ComponentType.LAMP ->
                    AiTutorImpl.fmt(selected.resistance)
                else -> ""
            }
        )
    }
    var paramError by remember(selectedId, circuit) { mutableStateOf<String?>(null) }
    GlassCard(Modifier.fillMaxWidth()) {
        Column {
            Text("修改元件参数", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
            Spacer(Modifier.height(6.dp))
            // 流式排布：长标号芯片在 360dp/1.3x 下自动换行不溢出
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                circuit.components.forEach { c ->
                    GlassChip(
                        text = c.label.ifBlank { c.id },
                        filled = c.id == selectedId,
                        onClick = { onSelect(c.id) }
                    )
                }
            }
            if (selected == null) {
                Text(
                    "点击上方元件或电路图中的元件即可修改参数。",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                val paramLabel = when (selected.type) {
                    ComponentType.POWER_SOURCE -> "电源电压（伏特 V）"
                    ComponentType.RHEOSTAT -> "滑动变阻器最大电阻（欧姆 Ω）"
                    ComponentType.RESISTOR, ComponentType.LAMP -> "电阻（欧姆 Ω）"
                    else -> null
                }
                if (paramLabel != null) {
                    GlassTextInput(
                        label = "${selected.label.ifBlank { selected.id }} $paramLabel",
                        value = paramText,
                        onValueChange = {
                            paramText = it
                            paramError = null
                        },
                        isError = paramError != null,
                        keyboardType = KeyboardType.Decimal
                    )
                    paramError?.let { error ->
                        Spacer(Modifier.height(4.dp))
                        Text(error, color = LabColors.Danger, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (selected.type == ComponentType.SWITCH) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "开关${if (selected.closed) "合上了" else "断开了"}",
                            color = LabColors.TextPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        LabSwitch(
                            checked = selected.closed,
                            onCheckedChange = { closed ->
                                onApply(
                                    circuit.copy(
                                        components = circuit.components.map {
                                            if (it.id == selected.id) {
                                                it.copy(closed = closed, confidence = 1.0)
                                            } else it
                                        }
                                    )
                                )
                            }
                        )
                    }
                }
                if (paramLabel != null) {
                    Spacer(Modifier.height(8.dp))
                    GlassButton(
                        text = "确认修改",
                        onClick = {
                        val v = paramText.toDoubleOrNull()
                        when {
                            v == null || !v.isFinite() ->
                                paramError = "请输入数字。"
                            v < 0 -> paramError = "不能为负数。"
                            v > 100_000 -> paramError = "数值过大，请检查单位。"
                            else -> onApply(
                                circuit.copy(
                                    components = circuit.components.map { c ->
                                        if (c.id != selected.id) c else when (c.type) {
                                            ComponentType.POWER_SOURCE ->
                                                c.copy(voltage = v, confidence = 1.0)
                                            ComponentType.RHEOSTAT ->
                                                c.copy(maxResistance = v, confidence = 1.0)
                                            else -> c.copy(resistance = v, confidence = 1.0)
                                        }
                                    }
                                )
                            )
                        }
                    }
                    )
                }
            }
        }
    }
}

/** 分析页电路卡片高度：元件越多画布越高，识别结果铺得开、标签不挤。 */
private fun analysisCanvasHeightDp(componentCount: Int): Float = when {
    componentCount <= 4 -> 320f
    componentCount <= 6 -> 400f
    componentCount <= 9 -> 460f
    else -> 540f
}
