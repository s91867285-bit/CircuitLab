package com.circuitlab.app.recognition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import com.circuitlab.app.ai.AIError
import com.circuitlab.app.ai.AIRequest
import com.circuitlab.app.ai.AIService
import com.circuitlab.app.ai.extractJsonObjectText
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * AI 视觉电路结构解析：图片 base64 + OCR 文字 -> AIService（视觉）-> JSON -> [RecognitionResult]。
 *
 * 原则（任务书/架构约定）：
 * - 只有用户主动点击解析时才发图（调用方控制），本类不自动上传；
 * - AI 未启用/无 Key/模型不支持图片时分类失败（Result.failure 带可展示文案），
 *   绝不编造电路，UI 同时保留手动搭建入口；
 * - confidence < 0.8 的元件保留在模型中并写入 uncertainties，UI 必须标记请用户确认；
 * - 解析不出元件时 circuit=null + parseFailed=true + uncertainties 说明，不凑假电路。
 *
 * V7 排查修复：发前视觉模型预检（默认 DeepSeek 纯文本模型带图必 400）、
 * 图片白底合成（透明 PNG 直转 JPEG 变黑底，黑线全丢）、1568px/q80 压缩与
 * 体积兜底降级、maxTokens/超时下限（防默认 1024 截断 JSON、30s 误杀）、
 * JSON 容错（代码块/解释文字/尾随逗号/字段别名/带单位字符串数值/类型同义词）。
 */
object AiCircuitParser {

    const val CONFIDENCE_THRESHOLD = 0.8

    /** 发给视觉模型的最长边：1568 为主流视觉模型内部缩放上限，再大只增体积。 */
    const val IMAGE_MAX_SIDE = 1568
    const val IMAGE_JPEG_QUALITY = 80

    /** base64 长度上限（约 5.2MB 原图），超限自动降尺寸/质量重试编码。 */
    private const val MAX_BASE64_CHARS = 7_000_000

    /** 电路 JSON 输出下限：默认配置 1024 易截断多元件电路。 */
    private const val MIN_PARSE_MAX_TOKENS = 4096

    /** 带图解析超时下限（秒）。 */
    private const val MIN_PARSE_TIMEOUT_SEC = 90L

    /**
     * 分模式系统提示词。共同部分强化实机翻车点：先数元件再追踪导线定节点、
     * 电压表并联支路与串联主回路严格区分、未知数值省略绝不填 0（旧提示词
     * 要求填 0 是数值全 0 短路的根因）、输出前自检。
     * 三种模式都先判断图片是电路图符号图还是实物连接图（用户选错模式也
     * 不按错的图种硬认）：判为实物图（或 PHYSICAL 模式）时追加
     * [PHYSICAL_PROMPT] 的实物外形/接线柱/量程规则；题干取舍仍按模式——
     * CIRCUIT_ONLY 恒空，PROBLEM/PHYSICAL 保留题干/已知/所求。
     */
    internal fun systemPromptFor(mode: RecognitionMode): String {
        val judge = """
先判断图片是哪一种（三种模式都要先判断，不要默认）：
- 电路图符号图：元件是符号（圆圈内 A/V、矩形电阻、折线变阻器、电池长短线），
  导线是横平竖直的直线；按符号图规则识别。
- 实物连接图：画的是实物外形（干电池、刀闸开关、带 A/B/C/D 接线柱和滑片 P 的
  滑动变阻器、带表盘和 -/0.6/3 或 -/3/15 接线柱的电流表/电压表、灯座上的小灯泡），
  导线是连接实物接线柱的曲线。判为实物连接图时，必须按后面「实物连接图规则」
  认实物外形、逐根追踪导线到接线柱，并输出 meterRange 与 terminals；
  不要把实物外形硬套成符号图猜连接。
"""
        val head = when (mode) {
            RecognitionMode.PROBLEM -> """
你是初中物理电路题结构识别器。图片是带题干的电路题：提取题目文字、已知条件、
所求量，并识别电路结构。不解题、不计算。
$judge
严格只输出一个 JSON 对象，不要 Markdown 代码块，不要解释文字。格式：
{
  "problemText": "题目原文（依据 OCR 文字修正，无法辨认处用□占位）",
  "knownConditions": ["已知条件，如 电源电压6V、R1=10Ω"],
  "asked": ["所求量，如 电路电流"],
  "groundNodeId": "电源负极端连接位置名称",
  "components": [ 元件对象，见下 ],
  "uncertainties": ["识别不确定项，如 R2 电阻值无法辨认，请核对"]
}
题干里给出的数值（如电源电压、R1 阻值）必须同时填进对应元件的数值字段，
不能只写进 knownConditions。
"""
            RecognitionMode.CIRCUIT_ONLY -> """
你是初中物理电路图结构识别器。图片只有电路图、没有题目文字：只识别元件、
连接关系与图中标出的数值，不需要题干，不要编造已知条件和所求量。
$judge
严格只输出一个 JSON 对象，不要 Markdown 代码块，不要解释文字。格式：
{
  "problemText": "",
  "knownConditions": [],
  "asked": [],
  "groundNodeId": "电源负极端连接位置名称",
  "components": [ 元件对象，见下 ],
  "uncertainties": ["识别不确定项，如 R2 电阻值无法辨认，请核对"]
}
uncertainties 只写元件、连接、数值方面的不确定，不要写未提供题目文字、
缺少已知条件之类的话。即使判为实物连接图，problemText/knownConditions/asked
也恒为空，只认实物连接与量程。
"""
            RecognitionMode.PHYSICAL -> """
你是初中物理实物连接图结构识别器。图片是实物连接图（常见于测小灯泡额定功率、
伏安法测电阻等实验题）：按实物外形认元件、逐根追踪导线到实际接线柱，
识别电路结构、量程与滑片接入段；同时提取题目文字、已知条件、所求量。
不解题、不计算。
$judge
严格只输出一个 JSON 对象，不要 Markdown 代码块，不要解释文字。格式：
{
  "problemText": "题目原文（依据 OCR 文字修正，无法辨认处用□占位）",
  "knownConditions": ["已知条件，如 小灯泡额定电压2.5V、电源电压3V"],
  "asked": ["所求量，如 小灯泡的额定功率"],
  "groundNodeId": "电源负极端连接位置名称",
  "components": [ 元件对象，见下 ],
  "uncertainties": ["识别不确定项，如 电流表量程接线柱无法辨认，请核对"]
}
题干里给出的数值必须同时填进对应元件的数值字段，不能只写进
knownConditions：如题干说小灯泡额定电压 2.5V，灯泡元件填 ratedVoltage 2.5，
并在 knownConditions 写「小灯泡额定电压2.5V」；额定功率未给出就省略
ratedPower，不要猜。图中没有题干文字时 problemText 填 ""、knownConditions
与 asked 填 []，不要编造，但实物连接与量程照常识别。
"""
        }
        return head + COMMON_PROMPT + PHYSICAL_PROMPT
    }

    private const val COMMON_PROMPT = """
元件对象格式示例：{"id":"R1","type":"RESISTOR","nodeA":"n2","nodeB":"n3","label":"R1","resistance":10,"position":{"x":0.30,"y":0.16},"orientation":"horizontal","confidence":0.9}
开关对象示例（closed 必填）：{"id":"S1","type":"SWITCH","nodeA":"n3","nodeB":"n4","label":"S1","closed":false,"position":{"x":0.20,"y":0.48},"orientation":"horizontal","confidence":0.9}
每个元件必须输出 position 与 orientation（重建图要按原图相对位置摆放、
与原图对照一致，绝不能靠自动排版猜位置）：
- position.x / position.y 为元件符号中心在翻正后整幅图中的归一化坐标，
  左上角为 (0,0)、右下角为 (1,1)，x 向右增大、y 向下增大，保留两位小数。
  例：左上方的 R1 约 (0.30,0.16)，右上方的 R2 约 (0.68,0.16)，
  中排的 S1/R3/S2 的 y 约 0.48 且 x 依次增大，左下电源 y 约 0.82，
  右侧电流表 x 约 0.86。数值按图中实际位置估，不要照抄示例坐标。
- orientation 填 "horizontal"（符号两端左右）或 "vertical"（两端上下），
  按图中符号实际朝向填。
- 左右/上下次序必须与原图一致：原图在左边的元件 x 必须更小，
  在上边的 y 必须更小；同一行元件 y 接近、同一列 x 接近。
- 另输出 "nodes" 数组记录每个分叉/汇合节点的位置：
  [{"id":"n2","position":{"x":0.52,"y":0.16}}]，id 与元件 nodeA/nodeB
  用的节点名一致，坐标规则同上；普通串联接点可省略，只记分叉汇合点。
type 只能取：POWER_SOURCE 电源 / SWITCH 开关 / RESISTOR 定值电阻 / LAMP 灯泡 /
RHEOSTAT 滑动变阻器 / AMMETER 电流表 / VOLTMETER 电压表 / WIRE 导线 /
MOTOR 电动机（圆圈内 M）/ LED 发光二极管（三角形+竖线+发光箭头，nodeA 为正极）/
BELL 电铃 / SPDT_SWITCH 单刀双掷开关（nodeA 公共端、nodeB 一路触点，另一路触点填 nodeC，
spdtPosition 填 0 表示接 nodeB、1 表示接 nodeC，看不清填 0 并降低 confidence）/
BATTERY_PACK 电池组（多节干电池，batteryCells 填节数）/ RESISTANCE_BOX 电阻箱（resistance 填档位阻值）。
识别步骤（必须按顺序在心里做完再输出）：
1. 先数元件清单：逐个清点图中电源、开关、电流表、电压表、电阻、灯泡、
   滑动变阻器的个数和标号，一个不多一个不少。标号必须逐个对应图中位置、
   原样抄写（下标数字写成普通数字，如 R₁ 写 R1）：
   - S、S1、S2 是三个不同的开关，R1、R2、R3 是三个不同的电阻，
     绝不合并、绝不互换、绝不共用一个标号；每个元件的 id 和 label
     都填它自己的标号（如 id 与 label 同为 "S1"）。
   - 先数清开关有几只、电阻有几只，再逐只认标号；标号看不清时
     用不与已有标号重复的暂记名并降低 confidence、写入 uncertainties，
     不要把两个元件都写成同一个标号。
2. 再逐根追踪导线定节点：沿每根导线从一个元件端子走到下一个元件端子，
   同一根导线连通的位置用同一个节点名（pos、n1、n2、gnd…自拟但须一致）；
   导线交叉处有黑点才算连接，无黑点只是跨过、不连接；
   一根导线分叉成两条以上支路的分叉点是同一个节点，各支路共用该节点名。
   电源 nodeA 为正极端、nodeB 为负极端，groundNodeId 填电源负极端节点名。
3. 严格区分干路、并联支路与串联主回路：
   - 先找干路：从电源正极出发、到第一个分叉点为止，以及从最后一个
     汇合点回到电源负极的路段是干路；干路上的开关（如 S）控制全部支路，
     干路上的电阻（如 R3）、电流表与各支路串联。
   - 并联支路判定：两条支路若两端分别接在同一对节点上就是并联；
     每条支路内部的元件（如支路开关 S1 与电阻 R1）是串联关系，
     开关应与它控制的电阻串联在同一条支路里，绝不能把 S1 写成
     并联在 R1 两端。逐条支路列出元件顺序再填节点。
   - 电压表永远是并联支路：它的两端分别接在被测元件的两端，
     绝不能串进主回路、绝不能出现在主回路的串联链条里。
     例如 V1 测 R1，V1 的 nodeA/nodeB 就必须与 R1 的 nodeA/nodeB 完全相同。
   - 电流表串联在被测支路中，绝不能并联在任何元件两端。
   - 滑动变阻器有三个接线柱，但只取接入电路的两端输出：
     一个固定端 + 滑片端，未接入的固定端忽略；
     maxResistance 填铭牌最大阻值（如标有“20Ω 1A”填 20），
     sliderPosition 按滑片位置估接入比例 0~1（滑片在中间填 0.5）。
4. 开关开合状态逐只判定、必须输出 closed 字段，不许省略：
   - 刀闸抬起、与触点之间有明显间隙 = 断开，closed 填 false；
   - 刀闸落下、与触点接触连成通路 = 闭合，closed 填 true。
   - S、S1、S2 每只开关都要单独看它的刀闸，不要因为一只闭合就
     把其他开关也写成闭合；单刀双掷开关看刀闸倒向哪一侧触点填
     spdtPosition。状态看不清时 closed 填 false、降低 confidence
     并在 uncertainties 中写明哪只开关状态需核对，绝不省略字段。
5. 数值字段给纯数字（不带单位）：resistance 电阻Ω、voltage 电源电压V、
   sliderPosition 滑片位置0~1、
   maxResistance 变阻器最大电阻Ω、ratedVoltage/ratedPower 灯泡额定电压/功率
   （灯泡标有“6V 3W”就填 ratedVoltage 6、ratedPower 3）。
   每个电阻的阻值对号入座：R1 的数值只填给 R1，不要把 R2 的阻值填给 R1；
   图中或题干标出的数值必须填；看不清或未标出的数值直接省略该字段或填 null，
   绝不填 0、绝不猜测，并在 uncertainties 中说明、调低该元件 confidence。
6. 连接关系无法辨认时不得编造：调低该元件 confidence，并写入 uncertainties。
   confidence 为 0~1；低于 0.8 表示需学生核对。
7. 输出前逐项自检，不合格先改再输出：
   □ 元件个数与第 1 步清单一致，开关/电阻只数与图中相同；
   □ 标号不重复不缺失，S/S1/S2、R1/R2/R3 逐个对应、无互换；
   □ 每只开关都有 closed 字段且与图中刀闸状态一致；
   □ 每个元件两端都有节点名；□ 并联支路两端节点成对相同，
     支路开关与所控电阻串联、没有并联在电阻两端；
   □ 从电源正极出发沿干路与任一支路能走回负极（回路连通）；
   □ 每只电压表都并联在被测元件两端、不在主回路串联链上；
   □ 电流表没有并联在任何元件两端；□ 没有任何数值字段是 0；
   □ 相连位置节点名完全一致；
   □ 每个元件都有 position 与 orientation，左右上下次序与原图一致，
     同行 y 接近、同列 x 接近，标号位置与符号位置对得上。
节点命名结构示例（只是结构示例，元件个数和数值勿照抄，必须按图填写）：
例一：电源+开关S+电流表A+R1+滑动变阻器R2 串联，V1 并联 R1、V2 并联 R2 时：
P(POWER_SOURCE) pos-gnd，S(SWITCH) pos-n1，A(AMMETER) n1-n2，
R1(RESISTOR) n2-n3，R2(RHEOSTAT) n3-gnd，
V1(VOLTMETER) n2-n3（与 R1 两端相同），V2(VOLTMETER) n3-gnd（与 R2 两端相同）。
例二（多开关多电阻）：干路为电源+开关S+电流表A+电阻R3，
支路一为开关S1与电阻R1串联、支路二为开关S2与电阻R2串联，两支路并联时：
P(POWER_SOURCE) pos-gnd，S(SWITCH) pos-n1，A(AMMETER) n1-n2，
R3(RESISTOR) n2-n3，S1(SWITCH) n3-n4，R1(RESISTOR) n4-gnd，
S2(SWITCH) n3-n5，R2(RESISTOR) n5-gnd。
（两支路一端同为 n3、另一端同为 gnd，故并联；S1 与 R1 串联在同一支路，
不是并联。开关 closed 按图中刀闸逐只填写，示例未给出状态、不要照抄。）
uncertainties 直接面向九年级学生：表述准确简洁，术语规范，
不使用节点、置信度、参数、拓扑等术语；单位齐全，如 6V、10Ω；
说明无法辨认之处与需核对内容，不得推测。
"""

    /**
     * 实物连接图规则（三模式共用：PHYSICAL 模式必用，其他模式自动判为
     * 实物图时同样生效；判为符号图时本节实物外形规则不适用）。
     * 口径要点：量程由实际接的两个接线柱定、变阻器 sliderPosition 是
     * 接入段占电阻丝总长的比例（接入电阻 = maxResistance × sliderPosition）、
     * position 为实物中心原位置、电表 nodeA=量程柱端 nodeB="-"柱端。
     */
    private const val PHYSICAL_PROMPT = """
实物连接图规则（判为实物连接图时必须执行；符号图忽略本节）：
1. 认实物外形，不要套符号：逐个清点实物——干电池（数清节数）、刀闸开关、
   滑动变阻器（瓷筒/电阻丝 + 金属杆 + 滑片 P + 四个接线柱）、电流表/电压表
   （方形表壳、表盘、表盘字母 A 或 V、底部接线柱）、灯座上的小灯泡、导线。
   标号按图中标注原样抄（如变阻器标 R、灯泡标 L），没标号用 A/V/S/L/R 等
   暂记名且不重复。
2. 电池：数清干电池节数，每节 1.5V。2 节及以上串联填 type BATTERY_PACK、
   batteryCells 填节数、voltage 填节数×1.5（如 2 节填 batteryCells 2、
   voltage 3）；1 节填 POWER_SOURCE、voltage 1.5。凸起的一端是正极，
   nodeA 为正极端节点、nodeB 为负极端节点，groundNodeId 填负极端节点名；
   terminals 可填「2节串联，正极在左」之类简短说明。正负极看不清时降低
   confidence 并写入 uncertainties，不要猜。
3. 开关：看刀闸——刀闸抬起、与触点有明显间隙 = 断开，closed 填 false；
   刀闸落下接触 = 闭合，closed 填 true。必须输出 closed，不许省略。
4. 滑动变阻器接线柱：下方两个接线柱 A、B 接电阻丝两端，上方两个接线柱
   C、D 接金属杆两端，滑片 P 在金属杆上滑动并与电阻丝接触。先看清
   哪两个接线柱接了导线、滑片 P 在什么位置，再填：
   - terminals 填实际接法，如「接C和B，滑片P在中间」「接D和A，滑片P偏左」；
   - sliderPosition 是接入电路的电阻丝段占电阻丝总长（A 到 B）的比例，
     接入电阻 = maxResistance × sliderPosition。只接一上一下两个柱时，
     接入段是滑片 P 到所接下接线柱之间的那一段：如接 C 和 B，接入段为
     P 到 B 段，sliderPosition = P-B 段长度 / A-B 总长（P 在中间填 0.5，
     P 靠近 B 填小数值、靠近 A 填大数值）；接 D 和 A（或 C 和 A）接入段
     为 P 到 A 段，sliderPosition = P-A 段长度 / A-B 总长；接 D 和 B
     同理按 P-B 段。不要只看滑片左右位置就填，要按所接下接线柱算接入段。
   - 接 A、B 两个下接线柱：整个电阻丝全部接入，相当于定值电阻（满阻），
     sliderPosition 填 1，terminals 填「接A和B两个下接线柱」，并在
     uncertainties 说明这样接滑片移动不起变阻作用，请核对接法。
   - 接 C、D 两个上接线柱：只接了金属杆，相当于一根导线，电阻约为 0，
     sliderPosition 填 0，terminals 填「接C和D两个上接线柱」，并在
     uncertainties 明确提示接错了（应一上一下各接一个接线柱）。
   - 接了三个及以上接线柱或接法看不清：terminals 如实写看到的接法，
     sliderPosition 按接入段估，uncertainties 说明请核对，不要编造。
   - maxResistance 填铭牌最大阻值（如标有「20Ω 1A」填 20）；铭牌看不清
     或未标出就省略该字段，不要猜，并在 uncertainties 说明。
5. 电流表/电压表：先看表盘字母（A 是电流表、V 是电压表），再看底部
   接线柱哪两个接了导线定量程与正负：电流表接线柱为 -、0.6、3，
   电压表接线柱为 -、3、15；「-」是公共负接线柱，另一个接了导线的
   接线柱数字就是所选量程。
   - meterRange 填所选量程纯数字：电流表填 0.6 或 3（单位 A），
     电压表填 3 或 15（单位 V）；terminals 填实际接的两个柱，
     如电流表「-/0.6」、电压表「-/3」。量程接线柱看不清时省略
     meterRange（不要填 0、不要猜），terminals 如实写能看清的部分，
     并在 uncertainties 说明量程无法辨认请核对。
   - nodeA 填量程柱（正接线柱）所接的节点，nodeB 填「-」柱所接的节点，
     按实际接线填、不要为了凑正负正确而对调节点。电流应从量程柱流入、
     从「-」柱流出：若导线实际接法使电流从「-」柱流入（正负接反），
     节点照实填，并在 uncertainties 明确提示该表正负接反、指针会反偏。
   - 量程明显不合适也要写入 uncertainties 提示核对：如被测电压接近或
     超过所选量程（有烧表风险）、或电源只有 3V 却用电压表 15V 量程、
     小灯泡额定电流明显小于 0.6A 却用电流表 3A 量程（读数不精确）。
     只提示，不要擅自改量程数值，meterRange 仍按实际接线柱填。
   - 电流表串联在被测支路中、电压表并联在被测元件两端，判定方法同
     符号图规则；实物图中电压表两根导线分别接到灯泡两端，就是并联灯泡。
6. 小灯泡：灯座上的玻璃泡是灯泡，type 填 LAMP。题干或铭牌给出的额定
   电压填 ratedVoltage（如额定 2.5V 填 2.5），并写进 knownConditions；
   额定功率未给出就省略 ratedPower，不要猜；灯泡电阻未标出就省略
   resistance，不要填 0。
7. 导线逐根追踪：沿每根导线从一个实物接线柱追到另一个实物接线柱，
   两端接在同一接线柱上的导线属于同一节点（同一接线柱接多根导线是
   分叉点，共用一个节点名）；导线在空中交叉、只是压在一起不算连接，
   只有接到同一接线柱或明确绞接才算连接。逐根追完再填 nodeA/nodeB，
   不要凭实物摆放位置猜连接。
8. position 填实物中心在整幅图中的原位置（归一化坐标规则同前），
   orientation 按实物两端接线柱的连线方向填 horizontal 或 vertical；
   左右上下次序与原图一致，重建图要能与实物图对照。
9. 输出前按实物图再自检一遍：电池节数与电压对得上（节数×1.5）；
   开关 closed 与刀闸开合一致；变阻器 terminals 与 sliderPosition
   的接入段口径一致（接 C/B 时按 P-B 段）；每只电表都有 meterRange
   与 terminals 且量程是实际接的接线柱（电流表 0.6/3、电压表 3/15）；
   电压表并联、电流表串联；每根导线两端都追到了接线柱。
实物图元件对象示例（只是格式示例，数值与坐标按图填写、勿照抄）：
{"id":"A","type":"AMMETER","nodeA":"n2","nodeB":"n3","label":"A","meterRange":0.6,"terminals":"-/0.6","position":{"x":0.30,"y":0.70},"orientation":"horizontal","confidence":0.9}
{"id":"R","type":"RHEOSTAT","nodeA":"n4","nodeB":"gnd","label":"R","maxResistance":20,"sliderPosition":0.5,"terminals":"接C和B，滑片P在中间","position":{"x":0.70,"y":0.72},"orientation":"horizontal","confidence":0.9}
"""

    /** 分模式用户提示词（OCR 文字在只认电路模式下仅供辨认标号与标称数值）。 */
    internal fun userPromptFor(mode: RecognitionMode, ocrText: String): String =
        buildString {
            when (mode) {
                RecognitionMode.PROBLEM ->
                    appendLine("请识别图片中初中物理电路题的题干、已知条件、所求量与电路结构，按系统要求只输出 JSON。")
                RecognitionMode.CIRCUIT_ONLY ->
                    appendLine("图片只有电路图，请只识别元件、连接与图中标出的数值，不要整理题干、已知条件和所求量，按系统要求只输出 JSON。")
                RecognitionMode.PHYSICAL ->
                    appendLine("图片是实物连接图，请按实物外形认元件、逐根追踪导线到接线柱，识别电路结构、量程与滑片接入段，并提取题干、已知条件和所求量，按系统要求只输出 JSON。")
            }
            if (ocrText.isNotBlank()) {
                if (mode != RecognitionMode.CIRCUIT_ONLY) {
                    appendLine("本地 OCR 识别的题目文字（可能有误，请对照图片修正）：")
                } else {
                    appendLine("本地 OCR 识别的图中文字（可能有误，仅供辨认元件标号与标称数值）：")
                }
                appendLine(ocrText)
            } else {
                appendLine("本地 OCR 未识别到文字，请仅依据图片识别，无法辨认处如实写入 uncertainties。")
            }
        }

    /** 只认电路模式下过滤「未提供题目文字/已知条件」类不确定提示。 */
    internal fun isProblemTextUncertainty(s: String): Boolean =
        PROBLEM_TEXT_UNCERTAINTY.containsMatchIn(s)

    private val PROBLEM_TEXT_UNCERTAINTY = Regex(
        "未提供|没有提供|缺少|缺乏|无题目|没有题目|未给出|没有给出|" +
            "题目文字(未|无法|缺|不清)|题干(未|无法|缺|不清)|" +
            "已知条件(未|无法|缺|不清|不明)|所求量?(未|无法|缺|不明)|" +
            "无法(得知|确定).{0,6}(题目|已知|所求)|题目.{0,4}(未提供|缺失)"
    )

    /**
     * 解析一张题目图片。调用前 UI 应已取得用户主动确认（发图给 AI 服务商）。
     * @param bitmap 原图（内部压缩缩放后 base64）
     * @param ocrText 本地 OCR 文字（可为空串）
     */
    suspend fun parse(
        bitmap: Bitmap,
        ocrText: String,
        mode: RecognitionMode = RecognitionMode.PROBLEM
    ): Result<RecognitionResult> {
        // 任何漏网异常（编码 OOM、AIService 抛错、JSON 解析等）都转 Result.failure
        // 由 UI 提示，绝不冒泡到协程闪退；外部取消必须重抛。
        return try {
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
                return Result.failure(
                    IllegalArgumentException("图片无法打开，请重新拍摄或更换图片")
                )
            }
            // 配置读取（加密存储首次解密）移 Default，不占主线程
            val config = withContext(Dispatchers.Default) {
                runCatching { AIService.config() }.getOrNull()
            }
                ?: return Result.failure(
                    IllegalStateException("AI 尚未配置完成，请先手动搭建电路")
                )
            // 发前分类预检：未启用/无 Key/模型空/纯文本模型带图，不发请求直接引导。
            try {
                AIService.validateForRequest(
                    config,
                    AIRequest("", "", imageBase64 = "probe")
                )
            } catch (e: AIError) {
                return Result.failure(e)
            }
            // 缩放+白底合成+JPEG 压缩+base64 是重 CPU 活，移 Default
            val base64 = withContext(Dispatchers.Default) { bitmapToBase64Jpeg(bitmap) }
                ?: return Result.failure(
                    IllegalArgumentException("图片处理失败，请更换图片重试，或手动搭建电路")
                )
            val response = AIService.chat(
                AIRequest(
                    systemPrompt = systemPromptFor(mode),
                    userPrompt = userPromptFor(mode, ocrText),
                    jsonMode = true,
                    imageBase64 = base64,
                    imageMime = "image/jpeg",
                    maxTokensOverride = MIN_PARSE_MAX_TOKENS,
                    timeoutSecOverride = MIN_PARSE_TIMEOUT_SEC
                )
            )
            return withContext(Dispatchers.Default) {
                response.mapCatching { parseJson(it.text, ocrText, mode) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AIError) {
            Result.failure(e)
        } catch (e: Throwable) {
            Result.failure(
                IllegalStateException(
                    "识别失败，请更换清晰图片重试，或手动搭建电路",
                    e
                )
            )
        }
    }

    /** 实现既有 [CircuitRecognizer] 契约：bytes 解码（含 EXIF 摆正）+ 本地 OCR + AI 解析。 */
    suspend fun recognize(
        imageBytes: ByteArray,
        mode: RecognitionMode = RecognitionMode.PROBLEM
    ): RecognitionResult {
        // 采样解码 + EXIF 在 Default：大图全分辨率解码既卡主线程又易 OOM，
        // 横拍图不摆正 OCR/AI 全错。
        val decoded = withContext(Dispatchers.Default) {
            OcrEngine.decodeImageBytes(imageBytes).getOrThrow()
        }
        // 内容方向检测：EXIF 正常但画面横置/倒置时自动翻正再 OCR/AI，
        // 否则标号与拓扑全乱（实机案例）。失败降级原图，不阻断识别。
        val bitmap = try {
            OcrEngine.autoOrient(decoded).bitmap
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            decoded
        }
        val ocr = try {
            OcrEngine.recognize(bitmap)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            "" // OCR 降级：无文字时仍可让 AI 仅依据图片解析
        }
        return parse(bitmap, ocr, mode).getOrThrow()
    }

    // ==================== JSON 容错解析 ====================

    /**
     * AI 返回 JSON -> RecognitionResult（纯解析，可单测/复用）。
     * 容忍：Markdown 代码块、前后解释文字、尾随逗号、字段别名、带单位字符串
     * 数值（"10Ω"/"6V"）、百分比（"50%"/95）、类型同义词（BATTERY/电阻…）、
     * components 为对象表、knownConditions 为单字符串等常见模型输出变体。
     * JSON 损坏或无有效元件时 circuit=null + parseFailed=true 并说明，不抛假成功。
     * 解析出的元件一律经 [CircuitValidator] 校验修正（数值提取/默认、
     * 电压表误串联改接、短路/孤立/悬空点名）后才组装电路。
     * [RecognitionMode.CIRCUIT_ONLY] 时题干/已知/所求恒为空，AI 返回的
     * 「未提供题目文字」类 uncertainties 被过滤（其已知/题干文本仍可作
     * 数值提取来源，如图中标号数值被 AI 写进了 knownConditions）。
     * [RecognitionMode.PHYSICAL] 按有题干处理：题干/已知/所求保留、
     * 题干类 uncertainties 不过滤（与 PROBLEM 同）。
     * 实物图字段：meterRange（别名 range/量程 等，容忍 "0.6A"/"0~3V"/
     * "-/3" 字符串）按电表类型校验合法量程（电流表 0.6/3、电压表 3/15），
     * 非法值清 0 并提示核对，缺失时可由 terminals 的 "-/0.6" 式说明推导；
     * terminals（别名 terminal/接线柱 等）截断防超长。非电表的
     * meterRange 无意义，清 0 不提示。
     */
    fun parseJson(
        raw: String,
        ocrText: String = "",
        mode: RecognitionMode = RecognitionMode.PROBLEM
    ): RecognitionResult {
        val circuitOnly = mode == RecognitionMode.CIRCUIT_ONLY
        val jsonText = extractJsonObjectText(raw)
            ?: return RecognitionResult(
                problemText = if (circuitOnly) "" else ocrText,
                knownConditions = emptyList(),
                askedQuantities = emptyList(),
                circuit = null,
                uncertainties = listOf(
                    "识别失败：AI 返回内容无法解析。请更换清晰图片重试，或手动搭建电路。"
                ),
                parseFailed = true,
                mode = mode
            )
        val root = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            return RecognitionResult(
                if (circuitOnly) "" else ocrText, emptyList(), emptyList(), null,
                listOf("识别失败，请更换清晰图片重试，或手动搭建电路"),
                parseFailed = true,
                mode = mode
            )
        }
        // 部分模型把结果包一层 {"circuit":{...}} / {"data":{...}} / {"result":{...}}
        val obj = unwrapRoot(root)

        val uncertainties = stringList(
            obj.opt("uncertainties") ?: obj.opt("uncertain") ?: obj.opt("notes")
        ).filterNot { circuitOnly && isProblemTextUncertainty(it) }
            .toMutableList()
        val components = mutableListOf<CircuitComponent>()
        val nodeIds = linkedSetOf<String>()
        val usedIds = mutableSetOf<String>()
        val compItems = componentItems(obj)
        for ((index, o) in compItems.withIndex()) {
            val typeRaw = firstString(o, "type", "kind", "componentType", "元件类型", "类型")
            val type = parseComponentType(typeRaw)
            if (type == null) {
                uncertainties += "一个元件类型未能识别，已跳过，请手动补全"
                continue
            }
            var id = firstString(o, "id", "name", "编号").ifBlank { "C${index + 1}" }
            if (id in usedIds) {
                var suffix = 2
                while ("$id-$suffix" in usedIds) suffix++
                uncertainties += "两个元件名称重复，后一个已改名为「$id-$suffix」，请核对"
                id = "$id-$suffix"
            }
            val (a, b) = nodePair(o)
            if (a.isBlank() || b.isBlank()) {
                uncertainties += "元件 $id 两端连接不完整，已跳过，请补全其连接"
                continue
            }
            // 自环（a == b）由 CircuitValidator 移除并点名提示，这里不重复报。
            usedIds += id
            var confidence = ratioValue(
                o.opt("confidence") ?: o.opt("置信度"), default = 0.5
            )
            val label = firstString(o, "label", "displayName", "名称").ifBlank { id }
            // 开关状态缺省处理：AI 未输出 closed 或输出不可辨认时，绝不
            // 静默默认闭合（多开关电路里误闭合支路开关会改变拓扑甚至
            // 短路）；暂按断开、压低 confidence 并点名，请用户对照原图
            // 在核对区改。单刀双掷未给 spdtPosition 同理点名。
            val closedRaw = o.opt("closed") ?: o.opt("isClosed")
                ?: o.opt("闭合") ?: o.opt("开关状态")
            val closedKnown = isBooleanKnown(closedRaw)
            if (type == ComponentType.SWITCH && !closedKnown) {
                uncertainties += "开关「$label」的开合状态未识别，已暂按断开，" +
                    "请对照原图核对（刀闸抬起为断开、落下接触为闭合）"
                confidence = minOf(confidence, 0.65)
            }
            if (type == ComponentType.SPDT_SWITCH &&
                (o.opt("spdtPosition") == null ||
                    o.opt("spdtPosition") == JSONObject.NULL)
            ) {
                uncertainties += "单刀双掷开关「$label」倒向哪一侧未识别，" +
                    "已暂按接通一侧，请对照原图核对"
                confidence = minOf(confidence, 0.65)
            }
            // 实物图字段：接线柱说明 + 电表量程。量程只认合法档位
            // （电流表 0.6/3A、电压表 3/15V），非法值清 0 并点名请核对，
            // 绝不把误读的量程（如电流表 15）留给 UI 当识别值展示；
            // 量程缺失时可由 terminals 的「-/0.6」式说明推导。
            // PHYSICAL 模式下电表量程缺失也点名（实物图本应能定量程），
            // 符号图模式电表常无量程，不打扰。
            val terminals = terminalsText(o)
            var meterRange = 0.0
            if (type == ComponentType.AMMETER || type == ComponentType.VOLTMETER) {
                val rawRange = meterRangeValue(
                    o.opt("meterRange") ?: o.opt("range") ?: o.opt("量程")
                        ?: o.opt("量程值") ?: o.opt("selectedRange")
                ) ?: rangeFromTerminals(terminals)
                val legal = rawRange?.let { legalMeterRange(type, it) }
                when {
                    legal != null -> meterRange = legal
                    rawRange != null -> {
                        uncertainties += illegalMeterRangeMessage(type, label, rawRange)
                        confidence = minOf(confidence, 0.65)
                    }
                    mode == RecognitionMode.PHYSICAL -> {
                        uncertainties += "「$label」量程未识别，请核对它接的是哪两个" +
                            "接线柱（" + if (type == ComponentType.AMMETER) {
                                "电流表接-/0.6或-/3）"
                            } else {
                                "电压表接-/3或-/15）"
                            }
                        confidence = minOf(confidence, 0.65)
                    }
                }
            }
            val voltageValue = numberValue(
                o.opt("voltage") ?: o.opt("voltageV") ?: o.opt("电压"), 0.0
            )
            // 电池组节数缺失时由电压推导（3V -> 2 节）：旧默认 4 节会把
            // 2 节干电池的实物图误报成 6V；电压也缺失才用模型默认 4 节。
            val cellsRaw = o.opt("batteryCells") ?: o.opt("节数") ?: o.opt("cells")
            val batteryCells = if (cellsRaw != null && cellsRaw != JSONObject.NULL) {
                numberValue(cellsRaw, 4.0).toInt().coerceIn(1, 16)
            } else if (type == ComponentType.BATTERY_PACK && voltageValue > 0.0) {
                kotlin.math.round(voltageValue / 1.5).toInt().coerceIn(1, 16)
            } else {
                4
            }
            components += CircuitComponent(
                id = id,
                type = type,
                nodeA = a,
                nodeB = b,
                label = label,
                resistance = numberValue(
                    o.opt("resistance") ?: o.opt("resistanceOhm") ?: o.opt("阻值"), 0.0
                ),
                voltage = voltageValue,
                // 开关缺省暂按断开（见上 closedKnown 处理），不冒充识别值；
                // 非开关元件 closed 无意义，保持模型默认 true。
                closed = booleanValue(closedRaw, type != ComponentType.SWITCH),
                // 滑片缺失用 -1 哨兵交给校验器暂按中间位置并提示，
                // 不能在这里静默默认 0.5 冒充识别值。
                sliderPosition = sliderValue(o),
                maxResistance = numberValue(
                    o.opt("maxResistance") ?: o.opt("最大阻值"), 0.0
                ),
                ratedVoltage = numberValue(o.opt("ratedVoltage") ?: o.opt("额定电压"), 0.0),
                ratedPower = numberValue(o.opt("ratedPower") ?: o.opt("额定功率"), 0.0),
                confidence = confidence,
                // 新元件字段（旧模型输出缺失时用模型默认值，不编造）
                nodeC = firstString(o, "nodeC", "terminalC", "另一路触点")
                    .takeIf { it.isNotBlank() && type == ComponentType.SPDT_SWITCH },
                spdtPosition = numberValue(o.opt("spdtPosition"), 0.0).toInt()
                    .coerceIn(0, 1),
                batteryCells = batteryCells,
                ledForwardVoltage = numberValue(
                    o.opt("ledForwardVoltage") ?: o.opt("导通电压"), 2.0
                ),
                imageX = imagePosition(o)?.first,
                imageY = imagePosition(o)?.second,
                imageVertical = imageOrientation(o),
                meterRange = meterRange,
                terminals = terminals
            )
            nodeIds += a; nodeIds += b
            components.last().nodeC?.let { nodeIds += it }
            if (confidence < CONFIDENCE_THRESHOLD) {
                uncertainties += "「$label」识别不确定，请确认元件类型、连接关系与数值"
            }
        }

        val aiProblemText = firstString(
            obj, "problemText", "problem", "question", "题目", "题干"
        )
        val aiKnown = stringList(
            obj.opt("knownConditions") ?: obj.opt("known") ?: obj.opt("已知条件")
        )
        val aiAsked = stringList(
            obj.opt("asked") ?: obj.opt("askedQuantities") ?: obj.opt("所求量")
        )

        val circuit: Circuit? = if (components.isEmpty()) {
            uncertainties += "未识别出任何元件，请更换清晰图片重试；也可能是当前模型不支持图像输入。或手动搭建电路"
            null
        } else {
            val ground0 = firstString(
                obj, "groundNodeId", "groundNode", "ground", "负极节点"
            ).ifBlank {
                // 电源类含电池组（实物图常只有电池组）
                components.firstOrNull {
                    it.type == ComponentType.POWER_SOURCE ||
                        it.type == ComponentType.BATTERY_PACK
                }?.nodeB ?: nodeIds.first()
            }
            // 校验/修正：数值提取与默认、电压表误串联改接、短路/孤立/悬空点名。
            // 提取来源含 OCR 文字（图中标号数值常只出现在 OCR 里）；
            // 只认电路模式下 AI 的题干/已知不展示，但仍可作提取来源。
            val validated = CircuitValidator.validate(
                components = components,
                groundNodeId = ground0,
                knownConditions = aiKnown,
                problemText = listOf(aiProblemText, ocrText)
                    .filter { it.isNotBlank() }.joinToString("；")
            )
            uncertainties += validated.uncertainties
            if (validated.components.isEmpty()) {
                uncertainties += "未识别出任何元件，请更换清晰图片重试；也可能是当前模型不支持图像输入。或手动搭建电路"
                null
            } else {
                if (validated.components.none {
                        it.type == ComponentType.POWER_SOURCE ||
                            it.type == ComponentType.BATTERY_PACK
                    }
                ) {
                    uncertainties += "未识别出电源，请确认图中是否有电源，如无请手动添加"
                }
                val nodes = linkedSetOf<String>()
                validated.components.forEach { nodes += it.nodeA; nodes += it.nodeB }
                validated.components.forEach { it.nodeC?.let { n -> nodes += n } }
                nodes += validated.groundNodeId
                val nodePos = nodePositions(obj)
                Circuit(
                    nodes.map { id ->
                        CircuitNode(id, nodePos[id]?.first, nodePos[id]?.second)
                    },
                    validated.components,
                    validated.groundNodeId
                )
            }
        }

        return RecognitionResult(
            problemText = if (circuitOnly) "" else aiProblemText.ifBlank { ocrText },
            knownConditions = if (circuitOnly) emptyList() else aiKnown,
            askedQuantities = if (circuitOnly) emptyList() else aiAsked,
            circuit = circuit,
            uncertainties = uncertainties.distinct(),
            parseFailed = circuit == null,
            mode = mode
        )
    }

    private fun unwrapRoot(root: JSONObject): JSONObject {
        if (root.has("components") || root.has("elements")) return root
        for (key in listOf("circuit", "data", "result", "recognition")) {
            val inner = root.optJSONObject(key)
            if (inner != null && (inner.has("components") || inner.has("elements"))) {
                // 外层的问题文字/不确定说明不丢：内层缺失时借用外层。
                for (k in listOf("problemText", "knownConditions", "asked", "uncertainties")) {
                    if (!inner.has(k) && root.has(k)) inner.put(k, root.opt(k))
                }
                return inner
            }
        }
        return root
    }

    /** components 可能是数组，也可能是 {id: {...}} 对象表。 */
    private fun componentItems(obj: JSONObject): List<JSONObject> {
        val raw = obj.opt("components") ?: obj.opt("elements") ?: obj.opt("元件")
        return when (raw) {
            is JSONArray -> buildList {
                for (i in 0 until raw.length()) raw.optJSONObject(i)?.let { add(it) }
            }
            is JSONObject -> buildList {
                val keys = raw.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = raw.optJSONObject(k) ?: continue
                    if (!v.has("id")) v.put("id", k)
                    add(v)
                }
            }
            else -> emptyList()
        }
    }

    /** 类型同义词映射（英文变体 + 中文），认不出返回 null 由调用方记 uncertainty。 */
    internal fun parseComponentType(raw: String): ComponentType? {
        val t = raw.trim().uppercase().replace('-', '_').replace(' ', '_')
        if (t.isEmpty()) return null
        runCatching { ComponentType.valueOf(t) }.getOrNull()?.let { return it }
        return when (t) {
            "POWER", "SOURCE", "BATTERY", "CELL", "POWER_SUPPLY", "DC_SOURCE",
            "电源", "电池", "干电池" -> ComponentType.POWER_SOURCE
            "RESISTANCE", "FIXED_RESISTOR", "电阻", "定值电阻" -> ComponentType.RESISTOR
            "BULB", "LIGHT", "LIGHT_BULB", "灯泡", "小灯泡", "电灯" -> ComponentType.LAMP
            "电键", "开关" -> ComponentType.SWITCH
            "SLIDING_RHEOSTAT", "VARIABLE_RESISTOR", "RHEOSTAT_SLIDER",
            "滑动变阻器", "变阻器" -> ComponentType.RHEOSTAT
            "电流表" -> ComponentType.AMMETER
            "电压表" -> ComponentType.VOLTMETER
            "导线", "连接线" -> ComponentType.WIRE
            "电动机", "马达" -> ComponentType.MOTOR
            "发光二极管", "二极管" -> ComponentType.LED
            "电铃", "铃" -> ComponentType.BELL
            "单刀双掷开关", "单刀双掷", "双掷开关" -> ComponentType.SPDT_SWITCH
            "电池组", "干电池组" -> ComponentType.BATTERY_PACK
            "电阻箱" -> ComponentType.RESISTANCE_BOX
            else -> null
        }
    }

    /** 节点对：nodeA/nodeB、a/b、from/to、start/end、nodes[2]、terminals[2]。 */
    private fun nodePair(o: JSONObject): Pair<String, String> {
        val a = firstString(o, "nodeA", "a", "from", "start", "node1", "terminalA", "一端")
        val b = firstString(o, "nodeB", "b", "to", "end", "node2", "terminalB", "另一端")
        if (a.isNotBlank() && b.isNotBlank()) return a to b
        for (key in listOf("nodes", "terminals", "连接节点")) {
            val arr = o.optJSONArray(key)
            if (arr != null && arr.length() >= 2) {
                val x = arr.optString(0).trim()
                val y = arr.optString(1).trim()
                if (x.isNotBlank() && y.isNotBlank()) return x to y
            }
        }
        return a to b
    }

    private fun firstString(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.opt(k) ?: continue
            val s = when (v) {
                is String -> v.trim()
                is Number, is Boolean -> v.toString()
                else -> ""
            }
            if (s.isNotBlank() && s != "null") return s
        }
        return ""
    }

    /**
     * 数值容错：数字原样；字符串提取首个数字（"10Ω"→10、"6V"→6、"约20欧"→20、
     * "1.5kΩ"→1500、"2MΩ"→2000000）；解析不了用默认值，绝不编造。
     */
    internal fun numberValue(raw: Any?, default: Double): Double {
        val v = when (raw) {
            null, JSONObject.NULL -> return default
            is Number -> raw.toDouble()
            is String -> parseNumberString(raw) ?: return default
            else -> return default
        }
        return if (v.isFinite()) v else default
    }

    private fun parseNumberString(s: String): Double? {
        val trimmed = s.trim()
        if (trimmed.isEmpty()) return null
        val match = Regex("[-+]?\\d+(\\.\\d+)?([eE][-+]?\\d+)?").find(trimmed) ?: return null
        var value = match.value.toDoubleOrNull() ?: return null
        val rest = trimmed.substring(match.range.last + 1).trimStart()
        value *= when {
            rest.startsWith("kΩ") || rest.startsWith("KΩ") || rest.startsWith("千欧") -> 1_000.0
            rest.startsWith("MΩ") || rest.startsWith("兆欧") -> 1_000_000.0
            rest.startsWith("mA") || rest.startsWith("毫安") -> 0.001
            rest.startsWith("mV") || rest.startsWith("毫伏") -> 0.001
            else -> 1.0
        }
        return value
    }

    /** 0~1 比例容错："50%"→0.5、95→0.95、"0.9"→0.9，钳制 0..1。 */
    internal fun ratioValue(raw: Any?, default: Double): Double {
        val isPercent = raw is String && raw.contains('%')
        var v = numberValue(raw, default)
        if (isPercent || v > 1.0) v /= 100.0
        return v.coerceIn(0.0, 1.0)
    }

    /** 滑片位置：字段缺失/null 返回 -1 哨兵（校验器暂按 0.5 并提示），有值走比例容错。 */
    private fun sliderValue(o: JSONObject): Double {
        val raw = o.opt("sliderPosition") ?: o.opt("slider")
        return if (raw == null || raw == JSONObject.NULL) -1.0 else ratioValue(raw, -1.0)
    }

    /** 接线柱说明截断上限（字符）：防模型把整段解释塞进 terminals。 */
    internal const val TERMINALS_MAX_CHARS = 60

    /**
     * 接线柱说明容错：terminals/terminal/接线柱/接线/接线说明 字符串，
     * 或字符串数组（如 ["-","0.6"] 拼成 "-/0.6"）。注意 terminals 数组
     * 旧义是节点对（见 [nodePair]）：元件没有显式 nodeA/nodeB 时数组
     * 按节点对理解、不当说明，避免把节点名写进接线柱说明。
     * 结果折叠空白并截断到 [TERMINALS_MAX_CHARS]。
     */
    internal fun terminalsText(o: JSONObject): String {
        val hasExplicitNodes =
            firstString(o, "nodeA", "a", "from", "start", "node1", "terminalA", "一端")
                .isNotBlank() &&
                firstString(o, "nodeB", "b", "to", "end", "node2", "terminalB", "另一端")
                    .isNotBlank()
        for (key in listOf(
            "terminals", "terminal", "接线柱", "接线", "接线说明", "terminalInfo"
        )) {
            when (val v = o.opt(key)) {
                is String -> cleanTerminals(v).takeIf { it.isNotEmpty() }
                    ?.let { return it }
                is JSONArray -> if (hasExplicitNodes) {
                    val parts = buildList {
                        for (i in 0 until v.length()) {
                            v.optString(i).trim()
                                .takeIf { it.isNotEmpty() && it != "null" }
                                ?.let { add(it) }
                        }
                    }
                    cleanTerminals(parts.joinToString("/"))
                        .takeIf { it.isNotEmpty() }?.let { return it }
                }
                else -> Unit
            }
        }
        return ""
    }

    private fun cleanTerminals(s: String): String =
        s.replace(Regex("\\s+"), " ").trim().take(TERMINALS_MAX_CHARS)

    /**
     * 量程原始值容错：数字原样；字符串 "0.6A"/"3V" 取数值、"600mA" 换算
     * 0.6、"0~0.6A"/"0-3V" 取上限、"-/3" 取斜杠后数值。缺失/无数字/
     * 填 0（旧提示词「未知填 0」）返回 null 表示未识别，不当非法量程报错。
     */
    internal fun meterRangeValue(raw: Any?): Double? {
        val v = when (raw) {
            null, JSONObject.NULL -> return null
            is Number -> raw.toDouble()
            is String -> {
                val s = raw.trim()
                if (s.isEmpty() || s == "null") return null
                val numbers = Regex("""\d+(?:\.\d+)?""").findAll(s)
                    .mapNotNull { it.value.toDoubleOrNull() }.toList()
                if (numbers.isEmpty()) return null
                when {
                    s.contains("mA") || s.contains("毫安") -> numbers.first() / 1000.0
                    s.contains("mV") || s.contains("毫伏") -> numbers.first() / 1000.0
                    // "-/0.6" 取斜杠后；"0~0.6A" 首数为 0 取上限
                    s.contains('/') || numbers.first() == 0.0 -> numbers.last()
                    else -> numbers.first()
                }
            }
            else -> return null
        }
        return if (v.isFinite() && v != 0.0) v else null
    }

    /** 合法量程吸附：电流表只认 0.6/3（A）、电压表只认 3/15（V），容差 0.01；非法返回 null。 */
    internal fun legalMeterRange(type: ComponentType, value: Double): Double? {
        val allowed = when (type) {
            ComponentType.AMMETER -> listOf(0.6, 3.0)
            ComponentType.VOLTMETER -> listOf(3.0, 15.0)
            else -> return null
        }
        return allowed.firstOrNull { kotlin.math.abs(it - value) <= 0.01 }
    }

    /** 非法量程提示文案（与 CircuitValidator 同口径，解析层已清 0 故不重复报）。 */
    internal fun illegalMeterRangeMessage(
        type: ComponentType, label: String, value: Double
    ): String {
        val shown = if (value == value.toLong().toDouble()) {
            value.toLong().toString()
        } else {
            value.toString()
        }
        return if (type == ComponentType.AMMETER) {
            "「$label」量程识别为${shown}A，不是电流表的常用量程（0.6A或3A），" +
                "已暂不填量程，请核对它接的是哪两个接线柱"
        } else {
            "「$label」量程识别为${shown}V，不是电压表的常用量程（3V或15V），" +
                "已暂不填量程，请核对它接的是哪两个接线柱"
        }
    }

    /**
     * 由接线柱说明推导量程（meterRange 缺失时）：「-/0.6」「接-/3」取
     * 斜杠后数值；「接-和3」「量程3V」取对应数值。推不出返回 null，
     * 推导值仍须过 [legalMeterRange] 校验。
     */
    internal fun rangeFromTerminals(terminals: String): Double? {
        if (terminals.isBlank()) return null
        Regex("""/\s*(\d+(?:\.\d+)?)""").find(terminals)
            ?.groupValues?.get(1)?.toDoubleOrNull()?.let { return it }
        Regex("""(?:和|量程)\s*(\d+(?:\.\d+)?)""").find(terminals)
            ?.groupValues?.get(1)?.toDoubleOrNull()?.let { return it }
        return Regex("""(\d+(?:\.\d+)?)\s*(?:A|V|安|伏)""").find(terminals)
            ?.groupValues?.get(1)?.toDoubleOrNull()
    }

    /**
     * 原图归一化坐标容错：position:{x,y} / pos:{x,y} / position:[x,y] /
     * x+y / posX+posY。坐标可为 0..1、0..100（百分数）或 0..1000
     * （视觉定位常见标尺），按量级归一到 0..1 并钳制；缺失/非法返回 null，
     * 布局层再走自动排布兜底，绝不编造位置。
     */
    internal fun imagePosition(o: JSONObject): Pair<Double, Double>? {
        fun coord(raw: Any?): Double? {
            val v = numberValue(raw, Double.NaN)
            if (!v.isFinite()) return null
            val n = when {
                v > 100.0 -> v / 1000.0
                v > 1.5 -> v / 100.0
                else -> v
            }
            return n.coerceIn(0.0, 1.0)
        }
        for (key in listOf("position", "pos", "center", "位置", "坐标")) {
            val v = o.opt(key) ?: continue
            when (v) {
                is JSONObject -> {
                    val x = coord(v.opt("x") ?: v.opt("left"))
                    val y = coord(v.opt("y") ?: v.opt("top"))
                    if (x != null && y != null) return x to y
                }
                is JSONArray -> if (v.length() >= 2) {
                    val x = coord(v.opt(0)); val y = coord(v.opt(1))
                    if (x != null && y != null) return x to y
                }
            }
        }
        val x = coord(o.opt("x") ?: o.opt("posX") ?: o.opt("imageX"))
        val y = coord(o.opt("y") ?: o.opt("posY") ?: o.opt("imageY"))
        return if (x != null && y != null) x to y else null
    }

    /** 原图朝向容错：horizontal/vertical/横向/竖直/角度（接近 90 度为竖直）。 */
    internal fun imageOrientation(o: JSONObject): Boolean? {
        val raw = o.opt("orientation") ?: o.opt("direction") ?: o.opt("朝向")
            ?: o.opt("vertical") ?: return null
        return when (raw) {
            is Boolean -> raw
            is Number -> {
                val deg = ((raw.toDouble() % 180.0) + 180.0) % 180.0
                deg in 45.0..135.0
            }
            is String -> when (raw.trim().lowercase()) {
                "vertical", "v", "竖直", "纵向", "上下", "90" -> true
                "horizontal", "h", "横向", "左右", "0" -> false
                else -> raw.trim().toDoubleOrNull()?.let {
                    val deg = ((it % 180.0) + 180.0) % 180.0
                    deg in 45.0..135.0
                }
            }
            else -> null
        }
    }

    /** nodes 数组里的分叉/汇合节点原图位置：id -> (x,y)。 */
    private fun nodePositions(obj: JSONObject): Map<String, Pair<Double, Double>> {
        val arr = obj.optJSONArray("nodes") ?: obj.optJSONArray("节点") ?: return emptyMap()
        val out = HashMap<String, Pair<Double, Double>>()
        for (i in 0 until arr.length()) {
            val n = arr.optJSONObject(i) ?: continue
            val id = firstString(n, "id", "name", "节点")
            if (id.isBlank()) continue
            imagePosition(n)?.let { out[id] = it }
        }
        return out
    }

    private val BOOLEAN_TRUE = setOf(
        "true", "1", "yes", "closed", "close", "on",
        "闭合", "合上", "接通", "已闭合", "落下", "接触", "刀闸闭合"
    )
    private val BOOLEAN_FALSE = setOf(
        "false", "0", "no", "open", "off",
        "断开", "打开", "断路", "未闭合", "未接通", "抬起", "刀闸抬起", "间隙"
    )

    /** 布尔字段是否给出了可辨认的值（区分「明确断开」与「缺失/乱填」）。 */
    internal fun isBooleanKnown(raw: Any?): Boolean = when (raw) {
        null, JSONObject.NULL -> false
        is Boolean, is Number -> true
        is String -> raw.trim().lowercase() in BOOLEAN_TRUE ||
            raw.trim().lowercase() in BOOLEAN_FALSE
        else -> false
    }

    /** 布尔容错：true/false、"true"/"闭合"/"closed"/1、"断开"/"open"/0。 */
    internal fun booleanValue(raw: Any?, default: Boolean): Boolean = when (raw) {
        null, JSONObject.NULL -> default
        is Boolean -> raw
        is Number -> raw.toDouble() != 0.0
        is String -> when (raw.trim().lowercase()) {
            in BOOLEAN_TRUE -> true
            in BOOLEAN_FALSE -> false
            else -> default
        }
        else -> default
    }

    /** 字符串列表容错：数组（元素可为对象取 text/value）、单字符串按分隔符拆。 */
    private fun stringList(raw: Any?): List<String> = when (raw) {
        null, JSONObject.NULL -> emptyList()
        is JSONArray -> buildList {
            for (i in 0 until raw.length()) {
                when (val item = raw.opt(i)) {
                    is String -> item.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                    is JSONObject -> firstString(item, "text", "value", "content", "name")
                        .takeIf { it.isNotEmpty() }?.let { add(it) }
                    is Number -> add(item.toString())
                    else -> Unit
                }
            }
        }
        is String -> raw.split(Regex("[；;\\n]"))
            .map { it.trim() }.filter { it.isNotEmpty() }
        else -> emptyList()
    }

    // ==================== 图片预处理 ====================

    /**
     * 压缩到最长边 [IMAGE_MAX_SIDE] 的 JPEG base64（mime 恒为 image/jpeg，
     * 与实际编码一致）。透明图先白底合成（否则 JPEG 黑底吞黑线）；
     * 体积超限自动降尺寸/质量重试。失败（含 OOM）返回 null 不闪退。
     * 同步重 CPU 函数：只能在后台线程调用（[parse] 已用 Default 包裹）。
     */
    fun bitmapToBase64Jpeg(
        bitmap: Bitmap,
        maxSide: Int = IMAGE_MAX_SIDE,
        quality: Int = IMAGE_JPEG_QUALITY
    ): String? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        // 逐级降级：1568/q80 -> 1280/q70 -> 1024/q60，直到体积达标。
        val attempts = listOf(
            maxSide to quality,
            minOf(maxSide, 1280) to minOf(quality, 70),
            minOf(maxSide, 1024) to minOf(quality, 60)
        ).distinct()
        var last: String? = null
        for ((side, q) in attempts) {
            val encoded = encodeOnce(bitmap, side, q) ?: return last
            last = encoded
            if (encoded.length <= MAX_BASE64_CHARS) return encoded
        }
        return last
    }

    private fun encodeOnce(bitmap: Bitmap, maxSide: Int, quality: Int): String? {
        var scaled: Bitmap? = null
        var flattened: Bitmap? = null
        return try {
            val scale = minOf(
                1f,
                maxSide.toFloat() / maxOf(bitmap.width, bitmap.height).coerceAtLeast(1)
            )
            val target = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else bitmap
            scaled = target
            // 透明像素直转 JPEG 会变黑：电路图多为白底黑线，先合成到白底。
            val toEncode = if (target.hasAlpha()) {
                val flat = Bitmap.createBitmap(
                    target.width, target.height, Bitmap.Config.ARGB_8888
                )
                Canvas(flat).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(target, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
                }
                flattened = flat
                flat
            } else target
            val out = ByteArrayOutputStream()
            if (!toEncode.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                null
            } else {
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
        } catch (e: Throwable) {
            null
        } finally {
            // 只回收自建副本，原图仍归 UI 显示/OCR 使用，不能回收。
            if (flattened != null && flattened !== bitmap && !flattened.isRecycled) {
                flattened.recycle()
            }
            if (scaled != null && scaled !== bitmap && scaled !== flattened &&
                !scaled.isRecycled
            ) {
                scaled.recycle()
            }
        }
    }
}
