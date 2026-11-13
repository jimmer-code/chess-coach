package app.chessy.practice

import app.chessy.data.OpeningDrillStore
import app.chessy.data.OpeningDrillProgress
import app.chessy.openings.OpeningTree
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpeningDrillControllerTest {
    private val routeId = "r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq -"

    @Test
    fun completesRouteAndPersistsFirstReview() = runTest {
        val store = TestOpeningStore()
        val tree = OpeningTree.load()
        val controller = RealOpeningDrillController(
            tree = tree, store = store,
            maia = AverageOpeningDrillMaia(), judger = NoopOpeningDrillJudger(),
            mainDispatcher = Dispatchers.Unconfined, ioDispatcher = Dispatchers.Unconfined, replyMs = 0,
        )
        controller.start(routeId, learn = false)
        assertTrue(controller.state.value.status == OpeningDrillStatus.YOUR_TURN || controller.state.value.status == OpeningDrillStatus.FINISHED)
        controller.play("e2e4")
        controller.play("g1f3")
        controller.play("f1c4")
        assertTrue(controller.state.value.status == OpeningDrillStatus.YOUR_TURN || controller.state.value.status == OpeningDrillStatus.FINISHED)
        // 延伸阶段走一条库内着法直到控制器自然结束或再走一手
        repeat(4) {
            if (controller.state.value.status != OpeningDrillStatus.YOUR_TURN) return@repeat
            val key = controller.state.value.fen.split(' ').take(4).joinToString(" ")
            val move = tree.subtree(routeId).children[key]?.keys?.firstOrNull() ?: return@repeat
            controller.play(move)
        }
        assertTrue(store.values.isNotEmpty())
        assertEquals(1, store.values.values.single().stage)
        assertEquals(3L * 86_400_000L, store.values.values.single().dueAt - store.values.values.single().lastAt)
    }

    private fun controller(store: TestOpeningStore = TestOpeningStore(), judger: OpeningDrillJudger = NoopOpeningDrillJudger()) =
        RealOpeningDrillController(
            tree = OpeningTree.load(), store = store,
            maia = AverageOpeningDrillMaia(), judger = judger,
            mainDispatcher = Dispatchers.Unconfined, ioDispatcher = Dispatchers.Unconfined, replyMs = 0,
        )

    /** 照着该走的走（学习遍的箭头 / 提示），直到练完。 */
    private fun followArrows(c: RealOpeningDrillController) {
        repeat(20) {
            if (c.state.value.status != OpeningDrillStatus.YOUR_TURN) return@repeat
            if (!c.state.value.learn) c.hint()
            val arrow = c.state.value.overlay.arrows.single()
            c.play(arrow.from + arrow.to)
        }
    }

    /** 不按提示，直接走库里的着法（路线那步，延伸段子树里的第一步）。 */
    private fun followBook(c: RealOpeningDrillController) {
        val tree = OpeningTree.load()
        val line = tree.line(routeId)!!
        repeat(20) {
            val s = c.state.value
            if (s.status != OpeningDrillStatus.YOUR_TURN) return@repeat
            val key = s.fen.split(' ').take(4).joinToString(" ")
            val move = if (s.moves.size < line.moves.size) line.moves[s.moves.size]
            else tree.subtree(routeId).children[key]!!.keys.first()
            c.play(move)
        }
    }

    @Test
    fun newRouteStartsInLearnModeWithArrowAndDoesNotSchedule() = runTest {
        val store = TestOpeningStore()
        val c = controller(store)
        c.start(routeId)
        val s = c.state.value
        assertTrue(s.learn)
        assertEquals(OpeningDrillStatus.YOUR_TURN, s.status)
        assertEquals(1, s.overlay.arrows.size, "学习遍要画出该走的那步")
        assertEquals(3, s.routeTotal)
        // 走别的弹回，不计错
        c.play("d2d4")
        assertEquals(OpeningDrillStatus.YOUR_TURN, c.state.value.status)
        assertEquals(0, c.state.value.wrongSoFar)
        assertEquals(emptyList(), c.state.value.moves)
        c.play("e2e4")
        assertEquals(listOf("e4", "e5"), c.state.value.moves)
        assertEquals(1, c.state.value.routeDone)
        followArrows(c)
        assertEquals(OpeningDrillStatus.FINISHED, c.state.value.status)
        assertTrue(c.state.value.result!!.learn)
        assertTrue(store.values.isEmpty(), "学习遍不排复习")
    }

    @Test
    fun wrongMoveBouncesBackWithArrowAndCountsOncePerPosition() = runTest {
        val store = TestOpeningStore()
        val c = controller(store)
        c.start(routeId, learn = false)
        c.play("e2e4")
        c.play("a2a3")
        var s = c.state.value
        assertEquals(OpeningDrillStatus.YOUR_TURN, s.status, "走错不停下来，直接可以再走")
        assertEquals(listOf("e4", "e5"), s.moves, "错的那步不留在棋盘上")
        assertEquals("g1f3", s.overlay.arrows.single().let { it.from + it.to })
        assertEquals(1, s.wrongSoFar)
        c.play("h2h3")
        c.hint()
        assertEquals(1, c.state.value.wrongSoFar, "同一局面只记一次")
        c.play("g1f3")
        s = c.state.value
        assertEquals(listOf("e4", "e5", "Nf3", "Nc6"), s.moves)
        assertTrue(s.overlay.arrows.isEmpty())
        followBook(c)
        assertEquals(OpeningDrillStatus.FINISHED, c.state.value.status)
        assertEquals(1, c.state.value.result!!.wrongMoves)
        assertEquals(0, store.values.values.single().stage, "错了回到 1 天档")
        assertTrue(c.state.value.next != null, "练完给下一条")
        assertTrue(c.state.value.next!!.id != routeId)
    }

    @Test
    fun judgeAddsExplanationWithoutBlocking() = runTest {
        val judger = object : OpeningDrillJudger {
            override suspend fun judge(positionKey: String, answer: String, played: String) =
                OpeningJudgeResult(answerWin = 0.55, playedWin = 0.53)
        }
        val c = controller(judger = judger)
        c.start(routeId, learn = false)
        c.play("d2d4")
        val s = c.state.value
        assertEquals(OpeningDrillStatus.YOUR_TURN, s.status)
        assertTrue(s.bubble!!.text.contains("也能下"), s.bubble!!.text)
        assertTrue(s.bubble!!.text.contains("e4"), s.bubble!!.text)
    }

    @Test
    fun opponentPlaysSameLineEveryTime() = runTest {
        val a = controller(); a.start(routeId, learn = false); followArrows(a)
        val b = controller(); b.start(routeId, learn = true); followArrows(b)
        assertEquals(a.state.value.moves, b.state.value.moves)
    }

    private class TestOpeningStore : OpeningDrillStore {
        val values = LinkedHashMap<String, OpeningDrillProgress>()
        override suspend fun allOpeningDrills() = values.values.toList()
        override suspend fun saveOpeningDrill(progress: OpeningDrillProgress) { values[progress.routeId] = progress }
    }
}
