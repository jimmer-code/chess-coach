package app.chessy

import android.content.Context
import app.chessy.coaching.PrefsRuleCardStore
import app.chessy.coaching.RealCoachController
import app.chessy.data.ChessyDatabase
import app.chessy.data.RoomGameStore
import app.chessy.data.RoomPracticeStore
import app.chessy.data.RoomOpeningDrillStore
import app.chessy.engine.EngineHub
import app.chessy.game.CoachController
import app.chessy.game.GameController
import app.chessy.game.RealGameController
import app.chessy.llm.LlmClient
import app.chessy.llm.LlmEndpoint
import app.chessy.practice.PracticeController
import app.chessy.practice.RealPracticeController
import app.chessy.practice.SfPuzzleJudger
import app.chessy.practice.SqlitePuzzleBank
import app.chessy.practice.OpeningDrillController
import app.chessy.practice.RealOpeningDrillController
import app.chessy.practice.OpeningDrillMaia
import app.chessy.practice.OpeningDrillJudger
import app.chessy.practice.OpeningJudgeResult
import app.chessy.openings.OpeningTree
import app.chessy.core.Position
import app.chessy.update.AppUpdater
import java.io.File

/**
 * 简单的依赖装配（不用 DI 框架）。界面只通过这里拿 GameController 和 CoachController。
 * 返回真实控制器单例（用 applicationContext）；FakeGameController / FakeCoachController
 * 留着给界面测试和预览用。
 */
object AppGraph {
    @Volatile private var hub: EngineHub? = null
    @Volatile private var controller: GameController? = null
    @Volatile private var coach: CoachController? = null
    @Volatile private var appUpdater: AppUpdater? = null
    @Volatile private var practice: PracticeController? = null
    @Volatile private var openingDrill: OpeningDrillController? = null

    /** 在线更新（单例，启动时静默检查一次）。 */
    fun updater(context: Context): AppUpdater {
        appUpdater?.let { return it }
        return synchronized(this) {
            appUpdater ?: AppUpdater(context.applicationContext).also { appUpdater = it }
        }
    }

    /** 全局唯一的 EngineHub：对局和教练共用（一台 Maia、一个 Stockfish 进程）。 */
    private fun engine(context: Context): EngineHub {
        hub?.let { return it }
        return synchronized(this) {
            hub ?: EngineHub(context.applicationContext).also { hub = it }
        }
    }

    fun gameController(context: Context): GameController {
        controller?.let { return it }
        return synchronized(this) {
            controller ?: run {
                val app = context.applicationContext
                val store = RoomGameStore(ChessyDatabase.get(app))
                RealGameController(engine(app), store)
            }.also { controller = it }
        }
    }

    /** 教练控制器单例（T-14：真实实现）。必须在主线程首次调用。 */
    fun coachController(context: Context): CoachController {
        coach?.let { return it }
        return synchronized(this) {
            coach ?: run {
                val app = context.applicationContext
                // DeepSeek 讲解网关：cmd 在前、opencode 在后（PLAN 7）。Key 从 local.properties
                // 注入 BuildConfig，可能为空——为空时 LlmClient 直接 Fallback，不发请求。
                val llm = LlmClient(
                    endpoints = listOf(
                        LlmEndpoint(
                            name = "cmd",
                            baseUrl = "https://cmd.lemonation.cloud/v1",
                            apiKey = BuildConfig.CMD_GATEWAY_KEY,
                            model = "deepseek/deepseek-v4.1-flash",
                        ),
                        LlmEndpoint(
                            name = "opencode",
                            baseUrl = "https://opencode.lemonation.cloud/zen/go/v1",
                            apiKey = BuildConfig.OPENCODE_GATEWAY_KEY,
                            model = "deepseek-v4.1-flash",
                        ),
                    ),
                    cacheDir = File(app.cacheDir, "llm"),
                    timeoutMs = 15_000,
                )
                RealCoachController(
                    game = gameController(app),
                    engine = engine(app),
                    llm = llm,
                    rules = PrefsRuleCardStore(app),
                )
            }.also { coach = it }
        }
    }

    /** 练习控制器单例（T-17：真实实现）。必须在主线程首次调用。 */
    fun practiceController(context: Context): PracticeController {
        practice?.let { return it }
        return synchronized(this) {
            practice ?: run {
                val app = context.applicationContext
                val db = ChessyDatabase.get(app)
                RealPracticeController(
                    bank = SqlitePuzzleBank(app),
                    store = RoomPracticeStore(db),
                    judger = SfPuzzleJudger(engine(app)),
                    onActive = { engine(app).setPracticeActive(it) },
                )
            }.also { practice = it }
        }
    }

    /** P2 开局路线训练控制器单例，首次调用必须在主线程。 */
    fun openingDrillController(context: Context): OpeningDrillController {
        openingDrill?.let { return it }
        return synchronized(this) {
            openingDrill ?: run {
                val app = context.applicationContext
                val db = ChessyDatabase.get(app)
                val engine = engine(app)
                val sfJudger = SfPuzzleJudger(engine, nodes = 300_000L)
                RealOpeningDrillController(
                    tree = OpeningTree.load(),
                    store = RoomOpeningDrillStore(db),
                    maia = object : OpeningDrillMaia {
                        override suspend fun weights(positionKey: String, candidates: List<String>, rating: Int): Map<String, Double> {
                            val fen = "$positionKey 0 1"
                            val pos = Position.fromFen(fen)
                            val result = engine.predict(listOf(fen), pos.legalMoves().map { it.uci() }, rating, rating)
                            return result.moves.filter { it.uci in candidates }.associate { it.uci to it.prob.toDouble() }
                        }
                    },
                    judger = object : OpeningDrillJudger {
                        override suspend fun judge(positionKey: String, answer: String, played: String): OpeningJudgeResult? {
                            val pair = sfJudger.judge("$positionKey 0 1", answer, played) ?: return null
                            return OpeningJudgeResult(pair.first.win, pair.second.win, pair.second.bestReply)
                        }
                    },
                )
            }.also { openingDrill = it }
        }
    }
}
