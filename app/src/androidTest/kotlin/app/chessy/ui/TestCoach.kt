package app.chessy.ui

import app.chessy.core.Color as ChessColor
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.game.BubbleTone
import app.chessy.game.CoachBubble
import app.chessy.game.CoachController
import app.chessy.game.CoachPrefs
import app.chessy.game.CoachUiState
import app.chessy.game.EvalView
import app.chessy.game.GameController
import app.chessy.game.GameEvent
import app.chessy.game.GameUiState
import app.chessy.game.HintView
import app.chessy.game.IdeaCardView
import app.chessy.game.MoveVerdict
import app.chessy.game.NewGameConfig
import app.chessy.game.OpeningBranch
import app.chessy.game.OpeningLine
import app.chessy.game.Phase
import app.chessy.game.PlayerRating
import app.chessy.game.RuleCard
import app.chessy.game.SavedGameSummary
import app.chessy.game.WhySource
import app.chessy.game.WalkPage
import app.chessy.game.WalkView
import app.chessy.game.WhyView
import app.chessy.ui.board.BoardArrow
import app.chessy.ui.board.BoardOverlay
import app.chessy.ui.board.MarkKind
import app.chessy.ui.board.SquareMark
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * 测试 / 截图用的教练控制器：状态完全由测试给，提示逐级升，为什么先 loading 再等人手动 complete。
 * 只实现界面需要的行为，不查开局库、不算 Stockfish。
 */
class TestCoachController(initial: CoachUiState = CoachUiState()) : CoachController {

    private val _state = MutableStateFlow(initial)
    override val state: StateFlow<CoachUiState> = _state

    var prefs = CoachPrefs()
        private set
    var hintRequests = 0
        private set
    var lastWhyPly: Int? = null
        private set
    var ruleCardDismissed = false
        private set
    var prefsCalls = 0
        private set

    override fun requestHint() {
        if (_state.value.hint != null) return
        hintRequests++
        _state.update { it.copy(hint = HintView(HINT_TEXT, pending = false, why = HINT_WHY)) }
    }

    override fun dismissHint() {
        _state.update { it.copy(hint = null) }
    }

    override fun askWhy(ply: Int) {
        lastWhyPly = ply
        _state.update {
            it.copy(
                why = WhyView(
                    ply = ply,
                    question = "为什么第 ${ply + 1} 个半回合要这么走？",
                    loading = true,
                    text = null,
                    source = if (prefs.allowOnline) WhySource.ONLINE else WhySource.OFFLINE,
                ),
            )
        }
    }

    /** 测试里手动结束 loading。 */
    fun completeWhy(text: String = "（测试讲解）这一步让马更活跃，同时盯住中心。") {
        _state.update { s ->
            val why = s.why ?: return@update s
            s.copy(why = why.copy(loading = false, text = text))
        }
    }

    var hintWhyRequests = 0
        private set

    override fun askHintWhy() {
        hintWhyRequests++
        _state.update { it.copy(walk = sampleWalk(START_FEN)) }
    }

    override fun dismissWalk() {
        _state.update { it.copy(walk = null) }
    }

    override fun dismissWhy() {
        _state.update { it.copy(why = null) }
    }

    override fun dismissRuleCard() {
        ruleCardDismissed = true
        _state.update { it.copy(ruleCard = null) }
    }

    override fun setPreferences(prefs: CoachPrefs) {
        this.prefs = prefs
        prefsCalls++
    }

    companion object {
        const val HINT_TEXT = "马 g1→f3"
        const val HINT_WHY = "马 g1→f3。先把马出动，盯住中心。"
    }
}

/** 固定状态的假对局控制器：界面测试不关心走子，只要有一个稳定的 GameUiState。 */
class FixedGameController(initial: GameUiState) : GameController {
    private val _state = MutableStateFlow(initial)
    override val state: StateFlow<GameUiState?> = _state
    override val events: SharedFlow<GameEvent> = MutableSharedFlow(extraBufferCapacity = 8)

    fun setState(value: GameUiState) {
        _state.value = value
    }

    override suspend fun playerRating() = PlayerRating()
    override suspend fun savedGameSummary(): SavedGameSummary? = null
    override suspend fun resumeLast(): Boolean = false
    override fun newGame(config: NewGameConfig) {}
    override fun play(uci: String) {}
    override fun undo() {}
    override fun resign() {}
    override fun offerDraw() {}
    override fun exportPgn(): String = ""
    override fun onAppBackground() {}
    override fun onAppForeground() {}
}

/** 只测教练界面用的对局状态：不需要合法着法表（棋盘不可动）。 */
fun coachTestGame(
    phase: Phase = Phase.HUMAN_TO_MOVE,
    assist: app.chessy.game.AssistLevel = app.chessy.game.AssistLevel.FULL,
    moves: List<app.chessy.game.MoveRecord> = emptyList(),
): GameUiState {
    val position = Position.START
    return GameUiState(
        gameId = 1,
        fen = position.fen(),
        humanColor = ChessColor.WHITE,
        sideToMove = ChessColor.WHITE,
        phase = phase,
        moves = moves,
        lastMove = null,
        checkSquare = null,
        legalMoves = emptyMap(),
        opponent = app.chessy.game.OpponentProfile("老周", 1200, "1200 分 · 初级"),
        result = app.chessy.core.GameResult.ONGOING,
        endReason = app.chessy.core.EndReason.NONE,
        capturedByWhite = emptyList(),
        capturedByBlack = emptyList(),
        materialDiff = 0,
        canUndo = moves.isNotEmpty(),
        config = NewGameConfig(opponentElo = 1200, assist = assist),
    )
}

/** 截图用的教练数据：开局条 + 局势条 + 威胁箭头 / DANGER 脉动 + 判语 + 一句 WARN 气泡。 */
fun coachSampleGame(
    game: GameUiState,
    hint: HintView? = null,
    why: WhyView? = null,
    ruleCard: RuleCard? = null,
): CoachUiState = CoachUiState(
    enabled = true,
    opening = OpeningLine(
        title = "意大利开局 · 双马防御",
        eco = "C55",
        inBook = true,
        idea = IdeaCardView(
            summary = "意大利开局先出象到 c4，盯住 f7 这个最薄弱的点；黑方用 ...Nf6 和 ...Bc5 稳住中心。",
            ideas = listOf(
                "先出马和象，把王车易位准备好",
                "把兵放在 e4 / d4 两个中心格",
                "别急着冲兵，先让子力活跃起来",
            ),
            traps = listOf(
                "别贪 f7 的兵：...Nxe4 之后你的后会一直被追",
                "黑方 ...Nd4 是常见诱饵，小心被反击",
            ),
        ),
    ),
    openingBranches = listOf(
        OpeningBranch("Nf3", "g1f3", 46, "意大利开局", true),
        OpeningBranch("Bc4", "f1c4", 31, "意大利开局", true),
        OpeningBranch("d3", "d2d3", 12, "安静着法", false),
        OpeningBranch("Nc3", "b1c3", 7, "维也纳开局", true),
        OpeningBranch("c3", "c2c3", 4, null, false),
    ),
    eval = EvalView(winChance = 0.36f, words = "对方稍好", numberText = null),
    verdicts = mapOf(
        0 to MoveVerdict.BEST,
        2 to MoveVerdict.GOOD,
        4 to MoveVerdict.INACCURACY,
        6 to MoveVerdict.MISTAKE,
        8 to MoveVerdict.BLUNDER,
        10 to MoveVerdict.GOOD,
    ),
    bubble = CoachBubble(
        text = "它刚吃掉你的兵还在将军，先挡将，再想办法把它的后逼走。",
        tone = BubbleTone.WARN,
        ply = game.moves.lastIndex,
    ),
    overlay = threatOverlay(game.fen, game.lastMove, game.humanColor).let { base ->
        val extra = if (hint != null && !hint.pending) {
            BoardOverlay(arrows = listOf(BoardArrow("d1", "e2", MarkKind.HINT)))
        } else BoardOverlay.NONE
        BoardOverlay(
            arrows = base.arrows + extra.arrows,
            marks = base.marks + extra.marks,
            ghosts = base.ghosts + extra.ghosts,
        )
    },
    hint = hint,
    why = why,
    ruleCard = ruleCard,
)

/** 按局面算一个像样的教学标记：最后一步落点指向它攻击到的人方棋子，挂着的子红点脉动。 */
fun threatOverlay(fen: String, lastMoveUci: String?, human: ChessColor): BoardOverlay {
    val position = Position.fromFen(fen)
    val arrows = ArrayList<BoardArrow>()
    val marks = ArrayList<SquareMark>()
    val last = lastMoveUci?.let { Move.parseUci(it) }
    if (last != null) {
        position.pieces(human).keys
            .filter { square -> position.attackers(square, human.opposite).contains(last.to) }
            .take(2)
            .forEach { square -> arrows += BoardArrow(last.to.name, square.name, MarkKind.THREAT) }
    }
    position.pieces(human).forEach { (square, piece) ->
        if (piece.type != PieceType.KING &&
            position.isAttacked(square, human.opposite) &&
            !position.isAttacked(square, human)
        ) {
            marks += SquareMark(square.name, MarkKind.DANGER, pulse = true)
        }
    }
    return BoardOverlay(arrows = arrows, marks = marks)
}

private const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

/** 测试和截图用的讲解：三页（这一步 / 目标 / 接下来）。 */
fun sampleWalk(fen: String, afterFen: String = fen): WalkView = WalkView(
    listOf(
        WalkPage(
            "这一步", TestCoachController.HINT_WHY, fen, null,
            app.chessy.ui.board.BoardOverlay(arrows = listOf(app.chessy.ui.board.BoardArrow("g1", "f3", app.chessy.ui.board.MarkKind.HINT))),
        ),
        WalkPage(
            "开局目标 1/2", "先出子：b1 的马、c1 的象还没出动（棋盘上亮着的），开局要尽快把马和象调出来。", fen, null,
            app.chessy.ui.board.BoardOverlay(marks = listOf(
                app.chessy.ui.board.SquareMark("b1", app.chessy.ui.board.MarkKind.HINT, pulse = true),
                app.chessy.ui.board.SquareMark("c1", app.chessy.ui.board.MarkKind.HINT, pulse = true),
            )),
        ),
        WalkPage(
            "接下来 第 1 步", "它多半会：马 b8→c6。", afterFen, "g1f3",
            app.chessy.ui.board.BoardOverlay(arrows = listOf(app.chessy.ui.board.BoardArrow("b8", "c6", app.chessy.ui.board.MarkKind.THREAT))),
        ),
    ),
)
