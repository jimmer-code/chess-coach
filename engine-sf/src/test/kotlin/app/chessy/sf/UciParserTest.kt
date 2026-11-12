package app.chessy.sf

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * UCI 解析测试。
 *
 * 测试数据是官方 Stockfish 19（tag `sf_19`，网络 nn-1a298aa575a0.nnue）实际跑出来的输出，
 * 直接贴的原始行，改了格式就别想通过。
 */
class UciParserTest {

    /** MultiPV 3，起始局面 `go nodes 1000000` 的最后几行（真机/本机各跑过，格式一样）。 */
    private val multipv3Tail = listOf(
        "info depth 19 seldepth 34 multipv 1 score cp 23 nodes 1001405 nps 2135191 hashfull 86 tbhits 0 time 469 " +
            "pv d2d4 g8f6 c2c4 e7e6 g1f3 d7d5 c1g5 f8e7 e2e3 h7h6 g5h4 e8g8 b1c3 f6e4 h4e7 d8e7 d1b3 e4c3 b3c3 " +
            "f8d8 f1e2 d5c4 c3c4",
        "info depth 19 seldepth 33 multipv 2 score cp 18 nodes 1001405 nps 2135191 hashfull 86 tbhits 0 time 469 " +
            "pv g1f3 g8f6 d2d4 e7e6 c2c4 d7d5 b1c3 c7c5 c4d5 f6d5 e2e4 d5c3 b2c3 c5d4 c3d4 b8c6 a2a3 f8e7 c1f4 e8g8",
        "info depth 18 seldepth 22 multipv 3 score cp 25 nodes 1001405 nps 2135191 hashfull 86 tbhits 0 time 469 " +
            "pv e2e4 e7e5 g1f3 b8c6 f1b5 g8f6 e1g1 f6e4 f1e1 e4d6 f3e5 c6e5 e1e5 f8e7 b5f1 e8g8 b1c3 e7f6",
    )

    /** 同一个搜索的前半部分：不完整的行必须被忽略，不能覆盖已经拿到的线。 */
    private val multipv3Head = listOf(
        "info string Available processors: 0-9",
        "info string Using 2 threads",
        "info string NNUE evaluation using nn-1a298aa575a0.nnue (109MiB, (86896, 1024, 32, 32, 1))",
        // 刚 go 出去、还没出 PV 的行
        "info depth 1 seldepth 0 multipv 1 score cp 0 nodes 0 nps 0 hashfull 0 tbhits 0 time 1 pv ",
        "info depth 17 seldepth 24 multipv 1 score cp 20 nodes 850000 nps 2000000 hashfull 70 tbhits 0 time 425 " +
            "pv d2d4 g8f6 c2c4 e7e6 g1f3",
        "info depth 17 seldepth 23 multipv 2 score cp 15 nodes 850000 nps 2000000 hashfull 70 tbhits 0 time 425 " +
            "pv g1f3 g8f6 d2d4 e7e6",
    )

    @Test
    fun `解析 multipv 3 的完整 info 行`() {
        val infos = multipv3Tail.map { UciParser.parseInfo(it) }

        assertTrue(infos.all { it != null })
        assertEquals(listOf(1, 2, 3), infos.map { it!!.multipv })
        assertEquals(listOf(19, 19, 18), infos.map { it!!.depth })
        assertEquals(listOf(23, 18, 25), infos.map { it!!.scoreCp })
        assertEquals(listOf(null, null, null), infos.map { it!!.mateIn })
        assertEquals(listOf("d2d4", "g1f3", "e2e4"), infos.map { it!!.pv.first() })
        assertEquals(listOf(null, null, null), infos.map { it!!.bound })
        assertEquals(1_001_405L, infos[0]!!.nodes)
        assertTrue(infos.all { it!!.isComplete })
    }

    @Test
    fun `每个 multipv 只保留最后一条完整的 info`() {
        val acc = InfoAccumulator()
        (multipv3Head + multipv3Tail).forEach { line ->
            UciParser.parseInfo(line)?.let(acc::accept)
        }

        val lines = acc.lines(3)
        assertEquals(3, lines.size)
        assertEquals(multipv3Tail.map { UciParser.parseInfo(it)!!.pv }, lines.map { it.moves })
        assertEquals(listOf(19, 19, 18), lines.map { it.depth })
        assertEquals(1_001_405L, acc.nodes)
    }

    @Test
    fun `没有 PV 的 info 不算结果`() {
        // Stockfish 在节点数为 0 时会打这种行；解析得出 depth，但不是完整的一条线
        val info = UciParser.parseInfo(
            "info depth 1 seldepth 0 multipv 1 score cp 0 nodes 0 nps 0 hashfull 0 tbhits 0 time 1 pv ",
        )
        assertTrue(info != null)
        assertEquals(1, info.depth)
        assertEquals(emptyList(), info.pv)
        assertTrue(!info.isComplete)

        val acc = InfoAccumulator()
        acc.accept(info)
        assertEquals(emptyList(), acc.lines(1))
    }

    @Test
    fun `info string 行不算结果`() {
        assertNull(UciParser.parseInfo("info string NNUE evaluation using nn-1a298aa575a0.nnue (109MiB, (86896, 1024, 32, 32, 1))"))
        assertNull(UciParser.parseInfo("info string Network replica 1: Shared memory."))
        // 版本横幅也不是 info 行
        assertNull(UciParser.parseInfo("Stockfish 19 by the Stockfish developers (see AUTHORS file)"))
    }

    @Test
    fun `将杀分数：我方一步杀`() {
        val info = UciParser.parseInfo(
            "info depth 245 seldepth 2 multipv 1 score mate 1 nodes 4901 nps 2450500 hashfull 0 tbhits 0 time 2 pv h7h8",
        )!!
        assertEquals(1, info.mateIn)
        assertNull(info.scoreCp)
        assertEquals(listOf("h7h8"), info.pv)
        assertEquals(listOf("h7h8"), info.toLine().moves)
    }

    @Test
    fun `将杀分数：我方被杀（负的 mate）`() {
        val info = UciParser.parseInfo(
            "info depth 245 seldepth 3 multipv 1 score mate -1 nodes 499 nps 249500 hashfull 0 tbhits 0 time 2 " +
                "pv h7h8 g6g7",
        )!!
        assertEquals(-1, info.mateIn)
        assertNull(info.scoreCp)
        assertEquals(listOf("h7h8", "g6g7"), info.pv)
    }

    @Test
    fun `bound 分：lowerbound 和 upperbound`() {
        val lower = UciParser.parseInfo(
            "info depth 16 seldepth 26 multipv 1 score cp 24 lowerbound nodes 123487 nps 942648 hashfull 45 " +
                "tbhits 0 time 131 pv f3g5 d7d5",
        )!!
        assertEquals(24, lower.scoreCp)
        assertEquals(Bound.LOWER, lower.bound)
        assertNull(lower.mateIn)

        val upper = UciParser.parseInfo(
            "info depth 15 seldepth 21 multipv 1 score cp 23 upperbound nodes 77848 nps 483527 hashfull 27 " +
                "tbhits 0 time 161 pv d2d3 f8c5",
        )!!
        assertEquals(23, upper.scoreCp)
        assertEquals(Bound.UPPER, upper.bound)

        val exact = UciParser.parseInfo(multipv3Tail[0])!!
        assertNull(exact.bound)
    }

    @Test
    fun `没有合法着法时的 mate 0 行`() {
        // 已被将死：Stockfish 输出这条，然后 bestmove (none)
        val info = UciParser.parseInfo("info depth 0 score mate 0")!!
        assertEquals(0, info.depth)
        assertEquals(0, info.mateIn)
        assertTrue(!info.isComplete)
    }

    @Test
    fun `bestmove 行`() {
        assertEquals("d2d4", UciParser.parseBestMove("bestmove d2d4 ponder g8f6"))
        assertEquals("h7h8", UciParser.parseBestMove("bestmove h7h8"))
        assertEquals("", UciParser.parseBestMove("bestmove (none)"))
        assertEquals("", UciParser.parseBestMove("bestmove"))
    }

    @Test
    fun `不认识的字段直接跳过，不影响后面的解析`() {
        // 未来版本加了字段也不能把解析搞坏（PV 之后的内容按着法处理，所以只测 PV 之前）
        val info = UciParser.parseInfo(
            "info depth 12 seldepth 18 multipv 1 score cp 34 wibble 7 nodes 12345 pv e2e4 e7e5",
        )!!
        assertEquals(12, info.depth)
        assertEquals(34, info.scoreCp)
        assertEquals(12_345L, info.nodes)
        assertEquals(listOf("e2e4", "e7e5"), info.pv)
    }
}
