package app.chessy.engine

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.core.Game
import app.chessy.core.Position
import app.chessy.maia.MaiaEngine
import kotlin.random.Random
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真实 Maia：人执黑时电脑（白）第一步合法、推理 < 500ms（不含模拟思考时间），
 * 以及连续 10 局第一步的分布（打 logcat，验收报告用）。
 */
@RunWith(AndroidJUnit4::class)
class RealMaiaTest {

    private lateinit var engine: MaiaEngine

    @Before
    fun setUp() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        engine = MaiaEngine(ctx, threads = 2)
        engine.load()
    }

    @After
    fun tearDown() = engine.close()

    @Test(timeout = 120_000)
    fun computerFirstMoveIsLegalAndFast() = runBlocking {
        val game = Game()
        val start = System.nanoTime()
        val result = engine.predict(
            game.positions.map { it.fen() },
            game.current.legalMoves().map { it.uci() },
            selfElo = 1200, oppoElo = 800,   // 电脑 1200 vs 玩家 800
        )
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        val brain = OpponentBrain(Random(0))
        val choice = brain.choose(
            result, game.current, Personality.BALANCED, 0, emptyList(), emptyMap(), 1200,
        )
        Log.i(TAG, "第一步: ${choice.uci} pTop=${result.moves.first().prob} " +
            "推理=${elapsedMs}ms 模拟思考=${choice.thinkMs}ms")
        assertTrue(game.current.isLegal(app.chessy.core.Move.parseUci(choice.uci)),
            "电脑第一步不合法: ${choice.uci}")
        assertTrue(elapsedMs < 500, "推理 ${elapsedMs}ms 超过 500ms")
    }

    @Test(timeout = 120_000)
    fun tenGamesFirstMoveDistribution() = runBlocking {
        val game = Game()
        // 每局第一步局面相同 → predict 走同一条缓存，抽样分散度来自 rng
        val result = engine.predict(
            game.positions.map { it.fen() },
            game.current.legalMoves().map { it.uci() },
            selfElo = 1200, oppoElo = 800,
        )
        val dist = sortedMapOf<String, Int>()
        for (i in 0 until 10) {
            val choice = OpponentBrain(Random(i)).choose(
                result, game.current, Personality.BALANCED, 0, emptyList(), emptyMap(), 1200,
            )
            dist[choice.uci] = (dist[choice.uci] ?: 0) + 1
        }
        val line = dist.entries.joinToString(", ") { "${it.key}×${it.value}" }
        Log.i(TAG, "10 局第一步分布: $line")
        println("$TAG 10 局第一步分布: $line")
        // top3 概率参考（打到日志里供报告引用）
        Log.i(TAG, "top3: " + result.moves.take(3).joinToString(", ") { "${it.uci}=${"%.3f".format(it.prob)}" })
        assertTrue(dist.isNotEmpty())
    }

    private companion object {
        const val TAG = "RealMaia"
    }
}
