package com.circuitlab.app.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.circuitlab.app.data.CircuitJson
import com.circuitlab.app.data.db.ProblemEntity
import com.circuitlab.app.data.db.StudyRecordEntity
import com.circuitlab.app.ui.common.EmptyState
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.theme.LabColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    onBack: (() -> Unit)? = null
) {
    var tab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    var reviewing by remember { mutableStateOf<ProblemEntity?>(null) }

    val current = reviewing
    if (current != null) {
        ProblemReview(
            problem = current,
            modifier = modifier,
            onBack = { reviewing = null },
            onToggleFavorite = { runCatching { onToggleFavorite(current) } }
        )
        return
    }

    Column(
        modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                TextButton(onClick = { runCatching { onBack() } }) {
                    Text("‹ 返回", color = LabColors.Primary)
                }
            }
            SectionTitle("学习记录", "历史题目、错题收藏与知识点记录")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "历史题目 (${history.size})",
                "错题收藏 (${favorites.size})",
                "学习记录 (${studyRecords.size})"
            ).forEachIndexed { i, label ->
                TextButton(onClick = { tab = i }) {
                    Text(
                        label,
                        color = if (tab == i) LabColors.Primary else LabColors.TextSecondary,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }

        when (tab) {
            0 -> ProblemList(
                problems = history,
                emptyTitle = "暂无历史题目",
                emptyDesc = "分析过的题目会出现在这里，可回看分步讲解。",
                onClick = { reviewing = it; onProblemClick(it) },
                onToggleFavorite = onToggleFavorite,
                onDelete = onDeleteProblem
            )
            1 -> ProblemList(
                problems = favorites,
                emptyTitle = "暂无错题收藏",
                emptyDesc = "收藏的重点题会出现在这里，可反复回看。",
                onClick = { reviewing = it; onProblemClick(it) },
                onToggleFavorite = onToggleFavorite,
                onDelete = onDeleteProblem
            )
            else -> {
                if (studyRecords.isEmpty()) {
                    EmptyState("暂无学习记录", "知识点练习与复习动作会记录在这里。")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(
                            studyRecords.take(1000),
                            key = { index, record -> "${record.id}_$index" }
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

@Composable
private fun ProblemList(
    problems: List<ProblemEntity>,
    emptyTitle: String,
    emptyDesc: String,
    onClick: (ProblemEntity) -> Unit,
    onToggleFavorite: (ProblemEntity) -> Unit,
    onDelete: (ProblemEntity) -> Unit
) {
    if (problems.isEmpty()) {
        EmptyState(emptyTitle, emptyDesc)
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // key 带下标：未落库实体 id 可能同为 0，纯 id 作 key 会因重复 key 闪退
        itemsIndexed(
            problems.take(1000),
            key = { index, problem -> "${problem.id}_$index" }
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
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { runCatching { onToggleFavorite(problem) } }) {
                            Text(
                                if (problem.favorite) "已收藏" else "收藏",
                                color = if (problem.favorite) LabColors.Accent else LabColors.TextSecondary
                            )
                        }
                        TextButton(onClick = { runCatching { onDelete(problem) } }) {
                            Text("删除", color = LabColors.Danger)
                        }
                    }
                    if (problem.problemText.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            problem.problemText.take(80),
                            style = MaterialTheme.typography.bodyMedium,
                            color = LabColors.TextSecondary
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
    val circuit = remember(problem.circuitJson) {
        runCatching { CircuitJson.decode(problem.circuitJson) }.getOrNull()
    }
    val steps = remember(problem.stepsJson) {
        runCatching { CircuitJson.decodeSteps(problem.stepsJson) }
            .getOrDefault(emptyList()).take(100)
    }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ 返回列表", color = LabColors.Primary) }
            TextButton(onClick = onToggleFavorite) {
                Text(if (problem.favorite) "已收藏" else "收藏",
                    color = if (problem.favorite) LabColors.Accent else LabColors.TextSecondary)
            }
        }
        SectionTitle(problem.title.ifBlank { "电路题" }.take(100), formatTime(problem.createdAt))
        if (problem.problemText.isNotBlank()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    Text("题干", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                    Spacer(Modifier.height(6.dp))
                    Text(problem.problemText.take(20_000), style = MaterialTheme.typography.bodyLarge,
                        color = LabColors.TextSecondary)
                }
            }
        }
        if (circuit != null) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    Text("电路元件", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                    Spacer(Modifier.height(6.dp))
                    circuit.components.take(200).forEach { c ->
                        Text(
                            "· ${c.label.ifBlank { c.id }.take(100)}（节点 ${c.nodeA.take(50)} - ${c.nodeB.take(50)}）",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LabColors.TextSecondary
                        )
                    }
                }
            }
        }
        if (steps.isEmpty()) {
            EmptyState("暂无讲解记录", "这道题保存时还没有生成分步讲解。")
        } else {
            SectionTitle("分步讲解回看")
            steps.forEach { step ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text(step.title.take(200), style = MaterialTheme.typography.titleMedium, color = LabColors.Primary)
                        Spacer(Modifier.height(6.dp))
                        Text(step.content.take(20_000), style = MaterialTheme.typography.bodyLarge,
                            color = LabColors.TextPrimary)
                        step.formula?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, style = MaterialTheme.typography.titleMedium, color = LabColors.Accent)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun formatTime(millis: Long): String =
    // 极端时间戳（损坏数据）格式化可能抛错，降级为占位文案
    runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
            .format(Date(millis.coerceIn(0L, 4_102_444_800_000L))) // 1970..2100
    }.getOrDefault("时间未知")
