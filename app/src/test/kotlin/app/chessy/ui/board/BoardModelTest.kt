package app.chessy.ui.board

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoardModelTest {

    private val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    private val afterE4 = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1"
    private val italian = "r1bqk2r/pppp1ppp/2n2n2/2b1p3/2B1P3/3P1N2/PPP2PPP/RNBQK2R w KQkq - 1 5"

    // ---- FEN ----

    @Test
    fun fenParsesPiecesAndEmptySquares() {
        val board = BoardPosition.parse(start)
        assertEquals('R', board.pieceAt("a1"))
        assertEquals('N', board.pieceAt("b1"))
        assertEquals('K', board.pieceAt("e1"))
        assertEquals('r', board.pieceAt("a8"))
        assertEquals('k', board.pieceAt("e8"))
        assertEquals('.', board.pieceAt("e4"))
        assertEquals(32, board.squares.count { it != '.' })
        assertEquals('P', board.pieceAt(4, 1))
        assertEquals('p', board.pieceAt(4, 6))
    }

    @Test
    fun fenRejectsBadPlacement() {
        assertEquals(BoardPosition.EMPTY, BoardPosition.parse("not a fen"))
        assertEquals(BoardPosition.EMPTY, BoardPosition.parse("8/8/8/8/8/8/8 w - - 0 1"))
        assertEquals(BoardPosition.EMPTY, BoardPosition.parse("9/8/8/8/8/8/8/8 w - - 0 1"))
        assertEquals(BoardPosition.EMPTY, BoardPosition.parse("8/8/8/8/8/8/8/8/8 w - - 0 1"))
    }

    @Test
    fun squareNamesAndIndexesRoundTrip() {
        for (file in 0..7) {
            for (rank in 0..7) {
                val name = squareName(file, rank)
                assertEquals(rank * 8 + file, squareIndex(name))
                assertEquals(file, fileOf(name))
                assertEquals(rank, rankOf(name))
            }
        }
        assertEquals(-1, squareIndex("z9"))
        assertEquals(-1, squareIndex("e44"))
    }

    // ---- 着法结果 ----

    @Test
    fun applyQuietMove() {
        val outcome = assertNotNull(applyUci(BoardPosition.parse(start), "e2e4"))
        assertEquals("e2", outcome.from)
        assertEquals("e4", outcome.to)
        assertEquals('P', outcome.piece)
        assertEquals('.', outcome.position.pieceAt("e2"))
        assertEquals('P', outcome.position.pieceAt("e4"))
        assertNull(outcome.captured)
        assertEquals(afterE4.substringBefore(' '), outcome.position.toFenPlacement())
    }

    @Test
    fun applyNormalCapture() {
        val fen = "rnbqkbnr/ppp1pppp/8/3p4/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 0 2"
        val outcome = assertNotNull(applyUci(BoardPosition.parse(fen), "e4d5"))
        assertEquals('p', outcome.captured)
        assertEquals("d5", outcome.capturedSquare)
        assertEquals('P', outcome.position.pieceAt("d5"))
    }

    @Test
    fun applyEnPassant() {
        val fen = "rnbqkbnr/1pp1pppp/p7/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 3"
        val outcome = assertNotNull(applyUci(BoardPosition.parse(fen), "e5d6"))
        assertEquals('p', outcome.captured)
        assertEquals("d5", outcome.capturedSquare)
        assertEquals('P', outcome.position.pieceAt("d6"))
        assertEquals('.', outcome.position.pieceAt("d5"))
    }

    @Test
    fun applyCastleMovesRook() {
        val fen = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"
        val outcome = assertNotNull(applyUci(BoardPosition.parse(fen), "e1g1"))
        assertEquals('K', outcome.position.pieceAt("g1"))
        assertEquals('.', outcome.position.pieceAt("e1"))
        assertEquals('R', outcome.position.pieceAt("f1"))
        assertEquals('.', outcome.position.pieceAt("h1"))
        assertEquals("h1", outcome.rookFrom)
        assertEquals("f1", outcome.rookTo)

        val queenSide = assertNotNull(applyUci(BoardPosition.parse(fen), "e1c1"))
        assertEquals('K', queenSide.position.pieceAt("c1"))
        assertEquals('R', queenSide.position.pieceAt("d1"))
        assertEquals("a1", queenSide.rookFrom)
    }

    @Test
    fun applyPromotion() {
        val fen = "4k3/P7/8/8/8/8/8/4K3 w - - 0 1"
        val knight = assertNotNull(applyUci(BoardPosition.parse(fen), "a7a8n"))
        assertEquals('n', knight.promotion)
        assertEquals('N', knight.position.pieceAt("a8"))

        val queen = assertNotNull(applyUci(BoardPosition.parse(fen), "a7a8q"))
        assertEquals('Q', queen.position.pieceAt("a8"))

        // 没带升变字母按升后，别把界面卡住。
        val implicit = assertNotNull(applyUci(BoardPosition.parse(fen), "a7a8"))
        assertEquals('Q', implicit.position.pieceAt("a8"))
    }

    @Test
    fun applyRejectsImpossibleMoves() {
        val board = BoardPosition.parse(start)
        assertNull(applyUci(board, "e3e4"))
        assertNull(applyUci(board, "z2z4"))
        assertNull(applyUci(BoardPosition.parse("4k3/P7/8/8/8/8/8/4K3 w - - 0 1"), "a7a8k"))
        assertNull(applyUci(board, "e1e2")) // 被己方兵占着
    }

    // ---- 动画推断 ----

    @Test
    fun infersQuietMove() {
        val move = assertNotNull(inferMove(start, afterE4, "e2e4"))
        assertEquals("e2", move.from)
        assertEquals("e4", move.to)
        assertNull(move.captured)
        assertNull(move.rookFrom)
        assertNull(move.promotion)
    }

    @Test
    fun infersCapture() {
        val old = "rnbqkbnr/ppp1pppp/8/3p4/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 0 2"
        val new = "rnbqkbnr/ppp1pppp/8/3P4/8/8/PPPP1PPP/RNBQKBNR b KQkq - 0 2"
        val move = assertNotNull(inferMove(old, new, "e4d5"))
        assertEquals('p', move.captured)
        assertEquals("d5", move.capturedSquare)
    }

    @Test
    fun infersEnPassant() {
        val old = "rnbqkbnr/1pp1pppp/p7/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 3"
        val new = "rnbqkbnr/1pp1pppp/p2P4/8/8/8/PPPP1PPP/RNBQKBNR b KQkq - 0 3"
        val move = assertNotNull(inferMove(old, new, "e5d6"))
        assertEquals('p', move.captured)
        assertEquals("d5", move.capturedSquare)
        assertEquals("d6", move.to)
    }

    @Test
    fun infersCastleWithRook() {
        val old = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"
        val new = "r3k2r/8/8/8/8/8/8/R4RK1 b kq - 1 1"
        val move = assertNotNull(inferMove(old, new, "e1g1"))
        assertEquals("h1", move.rookFrom)
        assertEquals("f1", move.rookTo)
    }

    @Test
    fun infersPromotion() {
        val old = "4k3/P7/8/8/8/8/8/4K3 w - - 0 1"
        val new = "N3k3/8/8/8/8/8/8/4K3 b - - 0 1"
        val move = assertNotNull(inferMove(old, new, "a7a8n"))
        assertEquals('n', move.promotion)
        assertEquals('P', move.piece)
    }

    @Test
    fun mismatchFallsBackToFade() {
        // 悔棋 / 新局：新旧局面差很多，对不上 lastMove。
        assertNull(inferMove(italian, start, "d2d3"))
        // 同一局面（没有变化）也不做动画。
        assertNull(inferMove(start, start, "e2e4"))
        // lastMove 不合法。
        assertNull(inferMove(start, afterE4, "e7e5"))
        assertNull(inferMove(start, afterE4, null))
    }

    // ---- 马的 L 形路径 ----

    @Test
    fun knightPathTakesTwoSquaresFirst() {
        assertEquals(listOf("f3", "f5", "g5"), knightPathSquares("f3", "g5"))
        assertEquals(listOf("b1", "b3", "c3"), knightPathSquares("b1", "c3"))
        assertEquals(listOf("b1", "d1", "d2"), knightPathSquares("b1", "d2"))
        assertEquals(listOf("g1", "g3", "f3"), knightPathSquares("g1", "f3"))
        assertEquals(listOf("a1", "a3", "b3"), knightPathSquares("a1", "b3"))
        assertTrue(isKnightMove("f3", "g5"))
        assertTrue(isKnightMove("b1", "d2"))
        assertFalse(isKnightMove("f3", "f5"))
        assertFalse(isKnightMove("c1", "g5"))
    }

    private fun BoardPosition.toFenPlacement(): String {
        val rows = ArrayList<String>(8)
        for (row in 0..7) {
            val rank = 7 - row
            val sb = StringBuilder()
            var empty = 0
            for (file in 0..7) {
                val piece = pieceAt(file, rank)
                if (piece == '.') {
                    empty++
                } else {
                    if (empty > 0) { sb.append(empty); empty = 0 }
                    sb.append(piece)
                }
            }
            if (empty > 0) sb.append(empty)
            rows += sb.toString()
        }
        return rows.joinToString("/")
    }
}
