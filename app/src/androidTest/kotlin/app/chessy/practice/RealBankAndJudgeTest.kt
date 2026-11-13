package app.chessy.practice

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.core.Position
import app.chessy.engine.EngineHub
import app.chessy.data.ChessyDatabase
import app.chessy.data.RoomPracticeStore
import app.chessy.puzzles.PuzzlePhase
import app.chessy.ui.board.MarkKind
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真题库（assets 复制出的 puzzles.db）+ 真 Stockfish 的端到端冒烟：
 * mid-fork 分类出一道题，按答案解完；再走一步明显的坏棋，几秒内得到 WRONG + 惩罚箭头。
 * 顺带记录首次复制耗时（bank.lastCopyMs）和判题耗时，供验收报告引用。
 */
@RunWith(AndroidJUnit4::class)
class RealBankAndJudgeTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test(timeout = 180_000)
    fun realBankSolveAndWrongJudge() = runBlocking {
        val bank = SqlitePuzzleBank(ctx)
        val db = Room.inMemoryDatabaseBuilder(ctx, ChessyDatabase::class.java).build()
        try {
            val store = RoomPracticeStore(db)
            // 生产默认 50 万节点；ATD 模拟器太慢，测试降到 10 万（判题流程一样，数值写在报告里）
            val judger = SfPuzzleJudger(EngineHub(ctx), nodes = 100_000)
            val c = RealPracticeController(
                bank = bank, store = store, judger = judger,
                mainDispatcher = Dispatchers.Main.immediate,
                ioDispatcher = Dispatchers.IO,
            )

            // ---------- 1. 真题库选题 ----------
            c.start(PracticeMode.Category("mid-fork"))
            awaitStatus(c, PuzzleStatus.YOUR_TURN, 30_000)
            var puzzle = bank.byId(c.state.value.puzzleId!!)
            assertNotNull(puzzle, "mid-fork 应能出到题")
            assertEquals(PuzzlePhase.MIDDLEGAME, puzzle.phase)
            assertTrue("fork" in puzzle.themes, "mid-fork 分类出的题应有 fork 主题：${puzzle.themes}")
            val copyMs = bank.lastCopyMs
            println("T17METRIC copyMs=$copyMs")

            // ---------- 2. 按答案解完 ----------
            var idx = 1
            while (idx < puzzle.moves.size) {
                c.play(puzzle.moves[idx])
                val st = awaitOneOf(c, setOf(PuzzleStatus.YOUR_TURN, PuzzleStatus.FINISHED), 30_000)
                if (st == PuzzleStatus.FINISHED) break
                idx += 2   // 对方应着已自动走完
            }
            var st = c.state.value
            assertEquals(PuzzleStatus.FINISHED, st.status)
            assertTrue(st.result!!.solved, "按答案走应算解出")
            assertTrue(st.result!!.rated, "第一次做应计分")
            println("T17METRIC solvedPuzzle=${puzzle.id} rating=${st.result!!.ratingBefore}->${st.result!!.ratingAfter}")

            // ---------- 3. 另一道题走一步明显的坏棋 → 几秒内 WRONG + 惩罚箭头 ----------
            c.next()
            awaitStatus(c, PuzzleStatus.YOUR_TURN, 30_000)
            puzzle = bank.byId(c.state.value.puzzleId!!)!!
            val fen = c.state.value.fen
            val answer = puzzle.moves[1]
            val pos = Position.fromFen(fen)
            // 选一个「不是答案、也不将死对方」的明显坏棋（一步杀类题里非杀着判错最稳；
            // mid-fork 里随手走一步多半也大劣），被 AlsoGood 就换一个再试
            val candidates = pos.legalMoves().map { it.uci() }
                .filter { it != answer }
                .filterNot { u -> runCatching { pos.play(app.chessy.core.Move.parseUci(u)).isCheckmate() }.getOrDefault(false) }
            assertTrue(candidates.isNotEmpty(), "测试局面该有非答案候选")

            var sawWrong = false
            var judgeMs = 0L
            var tried = 0
            while (!sawWrong && tried < candidates.size && tried < 3) {
                val bad = candidates[tried++]
                val t0 = System.nanoTime()
                c.play(bad)
                // 判题 = 两个局面各分析一次，模拟器上给足窗口
                val s2 = awaitOneOf(c, setOf(PuzzleStatus.WRONG, PuzzleStatus.YOUR_TURN, PuzzleStatus.FINISHED), 90_000)
                judgeMs = (System.nanoTime() - t0) / 1_000_000
                // WRONG 判错；YOUR_TURN = AlsoGood 局面已退回，换下一手；FINISHED = AlternativeSolved
                sawWrong = s2 == PuzzleStatus.WRONG
            }
            assertTrue(sawWrong, "走了 $tried 手候选都没判错（每手都是同样好？不太可能）")
            st = c.state.value
            assertTrue(st.overlay.arrows.any { it.kind == MarkKind.THREAT }, "走错要给惩罚红箭头")
            assertTrue(st.bubble!!.text.startsWith("不对"), "走错气泡以「不对」开头：${st.bubble!!.text}")
            println("T17METRIC judgeMs=$judgeMs tries=$tried")
            c.leave()
        } finally {
            db.close()
        }
    }

    private suspend fun awaitStatus(c: PracticeController, want: PuzzleStatus, ms: Long) {
        val got = awaitOneOf(c, setOf(want), ms)
        assertEquals(want, got)
    }

    /** 等状态进入 [wants] 之一；超时返回当前状态（由断言处给出上下文）。 */
    private suspend fun awaitOneOf(c: PracticeController, wants: Set<PuzzleStatus>, ms: Long): PuzzleStatus {
        try {
            withTimeout(ms) {
                while (c.state.value.status !in wants) delay(50)
            }
        } catch (e: TimeoutCancellationException) {
            // 超时：返回当前状态让上面的断言说出上下文
        }
        return c.state.value.status
    }
}
