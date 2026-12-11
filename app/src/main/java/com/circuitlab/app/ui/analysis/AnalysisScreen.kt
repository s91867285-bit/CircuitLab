package com.circuitlab.app.ui.analysis

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ai.TeachingStep
import com.circuitlab.app.ui.common.EmptyState
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.theme.LabColors

/**
 * 题目分析页分区骨架（结构真实，数据为示例）：
 * 上：题目原图与识别结果；中：可交互电路图区（第二阶段编辑器/重建图落点）；
 * 下：分步讲解 + 动画控制条（播放/暂停/上一步/下一步/重播，步进真实切换讲解步）。
 */
@Composable
fun AnalysisScreen() {
    val steps = remember {
        listOf(
            TeachingStep("第一步：题目分析", "示例：电源 6V，R1=10Ω 与 R2=20Ω 串联，求电路电流。"),
            TeachingStep("第二步：电路识别", "R1 与 R2 串联，电流处处相等。", listOf("R1", "R2")),
            TeachingStep("第三步：物理分析", "串联总电阻等于各电阻之和。"),
            TeachingStep("第四步：公式选择", "欧姆定律 I=U/R，U 为总电压，R 为总电阻。", formula = "I = U / R"),
            TeachingStep("第五步：代入计算", "R=10Ω+20Ω=30Ω，I=6V/30Ω=0.2A。"),
            TeachingStep("第六步：最终答案", "电路电流为 0.2A，单位与数量级合理。")
        )
    }
    var stepIndex by remember { mutableIntStateOf(0) }
    var playing by remember { mutableIntStateOf(0) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle("题目分析", "拍照识别接入后在此显示原图与识别结果")
        EmptyState("题目原图区", "第五阶段接入 CameraX + OCR + 电路结构解析；识别不确定的部分会在此标记并请你确认，不会编造。")

        SectionTitle("交互电路图", "示例电路（真实模型渲染落点，第二阶段支持缩放拖动与点选元件）")
        GlassCard(Modifier.fillMaxWidth()) { SampleCircuitCanvas() }

        SectionTitle("分步讲解", "与电路图高亮同步（第六阶段接入 AI 讲解，数值以本地引擎为准）")
        GlassCard(Modifier.fillMaxWidth()) {
            Column {
                val step = steps[stepIndex]
                Text(step.title, style = MaterialTheme.typography.titleMedium, color = LabColors.Primary)
                Spacer(Modifier.height(8.dp))
                Text(step.content, style = MaterialTheme.typography.bodyLarge, color = LabColors.TextPrimary)
                if (step.formula != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(step.formula, style = MaterialTheme.typography.titleMedium, color = LabColors.Accent)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "第 ${stepIndex + 1} / ${steps.size} 步",
                    style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { stepIndex = (stepIndex - 1).coerceAtLeast(0) }) {
                Icon(Icons.Filled.SkipPrevious, "上一步", tint = LabColors.TextPrimary)
            }
            IconButton(onClick = { playing = if (playing == 0) 1 else 0 }) {
                Icon(
                    if (playing == 0) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    if (playing == 0) "播放" else "暂停", tint = LabColors.Primary
                )
            }
            IconButton(onClick = { stepIndex = (stepIndex + 1).coerceAtMost(steps.lastIndex) }) {
                Icon(Icons.Filled.SkipNext, "下一步", tint = LabColors.TextPrimary)
            }
            IconButton(onClick = { stepIndex = 0; playing = 0 }) {
                Icon(Icons.Filled.Replay, "重新播放", tint = LabColors.TextPrimary)
            }
        }
    }
}

/** 示例串联电路示意绘制（电源 + R1 + R2 回路），证明 Canvas 渲染落点。 */
@Composable
private fun SampleCircuitCanvas() {
    Canvas(Modifier.fillMaxWidth().height(180.dp)) {
        val wire = LabColors.Secondary
        val left = size.width * 0.15f; val right = size.width * 0.85f
        val top = size.height * 0.2f; val bottom = size.height * 0.8f
        // 回路导线
        drawLine(wire, Offset(left, top), Offset(right, top), strokeWidth = 4f)
        drawLine(wire, Offset(right, top), Offset(right, bottom), strokeWidth = 4f)
        drawLine(wire, Offset(right, bottom), Offset(left, bottom), strokeWidth = 4f)
        drawLine(wire, Offset(left, bottom), Offset(left, top), strokeWidth = 4f)
        // 电源（左侧长短线）
        drawLine(LabColors.Accent, Offset(left - 18f, size.height * 0.44f), Offset(left + 18f, size.height * 0.44f), strokeWidth = 6f)
        drawLine(LabColors.Accent, Offset(left - 10f, size.height * 0.56f), Offset(left + 10f, size.height * 0.56f), strokeWidth = 10f)
        // R1 / R2（顶部两个电阻框）
        val rw = size.width * 0.16f; val rh = 34f
        drawRect(LabColors.Primary, Offset(size.width * 0.32f, top - rh / 2), androidx.compose.ui.geometry.Size(rw, rh), style = Stroke(4f))
        drawRect(LabColors.Primary, Offset(size.width * 0.58f, top - rh / 2), androidx.compose.ui.geometry.Size(rw, rh), style = Stroke(4f))
        // 电流方向箭头（顶部向右）
        val ax = size.width * 0.5f
        drawLine(LabColors.Accent, Offset(ax - 14f, top - 26f), Offset(ax + 14f, top - 26f), strokeWidth = 5f)
        drawLine(LabColors.Accent, Offset(ax + 14f, top - 26f), Offset(ax + 2f, top - 38f), strokeWidth = 5f)
        drawLine(LabColors.Accent, Offset(ax + 14f, top - 26f), Offset(ax + 2f, top - 14f), strokeWidth = 5f)
    }
}
