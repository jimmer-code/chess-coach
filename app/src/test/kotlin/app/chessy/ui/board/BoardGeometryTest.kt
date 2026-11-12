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

    @Test
    fun obliqueBoardSquashesRowsAndRoundTrips() {
        val k = 0.7071f
        for (flipped in listOf(false, true)) {
            val geo = BoardGeometry(1168, flipped = flipped, headroomSquares = 0.82f, rowScale = k, maxHeightPx = 1100)
            assertEquals(geo.cell * k, geo.rowPx, 0.001f)
            assertEquals(geo.rowPx * 8f, geo.boardBottom - geo.boardTop, 0.01f)
            for (file in 0..7) {
                for (rank in 0..7) {
                    val square = squareName(file, rank)
                    assertEquals(square, geo.squareAt(geo.squareCenter(square)), "flipped=$flipped $square")
                    // 平面坐标压扁后正好落在屏幕格子中心。
                    val plane = geo.planeCenter(square)
                    val screenY = geo.planePivot.y + (plane.y - geo.planePivot.y) * k
                    assertEquals(geo.squareCenter(square).y, screenY, 0.01f)
                }
            }
            // 正面厚度在下框带下面，整块不出组件。
            assertTrue(geo.edgePx > 0f)
            assertTrue(geo.edgeBottom <= 1100f + 0.5f)
        }
    }

    @Test
    fun obliqueBoardFillsWidthAndLeavesRoomAbove() {
        // 外屏宽 1168、高度富余：宽度占满，棋盘贴底，头顶不伸出组件。
        val geo = BoardGeometry(1168, headroomSquares = 0.82f, rowScale = 0.7071f, maxHeightPx = 1200)
        assertTrue(geo.sideInset <= BoardGeometry.MAX_SIDE_INSET_PX + 0.5f)
        assertEquals(1200f, geo.edgeBottom, 1f)
        assertEquals(0f, geo.topOverflowPx)
        assertTrue(geo.contentHeightPx < 1200f)
        // 居中时上下空白一样多。
        val centered = BoardGeometry(1168, headroomSquares = 0.82f, rowScale = 0.7071f, maxHeightPx = 1200, verticalBias = 0.5f)
        assertEquals(1200f - centered.edgeBottom, centered.headTopY, 1f)
    }

    @Test
    fun obliqueBoardShrinksToHeight() {
        // 横屏内屏：高度不够时按高度缩，头顶最多伸出 0.55 格。
        val geo = BoardGeometry(1600, headroomSquares = 0.82f, rowScale = 0.7071f, maxHeightPx = 900)
        assertTrue(geo.boardSizePx < 1600 * 0.9f)
        assertTrue(geo.topOverflowPx <= 0.55f * geo.cellPx + 1f)
        assertTrue(geo.edgeBottom <= 900.5f)
    }

    @Test
    fun tapOnTallPieceBodyPicksThatPiece() {
        val geo = BoardGeometry(1000, headroomSquares = 0.82f, rowScale = 0.7071f, maxHeightPx = 1000)
        // e1 的王（1.43 格高）身子盖住 e2 的下半格：点在那里算王。
        val e2 = geo.squareCenter("e2")
        val heights = mapOf("e1" to 1.43f)
        assertEquals("e1", geo.pieceAt(e2 + Offset(0f, geo.rowPx * 0.3f)) { heights[it] })
        // 空的地方不算任何子。
        assertNull(geo.pieceAt(geo.squareCenter("a5")) { heights[it] })
        // 前排优先：e1 的王挡在 e2 兵前面，画面上点到的是王。
        val both = mapOf("e1" to 1.43f, "e2" to 0.88f)
        assertEquals("e1", geo.pieceAt(geo.squareCenter("e2")) { both[it] })
        // 开局王不能走（不参与判断），点 e2 就是 e2 兵。
        val pawnOnly = mapOf("e2" to 0.88f)
        assertEquals("e2", geo.pieceAt(geo.squareCenter("e2")) { pawnOnly[it] })
    }
}
