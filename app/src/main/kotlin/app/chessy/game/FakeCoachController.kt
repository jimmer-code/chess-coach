package app.chessy.game

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.core.Square
import app.chessy.openings.OpeningBook
import app.chessy.ui.board.BoardArrow
import app.chessy.ui.board.BoardOverlay
import app.chessy.ui.board.MarkKind
import app.chessy.ui.board.SquareMark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 假的教练控制器（Claude 写）：不用 Stockfish、不联网，按局面造出"像样"的教练数据。
 * 用途：界面任务在真实教练（T-14）完成前开发、测试和截图。保留，不要删。
 *
 * - 开局条 / 开局树：真的查 OpeningBook，百分比是假的（按着法字符串算出来的固定值）。
 * - 局势条、判语：按局面哈希造的固定值（同一局面每次都一样，截图稳定）。
 * - 标记：对手走完后，从它落子的格子向它攻击到的人方棋子画 THREAT 箭头；人方挂着的子 DANGER 脉动；
 *   对方挂着的子 CHANCE。挂着 = 被攻击且没有保护（简化）。
 * - 提示：三级固定文案，第 3 级画一个 HINT 箭头（优先吃子）。
 * - 为什么：800ms 后给一段固定文字。
 */
class FakeCoachController(
    private val game: GameController,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val whyDelayMs: Long = 800,
) : CoachController {

    private val _state = MutableStateFlow(CoachUiState())
    override val state: StateFlow<CoachUiState> = _state

    private var prefs = CoachPrefs()
    private var hintLevel = 0
    private var why: WhyView? = null
    private var whyJob: Job? = null
    private var ruleCard: RuleCard? = null
    private val seenRules = HashSet<RuleKind>()
    private var lastSeenPlies = -1

    init {
        scope.launch { game.state.collect { rebuild(it) } }
    }

    override fun requestHint() {
        val g = game.state.value ?: return
        if (g.phase != Phase.HUMAN_TO_MOVE || g.config.assist == AssistLevel.OFF) return
        if (hintLevel < 3) hintLevel++
        rebuild(g)
    }

    override fun dismissHint() {
        hintLevel = 0
        game.state.value?.let(::rebuild)
    }

    override fun askWhy(ply: Int) {
        val g = game.state.value ?: return
        val record = g.moves.getOrNull(ply) ?: return
        val question = if (record.byHuman) "为什么 ${record.san} 是这个评价？" else "它走 ${record.san} 想干什么？"
        val source = if (prefs.allowOnline) WhySource.ONLINE else WhySource.OFFLINE
        why = WhyView(ply, question, loading = true, text = null, source = source)
        rebuild(g)
        whyJob?.cancel()
        whyJob = scope.launch {
            delay(whyDelayMs)
            why = WhyView(
                ply, question, loading = false, source = source,
                text = "（示例讲解）${record.san} 把棋子放到了更活跃的位置，同时盯住了对方的中心兵。" +
                    "下一步要注意对方的马可能跳到 e4 附近骚扰。",
            )
            game.state.value?.let(::rebuild)
        }
    }

    override fun dismissWhy() {
        whyJob?.cancel(); why = null
        game.state.value?.let(::rebuild)
    }

    override fun dismissRuleCard() {
        ruleCard = null
        game.state.value?.let(::rebuild)
    }

    override fun setPreferences(prefs: CoachPrefs) {
        this.prefs = prefs
        game.state.value?.let(::rebuild)
    }

    private fun rebuild(g: GameUiState?) {
        if (g == null) { _state.value = CoachUiState(); return }
        if (g.moves.size != lastSeenPlies) {
            // 局面变了：提示收起；检查规则卡
            if (lastSeenPlies >= 0 && g.moves.size > lastSeenPlies) {
                hintLevel = 0
                ruleCardFor(g)?.let { if (seenRules.add(it.kind)) ruleCard = it }
            }
            if (g.moves.size < lastSeenPlies) hintLevel = 0
            lastSeenPlies = g.moves.size
        }
        val assist = g.config.assist
        val position = Position.fromFen(g.fen)
        val opening = openingLine(g)
        if (assist == AssistLevel.OFF) {
            _state.value = CoachUiState(enabled = false, opening = opening)
            return
        }
        val human = g.humanColor
        val win = fakeWin(g.fen, human)
        val eval = EvalView(
            winChance = win,
            words = words(win.toDouble()),
            numberText = if (prefs.showNumbers) "%+.1f".format((win - 0.5f) * 8f) else null,
        )
        val verdicts = g.moves.withIndex()
            .filter { it.value.byHuman }
            .associate { (i, r) -> i to fakeVerdict(r.fenAfter) }

        val last = g.moves.lastOrNull()
        val lastMove = last?.let { Move.parseUci(it.uci) }
        val arrows = ArrayList<BoardArrow>()
        val marks = ArrayList<SquareMark>()
        var bubble: CoachBubble? = null

        if (last != null && !last.byHuman && lastMove != null) {
            val attacker = lastMove.to
            val targets = position.pieces(human).keys.filter { sq ->
                position.attackers(sq, human.opposite).contains(attacker)
            }
            targets.take(2).forEach { arrows += BoardArrow(attacker.name, it.name, MarkKind.THREAT) }
            val pieceName = position.pieceAt(attacker)?.type?.let(::zh) ?: "子"
            bubble = if (targets.isNotEmpty()) {
                val t = targets.first()
                CoachBubble("它的${pieceName}正瞄着你 ${t.name} 的${zh(position.pieceAt(t)!!.type)}。", BubbleTone.WARN, g.moves.lastIndex)
            } else {
                CoachBubble("它的${pieceName}走到了 ${attacker.name}。", BubbleTone.INFO, g.moves.lastIndex)
            }
        } else if (last != null && last.byHuman) {
            val v = verdicts[g.moves.lastIndex]
            if (v == MoveVerdict.BEST || v == MoveVerdict.GOOD) {
                bubble = CoachBubble("${last.san}：${v.zh}！", BubbleTone.PRAISE, g.moves.lastIndex)
            } else if (v != null) {
                bubble = CoachBubble("${last.san} ${v.zh}，点「为什么？」看看问题在哪。", BubbleTone.WARN, g.moves.lastIndex)
            }
        }
        hanging(position, human).forEach { marks += SquareMark(it.name, MarkKind.DANGER, pulse = true) }
        hanging(position, human.opposite).forEach { marks += SquareMark(it.name, MarkKind.CHANCE) }

        var hint: HintView? = null
        if (hintLevel > 0 && g.phase == Phase.HUMAN_TO_MOVE) {
            val legal = position.legalMoves()
            val best = legal.firstOrNull { position.isCapture(it) } ?: legal.firstOrNull()
            hint = when (hintLevel) {
                1 -> HintView(1, "注意看看：对方有没有哪个子没保护好？", canGoDeeper = true)
                2 -> {
                    val focus = (listOfNotNull(best?.from) + position.pieces(human).keys.filter { it != best?.from }.take(2))
                    focus.forEach { marks += SquareMark(it.name, MarkKind.HINT) }
                    HintView(2, "看看这几个子，哪一个能走出好棋？", canGoDeeper = true)
                }
                else -> {
                    if (best != null) arrows += BoardArrow(best.from.name, best.to.name, MarkKind.HINT)
                    HintView(3, "可以走 ${best?.let { position.san(it) } ?: "—"}：先把能吃的子吃掉。", canGoDeeper = false)
                }
            }
        }

        var overlay = BoardOverlay(arrows = arrows, marks = marks)
        if (assist == AssistLevel.MODERATE) {
            overlay = BoardOverlay(
                arrows = arrows.filter { it.kind == MarkKind.THREAT || it.kind == MarkKind.HINT },
                marks = marks.filter { it.kind == MarkKind.DANGER || it.kind == MarkKind.HINT },
            )
            if (bubble?.tone != BubbleTone.WARN) bubble = null
        }

        _state.value = CoachUiState(
            enabled = true,
            opening = opening,
            openingBranches = if (opening?.inBook == true && g.phase == Phase.HUMAN_TO_MOVE) branches(position) else emptyList(),
            eval = eval,
            verdicts = verdicts,
            bubble = bubble,
            overlay = overlay,
            hint = hint,
            why = why,
            ruleCard = ruleCard,
            analyzing = false,
        )
    }

    private fun openingLine(g: GameUiState): OpeningLine? {
        val keys = listOf(Position.START.positionKey()) + g.moves.map { Position.fromFen(it.fenAfter).positionKey() }
        val found = runCatching { OpeningBook.identify(keys) }.getOrNull() ?: return null
        val (info, ply) = found
        val inBook = ply == keys.lastIndex || g.moves.size <= 1
        val card = runCatching { OpeningBook.ideaCard(info) }.getOrNull()
        val name = listOfNotNull(info.familyZh, info.variationZh).joinToString(" · ")
        return OpeningLine(
            title = if (inBook) name else "已离开开局库（第 ${ply / 2 + 1} 步）",
            eco = info.eco,
            inBook = inBook,
            idea = card?.let { IdeaCardView(it.summary, it.ideas, it.traps) },
        )
    }

    private fun branches(p: Position): List<OpeningBranch> {
        val named = p.legalMoves().mapNotNull { m ->
            val info = runCatching { OpeningBook.lookup(p.play(m).positionKey()) }.getOrNull() ?: return@mapNotNull null
            m to info
        }.take(5)
        if (named.isEmpty()) return emptyList()
        val weights = named.map { (m, _) -> 1 + abs(m.uci().hashCode() % 7) }
        val total = weights.sum()
        return named.zip(weights).map { (pair, w) ->
            val (m, info) = pair
            OpeningBranch(p.san(m), m.uci(), w * 100 / total, info.nameZh, info.hasIdeaCard)
        }.sortedByDescending { it.percent }
    }

    private fun ruleCardFor(g: GameUiState): RuleCard? {
        val last = g.moves.lastOrNull() ?: return null
        val before = if (g.moves.size >= 2) Position.fromFen(g.moves[g.moves.size - 2].fenAfter) else Position.START
        val m = Move.parseUci(last.uci)
        return when {
            before.isCastle(m) -> RuleCard(RuleKind.CASTLING, "王车易位", "王向车的方向走两格，车跳到王的另一边。一局只能易位一次，王和车都没动过才行。")
            before.isEnPassant(m) -> RuleCard(RuleKind.EN_PASSANT, "吃过路兵", "对方的兵一次走两格、正好停在你的兵旁边时，你可以像它只走了一格那样斜着吃掉它，只能在下一步马上吃。")
            m.promotion != null -> RuleCard(RuleKind.PROMOTION, "兵的升变", "兵走到对方底线时，必须变成后、车、象或马中的一个，通常选后。")
            else -> null
        }
    }

    private fun hanging(p: Position, owner: Color): List<Square> =
        p.pieces(owner).filter { (sq, pc) ->
            pc.type != PieceType.KING && p.isAttacked(sq, owner.opposite) && !p.isAttacked(sq, owner)
        }.keys.toList()

    private fun fakeWin(fen: String, human: Color): Float {
        val h = (fen.hashCode() and 0x7fffffff) % 1000 / 1000f
        return (0.25f + h * 0.5f).coerceIn(0.05f, 0.95f)
    }

    private fun fakeVerdict(fen: String): MoveVerdict =
        when ((fen.hashCode() and 0x7fffffff) % 10) {
            0, 1, 2 -> MoveVerdict.BEST
            3, 4, 5, 6 -> MoveVerdict.GOOD
            7 -> MoveVerdict.INACCURACY
            8 -> MoveVerdict.MISTAKE
            else -> MoveVerdict.BLUNDER
        }

    private fun words(w: Double): String = when {
        w >= 0.90 -> "你大优"; w >= 0.70 -> "你占优"; w >= 0.57 -> "你稍好"; w > 0.43 -> "势均力敌"
        w > 0.30 -> "对方稍好"; w > 0.10 -> "对方占优"; else -> "对方大优"
    }

    private fun zh(t: PieceType) = when (t) {
        PieceType.KING -> "王"; PieceType.QUEEN -> "后"; PieceType.ROOK -> "车"
        PieceType.BISHOP -> "象"; PieceType.KNIGHT -> "马"; PieceType.PAWN -> "兵"
    }
}
