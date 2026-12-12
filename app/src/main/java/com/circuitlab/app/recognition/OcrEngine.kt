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
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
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
 *
 * V7：图片解码统一收口到本文件（[decodeImageUri] / [decodeImageBytes]），
 * 采样 + EXIF 全方向摆正（含翻转）一处实现，分析页/解析器共用。
 * 旧版分析页自带一份无 EXIF 的解码，相册竖拍图 OCR 与发给 AI 的图都是横的，
 * 是识别失败的直接原因之一。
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
            decodeImageUri(context, uri).getOrNull()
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
            throw IllegalArgumentException("这张图打不开，换一张图试试")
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

    // ==================== 图片解码统一入口（采样 + EXIF 摆正） ====================

    /** EXIF 方向变换（纯数据，可 JVM 单测）：先翻转再旋转的等价描述。 */
    data class OrientationTransform(
        val rotationDegrees: Float,
        val flipHorizontal: Boolean,
        val flipVertical: Boolean
    ) {
        val isIdentity: Boolean
            get() = rotationDegrees == 0f && !flipHorizontal && !flipVertical
    }

    /** EXIF orientation 值 -> 变换。覆盖全部 8 个方向（含镜像），未知值按正常。 */
    fun orientationTransform(orientation: Int): OrientationTransform = when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> OrientationTransform(0f, true, false)
        ExifInterface.ORIENTATION_ROTATE_180 -> OrientationTransform(180f, false, false)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> OrientationTransform(0f, false, true)
        ExifInterface.ORIENTATION_TRANSPOSE -> OrientationTransform(90f, true, false)
        ExifInterface.ORIENTATION_ROTATE_90 -> OrientationTransform(90f, false, false)
        ExifInterface.ORIENTATION_TRANSVERSE -> OrientationTransform(270f, true, false)
        ExifInterface.ORIENTATION_ROTATE_270 -> OrientationTransform(270f, false, false)
        else -> OrientationTransform(0f, false, false)
    }

    /** 按 EXIF 方向摆正；无变换或失败返回原图，成功时回收原图返回新图。 */
    fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val t = orientationTransform(orientation)
        if (t.isIdentity) return bitmap
        val matrix = Matrix().apply {
            if (t.flipHorizontal) postScale(-1f, 1f)
            if (t.flipVertical) postScale(1f, -1f)
            if (t.rotationDegrees != 0f) postRotate(t.rotationDegrees)
        }
        val rotated = runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrNull()
        return if (rotated != null && rotated !== bitmap) {
            bitmap.recycle()
            rotated
        } else bitmap
    }

    /** 采样倍率（纯函数）：最长边压到 maxSide 内，倍率取 2 的幂、上限 64。 */
    fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        if (width <= 0 || height <= 0 || maxSide <= 0) return 1
        var sample = 1
        while (maxOf(width, height) / sample > maxSide && sample < 64) sample *= 2
        return sample
    }

    /**
     * Uri 图片采样解码 + EXIF 摆正（IO 调用）。
     * 失败分类返回 Result.failure，message 可直接展示：
     * 打不开（权限失效/文件删除）/ 格式不支持或损坏 / 内存不足。
     */
    fun decodeImageUri(context: Context, uri: Uri, maxSide: Int = MAX_SIDE): Result<Bitmap> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            val opened = context.contentResolver.openInputStream(uri)
                ?: return Result.failure(
                    IllegalArgumentException("这张图打不开，可能已经被删掉了，请重新选一张")
                )
            opened.use { BitmapFactory.decodeStream(it, null, bounds) }
        } catch (e: SecurityException) {
            return Result.failure(
                IllegalArgumentException("没拿到看这张图的许可，请重新从相册选一次")
            )
        } catch (e: FileNotFoundException) {
            return Result.failure(
                IllegalArgumentException("找不到这张图了，可能已经被删掉或挪走了，请重新选一张")
            )
        } catch (e: OutOfMemoryError) {
            return Result.failure(IllegalArgumentException("这张图太大了，换一张小一点的图试试"))
        } catch (e: Exception) {
            return Result.failure(
                IllegalArgumentException("这张图打不开，换一张图试试")
            )
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return Result.failure(
                IllegalArgumentException(
                    "这张图打不开，可能坏了，或者是手机不认识的样子，换一张普通的图片试试"
                )
            )
        }
        var sample = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        var bmp: Bitmap? = null
        while (bmp == null) {
            try {
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                bmp = context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
                if (bmp == null) {
                    return Result.failure(
                        IllegalArgumentException("这张图打不开，换一张图试试")
                    )
                }
            } catch (e: OutOfMemoryError) {
                if (sample >= 64) {
                    return Result.failure(
                        IllegalArgumentException("这张图太大了，换一张小一点的图试试")
                    )
                }
                sample *= 2
            } catch (e: SecurityException) {
                return Result.failure(
                    IllegalArgumentException("没拿到看这张图的许可，请重新从相册选一次")
                )
            } catch (e: Exception) {
                return Result.failure(
                    IllegalArgumentException("这张图打不开，换一张图试试")
                )
            }
        }
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val fixed = applyOrientation(bmp, orientation)
        return if (!fixed.isRecycled && fixed.width > 0 && fixed.height > 0) {
            Result.success(fixed)
        } else {
            Result.failure(IllegalArgumentException("这张图打不开，换一张图试试"))
        }
    }

    /** bytes 图片采样解码 + EXIF 摆正（后台线程调用），失败分类同 [decodeImageUri]。 */
    fun decodeImageBytes(imageBytes: ByteArray, maxSide: Int = MAX_SIDE): Result<Bitmap> {
        if (imageBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("这张图是空的，换一张图试试"))
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return Result.failure(
                IllegalArgumentException("这张图打不开，可能坏了，换一张普通的图片试试")
            )
        }
        var sample = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        var bmp: Bitmap? = null
        while (bmp == null) {
            try {
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                bmp = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts)
                    ?: return Result.failure(
                        IllegalArgumentException("这张图打不开，换一张图试试")
                    )
            } catch (e: OutOfMemoryError) {
                if (sample >= 64) {
                    return Result.failure(
                        IllegalArgumentException("这张图太大了，换一张小一点的图试试")
                    )
                }
                sample *= 2
            }
        }
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(imageBytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val fixed = applyOrientation(bmp, orientation)
        return if (!fixed.isRecycled && fixed.width > 0 && fixed.height > 0) {
            Result.success(fixed)
        } else {
            Result.failure(IllegalArgumentException("这张图打不开，换一张图试试"))
        }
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
                            cont.resumeWithException(IllegalStateException("已取消读题目文字"))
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
