package com.circuitlab.app.ui.lab

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.isSource
import com.circuitlab.app.ui.circuit.scene.SceneLayoutMode
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import com.circuitlab.app.ui.editor.connectionWarning
import com.circuitlab.app.ui.editor.hasWireBetween
import com.circuitlab.app.ui.editor.terminalSideName
import java.util.Locale

/**
 * AI 指令操作电路（V15）：AI 不只是回答，还能实际改电路。
 *
 * 协议：AI 回复 = 简短回答文本 + 末尾一个结构化指令块
 * ```circuit-commands
 * {"commands":[{"op":"set_param","target":"R1","param":"resistance","value":20}]}
 * ```
 * 指令块与回答分离，本地解析后逐条校验执行，绝不把 JSON 显示给学生。
 * 不合法的指令拒绝并说明原因，其余合法指令照常执行；删除元件/清空
 * 也直接执行、不再二次确认（袁总 V16 要求），变更入历史栈可撤销。
 * 执行结果由对话窗简短确认改了什么；电路变更走 LabScreen 的 commit
 * 入历史栈，可撤销。排版切换/撤销/重做以副作用形式返回 LabScreen 处理
 * （排版需画布整理回写，撤销需历史栈），本文件只做纯逻辑校验与变换。
 */

data class AiCircuitCommand(
    val op: String,
    val fields: Map<String, Any?>
)

data class AiCommandParseResult(
    /** 去掉指令块后的回答文本。 */
    val answer: String,
    val commands: List<AiCircuitCommand>,
    /** 指令块存在但解析失败时的说明（此时不执行任何指令）。 */
    val parseError: String? = null
)

data class AiCommandExecution(
    /** 执行后的编辑器状态；无变更时与输入相同。 */
    val editor: EditorState,
    /** 已执行的改动说明（简短中文，逐条）。 */
    val applied: List<String> = emptyList(),
    /** 被拒绝的指令及原因。 */
    val rejected: List<String> = emptyList(),
    /** 排版切换副作用（LabScreen 走画布整理路径）。 */
    val layoutForm: SceneLayoutMode? = null,
    val layoutLabel: String? = null,
    val undoRequested: Boolean = false,
    val redoRequested: Boolean = false
) {
    val changed: Boolean get() = applied.isNotEmpty() || layoutForm != null ||
        undoRequested || redoRequested
}

/** 单批指令上限：防 AI 一次输出失控把电路改得面目全非。 */
const val AI_COMMAND_MAX = 20

private val COMMAND_BLOCK = Regex(
    "```\\s*circuit-commands\\s*\\n?(.*?)```",
    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
)

/** 从 AI 回复中分离回答文本与指令块；无指令块时原样返回回答。 */
fun parseAiCommands(response: String): AiCommandParseResult {
    val match = COMMAND_BLOCK.find(response)
        ?: return AiCommandParseResult(response.trim(), emptyList())
    val answer = response.removeRange(match.range).trim()
    val json = match.groupValues[1].trim()
    if (json.isEmpty()) {
        return AiCommandParseResult(answer, emptyList(), "指令块为空，未执行任何操作。")
    }
    val root = try {
        AiCommandJson(json).parse()
    } catch (e: Exception) {
        return AiCommandParseResult(
            answer, emptyList(),
            "AI 指令格式不正确，未执行任何操作，请换个说法再试。"
        )
    }
    val items: List<*> = when (root) {
        is Map<*, *> -> (root["commands"] as? List<*>) ?: listOf(root)
        is List<*> -> root
        else -> return AiCommandParseResult(
            answer, emptyList(), "AI 指令格式不正确，未执行任何操作。"
        )
    }
    if (items.size > AI_COMMAND_MAX) {
        return AiCommandParseResult(
            answer, emptyList(),
            "一次指令太多（${items.size} 条，上限 $AI_COMMAND_MAX 条），未执行，请分步来。"
        )
    }
    val commands = mutableListOf<AiCircuitCommand>()
    for (item in items) {
        val map = item as? Map<*, *> ?: return AiCommandParseResult(
            answer, emptyList(), "AI 指令格式不正确，未执行任何操作。"
        )
        @Suppress("UNCHECKED_CAST")
        val fields = map as Map<String, Any?>
        val op = (fields["op"] as? String)?.trim()?.lowercase(Locale.US)
        if (op.isNullOrEmpty()) {
            return AiCommandParseResult(
                answer, emptyList(), "有指令缺少 op，未执行任何操作。"
            )
        }
        commands += AiCircuitCommand(op, fields)
    }
    return AiCommandParseResult(answer, commands)
}

/** 操作动词（含口语说法）：「灯泡去了」「拿掉」「删了」都算要改电路。 */
private val AI_OPERATION_WORDS = listOf(
    "加一个", "加上", "添加", "增加", "删除", "删掉", "删了", "去掉",
    "拿掉", "拿走", "移除", "清空", "全删", "不要了", "去了",
    "改成", "改为", "调到", "调成", "连接", "接上", "断开", "拆掉",
    "拆了", "闭合", "合上开关", "打开开关", "关掉开关", "滑片", "排版",
    "横排", "竖排", "撤销", "重做", "帮我搭", "搭一个", "接一个"
)

/** 假设/询问后果的说法：问「去掉灯泡会怎样」不是指令，不能真删。 */
private val AI_QUESTION_WORDS = listOf(
    "为什么", "会怎样", "会发生", "如果", "假如", "后果", "是不是",
    "吗", "怎么", "哪", "?", "？"
)

/** 学生这句话像不像操作指令（决定输出 token 封顶，指令 JSON 需要空间）。 */
fun labAiWantsOperation(question: String): Boolean =
    AI_OPERATION_WORDS.any { question.contains(it) }

/**
 * 明确的操作意图（V17）：有操作动词且不是假设/询问后果。
 * AI 没给指令块时靠它决定本地兜底执行或提示重试，避免「灯泡去了」
 * 只被解释成断路后果、电路却没改。
 */
fun labAiExplicitOperationIntent(question: String): Boolean {
    val q = question.trim()
    if (q.isEmpty()) return false
    if (AI_QUESTION_WORDS.any { q.contains(it) }) return false
    return AI_OPERATION_WORDS.any { q.contains(it) }
}

/** 口语元件名 → 类型（本地兜底解析用，长名优先防「灯」抢「灯泡」）。 */
private val AI_LOCAL_TYPE_NAMES: List<Pair<String, ComponentType>> = listOf(
    "滑动变阻器" to ComponentType.RHEOSTAT,
    "单刀双掷开关" to ComponentType.SPDT_SWITCH,
    "单刀双掷" to ComponentType.SPDT_SWITCH,
    "发光二极管" to ComponentType.LED,
    "定值电阻" to ComponentType.RESISTOR,
    "电阻箱" to ComponentType.RESISTANCE_BOX,
    "电流表" to ComponentType.AMMETER,
    "电压表" to ComponentType.VOLTMETER,
    "电动机" to ComponentType.MOTOR,
    "电池组" to ComponentType.BATTERY_PACK,
    "小灯泡" to ComponentType.LAMP,
    "变阻器" to ComponentType.RHEOSTAT,
    "灯泡" to ComponentType.LAMP,
    "电阻" to ComponentType.RESISTOR,
    "开关" to ComponentType.SWITCH,
    "电源" to ComponentType.POWER_SOURCE,
    "电池" to ComponentType.BATTERY_PACK,
    "电机" to ComponentType.MOTOR,
    "电铃" to ComponentType.BELL,
    "LED" to ComponentType.LED,
    "灯" to ComponentType.LAMP
)

private val AI_REMOVE_WORDS = listOf(
    "去掉", "拿掉", "拿走", "删掉", "删除", "删了", "移除", "拆掉",
    "拆了", "不要了", "去了"
)

/**
 * 本地兜底解析简单指令（V17）：AI 明确收到操作要求却没输出指令块时，
 * 本地只解析无歧义的简单说法——删某元件（「灯泡去了」「把灯泡去掉」
 * 「删了 R1」）、清空、撤销/重做。其余复杂操作不猜，返回空由对话窗
 * 提示换个说法重试。假设/询问后果不执行。
 */
fun localFallbackCommands(
    question: String,
    editor: EditorState
): List<AiCircuitCommand> {
    if (!labAiExplicitOperationIntent(question)) return emptyList()
    val q = question.trim()
    fun cmd(op: String, vararg fields: Pair<String, Any?>) =
        AiCircuitCommand(op, mapOf(*fields))

    if (listOf("撤销", "退回去", "恢复上一步").any { q.contains(it) }) {
        return listOf(cmd("undo"))
    }
    if (q.contains("重做")) return listOf(cmd("redo"))
    if (listOf("清空", "全删", "全部删", "都去掉", "都删掉").any { q.contains(it) }) {
        return listOf(cmd("clear"))
    }
    if (AI_REMOVE_WORDS.none { q.contains(it) }) return emptyList()

    // 先认标号（R1、L1、电源等，取最长命中防子串误认）
    val label = editor.components.map { it.label }
        .filter { it.isNotBlank() && q.contains(it, ignoreCase = true) }
        .maxByOrNull { it.length }
    if (label != null) {
        return listOf(cmd("remove_component", "target" to label))
    }
    // 再认口语类型名；同类型多个时把类型名交给执行层拒绝并列标号，不猜
    val typeName = AI_LOCAL_TYPE_NAMES.firstOrNull { (name, _) ->
        q.contains(name, ignoreCase = true)
    }?.first ?: return emptyList()
    return listOf(cmd("remove_component", "target" to typeName))
}

/**
 * 逐条校验并执行指令（纯函数）。合法的执行、不合法的拒绝并说明；
 * 删除/清空同样直接执行，不再二次确认（V16），靠历史栈撤销兜底。
 */
fun executeAiCommands(
    editor: EditorState,
    commands: List<AiCircuitCommand>
): AiCommandExecution {
    if (commands.isEmpty()) return AiCommandExecution(editor)
    // 撤销/重做必须单独一条，避免与其它改动混批后语义不清
    val undoRedo = commands.filter { it.op in setOf("undo", "redo") }
    if (undoRedo.isNotEmpty()) {
        if (commands.size > 1) {
            return AiCommandExecution(
                editor,
                rejected = listOf("撤销/重做要单独说，不能和其它操作混在一起，未执行。")
            )
        }
        return AiCommandExecution(
            editor,
            applied = listOf(if (undoRedo[0].op == "undo") "已撤销上一步" else "已重做"),
            undoRequested = undoRedo[0].op == "undo",
            redoRequested = undoRedo[0].op == "redo"
        )
    }

    var state = editor
    val applied = mutableListOf<String>()
    val rejected = mutableListOf<String>()
    var layoutForm: SceneLayoutMode? = null
    var layoutLabel: String? = null

    for (cmd in commands) {
        try {
            when (cmd.op) {
                "add_component", "add" -> {
                    val (next, desc) = aiAddComponent(state, cmd.fields)
                    state = next; applied += desc
                }
                "remove_component", "delete_component", "remove", "delete" -> {
                    val target = resolveTarget(state, cmd.fields.str("target"))
                    state = state.withoutComponent(target.id)
                    applied += "已删除 ${target.label.ifBlank { target.id }}" +
                        "（${aiTypeName(target.type)}）及其导线"
                }
                "clear", "clear_all", "clear_canvas" -> {
                    if (state.components.isEmpty()) {
                        rejected += "画布已经是空的，不用清空。"
                    } else {
                        state = EditorState()
                        applied += "已清空画布"
                    }
                }
                "set_param", "set_parameter", "update_param" -> {
                    val target = resolveTarget(state, cmd.fields.str("target"))
                    val param = cmd.fields.str("param")
                        ?: throw AiCommandReject("没说清改哪个参数。")
                    val (updated, desc) = aiApplyParam(
                        target, param, cmd.fields["value"]
                    )
                    state = state.withComponent(updated)
                    applied += desc
                }
                "set_switch", "toggle_switch", "switch" -> {
                    val target = resolveTarget(state, cmd.fields.str("target"), SWITCH_TYPES)
                    val (updated, desc) = aiSetSwitch(target, cmd.fields)
                    state = state.withComponent(updated)
                    applied += desc
                }
                "move_slider", "set_slider", "slider" -> {
                    val target = resolveTarget(
                        state, cmd.fields.str("target"),
                        setOf(ComponentType.RHEOSTAT)
                    )
                    val pos = aiSliderPosition(cmd.fields)
                    val updated = target.copy(sliderPosition = pos)
                    state = state.withComponent(updated)
                    applied += "${target.label} 滑片移到 ${fmtNum(pos * 100)}% 处" +
                        "（接入约 ${fmtNum(target.maxResistance * pos)}Ω）"
                }
                "connect", "connect_wire", "add_wire" -> {
                    val (next, desc) = aiConnect(state, cmd.fields)
                    state = next; applied += desc
                }
                "disconnect", "disconnect_wire", "remove_wire" -> {
                    val (next, desc) = aiDisconnect(state, cmd.fields)
                    state = next; applied += desc
                }
                "layout", "arrange", "set_layout" -> {
                    val (form, label) = aiLayoutForm(cmd.fields.str("form"))
                    layoutForm = form; layoutLabel = label
                    applied += "排版换成$label"
                }
                else -> rejected += "不认识的操作「${cmd.op}」，未执行。"
            }
        } catch (e: AiCommandReject) {
            rejected += e.message ?: "指令不合法，未执行。"
        } catch (e: Exception) {
            rejected += "这条指令执行失败，未改动电路。"
        }
    }
    return AiCommandExecution(
        editor = state,
        applied = applied,
        rejected = rejected,
        layoutForm = layoutForm,
        layoutLabel = layoutLabel
    )
}

private class AiCommandReject(message: String) : Exception(message)

private val SWITCH_TYPES = setOf(ComponentType.SWITCH, ComponentType.SPDT_SWITCH)

// ---------------- 元件定位 ----------------

/**
 * 按标号/id/类型名定位元件。标号精确优先；类型名只在该类型唯一时可用；
 * 找不到或有多个同名时拒绝并列出可选标号，绝不猜。
 */
private fun resolveTarget(
    state: EditorState,
    target: String?,
    onlyTypes: Set<ComponentType>? = null
): PlacedComponent {
    val pool = state.components.filter { onlyTypes == null || it.type in onlyTypes }
    if (pool.isEmpty()) {
        throw AiCommandReject(
            if (onlyTypes != null) {
                "画布上还没有${onlyTypes.joinToString("/") { aiTypeName(it) }}，没法操作。"
            } else "画布上还没有元件，没法操作。"
        )
    }
    val name = target?.trim()
    if (name.isNullOrEmpty()) {
        if (pool.size == 1) return pool[0]
        throw AiCommandReject(
            "没说清操作哪个元件（现有：${pool.joinToString("、") { it.label }}）。"
        )
    }
    pool.firstOrNull { it.label.equals(name, ignoreCase = true) }?.let { return it }
    pool.firstOrNull { it.id.equals(name, ignoreCase = true) }?.let { return it }
    val type = aiTypeFromName(name)
    if (type != null) {
        val sameType = pool.filter { it.type == type }
        if (sameType.size == 1) return sameType[0]
        if (sameType.size > 1) {
            throw AiCommandReject(
                "有 ${sameType.size} 个${aiTypeName(type)}" +
                    "（${sameType.joinToString("、") { it.label }}），请指明标号。"
            )
        }
    }
    throw AiCommandReject(
        "找不到「$name」（现有：${state.components.joinToString("、") { it.label }}）。"
    )
}

// ---------------- 增加元件 ----------------

private fun aiAddComponent(
    state: EditorState,
    fields: Map<String, Any?>
): Pair<EditorState, String> {
    val typeName = fields.str("type")
        ?: throw AiCommandReject("没说清加什么元件。")
    val type = aiTypeFromName(typeName)
        ?: throw AiCommandReject("不认识的元件「$typeName」，未添加。")
    if (type == ComponentType.WIRE) {
        throw AiCommandReject("导线不用单独添加，用 connect 连接两个端子即可。")
    }
    if (state.components.size >= EditorState.MAX_COMPONENTS) {
        throw AiCommandReject("元件数量已达上限，先删掉一些再加。")
    }
    val wantedLabel = fields.str("label")?.trim()?.take(20)
    if (!wantedLabel.isNullOrEmpty() &&
        state.components.any { it.label.equals(wantedLabel, ignoreCase = true) }
    ) {
        throw AiCommandReject("标号「$wantedLabel」已被占用，未添加。")
    }
    val label = if (!wantedLabel.isNullOrEmpty()) wantedLabel else aiNextLabel(state, type)
    val id = aiNextId(state.components.map { it.id }, "c")
    val x = fields.num("x")
    val y = fields.num("y")
    val (px, py) = if (x != null && y != null) {
        if (x !in 0.0..1.0 || y !in 0.0..1.0) {
            throw AiCommandReject("放置位置超出画布，未添加。")
        }
        state.findFreePosition(x.toFloat(), y.toFloat())
    } else {
        state.findFreePosition(0.5f, 0.5f)
    }
    var placed = PlacedComponent.create(id, type, px, py, label)
    if (type == ComponentType.LAMP) {
        placed = placed.copy(
            resistance = placed.ratedVoltage * placed.ratedVoltage / placed.ratedPower
        )
    }
    // 参数可平铺在指令里，也可放 params 对象里
    @Suppress("UNCHECKED_CAST")
    val params = (fields["params"] as? Map<String, Any?>) ?: emptyMap()
    val paramFields = fields + params
    for (param in AI_PARAM_NAMES) {
        val value = paramFields[param] ?: continue
        placed = aiApplyParam(placed, param, value).first
    }
    val next = state.copy(components = state.components + placed.sanitized())
    return next to "已添加${aiTypeName(type)} $label（还没接线）"
}

private val AI_PARAM_NAMES = listOf(
    "resistance", "voltage", "maxResistance", "sliderPosition",
    "ratedVoltage", "ratedPower", "batteryCells", "ledForwardVoltage",
    "closed", "spdtPosition"
)

// ---------------- 改参数 / 开关 / 滑片 ----------------

/**
 * 改一个参数并校验范围（超范围拒绝说明，不悄悄钳制）。
 * 返回新元件与中文说明。参数名支持英文键与中文别名。
 */
private fun aiApplyParam(
    target: PlacedComponent,
    paramRaw: String,
    value: Any?
): Pair<PlacedComponent, String> {
    val param = when (paramRaw.trim().lowercase(Locale.US)) {
        "resistance", "阻值", "电阻" -> "resistance"
        "voltage", "电压" -> "voltage"
        "maxresistance", "最大阻值" -> "maxResistance"
        "sliderposition", "slider", "滑片位置", "滑片" -> "sliderPosition"
        "ratedvoltage", "额定电压" -> "ratedVoltage"
        "ratedpower", "额定功率" -> "ratedPower"
        "batterycells", "电池节数", "节数" -> "batteryCells"
        "ledforwardvoltage", "导通电压" -> "ledForwardVoltage"
        "closed", "通断" -> "closed"
        "spdtposition" -> "spdtPosition"
        else -> throw AiCommandReject("不认识的参数「$paramRaw」，未修改。")
    }
    val label = target.label.ifBlank { target.id }
    fun num(range: ClosedFloatingPointRange<Double>, unit: String): Double {
        val v = (value as? Number)?.toDouble()
            ?: (value as? String)?.toDoubleOrNull()
            ?: throw AiCommandReject("$label 的数值没给对，未修改。")
        if (!v.isFinite() || v !in range) {
            throw AiCommandReject(
                "$label 的值 ${fmtNum(v)}$unit 超出合理范围" +
                    "（${fmtNum(range.start)}~${fmtNum(range.endInclusive)}$unit），未修改。"
            )
        }
        return v
    }
    return when (param) {
        "resistance" -> {
            if (target.type !in RESISTANCE_TYPES) {
                throw AiCommandReject("$label（${aiTypeName(target.type)}）没有可改的阻值。")
            }
            val max = if (target.type == ComponentType.RESISTANCE_BOX) 9999.0 else 10000.0
            val v = num(0.1..max, "Ω")
            target.copy(resistance = v) to "$label 电阻改成 ${fmtNum(v)}Ω"
        }
        "voltage" -> {
            if (!target.type.isSource || target.type == ComponentType.BATTERY_PACK) {
                throw AiCommandReject(
                    if (target.type == ComponentType.BATTERY_PACK) {
                        "$label 电压由节数决定，请改电池节数。"
                    } else "$label 不是电源，没有可改的电压。"
                )
            }
            val v = num(0.0..24.0, "V")
            target.copy(voltage = v) to "$label 电压改成 ${fmtNum(v)}V"
        }
        "maxResistance" -> {
            if (target.type != ComponentType.RHEOSTAT) {
                throw AiCommandReject("$label 不是滑动变阻器，没有最大阻值。")
            }
            val v = num(1.0..1000.0, "Ω")
            target.copy(maxResistance = v) to "$label 最大阻值改成 ${fmtNum(v)}Ω"
        }
        "sliderPosition" -> {
            if (target.type != ComponentType.RHEOSTAT) {
                throw AiCommandReject("$label 不是滑动变阻器，没有滑片。")
            }
            val raw = (value as? Number)?.toDouble()
                ?: throw AiCommandReject("$label 滑片位置没给对，未修改。")
            val pos = aiNormalizeSlider(raw)
            target.copy(sliderPosition = pos) to
                "$label 滑片移到 ${fmtNum(pos * 100)}% 处"
        }
        "ratedVoltage" -> {
            if (target.type != ComponentType.LAMP) {
                throw AiCommandReject("$label 不是灯泡，没有额定电压。")
            }
            val v = num(0.5..24.0, "V")
            target.copy(
                ratedVoltage = v,
                resistance = v * v / target.ratedPower.coerceAtLeast(0.01)
            ) to "$label 额定电压改成 ${fmtNum(v)}V"
        }
        "ratedPower" -> {
            if (target.type != ComponentType.LAMP) {
                throw AiCommandReject("$label 不是灯泡，没有额定功率。")
            }
            val v = num(0.1..100.0, "W")
            target.copy(
                ratedPower = v,
                resistance = target.ratedVoltage * target.ratedVoltage / v
            ) to "$label 额定功率改成 ${fmtNum(v)}W"
        }
        "batteryCells" -> {
            if (target.type != ComponentType.BATTERY_PACK) {
                throw AiCommandReject("$label 不是电池组，没有节数。")
            }
            val v = num(1.0..8.0, "节").toInt()
            target.copy(batteryCells = v, voltage = v * 1.5) to
                "$label 改成 $v 节电池（${fmtNum(v * 1.5)}V）"
        }
        "ledForwardVoltage" -> {
            if (target.type != ComponentType.LED) {
                throw AiCommandReject("$label 不是 LED，没有导通电压。")
            }
            val v = num(0.5..5.0, "V")
            target.copy(ledForwardVoltage = v) to "$label 导通电压改成 ${fmtNum(v)}V"
        }
        "closed" -> aiSetSwitch(
            target, mapOf("closed" to value)
        )
        else -> { // spdtPosition
            if (target.type != ComponentType.SPDT_SWITCH) {
                throw AiCommandReject("$label 不是单刀双掷开关。")
            }
            val v = num(0.0..1.0, "").toInt()
            target.copy(spdtPosition = v) to
                "$label 公共端改接${if (v == 1) "右下" else "右上"}路"
        }
    }
}

private val RESISTANCE_TYPES = setOf(
    ComponentType.RESISTOR, ComponentType.RESISTANCE_BOX, ComponentType.LAMP,
    ComponentType.MOTOR, ComponentType.BELL, ComponentType.LED
)

private fun aiSetSwitch(
    target: PlacedComponent,
    fields: Map<String, Any?>
): Pair<PlacedComponent, String> {
    val label = target.label.ifBlank { target.id }
    if (target.type == ComponentType.SPDT_SWITCH) {
        val posRaw = fields["position"] ?: fields["spdtPosition"]
        val action = fields.str("action")?.lowercase(Locale.US)
        val pos = when {
            posRaw is Number -> posRaw.toInt()
            action in setOf("c", "to_c", "接c") -> 1
            action in setOf("b", "to_b", "接b") -> 0
            action == "toggle" -> 1 - target.spdtPosition
            else -> throw AiCommandReject("$label 是单刀双掷，请说清接右上路还是右下路。")
        }
        if (pos !in 0..1) throw AiCommandReject("$label 只能接右上路或右下路。")
        return target.copy(spdtPosition = pos) to
            "$label 公共端改接${if (pos == 1) "右下" else "右上"}路"
    }
    if (target.type != ComponentType.SWITCH) {
        throw AiCommandReject("$label 不是开关，不能通断。")
    }
    val action = fields.str("action")?.lowercase(Locale.US)
    val closed = when {
        fields["closed"] is Boolean -> fields["closed"] as Boolean
        action in setOf("close", "on", "闭合", "合上") -> true
        action in setOf("open", "off", "断开", "打开") -> false
        action == "toggle" -> !target.closed
        else -> throw AiCommandReject("没说清 $label 是闭合还是断开。")
    }
    return target.copy(closed = closed) to
        if (closed) "已闭合开关 $label" else "已断开开关 $label"
}

/** 滑片位置：0~1 为比例，>1~100 按百分比理解，超出拒绝。 */
private fun aiNormalizeSlider(raw: Double): Double = when {
    !raw.isFinite() -> throw AiCommandReject("滑片位置没给对，未修改。")
    raw in 0.0..1.0 -> raw
    raw in 1.0..100.0 -> raw / 100.0
    else -> throw AiCommandReject("滑片位置只能在 0~100% 之间，未修改。")
}

private fun aiSliderPosition(fields: Map<String, Any?>): Double {
    val raw = fields.num("position") ?: fields.num("percent")
        ?: fields.num("value") ?: fields.num("sliderPosition")
        ?: throw AiCommandReject("没说清滑片移到哪里（0~100%）。")
    // percent 字段明确是百分比；其余 0~1 比例、>1 按百分比
    return if (fields.num("percent") != null) {
        if (raw !in 0.0..100.0) {
            throw AiCommandReject("滑片位置只能在 0~100% 之间，未修改。")
        }
        raw / 100.0
    } else aiNormalizeSlider(raw)
}

// ---------------- 连接 / 断开导线 ----------------

/** 端子引用："R1.A" 字符串，或 {component/label/target, terminal} 对象。 */
private fun aiEndpoint(
    state: EditorState,
    raw: Any?,
    fallbackComponent: String?,
    fallbackTerminal: String?
): Pair<PlacedComponent, Int> {
    var name = fallbackComponent
    var terminal = fallbackTerminal
    when (raw) {
        is String -> {
            val sideSuffix = listOf(
                "公共端", "右上端", "右下端", "左端", "右端", "上端", "下端"
            ).firstOrNull { raw.trim().endsWith(it) && raw.trim().length > it.length }
            if (sideSuffix != null && '.' !in raw) {
                name = raw.trim().removeSuffix(sideSuffix)
                terminal = sideSuffix
            }
            val parts = raw.trim().split('.', ':', ' ').filter { it.isNotEmpty() }
            if (sideSuffix != null && '.' !in raw) {
                // 已按左端/右端后缀拆好
            } else if (parts.size >= 2) {
                name = parts.dropLast(1).joinToString(".")
                terminal = parts.last()
            } else {
                name = raw.trim()
            }
        }
        is Map<*, *> -> {
            @Suppress("UNCHECKED_CAST")
            val map = raw as Map<String, Any?>
            name = map.str("component") ?: map.str("label") ?: map.str("target") ?: name
            terminal = map.str("terminal") ?: map.str("end") ?: terminal
        }
        null -> Unit
        else -> throw AiCommandReject("端子写法不对，未执行。")
    }
    val component = resolveTarget(state, name)
    val index = when (terminal?.trim()?.uppercase(Locale.US)) {
        null, "", "A", "0", "左", "左端", "上", "上端", "公共", "公共端" -> 0
        "B", "1", "右", "右端", "下", "下端", "右上", "右上端" -> 1
        "C", "2", "右下", "右下端" -> 2
        else -> throw AiCommandReject(
            "${component.label} 没有「$terminal」这个端子（只有左端/右端" +
                (if (component.terminalCount == 3) "/右下端" else "") + "）。"
        )
    }
    if (index >= component.terminalCount) {
        throw AiCommandReject("${component.label} 只有左、右两个端子，没有右下端。")
    }
    return component to index
}

private fun aiConnect(
    state: EditorState,
    fields: Map<String, Any?>
): Pair<EditorState, String> {
    val (from, fromIndex) = aiEndpoint(
        state, fields["from"], fields.str("fromComponent"), fields.str("fromTerminal")
    )
    val (to, toIndex) = aiEndpoint(
        state, fields["to"], fields.str("toComponent"), fields.str("toTerminal")
    )
    if (from.id == to.id && fromIndex == toIndex) {
        throw AiCommandReject("不能把同一个端子连到自己，未连接。")
    }
    if (state.hasWireBetween(from.id, fromIndex, to.id, toIndex)) {
        throw AiCommandReject(
            "${from.label}${terminalSideName(fromIndex, from.vertical, from.type == ComponentType.SPDT_SWITCH)} 和 " +
                "${to.label}${terminalSideName(toIndex, to.vertical, to.type == ComponentType.SPDT_SWITCH)} 之间已有导线。"
        )
    }
    if (state.wires.size >= EditorState.MAX_WIRES) {
        throw AiCommandReject("导线数量已达上限，先拆掉一些再连。")
    }
    val wire = WireLink.of(
        id = aiNextId(state.wires.map { it.id }, "w"),
        fromComponent = from.id, fromIndex = fromIndex,
        toComponent = to.id, toIndex = toIndex
    )
    val warning = state.connectionWarning(from.id, fromIndex, to.id, toIndex)
    val desc = "已连接 ${from.label}" +
        terminalSideName(fromIndex, from.vertical, from.type == ComponentType.SPDT_SWITCH) +
        "—${to.label}" +
        terminalSideName(toIndex, to.vertical, to.type == ComponentType.SPDT_SWITCH) +
        if (warning != null) "（注意：这样接可能短路，可撤销）" else ""
    return state.copy(wires = state.wires + wire) to desc
}

private fun aiDisconnect(
    state: EditorState,
    fields: Map<String, Any?>
): Pair<EditorState, String> {
    // 只给 target：拆掉该元件的全部导线
    val targetName = fields.str("target")
    if (targetName != null && fields["from"] == null && fields["to"] == null) {
        val target = resolveTarget(state, targetName)
        val count = state.wires.count {
            it.fromComponent == target.id || it.toComponent == target.id
        }
        if (count == 0) throw AiCommandReject("${target.label} 本来就没接导线。")
        val next = state.copy(wires = state.wires.filter {
            it.fromComponent != target.id && it.toComponent != target.id
        })
        return next to "已拆掉 ${target.label} 的 $count 根导线"
    }
    val (from, fromIndex) = aiEndpoint(
        state, fields["from"], fields.str("fromComponent"), fields.str("fromTerminal")
    )
    val (to, toIndex) = aiEndpoint(
        state, fields["to"], fields.str("toComponent"), fields.str("toTerminal")
    )
    val wire = state.wires.firstOrNull {
        (it.fromComponent == from.id && it.fromIndex == fromIndex &&
            it.toComponent == to.id && it.toIndex == toIndex) ||
            (it.fromComponent == to.id && it.fromIndex == toIndex &&
                it.toComponent == from.id && it.toIndex == fromIndex)
    } ?: throw AiCommandReject(
        "${from.label}${terminalSideName(fromIndex, from.vertical, from.type == ComponentType.SPDT_SWITCH)} 和 " +
            "${to.label}${terminalSideName(toIndex, to.vertical, to.type == ComponentType.SPDT_SWITCH)} 之间本来就没有导线。"
    )
    return state.withoutWire(wire.id) to
        "已断开 ${from.label}" +
        terminalSideName(fromIndex, from.vertical, from.type == ComponentType.SPDT_SWITCH) +
        "—${to.label}" +
        terminalSideName(toIndex, to.vertical, to.type == ComponentType.SPDT_SWITCH)
}

// ---------------- 排版 ----------------

private fun aiLayoutForm(raw: String?): Pair<SceneLayoutMode, String> =
    when (raw?.trim()?.lowercase(Locale.US)) {
        "rectangular", "rectangular_loop", "矩形", "矩形回路" ->
            SceneLayoutMode.RECTANGULAR_LOOP to "矩形回路"
        "horizontal", "horizontal_rows", "横排" ->
            SceneLayoutMode.HORIZONTAL_ROWS to "横排"
        "vertical", "vertical_columns", "竖排" ->
            SceneLayoutMode.VERTICAL_COLUMNS to "竖排"
        "compact", "compact_loop", "紧凑" ->
            SceneLayoutMode.COMPACT_LOOP to "紧凑"
        "expanded", "expanded_loop", "展开" ->
            SceneLayoutMode.EXPANDED_LOOP to "展开"
        "image", "image_positions", "原图", "原图位置" ->
            SceneLayoutMode.IMAGE_POSITIONS to "原图位置"
        else -> throw AiCommandReject(
            "排版只有矩形回路/横排/竖排/紧凑/展开/原图位置，未切换。"
        )
    }

// ---------------- 类型名 / 标号 ----------------

fun aiTypeName(type: ComponentType): String = when (type) {
    ComponentType.POWER_SOURCE -> "电源"
    ComponentType.SWITCH -> "开关"
    ComponentType.RESISTOR -> "定值电阻"
    ComponentType.LAMP -> "灯泡"
    ComponentType.RHEOSTAT -> "滑动变阻器"
    ComponentType.AMMETER -> "电流表"
    ComponentType.VOLTMETER -> "电压表"
    ComponentType.WIRE -> "导线"
    ComponentType.MOTOR -> "电动机"
    ComponentType.LED -> "LED"
    ComponentType.BELL -> "电铃"
    ComponentType.SPDT_SWITCH -> "单刀双掷开关"
    ComponentType.BATTERY_PACK -> "电池组"
    ComponentType.RESISTANCE_BOX -> "电阻箱"
}

private fun aiTypeFromName(raw: String): ComponentType? {
    val name = raw.trim()
    ComponentType.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        ?.let { return it }
    return when (name.lowercase(Locale.US)) {
        "电源", "power", "source" -> ComponentType.POWER_SOURCE
        "开关", "switch" -> ComponentType.SWITCH
        "电阻", "定值电阻", "resistor" -> ComponentType.RESISTOR
        "灯泡", "灯", "小灯泡", "lamp", "bulb" -> ComponentType.LAMP
        "滑动变阻器", "变阻器", "rheostat" -> ComponentType.RHEOSTAT
        "电流表", "ammeter" -> ComponentType.AMMETER
        "电压表", "voltmeter" -> ComponentType.VOLTMETER
        "导线", "wire" -> ComponentType.WIRE
        "电动机", "电机", "motor" -> ComponentType.MOTOR
        "led", "发光二极管" -> ComponentType.LED
        "电铃", "bell" -> ComponentType.BELL
        "单刀双掷开关", "单刀双掷", "spdt" -> ComponentType.SPDT_SWITCH
        "电池组", "电池", "battery" -> ComponentType.BATTERY_PACK
        "电阻箱", "resistance_box" -> ComponentType.RESISTANCE_BOX
        else -> null
    }
}

private fun aiLabelPrefix(type: ComponentType): String = when (type) {
    ComponentType.POWER_SOURCE -> "电源"
    ComponentType.SWITCH -> "S"
    ComponentType.RESISTOR -> "R"
    ComponentType.LAMP -> "L"
    ComponentType.RHEOSTAT -> "RP"
    ComponentType.AMMETER -> "A"
    ComponentType.VOLTMETER -> "V"
    ComponentType.WIRE -> "W"
    ComponentType.MOTOR -> "M"
    ComponentType.LED -> "LED"
    ComponentType.BELL -> "铃"
    ComponentType.SPDT_SWITCH -> "S"
    ComponentType.BATTERY_PACK -> "电池组"
    ComponentType.RESISTANCE_BOX -> "R箱"
}

private fun aiNextLabel(state: EditorState, type: ComponentType): String {
    val prefix = aiLabelPrefix(type)
    val existing = state.components.map { it.label }.toSet()
    if (prefix !in existing && type.isSource) return prefix
    var n = 1
    while ("$prefix$n" in existing) n++
    return "$prefix$n"
}

private fun aiNextId(existing: List<String>, prefix: String): String {
    val set = existing.toSet()
    var n = 1
    while ("$prefix$n" in set) n++
    return "$prefix$n"
}

private fun fmtNum(v: Double): String {
    if (!v.isFinite()) return "—"
    return String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
        .ifEmpty { "0" }
}

private fun Map<String, Any?>.str(key: String): String? =
    (this[key] as? String)?.takeIf { it.isNotBlank() }

private fun Map<String, Any?>.num(key: String): Double? =
    (this[key] as? Number)?.toDouble()?.takeIf { it.isFinite() }

// ---------------- 极简 JSON 解析（纯 Kotlin，可单测） ----------------

private class AiCommandJson(private val text: String) {
    private var pos = 0
    private var depth = 0

    fun parse(): Any? {
        val v = readValue()
        skipWs()
        if (pos != text.length) throw IllegalArgumentException("trailing")
        return v
    }

    private fun skipWs() {
        while (pos < text.length && text[pos].isWhitespace()) pos++
    }

    private fun peek(): Char {
        skipWs()
        if (pos >= text.length) throw IllegalArgumentException("eof")
        return text[pos]
    }

    private fun readValue(): Any? {
        if (++depth > 32) throw IllegalArgumentException("deep")
        try {
            return when (peek()) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> readNumber()
            }
        } finally {
            depth--
        }
    }

    private fun expect(lit: String) {
        if (!text.startsWith(lit, pos)) throw IllegalArgumentException("literal")
        pos += lit.length
    }

    private fun readObject(): Map<String, Any?> {
        pos++
        val map = LinkedHashMap<String, Any?>()
        if (peek() == '}') { pos++; return map }
        while (true) {
            val key = readString()
            if (peek() != ':') throw IllegalArgumentException("colon")
            pos++
            map[key] = readValue()
            when (peek()) {
                ',' -> pos++
                '}' -> { pos++; return map }
                else -> throw IllegalArgumentException("object")
            }
        }
    }

    private fun readArray(): List<Any?> {
        pos++
        val list = mutableListOf<Any?>()
        if (peek() == ']') { pos++; return list }
        while (true) {
            list += readValue()
            when (peek()) {
                ',' -> pos++
                ']' -> { pos++; return list }
                else -> throw IllegalArgumentException("array")
            }
        }
    }

    private fun readString(): String {
        if (peek() != '"') throw IllegalArgumentException("string")
        pos++
        val sb = StringBuilder()
        while (pos < text.length) {
            val ch = text[pos++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= text.length) break
                    when (val esc = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> {
                            if (pos + 4 > text.length) {
                                throw IllegalArgumentException("unicode")
                            }
                            val code = text.substring(pos, pos + 4).toIntOrNull(16)
                                ?: throw IllegalArgumentException("unicode")
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("escape")
                    }
                }
                else -> sb.append(ch)
            }
        }
        throw IllegalArgumentException("unterminated")
    }

    private fun readNumber(): Double {
        skipWs()
        val start = pos
        while (pos < text.length && text[pos] in "-+0123456789.eE") pos++
        if (start == pos) throw IllegalArgumentException("number")
        return text.substring(start, pos).toDoubleOrNull()
            ?: throw IllegalArgumentException("number")
    }
}
