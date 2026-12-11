package com.circuitlab.app.ui.analysis

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ai.AIService
import com.circuitlab.app.ai.AiTutorImpl
import com.circuitlab.app.ai.TeachingStep
import com.circuitlab.app.domain.engine.CachingCircuitEngine
import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.recognition.AiCircuitParser
import com.circuitlab.app.recognition.OcrEngine
import com.circuitlab.app.recognition.RecognitionResult
import com.circuitlab.app.ui.circuit.CircuitCanvas
import com.circuitlab.app.ui.circuit.textbookLabel
import com.circuitlab.app.ui.common.EmptyState
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.theme.LabColors
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 题目分析页 V5：步骤条（导入→确认→电路→讲解）+ 空状态主次按钮 +
 * 内置离线例题（无 AI 可完整走完六步）+ Snackbar 提示 +
 * 六步折叠卡（点开哪步，电路图同步高亮哪步元件）。
 *
 * 流程不变：拍照/相册 -> 本地 OCR -> （用户主动点击才）AI 视觉解析 ->
 * 不确定确认/手动修正 -> 交互电路图（本地引擎）-> 六步讲解 -> 保存/收藏。
 * 例题数值与讲解全部来自本地引擎+本地模板，不发网络、不依赖 AI 配置。
 */
@Composable
fun AnalysisScreen(
    modifier: Modifier = Modifier,
    initialCircuit: Circuit? = null,
    initialProblemText: String = "",
    onEditCircuit: (Circuit) -> Unit = {},
    onSaveHistory: (String, String, Circuit?, List<TeachingStep>) -> Unit = { _, _, _, _ -> },
    onFavorite: (String, String, Circuit?, List<TeachingStep>) -> Unit = { _, _, _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { CachingCircuitEngine(MnaCircuitEngine()) }
    val tutor = remember { AiTutorImpl() }

    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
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
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var snackText by remember { mutableStateOf<String?>(null) }
    var snackTick by remember { mutableIntStateOf(0) }

    fun showSnack(text: String) {
        snackText = text
        snackTick++
        status = text
    }
    LaunchedEffect(snackTick) {
        if (snackTick == 0) return@LaunchedEffect
        delay(3400)
        snackText = null
    }

    /** 内置离线例题：串联分压，本地引擎求解 + 本地模板六步，无 AI 完整体验。 */
    fun loadOfflineExample() {
        val example = offlineExampleCircuit()
        val exampleText = "如图所示，电源电压为 6V，R1=10Ω，R2=20Ω，两电阻串联，" +
            "电流表测电路电流，电压表测 R2 两端电压。求：(1) 电路中的电流；" +
            "(2) R2 两端的电压；(3) R1 消耗的电功率。"
        val solved = runCatching { engine.solve(example) }.getOrNull()
        circuit = example
        problemText = exampleText
        ocrText = ""
        bitmap = null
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
                "已载入内置例题（离线）：点下方六步卡片逐步看，电路图同步高亮。"
            } else "已载入内置例题（离线），点「生成六步讲解」查看。"
        )
    }

    fun onImageReady(bmp: Bitmap) {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            showSnack("图片无效，请重新拍照或换一张图片。")
            return
        }
        bitmap = bmp
        recognition = null
        steps = emptyList(); stepIndex = 0; playing = false
        status = "正在本地 OCR 识别文字（不上传图片）…"
        scope.launch {
            busy = true
            try {
                val text = OcrEngine.recognize(bmp)
                ocrText = text
                if (problemText.isBlank()) problemText = text
                status = if (text.isBlank()) {
                    "OCR 未读到文字，可手动输入题干；点击「AI 解析电路」才会把图片发给 AI 服务商。"
                } else {
                    "OCR 完成。点击「AI 解析电路」才会把图片发给 AI 服务商解析结构。"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                status = "OCR 失败：${e.message ?: e.javaClass.simpleName}，可手动输入题干。"
            } finally {
                busy = false
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        runCatching {
            if (bmp != null) onImageReady(bmp) else status = "已取消拍照。"
        }.onFailure {
            showSnack("拍照结果处理失败：${it.message ?: it.javaClass.simpleName}，请重试。")
        }
    }

    val albumLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) {
            status = "已取消选择图片。"
        } else {
            scope.launch {
                runCatching {
                    val bmp = withContext(Dispatchers.IO) { decodeSampled(context, uri) }
                    if (bmp != null) onImageReady(bmp)
                    else showSnack("图片读取失败，请换一张重试。")
                }.onFailure {
                    if (it !is CancellationException)
                        showSnack("图片读取失败：${it.message ?: it.javaClass.simpleName}，请换一张重试。")
                }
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
    val highlightIds = remember(steps, stepIndex, selectedId) {
        (steps.getOrNull(stepIndex)?.highlightComponentIds
            ?: listOfNotNull(selectedId)).toSet()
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
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SectionTitle("题目分析", "拍照/相册导入 -> OCR -> AI 解析 -> 确认修正 -> 分步讲解")
            StepBar(stage = stage)

            // 空状态主次按钮：主=拍照，次=相册，例题为离线入口
            if (bitmap == null && circuit == null) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "从一道电路题开始",
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "拍照或导入题目图片，本地 OCR 只读文字不上传；" +
                                "没有题目也可以先用内置例题离线走完六步讲解。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LabColors.TextSecondary
                        )
                        Button(
                            onClick = {
                                runCatching { cameraLauncher.launch(null) }
                                    .onFailure {
                                        showSnack(
                                            "无法打开相机：${it.message ?: it.javaClass.simpleName}。" +
                                                "请确认设备有可用相机应用，或改用相册导入。"
                                        )
                                    }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        ) { Text("拍照分析") }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    runCatching { albumLauncher.launch("image/*") }
                                        .onFailure {
                                            showSnack(
                                                "无法打开相册：${it.message ?: it.javaClass.simpleName}，请重试。"
                                            )
                                        }
                                },
                                enabled = !busy,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) { Text("相册导入") }
                            OutlinedButton(
                                onClick = { loadOfflineExample() },
                                enabled = !busy,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) { Text("内置例题（离线）") }
                        }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = {
                            runCatching { cameraLauncher.launch(null) }
                                .onFailure {
                                    showSnack(
                                        "无法打开相机：${it.message ?: it.javaClass.simpleName}。" +
                                            "请确认设备有可用相机应用，或改用相册导入。"
                                    )
                                }
                        },
                        enabled = !busy
                    ) { Text("拍照") }
                    OutlinedButton(
                        onClick = {
                            runCatching { albumLauncher.launch("image/*") }
                                .onFailure {
                                    showSnack(
                                        "无法打开相册：${it.message ?: it.javaClass.simpleName}，请重试。"
                                    )
                                }
                        },
                        enabled = !busy
                    ) { Text("相册导入") }
                    TextButton(
                        onClick = { loadOfflineExample() },
                        enabled = !busy
                    ) { Text("内置例题") }
                }
            }

            val bmp = bitmap
            if (bmp != null) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text("题目原图", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                        Spacer(Modifier.height(8.dp))
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "题目原图",
                            modifier = Modifier.fillMaxWidth().height(240.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
            } else if (circuit == null) {
                EmptyState("题目原图区", "拍照或从相册导入电路题图片；本地 OCR 只读文字，不上传。")
            }
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodyMedium, color = LabColors.Secondary)
            }
            if (ocrText.isNotBlank()) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text("OCR 识别文字", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                        Spacer(Modifier.height(6.dp))
                        Text(ocrText, style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
                    }
                }
            }
            OutlinedTextField(
                value = problemText,
                onValueChange = { problemText = it },
                label = { Text("题干（可修正 OCR 错误）") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2
            )

            Button(
                onClick = {
                    val img = bitmap ?: return@Button
                    scope.launch {
                        busy = true
                        try {
                            status = "正在把图片发给 AI 服务商解析电路结构…"
                            AiCircuitParser.parse(img, ocrText)
                                .onSuccess { result ->
                                    recognition = result
                                    circuit = result.circuit
                                    if (result.problemText.isNotBlank()) {
                                        problemText = result.problemText
                                    }
                                    uncertainConfirmed =
                                        result.circuit?.uncertainComponents().isNullOrEmpty()
                                    steps = emptyList(); stepIndex = 0; playing = false
                                    showSnack(
                                        when {
                                            result.circuit == null ->
                                                "未能识别出电路结构（见下方不确定说明），请手动搭建或换清晰图片。"
                                            !uncertainConfirmed ->
                                                "已识别电路，但有不确定元件，请核对确认后再看讲解。"
                                            else -> "电路识别完成，可查看电路图与分步讲解。"
                                        }
                                    )
                                }
                                .onFailure {
                                    showSnack("AI 解析失败：${it.message ?: "未知错误"}")
                                }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            showSnack("AI 解析失败：${e.message ?: e.javaClass.simpleName}")
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = bitmap != null && !busy
            ) { Text(if (busy) "处理中…" else "AI 解析电路（将发送图片）") }

            recognition?.let { r ->
                if (r.knownConditions.isNotEmpty() || r.askedQuantities.isNotEmpty()) {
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
                if (r.uncertainties.isNotEmpty()) {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column {
                            Text(
                                "不确定之处（请确认，不会替你编造）",
                                style = MaterialTheme.typography.titleMedium,
                                color = LabColors.Danger
                            )
                            Spacer(Modifier.height(6.dp))
                            r.uncertainties.forEach {
                                Text("· $it", color = LabColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                            }
                            if (!uncertainConfirmed && circuit != null) {
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = {
                                    circuit = circuit?.let { c ->
                                        c.copy(
                                            components = c.components.map {
                                                it.copy(confidence = 1.0)
                                            }
                                        )
                                    }
                                    uncertainConfirmed = true
                                    showSnack("已确认识别结果，可生成分步讲解。")
                                }) { Text("我已核对，确认无误") }
                            }
                        }
                    }
                }
            }

            SectionTitle("交互电路图", "本地引擎按真实连接求解；点选元件查看/修正，讲解步骤同步高亮")
            val cur = circuit
            if (cur != null && solution != null) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        CircuitCanvas(
                            circuit = cur,
                            solution = solution,
                            highlightedIds = highlightIds,
                            selectedId = selectedId,
                            onComponentClick = { id -> selectedId = id }
                        )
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
                                "（不确定 ${"%.2f".format(c.confidence)}）"
                            } else ""
                            Text(
                                "${textbookLabel(c.label.ifBlank { c.id })} ${AiTutorImpl.typeName(c.type)}$mark" +
                                    if (r != null && c.type != ComponentType.WIRE) {
                                        "：U=${AiTutorImpl.fmt(abs(r.voltage))}V I=${AiTutorImpl.fmt(abs(r.current))}A"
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
                    OutlinedButton(onClick = { onEditCircuit(cur) }) {
                        Text("手动修正电路（编辑器）")
                    }
                }
                ComponentQuickEdit(
                    circuit = cur,
                    selectedId = selectedId,
                    onSelect = { selectedId = it },
                    onApply = { fixed ->
                        circuit = fixed
                        steps = emptyList(); stepIndex = 0; playing = false
                        onEditCircuit(fixed)
                        showSnack("已修正电路并重新求解，请重新生成讲解。")
                    }
                )
            } else {
                EmptyState(
                    "暂无电路",
                    "AI 解析成功、手动搭建或载入内置例题后，这里显示可交互电路图。"
                )
                OutlinedButton(onClick = { loadOfflineExample() }) {
                    Text("载入内置例题（离线）")
                }
            }

            SectionTitle("分步讲解", "数值以本地引擎为准；AI 未启用时自动用本地模板讲解")
            Button(
                onClick = {
                    val c = circuit ?: return@Button
                    val s = solution ?: return@Button
                    scope.launch {
                        busy = true
                        try {
                            val aiOn = runCatching {
                                val cfg = AIService.config()
                                cfg.enabled && cfg.apiKey.isNotBlank()
                            }.getOrDefault(false)
                            steps = tutor.explain(problemText, c, s)
                            stepIndex = 0; playing = false
                            showSnack(
                                if (aiOn) "AI 讲解已生成（数值来自本地引擎）。"
                                else "本地模板讲解已生成（离线可用）。"
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            showSnack(
                                "生成讲解失败：${e.message ?: e.javaClass.simpleName}，请重试。"
                            )
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = circuit != null && uncertainConfirmed && !busy
            ) { Text("生成六步讲解") }
            if (circuit != null && !uncertainConfirmed) {
                Text(
                    "请先确认不确定元件，再生成讲解，避免讲错电路。",
                    color = LabColors.Danger, style = MaterialTheme.typography.bodyMedium
                )
                OutlinedButton(onClick = {
                    circuit = circuit?.let { c ->
                        c.copy(components = c.components.map { it.copy(confidence = 1.0) })
                    }
                    uncertainConfirmed = true
                    showSnack("已确认电路，可生成分步讲解。")
                }) { Text("我已核对，确认无误") }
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
                    IconButton(onClick = {
                        playing = false; stepIndex = (stepIndex - 1).coerceAtLeast(0)
                    }) { Icon(Icons.Filled.SkipPrevious, "上一步", tint = LabColors.TextPrimary) }
                    IconButton(onClick = {
                        if (!playing && stepIndex >= steps.lastIndex) stepIndex = 0
                        playing = !playing
                    }) {
                        Icon(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            if (playing) "暂停" else "播放",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = {
                        playing = false
                        stepIndex = (stepIndex + 1).coerceAtMost(steps.lastIndex)
                    }) { Icon(Icons.Filled.SkipNext, "下一步", tint = LabColors.TextPrimary) }
                    IconButton(onClick = { stepIndex = 0; playing = true }) {
                        Icon(Icons.Filled.Replay, "重新播放", tint = LabColors.TextPrimary)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = {
                        onSaveHistory(titleOf(problemText), problemText, circuit, steps)
                        showSnack("已保存到历史题目。")
                    },
                    enabled = circuit != null || problemText.isNotBlank()
                ) { Text("保存历史") }
                OutlinedButton(
                    onClick = {
                        onFavorite(titleOf(problemText), problemText, circuit, steps)
                        showSnack("已加入错题收藏。")
                    },
                    enabled = circuit != null || problemText.isNotBlank()
                ) { Text("收藏") }
            }
            Spacer(Modifier.height(24.dp))
        }

        // Snackbar（底部浮层，自动消失）
        AnimatedVisibility(
            visible = snackText != null,
            enter = slideInVertically(tween(240)) { it / 2 } + fadeIn(tween(180)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 18.dp)
        ) {
            val shape = RoundedCornerShape(14.dp)
            Box(
                Modifier.clip(shape)
                    .background(Color(0xFF1E2A44).copy(alpha = 0.97f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), shape)
                    .padding(horizontal = 14.dp, vertical = 11.dp)
            ) {
                Text(
                    snackText ?: "",
                    color = LabColors.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

// ==================== 步骤条 / 六步折叠卡 =================

/** 四阶段步骤条：导入 → 确认 → 电路 → 讲解（已完成打勾，当前高亮）。 */
@Composable
private fun StepBar(stage: Int) {
    val labels = listOf("导入", "确认", "电路", "讲解")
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
                                current -> Color(0xFF38BDF8).copy(alpha = 0.25f)
                                else -> Color.White.copy(alpha = 0.06f)
                            }
                        )
                        .border(
                            1.5.dp,
                            when {
                                done -> LabColors.Primary
                                current -> Color(0xFF38BDF8)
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
                            color = if (current) Color(0xFF38BDF8) else LabColors.TextTertiary,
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
                        .clip(RoundedCornerShape(999.dp))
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
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(
                if (current) Color(0xFF16223C).copy(alpha = 0.96f)
                else Color(0xFF131A2C).copy(alpha = 0.92f)
            )
            .border(
                if (current) 1.5.dp else 1.dp,
                if (current) Color(0xFF38BDF8).copy(alpha = 0.8f)
                else Color.White.copy(alpha = 0.10f),
                shape
            )
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clickable { runCatching { onToggle() } }
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier.size(28.dp).clip(CircleShape)
                    .background(
                        if (expanded) Color(0xFF38BDF8).copy(alpha = 0.25f)
                        else Color.White.copy(alpha = 0.07f)
                    )
                    .border(
                        1.dp,
                        if (expanded) Color(0xFF38BDF8)
                        else Color.White.copy(alpha = 0.18f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "${index + 1}",
                    color = if (expanded) Color(0xFF38BDF8) else LabColors.TextSecondary,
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
                            " · 高亮 ${step.highlightComponentIds.size} 个元件"
                        } else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = LabColors.TextTertiary,
                    maxLines = 1
                )
            }
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp
                else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = LabColors.TextSecondary
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(260)) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(220)) + fadeOut(tween(160))
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp)
            ) {
                Text(
                    step.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = LabColors.TextPrimary
                )
                step.formula?.let { formula ->
                    Spacer(Modifier.height(10.dp))
                    val formulaShape = RoundedCornerShape(12.dp)
                    Box(
                        Modifier.clip(formulaShape)
                            .background(Color(0xFF0D1526).copy(alpha = 0.9f))
                            .border(
                                1.dp, LabColors.Accent.copy(alpha = 0.45f),
                                formulaShape
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            formula,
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

/** 页内快速修正：选元件 -> 改主参数/开关状态 -> 应用后重算。 */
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
            Text("快速修正元件", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
            Spacer(Modifier.height(6.dp))
            circuit.components.chunked(6).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { c ->
                        TextButton(onClick = { onSelect(c.id) }) {
                            Text(
                                c.label.ifBlank { c.id },
                                color = if (c.id == selectedId) {
                                    MaterialTheme.colorScheme.primary
                                } else LabColors.TextSecondary
                            )
                        }
                    }
                }
            }
            if (selected == null) {
                Text(
                    "点选上方元件或电路图中的元件进行修正。",
                    color = LabColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                val paramLabel = when (selected.type) {
                    ComponentType.POWER_SOURCE -> "电源电压 V"
                    ComponentType.RHEOSTAT -> "变阻器最大阻值 Ω"
                    ComponentType.RESISTOR, ComponentType.LAMP -> "电阻 Ω"
                    else -> null
                }
                if (paramLabel != null) {
                    OutlinedTextField(
                        value = paramText,
                        onValueChange = {
                            paramText = it
                            paramError = null
                        },
                        label = { Text("${selected.label.ifBlank { selected.id }} $paramLabel") },
                        isError = paramError != null,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    paramError?.let { error ->
                        Spacer(Modifier.height(4.dp))
                        Text(error, color = LabColors.Danger, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (selected.type == ComponentType.SWITCH) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "开关${if (selected.closed) "闭合" else "断开"}",
                            color = LabColors.TextPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Switch(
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
                    Button(onClick = {
                        val v = paramText.toDoubleOrNull()
                        when {
                            v == null || !v.isFinite() ->
                                paramError = "请输入有效数字。"
                            v < 0 -> paramError = "数值不能为负。"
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
                    }) { Text("应用修正") }
                }
            }
        }
    }
}

/** 相册图解码采样至最长边 2048，防大图 OOM；任何异常/OOM 都返回 null 由 UI 提示，不闪退。 */
private fun decodeSampled(context: android.content.Context, uri: Uri): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    try {
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: return null
    } catch (e: Exception) {
        return null
    } catch (e: OutOfMemoryError) {
        return null
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048 && sample < 64) sample *= 2
    while (true) {
        try {
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
            return bmp?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        } catch (e: OutOfMemoryError) {
            if (sample >= 64) return null
            sample *= 2
        } catch (e: Exception) {
            return null
        }
    }
    @Suppress("UNREACHABLE_CODE")
    return null
}
