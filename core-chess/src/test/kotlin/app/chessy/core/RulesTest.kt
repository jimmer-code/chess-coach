package app.chessy.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RulesTest {

    // ---------- 终局判定 ----------

    @Test
    fun checkmate() {
        val g = Game()
        for (u in listOf("f2f3", "e7e5", "g2g4", "d8h4")) g.play(Move.parseUci(u))
        assertTrue(g.current.isCheck())
        assertTrue(g.current.isCheckmate())
        assertFalse(g.current.isStalemate())
        assertEquals(GameResult.BLACK_WINS, g.result)
        assertEquals(EndReason.CHECKMATE, g.endReason)
    }

    @Test
    fun stalemate() {
        // 黑王 a8，白后 b6：黑方无棋可走但未被将军
        val g = Game(Position.fromFen("k7/8/1Q6/8/8/8/8/7K b - - 0 1"))
        assertTrue(g.current.isStalemate())
        assertFalse(g.current.isCheckmate())
        assertEquals(GameResult.DRAW, g.result)
        assertEquals(EndReason.STALEMATE, g.endReason)
    }

    @Test
    fun insufficientMaterial() {
        fun draw(fen: String) = Game(Position.fromFen(fen)).result
        fun insufficient(fen: String) = Position.fromFen(fen).isInsufficientMaterial()

        assertTrue(insufficient("8/8/8/8/8/8/8/K6k w - - 0 1"))          // K vs K
        assertTrue(insufficient("8/8/8/8/8/8/1B6/K6k w - - 0 1"))       // K+B vs K
        assertTrue(insufficient("8/8/8/8/8/8/1N6/K6k w - - 0 1"))       // K+N vs K
        assertTrue(insufficient("5b1k/8/8/8/8/8/8/K1B5 w - - 0 1"))     // K+B vs K+B 象同色（c1、f8 均深色）
        assertFalse(insufficient("4b2k/8/8/8/8/8/8/K1B5 w - - 0 1"))    // K+B vs K+B 象异色（c1 深、e8 浅）
        assertFalse(insufficient("8/8/8/8/8/8/1NN5/K6k w - - 0 1"))     // K+NN vs K 存在将杀位置
        assertFalse(insufficient("8/8/8/8/8/8/1P6/K6k w - - 0 1"))      // 有兵可升变
        assertFalse(insufficient("8/8/8/8/8/8/1R6/K6k w - - 0 1"))      // 有车
        assertEquals(GameResult.DRAW, draw("5b1k/8/8/8/8/8/8/K1B5 w - - 0 1"))
        assertEquals(EndReason.INSUFFICIENT_MATERIAL, Game(Position.fromFen("5b1k/8/8/8/8/8/8/K1B5 w - - 0 1")).endReason)
    }

    @Test
    fun fiftyMoves() {
        // 半回合 99，走一步非吃子非兵 -> 100，自动判和
        val g = Game(Position.fromFen("4k3/8/8/8/8/8/8/R3K3 w - - 99 80"))
        g.play(Move.parseUci("a1a2"))
        assertEquals(GameResult.DRAW, g.result)
        assertEquals(EndReason.FIFTY_MOVES, g.endReason)
        // 吃子会清零半回合数，不触发判和
        val g2 = Game(Position.fromFen("4k3/8/8/8/8/8/r7/R3K3 w - - 99 80"))
        g2.play(Move.parseUci("a1a2"))
        assertEquals(0, g2.current.halfmoveClock)
        assertEquals(GameResult.ONGOING, g2.result)
    }

    @Test
    fun threefoldRepetition() {
        val g = Game()
        val cycle = listOf("g1f3", "g8f6", "f3g1", "f6g8")
        for (u in cycle) g.play(Move.parseUci(u))
        assertEquals(2, g.repetitionCount())
        assertEquals(GameResult.ONGOING, g.result)
        for (u in cycle) g.play(Move.parseUci(u))
        assertEquals(3, g.repetitionCount())
        assertEquals(GameResult.DRAW, g.result)
        assertEquals(EndReason.THREEFOLD_REPETITION, g.endReason)
    }

    @Test
    fun resignAndDrawAndUndo() {
        val g = Game()
        g.play(Move.parseUci("e2e4"))
        g.resign(Color.WHITE)
        assertEquals(GameResult.BLACK_WINS, g.result)
        assertEquals(EndReason.RESIGNATION, g.endReason)

        val g2 = Game()
        g2.play(Move.parseUci("e2e4"))
        g2.play(Move.parseUci("e7e5"))
        assertEquals(Move.parseUci("e7e5"), g2.undo())
        assertEquals(1, g2.moves.size)
        assertEquals(Position.START.play(Move.parseUci("e2e4")).fen(), g2.current.fen())
        assertEquals(GameResult.ONGOING, g2.result)
        assertEquals(Move.parseUci("e2e4"), g2.undo())
        assertEquals(null, g2.undo())

        g2.play(Move.parseUci("e2e4"))
        g2.agreeDraw()
        assertEquals(GameResult.DRAW, g2.result)
        assertEquals(EndReason.DRAW_AGREED, g2.endReason)
    }

    // ---------- 易位规则 ----------

    @Test
    fun castlingBasics() {
        val pos = Position.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        assertTrue(pos.isLegal(Move.parseUci("e1g1")))
        assertTrue(pos.isLegal(Move.parseUci("e1c1")))
        assertTrue(pos.isCastle(Move.parseUci("e1g1")))
        // 走完 O-O：王 g1、车 f1、易位权清空
        val after = pos.play(Move.parseUci("e1g1"))
        assertEquals(Piece(PieceType.KING, Color.WHITE), after.pieceAt(Square.parse("g1")))
        assertEquals(Piece(PieceType.ROOK, Color.WHITE), after.pieceAt(Square.parse("f1")))
        assertTrue(after.fen().startsWith("r3k2r/8/8/8/8/8/8/R4RK1 b kq"))
    }

    @Test
    fun castlingThroughCheck() {
        // 黑车 f8 控制 f1 -> 白不能短易位，但可长易位
        val pos = Position.fromFen("r3kr2/8/8/8/8/8/8/R3K2R w KQ - 0 1")
        assertFalse(pos.isLegal(Move.parseUci("e1g1")))
        assertTrue(pos.isLegal(Move.parseUci("e1c1")))
        // 黑车 e8 将军 -> 两侧都不能易位
        val inCheck = Position.fromFen("4r1k1/8/8/8/8/8/8/R3K2R w KQ - 0 1")
        assertTrue(inCheck.isCheck())
        assertFalse(inCheck.isLegal(Move.parseUci("e1g1")))
        // 落点被攻击也不能易位：黑象 a3 控制 c1
        val attacked = Position.fromFen("4k3/8/8/8/8/b7/8/R3K2R w KQ - 0 1")
        assertFalse(attacked.isLegal(Move.parseUci("e1c1")))
    }

    @Test
    fun castlingRightsLoss() {
        var pos = Position.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        pos = pos.play(Move.parseUci("h1h2"))          // 白车离位 -> 失去 K
        assertTrue(pos.fen().contains(" Qkq "))
        pos = pos.play(Move.parseUci("a8a7"))          // 黑车离位 -> 失去 q
        assertTrue(pos.fen().contains(" Qk "))
        // 车在原位被吃也失去易位权
        var pos2 = Position.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        pos2 = pos2.play(Move.parseUci("a1a8"))        // 白车吃 a8 黑车
        assertTrue(pos2.fen().contains(" Kk "), pos2.fen())
        // 王走动后两侧易位权都没了
        var pos3 = Position.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        pos3 = pos3.play(Move.parseUci("e1e2"))
        assertTrue(pos3.fen().contains(" kq "), pos3.fen())
    }

    // ---------- 吃过路兵 ----------

    @Test
    fun enPassant() {
        var g = Game()
        for (u in listOf("e2e4", "a7a6", "e4e5", "d7d5")) g.play(Move.parseUci(u))
        val ep = Move.parseUci("e5d6")
        assertTrue(g.current.isLegal(ep))
        assertTrue(g.current.isEnPassant(ep))
        assertTrue(g.current.isCapture(ep))
        val after = g.current.play(ep)
        assertEquals(Piece(PieceType.PAWN, Color.WHITE), after.pieceAt(Square.parse("d6")))
        assertEquals(null, after.pieceAt(Square.parse("d5")))
        assertFalse(g.current.isEnPassant(Move.parseUci("g1f3")))
    }

    @Test
    fun enPassantHorizontalPin() {
        // b5 兵吃 c6 过路兵后 a5 白王被 h5 黑车将 -> 该 ep 不合法
        val pos = Position.fromFen("8/8/8/KPp4r/8/8/8/7k w - c6 0 1")
        assertFalse(pos.isLegal(Move.parseUci("b5c6")))
        assertFalse(pos.legalMoves().contains(Move.parseUci("b5c6")))
    }

    // ---------- 着法性质 ----------

    @Test
    fun moveFlags() {
        val pos = Position.fromFen("r3k3/8/8/8/8/8/8/R3K3 w - - 0 1")
        assertTrue(pos.givesCheck(Move.parseUci("a1a8")))
        assertTrue(pos.isCapture(Move.parseUci("a1a8")))
        assertFalse(pos.isCastle(Move.parseUci("a1a8")))
        assertFalse(pos.isCapture(Move.parseUci("a1a2")))
        assertFalse(pos.givesCheck(Move.parseUci("a1a2")))
        // 目标格有己方子 -> 非法
        assertFailsWith<IllegalArgumentException> { pos.play(Move.parseUci("a1e1")) }
    }

    // ---------- attackers / isAttacked ----------

    @Test
    fun attackers() {
        // 被牵制的子仍算攻击者：白马 e5 被黑车 e8 牵制，但仍攻击 d7/f7
        val pos = Position.fromFen("k3r3/8/8/4N3/8/8/8/4K3 w - - 0 1")
        assertEquals(listOf(Square.parse("e5")), pos.attackers(Square.parse("d7"), Color.WHITE))
        assertEquals(listOf(Square.parse("e5")), pos.attackers(Square.parse("f7"), Color.WHITE))
        // 马挡路：e8 车不攻击 e4（被 e5 马挡住），但攻击 e5
        assertEquals(listOf(Square.parse("e8")), pos.attackers(Square.parse("e5"), Color.BLACK))
        assertEquals(emptyList(), pos.attackers(Square.parse("e4"), Color.BLACK))
        assertTrue(pos.isAttacked(Square.parse("d7"), Color.WHITE))
        assertFalse(pos.isAttacked(Square.parse("e4"), Color.BLACK))

        // 王也攻击相邻格
        val pos2 = Position.fromFen("8/8/8/8/8/5k2/8/4K3 w - - 0 1")
        assertEquals(listOf(Square.parse("f3")), pos2.attackers(Square.parse("e2"), Color.BLACK))

        // 起始局面：e4 无人攻击？白方攻击 e4? 起手没有子攻击 e4
        assertEquals(emptyList(), Position.START.attackers(Square.parse("e4"), Color.WHITE))
        // 黑兵 e7/d? 攻击: e5 被 d7/f7? d7 兵攻击 c6/e6 — 起手 e4 无人攻击
        // 多个攻击者：c5 被 d4 兵和 b? — 构造双攻击
        val pos3 = Position.fromFen("4k3/8/8/8/2p5/8/3P3P/4K3 w - - 0 1")
        // d4? 白兵 d4 攻击 c5? 白兵在 d4 攻击 c5/e5 — 放 d4 兵：上面 FEN d2,h2
        // 黑兵 c4 攻击 b3/d3；白兵 d2 攻击 c3/e3，h2 攻击 g3
        assertEquals(listOf(Square.parse("d2")), pos3.attackers(Square.parse("c3"), Color.WHITE))
        assertEquals(listOf(Square.parse("c4")), pos3.attackers(Square.parse("d3"), Color.BLACK))
    }

    // ---------- 公共 API 边界 ----------

    @Test
    fun apiBasics() {
        assertEquals(Color.BLACK, Color.WHITE.opposite)
        assertEquals("e4", Square.parse("e4").name)
        assertEquals(28, Square.parse("e4").index)
        assertEquals(4, Square.parse("e4").file)
        assertEquals(3, Square.parse("e4").rank)
        assertEquals(Square.of(4, 3), Square.parse("e4"))
        assertEquals("e7e8q", Move.parseUci("e7e8q").uci())
        assertEquals(PieceType.QUEEN, Move.parseUci("e7e8q").promotion)

        val p = Position.START
        assertEquals(Piece(PieceType.PAWN, Color.WHITE), p.pieceAt(Square.parse("e2")))
        assertEquals(null, p.pieceAt(Square.parse("e4")))
        assertEquals(Piece(PieceType.KING, Color.BLACK), p.pieceAt(Square.parse("e8")))
        assertEquals(16, p.pieces(Color.WHITE).size)
        assertEquals(Square.parse("e1"), p.kingSquare(Color.WHITE))
        assertEquals(20, p.legalMoves().size)
        assertEquals(2, p.legalMovesFrom(Square.parse("e2")).size)
        assertTrue(p.isLegal(Move.parseUci("e2e4")))
        assertFalse(p.isLegal(Move.parseUci("e2e5")))
        assertFailsWith<IllegalArgumentException> { p.play(Move.parseUci("e7e5")) }
        assertEquals(0, p.halfmoveClock)
        assertEquals(1, p.fullmoveNumber)
        // 黑走完后 fullmove +1
        val p2 = p.play(Move.parseUci("e2e4")).play(Move.parseUci("e7e5"))
        assertEquals(2, p2.fullmoveNumber)
        assertEquals(Color.WHITE, p2.sideToMove)
        assertTrue(p2.fen().endsWith(" w KQkq e6 0 2"), p2.fen())
    }
}
