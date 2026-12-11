package com.circuitlab.app.recognition

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.circuitlab.app.ai.AIRequest
import com.circuitlab.app.ai.AIService
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * AI 视觉电路结构解析：图片 base64 + OCR 文字 -> AIService（视觉）-> JSON -> [RecognitionResult]。
 *
 * 原则（任务书/架构约定）：
 * - 只有用户主动点击解析时才发图（调用方控制），本类不自动上传；
 * - AI 未启用/无 Key 时如实失败（Result.failure），绝不编造电路；
 * - confidence < 0.8 的元件保留在模型中并写入 uncertainties，UI 必须标记请用户确认；
 * - 解析不出元件时 circuit=null + uncertainties 说明，不凑假电路。
 *
 * 不确定调用点（子任务 A 并行实现，整合时对齐）：AIService.config()/chat() 与
 * AIRequest(systemPrompt,userPrompt,jsonMode,imageBase64,imageMime) 按约定签名；
 * AIResponse 正文按 `text` 字段读取（已核对子任务 A 实现）。
 */
object AiCircuitParser {

    const val CONFIDENCE_THRESHOLD = 0.8

    private const val SYSTEM_PROMPT = """
你是初中物理电路题结构识别器。只根据图片和 OCR 文字识别电路结构，不解题、不计算。
严格只输出一个 JSON 对象，不要 Markdown 代码块，不要解释文字。格式：
{
  "problemText": "题目原文（结合 OCR 校正，读不清处用□占位）",
  "knownConditions": ["已知条件，如 电源电压6V、R1=10Ω"],
  "asked": ["所求量，如 电路电流"],
  "groundNodeId": "电源负极所在节点 id",
  "components": [
    {"id":"P","type":"POWER_SOURCE","nodeA":"pos","nodeB":"gnd","label":"电源","voltage":6,"confidence":0.95},
    {"id":"R1","type":"RESISTOR","nodeA":"pos","nodeB":"gnd","label":"R1","resistance":10,"confidence":0.9}
  ],
  "uncertainties": ["无法确定之处，如 R2 阻值看不清"]
}
type 只能取：POWER_SOURCE 电源 / SWITCH 开关 / RESISTOR 定值电阻 / LAMP 灯泡 /
RHEOSTAT 滑动变阻器 / AMMETER 电流表 / VOLTMETER 电压表 / WIRE 导线。
规则：
1. 节点 id 自行命名但必须一致：同一等电势连接点用同一 id；电源 nodeA 为正极、nodeB 为负极。
2. 参数字段按需给：resistance 电阻Ω、voltage 电源电压V、closed 开关是否闭合、
   sliderPosition 滑片位置0~1、maxResistance 变阻器最大阻值Ω、
   ratedVoltage/ratedPower 灯泡额定值。看不清的参数不要猜，填 0 并在 uncertainties 说明、降低 confidence。
3. 连接关系看不清时不要编造：降低该元件 confidence 并写入 uncertainties。
4. confidence 为 0~1 的识别把握；低于 0.8 表示需要用户确认。
"""

    /**
     * 解析一张题目图片。调用前 UI 应已取得用户主动确认（发图给 AI 服务商）。
     * @param bitmap 原图（内部压缩缩放后 base64）
     * @param ocrText 本地 OCR 文字（可为空串）
     */
    suspend fun parse(bitmap: Bitmap, ocrText: String): Result<RecognitionResult> {
        // 任何漏网异常（编码 OOM、AIService 抛错、JSON 解析等）都转 Result.failure
        // 由 UI 提示，绝不冒泡到协程闪退；外部取消必须重抛。
        return try {
            // 配置读取（加密存储首次解密）移 Default，不占主线程
            val config = withContext(Dispatchers.Default) {
                runCatching { AIService.config() }.getOrNull()
            }
                ?: return Result.failure(IllegalStateException("AI 服务未初始化，无法解析电路结构"))
            if (!config.enabled) {
                return Result.failure(IllegalStateException("AI 未启用：请先在 AI 设置中启用并配置 API Key，或手动搭建电路"))
            }
            if (config.apiKey.isBlank()) {
                return Result.failure(IllegalStateException("未配置 API Key：无法进行 AI 电路解析，不会编造识别结果"))
            }
            // 缩放+JPEG 压缩+base64 是重 CPU 活，移 Default（原在调用线程，UI 调用即卡主线程）
            val base64 = withContext(Dispatchers.Default) { bitmapToBase64Jpeg(bitmap) }
                ?: return Result.failure(IllegalStateException("图片编码失败，请换一张图片重试"))
            val userPrompt = buildString {
                appendLine("请识别图片中的初中物理电路题结构，按系统要求只输出 JSON。")
                if (ocrText.isNotBlank()) {
                    appendLine("本地 OCR 读到的文字（可能有错字，请结合图片校正）：")
                    appendLine(ocrText)
                } else {
                    appendLine("本地 OCR 未读到文字，请仅依据图片识别，读不清处如实写入 uncertainties。")
                }
            }
            val response = AIService.chat(
                AIRequest(
                    systemPrompt = SYSTEM_PROMPT,
                    userPrompt = userPrompt,
                    jsonMode = true,
                    imageBase64 = base64,
                    imageMime = "image/jpeg"
                )
            )
            return withContext(Dispatchers.Default) {
                response.mapCatching { parseJson(it.text, ocrText) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(IllegalStateException("AI 解析失败：${e.message ?: e.javaClass.simpleName}", e))
        }
    }

    /** 实现既有 [CircuitRecognizer] 契约：bytes 解码 + 本地 OCR + AI 解析；无 AI 时抛错如实失败。 */
    suspend fun recognize(imageBytes: ByteArray): RecognitionResult {
        if (imageBytes.isEmpty()) throw IllegalArgumentException("图片数据为空，无法解码")
        // 采样解码（最长边 2048）在 Default：原全分辨率 decodeByteArray
        // 在调用线程执行，大图既卡主线程又易 OOM。
        val bitmap = withContext(Dispatchers.Default) {
            try {
                decodeSampled(imageBytes)
            } catch (e: OutOfMemoryError) {
                throw IllegalArgumentException("图片过大，解码内存不足，请换一张较小的图片")
            } catch (e: IllegalArgumentException) {
                throw e
            } catch (e: Exception) {
                throw IllegalArgumentException("图片数据无法解码：${e.message ?: e.javaClass.simpleName}")
            } ?: throw IllegalArgumentException("图片数据无法解码")
        }
        val ocr = try {
            OcrEngine.recognize(bitmap)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            "" // OCR 降级：无文字时仍可让 AI 仅依据图片解析
        }
        return parse(bitmap, ocr).getOrThrow()
    }

    /**
     * AI 返回 JSON -> RecognitionResult（纯解析，可单测/复用）。
     * JSON 损坏或无有效元件时 circuit=null 并在 uncertainties 说明，不抛假成功。
     */
    fun parseJson(raw: String, ocrText: String = ""): RecognitionResult {
        val jsonText = extractJsonObject(raw)
            ?: return RecognitionResult(
                problemText = ocrText,
                knownConditions = emptyList(),
                askedQuantities = emptyList(),
                circuit = null,
                uncertainties = listOf("AI 返回内容不是有效 JSON，未能识别电路结构，请重试或手动搭建")
            )
        val root = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            return RecognitionResult(
                ocrText, emptyList(), emptyList(), null,
                listOf("AI 返回 JSON 解析失败（${e.message}），未识别电路结构")
            )
        }

        val uncertainties = stringList(root.optJSONArray("uncertainties")).toMutableList()
        val components = mutableListOf<CircuitComponent>()
        val nodeIds = linkedSetOf<String>()
        val compArr = root.optJSONArray("components") ?: JSONArray()
        for (i in 0 until compArr.length()) {
            val o = compArr.optJSONObject(i) ?: continue
            val typeName = o.optString("type").trim().uppercase()
            val type = runCatching { ComponentType.valueOf(typeName) }.getOrNull()
            if (type == null) {
                uncertainties += "有元件类型无法识别（\"$typeName\"），已跳过，请手动补上"
                continue
            }
            val id = o.optString("id").ifBlank { "C${i + 1}" }
            val a = o.optString("nodeA").trim()
            val b = o.optString("nodeB").trim()
            if (a.isBlank() || b.isBlank()) {
                uncertainties += "元件 $id 的连接节点不完整，已跳过，请手动修正连接"
                continue
            }
            val confidence = o.optDouble("confidence", 0.5).coerceIn(0.0, 1.0)
            val label = o.optString("label").ifBlank { id }
            components += CircuitComponent(
                id = id,
                type = type,
                nodeA = a,
                nodeB = b,
                label = label,
                resistance = o.optDouble("resistance", 0.0),
                voltage = o.optDouble("voltage", 0.0),
                closed = o.optBoolean("closed", true),
                sliderPosition = o.optDouble("sliderPosition", 0.5).coerceIn(0.0, 1.0),
                maxResistance = o.optDouble("maxResistance", 0.0),
                ratedVoltage = o.optDouble("ratedVoltage", 0.0),
                ratedPower = o.optDouble("ratedPower", 0.0),
                confidence = confidence
            )
            nodeIds += a; nodeIds += b
            if (confidence < CONFIDENCE_THRESHOLD) {
                uncertainties += "元件 $label（$id）识别置信度 ${"%.2f".format(confidence)} 较低，请确认其类型、连接与参数"
            }
        }

        val circuit: Circuit? = if (components.isEmpty()) {
            uncertainties += "未能识别出任何有效元件，请换清晰图片重试或手动搭建电路"
            null
        } else {
            val ground = root.optString("groundNodeId").trim().ifBlank {
                components.firstOrNull { it.type == ComponentType.POWER_SOURCE }?.nodeB
                    ?: nodeIds.first()
            }
            nodeIds += ground
            if (components.none { it.type == ComponentType.POWER_SOURCE }) {
                uncertainties += "未识别到电源，请确认图片中是否有电源或手动添加"
            }
            Circuit(nodeIds.map { CircuitNode(it) }, components, ground)
        }

        return RecognitionResult(
            problemText = root.optString("problemText").ifBlank { ocrText },
            knownConditions = stringList(root.optJSONArray("knownConditions")),
            askedQuantities = stringList(
                root.optJSONArray("asked") ?: root.optJSONArray("askedQuantities")
            ),
            circuit = circuit,
            uncertainties = uncertainties.distinct()
        )
    }

    /** bytes 采样解码至最长边 2048（调用方须在后台线程）。 */
    private fun decodeSampled(imageBytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048 && sample < 64) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts)
    }

    /**
     * 压缩到最长边 1600px 的 JPEG base64，控制请求体积。失败（含 OOM）返回 null 不闪退。
     * 同步重 CPU 函数：只能在后台线程调用（[parse] 已用 Default 包裹）。
     */
    fun bitmapToBase64Jpeg(bitmap: Bitmap, maxSide: Int = 1600, quality: Int = 85): String? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        var scaled: Bitmap? = null
        return try {
            val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height).coerceAtLeast(1))
            val target = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else bitmap
            scaled = target
            val out = ByteArrayOutputStream()
            if (!target.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                null
            } else {
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
        } catch (e: Throwable) {
            null
        } finally {
            // 只回收缩放副本，原图仍归 UI 显示/OCR 使用，不能回收。
            if (scaled != null && scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    private fun extractJsonObject(raw: String): String? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return raw.substring(start, end + 1)
    }

    private fun stringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }
    }
}
