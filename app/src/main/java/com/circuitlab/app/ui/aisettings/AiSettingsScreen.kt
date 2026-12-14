package com.circuitlab.app.ui.aisettings

import android.content.Intent
import android.util.Log
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.circuitlab.app.ui.glass.components.GlassActionButton
import com.circuitlab.app.ui.glass.components.GlassButton
import com.circuitlab.app.ui.glass.components.GlassChip
import com.circuitlab.app.ui.glass.components.GlassDialog
import com.circuitlab.app.ui.glass.components.GlassSelect
import com.circuitlab.app.ui.glass.components.GlassSlideToConfirm
import com.circuitlab.app.ui.glass.components.GlassTextInput
import com.circuitlab.app.ui.glass.components.GlassToast
import com.circuitlab.app.ui.glass.components.liquidPress
import com.circuitlab.app.ui.glass.components.rememberGlassPressFraction
import com.circuitlab.app.ui.glass.components.glassSurface
import com.circuitlab.app.ui.glass.engine.GlassRole
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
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
import com.circuitlab.app.ui.common.LabSwitch
import com.circuitlab.app.ui.common.PageTitle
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
import com.circuitlab.app.ui.glass.components.glassSpring
import com.circuitlab.app.ui.glass.components.liquidClickable
import com.circuitlab.app.ui.glass.engine.GlassSpringKind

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
            SectionTitle("AI 设置", "正在读取本机 AI 设置…")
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
    // 本次进页后是否成功保存过：初始无脏不冒充「已保存」液滴完成态
    var savedOnce by remember { mutableStateOf(false) }

    /** 从表单构建配置；校验失败返回 null 并把原因写到结果区（与英语助手一致）。 */
    fun readForm(): AIConfig? {
        val url = baseUrl.trim().trimEnd('/')
        val timeout = timeoutText.trim().toLongOrNull()
        val maxTokens = maxTokensText.trim().toIntOrNull()
        val problem = when {
            validateBaseUrl(url) != null -> validateBaseUrl(url)
            model.isBlank() -> "未填写模型名称；豆包须填写模型名称或接入点 ID（ep- 开头）"
            timeout == null || timeout !in 5..300 -> "超时时间须为 5–300 的整数秒"
            maxTokens == null || maxTokens !in 64..32768 -> "最大输出长度（Max Tokens）须为 64–32768 的整数"
            else -> null
        }
        if (problem != null) {
            setResult("未保存：$problem", error = true)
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
            "本机用量（${config.provider.displayName}）：今天 ${stats.todayCalls} 次" +
                "（成功 ${stats.todaySuccess} / 失败 ${stats.todayFailure}），约 ${stats.todayEstTokens} tokens；" +
                "这个月 ${stats.monthCalls} 次（成功 ${stats.monthSuccess} / 失败 ${stats.monthFailure}），" +
                "约 ${stats.monthEstTokens} tokens"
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
            quotaBalance = "该服务商不支持额度查询"
            quotaDetail = unsupported.reason
            quotaUpdated = ""
            quotaLinkUrl = unsupported.linkUrl
            quotaLinkLabel = unsupported.linkLabel
            return
        }
        quotaLinkUrl = null
        quotaLinkLabel = null
        if (config.apiKey.isBlank()) {
            quotaBalance = "未填写 API Key"
            quotaDetail = "填写并保存 DeepSeek API Key 后可在此查询余额。"
            quotaUpdated = ""
            return
        }
        val now = System.currentTimeMillis()
        if (quotaLoading) return
        if (!manual && lastQuotaProvider == config.provider && now - lastQuotaFetchAt < 60_000) return
        quotaLoading = true
        lastQuotaFetchAt = now
        lastQuotaProvider = config.provider
        quotaDetail = "正在查询 DeepSeek 余额…"
        scope.launch {
            val result = try {
                AIQuotaService.fetchQuota(config)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                QuotaResult.Failure("查询失败，请重试")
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
                    } + if (result.isAvailable) "\n余额充足" else "\n余额不足，调用可能失败"
                    quotaUpdated = "更新于 " + SimpleDateFormat("HH:mm:ss", Locale.US)
                        .format(Date(result.fetchedAtMs)) + "（DeepSeek 官方数据）"
                }
                is QuotaResult.Unsupported -> {
                    quotaBalance = "该服务商不支持额度查询"
                    quotaDetail = result.reason
                    quotaUpdated = ""
                    quotaLinkUrl = result.linkUrl
                    quotaLinkLabel = result.linkLabel
                }
                is QuotaResult.Failure -> {
                    quotaBalance = "查询失败"
                    quotaDetail = result.message
                    quotaUpdated = "更新于 " + SimpleDateFormat("HH:mm:ss", Locale.US)
                        .format(Date()) + "，点击「刷新额度」重试"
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
            setResult("已切换为自定义：请填写 Base URL 与模型名称，接口须兼容 OpenAI 格式。")
            return
        }
        baseUrl = p.defaultBaseUrl
        model = p.defaultModel
        setResult(
            if (p == AIProviderType.DOUBAO) {
                "已填入豆包默认 Base URL；模型名称请填写火山引擎模型名称或接入点 ID（ep- 开头）。"
            } else {
                "已填入 ${p.displayName} 默认 Base URL 与模型，可按需修改。"
            }
        )
    }

    fun save() {
        val config = readForm() ?: return
        scope.launch {
        if (!runCatching { store.saveAsync(config) }.getOrDefault(false)) {
            setResult("保存失败：本地存储暂时不可用，请重试。", error = true)
            return@launch
        }
        // 让 AIService 立即读到新配置，无需重启 App。
        runCatching { AIService.init(context) }
        savedSnapshot = snapshotOf(config)
        savedOnce = true
        setResult(
            when {
                !config.enabled -> "已保存。AI 总开关未开启，AI 功能不可用（本地电路计算不受影响）。"
                config.apiKey.isBlank() -> "已保存，但未填写 API Key，AI 功能不可用。"
                else -> "已保存：${config.provider.displayName} / ${config.model}"
            },
            success = config.enabled && config.apiKey.isNotBlank()
        )
        GlassToast.show("AI 设置已保存")
        refreshQuotaSafely(manual = true)
        }
    }

    fun clearKey() {
        apiKey = ""
        scope.launch {
        val cleared = (store.peekCached() ?: runCatching { store.loadAsync() }
            .getOrDefault(AIConfig())).copy(apiKey = "")
        if (!runCatching { store.saveAsync(cleared) }.getOrDefault(false)) {
            setResult("清除失败：本地存储暂时不可用，请重试。", error = true)
            return@launch
        }
        runCatching { AIService.init(context) }
        savedSnapshot = snapshotOf(cleared)
        setResult("已清除本机保存的 API Key，其他设置保留。如密钥可能已泄露，请在服务商处吊销并重新生成。")
        GlassToast.show("API Key 已清除")
        refreshQuotaSafely(manual = true)
        }
    }

    fun testConnection() {
        val form = readForm() ?: return
        if (form.apiKey.isBlank()) {
            setResult("请先填写 API Key，再测试连接。", error = true)
            return
        }
        // 测试时临时视为启用，允许在打开总开关前先验证配置。
        val config = form.copy(enabled = true)
        val dirtyAtTest = dirty
        testing = true
        setResult("正在连接 ${config.provider.displayName} / ${config.model} …")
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
                            "连接成功：$it。本次测试使用未保存的配置，点击「保存」后生效。"
                        } else {
                            "连接成功：$it（使用已保存配置）。"
                        },
                        success = true
                    )
                },
                onFailure = {
                    setResult("连接失败：${it.message ?: "检查一下网络和上面的填写，再试一次"}", error = true)
                }
            )
        }
    }

    if (showClearConfirm) {
        // 玻璃对话框升起 + 滑动确认清除（危险操作防误触）
        GlassDialog(onDismiss = { showClearConfirm = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    "清除 API Key？",
                    style = MaterialTheme.typography.titleLarge,
                    color = LabColors.TextPrimary
                )
                Text(
                    "将清除本机保存的 API Key，其他设置保留。滑动到末端确认清除。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary
                )
                GlassSlideToConfirm(
                    label = "滑动清除 API Key",
                    doneLabel = "已清除",
                    onConfirm = {
                        showClearConfirm = false
                        clearKey()
                    }
                )
                GlassButton(
                    text = "取消",
                    onClick = { showClearConfirm = false },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    val scrollState = rememberScrollState()
    ScrollHighRefresh { scrollState.isScrollInProgress }
    Column(
        modifier.fillMaxSize().statusBarsPadding().verticalScroll(scrollState)
            .padding(horizontal = Tokens.Spacing.page, vertical = Tokens.Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.card)
    ) {
        if (onBack != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val backPress = remember { MutableInteractionSource() }
                val backFraction = rememberGlassPressFraction(
                    backPress, GlassRole.BUTTON
                )
                Box(
                    Modifier.heightIn(min = 52.dp).widthIn(min = 88.dp)
                        .liquidPress(backPress, GlassRole.BUTTON)
                        .clip(RoundedCornerShape(Tokens.Radius.pill))
                        .glassSurface(
                            role = GlassRole.BUTTON, cornerRadiusDp = 999f,
                            pressFraction = { backFraction.value }
                        )
                        .clickable(interactionSource = backPress, indication = null, role = Role.Button) { onBack() }
                        .semantics { contentDescription = "返回" }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) { Text("‹ 返回", color = accent, style = MaterialTheme.typography.titleMedium) }
                Spacer(Modifier.size(10.dp))
                Text(
                    "AI 设置", style = MaterialTheme.typography.titleLarge,
                    color = LabColors.TextPrimary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            PageTitle("AI 设置", "服务商 · 模型 · 额度（API Key 仅保存在本机）")
        }

        // 状态徽章：未配置 Key 优先，其次启用/未启用（与英语助手一致）
        val (statusLabel, statusColor) = when {
            apiKey.isBlank() -> "未填写 API Key" to MaterialTheme.colorScheme.tertiary
            enabled -> "AI 已启用" to accent
            else -> "AI 未启用" to LabColors.TextSecondary
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
            Spacer(Modifier.size(8.dp))
            Text(
                statusLabel, color = statusColor,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.size(12.dp))
            Text(
                provider.displayName + " / " + model.ifBlank { "未填写" },
                color = LabColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        // 启用开关
        GlassCard(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().liquidClickable(GlassRole.ACCORDION) { enabled = !enabled },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text("启用 AI", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                    Text(
                        "关闭后不向 AI 服务发送任何数据，本地电路计算不受影响",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LabColors.TextSecondary
                    )
                }
                LabSwitch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    accent = accent
                )
            }
        }

        // 服务商选择（下拉从按钮液态长出）
        SectionTitle("服务商", "切换服务商时自动填入默认 Base URL 与模型")
        GlassSelect(
            label = "服务商",
            options = AIProviderType.values().map { it.displayName },
            selectedIndex = AIProviderType.values().indexOf(provider).coerceAtLeast(0),
            onSelect = { index ->
                val p = AIProviderType.values()[index]
                if (provider != p) {
                    provider = p
                    applyProviderDefaults(p)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            accent = accent
        )

        // 连接配置（常用项）：API Key（掩码显示）+ 模型
        SectionTitle("API Key 与模型")
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AiTextField(
                    label = "API Key",
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    keyboardType = KeyboardType.Password,
                    visualTransformation = if (keyVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailing = {
                        GlassChip(
                            text = if (keyVisible) "隐藏" else "显示",
                            onClick = { keyVisible = !keyVisible }
                        )
                    }
                )
                if (apiKey.isNotBlank() && !keyVisible) {
                    Text(
                        "当前 API Key：${LabTextFormat.maskSecret(apiKey)}（部分掩码显示，仅保存在本机）",
                        style = MaterialTheme.typography.bodySmall,
                        color = LabColors.TextTertiary,
                        maxLines = 1
                    )
                }
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    GlassButton(
                        text = "清除 API Key",
                        contentColor = if (apiKey.isNotBlank()) {
                            LabColors.Danger
                        } else LabColors.TextTertiary,
                        enabled = apiKey.isNotBlank(),
                        onClick = { showClearConfirm = true }
                    )
                }
                AiTextField(
                    label = if (provider == AIProviderType.DOUBAO) "模型（模型名称或接入点 ID，ep- 开头）" else "模型",
                    value = model,
                    onValueChange = { model = it }
                )
            }
        }

        // 高级设置（默认折叠）：Base URL / 超时 / Max Tokens / 温度
        ExpandableSection(
            title = "高级设置",
            summary = "Base URL · 超时 · 最大输出长度 · 温度",
            expanded = advancedExpanded,
            onToggle = { advancedExpanded = !advancedExpanded },
            accent = accent
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AiTextField(
                    label = "Base URL（https 开头）",
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    keyboardType = KeyboardType.Uri
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) {
                        AiTextField(
                            label = "超时时间（秒，5–300）",
                            value = timeoutText,
                            onValueChange = { timeoutText = it.filter { c -> c.isDigit() } },
                            keyboardType = KeyboardType.Number
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        AiTextField(
                            label = "最大输出长度（64–32768）",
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
                        Text("温度", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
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
                        modifier = Modifier.fillMaxWidth().height(Tokens.Touch.min)
                    )
                    Text(
                        "温度越低输出越稳定（电路题建议 0.2–0.4），越高随机性越强、越易出错",
                        style = MaterialTheme.typography.labelMedium,
                        color = LabColors.TextTertiary
                    )
                }
            }
        }

        // 测试 / 保存
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            GlassButton(
                text = if (testing) "测试中…" else "测试连接",
                onClick = { testConnection() },
                enabled = !testing,
                contentColor = LabColors.Secondary,
                modifier = Modifier.weight(1f)
            )
            // 保存：箭头液滴在保存成功（无脏标记）时熔入按钮
            GlassActionButton(
                label = "保存",
                doneLabel = "已保存",
                done = savedOnce && !dirty,
                onClick = { save() },
                containerColor = accent,
                contentColor = LabColors.Background,
                modifier = Modifier.weight(1f)
            )
        }
        AnimatedVisibility(
            visible = dirty,
            enter = expandVertically(glassSpring(GlassSpringKind.POP)) +
                fadeIn(glassSpring(GlassSpringKind.POP)),
            exit = shrinkVertically(glassSpring(GlassSpringKind.SETTLE)) +
                fadeOut(glassSpring(GlassSpringKind.SETTLE))
        ) {
            Text(
                "有未保存的修改",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
        AnimatedVisibility(
            visible = resultMessage.isNotBlank(),
            enter = expandVertically(glassSpring(GlassSpringKind.POP)) +
                fadeIn(glassSpring(GlassSpringKind.POP)),
            exit = shrinkVertically(glassSpring(GlassSpringKind.SETTLE)) +
                fadeOut(glassSpring(GlassSpringKind.SETTLE))
        ) {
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
        SectionTitle("额度", provider.displayName)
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
                    GlassButton(
                        text = if (quotaLoading) "查询中…" else "刷新额度",
                        onClick = { refreshQuotaSafely(manual = true) },
                        enabled = !quotaLoading,
                        contentColor = LabColors.Secondary,
                        modifier = Modifier.weight(1f)
                    )
                    val link = quotaLinkUrl
                    if (link != null) {
                        GlassButton(
                            text = quotaLinkLabel ?: "打开官网查看额度",
                            contentColor = LabColors.Secondary,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(link))
                                    )
                                }.onFailure {
                                    GlassToast.show("无法打开浏览器")
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 直连风险警告
        GlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("API Key 安全说明", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
                Text(
                    "本应用直连所选 AI 服务商：API Key 仅保存在本机并加密存储，" +
                        "仅发送至上方填写的 Base URL，不经过其他服务器。" +
                        "发送内容为题目文字，以及点击拍照识别时提交的题目图片。" +
                        "API Key 保存在设备本地；如需向多人分发本应用，建议改为经自有服务器转发，" +
                        "避免密钥被他人获取滥用。如密钥可能已泄露，请立即在服务商处吊销并重新生成。",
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
    GlassTextInput(
        label = label,
        value = value,
        onValueChange = onValueChange,
        keyboardType = keyboardType,
        visualTransformation = visualTransformation,
        trailing = trailing
    )
}
