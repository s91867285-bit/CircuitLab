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

/** 串并联等效电阻工具（讲解步骤中展示化简过程用）。 */
object SeriesParallel {
    fun seriesResistance(resistances: List<Double>): Double = resistances.sum()

    fun parallelResistance(resistances: List<Double>): Double {
        require(resistances.isNotEmpty()) { "并联电阻不能为空" }
        require(resistances.all { it > 0 }) { "并联电阻必须为正" }
        return 1.0 / resistances.sumOf { 1.0 / it }
    }

    /** 欧姆定律 I = U / R */
    fun current(voltage: Double, resistance: Double): Double {
        require(resistance > 0) { "电阻必须为正" }
        return voltage / resistance
    }

    /** 电功率 P = U * I */
    fun power(voltage: Double, current: Double): Double = voltage * current

    /** 电热 Q = I^2 * R * t（焦耳定律） */
    fun heat(current: Double, resistance: Double, seconds: Double): Double =
        current * current * resistance * seconds
}
