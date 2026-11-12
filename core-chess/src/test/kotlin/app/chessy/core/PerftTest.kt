package app.chessy.core

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 期望值抄自 chessprogramming.org 的 "Perft Results" 页面：
 * https://www.chessprogramming.org/Perft_Results
 */
class PerftTest {

    private fun check(fen: String, vararg depthExpected: Pair<Int, Long>) {
        val pos = Position.fromFen(fen)
        for ((d, expected) in depthExpected) {
            assertEquals(expected, perft(pos, d), "FEN=$fen depth=$d")
        }
    }

    @Test
    fun startpos() = check(
        "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
        1 to 20L, 2 to 400L, 3 to 8902L, 4 to 197281L, 5 to 4865609L
    )

    @Test
    fun kiwipete() = check(
        "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1",
        1 to 48L, 2 to 2039L, 3 to 97862L, 4 to 4085603L
    )

    @Test
    fun position3() = check(
        "8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1",
        1 to 14L, 2 to 191L, 3 to 2812L, 4 to 43238L, 5 to 674624L
    )

    @Test
    fun position4() = check(
        "r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1",
        1 to 6L, 2 to 264L, 3 to 9467L, 4 to 422333L
    )

    /** Position 4 的镜像局面（双方均无易位权，数值与原局面不同；已用 python-chess 核对）。 */
    @Test
    fun position4Mirror() = check(
        "r2q1rk1/pP1p2pp/Q4n2/bbp1p3/Np6/1B3NBn/pPPP1PPP/R3K2R b - - 0 1",
        1 to 6L, 2 to 258L, 3 to 9221L, 4 to 404587L
    )

    @Test
    fun position5() = check(
        "rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8",
        1 to 44L, 2 to 1486L, 3 to 62379L, 4 to 2103487L
    )

    @Test
    fun position6() = check(
        "r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 w - - 0 10",
        1 to 46L, 2 to 2079L, 3 to 89890L, 4 to 3894594L
    )

    @Test
    fun startposDepth5Timing() {
        val pos = Position.START
        perft(pos, 4) // JIT 预热
        val t0 = System.nanoTime()
        val nodes = perft(pos, 5)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("[perft] startpos depth5 = $nodes nodes, ${ms} ms")
        assertEquals(4865609L, nodes)
    }
}
