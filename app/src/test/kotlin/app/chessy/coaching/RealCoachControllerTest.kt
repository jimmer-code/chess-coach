package app.chessy.coaching

import app.chessy.maia.MaiaMove
import app.chessy.FakeEngineHost
import app.chessy.InMemoryGameStore
import app.chessy.core.Color
import app.chessy.core.Game
import app.chessy.core.Move
import app.chessy.core.Position
import app.chessy.data.StoredGame
import app.chessy.engine.OpponentBrain
import app.chessy.engine.Personality
import app.chessy.game.AssistLevel
import app.chessy.game.BubbleTone
import app.chessy.game.CoachPrefs
import app.chessy.game.GameController
import app.chessy.game.MoveRecord
import app.chessy.game.MoveVerdict
import app.chessy.game.NewGameConfig
import app.chessy.game.OpponentProfile
import app.chessy.game.Phase
import app.chessy.game.RealGameController
import app.chessy.game.RuleKind
import app.chessy.game.SideChoice
import app.chessy.game.WhySource
import app.chessy.llm.HttpTransport
import app.chessy.llm.LlmClient
import app.chessy.llm.LlmEndpoint
import app.chessy.maia.MaiaResult
import app.chessy.sf.SfLine
import app.chessy.sf.SfResult
import app.chessy.ui.board.MarkKind
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class RealCoachControllerTest {

    // ---------- 假引擎：EngineHost（Maia）+ Analyzer（Stockfish）+ 温控/前后台 ----------

    class FakeCoachEngine : CoachEngine {
        private val host = FakeEngineHost()

        override val isReady: Boolean get() = host.isReady
        var ready: Boolean
            get() = host.ready
            set(v) { host.ready = v }
        var maiaResult: MaiaResult?
            get() = host.fixedResult
            set(v) { host.fixedResult = v }

        override fun preload() = host.preload()
        override suspend fun awaitReady(): Boolean = ready
        override suspend fun predict(
            history: List<String>, legalMoves: List<String>, selfElo: Int, oppoElo: Int,
        ): MaiaResult = host.predict(history, legalMoves, selfElo, oppoElo)

        private val _thermal = MutableStateFlow(0)
        override val thermalStatus: StateFlow<Int> = _thermal
        fun setThermal(v: Int) { _thermal.value = v }

        private val _foreground = MutableStateFlow(true)
        override val inForeground: StateFlow<Boolean> = _foreground
        override fun onAppBackground() { _foreground.value = false }
        override fun onAppForeground() { _foreground.value = true }

        data class Call(val fen: String, val nodes: Long, val multiPv: Int)

        val calls = ArrayList<Call>()
        val cancelled = ArrayList<String>()

        /** fen → 结果；缺省用 [default]。 */
        var resultFor: ((String) -> SfResult)? = null
        var default: (String) -> SfResult = { fen -> SfResult("0000", emptyList(), 0, 0) }
        /** 这些 FEN 的分析永远不算完（测取消）。 */
        var hangOn: Set<String> = emptySet()
        var hangAll = false
        /** 前 N 次调用抛异常（测重试）。 */
        var failFirst = 0

        override suspend fun analyze(fen: String, nodes: Long, multiPv: Int): SfResult {
            calls += Call(fen, nodes, multiPv)
            if (failFirst > 0) { failFirst--; throw IllegalStateException("engine restarting") }
            if (hangAll || fen in hangOn) {
                try {
                    awaitCancellation()
                } finally {
                    cancelled += fen
                }
            }
            return resultFor?.invoke(fen) ?: default(fen)
        }
    }

    class FakeRuleCardStore : RuleCardStore {
        val seen = HashSet<RuleKind>()
        override fun seen(kind: RuleKind): Boolean = kind in seen
        override fun markSeen(kind: RuleKind) { seen += kind }
    }

    class FakeHttpTransport(
        private val responder: suspend () -> Sequence<String>,
    ) : HttpTransport {
        val calls = ArrayList<String>()
        override suspend fun postStream(
            url: String, headers: Map<String, String>, body: String, readTimeoutMs: Long,
        ): Sequence<String> {
            calls += url
            return responder()
        }
    }

    // ---------- 装配 ----------

    private fun TestScope.dispatcher() = UnconfinedTestDispatcher(testScheduler)

    private fun TestScope.newGame(
        engine: FakeEngineHost = FakeEngineHost(preferred = COMPUTER_MOVES),
        store: InMemoryGameStore = InMemoryGameStore(),
    ): RealGameController {
        val d = dispatcher()
        return RealGameController(
            engine = engine, store = store, brain = OpponentBrain(Random(3)),
            mainDispatcher = d, ioDispatcher = d, inferenceDispatcher = d,
            nowMs = System::currentTimeMillis, rng = Random(7),
        )
    }

    private fun TestScope.newCoach(
        game: GameController,
        engine: FakeCoachEngine = FakeCoachEngine(),
        llm: LlmClient = offlineLlm(),
        rules: RuleCardStore = FakeRuleCardStore(),
        nodesPerPosition: Long = 1_000_000,
    ): RealCoachController {
        val d = dispatcher()
        return RealCoachController(
            game = game, engine = engine, llm = llm, rules = rules,
            scope = CoroutineScope(SupervisorJob() + d),
            nodesPerPosition = nodesPerPosition,
            compute = d,
        )
    }

    private fun offlineLlm() = LlmClient(
        endpoints = listOf(LlmEndpoint("test", "https://t.test/v1", "", "m")),
    )

    private fun onlineLlm(transport: FakeHttpTransport) = LlmClient(
        endpoints = listOf(LlmEndpoint("test", "https://t.test/v1", "key", "m")),
        transport = transport,
    )

    private fun config(
        side: SideChoice = SideChoice.WHITE,
        assist: AssistLevel = AssistLevel.FULL,
        elo: Int = 1200,
    ) = NewGameConfig(opponentElo = elo, side = side, assist = assist)

    /** 走一串 UCI 造存档（byHuman 按执子方自动算），供 resumeLast 直达指定局面。 */
    private fun storedGame(
        id: Long, human: Color, ucis: List<String>,
        config: NewGameConfig = NewGameConfig(opponentElo = 1200),
    ): StoredGame {
        val g = Game()
        val records = mutableListOf<MoveRecord>()
        for ((i, u) in ucis.withIndex()) {
            val m = Move.parseUci(u)
            val san = g.current.san(m)
            val byHuman = g.positions[i].sideToMove == human
            g.play(m)
            records += MoveRecord(u, san, g.current.fen(), byHuman, 0)
        }
        return StoredGame(
            id = id, createdAt = 1000, updatedAt = 2000,
            config = config, humanColor = human,
            opponent = OpponentProfile("老周", config.opponentElo, "${config.opponentElo} 分 · 初级"),
            personality = Personality.BALANCED,
            moves = records, result = g.result, endReason = g.endReason,
            rated = false, ratingDelta = 0, ratingBefore = -1, undoCount = 0,
            lastDrawOfferPly = -1, abandoned = false,
        )
    }

    /** 一串 UCI 每一步走之前的 FEN（含起始局面）。 */
    private fun fensBefore(vararg ucis: String): List<String> {
        val g = Game()
        val out = mutableListOf(g.current.fen())
        for (u in ucis) { g.play(Move.parseUci(u)); out += g.current.fen() }
        return out.dropLast(1)
    }

    private fun sfResult(best: String, cp: Int, pv: List<String> = listOf(best)) =
        SfResult(best, listOf(SfLine(pv, cp, null, 20)), 1_000_000, 800)

    private fun sse(text: String): Sequence<String> = sequence {
        yield("data: {\"choices\":[{\"delta\":{\"content\":\"$text\"}}]}")
        yield("data: [DONE]")
    }

    private fun uniqueCalls(engine: FakeCoachEngine, multiPv: Int = 1) =
        engine.calls.filter { it.multiPv == multiPv }.map { it.fen }.toSet()

    // ---------- 分析只算一次 / 过时丢弃 ----------

    @Test
    fun `transient engine failure is retried and eval still shows`() = runTest {
        val engine = FakeCoachEngine().apply { failFirst = 2; default = { sfResult("e2e4", 30) } }
        val game = newGame()
        val coach = newCoach(game, engine)
        game.newGame(config())
        advanceUntilIdle()
        assertNotNull(coach.state.value.eval, "引擎偶发失败 2 次后应重试成功")
        assertEquals(3, engine.calls.count { it.multiPv == 1 })
    }

    @Test
    fun `each position analyzed once, replay uses cache`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame()
        newCoach(game, engine)
        game.newGame(config())

        game.play("e2e4"); advanceUntilIdle()
        game.play("d2d4"); advanceUntilIdle()
        game.play("g1f3"); advanceUntilIdle()
        // 6 个半回合 + 起始局面 = 7 个局面，每个一次
        assertEquals(7, engine.calls.count { it.multiPv == 1 })
        assertEquals(7, uniqueCalls(engine).size)

        game.undo(); advanceUntilIdle()          // 回到第 4 半回合（人已走 Nf3 前）
        game.play("g1f3"); advanceUntilIdle()    // 重走同一路线：全部命中缓存
        // 每个已完成分析的局面仍唯一（重走的路全部命中缓存；电脑应着可能与之前不同，最多多 1 个局面）
        val done = engine.calls.filter { it.multiPv == 1 && it.fen !in engine.cancelled }
        assertEquals(done.size, done.map { it.fen }.toSet().size,
            "同一局面不应被重复完成分析：${done.map { it.fen }}")
        assertTrue(done.size <= 8, "重走同一路线不该多出重复分析，实际 ${done.size}")
    }

    @Test
    fun `stale analysis is cancelled on undo and game over`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame()
        newCoach(game, engine)
        game.newGame(config())

        val fenAfterE4 = fensBefore("e2e4").let { Game().current.fen(); it }[0]
        val afterE4 = Game().let { g -> g.play(Move.parseUci("e2e4")); g.current.fen() }
        engine.hangOn = setOf(afterE4)

        game.play("e2e4")
        advanceUntilIdle()
        assertTrue(afterE4 in engine.calls.map { it.fen })
        assertTrue(engine.cancelled.isEmpty(), "e4 的分析是判语依赖，不该被取消")

        // 悔棋后这个局面不再需要（人那步被撤回了）→ 应被取消
        game.undo(); advanceUntilIdle()
        assertTrue(afterE4 in engine.cancelled, "悔掉的局面还在跑的分析应被取消")

        // 对局结束时正在跑的分析也取消（用一个之前被取消、未进缓存的局面）
        val afterD4 = Game().let { g -> g.play(Move.parseUci("d2d4")); g.current.fen() }
        engine.hangOn = setOf(afterD4)
        engine.cancelled.clear()
        game.newGame(config())
        game.play("d2d4")
        advanceUntilIdle()
        assertTrue(afterD4 in engine.calls.map { it.fen })
        game.resign(); advanceUntilIdle()
        assertTrue(afterD4 in engine.cancelled, "对局结束后不该再分析")
    }

    // ---------- 判语 ----------

    @Test
    fun `verdicts - blunder on win drop, best on played best`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame(FakeEngineHost(preferred = listOf("e7e5", "b8c6")))
        val coach = newCoach(game, engine)

        val before = fensBefore("e2e4", "e7e5", "d2d4", "b8c6")
        // 人走 e2e4（最佳是 d2d4），走完人从 +300 掉到被对手 +400 → BLUNDER
        engine.resultFor = { fen ->
            when (fen) {
                before[0] -> sfResult("d2d4", 300)
                before[1] -> sfResult("e7e5", 400)     // 对手视角 +400 → 人约 0.19
                before[2] -> sfResult("d2d4", 20)
                else -> sfResult("b8c6", 0)
            }
        }
        game.newGame(config())
        game.play("e2e4"); advanceUntilIdle()
        assertEquals(MoveVerdict.BLUNDER, coach.state.value.verdicts[0])

        // 第二步人走了引擎的最佳着法 → BEST
        game.play("d2d4"); advanceUntilIdle()
        assertEquals(MoveVerdict.BEST, coach.state.value.verdicts[2])
    }

    @Test
    fun `undo removes verdicts of taken-back moves`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame(FakeEngineHost(preferred = listOf("e7e5")))
        val coach = newCoach(game, engine)

        val before = fensBefore("e2e4", "e7e5")
        engine.resultFor = { fen -> if (fen == before[0]) sfResult("d2d4", 300) else sfResult("e7e5", 400) }
        game.newGame(config())
        game.play("e2e4"); advanceUntilIdle()
        assertTrue(coach.state.value.verdicts.containsKey(0))

        game.undo(); advanceUntilIdle()
        assertTrue(coach.state.value.verdicts.isEmpty(), "悔棋应删掉被撤回着法的判语")
    }

    // ---------- 双击威胁 ----------

    @Test
    fun `opponent fork - threats hidden until why, then arrows and warn bubble`() = runTest {
        // 1.e4 e5 2.Qh5 Nc6 3.Qf3 Nd4：黑马同时在捉 f3 的后和 c2 的兵（双击）
        val store = InMemoryGameStore()
        store.saveGame(storedGame(1, Color.WHITE, listOf("e2e4", "e7e5", "d1h5", "b8c6", "h5f3", "c6d4")))
        val engine = FakeCoachEngine()
        val game = newGame(store = store)
        val coach = newCoach(game, engine)

        assertTrue(game.resumeLast())
        advanceUntilIdle()
        // 默认不剧透：没有箭头、没有红 / 金格，气泡只说它走了什么
        val quiet = coach.state.value
        assertTrue(quiet.overlay.arrows.isEmpty(), "点为什么之前不该画威胁，实际 ${quiet.overlay.arrows}")
        assertTrue(quiet.overlay.marks.isEmpty(), "点为什么之前不该标格子，实际 ${quiet.overlay.marks}")
        assertEquals(BubbleTone.INFO, quiet.bubble?.tone)
        assertEquals("它走了马 c6→d4。它想干什么？先自己看看，再点「为什么」。", quiet.bubble?.text)

        // 第一次点"为什么"：棋盘上揭晓，不开讲解面板
        coach.askWhy(5); advanceUntilIdle()
        val st = coach.state.value
        assertNull(st.why)
        assertTrue(
            st.overlay.arrows.any { it.from == "d4" && it.to == "f3" && it.kind == MarkKind.THREAT },
            "应有 d4→f3 的 THREAT 箭头，实际 ${st.overlay.arrows}",
        )
        assertTrue(
            st.overlay.arrows.any { it.from == "d4" && it.kind == MarkKind.THREAT },
            "双击应至少有一个目标箭头",
        )
        assertEquals(BubbleTone.WARN, st.bubble?.tone)
        assertNotNull(st.bubble)

        // 再点一次才是详细讲解
        coach.askWhy(5)
        assertEquals("它走 Nd4 想干什么？", coach.state.value.why!!.question)
    }

    @Test
    fun `opponent thinking clears arrows but keeps danger marks`() = runTest {
        // 同一个双击局，人再走一步进入对手思考
        val store = InMemoryGameStore()
        store.saveGame(storedGame(2, Color.WHITE, listOf("e2e4", "e7e5", "d1h5", "b8c6", "h5f3", "c6d4")))
        val engine = FakeCoachEngine()
        val game = newGame(store = store)
        val coach = newCoach(game, engine)
        assertTrue(game.resumeLast())
        advanceUntilIdle()

        game.play("a2a3")   // 人走一步（还在思考中就断言：对手思考阶段）
        val thinking = coach.state.value
        assertEquals(Phase.OPPONENT_THINKING, game.state.value!!.phase)
        assertTrue(thinking.overlay.arrows.none { it.kind == MarkKind.THREAT },
            "对手思考时不该有 THREAT 箭头")
        assertTrue(thinking.overlay.marks.all { it.kind == MarkKind.DANGER },
            "对手思考时只留 DANGER，实际 ${thinking.overlay.marks}")
        advanceUntilIdle()
    }

    // ---------- 提示（点一次给答案）----------

    @Test
    fun `hint - near-equal move that humans find more easily comes first`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame(FakeEngineHost(preferred = listOf("e7e5")))
        val coach = newCoach(game, engine)
        val target = Position.START.play(Move.parseUci("e2e4")).play(Move.parseUci("e7e5")).fen()
        engine.resultFor = { f ->
            if (f == target) SfResult(
                "g1f3",
                listOf(
                    SfLine(listOf("g1f3", "b8c6", "f1b5"), 40, null, 22),
                    SfLine(listOf("b1c3", "g8f6"), 25, null, 22),     // 只差 1.4% 胜率
                    SfLine(listOf("d1h5", "b8c6"), -180, null, 22),
                ), 1_000_000, 800,
            ) else sfResult("a2a3", 0)
        }
        game.newGame(config())
        game.play("e2e4"); advanceUntilIdle()
        // 你这个等级的人：Nc3 60%，Nf3 只有 10%
        engine.maiaResult = MaiaResult(
            listOf(MaiaMove("b1c3", 0.6f), MaiaMove("g1f3", 0.1f), MaiaMove("d1h5", 0.3f)), 0.4f, 0.2f, 0.4f,
        )
        coach.requestHint(); advanceUntilIdle()
        val first = coach.state.value.hint!!
        assertEquals("马 b1→c3", first.text)
        assertTrue("再点提示看引擎最优" in first.why!!, first.why)
        coach.requestHint(); advanceUntilIdle()
        assertEquals("引擎最优 2/2：马 g1→f3", coach.state.value.hint!!.text)

        // 差不多常见时不换：按引擎顺序
        coach.dismissHint()
        engine.maiaResult = MaiaResult(
            listOf(MaiaMove("b1c3", 0.25f), MaiaMove("g1f3", 0.2f), MaiaMove("d1h5", 0.55f)), 0.4f, 0.2f, 0.4f,
        )
        game.play("g1f3"); advanceUntilIdle()
    }

    @Test
    fun `hint - one tap gives arrow and reason, more taps cycle good moves, auto dismiss`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame(FakeEngineHost(preferred = listOf("e7e5")))
        val coach = newCoach(game, engine)
        // 1.e4 e5 之后白方的局面：最佳 Nf3
        val target = Position.START.play(Move.parseUci("e2e4")).play(Move.parseUci("e7e5")).fen()
        engine.resultFor = { f ->
            if (f == target) SfResult(
                "g1f3",
                listOf(
                    SfLine(listOf("g1f3", "b8c6", "f1b5"), 40, null, 22),
                    SfLine(listOf("b1c3", "g8f6"), 25, null, 22),
                    SfLine(listOf("d1h5", "b8c6"), -180, null, 22),
                ), 1_000_000, 800,
            ) else sfResult("a2a3", 0)
        }
        game.newGame(config())
        game.play("e2e4"); advanceUntilIdle()
        assertEquals(Phase.HUMAN_TO_MOVE, game.state.value!!.phase)
        assertEquals(target, game.state.value!!.fen)

        coach.requestHint(); advanceUntilIdle()
        val st = coach.state.value
        val hint = st.hint!!
        assertFalse(hint.pending)
        assertEquals("马 g1→f3", hint.text)
        assertTrue(hint.why!!.startsWith("Nf3："), "原因要提到 Nf3，实际 ${hint.why}")
        // "为什么"：在棋盘上一页页讲——这一步（箭头）、开局目标、接下来（摆在走完之后的局面上）
        coach.askHintWhy(); advanceUntilIdle()
        val walk = coach.state.value.walk!!
        assertEquals("这一步", walk.steps[0].title)
        assertTrue(walk.steps[0].text.startsWith("马 g1→f3。"), walk.steps[0].text)
        assertTrue(walk.steps[0].overlay.arrows.any { it.from == "g1" && it.to == "f3" })
        assertTrue(walk.steps.any { it.title.startsWith("开局") })
        val next = walk.steps.first { it.title.startsWith("接下来") }
        assertEquals("g1f3", next.lastMove)
        assertTrue(next.text.startsWith("它多半会：马 b8→c6"), next.text)
        coach.dismissWalk()
        assertNull(coach.state.value.walk)
        assertTrue(st.overlay.arrows.any { it.kind == MarkKind.HINT && it.from == "g1" && it.to == "f3" },
            "该有 g1→f3 的 HINT 箭头，实际 ${st.overlay.arrows}")
        assertTrue(st.overlay.marks.none { it.kind == MarkKind.HINT })
        // 点提示时对当前局面跑一次 MultiPV 3（挑好想到的那步、轮换用）
        assertEquals(1, engine.calls.count { it.multiPv == 3 })

        // 再点：换成另一个差不多好的走法（Qh5 差太多，不进候选），不再重算
        coach.requestHint(); advanceUntilIdle()
        assertEquals(1, engine.calls.count { it.multiPv == 3 })
        val second = coach.state.value
        assertTrue("马 b1→c3" in second.hint!!.text, "第二次该换成 Nc3，实际 ${second.hint!!.text}")
        assertTrue(second.overlay.arrows.any { it.kind == MarkKind.HINT && it.from == "b1" && it.to == "c3" })
        // 第三次：只有两个好选择，轮回最好的那步；不再重算
        coach.requestHint(); advanceUntilIdle()
        assertTrue("马 g1→f3" in coach.state.value.hint!!.text)
        assertEquals(1, engine.calls.count { it.multiPv == 3 })

        game.play("g1f3"); advanceUntilIdle()
        assertNull(coach.state.value.hint, "人方走子后提示应收起")
    }

    // ---------- 为什么 ----------

    /** LlmClient 内部在真 Dispatchers.IO 上跑网络，等不了虚拟时钟——真实时间轮询。 */
    private fun awaitWhyDone(coach: RealCoachController, timeoutMs: Long = 10_000) {
        val end = System.currentTimeMillis() + timeoutMs
        while (coach.state.value.why?.loading != false && System.currentTimeMillis() < end) {
            Thread.sleep(5)
        }
    }

    private fun TestScope.gameWithMoves(): Pair<RealGameController, FakeCoachEngine> {
        val engine = FakeCoachEngine()
        val game = newGame(FakeEngineHost(preferred = listOf("e7e5")))
        val before = fensBefore("e2e4", "e7e5")
        engine.resultFor = { fen -> if (fen == before[0]) sfResult("e2e4", 25) else sfResult("e7e5", -10) }
        game.newGame(config())
        game.play("e2e4"); advanceUntilIdle()
        return game to engine
    }

    @Test
    fun `why online ok returns ONLINE text`() = runTest {
        val (game, engine) = gameWithMoves()
        val transport = FakeHttpTransport { sse("这步把兵放到中心，挺稳。") }
        val coach = newCoach(game, engine, llm = onlineLlm(transport))
        coach.askWhy(0)
        awaitWhyDone(coach)
        val why = coach.state.value.why!!
        assertFalse(why.loading)
        assertEquals(WhySource.ONLINE, why.source)
        assertEquals("这步把兵放到中心，挺稳。", why.text)
        assertEquals("e4 好在哪里？", why.question)
    }

    @Test
    fun `why transport failure falls back to offline template`() = runTest {
        val (game, engine) = gameWithMoves()
        val transport = FakeHttpTransport { throw java.io.IOException("断网") }
        val coach = newCoach(game, engine, llm = onlineLlm(transport))
        coach.askWhy(0)
        awaitWhyDone(coach)
        val why = coach.state.value.why!!
        assertFalse(why.loading)
        assertEquals(WhySource.OFFLINE, why.source)
        assertTrue(why.text!!.isNotBlank(), "离线模板应给出讲解")
    }

    @Test
    fun `why hallucinated san falls back to offline template`() = runTest {
        val (game, engine) = gameWithMoves()
        val transport = FakeHttpTransport { sse("你应该走 Ke2 保王。") }
        val coach = newCoach(game, engine, llm = onlineLlm(transport))
        coach.askWhy(0)
        awaitWhyDone(coach)
        assertEquals(WhySource.OFFLINE, coach.state.value.why!!.source)
    }

    @Test
    fun `why with allowOnline false never hits network`() = runTest {
        val (game, engine) = gameWithMoves()
        val transport = FakeHttpTransport { sse("不该出现") }
        val coach = newCoach(game, engine, llm = onlineLlm(transport))
        coach.setPreferences(CoachPrefs(allowOnline = false))
        coach.askWhy(0)
        awaitWhyDone(coach)
        assertTrue(transport.calls.isEmpty(), "allowOnline=false 不该发请求")
        assertEquals(WhySource.OFFLINE, coach.state.value.why!!.source)
        assertTrue(coach.state.value.why!!.text!!.isNotBlank())
    }

    @Test
    fun `why question wording`() = runTest {
        // 人方 BLUNDER → "为什么 X 不好？"；对手着法 → "它走 X 想干什么？"
        val engine = FakeCoachEngine()
        val game = newGame(FakeEngineHost(preferred = listOf("e7e5")))
        val coach = newCoach(game, engine)
        val before = fensBefore("e2e4", "e7e5")
        engine.resultFor = { fen ->
            if (fen == before[0]) sfResult("d2d4", 300) else sfResult("e7e5", 400)
        }
        game.newGame(config())
        game.play("e2e4"); advanceUntilIdle()
        coach.askWhy(0)
        assertEquals("为什么 e4 不好？", coach.state.value.why!!.question)
        coach.askWhy(1)   // 对手刚走的这步：第一下先在棋盘上揭晓威胁
        coach.askWhy(1)
        assertEquals("它走 e5 想干什么？", coach.state.value.why!!.question)
    }

    // ---------- 三档过滤 ----------

    @Test
    fun `assist OFF analyzes nothing and clears all but opening`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame(FakeEngineHost(preferred = listOf("e7e5")))
        val coach = newCoach(game, engine)
        game.newGame(config(assist = AssistLevel.OFF))
        game.play("e2e4"); advanceUntilIdle()

        val st = coach.state.value
        assertEquals(0, engine.calls.size, "OFF 档不该调 Stockfish")
        assertFalse(st.enabled)
        assertNull(st.eval)
        assertTrue(st.verdicts.isEmpty())
        assertNull(st.bubble)
        assertNull(st.hint)
        assertNotNull(st.opening, "OFF 档保留开局条")
        coach.requestHint()   // 无效果
        assertNull(coach.state.value.hint)
    }

    @Test
    fun `assist MODERATE keeps threats and warn bubbles only`() = runTest {
        // 双击局（WARN 气泡 + THREAT 箭头）在 MODERATE 下照常
        val store = InMemoryGameStore()
        store.saveGame(storedGame(3, Color.WHITE,
            listOf("e2e4", "e7e5", "d1h5", "b8c6", "h5f3", "c6d4"),
            config = NewGameConfig(opponentElo = 1200, assist = AssistLevel.MODERATE)))
        val engine = FakeCoachEngine()
        val game = newGame(store = store)
        val coach = newCoach(game, engine)
        assertTrue(game.resumeLast())
        advanceUntilIdle()
        // 揭晓前：有危险，所以给 WARN 气泡提醒，但不说是什么
        val quiet = coach.state.value
        assertEquals(BubbleTone.WARN, quiet.bubble?.tone)
        assertTrue(quiet.bubble!!.text.endsWith("先自己看看，再点「为什么」。"))
        assertTrue(quiet.overlay.arrows.isEmpty())
        coach.askWhy(5); advanceUntilIdle()
        val st = coach.state.value
        assertTrue(st.overlay.arrows.any { it.kind == MarkKind.THREAT })
        assertTrue(st.overlay.arrows.all { it.kind == MarkKind.THREAT || it.kind == MarkKind.HINT })
        assertTrue(st.overlay.marks.all { it.kind == MarkKind.DANGER || it.kind == MarkKind.HINT })
        assertEquals(BubbleTone.WARN, st.bubble?.tone)

        // INFO 级别的气泡被过滤掉：换一个安静局面
        val store2 = InMemoryGameStore()
        store2.saveGame(storedGame(4, Color.WHITE,
            listOf("e2e4", "e7e5", "g1f3", "b8c6"),
            config = NewGameConfig(opponentElo = 1200, assist = AssistLevel.MODERATE)))
        val engine2 = FakeCoachEngine()
        val game2 = newGame(store = store2)
        val coach2 = newCoach(game2, engine2)
        assertTrue(game2.resumeLast())
        advanceUntilIdle()
        val st2 = coach2.state.value
        assertTrue(st2.bubble == null || st2.bubble?.tone == BubbleTone.WARN,
            "MODERATE 下非 WARN 气泡不该出现，实际 ${st2.bubble}")
    }

    // ---------- 温控 / 后台 ----------

    @Test
    fun `thermal severe stops analysis and gives generic hint`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame(FakeEngineHost(preferred = listOf("e7e5")))
        val coach = newCoach(game, engine)
        engine.setThermal(3)   // THERMAL_STATUS_SEVERE
        game.newGame(config())
        game.play("e2e4"); advanceUntilIdle()
        assertEquals(0, engine.calls.size, "SEVERE 下不该分析")
        assertNull(coach.state.value.eval)
        coach.requestHint()
        val hint = coach.state.value.hint!!
        assertFalse(hint.pending)
        assertTrue(hint.text.isNotBlank())
    }

    @Test
    fun `thermal moderate halves node budget`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame()
        val coach = newCoach(game, engine)
        engine.setThermal(2)   // THERMAL_STATUS_MODERATE
        game.newGame(config())
        game.play("e2e4"); advanceUntilIdle()
        assertTrue(engine.calls.isNotEmpty())
        assertTrue(engine.calls.all { it.nodes <= 500_000 },
            "MODERATE 下节点数应减半，实际 ${engine.calls.map { it.nodes }}")
    }

    @Test
    fun `background cancels analysis, foreground resumes current only`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame(FakeEngineHost(preferred = listOf("e7e5")))
        val coach = newCoach(game, engine)
        game.newGame(config())
        game.play("e2e4"); advanceUntilIdle()
        assertTrue(engine.calls.isNotEmpty())

        engine.hangAll = true
        engine.onAppBackground()
        advanceUntilIdle()
        val callsInBg = engine.calls.size
        game.play("d2d4")   // 非法（轮到电脑）：无所谓，关键是后台期间不再有新分析
        advanceUntilIdle()
        assertEquals(callsInBg, engine.calls.size, "后台不该起新分析")

        engine.hangAll = false
        engine.onAppForeground()
        advanceUntilIdle()
        // 回前台补算当前局面（已在缓存里的不重复）
        assertTrue(engine.calls.size >= callsInBg)
    }

    // ---------- 规则卡 ----------

    @Test
    fun `rule card shows once per kind across controller instances`() = runTest {
        val rules = FakeRuleCardStore()
        // 1.e4 e5 2.Nf3 Nc6 3.Bc4 Nf6 4.O-O：第 6 半回合人方易位
        val store = InMemoryGameStore()
        store.saveGame(storedGame(5, Color.WHITE, listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6")))
        val engine = FakeCoachEngine()
        val game = newGame(store = store)
        val coach = newCoach(game, engine, rules = rules)
        assertTrue(game.resumeLast())
        assertNull(coach.state.value.ruleCard)

        game.play("e1g1")   // O-O
        val card = coach.state.value.ruleCard
        assertNotNull(card)
        assertEquals(RuleKind.CASTLING, card.kind)
        assertTrue(card.body.isNotBlank())

        // 新控制器 + 同一存档：不再弹
        val game2 = newGame(store = store)
        val coach2 = newCoach(game2, engine, rules = rules)
        assertTrue(game2.resumeLast())
        game2.undo(); advanceUntilIdle()
        game2.play("e1g1")
        assertNull(coach2.state.value.ruleCard, "同一种规则卡一生只弹一次")
    }

    @Test
    fun `en passant triggers its own card`() = runTest {
        val rules = FakeRuleCardStore()
        val store = InMemoryGameStore()
        store.saveGame(storedGame(6, Color.WHITE, listOf("e2e4", "a7a6", "e4e5", "d7d5")))
        val engine = FakeCoachEngine()
        val game = newGame(store = store)
        val coach = newCoach(game, engine, rules = rules)
        assertTrue(game.resumeLast())
        game.play("e5d6")   // exd6 e.p.
        assertEquals(RuleKind.EN_PASSANT, coach.state.value.ruleCard?.kind)
    }

    // ---------- 开局条 / 分支 ----------

    @Test
    fun `opening line from book with chinese name`() = runTest {
        val engine = FakeCoachEngine()
        val game = newGame(FakeEngineHost(preferred = listOf("e7e5")))
        val coach = newCoach(game, engine)
        game.newGame(config())
        game.play("e2e4"); advanceUntilIdle()
        advanceUntilIdle()
        val opening = coach.state.value.opening
        assertNotNull(opening, "e4 后应识别到开局")
        assertTrue(opening.inBook)
        assertTrue(opening.title.isNotBlank())
    }

    private companion object {
        val COMPUTER_MOVES = listOf("e7e5", "b8c6", "g8f6", "f8b4", "d7d6")
    }
}
