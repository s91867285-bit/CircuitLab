package com.circuitlab.app.domain.model

/**
 * 电流方向的唯一换算入口（精修 L02）：把引擎 [ComponentResult.current] 统一成
 * 「元件内部 A 端 -> B 端为正」的有符号电流。
 *
 * 例外集中在此：[MnaCircuitEngine] 对电源返回的是**输出电流**
 * （正 = 从 A 端/正极流出到外电路），与 [ComponentResult] 注释的
 * 「nodeA -> nodeB 为正」相反；其余元件结果电流本身即 A->B 为正。
 * 因此电源取负、其余原样。画布粒子、scene 导线电流、分析文案凡需方向
 * 一律调本函数，不得再各处手工特判（旧画布 wireCurrent 漏特判导致
 * 电源端箭头反向，见 P0 复现报告 L02）。
 *
 * 不改变引擎与 [ComponentResult] 的数值/符号；无结果或非有限值返回 0.0。
 */
fun currentFromAToB(type: ComponentType, result: ComponentResult?): Double {
    val i = result?.current ?: return 0.0
    if (!i.isFinite()) return 0.0
    return if (type == ComponentType.POWER_SOURCE) -i else i
}

/** [currentFromAToB] 的元件重载（画布/分析文案持有 [CircuitComponent] 时用）。 */
fun currentFromAToB(component: CircuitComponent, result: ComponentResult?): Double =
    currentFromAToB(component.type, result)
