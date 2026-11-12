package app.chessy.ui.board

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardGeometryTest {

    @Test
    fun cellSizeLeavesHeadroomAndFrameInsideComponent() {
        // 0.3434 是当前素材；0.7 模拟 35° 原型更高棋子的顶部预留。
        for (headroom in listOf(BoardGeometry.DEFAULT_HEADROOM_SQUARES, 0.7f)) {
            for (size in listOf(300, 425, 800, 1168, 1600, 2364)) {
                val geo = BoardGeometry(size, headroomSquares = headroom)
                assertTrue(geo.cellPx > 0, "cell for $size")
                assertTrue(geo.boardLeft >= 0f)
                assertTrue(geo.boardTop >= 0f)
                assertTrue(geo.columnOf(0) in 0..7)
                // 棋盘上方要放得下后排棋子的头（不能画到组件外）。
                val spriteTop = geo.boardTop - headroom * geo.cellPx
                assertTrue(spriteTop >= 0f, "sprite head clipped at $size/$headroom: $spriteTop")
                // 边框在组件内。
                assertTrue(geo.boardLeft - geo.framePx >= 0f)
                assertTrue(geo.boardTop - geo.framePx >= 0f)
                assertTrue(geo.boardRight + geo.framePx <= size + 0.5f)
                assertTrue(geo.boardBottom + geo.framePx <= size + 0.5f)
                // 左边/下边坐标带在组件内，且外框带有 0.32 格宽。
                assertTrue(geo.leftBandCenterX > 0f)
                assertTrue(geo.bottomBandCenterY < size)
                assertTrue(geo.framePx >= 0.31f * geo.cellPx)
            }
        }
    }

    @Test
    fun hidingCoordinatesMakesTheBoardBigger() {
        val withCoords = BoardGeometry(1168, frameSquares = BoardGeometry.FRAME_SQUARES)
        val noCoords = BoardGeometry(1168, frameSquares = BoardGeometry.FRAME_SQUARES_NO_COORDS)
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
