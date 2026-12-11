package com.circuitlab.app.recognition

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * ML Kit 中文 OCR（离线、设备端）：Bitmap -> 文字。
 * 依赖（父任务加入）：com.google.mlkit:text-recognition-chinese（bundled 模型，无需联网下载）。
 * OCR 只负责读字，电路结构解析走 [AiCircuitParser]，两者不混淆。
 * 注意：ML Kit 标准 API 不给整段置信度，故不编造 confidence。
 */
object OcrEngine {

    @Volatile
    private var recognizer: com.google.mlkit.vision.text.TextRecognizer? = null

    private fun client(): com.google.mlkit.vision.text.TextRecognizer =
        recognizer ?: synchronized(this) {
            recognizer ?: TextRecognition.getClient(
                ChineseTextRecognizerOptions.Builder().build()
            ).also { recognizer = it }
        }

    /** 识别整图文字（按阅读顺序的文本块拼接）。失败抛异常，由调用方如实提示。 */
    suspend fun recognize(bitmap: Bitmap): String =
        process(InputImage.fromBitmap(bitmap, 0)).text.trim()

    /** 从相册 Uri 识别（内部按 EXIF 方向处理）。 */
    suspend fun recognize(context: Context, uri: Uri): String =
        process(InputImage.fromFilePath(context, uri)).text.trim()

    /** 按行返回，便于 UI 展示/用户核对。 */
    suspend fun recognizeLines(bitmap: Bitmap): List<String> =
        process(InputImage.fromBitmap(bitmap, 0)).textBlocks
            .flatMap { block -> block.lines.map { it.text.trim() } }
            .filter { it.isNotEmpty() }

    private suspend fun process(image: InputImage): com.google.mlkit.vision.text.Text =
        suspendCancellableCoroutine { cont ->
            client().process(image)
                .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                .addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
        }

    fun close() {
        synchronized(this) {
            recognizer?.close()
            recognizer = null
        }
    }
}
