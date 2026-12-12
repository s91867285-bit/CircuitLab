package com.circuitlab.app.domain.engine

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitSolution

/**
 * 电路物理计算引擎接口。
 * 原则：计算不依赖 AI，离线可用、可单测；AI 只负责理解与讲解，
 * 讲解中的数值必须与引擎输出一致（同步动画以引擎结果为准）。
 */
interface CircuitEngine {
    /** 求解电路：各节点电势、各元件电压/电流/功率、故障判断。 */
    fun solve(circuit: Circuit): CircuitSolution
}

/**
 * 求解缓存键：只包含影响 MNA 结果的拓扑与参数（节点、元件类型/接线、
 * 电源电压、等效电阻——滑片位置/开关通断/阻值都已折进等效电阻）。
 * 坐标、标签、额定值、置信度变化不改变求解结果，不进键，
 * 因此拖元件位置、改名等操作不会触发重算。结构化键精确比较，无哈希碰撞风险。
 */
data class CircuitSolveKey(
    val groundNodeId: String,
    val nodeIds: List<String>,
    val components: List<ComponentSolveKey>
) {
    data class ComponentSolveKey(
        val id: String,
        val typeOrdinal: Int,
        val nodeA: String,
        val nodeB: String,
        val nodeC: String?,
        val spdtPosition: Int,
        val voltageBits: Long, // 电源类用 sourceVoltage（电池组节数已折入）
        val ledForwardVoltageBits: Long,
        val resistanceBits: Long // Long.MIN_VALUE 表示断路（等效电阻为 null）
    )
}

fun circuitSolveKey(circuit: Circuit): CircuitSolveKey = CircuitSolveKey(
    groundNodeId = circuit.groundNodeId,
    nodeIds = circuit.nodes.map { it.id },
    components = circuit.components.map { c ->
        CircuitSolveKey.ComponentSolveKey(
            id = c.id,
            typeOrdinal = c.type.ordinal,
            nodeA = c.nodeA,
            nodeB = c.nodeB,
            nodeC = c.nodeC,
            spdtPosition = c.spdtPosition,
            voltageBits = c.sourceVoltage().toRawBits(),
            ledForwardVoltageBits = c.ledForwardVoltage.toRawBits(),
            resistanceBits = c.effectiveResistance()?.toRawBits() ?: Long.MIN_VALUE
        )
    }
)

/**
 * 带 LRU 缓存的引擎包装：拓扑+参数不变直接返回上次结果，不重跑 MNA。
 * 滑杆步进往返、拖位置、页面重组等重复求解全部命中缓存；
 * 参数连续变化时每个新值仍真实求解（不做近似/量化，结果与直算一致）。
 * 线程安全（同步访问），容量小（默认 16）不占内存。
 */
class CachingCircuitEngine(
    private val delegate: CircuitEngine,
    private val capacity: Int = 16
) : CircuitEngine {
    private val cache =
        object : LinkedHashMap<CircuitSolveKey, CircuitSolution>(16, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<CircuitSolveKey, CircuitSolution>?
            ): Boolean = size > capacity.coerceAtLeast(1)
        }

    override fun solve(circuit: Circuit): CircuitSolution {
        val key = circuitSolveKey(circuit)
        synchronized(cache) { cache[key]?.let { return it } }
        val solved = delegate.solve(circuit)
        synchronized(cache) { cache[key] = solved }
        return solved
    }
}

/** 串并联等效电阻工具（讲解步骤中展示化简过程用）。 */
object SeriesParallel {
    fun seriesResistance(resistances: List<Double>): Double = resistances.sum()

    fun parallelResistance(resistances: List<Double>): Double {
        require(resistances.isNotEmpty()) { "至少要有一个电阻" }
        require(resistances.all { it > 0 }) { "电阻要大于 0" }
        return 1.0 / resistances.sumOf { 1.0 / it }
    }

    /** 欧姆定律 I = U / R */
    fun current(voltage: Double, resistance: Double): Double {
        require(resistance > 0) { "电阻要大于 0" }
        return voltage / resistance
    }

    /** 电功率 P = U * I */
    fun power(voltage: Double, current: Double): Double = voltage * current

    /** 电热 Q = I^2 * R * t（焦耳定律） */
    fun heat(current: Double, resistance: Double, seconds: Double): Double =
        current * current * resistance * seconds
}
