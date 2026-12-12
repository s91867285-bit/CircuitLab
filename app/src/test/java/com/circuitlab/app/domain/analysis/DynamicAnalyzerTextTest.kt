package com.circuitlab.app.domain.analysis

import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * L16 文案修复：元件名已含类型词时，生成句子不得再重复前缀
 * （「电源电压 6V」，不是「电源电源电压 6V」）。
 * 覆盖 label 为「电源」「电源1」「E」三种情况，并顺带核开关/电表。
 */
class DynamicAnalyzerTextTest {

    private fun circuitWithPowerLabel(label: String): Circuit = Circuit(
        nodes = listOf(CircuitNode("pos"), CircuitNode("gnd")),
        components = listOf(
            CircuitComponent(
                "P", ComponentType.POWER_SOURCE, "pos", "gnd",
                label = label, voltage = 6.0
            ),
            CircuitComponent(
                "R1", ComponentType.RESISTOR, "pos", "gnd",
                label = "R1", resistance = 10.0
            )
        ),
        groundNodeId = "gnd"
    )

    @Test fun powerLabelIsTypeWordNotDuplicated() {
        val lines = DynamicAnalyzer.analyzeStructure(circuitWithPowerLabel("电源"))
        assertTrue(lines.any { it.contains("电源电压 6V") })
        assertFalse(lines.any { it.contains("电源电源") })
    }

    @Test fun powerLabelWithNumberNotDuplicated() {
        val lines = DynamicAnalyzer.analyzeStructure(circuitWithPowerLabel("电源1"))
        assertTrue(lines.any { it.contains("电源1电压 6V") })
        assertFalse(lines.any { it.contains("电源电源1") })
    }

    @Test fun powerLabelWithoutTypeWordGetsPrefix() {
        val lines = DynamicAnalyzer.analyzeStructure(circuitWithPowerLabel("E"))
        assertTrue(lines.any { it.contains("电源E电压 6V") })
        assertFalse(lines.any { it.contains("电源电源") })
    }

    @Test fun switchAndMeterLabelsNotDuplicated() {
        val circuit = Circuit(
            nodes = listOf(CircuitNode("pos"), CircuitNode("mid"), CircuitNode("gnd")),
            components = listOf(
                CircuitComponent(
                    "P", ComponentType.POWER_SOURCE, "pos", "gnd",
                    label = "电源", voltage = 6.0
                ),
                CircuitComponent(
                    "S", ComponentType.SWITCH, "pos", "mid",
                    label = "开关", closed = true
                ),
                CircuitComponent(
                    "A", ComponentType.AMMETER, "mid", "gnd", label = "电流表1"
                )
            ),
            groundNodeId = "gnd"
        )
        val lines = DynamicAnalyzer.analyzeStructure(circuit)
        assertTrue(lines.any { it.contains("开关已闭合") || it.contains("开关闭合") })
        assertFalse(lines.any { it.contains("开关开关") })
        assertFalse(lines.any { it.contains("电流表电流表") })
    }
}
