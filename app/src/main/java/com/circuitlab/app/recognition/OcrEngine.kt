package com.circuitlab.app.recognition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * ML Kit 中文 OCR（离线、设备端）：Bitmap -> 文字。
 * 依赖：com.google.mlkit:text-recognition-chinese（bundled 模型，无需联网下载）。
 * OCR 只负责读字，电路结构解析走 [AiCircuitParser]，两者不混淆。
 * 注意：ML Kit 标准 API 不给整段置信度，故不编造 confidence。
 * 降级约定：初始化/识别失败一律以异常形式抛给调用方提示（不缓存失败的
 * client，下次可重试），绝不让同步异常在协程里漏网闪退。
 *
 * 线程（V4）：client 初始化（模型/原生库加载）、InputImage 构造
 * （可能整图拷贝转换）、Uri 解码全部在 Default/IO，调用方即使在
 * Main 协程里调也不会阻塞主线程。超大图先降采样到最长边
 * [MAX_SIDE] 再识别：ML Kit 对超大图耗时/内存陡增，2048 对题干
 * 文字识别足够（与相册解码上限一致）。
 */
object OcrEngine {

    /** OCR 输入最长边上限（px）。 */
    const val MAX_SIDE = 2048

    @Volatile
    private var recognizer: com.google.mlkit.vision.text.TextRecognizer? = null

    private fun client(): com.google.mlkit.vision.text.TextRecognizer =
        recognizer ?: synchronized(this) {
            recognizer ?: TextRecognition.getClient(
                ChineseTextRecognizerOptions.Builder().build()
            ).also { recognizer = it }
        }

    /** 识别整图文字（按阅读顺序的文本块拼接）。失败抛异常，由调用方如实提示。 */
    suspend fun recognize(bitmap: Bitmap): String {
        requireValid(bitmap)
        return processBitmap(bitmap).text.trim()
    }

    /**
     * 从相册 Uri 识别：先在 IO 采样解码（最长边 [MAX_SIDE]）并按
     * EXIF 摆正，避免 InputImage.fromFilePath 全分辨率解码大图
     * （主线程/内存双杀）；采样路径失败时回退 fromFilePath。
     * 文件不可读时抛异常由调用方提示。
     */
    suspend fun recognize(context: Context, uri: Uri): String {
        val decoded = withContext(Dispatchers.IO) {
            runCatching { decodeSampled(context, uri) }.getOrNull()
        }
        if (decoded != null) {
            try {
                return processBitmap(decoded).text.trim()
            } finally {
                if (!decoded.isRecycled) decoded.recycle()
            }
        }
        val image = withContext(Dispatchers.IO) { InputImage.fromFilePath(context, uri) }
        return process(image).text.trim()
    }

    /** 按行返回，便于 UI 展示/用户核对。 */
    suspend fun recognizeLines(bitmap: Bitmap): List<String> {
        requireValid(bitmap)
        return processBitmap(bitmap).textBlocks
            .flatMap { block -> block.lines.map { it.text.trim() } }
            .filter { it.isNotEmpty() }
    }

    private fun requireValid(bitmap: Bitmap) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            throw IllegalArgumentException("图片无效，无法 OCR 识别")
        }
    }

    /** 降采样（Default）后识别；缩放副本用完回收，原图不动。 */
    private suspend fun processBitmap(bitmap: Bitmap): com.google.mlkit.vision.text.Text {
        val scaled = withContext(Dispatchers.Default) {
            val longSide = maxOf(bitmap.width, bitmap.height)
            if (longSide <= MAX_SIDE) null else {
                val scale = MAX_SIDE.toFloat() / longSide
                runCatching {
                    Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width * scale).toInt().coerceAtLeast(1),
                        (bitmap.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                }.getOrNull()
            }
        }
        try {
            val image = withContext(Dispatchers.Default) {
                InputImage.fromBitmap(scaled ?: bitmap, 0)
            }
            return process(image)
        } finally {
            if (scaled != null && scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    /** Uri 采样解码 + EXIF 旋转（IO 调用）。失败返回 null 走回退路径。 */
    private fun decodeSampled(context: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE && sample < 64) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        // EXIF 方向：fromFilePath 原本会处理，采样路径必须自己摆正，
        // 否则横拍照片 OCR 全错。读不到 EXIF 时按原方向。
        val rotation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                when (ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        if (rotation != 0f) {
            val matrix = Matrix().apply { postRotate(rotation) }
            val rotated = runCatching {
                Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
            }.getOrNull()
            if (rotated != null && rotated !== bmp) {
                bmp.recycle()
                bmp = rotated
            }
        }
        return bmp.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
    }

    private suspend fun process(image: InputImage): com.google.mlkit.vision.text.Text =
        // client() 首次初始化（模型加载）也在 Default，不占主线程。
        withContext(Dispatchers.Default) {
            suspendCancellableCoroutine { cont ->
            try {
                // client() 初始化失败（模型/原生库加载异常等）在此同步抛出，
                // 转成协程异常交给调用方降级提示；失败的 client 不入缓存，可重试。
                // process 本身异步执行（ML Kit 内部线程），不阻塞调用线程。
                client().process(image)
                    .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                    .addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
                    .addOnCanceledListener {
                        if (cont.isActive) {
                            cont.resumeWithException(IllegalStateException("OCR 识别被取消"))
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (cont.isActive) cont.resumeWithException(e)
            }
            }
        }

    fun close() {
        synchronized(this) {
            try {
                recognizer?.close()
            } catch (e: Throwable) {
                // 关闭失败不影响使用，下次识别重新初始化。
            } finally {
                recognizer = null
            }
        }
    }
}
