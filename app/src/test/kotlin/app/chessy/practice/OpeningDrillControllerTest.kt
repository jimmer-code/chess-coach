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
        controller.start(routeId)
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

    private class TestOpeningStore : OpeningDrillStore {
        val values = LinkedHashMap<String, OpeningDrillProgress>()
        override suspend fun allOpeningDrills() = values.values.toList()
        override suspend fun saveOpeningDrill(progress: OpeningDrillProgress) { values[progress.routeId] = progress }
    }
}
