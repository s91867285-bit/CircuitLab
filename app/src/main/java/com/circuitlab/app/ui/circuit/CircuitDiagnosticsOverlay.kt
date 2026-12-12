package com.circuitlab.app.ui.circuit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.circuitlab.app.domain.analysis.CircuitDiagnostics
import com.circuitlab.app.domain.analysis.CircuitIssue
import com.circuitlab.app.domain.analysis.DiagnosticSeverity
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.ui.glass.GlassCapsuleSegment
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens

/**
 * 电路问题警示入口：警示图标（带数量角标）+ 点开的问题面板（Popup）。
 *
 * 位置由调用方决定：实验室放顶栏玻璃连体胶囊内（撤销/重做之后、
 * AI/三点之前，袁总指定，不单独占画布角落，[inCapsule]=true 时
 * 为胶囊段外观 + 弹性按压）；分析页无顶栏工具行，放交互电路图
 * 卡片右上角（独立玻璃圆钮）。面板用 Popup 锚定图标下方展开，
 * 不参与父布局测量，因此顶栏 56dp 高度不会裁剪面板。
 * 无问题时不占位；出现/消失时段宽弹簧扩缩（胶囊弹性扩容，
 * 右端 AI/三点不动、标题区 weight 吸收宽度变化）。点条目回调
 * [onIssueClick] 并收起面板，让高亮的元件完整露出来。面板可点
 * 关闭键、点外部或按返回关闭。
 *
 * 严重（ERROR）红色、警告/提示（WARNING/HINT）黄色，与诊断器 severity 对应。
 * 图标用 Material Warning，不用 emoji。
 */
@Composable
fun CircuitDiagnosticsOverlay(
    circuit: Circuit,
    solution: CircuitSolution?,
    modifier: Modifier = Modifier,
    inCapsule: Boolean = false,
    onIssueClick: (CircuitIssue) -> Unit
) {
    val issues = remember(circuit, solution) {
        runCatching { CircuitDiagnostics.diagnose(circuit, solution) }
            .getOrDefault(emptyList())
    }
    var expanded by remember { mutableStateOf(false) }
    // 问题全部解决后自动收起，避免留一个空面板。
    LaunchedEffect(issues.isEmpty()) {
        if (issues.isEmpty()) expanded = false
    }
    // 收缩动画期间 issues 已空，保留上一份非空快照供角标/颜色绘制，
    // 避免动画中途内容突变或 minOf 空集合崩溃。
    var lastIssues by remember { mutableStateOf<List<CircuitIssue>>(emptyList()) }
    LaunchedEffect(issues) {
        if (issues.isNotEmpty()) lastIssues = issues
    }
    val shownIssues = issues.ifEmpty { lastIssues }
    if (shownIssues.isEmpty()) return

    val worst = shownIssues.minOf { it.severity.ordinal }
    val accent = severityColor(
        DiagnosticSeverity.entries.firstOrNull { it.ordinal == worst }
            ?: DiagnosticSeverity.WARNING
    )
    val buttonDescription =
        "电路问题 ${shownIssues.size} 个，点击${if (expanded) "收起" else "查看"}"

    val density = LocalDensity.current
    Box(modifier = modifier) {
        // ---- 警示图标 + 数量角标（44dp 触控） ----
        // 无问题不占位；出现/消失段宽弹簧扩缩，胶囊随之弹性扩容。
        AnimatedVisibility(
            visible = issues.isNotEmpty(),
            enter = expandHorizontally(spring(dampingRatio = 0.72f, stiffness = 340f)) +
                fadeIn(spring(dampingRatio = 0.72f, stiffness = 340f)),
            exit = shrinkHorizontally(spring(dampingRatio = 0.72f, stiffness = 340f)) +
                fadeOut(spring(dampingRatio = 0.72f, stiffness = 340f))
        ) {
            if (inCapsule) {
                // 顶栏胶囊段：弹性按压，面板打开时 severity 色段底高亮
                GlassCapsuleSegment(
                    onClick = { expanded = !expanded },
                    active = expanded,
                    activeColor = accent,
                    showDivider = true,
                    contentDescription = buttonDescription
                ) {
                    Icon(
                        Icons.Filled.Warning,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(22.dp)
                    )
                    IssueCountBadge(shownIssues.size, accent)
                }
            } else {
                // 分析页独立圆钮（原外观不变）
                Box(
                    modifier = Modifier
                        .size(Tokens.Touch.min)
                        .shadow(6.dp, CircleShape)
                        .clip(CircleShape)
                        .background(Tokens.Colors.Surface.copy(alpha = 0.94f))
                        .border(1.dp, accent.copy(alpha = 0.75f), CircleShape)
                        .clickable(role = Role.Button) { expanded = !expanded }
                        .semantics { contentDescription = buttonDescription },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Warning,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(22.dp)
                    )
                    IssueCountBadge(shownIssues.size, accent)
                }
            }
        }

        // ---- 问题面板（玻璃卡，逐条问题+解决办法，点条目定位高亮） ----
        // issues 变空的同一帧 expanded 可能尚未被 LaunchedEffect 收起，
        // 此处一并守卫，绝不闪现空面板。
        if (expanded && issues.isNotEmpty()) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, with(density) { 52.dp.roundToPx() }),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
            val shape = RoundedCornerShape(Tokens.Radius.lg)
            Column(
                modifier = Modifier
                    .widthIn(min = 280.dp, max = 340.dp)
                    .fillMaxWidth(0.92f)
                    .shadow(12.dp, shape)
                    .clip(shape)
                    .background(Tokens.Colors.CardSurface.copy(alpha = 0.97f))
                    .border(1.dp, Tokens.Colors.Outline, shape)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Filled.Warning,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        "电路检查 · ${issues.size} 个问题",
                        style = MaterialTheme.typography.titleSmall,
                        color = LabColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1
                    )
                    Box(
                        modifier = Modifier
                            .size(Tokens.Touch.min)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { expanded = false }
                            .semantics { contentDescription = "关闭电路问题面板" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = null,
                            tint = LabColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text(
                    "点一条问题可定位到对应元件。",
                    style = Tokens.Type.caption,
                    color = LabColors.TextTertiary
                )
                Column(
                    modifier = Modifier
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    issues.forEachIndexed { index, issue ->
                        if (index > 0) {
                            HorizontalDivider(color = Tokens.Colors.Outline.copy(alpha = 0.6f))
                        }
                        IssueRow(issue) {
                            expanded = false
                            runCatching { onIssueClick(issue) }
                        }
                    }
                }
            }
            }
        }
    }
}

/** 警示键右上数量角标（9+ 封顶），胶囊段与独立圆钮共用。 */
@Composable
private fun BoxScope.IssueCountBadge(count: Int, accent: Color) {
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(top = 2.dp, end = 2.dp)
            .size(18.dp)
            .clip(CircleShape)
            .background(accent),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (count > 9) "9+" else count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = Tokens.Colors.Background,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun IssueRow(issue: CircuitIssue, onClick: () -> Unit) {
    val color = severityColor(issue.severity)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Tokens.Radius.md))
            .clickable(role = Role.Button) { onClick() }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Text(
                issue.title,
                style = MaterialTheme.typography.titleSmall,
                color = LabColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Text(
                severityLabel(issue.severity),
                style = Tokens.Type.caption,
                color = color,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
        Text(
            issue.detail,
            style = Tokens.Type.bodySmall,
            color = LabColors.TextSecondary
        )
        Text(
            "解决办法：${issue.solution}",
            style = Tokens.Type.bodySmall,
            color = LabColors.TextPrimary
        )
    }
}

private fun severityColor(severity: DiagnosticSeverity): Color = when (severity) {
    DiagnosticSeverity.ERROR -> LabColors.Danger
    DiagnosticSeverity.WARNING -> Tokens.Colors.Warning
    DiagnosticSeverity.HINT -> Tokens.Colors.Accent
}

private fun severityLabel(severity: DiagnosticSeverity): String = when (severity) {
    DiagnosticSeverity.ERROR -> "严重"
    DiagnosticSeverity.WARNING -> "警告"
    DiagnosticSeverity.HINT -> "提示"
}
