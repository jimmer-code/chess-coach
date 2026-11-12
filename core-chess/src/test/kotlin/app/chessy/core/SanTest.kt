package app.chessy.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SanTest {

    private fun sanOf(fen: String, uci: String): String =
        Position.fromFen(fen).san(Move.parseUci(uci))

    private fun parse(fen: String, san: String): Move =
        Position.fromFen(fen).parseSan(san)

    @Test
    fun basics() {
        val p = Position.START
        assertEquals("e4", p.san(Move.parseUci("e2e4")))
        assertEquals("Nf3", p.san(Move.parseUci("g1f3")))
        // 兵吃子带出发点文件
        val pos = Position.fromFen("4k3/8/8/3p4/4P3/8/8/4K3 w - - 0 1")
        assertEquals("exd5", pos.san(Move.parseUci("e4d5")))
    }

    @Test
    fun disambiguationByFile() {
        // 马 c3、g3 都能到 e4：文件不同 -> 文件消歧
        val pos = Position.fromFen("4k3/8/8/8/8/2N3N1/8/4K3 w - - 0 1")
        assertEquals("Nce4", pos.san(Move.parseUci("c3e4")))
        assertEquals("Nge4", pos.san(Move.parseUci("g3e4")))
    }

    @Test
    fun disambiguationByRank() {
        // 马 f2、f6 都能到 e4：同文件 -> 行号消歧
        val pos = Position.fromFen("7k/8/5N2/8/8/8/5N2/4K3 w - - 0 1")
        assertEquals("N2e4", pos.san(Move.parseUci("f2e4")))
        assertEquals("N6e4", pos.san(Move.parseUci("f6e4")))
        assertEquals("N2g4", pos.san(Move.parseUci("f2g4")))
        assertEquals("N6g4", pos.san(Move.parseUci("f6g4")))
    }

    @Test
    fun disambiguationFileAndRank() {
        // 后 d4/d8/h4 都能到 f6：d8 与 d4 同文件、h4 与 d4 同横排 -> 文件+行号
        val pos = Position.fromFen("3Q4/8/8/8/3Q3Q/8/k7/6K1 w - - 0 1")
        assertEquals("Qd4f6", pos.san(Move.parseUci("d4f6")))
        assertEquals("Q8f6", pos.san(Move.parseUci("d8f6")))
        assertEquals("Qhf6", pos.san(Move.parseUci("h4f6")))
    }

    @Test
    fun noDisambiguationWhenRivalPinned() {
        // 马 e5 被车 e8 牵制，不能消歧另一个马 c6 到 e7？换：两马都能到 d7，但一个被牵制
        // 白王 e1、白马 e5（被黑车 e8 牵制）、白马 f6：f6 马到 d7 时 e5 马不能动 -> "Nd7"
        val pos = Position.fromFen("k3r3/8/5N2/4N3/8/8/8/4K3 w - - 0 1")
        assertEquals("Nd7", pos.san(Move.parseUci("f6d7")))
        // e5 马被牵制，走子非法
        assertFailsWith<IllegalArgumentException> { pos.play(Move.parseUci("e5d7")) }
    }

    @Test
    fun castling() {
        val pos = Position.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        assertEquals("O-O", pos.san(Move.parseUci("e1g1")))
        assertEquals("O-O-O", pos.san(Move.parseUci("e1c1")))
    }

    @Test
    fun promotion() {
        assertEquals("b8=Q", sanOf("8/1P6/8/8/8/7k/8/K7 w - - 0 1", "b7b8q"))
        assertEquals("bxa8=N", sanOf("n7/1P6/8/8/8/7k/8/K7 w - - 0 1", "b7a8n"))
        // 升变带将军
        assertEquals("b8=Q+", sanOf("4k3/1P6/8/8/8/8/8/K7 w - - 0 1", "b7b8q"))
    }

    @Test
    fun checkAndMateSuffix() {
        assertEquals("Ra8+", sanOf("4k3/8/8/8/8/8/8/R3K3 w - - 0 1", "a1a8"))
        assertEquals("Ra8#", sanOf("6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1", "a1a8"))
        // 傻瓜将杀：1.f3 e5 2.g4 Qh4#
        val g = Game()
        for (u in listOf("f2f3", "e7e5", "g2g4")) g.play(Move.parseUci(u))
        assertEquals("Qh4#", g.current.san(Move.parseUci("d8h4")))
    }

    @Test
    fun parseSanTolerant() {
        // 傻瓜将杀前黑方局面
        val fen = "rnbqkbnr/pppp1ppp/8/4p3/6P1/5P2/PPPPP2P/RNBQKBNR b KQkq - 0 2"
        val want = Move.parseUci("d8h4")
        for (s in listOf("Qh4", "Qh4#", "Qh4+", "Qh4!?", "Qh4??")) {
            assertEquals(want, parse(fen, s), "parseSan($s)")
        }
        // 0-0 / 0-0-0 / o-o 写法
        val cfen = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"
        assertEquals(Move.parseUci("e1g1"), parse(cfen, "O-O"))
        assertEquals(Move.parseUci("e1g1"), parse(cfen, "0-0"))
        assertEquals(Move.parseUci("e1c1"), parse(cfen, "O-O-O"))
        assertEquals(Move.parseUci("e1c1"), parse(cfen, "0-0-0"))
        // 升变不带 = 号、吃子不带 x
        val pfen = "n7/1P6/8/8/8/7k/8/K7 w - - 0 1"
        assertEquals(Move.parseUci("b7a8n"), parse(pfen, "bxa8=N"))
        assertEquals(Move.parseUci("b7a8n"), parse(pfen, "ba8N"))
        // 无法解析
        assertFailsWith<IllegalArgumentException> { parse(fen, "Ke2") }
        assertFailsWith<IllegalArgumentException> { parse(fen, "hello") }
    }

    /** san 与 parseSan 在所有 perft 局面上的全合法着法往返。 */
    @Test
    fun sanRoundtripAllLegalMoves() {
        val fens = listOf(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
            "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1",
            "8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1",
            "r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1",
            "rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8",
            "r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 w - - 0 10"
        )
        var checked = 0
        for (fen in fens) {
            val pos = Position.fromFen(fen)
            for (m in pos.legalMoves()) {
                val s = pos.san(m)
                assertEquals(m, pos.parseSan(s), "往返失败: fen=$fen san=$s")
                checked++
                // 再走一层，扩大覆盖面
                for (m2 in pos.play(m).legalMoves()) {
                    val p2 = pos.play(m)
                    val s2 = p2.san(m2)
                    assertEquals(m2, p2.parseSan(s2), "二层往返失败: fen=$fen san=$s2")
                    checked++
                }
            }
        }
        println("[san] roundtrip checked $checked moves")
    }
}
