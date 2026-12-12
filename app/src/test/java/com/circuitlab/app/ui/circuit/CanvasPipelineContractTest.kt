package com.circuitlab.app.ui.circuit

import com.circuitlab.app.domain.engine.MnaCircuitEngine
import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.circuit.scene.CircuitScene
import com.circuitlab.app.ui.circuit.scene.CircuitSceneBuilder
import com.circuitlab.app.ui.circuit.scene.SceneFixtures
import com.circuitlab.app.ui.circuit.scene.SceneLayoutMode
import com.circuitlab.app.ui.circuit.scene.ScenePoint
import com.circuitlab.app.ui.circuit.scene.SceneRect
import com.circuitlab.app.ui.circuit.scene.WireColorRole
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * P0 画布管线契约测试（精修文档 §5 P0 / §6.1）。
 *
 * 背景：V5 的 scene 管线（LayoutEngine/WireRouter/LabelPlacer/CircuitSceneBuilder）
 * 本身正确，但旧 CircuitCanvas 一行未调用它，仍用旧几何/旧电流方向逻辑，
 * 所以实机截图出现导线穿元件（L01）、电源端箭头反（L02）、电压表支路有电流（L03）、
 * 适应视图裁标签（L05）。本文件的 4 个场景断言对 CircuitScene 输出成立（绿），
 * 第 5 个静态断言检查画布源码确实消费该管线——旧画布上它为红，P1 接入后转绿，
 * 之后作为防回归护栏保留（旧几何符号不得回潮）。
 *
 * 示例电路与实验室 defaultDemo 一致：6V 电源 + S1 + A1 + 灯泡(12Ω) + RP1(接入10Ω)
 * 串联，V1 并联在 RP1 两端；回路电流 I = 6 / (12 + 10) ≈ 0.2727A。
 */
class CanvasPipelineContractTest {

    private val engine = MnaCircuitEngine()
    private val viewport = SceneFixtures.VIEWPORT

    /** 示例电路（位置故意给得随意，RECTANGULAR_LOOP 必须自己排好）。 */
    private fun demoState() = EditorState(
        components = listOf(
            PlacedComponent("c1", ComponentType.POWER_SOURCE, 0.5f, 0.5f, label = "电源", voltage = 6.0),
            PlacedComponent("c2", ComponentType.SWITCH, 0.52f, 0.48f, label = "S1", closed = true),
            PlacedComponent("c3", ComponentType.AMMETER, 0.48f, 0.52f, label = "A1"),
            PlacedComponent(
                "c4", ComponentType.LAMP, 0.55f, 0.45f, label = "L1",
                resistance = 12.0, ratedVoltage = 6.0, ratedPower = 3.0
            ),
            PlacedComponent(
                "c5", ComponentType.RHEOSTAT, 0.45f, 0.55f, label = "RP1",
                sliderPosition = 0.5, maxResistance = 20.0
            ),
            PlacedComponent("c6", ComponentType.VOLTMETER, 0.5f, 0.6f, label = "V1")
        ),
        wires = listOf(
            WireLink("w1", "c1", true, "c2", true),   // 电源正极(A) -> S1
            WireLink("w2", "c2", false, "c3", true),  // S1 -> A1
            WireLink("w3", "c3", false, "c4", true),  // A1 -> 灯泡
            WireLink("w4", "c4", false, "c5", false), // 灯泡 -> RP1.B
            WireLink("w5", "c5", true, "c1", false),  // RP1.A -> 电源负极(B)
            WireLink("w6", "c6", true, "c5", true),   // V1.A -> RP1.A
            WireLink("w7", "c6", false, "c5", false)  // V1.B -> RP1.B
        )
    )

    private fun demoScene(): CircuitScene {
        val state = demoState()
        val solution = engine.solve(state.toCircuit())
        return CircuitSceneBuilder.build(
            state, viewport, solution, SceneLayoutMode.RECTANGULAR_LOOP
        )
    }

    /**
     * ① L02：以电源为 from 端的导线（w1，电源正极 -> S1）方向与回路一致。
     * SceneWire.current 方向为 from -> to，正值即电流自电源正极流向外电路；
     * 且整条串联回路 w1..w5 同号（旧 wireCurrent 对电源取反，w1 与其余反向）。
     */
    @Test fun powerFromWireDirectionMatchesLoop() {
        val scene = demoScene()
        val expected = 6.0 / 22.0
        val w1 = scene.wire("w1")!!
        assertTrue("w1 应有电流值", w1.current != null)
        assertTrue(
            "电源正极出发的导线电流应为正（正极->外电路），实际 ${w1.current}",
            w1.current!! > 0.0
        )
        assertTrue(
            "w1 电流应约等于回路电流 $expected，实际 ${w1.current}",
            abs(w1.current!! - expected) < 1e-5
        )
        for (id in listOf("w1", "w2", "w3", "w4", "w5")) {
            val i = scene.wire(id)!!.current!!
            assertTrue("回路导线 $id 方向应与整条回路一致（同为正），实际 $i", i > 0.0)
            assertTrue("回路导线 $id 电流应约 $expected，实际 $i", abs(i - expected) < 1e-5)
        }
    }

    /**
     * ② L03：理想电压表支路电流为 0。w6/w7 的 |I| < 1e-6 且未通电色，
     * 绘制层据此不画粒子/箭头（旧 wireCurrent 把 RP1 全电流赋给电压表引线）。
     */
    @Test fun voltmeterBranchCarriesNoCurrent() {
        val scene = demoScene()
        for (id in listOf("w6", "w7")) {
            val w = scene.wire(id)!!
            assertTrue("电压表支路 $id 应有电流值（0）", w.current != null)
            assertTrue(
                "电压表支路 $id |I| 应 < 1e-6，实际 ${w.current}",
                abs(w.current!!) < 1e-6
            )
            assertTrue(
                "电压表支路 $id 应为未通电色，实际 ${w.colorRole}",
                w.colorRole == WireColorRole.UNPOWERED
            )
        }
    }

    /**
     * ③ L05：适应视图包围盒（scene.bounds）包含全部标签（及元件、导线折线），
     * 标签全部在视口内。旧适应视图只取元件中心 + 固定余量，标签被边缘裁切。
     */
    @Test fun fitBoundsContainAllLabels() {
        val scene = demoScene()
        assertTrue("示例电路标签不应有放不下的: ${scene.unplacedLabelIds}",
            scene.unplacedLabelIds.isEmpty())
        assertTrue("每个元件都应有标签", scene.labels.size == scene.components.size)
        for (label in scene.labels) {
            assertTrue(
                "标签 ${label.componentId} ${label.rect} 应在 bounds ${scene.bounds} 内",
                scene.bounds.contains(label.rect)
            )
            assertTrue(
                "标签 ${label.componentId} ${label.rect} 应在视口 $viewport 内",
                viewport.contains(label.rect)
            )
        }
        for (c in scene.components) {
            assertTrue("元件 ${c.id} 应在 bounds 内", scene.bounds.contains(c.rect))
        }
        for (w in scene.wires) {
            for (p in w.points) {
                assertTrue(
                    "导线 ${w.id} 折点 $p 应在 bounds ${scene.bounds} 内",
                    p.x >= scene.bounds.left - SceneRect.EPS &&
                        p.x <= scene.bounds.right + SceneRect.EPS &&
                        p.y >= scene.bounds.top - SceneRect.EPS &&
                        p.y <= scene.bounds.bottom + SceneRect.EPS
                )
            }
        }
    }

    /**
     * ④ L01：渲染层输出的导线不与非自身端子元件矩形相交（自身端子元件亦不穿内部，
     * 端子在矩形边上、出线先向外）。旧 manhattanPoints 竖段取中点不避障，穿元件本体。
     */
    @Test fun wiresDoNotCrossComponentRects() {
        val scene = demoScene()
        for (w in scene.wires) {
            for (s in 0 until w.points.size - 1) {
                val a = w.points[s]
                val b = w.points[s + 1]
                assertTrue(
                    "导线 ${w.id} 第 $s 段应正交: $a -> $b",
                    abs(a.x - b.x) <= 0.01f || abs(a.y - b.y) <= 0.01f
                )
                for (c in scene.components) {
                    assertTrue(
                        "导线 ${w.id} 第 $s 段穿过元件 ${c.id} 矩形 ${c.rect}",
                        !segmentCrossesRectInterior(a, b, c.rect)
                    )
                }
            }
        }
    }

    /**
     * ⑤ 静态契约：画布必须消费 CircuitSceneBuilder，且旧几何逻辑不得残留。
     * 旧画布（P0 时）此断言为红——这正是 L01–L06 的总根因；
     * P1 接入后转绿并保留，防止旧逻辑回潮。
     */
    @Test fun canvasConsumesScenePipeline() {
        val source = readCanvasSource()
        assertTrue(
            "CircuitCanvas 必须调用 CircuitSceneBuilder.build（唯一几何/电流来源）",
            source.contains("CircuitSceneBuilder")
        )
        for (legacy in listOf("manhattanPoints", "wireCurrent", "laneOffset", "autoLayoutPositions")) {
            assertTrue(
                "CircuitCanvas 不得残留旧几何逻辑 $legacy（删除而非备用）",
                !source.contains(legacy)
            )
        }
    }

    /** 正交线段是否穿过矩形内部（贴边不算；与 scene 管线判定口径一致）。 */
    private fun segmentCrossesRectInterior(a: ScenePoint, b: ScenePoint, rect: SceneRect): Boolean {
        val eps = SceneRect.EPS
        return if (abs(a.y - b.y) <= eps) {
            val y = a.y
            if (y <= rect.top + eps || y >= rect.bottom - eps) false
            else max(min(a.x, b.x), rect.left) < min(max(a.x, b.x), rect.right) - eps
        } else if (abs(a.x - b.x) <= eps) {
            val x = a.x
            if (x <= rect.left + eps || x >= rect.right - eps) false
            else max(min(a.y, b.y), rect.top) < min(max(a.y, b.y), rect.bottom) - eps
        } else {
            rect.containsStrict(a) || rect.containsStrict(b) ||
                rect.containsStrict(ScenePoint((a.x + b.x) / 2f, (a.y + b.y) / 2f))
        }
    }

    /** 定位 CircuitCanvas.kt 源码（gradle 测试工作目录为 app/，kotlinc 直跑为仓库根）。 */
    private fun readCanvasSource(): String {
        val rel = "java/com/circuitlab/app/ui/circuit/CircuitCanvas.kt"
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            for (candidate in listOf(
                File(dir, "app/src/main/$rel"),
                File(dir, "src/main/$rel")
            )) {
                if (candidate.isFile) return candidate.readText()
            }
            dir = dir.parentFile
        }
        fail("找不到 CircuitCanvas.kt 源码（user.dir=${System.getProperty("user.dir")}）")
        return ""
    }

    /**
     * ⑥ 精修 6.1：示例实验整场景不变量——导线不穿元件、标签两两/与元件/
     * 与导线零重叠且全在视口内、导线段全部水平或垂直（与 6 测试电路同口径）。
     */
    @Test fun demoExperimentSceneInvariants() {
        SceneFixtures.assertSceneInvariants(demoScene())
    }
}
