package com.circuitlab.app.ai

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * AI 配置体系：照搬英语助手（AIModels.kt）改包名。
 * 服务商枚举 + 配置数据类 + EncryptedSharedPreferences 安全存储 + Base URL 校验。
 */
enum class AIProviderType(val displayName: String, val defaultBaseUrl: String, val defaultModel: String) {
    OPENAI_COMPATIBLE("OpenAI 兼容", "https://api.openai.com/v1", "gpt-4o-mini"),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
    DOUBAO("豆包/火山引擎", "https://ark.cn-beijing.volces.com/api/v3", ""),
    GEMINI("Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-3.5-flash-lite"),
    CLAUDE("Claude", "https://api.anthropic.com/v1", "claude-3-5-haiku-latest"),
    CUSTOM("自定义", "", "")
}

data class AIConfig(
    val enabled: Boolean = false,
    val provider: AIProviderType = AIProviderType.DEEPSEEK,
    val baseUrl: String = AIProviderType.DEEPSEEK.defaultBaseUrl,
    val apiKey: String = "",
    val model: String = AIProviderType.DEEPSEEK.defaultModel,
    val timeoutSec: Long = 30,
    val maxTokens: Int = 1024,
    val temperature: Double = 0.3
) {
    /** 数值字段钳制到设置页允许范围，防损坏/旧版本数据导致请求异常。 */
    fun sanitized(): AIConfig = copy(
        timeoutSec = timeoutSec.coerceIn(MIN_TIMEOUT_SEC, MAX_TIMEOUT_SEC),
        maxTokens = maxTokens.coerceIn(MIN_MAX_TOKENS, MAX_MAX_TOKENS),
        temperature = if (temperature.isNaN() || temperature.isInfinite()) 0.3
        else temperature.coerceIn(0.0, 2.0)
    )

    companion object {
        const val MIN_TIMEOUT_SEC = 5L
        const val MAX_TIMEOUT_SEC = 300L
        const val MIN_MAX_TOKENS = 64
        const val MAX_MAX_TOKENS = 32768
    }
}

/**
 * AI 配置存储：优先 EncryptedSharedPreferences，失败回退普通 prefs。
 *
 * 进程内缓存 prefs 实例与配置快照：不再每次 load 都新建 MasterKey 并解密；
 * save/clear 时同步更新/失效缓存。load 全面防御：类型异常/未知枚举回退默认值，
 * 数值钳制范围，绝不因损坏数据崩溃。
 */
class AIConfigStore(context: Context) {

    private val appContext: Context = context.applicationContext

    /** 只看进程内缓存、不触发解密/读盘：UI 组合期可安全调用。未缓存返回 null。 */
    fun peekCached(): AIConfig? = cachedConfig

    /** 后台加载（首次含加密存储初始化+解密，禁止在主线程同步 load）。 */
    suspend fun loadAsync(): AIConfig = withContext(Dispatchers.IO) { load() }

    /** 后台保存（加密写盘移 IO）；结果语义与 [save] 一致。 */
    suspend fun saveAsync(config: AIConfig): Boolean =
        withContext(Dispatchers.IO) { save(config) }

    fun load(): AIConfig {
        cachedConfig?.let { return it }
        // 进 AI 设置页即调用：加密存储在个别机型抛任何异常（含 Error
        // 类链接/密钥库故障）都只回退默认配置，绝不带崩页面。
        return runCatching {
            synchronized(lock) {
                cachedConfig?.let { return@synchronized it }
                val prefs = prefsLocked()
                val provider = runCatching {
                    AIProviderType.valueOf(prefs.getString(KEY_PROVIDER, null) ?: "")
                }.getOrDefault(AIProviderType.DEEPSEEK)
                val config = AIConfig(
                    enabled = runCatching { prefs.getBoolean(KEY_ENABLED, false) }.getOrDefault(false),
                    provider = provider,
                    baseUrl = runCatching { prefs.getString(KEY_BASE, null) }.getOrNull()
                        ?: provider.defaultBaseUrl,
                    apiKey = runCatching { prefs.getString(KEY_KEY, null) }.getOrNull() ?: "",
                    model = runCatching { prefs.getString(KEY_MODEL, null) }.getOrNull()
                        ?: provider.defaultModel,
                    timeoutSec = runCatching { prefs.getLong(KEY_TIMEOUT, 30L) }.getOrDefault(30L),
                    maxTokens = runCatching { prefs.getInt(KEY_TOKENS, 1024) }.getOrDefault(1024),
                    temperature = runCatching { prefs.getFloat(KEY_TEMP, 0.3f) }
                        .getOrDefault(0.3f).toDouble()
                ).sanitized()
                cachedConfig = config
                config
            }
        }.getOrElse { e ->
            Log.e(TAG, "load AI config failed, use defaults", e)
            AIConfig()
        }
    }

    /** 保存配置；加密存储故障时返回 false 供 UI 如实提示，绝不抛异常带崩页面。 */
    fun save(config: AIConfig): Boolean {
        val sanitized = config.sanitized()
        return runCatching {
            synchronized(lock) {
                prefsLocked().edit()
                    .putBoolean(KEY_ENABLED, sanitized.enabled)
                    .putString(KEY_PROVIDER, sanitized.provider.name)
                    .putString(KEY_BASE, sanitized.baseUrl)
                    .putString(KEY_KEY, sanitized.apiKey)
                    .putString(KEY_MODEL, sanitized.model)
                    .putLong(KEY_TIMEOUT, sanitized.timeoutSec)
                    .putInt(KEY_TOKENS, sanitized.maxTokens)
                    .putFloat(KEY_TEMP, sanitized.temperature.toFloat())
                    .apply()
                cachedConfig = sanitized
            }
            true
        }.getOrElse { e ->
            Log.e(TAG, "save AI config failed", e)
            false
        }
    }

    /**
     * 清除配置：加密与 fallback 两份都清并 commit 落盘（防进程被杀后 Key 复活），
     * 同时失效进程内快照。
     */
    fun clear() {
        synchronized(lock) {
            cachedConfig = null
            // 当前在用的那份（加密或 fallback）。
            runCatching { prefsLocked().edit().clear().commit() }
            // 另一份也清：fallback 明文份直接开；加密份在当前用 fallback 时
            // 尽力再建一次（当时失败可能只是暂时性），清掉可能残留的旧 Key。
            runCatching {
                appContext.getSharedPreferences(FALLBACK_PREFS, Context.MODE_PRIVATE)
                    .edit().clear().commit()
            }
            if (!usingEncrypted) {
                runCatching { createEncryptedPrefs(appContext).edit().clear().commit() }
                    .onFailure { Log.w(TAG, "clear encrypted prefs failed", it) }
            }
            cachedConfig = null
        }
    }

    /** 调用方须持有 [lock]。首次调用创建并缓存 prefs 实例，之后直接复用。 */
    private fun prefsLocked(): SharedPreferences {
        cachedPrefs?.let { return it }
        val prefs = try {
            createEncryptedPrefs(appContext).also { usingEncrypted = true }
        } catch (e: Throwable) {
            // 密钥库/链接类故障在个别机型可能以 Error 形式抛出，一并回退。
            Log.e(TAG, "Encrypted preferences unavailable; fallback is less secure", e)
            usingEncrypted = false
            appContext.getSharedPreferences(FALLBACK_PREFS, Context.MODE_PRIVATE)
        }
        cachedPrefs = prefs
        return prefs
    }

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        val key = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context, SECURE_PREFS, key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    companion object {
        private const val TAG = "AIConfigStore"
        private const val SECURE_PREFS = "ai_secure"
        private const val FALLBACK_PREFS = "ai_config_fallback"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_BASE = "base"
        private const val KEY_KEY = "key"
        private const val KEY_MODEL = "model"
        private const val KEY_TIMEOUT = "timeout"
        private const val KEY_TOKENS = "tokens"
        private const val KEY_TEMP = "temp"

        private val lock = Any()

        @Volatile
        private var cachedPrefs: SharedPreferences? = null

        @Volatile
        private var cachedConfig: AIConfig? = null

        @Volatile
        private var usingEncrypted = false
    }
}

/**
 * Base URL 校验：只允许 https（与设置页文案一致），拒绝 userinfo/query/fragment。
 * 返回 null 表示合法，否则返回中文错误说明。设置页可直接复用本函数。
 */
fun validateBaseUrl(baseUrl: String): String? {
    val trimmed = baseUrl.trim()
    if (trimmed.isEmpty()) return "Base URL 不能为空"
    val url = trimmed.toHttpUrlOrNull() ?: return "Base URL 格式不正确"
    return validateHttpUrl(url)
}

internal fun validateHttpUrl(url: HttpUrl): String? = when {
    url.scheme != "https" -> "Base URL 需以 https:// 开头"
    url.username.isNotEmpty() || url.password.isNotEmpty() ->
        "Base URL 不能包含用户名/密码"
    url.query != null -> "Base URL 不能包含查询参数"
    url.fragment != null -> "Base URL 不能包含片段（#）"
    else -> null
}
