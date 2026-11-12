package app.chessy.game

import app.chessy.core.Color
import app.chessy.core.EndReason
import app.chessy.core.Game
import app.chessy.core.GameResult
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.data.GameStore
import app.chessy.data.StoredGame
import app.chessy.engine.EngineHost
import app.chessy.engine.OpponentBrain
import app.chessy.engine.OpponentNames
import app.chessy.engine.Personality
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * 真实的对局控制器：Maia 当对手（带性格和思考时间）、自适应等级分、Room 存档。
 *
 * 线程约定：所有公开方法在主线程调用；状态改动都在主线程（本类是单线程限定的，
 * 推理切 [inferenceDispatcher]，存储切 [ioDispatcher]）。dispatcher、时钟、
 * 随机数源都可注入，方便测试。
 */
class RealGameController(
    private val engine: EngineHost,
    private val store: GameStore,
    private val brain: OpponentBrain = OpponentBrain(),
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val inferenceDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val rng: Random = Random.Default,
) : GameController {

    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)

    private val _state = MutableStateFlow<GameUiState?>(null)
    override val state: StateFlow<GameUiState?> = _state
    private val _events = MutableSharedFlow<GameEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<GameEvent> = _events

    /** 一局进行中的全部可变状态。 */
    private class Session(
        val id: Long,
        val game: Game,
        val config: NewGameConfig,
        val human: Color,
        val opponent: OpponentProfile,
        /** 这局电脑的性格（每局随机，只对局逻辑用；绝不进状态、事件、PGN、日志）。 */
        val personality: Personality,
        /** 开局时玩家的等级分（Maia 输入、计分、PGN 头用，局内不变）。 */
        val playerElo: Int,
        /** 开局时已计分局数（决定 K 值）。 */
        val playerGames: Int,
        val records: MutableList<MoveRecord>,
        val createdAt: Long,
        var undoCount: Int = 0,
        var rated: Boolean = false,
        var ratingDelta: Int = 0,
        var ratingBefore: Int = -1,
        var lastDrawOfferPly: Int = -1,
        var openingsPersisted: Boolean = false,
        var openingMap: Map<String, List<String>>,
    ) {
        val computer get() = human.opposite
        fun historyFens(): List<String> = game.positions.map { it.fen() }
        fun gameUcis(): List<String> = game.moves.map { it.uci() }
        fun computerMoveCount(): Int = records.count { !it.byHuman }
    }

    private var session: Session? = null
    private var thinking: Job? = null
    /** 思考失败后停住，等 onAppForeground 重试。 */
    private var thinkFailed = false
    /** 等级分、开局记录、上一局对手名的内存缓存，随存储读写刷新。 */
    @Volatile private var cachedRating = PlayerRating()
    @Volatile private var openingsCache: Map<String, List<String>> = emptyMap()
    @Volatile private var lastOpponentName: String? = null
    private var lastGameId = 0L
    private var saveChain: Job? = null

    init {
        scope.launch(ioDispatcher) {
            cachedRating = store.rating()
            openingsCache = store.openingRecords().groupBy({ it.first }, { it.second })
            lastOpponentName = store.lastOpponentName()
        }
    }

    // ---------- 查询 ----------

    override suspend fun playerRating(): PlayerRating =
        store.rating().also { cachedRating = it }

    override suspend fun savedGameSummary(): SavedGameSummary? =
        store.latestActiveGame()?.let {
            SavedGameSummary(it.id, it.opponent, it.moves.size, it.humanColor, it.updatedAt)
        }

    // ---------- 开局 / 恢复 ----------

    override fun newGame(config: NewGameConfig) {
        thinking?.cancel(); thinking = null
        finalizeSession(abandoned = true)
        val human = when (config.side) {
            SideChoice.WHITE -> Color.WHITE
            SideChoice.BLACK -> Color.BLACK
            SideChoice.RANDOM -> if (rng.nextBoolean()) Color.WHITE else Color.BLACK
        }
        val rating = cachedRating
        val oppElo = if (config.adaptive) Rating.adaptiveOpponentElo(rating.rating) else config.opponentElo
        val subtitle = if (config.adaptive) "$oppElo 分 · 自适应" else "$oppElo 分 · ${eloLevelName(oppElo)}"
        // 性格每局随机（各 1/3）、对玩家保密；名字从池里随机取，不和上一局同名
        val personality = Personality.entries[rng.nextInt(Personality.entries.size)]
        val name = OpponentNames.pick(rng, exclude = lastOpponentName)
        lastOpponentName = name
        val opponent = OpponentProfile(name, oppElo, subtitle, null)
        val id = nextGameId()
        session = Session(
            id = id, game = Game(), config = config, human = human, opponent = opponent,
            personality = personality,
            playerElo = rating.rating, playerGames = rating.games,
            records = mutableListOf(), createdAt = nowMs(), openingMap = openingsCache,
        )
        publish()
        engine.preload()
        markOthersAbandoned(id)
        autosave()
        maybeThink()
    }

    override suspend fun resumeLast(): Boolean {
        val sg = withContext(ioDispatcher) { store.latestActiveGame() } ?: return false
        if (session?.id == sg.id) {
            publish(); engine.preload(); maybeThink(); return true
        }
        thinking?.cancel(); thinking = null
        finalizeSession(abandoned = true)
        val g = Game()
        try {
            for (r in sg.moves) g.play(Move.parseUci(r.uci))
        } catch (e: Exception) {
            _events.tryEmit(GameEvent.Error("存档损坏，无法恢复这盘棋"))
            return false
        }
        val rating = cachedRating
        lastOpponentName = sg.opponent.name
        session = Session(
            id = sg.id, game = g, config = sg.config, human = sg.humanColor, opponent = sg.opponent,
            personality = sg.personality,
            playerElo = rating.rating, playerGames = rating.games,
            records = sg.moves.toMutableList(), createdAt = sg.createdAt,
            undoCount = sg.undoCount, lastDrawOfferPly = sg.lastDrawOfferPly,
            openingMap = openingsCache,
        )
        // 轮到电脑且引擎未就绪时 publish 自动给 LOADING，就绪后 thinkOnce 再发真正的阶段
        thinkFailed = false
        publish()
        engine.preload()
        maybeThink()
        return true
    }

    // ---------- 走子 / 悔棋 / 结束 ----------

    override fun play(uci: String) {
        val s = session
        val st = _state.value
        val move = runCatching { Move.parseUci(uci) }.getOrNull()
        if (s == null || st?.phase != Phase.HUMAN_TO_MOVE || move == null || !s.game.current.isLegal(move)) {
            _events.tryEmit(GameEvent.IllegalMove)
            return
        }
        applyMove(move, byHuman = true, thinkMs = 0)
        maybeThink()
    }

    override fun undo() {
        thinking?.cancel(); thinking = null
        val s = session ?: return
        if (s.game.moves.isEmpty()) return
        val wasOver = s.game.result != GameResult.ONGOING
        do {
            s.game.undo()
            s.records.removeAt(s.records.lastIndex)
        } while (s.game.moves.isNotEmpty() && s.game.current.sideToMove != s.human)
        s.undoCount++
        if (wasOver && s.rated) {
            val before = s.ratingBefore
            s.rated = false; s.ratingDelta = 0; s.ratingBefore = -1
            scope.launch(ioDispatcher) { cachedRating = store.revertGameResult(before) }
        }
        thinkFailed = false
        publish()
        autosave()
        maybeThink()
    }

    override fun resign() {
        thinking?.cancel(); thinking = null
        val s = session ?: return
        if (s.game.result != GameResult.ONGOING) return
        s.game.resign(s.human)
        publish()
        onGameEnd()
        autosave()
    }

    override fun offerDraw() {
        val s = session ?: return
        if (s.game.result != GameResult.ONGOING) {
            _events.tryEmit(GameEvent.DrawOfferAnswered(false))
            return
        }
        val ply = s.game.moves.size
        val sinceLast = if (s.lastDrawOfferPly >= 0) ply - s.lastDrawOfferPly else null
        s.lastDrawOfferPly = ply
        scope.launch {
            if (!engine.awaitReady()) {
                _events.tryEmit(GameEvent.DrawOfferAnswered(false))
                return@launch
            }
            val res = try {
                withContext(inferenceDispatcher) {
                    val legal = s.game.current.legalMoves().map { it.uci() }
                    val compTurn = s.game.current.sideToMove != s.human
                    // Maia 的 WDL 是轮走方视角：轮到谁就把谁设为 selfElo
                    engine.predict(
                        s.historyFens(), legal,
                        if (compTurn) s.opponent.elo else s.playerElo,
                        if (compTurn) s.playerElo else s.opponent.elo,
                    )
                }
            } catch (e: Exception) {
                _events.tryEmit(GameEvent.Error("评估局面失败，提和没有送出"))
                return@launch
            }
            if (s.game.result != GameResult.ONGOING) {
                _events.tryEmit(GameEvent.DrawOfferAnswered(false))
                return@launch
            }
            val compTurn = s.game.current.sideToMove != s.human
            val eComputer = if (compTurn) res.win + 0.5 * res.draw else res.loss + 0.5 * res.draw
            if (brain.shouldAcceptDraw(eComputer, ply, sinceLast)) {
                thinking?.cancel(); thinking = null
                s.game.agreeDraw()
                publish()
                _events.tryEmit(GameEvent.DrawOfferAnswered(true))
                onGameEnd()
                autosave()
            } else {
                _events.tryEmit(GameEvent.DrawOfferAnswered(false))
            }
        }
    }

    override fun exportPgn(): String {
        val s = session ?: return ""
        val humanName = "你"
        val compName = "${s.opponent.name} (${s.opponent.elo})"
        val date = SimpleDateFormat("yyyy.MM.dd", Locale.US).format(Date(nowMs()))
        return s.game.toPgn(
            linkedMapOf(
                "Event" to "Chessy",
                "Site" to "Chessy (Android)",
                "Date" to date,
                "White" to if (s.human == Color.WHITE) humanName else compName,
                "Black" to if (s.human == Color.BLACK) humanName else compName,
                "WhiteElo" to (if (s.human == Color.WHITE) s.playerElo else s.opponent.elo).toString(),
                "BlackElo" to (if (s.human == Color.BLACK) s.playerElo else s.opponent.elo).toString(),
            ),
        )
    }

    // ---------- 前后台 ----------

    override fun onAppBackground() {
        thinking?.cancel(); thinking = null
        engine.onAppBackground()
        autosave()
    }

    override fun onAppForeground() {
        engine.onAppForeground()
        // 轮到电脑但没人想（被取消或上次失败）→ 重新想，重新抽样、重新算思考时间
        val s = session ?: return
        if (s.game.result == GameResult.ONGOING && s.game.current.sideToMove != s.human &&
            thinking?.isActive != true
        ) {
            thinkFailed = false
            maybeThink()
        }
    }

    // ---------- 内部 ----------

    private fun nextGameId(): Long {
        val id = maxOf(nowMs(), lastGameId + 1)
        lastGameId = id
        return id
    }

    private fun maybeThink() {
        val s = session ?: return
        if (s.game.result != GameResult.ONGOING) return
        if (s.game.current.sideToMove == s.human) return
        if (thinking?.isActive == true) return
        if (_state.value?.phase != Phase.OPPONENT_THINKING) publish()
        thinking = scope.launch { thinkOnce(s) }
    }

    private suspend fun thinkOnce(s: Session) {
        val startMs = nowMs()
        val ready = try { engine.awaitReady() } catch (_: Exception) { false }
        if (!ready) {
            thinkFailed = true
            _events.tryEmit(GameEvent.Error("引擎还没准备好，回到前台会自动重试"))
            return
        }
        // 引擎就绪：阶段从 LOADING 换成真正的"电脑思考中"
        publish()
        try {
            val pos = s.game.current
            val legal = pos.legalMoves()
            if (legal.isEmpty()) return
            val choice = withContext(inferenceDispatcher) {
                if (legal.size == 1) {
                    OpponentBrain.Choice(
                        legal[0].uci(),
                        (brain.thinkSeconds(null, 1, s.computerMoveCount(), s.opponent.elo) * 1000).toLong(),
                    )
                } else {
                    val res = engine.predict(
                        s.historyFens(), legal.map { it.uci() }, s.opponent.elo, s.playerElo,
                    )
                    brain.choose(
                        res, pos, s.personality, s.computerMoveCount(), s.gameUcis(),
                        s.openingMap, s.opponent.elo,
                    )
                }
            }
            val remaining = choice.thinkMs - (nowMs() - startMs)
            if (remaining > 0) delay(remaining)
            val mv = Move.parseUci(choice.uci)
            if (!s.game.current.isLegal(mv)) {
                thinkFailed = true
                _events.tryEmit(GameEvent.Error("电脑走了一步不合法的棋，回到前台会自动重试"))
                return
            }
            thinkFailed = false
            applyMove(mv, byHuman = false, thinkMs = choice.thinkMs)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            thinkFailed = true
            _events.tryEmit(GameEvent.Error("电脑思考时出错：${e.message ?: "未知错误"}，回到前台会自动重试"))
        }
    }

    private fun applyMove(move: Move, byHuman: Boolean, thinkMs: Long) {
        val s = session ?: return
        val before = s.game.current
        val san = before.san(move)
        s.game.play(move)
        s.records += MoveRecord(move.uci(), san, s.game.current.fen(), byHuman, thinkMs)
        publish()
        _events.tryEmit(
            GameEvent.MovePlayed(
                uci = move.uci(), san = san, byHuman = byHuman,
                capture = before.isCapture(move), castle = before.isCastle(move),
                promotion = move.promotion != null,
                check = s.game.current.isCheck(), mate = s.game.current.isCheckmate(),
            ),
        )
        if (s.game.result != GameResult.ONGOING) onGameEnd()
        autosave()
    }

    /** 终局结算：计分、开局记录、GameEnded 事件。调用前 publish 已做过。 */
    private fun onGameEnd() {
        val s = session ?: return
        // 人走了不到 4 步就认输的不计分；其余终局（将杀、认输、各种和棋）都计
        val humanMoves = s.records.count { it.byHuman }
        val ratable = !(s.game.endReason == EndReason.RESIGNATION && humanMoves < 4)
        if (ratable && !s.rated) {
            val score = when (s.game.result) {
                GameResult.DRAW -> 0.5
                GameResult.WHITE_WINS -> if (s.human == Color.WHITE) 1.0 else 0.0
                GameResult.BLACK_WINS -> if (s.human == Color.BLACK) 1.0 else 0.0
                GameResult.ONGOING -> 0.0
            }
            val (_, delta) = Rating.applyGame(s.playerElo, s.opponent.elo, score, s.playerGames)
            s.rated = true
            s.ratingDelta = delta
            s.ratingBefore = s.playerElo
            scope.launch(ioDispatcher) { cachedRating = store.applyGameResult(delta) }
        }
        persistOpenings(s)
        _events.tryEmit(GameEvent.GameEnded(s.game.result, s.game.endReason))
    }

    /** 这局电脑前 4 步的（局面键 → 着法）写入防重复表（每局只写一次）。 */
    private fun persistOpenings(s: Session) {
        if (s.openingsPersisted) return
        s.openingsPersisted = true
        val out = ArrayList<Pair<String, String>>()
        var compMoves = 0
        s.game.moves.forEachIndexed { i, m ->
            if (compMoves >= 4) return@forEachIndexed
            if (s.game.positions[i].sideToMove != s.human) {
                out += s.game.positions[i].positionKey() to m.uci()
                compMoves++
            }
        }
        if (out.isEmpty()) return
        scope.launch(ioDispatcher) {
            store.appendOpeningRecords(out)
            openingsCache = store.openingRecords().groupBy({ it.first }, { it.second })
        }
    }

    /**
     * 开新局 / 恢复别的局之前收尾当前局：电脑走过的开局记入防重复表（每局只写一次，
     * 下完的还是中途放弃的局都算"最近几局"），未结束的标放弃。
     */
    private fun finalizeSession(abandoned: Boolean) {
        val s = session ?: return
        if (!s.openingsPersisted) persistOpenings(s)
        if (abandoned && s.game.result == GameResult.ONGOING) {
            val snap = snapshot(s).copy(abandoned = true, updatedAt = nowMs())
            enqueueSave(snap)
        }
        session = null
    }

    private fun markOthersAbandoned(exceptId: Long) {
        enqueueOp { store.abandonOtherActiveGames(exceptId) }
    }

    private fun autosave() {
        val s = session ?: return
        enqueueSave(snapshot(s))
    }

    /** 存档写操作按调用顺序串行执行，避免并发写出旧快照盖掉新快照。 */
    private fun enqueueSave(snap: StoredGame) = enqueueOp { store.saveGame(snap) }

    private fun enqueueOp(op: suspend () -> Unit) {
        val prev = saveChain
        saveChain = scope.launch(ioDispatcher) {
            prev?.join()
            try { op() } catch (_: Exception) { /* 存档失败不打扰下棋 */ }
        }
    }

    private fun snapshot(s: Session) = StoredGame(
        id = s.id,
        createdAt = s.createdAt,
        updatedAt = nowMs(),
        config = s.config,
        humanColor = s.human,
        opponent = s.opponent,
        personality = s.personality,
        moves = s.records.toList(),
        result = s.game.result,
        endReason = s.game.endReason,
        rated = s.rated,
        ratingDelta = s.ratingDelta,
        ratingBefore = s.ratingBefore,
        undoCount = s.undoCount,
        lastDrawOfferPly = s.lastDrawOfferPly,
        abandoned = false,
    )

    private fun publish() {
        val s = session ?: run { _state.value = null; return }
        val p = s.game.current
        val over = s.game.result != GameResult.ONGOING
        val phase = when {
            over -> Phase.GAME_OVER
            // 轮到电脑但引擎还没就绪 → LOADING（引擎好了 thinkOnce 会再发一次真正的阶段）
            p.sideToMove != s.human && !engine.isReady -> Phase.LOADING
            p.sideToMove == s.human -> Phase.HUMAN_TO_MOVE
            else -> Phase.OPPONENT_THINKING
        }
        val legal = if (phase == Phase.HUMAN_TO_MOVE) {
            p.legalMoves().groupBy({ it.from.name }, { it.uci() })
        } else {
            emptyMap()
        }
        val (byWhite, byBlack) = captured(s.game)
        _state.value = GameUiState(
            gameId = s.id,
            fen = p.fen(),
            humanColor = s.human,
            sideToMove = p.sideToMove,
            phase = phase,
            moves = s.records.toList(),
            lastMove = s.game.moves.lastOrNull()?.uci(),
            checkSquare = if (p.isCheck()) p.kingSquare(p.sideToMove).name else null,
            legalMoves = legal,
            opponent = s.opponent,
            result = s.game.result,
            endReason = if (over) s.game.endReason else EndReason.NONE,
            capturedByWhite = byWhite,
            capturedByBlack = byBlack,
            materialDiff = byWhite.sumOf(::value) - byBlack.sumOf(::value),
            canUndo = s.game.moves.isNotEmpty(),
            config = s.config,
        )
    }

    private fun captured(g: Game): Pair<List<PieceType>, List<PieceType>> {
        val w = mutableListOf<PieceType>(); val b = mutableListOf<PieceType>()
        g.moves.forEachIndexed { i, m ->
            val pos: Position = g.positions[i]
            if (pos.isCapture(m)) {
                val victim = if (pos.isEnPassant(m)) PieceType.PAWN else pos.pieceAt(m.to)!!.type
                if (pos.sideToMove == Color.WHITE) w += victim else b += victim
            }
        }
        return w to b
    }

    private fun value(t: PieceType) = when (t) {
        PieceType.PAWN -> 1; PieceType.KNIGHT, PieceType.BISHOP -> 3
        PieceType.ROOK -> 5; PieceType.QUEEN -> 9; PieceType.KING -> 0
    }
}
