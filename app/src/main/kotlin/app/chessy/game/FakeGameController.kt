package app.chessy.game

import app.chessy.core.Color
import app.chessy.core.EndReason
import app.chessy.core.Game
import app.chessy.core.GameResult
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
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
 * 假的对局控制器（Claude 写）：电脑随机走合法着法，不存档。
 * 用途：界面任务在真实控制器完成前开发和截图；界面测试 / Compose 预览。保留，不要删。
 */
class FakeGameController(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val thinkMs: Long = 600,
) : GameController {
    private val _state = MutableStateFlow<GameUiState?>(null)
    override val state: StateFlow<GameUiState?> = _state
    private val _events = MutableSharedFlow<GameEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<GameEvent> = _events

    private var game = Game()
    private var config = NewGameConfig()
    private var human = Color.WHITE
    private val records = mutableListOf<MoveRecord>()
    private var thinking: Job? = null

    override suspend fun playerRating(): PlayerRating = PlayerRating()
    override suspend fun savedGameSummary(): SavedGameSummary? = null
    override suspend fun resumeLast(): Boolean = false

    override fun newGame(config: NewGameConfig) {
        thinking?.cancel()
        this.config = config
        human = when (config.side) {
            SideChoice.WHITE -> Color.WHITE
            SideChoice.BLACK -> Color.BLACK
            SideChoice.RANDOM -> if (Math.random() < 0.5) Color.WHITE else Color.BLACK
        }
        game = Game(); records.clear()
        publish()
        maybeThink()
    }

    override fun play(uci: String) {
        val s = _state.value ?: return
        val move = runCatching { Move.parseUci(uci) }.getOrNull()
        if (s.phase != Phase.HUMAN_TO_MOVE || move == null || !game.current.isLegal(move)) {
            _events.tryEmit(GameEvent.IllegalMove); return
        }
        apply(move, byHuman = true, think = 0)
        maybeThink()
    }

    override fun undo() {
        thinking?.cancel()
        if (game.moves.isEmpty()) return
        game.undo(); records.removeAt(records.lastIndex)
        if (game.current.sideToMove != human && game.moves.isNotEmpty()) { game.undo(); records.removeAt(records.lastIndex) }
        publish()
        maybeThink()
    }

    override fun resign() {
        thinking?.cancel(); game.resign(human); publish()
        _events.tryEmit(GameEvent.GameEnded(game.result, game.endReason))
    }

    override fun offerDraw() { _events.tryEmit(GameEvent.DrawOfferAnswered(false)) }
    override fun exportPgn(): String = game.toPgn(mapOf("Event" to "Chessy (fake)"))
    override fun onAppBackground() {}
    override fun onAppForeground() {}

    private fun maybeThink() {
        if (game.result != GameResult.ONGOING || game.current.sideToMove == human) return
        thinking = scope.launch {
            delay(thinkMs)
            val m = game.current.legalMoves().random()
            apply(m, byHuman = false, think = thinkMs)
        }
    }

    private fun apply(move: Move, byHuman: Boolean, think: Long) {
        val before = game.current
        val san = before.san(move)
        game.play(move)
        records += MoveRecord(move.uci(), san, game.current.fen(), byHuman, think)
        publish()
        _events.tryEmit(
            GameEvent.MovePlayed(
                move.uci(), san, byHuman, before.isCapture(move), before.isCastle(move),
                move.promotion != null, game.current.isCheck(), game.current.isCheckmate(),
            ),
        )
        if (game.result != GameResult.ONGOING) _events.tryEmit(GameEvent.GameEnded(game.result, game.endReason))
    }

    private fun publish() {
        val p = game.current
        val over = game.result != GameResult.ONGOING
        val phase = when {
            over -> Phase.GAME_OVER
            p.sideToMove == human -> Phase.HUMAN_TO_MOVE
            else -> Phase.OPPONENT_THINKING
        }
        val legal = if (phase == Phase.HUMAN_TO_MOVE) p.legalMoves().groupBy({ it.from.name }, { it.uci() }) else emptyMap()
        val (byWhite, byBlack) = captured(game)
        _state.value = GameUiState(
            gameId = 0, fen = p.fen(), humanColor = human, sideToMove = p.sideToMove, phase = phase,
            moves = records.toList(), lastMove = game.moves.lastOrNull()?.uci(),
            checkSquare = if (p.isCheck()) p.kingSquare(p.sideToMove).name else null,
            legalMoves = legal,
            opponent = OpponentProfile(config.personality.personaName, config.opponentElo, config.personality, "${config.opponentElo} 分 · ${config.personality.tagline}（随机走）"),
            result = game.result, endReason = if (over) game.endReason else EndReason.NONE,
            capturedByWhite = byWhite, capturedByBlack = byBlack,
            materialDiff = byWhite.sumOf(::value) - byBlack.sumOf(::value),
            canUndo = game.moves.isNotEmpty(), config = config,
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
        PieceType.PAWN -> 1; PieceType.KNIGHT, PieceType.BISHOP -> 3; PieceType.ROOK -> 5; PieceType.QUEEN -> 9; PieceType.KING -> 0
    }

}
