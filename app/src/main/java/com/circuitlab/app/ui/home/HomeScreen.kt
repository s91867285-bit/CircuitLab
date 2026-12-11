package com.circuitlab.app.ui.home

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
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.theme.LabColors

enum class HomeEntry { CAMERA, ALBUM, LAB, HISTORY, FAVORITES, RECORDS }

@Composable
fun HomeScreen(onEntry: (HomeEntry) -> Unit) {
    // 六入口回调统一兜底：上层导航逻辑异常不带崩首页点击
    val safeOnEntry: (HomeEntry) -> Unit = { entry -> runCatching { onEntry(entry) } }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Text("电路实验室", style = MaterialTheme.typography.headlineMedium, color = LabColors.TextPrimary)
        Text(
            "初中物理电学 · 识别、计算、模拟、讲解",
            style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary
        )
        GlassCard(Modifier.fillMaxWidth(), onClick = { safeOnEntry(HomeEntry.CAMERA) }) {
            EntryContent(Icons.Filled.PhotoCamera, "拍照分析", "拍下电路题，识别结构并分步讲解")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            GlassCard(Modifier.weight(1f), onClick = { safeOnEntry(HomeEntry.ALBUM) }) {
                EntryContent(Icons.Filled.PhotoLibrary, "相册导入", "从相册选题目图片")
            }
            GlassCard(Modifier.weight(1f), onClick = { safeOnEntry(HomeEntry.LAB) }) {
                EntryContent(Icons.Filled.Science, "电路实验室", "自由连接元件实时模拟")
            }
        }
        SectionTitle("我的学习")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            GlassCard(Modifier.weight(1f), onClick = { safeOnEntry(HomeEntry.HISTORY) }) {
                EntryContent(Icons.Filled.History, "历史题目", "查看分析过的题")
            }
            GlassCard(Modifier.weight(1f), onClick = { safeOnEntry(HomeEntry.FAVORITES) }) {
                EntryContent(Icons.Filled.Star, "错题收藏", "收藏的重点题")
            }
        }
        GlassCard(Modifier.fillMaxWidth(), onClick = { safeOnEntry(HomeEntry.RECORDS) }) {
            EntryContent(Icons.Filled.TrendingUp, "学习记录", "知识点掌握与练习进度")
        }
        Text(
            "核心电路计算离线可用；拍照 OCR 本地识别，电路结构解析与 AI 讲题需在 AI设置 配置服务商与 Key 后由你主动触发。",
            style = MaterialTheme.typography.labelMedium, color = LabColors.TextTertiary
        )
    }
}

@Composable
private fun EntryContent(icon: ImageVector, title: String, subtitle: String) {
    Column {
        Icon(icon, contentDescription = title, tint = LabColors.Primary)
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
    }
}
