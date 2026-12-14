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
    WIRE,           // 导线（理想：电阻为 0）
    // ---- 九年级常见元件（子任务 E）----
    MOTOR,          // 电动机（等效电阻模型，转速指示与电流相关）
    LED,            // 发光二极管（简化模型：正向导通电压 + 等效电阻，反向截止）
    BELL,           // 电铃（等效电阻模型，通电响铃状态指示）
    SPDT_SWITCH,    // 单刀双掷开关（三端：A 公共端，切换接通 B / C 之一）
    BATTERY_PACK,   // 电池组（电源类：节数 × 1.5V）
    RESISTANCE_BOX  // 电阻箱（阻值档位可调 0–9999Ω）
}

/** 电源类元件（理想电压源）：电源与电池组。引擎/方向换算/接线警告统一用此判断。 */
val ComponentType.isSource: Boolean
    get() = this == ComponentType.POWER_SOURCE || this == ComponentType.BATTERY_PACK

/** 用电器类（耗电负载）：短路/断路结构判断用，含新元件。 */
val ComponentType.isLoad: Boolean
    get() = when (this) {
        ComponentType.RESISTOR, ComponentType.LAMP, ComponentType.RHEOSTAT,
        ComponentType.MOTOR, ComponentType.LED, ComponentType.BELL,
        ComponentType.RESISTANCE_BOX -> true
        else -> false
    }

/** 电路节点：等电势连接点。id 由编辑器/解析器分配。 */
data class CircuitNode(
    val id: String,
    /** 原图中该节点（分叉/汇合点）的归一化位置 0..1（左上原点），识别未给出为 null。 */
    val imageX: Double? = null,
    val imageY: Double? = null
)

/**
 * 元件：连接在两个节点之间（初中电学元件多为二端；单刀双掷开关为三端，
 * nodeA 为公共端、nodeB/nodeC 为两路触点，[spdtPosition] 决定接通哪一路）。
 * @param resistance 电阻 Ω（电源/开关/电表按理想模型忽略或另行处理）
 * @param voltage 电源电压 V（仅电源）
 * @param closed 开关是否闭合
 * @param sliderPosition 滑动变阻器滑片位置 0..1（接入电阻 = maxResistance * position，
 *        具体方向由接线决定，编辑器层负责映射，引擎只用 [effectiveResistance]）
 * @param maxResistance 滑动变阻器最大阻值 Ω
 * @param ratedVoltage / ratedPower 灯泡额定电压/功率（亮度判断）
 * @param confidence 识别置信度 0..1；手动添加为 1.0。低于阈值须用户确认。
 * @param nodeC 第三端节点（仅单刀双掷开关；null 表示未接/旧数据）
 * @param spdtPosition 单刀双掷位置：0 = 公共端 A 接通 B，1 = 接通 C
 * @param batteryCells 电池组节数（每节 1.5V，仅电池组）
 * @param ledForwardVoltage LED 正向导通电压 V（简化模型，约 2V，仅 LED）
 * @param meterRange 电表所选量程（实物图按实际接的量程接线柱定：电流表
 *        0.6 或 3，单位 A；电压表 3 或 15，单位 V）；0.0 = 未识别/非电表，
 *        不参与引擎计算，只供显示量程与核对正负接法。非法量程在解析层清 0。
 * @param terminals 实际接线柱说明（实物图识别）：如电压表 "-/3"、电流表
 *        "-/0.6"、滑动变阻器 "接C和B，滑片P在中间"；空串 = 未识别/符号图。
 *        电表约定 nodeA 为量程柱（+）所接节点、nodeB 为 "-" 柱所接节点，
 *        正负接反时电流方向为负并在 uncertainties 中提示，不靠改节点掩盖。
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
    val confidence: Double = 1.0,
    val nodeC: String? = null,
    val spdtPosition: Int = 0,
    val batteryCells: Int = 4,
    val ledForwardVoltage: Double = 2.0,
    /** 原图中元件符号中心的归一化位置 0..1（左上原点，翻正后）；识别未给出为 null。
     *  重建布局优先按此相对位置摆放，与原图对照一致，不自动排成另一副样子。 */
    val imageX: Double? = null,
    val imageY: Double? = null,
    /** 原图中符号是否竖直放置（两端上下）；null 表示未给出。 */
    val imageVertical: Boolean? = null,
    /** 电表所选量程（电流表 0.6/3 A、电压表 3/15 V）；0.0 = 未识别/非电表。放末尾保既有位置构造兼容。 */
    val meterRange: Double = 0.0,
    /** 实际接线柱说明（实物图），如 "-/3"、"接C和B，滑片P在中间"；空串 = 未识别。 */
    val terminals: String = ""
) {
    /** 电源类元件的输出电压：电池组 = 节数 × 1.5V，电源用 [voltage]。 */
    fun sourceVoltage(): Double = when (type) {
        ComponentType.BATTERY_PACK -> batteryCells.coerceIn(1, 16) * 1.5
        else -> voltage
    }

    /** 单刀双掷当前接通的触点节点；位置 1 但 nodeC 未接时为 null（该路断开，不假装接通 B）。 */
    fun spdtConnectedNode(): String? =
        if (spdtPosition == 1) nodeC else nodeB

    /** 当前状态下接入电路的等效电阻；null 表示断路（不导通）。 */
    fun effectiveResistance(): Double? = when (type) {
        ComponentType.RESISTOR, ComponentType.LAMP -> resistance
        // 电动机/电铃/电阻箱：等效电阻（电阻箱 0Ω 时相当于导线）
        ComponentType.MOTOR, ComponentType.BELL, ComponentType.RESISTANCE_BOX -> resistance
        // LED 简化模型：导通时等效电阻（下限 1Ω 为动态电阻，避免理想零阻短路）；
        // 是否导通由引擎分段求解判定，此处只给导通支路的电阻。
        ComponentType.LED -> resistance.coerceAtLeast(1.0)
        ComponentType.RHEOSTAT -> maxResistance * sliderPosition.coerceIn(0.0, 1.0)
        ComponentType.SWITCH -> if (closed) 0.0 else null
        // 单刀双掷：公共端与当前触点间理想导通（引擎按所选触点支路盖章）
        ComponentType.SPDT_SWITCH -> 0.0
        ComponentType.AMMETER, ComponentType.WIRE -> 0.0
        ComponentType.VOLTMETER -> null // 理想电压表断路
        ComponentType.POWER_SOURCE, ComponentType.BATTERY_PACK -> 0.0 // 内阻忽略（初中模型）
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
