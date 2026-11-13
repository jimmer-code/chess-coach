package app.chessy.practice

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.Position
import app.chessy.data.OpeningDrillProgress
import app.chessy.data.OpeningDrillStore
import app.chessy.game.BubbleTone
import app.chessy.openings.OpeningLine
import app.chessy.openings.OpeningTree
import app.chessy.puzzles.OpeningDrill
import app.chessy.puzzles.OpeningDrillTurn
import app.chessy.puzzles.OpeningJudged
import app.chessy.puzzles.OpeningSubmit
import app.chessy.puzzles.ReviewSchedule
import app.chessy.puzzles.ReviewStep
import app.chessy.ui.board.BoardArrow
import app.chessy.ui.board.BoardOverlay
import app.chessy.ui.board.MarkKind
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

interface OpeningDrillMaia {
    suspend fun weights(positionKey: String, candidates: List<String>, rating: Int): Map<String, Double>
}

data class OpeningJudgeResult(val answerWin: Double, val playedWin: Double, val penaltyMove: String? = null)

interface OpeningDrillJudger {
    suspend fun judge(positionKey: String, answer: String, played: String): OpeningJudgeResult?
}

data class OpeningRouteProgress(
    val line: OpeningLine,
    val stage: Int = -1,
    val dueAt: Long = 0L,
    val runs: Int = 0,
    val cleanRuns: Int = 0,
    val lastAt: Long = 0L,
    val mastered: Boolean = false,
) {
    val due: Boolean get() = !mastered && runs > 0 && dueAt <= System.currentTimeMillis()
}

data class OpeningDrillHome(
    val loading: Boolean = true,
    val dueCount: Int = 0,
    val trainedCount: Int = 0,
    val routes: List<OpeningRouteProgress> = emptyList(),
)

enum class OpeningDrillStatus { LOADING, OPPONENT, YOUR_TURN, THINKING, SOFT_MISS, WRONG, FINISHED, EMPTY }

data class OpeningDrillResult(
    val wrongMoves: Int,
    val clean: Boolean,
    val nextDueAt: Long?,
    val mastered: Boolean,
)

data class OpeningDrillUiState(
    val status: OpeningDrillStatus = OpeningDrillStatus.LOADING,
    val routeId: String? = null,
    val routeName: String = "",
    val openingName: String = "",
    val eco: String = "",
    val side: Color = Color.WHITE,
    val step: Int = 0,
    val fen: String = Position.START.fen(),
    val lastMove: String? = null,
    val flipped: Boolean = false,
    val legalMoves: Map<String, List<String>> = emptyMap(),
    val overlay: BoardOverlay = BoardOverlay.NONE,
    val bubble: PracticeBubble? = null,
    val result: OpeningDrillResult? = null,
    val cardSummary: String? = null,
    val cardIdeas: List<String> = emptyList(),
    val cardTraps: List<String> = emptyList(),
)

sealed interface OpeningDrillEvent {
    data object Moved : OpeningDrillEvent
    data object Wrong : OpeningDrillEvent
    data object Finished : OpeningDrillEvent
    data object Illegal : OpeningDrillEvent
    data class Error(val message: String) : OpeningDrillEvent
}

interface OpeningDrillController {
    val home: StateFlow<OpeningDrillHome>
    val state: StateFlow<OpeningDrillUiState>
    val events: SharedFlow<OpeningDrillEvent>
    fun refreshHome()
    fun start(routeId: String)
    fun play(uci: String)
    fun hint()
    fun showCommonMove()
    fun retry()
    fun replay()
    fun leave()
}

/** 真实 P2 控制器，Maia 和 Stockfish 都通过可替换接口注入。 */
class RealOpeningDrillController(
    private val tree: OpeningTree? = null,
    private val store: OpeningDrillStore,
    private val maia: OpeningDrillMaia,
    private val judger: OpeningDrillJudger,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val replyMs: Long = 500,
) : OpeningDrillController {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val _home = MutableStateFlow(OpeningDrillHome())
    override val home: StateFlow<OpeningDrillHome> = _home
    private val _state = MutableStateFlow(OpeningDrillUiState())
    override val state: StateFlow<OpeningDrillUiState> = _state
    private val _events = MutableSharedFlow<OpeningDrillEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<OpeningDrillEvent> = _events

    private var job: Job? = null
    private var drill: OpeningDrill? = null
    private var line: OpeningLine? = null
    private var pos = Position.START
    private var pending: OpeningSubmit.NeedsJudge? = null
    private var pendingFen: String? = null
    private var profiles: MutableMap<String, OpeningRouteProgress> = LinkedHashMap()
    private val cachedWeights = ConcurrentHashMap<String, Map<String, Double>>()
    private var rating = 800
    private var loadedTree: OpeningTree? = tree

    private suspend fun ensureTree(): OpeningTree {
        loadedTree?.let { return it }
        return withContext(ioDispatcher) { OpeningTree.load() }.also { loadedTree = it }
    }

    override fun refreshHome() {
        scope.launch {
            val tree = ensureTree()
            val saved = withContext(ioDispatcher) { store.allOpeningDrills() }.associateBy { it.routeId }
            profiles = tree.lines().associate { route ->
                val old = saved[route.id]
                route.id to OpeningRouteProgress(
                    route,
                    old?.stage ?: -1,
                    old?.dueAt ?: 0L,
                    old?.runs ?: 0,
                    old?.cleanRuns ?: 0,
                    old?.lastAt ?: 0L,
                    old?.mastered ?: false,
                )
            }.toMutableMap()
            publishHome()
        }
    }

    override fun start(routeId: String) {
        job?.cancel()
        job = scope.launch {
            val tree = ensureTree()
            val route = tree.line(routeId) ?: run {
                _state.value = OpeningDrillUiState(status = OpeningDrillStatus.EMPTY)
                return@launch
            }
            line = route
            drill = OpeningDrill(route, tree)
            pos = Position.START
            pending = null
            pendingFen = null
            _state.value = OpeningDrillUiState(
                status = OpeningDrillStatus.LOADING,
                routeId = route.id,
                routeName = route.nameZh,
                eco = route.eco,
                side = route.side,
                flipped = route.side == Color.BLACK,
                fen = pos.fen(),
            )
            advanceOpponent()
        }
    }

    override fun play(uci: String) {
        val d = drill ?: return
        if (_state.value.status != OpeningDrillStatus.YOUR_TURN) {
            _events.tryEmit(OpeningDrillEvent.Illegal)
            return
        }
        if (uci !in pos.legalMoves().map { it.uci() }) {
            _events.tryEmit(OpeningDrillEvent.Illegal)
            return
        }
        val result = d.play(uci)
        when (result) {
            OpeningSubmit.Illegal -> _events.tryEmit(OpeningDrillEvent.Illegal)
            is OpeningSubmit.Correct -> {
                apply(uci)
                if (result.finished) job = scope.launch { finish() }
                else job = scope.launch { advanceOpponent() }
            }
            is OpeningSubmit.NeedsJudge -> {
                pending = result
                pendingFen = pos.fen()
                apply(uci)
                _state.value = _state.value.copy(status = OpeningDrillStatus.THINKING, legalMoves = emptyMap())
                job = scope.launch {
                    val judged = withContext(ioDispatcher) { judger.judge(result.positionKey, result.answer, result.played) }
                    onJudged(result, judged)
                }
            }
        }
    }

    override fun hint() {
        val d = drill ?: return
        if (_state.value.status != OpeningDrillStatus.YOUR_TURN) return
        val move = d.hint() ?: return
        val parsed = runCatching { Move.parseUci(move) }.getOrNull() ?: return
        _state.value = _state.value.copy(
            status = OpeningDrillStatus.WRONG,
            overlay = BoardOverlay(arrows = listOf(BoardArrow(parsed.from.name, parsed.to.name, MarkKind.HINT))),
            bubble = PracticeBubble("常见走法是 ${san(move)}，再走一次", BubbleTone.WARN),
            legalMoves = emptyMap(),
        )
    }

    override fun showCommonMove() {
        val d = drill ?: return
        if (_state.value.status != OpeningDrillStatus.YOUR_TURN) return
        val move = d.hint() ?: return
        when (val result = d.play(move)) {
            is OpeningSubmit.Correct -> {
                apply(move)
                if (result.finished) job = scope.launch { finish() } else job = scope.launch { advanceOpponent() }
            }
            else -> Unit
        }
    }

    override fun retry() {
        if (_state.value.status != OpeningDrillStatus.WRONG && _state.value.status != OpeningDrillStatus.SOFT_MISS) return
        drill?.retry()
        pending = null
        pendingFen = null
        sync()
        publishTurn(PracticeBubble("再走一次", BubbleTone.INFO))
    }

    override fun replay() {
        val id = _state.value.routeId ?: return
        start(id)
    }

    override fun leave() {
        job?.cancel()
        job = null
        pending = null
        drill = null
    }

    private suspend fun advanceOpponent() {
        val d = drill ?: return
        while (d.turn() == OpeningDrillTurn.OPPONENT) {
            val candidates = d.opponentCandidates()
            if (candidates.isEmpty()) break
            _state.value = _state.value.copy(status = OpeningDrillStatus.OPPONENT, legalMoves = emptyMap())
            delay(replyMs)
            val key = d.state.positionKey
            val weights = cachedWeights[key] ?: runCatching {
                maia.weights(key, candidates.map { it.uci }, rating)
            }.getOrDefault(emptyMap()).also { cachedWeights[key] = it }
            val move = d.chooseOpponent(candidates.map { it.copy(weight = weights[it.uci] ?: 0.0) }) ?: break
            if (!d.opponentMove(move)) break
            apply(move)
        }
        if (d.isFinished()) finish() else publishTurn()
    }

    private fun onJudged(request: OpeningSubmit.NeedsJudge, result: OpeningJudgeResult?) {
        if (pending !== request) return
        pending = null
        val diff = result?.let { it.answerWin - it.playedWin } ?: 1.0
        when (val judged = drill!!.resolve(request, diff, result?.penaltyMove)) {
            OpeningJudged.SoftMiss -> {
                _state.value = _state.value.copy(
                    status = OpeningDrillStatus.SOFT_MISS,
                    overlay = BoardOverlay.NONE,
                    bubble = PracticeBubble("能走，但不是这个开局的下法，常见的是 ${sanAt(pendingFen, request.answer)}", BubbleTone.INFO),
                    legalMoves = emptyMap(),
                )
            }
            is OpeningJudged.Wrong -> {
                val arrow = judged.penaltyMove?.let { runCatching { Move.parseUci(it) }.getOrNull() }
                _events.tryEmit(OpeningDrillEvent.Wrong)
                _state.value = _state.value.copy(
                    status = OpeningDrillStatus.WRONG,
                    overlay = arrow?.let { BoardOverlay(arrows = listOf(BoardArrow(it.from.name, it.to.name, MarkKind.THREAT))) }
                        ?: BoardOverlay.NONE,
                    bubble = PracticeBubble("不对。开局里常见的是 ${sanAt(pendingFen, request.answer)}，再走一次", BubbleTone.WARN),
                    legalMoves = emptyMap(),
                )
            }
        }
    }

    private suspend fun finish() {
        val route = line ?: return
        val d = drill ?: return
        val now = nowMs()
        val old = profiles[route.id]
        val clean = !d.state.failed && d.state.wrongMoves == 0
        val next = if (!clean) ReviewSchedule.firstFail(now)
        else if (old == null || old.runs == 0) ReviewStep(1, now + 3L * 86_400_000L)
        else ReviewSchedule.afterReview(ReviewStep(old.stage.coerceAtLeast(0), old.dueAt), true, now)
        val progress = OpeningDrillProgress(
            routeId = route.id,
            stage = next?.stage ?: 3,
            dueAt = next?.dueAtMs ?: Long.MAX_VALUE,
            runs = (old?.runs ?: 0) + 1,
            cleanRuns = (old?.cleanRuns ?: 0) + if (clean) 1 else 0,
            lastAt = now,
            mastered = next == null,
        )
        withContext(NonCancellable + ioDispatcher) { store.saveOpeningDrill(progress) }
        profiles[route.id] = OpeningRouteProgress(route, progress.stage, progress.dueAt, progress.runs, progress.cleanRuns, progress.lastAt, progress.mastered)
        _events.tryEmit(OpeningDrillEvent.Finished)
        _state.value = _state.value.copy(
            status = OpeningDrillStatus.FINISHED,
            legalMoves = emptyMap(),
            result = OpeningDrillResult(d.state.wrongMoves, clean, next?.dueAtMs, progress.mastered),
            cardSummary = route.card.summary,
            cardIdeas = route.card.ideas,
            cardTraps = route.card.traps,
            bubble = PracticeBubble(if (clean) "漂亮，一次不错" else "练完了，再来一次会更牢", if (clean) BubbleTone.PRAISE else BubbleTone.INFO),
        )
        publishHome()
    }

    private fun publishTurn(bubble: PracticeBubble? = null) {
        val route = line ?: return
        _state.value = _state.value.copy(
            status = OpeningDrillStatus.YOUR_TURN,
            routeName = route.nameZh,
            openingName = currentOpeningName(),
            step = (drill?.state?.routeIndex ?: 0) + 1,
            legalMoves = pos.legalMoves().groupBy({ it.from.name }, { it.uci() }),
            overlay = BoardOverlay.NONE,
            bubble = bubble,
            fen = pos.fen(),
            lastMove = _state.value.lastMove,
        )
    }

    private fun apply(uci: String) {
        val m = Move.parseUci(uci)
        pos = pos.play(m)
        _events.tryEmit(OpeningDrillEvent.Moved)
        _state.value = _state.value.copy(fen = pos.fen(), lastMove = uci, openingName = currentOpeningName())
    }

    private fun sync() {
        val d = drill ?: return
        pos = Position.fromFen(d.state.positionKey + " 0 1")
        _state.value = _state.value.copy(fen = pos.fen(), lastMove = null, overlay = BoardOverlay.NONE)
    }

    private fun currentOpeningName(): String {
        val info = app.chessy.openings.OpeningBook.lookup(drill?.state?.positionKey ?: return "")
        return info?.let { listOfNotNull(it.nameZh, it.variationZh).joinToString(" · ") } ?: ""
    }

    private fun san(uci: String): String = runCatching { pos.san(Move.parseUci(uci)) }.getOrDefault(uci)

    private fun sanAt(fen: String?, uci: String): String = runCatching {
        Position.fromFen(fen ?: pos.fen()).san(Move.parseUci(uci))
    }.getOrDefault(uci)

    private fun publishHome() {
        val all = profiles.values.sortedWith(compareBy<OpeningRouteProgress> { !isDue(it) }.thenBy { it.line.familyZh }.thenBy { it.line.nameZh })
        _home.value = OpeningDrillHome(false, all.count(::isDue), all.count { it.runs > 0 }, all)
    }

    private fun isDue(p: OpeningRouteProgress): Boolean = !p.mastered && p.runs > 0 && p.dueAt <= nowMs()
}

/** 无引擎时的保守 Maia，供预览和界面测试复用。 */
class AverageOpeningDrillMaia : OpeningDrillMaia {
    override suspend fun weights(positionKey: String, candidates: List<String>, rating: Int): Map<String, Double> =
        candidates.associateWith { 1.0 }
}

class NoopOpeningDrillJudger : OpeningDrillJudger {
    override suspend fun judge(positionKey: String, answer: String, played: String): OpeningJudgeResult? = null
}
