package com.circuitlab.app.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * V7 识别全链路离线测试：视觉模型判定、各 provider 图片请求字段、
 * 响应解析容错、错误分类。全部纯 JVM，不发网络。
 */
class AiVisionRequestTest {

    private fun config(
        provider: AIProviderType = AIProviderType.OPENAI_COMPATIBLE,
        model: String = "gpt-4o-mini",
        baseUrl: String = provider.defaultBaseUrl,
        enabled: Boolean = true,
        apiKey: String = "sk-test"
    ) = AIConfig(
        enabled = enabled, provider = provider, baseUrl = baseUrl,
        apiKey = apiKey, model = model, timeoutSec = 30, maxTokens = 1024,
        temperature = 0.3
    )

    private fun imageRequest() = AIRequest(
        systemPrompt = "sys", userPrompt = "识别电路", jsonMode = true,
        imageBase64 = "QUJD", imageMime = "image/jpeg",
        maxTokensOverride = 4096, timeoutSecOverride = 90
    )

    // ---------- 视觉模型判定 ----------

    @Test fun deepSeekDefaultIsTextOnlyBlocked() {
        assertEquals(
            VisionVerdict.UNSUPPORTED,
            VisionSupport.verdict(
                AIProviderType.DEEPSEEK, "deepseek-chat",
                AIProviderType.DEEPSEEK.defaultBaseUrl
            )
        )
        assertEquals(
            VisionVerdict.UNSUPPORTED,
            VisionSupport.verdict(
                AIProviderType.DEEPSEEK, "deepseek-reasoner",
                AIProviderType.DEEPSEEK.defaultBaseUrl
            )
        )
        val msg = VisionSupport.blockMessage(
            AIProviderType.DEEPSEEK, "deepseek-chat",
            AIProviderType.DEEPSEEK.defaultBaseUrl
        )
        assertNotNull(msg)
        assertTrue(msg!!.contains("不支持图像输入"))
        assertTrue(msg.contains("手动搭建电路"))
    }

    @Test fun knownVisionModelsSupported() {
        val cases = listOf(
            AIProviderType.OPENAI_COMPATIBLE to "gpt-4o-mini",
            AIProviderType.OPENAI_COMPATIBLE to "gpt-4.1",
            AIProviderType.GEMINI to "gemini-2.5-flash",
            AIProviderType.GEMINI to "gemini-3.5-flash-lite",
            AIProviderType.CLAUDE to "claude-3-5-sonnet-latest",
            AIProviderType.DOUBAO to "doubao-seed-1-6-vision-250815",
            AIProviderType.DOUBAO to "doubao-1-5-vision-pro-32k-250115",
            AIProviderType.CUSTOM to "qwen2.5-vl-72b-instruct",
            AIProviderType.CUSTOM to "glm-4v-plus",
            AIProviderType.CUSTOM to "moonshot-v1-8k-vision-preview"
        )
        for ((provider, model) in cases) {
            assertEquals(
                "$provider/$model",
                VisionVerdict.SUPPORTED,
                VisionSupport.verdict(provider, model, provider.defaultBaseUrl)
            )
            assertNull(VisionSupport.blockMessage(provider, model, provider.defaultBaseUrl))
        }
    }

    @Test fun knownTextOnlyModelsBlockedAcrossProviders() {
        assertEquals(
            VisionVerdict.UNSUPPORTED,
            VisionSupport.verdict(AIProviderType.OPENAI_COMPATIBLE, "gpt-3.5-turbo", "")
        )
        assertEquals(
            VisionVerdict.UNSUPPORTED,
            VisionSupport.verdict(AIProviderType.OPENAI_COMPATIBLE, "o1-mini", "")
        )
        assertEquals(
            VisionVerdict.UNSUPPORTED,
            VisionSupport.verdict(AIProviderType.DOUBAO, "doubao-1-5-pro-32k", "")
        )
        // 借 OpenAI 兼容入口填 DeepSeek 官方地址+文本模型同样拦截
        assertEquals(
            VisionVerdict.UNSUPPORTED,
            VisionSupport.verdict(
                AIProviderType.OPENAI_COMPATIBLE, "deepseek-chat",
                "https://api.deepseek.com/v1"
            )
        )
    }

    @Test fun unknownEndpointIdPassesThrough() {
        // 火山方舟 ep- 接入点无法从名字判定，放行试发，不误拦
        assertEquals(
            VisionVerdict.UNKNOWN,
            VisionSupport.verdict(
                AIProviderType.DOUBAO, "ep-20250101000000-abcde",
                AIProviderType.DOUBAO.defaultBaseUrl
            )
        )
        assertNull(
            VisionSupport.blockMessage(
                AIProviderType.DOUBAO, "ep-20250101000000-abcde",
                AIProviderType.DOUBAO.defaultBaseUrl
            )
        )
    }

    // ---------- 请求构造：各 provider 图片字段 ----------

    @Test fun openAiImageUrlDataUri() {
        val body = buildOpenAiBody(config(), imageRequest())
        val messages = body.getJSONArray("messages")
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        val content = messages.getJSONObject(1).getJSONArray("content")
        assertEquals("text", content.getJSONObject(0).getString("type"))
        val imagePart = content.getJSONObject(1)
        assertEquals("image_url", imagePart.getString("type"))
        assertEquals(
            "data:image/jpeg;base64,QUJD",
            imagePart.getJSONObject("image_url").getString("url")
        )
        // maxTokens 覆盖下限生效（防默认 1024 截断电路 JSON）
        assertEquals(4096, body.getInt("max_tokens"))
        assertFalse(body.has("response_format"))
    }

    @Test fun openAiTextOnlyKeepsStringContent() {
        val body = buildOpenAiBody(config(), AIRequest("sys", "你好", false))
        assertEquals(
            "你好",
            body.getJSONArray("messages").getJSONObject(1).getString("content")
        )
        assertEquals(1024, body.getInt("max_tokens"))
    }

    @Test fun openAiReasoningModelUsesCompletionTokensNoTemperature() {
        val body = buildOpenAiBody(
            config(model = "o3-mini"), AIRequest("sys", "你好", false)
        )
        assertTrue(body.has("max_completion_tokens"))
        assertFalse(body.has("max_tokens"))
        assertFalse(body.has("temperature"))
    }

    @Test fun doubaoImageUrlSameAsOpenAi() {
        val body = buildOpenAiBody(
            config(
                provider = AIProviderType.DOUBAO,
                model = "doubao-seed-1-6-vision-250815"
            ),
            imageRequest()
        )
        val content = body.getJSONArray("messages").getJSONObject(1)
            .getJSONArray("content")
        assertEquals(
            "data:image/jpeg;base64,QUJD",
            content.getJSONObject(1).getJSONObject("image_url").getString("url")
        )
    }

    @Test fun geminiInlineDataAndSystemInstruction() {
        val body = buildGeminiBody(
            config(provider = AIProviderType.GEMINI, model = "gemini-2.5-flash"),
            imageRequest()
        )
        val content = body.getJSONArray("contents").getJSONObject(0)
        assertEquals("user", content.getString("role"))
        val parts = content.getJSONArray("parts")
        val inline = parts.getJSONObject(0).getJSONObject("inlineData")
        assertEquals("image/jpeg", inline.getString("mimeType"))
        assertEquals("QUJD", inline.getString("data"))
        assertEquals("识别电路", parts.getJSONObject(1).getString("text"))
        assertEquals(
            "sys",
            body.getJSONObject("systemInstruction")
                .getJSONArray("parts").getJSONObject(0).getString("text")
        )
        val gen = body.getJSONObject("generationConfig")
        assertEquals("application/json", gen.getString("responseMimeType"))
        assertEquals(4096, gen.getInt("maxOutputTokens"))
    }

    @Test fun claudeBase64SourceAndTemperatureClamped() {
        val cfg = config(provider = AIProviderType.CLAUDE, model = "claude-3-5-sonnet-latest")
            .copy(temperature = 1.8)
        val body = buildClaudeBody(cfg, imageRequest())
        val content = body.getJSONArray("messages").getJSONObject(0)
            .getJSONArray("content")
        val imagePart = content.getJSONObject(0)
        assertEquals("image", imagePart.getString("type"))
        val source = imagePart.getJSONObject("source")
        assertEquals("base64", source.getString("type"))
        assertEquals("image/jpeg", source.getString("media_type"))
        assertEquals("QUJD", source.getString("data"))
        assertEquals("text", content.getJSONObject(1).getString("type"))
        assertEquals("sys", body.getString("system"))
        // Claude temperature 官方上限 1.0
        assertEquals(1.0, body.getDouble("temperature"), 1e-9)
        assertEquals(4096, body.getInt("max_tokens"))
    }

    @Test fun effectiveConfigFloorsImageTimeoutAndTokens() {
        val eff = config().effectiveFor(imageRequest())
        assertEquals(4096, eff.maxTokens)
        assertEquals(90L, eff.timeoutSec)
        // 无覆盖的带图请求超时下限 60s
        val eff2 = config().effectiveFor(
            AIRequest("s", "u", imageBase64 = "QUJD")
        )
        assertEquals(60L, eff2.timeoutSec)
        // 纯文本不抬
        val eff3 = config().effectiveFor(AIRequest("s", "u"))
        assertEquals(30L, eff3.timeoutSec)
        assertEquals(1024, eff3.maxTokens)
        // V12 封顶：对话简洁上限压低用户配置，识别下限覆盖不受影响
        val eff4 = config().effectiveFor(
            AIRequest("s", "u", jsonMode = false, maxTokensCap = 500)
        )
        assertEquals(500, eff4.maxTokens)
    }

    // ---------- 发前校验分类 ----------

    @Test fun validateForRequestClassifies() {
        fun expectError(cfg: AIConfig, req: AIRequest, type: Class<*>) {
            try {
                AIService.validateForRequest(cfg, req)
                fail("应抛 $type")
            } catch (e: AIError) {
                assertEquals(type, e.javaClass)
            }
        }
        expectError(config(enabled = false), imageRequest(), AIError.Disabled::class.java)
        expectError(config(apiKey = " "), imageRequest(), AIError.NoKey::class.java)
        expectError(config(model = ""), imageRequest(), AIError.InvalidConfig::class.java)
        expectError(
            config(
                provider = AIProviderType.DEEPSEEK, model = "deepseek-chat"
            ),
            imageRequest(), AIError.VisionUnsupported::class.java
        )
        // 纯文本请求用 DeepSeek 不拦截（讲题可用）
        AIService.validateForRequest(
            config(provider = AIProviderType.DEEPSEEK, model = "deepseek-chat"),
            AIRequest("s", "u")
        )
        // 视觉模型带图放行
        AIService.validateForRequest(config(), imageRequest())
    }

    // ---------- HTTP 错误分类与服务端摘要 ----------

    @Test fun extractServerErrorVariants() {
        assertEquals(
            "model not found",
            extractServerErrorMessage("""{"error":{"message":"model not found","code":404}}""")
        )
        assertEquals(
            "API key not valid",
            extractServerErrorMessage(
                """{"error":{"code":400,"message":"API key not valid","status":"INVALID_ARGUMENT"}}"""
            )
        )
        assertEquals(
            "invalid api key",
            extractServerErrorMessage("""{"type":"error","error":{"type":"authentication_error","message":"invalid api key"}}""")
        )
        assertEquals("oops", extractServerErrorMessage("""{"message":"oops"}"""))
        assertNull(extractServerErrorMessage(""))
        assertNull(extractServerErrorMessage("   "))
    }

    @Test fun sanitizeStripsKeysAndTruncates() {
        val s = sanitizeServerMessage("bad key sk-1234567890abcdef please retry\nnow")
        assertNotNull(s)
        assertFalse(s!!.contains("sk-1234"))
        assertFalse(s.contains("\n"))
        val long = sanitizeServerMessage("x".repeat(500))
        assertTrue(long!!.length <= 181)
    }

    @Test fun httpErrorMessageClassifiesInPlainWordsWithoutServerRawText() {
        val cfg = config()
        val auth = httpErrorMessage(401, "invalid api key", cfg, imageRequest())
        assertTrue(auth.contains("API Key 无效"))
        assertFalse(auth.contains("invalid api key"))

        val vision400 = httpErrorMessage(
            400, "image_url is not supported by this model", cfg, imageRequest()
        )
        assertTrue(vision400.contains("不支持图像输入"))
        assertTrue(vision400.contains("gpt-4o-mini"))

        assertTrue(httpErrorMessage(413, null, cfg, imageRequest()).contains("图片过大"))
        assertTrue(httpErrorMessage(404, null, cfg, imageRequest()).contains("未找到该 AI 服务"))
        assertTrue(httpErrorMessage(503, null, cfg, imageRequest()).contains("AI 服务暂时异常"))
    }

    @Test fun networkCategoryClassifies() {
        assertTrue(
            AIService.networkCategory(UnknownHostException("x")).contains("网络连接失败")
        )
        assertTrue(
            AIService.networkCategory(SocketTimeoutException("x")).contains("请求超时")
        )
        assertTrue(AIService.networkCategory(SSLException("x")).contains("TLS 连接失败"))
    }

    // ---------- 响应解析容错 ----------

    @Test fun parseOpenAiStringAndArrayContent() {
        val a = parseOpenAiResponse(
            JSONObject(
                """{"model":"gpt-4o-mini","choices":[{"message":{"content":"{\"a\":1}"},"finish_reason":"stop"}]}"""
            ), "fallback"
        )
        assertEquals("""{"a":1}""", a.text)
        val b = parseOpenAiResponse(
            JSONObject(
                """{"choices":[{"message":{"content":[{"type":"text","text":"hel"},{"type":"text","text":"lo"}]}}]}"""
            ), "fallback"
        )
        assertEquals("hello", b.text)
    }

    @Test fun parseOpenAiRefusalAndLength() {
        try {
            parseOpenAiResponse(
                JSONObject("""{"choices":[{"message":{"content":null,"refusal":"cannot help"}}]}"""),
                "m"
            )
            fail("应抛 Parse")
        } catch (e: AIError.Parse) {
            assertTrue(e.message!!.contains("拒绝处理"))
        }
        try {
            parseOpenAiResponse(
                JSONObject(
                    """{"choices":[{"message":{"content":""},"finish_reason":"length"}]}"""
                ), "m"
            )
            fail("应抛 Parse")
        } catch (e: AIError.Parse) {
            assertTrue(e.message!!.contains("输出被截断"))
        }
    }

    @Test fun parseGeminiSkipsThoughtAndDetectsBlock() {
        val r = parseGeminiResponse(
            JSONObject(
                """{"candidates":[{"content":{"parts":[{"text":"thinking...","thought":true},{"text":"{\"a\":1}"}]},"finishReason":"STOP"}]}"""
            ), "gemini-2.5-flash"
        )
        assertEquals("""{"a":1}""", r.text)
        try {
            parseGeminiResponse(
                JSONObject("""{"promptFeedback":{"blockReason":"SAFETY"}}"""), "m"
            )
            fail("应抛 Parse")
        } catch (e: AIError.Parse) {
            assertTrue(e.message!!.contains("拒绝处理"))
        }
        try {
            parseGeminiResponse(
                JSONObject(
                    """{"candidates":[{"content":{"parts":[]},"finishReason":"MAX_TOKENS"}]}"""
                ), "m"
            )
            fail("应抛 Parse")
        } catch (e: AIError.Parse) {
            assertTrue(e.message!!.contains("输出被截断"))
        }
    }

    @Test fun parseClaudeConcatenatesTextBlocks() {
        val r = parseClaudeResponse(
            JSONObject(
                """{"model":"claude-x","content":[{"type":"text","text":"{\"a\":"},{"type":"text","text":"1}"}],"stop_reason":"end_turn"}"""
            ), "fallback"
        )
        assertEquals("""{"a":1}""", r.text)
        assertEquals("claude-x", r.model)
    }

    // ---------- JSON 提取容错 ----------

    @Test fun extractJsonFromMarkdownAndProse() {
        assertNotNull(
            AIResultParser.extractJson("```json\n{\"a\":1}\n```")
        )
        val withProse = AIResultParser.extractJson(
            "好的，这是识别结果 {注意}：\n{\"components\":[],\"note\":\"a}b\"}\n以上。"
        )
        assertNotNull(withProse)
        assertTrue(withProse!!.has("components"))
        // 尾随逗号修复
        val trailing = AIResultParser.extractJson("""{"a":1,"b":[1,2,],}""")
        assertNotNull(trailing)
        assertEquals(1, trailing!!.getInt("a"))
        assertNull(AIResultParser.extractJson("我无法识别这张图片"))
        assertNull(AIResultParser.extractJson(""))
    }
}
