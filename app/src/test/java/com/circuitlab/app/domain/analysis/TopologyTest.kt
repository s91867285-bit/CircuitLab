package com.circuitlab.app.domain.analysis

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** V15 画布串并联标识：分类随拓扑实时变化，没接通不硬判。 */
class TopologyTest {

    private fun placed(id: String, type: ComponentType, label: String) =
        PlacedComponent(id = id, type = type, x = 0.5f, y = 0.5f, label = label)

    private fun wire(id: String, from: String, fromA: Boolean, to: String, toA: Boolean) =
        WireLink(id, from, fromA, to, toA)

    private val source = placed("P", ComponentType.POWER_SOURCE, "电源")
    private val r1 = placed("R1", ComponentType.RESISTOR, "R1")
    private val r2 = placed("R2", ComponentType.RESISTOR, "R2")
    private val r3 = placed("R3", ComponentType.RESISTOR, "R3")

    @Test fun seriesParallelMixedIncomplete() {
        val series = EditorState(
            listOf(source, r1, r2),
            listOf(
                wire("w1", "P", true, "R1", true),
                wire("w2", "R1", false, "R2", true),
                wire("w3", "R2", false, "P", false)
            )
        )
        assertEquals(
            CircuitTopology.SERIES,
            DynamicAnalyzer.classifyTopology(series.toCircuit()).kind
        )

        val parallel = EditorState(
            listOf(source, r1, r2),
            listOf(
                wire("w1", "P", true, "R1", true),
                wire("w2", "P", true, "R2", true),
                wire("w3", "R1", false, "P", false),
                wire("w4", "R2", false, "P", false)
            )
        )
        val par = DynamicAnalyzer.classifyTopology(parallel.toCircuit())
        assertEquals(CircuitTopology.PARALLEL, par.kind)
        assertTrue(par.parallelGroups.any { it.containsAll(listOf("R1", "R2")) })

        // R1 与 R2 并联后整体与 R3 串联 = 混联
        val mixed = EditorState(
            listOf(source, r1, r2, r3),
            listOf(
                wire("w1", "P", true, "R3", true),
                wire("w2", "R3", false, "R1", true),
                wire("w3", "R3", false, "R2", true),
                wire("w4", "R1", false, "P", false),
                wire("w5", "R2", false, "P", false)
            )
        )
        val mix = DynamicAnalyzer.classifyTopology(mixed.toCircuit())
        assertEquals(CircuitTopology.MIXED, mix.kind)
        assertTrue(mix.parallelGroups.any { it.containsAll(listOf("R1", "R2")) })

        val incomplete = EditorState(
            listOf(source, r1),
            listOf(wire("w1", "P", true, "R1", true))
        )
        assertEquals(
            CircuitTopology.INCOMPLETE,
            DynamicAnalyzer.classifyTopology(incomplete.toCircuit()).kind
        )
        assertEquals(
            CircuitTopology.NONE,
            DynamicAnalyzer.classifyTopology(EditorState().toCircuit()).kind
        )
    }
}
