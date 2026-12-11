package com.circuitlab.app.ui.analysis

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ai.AIService
import com.circuitlab.app.ai.AiTutorImpl
import com.circuitlab.app.ai.TeachingStep
import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.recognition.AiCircuitParser
import com.circuitlab.app.recognition.OcrEngine
import com.circuitlab.app.recognition.RecognitionResult
import com.circuitlab.app.ui.circuit.CircuitCanvas
import com.circuitlab.app.ui.common.EmptyState
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.theme.LabColors
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 题目分析页：拍照/相册 -> 本地 OCR -> （用户主动点击才）AI 视觉解析电路 ->
 * 不确定标记确认/手动修正 -> 交互电路图（本地引擎求解）-> 六步讲解播放 -> 保存/收藏。
 *
 * 拍照方案：系统相机 ActivityResult TakePicturePreview + 相册 GetContent。
 * 取舍：无需 CameraX 依赖与相机权限流程、简单可靠；代价是拍照为预览图分辨率
 * （可能低于原图），相册导入为原图（解码时采样至最长边 2048 防 OOM）。
 *
 * CircuitCanvas 调用已核对子任务 B 实现：
 * (circuit, solution, highlightedIds: Set<String>, selectedId, onComponentClick)，
 * positions 用默认自动布局。
 *
 * @param onEditCircuit 手动修正入口回调（跳编辑器或接收修正后的电路），默认空。
 * @param onSaveHistory 保存历史回调 (title, problemText, circuit, steps)，上层写 Room。
 * @param onFavorite 收藏回调，参数同上。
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
    val engine = remember { MnaCircuitEngine() }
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
    var playing by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun onImageReady(bmp: Bitmap) {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            status = "图片无效，请重新拍照或换一张图片。"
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
                // OCR 初始化/识别任何异常（含 ML Kit 模型加载失败、OOM）只降级提示，不闪退。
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
        }.onFailure { status = "拍照结果处理失败：${it.message ?: it.javaClass.simpleName}，请重试。" }
    }

    val albumLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) {
            status = "已取消选择图片。"
        } else {
            runCatching {
                val bmp = decodeSampled(context, uri)
                if (bmp != null) onImageReady(bmp) else status = "图片读取失败，请换一张重试。"
            }.onFailure { status = "图片读取失败：${it.message ?: it.javaClass.simpleName}，请换一张重试。" }
        }
    }

    // 自动播放：每 3.5 秒推进一步，到末步自动停。
    LaunchedEffect(playing, stepIndex, steps) {
        if (playing && steps.isNotEmpty()) {
            delay(3500)
            if (stepIndex < steps.lastIndex) stepIndex++ else playing = false
        }
    }

    val solution = remember(circuit) { circuit?.let { engine.solve(it) } }
    val highlightIds = steps.getOrNull(stepIndex)?.highlightComponentIds
        ?: listOfNotNull(selectedId)

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle("题目分析", "拍照/相册导入 -> OCR -> AI 解析 -> 确认修正 -> 分步讲解")

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = {
                    // 无相机应用 / 权限拦截（SecurityException）等只提示，不闪退。
                    runCatching { cameraLauncher.launch(null) }
                        .onFailure {
                            status = "无法打开相机：${it.message ?: it.javaClass.simpleName}。" +
                                "请确认设备有可用相机应用，或改用相册导入。"
                        }
                },
                enabled = !busy
            ) { Text("拍照") }
            OutlinedButton(
                onClick = {
                    runCatching { albumLauncher.launch("image/*") }
                        .onFailure {
                            status = "无法打开相册：${it.message ?: it.javaClass.simpleName}，请重试。"
                        }
                },
                enabled = !busy
            ) {
                Text("相册导入")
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
        } else {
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

        // AI 解析：用户主动点击才发图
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
                                if (result.problemText.isNotBlank()) problemText = result.problemText
                                uncertainConfirmed =
                                    result.circuit?.uncertainComponents().isNullOrEmpty()
                                steps = emptyList(); stepIndex = 0; playing = false
                                status = if (result.circuit == null) {
                                    "未能识别出电路结构（见下方不确定说明），请手动搭建或换清晰图片。"
                                } else if (!uncertainConfirmed) {
                                    "已识别电路，但有不确定元件，请核对确认后再看讲解。"
                                } else {
                                    "电路识别完成，可查看电路图与分步讲解。"
                                }
                            }
                            .onFailure { status = "AI 解析失败：${it.message ?: "未知错误"}" }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        // parse 内部已尽量转 Result.failure；这里兜底任何漏网异常，不闪退。
                        status = "AI 解析失败：${e.message ?: e.javaClass.simpleName}"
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
                        Text("不确定之处（请确认，不会替你编造）",
                            style = MaterialTheme.typography.titleMedium, color = LabColors.Danger)
                        Spacer(Modifier.height(6.dp))
                        r.uncertainties.forEach {
                            Text("· $it", color = LabColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (!uncertainConfirmed && circuit != null) {
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = {
                                // 用户确认后置信度记为 1.0，反映已人工核对。
                                circuit = circuit?.let { c ->
                                    c.copy(components = c.components.map { it.copy(confidence = 1.0) })
                                }
                                uncertainConfirmed = true
                                status = "已确认识别结果，可生成分步讲解。"
                            }) { Text("我已核对，确认无误") }
                        }
                    }
                }
            }
        }

        SectionTitle("交互电路图", "本地引擎按真实连接求解；点选元件查看/修正")
        val cur = circuit
        if (cur != null && solution != null) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    CircuitCanvas(
                        circuit = cur,
                        solution = solution,
                        highlightedIds = highlightIds.toSet(),
                        selectedId = selectedId,
                        onComponentClick = { id -> selectedId = id }
                    )
                    Spacer(Modifier.height(8.dp))
                    if (!solution.isValid && solution.message.isNotBlank()) {
                        Text(solution.message, color = LabColors.Danger,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    cur.components.forEach { c ->
                        val r = solution.results[c.id]
                        val mark = if (c.confidence < 0.8) "（不确定 ${"%.2f".format(c.confidence)}）" else ""
                        Text(
                            "${c.label.ifBlank { c.id }} ${AiTutorImpl.typeName(c.type)}$mark" +
                                if (r != null && c.type != ComponentType.WIRE) {
                                    "：U=${AiTutorImpl.fmt(abs(r.voltage))}V I=${AiTutorImpl.fmt(abs(r.current))}A"
                                } else "",
                            color = if (c.id == selectedId) LabColors.Primary else LabColors.TextSecondary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { onEditCircuit(cur) }) { Text("手动修正电路（编辑器）") }
            }
            ComponentQuickEdit(
                circuit = cur,
                selectedId = selectedId,
                onSelect = { selectedId = it },
                onApply = { fixed ->
                    circuit = fixed
                    steps = emptyList(); stepIndex = 0; playing = false
                    onEditCircuit(fixed)
                    status = "已修正电路并重新求解，请重新生成讲解。"
                }
            )
        } else {
            EmptyState("暂无电路", "AI 解析成功或手动搭建后，这里显示可交互电路图。")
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
                            val cfg = AIService.config(); cfg.enabled && cfg.apiKey.isNotBlank()
                        }.getOrDefault(false)
                        steps = tutor.explain(problemText, c, s)
                        stepIndex = 0; playing = false
                        status = if (aiOn) "AI 讲解已生成（数值来自本地引擎）。" else "本地模板讲解已生成（离线可用）。"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        status = "生成讲解失败：${e.message ?: e.javaClass.simpleName}，请重试。"
                    } finally {
                        busy = false
                    }
                }
            },
            enabled = circuit != null && uncertainConfirmed && !busy
        ) { Text("生成六步讲解") }
        if (circuit != null && !uncertainConfirmed) {
            Text("请先确认不确定元件，再生成讲解，避免讲错电路。",
                color = LabColors.Danger, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = {
                circuit = circuit?.let { c ->
                    c.copy(components = c.components.map { it.copy(confidence = 1.0) })
                }
                uncertainConfirmed = true
                status = "已确认电路，可生成分步讲解。"
            }) { Text("我已核对，确认无误") }
        }

        if (steps.isNotEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    val step = steps[stepIndex.coerceIn(0, steps.lastIndex)]
                    Text(step.title, style = MaterialTheme.typography.titleMedium, color = LabColors.Primary)
                    Spacer(Modifier.height(8.dp))
                    Text(step.content, style = MaterialTheme.typography.bodyLarge, color = LabColors.TextPrimary)
                    step.formula?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, style = MaterialTheme.typography.titleMedium, color = LabColors.Accent)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("第 ${stepIndex + 1} / ${steps.size} 步",
                        style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
                }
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
                        tint = LabColors.Primary
                    )
                }
                IconButton(onClick = {
                    playing = false; stepIndex = (stepIndex + 1).coerceAtMost(steps.lastIndex)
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
                    status = "已保存到历史题目。"
                },
                enabled = circuit != null || problemText.isNotBlank()
            ) { Text("保存历史") }
            OutlinedButton(
                onClick = {
                    onFavorite(titleOf(problemText), problemText, circuit, steps)
                    status = "已加入错题收藏。"
                },
                enabled = circuit != null || problemText.isNotBlank()
            ) { Text("收藏") }
        }
        Spacer(Modifier.height(24.dp))
    }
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
                ComponentType.RESISTOR, ComponentType.LAMP -> AiTutorImpl.fmt(selected.resistance)
                else -> ""
            }
        )
    }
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
                                color = if (c.id == selectedId) LabColors.Primary else LabColors.TextSecondary
                            )
                        }
                    }
                }
            }
            if (selected == null) {
                Text("点选上方元件或电路图中的元件进行修正。",
                    color = LabColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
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
                        onValueChange = { paramText = it },
                        label = { Text("${selected.label.ifBlank { selected.id }} $paramLabel") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                if (selected.type == ComponentType.SWITCH) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("开关${if (selected.closed) "闭合" else "断开"}",
                            color = LabColors.TextPrimary)
                        Switch(
                            checked = selected.closed,
                            onCheckedChange = { closed ->
                                onApply(circuit.copy(components = circuit.components.map {
                                    if (it.id == selected.id) it.copy(closed = closed, confidence = 1.0) else it
                                }))
                            }
                        )
                    }
                }
                if (paramLabel != null) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        val v = paramText.toDoubleOrNull() ?: return@Button
                        if (v < 0) return@Button
                        onApply(circuit.copy(components = circuit.components.map { c ->
                            if (c.id != selected.id) c else when (c.type) {
                                ComponentType.POWER_SOURCE -> c.copy(voltage = v, confidence = 1.0)
                                ComponentType.RHEOSTAT -> c.copy(maxResistance = v, confidence = 1.0)
                                else -> c.copy(resistance = v, confidence = 1.0)
                            }
                        }))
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
    // 非图片/损坏文件时 outWidth/outHeight 为 -1，直接判失败，避免拿无效尺寸算采样。
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048 && sample < 64) sample *= 2
    // 采样后仍 OOM 时逐级加大采样重试（最多到 64 倍），而不是让 Error 冒泡闪退。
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
