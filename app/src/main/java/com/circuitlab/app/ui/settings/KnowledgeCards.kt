package com.circuitlab.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.circuitlab.app.ui.common.ExpandableSection
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.ScrollHighRefresh
import com.circuitlab.app.ui.common.rememberAccentColor
import com.circuitlab.app.ui.glass.components.GlassSearchField
import com.circuitlab.app.ui.glass.components.glassSurface
import com.circuitlab.app.ui.glass.components.liquidPress
import com.circuitlab.app.ui.glass.components.rememberGlassPressFraction
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens

/**
 * 知识卡片（V30）：九年级电学公式与知识点速查。
 * 入口在「我的」设置页，二级页弹性转场与其它设置页一致；
 * 卡片用全局 ExpandableSection（玻璃手风琴），公式纯文本排版
 * （I=U/R、R₁/U₂），不使用 LaTeX；文案按九年级能懂的话写。
 */
private data class KnowledgeCard(
    val title: String,
    val summary: String,
    val formulas: List<Pair<String, String>>,
    val points: List<String>,
    val tip: String
)

private val KnowledgeCards = listOf(
    KnowledgeCard(
        title = "电流、电压、电阻",
        summary = "I=Q/t · 电压是形成电流的原因 · 电阻看材料、长度、粗细",
        formulas = listOf(
            "I = Q / t" to "电流 = 电荷量 ÷ 时间，单位 A（安培）",
            "1 A = 1000 mA" to "电流单位换算，1 mA = 1000 μA",
            "U 的单位是 V" to "电压单位伏特，1 kV = 1000 V，1 V = 1000 mV",
            "R 的单位是 Ω" to "电阻单位欧姆，1 MΩ = 1000 kΩ = 10⁶ Ω"
        ),
        points = listOf(
            "电流方向：正电荷定向移动的方向；金属导线里自由电子移动方向与电流方向相反。",
            "电压是形成电流的原因，电源是提供电压的装置；有电压不一定有电流，还要电路闭合。",
            "电阻是导体本身的性质，与电压、电流无关；由材料、长度、横截面积和温度决定：越长越细电阻越大，多数金属温度越高电阻越大。",
            "滑动变阻器靠改变接入电路中电阻丝的长度改变电阻；接线要「一上一下」，闭合开关前滑片移到阻值最大处，保护电路。",
            "电流表串联、电压表并联；两表都让电流从「+」接线柱流入、「−」流出，不能超量程；电流表绝不能直接接电源两极。"
        ),
        tip = "易错：灯丝电阻随温度升高而变大，所以小灯泡的 U–I 图线是弯的，不能用平均值当定值电阻。"
    ),
    KnowledgeCard(
        title = "欧姆定律",
        summary = "I=U/R · 伏安法测电阻 R=U/I",
        formulas = listOf(
            "I = U / R" to "导体中的电流，跟两端电压成正比，跟电阻成反比",
            "U = I × R" to "已知电流和电阻求电压",
            "R = U / I" to "伏安法测电阻：测出 U 和 I 算出 R",
            "U₁/U₂ = R₁/R₂" to "串联分压：电压之比等于电阻之比"
        ),
        points = listOf(
            "欧姆定律只适用于同一段导体、同一时刻的 U、I、R，不能张冠李戴。",
            "电阻一定时电流与电压成正比；电压一定时电流与电阻成反比——说「成正比/反比」必须先交代谁不变。",
            "伏安法测电阻：滑动变阻器改变电压电流，多次测量求平均值减小误差；测小灯泡电阻不能求平均，因为灯丝电阻随温度变化。",
            "定值电阻的 U–I 图象是过原点的直线，斜率越大电阻越大（U 为纵轴时）。"
        ),
        tip = "做题顺序：先认清每个量属于哪段电路，再套公式；单位统一用 V、A、Ω。"
    ),
    KnowledgeCard(
        title = "串联电路",
        summary = "电流处处相等 · 电压相加 · 电阻相加",
        formulas = listOf(
            "I = I₁ = I₂" to "串联电流处处相等",
            "U = U₁ + U₂" to "总电压等于各部分电压之和",
            "R = R₁ + R₂" to "总电阻等于各电阻之和，越串越大",
            "U₁/U₂ = R₁/R₂" to "分压规律：电阻越大分得电压越多",
            "P₁/P₂ = R₁/R₂" to "串联电功率之比等于电阻之比"
        ),
        points = listOf(
            "串联只有一条电流路径，各用电器互相影响，一个断开全都不工作。",
            "串联相当于增加了导体的长度，所以总电阻比任何一个分电阻都大。",
            "n 个相同电阻 R₀ 串联，总电阻 R = nR₀。",
            "电压表测谁的电压，就把表并联在谁两端；串联电路中电压表与另一元件的示数常互补到电源电压。"
        ),
        tip = "速记：串联分压，大电阻分大电压；求谁的电压先求电流 I=U总/R总。"
    ),
    KnowledgeCard(
        title = "并联电路",
        summary = "电压相等 · 电流相加 · 电阻越并越小",
        formulas = listOf(
            "U = U₁ = U₂" to "各支路电压相等，都等于电源电压",
            "I = I₁ + I₂" to "干路电流等于各支路电流之和",
            "1/R = 1/R₁ + 1/R₂" to "总电阻的倒数等于各电阻倒数之和",
            "R = R₁R₂/(R₁+R₂)" to "两个电阻并联的总电阻",
            "I₁/I₂ = R₂/R₁" to "分流规律：电阻越大分得电流越小",
            "P₁/P₂ = R₂/R₁" to "并联电功率之比等于电阻的反比"
        ),
        points = listOf(
            "并联有多条支路，各用电器互不影响，家庭电路中各用电器都是并联。",
            "并联相当于增加了导体的横截面积，总电阻比任何一个分电阻都小。",
            "n 个相同电阻 R₀ 并联，总电阻 R = R₀/n。",
            "支路开关只控制本支路，干路开关控制整个电路。"
        ),
        tip = "速记：并联分流，小电阻分大电流；支路电压不变是解题钥匙。"
    ),
    KnowledgeCard(
        title = "电功与电能表",
        summary = "W=UIt · 1 kW·h = 3.6×10⁶ J",
        formulas = listOf(
            "W = U × I × t" to "电功基本公式，单位 J（焦耳）",
            "W = I²Rt" to "串联或已知电流、电阻时常用",
            "W = U²t / R" to "并联或已知电压、电阻时常用",
            "W = P × t" to "已知功率和时间求电功",
            "1 kW·h = 3.6×10⁶ J" to "1 度电 = 1 千瓦时"
        ),
        points = listOf(
            "电流做功的过程就是电能转化为其他形式能的过程，电流做了多少功，就消耗多少电能。",
            "电能表读数：本月用电量 = 月末示数 − 月初示数，最后一位是小数位。",
            "电能表参数如「220 V 10(20) A」：额定电压 220 V，标定电流 10 A，最大电流 20 A；「600 revs/(kW·h)」表示转盘转 600 转消耗 1 度电。",
            "用 P=W/t 可由转盘转数和时间算出用电器的实际功率。"
        ),
        tip = "单位搭配：W 用 J 时 t 用 s；W 用 kW·h 时 P 用 kW、t 用 h，别混。"
    ),
    KnowledgeCard(
        title = "电功率",
        summary = "P=UI · 额定功率与实际功率 · 灯泡亮度看实际功率",
        formulas = listOf(
            "P = W / t" to "电功率 = 电功 ÷ 时间，单位 W（瓦特）",
            "P = U × I" to "最常用：电压乘电流",
            "P = I²R" to "串联比较功率时常用（电流相同）",
            "P = U² / R" to "并联比较功率时常用（电压相同）",
            "P实/P额 = (U实/U额)²" to "同一用电器实际功率与电压平方成正比"
        ),
        points = listOf(
            "额定电压、额定功率是用电器正常工作时的电压和功率；实际电压变了，实际功率跟着变。",
            "灯泡亮度由实际功率决定，不看额定功率；实际功率越大灯越亮。",
            "测小灯泡额定功率：调节滑片使电压表示数等于额定电压，再读电流表，P额=U额×I。",
            "由铭牌可求电阻：R = U额²/P额（不计温度影响时近似不变）。",
            "串联时电阻大的功率大（P=I²R）；并联时电阻小的功率大（P=U²/R）。"
        ),
        tip = "两灯串联比亮度看电阻（大者亮），并联比亮度看额定功率同电压下的电阻（小者亮）。"
    ),
    KnowledgeCard(
        title = "焦耳定律与电热",
        summary = "Q=I²Rt · 纯电阻电路 Q=W",
        formulas = listOf(
            "Q = I² × R × t" to "电流通过导体产生的热量，单位 J",
            "Q = W = UIt" to "纯电阻电路（电能全变热，如电热丝）",
            "Q = U²t / R" to "纯电阻且已知电压、电阻时"
        ),
        points = listOf(
            "焦耳定律：热量与电流的平方、电阻、通电时间成正比，电流影响最大（平方关系）。",
            "电动机不是纯电阻：电能大部分变机械能，Q<W，只能用 Q=I²Rt 算发热，不能用 UIt。",
            "电热器利用电流热效应：电热水器、电饭锅、电熨斗；导线电阻小所以不怎么发热。",
            "探究焦耳定律实验用转换法：看温度计示数或液柱高度比较热量多少；控制变量法分别研究 I、R、t 的影响。",
            "多挡位电热器：高温挡总电阻小（并联或短接一段电阻丝），低温挡总电阻大（串联）。"
        ),
        tip = "判断先行：纯电阻 Q=W，非纯电阻（电动机、电解）Q 只能用 I²Rt。"
    ),
    KnowledgeCard(
        title = "动态电路分析",
        summary = "滑片移动、开关通断时电表示数怎么变",
        formulas = listOf(
            "I = U总 / R总" to "先看总电阻变大还是变小",
            "U定 = I × R定" to "定值电阻电压随电流同增同减",
            "U滑 = U总 − U定" to "滑动变阻器电压用总电压减"
        ),
        points = listOf(
            "分析顺序：①滑片移动→接入电阻变大/小→总电阻→总电流→定值电阻电压→变阻器电压（或电压表示数）。",
            "串联中：接入电阻变大，总电流变小，定值电阻电压变小，变阻器分得电压变大。",
            "并联中：一条支路电阻变化不影响另一支路（电压不变），只影响干路电流。",
            "开关由断开到闭合：常把某电阻短接或接入新支路，总电阻变小，总电流变大。",
            "电压表与电流表示数之比等于被测电阻（电压表并联的那段），可用来判断滑片方向。"
        ),
        tip = "口诀：串联看分压、并联看分流；先总后分，先电流后电压。"
    ),
    KnowledgeCard(
        title = "电路故障判断",
        summary = "断路与短路 · 用电压表、电流表定位",
        formulas = listOf(
            "断路：I = 0" to "电流表无示数，灯不亮",
            "短路：R总变小，I变大" to "被短接的用电器不工作、电压为 0"
        ),
        points = listOf(
            "串联电路灯不亮、电流表无示数：某处断路。用电压表逐段测：有示数（接近电源电压）的那段就是断路处。",
            "电压表有示数、电流表无示数：电压表所测部分断路（或电压表串联进了电路）。",
            "灯不亮、电流表有示数（甚至变大）：灯被短路，或灯座短接。",
            "电压表示数为 0：所测部分短路，或电压表之外断路。",
            "并联电路一条支路断路，其他支路照常工作；干路短路会烧保险丝，危害最大。"
        ),
        tip = "记牢：断路找「电压表有示数」，短路找「电压为零、电流变大」。"
    ),
    KnowledgeCard(
        title = "家庭电路与安全用电",
        summary = "火线零线地线 · 保险丝 · 安全电压不高于 36 V",
        formulas = listOf(
            "I = P总 / U" to "家庭电路总电流 = 总功率 ÷ 220 V",
            "P总 = P₁ + P₂ + …" to "各用电器并联，功率相加"
        ),
        points = listOf(
            "家庭电路组成：进户线→电能表→总开关（空气开关）→保险装置→用电器；各用电器并联，开关与被控制的灯串联且接在火线上。",
            "火线与零线间 220 V，零线与大地间约 0 V；三孔插座左零右火上接地，地线接用电器金属外壳防触电。",
            "测电笔接触火线氖管发光；使用时手指按笔尾金属体，不能碰笔尖。",
            "保险丝用电阻大、熔点低的铅锑合金，电流过大时熔断保护电路；不能用铜丝、铁丝代替。空气开关靠电流过大自动断开。",
            "电流过大原因：短路或总功率过大。安全电压不高于 36 V；不接触低压带电体，不靠近高压带电体。",
            "触电急救：先切断电源或用绝缘物挑开电线，再救人，不能直接拉触电者。"
        ),
        tip = "开关接火线、螺口灯泡螺旋套接零线——这两条是常考接线规范。"
    ),
    KnowledgeCard(
        title = "电与磁",
        summary = "电流的磁效应 · 电动机 · 电磁感应发电机",
        formulas = listOf(
            "右手螺旋定则" to "四指弯向电流方向，拇指指向螺线管 N 极",
            "电动机：电能→机械能" to "通电导体在磁场中受力运动",
            "发电机：机械能→电能" to "电磁感应：闭合电路部分导体切割磁感线"
        ),
        points = listOf(
            "奥斯特实验：通电导线周围有磁场，电流的磁效应；磁场方向与电流方向有关。",
            "电磁铁磁性强弱与电流大小、线圈匝数、有无铁芯有关；优点是磁性有无、强弱、极性都可控制。",
            "通电导体在磁场中受力方向与电流方向、磁场方向有关；电动机靠换向器使线圈持续转动。",
            "电磁感应（法拉第）：闭合电路的一部分导体在磁场中做切割磁感线运动时产生感应电流，方向与磁场方向和运动方向有关。",
            "发电机发出的是交流电，频率 50 Hz；扬声器与电动机原理相同，话筒与发电机原理相同。"
        ),
        tip = "区分：有电源的是电动机（通电受力），无电源产生电流的是发电机（电磁感应）。"
    ),
    KnowledgeCard(
        title = "常用结论速记",
        summary = "考试高频结论一条一条背",
        formulas = listOf(
            "R串 = R₁+R₂，R并 = R₁R₂/(R₁+R₂)" to "串并联总电阻",
            "串联 P比 = R比，并联 P比 = R反比" to "功率分配规律",
            "R = U额² / P额" to "由铭牌求电阻",
            "W = Pt，1 度 = 1 kW·h" to "电费计算"
        ),
        points = listOf(
            "无论串并联，总功率都等于各用电器功率之和：P总=P₁+P₂。",
            "同一电阻接不同电压：功率与电压平方成正比；电压减半，功率变为四分之一。",
            "灯泡正常发光⇔实际电压=额定电压⇔实际功率=额定功率。",
            "滑动变阻器铭牌「50 Ω 2 A」：最大阻值 50 Ω，允许通过的最大电流 2 A。",
            "电流表内阻很小近似导线，电压表内阻很大近似断路——分析电路先把电表「摘掉」看连接方式。",
            "计算题规范：写公式、代数据带单位、算结果；同一物理量不同状态加下标区分。"
        ),
        tip = "综合题三步：画等效电路图→标已知量→选公式。图画对了，题就对了一大半。"
    )
)

@Composable
internal fun KnowledgeCardsPage(onBack: () -> Unit) {
    val accent = rememberAccentColor()
    var query by remember { mutableStateOf("") }
    var expandedTitles by remember { mutableStateOf(setOf(KnowledgeCards.first().title)) }
    val shown = remember(query) {
        val q = query.trim()
        if (q.isEmpty()) KnowledgeCards else KnowledgeCards.filter { card ->
            card.title.contains(q) || card.summary.contains(q) ||
                card.formulas.any { it.first.contains(q) || it.second.contains(q) } ||
                card.points.any { it.contains(q) }
        }
    }
    val scrollState = rememberScrollState()
    ScrollHighRefresh { scrollState.isScrollInProgress }
    Column(
        Modifier.fillMaxSize().statusBarsPadding()
            .padding(horizontal = Tokens.Spacing.page, vertical = Tokens.Spacing.lg)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val backPress = remember { MutableInteractionSource() }
            val backFraction = rememberGlassPressFraction(backPress, GlassRole.ICON_BUTTON)
            Box(
                Modifier.size(Tokens.Touch.min)
                    .liquidPress(backPress, GlassRole.ICON_BUTTON)
                    .clip(CircleShape)
                    .glassSurface(
                        role = GlassRole.ICON_BUTTON, cornerRadiusDp = 999f,
                        pressFraction = { backFraction.value }
                    )
                    .clickable(
                        interactionSource = backPress, indication = null,
                        role = Role.Button
                    ) { runCatching { onBack() } }
                    .semantics { contentDescription = "返回" },
                contentAlignment = Alignment.Center
            ) {
                Text("‹", color = accent, style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.width(Tokens.Spacing.md))
            Column(Modifier.weight(1f)) {
                Text(
                    "知识卡片",
                    style = MaterialTheme.typography.titleLarge,
                    color = LabColors.TextPrimary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "九年级电学公式与知识点 · 点卡片展开",
                    style = MaterialTheme.typography.bodySmall,
                    color = LabColors.TextSecondary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(Tokens.Spacing.md))
        GlassSearchField(
            value = query,
            onValueChange = { query = it.take(30) },
            placeholder = "搜索公式或知识点，如 欧姆 / P=UI"
        )
        Spacer(Modifier.height(Tokens.Spacing.md))
        Column(
            Modifier.weight(1f).verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.card)
        ) {
            if (shown.isEmpty()) {
                GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
                    Text(
                        "没有找到「${query.trim()}」相关卡片，换个关键词试试。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LabColors.TextSecondary
                    )
                }
            }
            shown.forEach { card ->
                val expanded = query.isNotBlank() || card.title in expandedTitles
                ExpandableSection(
                    title = card.title,
                    summary = card.summary,
                    expanded = expanded,
                    onToggle = {
                        expandedTitles = if (card.title in expandedTitles) {
                            expandedTitles - card.title
                        } else {
                            expandedTitles + card.title
                        }
                    },
                    accent = accent
                ) {
                    KnowledgeCardBody(card, accent)
                }
            }
            Spacer(Modifier.height(90.dp))
        }
    }
}

@Composable
private fun KnowledgeCardBody(card: KnowledgeCard, accent: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.sm)) {
        card.formulas.forEach { (formula, meaning) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(
                    formula,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    modifier = Modifier.weight(0.42f)
                )
                Spacer(Modifier.width(Tokens.Spacing.sm))
                Text(
                    meaning,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextSecondary,
                    modifier = Modifier.weight(0.58f)
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        card.points.forEach { point ->
            Row(Modifier.fillMaxWidth()) {
                Text("·", color = accent, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(6.dp))
                Text(
                    point,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        GlassCard(Modifier.fillMaxWidth(), accentBorder = accent) {
            Text(
                card.tip,
                style = MaterialTheme.typography.bodyMedium,
                color = LabColors.TextSecondary
            )
        }
    }
}
