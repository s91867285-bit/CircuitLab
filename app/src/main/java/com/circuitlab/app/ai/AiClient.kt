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
 * 新增图片输入（电路题拍照识别用）：
 * - OpenAI 兼容：user content 数组 + image_url data URI
 * - Gemini：parts + inlineData
 * - Claude：content 数组 + image source(base64)
 * 纯文本模型（如 DeepSeek chat）带图时服务端会报错，错误如实返回（状态码分类，
 * 不带响应体原文），不做假装支持。
 *
 * @param imageBase64 图片 base64（不含 data: 前缀）；null 表示纯文本请求
 * @param imageMime 图片 MIME，如 image/jpeg / image/png
 */
data class AIRequest(
    val systemPrompt: String,
    val userPrompt: String,
    val jsonMode: Boolean = true,
    val imageBase64: String? = null,
    val imageMime: String = "image/jpeg"
)

data class AIResponse(val text: String, val model: String)

/**
 * AI 错误分类。message 只含状态码/分类说明，绝不带响应体原文
 * （响应体可能含服务商返回的敏感信息，且会直接进 UI）。
 */
sealed class AIError(message: String) : Exception(message) {
    class Disabled : AIError("AI 未启用")
    class NoKey : AIError("未配置 API Key")
    class InvalidConfig(msg: String) : AIError(msg)
    class Network(msg: String) : AIError(msg)
    class Timeout : AIError("请求超时")
    class Http(val code: Int, msg: String) : AIError("HTTP $code: $msg")
    class Parse(msg: String) : AIError(msg)
    class RateLimited : AIError("请求过于频繁")
}

interface AIProvider {
    suspend fun chat(config: AIConfig, request: AIRequest): AIResponse
}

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

private fun post(client: OkHttpClient, url: String, headers: Map<String, String>, body: JSONObject): String {
    val httpUrl = url.toHttpUrlOrNull()
        ?: throw AIError.InvalidConfig("Base URL 格式不正确")
    validateHttpUrl(httpUrl)?.let { throw AIError.InvalidConfig(it) }
    val builder = Request.Builder().url(httpUrl).post(body.toString().toRequestBody(JSON_MEDIA))
    headers.forEach { (k, v) -> builder.addHeader(k, v) }
    client.newCall(builder.build()).execute().use { response ->
        if (!response.isSuccessful) {
            // 不读、不回传响应体原文，只给状态码与分类。
            // 带图请求打到纯文本模型时多为 400，如实报「请求参数不正确」。
            throw AIError.Http(response.code, httpErrorCategory(response.code))
        }
        val responseBody = response.body ?: throw AIError.Parse("响应为空")
        val source = responseBody.source()
        // 先请求上限+1 字节，超限直接判失败，不把整包读进内存。
        source.request(MAX_RESPONSE_BYTES + 1)
        if (source.buffer.size > MAX_RESPONSE_BYTES) {
            throw AIError.Parse("响应内容过大")
        }
        return source.buffer.readUtf8()
    }
}

private fun httpErrorCategory(code: Int): String = when (code) {
    400 -> "请求参数不正确（检查模型名/Base URL；带图请求需视觉模型）"
    401, 403 -> "鉴权失败（检查 API Key）"
    404 -> "接口或模型不存在（检查 Base URL/模型名）"
    408 -> "请求超时"
    429 -> "请求过于频繁"
    in 500..599 -> "服务商暂时不可用"
    else -> "请求被拒绝"
}

private fun clientFor(config: AIConfig): OkHttpClient =
    OkHttpClient.Builder()
        .callTimeout(config.sanitized().timeoutSec, TimeUnit.SECONDS)
        .build()

/** 解析响应 JSON；失败只报分类，不把原文带进异常 message。 */
private fun parseResponse(raw: String, extract: (JSONObject) -> AIResponse): AIResponse =
    try {
        extract(JSONObject(raw))
    } catch (e: AIError) {
        throw e
    } catch (e: Exception) {
        throw AIError.Parse("响应解析失败（服务商返回格式异常）")
    }

class OpenAICompatibleProvider : AIProvider {
    override suspend fun chat(config: AIConfig, request: AIRequest): AIResponse {
        val userContent: Any = if (request.imageBase64.isNullOrBlank()) {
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
            .put("model", config.model)
            .put("temperature", config.temperature)
            .put("max_tokens", config.maxTokens)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", request.systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userContent))
            )
        val raw = post(
            clientFor(config),
            config.baseUrl.trim().trimEnd('/') + "/chat/completions",
            mapOf("Authorization" to "Bearer ${config.apiKey}"),
            body
        )
        return parseResponse(raw) { j ->
            AIResponse(
                j.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content"),
                j.optString("model", config.model)
            )
        }
    }
}

class GeminiProvider : AIProvider {
    override suspend fun chat(config: AIConfig, request: AIRequest): AIResponse {
        val prompt = request.systemPrompt + "\n" + request.userPrompt
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (!request.imageBase64.isNullOrBlank()) {
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", request.imageMime)
                        .put("data", request.imageBase64)
                )
            )
        }
        val body = JSONObject()
            .put(
                "contents", JSONArray().put(
                    JSONObject().put("parts", parts)
                )
            )
            .put(
                "generationConfig", JSONObject()
                    .put("temperature", config.temperature)
                    .put("maxOutputTokens", config.maxTokens)
                    .put("responseMimeType", if (request.jsonMode) "application/json" else "text/plain")
            )
        val raw = post(
            clientFor(config),
            config.baseUrl.trim().trimEnd('/') +
                "/models/${encodePathSegment(config.model)}:generateContent",
            mapOf("x-goog-api-key" to config.apiKey),
            body
        )
        return parseResponse(raw) { j ->
            val respParts = j.getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
            val text = buildString {
                for (i in 0 until respParts.length()) {
                    respParts.optJSONObject(i)?.optString("text")?.let { append(it) }
                }
            }
            if (text.isEmpty()) throw AIError.Parse("响应解析失败（服务商返回格式异常）")
            AIResponse(text, config.model)
        }
    }
}

class ClaudeProvider : AIProvider {
    override suspend fun chat(config: AIConfig, request: AIRequest): AIResponse {
        val userContent: Any = if (request.imageBase64.isNullOrBlank()) {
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
        val body = JSONObject()
            .put("model", config.model)
            .put("max_tokens", config.maxTokens)
            .put("temperature", config.temperature)
            .put("system", request.systemPrompt)
            .put(
                "messages", JSONArray().put(
                    JSONObject().put("role", "user").put("content", userContent)
                )
            )
        val raw = post(
            clientFor(config),
            config.baseUrl.trim().trimEnd('/') + "/messages",
            mapOf("x-api-key" to config.apiKey, "anthropic-version" to "2023-06-01"),
            body
        )
        return parseResponse(raw) { j ->
            val blocks = j.getJSONArray("content")
            var text: String? = null
            for (i in 0 until blocks.length()) {
                val block = blocks.optJSONObject(i) ?: continue
                if (block.optString("type") == "text") {
                    text = block.optString("text")
                    break
                }
            }
            AIResponse(
                text ?: blocks.getJSONObject(0).getString("text"),
                j.optString("model", config.model)
            )
        }
    }
}

object AIResultParser {
    fun extractJson(text: String): JSONObject? {
        val clean = text.trim().removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        val a = clean.indexOf('{')
        val b = clean.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return runCatching { JSONObject(clean.substring(a, b + 1)) }.getOrNull()
    }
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
        AIConfigStore(app ?: throw IllegalStateException("AIService 未初始化")).load()

    private fun provider(c: AIConfig): AIProvider = when (c.provider) {
        AIProviderType.GEMINI -> GeminiProvider()
        AIProviderType.CLAUDE -> ClaudeProvider()
        else -> OpenAICompatibleProvider()
    }

    /**
     * 缓存键含 provider+baseUrl+model+temperature+maxTokens+jsonMode+提示词
     * +图片哈希：改配置/换图片后旧结果不会串用。
     */
    private fun cacheKey(c: AIConfig, request: AIRequest): String {
        val imageDigest = request.imageBase64
            ?.takeIf { it.isNotBlank() }
            ?.let {
                MessageDigest.getInstance("SHA-256")
                    .digest(it.toByteArray(Charsets.UTF_8))
                    .joinToString("") { b -> "%02x".format(b) }
            } ?: ""
        val material = listOf(
            c.provider.name, c.baseUrl.trim(), c.model,
            c.temperature.toString(), c.maxTokens.toString(),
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
            if (!c.enabled) throw AIError.Disabled()
            if (c.apiKey.isBlank()) throw AIError.NoKey()
            validateBaseUrl(c.baseUrl)?.let { throw AIError.InvalidConfig(it) }
            val key = withContext(Dispatchers.Default) { cacheKey(c, request) }
            // 缓存命中未发请求，不计本地用量。
            cache[key]?.let { return Result.success(it) }
            attemptedConfig = c
            mutex.withLock {
                val wait = 1000 - (System.currentTimeMillis() - lastCall)
                if (wait > 0) delay(wait)
                lastCall = System.currentTimeMillis()
            }
            var attempt = 0
            while (true) {
                try {
                    val result = withTimeout(c.sanitized().timeoutSec * 1000) {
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
                    if (e.code >= 500 && attempt < 2) {
                        attempt++
                        delay(500L * attempt)
                    } else throw e
                } catch (e: AIError) {
                    throw e
                } catch (e: IOException) {
                    if (attempt < 2) {
                        attempt++
                        delay(500L * attempt)
                    } else throw AIError.Network(networkCategory(e))
                } catch (e: Exception) {
                    throw AIError.Network("网络请求失败")
                }
            }
            @Suppress("UNREACHABLE_CODE")
            throw AIError.Network("网络请求失败")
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
            validateBaseUrl(config.baseUrl)?.let { throw AIError.InvalidConfig(it) }
            val sanitized = config.sanitized()
            val r = withTimeout(sanitized.timeoutSec * 1000) {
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
        } catch (e: IOException) {
            Result.failure(AIError.Network(networkCategory(e)))
        } catch (e: Exception) {
            Result.failure(AIError.Network("网络请求失败"))
        }
    }

    /** 网络异常只报分类，不把异常原文（可能含 URL 等）带进 UI。 */
    private fun networkCategory(e: IOException): String = when (e) {
        is UnknownHostException -> "网络不可用（域名解析失败）"
        is SocketTimeoutException -> "请求超时"
        is SSLException -> "TLS 连接失败"
        else -> "网络请求失败"
    }

    fun cancelAll() {
        cache.clear()
    }

    private const val MAX_CACHE_ENTRIES = 64
}
