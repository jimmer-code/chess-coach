package app.chessy.ui.board

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardGeometryTest {

    @Test
    fun cellSizeKeepsBoardAndFrameInComponent() {
        // 0.3434 旧素材 / 0.872 当前 35° 素材的可见头顶 / 1.2 更高的极端情况。
        for (headroom in listOf(0.3434f, 0.872f, 1.2f)) {
            for (size in listOf(300, 425, 800, 1168, 1600, 2364)) {
                val geo = BoardGeometry(size, headroomSquares = headroom)
                assertTrue(geo.cellPx > 0, "cell for $size")
                assertTrue(geo.sideInset >= 0f)
                assertTrue(geo.frameOuterLeft >= 0f)
                assertTrue(geo.frameOuterTop >= 0f)
                assertTrue(geo.frameOuterRight <= size + 0.5f)
                assertTrue(geo.frameOuterBottom <= size + 0.5f)
                // 头最多伸出组件上边界 0.5 格（实现允许 0.05 格的取整余量）。
                assertTrue(
                    geo.topOverflowPx <=
                        (BoardGeometry.MAX_TOP_OVERFLOW_SQUARES + 0.05f) * geo.cellPx + 1f,
                    "head overflow at $size/$headroom",
                )
                // 左/下是 0.32 格的坐标带，上/右是 0.10 格的细边。
                assertEquals(0.32f, geo.frameLeftPx / geo.cellPx, 0.01f)
                assertEquals(0.32f, geo.frameBottomPx / geo.cellPx, 0.01f)
                assertEquals(0.10f, geo.frameTopPx / geo.cellPx, 0.01f)
                assertEquals(0.10f, geo.frameRightPx / geo.cellPx, 0.01f)
                assertTrue(geo.leftBandCenterX >= geo.frameLeftPx / 2f)
                assertTrue(geo.bottomBandCenterY <= size)
                // 1168（外屏）这一档必须满足 ≤16px；1600/2364 这种超大组件
                // 若 0.5 格头顶上限和宽度冲突，按高度缩，允许左右多留一点。
                if (headroom <= 0.9f && size <= 1168) {
                    assertTrue(
                        geo.sideInset <= BoardGeometry.MAX_SIDE_INSET_PX + 1f,
                        "side inset at $size/$headroom: ${geo.sideInset}",
                    )
                }
            }
        }
    }

    @Test
    fun outerScreenBoardFillsMostOfTheWidth() {
        val geo = BoardGeometry(1168, headroomSquares = 0.872f)
        // 外框左右外沿离组件边 ≤16px，棋盘本身 ≥92% 组件宽。
        assertTrue(geo.sideInset <= BoardGeometry.MAX_SIDE_INSET_PX + 0.5f)
        assertTrue(geo.frameOuterRight >= 1168f - BoardGeometry.MAX_SIDE_INSET_PX - 0.5f)
        assertTrue(geo.boardSizePx >= 1168f * 0.92f, "board only ${geo.boardSizePx}px")
        assertTrue(geo.frameOuterTop > 0f)
    }

    @Test
    fun hidingCoordinatesMakesTheBoardBigger() {
        val withCoords = BoardGeometry(1168, headroomSquares = 0.872f)
        val noCoords = BoardGeometry(
            1168,
            headroomSquares = 0.872f,
            frameLeftSquares = BoardGeometry.FRAME_NO_COORDS,
            frameBottomSquares = BoardGeometry.FRAME_NO_COORDS,
        )
        assertTrue(noCoords.cellPx > withCoords.cellPx)
        assertTrue(noCoords.boardSizePx > withCoords.boardSizePx)
    }

    @Test
    fun whiteViewSquarePositions() {
        val geo = BoardGeometry(800, flipped = false)
        val cell = geo.cellPx.toFloat()
        // a1 在左下，h8 在右上。
        assertEquals(Offset(geo.boardLeft + cell / 2f, geo.boardTop + 7.5f * cell), geo.squareCenter("a1"))
        assertEquals(Offset(geo.boardLeft + 7.5f * cell, geo.boardTop + 0.5f * cell), geo.squareCenter("h8"))
        assertEquals(0, geo.screenColumn("a1"))
        assertEquals(7, geo.screenRow("a1"))
        assertEquals(7, geo.screenColumn("h8"))
        assertEquals(0, geo.screenRow("h8"))
    }

    @Test
    fun flippedViewMapsBlackToBottom() {
        val geo = BoardGeometry(800, flipped = true)
        assertEquals(7, geo.screenColumn("a1"))
        assertEquals(7, geo.screenRow("a8"))
        assertEquals(0, geo.screenColumn("h8"))
        assertEquals(0, geo.screenRow("h1"))
        assertEquals(7, geo.screenColumn("a8"))
        assertEquals(7, geo.screenRow("a8"))
    }

    @Test
    fun squareAtRoundTripsAllSquaresBothOrientations() {
        for (flipped in listOf(false, true)) {
            val geo = BoardGeometry(1000, flipped = flipped)
            for (file in 0..7) {
                for (rank in 0..7) {
                    val square = squareName(file, rank)
                    assertEquals(square, geo.squareAt(geo.squareCenter(square)), "flipped=$flipped $square")
                }
            }
        }
    }

    @Test
    fun pointsOutsideBoardReturnNull() {
        val geo = BoardGeometry(800, flipped = false)
        // 棋盘上方的预留区（后排棋子头那块）不是格子。
        assertNull(geo.squareAt(Offset(geo.boardLeft + 10f, geo.boardTop - 5f)))
        // 左右边框外
        assertNull(geo.squareAt(Offset(geo.boardLeft - 5f, geo.boardTop + 10f)))
        assertNull(geo.squareAt(Offset(geo.boardRight + 5f, geo.boardTop + 10f)))
        assertNull(geo.squareAt(Offset(geo.boardLeft + 10f, geo.boardBottom + 5f)))
        assertNotNull(geo.squareAt(Offset(geo.boardLeft + 1f, geo.boardTop + 1f)))
    }
}
