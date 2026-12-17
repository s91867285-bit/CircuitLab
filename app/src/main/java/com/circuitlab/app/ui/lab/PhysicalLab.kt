package com.circuitlab.app.ui.lab

import android.graphics.Paint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.circuit.powerVisual
import com.circuitlab.app.ui.circuit.scene.ComponentOrientation
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.glass.components.liquidClickable
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.perf.FrameRateManager
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 实物模拟实验室（V32）：与符号模式共用同一 EditorState / 物理引擎 /
 * 自动保存 / 历史栈，只换画布呈现与器材入口。元件外观全部 Canvas
 * 原创绘制（电池、刀闸、灯泡、变阻器、电表表盘、电机、电铃），
 * 不使用任何第三方素材。接线柱点选或拖线连接，红导线带下垂弧度；
 * 灯泡亮度、电表指针、电机转速、电铃声波全部由引擎求解结果驱动，
 * 不做预设动画冒充仿真。半成品不警告，真故障由实验室顶栏警示
 * 与顶部提示承担（与符号模式同一套诊断）。
 */

/** 器材库条目：干电池是 1.5V 的电源，导线条目进入连线模式。 */
enum class PhysicalItem(val title: String, val type: ComponentType, val dryCell: Boolean = false) {
    DRY_CELL("干电池", ComponentType.POWER_SOURCE, dryCell = true),
    BATTERY_PACK("电池组", ComponentType.BATTERY_PACK),
    SWITCH("开关", ComponentType.SWITCH),
    SPDT("双掷开关", ComponentType.SPDT_SWITCH),
    LAMP("灯泡", ComponentType.LAMP),
    RHEOSTAT("滑动变阻器", ComponentType.RHEOSTAT),
    RESISTOR("定值电阻", ComponentType.RESISTOR),
    AMMETER("电流表", ComponentType.AMMETER),
    VOLTMETER("电压表", ComponentType.VOLTMETER),
    MOTOR("小电机", ComponentType.MOTOR),
    BELL("电铃", ComponentType.BELL),
    LED("LED", ComponentType.LED),
    WIRE("导线", ComponentType.WIRE)
}

// ---------- 纯几何（可单测）：元件尺寸与接线柱位置，单位 px ----------

/** 实物元件占地（横放宽×高）；竖放时宽高互换。 */
fun physicalBodySize(type: ComponentType, unitPx: Float): Size = when (type) {
    ComponentType.AMMETER, ComponentType.VOLTMETER -> Size(1.55f * unitPx, 1.55f * unitPx)
    ComponentType.RHEOSTAT -> Size(2.5f * unitPx, 1.35f * unitPx)
    ComponentType.BATTERY_PACK -> Size(2.6f * unitPx, 1.15f * unitPx)
    ComponentType.POWER_SOURCE -> Size(2.0f * unitPx, 1.15f * unitPx)
    ComponentType.LAMP, ComponentType.BELL -> Size(1.5f * unitPx, 1.8f * unitPx)
    ComponentType.MOTOR -> Size(1.9f * unitPx, 1.4f * unitPx)
    else -> Size(2.0f * unitPx, 1.25f * unitPx)
}

/**
 * 接线柱相对元件中心的偏移。横放：左端在左、右端在右；
 * 单刀双掷公共端在左、右上/右下两触点。竖放整体旋转 90°。
 */
fun physicalTerminalOffset(
    type: ComponentType,
    index: Int,
    vertical: Boolean,
    body: Size
): Offset {
    val hw = body.width / 2f
    val hh = body.height / 2f
    val horizontal = when {
        type == ComponentType.SPDT_SWITCH && index == 0 -> Offset(-hw, 0f)
        type == ComponentType.SPDT_SWITCH && index == 2 -> Offset(hw, hh * 0.55f)
        type == ComponentType.SPDT_SWITCH -> Offset(hw, -hh * 0.55f)
        type == ComponentType.AMMETER || type == ComponentType.VOLTMETER ->
            Offset(if (index == 0) -hw * 0.55f else hw * 0.55f, hh)
        type == ComponentType.LAMP || type == ComponentType.BELL ->
            Offset(if (index == 0) -hw * 0.6f else hw * 0.6f, hh)
        index == 0 -> Offset(-hw, 0f)
        else -> Offset(hw, 0f)
    }
    if (!vertical) return horizontal
    // 竖放：(x, y) -> (-y, x)，左端转到上端、右端转到下端
    return Offset(-horizontal.y, horizontal.x)
}

/** 电表指针角度（度，0 为竖直向上）：读数/量程 0..1 映射 -50°..50°。 */
fun meterNeedleDegrees(value: Double, range: Double): Float {
    if (!value.isFinite() || !range.isFinite() || range <= 0.0) return -50f
    val ratio = (value / range).coerceIn(-0.08, 1.08)
    return (-50.0 + ratio * 100.0).toFloat()
}

/** 滑动变阻器滑片位置 0..1 由画布点相对元件中心换算（横/竖）。 */
fun rheostatPositionFromPoint(
    point: Offset,
    center: Offset,
    vertical: Boolean,
    body: Size
): Double {
    val span = if (vertical) body.height else body.width
    if (span <= 0f) return 0.5
    val along = if (vertical) point.y - center.y else point.x - center.x
    return (along / span + 0.5f).toDouble().coerceIn(0.0, 1.0)
}

/** 红导线下垂弧线上的采样点（二次贝塞尔），命中检测与绘制共用。 */
fun wireCurvePoint(from: Offset, to: Offset, t: Float): Offset {
    val sag = (hypot(to.x - from.x, to.y - from.y) * 0.16f).coerceIn(10f, 90f)
    val cx = (from.x + to.x) / 2f
    val cy = maxOf(from.y, to.y) + sag
    val u = 1f - t
    return Offset(
        u * u * from.x + 2f * u * t * cx + t * t * to.x,
        u * u * from.y + 2f * u * t * cy + t * t * to.y
    )
}

private fun fmtValue(v: Double): String =
    if (!v.isFinite()) "—"
    else String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }

private fun physicalValueText(c: PlacedComponent): String = when (c.type) {
    ComponentType.POWER_SOURCE -> "${fmtValue(c.voltage)} V"
    ComponentType.BATTERY_PACK -> "${c.batteryCells} 节 · ${fmtValue(c.batteryCells * 1.5)} V"
    ComponentType.RESISTOR, ComponentType.RESISTANCE_BOX -> "${fmtValue(c.resistance)} Ω"
    ComponentType.RHEOSTAT ->
        "${fmtValue(c.maxResistance * c.sliderPosition)} / ${fmtValue(c.maxResistance)} Ω"
    ComponentType.LAMP -> "${fmtValue(c.ratedVoltage)} V · ${fmtValue(c.ratedPower)} W"
    ComponentType.SWITCH -> if (c.closed) "已闭合" else "已断开"
    ComponentType.SPDT_SWITCH -> if (c.spdtPosition == 0) "接右上端" else "接右下端"
    ComponentType.AMMETER -> "量程 ${fmtValue(if (c.meterRange > 0) c.meterRange else 3.0)} A"
    ComponentType.VOLTMETER -> "量程 ${fmtValue(if (c.meterRange > 0) c.meterRange else 15.0)} V"
    ComponentType.LED -> "导通约 ${fmtValue(c.ledForwardVoltage)} V"
    else -> ""
}

// ---------- 画布 ----------

private enum class PhysicalDragMode { NONE, MOVE, WIRE, RHEOSTAT }

@Composable
fun PhysicalLabCanvas(
    editor: EditorState,
    solution: CircuitSolution,
    orientations: Map<String, ComponentOrientation>,
    selectedId: String?,
    selectedWireId: String?,
    pendingTerminal: Pair<String, Int>?,
    showGrid: Boolean,
    showLabels: Boolean,
    showValues: Boolean,
    animationEnabled: Boolean,
    animationRunning: Boolean,
    animationSpeed: Float,
    modifier: Modifier = Modifier,
    onComponentTap: (String) -> Unit,
    onComponentLongPress: (String) -> Unit,
    onToggleSwitch: (String) -> Unit,
    onTerminalTap: (String, Int) -> Unit,
    onTerminalDragConnect: (String, Int, String, Int) -> Unit,
    onComponentDrag: (String, Offset) -> Unit,
    onComponentDragEnd: () -> Unit,
    onRheostatDrag: (String, Double) -> Unit,
    onWireTap: (String) -> Unit,
    onBackgroundTap: (Offset) -> Unit
) {
    val density = LocalDensity.current.density
    // 动画时钟：过帧门（帧率设置继续生效），暂停/关动画时不跑帧循环
    var frameNanos by remember { mutableLongStateOf(0L) }
    val needsAnim = animationEnabled && animationRunning &&
        editor.components.any {
            it.type == ComponentType.MOTOR || it.type == ComponentType.BELL
        }
    LaunchedEffect(needsAnim) {
        if (!needsAnim) return@LaunchedEffect
        while (true) {
            FrameRateManager.withThrottledFrameNanos { frameNanos = it }
        }
    }
    val timeSec = frameNanos / 1_000_000_000.0 * animationSpeed.coerceIn(0.1f, 3f)

    // 拖动手势状态（普通持有者 + 橡皮筋点状态）
    val drag = remember {
        object {
            var mode = PhysicalDragMode.NONE
            var componentId: String? = null
            var fromIndex = 0
            var grabOffset = Offset.Zero
            var lastEndAt = 0L
            var lastEndPos = Offset.Zero
        }
    }
    var rubberPoint by remember { mutableStateOf<Offset?>(null) }
    var rubberFrom by remember { mutableStateOf<Pair<String, Int>?>(null) }

    fun isVertical(c: PlacedComponent): Boolean =
        orientations[c.id] == ComponentOrientation.VERTICAL || c.vertical

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp))
            .background(Tokens.Colors.CanvasBackground)
            .pointerInput(editor, orientations) {
                val unit = 44.dp.toPx()
                fun centerOf(c: PlacedComponent) =
                    Offset(c.x * size.width, c.y * size.height)
                fun bodyOf(c: PlacedComponent): Size {
                    val base = physicalBodySize(c.type, unit)
                    return if (isVertical(c)) Size(base.height, base.width) else base
                }
                fun terminalPos(c: PlacedComponent, index: Int): Offset =
                    centerOf(c) + physicalTerminalOffset(
                        c.type, index,
                        isVertical(c),
                        physicalBodySize(c.type, unit)
                    )
                fun hitTerminal(p: Offset): Pair<String, Int>? {
                    var best: Pair<String, Int>? = null
                    var bestDist = 30.dp.toPx()
                    for (c in editor.components) {
                        for (idx in 0 until c.terminalCount) {
                            val d = (terminalPos(c, idx) - p).getDistance()
                            if (d < bestDist) { bestDist = d; best = c.id to idx }
                        }
                    }
                    return best
                }
                fun hitComponent(p: Offset): PlacedComponent? =
                    editor.components.asReversed().firstOrNull { c ->
                        val center = centerOf(c)
                        val body = bodyOf(c)
                        abs(p.x - center.x) <= body.width / 2f + 6.dp.toPx() &&
                            abs(p.y - center.y) <= body.height / 2f + 6.dp.toPx()
                    }
                fun hitWire(p: Offset): String? {
                    var best: String? = null
                    var bestDist = 16.dp.toPx()
                    for (w in editor.wires) {
                        val from = editor.component(w.fromComponent) ?: continue
                        val to = editor.component(w.toComponent) ?: continue
                        val a = terminalPos(from, w.fromIndex)
                        val b = terminalPos(to, w.toIndex)
                        for (i in 0..16) {
                            val pt = wireCurvePoint(a, b, i / 16f)
                            val d = (pt - p).getDistance()
                            if (d < bestDist) { bestDist = d; best = w.id }
                        }
                    }
                    return best
                }
                detectTapGestures(
                    onLongPress = { p ->
                        hitComponent(p)?.let { onComponentLongPress(it.id) }
                    },
                    onTap = { p ->
                        // 拖动刚结束的松手不算点按（防拖完又打开详情）
                        val now = System.currentTimeMillis()
                        if (now - drag.lastEndAt < 350 &&
                            (p - drag.lastEndPos).getDistance() < 40.dp.toPx()
                        ) return@detectTapGestures
                        val terminal = hitTerminal(p)
                        if (terminal != null) {
                            onTerminalTap(terminal.first, terminal.second)
                            return@detectTapGestures
                        }
                        val comp = hitComponent(p)
                        if (comp != null) {
                            if (comp.type == ComponentType.SWITCH ||
                                comp.type == ComponentType.SPDT_SWITCH
                            ) {
                                onToggleSwitch(comp.id)
                            } else {
                                onComponentTap(comp.id)
                            }
                            return@detectTapGestures
                        }
                        val wireId = hitWire(p)
                        if (wireId != null) {
                            onWireTap(wireId)
                            return@detectTapGestures
                        }
                        onBackgroundTap(
                            Offset(
                                (p.x / size.width).coerceIn(0f, 1f),
                                (p.y / size.height).coerceIn(0f, 1f)
                            )
                        )
                    }
                )
            }
            .pointerInput(editor, orientations) {
                val unit = 44.dp.toPx()
                fun centerOf(c: PlacedComponent) =
                    Offset(c.x * size.width, c.y * size.height)
                fun bodyOf(c: PlacedComponent): Size {
                    val base = physicalBodySize(c.type, unit)
                    return if (isVertical(c)) Size(base.height, base.width) else base
                }
                fun terminalPos(c: PlacedComponent, index: Int): Offset =
                    centerOf(c) + physicalTerminalOffset(
                        c.type, index, isVertical(c),
                        physicalBodySize(c.type, unit)
                    )
                fun hitTerminal(p: Offset): Pair<String, Int>? {
                    var best: Pair<String, Int>? = null
                    var bestDist = 30.dp.toPx()
                    for (c in editor.components) {
                        for (idx in 0 until c.terminalCount) {
                            val d = (terminalPos(c, idx) - p).getDistance()
                            if (d < bestDist) { bestDist = d; best = c.id to idx }
                        }
                    }
                    return best
                }
                detectDragGestures(
                    onDragStart = { p ->
                        val comp = editor.components.asReversed().firstOrNull { c ->
                            val center = centerOf(c)
                            val body = bodyOf(c)
                            abs(p.x - center.x) <= body.width / 2f + 6.dp.toPx() &&
                                abs(p.y - center.y) <= body.height / 2f + 6.dp.toPx()
                        }
                        val terminal = hitTerminal(p)
                        when {
                            // 变阻器滑片区优先：拖滑片改阻值
                            comp != null && comp.type == ComponentType.RHEOSTAT -> {
                                drag.mode = PhysicalDragMode.RHEOSTAT
                                drag.componentId = comp.id
                                onRheostatDrag(
                                    comp.id,
                                    rheostatPositionFromPoint(
                                        p, centerOf(comp), isVertical(comp),
                                        physicalBodySize(comp.type, unit)
                                    )
                                )
                            }
                            terminal != null -> {
                                drag.mode = PhysicalDragMode.WIRE
                                drag.componentId = terminal.first
                                drag.fromIndex = terminal.second
                                rubberFrom = terminal
                                rubberPoint = p
                            }
                            comp != null -> {
                                drag.mode = PhysicalDragMode.MOVE
                                drag.componentId = comp.id
                                drag.grabOffset = p - centerOf(comp)
                            }
                            else -> drag.mode = PhysicalDragMode.NONE
                        }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val p = change.position
                        when (drag.mode) {
                            PhysicalDragMode.MOVE -> {
                                val id = drag.componentId ?: return@detectDragGestures
                                val target = p - drag.grabOffset
                                onComponentDrag(
                                    id,
                                    Offset(
                                        (target.x / size.width).coerceIn(0.02f, 0.98f),
                                        (target.y / size.height).coerceIn(0.02f, 0.98f)
                                    )
                                )
                            }
                            PhysicalDragMode.RHEOSTAT -> {
                                val id = drag.componentId ?: return@detectDragGestures
                                val comp = editor.component(id)
                                    ?: return@detectDragGestures
                                onRheostatDrag(
                                    id,
                                    rheostatPositionFromPoint(
                                        p, centerOf(comp), isVertical(comp),
                                        physicalBodySize(comp.type, unit)
                                    )
                                )
                            }
                            PhysicalDragMode.WIRE -> rubberPoint = p
                            PhysicalDragMode.NONE -> Unit
                        }
                    },
                    onDragEnd = {
                        drag.lastEndAt = System.currentTimeMillis()
                        drag.lastEndPos = rubberPoint ?: drag.lastEndPos
                        when (drag.mode) {
                            PhysicalDragMode.WIRE -> {
                                val from = rubberFrom
                                val target = rubberPoint?.let { hitTerminal(it) }
                                if (from != null && target != null &&
                                    target != from
                                ) {
                                    onTerminalDragConnect(
                                        from.first, from.second,
                                        target.first, target.second
                                    )
                                }
                            }
                            PhysicalDragMode.MOVE, PhysicalDragMode.RHEOSTAT ->
                                onComponentDragEnd()
                            PhysicalDragMode.NONE -> Unit
                        }
                        drag.mode = PhysicalDragMode.NONE
                        drag.componentId = null
                        rubberPoint = null
                        rubberFrom = null
                    },
                    onDragCancel = {
                        drag.mode = PhysicalDragMode.NONE
                        drag.componentId = null
                        rubberPoint = null
                        rubberFrom = null
                        onComponentDragEnd()
                    }
                )
            }
    ) {
        val unit = 44.dp.toPx()
        // 深色网格背景
        if (showGrid) {
            val step = 28.dp.toPx()
            var gx = step
            while (gx < size.width) {
                drawLine(
                    Tokens.Colors.Outline.copy(alpha = 0.35f),
                    Offset(gx, 0f), Offset(gx, size.height), 1f
                )
                gx += step
            }
            var gy = step
            while (gy < size.height) {
                drawLine(
                    Tokens.Colors.Outline.copy(alpha = 0.35f),
                    Offset(0f, gy), Offset(size.width, gy), 1f
                )
                gy += step
            }
        }
        fun centerOf(c: PlacedComponent) = Offset(c.x * size.width, c.y * size.height)
        fun terminalPos(c: PlacedComponent, index: Int): Offset =
            centerOf(c) + physicalTerminalOffset(
                c.type, index, isVertical(c), physicalBodySize(c.type, unit)
            )
        // 红导线（下垂弧线，选中描青蓝）
        for (w in editor.wires) {
            val from = editor.component(w.fromComponent) ?: continue
            val to = editor.component(w.toComponent) ?: continue
            val a = terminalPos(from, w.fromIndex)
            val b = terminalPos(to, w.toIndex)
            val path = Path().apply {
                moveTo(a.x, a.y)
                for (i in 1..24) {
                    val pt = wireCurvePoint(a, b, i / 24f)
                    lineTo(pt.x, pt.y)
                }
            }
            if (w.id == selectedWireId) {
                drawPath(
                    path, Tokens.Colors.Selected,
                    style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            drawPath(
                path, Color(0xFFE5484D),
                style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round)
            )
            drawPath(
                path, Color(0xFFFF8A80).copy(alpha = 0.55f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        // 拖线橡皮筋
        val rf = rubberFrom
        val rp = rubberPoint
        if (rf != null && rp != null) {
            val fromComp = editor.component(rf.first)
            if (fromComp != null) {
                val a = terminalPos(fromComp, rf.second)
                drawLine(
                    Tokens.Colors.Warning, a, rp,
                    strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round
                )
                drawCircle(Tokens.Colors.Warning, 7.dp.toPx(), rp)
            }
        }
        // 元件本体
        for (c in editor.components) {
            val center = centerOf(c)
            val body = physicalBodySize(c.type, unit)
            val vertical = isVertical(c)
            val result = solution.results[c.id]
            val visual = powerVisual(
                c.type, result?.power, result?.current ?: 0.0, c.ratedPower
            )
            if (c.id == selectedId) {
                val selBody = if (vertical) Size(body.height, body.width) else body
                drawRoundRect(
                    Tokens.Colors.Selected,
                    topLeft = center - Offset(selBody.width / 2f + 8.dp.toPx(), selBody.height / 2f + 8.dp.toPx()),
                    size = Size(selBody.width + 16.dp.toPx(), selBody.height + 16.dp.toPx()),
                    cornerRadius = CornerRadius(18.dp.toPx()),
                    style = Stroke(width = 2.5.dp.toPx())
                )
            }
            drawPhysicalComponent(
                component = c,
                center = center,
                body = body,
                vertical = vertical,
                current = result?.current ?: 0.0,
                voltage = result?.voltage ?: 0.0,
                level = visual?.level ?: 0f,
                overRated = visual?.overRated ?: false,
                revPerSec = visual?.revPerSec ?: 0f,
                timeSec = timeSec,
                density = density
            )
            // 接线柱
            for (idx in 0 until c.terminalCount) {
                val pos = terminalPos(c, idx)
                val isPending = pendingTerminal != null &&
                    pendingTerminal.first == c.id && pendingTerminal.second == idx
                val connected = editor.wires.any {
                    (it.fromComponent == c.id && it.fromIndex == idx) ||
                        (it.toComponent == c.id && it.toIndex == idx)
                }
                drawCircle(Color(0xFF2A3550), 10.dp.toPx(), pos)
                drawCircle(
                    when {
                        isPending -> Tokens.Colors.Warning
                        connected -> Color(0xFFE5484D)
                        else -> Color(0xFFC7D2E8)
                    },
                    7.dp.toPx(), pos
                )
                drawCircle(Color(0xFF0B1020), 3.dp.toPx(), pos)
                drawCircle(
                    Color.White.copy(alpha = 0.75f), 1.8.dp.toPx(),
                    pos + Offset(-2.dp.toPx(), -2.dp.toPx())
                )
            }
            // 标签与数值（元件下方，不遮本体）
            val labelBody = if (vertical) Size(body.height, body.width) else body
            val textY = center.y + labelBody.height / 2f + 20.dp.toPx()
            if (showLabels && c.label.isNotBlank()) {
                drawCenteredText(
                    c.label, Offset(center.x, textY),
                    13.dp.toPx(), LabColors.TextPrimary, bold = true
                )
            }
            if (showValues) {
                val valueText = physicalValueText(c)
                if (valueText.isNotBlank()) {
                    drawCenteredText(
                        valueText,
                        Offset(center.x, textY + if (showLabels) 17.dp.toPx() else 0f),
                        11.5.dp.toPx(), LabColors.TextSecondary, bold = false
                    )
                }
            }
        }
        if (editor.components.isEmpty()) {
            drawCenteredText(
                "点底部「工具箱」打开器材库，选器材放进来",
                Offset(size.width / 2f, size.height / 2f),
                15.dp.toPx(), LabColors.TextSecondary, bold = false
            )
            drawCenteredText(
                "点接线柱再点另一个接线柱，就能连红导线",
                Offset(size.width / 2f, size.height / 2f + 26.dp.toPx()),
                13.dp.toPx(), LabColors.TextTertiary, bold = false
            )
        }
    }
}

private fun DrawScope.drawCenteredText(
    text: String,
    center: Offset,
    textSizePx: Float,
    color: Color,
    bold: Boolean
) {
    val paint = Paint().apply {
        isAntiAlias = true
        this.textSize = textSizePx
        this.color = color.toArgb()
        textAlign = Paint.Align.CENTER
        typeface = if (bold) {
            android.graphics.Typeface.DEFAULT_BOLD
        } else {
            android.graphics.Typeface.DEFAULT
        }
    }
    drawContext.canvas.nativeCanvas.drawText(text, center.x, center.y, paint)
}

// ---------- 元件原创绘制 ----------

private val PlateColor = Color(0xFF1A2238)
private val PlateEdge = Color(0xFF33415E)
private val MetalColor = Color(0xFFB8C4DC)
private val CopperColor = Color(0xFFD9903F)

/**
 * 画一个实物元件（横放坐标系内绘制，竖放整体旋转 90°）。
 * [level] 为引擎功率视觉强度 0..1（灯泡亮度/电机转速/电铃强度同源）。
 */
private fun DrawScope.drawPhysicalComponent(
    component: PlacedComponent,
    center: Offset,
    body: Size,
    vertical: Boolean,
    current: Double,
    voltage: Double,
    level: Float,
    overRated: Boolean,
    revPerSec: Float,
    timeSec: Double,
    density: Float
) {
    val dp = density
    rotate(if (vertical) 90f else 0f, center) {
        // 底座板 + 投影
        val plateTopLeft = center - Offset(body.width / 2f, body.height / 2f)
        drawRoundRect(
            Color.Black.copy(alpha = 0.35f),
            topLeft = plateTopLeft + Offset(0f, 5f * dp),
            size = body,
            cornerRadius = CornerRadius(14f * dp)
        )
        drawRoundRect(
            Brush.verticalGradient(
                listOf(Color(0xFF222E4A), PlateColor),
                startY = plateTopLeft.y, endY = plateTopLeft.y + body.height
            ),
            topLeft = plateTopLeft,
            size = body,
            cornerRadius = CornerRadius(14f * dp)
        )
        drawRoundRect(
            PlateEdge, topLeft = plateTopLeft, size = body,
            cornerRadius = CornerRadius(14f * dp),
            style = Stroke(width = 1.5f * dp)
        )
        when (component.type) {
            ComponentType.POWER_SOURCE -> drawBatteryCells(
                center, body, cells = 2, dp = dp,
                label = "${fmtValue(component.voltage)}V"
            )
            ComponentType.BATTERY_PACK -> drawBatteryCells(
                center, body, cells = component.batteryCells.coerceIn(1, 6), dp = dp,
                label = "${fmtValue(component.batteryCells * 1.5)}V"
            )
            ComponentType.SWITCH -> drawKnifeSwitch(
                center, body, closed = component.closed, spdt = false,
                spdtPosition = 0, dp = dp
            )
            ComponentType.SPDT_SWITCH -> drawKnifeSwitch(
                center, body, closed = true, spdt = true,
                spdtPosition = component.spdtPosition, dp = dp
            )
            ComponentType.LAMP -> drawLamp(center, body, level, overRated, dp)
            ComponentType.LED -> drawLed(center, body, level, dp)
            ComponentType.RESISTOR -> drawResistor(center, body, dp)
            ComponentType.RESISTANCE_BOX -> drawResistanceBox(center, body, dp)
            ComponentType.RHEOSTAT -> drawRheostat(
                center, body, component.sliderPosition, dp
            )
            ComponentType.AMMETER -> drawMeter(
                center, body, letter = "A",
                value = abs(current),
                range = if (component.meterRange > 0) component.meterRange else 3.0,
                reading = "${fmtValue(abs(current))} A",
                dp = dp
            )
            ComponentType.VOLTMETER -> drawMeter(
                center, body, letter = "V",
                value = abs(voltage),
                range = if (component.meterRange > 0) component.meterRange else 15.0,
                reading = "${fmtValue(abs(voltage))} V",
                dp = dp
            )
            ComponentType.MOTOR -> drawMotor(center, body, level, revPerSec, timeSec, dp)
            ComponentType.BELL -> drawBell(center, body, level, timeSec, dp)
            ComponentType.WIRE -> {
                drawLine(
                    Color(0xFFE5484D),
                    center - Offset(body.width / 2f, 0f),
                    center + Offset(body.width / 2f, 0f),
                    strokeWidth = 5f * dp, cap = StrokeCap.Round
                )
            }
        }
    }
}

/** 电池组/电源：并排圆柱干电池，正极小帽朝左（左端为正极）。 */
private fun DrawScope.drawBatteryCells(
    center: Offset, body: Size, cells: Int, dp: Float, label: String
) {
    val cellW = body.width * 0.82f / cells.coerceAtLeast(1)
    val cellH = body.height * 0.52f
    val startX = center.x - cellW * cells / 2f
    val topY = center.y - cellH / 2f - 4f * dp
    for (i in 0 until cells) {
        val x = startX + i * cellW
        // 电池筒身：上半铜色、下半深蓝，中间白字区
        drawRoundRect(
            Brush.horizontalGradient(
                listOf(Color(0xFF3E5A8A), Color(0xFF24365C), Color(0xFF3E5A8A)),
                startX = x, endX = x + cellW
            ),
            topLeft = Offset(x + 2f * dp, topY),
            size = Size(cellW - 4f * dp, cellH),
            cornerRadius = CornerRadius(5f * dp)
        )
        drawRect(
            CopperColor,
            topLeft = Offset(x + 2f * dp, topY),
            size = Size(cellW - 4f * dp, cellH * 0.34f)
        )
        // 正极帽（每节左端小凸起）
        drawRoundRect(
            MetalColor,
            topLeft = Offset(x - 1f * dp, center.y - 7f * dp),
            size = Size(4f * dp, 14f * dp),
            cornerRadius = CornerRadius(2f * dp)
        )
    }
    drawCenteredText(
        "+ $label −",
        Offset(center.x, center.y + body.height / 2f - 7f * dp),
        12f * dp, LabColors.TextPrimary, bold = true
    )
}

/** 刀闸开关：闭合琥珀、断开紫，状态一眼分清（既有规则）。 */
private fun DrawScope.drawKnifeSwitch(
    center: Offset, body: Size, closed: Boolean, spdt: Boolean,
    spdtPosition: Int, dp: Float
) {
    val leftPost = center + Offset(-body.width / 2f + 14f * dp, 6f * dp)
    val rightTop = center + Offset(body.width / 2f - 14f * dp, -body.height * 0.28f)
    val rightBottom = center + Offset(body.width / 2f - 14f * dp, body.height * 0.28f)
    val rightPost = if (spdt) {
        if (spdtPosition == 0) rightTop else rightBottom
    } else {
        center + Offset(body.width / 2f - 14f * dp, 6f * dp)
    }
    // 触点柱
    val posts = if (spdt) listOf(leftPost, rightTop, rightBottom)
    else listOf(leftPost, rightPost)
    for (post in posts) {
        drawCircle(Color(0xFF0B1020), 8f * dp, post + Offset(0f, 3f * dp))
        drawCircle(MetalColor, 7f * dp, post)
        drawCircle(Color(0xFF5A6B8C), 3.5f * dp, post)
    }
    val bladeColor = when {
        spdt -> Tokens.Colors.SwitchClosed
        closed -> Tokens.Colors.SwitchClosed
        else -> Tokens.Colors.SwitchOpen
    }
    val bladeEnd = when {
        spdt -> rightPost
        closed -> rightPost
        else -> rightPost + Offset(-6f * dp, -body.height * 0.52f)
    }
    // 闸刀：粗铜条 + 绝缘手柄
    drawLine(
        bladeColor, leftPost, bladeEnd,
        strokeWidth = 7f * dp, cap = StrokeCap.Round
    )
    drawLine(
        Color.White.copy(alpha = 0.45f), leftPost, bladeEnd,
        strokeWidth = 2f * dp, cap = StrokeCap.Round
    )
    val handleDir = (bladeEnd - leftPost).let {
        val len = it.getDistance().coerceAtLeast(1f)
        Offset(it.x / len, it.y / len)
    }
    val handleCenter = bladeEnd + handleDir * 9f * dp
    drawCircle(Color(0xFF10182E), 9f * dp, handleCenter)
    drawCircle(bladeColor, 9f * dp, handleCenter, style = Stroke(width = 2.5f * dp))
    drawCenteredText(
        when {
            spdt -> if (spdtPosition == 0) "接右上端" else "接右下端"
            closed -> "已闭合"
            else -> "已断开"
        },
        Offset(center.x, center.y + body.height / 2f - 7f * dp),
        12f * dp, bladeColor, bold = true
    )
}

/** 灯泡：玻璃泡 + 灯丝，亮度随实际功率，超额定变红。 */
private fun DrawScope.drawLamp(
    center: Offset, body: Size, level: Float, overRated: Boolean, dp: Float
) {
    val bulbCenter = center + Offset(0f, -body.height * 0.14f)
    val radius = body.width * 0.30f
    if (level > 0.02f) {
        val glowColor = if (overRated) Color(0xFFFF5A5A) else Tokens.Colors.LampWarm
        drawCircle(
            Brush.radialGradient(
                listOf(
                    glowColor.copy(alpha = 0.75f * level),
                    glowColor.copy(alpha = 0f)
                ),
                center = bulbCenter, radius = radius * (1.6f + level)
            ),
            radius = radius * (1.6f + level), center = bulbCenter
        )
    }
    drawCircle(
        Brush.radialGradient(
            listOf(
                Color(0xFFFFF6DC).copy(alpha = 0.25f + 0.65f * level),
                Color(0xFF8FA3C4).copy(alpha = 0.35f)
            ),
            center = bulbCenter - Offset(radius * 0.3f, radius * 0.3f),
            radius = radius * 1.4f
        ),
        radius = radius, center = bulbCenter
    )
    drawCircle(
        Color(0xFFD7E2F5).copy(alpha = 0.8f), radius, bulbCenter,
        style = Stroke(width = 2f * dp)
    )
    // 灯丝
    val filament = if (level > 0.02f) {
        if (overRated) Color(0xFFFF6B6B) else Color(0xFFFFD34D)
    } else Color(0xFF7B86A0)
    val baseY = bulbCenter.y + radius * 0.72f
    val path = Path().apply {
        moveTo(bulbCenter.x - radius * 0.35f, baseY)
        lineTo(bulbCenter.x - radius * 0.35f, bulbCenter.y + radius * 0.1f)
        lineTo(bulbCenter.x - radius * 0.12f, bulbCenter.y - radius * 0.22f)
        lineTo(bulbCenter.x + radius * 0.12f, bulbCenter.y + radius * 0.1f)
        lineTo(bulbCenter.x + radius * 0.35f, bulbCenter.y - radius * 0.22f)
        lineTo(bulbCenter.x + radius * 0.35f, baseY)
    }
    drawPath(path, filament, style = Stroke(width = 2.6f * dp, cap = StrokeCap.Round))
    // 螺口灯座
    val socketTop = bulbCenter.y + radius * 0.78f
    drawRoundRect(
        Brush.horizontalGradient(
            listOf(Color(0xFF5A6B8C), MetalColor, Color(0xFF5A6B8C)),
            startX = center.x - radius * 0.55f, endX = center.x + radius * 0.55f
        ),
        topLeft = Offset(center.x - radius * 0.55f, socketTop),
        size = Size(radius * 1.1f, body.height * 0.20f),
        cornerRadius = CornerRadius(4f * dp)
    )
    for (i in 1..2) {
        val y = socketTop + body.height * 0.20f * i / 3f
        drawLine(
            Color(0xFF33415E),
            Offset(center.x - radius * 0.55f, y),
            Offset(center.x + radius * 0.55f, y),
            strokeWidth = 1.6f * dp
        )
    }
}

/** LED：圆顶发光二极管，长脚为正（左端）。 */
private fun DrawScope.drawLed(
    center: Offset, body: Size, level: Float, dp: Float
) {
    val domeCenter = center + Offset(0f, -body.height * 0.10f)
    val radius = body.width * 0.20f
    if (level > 0.02f) {
        drawCircle(
            Brush.radialGradient(
                listOf(
                    Color(0xFFFF5A5A).copy(alpha = 0.7f * level),
                    Color(0xFFFF5A5A).copy(alpha = 0f)
                ),
                center = domeCenter, radius = radius * (1.8f + level)
            ),
            radius = radius * (1.8f + level), center = domeCenter
        )
    }
    drawArc(
        Brush.verticalGradient(
            listOf(
                Color(0xFFFF8A80).copy(alpha = 0.45f + 0.5f * level),
                Color(0xFFB71C1C).copy(alpha = 0.85f)
            ),
            startY = domeCenter.y - radius, endY = domeCenter.y + radius
        ),
        startAngle = 180f, sweepAngle = 180f, useCenter = true,
        topLeft = domeCenter - Offset(radius, radius),
        size = Size(radius * 2f, radius * 2f)
    )
    drawRect(
        Color(0xFFB71C1C),
        topLeft = Offset(domeCenter.x - radius, domeCenter.y),
        size = Size(radius * 2f, body.height * 0.16f)
    )
    // 引脚：左长右短
    val legTop = domeCenter.y + body.height * 0.16f
    drawLine(
        MetalColor,
        Offset(domeCenter.x - radius * 0.45f, legTop),
        Offset(domeCenter.x - radius * 0.45f, legTop + body.height * 0.30f),
        strokeWidth = 3f * dp, cap = StrokeCap.Round
    )
    drawLine(
        MetalColor,
        Offset(domeCenter.x + radius * 0.45f, legTop),
        Offset(domeCenter.x + radius * 0.45f, legTop + body.height * 0.20f),
        strokeWidth = 3f * dp, cap = StrokeCap.Round
    )
    drawCenteredText(
        "+ 长脚", Offset(center.x, center.y + body.height / 2f - 7f * dp),
        11f * dp, LabColors.TextSecondary, bold = false
    )
}

/** 定值电阻：色环电阻体 + 引线。 */
private fun DrawScope.drawResistor(center: Offset, body: Size, dp: Float) {
    drawLine(
        MetalColor,
        center - Offset(body.width / 2f, 0f),
        center + Offset(body.width / 2f, 0f),
        strokeWidth = 3f * dp, cap = StrokeCap.Round
    )
    val resW = body.width * 0.52f
    val resH = body.height * 0.42f
    drawRoundRect(
        Brush.verticalGradient(
            listOf(Color(0xFFE8C98F), Color(0xFFC9A35E), Color(0xFFE8C98F)),
            startY = center.y - resH / 2f, endY = center.y + resH / 2f
        ),
        topLeft = center - Offset(resW / 2f, resH / 2f),
        size = Size(resW, resH),
        cornerRadius = CornerRadius(resH / 2f)
    )
    val bands = listOf(
        Color(0xFF8D5A2B), Color(0xFF20242E),
        Color(0xFFE5484D), Color(0xFFC9A227)
    )
    bands.forEachIndexed { i, color ->
        val x = center.x - resW * 0.30f + i * resW * 0.17f
        drawRect(
            color,
            topLeft = Offset(x, center.y - resH / 2f + 2f * dp),
            size = Size(5f * dp, resH - 4f * dp)
        )
    }
}

/** 电阻箱：箱体 + 三个旋钮档位。 */
private fun DrawScope.drawResistanceBox(center: Offset, body: Size, dp: Float) {
    val boxW = body.width * 0.78f
    val boxH = body.height * 0.62f
    drawRoundRect(
        Brush.verticalGradient(
            listOf(Color(0xFF2C3A5C), Color(0xFF1A2238)),
            startY = center.y - boxH / 2f, endY = center.y + boxH / 2f
        ),
        topLeft = center - Offset(boxW / 2f, boxH / 2f),
        size = Size(boxW, boxH),
        cornerRadius = CornerRadius(10f * dp)
    )
    for (i in -1..1) {
        val knob = center + Offset(i * boxW * 0.28f, -2f * dp)
        drawCircle(Color(0xFF0B1020), 13f * dp, knob)
        drawCircle(MetalColor, 13f * dp, knob, style = Stroke(width = 2f * dp))
        drawLine(
            Tokens.Colors.Primary, knob,
            knob + Offset(0f, -10f * dp),
            strokeWidth = 3f * dp, cap = StrokeCap.Round
        )
    }
    drawCenteredText(
        "电阻箱", Offset(center.x, center.y + boxH / 2f - 6f * dp),
        11f * dp, LabColors.TextSecondary, bold = false
    )
}

/** 滑动变阻器：瓷筒线圈 + 上方金属杆 + 可拖滑片。 */
private fun DrawScope.drawRheostat(
    center: Offset, body: Size, sliderPosition: Double, dp: Float
) {
    val coilW = body.width * 0.80f
    val coilH = body.height * 0.40f
    val coilCenter = center + Offset(0f, body.height * 0.14f)
    // 瓷筒
    drawRoundRect(
        Brush.verticalGradient(
            listOf(Color(0xFFE8E2D4), Color(0xFFB9AF97), Color(0xFFE8E2D4)),
            startY = coilCenter.y - coilH / 2f, endY = coilCenter.y + coilH / 2f
        ),
        topLeft = coilCenter - Offset(coilW / 2f, coilH / 2f),
        size = Size(coilW, coilH),
        cornerRadius = CornerRadius(coilH / 2f)
    )
    // 线圈匝线
    val turns = 14
    for (i in 0..turns) {
        val x = coilCenter.x - coilW / 2f + coilW * i / turns
        drawLine(
            Color(0xFF8A6D3B).copy(alpha = 0.75f),
            Offset(x, coilCenter.y - coilH / 2f + 3f * dp),
            Offset(x - 4f * dp, coilCenter.y + coilH / 2f - 3f * dp),
            strokeWidth = 2f * dp
        )
    }
    // 上方金属杆与支架
    val rodY = center.y - body.height * 0.30f
    drawLine(
        MetalColor,
        Offset(center.x - coilW / 2f, rodY),
        Offset(center.x + coilW / 2f, rodY),
        strokeWidth = 5f * dp, cap = StrokeCap.Round
    )
    for (side in listOf(-1f, 1f)) {
        drawLine(
            Color(0xFF5A6B8C),
            Offset(center.x + side * coilW / 2f, rodY),
            Offset(center.x + side * coilW / 2f, coilCenter.y),
            strokeWidth = 4f * dp, cap = StrokeCap.Round
        )
    }
    // 滑片
    val pos = sliderPosition.coerceIn(0.0, 1.0).toFloat()
    val sliderX = center.x - coilW / 2f + coilW * pos
    drawRoundRect(
        Tokens.Colors.Primary,
        topLeft = Offset(sliderX - 10f * dp, rodY - 13f * dp),
        size = Size(20f * dp, 26f * dp),
        cornerRadius = CornerRadius(6f * dp)
    )
    drawLine(
        Tokens.Colors.Primary,
        Offset(sliderX, rodY + 13f * dp),
        Offset(sliderX, coilCenter.y - coilH / 2f),
        strokeWidth = 4f * dp, cap = StrokeCap.Round
    )
    drawCenteredText(
        "拖滑片调阻值",
        Offset(center.x, center.y + body.height / 2f - 6f * dp),
        11f * dp, LabColors.TextSecondary, bold = false
    )
}

/** 电流表/电压表：表壳 + 白表盘 + 刻度 + 指针 + 数字读数。 */
private fun DrawScope.drawMeter(
    center: Offset, body: Size, letter: String,
    value: Double, range: Double, reading: String, dp: Float
) {
    val caseSize = Size(body.width * 0.86f, body.height * 0.86f)
    drawRoundRect(
        Brush.verticalGradient(
            listOf(Color(0xFF2C3A5C), Color(0xFF141C30)),
            startY = center.y - caseSize.height / 2f,
            endY = center.y + caseSize.height / 2f
        ),
        topLeft = center - Offset(caseSize.width / 2f, caseSize.height / 2f),
        size = caseSize,
        cornerRadius = CornerRadius(16f * dp)
    )
    val dialCenter = center + Offset(0f, -caseSize.height * 0.06f)
    val dialRadius = caseSize.width * 0.36f
    drawCircle(Color(0xFFF4F1E6), dialRadius, dialCenter)
    drawCircle(
        Color(0xFF33415E), dialRadius, dialCenter,
        style = Stroke(width = 2f * dp)
    )
    // 刻度：-50°..50° 共 11 格
    for (i in 0..10) {
        val deg = -50f + i * 10f
        val rad = (deg - 90f) * PI.toFloat() / 180f
        val inner = if (i % 5 == 0) dialRadius * 0.72f else dialRadius * 0.82f
        drawLine(
            Color(0xFF20242E),
            dialCenter + Offset(cos(rad) * inner, sin(rad) * inner),
            dialCenter + Offset(cos(rad) * dialRadius * 0.94f, sin(rad) * dialRadius * 0.94f),
            strokeWidth = if (i % 5 == 0) 2.4f * dp else 1.4f * dp,
            cap = StrokeCap.Round
        )
    }
    // 指针
    val needleDeg = meterNeedleDegrees(value, range)
    val needleRad = (needleDeg - 90f) * PI.toFloat() / 180f
    val needleEnd = dialCenter + Offset(
        cos(needleRad) * dialRadius * 0.88f,
        sin(needleRad) * dialRadius * 0.88f
    )
    drawLine(
        Color(0xFFE5484D), dialCenter, needleEnd,
        strokeWidth = 3.2f * dp, cap = StrokeCap.Round
    )
    drawCircle(Color(0xFF20242E), 5f * dp, dialCenter)
    drawCenteredText(
        letter, dialCenter + Offset(0f, dialRadius * 0.62f),
        17f * dp, Color(0xFF20242E), bold = true
    )
    drawCenteredText(
        reading, Offset(center.x, center.y + caseSize.height / 2f - 8f * dp),
        13f * dp, Tokens.Colors.Primary, bold = true
    )
}

/** 小电机：机身 + 转轴风扇，转速随功率。 */
private fun DrawScope.drawMotor(
    center: Offset, body: Size, level: Float,
    revPerSec: Float, timeSec: Double, dp: Float
) {
    val motorW = body.width * 0.52f
    val motorH = body.height * 0.58f
    val motorCenter = center + Offset(-body.width * 0.14f, 0f)
    drawRoundRect(
        Brush.verticalGradient(
            listOf(Color(0xFF4A6FA5), Color(0xFF24365C), Color(0xFF4A6FA5)),
            startY = motorCenter.y - motorH / 2f,
            endY = motorCenter.y + motorH / 2f
        ),
        topLeft = motorCenter - Offset(motorW / 2f, motorH / 2f),
        size = Size(motorW, motorH),
        cornerRadius = CornerRadius(12f * dp)
    )
    // 散热槽
    for (i in -2..2) {
        val x = motorCenter.x + i * motorW * 0.16f
        drawLine(
            Color(0xFF141C30).copy(alpha = 0.6f),
            Offset(x, motorCenter.y - motorH * 0.36f),
            Offset(x, motorCenter.y + motorH * 0.36f),
            strokeWidth = 3f * dp, cap = StrokeCap.Round
        )
    }
    drawCenteredText(
        "M", motorCenter + Offset(0f, 6f * dp),
        17f * dp, Color.White, bold = true
    )
    // 转轴 + 风扇叶
    val fanCenter = center + Offset(body.width * 0.30f, 0f)
    drawLine(
        MetalColor,
        Offset(motorCenter.x + motorW / 2f, center.y), fanCenter,
        strokeWidth = 5f * dp, cap = StrokeCap.Round
    )
    val angle = (timeSec * revPerSec * 360.0).toFloat()
    val bladeLen = body.height * 0.34f
    for (i in 0 until 3) {
        val rad = (angle + i * 120f) * PI.toFloat() / 180f
        val tip = fanCenter + Offset(cos(rad) * bladeLen, sin(rad) * bladeLen)
        drawLine(
            Tokens.Colors.Primary.copy(alpha = 0.45f + 0.55f * level),
            fanCenter, tip,
            strokeWidth = 9f * dp, cap = StrokeCap.Round
        )
    }
    drawCircle(Color(0xFF0B1020), 8f * dp, fanCenter)
    drawCircle(MetalColor, 8f * dp, fanCenter, style = Stroke(width = 2f * dp))
}

/** 电铃：铃罩 + 铃锤，通电时声波扩散。 */
private fun DrawScope.drawBell(
    center: Offset, body: Size, level: Float, timeSec: Double, dp: Float
) {
    val domeCenter = center + Offset(0f, -body.height * 0.08f)
    val radius = body.width * 0.30f
    if (level > 0.05f) {
        for (i in 0 until 3) {
            val phase = ((timeSec * 1.6 + i / 3.0) % 1.0).toFloat()
            drawArc(
                Tokens.Colors.Secondary.copy(alpha = (1f - phase) * 0.8f * level),
                startAngle = -55f, sweepAngle = 110f, useCenter = false,
                topLeft = domeCenter - Offset(
                    radius * (1.25f + phase * 0.9f),
                    radius * (1.25f + phase * 0.9f)
                ),
                size = Size(
                    radius * 2f * (1.25f + phase * 0.9f),
                    radius * 2f * (1.25f + phase * 0.9f)
                ),
                style = Stroke(width = 3f * dp, cap = StrokeCap.Round)
            )
        }
    }
    drawArc(
        Brush.verticalGradient(
            listOf(Color(0xFFF5C86B), Color(0xFFB97F26)),
            startY = domeCenter.y - radius, endY = domeCenter.y + radius
        ),
        startAngle = 180f, sweepAngle = 180f, useCenter = true,
        topLeft = domeCenter - Offset(radius, radius),
        size = Size(radius * 2f, radius * 2f)
    )
    drawRoundRect(
        CopperColor,
        topLeft = Offset(domeCenter.x - radius * 1.08f, domeCenter.y - 2f * dp),
        size = Size(radius * 2.16f, 8f * dp),
        cornerRadius = CornerRadius(4f * dp)
    )
    drawCircle(Color(0xFF5A6B8C), 6f * dp, domeCenter - Offset(0f, radius + 2f * dp))
    // 铃锤与底座
    val hammerSwing = if (level > 0.05f) {
        sin(timeSec * 2.0 * PI * 6.0).toFloat() * 10f * dp * level
    } else 0f
    drawLine(
        MetalColor,
        Offset(center.x, domeCenter.y + 8f * dp),
        Offset(center.x + hammerSwing, domeCenter.y + body.height * 0.30f),
        strokeWidth = 3.5f * dp, cap = StrokeCap.Round
    )
    drawCircle(
        Color(0xFF20242E), 7f * dp,
        Offset(center.x + hammerSwing, domeCenter.y + body.height * 0.32f)
    )
    drawRoundRect(
        Color(0xFF33415E),
        topLeft = Offset(
            center.x - body.width * 0.34f,
            center.y + body.height / 2f - 14f * dp
        ),
        size = Size(body.width * 0.68f, 9f * dp),
        cornerRadius = CornerRadius(4f * dp)
    )
}

// ---------- 器材库抽屉 ----------

/**
 * 器材库底部抽屉：一点展开，网格列器材（迷你实物图标 + 名称）。
 * 点选进入放置（再点画布落点）；按住拖出抽屉松手直接落到画布位置。
 */
@Composable
fun PhysicalDrawer(
    visible: Boolean,
    onPick: (PhysicalItem) -> Unit,
    onDragOut: (PhysicalItem, Offset) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(initialOffsetY = { it }),
        exit = slideOutVertically(targetOffsetY = { it }),
        modifier = modifier
    ) {
        Column(
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp)
                .padding(bottom = 96.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Tokens.Colors.SheetSurfaceTop.copy(alpha = 0.98f))
                .border(1.dp, Tokens.Colors.Outline, RoundedCornerShape(28.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "器材库",
                    color = LabColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "点选后点画布放置 · 也可拖到画布",
                    color = LabColors.TextSecondary,
                    fontSize = 12.sp
                )
                Box(
                    Modifier.padding(start = 10.dp).size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Tokens.Colors.SurfaceVariant)
                        .liquidClickable(GlassRole.CHIP) { onClose() }
                        .semantics {
                            contentDescription = "关闭器材库"
                            role = Role.Button
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", color = LabColors.TextPrimary, fontSize = 16.sp)
                }
            }
            Column(
                Modifier.fillMaxWidth().height(300.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PhysicalItem.entries.chunked(4).forEach { rowItems ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { item ->
                            PhysicalDrawerItem(
                                item = item,
                                onPick = { onPick(item) },
                                onDragOut = { rootPos -> onDragOut(item, rootPos) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(4 - rowItems.size) {
                            Box(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhysicalDrawerItem(
    item: PhysicalItem,
    onPick: () -> Unit,
    onDragOut: (Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current.density
    var rootPos by remember { mutableStateOf(Offset.Zero) }
    var dragAccum by remember { mutableStateOf(Offset.Zero) }
    var lastDragEndAt by remember { mutableLongStateOf(0L) }
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Tokens.Colors.Surface)
            .border(1.dp, Tokens.Colors.Outline, RoundedCornerShape(18.dp))
            .onGloballyPositioned { rootPos = it.positionInRoot() }
            .liquidClickable(GlassRole.CHIP) {
                if (System.currentTimeMillis() - lastDragEndAt > 400) onPick()
            }
            .pointerInput(item) {
                detectDragGestures(
                    onDragStart = { dragAccum = Offset.Zero },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragAccum += dragAmount
                    },
                    onDragEnd = {
                        // 拖出一段距离才算拖放，轻微抖动仍走点选
                        if (dragAccum.getDistance() > 36.dp.toPx()) {
                            lastDragEndAt = System.currentTimeMillis()
                            onDragOut(
                                rootPos + Offset(size.width / 2f, size.height / 2f) +
                                    dragAccum
                            )
                        }
                        dragAccum = Offset.Zero
                    },
                    onDragCancel = { dragAccum = Offset.Zero }
                )
            }
            .semantics {
                contentDescription = "器材 ${item.title}"
                role = Role.Button
            }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(Modifier.size(width = 64.dp, height = 48.dp)) {
            val unit = 26.dp.toPx()
            val body = physicalBodySize(item.type, unit)
            val preview = PlacedComponent.create(
                id = "preview", type = item.type, x = 0.5f, y = 0.5f,
                label = item.title
            ).let {
                when {
                    item.dryCell -> it.copy(voltage = 1.5)
                    item.type == ComponentType.LAMP ->
                        it.copy(resistance = 12.0)
                    else -> it
                }
            }
            drawPhysicalComponent(
                component = preview,
                center = Offset(size.width / 2f, size.height / 2f),
                body = body,
                vertical = false,
                current = 0.0,
                voltage = 0.0,
                level = if (item.type == ComponentType.LAMP) 0.55f else 0f,
                overRated = false,
                revPerSec = 0f,
                timeSec = 0.0,
                density = density
            )
        }
        Text(
            item.title,
            color = LabColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
