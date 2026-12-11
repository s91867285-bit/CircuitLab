package com.circuitlab.app.ui.lab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.Circuit
import com.circuitlab.app.domain.model.CircuitComponent
import com.circuitlab.app.domain.model.CircuitNode
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.common.EmptyState
import com.circuitlab.app.ui.common.GlassCard
import com.circuitlab.app.ui.common.SectionTitle
import com.circuitlab.app.ui.glass.GlassSlider
import com.circuitlab.app.ui.theme.LabColors

/**
 * 电路实验室骨架（第二阶段编辑器落点）：
 * 第一阶段先用真实计算引擎演示滑动变阻器动态电路——
 * 拖动玻璃滑杆改变滑片位置，引擎实时求解电流/电压，证明模拟非预设动画。
 */
@Composable
fun LabScreen() {
    var slider by remember { mutableFloatStateOf(0.5f) }
    val engine = remember { MnaCircuitEngine() }
    val circuit = Circuit(
        nodes = listOf(CircuitNode("pos"), CircuitNode("mid"), CircuitNode("gnd")),
        components = listOf(
            CircuitComponent("P", ComponentType.POWER_SOURCE, "pos", "gnd", label = "电源", voltage = 6.0),
            CircuitComponent("R1", ComponentType.RESISTOR, "pos", "mid", label = "R1", resistance = 10.0),
            CircuitComponent(
                "RP", ComponentType.RHEOSTAT, "mid", "gnd", label = "滑动变阻器",
                maxResistance = 20.0, sliderPosition = slider.toDouble()
            )
        ),
        groundNodeId = "gnd"
    )
    val solution = engine.solve(circuit)
    val current = solution.results["R1"]?.current ?: 0.0
    val rheostatVoltage = solution.results["RP"]?.voltage ?: 0.0

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionTitle("电路实验室", "自由连接元件将在第二阶段开放；下方为真实引擎动态演示")
        GlassCard(Modifier.fillMaxWidth()) {
            Column {
                Text("动态电路演示", style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
                Spacer(Modifier.height(6.dp))
                Text(
                    "电源 6V · R1=10Ω 与滑动变阻器（0–20Ω）串联。拖动滑杆模拟滑片移动：接入电阻变大，电流变小。",
                    style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary
                )
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("滑片位置", color = LabColors.TextPrimary)
                    Text("${(slider * 100).toInt()}% · 接入 ${(20 * slider).toInt()}Ω", color = LabColors.Primary)
                }
                GlassSlider(slider, 0f..1f, { slider = it }, Modifier.fillMaxWidth().height(42.dp))
                Spacer(Modifier.height(10.dp))
                Text("电路电流 I = ${String.format("%.2f", current)} A", style = MaterialTheme.typography.titleMedium, color = LabColors.Accent)
                Text("变阻器两端电压 U = ${String.format("%.2f", rheostatVoltage)} V", style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
            }
        }
        EmptyState(
            "元件库与自由连接",
            "第二阶段开放：电源、灯泡、电阻、滑动变阻器、开关、电流表、电压表、导线，拖拽连接后由同一引擎实时计算。"
        )
    }
}
