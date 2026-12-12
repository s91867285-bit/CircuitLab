package com.circuitlab.app.ui.circuit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 拖放坐标/命中纯函数（修复 D）：不同 scale/pan/density 下屏幕↔世界往返一致、
 * 放置落点中心对准手指、拖动保留抓取偏移且 1:1 跟手、吸附偏移 ≤ 半格、
 * 本体拖动不被端子/滑片热区抢占、命中区 ≥44dp。
 */
class CanvasCoordinatesTest {

    private data class Case(
        val widthPx: Float, val heightPx: Float,
        val density: Float, val scale: Float, val pan: CanvasVec
    )

    private val cases = listOf(
        Case(1080f, 1600f, 3f, 1f, CanvasVec.ZERO),
        Case(1080f, 1600f, 3f, 0.5f, CanvasVec(120f, -80f)),
        Case(1080f, 1600f, 2.625f, 2.5f, CanvasVec(-300f, 240f)),
        Case(720f, 1280f, 2f, 3f, CanvasVec(45f, 90f)),
        Case(1440f, 900f, 3.5f, 0.75f, CanvasVec(-60f, -140f)),
        Case(1000f, 1000f, 1f, 1.6f, CanvasVec(200f, 200f))
    )

    @Test fun screenWorldRoundTrip() {
        val screens = listOf(
            CanvasVec(0f, 0f), CanvasVec(200f, 300f),
            CanvasVec(540f, 800f), CanvasVec(1079f, 1599f)
        )
        for (c in cases) for (screen in screens) {
            val world = CanvasCoordinates.screenToWorldDp(
                screen, c.widthPx, c.heightPx, c.density, c.scale, c.pan
            )
            val back = CanvasCoordinates.worldDpToScreen(
                world, c.widthPx, c.heightPx, c.density, c.scale, c.pan
            )
            assertEquals(screen.x, back.x, 0.01f)
            assertEquals(screen.y, back.y, 0.01f)
        }
    }

    @Test fun screenNormalizedRoundTrip() {
        for (c in cases) {
            val normalized = CanvasVec(0.23f, 0.71f)
            val screen = CanvasCoordinates.normalizedToScreen(
                normalized, c.widthPx, c.heightPx, c.scale, c.pan
            )
            val back = CanvasCoordinates.screenToNormalized(
                screen, c.widthPx, c.heightPx, c.scale, c.pan
            )
            assertEquals(normalized.x, back.x, 0.0001f)
            assertEquals(normalized.y, back.y, 0.0001f)
        }
    }

    @Test fun placementCenterAlignsFinger() {
        // 落点世界坐标经相机正变换回屏幕，必须与手指位置重合（中心对准手指）
        for (c in cases) {
            val finger = CanvasVec(c.widthPx * 0.37f, c.heightPx * 0.62f)
            val world = CanvasCoordinates.screenToWorldDp(
                finger, c.widthPx, c.heightPx, c.density, c.scale, c.pan
            )
            val centerScreen = CanvasCoordinates.worldDpToScreen(
                world, c.widthPx, c.heightPx, c.density, c.scale, c.pan
            )
            assertEquals(finger.x, centerScreen.x, 0.01f)
            assertEquals(finger.y, centerScreen.y, 0.01f)
        }
    }

    @Test fun dragKeepsGrabOffsetAndFollowsOneToOne() {
        for (c in cases) {
            val startCenterBase = CanvasVec(c.widthPx * 0.4f, c.heightPx * 0.45f)
            val centerScreen = CanvasCoordinates.basePxToScreen(
                startCenterBase, c.widthPx, c.heightPx, c.scale, c.pan
            )
            // 手指抓在中心右下 30x18px 处（抓取偏移），拖动位移 (90,-60)px
            val down = centerScreen + CanvasVec(30f, 18f)
            val current = down + CanvasVec(90f, -60f)
            val newCenterBase = CanvasCoordinates.dragCenterBasePx(
                startCenterBase, down, current, c.scale
            )
            val newCenterScreen = CanvasCoordinates.basePxToScreen(
                newCenterBase, c.widthPx, c.heightPx, c.scale, c.pan
            )
            // 元件屏幕位移与手指位移严格一致（1:1 跟手，与 scale 无关）
            assertEquals(90f, newCenterScreen.x - centerScreen.x, 0.01f)
            assertEquals(-60f, newCenterScreen.y - centerScreen.y, 0.01f)
            // 抓取偏移全程保留，中心不跳到手指处
            assertEquals(30f, current.x - newCenterScreen.x, 0.01f)
            assertEquals(18f, current.y - newCenterScreen.y, 0.01f)
        }
    }

    @Test fun snapOffsetWithinHalfCell() {
        var v = -100f
        while (v <= 500f) {
            assertTrue(
                "snap($v) 偏移超半格",
                CanvasCoordinates.snapOffsetWithinHalfCell(v)
            )
            val snapped = CanvasCoordinates.snapWorldDp(v)
            assertEquals(0f, abs(snapped % CanvasCoordinates.GRID_STEP_DP), 0.001f)
            v += 3.7f
        }
        assertEquals(24f, CanvasCoordinates.snapWorldDp(30f), 0.001f)
        assertEquals(48f, CanvasCoordinates.snapWorldDp(37f), 0.001f)
        assertEquals(0f, CanvasCoordinates.snapWorldDp(11f), 0.001f)
    }

    @Test fun snapNormalizedUsesWorldGrid() {
        // 视口 360x520dp：归一化吸附后世界坐标必须落在 24dp 网格上，
        // 且与原落点距离 ≤ 半格（不再叠加旧 0.025 归一化步长）
        val vpW = 360f
        val vpH = 520f
        for (nx in listOf(0.11f, 0.37f, 0.5f, 0.83f)) {
            for (ny in listOf(0.09f, 0.44f, 0.67f, 0.92f)) {
                val snapped = CanvasCoordinates.snapNormalized(
                    CanvasVec(nx, ny), vpW, vpH
                )
                val worldX = snapped.x * vpW
                val worldY = snapped.y * vpH
                assertEquals(0f, abs(worldX % 24f), 0.01f)
                assertEquals(0f, abs(worldY % 24f), 0.01f)
                assertTrue(abs(worldX - nx * vpW) <= 12.01f)
                assertTrue(abs(worldY - ny * vpH) <= 12.01f)
            }
        }
    }

    @Test fun hitInflateGuaranteesMinTouch() {
        // scale=0.5 时元件高 48dp 只剩 24dp 屏幕高，外扩须补足到 44dp
        val density = 3f
        val rectScreenH = 24f * density
        val inflate = CanvasCoordinates.hitInflatePx(rectScreenH, density)
        assertTrue(rectScreenH + 2f * inflate >= 44f * density - 0.01f)
        // scale=3 时矩形已远大于 44dp，不再外扩抢邻居
        assertEquals(
            0f, CanvasCoordinates.hitInflatePx(144f * density, density), 0.001f
        )
        // 极小矩形外扩有上限 22dp
        assertEquals(
            22f * density, CanvasCoordinates.hitInflatePx(0f, density), 0.001f
        )
    }

    @Test fun bodyDragNotStolenByTerminalOrSlider() {
        fun resolve(
            insideBody: Boolean, termDist: Float, sliderDist: Float,
            wiring: Boolean = false, placement: Boolean = false
        ) = CanvasCoordinates.resolveGestureTarget(
            placementActive = placement,
            wiringOrPending = wiring,
            insideComponentBody = insideBody,
            terminalDistanceDp = termDist,
            sliderDistanceDp = sliderDist,
            componentHit = true,
            wireHit = false
        )
        // 本体内、端子热区内但未精确压中端子点（20dp）：拖元件（修复前被抢）
        assertEquals(GestureTarget.COMPONENT, resolve(true, 20f, -1f))
        assertEquals(GestureTarget.COMPONENT, resolve(true, -1f, 20f))
        // 精确压中端子点/滑片柄：端子/滑片优先
        assertEquals(GestureTarget.TERMINAL, resolve(true, 5f, -1f))
        assertEquals(GestureTarget.SLIDER, resolve(true, -1f, 5f))
        // 本体外 44dp 热区内：端子/滑片优先于元件外扩区
        assertEquals(GestureTarget.TERMINAL, resolve(false, 20f, -1f))
        assertEquals(GestureTarget.SLIDER, resolve(false, -1f, 20f))
        // 本体外热区外：元件外扩区
        assertEquals(GestureTarget.COMPONENT, resolve(false, 30f, 30f))
        // 连线模式/待连：端子全热区优先（连线意图明确）
        assertEquals(GestureTarget.TERMINAL, resolve(true, 20f, -1f, wiring = true))
        // 放置模式：整幅画布放置
        assertEquals(
            GestureTarget.PLACEMENT,
            resolve(true, 5f, 5f, placement = true)
        )
    }

    @Test fun backgroundAndWireTargets() {
        assertEquals(
            GestureTarget.WIRE,
            CanvasCoordinates.resolveGestureTarget(
                placementActive = false, wiringOrPending = false,
                insideComponentBody = false,
                terminalDistanceDp = -1f, sliderDistanceDp = -1f,
                componentHit = false, wireHit = true
            )
        )
        assertEquals(
            GestureTarget.BACKGROUND,
            CanvasCoordinates.resolveGestureTarget(
                placementActive = false, wiringOrPending = false,
                insideComponentBody = false,
                terminalDistanceDp = -1f, sliderDistanceDp = -1f,
                componentHit = false, wireHit = false
            )
        )
    }
}
