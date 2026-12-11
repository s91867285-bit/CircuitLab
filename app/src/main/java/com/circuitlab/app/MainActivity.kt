package com.circuitlab.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ui.analysis.AnalysisScreen
import com.circuitlab.app.ui.common.EmptyState
import com.circuitlab.app.ui.glass.AppSettings
import com.circuitlab.app.ui.glass.GlassBottomBar
import com.circuitlab.app.ui.home.HomeEntry
import com.circuitlab.app.ui.home.HomeScreen
import com.circuitlab.app.ui.lab.LabScreen
import com.circuitlab.app.ui.settings.SettingsScreen
import com.circuitlab.app.ui.theme.CircuitLabTheme
import com.circuitlab.app.ui.theme.LabColors
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import com.circuitlab.app.ui.common.SectionTitle

/**
 * 单 Activity + Compose；底部导航为英语助手移植的玻璃连体胶囊
 * （AndroidView 嵌入 GlassCapsuleBar，滑动实时切页、松手立即触发）。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(this)
        setContent { CircuitLabTheme { AppRoot() } }
    }
}

@Composable
private fun AppRoot() {
    var tab by remember { mutableIntStateOf(0) } // 0首页 1实验室 2分析 3设置
    var recordPage by remember { mutableIntStateOf(-1) }
    Box(Modifier.fillMaxSize().background(LabColors.Background)) {
        Box(Modifier.fillMaxSize().padding(bottom = 92.dp)) {
            when {
                recordPage >= 0 -> RecordPage(recordPage) { recordPage = -1 }
                tab == 0 -> HomeScreen { entry ->
                    when (entry) {
                        HomeEntry.LAB -> tab = 1
                        HomeEntry.CAMERA, HomeEntry.ALBUM -> tab = 2
                        HomeEntry.HISTORY -> recordPage = 0
                        HomeEntry.FAVORITES -> recordPage = 1
                        HomeEntry.RECORDS -> recordPage = 2
                    }
                }
                tab == 1 -> LabScreen()
                tab == 2 -> AnalysisScreen()
                else -> SettingsScreen()
            }
        }
        GlassBottomBar(
            labels = listOf("首页", "实验室", "分析", "设置"),
            selectedIndex = tab,
            onSelect = { tab = it; recordPage = -1 },
            modifier = Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).height(64.dp)
        )
    }
}

@Composable
private fun RecordPage(kind: Int, onBack: () -> Unit) {
    val (title, desc) = when (kind) {
        0 -> "历史题目" to "分析过的题目会出现在这里（数据存储后续阶段接入 Room）。"
        1 -> "错题收藏" to "收藏的重点题会出现在这里，可反复回看分步讲解。"
        else -> "学习记录" to "知识点掌握情况与练习进度将在这里汇总。"
    }
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle(title)
        EmptyState("暂无内容", desc)
        androidx.compose.material3.TextButton(onClick = onBack) {
            androidx.compose.material3.Text("‹ 返回首页", color = LabColors.Primary)
        }
    }
}
