package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.CircuitFault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 布线：正交 A*、避障、转弯惩罚、跨线弧、节点规则、颜色规则。 */
class WireRouterTest {
    private val bounds = SceneRect(0f, 0f, 384f, 576f)
    private val config = SceneConfig()

    private fun assertOrthogonal(points: List<ScenePoint>) {
        for (s in 0 until points.size - 1) {
            val a = points[s]; val b = points[s + 1]
            assertTrue("段不正交: $a -> $b", abs(a.x - b.x) <= 0.01f || abs(a.y - b.y) <= 0.01f)
        }
    }

    @Test fun straightAndSingleTurnPreferred() {
        // 同高直连：一条直线
        val straight = WireRouter.routeOne(
            WireRouteRequest("w", "n", ScenePoint(48f, 96f), ScenePoint(336f, 96f)),
            emptyList(), emptyList(), bounds, config)
        assertEquals(listOf(ScenePoint(48f, 96f), ScenePoint(336f, 96f)), straight.points)
        // 斜对角无障碍：转弯惩罚下只转一次弯（3 个点）
        val bent = WireRouter.routeOne(
            WireRouteRequest("w", "n", ScenePoint(48f, 96f), ScenePoint(336f, 288f)),
            emptyList(), emptyList(), bounds, config)
        assertOrthogonal(bent.points)
        assertEquals(3, bent.points.size)
    }

    @Test fun avoidsComponentRect() {
        // 正前方挡着一个元件矩形：必须绕开，线段不穿矩形内部
        val obstacle = SceneRect.fromCenter(ScenePoint(192f, 192f), config.componentSize)
        val routed = WireRouter.routeOne(
            WireRouteRequest("w", "n", ScenePoint(48f, 192f), ScenePoint(336f, 192f)),
            listOf(obstacle), emptyList(), bounds, config)
        assertOrthogonal(routed.points)
        assertEquals(ScenePoint(48f, 192f), routed.points.first())
        assertEquals(ScenePoint(336f, 192f), routed.points.last())
        for (s in 0 until routed.points.size - 1) {
            assertTrue("导线穿过元件内部",
                !segmentIntersectsRectInterior(routed.points[s], routed.points[s + 1], obstacle))
        }
        assertTrue("绕障应产生拐点", routed.points.size > 2)
    }

    @Test fun terminalStubExitsOutward() {
        // 端子在元件右边中点：首段必须向右离开，不得贴边竖走穿净空区
        val comp = LayoutEngine.placement("R", ScenePoint(192f, 192f),
            ComponentOrientation.HORIZONTAL, config)
        val routed = WireRouter.routeOne(
            WireRouteRequest("w", "n", comp.terminalB, ScenePoint(192f, 432f)),
            listOf(comp.rect), emptyList(), bounds, config)
        assertOrthogonal(routed.points)
        assertEquals(comp.terminalB, routed.points.first())
        assertTrue("首段应水平向外", routed.points[1].x > comp.terminalB.x &&
            abs(routed.points[1].y - comp.terminalB.y) <= 0.01f)
    }

    @Test fun crossingArcForDifferentNets() {
        // 两条被迫交叉的导线（不同网络）：后布者带跨线弧，先布者不带
        val horizontal = WireRouteRequest("h", "netH", ScenePoint(48f, 192f), ScenePoint(336f, 192f))
        val vertical = WireRouteRequest("v", "netV", ScenePoint(192f, 48f), ScenePoint(192f, 336f))
        // 用障碍墙迫使竖线必须穿过横线高度（绕行代价远高于交叉惩罚时仍会绕，
        // 故这里直接构造已布横线 + 竖线并核对标记逻辑，布线惩罚另有断言）
        val routedH = WireRouter.routeOne(horizontal, emptyList(), emptyList(), bounds, config)
        val routedV = RoutedWire("v", "netV",
            listOf(ScenePoint(192f, 48f), ScenePoint(192f, 336f)))
        val crossings = WireRouter.crossingPoints(routedV.points, routedH.points)
        assertEquals(listOf(ScenePoint(192f, 192f)), crossings)
        // 经 routeAll 顺序布线时，交叉弧只标在后布导线上且指向先布导线
        val both = WireRouter.routeAll(listOf(horizontal, vertical), emptyList(), bounds, config)
        assertTrue(both[0].crossings.isEmpty())
        for (arc in both[1].crossings) {
            assertEquals("v", arc.overWireId)
            assertEquals("h", arc.underWireId)
            assertEquals(config.crossingArcRadiusDp, arc.radiusDp, 0.001f)
        }
        assertOrthogonal(both[1].points)
    }

    @Test fun sameNetCrossingIsJunctionNotArc() {
        // 同网络两线十字交叉：4 条分支 -> 节点；不产生跨线弧
        val a = RoutedWire("a", "net", listOf(ScenePoint(48f, 192f), ScenePoint(336f, 192f)))
        val b = RoutedWire("b", "net", listOf(ScenePoint(192f, 48f), ScenePoint(192f, 336f)))
        val junctions = WireRouter.computeJunctions(listOf(a, b))
        assertEquals(1, junctions.size)
        assertEquals(ScenePoint(192f, 192f), junctions[0].point)
        assertEquals(4, junctions[0].branchCount)
        // 不同网络十字交叉：跨线而非节点
        val bOther = b.copy(netId = "other")
        assertTrue(WireRouter.computeJunctions(listOf(a, bOther)).isEmpty())
    }

    @Test fun junctionOnlyWhenThreeOrMoreMeet() {
        val terminal = ScenePoint(192f, 192f)
        val w1 = RoutedWire("w1", "net", listOf(ScenePoint(48f, 192f), terminal))
        val w2 = RoutedWire("w2", "net", listOf(ScenePoint(336f, 192f), terminal))
        val w3 = RoutedWire("w3", "net", listOf(ScenePoint(192f, 48f), terminal))
        // 端子接 1 条导线：引线+导线=2，不打节点
        assertTrue(WireRouter.computeJunctions(listOf(w1), setOf(terminal)).isEmpty())
        // 端子接 2 条导线：3 条线汇合，打节点
        val two = WireRouter.computeJunctions(listOf(w1, w2), setOf(terminal))
        assertEquals(1, two.size)
        assertEquals(3, two[0].branchCount)
        // 非端子处 3 条导线汇合：打节点
        val three = WireRouter.computeJunctions(listOf(w1, w2, w3))
        assertEquals(1, three.size)
        assertEquals(3, three[0].branchCount)
        // 两条导线端点相接（拐弯式汇合）：不打节点
        assertTrue(WireRouter.computeJunctions(listOf(w1, w2)).isEmpty())
    }

    @Test fun colorRolePriority() {
        assertEquals(WireColorRole.SELECTED,
            WireRouter.colorRole(CircuitFault.SHORT_CIRCUIT, 1.0, selected = true))
        assertEquals(WireColorRole.SHORT_CIRCUIT,
            WireRouter.colorRole(CircuitFault.SHORT_CIRCUIT, 1.0, selected = false))
        assertEquals(WireColorRole.ENERGIZED,
            WireRouter.colorRole(CircuitFault.NONE, 0.6, selected = false))
        assertEquals(WireColorRole.ENERGIZED,
            WireRouter.colorRole(CircuitFault.NONE, -0.6, selected = false))
        assertEquals(WireColorRole.UNPOWERED,
            WireRouter.colorRole(CircuitFault.OPEN_CIRCUIT, 0.0, selected = false))
        assertEquals(WireColorRole.UNPOWERED,
            WireRouter.colorRole(null, null, selected = false))
    }

    @Test fun offLatticeTerminalsStillOrthogonal() {
        // 端子不在 lattice 上（拖动中未吸附）：引出桩保证全程正交，首尾精确
        val from = ScenePoint(50f, 101f)
        val to = ScenePoint(331f, 290f)
        val routed = WireRouter.routeOne(
            WireRouteRequest("w", "n", from, to), emptyList(), emptyList(), bounds, config)
        assertOrthogonal(routed.points)
        assertEquals(from, routed.points.first())
        assertEquals(to, routed.points.last())
    }
}
