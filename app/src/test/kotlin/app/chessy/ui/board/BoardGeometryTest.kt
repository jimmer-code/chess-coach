package app.chessy.ui.board

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardGeometryTest {

    /** 两种实际用到的视角：55° 正交、45° 透视（相机 22 格）。 */
    private val views = listOf(55f to 0f, 45f to 22f)

    private fun geo(
        width: Int = 1168,
        height: Int = 1100,
        flipped: Boolean = false,
        view: Pair<Float, Float> = views[0],
        bias: Float = 1f,
    ) = BoardGeometry(
        componentPx = width,
        flipped = flipped,
        headroomSquares = 0.75f,
        elevationDeg = view.first,
        distanceSquares = view.second,
        maxHeightPx = height,
        verticalBias = bias,
    )

    @Test
    fun contentAlwaysFitsInsideComponent() {
        for (view in views) {
            for ((w, h) in listOf(300 to 300, 1168 to 900, 1168 to 1400, 1600 to 900, 2364 to 1400)) {
                val g = geo(w, h, view = view)
                assertTrue(g.cellPx > 0)
                assertTrue(g.headTopY >= -0.5f, "head above top at $w×$h $view: ${g.headTopY}")
                assertTrue(g.edgeBottom <= h + 0.5f, "edge below bottom at $w×$h $view")
                for (u in listOf(-g.frameLeftSquares, 8f + g.frameRightSquares)) {
                    for (v in listOf(-g.frameTopSquares, 8f + g.frameBottomSquares)) {
                        val p = g.project(u, v)
                        assertTrue(p.x >= -0.5f && p.x <= w + 0.5f, "frame x out at $w×$h $view")
                    }
                }
            }
        }
    }

    @Test
    fun widthLimitedBoardFillsWidthAndSitsAtBias() {
        val g = geo(1168, 1400)
        val left = g.project(-g.frameLeftSquares, 8f + g.frameBottomSquares).x
        val right = g.project(8f + g.frameRightSquares, 8f + g.frameBottomSquares).x
        assertTrue(right - left >= 1168f - 2f * g.cell / 8f, "board should fill the width")
        assertEquals(1400f, g.edgeBottom, 1.5f)
        val centered = geo(1168, 1400, bias = 0.5f)
        assertEquals(1400f - centered.edgeBottom, centered.headTopY, 1.5f)
    }

    @Test
    fun squareCentersRoundTripBothOrientationsAndViews() {
        for (view in views) {
            for (flipped in listOf(false, true)) {
                val g = geo(flipped = flipped, view = view)
                for (file in 0..7) {
                    for (rank in 0..7) {
                        val square = squareName(file, rank)
                        assertEquals(square, g.squareAt(g.squareCenter(square)), "$view flipped=$flipped $square")
                    }
                }
            }
        }
    }

    @Test
    fun planeMatrixAgreesWithProjection() {
        for (view in views) {
            val g = geo(view = view)
            val m = g.planeMatrix
            for (square in listOf("a1", "h8", "e4", "c6")) {
                val p = g.planeCenter(square)
                val w = m[6] * p.x + m[7] * p.y + m[8]
                val x = (m[0] * p.x + m[1] * p.y + m[2]) / w
                val y = (m[3] * p.x + m[4] * p.y + m[5]) / w
                val c = g.squareCenter(square)
                assertEquals(c.x, x, 0.5f, "$view $square x")
                assertEquals(c.y, y, 0.5f, "$view $square y")
            }
        }
    }

    @Test
    fun orthoRowsAreSquashedBySinElevation() {
        val g = geo()
        val k = kotlin.math.sin(Math.toRadians(55.0)).toFloat()
        assertEquals(g.cell * k, g.squareCenter("e3").y - g.squareCenter("e4").y, 0.5f)
        assertEquals(1f, g.scaleAt(0.5f), 0.001f)
        assertEquals(1f, g.scaleAt(7.5f), 0.001f)
    }

    @Test
    fun perspectiveMakesNearRowsBigger() {
        val g = geo(view = views[1])
        assertTrue(g.scaleAt("e1") > 1.05f, "near row ${g.scaleAt("e1")}")
        assertTrue(g.scaleAt("e8") < 0.95f, "far row ${g.scaleAt("e8")}")
        // 远处的格子窄：a8–h8 比 a1–h1 短
        val far = g.squareCenter("h8").x - g.squareCenter("a8").x
        val near = g.squareCenter("h1").x - g.squareCenter("a1").x
        assertTrue(far < near * 0.85f)
    }

    @Test
    fun whiteAndBlackViews() {
        val g = geo()
        assertEquals(0, g.screenColumn("a1")); assertEquals(7, g.screenRow("a1"))
        assertEquals(7, g.screenColumn("h8")); assertEquals(0, g.screenRow("h8"))
        val f = geo(flipped = true)
        assertEquals(7, f.screenColumn("a1")); assertEquals(0, f.screenRow("a1"))
        assertEquals(0, f.screenColumn("h8")); assertEquals(7, f.screenRow("h8"))
    }

    @Test
    fun pointsOutsideBoardReturnNull() {
        for (view in views) {
            val g = geo(view = view)
            val a8 = g.squareTopLeft("a8")
            assertNull(g.squareAt(a8 + Offset(10f, -5f)))   // 后排上面（头顶预留区）
            assertNull(g.squareAt(a8 + Offset(-5f, 5f)))    // 左边坐标带
            val h1 = g.project(8f, 8f)
            assertNull(g.squareAt(h1 + Offset(5f, -5f)))    // 右边细边
            assertNull(g.squareAt(h1 + Offset(-5f, 5f)))    // 下边坐标带
            assertNotNull(g.squareAt(a8 + Offset(3f, 3f)))
        }
    }

    @Test
    fun tapOnTallPieceBodyPicksThatPiece() {
        val g = geo()
        // e1 的王（1.25 格高）身子盖住 e2 的下半格：点在那里算王。
        val heights = mapOf("e1" to 1.25f)
        assertEquals("e1", g.pieceAt(g.squareCenter("e2") + Offset(0f, g.rowPx * 0.3f)) { heights[it] })
        assertNull(g.pieceAt(g.squareCenter("a5")) { heights[it] })
        // 开局王不能走（不参与判断），点 e2 就是 e2 兵。
        val pawnOnly = mapOf("e2" to 0.8f)
        assertEquals("e2", g.pieceAt(g.squareCenter("e2")) { pawnOnly[it] })
    }
}
