package com.circuitlab.app.ui.circuit

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.theme.LabColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 自动布局：元件沿椭圆排布（电源在左），返回归一化坐标 0..1。
 * 编辑器已有坐标时通过 [CircuitCanvas] 的 positions 参数传入，不用此函数。
 */
fun autoLayoutPositions(circuit: Circuit): Map<String, Offset> {
    val ordered = circuit.components.sortedBy {
        if (it.type == ComponentType.POWER_SOURCE) 0 else 1
    }
    val n = ordered.size
    if (n == 0) return emptyMap()
    if (n == 1) return mapOf(ordered[0].id to Offset(0.5f, 0.5f))
    return ordered.mapIndexed { i, c ->
        val angle = PI + i * 2.0 * PI / n
        c.id to Offset(
            (0.5 + 0.34 * cos(angle)).toFloat(),
            (0.5 + 0.32 * sin(angle)).toFloat()
        )
    }.toMap()
}

/**
 * 电路画布：绘制任意 [Circuit] 的标准化电路图 + 实时模拟标注。
 *
 * @param circuit 电路模型（节点连接关系决定导线走向：同节点端子自动连线）
 * @param solution 引擎求解结果；非空时标注支路电流/电压、画电流方向箭头、灯泡光晕
 * @param positions 元件归一化坐标 0..1（id → Offset）；缺省/缺失的元件自动布局
 * @param highlightedIds 高亮元件集合（如识别不确定、讲解当前步涉及的元件）
 * @param selectedId 当前选中元件（编辑器用）
 * @param animationPhase 电流箭头动画相位 0..1；null 时内部自动循环动画
 * @param showValues 是否标注 U/I 数值
 * @param interactive 是否启用缩放/平移/点选手势
 * @param pendingTerminal 正在连线的起始端子（元件id to 是否A端），画醒目圆环
 * @param onComponentClick 点选元件回调（点空白不触发，见 [onBackgroundClick]）
 * @param onTerminalClick 点选端子回调（元件id, 是否A端），编辑器连线用；优先于元件点选
 * @param onComponentDrag 拖动元件回调（元件id, 新归一化坐标）；非空时拖元件移动元件、拖空白平移画布
 * @param onBackgroundClick 点空白回调
 */
@Composable
fun CircuitCanvas(
    circuit: Circuit,
    modifier: Modifier = Modifier,
    solution: CircuitSolution? = null,
    positions: Map<String, Offset> = emptyMap(),
    highlightedIds: Set<String> = emptySet(),
    selectedId: String? = null,
    animationPhase: Float? = null,
    showValues: Boolean = true,
    interactive: Boolean = true,
    pendingTerminal: Pair<String, Boolean>? = null,
    onComponentClick: ((String) -> Unit)? = null,
    onTerminalClick: ((String, Boolean) -> Unit)? = null,
    onComponentDrag: ((String, Offset) -> Unit)? = null,
    onBackgroundClick: (() -> Unit)? = null
) {
    val autoPositions = remember(circuit.components.map { it.id }) { autoLayoutPositions(circuit) }
    val effectivePositions = remember(positions, autoPositions) { autoPositions + positions }

    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }

    val transition = rememberInfiniteTransition(label = "currentFlow")
    val internalPhase by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "phase"
    )
    val phase = (animationPhase ?: internalPhase).mod(1f)

    val textMeasurer = rememberTextMeasurer()

    // 手势协程里读最新值，避免 positions 变化重启 pointerInput 打断拖动
    val latestCircuit by rememberUpdatedState(circuit)
    val latestPositions by rememberUpdatedState(effectivePositions)
    val latestOnComponentClick by rememberUpdatedState(onComponentClick)
    val latestOnTerminalClick by rememberUpdatedState(onTerminalClick)
    val latestOnComponentDrag by rememberUpdatedState(onComponentDrag)
    val latestOnBackgroundClick by rememberUpdatedState(onBackgroundClick)

    val shape = RoundedCornerShape(20.dp)
    var canvasModifier = modifier
        .fillMaxWidth()
        .height(340.dp)
        .clip(shape)
        .background(Color(0xFF0D1526))
        .border(
            1.dp,
            if (solution?.fault == CircuitFault.SHORT_CIRCUIT) LabColors.Danger
            else Color.White.copy(alpha = 0.10f),
            shape
        )

    if (interactive) {
        canvasModifier = canvasModifier.pointerInput(Unit) {
            val halfPx = 34.dp.toPx()
            val terminalHitPx = 24.dp.toPx()

            fun screenCenter(pos: Offset): Offset {
                val base = Offset(pos.x * size.width, pos.y * size.height)
                val center = Offset(size.width / 2f, size.height / 2f)
                return center + (base - center) * scale + pan
            }
            fun hitTerminal(point: Offset): Pair<String, Boolean>? {
                if (latestOnTerminalClick == null) return null
                for (c in latestCircuit.components) {
                    val pos = latestPositions[c.id] ?: continue
                    val center = screenCenter(pos)
                    val a = center + Offset(-halfPx * scale, 0f)
                    val b = center + Offset(halfPx * scale, 0f)
                    if ((point - a).getDistance() <= terminalHitPx) return c.id to true
                    if ((point - b).getDistance() <= terminalHitPx) return c.id to false
                }
                return null
            }
            fun hitComponent(point: Offset): String? {
                // 后画的在上层，逆序命中
                for (c in latestCircuit.components.asReversed()) {
                    val pos = latestPositions[c.id] ?: continue
                    val center = screenCenter(pos)
                    if (abs(point.x - center.x) <= 46.dp.toPx() * scale &&
                        abs(point.y - center.y) <= 32.dp.toPx() * scale
                    ) return c.id
                }
                return null
            }

            awaitPointerEventScope {
                var downPos: Offset? = null
                var lastPos = Offset.Zero
                var hitId: String? = null
                var hitTerm: Pair<String, Boolean>? = null
                var moved = false
                var prevCentroid: Offset? = null
                var prevDistance = 0f
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    when {
                        pressed.size >= 2 -> {
                            // 双指缩放 + 平移
                            val centroid = Offset(
                                pressed.sumOf { it.position.x.toDouble() }.toFloat() / pressed.size,
                                pressed.sumOf { it.position.y.toDouble() }.toFloat() / pressed.size
                            )
                            val distance = (pressed[0].position - pressed[1].position).getDistance()
                            if (prevCentroid != null && prevDistance > 0f) {
                                scale = (scale * distance / prevDistance).coerceIn(0.5f, 3f)
                                pan += centroid - prevCentroid!!
                            }
                            prevCentroid = centroid
                            prevDistance = distance
                            downPos = null; hitId = null; hitTerm = null; moved = true
                            pressed.forEach { it.consume() }
                        }
                        pressed.size == 1 -> {
                            prevCentroid = null; prevDistance = 0f
                            val change = pressed[0]
                            if (downPos == null) {
                                downPos = change.position
                                lastPos = change.position
                                moved = false
                                hitTerm = hitTerminal(change.position)
                                hitId = hitComponent(change.position)
                            } else {
                                val delta = change.position - lastPos
                                lastPos = change.position
                                if ((change.position - downPos!!).getDistance() >
                                    viewConfiguration.touchSlop
                                ) moved = true
                                if (moved) {
                                    val drag = latestOnComponentDrag
                                    if (hitId != null && hitTerm == null && drag != null) {
                                        val cur = latestPositions[hitId] ?: Offset(0.5f, 0.5f)
                                        drag(
                                            hitId!!,
                                            Offset(
                                                (cur.x + delta.x / (scale * size.width))
                                                    .coerceIn(0.03f, 0.97f),
                                                (cur.y + delta.y / (scale * size.height))
                                                    .coerceIn(0.04f, 0.96f)
                                            )
                                        )
                                    } else {
                                        pan += delta
                                    }
                                }
                            }
                            change.consume()
                        }
                        else -> {
                            prevCentroid = null; prevDistance = 0f
                            if (downPos != null && !moved) {
                                when {
                                    hitTerm != null ->
                                        latestOnTerminalClick?.invoke(hitTerm!!.first, hitTerm!!.second)
                                    hitId != null -> latestOnComponentClick?.invoke(hitId!!)
                                    else -> latestOnBackgroundClick?.invoke()
                                }
                            }
                            downPos = null; hitId = null; hitTerm = null; moved = false
                        }
                    }
                }
            }
        }
    }

    Canvas(canvasModifier) {
        val halfPx = 34.dp.toPx()
        val strokeScale = sqrt(scale).coerceIn(0.8f, 1.6f)

        fun screenCenter(pos: Offset): Offset {
            val base = Offset(pos.x * size.width, pos.y * size.height)
            val center = Offset(size.width / 2f, size.height / 2f)
            return center + (base - center) * scale + pan
        }

        // 背景网格点
        val gridStep = 28.dp.toPx()
        var gx = gridStep
        while (gx < size.width) {
            var gy = gridStep
            while (gy < size.height) {
                drawCircle(Color.White.copy(alpha = 0.05f), 1.5f, Offset(gx, gy))
                gy += gridStep
            }
            gx += gridStep
        }

        val centers = HashMap<String, Offset>()
        for (c in circuit.components) {
            val pos = effectivePositions[c.id] ?: Offset(0.5f, 0.5f)
            centers[c.id] = screenCenter(pos)
        }
        fun terminalPoint(c: CircuitComponent, isA: Boolean): Offset {
            val center = centers[c.id] ?: Offset.Zero
            return center + Offset((if (isA) -halfPx else halfPx) * scale, 0f)
        }

        // ---- 导线：同一节点的端子连通 ----
        val terminalsByNode = LinkedHashMap<String, MutableList<Offset>>()
        for (c in circuit.components) {
            terminalsByNode.getOrPut(c.nodeA) { mutableListOf() }.add(terminalPoint(c, true))
            terminalsByNode.getOrPut(c.nodeB) { mutableListOf() }.add(terminalPoint(c, false))
        }
        val wireColor = Color(0xFF8FA3C8)
        val wireWidth = 2.2.dp.toPx() * strokeScale
        for ((_, points) in terminalsByNode) {
            if (points.size < 2) continue
            if (points.size == 2) {
                drawElbowWire(points[0], points[1], wireColor, wireWidth)
            } else {
                val hub = Offset(
                    points.sumOf { it.x.toDouble() }.toFloat() / points.size,
                    points.sumOf { it.y.toDouble() }.toFloat() / points.size
                )
                for (p in points) drawLine(wireColor, p, hub, wireWidth, StrokeCap.Round)
                drawCircle(wireColor, 3.5.dp.toPx() * strokeScale, hub)
            }
        }

        // ---- 元件符号 ----
        for (c in circuit.components) {
            val center = centers[c.id] ?: continue
            val a = terminalPoint(c, true)
            val b = terminalPoint(c, false)
            val result = solution?.results?.get(c.id)
            val isHighlighted = c.id in highlightedIds
            val isSelected = c.id == selectedId
            val uncertain = c.confidence < 0.8

            // 灯泡光晕（实际功率/额定功率）
            if (c.type == ComponentType.LAMP && result != null) {
                val rated = if (c.ratedPower > 1e-9) c.ratedPower else 3.0
                val ratio = (abs(result.power) / rated).toFloat().coerceIn(0f, 1.3f)
                if (ratio > 0.01f) {
                    val glowR = (30f + 46f * ratio) * scale
                    drawCircle(LabColors.Accent.copy(alpha = 0.10f * ratio), glowR, center)
                    drawCircle(LabColors.Accent.copy(alpha = 0.16f * ratio), glowR * 0.62f, center)
                    drawCircle(LabColors.Accent.copy(alpha = 0.22f * ratio), glowR * 0.36f, center)
                }
            }

            // 高亮 / 选中 / 不确定 描边框
            if (isHighlighted || isSelected || uncertain) {
                val boxSize = Size(96.dp.toPx() * scale, 64.dp.toPx() * scale)
                drawRoundRect(
                    color = when {
                        isSelected -> LabColors.Primary
                        uncertain -> LabColors.Accent
                        else -> LabColors.Secondary
                    },
                    topLeft = center - Offset(boxSize.width / 2, boxSize.height / 2),
                    size = boxSize,
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                    style = Stroke(
                        width = 1.8.dp.toPx(),
                        pathEffect = if (uncertain && !isSelected) {
                            PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                        } else null
                    )
                )
            }

            drawComponentSymbol(c, center, a, b, scale, strokeScale, result?.power, textMeasurer)

            // 端子点（可连线时更醒目；待连端子画圆环）
            for ((isA, point) in listOf(true to a, false to b)) {
                val isPending = pendingTerminal?.first == c.id && pendingTerminal.second == isA
                if (isPending) {
                    drawCircle(LabColors.Accent, 9.dp.toPx(), point, style = Stroke(2.2.dp.toPx()))
                    drawCircle(LabColors.Accent, 3.5.dp.toPx(), point)
                } else if (onTerminalClick != null) {
                    drawCircle(Color(0xFF0D1526), 5.dp.toPx(), point)
                    drawCircle(
                        LabColors.Secondary, 5.dp.toPx(), point,
                        style = Stroke(1.6.dp.toPx())
                    )
                } else {
                    drawCircle(wireColor, 2.6.dp.toPx() * strokeScale, point)
                }
            }

            // 电流方向箭头（沿 A→B，电流为负反向；电源内部方向 B→A）
            if (result != null && c.type != ComponentType.VOLTMETER &&
                abs(result.current) > 1e-4 && solution?.fault != CircuitFault.SHORT_CIRCUIT
            ) {
                val forward = if (c.type == ComponentType.POWER_SOURCE) {
                    result.current < 0
                } else {
                    result.current > 0
                }
                for (k in 0..1) {
                    val t = (phase + k * 0.5f).mod(1f)
                    val along = if (forward) t else 1f - t
                    val p = Offset(
                        a.x + (b.x - a.x) * along,
                        center.y - 20.dp.toPx() * scale
                    )
                    drawCurrentArrow(p, forward, LabColors.Primary, scale)
                }
            }

            // 标签与数值标注
            val label = c.label.ifBlank { c.id }
            drawCenteredText(
                textMeasurer, label,
                center + Offset(0f, 30.dp.toPx() * scale),
                TextStyle(color = LabColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            )
            if (showValues) {
                val valueText = valueAnnotation(c, solution)
                if (valueText != null) {
                    drawCenteredText(
                        textMeasurer, valueText,
                        center + Offset(0f, -34.dp.toPx() * scale),
                        TextStyle(color = LabColors.Primary, fontSize = 11.sp)
                    )
                }
            }
        }

        // 故障横幅
        when (solution?.fault) {
            CircuitFault.SHORT_CIRCUIT -> drawCenteredText(
                textMeasurer, "短路！电流过大，请断开检查",
                Offset(size.width / 2, 20.dp.toPx()),
                TextStyle(color = LabColors.Danger, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            )
            CircuitFault.OPEN_CIRCUIT -> drawCenteredText(
                textMeasurer, "断路：未形成闭合回路",
                Offset(size.width / 2, 20.dp.toPx()),
                TextStyle(color = LabColors.TextSecondary, fontSize = 12.sp)
            )
            CircuitFault.NO_POWER_SOURCE -> drawCenteredText(
                textMeasurer, "无电源",
                Offset(size.width / 2, 20.dp.toPx()),
                TextStyle(color = LabColors.TextSecondary, fontSize = 12.sp)
            )
            else -> Unit
        }
    }
}

/** 数值标注文本；导线/开关不标（零电阻支路电流为引擎近似值，无教学意义）。 */
private fun valueAnnotation(c: CircuitComponent, solution: CircuitSolution?): String? {
    val r = solution?.results?.get(c.id)
    return when (c.type) {
        ComponentType.POWER_SOURCE -> "${fmt(c.voltage)}V"
        ComponentType.AMMETER -> r?.let { "${fmt(abs(it.current))}A" }
        ComponentType.VOLTMETER -> r?.let { "${fmt(abs(it.voltage))}V" }
        ComponentType.RESISTOR, ComponentType.LAMP ->
            r?.let { "U=${fmt(abs(it.voltage))}V I=${fmt(abs(it.current))}A" }
        ComponentType.RHEOSTAT -> {
            val eff = c.effectiveResistance() ?: 0.0
            if (r != null) "接入${fmt(eff)}Ω I=${fmt(abs(r.current))}A" else "接入${fmt(eff)}Ω"
        }
        ComponentType.SWITCH, ComponentType.WIRE -> null
    }
}

private fun fmt(v: Double): String {
    if (!v.isFinite()) return "—"
    return String.format("%.2f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

/** 折线导线：先水平、再竖直、再水平，接近手画电路图走线。 */
private fun DrawScope.drawElbowWire(from: Offset, to: Offset, color: Color, width: Float) {
    if (abs(from.y - to.y) < 2f || abs(from.x - to.x) < 2f) {
        drawLine(color, from, to, width, StrokeCap.Round)
        return
    }
    val midX = (from.x + to.x) / 2f
    val path = Path().apply {
        moveTo(from.x, from.y)
        lineTo(midX, from.y)
        lineTo(midX, to.y)
        lineTo(to.x, to.y)
    }
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round))
}

/** 电流箭头：小三角，forward=true 指向右（A→B）。 */
private fun DrawScope.drawCurrentArrow(at: Offset, forward: Boolean, color: Color, scale: Float) {
    val s = 6.dp.toPx() * scale
    val dir = if (forward) 1f else -1f
    val path = Path().apply {
        moveTo(at.x + dir * s, at.y)
        lineTo(at.x - dir * s * 0.7f, at.y - s * 0.65f)
        lineTo(at.x - dir * s * 0.7f, at.y + s * 0.65f)
        close()
    }
    drawPath(path, color)
}

private fun DrawScope.drawCenteredText(
    measurer: TextMeasurer, text: String, center: Offset, style: TextStyle
) {
    val layout = measurer.measure(text, style)
    drawText(
        layout,
        topLeft = Offset(center.x - layout.size.width / 2f, center.y - layout.size.height / 2f)
    )
}

/**
 * 标准化元件符号（初中教材画法），元件轴线水平，A 端在左、B 端在右。
 * [actualPower] 仅灯泡用（决定灯丝颜色）。
 */
private fun DrawScope.drawComponentSymbol(
    c: CircuitComponent,
    center: Offset,
    a: Offset,
    b: Offset,
    scale: Float,
    strokeScale: Float,
    actualPower: Double?,
    textMeasurer: TextMeasurer
) {
    val ink = LabColors.TextPrimary
    val lead = Color(0xFF8FA3C8)
    val w = 2.2.dp.toPx() * strokeScale
    val bodyHalf = 20.dp.toPx() * scale
    val left = center + Offset(-bodyHalf, 0f)
    val right = center + Offset(bodyHalf, 0f)

    fun leads() {
        drawLine(lead, a, left, w, StrokeCap.Round)
        drawLine(lead, right, b, w, StrokeCap.Round)
    }

    when (c.type) {
        ComponentType.WIRE -> drawLine(lead, a, b, w, StrokeCap.Round)

        ComponentType.POWER_SOURCE -> {
            leads()
            // 电池：长细线为正极（左/A 侧），短粗线为负极（右/B 侧）
            val plateGap = 5.dp.toPx() * scale
            drawLine(
                ink,
                center + Offset(-plateGap, -18.dp.toPx() * scale),
                center + Offset(-plateGap, 18.dp.toPx() * scale),
                2.dp.toPx() * strokeScale, StrokeCap.Round
            )
            drawLine(
                ink,
                center + Offset(plateGap, -10.dp.toPx() * scale),
                center + Offset(plateGap, 10.dp.toPx() * scale),
                5.dp.toPx() * strokeScale, StrokeCap.Round
            )
            drawLine(lead, left, center + Offset(-plateGap, 0f), w, StrokeCap.Round)
            drawLine(lead, center + Offset(plateGap, 0f), right, w, StrokeCap.Round)
            drawCenteredText(
                textMeasurer, "+",
                center + Offset(-plateGap - 9.dp.toPx() * scale, -16.dp.toPx() * scale),
                TextStyle(color = LabColors.Danger, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            )
            drawCenteredText(
                textMeasurer, "−",
                center + Offset(plateGap + 9.dp.toPx() * scale, -16.dp.toPx() * scale),
                TextStyle(color = LabColors.Secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            )
        }

        ComponentType.SWITCH -> {
            leads()
            drawCircle(ink, 3.dp.toPx() * strokeScale, left)
            drawCircle(ink, 3.dp.toPx() * strokeScale, right)
            val bladeEnd = if (c.closed) {
                right
            } else {
                // 断开：闸刀斜向上抬起
                left + Offset(
                    (right.x - left.x) * 0.92f,
                    -22.dp.toPx() * scale
                )
            }
            drawLine(
                if (c.closed) LabColors.Primary else ink,
                left, bladeEnd, 2.6.dp.toPx() * strokeScale, StrokeCap.Round
            )
        }

        ComponentType.RESISTOR, ComponentType.RHEOSTAT -> {
            leads()
            val rectSize = Size(bodyHalf * 2, 18.dp.toPx() * scale)
            drawRect(
                color = Color(0xFF1A2238),
                topLeft = center - Offset(rectSize.width / 2, rectSize.height / 2),
                size = rectSize
            )
            drawRect(
                color = ink,
                topLeft = center - Offset(rectSize.width / 2, rectSize.height / 2),
                size = rectSize,
                style = Stroke(w)
            )
            if (c.type == ComponentType.RHEOSTAT) {
                // 滑片：上方滑杆 + 箭头指向接入点，位置随 sliderPosition
                val railY = center.y - 16.dp.toPx() * scale
                drawLine(
                    LabColors.Accent,
                    Offset(left.x, railY), Offset(right.x, railY),
                    2.dp.toPx() * strokeScale, StrokeCap.Round
                )
                val sliderX = left.x + (right.x - left.x) *
                    c.sliderPosition.toFloat().coerceIn(0f, 1f)
                drawLine(
                    LabColors.Accent,
                    Offset(sliderX, railY),
                    Offset(sliderX, center.y - 9.dp.toPx() * scale),
                    2.4.dp.toPx() * strokeScale, StrokeCap.Round
                )
                val arrow = Path().apply {
                    val ay = center.y - 9.dp.toPx() * scale
                    val s = 4.5.dp.toPx() * scale
                    moveTo(sliderX, ay + s)
                    lineTo(sliderX - s * 0.7f, ay - s * 0.6f)
                    lineTo(sliderX + s * 0.7f, ay - s * 0.6f)
                    close()
                }
                drawPath(arrow, LabColors.Accent)
            }
        }

        ComponentType.LAMP -> {
            leads()
            val r = 16.dp.toPx() * scale
            val lit = actualPower != null && abs(actualPower) > 1e-6
            drawCircle(
                if (lit) LabColors.Accent.copy(alpha = 0.28f) else Color(0xFF1A2238),
                r, center
            )
            drawCircle(if (lit) LabColors.Accent else ink, r, center, style = Stroke(w))
            val d = r * 0.68f
            val filament = if (lit) LabColors.Accent else ink
            drawLine(filament, center + Offset(-d, -d), center + Offset(d, d), w, StrokeCap.Round)
            drawLine(filament, center + Offset(-d, d), center + Offset(d, -d), w, StrokeCap.Round)
        }

        ComponentType.AMMETER, ComponentType.VOLTMETER -> {
            leads()
            val r = 17.dp.toPx() * scale
            drawCircle(Color(0xFF1A2238), r, center)
            val meterColor =
                if (c.type == ComponentType.AMMETER) LabColors.Primary else LabColors.Secondary
            drawCircle(meterColor, r, center, style = Stroke(w))
            drawCenteredText(
                textMeasurer,
                if (c.type == ComponentType.AMMETER) "A" else "V",
                center,
                TextStyle(color = meterColor, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            )
        }
    }
}
