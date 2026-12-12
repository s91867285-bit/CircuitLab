package com.circuitlab.app.ui.analysis

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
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
    // AI 解析失败的常驻错误卡（Snackbar 3 秒消失，换模型引导必须留得住）
    var parseError by remember { mutableStateOf<String?>(null) }
    // 全分辨率拍照的目标 Uri（MediaStore），回调时取用
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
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
                "已打开一道现成的例题（不用联网）：点下面六步卡片一步步看，电路图会跟着亮起来。"
            } else "已打开一道现成的例题（不用联网），点「生成六步讲解」看。"
        )
    }

    fun onImageReady(bmp: Bitmap) {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            showSnack("这张图打不开，重新拍一张或换一张图。")
            return
        }
        bitmap = bmp
        parseError = null
        recognition = null
        steps = emptyList(); stepIndex = 0; playing = false
        status = "正在手机上读题目文字（图片不会发出去）…"
        scope.launch {
            busy = true
            try {
                val text = OcrEngine.recognize(bmp)
                ocrText = text
                if (problemText.isBlank()) problemText = text
                val lowResHint = if (maxOf(bmp.width, bmp.height) < 800) {
                    "注意：这张图有点糊（${bmp.width}×${bmp.height}），电路细节可能看不清，建议从相册选原图。"
                } else ""
                status = (if (text.isBlank()) {
                    "没读到题目文字，你可以自己把题目打出来；点「让 AI 认电路」才会把图片发给 AI。"
                } else {
                    "题目文字读好了。点「让 AI 认电路」才会把图片发给 AI，让它认清电路怎么接的。"
                }) + lowResHint
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                status = "读题目文字没成功，你可以自己把题目打出来。"
            } finally {
                busy = false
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
            status = "没拍，已取消。"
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
                        .onFailure { showSnack("这张图打不开，重新拍一张或换一张图。") }
                }.onFailure {
                    if (it !is CancellationException) {
                        showSnack("拍的图打不开，再拍一张，或者从相册选图。")
                    }
                }
            }
        }
    }

    val cameraPreviewLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        runCatching {
            if (bmp != null) onImageReady(bmp) else status = "没拍，已取消。"
        }.onFailure {
            showSnack("拍的图没处理好，再拍一张试试。")
        }
    }

    fun launchCamera() {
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
"打不开相机。请看看手机里有没有能用的相机，或者从相册选图。"
            )
        }
    }

    val albumLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) {
            status = "没选图，已取消。"
        } else {
            scope.launch {
                runCatching {
                    // 采样+EXIF 摆正统一走 OcrEngine（旧页内解码无 EXIF，
                    // 竖拍图横着发给 OCR/AI 必识别失败）；错误已分类可直接展示。
                    withContext(Dispatchers.IO) { OcrEngine.decodeImageUri(context, uri) }
                }.onSuccess { result ->
                    result.onSuccess { onImageReady(it) }
                        .onFailure { showSnack("这张图打不开，换一张图试试。") }
                }.onFailure {
                    if (it !is CancellationException)
                        showSnack("这张图打不开，换一张图试试。")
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
            SectionTitle("题目分析", "拍照或从相册选图 -> 读题目文字 -> AI 认电路 -> 你核对 -> 一步步讲解")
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
                            "拍照或从相册选一张电路题图片，先在手机上读题目文字，不会发出去；" +
                                "没有题目也可以先用现成的例题，不用联网走完六步讲解。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LabColors.TextSecondary
                        )
                        Button(
                            onClick = { launchCamera() },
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
                                                "打不开相册，再试一次。"
                                            )
                                        }
                                },
                                enabled = !busy,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) { Text("相册选图") }
                            OutlinedButton(
                                onClick = { loadOfflineExample() },
                                enabled = !busy,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) { Text("现成的例题（不用联网）") }
                        }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { launchCamera() },
                        enabled = !busy
                    ) { Text("拍照") }
                    OutlinedButton(
                        onClick = {
                            runCatching { albumLauncher.launch("image/*") }
                                .onFailure {
                                    showSnack(
                                        "打不开相册，再试一次。"
                                    )
                                }
                        },
                        enabled = !busy
                    ) { Text("相册选图") }
                    TextButton(
                        onClick = { loadOfflineExample() },
                        enabled = !busy
                    ) { Text("现成的例题") }
                }
            }

            val bmp = bitmap
            if (bmp != null) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text("题目图片", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                        Spacer(Modifier.height(8.dp))
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "题目图片",
                            modifier = Modifier.fillMaxWidth().height(240.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
            } else if (circuit == null) {
                EmptyState("还没有题目图片", "拍照或从相册选一张电路题图片；先在手机上读题目文字，不会发出去。")
            }
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodyMedium, color = LabColors.Secondary)
            }
            if (ocrText.isNotBlank()) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text("读到的题目文字", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                        Spacer(Modifier.height(6.dp))
                        Text(ocrText, style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
                    }
                }
            }
            OutlinedTextField(
                value = problemText,
                onValueChange = { problemText = it },
                label = { Text("题目（读错的地方可以改）") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2
            )

            Button(
                onClick = {
                    val img = bitmap ?: return@Button
                    scope.launch {
                        busy = true
                        parseError = null
                        try {
                            status = "正在把图片发给 AI，让它认清电路怎么接的…"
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
                                    if (result.circuit == null) {
                                        parseError = if (result.parseFailed) {
                                            "AI 回话了，但没认出电路怎么接的（下面有说明）。" +
                                                "换张清晰的图试试；也可能是现在选的 AI 看不了图片。或者自己动手搭电路。"
                                        } else {
                                            "没认出电路怎么接的（下面有说明），自己动手搭，或者换张清晰的图。"
                                        }
                                    }
                                    showSnack(
                                        when {
                                            result.circuit == null ->
                                                "没认出电路怎么接的（下面有说明），自己动手搭，或者换张清晰的图。"
                                            !uncertainConfirmed ->
                                                "电路认出来了，但有几个元件看得不太清，请核对好再看讲解。"
                                            else -> "电路认好了，可以看电路图和一步步讲解了。"
                                        }
                                    )
                                }
                                .onFailure {
                                    // 失败已在解析层分类（未启用/无 Key/模型不支持图片/
                                    // 网络/HTTP+服务端摘要/解析失败），常驻展示不消失。
                                    val msg = it.message ?: "识别没成功，换张清晰的图试试，或者自己动手搭电路。"
                                    parseError = msg
                                    showSnack("识别没成功，下面有说明。")
                                }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            parseError = e.message ?: "识别没成功，换张清晰的图试试，或者自己动手搭电路。"
                            showSnack("识别没成功，下面有说明。")
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = bitmap != null && !busy
            ) { Text(if (busy) "正在认…" else "让 AI 认电路（会把图片发给 AI）") }

            parseError?.let { err ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text(
                            "识别没成功",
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
                            OutlinedButton(
                                onClick = {
                                    onEditCircuit(
                                        circuit ?: Circuit(emptyList(), emptyList(), "gnd")
                                    )
                                }
                            ) { Text("自己动手搭电路") }
                            TextButton(onClick = { parseError = null }) { Text("知道了") }
                        }
                    }
                }
            }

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
                                Text("题目要我们求什么", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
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
                                "没看清的地方（请你核对，我不会替你瞎猜）",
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
                                    showSnack("核对好了，可以生成一步步讲解了。")
                                }) { Text("我核对好了，没问题") }
                            }
                        }
                    }
                }
            }

            SectionTitle("可以点的电路图", "图上的数是手机按真实接法算的；点一个元件可以看和改，讲解到哪一步，图上就亮哪儿")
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
                                "（看得不太清）"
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
                    OutlinedButton(onClick = { onEditCircuit(cur) }) {
                        Text("自己改电路")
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
                        showSnack("电路改好了，数也重新算好了，请重新生成讲解。")
                    }
                )
            } else {
                EmptyState(
                    "还没有电路",
                    "让 AI 认好电路、自己动手搭好，或者打开现成的例题后，这里会显示可以点的电路图。"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = {
                            onEditCircuit(Circuit(emptyList(), emptyList(), "gnd"))
                        }
                    ) { Text("自己动手搭电路") }
                    OutlinedButton(onClick = { loadOfflineExample() }) {
                        Text("打开现成的例题（不用联网）")
                    }
                }
            }

            SectionTitle("一步步讲解", "数以手机算的为准；AI 没打开时，就用手机自己的一步步讲解")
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
                                if (aiOn) "AI 讲解好了（里面的数是手机算的）。"
                                else "手机自己的一步步讲解好了（不用联网）。"
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            showSnack(
                                "讲解没生成出来，再试一次。"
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
                    "请先核对没看清的元件，再生成讲解，免得把电路讲错。",
                    color = LabColors.Danger, style = MaterialTheme.typography.bodyMedium
                )
                OutlinedButton(onClick = {
                    circuit = circuit?.let { c ->
                        c.copy(components = c.components.map { it.copy(confidence = 1.0) })
                    }
                    uncertainConfirmed = true
                    showSnack("核对好了，可以生成一步步讲解了。")
                }) { Text("我核对好了，没问题") }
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
                            " · 图上亮起 ${step.highlightComponentIds.size} 个元件"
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
            Text("改一下元件的数", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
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
                    "点上面的元件，或者点电路图里的元件，就能改它的数。",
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
                            "开关${if (selected.closed) "合上了" else "断开了"}",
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
                                paramError = "请填一个数字。"
                            v < 0 -> paramError = "不能填负数。"
                            v > 100_000 -> paramError = "这个数太大了，看看单位对不对。"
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
                    }) { Text("就这样改") }
                }
            }
        }
    }
}
