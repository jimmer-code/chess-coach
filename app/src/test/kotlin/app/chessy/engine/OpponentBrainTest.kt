package app.chessy.engine

import app.chessy.core.Move
import app.chessy.core.Position
import app.chessy.maia.MaiaMove
import app.chessy.maia.MaiaResult
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpponentBrainTest {

    private fun pos(fen: String) = Position.fromFen(fen)

    private fun resultFor(p: Position, prob: Float = 0f): MaiaResult {
        val legal = p.legalMoves()
        return MaiaResult(legal.map { MaiaMove(it.uci(), prob) }, 0.4f, 0.3f, 0.3f)
    }

    private fun coef(p: Position, uci: String, personality: Personality, compMoves: Int = 5,
                   gameUcis: List<String> = emptyList(), openings: Map<String, List<String>> = emptyMap()): Double =
        OpponentBrain(Random(0)).moveCoefficient(
            Move.parseUci(uci), p, personality, compMoves, gameUcis, openings,
        )

    // ---------- 系数边界：任何着法都夹在 0.7~1.6 ----------

    @Test
    fun `coefficient stays within bounds for all personalities and moves`() {
        val fens = listOf(
            Position.START.fen(),
            "rnbqkbnr/pppp1ppp/8/4p3/4P3/3P4/PPP2PPP/RNBQK1NR b KQkq - 0 2", // 黑有 Bb4+（d2 已空）
            "rnbqkbnr/pppp1ppp/8/4p3/3N4/8/PPPPPPPP/RNBQKBNR w KQkq - 0 2", // 白马 d4 被攻
            "r3k2r/pppppppp/8/8/8/8/PPPPPPPP/R3K2R w KQkq - 0 1",          // 双方可易位
            "6k1/8/8/8/8/8/5PPP/6K1 w - - 0 1",                          // 王翼兵前
            "rnbqkbnr/1ppppppp/8/8/Pp6/8/1PPPPPPP/RNBQKBNR b KQkq a3 0 2", // 黑可 b4xa3 吃过路兵
        )
        for (fen in fens) {
            val p = pos(fen)
            for (personality in Personality.entries) {
                for (m in p.legalMoves()) {
                    val c = OpponentBrain(Random(1)).moveCoefficient(
                        m, p, personality, 5, emptyList(), emptyMap(),
                    )
                    assertTrue(c in 0.7..1.6, "系数越界: $personality ${m.uci()} = $c @ $fen")
                }
            }
        }
    }

    // ---------- 均衡型不加权 ----------

    @Test
    fun `balanced personality never reweights`() {
        val p = pos("rnbqkbnr/pppp1ppp/8/4p3/4P3/3P4/PPP2PPP/RNBQK1NR b KQkq - 0 2")
        for (m in p.legalMoves()) {
            assertEquals(1.0, coef(p, m.uci(), Personality.BALANCED), m.uci())
        }
    }

    // ---------- 进攻型系数 ----------

    @Test
    fun `aggressive coefficients`() {
        // 将军 ×1.4：黑 Bf8-b4+（d2/c3 空，将军线 b4-c3-d2-e1 通）
        val checkPos = pos("rnbqkbnr/pppp1ppp/8/4p3/4P3/3P4/PPP2PPP/RNBQK1NR b KQkq - 0 2")
        assertEquals(1.4, coef(checkPos, "f8b4", Personality.AGGRESSIVE), "将军应 ×1.4")
        assertEquals(1.0, coef(checkPos, "g8f6", Personality.AGGRESSIVE))

        // 吃子 ×1.25：黑 e5xd4（不将、不贴王）
        val capPos = pos("rnbqkbnr/pppp1ppp/8/4p3/3PP3/8/PPP2PPP/RNBQKBNR b KQkq d3 0 2")
        assertEquals(1.25, coef(capPos, "e5d4", Personality.AGGRESSIVE), "吃子应 ×1.25")
        // 吃过路兵也是吃子：黑兵 b4 吃刚 a2-a4 的白兵落到 a3（a3 距白王 4 格，不触发贴王）
        val epPos = pos("rnbqkbnr/1ppppppp/8/8/Pp6/8/1PPPPPPP/RNBQKBNR b KQkq a3 0 2")
        assertEquals(1.25, coef(epPos, "b4a3", Personality.AGGRESSIVE), "吃过路兵也算吃子")

        // 贴王 ×1.15：白 e5-e6 落到黑王 e8 两格内
        val nearPos = pos("rnbqkbnr/pppp1ppp/8/4P3/8/8/PPPP1PPP/RNBQKBNR w KQkq - 0 2")
        assertEquals(1.15, coef(nearPos, "e5e6", Personality.AGGRESSIVE), "贴王应 ×1.15")

        // 开局偏好：执白第一步 e2e4 ×1.6
        assertEquals(1.6, coef(Position.START, "e2e4", Personality.AGGRESSIVE, compMoves = 0))
        assertEquals(1.0, coef(Position.START, "d2d4", Personality.AGGRESSIVE, compMoves = 0))
        // 1.e4 e5 后 f2f4 ×1.4、f1c4 ×1.3
        val afterE4E5 = pos("rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 0 2")
        assertEquals(1.4, coef(afterE4E5, "f2f4", Personality.AGGRESSIVE, 0, listOf("e2e4", "e7e5")))
        assertEquals(1.3, coef(afterE4E5, "f1c4", Personality.AGGRESSIVE, 0, listOf("e2e4", "e7e5")))
        assertEquals(1.0, coef(afterE4E5, "g1f3", Personality.AGGRESSIVE, 0, listOf("e2e4", "e7e5")))
        // 超过前 4 步不再加权
        assertEquals(1.0, coef(Position.START, "e2e4", Personality.AGGRESSIVE, compMoves = 4))
    }

    // ---------- 稳健型系数 ----------

    @Test
    fun `solid coefficients`() {
        // 易位 ×1.4
        val castlePos = pos("r3k2r/pppppppp/8/8/8/8/PPPPPPPP/R3K2R w KQkq - 0 1")
        assertEquals(1.4, coef(castlePos, "e1g1", Personality.SOLID), "易位应 ×1.4")
        assertEquals(1.4, coef(castlePos, "e1c1", Personality.SOLID))

        // 受攻击的子退回安全格 ×1.5？不：×1.15。白马 d4 被 e5 兵攻
        val retreatPos = pos("rnbqkbnr/pppp1ppp/8/4p3/3N4/8/PPPPPPPP/RNBQKBNR w KQkq - 0 2")
        assertEquals(1.15, coef(retreatPos, "d4f3", Personality.SOLID), "受攻子退回应 ×1.15")
        assertEquals(1.0, coef(retreatPos, "g1f3", Personality.SOLID), "别的子动不加权")

        // 主动将军 ×0.9
        val checkPos = pos("rnbqkbnr/pppp1ppp/8/4p3/4P3/3P4/PPP2PPP/RNBQK1NR b KQkq - 0 2")
        assertEquals(0.9, coef(checkPos, "f8b4", Personality.SOLID), "将军应 ×0.9")

        // 挺已易位侧王前兵 ×0.75：白王 g1，挺 f/h 列兵
        val wingPos = pos("6k1/8/8/8/8/8/5PPP/6K1 w - - 0 1")
        assertEquals(0.75, coef(wingPos, "f2f3", Personality.SOLID), "王翼兵应 ×0.75")
        assertEquals(0.75, coef(wingPos, "h2h4", Personality.SOLID))
        assertEquals(1.0, coef(wingPos, "g1f1", Personality.SOLID))

        // 开局：执白第一步 d2d4 ×1.6
        assertEquals(1.6, coef(Position.START, "d2d4", Personality.SOLID, compMoves = 0))
        assertEquals(1.0, coef(Position.START, "e2e4", Personality.SOLID, compMoves = 0))
        // 伦敦体系 c1f4 ×1.3（前 4 步内）
        val london = pos("rnbqkbnr/ppp1pppp/8/3p4/3P4/8/PPP1PPPP/RNBQKBNR w KQkq - 0 2")
        assertEquals(1.3, coef(london, "c1f4", Personality.SOLID, 1, listOf("d2d4", "d7d5")))
        // 执黑应 1.e4 走 c7c6 ×1.4
        val caro = pos("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1")
        assertEquals(1.4, coef(caro, "c7c6", Personality.SOLID, 0, listOf("e2e4")))
        assertEquals(1.0, coef(caro, "e7e5", Personality.SOLID, 0, listOf("e2e4")))
    }

    // ---------- 防重复 ----------

    @Test
    fun `anti repetition halves probability by 0_75`() {
        val p = Position.START
        val openings = mapOf(p.positionKey() to listOf("e2e4"))
        assertEquals(0.75, coef(p, "e2e4", Personality.BALANCED, 5, emptyList(), openings))
        assertEquals(1.0, coef(p, "d2d4", Personality.BALANCED, 5, emptyList(), openings))
        // 不同局面键不受影响
        val other = mapOf("rnbqkbnr/pppppppp/8/8/8/8/8/RNBQKBNR w KQkq -" to listOf("e2e4"))
        assertEquals(1.0, coef(p, "e2e4", Personality.BALANCED, 5, emptyList(), other))
    }

    // ---------- 抽样 ----------

    @Test
    fun `same seed reproduces same choice`() {
        val p = Position.START
        val res = resultFor(p, prob = 1f)
        val picks = (1..20).map {
            OpponentBrain(Random(42)).choose(res, p, Personality.BALANCED, 0, emptyList(), emptyMap(), 1200).uci
        }
        val picks2 = (1..20).map {
            OpponentBrain(Random(42)).choose(res, p, Personality.BALANCED, 0, emptyList(), emptyMap(), 1200).uci
        }
        assertEquals(picks, picks2)
    }

    @Test
    fun `different seeds produce variety on flat distribution`() {
        val p = Position.START
        val res = resultFor(p, prob = 1f)  // 20 个着法等概率
        val seen = mutableSetOf<String>()
        for (seed in 0 until 200) {
            seen += OpponentBrain(Random(seed)).choose(
                res, p, Personality.BALANCED, 0, emptyList(), emptyMap(), 1200,
            ).uci
        }
        assertTrue(seen.size >= 3, "200 次抽样只出 ${seen.size} 种着法")
    }

    @Test
    fun `sample respects weighted distribution`() {
        // 构造头部着法概率极高的分布，抽样应几乎总选它
        val p = Position.START
        val res = MaiaResult(
            p.legalMoves().mapIndexed { i, m -> MaiaMove(m.uci(), if (i == 0) 0.97f else 0.0f) },
            0.5f, 0.3f, 0.2f,
        )
        val top = res.moves[0].uci
        for (seed in 0 until 20) {
            assertEquals(top, OpponentBrain(Random(seed)).choose(
                res, p, Personality.BALANCED, 0, emptyList(), emptyMap(), 1200,
            ).uci)
        }
    }

    // ---------- 思考时间 ----------

    @Test
    fun `think time ranges`() {
        val brain = OpponentBrain(Random(7))
        val p = Position.START
        val many = resultFor(p, prob = 0.05f)   // 平坦分布：top=0.05 < 0.85，走熵分支
        val obvious = MaiaResult(
            p.legalMoves().mapIndexed { i, m -> MaiaMove(m.uci(), if (i == 0) 0.9f else 0.0f) },
            0.5f, 0.3f, 0.2f,
        )
        repeat(300) {
            assertTrue(brain.thinkSeconds(null, 1, 0, 1200) in 0.3..0.6, "单着法")
            assertTrue(brain.thinkSeconds(many, 20, 1, 1200) in 0.5..1.2, "前三步")
            assertTrue(brain.thinkSeconds(obvious, 20, 5, 1200) in 0.5..1.5, "明显一步")
            val t = brain.thinkSeconds(many, 20, 5, 1200)
            assertTrue(t in 0.4..6.0, "常规 $t 越界")
        }
        // 等级分系数影响范围：高分手更慢
        val lo = (1..200).map { OpponentBrain(Random(it)).thinkSeconds(many, 20, 5, 800) }.average()
        val hi = (1..200).map { OpponentBrain(Random(it)).thinkSeconds(many, 20, 5, 2200) }.average()
        assertTrue(hi > lo, "高分应更慢: 800=$lo 2200=$hi")
    }

    // ---------- 提和 ----------

    @Test
    fun `draw offer rules`() {
        val brain = OpponentBrain(Random(0))
        // E < 0.40 接受
        assertTrue(brain.shouldAcceptDraw(0.30, 20, null))
        assertFalse(brain.shouldAcceptDraw(0.45, 20, null))
        // ≥80 半回合且 E < 0.55 接受
        assertTrue(brain.shouldAcceptDraw(0.50, 80, null))
        assertTrue(brain.shouldAcceptDraw(0.50, 100, null))
        assertFalse(brain.shouldAcceptDraw(0.50, 79, null))
        assertFalse(brain.shouldAcceptDraw(0.60, 100, null))
        // 10 个半回合内第二次提和直接拒绝
        assertFalse(brain.shouldAcceptDraw(0.10, 30, sinceLastOffer = 5))
        assertTrue(brain.shouldAcceptDraw(0.10, 30, sinceLastOffer = 10))
    }
}
