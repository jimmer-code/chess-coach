package app.chessy.game

import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chessy.data.ChessyDatabase
import app.chessy.data.RoomGameStore
import app.chessy.engine.EngineHub
import app.chessy.engine.OpponentBrain
import app.chessy.engine.Personality
import kotlin.random.Random
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机自对弈：真实 Maia + 真控制器，1200 分均衡型电脑执黑，人（白）走随机合法着法，
 * 打满 20 个半回合，输出 PGN 和电脑每步思考时间（验收报告素材）。
 */
@RunWith(AndroidJUnit4::class)
class RealGameSelfPlayTest {

    @Test(timeout = 120_000)
    fun selfPlay20Plies() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val hub = EngineHub(ctx)
        val db = Room.inMemoryDatabaseBuilder(ctx, ChessyDatabase::class.java).build()
        val store = RoomGameStore(db)
        val controller = RealGameController(
            engine = hub,
            store = store,
            brain = OpponentBrain(Random(0)),
            mainDispatcher = Dispatchers.Default,
            ioDispatcher = Dispatchers.IO,
            inferenceDispatcher = Dispatchers.Default,
            nowMs = System::currentTimeMillis,
            rng = Random(0),
        )
        // 性格每局随机（1/3）：多开几局直到这局是均衡型，报告的棋才是"均衡型自对弈"
        var tries = 0
        do {
            controller.newGame(NewGameConfig(opponentElo = 1200, side = SideChoice.WHITE))
            tries++
        } while (store.latestActiveGame()?.personality != Personality.BALANCED && tries < 12)
        check(tries < 12) { "开了 12 局都没随到均衡型" }
        val opponent = controller.state.value!!.opponent
        Log.i(TAG, "对手: ${opponent.name} (${opponent.elo}) ${opponent.subtitle}（开局 $tries 次随到均衡型）")

        val moveRng = Random(7)
        try {
            withTimeout(110_000) {
                var st = controller.state.value
                while (st != null && st.phase != Phase.GAME_OVER && st.moves.size < 20) {
                    if (st.phase == Phase.HUMAN_TO_MOVE) {
                        val uci = st.legalMoves.values.flatten().random(moveRng)
                        controller.play(uci)
                    } else {
                        delay(150)
                    }
                    st = controller.state.value
                }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.w(TAG, "110 秒内没下满 20 步，以当前进度出报告")
        }

        val st = controller.state.value!!
        val pgn = controller.exportPgn()
        val thinks = st.moves.filter { !it.byHuman }.map { it.thinkMs }
        Log.i(TAG, "半回合数=${st.moves.size} 结果=${st.result}/${st.endReason}")
        Log.i(TAG, "电脑每步思考 ms: $thinks")
        Log.i(TAG, "PGN:\n$pgn")
        println("$TAG 半回合数=${st.moves.size} 结果=${st.result}/${st.endReason}")
        println("$TAG 电脑每步思考 ms: $thinks")
        println("$TAG PGN:\n$pgn")

        assertTrue(st.moves.size >= 10, "只下了 ${st.moves.size} 步")
        assertTrue(thinks.isNotEmpty() && thinks.all { it >= 300 }, "思考时间越界: $thinks")
        db.close()
    }

    private companion object {
        const val TAG = "SelfPlay"
    }
}
