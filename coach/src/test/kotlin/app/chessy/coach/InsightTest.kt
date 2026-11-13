package app.chessy.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InsightTest {

    private val sanLike = Regex("""\b[KQRBN][a-h]?[1-8]?x?[a-h][1-8]|\b[a-h]x[a-h][1-8]|O-O""")

    private fun assertNoSan(walk: HintWalk) {
        for (s in walk.steps) assertFalse(sanLike.containsMatchIn(s.text), "不该有着法记号：${s.title} ${s.text}")
    }

    @Test
    fun moveWordsAreSpokenNotNotation() {
        val fen = "r1bqkbnr/pppp1ppp/2n5/4p3/3PP3/5N2/PPP2PPP/RNBQKB1R b KQkq d3 0 3"
        assertEquals("兵 e5→d4，吃兵", Insights.moveWords(fen, "e5d4"))
        assertEquals("王车易位（王去 g1，车去 f1）",
            Insights.moveWords("r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4", "e1g1"))
        assertEquals("马 g8→f6", Insights.moveWords("rnbqkbnr/pppp1ppp/8/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R b KQkq - 1 2", "g8f6"))
    }

    @Test
    fun plainifyRemovesNotation() {
        assertEquals("d6 保护 e5 兵，象到 c4 盯住 f7，王车易位", plainify("2...d6 保护 e5 兵，3.Bc4 盯住 f7，O-O"))
        assertEquals("推到 e4.", plainify("推到 e4."))   // 格子后面的句点不能当成回合号吃掉
    }

    @Test
    fun openingWalkShowsMoveGoalsAndLineOnTheBoard() {
        // 1.e4 e5 2.Nf3 Nc6 3.Bc4 Bc5，白走
        val fen = "r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4"
        val walk = Insights.walkthrough(fen, listOf("c2c3", "g8f6", "d2d4", "e5d4", "c3d4"), 0.55,
            openingName = "意大利开局", openingIdeas = listOf("3.Bc4 瞄 f7，准备 c3 和 d4 抢中心"))
        assertEquals(GamePhase.OPENING, walk.phase)
        val first = walk.steps[0]
        assertEquals("这一步", first.title)
        assertTrue(first.text.startsWith("兵 c2→c3。"), first.text)
        assertTrue("为下一步（兵 d2→d4）做准备" in first.text, first.text)
        assertEquals(listOf(WalkArrow("c2", "c3", true)), first.arrows)
        val goals = walk.steps.filter { "目标" in it.title }
        assertTrue(goals.size >= 2, walk.steps.joinToString { it.title })
        assertTrue(goals[0].title.startsWith("开局目标 1/"), goals[0].title)
        assertTrue(goals[0].text.startsWith("现在是意大利开局，这个开局的思路"), goals[0].text)
        assertTrue("象到 c4" in goals[0].text, goals[0].text)
        val develop = goals.first { "出子" in it.text }
        assertEquals(setOf("b1", "c1"), develop.marks.map { it.square }.toSet())
        // 接下来：它的应着摆在走完 c3 之后的局面上
        val next = walk.steps.first { it.title == "接下来 第 1 步" }
        assertTrue(next.text.startsWith("它多半会：马 g8→f6"), next.text)
        assertEquals("c2c3", next.lastMove)
        assertFalse(next.arrows.single().mine)
        assertEquals("几步之后", walk.steps.last().title)
        assertNoSan(walk)
    }

    @Test
    fun captureMarksTheCapturedPiece() {
        // 菲利多尔防御兑换变例：3...exd4 之后白 Nxd4
        val fen = "rnbqkbnr/ppp2ppp/3p4/8/3pP3/5N2/PPP2PPP/RNBQKB1R w KQkq - 0 4"
        val walk = Insights.walkthrough(fen, listOf("f3d4", "g8f6", "b1c3"), 0.6, openingName = "菲利多尔防御",
            openingIdeas = listOf("2...d6 保护 e5 兵，代价是象的活动被自己的兵挡住"))
        val first = walk.steps[0]
        assertEquals("马 f3→d4，吃掉没有保护的兵。", first.text)
        val idea = walk.steps.first { "思路" in it.text }
        assertEquals(setOf("d6", "e5"), idea.marks.map { it.square }.toSet())
        assertEquals(listOf(WalkMark("d4", WalkMarkKind.BAD)), first.marks)
        assertNoSan(walk)
    }

    @Test
    fun rookEndgameTalksAboutKingAndPassedPawn() {
        val fen = "1r4k1/6pp/8/8/P7/8/6PP/R5K1 w - - 0 40"
        val walk = Insights.walkthrough(fen, listOf("a4a5", "b8a8", "g1f2"), 0.80)
        assertEquals(GamePhase.ENDGAME, walk.phase)
        assertTrue(walk.steps[0].text.contains("通路兵"), walk.steps[0].text)
        val goals = walk.steps.filter { "目标" in it.title }
        assertTrue(goals.any { "王" in it.text && it.marks.any { m -> m.square == "g1" } })
        assertTrue(goals.any { "a4" in it.text && it.marks.any { m -> m.square == "a8" } })
    }

    @Test
    fun bigAdvantageSaysKeepItSimple() {
        val walk = Insights.walkthrough("1r4k1/6pp/8/8/P7/8/6PP/R5K1 w - - 0 40", listOf("a4a5"), 0.95)
        assertTrue(walk.steps[1].text.contains("大优"), walk.steps[1].text)
    }
}
