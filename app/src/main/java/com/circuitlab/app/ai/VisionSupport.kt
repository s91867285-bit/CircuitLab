package com.circuitlab.app.ai

/**
 * 视觉（图片输入）能力判定与换模型引导（纯函数，无 Android 依赖，可 JVM 单测）。
 *
 * 背景（V7 排查根因）：默认服务商 DeepSeek 的 deepseek-chat / deepseek-reasoner
 * 是纯文本模型，带图请求必然被服务端以 400 拒绝；旧版不做任何预检，用户只看到
 * 笼统的「AI 解析失败：HTTP 400」。本文件在发请求前拦截已知纯文本模型并给出
 * 明确引导；判定不了的（自定义接入点 ID 等）放行，由服务端结果 + 错误分类兜底，
 * 绝不因为猜测而误拦用户自配的视觉模型。
 */
enum class VisionVerdict {
    /** 已知支持图片输入。 */
    SUPPORTED,

    /** 已知纯文本模型，带图必失败，应在发请求前拦截并引导换模型。 */
    UNSUPPORTED,

    /** 无法判定（如火山方舟 ep- 接入点 ID、自定义模型名），放行试发。 */
    UNKNOWN
}

object VisionSupport {

    /** 已知纯文本模型名（小写匹配，含版本后缀前缀）。 */
    private val TEXT_ONLY_PREFIXES = listOf(
        "deepseek-chat", "deepseek-reasoner", "deepseek-coder",
        "gpt-3.5", "gpt-35", "text-embedding", "text-davinci",
        "claude-2", "claude-instant",
        "gemini-embedding", "embedding-",
        "moonshot-v1-8k", "moonshot-v1-32k", "moonshot-v1-128k", // 非 vision 版
        "qwen-turbo", "qwen-long", // 通义文本版（qwen-vl 才是视觉；qwen-plus 新版已多模态，不拦截）
        "glm-4-flash", "glm-4-air", "glm-4-plus", "glm-4-long", // GLM 文本版（glm-4v 才是视觉）
        "ernie-", "hunyuan-lite", "hunyuan-standard", "hunyuan-pro",
        "doubao-pro", "doubao-lite", "doubao-1-5-pro", "doubao-1-5-lite",
        "doubao-seed-1-6-flash", "doubao-seed-1-6-thinking"
    )

    /** 已知支持图片的模型名特征（小写包含匹配）。 */
    private val VISION_MARKERS = listOf(
        "vision", "-vl", "vl-", "multimodal",
        "gpt-4o", "gpt-4.1", "gpt-5", "chatgpt-4o", "gpt-4-turbo",
        "o1", "o3", "o4", // OpenAI o 系列（o1-mini 除外，下方先排除）
        "gemini-",
        "claude-3", "claude-sonnet", "claude-opus", "claude-haiku",
        "qwen2-vl", "qwen2.5-vl", "qwen-vl", "qvq",
        "glm-4v", "glm-4.1v", "glm-4.5v",
        "doubao-seed-1-6", "doubao-seed-1.6", "doubao-1-5-vision", "doubao-1.5-vision",
        "step-1v", "step-1o", "yi-vision", "internvl", "llava", "minicpm-v",
        "pixtral", "llama-3.2-vision", "llama-4", "grok-2-vision", "grok-4",
        "kimi-vl", "moonshot-v1-auto"
    )

    /** o1-mini / o3-mini 等不支持图片的例外（须先于 [VISION_MARKERS] 判定）。 */
    private val VISION_EXCEPTIONS = listOf("o1-mini", "o1-preview", "o3-mini", "gpt-4-1106", "gpt-4-0613", "gpt-4-32k")

    fun verdict(provider: AIProviderType, model: String, baseUrl: String): VisionVerdict {
        val m = model.trim().lowercase()
        if (m.isEmpty()) return VisionVerdict.UNKNOWN // 空模型名由配置校验单独报错
        // 模型名自带视觉特征时优先放行（用户可能在 DeepSeek 入口填了自建视觉模型名）。
        if (VISION_EXCEPTIONS.any { m.startsWith(it) }) return VisionVerdict.UNSUPPORTED
        // 名字明说 vision/vl 的先放行（如 moonshot-v1-8k-vision-preview），
        // 否则会被同族文本版前缀误拦。
        if (m.contains("vision") || m.contains("-vl") || m.contains("vl-")) {
            return VisionVerdict.SUPPORTED
        }
        if (TEXT_ONLY_PREFIXES.any { m.startsWith(it) }) return VisionVerdict.UNSUPPORTED
        if (m == "gpt-4" || m == "deepseek-v3" || m.startsWith("deepseek-v3")) {
            return VisionVerdict.UNSUPPORTED
        }
        if (VISION_MARKERS.any { m.contains(it) }) return VisionVerdict.SUPPORTED
        // 服务商维度兜底：官方 DeepSeek 接口目前无视觉模型，填什么都发不了图
        // （除非上面已命中 vision/vl 特征，说明用户接的是别家兼容端点）。
        if (provider == AIProviderType.DEEPSEEK || isHost(baseUrl, "api.deepseek.com")) {
            return VisionVerdict.UNSUPPORTED
        }
        if (provider == AIProviderType.GEMINI && m.startsWith("gemini")) {
            return VisionVerdict.SUPPORTED
        }
        if (provider == AIProviderType.CLAUDE && m.startsWith("claude")) {
            return VisionVerdict.SUPPORTED
        }
        // 豆包 ep- 接入点 ID / 自定义模型：无法从名字判定，放行。
        return VisionVerdict.UNKNOWN
    }

    private fun isHost(baseUrl: String, host: String): Boolean {
        val h = baseUrl.trim().substringAfter("://", "").substringBefore('/')
            .substringBefore(':').lowercase()
        return h == host
    }

    /** 当前服务商可用的视觉模型建议（供引导文案，名称以各服务商控制台为准）。 */
    fun suggestions(provider: AIProviderType): String = when (provider) {
        AIProviderType.DEEPSEEK ->
            "DeepSeek 官方的 AI 还看不了图片，没法认电路图。请到「AI设置」换一个能看图片的，" +
                "比如 Gemini（gemini-2.5-flash）、豆包、gpt-4o-mini 或 Claude"
        AIProviderType.DOUBAO ->
            "请先在火山方舟开通能看图片的 AI（比如 doubao-seed-1-6-vision），" +
                "把开通后给的名字、或 ep- 开头的编号，填到「AI设置」里"
        AIProviderType.GEMINI ->
            "请到「AI设置」换一个能看图片的 Gemini，比如 gemini-2.5-flash / gemini-2.5-flash-lite"
        AIProviderType.CLAUDE ->
            "请到「AI设置」换一个能看图片的 Claude，比如 claude-3-5-sonnet / claude-3-5-haiku 或更新的"
        AIProviderType.OPENAI_COMPATIBLE ->
            "请到「AI设置」换一个能看图片的，比如 gpt-4o-mini / gpt-4o / gpt-4.1（gpt-3.5 只能看文字，看不了图）"
        AIProviderType.CUSTOM ->
            "请确认填的这个 AI 能看图片，比如 qwen-vl、glm-4v、gpt-4o-mini 这样的"
    }

    /**
     * 带图请求发前预检：已知纯文本模型返回可直接展示的引导文案，否则 null（放行）。
     * 文案保留手动搭建入口提示，由 UI 另配按钮。
     */
    fun blockMessage(provider: AIProviderType, model: String, baseUrl: String): String? {
        if (verdict(provider, model, baseUrl) != VisionVerdict.UNSUPPORTED) return null
        return "现在选的这个 AI「${model.trim().ifBlank { "（还没填）" }}」看不了图片，电路图发过去也认不出来，所以先没发。" +
            suggestions(provider) + "。也可以先自己动手搭电路。"
    }

    /** 服务端 400 错误信息是否像「模型不支持图片」，用于把笼统 400 翻译成换模型引导。 */
    fun looksLikeVisionRejection(serverMessage: String?): Boolean {
        if (serverMessage.isNullOrBlank()) return false
        val s = serverMessage.lowercase()
        val keys = listOf(
            "image_url", "image input", "does not support image", "not support image",
            "vision", "multimodal", "multi-modal", "unsupported content type",
            "invalid content type", "图片", "多模态", "不支持.*图"
        )
        return keys.any { k ->
            if (k.contains(".*")) Regex(k).containsMatchIn(s) else s.contains(k)
        }
    }
}
