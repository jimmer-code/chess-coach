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

enum class OpeningDrillStatus { LOADING, OPPONENT, YOUR_TURN, FINISHED, EMPTY }

data class OpeningDrillResult(
    val wrongMoves: Int,
    val clean: Boolean,
    val nextDueAt: Long?,
    val mastered: Boolean,
    /** 这次是"跟着箭头走"的学习遍：不计分、不排复习。 */
    val learn: Boolean = false,
)

/** 练完后"下一条"按钮要去的路线。 */
data class NextRoute(val id: String, val name: String, val due: Boolean)

data class OpeningDrillUiState(
    val status: OpeningDrillStatus = OpeningDrillStatus.LOADING,
    val routeId: String? = null,
    val routeName: String = "",
    val openingName: String = "",
    val eco: String = "",
    val side: Color = Color.WHITE,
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
    /** 学习遍：每步都画出该走的箭头，走别的弹回、不计错。没练过的路线默认先走学习遍。 */
    val learn: Boolean = false,
    /** 这次已经走过的着法（SAN），从第一步起。 */
    val moves: List<String> = emptyList(),
    /** 路线段：你要走几步、走了几步。走完路线段后进入延伸段。 */
    val routeDone: Int = 0,
    val routeTotal: Int = 0,
    val extensionDone: Int = 0,
    val extensionMax: Int = 0,
    /** 凭记忆走时到现在错了几步（同一局面只算一次）。 */
    val wrongSoFar: Int = 0,
    val checkSquare: String? = null,
    val next: NextRoute? = null,
) {
    val inExtension: Boolean get() = routeTotal > 0 && routeDone >= routeTotal
}

sealed interface OpeningDrillEvent {
    data class Moved(val capture: Boolean, val check: Boolean, val castle: Boolean, val promotion: Boolean) : OpeningDrillEvent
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
    /** learn = null：没练过的路线先走学习遍，练过的直接凭记忆走。 */
    fun start(routeId: String, learn: Boolean? = null)
    fun play(uci: String)
    /** 凭记忆走时画出该走的那步，记一次错。 */
    fun hint()
    fun leave()
}

/**
 * 真实 P2 控制器（PLAN ⑧ P2）。Maia 和 Stockfish 都通过可替换接口注入。
 *
 * 走错不再停下来等判题、也不用按"再走一次"：棋子立刻弹回，画出该走的箭头，记一次错；
 * Stockfish 只在后台补一句"你那步也能下 / 那步会被怎么惩罚"。
 */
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
    private var judgeJob: Job? = null
    private var drill: OpeningDrill? = null
    private var line: OpeningLine? = null
    private var pos = Position.START
    private var profiles: MutableMap<String, OpeningRouteProgress> = LinkedHashMap()
    private val cachedWeights = ConcurrentHashMap<String, Map<String, Double>>()
    private var rating = 800
    private val history = ArrayList<String>()
    private var loadedTree: OpeningTree? = tree

    private suspend fun ensureTree(): OpeningTree {
        loadedTree?.let { return it }
        return withContext(ioDispatcher) { OpeningTree.load() }.also { loadedTree = it }
    }

    override fun refreshHome() {
        scope.launch {
            loadProfiles(ensureTree())
            publishHome()
        }
    }

    private suspend fun loadProfiles(tree: OpeningTree) {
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
    }

    override fun start(routeId: String, learn: Boolean?) {
        job?.cancel()
        judgeJob?.cancel()
        job = scope.launch {
            val tree = ensureTree()
            val route = tree.line(routeId) ?: run {
                _state.value = OpeningDrillUiState(status = OpeningDrillStatus.EMPTY)
                return@launch
            }
            if (profiles.isEmpty()) loadProfiles(tree)
            val learnMode = learn ?: ((profiles[route.id]?.runs ?: 0) == 0)
            line = route
            val d = OpeningDrill(route, tree)
            drill = d
            pos = Position.START
            history.clear()
            _state.value = OpeningDrillUiState(
                status = OpeningDrillStatus.LOADING,
                routeId = route.id,
                routeName = route.nameZh,
                openingName = route.nameZh,
                eco = route.eco,
                side = route.side,
                flipped = route.side == Color.BLACK,
                fen = pos.fen(),
                learn = learnMode,
                routeTotal = d.yourRouteMoves(),
                extensionMax = d.maxExtension,
                cardSummary = route.card.summary,
                cardIdeas = route.card.ideas,
                cardTraps = route.card.traps,
            )
            prewarm(route, tree)
            advanceOpponent()
        }
    }

    private suspend fun maiaWeights(key: String, candidates: List<String>): Map<String, Double> =
        cachedWeights[key] ?: runCatching { maia.weights(key, candidates, rating) }
            .getOrDefault(emptyMap()).also { cachedWeights[key] = it }

    /** 后台先算好路线终点的 Maia 概率（延伸段对方的第一步要用），顺便把模型加载起来。 */
    private fun prewarm(route: OpeningLine, tree: OpeningTree) {
        if (cachedWeights.containsKey(route.id)) return
        val candidates = tree.subtree(route).children[route.id]?.keys?.toList().orEmpty()
        if (candidates.size < 2 || route.side == sideToMove(route.id)) return
        scope.launch(ioDispatcher) { maiaWeights(route.id, candidates) }
    }

    private fun sideToMove(key: String): Color = if (key.split(' ').getOrNull(1) == "b") Color.BLACK else Color.WHITE

    override fun play(uci: String) {
        val d = drill ?: return
        if (_state.value.status != OpeningDrillStatus.YOUR_TURN || uci !in pos.legalMoves().map { it.uci() }) {
            _events.tryEmit(OpeningDrillEvent.Illegal)
            return
        }
        judgeJob?.cancel()
        if (!d.isBookMove(uci)) {
            onMiss(d, uci)
            return
        }
        when (val result = d.play(uci)) {
            is OpeningSubmit.Correct -> {
                apply(uci)
                job = scope.launch { if (result.finished) finish() else advanceOpponent() }
            }
            // isBookMove 已经挡掉库外着法，这里不会走到
            else -> onMiss(d, uci)
        }
    }

    /** 走了别的：棋子不动（界面上就是弹回去），画出该走的那步；凭记忆走时记一次错，后台再补一句评价。 */
    private fun onMiss(d: OpeningDrill, played: String) {
        val learn = _state.value.learn
        val answer = (if (learn) d.expectedMove() else d.miss()) ?: return
        val playedSan = san(played)
        val answerSan = san(answer)
        _events.tryEmit(if (learn) OpeningDrillEvent.Illegal else OpeningDrillEvent.Wrong)
        publishTurn(
            PracticeBubble(
                if (learn) "这一步走 $answerSan，跟着箭头走" else "这条路线走 $answerSan（你走了 $playedSan）",
                if (learn) BubbleTone.INFO else BubbleTone.WARN,
            ),
            arrow = answer,
        )
        if (learn) return
        val key = d.state.positionKey
        val fenBefore = pos.fen()
        judgeJob = scope.launch {
            val judged = runCatching { withContext(ioDispatcher) { judger.judge(key, answer, played) } }.getOrNull() ?: return@launch
            // 用户已经照着箭头走了就不再改气泡
            if (drill !== d || d.state.positionKey != key || _state.value.status != OpeningDrillStatus.YOUR_TURN) return@launch
            val diff = judged.answerWin - judged.playedWin
            val text = if (diff <= OpeningDrill.SOFT_MISS_TOLERANCE) {
                "$playedSan 也能下，只是不是这条路线。这里走 $answerSan"
            } else {
                val punish = judged.penaltyMove?.let { pm ->
                    runCatching {
                        val after = Position.fromFen(fenBefore).play(Move.parseUci(played))
                        after.san(Move.parseUci(pm))
                    }.getOrNull()
                }
                if (punish != null) "$playedSan 不好，对方可以走 $punish。这里走 $answerSan"
                else "$playedSan 不好。这里走 $answerSan"
            }
            _state.value = _state.value.copy(bubble = PracticeBubble(text, BubbleTone.WARN))
        }
    }

    override fun hint() {
        val d = drill ?: return
        if (_state.value.status != OpeningDrillStatus.YOUR_TURN || _state.value.learn) return
        val move = d.hint() ?: return
        publishTurn(PracticeBubble("走 ${san(move)}，照着箭头走", BubbleTone.INFO), arrow = move)
    }

    override fun leave() {
        job?.cancel()
        judgeJob?.cancel()
        job = null
        drill = null
    }

    private suspend fun advanceOpponent() {
        val d = drill ?: return
        while (d.turn() == OpeningDrillTurn.OPPONENT) {
            val candidates = d.opponentCandidates()
            if (candidates.isEmpty()) break
            _state.value = _state.value.copy(status = OpeningDrillStatus.OPPONENT, legalMoves = emptyMap(), overlay = BoardOverlay.NONE)
            delay(replyMs)
            val key = d.state.positionKey
            // 只有一个候选（路线段）就不用问 Maia——冷启动加载模型要 1 秒多。
            // 有多个候选时固定走 Maia 概率最高的那步：学习遍和凭记忆走看到同一条线，复习才有意义。
            val move = if (candidates.size == 1) candidates.single().uci else {
                val weights = maiaWeights(key, candidates.map { it.uci })
                candidates.maxByOrNull { weights[it.uci] ?: 0.0 }?.uci
            } ?: break
            if (!d.opponentMove(move)) break
            apply(move)
        }
        if (d.isFinished()) finish() else publishTurn()
    }

    private suspend fun finish() {
        val route = line ?: return
        val d = drill ?: return
        val base = _state.value.copy(
            status = OpeningDrillStatus.FINISHED,
            legalMoves = emptyMap(),
            overlay = BoardOverlay.NONE,
            extensionDone = d.state.extensionMoves,
            routeDone = d.yourRouteMovesDone(),
            wrongSoFar = d.state.wrongMoves,
        )
        if (base.learn) {
            _events.tryEmit(OpeningDrillEvent.Finished)
            _state.value = base.copy(
                result = OpeningDrillResult(0, clean = true, nextDueAt = null, mastered = false, learn = true),
                bubble = PracticeBubble("看完一遍了。现在不看箭头，凭记忆走一遍", BubbleTone.PRAISE),
                next = null,
            )
            return
        }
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
        _state.value = base.copy(
            result = OpeningDrillResult(d.state.wrongMoves, clean, next?.dueAtMs, progress.mastered),
            bubble = PracticeBubble(if (clean) "漂亮，一步没错" else "练完了，明天再来一次会更牢", if (clean) BubbleTone.PRAISE else BubbleTone.INFO),
            next = nextRoute(route.id),
        )
        publishHome()
    }

    /** 下一条：先到期的，再按排列顺序第一条没练过的。 */
    private fun nextRoute(currentId: String): NextRoute? {
        val all = profiles.values.toList()
        val pick = all.filter { it.line.id != currentId && isDue(it) }.minByOrNull { it.dueAt }
            ?: all.firstOrNull { it.line.id != currentId && it.runs == 0 }
            ?: return null
        return NextRoute(pick.line.id, pick.line.nameZh, isDue(pick))
    }

    private fun publishTurn(bubble: PracticeBubble? = null, arrow: String? = null) {
        val route = line ?: return
        val d = drill ?: return
        val shown = arrow ?: if (_state.value.learn) d.expectedMove() else null
        _state.value = _state.value.copy(
            status = OpeningDrillStatus.YOUR_TURN,
            routeName = route.nameZh,
            openingName = currentOpeningName(),
            legalMoves = pos.legalMoves().groupBy({ it.from.name }, { it.uci() }),
            overlay = shown?.let(::arrowOverlay) ?: BoardOverlay.NONE,
            bubble = bubble ?: if (_state.value.learn) d.expectedMove()?.let { PracticeBubble("跟着箭头走：${san(it)}", BubbleTone.INFO) } else null,
            fen = pos.fen(),
            routeDone = d.yourRouteMovesDone(),
            extensionDone = d.state.extensionMoves,
            wrongSoFar = d.state.wrongMoves,
            checkSquare = checkSquare(),
        )
    }

    private fun arrowOverlay(uci: String): BoardOverlay {
        val m = runCatching { Move.parseUci(uci) }.getOrNull() ?: return BoardOverlay.NONE
        return BoardOverlay(arrows = listOf(BoardArrow(m.from.name, m.to.name, MarkKind.HINT)))
    }

    private fun apply(uci: String) {
        val m = Move.parseUci(uci)
        val capture = pos.isCapture(m)
        val sanText = runCatching { pos.san(m) }.getOrDefault(uci)
        pos = pos.play(m)
        history += sanText
        _events.tryEmit(OpeningDrillEvent.Moved(capture, pos.isCheck(), sanText.startsWith("O-O"), m.promotion != null))
        _state.value = _state.value.copy(
            fen = pos.fen(),
            lastMove = uci,
            openingName = currentOpeningName(),
            moves = history.toList(),
            overlay = BoardOverlay.NONE,
            bubble = null,
            checkSquare = checkSquare(),
            routeDone = drill?.yourRouteMovesDone() ?: 0,
            extensionDone = drill?.state?.extensionMoves ?: 0,
        )
    }

    private fun checkSquare(): String? = if (pos.isCheck()) pos.kingSquare(pos.sideToMove).name else null

    private fun currentOpeningName(): String {
        val info = app.chessy.openings.OpeningBook.lookup(drill?.state?.positionKey ?: return line?.nameZh ?: "")
        return info?.let { listOfNotNull(it.nameZh, it.variationZh).joinToString(" · ") } ?: (line?.nameZh ?: "")
    }

    private fun san(uci: String): String = runCatching { pos.san(Move.parseUci(uci)) }.getOrDefault(uci)

    private fun publishHome() {
        // 保持开局树的排列（OpeningCatalog：常见、适合新手的在前）；到期的由界面另外拿出来放最上面。
        val all = profiles.values.toList()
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
