package com.circuitlab.app.domain.model

/**
 * 电路结构化模型（第二阶段编辑器、第五阶段识别解析的共同落点）。
 * 设计原则：识别不确定时用 [confidence] 标记，绝不编造连接关系；
 * 用户手动修正直接改本模型，计算引擎只读模型。
 */
enum class ComponentType {
    POWER_SOURCE,   // 电源
    SWITCH,         // 开关
    RESISTOR,       // 定值电阻
    LAMP,           // 灯泡（按电阻处理，亮度由实际功率决定）
    RHEOSTAT,       // 滑动变阻器
    AMMETER,        // 电流表（理想：电阻为 0）
    VOLTMETER,      // 电压表（理想：电阻无穷大）
    WIRE            // 导线（理想：电阻为 0）
}

/** 电路节点：等电势连接点。id 由编辑器/解析器分配。 */
data class CircuitNode(val id: String)

/**
 * 元件：连接在两个节点之间（初中电学元件均为二端）。
 * @param resistance 电阻 Ω（电源/开关/电表按理想模型忽略或另行处理）
 * @param voltage 电源电压 V（仅电源）
 * @param closed 开关是否闭合
 * @param sliderPosition 滑动变阻器滑片位置 0..1（接入电阻 = maxResistance * position，
 *        具体方向由接线决定，编辑器层负责映射，引擎只用 [effectiveResistance]）
 * @param maxResistance 滑动变阻器最大阻值 Ω
 * @param ratedVoltage / ratedPower 灯泡额定电压/功率（亮度判断）
 * @param confidence 识别置信度 0..1；手动添加为 1.0。低于阈值须用户确认。
 */
data class CircuitComponent(
    val id: String,
    val type: ComponentType,
    val nodeA: String,
    val nodeB: String,
    val label: String = "",
    val resistance: Double = 0.0,
    val voltage: Double = 0.0,
    val closed: Boolean = true,
    val sliderPosition: Double = 0.5,
    val maxResistance: Double = 0.0,
    val ratedVoltage: Double = 0.0,
    val ratedPower: Double = 0.0,
    val confidence: Double = 1.0
) {
    /** 当前状态下接入电路的等效电阻；null 表示断路（不导通）。 */
    fun effectiveResistance(): Double? = when (type) {
        ComponentType.RESISTOR, ComponentType.LAMP -> resistance
        ComponentType.RHEOSTAT -> maxResistance * sliderPosition.coerceIn(0.0, 1.0)
        ComponentType.SWITCH -> if (closed) 0.0 else null
        ComponentType.AMMETER, ComponentType.WIRE -> 0.0
        ComponentType.VOLTMETER -> null // 理想电压表断路
        ComponentType.POWER_SOURCE -> 0.0 // 内阻忽略（初中模型）
    }
}

/** 完整电路：节点 + 元件。groundNodeId 为参考电势点（通常电源负极）。 */
data class Circuit(
    val nodes: List<CircuitNode>,
    val components: List<CircuitComponent>,
    val groundNodeId: String
) {
    fun component(id: String): CircuitComponent? = components.firstOrNull { it.id == id }
    /** 识别不确定元件（需用户确认，UI 高亮提示）。 */
    fun uncertainComponents(threshold: Double = 0.8): List<CircuitComponent> =
        components.filter { it.confidence < threshold }
}

/** 单个元件的计算结果。current 方向：nodeA -> nodeB 为正。 */
data class ComponentResult(
    val componentId: String,
    val voltage: Double,   // 两端电压 V（A 点电势 - B 点电势）
    val current: Double,   // 电流 A
    val power: Double      // 实际功率 W（耗电为正，电源供电为负）
)

enum class CircuitFault { NONE, SHORT_CIRCUIT, OPEN_CIRCUIT, NO_POWER_SOURCE, UNSUPPORTED }

data class CircuitSolution(
    val nodeVoltages: Map<String, Double>,
    val results: Map<String, ComponentResult>,
    val fault: CircuitFault = CircuitFault.NONE,
    val message: String = ""
) {
    val isValid: Boolean get() = fault == CircuitFault.NONE
}
