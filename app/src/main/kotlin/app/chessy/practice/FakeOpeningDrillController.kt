package app.chessy.practice

import app.chessy.data.OpeningDrillProgress
import app.chessy.data.OpeningDrillStore
import app.chessy.openings.OpeningTree
import kotlinx.coroutines.Dispatchers

class InMemoryOpeningDrillStore : OpeningDrillStore {
    private val values = LinkedHashMap<String, OpeningDrillProgress>()
    override suspend fun allOpeningDrills(): List<OpeningDrillProgress> = values.values.toList()
    override suspend fun saveOpeningDrill(progress: OpeningDrillProgress) { values[progress.routeId] = progress }
}

/** 界面预览和测试用假控制器，使用真实开局树但不加载 Maia 或 Stockfish。 */
class FakeOpeningDrillController(
    tree: OpeningTree = OpeningTree.load(),
    store: OpeningDrillStore = InMemoryOpeningDrillStore(),
) : OpeningDrillController by RealOpeningDrillController(
    tree = tree,
    store = store,
    maia = AverageOpeningDrillMaia(),
    judger = NoopOpeningDrillJudger(),
    mainDispatcher = Dispatchers.Unconfined,
    ioDispatcher = Dispatchers.Unconfined,
    replyMs = 0,
)
