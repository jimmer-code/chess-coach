package app.chessy.practice

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.Position
import app.chessy.game.BubbleTone
import app.chessy.puzzles.PuzzlePhase
import app.chessy.ui.board.BoardArrow
import app.chessy.ui.board.BoardOverlay
import app.chessy.ui.board.MarkKind
import app.chessy.ui.board.SquareMark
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

/**
 * 假的练习控制器（Claude 写）：不用题库、不用 Stockfish，三道写死的题轮着出。
 * 用途：界面任务在真实控制器完成前开发、测试和截图。保留，不要删。
 *
 * - 只认答案那一步（不判"同样好"）；走错时惩罚箭头取对方第一个合法着法。
 * - 分数、统计都是假的固定值，做对 +8、做错 −8。
 * - [stepDelayMs] = 0 时没有动画延迟（测试用）。
 */
class FakePracticeController(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val stepDelayMs: Long = 600,
) : PracticeController {

    private data class FakePuzzle(
        val id: String,
        val fen: String,
        val moves: List<String>,
        val rating: Int,
        val prompt: String,
        val themes: List<String>,
    )

    private val puzzles = listOf(
        FakePuzzle("fake1", "6k1/3r1ppp/8/8/8/8/5PPP/3R2K1 b - - 0 1", listOf("d7c7", "d1d8"), 820, "找出将杀", listOf("底线杀 back rank mate", "一步杀 mate in 1")),
        FakePuzzle("fake2", "6k1/8/4q3/8/4N3/8/8/6K1 b - - 0 1", listOf("e6e8", "e4f6", "g8g7", "f6e8"), 950, "找出赢子的走法", listOf("双击 fork")),
        FakePuzzle("fake3", "8/1P6/8/8/8/8/6k1/K7 b - - 0 1", listOf("g2f3", "b7b8q"), 700, "找出赢的走法", listOf("升变 promotion", "兵残局 pawn endgame")),
    )

    private val _home = MutableStateFlow(PracticeHome())
    override val home: StateFlow<PracticeHome> = _home
    private val _state = MutableStateFlow(PuzzleUiState())
    override val state: StateFlow<PuzzleUiState> = _state
    private val _events = MutableSharedFlow<PracticeEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<PracticeEvent> = _events

    private var rating = 812
    private var index = 0
    private var served = 0
    private var mode: PracticeMode? = null
    private var pos: Position = Position.START
    private var ply = 0           // 下一步在 moves 里的下标
    private var failed = false
    private var usedHint = false
    private var hints = 0
    private var beforeWrong: Position? = null
    private var job: Job? = null
    private val current get() = puzzles[index % puzzles.size]

    override fun refreshHome() {
        _home.value = PracticeHome(
            loading = false,
            rating = rating,
            ratedCount = 14,
            solvedToday = 3,
            attemptedToday = 5,
            dailyDone = 4,
            dueReviews = 2,
            reviewTotal = 9,
            sections = listOf(
                PracticeSection(
                    PuzzlePhase.OPENING, "开局", "开局阶段的陷阱和战术",
                    listOf(
                        PracticeEntry(PracticeMode.Category("open-mix"), "混合", null, 15000, 12),
                        PracticeEntry(PracticeMode.Opening("Italian_Game"), "意大利开局", "Italian Game", 1820, 3),
                        PracticeEntry(PracticeMode.Opening("Sicilian_Defense"), "西西里防御", "Sicilian Defense", 2410, 0),
                        PracticeEntry(PracticeMode.Opening("French_Defense"), "法国防御", "French Defense", 960, 1),
                    ),
                ),
                PracticeSection(
                    PuzzlePhase.MIDDLEGAME, "中局", "双击、牵制、杀王这些战术",
                    listOf(
                        PracticeEntry(PracticeMode.Category("mid-mix"), "混合", null, 50000, 40),
                        PracticeEntry(PracticeMode.Category("mid-fork"), "双击", "fork", 8200, 11),
                        PracticeEntry(PracticeMode.Category("mid-pin"), "牵制", "pin", 5100, 4),
                        PracticeEntry(PracticeMode.Category("mid-mate"), "杀王", "checkmate", 12000, 20),
                    ),
                ),
                PracticeSection(
                    PuzzlePhase.ENDGAME, "残局", "子少了以后怎么赢、怎么守",
                    listOf(
                        PracticeEntry(PracticeMode.Category("end-mix"), "混合", null, 35000, 9),
                        PracticeEntry(PracticeMode.Category("end-pawn"), "兵残局", "pawn endgame", 6100, 2),
                        PracticeEntry(PracticeMode.Category("end-rook"), "车残局", "rook endgame", 7400, 5),
                    ),
                ),
            ),
        )
    }

    override fun start(mode: PracticeMode) {
        this.mode = mode
        served = 0
        if (mode == PracticeMode.Review && _home.value.dueReviews == 0 && _home.value.reviewTotal > 0) {
            _state.value = PuzzleUiState(mode = mode, status = PuzzleStatus.EMPTY, rating = rating)
            return
        }
        load()
    }

    private fun total(): Int? = when (mode) {
        PracticeMode.Daily -> 10
        PracticeMode.Review -> 2
        else -> null
    }

    private fun load() {
        job?.cancel()
        val t = total()
        if (t != null && served >= t) {
            _state.value = PuzzleUiState(mode = mode, status = PuzzleStatus.EMPTY, rating = rating)
            return
        }
        val p = current
        failed = false
        usedHint = false
        hints = 0
        beforeWrong = null
        pos = Position.fromFen(p.fen)
        ply = 0
        val solverBlack = pos.sideToMove == Color.WHITE  // 对方先走，所以对方是白时解题方是黑
        val side = if (solverBlack) "黑先" else "白先"
        _state.value = PuzzleUiState(
            mode = mode,
            status = PuzzleStatus.INTRO,
            puzzleId = p.id,
            fen = p.fen,
            flipped = solverBlack,
            prompt = "$side · ${p.prompt}",
            rating = rating,
            progress = t?.let { SessionProgress(served + 1, it) },
        )
        job = scope.launch {
            if (stepDelayMs > 0) delay(stepDelayMs)
            applyMove(p.moves[0])
            ply = 1
            publish(PuzzleStatus.YOUR_TURN)
        }
    }

    private fun applyMove(uci: String) {
        val m = Move.parseUci(uci)
        val capture = pos.isCapture(m)
        val castle = pos.isCastle(m)
        pos = pos.play(m)
        _state.value = _state.value.copy(fen = pos.fen(), lastMove = uci, checkSquare = checkSquare())
        _events.tryEmit(PracticeEvent.Moved(capture, pos.isCheck(), castle, m.promotion != null))
    }

    private fun checkSquare(): String? = if (pos.isCheck()) pos.kingSquare(pos.sideToMove).name else null

    private fun legal(): Map<String, List<String>> =
        pos.legalMoves().groupBy({ it.from.name }, { it.uci() })

    private fun publish(status: PuzzleStatus, bubble: PracticeBubble? = null, overlay: BoardOverlay = BoardOverlay.NONE) {
        _state.value = _state.value.copy(
            status = status,
            legalMoves = if (status == PuzzleStatus.YOUR_TURN) legal() else emptyMap(),
            canHint = status == PuzzleStatus.YOUR_TURN,
            bubble = bubble,
            overlay = overlay,
            rating = rating,
        )
    }

    override fun play(uci: String) {
        if (_state.value.status != PuzzleStatus.YOUR_TURN) { _events.tryEmit(PracticeEvent.Illegal); return }
        val p = current
        val legal = pos.legalMoves().map { it.uci() }
        if (uci !in legal) { _events.tryEmit(PracticeEvent.Illegal); return }
        if (uci == p.moves[ply]) {
            applyMove(uci)
            ply++
            if (ply >= p.moves.size) { finish(); return }
            _events.tryEmit(PracticeEvent.Correct)
            publish(PuzzleStatus.THINKING, PracticeBubble("对了，继续", BubbleTone.PRAISE))
            job = scope.launch {
                if (stepDelayMs > 0) delay(stepDelayMs)
                applyMove(p.moves[ply])
                ply++
                publish(PuzzleStatus.YOUR_TURN)
            }
        } else {
            failed = true
            beforeWrong = pos
            applyMove(uci)
            val reply = pos.legalMoves().firstOrNull()
            _events.tryEmit(PracticeEvent.Wrong)
            publish(
                PuzzleStatus.WRONG,
                PracticeBubble("不对。它可以这样应对，你的优势就没了", BubbleTone.WARN),
                reply?.let { BoardOverlay(arrows = listOf(BoardArrow(it.from.name, it.to.name, MarkKind.THREAT))) } ?: BoardOverlay.NONE,
            )
        }
    }

    override fun hint() {
        if (_state.value.status != PuzzleStatus.YOUR_TURN) return
        usedHint = true
        hints++
        val m = Move.parseUci(current.moves[ply])
        val overlay = if (hints == 1) {
            BoardOverlay(marks = listOf(SquareMark(m.from.name, MarkKind.HINT, pulse = true)))
        } else {
            BoardOverlay(arrows = listOf(BoardArrow(m.from.name, m.to.name, MarkKind.HINT)))
        }
        publish(PuzzleStatus.YOUR_TURN, PracticeBubble(if (hints == 1) "动这个子" else "走这一步", BubbleTone.INFO), overlay)
    }

    override fun retry() {
        val back = beforeWrong ?: return
        if (_state.value.status != PuzzleStatus.WRONG) return
        pos = back
        beforeWrong = null
        val prev = current.moves[ply - 1]
        _state.value = _state.value.copy(fen = pos.fen(), lastMove = prev, checkSquare = checkSquare())
        publish(PuzzleStatus.YOUR_TURN, PracticeBubble("再想想", BubbleTone.INFO))
    }

    override fun showSolution() {
        val s = _state.value.status
        if (s != PuzzleStatus.YOUR_TURN && s != PuzzleStatus.WRONG) return
        beforeWrong?.let { pos = it; beforeWrong = null }
        failed = true
        publish(PuzzleStatus.SOLUTION, PracticeBubble("看好了", BubbleTone.INFO))
        val p = current
        job = scope.launch {
            while (ply < p.moves.size) {
                if (stepDelayMs > 0) delay(stepDelayMs)
                val m = Move.parseUci(p.moves[ply])
                applyMove(p.moves[ply])
                _state.value = _state.value.copy(overlay = BoardOverlay(arrows = listOf(BoardArrow(m.from.name, m.to.name, MarkKind.HINT))))
                ply++
            }
            finish()
        }
    }

    private fun finish() {
        val p = current
        val before = rating
        val rated = mode != PracticeMode.Review && (!usedHint || failed)
        if (rated) rating += if (failed) -8 else 8
        _events.tryEmit(PracticeEvent.Solved)
        _state.value = _state.value.copy(
            result = PuzzleResult(
                solved = !failed,
                puzzleRating = p.rating,
                rated = rated,
                ratingBefore = before,
                ratingAfter = rating,
                themes = p.themes,
                reviewNote = if (failed) "已加入错题本，明天再练" else null,
                usedHint = usedHint,
            ),
        )
        publish(
            PuzzleStatus.FINISHED,
            if (failed) PracticeBubble("记住这个手法，明天再来一次", BubbleTone.INFO)
            else if (usedHint) PracticeBubble("走对了，下次试试自己找出来", BubbleTone.PRAISE)
            else PracticeBubble("漂亮，一次做对", BubbleTone.PRAISE),
        )
    }

    override fun next() {
        if (_state.value.status != PuzzleStatus.FINISHED) return
        index++
        served++
        load()
    }

    override fun askWhy() {
        // 假控制器不做棋盘演示。
    }

    override fun dismissWhy() {
        _state.value = _state.value.copy(walk = null)
    }

    override fun leave() {
        job?.cancel()
    }
}
