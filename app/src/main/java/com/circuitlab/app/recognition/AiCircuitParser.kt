package com.circuitlab.app.recognition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import com.circuitlab.app.ai.AIError
import com.circuitlab.app.ai.AIRequest
import com.circuitlab.app.ai.AIService
import com.circuitlab.app.ai.extractJsonObjectText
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
 * - AI 未启用/无 Key/模型不支持图片时分类失败（Result.failure 带可展示文案），
 *   绝不编造电路，UI 同时保留手动搭建入口；
 * - confidence < 0.8 的元件保留在模型中并写入 uncertainties，UI 必须标记请用户确认；
 * - 解析不出元件时 circuit=null + parseFailed=true + uncertainties 说明，不凑假电路。
 *
 * V7 排查修复：发前视觉模型预检（默认 DeepSeek 纯文本模型带图必 400）、
 * 图片白底合成（透明 PNG 直转 JPEG 变黑底，黑线全丢）、1568px/q80 压缩与
 * 体积兜底降级、maxTokens/超时下限（防默认 1024 截断 JSON、30s 误杀）、
 * JSON 容错（代码块/解释文字/尾随逗号/字段别名/带单位字符串数值/类型同义词）。
 */
object AiCircuitParser {

    const val CONFIDENCE_THRESHOLD = 0.8

    /** 发给视觉模型的最长边：1568 为主流视觉模型内部缩放上限，再大只增体积。 */
    const val IMAGE_MAX_SIDE = 1568
    const val IMAGE_JPEG_QUALITY = 80

    /** base64 长度上限（约 5.2MB 原图），超限自动降尺寸/质量重试编码。 */
    private const val MAX_BASE64_CHARS = 7_000_000

    /** 电路 JSON 输出下限：默认配置 1024 易截断多元件电路。 */
    private const val MIN_PARSE_MAX_TOKENS = 4096

    /** 带图解析超时下限（秒）。 */
    private const val MIN_PARSE_TIMEOUT_SEC = 90L

    private const val SYSTEM_PROMPT = """
你是初中物理电路题结构识别器。只根据图片和 OCR 文字识别电路结构，不解题、不计算。
严格只输出一个 JSON 对象，不要 Markdown 代码块，不要解释文字。格式：
{
  "problemText": "题目原文（对着手机读到的文字改，读不清处用□占位）",
  "knownConditions": ["已知条件，如 电源电压6V、R1=10Ω"],
  "asked": ["所求量，如 电路电流"],
  "groundNodeId": "电源负极那头的位置名字",
  "components": [
    {"id":"P","type":"POWER_SOURCE","nodeA":"pos","nodeB":"gnd","label":"电源","voltage":6,"confidence":0.95},
    {"id":"R1","type":"RESISTOR","nodeA":"pos","nodeB":"gnd","label":"R1","resistance":10,"confidence":0.9}
  ],
  "uncertainties": ["没看清的地方，用九年级学生能懂的话写，如 R2 的电阻是多少看不清，请核对"]
}
type 只能取：POWER_SOURCE 电源 / SWITCH 开关 / RESISTOR 定值电阻 / LAMP 灯泡 /
RHEOSTAT 滑动变阻器 / AMMETER 电流表 / VOLTMETER 电压表 / WIRE 导线。
规则：
1. nodeA/nodeB 是元件两头接的位置名字，自己起名但要一致：连在一起的位置用同一个名字；电源 nodeA 是正极那头、nodeB 是负极那头。
2. 数值字段按需给纯数字（不要带单位）：resistance 电阻Ω、voltage 电源电压V、closed 开关是否合上、
   sliderPosition 滑片位置0~1、maxResistance 变阻器最大电阻Ω、
   ratedVoltage/ratedPower 灯泡正常工作时的电压/功率。看不清的数不要猜，填 0 并在 uncertainties 里说明、把 confidence 调低。
3. 线怎么接的看不清时不要编造：把该元件 confidence 调低，并写入 uncertainties。
4. confidence 是 0~1 的把握大小；低于 0.8 表示需要学生自己核对。
5. knownConditions、asked、uncertainties 是直接给九年级学生看的：用他能懂的话写，
   不要用节点、置信度、参数、拓扑这类词；单位写全，如 6V（伏特）、10Ω（欧姆）；
   uncertainties 里说清哪儿看不清、请他核对什么，不要替他猜。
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
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
                return Result.failure(
                    IllegalArgumentException("这张图打不开，重新拍一张或换一张图试试")
                )
            }
            // 配置读取（加密存储首次解密）移 Default，不占主线程
            val config = withContext(Dispatchers.Default) {
                runCatching { AIService.config() }.getOrNull()
            }
                ?: return Result.failure(
                    IllegalStateException("AI 还没准备好，先自己动手搭电路吧")
                )
            // 发前分类预检：未启用/无 Key/模型空/纯文本模型带图，不发请求直接引导。
            try {
                AIService.validateForRequest(
                    config,
                    AIRequest("", "", imageBase64 = "probe")
                )
            } catch (e: AIError) {
                return Result.failure(e)
            }
            // 缩放+白底合成+JPEG 压缩+base64 是重 CPU 活，移 Default
            val base64 = withContext(Dispatchers.Default) { bitmapToBase64Jpeg(bitmap) }
                ?: return Result.failure(
                    IllegalArgumentException("这张图没处理好，换一张图再试，或者自己动手搭电路")
                )
            val userPrompt = buildString {
                appendLine("请认出图片里这道初中物理电路题的电路是怎么接的，按系统要求只输出 JSON。")
                if (ocrText.isNotBlank()) {
                    appendLine("手机先读到的题目文字（可能有错字，请对着图片改）：")
                    appendLine(ocrText)
                } else {
                    appendLine("手机没读到文字，请只看图片认电路，读不清的地方如实写入 uncertainties。")
                }
            }
            val response = AIService.chat(
                AIRequest(
                    systemPrompt = SYSTEM_PROMPT,
                    userPrompt = userPrompt,
                    jsonMode = true,
                    imageBase64 = base64,
                    imageMime = "image/jpeg",
                    maxTokensOverride = MIN_PARSE_MAX_TOKENS,
                    timeoutSecOverride = MIN_PARSE_TIMEOUT_SEC
                )
            )
            return withContext(Dispatchers.Default) {
                response.mapCatching { parseJson(it.text, ocrText) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AIError) {
            Result.failure(e)
        } catch (e: Throwable) {
            Result.failure(
                IllegalStateException(
                    "识别没成功，换张清晰的图试试，或者自己动手搭电路",
                    e
                )
            )
        }
    }

    /** 实现既有 [CircuitRecognizer] 契约：bytes 解码（含 EXIF 摆正）+ 本地 OCR + AI 解析。 */
    suspend fun recognize(imageBytes: ByteArray): RecognitionResult {
        // 采样解码 + EXIF 在 Default：大图全分辨率解码既卡主线程又易 OOM，
        // 横拍图不摆正 OCR/AI 全错。
        val bitmap = withContext(Dispatchers.Default) {
            OcrEngine.decodeImageBytes(imageBytes).getOrThrow()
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

    // ==================== JSON 容错解析 ====================

    /**
     * AI 返回 JSON -> RecognitionResult（纯解析，可单测/复用）。
     * 容忍：Markdown 代码块、前后解释文字、尾随逗号、字段别名、带单位字符串
     * 数值（"10Ω"/"6V"）、百分比（"50%"/95）、类型同义词（BATTERY/电阻…）、
     * components 为对象表、knownConditions 为单字符串等常见模型输出变体。
     * JSON 损坏或无有效元件时 circuit=null + parseFailed=true 并说明，不抛假成功。
     */
    fun parseJson(raw: String, ocrText: String = ""): RecognitionResult {
        val jsonText = extractJsonObjectText(raw)
            ?: return RecognitionResult(
                problemText = ocrText,
                knownConditions = emptyList(),
                askedQuantities = emptyList(),
                circuit = null,
                uncertainties = listOf(
                    "识别没成功：AI 回的话没看懂。换张清晰的图试试，或者自己动手搭电路。"
                ),
                parseFailed = true
            )
        val root = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            return RecognitionResult(
                ocrText, emptyList(), emptyList(), null,
                listOf("识别没成功，换张清晰的图试试，或者自己动手搭电路"),
                parseFailed = true
            )
        }
        // 部分模型把结果包一层 {"circuit":{...}} / {"data":{...}} / {"result":{...}}
        val obj = unwrapRoot(root)

        val uncertainties = stringList(
            obj.opt("uncertainties") ?: obj.opt("uncertain") ?: obj.opt("notes")
        ).toMutableList()
        val components = mutableListOf<CircuitComponent>()
        val nodeIds = linkedSetOf<String>()
        val usedIds = mutableSetOf<String>()
        val compItems = componentItems(obj)
        for ((index, o) in compItems.withIndex()) {
            val typeRaw = firstString(o, "type", "kind", "componentType", "元件类型", "类型")
            val type = parseComponentType(typeRaw)
            if (type == null) {
                uncertainties += "有一个元件没认出来是什么，已经先跳过了，请你自己补上"
                continue
            }
            var id = firstString(o, "id", "name", "编号").ifBlank { "C${index + 1}" }
            if (id in usedIds) {
                var suffix = 2
                while ("$id-$suffix" in usedIds) suffix++
                uncertainties += "有两个元件名字重了，已经把后一个改叫「$id-$suffix」，请核对一下"
                id = "$id-$suffix"
            }
            val (a, b) = nodePair(o)
            if (a.isBlank() || b.isBlank()) {
                uncertainties += "元件 $id 两头没接完整，已经先跳过了，请你把它的线接好"
                continue
            }
            if (a == b) {
                uncertainties += "元件 $id 两头接到了同一个地方，这样它就不起作用了，线可能接错了，请核对"
            }
            usedIds += id
            val confidence = ratioValue(
                o.opt("confidence") ?: o.opt("置信度"), default = 0.5
            )
            val label = firstString(o, "label", "displayName", "名称").ifBlank { id }
            components += CircuitComponent(
                id = id,
                type = type,
                nodeA = a,
                nodeB = b,
                label = label,
                resistance = numberValue(
                    o.opt("resistance") ?: o.opt("resistanceOhm") ?: o.opt("阻值"), 0.0
                ),
                voltage = numberValue(
                    o.opt("voltage") ?: o.opt("voltageV") ?: o.opt("电压"), 0.0
                ),
                closed = booleanValue(o.opt("closed") ?: o.opt("isClosed") ?: o.opt("闭合"), true),
                sliderPosition = ratioValue(
                    o.opt("sliderPosition") ?: o.opt("slider") ?: o.opt("position"), 0.5
                ),
                maxResistance = numberValue(
                    o.opt("maxResistance") ?: o.opt("最大阻值"), 0.0
                ),
                ratedVoltage = numberValue(o.opt("ratedVoltage") ?: o.opt("额定电压"), 0.0),
                ratedPower = numberValue(o.opt("ratedPower") ?: o.opt("额定功率"), 0.0),
                confidence = confidence
            )
            nodeIds += a; nodeIds += b
            if (confidence < CONFIDENCE_THRESHOLD) {
                uncertainties += "「$label」看得不太清，请确认它是什么、线接得对不对、上面的数对不对"
            }
        }

        val circuit: Circuit? = if (components.isEmpty()) {
            uncertainties += "一个元件都没认出来，换张清晰的图试试；也可能是现在选的 AI 看不了图片。或者自己动手搭电路"
            null
        } else {
            val ground = firstString(
                obj, "groundNodeId", "groundNode", "ground", "负极节点"
            ).ifBlank {
                components.firstOrNull { it.type == ComponentType.POWER_SOURCE }?.nodeB
                    ?: nodeIds.first()
            }
            nodeIds += ground
            if (components.none { it.type == ComponentType.POWER_SOURCE }) {
                uncertainties += "没认出电源，请看图里有没有电源，没有就自己加一个"
            }
            Circuit(nodeIds.map { CircuitNode(it) }, components, ground)
        }

        return RecognitionResult(
            problemText = firstString(
                obj, "problemText", "problem", "question", "题目", "题干"
            ).ifBlank { ocrText },
            knownConditions = stringList(
                obj.opt("knownConditions") ?: obj.opt("known") ?: obj.opt("已知条件")
            ),
            askedQuantities = stringList(
                obj.opt("asked") ?: obj.opt("askedQuantities") ?: obj.opt("所求量")
            ),
            circuit = circuit,
            uncertainties = uncertainties.distinct(),
            parseFailed = circuit == null
        )
    }

    private fun unwrapRoot(root: JSONObject): JSONObject {
        if (root.has("components") || root.has("elements")) return root
        for (key in listOf("circuit", "data", "result", "recognition")) {
            val inner = root.optJSONObject(key)
            if (inner != null && (inner.has("components") || inner.has("elements"))) {
                // 外层的问题文字/不确定说明不丢：内层缺失时借用外层。
                for (k in listOf("problemText", "knownConditions", "asked", "uncertainties")) {
                    if (!inner.has(k) && root.has(k)) inner.put(k, root.opt(k))
                }
                return inner
            }
        }
        return root
    }

    /** components 可能是数组，也可能是 {id: {...}} 对象表。 */
    private fun componentItems(obj: JSONObject): List<JSONObject> {
        val raw = obj.opt("components") ?: obj.opt("elements") ?: obj.opt("元件")
        return when (raw) {
            is JSONArray -> buildList {
                for (i in 0 until raw.length()) raw.optJSONObject(i)?.let { add(it) }
            }
            is JSONObject -> buildList {
                val keys = raw.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = raw.optJSONObject(k) ?: continue
                    if (!v.has("id")) v.put("id", k)
                    add(v)
                }
            }
            else -> emptyList()
        }
    }

    /** 类型同义词映射（英文变体 + 中文），认不出返回 null 由调用方记 uncertainty。 */
    internal fun parseComponentType(raw: String): ComponentType? {
        val t = raw.trim().uppercase().replace('-', '_').replace(' ', '_')
        if (t.isEmpty()) return null
        runCatching { ComponentType.valueOf(t) }.getOrNull()?.let { return it }
        return when (t) {
            "POWER", "SOURCE", "BATTERY", "CELL", "POWER_SUPPLY", "DC_SOURCE",
            "电源", "电池", "干电池" -> ComponentType.POWER_SOURCE
            "RESISTANCE", "FIXED_RESISTOR", "电阻", "定值电阻" -> ComponentType.RESISTOR
            "BULB", "LIGHT", "LIGHT_BULB", "灯泡", "小灯泡", "电灯" -> ComponentType.LAMP
            "电键", "开关" -> ComponentType.SWITCH
            "SLIDING_RHEOSTAT", "VARIABLE_RESISTOR", "RHEOSTAT_SLIDER",
            "滑动变阻器", "变阻器" -> ComponentType.RHEOSTAT
            "电流表" -> ComponentType.AMMETER
            "电压表" -> ComponentType.VOLTMETER
            "导线", "连接线" -> ComponentType.WIRE
            else -> null
        }
    }

    /** 节点对：nodeA/nodeB、a/b、from/to、start/end、nodes[2]、terminals[2]。 */
    private fun nodePair(o: JSONObject): Pair<String, String> {
        val a = firstString(o, "nodeA", "a", "from", "start", "node1", "terminalA", "一端")
        val b = firstString(o, "nodeB", "b", "to", "end", "node2", "terminalB", "另一端")
        if (a.isNotBlank() && b.isNotBlank()) return a to b
        for (key in listOf("nodes", "terminals", "连接节点")) {
            val arr = o.optJSONArray(key)
            if (arr != null && arr.length() >= 2) {
                val x = arr.optString(0).trim()
                val y = arr.optString(1).trim()
                if (x.isNotBlank() && y.isNotBlank()) return x to y
            }
        }
        return a to b
    }

    private fun firstString(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.opt(k) ?: continue
            val s = when (v) {
                is String -> v.trim()
                is Number, is Boolean -> v.toString()
                else -> ""
            }
            if (s.isNotBlank() && s != "null") return s
        }
        return ""
    }

    /**
     * 数值容错：数字原样；字符串提取首个数字（"10Ω"→10、"6V"→6、"约20欧"→20、
     * "1.5kΩ"→1500、"2MΩ"→2000000）；解析不了用默认值，绝不编造。
     */
    internal fun numberValue(raw: Any?, default: Double): Double {
        val v = when (raw) {
            null, JSONObject.NULL -> return default
            is Number -> raw.toDouble()
            is String -> parseNumberString(raw) ?: return default
            else -> return default
        }
        return if (v.isFinite()) v else default
    }

    private fun parseNumberString(s: String): Double? {
        val trimmed = s.trim()
        if (trimmed.isEmpty()) return null
        val match = Regex("[-+]?\\d+(\\.\\d+)?([eE][-+]?\\d+)?").find(trimmed) ?: return null
        var value = match.value.toDoubleOrNull() ?: return null
        val rest = trimmed.substring(match.range.last + 1).trimStart()
        value *= when {
            rest.startsWith("kΩ") || rest.startsWith("KΩ") || rest.startsWith("千欧") -> 1_000.0
            rest.startsWith("MΩ") || rest.startsWith("兆欧") -> 1_000_000.0
            rest.startsWith("mA") || rest.startsWith("毫安") -> 0.001
            rest.startsWith("mV") || rest.startsWith("毫伏") -> 0.001
            else -> 1.0
        }
        return value
    }

    /** 0~1 比例容错："50%"→0.5、95→0.95、"0.9"→0.9，钳制 0..1。 */
    internal fun ratioValue(raw: Any?, default: Double): Double {
        val isPercent = raw is String && raw.contains('%')
        var v = numberValue(raw, default)
        if (isPercent || v > 1.0) v /= 100.0
        return v.coerceIn(0.0, 1.0)
    }

    /** 布尔容错：true/false、"true"/"闭合"/"closed"/1、"断开"/"open"/0。 */
    internal fun booleanValue(raw: Any?, default: Boolean): Boolean = when (raw) {
        null, JSONObject.NULL -> default
        is Boolean -> raw
        is Number -> raw.toDouble() != 0.0
        is String -> when (raw.trim().lowercase()) {
            "true", "1", "yes", "closed", "close", "on", "闭合", "合上", "接通" -> true
            "false", "0", "no", "open", "off", "断开", "打开", "断路" -> false
            else -> default
        }
        else -> default
    }

    /** 字符串列表容错：数组（元素可为对象取 text/value）、单字符串按分隔符拆。 */
    private fun stringList(raw: Any?): List<String> = when (raw) {
        null, JSONObject.NULL -> emptyList()
        is JSONArray -> buildList {
            for (i in 0 until raw.length()) {
                when (val item = raw.opt(i)) {
                    is String -> item.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                    is JSONObject -> firstString(item, "text", "value", "content", "name")
                        .takeIf { it.isNotEmpty() }?.let { add(it) }
                    is Number -> add(item.toString())
                    else -> Unit
                }
            }
        }
        is String -> raw.split(Regex("[；;\\n]"))
            .map { it.trim() }.filter { it.isNotEmpty() }
        else -> emptyList()
    }

    // ==================== 图片预处理 ====================

    /**
     * 压缩到最长边 [IMAGE_MAX_SIDE] 的 JPEG base64（mime 恒为 image/jpeg，
     * 与实际编码一致）。透明图先白底合成（否则 JPEG 黑底吞黑线）；
     * 体积超限自动降尺寸/质量重试。失败（含 OOM）返回 null 不闪退。
     * 同步重 CPU 函数：只能在后台线程调用（[parse] 已用 Default 包裹）。
     */
    fun bitmapToBase64Jpeg(
        bitmap: Bitmap,
        maxSide: Int = IMAGE_MAX_SIDE,
        quality: Int = IMAGE_JPEG_QUALITY
    ): String? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        // 逐级降级：1568/q80 -> 1280/q70 -> 1024/q60，直到体积达标。
        val attempts = listOf(
            maxSide to quality,
            minOf(maxSide, 1280) to minOf(quality, 70),
            minOf(maxSide, 1024) to minOf(quality, 60)
        ).distinct()
        var last: String? = null
        for ((side, q) in attempts) {
            val encoded = encodeOnce(bitmap, side, q) ?: return last
            last = encoded
            if (encoded.length <= MAX_BASE64_CHARS) return encoded
        }
        return last
    }

    private fun encodeOnce(bitmap: Bitmap, maxSide: Int, quality: Int): String? {
        var scaled: Bitmap? = null
        var flattened: Bitmap? = null
        return try {
            val scale = minOf(
                1f,
                maxSide.toFloat() / maxOf(bitmap.width, bitmap.height).coerceAtLeast(1)
            )
            val target = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else bitmap
            scaled = target
            // 透明像素直转 JPEG 会变黑：电路图多为白底黑线，先合成到白底。
            val toEncode = if (target.hasAlpha()) {
                val flat = Bitmap.createBitmap(
                    target.width, target.height, Bitmap.Config.ARGB_8888
                )
                Canvas(flat).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(target, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
                }
                flattened = flat
                flat
            } else target
            val out = ByteArrayOutputStream()
            if (!toEncode.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                null
            } else {
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
        } catch (e: Throwable) {
            null
        } finally {
            // 只回收自建副本，原图仍归 UI 显示/OCR 使用，不能回收。
            if (flattened != null && flattened !== bitmap && !flattened.isRecycled) {
                flattened.recycle()
            }
            if (scaled != null && scaled !== bitmap && scaled !== flattened &&
                !scaled.isRecycled
            ) {
                scaled.recycle()
            }
        }
    }
}
