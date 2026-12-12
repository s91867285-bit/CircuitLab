package com.circuitlab.app.ui.circuit.scene

import com.circuitlab.app.domain.model.ComponentType

/**
 * 场景数据结构（V5 渲染管线）：布局/布线/标签全部算完后的不可变快照，
 * 绘制层只读本结构，不再自己算几何。坐标单位 dp（Float），纯 Kotlin 无 Android 依赖。
 */

/** 元件朝向：HORIZONTAL 时 A 端在左、B 端在右；VERTICAL 时 A 端在上、B 端在下。 */
enum class ComponentOrientation { HORIZONTAL, VERTICAL }

/**
 * 导线颜色规则（绘制层把枚举映射到主题色）：
 * 优先级 SELECTED > SHORT_CIRCUIT > ENERGIZED > UNPOWERED，见 [WireRouter.colorRole]。
 */
enum class WireColorRole { UNPOWERED, ENERGIZED, SHORT_CIRCUIT, SELECTED }

/** 场景管线可调参数；默认值即 V5 规格（24dp 网格、标签 12sp）。 */
data class SceneConfig(
    /** 元件中心吸附网格步长 dp。 */
    val gridStepDp: Float = 24f,
    /** A* 布线 lattice 步长 dp（网格步长的一半，端子落在 lattice 上）。 */
    val routeStepDp: Float = 12f,
    /** 元件矩形之间最小净距 dp。 */
    val minComponentGapDp: Float = 36f,
    /** 元件占位矩形（横向）；纵向时宽高互换。端子在长边两端中点。 */
    val componentSize: SceneSize = SceneSize(72f, 48f),
    /** 布线避障净空 dp：导线节点不得进入元件矩形外扩此距离的区域（端子桩除外）。 */
    val obstacleClearanceDp: Float = 6f,
    /** A* 转弯惩罚（等效 dp）：越大越偏好少转弯的路线。 */
    val turnPenaltyDp: Float = 10f,
    /** A* 与已有导线交叉/T 触惩罚（等效 dp）：偏好少跨线，但不禁止。 */
    val crossingPenaltyDp: Float = 24f,
    /** A* 与已有导线叠线行走惩罚（等效 dp）：强烈偏好不叠线。 */
    val overlapPenaltyDp: Float = 72f,
    /** 矩形回路自动整理时回路边距视口边缘的距离 dp（元件中心到边）。 */
    val loopMarginDp: Float = 48f,
    /** 标签与锚点元件的最小间隔 dp。 */
    val labelGapDp: Float = 6f,
    /** 标签固定字号 sp（缩放保持见 [LabelPlacer.fontSizeSpForScale]）。 */
    val labelFontSizeSp: Float = LabelPlacer.FONT_SIZE_SP,
    /** 跨线弧（跳线半圆）半径 dp。 */
    val crossingArcRadiusDp: Float = 7f
)

/** 场景中的一个元件：矩形 + 两端子点。 */
data class SceneComponent(
    val id: String,
    val type: ComponentType,
    val label: String,
    val rect: SceneRect,
    val orientation: ComponentOrientation,
    /** A 端子点（横向在左、纵向在上；电源 A 为正极）。 */
    val terminalA: ScenePoint,
    /** B 端子点（横向在右、纵向在下；电源 B 为负极；单刀双掷 B 为右上触点）。 */
    val terminalB: ScenePoint,
    val selected: Boolean = false,
    /** C 端子点（仅单刀双掷：横向右下触点、纵向下左触点）；其余元件为 null。 */
    val terminalC: ScenePoint? = null
) {
    val center: ScenePoint get() = rect.center
    fun terminal(isA: Boolean): ScenePoint = if (isA) terminalA else terminalB
    /** 按序号取端子点（0=A、1=B、2=C；C 不存在时回退 B，调用方应先判类型）。 */
    fun terminal(index: Int): ScenePoint = when (index) {
        0 -> terminalA
        2 -> terminalC ?: terminalB
        else -> terminalB
    }
}

/**
 * 跨线弧标记：在 [point] 处本导线以半圆弧跳过 [underWireId]（两线不同电位、不相连）。
 * 弧的开口方向由绘制层按本导线在该点的走向决定，半径 [radiusDp]。
 */
data class CrossingArc(
    val point: ScenePoint,
    val overWireId: String,
    val underWireId: String,
    val radiusDp: Float
)

/** 场景中的一条导线：正交折线 + 跨线弧 + 颜色角色 + 电流（无求解结果时为 null）。 */
data class SceneWire(
    val id: String,
    val fromComponentId: String,
    val fromTerminalA: Boolean,
    val toComponentId: String,
    val toTerminalA: Boolean,
    /** 端子序号（0=A、1=B、2=C）；布尔字段为兼容保留。 */
    val fromTerminalIndex: Int = if (fromTerminalA) 0 else 1,
    val toTerminalIndex: Int = if (toTerminalA) 0 else 1,
    /** 等电位网络 id（同一网络的导线交叉是节点，不同网络交叉是跨线弧）。 */
    val netId: String,
    /** 正交折线顶点（相邻段必为水平或垂直），首尾即两端子点。 */
    val points: List<ScenePoint>,
    val crossings: List<CrossingArc> = emptyList(),
    val colorRole: WireColorRole = WireColorRole.UNPOWERED,
    /** 导线电流 A（方向 from -> to）；无求解结果/短路时为 null。 */
    val current: Double? = null,
    val selected: Boolean = false
)

/**
 * 连接节点（实心圆点）：仅当 ≥3 条线在此汇合时生成。
 * [branchCount] 计数口径：每条在此结束的导线计 1、每条穿过的导线计 2、
 * 若该点是元件端子再加元件引线 1（故端子接 2 条导线即为节点，接 1 条不是）。
 */
data class SceneJunction(
    val point: ScenePoint,
    val netId: String,
    val branchCount: Int
)

/**
 * 已放置的标签：矩形保证在视口内、且与元件/导线/其它标签零重叠。
 * 标签被推远时带引线（[leaderStart] 锚点边缘 -> [leaderEnd] 标签边缘），近处为 null。
 */
data class SceneLabel(
    val componentId: String,
    val text: String,
    val rect: SceneRect,
    val anchorPoint: ScenePoint,
    val leaderStart: ScenePoint? = null,
    val leaderEnd: ScenePoint? = null,
    val fontSizeSp: Float = LabelPlacer.FONT_SIZE_SP
)

/**
 * 完整场景快照。[unplacedLabelIds] 为实在放不下而省略的标签（宁可省略也不重叠）；
 * [bounds] 为视口与全部几何的并集包围盒。
 */
data class CircuitScene(
    val viewport: SceneRect,
    val components: List<SceneComponent>,
    val wires: List<SceneWire>,
    val labels: List<SceneLabel>,
    val junctions: List<SceneJunction>,
    val unplacedLabelIds: List<String> = emptyList(),
    val bounds: SceneRect = viewport
) {
    fun component(id: String): SceneComponent? = components.firstOrNull { it.id == id }
    fun wire(id: String): SceneWire? = wires.firstOrNull { it.id == id }
    fun labelFor(componentId: String): SceneLabel? = labels.firstOrNull { it.componentId == componentId }
    /** 全部跨线弧（各导线自带标记的汇总）。 */
    val crossings: List<CrossingArc> get() = wires.flatMap { it.crossings }

    companion object {
        fun empty(viewport: SceneRect): CircuitScene =
            CircuitScene(viewport, emptyList(), emptyList(), emptyList(), emptyList(), bounds = viewport)
    }
}
