package app.chessy.puzzles

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.Position
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun after(fen: String, vararg ucis: String): String {
    var pos = Position.fromFen(fen)
    for (u in ucis) pos = pos.play(Move.parseUci(u))
    return pos.fen()
}

private fun judge(win: Double, mateIn: Int? = null, bestReply: String? = "d8h4") =
    MoveJudgement(win = win, bestReply = bestReply, mateIn = mateIn)

class PuzzleSessionTest {

    companion object {
        /** 白方一步杀（底线杀）：黑 a3a2 后白 Qd8#。 */
        val MATE_IN_1 = Puzzle(
            id = "m1", fen = "6k1/5ppp/8/8/8/p7/8/3QK3 b - - 0 1",
            moves = listOf("a3a2", "d1d8"), rating = 800,
            phase = PuzzlePhase.MIDDLEGAME, themes = setOf("mateIn1", "oneMove"),
        )

        /** 和上面同形但有两种杀法：a1a8 和 d1d8 都是杀（剧本答案是 d1d8）。 */
        val TWO_MATES = Puzzle(
            id = "m2", fen = "6k1/5ppp/8/1p6/8/8/8/R2QK3 b - - 0 1",
            moves = listOf("b5b4", "d1d8"), rating = 800,
            phase = PuzzlePhase.MIDDLEGAME, themes = setOf("mateIn1", "oneMove"),
        )

        /** 四步题（意大利开局 c3 变例局面）：g8f6 → d4 exd4 → cxd4。 */
        val FOUR_MOVES = Puzzle(
            id = "m4", fen = "r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/2P2N2/PP1P1PPP/RNBQK2R b KQkq - 0 1",
            moves = listOf("g8f6", "d2d4", "e5d4", "c3d4"), rating = 1200,
            phase = PuzzlePhase.MIDDLEGAME, themes = setOf("fork", "short"),
        )

        /** 升变答案 e7e8q。 */
        val PROMO = Puzzle(
            id = "p1", fen = "k7/4P3/8/8/8/p7/8/7K b - - 0 1",
            moves = listOf("a3a2", "e7e8q"), rating = 700,
            phase = PuzzlePhase.ENDGAME, themes = setOf("promotion", "oneMove"),
        )

        /** 黑方解题：白 a4a5 后黑 Qd1#。 */
        val BLACK_SOLVER = Puzzle(
            id = "b1", fen = "3qk3/8/8/8/P7/8/5PPP/6K1 w - - 0 1",
            moves = listOf("a4a5", "d8d1"), rating = 800,
            phase = PuzzlePhase.MIDDLEGAME, themes = setOf("mateIn1", "oneMove"),
        )
    }

    // ---------- 构造 ----------

    @Test
    fun constructionPlaysOpponentMove() {
        for (puzzle in listOf(MATE_IN_1, TWO_MATES, FOUR_MOVES, PROMO, BLACK_SOLVER)) {
            // 每道题的局面和剧本着法都先用 :core-chess 校验合法
            var pos = Position.fromFen(puzzle.fen)
            for (u in puzzle.moves) {
                pos = pos.play(Move.parseUci(u))
            }
        }
        val s = PuzzleSession(MATE_IN_1)
        assertEquals(Color.WHITE, s.solver)
        val expected = after(MATE_IN_1.fen, "a3a2")
        assertEquals(expected, s.startFen)
        assertEquals(expected, s.fen)
        assertEquals("a3a2", s.lastMove)
        assertEquals(SessionStatus.YOUR_TURN, s.status)
        assertFalse(s.failed)
        assertFalse(s.solvedClean)
    }

    @Test
    fun blackSolver() {
        val s = PuzzleSession(BLACK_SOLVER)
        assertEquals(Color.BLACK, s.solver)
        assertEquals(after(BLACK_SOLVER.fen, "a4a5"), s.fen)
        assertEquals(Submit.Correct(null, true), s.submit("d8d1"))
        assertTrue(Position.fromFen(s.fen).isCheckmate())
    }

    // ---------- 一步题 ----------

    @Test
    fun oneMoveAnswerSolves() {
        val s = PuzzleSession(MATE_IN_1)
        assertEquals(Submit.Correct(null, true), s.submit("d1d8"))
        assertEquals(SessionStatus.FINISHED, s.status)
        assertTrue(s.solvedClean)
        assertEquals("d1d8", s.lastMove)
        assertTrue(Position.fromFen(s.fen).isCheckmate())
        // FINISHED 后再走无效
        assertEquals(Submit.Illegal, s.submit("d8d1"))
        assertNull(s.hint())
    }

    @Test
    fun otherMateAlsoSolves() {
        val s = PuzzleSession(TWO_MATES)
        // a1a8 不是剧本答案，但同样将死
        assertEquals(Submit.Correct(null, true), s.submit("a1a8"))
        assertEquals(SessionStatus.FINISHED, s.status)
        assertTrue(s.solvedClean)
        assertEquals("a1a8", s.lastMove)
        assertTrue(Position.fromFen(s.fen).isCheckmate())
    }

    @Test
    fun illegalSubmits() {
        val s = PuzzleSession(MATE_IN_1)
        assertEquals(Submit.Illegal, s.submit("a8a7"))   // 空格上没子
        assertEquals(Submit.Illegal, s.submit("e8e8"))   // 原地不动
        assertEquals(Submit.Illegal, s.submit("zz9"))    // 格式错误
        assertEquals(Submit.Illegal, s.submit("d1d8q"))  // 不存在的升变
        assertEquals(s.startFen, s.fen)
        assertEquals("a3a2", s.lastMove)
        assertEquals(SessionStatus.YOUR_TURN, s.status)
    }

    // ---------- 多步题 ----------

    @Test
    fun multiMoveAutoReplyAndLastMove() {
        val s = PuzzleSession(FOUR_MOVES)
        val r = s.submit("d2d4")
        assertEquals(Submit.Correct("e5d4", false), r)
        assertEquals("e5d4", s.lastMove)
        assertEquals(after(FOUR_MOVES.fen, "g8f6", "d2d4", "e5d4"), s.fen)
        assertEquals(SessionStatus.YOUR_TURN, s.status)
        assertEquals(Submit.Correct(null, true), s.submit("c3d4"))
        assertEquals(SessionStatus.FINISHED, s.status)
        assertTrue(s.solvedClean)
    }

    @Test
    fun midStepAlsoGoodKeepsState() {
        val s = PuzzleSession(FOUR_MOVES)
        val before = s.fen
        val nj = s.submit("b2b3")
        assertIs<Submit.NeedsJudge>(nj)
        assertEquals(before, nj.fen)
        assertEquals("b2b3", nj.played)
        assertEquals("d2d4", nj.answer)
        // 状态不变
        assertEquals(before, s.fen)
        assertEquals("g8f6", s.lastMove)
        // 同样好（0.62 vs 0.60，差 0.02 < 0.03）
        assertEquals(Judged.AlsoGoodTryAgain, s.resolve(nj, judge(0.62), judge(0.60)))
        assertEquals(before, s.fen)
        assertEquals("g8f6", s.lastMove)
        assertEquals(SessionStatus.YOUR_TURN, s.status)
        assertFalse(s.failed)
    }

    @Test
    fun midStepWrongRetryThenSolve() {
        val s = PuzzleSession(FOUR_MOVES)
        val before = s.fen
        val nj = s.submit("b2b3") as Submit.NeedsJudge
        val wrong = s.resolve(nj, judge(0.62), judge(0.20, bestReply = "d8g5"))
        assertEquals(Judged.Wrong("d8g5"), wrong)
        // 局面含你这步
        assertEquals(after(FOUR_MOVES.fen, "g8f6", "b2b3"), s.fen)
        assertEquals("b2b3", s.lastMove)
        assertEquals(SessionStatus.WRONG, s.status)
        assertTrue(s.failed)
        // WRONG 状态下走子、提示都无效
        assertEquals(Submit.Illegal, s.submit("d2d4"))
        assertNull(s.hint())
        // retry 回到出错前，failed 不清除
        s.retry()
        assertEquals(before, s.fen)
        assertEquals("g8f6", s.lastMove)
        assertEquals(SessionStatus.YOUR_TURN, s.status)
        assertTrue(s.failed)
        // 再走答案能解完，solvedClean = false
        assertEquals(Submit.Correct("e5d4", false), s.submit("d2d4"))
        assertEquals(Submit.Correct(null, true), s.submit("c3d4"))
        assertEquals(SessionStatus.FINISHED, s.status)
        assertFalse(s.solvedClean)
    }

    @Test
    fun retryOutsideWrongHasNoEffect() {
        val s = PuzzleSession(FOUR_MOVES)
        s.retry()
        assertEquals(SessionStatus.YOUR_TURN, s.status)
        s.submit("d2d4")
        s.submit("c3d4")
        s.retry()
        assertEquals(SessionStatus.FINISHED, s.status)
        assertTrue(s.solvedClean)
    }

    @Test
    fun lastStepAlternativeSolves() {
        val s = PuzzleSession(FOUR_MOVES)
        s.submit("d2d4")
        val nj = s.submit("b2b3") as Submit.NeedsJudge
        // 两边都 ≥0.90，同样好；这是最后一步
        val r = s.resolve(nj, judge(0.95), judge(0.92))
        assertEquals(Judged.AlternativeSolved("c3d4"), r)
        assertEquals(SessionStatus.FINISHED, s.status)
        assertFalse(s.failed)
        assertTrue(s.solvedClean)
        // 局面停在你走的那步之后，lastMove 是你走的着法
        assertEquals(after(FOUR_MOVES.fen, "g8f6", "d2d4", "e5d4", "b2b3"), s.fen)
        assertEquals("b2b3", s.lastMove)
    }

    @Test
    fun stalePendingThrows() {
        val s = PuzzleSession(FOUR_MOVES)
        val nj = s.submit("b2b3") as Submit.NeedsJudge
        // 之后又走了答案，nj 已过期
        s.submit("d2d4")
        assertFailsWith<IllegalStateException> {
            s.resolve(nj, judge(0.62), judge(0.50))
        }
        // 伪造的 pending（没由本局面发出过）也抛
        assertFailsWith<IllegalStateException> {
            s.resolve(Submit.NeedsJudge(s.fen, "a2a3", "c3d4"), judge(0.6), judge(0.5))
        }
        // 状态未被破坏：还能正常解完
        assertEquals(Submit.Correct(null, true), s.submit("c3d4"))
    }

    @Test
    fun resolveConsumedTwiceThrows() {
        val s = PuzzleSession(FOUR_MOVES)
        val nj = s.submit("b2b3") as Submit.NeedsJudge
        s.resolve(nj, judge(0.62), judge(0.20))
        // 同一个 pending 不能再 resolve 第二次
        assertFailsWith<IllegalStateException> {
            s.resolve(nj, judge(0.62), judge(0.20))
        }
    }

    // ---------- 提示与看答案 ----------

    @Test
    fun hintsEscalateWithoutMarkingCorrectMoveFailed() {
        val s = PuzzleSession(FOUR_MOVES)
        assertEquals(PuzzleHint.Piece("d2"), s.hint())
        assertEquals(PuzzleHint.Arrow("d2", "d4"), s.hint())
        assertEquals(PuzzleHint.Arrow("d2", "d4"), s.hint())
        assertFalse(s.failed)
        assertTrue(s.usedHint)
        s.submit("d2d4")
        // 每一步重新从标子开始
        assertEquals(PuzzleHint.Piece("c3"), s.hint())
        assertEquals(PuzzleHint.Arrow("c3", "d4"), s.hint())
        s.submit("c3d4")
        assertEquals(SessionStatus.FINISHED, s.status)
        assertFalse(s.solvedClean)
    }

    @Test
    fun solutionFromYourTurn() {
        val s = PuzzleSession(FOUR_MOVES)
        assertEquals(listOf("d2d4", "e5d4", "c3d4"), s.solution())
        assertEquals(SessionStatus.FINISHED, s.status)
        assertTrue(s.failed)
        assertFalse(s.solvedClean)
        assertEquals("c3d4", s.lastMove)
        assertEquals(after(FOUR_MOVES.fen, "g8f6", "d2d4", "e5d4", "c3d4"), s.fen)
        // 已结束再看答案是空表
        assertEquals(emptyList(), s.solution())
    }

    @Test
    fun solutionFromWrongUndoesPlayed() {
        val s = PuzzleSession(FOUR_MOVES)
        s.submit("d2d4")
        val nj = s.submit("b2b3") as Submit.NeedsJudge
        s.resolve(nj, judge(0.9), judge(0.1))
        assertEquals(SessionStatus.WRONG, s.status)
        // WRONG 时先退回出错前，剩余着法从 c3d4 开始
        assertEquals(listOf("c3d4"), s.solution())
        assertEquals(SessionStatus.FINISHED, s.status)
        assertTrue(s.failed)
        assertEquals(after(FOUR_MOVES.fen, "g8f6", "d2d4", "e5d4", "c3d4"), s.fen)
        assertEquals("c3d4", s.lastMove)
    }

    // ---------- 升变 ----------

    @Test
    fun promotionAnswer() {
        val s = PuzzleSession(PROMO)
        assertEquals(Submit.Correct(null, true), s.submit("e7e8q"))
        assertTrue(s.solvedClean)
        // 升变成车合法但不是答案 → NeedsJudge
        val s2 = PuzzleSession(PROMO)
        val nj = s2.submit("e7e8r")
        assertIs<Submit.NeedsJudge>(nj)
        assertEquals("e7e8q", nj.answer)
        assertEquals("e7e8r", nj.played)
    }
}
