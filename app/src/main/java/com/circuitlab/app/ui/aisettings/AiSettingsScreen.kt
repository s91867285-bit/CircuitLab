package com.circuitlab.app.ui.aisettings

import android.content.Intent
import android.util.Log
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ai.AIConfig
import com.circuitlab.app.ai.AIConfigStore
import com.circuitlab.app.ai.AIProviderType
import com.circuitlab.app.ai.AIQuotaService
import com.circuitlab.app.ai.AIService
import com.circuitlab.app.ai.AIUsageStore
import com.circuitlab.app.ai.QuotaResult
import com.circuitlab.app.ai.validateBaseUrl
import com.circuitlab.app.ui.common.ExpandableSection
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.ScrollHighRefresh
import com.circuitlab.app.ui.common.rememberAccentColor
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.glass.GlassSlider
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.LabTextFormat
import com.circuitlab.app.ui.theme.Tokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AI 设置页（Compose 版，照搬英语助手 AiSettingsActivity 逻辑）：
 * 服务商选择（切换自动填默认 BaseURL/模型，自定义保留当前填写）、
 * BaseURL、API Key 密码框+显隐+清除（确认框，只清 Key 保留其他设置）、
 * 模型、温度玻璃滑杆（0–2，步进 0.1）、超时、MaxTokens、启用开关、
 * 测试连接（测未保存表单配置）、保存、额度卡+刷新、直连风险警告、
 * 未保存脏标记、状态徽章。
 *
 * @param onBack 非空时顶部显示「‹ 返回」（二级页用法）；内嵌 Tab 时传 null
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiSettingsScreen(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val store = remember { AIConfigStore(context) }
    // 加密存储首次加载（MasterKey+解密）可能阻塞主线程数十至数百 ms：
    // 缓存命中直接用（重进页零闪烁），未命中 IO 异步加载后才出表单。
    var initial by remember { mutableStateOf(store.peekCached()) }
    LaunchedEffect(store) {
        if (initial == null) {
            initial = runCatching { store.loadAsync() }.getOrDefault(AIConfig())
        }
    }
    val loaded = initial
    if (loaded == null) {
        Column(modifier.fillMaxSize().padding(20.dp)) {
            SectionTitle("AI 设置", "正在读这台手机上存的 AI 设置…")
        }
        return
    }
    AiSettingsForm(loaded, modifier, onBack)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiSettingsForm(
    initial: AIConfig,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { AIConfigStore(context) }

    var provider by remember { mutableStateOf(initial.provider) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var model by remember { mutableStateOf(initial.model) }
    var timeoutText by remember { mutableStateOf(initial.timeoutSec.toString()) }
    var maxTokensText by remember { mutableStateOf(initial.maxTokens.toString()) }
    var temperature by remember {
        mutableStateOf(((initial.temperature * 10).roundToInt().coerceIn(0, 20)) / 10.0)
    }
    var keyVisible by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(false) } // 高级设置默认折叠
    val accent = rememberAccentColor()
    // 自定义服务商必须填 Base URL：切到自定义时自动展开高级设置
    LaunchedEffect(provider) {
        if (provider == AIProviderType.CUSTOM) advancedExpanded = true
    }
    var showClearConfirm by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultIsError by remember { mutableStateOf(false) }
    var resultIsSuccess by remember { mutableStateOf(false) }
    var savedSnapshot by remember { mutableStateOf(snapshotOf(initial)) }

    // 额度卡状态
    var quotaBalance by remember { mutableStateOf("") }
    var quotaDetail by remember { mutableStateOf("") }
    var quotaUpdated by remember { mutableStateOf("") }
    var quotaUsage by remember { mutableStateOf("") }
    var quotaLinkUrl by remember { mutableStateOf<String?>(null) }
    var quotaLinkLabel by remember { mutableStateOf<String?>(null) }
    var quotaLoading by remember { mutableStateOf(false) }
    var lastQuotaFetchAt by remember { mutableStateOf(0L) }
    var lastQuotaProvider by remember { mutableStateOf<AIProviderType?>(null) }

    fun setResult(message: String, error: Boolean = false, success: Boolean = false) {
        resultMessage = message
        resultIsError = error
        resultIsSuccess = success
    }

    fun formSnapshot(): String = listOf(
        provider.name, enabled.toString(), baseUrl.trim().trimEnd('/'),
        apiKey.trim(), model.trim(), timeoutText.trim(), maxTokensText.trim(),
        (temperature * 10).roundToInt().toString()
    ).joinToString("|")

    val dirty = formSnapshot() != savedSnapshot

    /** 从表单构建配置；校验失败返回 null 并把原因写到结果区（与英语助手一致）。 */
    fun readForm(): AIConfig? {
        val url = baseUrl.trim().trimEnd('/')
        val timeout = timeoutText.trim().toLongOrNull()
        val maxTokens = maxTokensText.trim().toIntOrNull()
        val problem = when {
            validateBaseUrl(url) != null -> validateBaseUrl(url)
            model.isBlank() -> "还没填模型（选哪个 AI）；豆包要填开通后给的名字或 ep- 开头的编号"
            timeout == null || timeout !in 5..300 -> "等多久（超时）要填 5–300 之间的整数秒"
            maxTokens == null || maxTokens !in 64..32768 -> "一次最多说多长（Max Tokens）要填 64–32768 之间的整数"
            else -> null
        }
        if (problem != null) {
            setResult("还没保存：$problem", error = true)
            return null
        }
        return AIConfig(
            enabled = enabled,
            provider = provider,
            baseUrl = url,
            apiKey = apiKey.trim(),
            model = model.trim(),
            timeoutSec = timeout!!,
            maxTokens = maxTokens!!,
            temperature = temperature
        )
    }

    // 只取缓存快照拼表单字段，不在主线程同步解密读盘
    fun quotaConfig(): AIConfig = (store.peekCached() ?: initial).copy(
        provider = provider,
        baseUrl = baseUrl.trim().trimEnd('/'),
        apiKey = apiKey.trim()
    )

    fun updateQuotaUsage(config: AIConfig) {
        // 用量统计读 prefs 移 IO；异常只隐藏用量行，不带崩额度卡/整页。
        scope.launch {
            val stats = withContext(Dispatchers.IO) {
                runCatching { AIUsageStore.stats(context, config.provider) }.getOrNull()
            }
            if (stats == null) {
                quotaUsage = ""
                return@launch
            }
            quotaUsage =
            "这台手机上用过多少（${config.provider.displayName}）：今天 ${stats.todayCalls} 次" +
                "（成功 ${stats.todaySuccess} / 失败 ${stats.todayFailure}），大约 ${stats.todayEstTokens} token（AI 按这个算用量）；" +
                "这个月 ${stats.monthCalls} 次（成功 ${stats.monthSuccess} / 失败 ${stats.monthFailure}），" +
                "大约 ${stats.monthEstTokens} token"
        }
    }

    /**
     * 刷新 API 额度：DeepSeek 走官方余额接口真实查询；其余服务商如实显示
     * 无余额接口 + 本地用量。自动刷新 60 秒内不重复（防频繁），手动不限。
     */
    fun refreshQuota(manual: Boolean) {
        val config = quotaConfig()
        updateQuotaUsage(config)
        if (!AIQuotaService.supportsBalance(config)) {
            val unsupported = AIQuotaService.unsupportedFor(config)
            quotaBalance = "这里查不到还剩多少"
            quotaDetail = unsupported.reason
            quotaUpdated = ""
            quotaLinkUrl = unsupported.linkUrl
            quotaLinkLabel = unsupported.linkLabel
            return
        }
        quotaLinkUrl = null
        quotaLinkLabel = null
        if (config.apiKey.isBlank()) {
            quotaBalance = "还没填钥匙"
            quotaDetail = "填好并保存 DeepSeek 的 API Key（AI 服务的钥匙）后，这里能查到还剩多少钱。"
            quotaUpdated = ""
            return
        }
        val now = System.currentTimeMillis()
        if (quotaLoading) return
        if (!manual && lastQuotaProvider == config.provider && now - lastQuotaFetchAt < 60_000) return
        quotaLoading = true
        lastQuotaFetchAt = now
        lastQuotaProvider = config.provider
        quotaDetail = "正在查 DeepSeek 还剩多少钱…"
        scope.launch {
            val result = try {
                AIQuotaService.fetchQuota(config)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                QuotaResult.Failure("没查到，再试一次")
            }
            quotaLoading = false
            // 查询期间用户已切服务商：不把旧结果写到新服务商卡上。
            if (provider != config.provider) {
                runCatching { refreshQuota(manual = false) }
                    .onFailure { Log.e("AiSettings", "refreshQuota failed", it) }
                return@launch
            }
            updateQuotaUsage(config)
            when (result) {
                is QuotaResult.Balance -> {
                    val first = result.infos.firstOrNull()
                    quotaBalance = if (first != null) "${first.currency} ${first.totalBalance}" else "—"
                    quotaDetail = result.infos.joinToString("\n") { info ->
                        "${info.currency}：总余额 ${info.totalBalance}" +
                            "（赠送 ${info.grantedBalance} / 充值 ${info.toppedUpBalance}）"
                    } + if (result.isAvailable) "\n钱还够，可以正常用" else "\n钱不太够了，用的时候可能会失败"
                    quotaUpdated = "更新于 " + SimpleDateFormat("HH:mm:ss", Locale.US)
                        .format(Date(result.fetchedAtMs)) + "（DeepSeek 官方数据）"
                }
                is QuotaResult.Unsupported -> {
                    quotaBalance = "这里查不到还剩多少"
                    quotaDetail = result.reason
                    quotaUpdated = ""
                    quotaLinkUrl = result.linkUrl
                    quotaLinkLabel = result.linkLabel
                }
                is QuotaResult.Failure -> {
                    quotaBalance = "没查到"
                    quotaDetail = result.message
                    quotaUpdated = "更新于 " + SimpleDateFormat("HH:mm:ss", Locale.US)
                        .format(Date()) + "，点「刷新额度」再试"
                }
            }
        }
    }

    /** 额度刷新统一入口：同步段任何异常只记录并复位 loading，绝不带崩页面。 */
    fun refreshQuotaSafely(manual: Boolean) {
        runCatching { refreshQuota(manual) }
            .onFailure { e ->
                Log.e("AiSettings", "refreshQuota failed", e)
                quotaLoading = false
            }
    }

    // 进页 / 切服务商时自动刷新额度（60 秒节流在 refreshQuota 内）。
    LaunchedEffect(provider) { refreshQuotaSafely(manual = false) }

    fun applyProviderDefaults(p: AIProviderType) {
        if (p == AIProviderType.CUSTOM) {
            setResult("已换成自定义：请填 Base URL（AI 服务的网址）和模型（选哪个 AI），要用 OpenAI 那种填法。")
            return
        }
        baseUrl = p.defaultBaseUrl
        model = p.defaultModel
        setResult(
            if (p == AIProviderType.DOUBAO) {
                "已填好豆包的默认网址；模型那里请填火山引擎开通后给的名字，或 ep- 开头的编号。"
            } else {
                "已填好 ${p.displayName} 的默认网址和模型，需要的话可以改。"
            }
        )
    }

    fun save() {
        val config = readForm() ?: return
        scope.launch {
        if (!runCatching { store.saveAsync(config) }.getOrDefault(false)) {
            setResult("没保存好：手机上存设置的地方暂时用不了，再试一次。", error = true)
            return@launch
        }
        // 让 AIService 立即读到新配置，无需重启 App。
        runCatching { AIService.init(context) }
        savedSnapshot = snapshotOf(config)
        setResult(
            when {
                !config.enabled -> "已保存。AI 的总开关还没打开，所以 AI 还不能用（手机自己算电路不受影响）。"
                config.apiKey.isBlank() -> "已保存，但还没填 API Key（AI 服务的钥匙），AI 还用不了。"
                else -> "已保存：${config.provider.displayName} / ${config.model}"
            },
            success = config.enabled && config.apiKey.isNotBlank()
        )
        Toast.makeText(context, "AI 设置已保存", Toast.LENGTH_SHORT).show()
        refreshQuotaSafely(manual = true)
        }
    }

    fun clearKey() {
        apiKey = ""
        scope.launch {
        val cleared = (store.peekCached() ?: runCatching { store.loadAsync() }
            .getOrDefault(AIConfig())).copy(apiKey = "")
        if (!runCatching { store.saveAsync(cleared) }.getOrDefault(false)) {
            setResult("没清掉：手机上存设置的地方暂时用不了，再试一次。", error = true)
            return@launch
        }
        runCatching { AIService.init(context) }
        savedSnapshot = snapshotOf(cleared)
        setResult("已清掉这台手机上存的 API Key（钥匙），其他设置还在。如果钥匙可能被别人知道了，请到服务商那里把它作废、换一把新的。")
        Toast.makeText(context, "钥匙已清掉", Toast.LENGTH_SHORT).show()
        refreshQuotaSafely(manual = true)
        }
    }

    fun testConnection() {
        val form = readForm() ?: return
        if (form.apiKey.isBlank()) {
            setResult("请先填 API Key（AI 服务的钥匙），再测试能不能连上。", error = true)
            return
        }
        // 测试时临时视为启用，允许在打开总开关前先验证配置。
        val config = form.copy(enabled = true)
        val dirtyAtTest = dirty
        testing = true
        setResult("正在试着连上 ${config.provider.displayName} / ${config.model} …")
        scope.launch {
            val result = try {
                AIService.testConnection(config)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            testing = false
            result.fold(
                onSuccess = {
                    setResult(
                        if (dirtyAtTest) {
                            "连上了：$it。这次试的是还没保存的填写，点「保存」后才算数。"
                        } else {
                            "连上了：$it（用的是已保存的填写）。"
                        },
                        success = true
                    )
                },
                onFailure = {
                    setResult("没连上：${it.message ?: "检查一下网络和上面的填写，再试一次"}", error = true)
                }
            )
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清掉钥匙？", color = LabColors.TextPrimary) },
            text = { Text("会清掉这台手机上存的 API Key（AI 服务的钥匙），其他设置还在。确定清掉吗？", color = LabColors.TextSecondary) },
            confirmButton = {
                TextButton(onClick = { showClearConfirm = false; clearKey() }) {
                    Text("清掉", color = LabColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("取消", color = LabColors.TextSecondary)
                }
            },
            containerColor = LabColors.Surface
        )
    }

    val scrollState = rememberScrollState()
    ScrollHighRefresh { scrollState.isScrollInProgress }
    Column(
        modifier.fillMaxSize().statusBarsPadding().verticalScroll(scrollState).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (onBack != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 52.dp).widthIn(min = 88.dp)) { Text("‹ 返回", color = accent, style = MaterialTheme.typography.titleMedium) }
                Text("AI 设置", style = MaterialTheme.typography.titleLarge, color = LabColors.TextPrimary)
            }
        } else {
            SectionTitle("AI 设置", "哪一家的 AI · 选哪个 AI · 还剩多少（钥匙只存在这台手机上）", accent = accent)
        }

        // 状态徽章：未配置 Key 优先，其次启用/未启用（与英语助手一致）
        val (statusLabel, statusColor) = when {
            apiKey.isBlank() -> "还没填钥匙" to MaterialTheme.colorScheme.tertiary
            enabled -> "AI 已打开" to accent
            else -> "AI 没打开" to LabColors.TextSecondary
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
            Spacer(Modifier.size(8.dp))
            Text(statusLabel, color = statusColor, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.size(12.dp))
            Text(
                provider.displayName + " / " + model.ifBlank { "还没填" },
                color = LabColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        // 启用开关
        GlassCard(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable { enabled = !enabled },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text("打开 AI", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                    Text(
                        "关掉后不会把任何东西发给 AI，手机自己算电路不受影响",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LabColors.TextSecondary
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = LabColors.Background,
                        checkedTrackColor = accent,
                        uncheckedThumbColor = LabColors.TextSecondary,
                        uncheckedTrackColor = LabColors.SurfaceVariant
                    )
                )
            }
        }

        // 服务商选择
        SectionTitle("服务商（哪一家的 AI）", "换一家时，会自动填好默认网址和模型")
        GlassCard(Modifier.fillMaxWidth()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AIProviderType.values().forEach { p ->
                    val selected = provider == p
                    Box(
                        Modifier.heightIn(min = Tokens.Touch.min).clip(RoundedCornerShape(14.dp))
                            .background(if (selected) accent else LabColors.SurfaceVariant)
                            .border(
                                1.dp,
                                if (selected) accent else LabColors.Outline,
                                RoundedCornerShape(14.dp)
                            )
                            .clickable {
                                if (provider != p) {
                                    provider = p
                                    applyProviderDefaults(p)
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            p.displayName,
                            color = if (selected) LabColors.Background else LabColors.TextPrimary,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }

        // 连接配置（常用项）：API Key（掩码显示）+ 模型
        SectionTitle("填钥匙和模型")
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AiTextField(
                    label = "API Key（AI 服务的钥匙）",
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    keyboardType = KeyboardType.Password,
                    visualTransformation = if (keyVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailing = {
                        TextButton(
                            onClick = { keyVisible = !keyVisible },
                            modifier = Modifier.heightIn(min = Tokens.Touch.min)
                        ) {
                            Text(if (keyVisible) "隐藏" else "显示", color = LabColors.Secondary)
                        }
                    }
                )
                if (apiKey.isNotBlank() && !keyVisible) {
                    Text(
                        "现在的钥匙：${LabTextFormat.maskSecret(apiKey)}（只显示一部分，只存在这台手机上）",
                        style = MaterialTheme.typography.bodySmall,
                        color = LabColors.TextTertiary,
                        maxLines = 1
                    )
                }
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(
                        onClick = { showClearConfirm = true },
                        enabled = apiKey.isNotBlank(),
                        modifier = Modifier.heightIn(min = Tokens.Touch.min)
                    ) {
                        Text(
                            "清掉钥匙",
                            color = if (apiKey.isNotBlank()) LabColors.Danger else LabColors.TextTertiary
                        )
                    }
                }
                AiTextField(
                    label = if (provider == AIProviderType.DOUBAO) "模型（开通后给的名字，或 ep- 开头的编号）" else "模型（选哪个 AI）",
                    value = model,
                    onValueChange = { model = it }
                )
            }
        }

        // 高级设置（默认折叠）：Base URL / 超时 / Max Tokens / 温度
        ExpandableSection(
            title = "更多设置（一般不用改）",
            summary = "Base URL 网址 · 等多久 · 一次说多长 · 温度",
            expanded = advancedExpanded,
            onToggle = { advancedExpanded = !advancedExpanded },
            accent = accent
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AiTextField(
                    label = "Base URL（AI 服务的网址，https 开头）",
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    keyboardType = KeyboardType.Uri
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) {
                        AiTextField(
                            label = "等多久算超时（秒，5–300）",
                            value = timeoutText,
                            onValueChange = { timeoutText = it.filter { c -> c.isDigit() } },
                            keyboardType = KeyboardType.Number
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        AiTextField(
                            label = "最多说多长（64–32768）",
                            value = maxTokensText,
                            onValueChange = { maxTokensText = it.filter { c -> c.isDigit() } },
                            keyboardType = KeyboardType.Number
                        )
                    }
                }
                Column {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("温度（回答有多稳）", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                        Text(
                            String.format(Locale.US, "%.1f", temperature),
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    GlassSlider(
                        value = temperature.toFloat(),
                        valueRange = 0f..2f,
                        onValueChange = { v ->
                            temperature = ((v * 10).roundToInt().coerceIn(0, 20)) / 10.0
                        },
                        modifier = Modifier.fillMaxWidth().height(42.dp)
                    )
                    Text(
                        "越低回答越稳、越照规矩（电路题建议 0.2–0.4），越高越容易放飞、说错",
                        style = MaterialTheme.typography.labelMedium,
                        color = LabColors.TextTertiary
                    )
                }
            }
        }

        // 测试 / 保存
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { testConnection() },
                enabled = !testing,
                modifier = Modifier.weight(1f).heightIn(min = Tokens.Touch.comfortable)
            ) {
                Text(if (testing) "正在试…" else "试试能不能连上", color = LabColors.Secondary)
            }
            Button(
                onClick = { save() },
                modifier = Modifier.weight(1f).heightIn(min = Tokens.Touch.comfortable),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = LabColors.Background
                )
            ) {
                Text("保存")
            }
        }
        if (dirty) {
            Text(
                "有改动还没保存",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
        if (resultMessage.isNotBlank()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(8.dp).clip(CircleShape).background(
                            when {
                                resultIsError -> LabColors.Danger
                                resultIsSuccess -> MaterialTheme.colorScheme.primary
                                else -> LabColors.Secondary
                            }
                        )
                    )
                    Spacer(Modifier.size(10.dp))
                    Text(
                        resultMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (resultIsError) LabColors.Danger else LabColors.TextSecondary
                    )
                }
            }
        }

        // 额度卡
        SectionTitle("还剩多少额度", provider.displayName)
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    quotaBalance.ifBlank { "—" },
                    style = MaterialTheme.typography.headlineMedium,
                    color = LabColors.TextPrimary
                )
                if (quotaDetail.isNotBlank()) {
                    Text(quotaDetail, style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
                }
                if (quotaUsage.isNotBlank()) {
                    Text(quotaUsage, style = MaterialTheme.typography.bodyMedium, color = LabColors.TextTertiary)
                }
                if (quotaUpdated.isNotBlank()) {
                    Text(quotaUpdated, style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { refreshQuotaSafely(manual = true) },
                        enabled = !quotaLoading,
                        modifier = Modifier.heightIn(min = Tokens.Touch.comfortable)
                    ) {
                        Text(if (quotaLoading) "查询中…" else "刷新额度", color = LabColors.Secondary)
                    }
                    val link = quotaLinkUrl
                    if (link != null) {
                        OutlinedButton(
                            modifier = Modifier.heightIn(min = Tokens.Touch.comfortable),
                            onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
                            }.onFailure {
                                Toast.makeText(context, "打不开浏览器", Toast.LENGTH_SHORT).show()
                            }
                            }
                        ) {
                            Text(quotaLinkLabel ?: "打开官网看额度", color = LabColors.Secondary)
                        }
                    }
                }
            }
        }

        // 直连风险警告
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("钥匙安全说明", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
                Text(
                    "这个软件直接连你选的 AI 服务商：API Key（钥匙）只存在这台手机上、锁好了，" +
                        "只会发到上面填的 Base URL（网址），不经过别的服务器。" +
                        "发过去的是题目文字，还有你自己点按钮拍照认电路时的题目图片。" +
                        "钥匙存在手机里，如果这个软件要发给很多人用，最好改成经过自己的服务器转发，" +
                        "免得钥匙被别人拿走乱用。如果钥匙可能被别人知道了，马上到服务商那里把它作废、换一把新的。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary
                )
            }
        }

        Spacer(Modifier.height(90.dp))
    }
}

/** 表单快照：字段拼接比对即可，不做结构化比较（与英语助手一致）。 */
private fun snapshotOf(config: AIConfig): String = listOf(
    config.provider.name, config.enabled.toString(), config.baseUrl.trim().trimEnd('/'),
    config.apiKey.trim(), config.model.trim(), config.timeoutSec.toString(),
    config.maxTokens.toString(),
    ((config.temperature * 10).roundToInt().coerceIn(0, 20)).toString()
).joinToString("|")

@Composable
private fun AiTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = visualTransformation,
        trailingIcon = trailing,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = LabColors.TextPrimary,
            unfocusedTextColor = LabColors.TextPrimary,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = LabColors.Outline,
            focusedLabelColor = MaterialTheme.colorScheme.primary,
            unfocusedLabelColor = LabColors.TextSecondary,
            cursorColor = MaterialTheme.colorScheme.primary
        ),
        modifier = Modifier.fillMaxWidth()
    )
}
