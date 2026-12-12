package com.circuitlab.app.domain.engine

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentResult
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.domain.model.isSource
import kotlin.math.abs

/**
 * 节点电压法（改进节点法 MNA）求解器：真实按连接关系计算，不做预设动画。
 * 支持：电源/电池组（理想电压源）、电阻/灯泡/滑动变阻器、电动机/电铃/电阻箱
 * （等效电阻）、开关、单刀双掷开关（三端，公共端接通两路之一）、LED（见下）、
 * 电流表、电压表、导线，任意串并联混合与多开关电路。
 * 故障：电源被零电阻回路短路 -> SHORT_CIRCUIT；无通路 -> 各支路电流为 0（OPEN 提示由上层结合开关状态判断）；
 * 无电源 -> NO_POWER_SOURCE。奇异矩阵（悬空子电路）按断路处理，电势记 0。
 *
 * LED 简化模型（界面注明）：正向导通电压 Vf（约 2V）+ 等效电阻 R 的分段线性模型，
 * 即导通时 I=(U-Vf)/R（U 为 A->B 电压），U<=Vf 或反向时截止 I=0。
 * 实现：分段迭代——先假设全部 LED 导通，按「Vf 电压源串联 R」线性化盖章求解，
 * 再逐个核对导通电流是否 >=0、截止 LED 两端电压是否 >Vf，不一致的翻转状态重解，
 * 直到状态自洽（上限 20 轮；状态振荡时停在当前轮并把 LED 电流钳到 >=0，不编造数值）。
 * 取舍：不做指数 I-V 曲线/温度效应，初中阶段只需单向导通与导通压降的概念；
 * 等效电阻下限 1Ω（动态电阻），避免 LED 直连电源时理想零阻短路。
 */
class MnaCircuitEngine : CircuitEngine {

    override fun solve(circuit: Circuit): CircuitSolution {
        val sources = circuit.components.filter { it.type.isSource }
        if (sources.isEmpty()) {
            return CircuitSolution(emptyMap(), emptyMap(), CircuitFault.NO_POWER_SOURCE, "电路中没有电源，无法形成电流")
        }
        // 短路预检：电源两端被零电阻通路直接连通
        if (sources.any { isShorted(circuit, it.nodeA, it.nodeB) }) {
            return CircuitSolution(emptyMap(), emptyMap(), CircuitFault.SHORT_CIRCUIT, "电源短路：电流过大，可能损坏电源，请先断开开关")
        }

        val leds = circuit.components.filter { it.type == ComponentType.LED }
        // LED 分段迭代：ledOn 为当前假设导通的 LED id 集合
        var ledOn: Set<String> = leds.map { it.id }.toSet()
        val visited = HashSet<Set<String>>()
        var linear: LinearSolution? = null
        var rounds = 0
        while (true) {
            linear = solveLinear(circuit, sources, ledOn)
                ?: return CircuitSolution(emptyMap(), emptyMap(), CircuitFault.UNSUPPORTED, "当前连接关系无法求解，请检查是否存在未连接的端子")
            if (leds.isEmpty()) break
            val desired = leds.filter { led ->
                val v = linear.voltageOf(led.nodeA) - linear.voltageOf(led.nodeB)
                val r = led.effectiveResistance() ?: 1.0
                if (led.id in ledOn) (v - led.ledForwardVoltage) / r >= -1e-9
                else v > led.ledForwardVoltage + 1e-9
            }.map { it.id }.toSet()
            if (desired == ledOn) break
            if (!visited.add(desired) || ++rounds >= 20) break // 振荡/超限：停在当前轮
            ledOn = desired
        }
        val sol = linear ?: return CircuitSolution(
            emptyMap(), emptyMap(), CircuitFault.UNSUPPORTED, "当前连接关系无法求解，请检查是否存在未连接的端子"
        )

        val sourceIndex = HashMap<String, Int>(sources.size * 2)
        sources.forEachIndexed { k, src -> sourceIndex[src.id] = k }
        val results = HashMap<String, ComponentResult>()
        for (c in circuit.components) {
            // 单刀双掷电压取公共端与当前触点之间；触点未接（nodeC 为空）时取 A-B 并记电流 0
            val otherNode = if (c.type == ComponentType.SPDT_SWITCH) {
                c.spdtConnectedNode() ?: c.nodeB
            } else c.nodeB
            val voltage = sol.voltageOf(c.nodeA) - sol.voltageOf(otherNode)
            val current = when {
                c.type.isSource -> {
                    val k = sourceIndex[c.id] ?: 0
                    -sol.sourceCurrents[k] // MNA 电源电流方向与供电方向相反，取负为输出电流
                }
                c.type == ComponentType.VOLTMETER -> 0.0
                c.type == ComponentType.LED -> {
                    if (c.id in ledOn) {
                        val r = c.effectiveResistance() ?: 1.0
                        ((voltage - c.ledForwardVoltage) / r).coerceAtLeast(0.0)
                    } else 0.0
                }
                c.type == ComponentType.SPDT_SWITCH -> {
                    // 支路按 1e-6Ω 小电阻盖章（见 solveLinear），电流由其两端微小压降反推
                    if (c.spdtConnectedNode() == null) 0.0 else voltage * SPDT_CONDUCTANCE
                }
                else -> {
                    val r = c.effectiveResistance()
                    when {
                        r == null -> 0.0
                        r <= 1e-9 -> voltage * 1e9 // 近似，UI 层对导线不展示电流数值
                        else -> voltage / r
                    }
                }
            }
            results[c.id] = ComponentResult(c.id, clean(voltage), clean(current), clean(voltage * current))
        }
        val anyCurrent = results.values.any {
            abs(it.current) > 1e-9 && it.componentId !in sourceIndex
        }
        return CircuitSolution(
            sol.nodeVoltages, results,
            fault = if (anyCurrent) CircuitFault.NONE else CircuitFault.OPEN_CIRCUIT,
            message = if (anyCurrent) "" else "电路未构成闭合回路（开关未闭合或存在断开处）"
        )
    }

    /** 线性化子问题的一次解：节点电势 + 各电压源的 MNA 电流未知量。 */
    private class LinearSolution(
        val nodeVoltages: Map<String, Double>,
        val sourceCurrents: DoubleArray
    ) {
        fun voltageOf(node: String): Double = nodeVoltages[node] ?: 0.0
    }

    /**
     * 给定 LED 导通状态后的线性 MNA 求解。
     * 导通 LED 盖章：电导 g=1/R 入矩阵，右端注入 g*Vf（A 端 +、B 端 -），
     * 等价于 Vf 电压源与 R 串联；截止 LED 不盖章（断路）。
     * 单刀双掷只盖章公共端到当前触点的一条支路，电导取 1e6（1e-6Ω），
     * 使其电流可由压降反推且不破坏矩阵条件数（与导线 1e9 同量级处理）。
     */
    private fun solveLinear(
        circuit: Circuit,
        sources: List<CircuitComponent>,
        ledOn: Set<String>
    ): LinearSolution? {
        val allNodeIds = (circuit.nodes.map { it.id } +
            circuit.components.mapNotNull { it.nodeC }).distinct()
        val nodeIds = allNodeIds.filter { it != circuit.groundNodeId }
        val nodeIndex = nodeIds.withIndex().associate { (i, id) -> id to i }
        val n = nodeIds.size
        val m = sources.size
        val size = n + m
        if (size == 0) {
            return LinearSolution(mapOf(circuit.groundNodeId to 0.0), DoubleArray(m))
        }

        val a = Array(size) { DoubleArray(size) }
        val b = DoubleArray(size)

        fun idx(node: String): Int? = nodeIndex[node] // null = 地

        fun stampConductance(nodeX: String, nodeY: String, g: Double) {
            val i = idx(nodeX); val j = idx(nodeY)
            if (i != null) a[i][i] += g
            if (j != null) a[j][j] += g
            if (i != null && j != null) { a[i][j] -= g; a[j][i] -= g }
        }

        // 电导支路
        for (c in circuit.components) {
            if (c.type.isSource) continue
            when (c.type) {
                ComponentType.LED -> {
                    if (c.id !in ledOn) continue // 截止：断路
                    val r = c.effectiveResistance() ?: continue
                    val g = 1.0 / r
                    stampConductance(c.nodeA, c.nodeB, g)
                    idx(c.nodeA)?.let { b[it] += g * c.ledForwardVoltage }
                    idx(c.nodeB)?.let { b[it] -= g * c.ledForwardVoltage }
                }
                ComponentType.SPDT_SWITCH -> {
                    val target = c.spdtConnectedNode() ?: continue // 该路触点未接线
                    stampConductance(c.nodeA, target, SPDT_CONDUCTANCE)
                }
                else -> {
                    val r = c.effectiveResistance() ?: continue // 断路支路不参与
                    val g = if (r <= 1e-9) 1e9 else 1.0 / r // 理想导线/电流表用大电导近似
                    stampConductance(c.nodeA, c.nodeB, g)
                }
            }
        }
        // 电压源支路（约定电源 nodeA 为正极，V(A)-V(B)=sourceVoltage；电池组为节数×1.5V）
        sources.forEachIndexed { k, s ->
            val row = n + k
            val i = idx(s.nodeA); val j = idx(s.nodeB)
            if (i != null) { a[i][row] += 1.0; a[row][i] += 1.0 }
            if (j != null) { a[j][row] -= 1.0; a[row][j] -= 1.0 }
            b[row] = s.sourceVoltage()
        }

        val x = gaussianSolve(a, b) ?: return null
        val nodeVoltages = HashMap<String, Double>()
        nodeVoltages[circuit.groundNodeId] = 0.0
        nodeIds.forEachIndexed { i, id -> nodeVoltages[id] = clean(x[i]) }
        return LinearSolution(nodeVoltages, DoubleArray(m) { k -> x[n + k] })
    }

    /** BFS：两节点间是否存在全零电阻通路（导线/闭合开关/单刀双掷当前路/电流表/0Ω电阻箱）。 */
    private fun isShorted(circuit: Circuit, start: String, target: String): Boolean {
        if (start == target) return true
        val visited = HashSet<String>(); val queue = ArrayDeque<String>()
        queue.add(start); visited.add(start)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (c in circuit.components) {
                if (c.type.isSource) continue
                val r = c.effectiveResistance() ?: continue
                if (r > 1e-9) continue
                // 单刀双掷只有公共端—当前触点这一条零阻支路，另一路不通
                val endX = c.nodeA
                val endY = if (c.type == ComponentType.SPDT_SWITCH) {
                    c.spdtConnectedNode() ?: continue
                } else c.nodeB
                val next = when (cur) { endX -> endY; endY -> endX; else -> null } ?: continue
                if (next == target) return true
                if (visited.add(next)) queue.add(next)
            }
        }
        return false
    }

    private fun gaussianSolve(aIn: Array<DoubleArray>, bIn: DoubleArray): DoubleArray? {
        val n = bIn.size
        val a = Array(n) { i -> aIn[i].copyOf() }
        val b = bIn.copyOf()
        for (col in 0 until n) {
            var pivot = col
            for (r in col + 1 until n) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            if (abs(a[pivot][col]) < 1e-12) {
                // 悬空节点：方程退化，置为 V=0 继续（断路子电路电势无定义，记 0）
                a[col].fill(0.0); a[col][col] = 1.0; b[col] = 0.0
                continue
            }
            if (pivot != col) {
                val ta = a[col]; a[col] = a[pivot]; a[pivot] = ta
                val tb = b[col]; b[col] = b[pivot]; b[pivot] = tb
            }
            for (r in col + 1 until n) {
                val f = a[r][col] / a[col][col]
                if (f == 0.0) continue
                for (c in col until n) a[r][c] -= f * a[col][c]
                b[r] -= f * b[col]
            }
        }
        val x = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var sum = b[i]
            for (c in i + 1 until n) sum -= a[i][c] * x[c]
            x[i] = if (abs(a[i][i]) < 1e-12) 0.0 else sum / a[i][i]
        }
        return x
    }

    private fun clean(v: Double): Double = if (abs(v) < 1e-12) 0.0 else v

    private companion object {
        /** 单刀双掷支路电导（等效 1e-6Ω）：压降微小但可反推电流。 */
        const val SPDT_CONDUCTANCE = 1e6
    }
}
