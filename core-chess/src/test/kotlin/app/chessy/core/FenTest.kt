package app.chessy.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FenTest {

    @Test
    fun roundtrip() {
        val fens = listOf(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
            "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1",
            "8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1",
            "rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8",
            "rnbqkbnr/1pp1pppp/p7/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 3",
            "r3k2r/8/8/8/8/8/8/R3K2R w Kq - 5 20",
            "8/1P6/8/8/8/7k/8/K7 w - - 0 1",
            "8/8/8/8/8/8/8/K6k w - - 37 42"
        )
        for (fen in fens) {
            assertEquals(fen, Position.fromFen(fen).fen(), "FEN 往返不一致: $fen")
        }
    }

    @Test
    fun invalidFen() {
        val bad = listOf(
            "",
            "8/8/8/8/8/8/8/8 w - - 0 1",                                  // 没有王
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR x KQkq - 0 1",   // 轮走方非法
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1 7", // 字段过多
            "P7/8/8/8/8/8/8/K6k w - - 0 1",                             // 兵在第 8 横排
            "8/8/8/8/8/8/8/KK5k w - - 0 1",                             // 两个白王
            "4k3/8/8/8/8/8/8/4K3 w - e4 0 1",                           // 过路兵格与轮走方不符
            "4k3/8/8/8/8/8/8/4K3 w K - 0 1",                            // 有易位权但车不在
            "4k3/8/8/8/8/8/8/4K3 w - - x 1",                            // 半回合数非数字
            "4k3/8/8/8/8/8/8/4K3 w - - 0 0",                            // 回合数为 0
            "4k3/8/8/8/8/8/8 w - - 0 1",                                // 只有 7 行
            "8/8/8/8/8/8/8/K7 w - - 0 1",                               // 只有白王，缺黑王
            "8/8/8/8/8/8/8/Kk6 w - - 0 1"                               // 两王相邻，非法局面
        )
        for (fen in bad) {
            assertFailsWith<IllegalArgumentException>("应拒绝非法 FEN: $fen") {
                Position.fromFen(fen)
            }
        }
    }

    @Test
    fun positionKeyBasics() {
        assertEquals(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq -",
            Position.START.positionKey()
        )
        // 不含回合数字段
        val pos = Position.fromFen("8/8/8/8/8/8/8/K6k w - - 37 42")
        assertEquals("8/8/8/8/8/8/8/K6k w - -", pos.positionKey())
    }

    @Test
    fun positionKeyEpSquare() {
        // 1.e4 后 FEN 有 e3，但无兵可吃 -> key 写 '-'
        val afterE4 = Position.START.play(Move.parseUci("e2e4"))
        assertEquals(
            "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1",
            afterE4.fen()
        )
        assertEquals(
            "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq -",
            afterE4.positionKey()
        )

        // 1.e4 a6 2.e5 d5：e5 兵可吃 d6 -> key 保留 d6
        var g = Game()
        for (u in listOf("e2e4", "a7a6", "e4e5", "d7d5")) g.play(Move.parseUci(u))
        assertEquals(
            "rnbqkbnr/1pp1pppp/p7/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 3",
            g.current.fen()
        )
        assertEquals(
            "rnbqkbnr/1pp1pppp/p7/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6",
            g.current.positionKey()
        )

        // 横向牵制：b5 兵吃过路兵会暴露己方王 -> 不算合法 ep -> key 写 '-'
        val pinned = Position.fromFen("8/8/8/KPp4r/8/8/8/7k w - c6 0 1")
        assertEquals("8/8/8/KPp4r/8/8/8/7k w - -", pinned.positionKey())
    }
}
