package app.chessy.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PgnTest {

    private val operaUci = listOf(
        "e2e4", "e7e5", "g1f3", "d7d6", "d2d4", "c8g4", "d4e5", "g4f3",
        "d1f3", "d6e5", "f1c4", "g8f6", "f3b3", "d8e7", "b1c3", "c7c6",
        "c1g5", "b7b5", "c3b5", "c6b5", "c4b5", "b8d7", "e1c1", "a8d8",
        "d1d7", "d8d7", "h1d1", "e7e6", "b5d7", "f6d7", "b3b8", "d7b8",
        "d1d8"
    )

    private fun operaGame(): Game {
        val g = Game()
        for (u in operaUci) g.play(Move.parseUci(u))
        return g
    }

    /** 真实对局（Morphy vs Duke Karl，1858 歌剧院包厢，33 步），含注释、变着、NAG。 */
    private val operaPgn = """
        [Event "Paris Opera"]
        [White "Morphy"]
        [Black "Duke Karl / Count Isouard"]
        [Result "1-0"]

        1. e4 {best by test} e5 2. Nf3 d6 3. d4 (3. Bc4 {Italian} Nf6 4. d3) Bg4 $1
        4. dxe5 Bxf3 5. Qxf3 dxe5 6. Bc4 Nf6 7. Qb3 Qe7 8. Nc3 c6 9. Bg5 b5
        10. Nxb5 cxb5 11. Bxb5+ Nbd7 12. O-O-O Rd8 13. Rxd7! Rxd7 14. Rd1 Qe6
        15. Bxd7+ Nxd7 16. Qb8+ Nxb8 17. Rd8# 1-0
    """.trimIndent()

    @Test
    fun importOperaGame() {
        val g = Game.fromPgn(operaPgn)
        assertEquals(33, g.moves.size)
        assertEquals(operaUci, g.moves.map { it.uci() })
        assertTrue(g.current.isCheckmate())
        assertEquals(GameResult.WHITE_WINS, g.result)
        assertEquals(EndReason.CHECKMATE, g.endReason)
    }

    @Test
    fun exportImportRoundtrip() {
        val g = operaGame()
        val pgn = g.toPgn(mapOf("White" to "Test W", "Black" to "Test B"))
        // 结果标记
        assertTrue(pgn.contains("[Result \"1-0\"]"), pgn)
        assertTrue(pgn.contains("[White \"Test W\"]"), pgn)
        assertTrue(pgn.contains("O-O-O"), pgn)
        assertTrue(pgn.trimEnd().endsWith("1-0"), pgn)
        // SAN 序列抽查
        assertTrue(pgn.contains("1. e4 e5"), pgn)
        assertTrue(pgn.contains("Rd8#"), pgn)

        val g2 = Game.fromPgn(pgn)
        assertEquals(g.moves, g2.moves)
        assertEquals(g.current.fen(), g2.current.fen())
        assertEquals(g.result, g2.result)
    }

    @Test
    fun pgnWithFenStart() {
        val start = Position.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        val g = Game(start)
        g.play(Move.parseUci("e1g1"))
        val pgn = g.toPgn()
        assertTrue(pgn.contains("[FEN \"$start\"]") || pgn.contains("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"), pgn)
        val g2 = Game.fromPgn(pgn)
        assertEquals(g.current.fen(), g2.current.fen())
        assertEquals(1, g2.moves.size)
    }

    @Test
    fun unfinishedResult() {
        val g = Game()
        g.play(Move.parseUci("e2e4"))
        val pgn = g.toPgn()
        assertTrue(pgn.contains("[Result \"*\"]"), pgn)
        assertTrue(pgn.contains("e4 *"), pgn)
        val g2 = Game.fromPgn(pgn)
        assertEquals(1, g2.moves.size)
        assertEquals(GameResult.ONGOING, g2.result)
    }

    @Test
    fun resignResultFromToken() {
        // PGN 标记 0-1 但棋局本身未到终局 -> 按认输处理
        val g = Game.fromPgn("1. e4 e5 0-1")
        assertEquals(2, g.moves.size)
        assertEquals(GameResult.BLACK_WINS, g.result)
        assertEquals(EndReason.RESIGNATION, g.endReason)
    }
}
