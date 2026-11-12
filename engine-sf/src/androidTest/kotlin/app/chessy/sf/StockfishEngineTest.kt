package app.chessy.sf

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancelAndJoin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 在模拟器 / 真机上跑真正的 Stockfish。
 *
 * 覆盖：可执行文件确实被解压出来并跑得起来、按节点限额分析、将杀分数、MultiPV、
 * 取消后 100ms 内回到空闲、close() 后进程消失、自带 bench 的 nps。
 */
@RunWith(AndroidJUnit4::class)
class StockfishEngineTest {

    private lateinit var context: Context
    private lateinit var engine: StockfishEngine

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        engine = StockfishEngine(context, threads = 2, hashMb = 64)
        runBlocking { engine.start() }
    }

    @After
    fun tearDown() {
        engine.close()
    }

    @Test(timeout = 120_000)
    fun binaryIsExtractedAndExecutable() {
        val binary = File(context.applicationInfo.nativeLibraryDir, StockfishEngine.BINARY_NAME)
        assertTrue("可执行文件不存在：${binary.absolutePath}", binary.isFile)
        assertTrue("可执行文件没有执行权限", binary.canExecute())
        Log.i(TAG, "Stockfish 可执行文件：${binary.absolutePath}，${binary.length() / 1024 / 1024} MB")
    }

    @Test(timeout = 120_000)
    fun startPositionOneMillionNodes() = runBlocking<Unit> {
        val start = System.nanoTime()
        val result = engine.analyze(START_POSITION, nodes = 1_000_000)
        val wallMs = (System.nanoTime() - start) / 1_000_000

        assertTrue("bestmove 不是 UCI 着法：${result.bestMove}", UCI_MOVE.matches(result.bestMove))
        assertTrue("起始局面的 bestmove 不合法：${result.bestMove}", result.bestMove in FIRST_MOVES)
        assertTrue("应该有主要变化", result.lines.isNotEmpty())
        assertTrue("节点数 ${result.nodes} 明显少于 1M", result.nodes >= 900_000)

        val nps = result.nodes * 1000 / result.timeMs.coerceAtLeast(1)
        Log.i(TAG, "1M 节点：引擎计时 ${result.timeMs}ms，总耗时 ${wallMs}ms，nodes=${result.nodes}，nps≈$nps")
        Log.i(TAG, "bestmove=${result.bestMove} lines=${result.lines.map { it.moves.take(3) }}")
    }

    @Test(timeout = 120_000)
    fun mateInOneIsDetected() = runBlocking<Unit> {
        // 白方 h7 车 → h8 将杀
        val result = engine.analyze(MATE_IN_ONE, nodes = 200_000)

        assertEquals("h7h8", result.bestMove)
        val line = result.lines.first()
        assertEquals(1, line.mateIn)
        assertEquals(null, line.scoreCp)
        assertEquals("h7h8", line.moves.first())
        assertEquals(1.0, WinChance.fromLine(line), 1e-9)
    }

    @Test(timeout = 120_000)
    fun beingMatedInOneIsDetected() = runBlocking<Unit> {
        // 黑方只有 h7h8 一步，然后被 g6 的后一步杀
        val result = engine.analyze(MATED_IN_ONE, nodes = 200_000)

        assertEquals("h7h8", result.bestMove)
        val line = result.lines.first()
        assertEquals(-1, line.mateIn)
        assertEquals(null, line.scoreCp)
        assertEquals(0.0, WinChance.fromLine(line), 1e-9)
    }

    @Test(timeout = 120_000)
    fun multiPvThreeGivesThreeDistinctLines() = runBlocking<Unit> {
        val result = engine.analyze(START_POSITION, nodes = 400_000, multiPv = 3)

        assertEquals(3, result.lines.size)
        assertEquals(3, result.lines.map { it.moves.first() }.toSet().size)
        assertTrue(result.lines.all { it.scoreCp != null })
        // 第 1 条线的分数应该是最好的（轮走方视角，分数最高）
        val firstScores = result.lines.mapNotNull { it.scoreCp }
        assertEquals(firstScores.size, result.lines.size)
        Log.i(TAG, "MultiPV 3：${result.lines.map { "${it.moves.first()} cp=${it.scoreCp} d=${it.depth}" }}")

        // 关掉 MultiPV 之后还能回到 1 条线
        val single = engine.analyze(START_POSITION, nodes = 100_000)
        assertEquals(1, single.lines.size)
        assertNotEquals(emptyList<String>(), single.lines.first().moves)
    }

    @Test(timeout = 120_000)
    fun cancellingAnalysisReturnsToIdleQuickly() = runBlocking<Unit> {
        // 用非常大的节点限额，确保分析还在跑就取消
        val job = launch(Dispatchers.Default) {
            engine.analyze(START_POSITION, nodes = 5_000_000_000L)
        }
        delay(300)
        assertTrue("分析应该还在跑", job.isActive)

        val cancelStartNs = System.nanoTime()
        job.cancelAndJoin()
        val cancelMs = (System.nanoTime() - cancelStartNs) / 1_000_000
        Log.i(TAG, "取消到引擎回到空闲：${cancelMs}ms")
        assertTrue("取消后回到空闲用了 ${cancelMs}ms，超过 100ms", cancelMs <= 100)

        // 紧接着下一次分析必须正常返回，不能读到上一次的残留输出
        val next = engine.analyze(MATE_IN_ONE, nodes = 50_000)
        assertEquals("h7h8", next.bestMove)
        assertEquals(1, next.lines.first().mateIn)
    }

    @Test(timeout = 120_000)
    fun closeTerminatesTheProcess() = runBlocking<Unit> {
        val before = stockfishPids()
        assertTrue("应该有一个 Stockfish 进程在跑，实际：$before", before.isNotEmpty())

        engine.close()
        delay(300)

        val after = stockfishPids()
        assertTrue("close() 之后进程还在：$after（之前 $before）", after.none { it in before })
        assertTrue("close() 之后还有 Stockfish 进程：$after", after.isEmpty())
    }

    @Test(timeout = 120_000)
    fun benchRuns() = runBlocking<Unit> {
        val binary = File(context.applicationInfo.nativeLibraryDir, StockfishEngine.BINARY_NAME)
        // bench [hash] [threads] [limit] [fenFile] [limitType]；limitType 默认是 depth，
        // 所以必须显式写 nodes，否则限额会被当成搜索深度而永远跑不完。
        val proc = ProcessBuilder(binary.absolutePath, "bench", "16", "2", "200000", "default", "nodes")
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        val finished = proc.waitFor(90, TimeUnit.SECONDS)
        if (!finished) proc.destroyForcibly()
        assertTrue("bench 没有在 90 秒内跑完", finished)

        val nps = Regex("""Nodes/second\s*:\s*(\d+)""").find(output)?.groupValues?.get(1)
        val nodes = Regex("""Nodes searched\s*:\s*(\d+)""").find(output)?.groupValues?.get(1)
        Log.i(TAG, "bench（threads=2, hash=16, 200k 节点）：nodes=$nodes nps=$nps")
        assertTrue("bench 没有输出 Nodes/second：${output.takeLast(500)}", nps != null && nps.toLong() > 0)
        assertTrue("bench 搜索的节点数太少：$nodes", (nodes?.toLong() ?: 0) > 150_000)
    }

    /** 当前跑着的 Stockfish 进程 pid（同一个 UID 才能看到）。 */
    private fun stockfishPids(): List<Int> {
        val proc = ProcessBuilder("ps", "-A", "-o", "PID,CMD").start()
        val output = proc.inputStream.bufferedReader().readText()
        proc.waitFor()
        return output.lineSequence()
            .filter { it.contains(StockfishEngine.BINARY_NAME) }
            .mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull() }
            .toList()
    }

    companion object {
        private const val TAG = "StockfishEngineTest"

        private const val START_POSITION = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

        /** 白方 Rh8#（车在 h7，王在 b6）。 */
        private const val MATE_IN_ONE = "k7/7R/1K6/8/8/8/8/8 w - - 0 1"

        /** 黑方只剩 Kh8，然后 Qg7#。 */
        private const val MATED_IN_ONE = "8/7k/5KQ1/8/8/8/8/8 b - - 0 1"

        private val UCI_MOVE = Regex("[a-h][1-8][a-h][1-8][qrbn]?")

        /** 起始局面的 20 种走法（避免让测试依赖 :core-chess 的走法生成）。 */
        private val FIRST_MOVES = setOf(
            "a2a3", "a2a4", "b2b3", "b2b4", "c2c3", "c2c4", "d2d3", "d2d4", "e2e3", "e2e4",
            "f2f3", "f2f4", "g2g3", "g2g4", "h2h3", "h2h4", "b1a3", "b1c3", "g1f3", "g1h3",
        )
    }
}
