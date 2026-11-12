package app.chessy.game

import app.chessy.FakeEngineHost
import app.chessy.InMemoryGameStore
import app.chessy.core.Color
import app.chessy.core.EndReason
import app.chessy.core.Game
import app.chessy.core.GameResult
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.data.StoredGame
import app.chessy.engine.OpponentBrain
import app.chessy.engine.OpponentNames
import app.chessy.engine.Personality
import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class RealGameControllerTest {

    private fun TestScope.newController(
        engine: FakeEngineHost,
        store: InMemoryGameStore,
        seed: Int = 0,
    ): RealGameController {
        var t = 0L
        val d = UnconfinedTestDispatcher(testScheduler)
        return RealGameController(
            engine = engine,
            store = store,
            brain = OpponentBrain(Random(seed)),
            mainDispatcher = d,
            ioDispatcher = d,
            inferenceDispatcher = d,
            nowMs = { t += 50; t },   // 步长小，保证"思考时间 - 已耗时"始终 > 0
            rng = Random(seed),
        )
    }

    private fun TestScope.watch(c: GameController, out: MutableList<GameEvent>) {
        // UnconfinedTestDispatcher：立即开始收集，否则 tryEmit 在订阅前发出会丢
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            c.events.collect { out += it }
        }
    }

    /** 用一串 UCI 造一个"进行中"的存档；byHuman 按执子方自动算。 */
    private fun storedGame(
        id: Long,
        human: Color,
        ucis: List<String>,
        config: NewGameConfig = NewGameConfig(opponentElo = 1200),
        personality: Personality = Personality.BALANCED,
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
            personality = personality,
            moves = records, result = g.result, endReason = g.endReason,
            rated = false, ratingDelta = 0, ratingBefore = -1, undoCount = 0,
            lastDrawOfferPly = -1, abandoned = false,
        )
    }

    private fun config(side: SideChoice = SideChoice.WHITE, elo: Int = 1200, adaptive: Boolean = false) =
        NewGameConfig(opponentElo = elo, adaptive = adaptive, side = side)

    // ---------- 开局 ----------

    @Test
    fun `new game as white starts at human turn`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        c.newGame(config(SideChoice.WHITE))
        val st = c.state.value!!
        assertEquals(Phase.HUMAN_TO_MOVE, st.phase)
        assertEquals(Color.WHITE, st.humanColor)
        assertEquals(20, st.legalMoves.values.sumOf { it.size })
        assertEquals("1200 分 · 初级", st.opponent.subtitle)
        assertFalse(st.canUndo)
        assertNull(st.lastMove)
    }

    @Test
    fun `new game as black lets computer move first`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        c.newGame(config(SideChoice.BLACK))
        assertEquals(Phase.OPPONENT_THINKING, c.state.value!!.phase)
        advanceUntilIdle()
        val st = c.state.value!!
        assertEquals(Phase.HUMAN_TO_MOVE, st.phase)
        assertEquals(1, st.moves.size)
        assertFalse(st.moves[0].byHuman)
    }

    @Test
    fun `adaptive subtitle hides elo band`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        c.newGame(config(adaptive = true))
        // 玩家 800 → 对手 900，副标题是"自适应"
        assertEquals("900 分 · 自适应", c.state.value!!.opponent.subtitle)
        assertEquals(900, c.state.value!!.opponent.elo)
    }

    // ---------- 走子与非法着法 ----------

    @Test
    fun `illegal move emits event and keeps state`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        c.newGame(config())
        val before = c.state.value
        c.play("e2e5")              // 不合法
        assertTrue(events.any { it is GameEvent.IllegalMove })
        assertEquals(before, c.state.value)
        c.play("e9e4")              // 解析失败
        assertEquals(2, events.count { it is GameEvent.IllegalMove })
        c.play("e2e4")              // 合法
        assertEquals("e2e4", c.state.value!!.lastMove)
        c.play("a7a6")              // 轮到电脑时人走 → 非法
        assertEquals(3, events.count { it is GameEvent.IllegalMove })
    }

    @Test
    fun `move played event carries flags`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        c.newGame(config())
        c.play("e2e4")
        val ev = events.filterIsInstance<GameEvent.MovePlayed>().single()
        assertEquals("e2e4", ev.uci); assertEquals("e4", ev.san)
        assertTrue(ev.byHuman)
        assertFalse(ev.capture); assertFalse(ev.castle); assertFalse(ev.promotion)
        assertFalse(ev.check); assertFalse(ev.mate)
    }

    // ---------- 悔棋 ----------

    @Test
    fun `undo during thinking takes back one ply`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        c.newGame(config())
        c.play("e2e4")
        assertEquals(Phase.OPPONENT_THINKING, c.state.value!!.phase)
        c.undo()
        val st = c.state.value!!
        assertEquals(Phase.HUMAN_TO_MOVE, st.phase)
        assertEquals(0, st.moves.size)
        assertFalse(st.canUndo)
        advanceUntilIdle()   // 电脑不该再动
        assertEquals(0, c.state.value!!.moves.size)
    }

    @Test
    fun `undo after computer replied takes back two plies`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        c.newGame(config())
        c.play("e2e4")
        advanceUntilIdle()
        assertEquals(2, c.state.value!!.moves.size)
        c.undo()
        val st = c.state.value!!
        assertEquals(0, st.moves.size)
        assertEquals(Phase.HUMAN_TO_MOVE, st.phase)
    }

    @Test
    fun `undo after game over reverts rating`() = runTest {
        // 傻瓜将：电脑执黑 2 步将死人（人走了 2 步，将杀照常计分）
        val engine = FakeEngineHost(preferred = listOf("e7e5", "d8h4"))
        val store = InMemoryGameStore()
        val c = newController(engine, store)
        c.newGame(config(SideChoice.WHITE))
        c.play("f2f3"); advanceUntilIdle()
        c.play("g2g4"); advanceUntilIdle()
        var st = c.state.value!!
        assertEquals(GameResult.BLACK_WINS, st.result)
        assertEquals(EndReason.CHECKMATE, st.endReason)
        advanceUntilIdle()
        assertEquals(PlayerRating(796, 1), c.playerRating())   // Δ=round(40×(0-0.0909))=-4

        c.undo()
        st = c.state.value!!
        assertEquals(Phase.HUMAN_TO_MOVE, st.phase)
        assertEquals(2, st.moves.size)      // 撤了 d8h4 和 g2g4 两步
        advanceUntilIdle()
        assertEquals(PlayerRating(800, 0), c.playerRating())   // 已计入的分退回
    }

    // ---------- 认输与计分 ----------

    @Test
    fun `resign under four moves is not rated`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        c.newGame(config())
        c.play("e2e4"); advanceUntilIdle()   // 人只走了 1 步
        c.resign()
        val st = c.state.value!!
        assertEquals(GameResult.BLACK_WINS, st.result)
        assertEquals(EndReason.RESIGNATION, st.endReason)
        advanceUntilIdle()
        assertEquals(PlayerRating(800, 0), c.playerRating())
    }

    @Test
    fun `resign with four moves is rated`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        c.newGame(config())
        for (uci in listOf("e2e4", "d2d4", "g1f3", "b1c3")) {
            c.play(uci); advanceUntilIdle()
        }
        c.resign()
        advanceUntilIdle()
        assertEquals(PlayerRating(796, 1), c.playerRating())
    }

    @Test
    fun `resign then resign again after undo recomputes`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        c.newGame(config())
        for (uci in listOf("e2e4", "d2d4", "g1f3", "b1c3")) {
            c.play(uci); advanceUntilIdle()
        }
        c.resign(); advanceUntilIdle()
        assertEquals(PlayerRating(796, 1), c.playerRating())
        c.undo(); advanceUntilIdle()
        assertEquals(PlayerRating(800, 0), c.playerRating())
        // 悔棋后人只剩 3 步，补满 4 步再认输 → 重新计分
        c.play("c1d2"); advanceUntilIdle()
        c.resign(); advanceUntilIdle()
        assertEquals(PlayerRating(796, 1), c.playerRating())
    }

    // ---------- 提和 ----------

    @Test
    fun `draw offer accepted when computer is losing`() = runTest {
        val engine = FakeEngineHost(wdl = Triple(0.1f, 0.3f, 0.6f))   // 电脑视角 E=0.25
        val c = newController(engine, InMemoryGameStore())
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        c.newGame(config())
        c.play("e2e4")
        c.offerDraw()
        val answers = events.filterIsInstance<GameEvent.DrawOfferAnswered>()
        assertEquals(listOf(GameEvent.DrawOfferAnswered(true)), answers)
        val st = c.state.value!!
        assertEquals(GameResult.DRAW, st.result)
        assertEquals(EndReason.DRAW_AGREED, st.endReason)
        assertTrue(events.any { it is GameEvent.GameEnded })
    }

    @Test
    fun `draw offer rejected when computer is winning`() = runTest {
        val engine = FakeEngineHost(wdl = Triple(0.8f, 0.1f, 0.1f))   // 电脑视角 E=0.85
        val c = newController(engine, InMemoryGameStore())
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        c.newGame(config())
        c.play("e2e4")
        c.offerDraw()
        assertEquals(listOf(GameEvent.DrawOfferAnswered(false)),
            events.filterIsInstance<GameEvent.DrawOfferAnswered>())
        assertEquals(GameResult.ONGOING, c.state.value!!.result)
    }

    @Test
    fun `second draw offer within ten plies is auto rejected`() = runTest {
        // 轮到人走，wdl 是人的视角：loss=0.85 → 电脑 E=0.9（优势，拒）
        val engine = FakeEngineHost(wdl = Triple(0.05f, 0.1f, 0.85f))
        val c = newController(engine, InMemoryGameStore())
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        c.newGame(config())
        c.play("e2e4"); advanceUntilIdle()
        c.offerDraw()                                    // 第一次：因 E 高被拒
        engine.wdl = Triple(0.9f, 0.1f, 0.0f)            // 局面突然变成电脑必败
        c.offerDraw()                                    // 但距上次 <10 半回合 → 直接拒绝
        assertEquals(2, events.filterIsInstance<GameEvent.DrawOfferAnswered>().count { !it.accepted })
        assertEquals(GameResult.ONGOING, c.state.value!!.result)
    }

    // ---------- 吃子 / 子力差 ----------

    @Test
    fun `captured lists and material diff`() = runTest {
        val engine = FakeEngineHost(preferred = listOf("e7e5", "e5d4"))
        val c = newController(engine, InMemoryGameStore())
        c.newGame(config())
        c.play("e2e4"); advanceUntilIdle()   // 1...e5
        c.play("d2d4"); advanceUntilIdle()   // 2...exd4 吃兵
        val st = c.state.value!!
        assertEquals(emptyList(), st.capturedByWhite)
        assertEquals(listOf(PieceType.PAWN), st.capturedByBlack)
        assertEquals(-1, st.materialDiff)
    }

    // ---------- MovePlayed 各字段（构造局面验证） ----------

    @Test
    fun `castle move flags`() = runTest {
        val store = InMemoryGameStore()
        store.saveGame(storedGame(1, Color.WHITE, listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6")))
        val c = newController(FakeEngineHost(), store)
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        assertTrue(c.resumeLast())
        c.play("e1g1")
        val ev = events.filterIsInstance<GameEvent.MovePlayed>().last()
        assertEquals("e1g1", ev.uci)
        assertTrue(ev.castle); assertFalse(ev.capture); assertFalse(ev.check)
        assertEquals("O-O", ev.san)
    }

    @Test
    fun `en passant move flags`() = runTest {
        val store = InMemoryGameStore()
        store.saveGame(storedGame(2, Color.WHITE, listOf("e2e4", "a7a6", "e4e5", "d7d5")))
        val c = newController(FakeEngineHost(), store)
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        assertTrue(c.resumeLast())
        c.play("e5d6")
        val ev = events.filterIsInstance<GameEvent.MovePlayed>().last()
        assertTrue(ev.capture)                       // 吃过路兵算吃子
        assertFalse(ev.castle); assertFalse(ev.promotion)
        assertEquals(listOf(PieceType.PAWN), c.state.value!!.capturedByWhite)
    }

    @Test
    fun `promotion move flags`() = runTest {
        val store = InMemoryGameStore()
        store.saveGame(storedGame(3, Color.WHITE,
            listOf("a2a4", "b7b5", "a4b5", "c7c6", "b5c6", "a7a6", "c6c7", "a6a5")))
        val c = newController(FakeEngineHost(), store)
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        assertTrue(c.resumeLast())
        c.play("c7d8q")                              // c7xd8=Q+ 吃后升变
        val ev = events.filterIsInstance<GameEvent.MovePlayed>().last()
        assertTrue(ev.promotion); assertTrue(ev.capture); assertTrue(ev.check)
        assertFalse(ev.mate)
    }

    @Test
    fun `checkmate move flags`() = runTest {
        val store = InMemoryGameStore()
        store.saveGame(storedGame(4, Color.BLACK, listOf("f2f3", "e7e5", "g2g4")))
        val c = newController(FakeEngineHost(), store)
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        assertTrue(c.resumeLast())
        c.play("d8h4")                               // Qh4# 傻瓜将
        val ev = events.filterIsInstance<GameEvent.MovePlayed>().last()
        assertTrue(ev.check); assertTrue(ev.mate)
        val st = c.state.value!!
        assertEquals(GameResult.BLACK_WINS, st.result)
        assertEquals(EndReason.CHECKMATE, st.endReason)
        assertEquals("e1", st.checkSquare)
        assertTrue(events.any { it is GameEvent.GameEnded })
    }

    // ---------- 前后台 ----------

    @Test
    fun `background pauses thinking, foreground resumes`() = runTest {
        val engine = FakeEngineHost()
        val c = newController(engine, InMemoryGameStore())
        c.newGame(config())
        c.play("e2e4")
        c.onAppBackground()
        advanceUntilIdle()
        assertEquals(1, c.state.value!!.moves.size)   // 后台不走子
        assertEquals(1, engine.backgrounds)
        c.onAppForeground()
        advanceUntilIdle()
        assertEquals(2, c.state.value!!.moves.size)   // 回前台重新想
        assertEquals(1, engine.foregrounds)
    }

    @Test
    fun `engine failure keeps recoverable state and retries on foreground`() = runTest {
        val engine = FakeEngineHost(ready = false)
        val c = newController(engine, InMemoryGameStore())
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        c.newGame(config(SideChoice.BLACK))
        advanceUntilIdle()
        assertTrue(events.any { it is GameEvent.Error })
        assertEquals(Phase.LOADING, c.state.value!!.phase)   // 轮到电脑且引擎没好 → LOADING
        assertEquals(0, c.state.value!!.moves.size)

        engine.ready = true
        c.onAppForeground()
        advanceUntilIdle()
        assertEquals(1, c.state.value!!.moves.size)
    }

    @Test
    fun `predict exception emits chinese error and stays thinking`() = runTest {
        val engine = FakeEngineHost().apply { failPredict = IOException("disk gone") }
        val c = newController(engine, InMemoryGameStore())
        val events = mutableListOf<GameEvent>()
        watch(c, events)
        c.newGame(config(SideChoice.BLACK))
        advanceUntilIdle()
        val err = events.filterIsInstance<GameEvent.Error>().single()
        assertTrue(err.message.isNotEmpty())
        assertEquals(Phase.OPPONENT_THINKING, c.state.value!!.phase)
        engine.failPredict = null
        c.onAppForeground(); advanceUntilIdle()
        assertEquals(1, c.state.value!!.moves.size)
    }

    // ---------- 存档与恢复 ----------

    @Test
    fun `resume restores identical ui state`() = runTest {
        val engine = FakeEngineHost(preferred = listOf("e7e5", "b8c6", "g8f6"))
        val store = InMemoryGameStore()
        val c = newController(engine, store, seed = 5)
        c.newGame(config())
        c.play("e2e4"); advanceUntilIdle()
        c.play("d2d4"); advanceUntilIdle()
        c.play("d4e5"); advanceUntilIdle()           // 吃子，局面丰富些
        val expected = c.state.value!!

        val c2 = newController(FakeEngineHost(preferred = listOf("d7d6")), store, seed = 5)
        assertTrue(c2.resumeLast())
        assertEquals(expected, c2.state.value)
    }

    @Test
    fun `resume when computer to move starts thinking again`() = runTest {
        val store = InMemoryGameStore()
        store.saveGame(storedGame(7, Color.WHITE, listOf("e2e4")))
        val c = newController(FakeEngineHost(), store)
        assertTrue(c.resumeLast())
        advanceUntilIdle()
        assertEquals(2, c.state.value!!.moves.size)
    }

    @Test
    fun `resume returns false without save`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        assertFalse(c.resumeLast())
        assertNull(c.state.value)
    }

    @Test
    fun `saved game summary`() = runTest {
        val store = InMemoryGameStore()
        val c = newController(FakeEngineHost(), store)
        assertNull(c.savedGameSummary())
        c.newGame(config())
        c.play("e2e4"); advanceUntilIdle()
        val s = c.savedGameSummary()!!
        assertEquals(2, s.moveCount)
        assertEquals(Color.WHITE, s.humanColor)
        assertEquals(c.state.value!!.opponent, s.opponent)
    }

    @Test
    fun `new game abandons previous unfinished game`() = runTest {
        val store = InMemoryGameStore()
        val c = newController(FakeEngineHost(), store)
        c.newGame(config())
        c.play("e2e4"); advanceUntilIdle()
        val oldId = c.state.value!!.gameId
        c.newGame(config())
        advanceUntilIdle()
        val old = store.games[oldId]!!
        assertTrue(old.abandoned)
        // 新局是唯一能恢复的
        val s = c.savedGameSummary()!!
        assertEquals(c.state.value!!.gameId, s.gameId)
    }

    @Test
    fun `opening moves are recorded for anti repetition`() = runTest {
        val engine = FakeEngineHost(preferred = listOf("e7e5", "d8h4"))
        val store = InMemoryGameStore()
        val c = newController(engine, store)
        c.newGame(config())
        c.play("f2f3"); advanceUntilIdle()
        c.play("g2g4"); advanceUntilIdle()           // 被将杀，对局结束
        advanceUntilIdle()
        // 电脑走的前几步（局面键 → 着法）应已入库
        assertTrue(store.openings.isNotEmpty())
        assertTrue(store.openings.any { it.second == "e7e5" })
    }

    // ---------- PGN ----------

    @Test
    fun `pgn headers`() = runTest {
        val c = newController(FakeEngineHost(preferred = listOf("e7e5")), InMemoryGameStore())
        c.newGame(config())
        c.play("e2e4"); advanceUntilIdle()
        val pgn = c.exportPgn()
        assertTrue(pgn.contains("[Event \"Chessy\"]"), pgn)
        assertTrue(pgn.contains("[Site \"Chessy (Android)\"]"), pgn)
        assertTrue(pgn.contains("[White \"你\"]"), pgn)
        assertTrue(pgn.contains("[WhiteElo \"800\"]"), pgn)
        assertTrue(pgn.contains("[BlackElo \"1200\"]"), pgn)
        assertTrue(pgn.contains("[Result \"*\"]"), pgn)
        assertTrue(pgn.contains("1. e4 e5"), pgn)
    }

    // ---------- 对手名字：随机、不重名、不透性格 ----------

    @Test
    fun `opponent names are random and never leak personality`() = runTest {
        val c = newController(FakeEngineHost(), InMemoryGameStore())
        val forbidden = listOf(
            "BALANCED", "AGGRESSIVE", "SOLID", "balanced", "aggressive", "solid",
            "进攻", "稳健", "均衡", "阿进", "小衡", "阿稳", "爱进攻", "很稳健", "攻守均衡",
        )
        val names = mutableListOf<String>()
        repeat(30) {
            c.newGame(config())
            val opp = c.state.value!!.opponent
            names += opp.name
            assertTrue(opp.name in OpponentNames.pool, "名字不在池里: ${opp.name}")
            assertTrue(opp.subtitle.matches(Regex("\\d+ 分 · .+")), "副标题格式: ${opp.subtitle}")
            for (w in forbidden) {
                assertFalse(opp.name.contains(w), "名字透性格: ${opp.name}")
                assertFalse(opp.subtitle.contains(w), "副标题透性格: ${opp.subtitle}")
                assertFalse(c.exportPgn().contains(w), "PGN 透性格: $w")
            }
            if (names.size > 1) assertTrue(names.last() != names[names.size - 2], "和上一局同名")
        }
        assertTrue(names.toSet().size >= 8, "30 局只出了 ${names.toSet().size} 个名字: $names")
    }
}
