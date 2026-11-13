package app.chessy.practice

import app.chessy.core.Position
import app.chessy.data.DailySet
import app.chessy.data.PracticeStore
import app.chessy.data.PuzzleAttempt
import app.chessy.data.PuzzleStats
import app.chessy.data.ReviewItem
import app.chessy.puzzles.MoveJudgement
import app.chessy.puzzles.Puzzle
import app.chessy.puzzles.PuzzlePhase
import app.chessy.puzzles.ReviewSchedule
import app.chessy.sf.SfLine
import app.chessy.sf.SfResult
import app.chessy.ui.board.MarkKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/**
 * RealPracticeController 的流程测试：假题库（内存）、假判题（固定结论）、假存档（内存）。
 * 棋例先用 :core-chess 走一遍保证合法。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RealPracticeControllerTest {

    private val NOW = 1_800_000_000_000L
    private val DAY = "2026-11-14"

    // 一步杀（底线杀）：对方 Rd7→c7，白 Rd1→d8#（solver = 白）
    private val p1 = Puzzle(
        "p1", "6k1/3r1ppp/8/8/8/8/5PPP/3R2K1 b - - 0 1",
        listOf("d7c7", "d1d8"), 800, PuzzlePhase.MIDDLEGAME,
        setOf("mate", "mateIn1", "middlegame", "short"),
    )

    // 四步题（双击）：对方 Qe6→e8?，白 Nf6+ 双击，Kg8→g7，白 Nxe8 吃回（solver = 白）
    private val p4 = Puzzle(
        "p4", "6k1/8/4q3/8/4N3/8/8/6K1 b - - 0 1",
        listOf("e6e8", "e4f6", "g8g7", "f6e8"), 900, PuzzlePhase.MIDDLEGAME,
        setOf("fork", "middlegame", "advantage", "long"),
    )

    // 黑方解题题：对方 Ra1→h1 吃车，黑 Kh8→g8（solver = 黑）
    private val pb = Puzzle(
        "pb", "7k/8/8/8/8/8/8/K5Rr w - - 0 1",
        listOf("g1h1", "h8g8"), 700, PuzzlePhase.ENDGAME,
        setOf("endgame", "short"),
    )

    // 开局题（Italian_Game，phase = 0）
    private val po = Puzzle(
        "po", "r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq - 3 3",
        listOf("g8f6", "d2d3"), 850, PuzzlePhase.OPENING,
        setOf("opening", "italianGame"), listOf("Italian_Game", "Italian_Game:Two_Knights"),
    )

    // ---------- 假实现 ----------

    private class FakeBank(val puzzles: List<Puzzle>) : PuzzleBank {
        override suspend fun count(filter: PickFilter) = puzzles.count { match(filter, it) }
        override suspend fun topOpeningFamilies(limit: Int) =
            puzzles.filter { it.phase == PuzzlePhase.OPENING }
                .groupBy { it.openingTags.firstOrNull() ?: "" }
                .map { (f, l) -> f to l.size }.sortedByDescending { it.second }.take(limit)
        override suspend fun pick(filter: PickFilter, ratingLo: Int, ratingHi: Int, excludeIds: Set<String>) =
            puzzles.firstOrNull { match(filter, it) && it.rating in ratingLo..ratingHi && it.id !in excludeIds }
        override suspend fun byId(id: String) = puzzles.firstOrNull { it.id == id }
        override suspend fun candidateIds(phase: PuzzlePhase, ratingLo: Int, ratingHi: Int) =
            puzzles.filter { it.phase == phase && it.rating in ratingLo..ratingHi }.map { it.id }.sorted()
        private fun match(filter: PickFilter, p: Puzzle): Boolean =
            if (filter.family != null) p.openingTags.firstOrNull() == filter.family && p.phase == PuzzlePhase.OPENING
            else p.phase == filter.phase && (filter.themes.isEmpty() || p.themes.any { it in filter.themes })
    }

    private class FakeStore(var gameRating: Int = 800) : PracticeStore {
        var skill: PuzzleStats? = null
        val attemptsList = mutableListOf<PuzzleAttempt>()
        val reviewList = mutableListOf<ReviewItem>()
        var daily: DailySet? = null
        override suspend fun skill(): PuzzleStats {
            if (skill == null) skill = PuzzleStats(gameRating, 0)
            return skill!!
        }
        override suspend fun saveSkill(s: PuzzleStats) { skill = s }
        override suspend fun attempts() = attemptsList.toList()
        override suspend fun recordAttempt(a: PuzzleAttempt) {
            if (attemptsList.none { it.puzzleId == a.puzzleId }) attemptsList += a
        }
        override suspend fun reviews() = reviewList.toList()
        override suspend fun upsertReview(item: ReviewItem) {
            reviewList.removeAll { it.puzzle.id == item.puzzle.id }
            reviewList += item
        }
        override suspend fun deleteReview(puzzleId: String) {
            reviewList.removeAll { it.puzzle.id == puzzleId }
        }
        override suspend fun dailySet(date: String) = daily?.takeIf { it.date == date }
        override suspend fun saveDailySet(set: DailySet) { daily = set }
    }

    private class FakeJudger : PuzzleJudger {
        var answerJ = MoveJudgement(0.95, "e7e5")
        var playedJ = MoveJudgement(0.40, "e7e5")
        /** true 时返回 null（模拟温控 SEVERE / 引擎失败）。 */
        var unavailable = false
        var calls = 0
        var analyzeResult: SfResult? = SfResult(
            "e2e4", listOf(SfLine(listOf("e2e4", "e7e5"), 150, null, 12)), 500_000, 300,
        )
        override suspend fun judge(fenBefore: String, answerUci: String, playedUci: String) =
            if (unavailable) null else (answerJ to playedJ).also { calls++ }
        override suspend fun analyze(fen: String) = analyzeResult
    }

    // ---------- 工具 ----------

    private fun TestScope.controller(
        bank: FakeBank, store: FakeStore, judger: FakeJudger,
        day: String = DAY, now: () -> Long = { NOW },
    ): RealPracticeController = RealPracticeController(
        bank = bank, store = store, judger = judger,
        mainDispatcher = StandardTestDispatcher(testScheduler),
        ioDispatcher = StandardTestDispatcher(testScheduler),
        nowMs = now, day = { day },
    )

    /** 当前局面下 [exclude] 之外的第一个合法着法（测试走错用）。 */
    private fun nonAnswerMove(fen: String, answer: String): String =
        Position.fromFen(fen).legalMoves().map { it.uci() }.first { it != answer }

    private fun startFen(p: Puzzle): String =
        Position.fromFen(p.fen).play(app.chessy.core.Move.parseUci(p.moves[0])).fen()

    // ---------- 测试 ----------

    @Test
    fun `correct move plays opponent reply and finishes rated`() = runTest {
        val store = FakeStore(1000)
        val c = controller(FakeBank(listOf(p4)), store, FakeJudger())
        c.start(PracticeMode.Category("mid-fork"))
        advanceUntilIdle()
        assertEquals(PuzzleStatus.YOUR_TURN, c.state.value.status)
        assertEquals("p4", c.state.value.puzzleId)
        assertTrue(c.state.value.prompt.startsWith("白先"))
        assertTrue(c.state.value.flipped.not())

        c.play("e4f6")
        advanceUntilIdle()
        assertEquals(PuzzleStatus.YOUR_TURN, c.state.value.status)
        assertEquals("g8g7", c.state.value.lastMove)   // 对方应着已走

        c.play("f6e8")
        advanceUntilIdle()
        val st = c.state.value
        assertEquals(PuzzleStatus.FINISHED, st.status)
        val r = st.result!!
        assertTrue(r.solved)
        assertTrue(r.rated)
        assertEquals(1000, r.ratingBefore)
        assertTrue(r.ratingAfter > 1000)
        assertEquals(900, r.puzzleRating)
        assertTrue(r.themes.contains("双击 fork"), "主题应是 zh + ' ' + en 格式：${r.themes}")
        assertNull(r.reviewNote)
        // 存档：分数更新、ratedCount +1、做题记录写下
        assertEquals(1, store.skill()!!.ratedCount)
        val a = store.attempts().single()
        assertTrue(a.solved && a.rated && a.day == DAY && "fork" in a.themes)
    }

    @Test
    fun `wrong move shows threat then retry solves but not counted`() = runTest {
        val store = FakeStore(1000)
        val judger = FakeJudger()
        val c = controller(FakeBank(listOf(p1)), store, judger)
        c.start(PracticeMode.Category("mid-mate"))
        advanceUntilIdle()
        val fen = c.state.value.fen
        val bad = nonAnswerMove(fen, "d1d8")
        // 走错后局面上对方的一个合法着法当惩罚着法
        val wrongFen = Position.fromFen(fen).play(app.chessy.core.Move.parseUci(bad)).fen()
        judger.playedJ = MoveJudgement(0.4, Position.fromFen(wrongFen).legalMoves().first().uci())

        c.play(bad)
        advanceUntilIdle()
        var st = c.state.value
        assertEquals(PuzzleStatus.WRONG, st.status)
        assertEquals(1, judger.calls)
        assertTrue(st.overlay.arrows.any { it.kind == MarkKind.THREAT }, "要画惩罚箭头")
        assertTrue(st.bubble!!.text.startsWith("不对"))
        assertTrue("对方会：" in st.bubble!!.text, st.bubble!!.text)

        c.retry()
        assertEquals(PuzzleStatus.YOUR_TURN, c.state.value.status)
        c.play("d1d8")
        advanceUntilIdle()
        st = c.state.value
        assertEquals(PuzzleStatus.FINISHED, st.status)
        val r = st.result!!
        assertTrue(!r.solved, "走错过就不算做对")
        assertTrue(r.rated)
        assertTrue(r.ratingAfter < 1000, "做错应降分")
        // 进错题本：stage 0，明天到期
        val item = store.reviews().single()
        assertEquals("p1", item.puzzle.id)
        assertEquals(0, item.stage)
        assertEquals(NOW + 86_400_000L, item.dueAt)
        assertEquals("已加入错题本，明天再练", r.reviewNote)
    }

    @Test
    fun `also good alternative asks to try again`() = runTest {
        val judger = FakeJudger()
        judger.playedJ = MoveJudgement(0.94, "a2a3")   // 和答案胜率差 ≤3%
        val c = controller(FakeBank(listOf(p4)), FakeStore(), judger)
        c.start(PracticeMode.Category("mid-fork"))
        advanceUntilIdle()
        val fen = c.state.value.fen
        c.play(nonAnswerMove(fen, "e4f6"))
        advanceUntilIdle()
        val st = c.state.value
        assertEquals(PuzzleStatus.YOUR_TURN, st.status, "同样好的中间步不算错，留在 YOUR_TURN")
        assertTrue(st.bubble!!.text.startsWith("这步也不错"))
        assertEquals(fen, st.fen, "局面退回出题点")
        // 之后还能走答案解完
        c.play("e4f6"); advanceUntilIdle()
        c.play("f6e8"); advanceUntilIdle()
        assertEquals(PuzzleStatus.FINISHED, c.state.value.status)
    }

    @Test
    fun `alternative solved counts as solved`() = runTest {
        val judger = FakeJudger()
        judger.playedJ = MoveJudgement(0.94, "a2a3")
        val c = controller(FakeBank(listOf(p1)), FakeStore(), judger)
        c.start(PracticeMode.Category("mid-mate"))
        advanceUntilIdle()
        val fen = c.state.value.fen
        c.play(nonAnswerMove(fen, "d1d8"))
        advanceUntilIdle()
        val st = c.state.value
        assertEquals(PuzzleStatus.FINISHED, st.status)
        assertTrue(st.result!!.solved, "最后一步同样好算解出")
        assertTrue(st.bubble!!.text.startsWith("这样也行，答案是"), "气泡：${st.bubble!!.text}")
    }

    @Test
    fun `judge unavailable is neutral retry not a mistake`() = runTest {
        val judger = FakeJudger().apply { unavailable = true }
        val active = mutableListOf<Boolean>()
        val c = RealPracticeController(
            bank = FakeBank(listOf(p1)), store = FakeStore(), judger = judger,
            mainDispatcher = StandardTestDispatcher(testScheduler),
            ioDispatcher = StandardTestDispatcher(testScheduler),
            nowMs = { NOW }, day = { DAY }, onActive = { active += it },
        )
        c.start(PracticeMode.Category("mid-mate"))
        advanceUntilIdle()
        val fen = c.state.value.fen
        c.play(nonAnswerMove(fen, "d1d8"))
        advanceUntilIdle()
        var st = c.state.value
        assertEquals(PuzzleStatus.YOUR_TURN, st.status, "算不出来不能判错")
        assertEquals(fen, st.fen, "退回出题局面")
        assertTrue(st.overlay.arrows.isEmpty())
        assertEquals("这步不是答案，再想想", st.bubble!!.text)
        c.play("d1d8")
        advanceUntilIdle()
        st = c.state.value
        assertEquals(PuzzleStatus.FINISHED, st.status)
        assertTrue(st.result!!.solved, "引擎没算出来的那步不算错")
        c.leave()
        assertEquals(listOf(true, false), active, "进出做题页通知暂停教练")
    }

    @Test
    fun `hint escalates piece then arrow`() = runTest {
        val c = controller(FakeBank(listOf(p1)), FakeStore(), FakeJudger())
        c.start(PracticeMode.Category("mid-mate"))
        advanceUntilIdle()
        c.hint()
        var st = c.state.value
        assertEquals("d1", st.overlay.marks.single().square)
        assertTrue(st.overlay.marks.single().pulse)
        assertEquals(MarkKind.HINT, st.overlay.marks.single().kind)
        c.hint()
        st = c.state.value
        val a = st.overlay.arrows.single()
        assertEquals("d1", a.from); assertEquals("d8", a.to)
        // 用过提示但走法正确：不算一次裸做，但也不判错、不扣分、不进错题本
        c.play("d1d8"); advanceUntilIdle()
        val result = c.state.value.result!!
        assertTrue(result.solved)
        assertTrue(result.usedHint)
        assertTrue(!result.rated)
        assertEquals(800, result.ratingAfter)
        assertNull(result.reviewNote)
    }

    @Test
    fun `solution walks through remaining moves`() = runTest {
        val c = controller(FakeBank(listOf(p4)), FakeStore(), FakeJudger())
        c.start(PracticeMode.Category("mid-fork"))
        advanceUntilIdle()
        c.showSolution()
        advanceUntilIdle()
        val st = c.state.value
        assertEquals(PuzzleStatus.FINISHED, st.status)
        assertTrue(!st.result!!.solved)
        // 直接打开讲解：题目页 + 每步一页，主题写在最后一页
        val walk = st.walk!!
        assertEquals(p4.moves.size, walk.steps.size)
        assertEquals("题目", walk.steps.first().title)
        assertTrue(walk.steps[1].title.startsWith("第 1 步"))
        assertTrue("双击" in walk.steps.last().text, walk.steps.last().text)
        // 演示完停在终局（f6e8 走完后的局面）
        val expect = Position.fromFen(p4.fen)
        var pos = expect
        for (u in p4.moves) pos = pos.play(app.chessy.core.Move.parseUci(u))
        assertEquals(pos.fen(), st.fen)
    }

    @Test
    fun `review does not rate and advances stage`() = runTest {
        val store = FakeStore(1000)
        store.reviewList += ReviewItem(p1, stage = 0, dueAt = NOW - 1)
        val c = controller(FakeBank(emptyList()), store, FakeJudger())
        c.start(PracticeMode.Review)
        advanceUntilIdle()
        assertEquals("p1", c.state.value.puzzleId)
        assertEquals(SessionProgress(1, 1), c.state.value.progress)
        c.play("d1d8")
        advanceUntilIdle()
        val r = c.state.value.result!!
        assertTrue(!r.rated, "错题本复习不计分")
        assertEquals(1000, r.ratingAfter, "分数不变")
        val item = store.reviews().single()
        assertEquals(1, item.stage, "复习做对进下一档")
        assertEquals(NOW + 3L * 86_400_000, item.dueAt)
        assertEquals("错题本：3 天后再出", r.reviewNote)
    }

    @Test
    fun `review at last stage graduates`() = runTest {
        val store = FakeStore(1000)
        store.reviewList += ReviewItem(p1, stage = 3, dueAt = NOW - 1)
        val c = controller(FakeBank(emptyList()), store, FakeJudger())
        c.start(PracticeMode.Review)
        advanceUntilIdle()
        c.play("d1d8")
        advanceUntilIdle()
        assertTrue(store.reviews().isEmpty(), "第 4 档做对毕业")
        assertEquals("这道题从错题本毕业了", c.state.value.result!!.reviewNote)
    }

    @Test
    fun `review fail restarts at stage 0`() = runTest {
        val store = FakeStore(1000)
        store.reviewList += ReviewItem(p1, stage = 2, dueAt = NOW - 1)
        val c = controller(FakeBank(emptyList()), store, FakeJudger())
        c.start(PracticeMode.Review)
        advanceUntilIdle()
        val fen = c.state.value.fen
        c.play(nonAnswerMove(fen, "d1d8"))
        advanceUntilIdle()
        assertEquals(PuzzleStatus.WRONG, c.state.value.status)
        c.showSolution()
        advanceUntilIdle()
        val r = c.state.value.result!!
        assertTrue(!r.rated)
        val item = store.reviews().single()
        assertEquals(0, item.stage, "复习做错回第 0 档")
        assertEquals("错题本：明天再出", r.reviewNote)
    }

    @Test
    fun `daily set fixed per day and empty after done`() = runTest {
        val store = FakeStore(1000)
        store.daily = DailySet(DAY, listOf("p1", "p4"), 0)
        val c = controller(FakeBank(listOf(p1, p4)), store, FakeJudger())
        c.start(PracticeMode.Daily)
        advanceUntilIdle()
        assertEquals("p1", c.state.value.puzzleId)
        assertEquals(SessionProgress(1, 2), c.state.value.progress)
        c.play("d1d8"); advanceUntilIdle()
        assertEquals(PuzzleStatus.FINISHED, c.state.value.status)
        c.next(); advanceUntilIdle()
        assertEquals("p4", c.state.value.puzzleId)
        assertEquals(SessionProgress(2, 2), c.state.value.progress)
        c.play("e4f6"); advanceUntilIdle()
        c.play("f6e8"); advanceUntilIdle()
        c.next(); advanceUntilIdle()
        assertEquals(PuzzleStatus.EMPTY, c.state.value.status, "做完就是做完")
        assertEquals(2, store.daily!!.doneCount)
    }

    @Test
    fun `daily generation picks phase mix seeded by date`() = runTest {
        val store = FakeStore(800)
        // 各阶段各 10 道候选
        val puzzles = (0 until 10).flatMap { i ->
            listOf(
                po.copy(id = "o$i", rating = 800),
                p1.copy(id = "m$i", rating = 800),
                pb.copy(id = "e$i", rating = 800),
            )
        }
        val c = controller(FakeBank(puzzles), store, FakeJudger())
        c.start(PracticeMode.Daily)
        advanceUntilIdle()
        val set = store.daily!!
        assertEquals(10, set.ids.size)
        val byPhase = set.ids.groupBy { it.first() }
        assertEquals(2, byPhase['o']!!.size)
        assertEquals(5, byPhase['m']!!.size)
        assertEquals(3, byPhase['e']!!.size)
        // 同一天再进不重新生成
        val c2 = controller(FakeBank(puzzles), store, FakeJudger())
        c2.start(PracticeMode.Daily); advanceUntilIdle()
        assertEquals(set.ids, store.daily!!.ids)
    }

    @Test
    fun `leave mid puzzle records nothing`() = runTest {
        val store = FakeStore()
        val c = controller(FakeBank(listOf(p1)), store, FakeJudger())
        c.start(PracticeMode.Category("mid-mate"))
        advanceUntilIdle()
        c.leave()
        // 判题路上直接离开（不 advance）：什么都不写
        val c2 = controller(FakeBank(listOf(p1)), store, FakeJudger())
        c2.start(PracticeMode.Category("mid-mate"))
        advanceUntilIdle()
        val fen = c2.state.value.fen
        c2.play(nonAnswerMove(fen, "d1d8"))
        c2.leave()
        advanceUntilIdle()
        assertTrue(store.attempts().isEmpty())
        assertTrue(store.reviews().isEmpty())
        assertEquals(0, store.skill()!!.ratedCount, "离开不计分、ratedCount 不涨")
    }

    @Test
    fun `selection excludes attempted and widens window`() = runTest {
        val near = p1.copy(id = "near", rating = 900)
        val far = p1.copy(id = "far", rating = 1050)   // ±300 内
        val out = p1.copy(id = "out", rating = 2000)   // ±600 外
        val store = FakeStore(800)
        store.attemptsList += PuzzleAttempt("near", PuzzlePhase.MIDDLEGAME, p1.themes, null, true, true, 0, DAY)
        val c = controller(FakeBank(listOf(near, far, out)), store, FakeJudger())
        c.start(PracticeMode.Category("mid-mate"))
        advanceUntilIdle()
        assertEquals("far", c.state.value.puzzleId, "做过的题不出，窗口放宽到 ±300")
    }

    @Test
    fun `empty when nothing in widened window`() = runTest {
        val out = p1.copy(id = "out", rating = 2000)
        val c = controller(FakeBank(listOf(out)), FakeStore(800), FakeJudger())
        c.start(PracticeMode.Category("mid-mate"))
        advanceUntilIdle()
        assertEquals(PuzzleStatus.EMPTY, c.state.value.status)
    }

    @Test
    fun `opening mode requires phase zero family`() = runTest {
        // 同一大类的中局题不能被开局模式选到
        val midSameFamily = p4.copy(id = "mid1", openingTags = listOf("Italian_Game"))
        val c = controller(FakeBank(listOf(midSameFamily, po)), FakeStore(800), FakeJudger())
        c.start(PracticeMode.Opening("Italian_Game"))
        advanceUntilIdle()
        assertEquals("po", c.state.value.puzzleId)
    }

    @Test
    fun `black solver flips board`() = runTest {
        val c = controller(FakeBank(listOf(pb)), FakeStore(), FakeJudger())
        c.start(PracticeMode.Category("end-mix"))
        advanceUntilIdle()
        assertTrue(c.state.value.flipped)
        assertTrue(c.state.value.prompt.startsWith("黑先"))
    }

    @Test
    fun `illegal play emits event`() = runTest {
        val c = controller(FakeBank(listOf(p1)), FakeStore(), FakeJudger())
        val evts = mutableListOf<PracticeEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { c.events.collect { evts += it } }
        c.start(PracticeMode.Category("mid-mate"))
        advanceUntilIdle()
        c.play("a1a1")
        assertTrue(evts.any { it is PracticeEvent.Illegal })
    }

    @Test
    fun `skill initializes from game rating once`() = runTest {
        val store = FakeStore(1350)
        val c = controller(FakeBank(listOf(p1)), store, FakeJudger())
        c.refreshHome()
        advanceUntilIdle()
        assertEquals(1350, store.skill()!!.rating, "题目分初始取对局分")
        // 之后写题分不再被对局分覆盖
        store.skill = PuzzleStats(900, 5)
        c.refreshHome(); advanceUntilIdle()
        assertEquals(900, c.home.value.rating)
    }

    @Test
    fun `home sections show counts and stats`() = runTest {
        val families = (0 until 15).map { i ->
            po.copy(id = "f$i", openingTags = listOf("Fam_%02d".format(i)), rating = 800)
        }
        val c = controller(FakeBank(listOf(p1, p4, pb, po) + families), FakeStore(800), FakeJudger())
        c.refreshHome()
        advanceUntilIdle()
        val h = c.home.value
        assertTrue(!h.loading)
        assertEquals(3, h.sections.size)
        val opening = h.sections[0]
        assertEquals("开局", opening.title)
        assertEquals("混合", opening.entries.first().title)
        assertTrue(opening.entries.size <= 13, "开局节 = 混合 + 前 12 大类")
        assertEquals("mid-mate", (h.sections[1].entries[1].mode as PracticeMode.Category).key)
        assertEquals(1, h.sections[1].entries[1].total, "mid-mate 只数到 p1")
        assertEquals("mid-fork", (h.sections[1].entries[5].mode as PracticeMode.Category).key)
        assertEquals(1, h.sections[1].entries[5].total, "mid-fork 只数到 p4")
        val end = h.sections[2]
        assertTrue(end.entries.any { it.title == "兵残局" })
    }
}
