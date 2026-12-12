package com.circuitlab.app.domain.engine

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitFault
import com.circuitlab.app.domain.model.CircuitSolution
import com.circuitlab.app.domain.model.ComponentResult
import com.circuitlab.app.domain.model.ComponentType
import kotlin.math.abs

/**
 * 节点电压法（改进节点法 MNA）求解器：真实按连接关系计算，不做预设动画。
 * 支持：电源（理想电压源）、电阻/灯泡/滑动变阻器、开关、电流表、电压表、导线，
 * 任意串并联混合与多开关电路。
 * 故障：电源被零电阻回路短路 -> SHORT_CIRCUIT；无通路 -> 各支路电流为 0（OPEN 提示由上层结合开关状态判断）；
 * 无电源 -> NO_POWER_SOURCE。奇异矩阵（悬空子电路）按断路处理，电势记 0。
 */
class MnaCircuitEngine : CircuitEngine {

    override fun solve(circuit: Circuit): CircuitSolution {
        val sources = circuit.components.filter { it.type == ComponentType.POWER_SOURCE }
        if (sources.isEmpty()) {
            return CircuitSolution(emptyMap(), emptyMap(), CircuitFault.NO_POWER_SOURCE, "电路里没有电源，没有推动电荷的劲儿，就没有电流")
        }
        // 短路预检：电源两端被零电阻通路直接连通
        if (sources.any { isShorted(circuit, it.nodeA, it.nodeB) }) {
            return CircuitSolution(emptyMap(), emptyMap(), CircuitFault.SHORT_CIRCUIT, "电源被短路了：电流太大了，会烧坏电源，先断开开关")
        }

        val nodeIds = circuit.nodes.map { it.id }.filter { it != circuit.groundNodeId }
        val nodeIndex = nodeIds.withIndex().associate { (i, id) -> id to i }
        val n = nodeIds.size
        val m = sources.size
        val size = n + m
        if (size == 0) return CircuitSolution(mapOf(circuit.groundNodeId to 0.0), emptyMap())

        val a = Array(size) { DoubleArray(size) }
        val b = DoubleArray(size)

        fun idx(node: String): Int? = nodeIndex[node] // null = 地

        // 电导支路
        for (c in circuit.components) {
            if (c.type == ComponentType.POWER_SOURCE) continue
            val r = c.effectiveResistance() ?: continue // 断路支路不参与
            val g = if (r <= 1e-9) 1e9 else 1.0 / r // 理想导线/电流表用大电导近似
            val i = idx(c.nodeA); val j = idx(c.nodeB)
            if (i != null) a[i][i] += g
            if (j != null) a[j][j] += g
            if (i != null && j != null) { a[i][j] -= g; a[j][i] -= g }
        }
        // 电压源支路（约定电源 nodeA 为正极，V(A)-V(B)=voltage）
        sources.forEachIndexed { k, s ->
            val row = n + k
            val i = idx(s.nodeA); val j = idx(s.nodeB)
            if (i != null) { a[i][row] += 1.0; a[row][i] += 1.0 }
            if (j != null) { a[j][row] -= 1.0; a[row][j] -= 1.0 }
            b[row] = s.voltage
        }

        val x = gaussianSolve(a, b)
            ?: return CircuitSolution(emptyMap(), emptyMap(), CircuitFault.UNSUPPORTED, "接法有点乱，我算不出来，检查一下有没有没接上的线头")

        val nodeVoltages = HashMap<String, Double>()
        nodeVoltages[circuit.groundNodeId] = 0.0
        nodeIds.forEachIndexed { i, id -> nodeVoltages[id] = clean(x[i]) }
        fun v(node: String) = nodeVoltages[node] ?: 0.0

        val sourceIndex = HashMap<String, Int>(sources.size * 2)
        sources.forEachIndexed { k, src -> sourceIndex[src.id] = k }
        val results = HashMap<String, ComponentResult>()
        for (c in circuit.components) {
            val voltage = v(c.nodeA) - v(c.nodeB)
            val current = when (c.type) {
                ComponentType.POWER_SOURCE -> {
                    val k = sourceIndex[c.id] ?: 0
                    -x[n + k] // MNA 电源电流方向与供电方向相反，取负为输出电流
                }
                ComponentType.VOLTMETER -> 0.0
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
            nodeVoltages, results,
            fault = if (anyCurrent) CircuitFault.NONE else CircuitFault.OPEN_CIRCUIT,
            message = if (anyCurrent) "" else "电路还没连成一圈（开关没合上，或者有地方断开了）"
        )
    }

    /** BFS：两节点间是否存在全零电阻通路（导线/闭合开关/电流表）。 */
    private fun isShorted(circuit: Circuit, start: String, target: String): Boolean {
        if (start == target) return true
        val visited = HashSet<String>(); val queue = ArrayDeque<String>()
        queue.add(start); visited.add(start)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (c in circuit.components) {
                if (c.type == ComponentType.POWER_SOURCE) continue
                val r = c.effectiveResistance() ?: continue
                if (r > 1e-9) continue
                val next = when (cur) { c.nodeA -> c.nodeB; c.nodeB -> c.nodeA; else -> null } ?: continue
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
}
