package app.chessy.coach

import app.chessy.core.Color
import app.chessy.core.Position
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertTrue

/** 性能冒烟：Facts.of + MoveAnalyzer.analyze + Explain.opponentMove 平均 < 3ms。 */
class PerfTest {

    @Test
    fun `组合调用平均小于3ms`() {
        // 确定性地下几十步（legalMoves 顺序固定），拿到几十个中局局面
        val fens = mutableListOf<String>()
        var pos = Position.fromFen(START)
        repeat(36) { i ->
            fens += pos.fen()
            val moves = pos.legalMoves()
            pos = pos.play(moves[i * 7 % moves.size])
        }
        fens += pos.fen()
        assertTrue(fens.size > 30)

        var total = 0L
        var runs = 0
        for (round in 0 until 5) {
            for (fen in fens) {
                val p = Position.fromFen(fen)
                val side = p.sideToMove
                val uci = p.legalMoves().firstOrNull { !p.isCapture(it) }?.uci()
                    ?: p.legalMoves().first().uci()
                val t = measureNanoTime {
                    Facts.of(fen)
                    val mf = MoveAnalyzer.analyze(fen, uci)
                    Explain.opponentMove(fen, uci, if (side == Color.WHITE) Color.BLACK else Color.WHITE)
                }
                if (round >= 2) { total += t; runs++ } // 前两轮热身
            }
        }
        val avgMs = total / 1_000_000.0 / runs
        println("T-10 coach pipeline avg: ${"%.3f".format(avgMs)} ms over $runs runs on ${fens.size} positions")
        assertTrue(avgMs < 3.0, "平均耗时 ${"%.3f".format(avgMs)}ms 超过 3ms")
    }

    companion object {
        private const val START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    }
}
