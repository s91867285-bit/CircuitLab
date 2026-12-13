package com.circuitlab.app.ui.circuit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.circuitlab.app.ui.glass.liquidPress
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens

/**
 * 电路检查警示（V10）：警示号常驻，不再「有问题才出现」。
 *
 * - 没问题：绿色对勾，安静呆在原地（实验室顶栏五键内 / 分析页
 *   卡片右上独立圆钮），不刷存在感、不报搭建中状态；
 * - 有真故障（短路/电表接错/过载/LED 接反等，见
 *   [CircuitDiagnostics] 只报真故障）：变警示三角 + 数量角标，
 *   严重红色、要注意黄色；
 * - 点开面板逐条大白话：一句话问题 +「怎么办：」一句话改法，
 *   点条目定位高亮对应元件；没问题时面板只说「没发现问题」。
 *
 * 实验室顶栏的警示段在玻璃连体胶囊（GlassIconCapsule）内，
 * 由 LabScreen 用 [diagnosticsBadgeState] 决定段图标/颜色/角标，
 * 面板用 [CircuitDiagnosticsPanel] 以 Popup 锚在顶栏下方；
 * 本文件的 [CircuitDiagnosticsOverlay] 是分析页的独立圆钮版，
 * 两处共用同一面板与状态口径。
 */

/** 警示段/圆钮的展示状态（纯逻辑，可单测）。 */
data class DiagnosticsBadgeState(
    val hasFault: Boolean,
    val count: Int,
    val worstSeverity: DiagnosticSeverity?,
    val description: String
)

fun diagnosticsBadgeState(issues: List<CircuitIssue>): DiagnosticsBadgeState {
    if (issues.isEmpty()) {
        return DiagnosticsBadgeState(
            hasFault = false,
            count = 0,
            worstSeverity = null,
            description = "电路检查：没发现问题，点击查看"
        )
    }
    val worst = issues.minOf { it.severity.ordinal }
    return DiagnosticsBadgeState(
        hasFault = true,
        count = issues.size,
        worstSeverity = DiagnosticSeverity.entries.firstOrNull { it.ordinal == worst }
            ?: DiagnosticSeverity.WARNING,
        description = "电路检查：发现 ${issues.size} 个问题，点击查看"
    )
}

/** 正常态绿色（与通电青绿同色）。 */
val DiagnosticsOkColor: Color = Tokens.Colors.Primary

fun diagnosticsSeverityColor(severity: DiagnosticSeverity?): Color = when (severity) {
    DiagnosticSeverity.ERROR -> LabColors.Danger
    DiagnosticSeverity.WARNING -> Tokens.Colors.Warning
    DiagnosticSeverity.HINT -> Tokens.Colors.Warning
    null -> DiagnosticsOkColor
}

/**
 * 独立圆钮版警示入口（分析页）：常驻显示，点开问题面板
 * （Popup 锚定圆钮下方，不参与父布局）。[inCapsule] 为旧
 * 实验室胶囊段入口的兼容参数，实验室已改走 GlassIconCapsule
 * 段 + [CircuitDiagnosticsPanel]，此处忽略、行为与独立版一致。
 */
@Composable
fun CircuitDiagnosticsOverlay(
    circuit: Circuit,
    solution: CircuitSolution?,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") inCapsule: Boolean = false,
    onIssueClick: (CircuitIssue) -> Unit
) {
    val issues = remember(circuit, solution) {
        runCatching { CircuitDiagnostics.diagnose(circuit, solution) }
            .getOrDefault(emptyList())
    }
    var expanded by remember { mutableStateOf(false) }
    val badge = diagnosticsBadgeState(issues)
    val accent = diagnosticsSeverityColor(badge.worstSeverity)
    val density = LocalDensity.current

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .size(Tokens.Touch.min)
                .shadow(6.dp, CircleShape)
                .clip(CircleShape)
                .background(Tokens.Colors.Surface.copy(alpha = 0.94f))
                .border(
                    1.dp,
                    if (badge.hasFault) accent.copy(alpha = 0.75f)
                    else Color.White.copy(alpha = 0.14f),
                    CircleShape
                )
                .clickable(role = Role.Button) { expanded = !expanded }
                .semantics { contentDescription = badge.description },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (badge.hasFault) Icons.Filled.Warning else Icons.Filled.Check,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(22.dp)
            )
            if (badge.hasFault) IssueCountBadge(badge.count, accent)
        }

        if (expanded) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, with(density) { 52.dp.roundToPx() }),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
                CircuitDiagnosticsPanel(
                    issues = issues,
                    onDismiss = { expanded = false },
                    onIssueClick = { issue ->
                        expanded = false
                        runCatching { onIssueClick(issue) }
                    }
                )
            }
        }
    }
}

/**
 * 问题面板卡片（实验室 Popup 与分析页共用）：逐条问题+怎么办，
 * 点条目定位高亮；没问题只显示「没发现问题」，不提搭建状态。
 */
@Composable
fun CircuitDiagnosticsPanel(
    issues: List<CircuitIssue>,
    onDismiss: () -> Unit,
    onIssueClick: (CircuitIssue) -> Unit,
    modifier: Modifier = Modifier
) {
    val badge = diagnosticsBadgeState(issues)
    val accent = diagnosticsSeverityColor(badge.worstSeverity)
    val shape = RoundedCornerShape(Tokens.Radius.lg)
    Column(
        modifier = modifier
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
                if (badge.hasFault) Icons.Filled.Warning else Icons.Filled.Check,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Text(
                if (badge.hasFault) "发现 ${issues.size} 个问题" else "没发现问题",
                style = MaterialTheme.typography.titleSmall,
                color = LabColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1
            )
            val closePress = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(Tokens.Touch.min)
                    .liquidPress(closePress, pressedScaleX = 1.16f, pressedScaleY = 1.14f)
                    .clip(CircleShape)
                    .background(Tokens.Colors.SurfaceVariant)
                    .clickable(interactionSource = closePress, indication = null, role = Role.Button) { onDismiss() }
                    .semantics { contentDescription = "关闭电路检查面板" },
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
            if (badge.hasFault) {
                "点一条，可以定位到出问题的地方。"
            } else {
                "短路、电表接错、电流太大这类问题出现时，这里会提醒你。"
            },
            style = Tokens.Type.caption,
            color = LabColors.TextTertiary
        )
        if (badge.hasFault) {
            Column(
                modifier = Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                issues.forEachIndexed { index, issue ->
                    if (index > 0) {
                        HorizontalDivider(
                            color = Tokens.Colors.Outline.copy(alpha = 0.6f)
                        )
                    }
                    IssueRow(issue) { onIssueClick(issue) }
                }
            }
        }
    }
}

/** 警示键右上数量角标（9+ 封顶）。 */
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
    val color = diagnosticsSeverityColor(issue.severity)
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
                when (issue.severity) {
                    DiagnosticSeverity.ERROR -> "要马上改"
                    else -> "要注意"
                },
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
            "怎么办：${issue.solution}",
            style = Tokens.Type.bodySmall,
            color = LabColors.TextPrimary
        )
    }
}
