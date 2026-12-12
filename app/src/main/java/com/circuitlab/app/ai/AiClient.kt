package com.circuitlab.app.ai

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * AI 调用层：照搬英语助手（AIModels.kt）改包名，去掉英语专用 prompts，
 * 新增图片输入（电路题拍照识别用）。各 provider 图片字段按官方规范：
 * - OpenAI 兼容（含豆包/火山方舟、DeepSeek 入口）：user content 数组 +
 *   {"type":"image_url","image_url":{"url":"data:<mime>;base64,<...>"}}
 * - Gemini：contents[].parts[] + {"inlineData":{"mimeType":...,"data":...}}，
 *   系统提示走 systemInstruction（旧版拼进 user 文本，指令权重低且易被忽略）
 * - Claude：content 数组 + {"type":"image","source":{"type":"base64",
 *   "media_type":...,"data":...}}；temperature 官方上限 1.0，须钳制
 *
 * V7 全链路排查修复要点：
 * - OkHttp 默认 read/write 超时仅 10s，旧版只设 callTimeout 不覆盖读超时，
 *   视觉请求服务端思考 >10s 必 SocketTimeout —— 这是「上传识别不成功」主因之一。
 * - 已知纯文本模型（默认 DeepSeek deepseek-chat）带图发前拦截，引导换视觉模型。
 * - HTTP 错误读取并摘要服务端 error.message（脱敏截断），不再笼统 400。
 * - 响应解析容错：content 数组/refusal、Gemini thought 分片与安全拦截、
 *   Claude 多 text 块、截断（finish/stop reason）明确报错。
 *
 * @param imageBase64 图片 base64（不含 data: 前缀）；null 表示纯文本请求
 * @param imageMime 图片 MIME，如 image/jpeg / image/png
 * @param maxTokensOverride 本次请求的输出上限下限覆盖（如电路 JSON 需更大，
 *        防默认 1024 截断）；null 用配置值
 * @param maxTokensCap 本次请求的输出上限封顶（对话/讲解防长篇大论，
 *        压低用户配置）；null 不封顶。与下限覆盖同时给时封顶优先
 * @param timeoutSecOverride 本次请求超时下限覆盖（如带图需更久）；null 用配置值
 */
data class AIRequest(
    val systemPrompt: String,
    val userPrompt: String,
    val jsonMode: Boolean = true,
    val imageBase64: String? = null,
    val imageMime: String = "image/jpeg",
    val maxTokensOverride: Int? = null,
    val maxTokensCap: Int? = null,
    val timeoutSecOverride: Long? = null
) {
    val hasImage: Boolean get() = !imageBase64.isNullOrBlank()
}

data class AIResponse(val text: String, val model: String)

/**
 * AI 错误分类，UI 按 message 直接展示，必须能区分：
 * 未启用 / 没配 Key / 配置错误 / 模型不支持图片 / 网络 / 超时 /
 * HTTP 状态码+服务端摘要 / 响应解析失败 / 限流。
 * message 不含 API Key 与完整响应体；服务端摘要经 [sanitizeServerMessage] 脱敏截断。
 */
sealed class AIError(message: String) : Exception(message) {
    class Disabled : AIError("AI 未启用：请在「AI 设置」中开启，或手动搭建电路")
    class NoKey : AIError("AI 配置不完整：请在「AI 设置」中补全配置，或手动搭建电路")
    class InvalidConfig(msg: String) : AIError(msg)
    class VisionUnsupported(msg: String) : AIError(msg)
    class Network(msg: String) : AIError(msg)
    class Timeout(msg: String = "请求超时：请检查网络后重试，或手动搭建电路") :
        AIError(msg)
    class Http(val code: Int, msg: String, val serverMessage: String? = null) :
        AIError(msg)
    class Parse(msg: String) : AIError(msg)
    class RateLimited : AIError("请求过于频繁，请稍后重试")
    class Unexpected(msg: String) : AIError(msg)
}

interface AIProvider {
    suspend fun chat(config: AIConfig, request: AIRequest): AIResponse
}

/** 本次请求实际生效配置：覆盖值只抬下限不压低用户配置，数值再钳制。 */
internal fun AIConfig.effectiveFor(request: AIRequest): AIConfig {
    val base = sanitized()
    return base.copy(
        maxTokens = minOf(
            maxOf(base.maxTokens, request.maxTokensOverride ?: 0),
            request.maxTokensCap ?: Int.MAX_VALUE
        ).coerceIn(AIConfig.MIN_MAX_TOKENS, AIConfig.MAX_MAX_TOKENS),
        timeoutSec = maxOf(
            base.timeoutSec,
            request.timeoutSecOverride ?: 0L,
            // 带图请求服务端处理普遍 >30s，超时下限 60s 防默认 30s 误杀。
            if (request.hasImage) MIN_IMAGE_TIMEOUT_SEC else 0L
        ).coerceIn(AIConfig.MIN_TIMEOUT_SEC, AIConfig.MAX_TIMEOUT_SEC)
    )
}

internal const val MIN_IMAGE_TIMEOUT_SEC = 60L

/** 模型名作为单个路径段编码，防自定义模型名里的 / ? # 等破坏 URL 结构。 */
private fun encodePathSegment(segment: String): String {
    val sb = StringBuilder()
    for (ch in segment) {
        when {
            ch.isLetterOrDigit() || ch in "-._~" -> sb.append(ch)
            else -> ch.toString().toByteArray(Charsets.UTF_8)
                .forEach { sb.append("%%%02X".format(it)) }
        }
    }
    return sb.toString()
}

private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

/** 响应体读取上限，防异常/恶意端点返回超大内容撑爆内存。 */
private const val MAX_RESPONSE_BYTES = 1024L * 1024L

/** 错误响应体只读前 16KB 提取摘要，足够定位问题。 */
private const val MAX_ERROR_BYTES = 16L * 1024L

private fun post(
    client: OkHttpClient,
    url: String,
    headers: Map<String, String>,
    body: JSONObject,
    config: AIConfig,
    request: AIRequest
): String {
    val httpUrl = url.toHttpUrlOrNull()
        ?: throw AIError.InvalidConfig("Base URL 无效，请在「AI 设置」中检查")
    validateHttpUrl(httpUrl)?.let { throw AIError.InvalidConfig("Base URL 无效，请在「AI 设置」中检查") }
    val builder = Request.Builder().url(httpUrl).post(body.toString().toRequestBody(JSON_MEDIA))
    headers.forEach { (k, v) -> builder.addHeader(k, v) }
    client.newCall(builder.build()).execute().use { response ->
        if (!response.isSuccessful) {
            val serverMessage = readErrorSummary(response.body)
            throw AIError.Http(
                response.code,
                httpErrorMessage(response.code, serverMessage, config, request),
                serverMessage
            )
        }
        val responseBody = response.body ?: throw AIError.Parse("AI 无响应，请重试")
        val source = responseBody.source()
        // 先请求上限+1 字节，超限直接判失败，不把整包读进内存。
        source.request(MAX_RESPONSE_BYTES + 1)
        if (source.buffer.size > MAX_RESPONSE_BYTES) {
            throw AIError.Parse("AI 响应过长，读取未完成，请重试")
        }
        return source.buffer.readUtf8()
    }
}

/** 读错误体并提取服务端摘要；读不到/解析不了返回 null（只报状态码分类）。 */
private fun readErrorSummary(body: okhttp3.ResponseBody?): String? {
    if (body == null) return null
    return runCatching {
        val source = body.source()
        source.request(MAX_ERROR_BYTES)
        val text = source.buffer.readUtf8()
        extractServerErrorMessage(text)
    }.getOrNull()
}

/**
 * 从各 provider 错误体提取 message：
 * OpenAI/豆包/DeepSeek {"error":{"message":...}}、Gemini {"error":{"message":...}}、
 * Claude {"error":{"message":...}}、以及 {"message":...}/{"detail":...} 等变体。
 * 纯函数（org.json），可 JVM 单测。
 */
internal fun extractServerErrorMessage(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val json = runCatching { JSONObject(trimmed) }.getOrNull()
        ?: return sanitizeServerMessage(trimmed)
    val candidates = listOfNotNull(
        json.optJSONObject("error")?.optString("message"),
        json.optJSONObject("error")?.optString("msg"),
        json.optString("message").takeIf { it.isNotBlank() },
        json.optString("error_description").takeIf { it.isNotBlank() },
        json.optString("detail").takeIf { it.isNotBlank() },
        json.optString("msg").takeIf { it.isNotBlank() },
        json.optString("error").takeIf { it.isNotBlank() && !it.startsWith("{") }
    )
    return candidates.firstOrNull { it.isNotBlank() }?.let { sanitizeServerMessage(it) }
}

/** 服务端摘要脱敏：去控制字符/换行、抹掉疑似 Key、截断 180 字，防原文进 UI。 */
internal fun sanitizeServerMessage(raw: String): String? {
    var s = raw.replace(Regex("[\\u0000-\\u001F\\u007F]"), " ")
        .replace(Regex("\\s+"), " ").trim()
    // 抹掉疑似密钥串（sk-…、Bearer …、长十六进制/base64 串）
    s = s.replace(Regex("(?i)(sk-[A-Za-z0-9_\\-]{8,}|bearer\\s+\\S+|api[_-]?key\\s*[:=]\\s*\\S+)"), "***")
    if (s.isEmpty()) return null
    return if (s.length > 180) s.take(180) + "…" else s
}

/** HTTP 错误分类文案：状态码含义 + 服务端摘要 + 针对性引导（纯函数可单测）。 */
internal fun httpErrorMessage(
    code: Int,
    serverMessage: String?,
    config: AIConfig,
    request: AIRequest
): String {
    val base = when (code) {
        400 -> when {
            request.hasImage && VisionSupport.looksLikeVisionRejection(serverMessage) ->
                "当前模型不支持图像输入。" +
                    VisionSupport.suggestions(config.provider)
            request.hasImage ->
                "发送失败，可能是当前模型不支持图像输入。" +
                    VisionSupport.suggestions(config.provider) + "。也可先手动搭建电路。"
            else -> "发送失败，请在「AI 设置」中检查配置后重试"
        }
        401, 403 -> "API Key 无效或服务未开通：请在「AI 设置」中检查"
        404 -> "未找到该 AI 服务（HTTP 404）：请在「AI 设置」中检查 Base URL 与模型名称"
        408 -> "请求超时，请检查网络后重试"
        413 -> "图片过大（HTTP 413），请选择较小的图片重试"
        422 -> "请求内容被拒绝，请在「AI 设置」中检查配置后重试"
        429 -> "请求过于频繁或额度已用完（HTTP 429）：请稍后重试，或在「AI 设置」中查看额度"
        in 500..599 -> "AI 服务暂时异常，请稍后重试"
        else -> "发送失败，请重试；仍失败请在「AI 设置」中检查配置"
    }
    return base
}

private fun clientFor(config: AIConfig, request: AIRequest): OkHttpClient {
    val timeout = config.effectiveFor(request).timeoutSec
    return OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        // 关键修复：OkHttp 默认 read/write 均为 10s，只设 callTimeout 不会延长
        // 读超时，视觉/长文本生成 >10s 必失败。读写超时须与配置超时对齐。
        .readTimeout(timeout, TimeUnit.SECONDS)
        .writeTimeout(maxOf(30L, timeout), TimeUnit.SECONDS)
        .callTimeout(timeout + 15, TimeUnit.SECONDS)
        .build()
}

/** 解析响应 JSON；失败只报分类，不把原文带进异常 message。 */
private fun parseResponse(raw: String, extract: (JSONObject) -> AIResponse): AIResponse =
    try {
        extract(JSONObject(raw))
    } catch (e: AIError) {
        throw e
    } catch (e: Exception) {
        throw AIError.Parse("AI 响应无法解析，请重试")
    }

/** 200 响应里也可能藏 error 对象（部分兼容端点），先统一拦截。 */
private fun throwIfErrorBody(j: JSONObject) {
    val err = j.optJSONObject("error") ?: return
    val msg = err.optString("message").takeIf { it.isNotBlank() }
        ?: err.optString("msg").takeIf { it.isNotBlank() }
    if (msg != null) {
        throw AIError.Parse("AI 服务拒绝了本次请求，请重试；仍失败请在「AI 设置」中检查配置")
    }
}

// ==================== 请求构造（纯函数，JVM 单测覆盖各 provider 图片字段） ====================

/** OpenAI 推理系（o1/o3/o4/gpt-5）拒绝 max_tokens 与非默认 temperature。 */
internal fun isOpenAiReasoningModel(model: String): Boolean {
    val m = model.trim().lowercase()
    return Regex("^(o1|o3|o4)(-|$)").containsMatchIn(m) || m.startsWith("gpt-5")
}

internal fun buildOpenAiBody(config: AIConfig, request: AIRequest): JSONObject {
    val eff = config.effectiveFor(request)
    val userContent: Any = if (!request.hasImage) {
        request.userPrompt
    } else {
        JSONArray()
            .put(JSONObject().put("type", "text").put("text", request.userPrompt))
            .put(
                JSONObject().put("type", "image_url").put(
                    "image_url",
                    JSONObject().put(
                        "url",
                        "data:${request.imageMime};base64,${request.imageBase64}"
                    )
                )
            )
    }
    val body = JSONObject()
        .put("model", config.model.trim())
        .put(
            "messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", request.systemPrompt))
                .put(JSONObject().put("role", "user").put("content", userContent))
        )
    if (isOpenAiReasoningModel(config.model)) {
        body.put("max_completion_tokens", eff.maxTokens)
        // 推理系只接受默认 temperature，显式传 0.3 会 400，故省略。
    } else {
        body.put("temperature", eff.temperature)
        body.put("max_tokens", eff.maxTokens)
    }
    // 不加 response_format=json_object：豆包视觉等部分兼容端点不支持该字段会整单 400，
    // JSON 约束靠提示词 + 解析端容错（见 AiCircuitParser）。
    return body
}

internal fun buildGeminiBody(config: AIConfig, request: AIRequest): JSONObject {
    val eff = config.effectiveFor(request)
    val parts = JSONArray()
    if (request.hasImage) {
        // 图片在前、文字在后为官方示例顺序。
        parts.put(
            JSONObject().put(
                "inlineData",
                JSONObject()
                    .put("mimeType", request.imageMime)
                    .put("data", request.imageBase64)
            )
        )
    }
    val isGemini = config.model.trim().lowercase().startsWith("gemini")
    // Gemma 等非 Gemini 模型不支持 systemInstruction，回退拼进 user 文本。
    val userText = if (isGemini) request.userPrompt
    else request.systemPrompt + "\n" + request.userPrompt
    parts.put(JSONObject().put("text", userText))
    val body = JSONObject()
        .put(
            "contents", JSONArray().put(
                JSONObject().put("role", "user").put("parts", parts)
            )
        )
        .put(
            "generationConfig", JSONObject()
                .put("temperature", eff.temperature)
                .put("maxOutputTokens", eff.maxTokens)
                .put("responseMimeType", if (request.jsonMode) "application/json" else "text/plain")
        )
    if (isGemini && request.systemPrompt.isNotBlank()) {
        body.put(
            "systemInstruction",
            JSONObject().put(
                "parts", JSONArray().put(JSONObject().put("text", request.systemPrompt))
            )
        )
    }
    return body
}

internal fun buildClaudeBody(config: AIConfig, request: AIRequest): JSONObject {
    val eff = config.effectiveFor(request)
    val userContent: Any = if (!request.hasImage) {
        request.userPrompt
    } else {
        JSONArray()
            .put(
                JSONObject().put("type", "image").put(
                    "source",
                    JSONObject()
                        .put("type", "base64")
                        .put("media_type", request.imageMime)
                        .put("data", request.imageBase64)
                )
            )
            .put(JSONObject().put("type", "text").put("text", request.userPrompt))
    }
    return JSONObject()
        .put("model", config.model.trim())
        .put("max_tokens", eff.maxTokens)
        // Claude 官方 temperature 范围 0..1，配置允许到 2.0，不钳制必 400。
        .put("temperature", eff.temperature.coerceIn(0.0, 1.0))
        .put("system", request.systemPrompt)
        .put(
            "messages", JSONArray().put(
                JSONObject().put("role", "user").put("content", userContent)
            )
        )
}

// ==================== 响应解析（纯函数，容错各 provider 结构变体） ====================

internal fun parseOpenAiResponse(j: JSONObject, fallbackModel: String): AIResponse {
    throwIfErrorBody(j)
    val choice = j.optJSONArray("choices")?.optJSONObject(0)
        ?: throw AIError.Parse("AI 无响应，请重试")
    val message = choice.optJSONObject("message")
        ?: throw AIError.Parse("AI 无响应，请重试")
    val refusal = message.optString("refusal").takeIf { it.isNotBlank() }
    val content = message.opt("content")
    val text = when (content) {
        is String -> content
        is JSONArray -> buildString {
            for (i in 0 until content.length()) {
                val part = content.optJSONObject(i) ?: continue
                if (part.optString("type") in setOf("text", "output_text", "")) {
                    append(part.optString("text"))
                }
            }
        }
        else -> ""
    }
    if (text.isBlank()) {
        when {
            refusal != null -> throw AIError.Parse(
                "AI 拒绝处理该题目，请更换图片重试，或手动搭建电路"
            )
            choice.optString("finish_reason") == "length" -> throw AIError.Parse(
                "AI 输出被截断：请在「AI 设置」中调大最大输出长度（Max Tokens）后重试"
            )
            else -> throw AIError.Parse("AI 无响应，请重试")
        }
    }
    return AIResponse(text, j.optString("model", fallbackModel))
}

internal fun parseGeminiResponse(j: JSONObject, fallbackModel: String): AIResponse {
    throwIfErrorBody(j)
    val blockReason = j.optJSONObject("promptFeedback")?.optString("blockReason")
        ?.takeIf { it.isNotBlank() }
    val candidate = j.optJSONArray("candidates")?.optJSONObject(0)
    if (candidate == null) {
        throw AIError.Parse(
            if (blockReason != null) "AI 拒绝处理该图片，请更换清晰图片重试"
            else "AI 无响应，请重试"
        )
    }
    val respParts = candidate.optJSONObject("content")?.optJSONArray("parts")
    val text = buildString {
        if (respParts != null) {
            for (i in 0 until respParts.length()) {
                val part = respParts.optJSONObject(i) ?: continue
                // thought 分片是思考摘要，混入会污染 JSON，必须跳过。
                if (part.optBoolean("thought", false)) continue
                append(part.optString("text"))
            }
        }
    }
    if (text.isBlank()) {
        when (candidate.optString("finishReason")) {
            "MAX_TOKENS" -> throw AIError.Parse(
                "AI 输出被截断：请在「AI 设置」中调大最大输出长度（Max Tokens）后重试"
            )
            "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST" -> throw AIError.Parse(
                "AI 拒绝处理该图片，请更换清晰图片重试"
            )
            else -> throw AIError.Parse("AI 无响应，请重试")
        }
    }
    return AIResponse(text, fallbackModel)
}

internal fun parseClaudeResponse(j: JSONObject, fallbackModel: String): AIResponse {
    throwIfErrorBody(j)
    val blocks = j.optJSONArray("content")
        ?: throw AIError.Parse("AI 无响应，请重试")
    val text = buildString {
        for (i in 0 until blocks.length()) {
            val block = blocks.optJSONObject(i) ?: continue
            if (block.optString("type") == "text") append(block.optString("text"))
        }
    }
    if (text.isBlank()) {
        if (j.optString("stop_reason") == "max_tokens") {
            throw AIError.Parse("AI 输出被截断：请在「AI 设置」中调大最大输出长度（Max Tokens）后重试")
        }
        throw AIError.Parse("AI 无响应，请重试")
    }
    return AIResponse(text, j.optString("model", fallbackModel))
}

class OpenAICompatibleProvider : AIProvider {
    override suspend fun chat(config: AIConfig, request: AIRequest): AIResponse {
        val raw = post(
            clientFor(config, request),
            config.baseUrl.trim().trimEnd('/') + "/chat/completions",
            mapOf("Authorization" to "Bearer ${config.apiKey.trim()}"),
            buildOpenAiBody(config, request),
            config, request
        )
        return parseResponse(raw) { parseOpenAiResponse(it, config.model) }
    }
}

class GeminiProvider : AIProvider {
    override suspend fun chat(config: AIConfig, request: AIRequest): AIResponse {
        val raw = post(
            clientFor(config, request),
            config.baseUrl.trim().trimEnd('/') +
                "/models/${encodePathSegment(config.model.trim())}:generateContent",
            mapOf("x-goog-api-key" to config.apiKey.trim()),
            buildGeminiBody(config, request),
            config, request
        )
        return parseResponse(raw) { parseGeminiResponse(it, config.model) }
    }
}

class ClaudeProvider : AIProvider {
    override suspend fun chat(config: AIConfig, request: AIRequest): AIResponse {
        val raw = post(
            clientFor(config, request),
            config.baseUrl.trim().trimEnd('/') + "/messages",
            mapOf("x-api-key" to config.apiKey.trim(), "anthropic-version" to "2023-06-01"),
            buildClaudeBody(config, request),
            config, request
        )
        return parseResponse(raw) { parseClaudeResponse(it, config.model) }
    }
}

object AIResultParser {
    /**
     * 从模型回复提取第一个可解析的 JSON 对象：剥 Markdown 代码块、
     * 容忍前后解释文字与尾随逗号。找不到返回 null（调用方明确报错，不编造）。
     */
    fun extractJson(text: String): JSONObject? =
        extractJsonObjectText(text)?.let { runCatching { JSONObject(it) }.getOrNull() }
}

/**
 * 平衡括号扫描提取 JSON 对象文本（纯函数）：逐个 '{' 起点做带字符串/转义
 * 感知的平衡扫描，候选须能被 JSONObject 解析才接受；修复尾随逗号。
 * 旧版 indexOf('{')..lastIndexOf('}') 在解释文字含花括号时必坏。
 */
internal fun extractJsonObjectText(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    var from = 0
    while (true) {
        val start = text.indexOf('{', from)
        if (start < 0) return null
        val end = balancedObjectEnd(text, start)
        if (end > start) {
            val candidate = repairTrailingCommas(text.substring(start, end + 1))
            if (runCatching { JSONObject(candidate) }.isSuccess) return candidate
        }
        from = start + 1
    }
}

private fun balancedObjectEnd(text: String, start: Int): Int {
    var depth = 0
    var inString = false
    var escaped = false
    for (i in start until text.length) {
        val ch = text[i]
        if (inString) {
            when {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }
        } else when (ch) {
            '"' -> inString = true
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) return i
            }
        }
    }
    return -1
}

/** 去掉字符串外的尾随逗号（",}" / ",]"），模型输出常见小毛病。 */
internal fun repairTrailingCommas(json: String): String {
    val sb = StringBuilder(json.length)
    var inString = false
    var escaped = false
    for (i in json.indices) {
        val ch = json[i]
        if (inString) {
            sb.append(ch)
            when {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }
        } else if (ch == '"') {
            inString = true
            sb.append(ch)
        } else if (ch == ',') {
            var j = i + 1
            while (j < json.length && json[j].isWhitespace()) j++
            if (j < json.length && (json[j] == '}' || json[j] == ']')) {
                // 尾随逗号：丢弃
            } else sb.append(ch)
        } else sb.append(ch)
    }
    return sb.toString()
}

object AIService {
    @Volatile
    private var app: Context? = null

    private val mutex = Mutex()

    /** 有界 LRU 结果缓存（最多 64 条），防长时间运行无界增长。 */
    private val cache: MutableMap<String, AIResponse> = Collections.synchronizedMap(
        object : LinkedHashMap<String, AIResponse>(64, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, AIResponse>
            ): Boolean = size > MAX_CACHE_ENTRIES
        }
    )

    private var lastCall = 0L

    fun init(context: Context) {
        app = context.applicationContext
    }

    fun config(): AIConfig =
        AIConfigStore(app ?: throw IllegalStateException("AI 尚未配置完成，请先手动搭建电路")).load()

    private fun provider(c: AIConfig): AIProvider = when (c.provider) {
        AIProviderType.GEMINI -> GeminiProvider()
        AIProviderType.CLAUDE -> ClaudeProvider()
        else -> OpenAICompatibleProvider()
    }

    /**
     * 发前配置校验（分类报错，纯逻辑）：未启用/无 Key/模型空/Base URL 不合法/
     * 已知纯文本模型带图。chat 与解析层共用，UI 拿到即是可展示文案。
     */
    internal fun validateForRequest(c: AIConfig, request: AIRequest) {
        if (!c.enabled) throw AIError.Disabled()
        if (c.apiKey.isBlank()) throw AIError.NoKey()
        if (c.model.isBlank()) throw AIError.InvalidConfig(
            "AI 配置不完整：请在「AI 设置」中补全，或手动搭建电路"
        )
        validateBaseUrl(c.baseUrl)?.let { throw AIError.InvalidConfig("AI 配置有误：请在「AI 设置」中检查，或手动搭建电路") }
        if (request.hasImage) {
            VisionSupport.blockMessage(c.provider, c.model, c.baseUrl)
                ?.let { throw AIError.VisionUnsupported(it) }
        }
    }

    /**
     * 缓存键含 provider+baseUrl+model+temperature+maxTokens+jsonMode+提示词
     * +图片哈希：改配置/换图片后旧结果不会串用。
     */
    private fun cacheKey(c: AIConfig, request: AIRequest): String {
        val eff = c.effectiveFor(request)
        val imageDigest = request.imageBase64
            ?.takeIf { it.isNotBlank() }
            ?.let {
                MessageDigest.getInstance("SHA-256")
                    .digest(it.toByteArray(Charsets.UTF_8))
                    .joinToString("") { b -> "%02x".format(b) }
            } ?: ""
        val material = listOf(
            c.provider.name, c.baseUrl.trim(), c.model.trim(),
            eff.temperature.toString(), eff.maxTokens.toString(),
            request.jsonMode.toString(), request.systemPrompt, request.userPrompt,
            request.imageMime, imageDigest
        ).joinToString("\u0001")
        return MessageDigest.getInstance("SHA-256")
            .digest(material.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    suspend fun chat(request: AIRequest): Result<AIResponse> {
        // 不用 runCatching 包整段：外部取消（CancellationException）必须重抛，
        // 否则 aiJob.cancel() 会被吞掉、过期请求继续跑。
        var attemptedConfig: AIConfig? = null
        return try {
            // 配置解密 + 缓存键 SHA-256（图片 base64 可达 MB 级）移 Default
            val c = withContext(Dispatchers.Default) { config() }
            validateForRequest(c, request)
            val key = withContext(Dispatchers.Default) { cacheKey(c, request) }
            // 缓存命中未发请求，不计本地用量。
            cache[key]?.let { return Result.success(it) }
            attemptedConfig = c
            mutex.withLock {
                val wait = 1000 - (System.currentTimeMillis() - lastCall)
                if (wait > 0) delay(wait)
                lastCall = System.currentTimeMillis()
            }
            // 带图请求单次可达 90s，重试次数压到 1 次防用户干等数分钟；
            // 纯文本保留 2 次重试。读超时（SocketTimeout）重试无意义，直接报超时。
            val maxRetries = if (request.hasImage) 1 else 2
            var attempt = 0
            while (true) {
                try {
                    val result = withTimeout(c.effectiveFor(request).timeoutSec * 1000 + 20_000) {
                        withContext(Dispatchers.IO) { provider(c).chat(c, request) }
                    }
                    cache[key] = result
                    recordUsage(c, true, request, result.text.length)
                    return Result.success(result)
                } catch (e: TimeoutCancellationException) {
                    throw AIError.Timeout()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AIError.Http) {
                    if (e.code == 429) throw AIError.RateLimited()
                    if (e.code >= 500 && attempt < maxRetries) {
                        attempt++
                        delay(500L * attempt)
                    } else throw e
                } catch (e: AIError) {
                    throw e
                } catch (e: SocketTimeoutException) {
                    throw AIError.Timeout()
                } catch (e: IOException) {
                    if (attempt < maxRetries) {
                        attempt++
                        delay(500L * attempt)
                    } else throw AIError.Network(networkCategory(e))
                } catch (e: Exception) {
                    // 非网络异常不再伪装成「网络请求失败」，保留类型便于定位。
                    throw AIError.Unexpected(
                        "AI 请求失败，请重试；仍失败请在「AI 设置」中检查配置，或手动搭建电路"
                    )
                }
            }
            @Suppress("UNREACHABLE_CODE")
            throw AIError.Network("网络连接失败，请检查后重试")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 真发过请求才记失败（未启用/无 Key/配置错误不算调用）。
            attemptedConfig?.let { recordUsage(it, false, request, 0) }
            Result.failure(e)
        }
    }

    /** 本地用量计数（次数/成败/估算 token，不记内容）；未初始化时静默跳过。 */
    private suspend fun recordUsage(c: AIConfig, success: Boolean, request: AIRequest, responseChars: Int) {
        val ctx = app ?: return
        // 用量计数写 prefs 移 IO，不在调用方（常为 Main）落盘
        withContext(Dispatchers.IO) { recordUsageBlocking(ctx, c, success, request, responseChars) }
    }

    private fun recordUsageBlocking(ctx: Context, c: AIConfig, success: Boolean, request: AIRequest, responseChars: Int) {
        // 图片 base64 长度粗计入 prompt 字符（估算 token 本就是粗估，UI 已标注）。
        AIUsageStore.record(
            ctx, c.provider, success,
            request.systemPrompt.length + request.userPrompt.length +
                (request.imageBase64?.length ?: 0),
            responseChars
        )
    }

    suspend fun testConnection(config: AIConfig): Result<String> {
        val probe = AIRequest("只回复 OK", "连接测试", false)
        return try {
            if (config.apiKey.isBlank()) throw AIError.NoKey()
            if (config.model.isBlank()) throw AIError.InvalidConfig("未填写模型名称：填写后测试")
            validateBaseUrl(config.baseUrl)?.let { throw AIError.InvalidConfig(it) }
            val sanitized = config.sanitized()
            val r = withTimeout(sanitized.timeoutSec * 1000 + 20_000) {
                withContext(Dispatchers.IO) {
                    provider(sanitized).chat(sanitized, probe)
                }
            }
            recordUsage(sanitized, true, probe, r.text.length)
            Result.success(r.text.take(120))
        } catch (e: TimeoutCancellationException) {
            recordUsage(config, false, probe, 0)
            Result.failure(AIError.Timeout())
        } catch (e: CancellationException) {
            throw e
        } catch (e: AIError) {
            Result.failure(e)
        } catch (e: SocketTimeoutException) {
            Result.failure(AIError.Timeout())
        } catch (e: IOException) {
            Result.failure(AIError.Network(networkCategory(e)))
        } catch (e: Exception) {
            Result.failure(
                AIError.Unexpected("连接失败：请检查网络与上方配置后重试")
            )
        }
    }

    /** 网络异常分类（纯函数可单测）：只报分类，不把异常原文（可能含 URL）带进 UI。 */
    internal fun networkCategory(e: IOException): String = when (e) {
        is UnknownHostException -> "网络连接失败，请检查后重试"
        is SocketTimeoutException -> "请求超时：请检查网络后重试"
        is SSLException -> "TLS 连接失败：请检查网络与设备时间后重试"
        else -> "网络连接失败，请检查后重试"
    }

    fun cancelAll() {
        cache.clear()
    }

    private const val MAX_CACHE_ENTRIES = 64
}
