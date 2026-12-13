package com.circuitlab.app.ui.records

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import com.circuitlab.app.ai.AiTextCleaner
import com.circuitlab.app.ui.perf.FrameRateManager
import androidx.compose.animation.core.spring
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.circuitlab.app.ui.glass.liquidPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.dp
import com.circuitlab.app.data.CircuitJson
import com.circuitlab.app.data.db.ProblemEntity
import com.circuitlab.app.data.db.StudyRecordEntity
import com.circuitlab.app.ui.common.AppTopBar
import com.circuitlab.app.ui.common.CountBadge
import com.circuitlab.app.ui.common.EmptyState
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.ScrollHighRefresh
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.common.rememberAccentColor
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 记录页：历史题目 / 错题收藏 / 学习记录三类列表。
 * 数据与回调全部参数传入（默认空），上层从 Room 读取后传入；
 * 点击题目在本页回看题干、电路元件与六步讲解，同时回调 [onProblemClick]
 * 供上层跳转分析页重演。
 */
@Composable
fun RecordsScreen(
    modifier: Modifier = Modifier,
    history: List<ProblemEntity> = emptyList(),
    favorites: List<ProblemEntity> = emptyList(),
    studyRecords: List<StudyRecordEntity> = emptyList(),
    initialTab: Int = 0,
    onProblemClick: (ProblemEntity) -> Unit = {},
    onToggleFavorite: (ProblemEntity) -> Unit = {},
    onDeleteProblem: (ProblemEntity) -> Unit = {},
    onStudyRecordClick: (StudyRecordEntity) -> Unit = {},
    onBack: (() -> Unit)? = null,
    // 空状态行动（如拍照分析）；未接线时回退到 onBack（返回），不留假按钮
    onEmptyAction: (() -> Unit)? = null
) {
    var tab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    var reviewing by remember { mutableStateOf<ProblemEntity?>(null) }
    val accent = rememberAccentColor()
    // 侧滑/系统返回：回看详情先回列表，列表回一级（onBack），不退出 App。
    // 仅对应状态 enabled；与 MainActivity 全局拦截以本页优先（注册更晚）。
    BackHandler(enabled = reviewing != null) { reviewing = null }
    BackHandler(enabled = reviewing == null && onBack != null) {
        runCatching { onBack?.invoke() }
    }

    val current = reviewing
    if (current != null) {
        // 详情二级页：统一弹性转场入场（与实验室/设置二级页同参数）
        ElasticSecondaryEnter(pageKey = current.id, direction = 1) {
            ProblemReview(
                problem = current,
                modifier = modifier,
                onBack = { reviewing = null },
                onToggleFavorite = { runCatching { onToggleFavorite(current) } }
            )
        }
        return
    }

    Column(modifier.fillMaxSize().statusBarsPadding()) {
        // 56dp 统一标题栏（AppTopBar，返回区 ≥44dp）
        AppTopBar(
            title = "记录",
            subtitle = "历史题目、收藏题目与学习记录",
            onBack = onBack,
            accent = accent,
            modifier = Modifier.zIndex(2f)
        )
        Column(
            Modifier.fillMaxSize().padding(horizontal = Tokens.Spacing.page),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        // 等宽 Tab：三项各占 1/3，选中胶囊 + 数量徽标（99+ 封顶）
        // FlClash 式分段：外层全圆胶囊容器、选中段全圆填充
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Tokens.Radius.pill))
                .background(LabColors.Surface)
                .border(Tokens.Stroke.hairline, LabColors.Outline, RoundedCornerShape(Tokens.Radius.pill))
                .padding(Tokens.Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.xs)
        ) {
            listOf(
                "历史" to history.size,
                "收藏" to favorites.size,
                "学习记录" to studyRecords.size
            ).forEachIndexed { i, (label, count) ->
                val selected = tab == i
                Row(
                    Modifier.weight(1f).heightIn(min = Tokens.Touch.min)
                        .clip(RoundedCornerShape(Tokens.Radius.pill))
                        .background(if (selected) Tokens.Colors.SelectedContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable(role = Role.Tab) { tab = i }
                        .padding(horizontal = Tokens.Spacing.sm, vertical = Tokens.Spacing.sm),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        label,
                        color = if (selected) accent else LabColors.TextSecondary,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(6.dp))
                    CountBadge(count, accent, selected = selected)
                }
            }
        }

        when (tab) {
            0 -> ProblemList(
                problems = history,
                emptyTitle = "尚无历史题目",
                emptyDesc = "已完成的题目将显示在这里，可回看讲解。",
                emptyActionLabel = if (onEmptyAction != null) "拍照分析" else if (onBack != null) "返回" else null,
                onEmptyAction = onEmptyAction ?: onBack,
                onClick = { reviewing = it; onProblemClick(it) },
                onToggleFavorite = onToggleFavorite,
                onDelete = onDeleteProblem
            )
            1 -> ProblemList(
                problems = favorites,
                emptyTitle = "尚无收藏题目",
                emptyDesc = "收藏的重点题目将显示在这里。",
                emptyActionLabel = if (history.isNotEmpty()) "查看历史题目"
                    else if (onEmptyAction != null) "拍照分析" else if (onBack != null) "返回" else null,
                onEmptyAction = if (history.isNotEmpty()) ({ tab = 0 }) else (onEmptyAction ?: onBack),
                onClick = { reviewing = it; onProblemClick(it) },
                onToggleFavorite = onToggleFavorite,
                onDelete = onDeleteProblem
            )
            else -> {
                if (studyRecords.isEmpty()) {
                    EmptyState(
                        "尚无学习记录", "学习与练习记录将显示在这里。",
                        actionLabel = if (onEmptyAction != null) "拍照分析" else if (onBack != null) "返回" else null,
                        onAction = onEmptyAction ?: onBack
                    )
                } else {
                    val studyState = rememberLazyListState()
                    ScrollHighRefresh { studyState.isScrollInProgress }
                    val shownStudy = remember(studyRecords) { studyRecords.take(1000) }
                    LazyColumn(state = studyState, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(
                            shownStudy,
                            // 已落库 id 稳定作 key（新记录插入不整列重组）；
                            // id=0 未落库才退回下标防重复 key 闪退
                            key = { index, record ->
                                if (record.id != 0L) "s${record.id}" else "s0_$index"
                            },
                            contentType = { _, _ -> "study" }
                        ) { _, record ->
                            GlassCard(
                                Modifier.fillMaxWidth(),
                                onClick = { runCatching { onStudyRecordClick(record) } }
                            ) {
                                Column {
                                    Text(record.knowledgePoint.take(100),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = LabColors.TextPrimary)
                                    Spacer(Modifier.height(4.dp))
                                    Text("${record.action.take(200)} · ${formatTime(record.createdAt)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = LabColors.TextSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun ProblemList(
    problems: List<ProblemEntity>,
    emptyTitle: String,
    emptyDesc: String,
    emptyActionLabel: String? = null,
    onEmptyAction: (() -> Unit)? = null,
    onClick: (ProblemEntity) -> Unit,
    onToggleFavorite: (ProblemEntity) -> Unit,
    onDelete: (ProblemEntity) -> Unit
) {
    if (problems.isEmpty()) {
        EmptyState(emptyTitle, emptyDesc, actionLabel = emptyActionLabel, onAction = onEmptyAction)
        return
    }
    val listState = rememberLazyListState()
    ScrollHighRefresh { listState.isScrollInProgress }
    val shown = remember(problems) { problems.take(1000) }
    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(
            shown,
            // 已落库 id 稳定作 key；未落库 id 同为 0 时退回下标防重复 key 闪退
            key = { index, problem ->
                if (problem.id != 0L) "p${problem.id}" else "p0_$index"
            },
            contentType = { _, _ -> "problem" }
        ) { _, problem ->
            GlassCard(
                Modifier.fillMaxWidth(),
                onClick = { runCatching { onClick(problem) } }
            ) {
                Column {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            problem.title.ifBlank { "电路题" }.take(100),
                            style = MaterialTheme.typography.titleMedium,
                            color = LabColors.TextPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(onClick = { runCatching { onToggleFavorite(problem) } }, modifier = Modifier.heightIn(min = Tokens.Touch.min)) {
                            Text(
                                if (problem.favorite) "已收藏" else "收藏",
                                color = if (problem.favorite) MaterialTheme.colorScheme.tertiary else LabColors.TextSecondary
                            )
                        }
                        TextButton(onClick = { runCatching { onDelete(problem) } }, modifier = Modifier.heightIn(min = Tokens.Touch.min)) {
                            Text("删除", color = LabColors.Danger)
                        }
                    }
                    if (problem.problemText.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            problem.problemText.take(80),
                            style = MaterialTheme.typography.bodyMedium,
                            color = LabColors.TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        formatTime(problem.createdAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = LabColors.TextTertiary
                    )
                }
            }
        }
    }
}

/** 回看详情：题干 + 电路元件清单 + 保存的六步讲解。 */
@Composable
private fun ProblemReview(
    problem: ProblemEntity,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    // 电路/讲解 JSON 可能很大：Default 解码，UI 先出题干不卡帧
    val circuit by produceState<com.circuitlab.app.domain.model.Circuit?>(
        initialValue = null, problem.circuitJson
    ) {
        value = withContext(Dispatchers.Default) {
            runCatching { CircuitJson.decode(problem.circuitJson) }.getOrNull()
        }
    }
    val steps by produceState<List<com.circuitlab.app.ai.TeachingStep>?>(initialValue = null, problem.stepsJson) {
        value = withContext(Dispatchers.Default) {
            runCatching { CircuitJson.decodeSteps(problem.stepsJson) }
                .getOrDefault(emptyList()).take(100)
        }
    }
    val reviewScroll = rememberScrollState()
    ScrollHighRefresh { reviewScroll.isScrollInProgress }
    val accent = rememberAccentColor()
    Column(
        modifier.fillMaxSize().statusBarsPadding().verticalScroll(reviewScroll).padding(Tokens.Spacing.page),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val backPress = remember { MutableInteractionSource() }
            Box(
                Modifier.heightIn(min = Tokens.Touch.topBar).widthIn(min = 104.dp).zIndex(2f)
                    .liquidPress(backPress, pressedScaleX = 1.10f, pressedScaleY = 1.14f)
                    .clip(RoundedCornerShape(Tokens.Radius.pill))
                    .background(Tokens.Colors.SurfaceVariant)
                    .border(1.dp, Tokens.Colors.Outline, RoundedCornerShape(Tokens.Radius.pill))
                    .clickable(interactionSource = backPress, indication = null) { runCatching { onBack() } }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) { Text("‹ 返回列表", color = accent, style = MaterialTheme.typography.titleMedium) }
            TextButton(onClick = onToggleFavorite, modifier = Modifier.heightIn(min = Tokens.Touch.min)) {
                Text(if (problem.favorite) "已收藏" else "收藏",
                    color = if (problem.favorite) MaterialTheme.colorScheme.tertiary else LabColors.TextSecondary)
            }
        }
        SectionTitle(problem.title.ifBlank { "电路题" }.take(100), formatTime(problem.createdAt))
        if (problem.problemText.isNotBlank()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    Text("题目", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                    Spacer(Modifier.height(6.dp))
                    Text(problem.problemText.take(20_000), style = MaterialTheme.typography.bodyLarge,
                        color = LabColors.TextSecondary)
                }
            }
        }
        val shownCircuit = circuit
        if (shownCircuit != null) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    Text("电路元件", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                    Spacer(Modifier.height(6.dp))
                    shownCircuit.components.take(200).forEach { c ->
                        Text(
                            "· ${c.label.ifBlank { c.id }.take(100)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LabColors.TextSecondary
                        )
                    }
                }
            }
        }
        val shownSteps = steps
        if (shownSteps != null && shownSteps.isEmpty()) {
            EmptyState("尚无讲解", "该题保存时尚未生成分步讲解。")
        } else {
            SectionTitle("分步讲解（回看）")
            shownSteps.orEmpty().forEach { step ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text(step.title.take(200), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(6.dp))
                        Text(AiTextCleaner.clean(step.content.take(20_000)), style = MaterialTheme.typography.bodyLarge,
                            color = LabColors.TextPrimary)
                        step.formula?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(AiTextCleaner.clean(it), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// SimpleDateFormat 非线程安全且构造昂贵：列表每项重组都新建是明显浪费，
// ThreadLocal 复用（组合只在主线程，实际单实例）。
private val timeFormat = ThreadLocal.withInitial {
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
}

private fun formatTime(millis: Long): String =
    // 极端时间戳（损坏数据）格式化可能抛错，降级为占位文案
    runCatching {
        timeFormat.get()!!.format(Date(millis.coerceIn(0L, 4_102_444_800_000L))) // 1970..2100
    }.getOrDefault("时间未知")

/**
 * 二级页弹性入场（记录详情）：弹簧进度同源驱动整页滑入/淡入/微缩放
 * 与内容滞后错峰，参数与 MainActivity SecondaryPageHost 一致
 * （进入阻尼 0.78 微过冲）；进度只在绘制期读，逐帧不重组内容。
 */
@Composable
private fun ElasticSecondaryEnter(pageKey: Long, direction: Int, content: @Composable () -> Unit) {
    val progress = remember(pageKey) { Animatable(0f) }
    LaunchedEffect(pageKey) {
        FrameRateManager.gated {
            progress.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 300f))
        }
    }
    val dir = if (direction < 0) -1 else 1
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val p = progress.value
            alpha = p.coerceIn(0f, 1f)
            translationX = dir * (1f - p) * size.width * 0.16f
            val scale = 0.965f + 0.035f * p
            scaleX = scale
            scaleY = scale
        }
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val q = ((progress.value - 0.15f) / 0.85f).coerceIn(0f, 1f)
                alpha = 0.25f + 0.75f * q
                translationX = dir * (1f - q) * size.width * 0.035f
                translationY = (1f - q) * 10f * density
            }
        ) {
            key(pageKey) { content() }
        }
    }
}
