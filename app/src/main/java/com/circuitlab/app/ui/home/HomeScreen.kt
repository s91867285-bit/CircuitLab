package com.circuitlab.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.ScrollHighRefresh
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.common.rememberAccentColor
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens

enum class HomeEntry { CAMERA, ALBUM, LAB, HISTORY, FAVORITES, RECORDS }

/**
 * 首页：主入口大卡（拍照分析）+ 次级入口（相册 / 实验室 /
 * 历史 / 错题 / 学习记录）。说明文案刻意写短，≤2 行完整显示不截断；
 * 全部卡片触控 ≥44dp（GlassCard 保证），间距/字号走 Tokens。
 * 签名不变：上层仍以 [HomeEntry] 分发导航。
 */
@Composable
fun HomeScreen(onEntry: (HomeEntry) -> Unit) {
    // 六入口回调统一兜底：上层导航逻辑异常不带崩首页点击。
    // remember 稳定化：首页被父级重组时各卡 onClick 不换新 lambda。
    val safeOnEntry: (HomeEntry) -> Unit = remember(onEntry) {
        { entry -> runCatching { onEntry(entry) } }
    }
    val accent = rememberAccentColor()
    val scrollState = rememberScrollState()
    ScrollHighRefresh { scrollState.isScrollInProgress }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(scrollState)
            .padding(horizontal = Tokens.Spacing.page, vertical = Tokens.Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.lg)
    ) {
        Spacer(Modifier.height(Tokens.Spacing.sm))
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.xs)) {
            Text("电路实验室", style = MaterialTheme.typography.headlineMedium, color = LabColors.TextPrimary)
            Text(
                "九年级物理电学 · 认电路、算一算、自己搭、听讲解",
                style = MaterialTheme.typography.bodyMedium,
                color = LabColors.TextSecondary,
                maxLines = 2
            )
        }

        // 主入口大卡：拍照分析（全宽、图标徽章 + 大标题）
        GlassCard(
            Modifier.fillMaxWidth(),
            onClick = { safeOnEntry(HomeEntry.CAMERA) },
            accentBorder = accent
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 72.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(56.dp).clip(CircleShape)
                        .background(accent.copy(alpha = 0.20f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.PhotoCamera,
                        contentDescription = "拍照分析",
                        tint = accent,
                        modifier = Modifier.size(Tokens.Touch.iconLarge)
                    )
                }
                Spacer(Modifier.size(Tokens.Spacing.lg))
                Column(Modifier.weight(1f)) {
                    Text(
                        "拍照分析",
                        style = MaterialTheme.typography.titleLarge,
                        color = LabColors.TextPrimary
                    )
                    Spacer(Modifier.height(Tokens.Spacing.xs))
                    Text(
                        "拍下电路题，认清怎么接的，再一步步讲",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LabColors.TextSecondary,
                        maxLines = 2
                    )
                }
                Text("›", style = Tokens.Type.titleLarge, color = accent)
            }
        }

        // 次级入口：相册 / 实验室
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.lg)) {
            GlassCard(Modifier.weight(1f), onClick = { safeOnEntry(HomeEntry.ALBUM) }, accentBorder = accent) {
                EntryContent(accent, Icons.Filled.PhotoLibrary, "相册选图", "从相册里选一张题目图片")
            }
            GlassCard(Modifier.weight(1f), onClick = { safeOnEntry(HomeEntry.LAB) }, accentBorder = accent) {
                EntryContent(accent, Icons.Filled.Science, "电路实验室", "自己动手连电路，马上看结果")
            }
        }

        SectionTitle("我的学习", accent = accent)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.lg)) {
            GlassCard(Modifier.weight(1f), onClick = { safeOnEntry(HomeEntry.HISTORY) }, accentBorder = accent) {
                EntryContent(accent, Icons.Filled.History, "历史题目", "看以前做过的题")
            }
            GlassCard(Modifier.weight(1f), onClick = { safeOnEntry(HomeEntry.FAVORITES) }, accentBorder = accent) {
                EntryContent(accent, Icons.Filled.Star, "错题收藏", "收藏起来、要重点看的题")
            }
        }
        GlassCard(Modifier.fillMaxWidth(), onClick = { safeOnEntry(HomeEntry.RECORDS) }, accentBorder = accent) {
            EntryContent(accent, Icons.Filled.TrendingUp, "学习记录", "学过什么、练到哪了")
        }
        Text(
            "算电路不用联网；拍照先在手机上读字，不发出去。AI 认电路、讲题要先在「AI设置」里设置好、由你点按钮才发。",
            style = MaterialTheme.typography.labelMedium,
            color = LabColors.TextTertiary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EntryContent(accent: Color, icon: ImageVector, title: String, subtitle: String) {
    Column(Modifier.heightIn(min = Tokens.Touch.min)) {
        Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(Tokens.Touch.icon))
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary, maxLines = 1)
        Spacer(Modifier.height(Tokens.Spacing.xs))
        // 说明 ≤2 行：文案已写短到完整显示，Ellipsis 仅作极端字号兜底
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = LabColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
