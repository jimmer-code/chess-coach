package app.chessy.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InsightTest {

    @Test
    fun openingTalksAboutDevelopmentAndCastling() {
        // 1.e4 e5 2.Nf3 Nc6 3.Bc4 Bc5，白走
        val fen = "r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4"
        val ins = Insights.hint(fen, listOf("c2c3", "g8f6", "d2d4"), 0.55, openingName = "意大利开局",
            openingIdeas = listOf("白方用象瞄 f7，准备 c3 和 d4 抢中心"))
        assertEquals(GamePhase.OPENING, ins.phase)
        assertEquals(3, ins.sections.size)
        assertTrue(ins.sections[0].body.startsWith("c3："), ins.sections[0].body)
        assertEquals("开局 · 意大利开局：你的目标", ins.sections[1].title)
        val goals = ins.sections[1].body
        assertTrue("思路" in goals && "b1 的马" in goals && "王车易位" in goals, goals)
        assertEquals("你 c3，它多半应 Nf6，你再 d4。", ins.sections[2].body)
    }

    @Test
    fun rookEndgameTalksAboutKingAndPassedPawn() {
        // 白：Kg1 Ra1 兵 a4 g2 h2；黑：Kg8 Rb8 兵 g7 h7
        val fen = "1r4k1/6pp/8/8/P7/8/6PP/R5K1 w - - 0 40"
        val ins = Insights.hint(fen, listOf("a4a5"), 0.80)
        assertEquals(GamePhase.ENDGAME, ins.phase)
        val goals = ins.sections[1].body
        assertTrue(ins.sections[1].title.startsWith("残局"))
        assertTrue("王" in goals && "a4" in goals && "后面" in goals, goals)
    }

    @Test
    fun bigAdvantageSaysKeepItSimple() {
        val fen = "1r4k1/6pp/8/8/P7/8/6PP/R5K1 w - - 0 40"
        val ins = Insights.hint(fen, listOf("a4a5"), 0.95)
        assertTrue(ins.sections[1].body.contains("大优"), ins.sections[1].body)
    }

    @Test
    fun middlegameWithOpenFileAndCentralKing() {
        // 白已易位，黑王在 e8 失去易位权且 e 列开
        val fen = "r1b1k2r/ppp2ppp/2n5/3q4/8/2N5/PPP2PPP/R1BQR1K1 w - - 0 12"
        val ins = Insights.hint(fen, listOf("c3d5"), 0.75)
        assertEquals(GamePhase.MIDDLEGAME, ins.phase)
        assertTrue(ins.sections[1].body.contains("王"), ins.sections[1].body)
    }
}
