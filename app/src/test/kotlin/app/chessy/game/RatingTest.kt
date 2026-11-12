package app.chessy.game

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RatingTest {

    @Test
    fun `expected score`() {
        assertEquals(0.5, Rating.expectedScore(800, 800), 1e-9)
        // +400 分差 → 期望 ≈ 0.0909
        assertEquals(1.0 / 11.0, Rating.expectedScore(800, 1200), 1e-3)
        // 对手更强时玩家期望 < 0.5，更弱时 > 0.5
        assertTrue(Rating.expectedScore(800, 1600) < 0.5)
        assertTrue(Rating.expectedScore(1600, 800) > 0.5)
    }

    @Test
    fun `apply game formula`() {
        // 800 vs 900，胜：E=1/(1+10^0.25)≈0.36，K=40，Δ≈+26
        val (r1, d1) = Rating.applyGame(800, 900, 1.0, gamesPlayed = 0)
        assertEquals(826, r1); assertEquals(26, d1)
        // 同局输：Δ≈-14
        val (r2, d2) = Rating.applyGame(800, 900, 0.0, gamesPlayed = 0)
        assertEquals(786, r2); assertEquals(-14, d2)
        // 和棋：Δ = 40×(0.5-0.36)≈+6
        val (r3, d3) = Rating.applyGame(800, 900, 0.5, gamesPlayed = 0)
        assertEquals(806, r3); assertEquals(6, d3)
    }

    @Test
    fun `k factor switches after 10 games`() {
        assertEquals(40, Rating.kFactor(0))
        assertEquals(40, Rating.kFactor(9))
        assertEquals(24, Rating.kFactor(10))
        assertEquals(24, Rating.kFactor(100))
        // 同样胜负，第 10 局以后增量变小
        val early = Rating.applyGame(800, 800, 1.0, 9).second
        val late = Rating.applyGame(800, 800, 1.0, 10).second
        assertTrue(abs(early) > abs(late))
    }

    @Test
    fun `rating floor at 400`() {
        val (r, d) = Rating.applyGame(402, 800, 0.0, 0)
        assertEquals(400, r)
        assertEquals(-2, d)   // 实际增量被下限裁剪
        val (r2, _) = Rating.applyGame(400, 2200, 0.0, 0)
        assertEquals(400, r2)
    }

    @Test
    fun `adaptive opponent elo`() {
        assertEquals(900, Rating.adaptiveOpponentElo(800))
        assertEquals(800, Rating.adaptiveOpponentElo(400))   // 500 → 下限 800
        assertEquals(950, Rating.adaptiveOpponentElo(838))   // 938 → 950
        assertEquals(900, Rating.adaptiveOpponentElo(813))   // 913 → 900
        assertEquals(2200, Rating.adaptiveOpponentElo(2150)) // 2250 → 上限 2200
        assertEquals(2200, Rating.adaptiveOpponentElo(3000))
    }
}
