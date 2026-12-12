package com.circuitlab.app.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.math.ceil

/** 一条币种余额（DeepSeek balance_infos 的一项，金额为官方返回的字符串原样保留）。 */
data class BalanceInfo(
    val currency: String,
    val totalBalance: String,
    val grantedBalance: String,
    val toppedUpBalance: String
)

sealed class QuotaResult {
    /** 真实余额（目前仅 DeepSeek 官方接口）。 */
    data class Balance(
        val isAvailable: Boolean,
        val infos: List<BalanceInfo>,
        val fetchedAtMs: Long
    ) : QuotaResult()

    /** 服务商无「只凭 API Key 查余额」的官方接口，如实说明 + 可选官方查看入口。 */
    data class Unsupported(val reason: String, val linkUrl: String? = null, val linkLabel: String? = null) :
        QuotaResult()

    data class Failure(val message: String) : QuotaResult()
}

/**
 * API 额度查询。
 *
 * - DeepSeek：官方 GET https://api.deepseek.com/user/balance（Bearer Key），
 *   真实实时余额。只在服务商为 DeepSeek 或 Base URL 主机为 api.deepseek.com 时调用，
 *   Key 只发官方端点，绝不记录到日志，错误只报分类不带响应体。
 * - Gemini / 豆包 / Claude / OpenAI 兼容 / 自定义：无只凭 Key 查余额的官方接口
 *   （Gemini 额度在 AI Studio 按项目看；火山余额需 AK/SK 签名；OpenAI/Claude 用量
 *   需管理员 Key），如实返回 Unsupported，UI 显示本地用量统计兜底。
 */
object AIQuotaService {

    const val DEEPSEEK_BALANCE_URL = "https://api.deepseek.com/user/balance"
    const val GEMINI_QUOTA_URL = "https://aistudio.google.com/rate-limit"

    fun supportsBalance(config: AIConfig): Boolean =
        config.provider == AIProviderType.DEEPSEEK || isDeepSeekHost(config.baseUrl)

    fun isDeepSeekHost(baseUrl: String): Boolean {
        val host = runCatching { java.net.URI(baseUrl.trim()).host }.getOrNull()
        return host.equals("api.deepseek.com", ignoreCase = true)
    }

    fun unsupportedFor(config: AIConfig): QuotaResult.Unsupported = when (config.provider) {
        AIProviderType.GEMINI -> QuotaResult.Unsupported(
            "Gemini 这里查不到还剩多少：要到 Google AI Studio 里看（那里按每分钟、每天能用多少次来算）。下面是这台手机上用过多少次的记录。",
            GEMINI_QUOTA_URL,
            "打开 AI Studio 看还剩多少"
        )
        AIProviderType.DOUBAO -> QuotaResult.Unsupported(
            "豆包/火山引擎还剩多少，要用火山账号另外查，这里查不了。下面是这台手机上用过多少次的记录。"
        )
        AIProviderType.CLAUDE -> QuotaResult.Unsupported(
            "Claude 这里查不到还剩多少（要用管理员的钥匙到官网看）。下面是这台手机上用过多少次的记录。"
        )
        AIProviderType.OPENAI_COMPATIBLE -> QuotaResult.Unsupported(
            "OpenAI 这里查不到还剩多少（要用管理员的钥匙到官网看）。下面是这台手机上用过多少次的记录。"
        )
        else -> QuotaResult.Unsupported(
            "这一家这里查不到还剩多少。下面是这台手机上用过多少次的记录。"
        )
    }

    suspend fun fetchQuota(config: AIConfig): QuotaResult {
        if (!supportsBalance(config)) return unsupportedFor(config)
        if (config.apiKey.isBlank()) return QuotaResult.Failure("还没填 API Key（AI 服务的钥匙），查不了还剩多少")
        return try {
            withContext(Dispatchers.IO) { fetchDeepSeekBalance(config) }
        } catch (e: AIError) {
            QuotaResult.Failure(e.message ?: "没查到，再试一次")
        } catch (e: IOException) {
            QuotaResult.Failure(
                when (e) {
                    is UnknownHostException -> "网络不通，检查一下再试"
                    is SocketTimeoutException -> "等太久了，检查一下网络再试"
                    is SSLException -> "网络连接不安全或连不上，检查一下网络和手机时间"
                    else -> "网络不通，检查一下再试"
                }
            )
        } catch (e: Exception) {
            QuotaResult.Failure("没查到，再试一次")
        }
    }

    private fun fetchDeepSeekBalance(config: AIConfig): QuotaResult {
        val client = OkHttpClient.Builder()
            .callTimeout(config.sanitized().timeoutSec.coerceAtMost(15), TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url(DEEPSEEK_BALANCE_URL)
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                // 不读响应体原文，只报状态码分类（与 AI 调用一致）。
                throw AIError.Http(
                    response.code,
                    when (response.code) {
                        401, 403 -> "钥匙不对（检查一下 API Key，也就是 AI 服务的钥匙）"
                        429 -> "问得太勤了，等一会儿再查"
                        in 500..599 -> "AI 那边暂时出问题了，等一会儿再查"
                        else -> "这次没查成，再试一次"
                    }
                )
            }
            val body = response.body ?: throw AIError.Parse("没查到还剩多少，再试一次")
            val source = body.source()
            source.request(MAX_QUOTA_BYTES + 1)
            if (source.buffer.size > MAX_QUOTA_BYTES) throw AIError.Parse("回的话太长了，没读完，再试一次")
            return parseDeepSeekBalance(source.buffer.readUtf8(), System.currentTimeMillis())
        }
    }

    /** 解析官方响应；格式异常抛 Parse 分类，不带原文。 */
    fun parseDeepSeekBalance(raw: String, fetchedAtMs: Long): QuotaResult.Balance {
        val json = try {
            JSONObject(raw)
        } catch (e: Exception) {
            throw AIError.Parse("回的话没看懂，没查到还剩多少，再试一次")
        }
        val infos = mutableListOf<BalanceInfo>()
        val array = json.optJSONArray("balance_infos")
        if (array != null) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                infos += BalanceInfo(
                    currency = item.optString("currency", ""),
                    totalBalance = item.optString("total_balance", ""),
                    grantedBalance = item.optString("granted_balance", ""),
                    toppedUpBalance = item.optString("topped_up_balance", "")
                )
            }
        }
        if (infos.isEmpty()) throw AIError.Parse("没查到还剩多少，再试一次")
        return QuotaResult.Balance(
            isAvailable = json.optBoolean("is_available", false),
            infos = infos,
            fetchedAtMs = fetchedAtMs
        )
    }

    private const val MAX_QUOTA_BYTES = 256L * 1024L
}

/** 本地用量统计快照（按服务商分开记）。 */
data class UsageStats(
    val todayCalls: Int,
    val todaySuccess: Int,
    val todayFailure: Int,
    val todayEstTokens: Long,
    val monthCalls: Int,
    val monthSuccess: Int,
    val monthFailure: Int,
    val monthEstTokens: Long
)

/**
 * 本地 AI 用量统计：只记次数/成败/估算 token，不记任何内容与 Key。
 * 从本功能接入起开始记（此前无记录，显示 0 属实）。缓存命中不发请求、不计数。
 */
object AIUsageStore {

    private const val PREFS = "ai_usage"

    /** 粗估 token：中英混合按约 2 字符/token，向上取整；仅供参考，UI 标注估算。 */
    fun estimateTokens(chars: Int): Long =
        if (chars <= 0) 0 else ceil(chars / 2.0).toLong()

    fun record(
        context: Context,
        provider: AIProviderType,
        success: Boolean,
        promptChars: Int,
        responseChars: Int,
        nowMs: Long = System.currentTimeMillis()
    ) {
        runCatching {
            val prefs = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            val tokens = estimateTokens(promptChars + responseChars)
            for (prefix in listOf(dayKey(provider, nowMs), monthKey(provider, nowMs))) {
                editor.putInt("$prefix.calls", prefs.getInt("$prefix.calls", 0) + 1)
                val outcome = if (success) "ok" else "fail"
                editor.putInt("$prefix.$outcome", prefs.getInt("$prefix.$outcome", 0) + 1)
                editor.putLong("$prefix.tokens", prefs.getLong("$prefix.tokens", 0L) + tokens)
            }
            editor.apply()
        }
    }

    fun stats(
        context: Context,
        provider: AIProviderType,
        nowMs: Long = System.currentTimeMillis()
    ): UsageStats {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun read(prefix: String): IntArray = intArrayOf(
            prefs.getInt("$prefix.calls", 0),
            prefs.getInt("$prefix.ok", 0),
            prefs.getInt("$prefix.fail", 0)
        )
        val day = read(dayKey(provider, nowMs))
        val month = read(monthKey(provider, nowMs))
        return UsageStats(
            todayCalls = day[0], todaySuccess = day[1], todayFailure = day[2],
            todayEstTokens = prefs.getLong("${dayKey(provider, nowMs)}.tokens", 0L),
            monthCalls = month[0], monthSuccess = month[1], monthFailure = month[2],
            monthEstTokens = prefs.getLong("${monthKey(provider, nowMs)}.tokens", 0L)
        )
    }

    fun dayKey(provider: AIProviderType, nowMs: Long): String =
        "d_" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowMs)) + "_" + provider.name

    fun monthKey(provider: AIProviderType, nowMs: Long): String =
        "m_" + SimpleDateFormat("yyyyMM", Locale.US).format(Date(nowMs)) + "_" + provider.name
}
