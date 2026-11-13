package app.chessy.coaching

import app.chessy.llm.ExplainStyle
import app.chessy.game.WhyPart
import app.chessy.coach.Insights
import android.os.PowerManager
import app.chessy.coach.EvalWords
import app.chessy.coach.Explain
import app.chessy.coach.Fact
import app.chessy.coach.FactKind
import app.chessy.coach.Facts
import app.chessy.coach.HintPlan
import app.chessy.coach.Hints
import app.chessy.coach.MoveAnalyzer
import app.chessy.coach.MoveFacts
import app.chessy.coach.Verdict as CoachVerdict
import app.chessy.coach.Verdicts
import app.chessy.core.Color
import app.chessy.core.GameResult
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.core.Square
import app.chessy.game.AssistLevel
import app.chessy.game.BubbleTone
import app.chessy.game.CoachBubble
import app.chessy.game.CoachController
import app.chessy.game.CoachPrefs
import app.chessy.game.CoachUiState
import app.chessy.game.EvalView
import app.chessy.game.GameController
import app.chessy.game.GameUiState
import app.chessy.game.HintView
import app.chessy.game.IdeaCardView
import app.chessy.game.MoveRecord
import app.chessy.game.MoveVerdict
import app.chessy.game.OpeningBranch
import app.chessy.game.OpeningLine
import app.chessy.game.Phase
import app.chessy.game.RuleCard
import app.chessy.game.RuleKind
import app.chessy.game.WhySource
import app.chessy.game.WhyView
import app.chessy.llm.ExplainRequest
import app.chessy.llm.ExplainResult
import app.chessy.llm.LlmClient
import app.chessy.maia.MaiaResult
import app.chessy.openings.OpeningBook
import app.chessy.sf.SfLine
import app.chessy.sf.SfResult
import app.chessy.sf.WinChance
import app.chessy.ui.board.BoardArrow
import app.chessy.ui.board.BoardOverlay
import app.chessy.ui.board.MarkKind
import app.chessy.ui.board.SquareMark
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 真实教练控制器（T-14）：订阅 [game] 的状态，产出 CoachUiState。
 *
 * 数据源：Stockfish（经 [Analyzer]，生产 = EngineHub.stockfish()）给局势和最佳着法；
 * :coach 的 Facts / MoveAnalyzer / Explain 给事实层和离线模板；:llm 的 LlmClient 给
 * 联网"为什么？"；:openings 给开局条和分支名；Maia（EngineHost.predict）给开局分支概率。
 *
 * 线程约定：全部可变状态只在 [scope]（生产 = 主线程）上读写；引擎和 LLM 调用切到
 * [compute]。Facts / Explain 是纯 Kotlin 亚毫秒级，直接在主线程算；开局库第一次加载要
 * 解析约 1MB JSON，启动时在后台预热（[bookLoaded] 之前开局条暂缺）。
 *
 * 省电（PLAN 9，硬要求）：
 * - 每个局面最多分析一次，结果按局面键 LRU 256；提示直接用当前局面的结果，不另算。
 * - 新局面出现时，还在跑的"不再需要"的分析立即取消（当前局面 + 判语依赖之外的都算过时）。
 * - 温控 ≥ MODERATE 节点数减半，≥ SEVERE 不分析（eval = null、不出判语；已算好的提示照给，没算好就说手机太烫）。
 * - App 进后台：取消所有分析和讲解（EngineHub 同时关掉 Stockfish），回前台只补算当前局面。
 * - 对局结束后不再分析新局面；OFF 档完全不调 Stockfish。
 */
class RealCoachController(
    private val game: GameController,
    private val engine: CoachEngine,
    private val llm: LlmClient,
    private val rules: RuleCardStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val nodesPerPosition: Long = 1_000_000,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
) : CoachController {

    private val _state = MutableStateFlow(CoachUiState())
    override val state: StateFlow<CoachUiState> = _state

    private var prefs = CoachPrefs()

    // ---- 每一局的位置簿：fens[i]/keys[i] = 第 i 步（0 起）走之前的局面；fens[size] = 当前 ----
    private var gameId = -1L
    private val fens = ArrayList<String>()
    private val keys = ArrayList<String>()
    private val moveFacts = HashMap<Int, MoveFacts>()
    private val verdicts = LinkedHashMap<Int, MoveVerdict>()

    // ---- 分析缓存与在跑任务 ----
    private val cache = object : LinkedHashMap<String, SfResult>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SfResult>) = size > 256
    }
    private var analyzeJob: Job? = null
    private var analyzeKey: String? = null
    private val failedKeys = HashSet<String>()
    private val failCounts = HashMap<String, Int>()

    private var thermal = PowerManager.THERMAL_STATUS_NONE
    private var foreground = true

    // ---- 界面状态（非来自 game.state 的部分）----
    private var hintOn = false
    /** 同一局面里第几次点提示（0 = 第一次，给最好的一步；之后在几个好选择之间轮换）。 */
    private var hintCycle = 0
    private var hintPlanFor: String? = null
    private var hintPlan: HintPlan? = null
    private var hintPrefix = ""
    private var hintHead = ""
    /** 当前提示那一步的引擎线（"为什么"讲接下来几步用）。 */
    private var hintLine: SfLine? = null
    private var hintMaiaFen: String? = null
    private var hintMaia: MaiaResult? = null
    private var hintMaiaReady = false
    private var hintMaiaJob: Job? = null
    private var whyView: WhyView? = null
    private var whyJob: Job? = null
    private var ruleCardView: RuleCard? = null

    private var lastOpening: OpeningLine? = null
    private var branchesJob: Job? = null
    private var branchesDone: String? = null       // 已为这个 FEN 算过分支
    private var branchesView: List<OpeningBranch> = emptyList()
    private var humanElo = 800

    private val factsCache = object : LinkedHashMap<String, List<Fact>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Fact>>) = size > 64
    }

    @Volatile private var bookLoaded = false

    init {
        scope.launch { game.state.collect { onGame(it) } }
        scope.launch { engine.thermalStatus.collect { t -> thermal = t; onGame(game.state.value) } }
        scope.launch {
            engine.inForeground.collect { f ->
                if (foreground == f) return@collect
                foreground = f
                if (f) { failedKeys.clear(); failCounts.clear() }   // Stockfish 被重启后允许重试
                onGame(game.state.value)
            }
        }
        // 开局库首次解析约 1MB JSON，放后台；好了以后补一次重绘把开局条填上
        scope.launch {
            withContext(compute) { runCatching { OpeningBook.load() } }
            bookLoaded = true
            onGame(game.state.value)
        }
    }

    // ---------- CoachController ----------

    override fun requestHint() {
        val g = game.state.value ?: return
        if (g.config.assist == AssistLevel.OFF || g.phase != Phase.HUMAN_TO_MOVE ||
            g.result != GameResult.ONGOING
        ) return
        // 已经在显示提示：再点一次换一个好选择（要 MultiPV 3 的分析，第一次换的时候才算）。
        if (hintOn) hintCycle++ else hintOn = true
        pumpHintMaia(g)
        pumpAnalyses()
        publish(g)
    }

    override fun dismissHint() {
        hintOn = false
        hintCycle = 0
        publish(game.state.value)
    }

    override fun askWhy(ply: Int) {
        val g = game.state.value ?: return
        if (g.config.assist == AssistLevel.OFF) return
        val rec = g.moves.getOrNull(ply) ?: return
        val fenBefore = fens.getOrNull(ply) ?: return
        val question = when {
            !rec.byHuman -> "它走 ${rec.san} 想干什么？"
            verdicts[ply] in BAD_VERDICTS -> "为什么 ${rec.san} 不好？"
            else -> "${rec.san} 好在哪里？"
        }
        val online = prefs.allowOnline
        whyView = WhyView(
            ply = ply, question = question, loading = true, text = null,
            source = if (online) WhySource.ONLINE else WhySource.OFFLINE,
        )
        publish(g)
        whyJob?.cancel()
        val human = g.humanColor
        whyJob = scope.launch {
            val view = if (!online) {
                WhyView(ply, question, loading = false, text = offlineWhy(g, ply, rec, fenBefore, human), source = WhySource.OFFLINE)
            } else {
                val res = try {
                    withContext(compute) {
                        llm.explain(buildExplainRequest(g, ply, rec, fenBefore, question, human))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ExplainResult.Fallback("offline")
                }
                when (res) {
                    is ExplainResult.Ok ->
                        WhyView(ply, question, loading = false, text = res.text, source = WhySource.ONLINE)
                    is ExplainResult.Fallback ->
                        WhyView(ply, question, loading = false, text = offlineWhy(g, ply, rec, fenBefore, human), source = WhySource.OFFLINE)
                }
            }
            whyView = view
            publish(game.state.value)
        }
    }

    override fun askHintWhy() {
        val g = game.state.value ?: return
        if (!hintOn || g.phase != Phase.HUMAN_TO_MOVE) return
        val plan = hintPlan(g) ?: return
        val sf = hintLine ?: return
        val fen = g.fen
        val ucis = sf.moves.take(6)
        val opening = runCatching { if (bookLoaded) OpeningBook.identify(keys) else null }.getOrNull()
            ?.takeIf { (_, idx) -> keys.lastIndex - idx <= 2 }
        val openingName = opening?.first?.let { listOfNotNull(it.familyZh, it.variationZh).joinToString(" · ") }
        val ideas = opening?.first?.let { runCatching { OpeningBook.ideaCard(it) }.getOrNull()?.ideas }.orEmpty()
        val insight = runCatching {
            Insights.hint(fen, ucis, WinChance.fromLine(sf), sf.mateIn?.takeIf { it > 0 }, openingName, ideas)
        }.getOrNull() ?: return
        val parts = insight.sections.map { WhyPart(it.title, it.body) }.toMutableList()
        // 轮换到备选时，"这一步"用提示卡上的那句（带"几乎只有这步好"之类的前缀）
        if (plan.reason.isNotBlank() && hintCycle > 0) parts[0] = WhyPart(parts[0].title, plan.reason)
        val san = hintHead.removePrefix("走 ").substringAfter("：")
        val question = "为什么走 $san？"
        val online = prefs.allowOnline
        whyView = WhyView(
            ply = g.moves.size, question = question, loading = online, text = null,
            source = WhySource.OFFLINE, sections = if (online) emptyList() else parts,
        )
        publish(g)
        whyJob?.cancel()
        if (!online) return
        val human = g.humanColor
        whyJob = scope.launch {
            val res = try {
                withContext(compute) { llm.explain(hintWhyRequest(fen, ucis, question, parts, human)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ExplainResult.Fallback("offline")
            }
            val onlineParts = (res as? ExplainResult.Ok)?.let { parsePlanText(it.text, parts) }
            whyView = WhyView(
                ply = g.moves.size, question = question, loading = false, text = null,
                source = if (onlineParts != null) WhySource.ONLINE else WhySource.OFFLINE,
                sections = onlineParts ?: parts,
            )
            publish(game.state.value)
        }
    }

    private fun hintWhyRequest(fen: String, ucis: List<String>, question: String, parts: List<WhyPart>, human: Color): ExplainRequest {
        val sans = uciToSans(fen, ucis)
        val facts = runCatching { Facts.of(fen) }.getOrDefault(emptyList())
        val mf = ucis.firstOrNull()?.let { runCatching { MoveAnalyzer.analyze(fen, it) }.getOrNull() }
        val reference = parts.joinToString("\n") { "${it.title}：${it.body.replace("\n", " ")}" }
        return ExplainRequest(
            fen = fen,
            question = "$question\n参考讲解：\n$reference",
            factsJson = Explain.factsJson(fen, facts, mf),
            engineLines = listOf(sans.joinToString(" ")).filter { it.isNotBlank() },
            allowedSan = sans.toSet(),
            viewer = if (human == Color.WHITE) "white" else "black",
            style = ExplainStyle.PLAN,
        )
    }

    /** DeepSeek 按"这一步：/目标：/接下来："三行回答；拆不出至少两段就不用（退回离线）。目标段沿用离线的标题（带阶段）。 */
    private fun parsePlanText(text: String, offline: List<WhyPart>): List<WhyPart>? {
        val heads = listOf("这一步", "目标", "接下来")
        val found = LinkedHashMap<String, String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            val head = heads.firstOrNull { line.startsWith("$it：") || line.startsWith("$it:") } ?: continue
            found[head] = line.substring(head.length + 1).trim()
        }
        if (found.size < 2 || "目标" !in found) return null
        return heads.mapNotNull { h ->
            val body = found[h] ?: return@mapNotNull null
            val title = when (h) {
                "目标" -> offline.getOrNull(1)?.title ?: "你的目标"
                else -> h
            }
            WhyPart(title, body)
        }
    }

    override fun dismissWhy() {
        whyJob?.cancel()
        whyView = null
        publish(game.state.value)
    }

    override fun dismissRuleCard() {
        ruleCardView = null
        publish(game.state.value)
    }

    override fun setPreferences(prefs: CoachPrefs) {
        this.prefs = prefs
        publish(game.state.value)
    }

    // ---------- 对局状态 ----------

    private fun onGame(g: GameUiState?) {
        if (g == null) {
            resetAll()
            _state.value = CoachUiState()
            return
        }
        if (g.gameId != gameId) resetForNewGame(g)
        syncMoves(g)
        pumpAnalyses()
        publish(g)
        pumpBranches(g)
    }

    private fun resetAll() {
        analyzeJob?.cancel(); analyzeJob = null; analyzeKey = null
        branchesJob?.cancel(); branchesJob = null
        whyJob?.cancel(); whyJob = null
        hintMaiaJob?.cancel(); hintMaiaJob = null; hintMaiaFen = null; hintMaia = null; hintMaiaReady = false
        gameId = -1L
        fens.clear(); keys.clear(); moveFacts.clear(); verdicts.clear()
        hintOn = false; hintCycle = 0; hintPlanFor = null; hintPlan = null
        whyView = null; ruleCardView = null
        lastOpening = null; branchesDone = null; branchesView = emptyList()
    }

    private fun resetForNewGame(g: GameUiState) {
        resetAll()
        gameId = g.gameId
        fens += Position.START.fen()
        keys += Position.START.positionKey()
        scope.launch { humanElo = runCatching { game.playerRating().rating }.getOrDefault(800) }
    }

    /** 把 fens/keys/moveFacts 对齐到 moves；检查新追加的步（规则卡、提示自动收起）。 */
    private fun syncMoves(g: GameUiState) {
        val n = g.moves.size
        while (fens.size < n + 1) {
            val i = fens.size - 1
            val rec = g.moves[i]
            fens += rec.fenAfter
            keys += Position.fromFen(rec.fenAfter).positionKey()
            onMoveAppended(g, i, rec)
        }
        if (fens.size > n + 1) {
            while (fens.size > n + 1) {
                fens.removeAt(fens.lastIndex)
                keys.removeAt(keys.lastIndex)
            }
            moveFacts.keys.removeAll { it >= n }
            verdicts.keys.removeAll { it >= n }
            dismissHintInternal()
            whyView?.let { if (it.ply >= n) { whyView = null; whyJob?.cancel() } }
        }
        if (g.phase == Phase.GAME_OVER && hintOn) dismissHintInternal()
    }

    private fun onMoveAppended(g: GameUiState, i: Int, rec: MoveRecord) {
        val mf = runCatching { MoveAnalyzer.analyze(fens[i], rec.uci) }.getOrNull()
        if (mf != null) moveFacts[i] = mf
        if (ruleCardView == null && mf != null) {
            val kind = when {
                mf.isCastle -> RuleKind.CASTLING
                mf.isEnPassant -> RuleKind.EN_PASSANT
                mf.isPromotion -> RuleKind.PROMOTION
                else -> null
            }
            if (kind != null && !rules.seen(kind)) {
                rules.markSeen(kind)
                ruleCardView = ruleCard(kind)
            }
        }
        if (rec.byHuman && hintOn) dismissHintInternal()
    }

    private fun dismissHintInternal() {
        hintOn = false
        hintCycle = 0
        hintPlanFor = null
        hintPlan = null
    }

    // ---------- Stockfish 分析 ----------

    private class SfTask(val fen: String, val nodes: Long, val multiPv: Int)

    private fun analysisOf(positionKey: String): SfResult? =
        cache["$positionKey#mpv1"]

    /** 还需要算的局面（按优先级排）：当前局面（提示也用它）> 判语补算。 */
    private fun wantedAnalyses(g: GameUiState): Map<String, SfTask> {
        val out = LinkedHashMap<String, SfTask>()
        if (g.config.assist == AssistLevel.OFF) return out
        if (!foreground || thermal >= PowerManager.THERMAL_STATUS_SEVERE) return out
        if (g.phase == Phase.GAME_OVER) return out
        val hot = thermal >= PowerManager.THERMAL_STATUS_MODERATE
        val nodes = if (hot) nodesPerPosition / 2 else nodesPerPosition
        val curKey = keys.lastOrNull() ?: return out
        out["$curKey#mpv1"] = SfTask(g.fen, nodes, 1)
        // 点了提示就要几个候选：同一局面再跑一遍 MultiPV 3（节点数一样，三条线分着用），用来挑好想到的那步和轮换
        if (hintOn && g.phase == Phase.HUMAN_TO_MOVE) {
            out["$curKey#mpv3"] = SfTask(g.fen, nodes, 3)
        }
        for (i in g.moves.indices) {
            if (!g.moves[i].byHuman || i in verdicts) continue
            val bk = "${keys[i]}#mpv1"
            val ak = "${keys[i + 1]}#mpv1"
            if (bk !in cache && bk !in out) out[bk] = SfTask(fens[i], nodes, 1)
            if (ak !in cache && ak !in out) out[ak] = SfTask(fens[i + 1], nodes, 1)
        }
        return out
    }

    /**
     * 单跑道分析泵：取消不再需要的在跑任务，然后取第一个还没算过的去跑。
     * 完成的任务会回来再调一次自己，把队列里的下一个顶上来（测试里假引擎是同步的，
     * 靠尾部 isActive 检查继续循环，不会递归爆栈）。
     */
    private fun pumpAnalyses() {
        while (true) {
            val g = game.state.value ?: return
            val wanted = wantedAnalyses(g)
            val running = analyzeJob
            if (running != null && analyzeKey !in wanted.keys) {
                running.cancel()
                analyzeJob = null
                analyzeKey = null
            }
            if (analyzeJob?.isActive == true) return
            val next = wanted.entries.firstOrNull { it.key !in cache && it.key !in failedKeys } ?: return
            val key = next.key
            val task = next.value
            analyzeKey = key
            analyzeJob = scope.launch {
                val result = try {
                    withContext(compute) { engine.analyze(task.fen, task.nodes, task.multiPv) }
                } catch (e: CancellationException) {
                    null   // 被取消：不写缓存、不记失败
                } catch (e: Exception) {
                    // 偶发失败（引擎重启、读超时）重试 2 次，再失败才放弃这个局面
                    val n = (failCounts[key] ?: 0) + 1
                    failCounts[key] = n
                    if (n >= 3) failedKeys += key
                    null
                }
                if (result != null) cache[key] = result
                if (analyzeKey == key) {
                    analyzeJob = null
                    analyzeKey = null
                }
                pumpAnalyses()
                publish(game.state.value)
            }
            if (analyzeJob?.isActive == true) return
        }
    }

    // ---------- 判语 / 胜率 ----------

    private fun fenStm(fen: String): Color =
        if (fen.split(' ').getOrNull(1) == "b") Color.BLACK else Color.WHITE

    /** fens[idx] 局面的人方胜率；没分析出分时，终局局面按结果折算。 */
    private fun winHumanAt(idx: Int, human: Color): Double? {
        val fen = fens.getOrNull(idx) ?: return null
        val key = keys.getOrNull(idx) ?: return null
        val line = analysisOf(key)?.lines?.firstOrNull()
        if (line != null) {
            val w = WinChance.fromLine(line)
            return if (fenStm(fen) == human) w else 1.0 - w
        }
        return terminalWin(fen, human)
    }

    private fun terminalWin(fen: String, human: Color): Double? {
        val p = runCatching { Position.fromFen(fen) }.getOrNull() ?: return null
        return when {
            p.isCheckmate() -> if (p.sideToMove == human) 0.0 else 1.0
            p.isStalemate() || p.isInsufficientMaterial() || p.halfmoveClock >= 100 -> 0.5
            else -> null
        }
    }

    private fun fillVerdicts(g: GameUiState, human: Color) {
        for (i in g.moves.indices) {
            if (!g.moves[i].byHuman || i in verdicts) continue
            val wb = winHumanAt(i, human) ?: continue
            val wa = winHumanAt(i + 1, human) ?: continue
            val best = analysisOf(keys[i])?.bestMove?.takeIf { it.isNotEmpty() }
            verdicts[i] = MoveVerdict.valueOf(
                Verdicts.classify(wb, wa, g.moves[i].uci == best).name,
            )
        }
    }

    // ---------- 气泡 ----------

    private fun bubbleFor(g: GameUiState, human: Color, curFacts: List<Fact>): CoachBubble? {
        val last = g.moves.lastOrNull() ?: return null
        val i = g.moves.lastIndex
        val fenBefore = fens.getOrNull(i) ?: return null
        if (!last.byHuman) {
            val threats = threatsOfMove(i)
            // 上一步人是 MISTAKE/BLUNDER 而对手这步没有新威胁：保留你那句，让你看得到错在哪
            if (threats.isEmpty() && i >= 1 && g.moves[i - 1].byHuman) {
                val pv = verdicts[i - 1]
                if (pv == MoveVerdict.MISTAKE || pv == MoveVerdict.BLUNDER) {
                    val best = analysisOf(keys[i - 1])?.bestMove?.takeIf { it.isNotEmpty() }
                    Explain.ownMove(fens[i - 1], g.moves[i - 1].uci, CoachVerdict.valueOf(pv.name), best, max = 2)
                        .joinToString("").ifEmpty { null }?.let { return CoachBubble(it, BubbleTone.WARN, i - 1) }
                }
            }
            val hanging = curFacts.any { it.kind == FactKind.HANGING && it.side == human.opposite }
            val text = Explain.opponentMove(fenBefore, last.uci, human).firstOrNull() ?: return null
            val tone = if (threats.isNotEmpty() || hanging) BubbleTone.WARN else BubbleTone.INFO
            return CoachBubble(text, tone, i)
        }
        val v = verdicts[i] ?: return null
        val best = analysisOf(keys[i])?.bestMove?.takeIf { it.isNotEmpty() }
        // 坏棋给两句（问题 + "更好的是 X"）；好棋气泡只要一句，详细的留给"为什么？"。
        val bad = v == MoveVerdict.INACCURACY || v == MoveVerdict.MISTAKE || v == MoveVerdict.BLUNDER
        val text = Explain.ownMove(fenBefore, last.uci, CoachVerdict.valueOf(v.name), best, max = if (bad) 2 else 1)
            .joinToString("").ifEmpty { null } ?: return null
        val tone = when (v) {
            MoveVerdict.BEST, MoveVerdict.GOOD -> BubbleTone.PRAISE
            MoveVerdict.INACCURACY -> BubbleTone.INFO
            else -> BubbleTone.WARN
        }
        return CoachBubble(text, tone, i)
    }

    private fun threatsOfMove(ply: Int): List<Fact> {
        moveFacts[ply]?.let { return it.newThreats }
        val g = game.state.value ?: return emptyList()
        val rec = g.moves.getOrNull(ply) ?: return emptyList()
        val fenBefore = fens.getOrNull(ply) ?: return emptyList()
        val mf = runCatching { MoveAnalyzer.analyze(fenBefore, rec.uci) }.getOrNull() ?: return emptyList()
        moveFacts[ply] = mf
        return mf.newThreats
    }

    /** 对手新威胁事实 → THREAT 箭头（映射规则见任务单）。 */
    private fun threatArrows(fact: Fact): List<BoardArrow> = when (fact.kind) {
        FactKind.HANGING -> fact.squares.getOrNull(1)?.let {
            listOf(BoardArrow(it, fact.squares[0], MarkKind.THREAT))
        } ?: emptyList()
        FactKind.FORK -> fact.squares.drop(1).map { BoardArrow(fact.squares[0], it, MarkKind.THREAT) }
        FactKind.PIN, FactKind.SKEWER -> fact.squares.getOrNull(2)?.let {
            listOf(BoardArrow(fact.squares[0], it, MarkKind.THREAT))
        } ?: emptyList()
        FactKind.MATE_THREAT -> fact.squares.getOrNull(1)?.let {
            listOf(BoardArrow(fact.squares[0], it, MarkKind.THREAT))
        } ?: emptyList()
        FactKind.CHECK -> fact.squares.getOrNull(1)?.let {
            listOf(BoardArrow(it, fact.squares[0], MarkKind.THREAT))
        } ?: emptyList()
        else -> emptyList()
    }

    private fun factsOf(fen: String): List<Fact> =
        factsCache.getOrPut(fen) { runCatching { Facts.of(fen) }.getOrDefault(emptyList()) }

    // ---------- 提示 ----------

    private fun hintPlan(g: GameUiState): HintPlan? {
        val curKey = keys.lastOrNull() ?: return null
        val a = cache["$curKey#mpv1"]
        val multi = cache["$curKey#mpv3"]
        val severe = thermal >= PowerManager.THERMAL_STATUS_SEVERE
        var move: String
        var line: SfLine?
        var prefix = ""
        var friendlyNote = ""
        if (multi == null || (!hintMaiaReady && !severe)) {
            // MultiPV 3 / Maia 还没好：一般就等着（几百毫秒到一两秒）；手机太烫不再分析时退回后台的单线结果
            if (!severe || a == null) return null
            move = a.bestMove.ifEmpty { a.lines.firstOrNull()?.moves?.firstOrNull() } ?: return null
            line = a.lines.firstOrNull()
        } else {
            val engineGood = goodCandidates(multi)
            if (engineGood.isEmpty()) return null
            // 几步差不多好时，先给你这个水平更容易想到的那步，引擎的冷门最优放到"再点一下"
            val (good, friendly) = humanFirst(engineGood, hintMaia.takeIf { hintMaiaReady })
            val i = hintCycle % good.size
            line = good[i]
            move = line.moves.first()
            if (hintCycle > 0) {
                prefix = when {
                    good.size <= 1 -> "几乎只有这步好，别的都吃亏。"
                    line === engineGood[0] && friendly -> "引擎最优 ${i + 1}/${good.size}："
                    i == 0 -> if (friendly) "好想到的 1/${good.size}：" else "最好（1/${good.size}）："
                    else -> "备选 ${i + 1}/${good.size}："
                }
            } else if (friendly) {
                friendlyNote = "这步和引擎算的最优差不多好，但更容易想到；再点提示看引擎最优。"
            }
        }
        val usedKey = "$curKey#$move#$prefix#$friendlyNote"
        if (hintPlanFor == usedKey) return hintPlan
        val p = runCatching { Hints.plan(g.fen, move) }.getOrNull() ?: return null
        val mate = line?.mateIn?.takeIf { it > 0 }
        val reason = buildString {
            if (prefix.endsWith("。")) append(prefix)
            append(p.reason)
            if (mate != null) append(if (mate == 1) "" else "照着走下去 $mate 步之内能将死。")
            append(friendlyNote)
        }
        val san = runCatching { Position.fromFen(g.fen).san(Move.parseUci(move)) }.getOrDefault(move)
        hintHead = if (prefix.endsWith("：")) "$prefix$san" else "走 $san"
        hintPlanFor = usedKey
        hintLine = line?.takeIf { it.moves.firstOrNull() == move } ?: SfLine(listOf(move), null, null, depth = 0)
        hintPlan = p.copy(reason = reason)
        return hintPlan
    }

    /**
     * 交叉验证（2026-11-13，Lichess 1000～1400 分实战局面）：引擎最优那步有约 18% 是 1200 分的人几乎不会走的冷门棋，
     * 其中一半多旁边另有一步几乎一样好、普通人更容易想到的。这里把那步排到第一：
     * 和最好那步胜率差 ≤ 3%、Maia（你的等级分）给的概率 ≥ 10% 且是最好那步的 3 倍以上。最好那步是将杀时不换。
     */
    private fun humanFirst(good: List<SfLine>, maia: MaiaResult?): Pair<List<SfLine>, Boolean> {
        if (good.size < 2 || maia == null || maia.moves.isEmpty()) return good to false
        val top = good[0]
        if ((top.mateIn ?: 0) > 0) return good to false
        val prob = maia.moves.associate { it.uci to it.prob }
        val wTop = WinChance.fromLine(top)
        val pTop = prob[top.moves.first()] ?: 0f
        val pick = good.drop(1)
            .filter { WinChance.fromLine(it) >= wTop - FRIENDLY_MAX_DROP }
            .maxByOrNull { prob[it.moves.first()] ?: 0f } ?: return good to false
        val pPick = prob[pick.moves.first()] ?: 0f
        if (pPick < FRIENDLY_MIN_PROB || pPick < FRIENDLY_RATIO * pTop) return good to false
        return (listOf(pick) + good.filter { it !== pick }) to true
    }

    /** 提示用的 Maia 概率（你的等级分），每个局面算一次。 */
    private fun pumpHintMaia(g: GameUiState) {
        if (hintMaiaFen == g.fen) return
        hintMaiaJob?.cancel()
        hintMaiaFen = g.fen
        hintMaia = null
        hintMaiaReady = false
        val fen = g.fen
        val history = fens.toList()
        val oppoElo = g.opponent.elo
        hintMaiaJob = scope.launch {
            val res = runCatching {
                if (!engine.awaitReady()) null
                else withContext(compute) {
                    engine.predict(history, Position.fromFen(fen).legalMoves().map { it.uci() }, humanElo, oppoElo)
                }
            }.getOrNull()
            if (hintMaiaFen != fen) return@launch
            hintMaia = res          // 算不出来就按引擎顺序
            hintMaiaReady = true
            publish(game.state.value)
        }
    }

    /**
     * MultiPV 里和最好那步"差不多好"的线：胜率差 ≤ 7%，或者已经大优（≥ 90%）时仍然大优。
     * 被将死的线、还没出分的线不算。第一条永远是最好的那步。
     */
    private fun goodCandidates(r: SfResult): List<SfLine> {
        val lines = r.lines.filter { it.moves.isNotEmpty() && (it.scoreCp != null || it.mateIn != null) }
        val top = lines.firstOrNull() ?: return emptyList()
        val wTop = WinChance.fromLine(top)
        return lines.filterIndexed { i, l ->
            if (i == 0) return@filterIndexed true
            if ((l.mateIn ?: 1) < 0) return@filterIndexed false
            val w = WinChance.fromLine(l)
            w >= wTop - 0.07 || (wTop >= 0.90 && w >= 0.90)
        }.distinctBy { it.moves.first() }
    }

    // ---------- 开局 ----------

    private fun openingLine(g: GameUiState): OpeningLine? {
        if (!bookLoaded) return null
        val found = runCatching { OpeningBook.identify(keys) }.getOrNull() ?: return null
        val (info, idx) = found
        val inBook = keys.lastIndex - idx <= 2
        val card = runCatching { OpeningBook.ideaCard(info) }.getOrNull()
        val name = listOfNotNull(info.familyZh, info.variationZh).joinToString(" · ")
        return OpeningLine(
            title = if (inBook) name else "已离开开局库（第 ${idx / 2 + 1} 步）",
            eco = info.eco,
            inBook = inBook,
            idea = card?.let { IdeaCardView(it.summary, it.ideas, it.traps) },
        )
    }

    private fun pumpBranches(g: GameUiState) {
        val want = bookLoaded && foreground && g.config.assist != AssistLevel.OFF &&
            g.phase == Phase.HUMAN_TO_MOVE && lastOpening?.inBook == true
        if (!want) {
            branchesJob?.cancel(); branchesJob = null
            branchesDone = null; branchesView = emptyList()
            return
        }
        if (branchesDone == g.fen || branchesJob?.isActive == true) return
        branchesJob?.cancel()
        branchesDone = null
        branchesView = emptyList()
        val fen = g.fen
        val history = fens.toList()
        val oppoElo = g.opponent.elo
        branchesJob = scope.launch {
            val res = runCatching {
                if (!engine.awaitReady()) null
                else withContext(compute) {
                    val p = Position.fromFen(fen)
                    engine.predict(history, p.legalMoves().map { it.uci() }, humanElo, oppoElo)
                }
            }.getOrNull()
            val out = if (res == null) emptyList() else withContext(compute) { branchesOf(fen, res) }
            val cur = game.state.value
            if (cur != null && cur.fen == fen && cur.phase == Phase.HUMAN_TO_MOVE) {
                branchesView = out
                branchesDone = fen
                publish(cur)
            }
        }
    }

    private fun branchesOf(fen: String, res: MaiaResult): List<OpeningBranch> {
        val p = Position.fromFen(fen)
        return res.moves.take(5).mapNotNull { mm ->
            val mv = runCatching { Move.parseUci(mm.uci) }.getOrNull() ?: return@mapNotNull null
            val next = runCatching { p.play(mv) }.getOrNull() ?: return@mapNotNull null
            val info = runCatching { OpeningBook.lookup(next.positionKey()) }.getOrNull()
            val san = runCatching { p.san(mv) }.getOrNull() ?: return@mapNotNull null
            OpeningBranch(san, mm.uci, (mm.prob * 100f).roundToInt(), info?.nameZh, info?.hasIdeaCard == true)
        }
    }

    // ---------- 为什么 ----------

    private fun offlineWhy(
        g: GameUiState, ply: Int, rec: MoveRecord, fenBefore: String, human: Color,
    ): String {
        val lines = if (rec.byHuman) {
            val best = analysisOf(keys.getOrNull(ply) ?: "")?.bestMove?.takeIf { it.isNotEmpty() }
            val v = verdicts[ply]?.let { CoachVerdict.valueOf(it.name) }
            Explain.ownMove(fenBefore, rec.uci, v, best, max = 3)
        } else {
            Explain.opponentMove(fenBefore, rec.uci, human, max = 3)
        }
        return lines.joinToString("")
    }

    private fun buildExplainRequest(
        g: GameUiState, ply: Int, rec: MoveRecord, fenBefore: String, question: String, human: Color,
    ): ExplainRequest {
        val pos = Position.fromFen(fenBefore)
        val mf = runCatching { MoveAnalyzer.analyze(fenBefore, rec.uci) }.getOrNull()
        val facts = runCatching { Facts.of(fenBefore) }.getOrDefault(emptyList())
        val factsJson = Explain.factsJson(fenBefore, facts, mf)
        val lines = ArrayList<String>()
        val allowed = LinkedHashSet<String>()
        // 走之前局面的最佳变化（最多 6 个半回合）
        analysisOf(keys[ply])?.lines?.firstOrNull()?.moves?.take(6)?.let { ucis ->
            val sans = uciToSans(fenBefore, ucis)
            if (sans.isNotEmpty()) {
                lines += sans.joinToString(" ")
                allowed += sans
            }
        }
        // 实际着法 + 走之后局面的 PV 前 4 个半回合（缓存有时）
        val playedSan = runCatching { pos.san(Move.parseUci(rec.uci)) }.getOrDefault(rec.san)
        val afterSans = fens.getOrNull(ply + 1)?.let { afterFen ->
            keys.getOrNull(ply + 1)?.let { analysisOf(it) }?.lines?.firstOrNull()?.moves?.take(4)
                ?.let { uciToSans(afterFen, it) }
        }.orEmpty()
        lines += (listOf(playedSan) + afterSans).joinToString(" ")
        allowed += playedSan
        allowed += afterSans
        return ExplainRequest(
            fen = fenBefore,
            question = question,
            factsJson = factsJson,
            engineLines = lines,
            allowedSan = allowed,
            viewer = if (human == Color.WHITE) "white" else "black",
        )
    }

    private fun uciToSans(fen: String, ucis: List<String>): List<String> {
        var p = runCatching { Position.fromFen(fen) }.getOrNull() ?: return emptyList()
        val out = ArrayList<String>(ucis.size)
        for (u in ucis) {
            val m = runCatching { Move.parseUci(u) }.getOrNull() ?: break
            val san = runCatching { p.san(m) }.getOrNull() ?: break
            out += san
            p = runCatching { p.play(m) }.getOrNull() ?: break
        }
        return out
    }

    // ---------- 规则卡 ----------

    private fun ruleCard(kind: RuleKind) = when (kind) {
        RuleKind.CASTLING -> RuleCard(
            kind, "王车易位",
            "王向车的方向走两格，车跳到王的另一边。一局只能易位一次，王和车都没动过才行。" +
                "被将军时、王经过的格子被攻击时不能易位。",
        )
        RuleKind.EN_PASSANT -> RuleCard(
            kind, "吃过路兵",
            "对方的兵一次走两格、正好停在你的兵旁边时，你可以像它只走了一格那样斜着吃掉它，" +
                "只能在下一步马上吃。",
        )
        RuleKind.PROMOTION -> RuleCard(
            kind, "兵的升变",
            "兵走到对方底线时，必须变成后、车、象或马中的一个，通常选后。",
        )
    }

    private fun pieceZh(t: PieceType) = when (t) {
        PieceType.KING -> "王"; PieceType.QUEEN -> "后"; PieceType.ROOK -> "车"
        PieceType.BISHOP -> "象"; PieceType.KNIGHT -> "马"; PieceType.PAWN -> "兵"
    }

    // ---------- 组装 ----------

    private fun publish(g: GameUiState?) {
        if (g == null) {
            _state.value = CoachUiState()
            return
        }
        val opening = openingLine(g).also { lastOpening = it }
        if (g.config.assist == AssistLevel.OFF) {
            _state.value = CoachUiState(enabled = false, opening = opening)
            return
        }
        val human = g.humanColor
        val humanToMove = g.phase == Phase.HUMAN_TO_MOVE
        val severe = thermal >= PowerManager.THERMAL_STATUS_SEVERE
        val curFacts = factsOf(g.fen)

        fillVerdicts(g, human)

        val eval = if (severe) null else evalView(g, human)
        var bubble = bubbleFor(g, human, curFacts)

        val arrows = ArrayList<BoardArrow>()
        val marks = ArrayList<SquareMark>()
        // 对手上一步的新威胁 → THREAT 箭头（最多 3 条）；对手思考时一个箭头都不画
        if (humanToMove) {
            val last = g.moves.lastOrNull()
            if (last != null && !last.byHuman) {
                var count = 0
                for (f in threatsOfMove(g.moves.lastIndex)) {
                    if (count >= 3) break
                    for (a in threatArrows(f)) {
                        if (count >= 3) break
                        arrows += a
                        count++
                    }
                }
            }
        }
        // 挂着的子：你的 DANGER 脉动（任何时候都画），对方的 CHANCE（只在轮到你时画）
        for (f in curFacts) {
            if (f.kind != FactKind.HANGING || f.squares.isEmpty()) continue
            if (f.side == human.opposite) {
                marks += SquareMark(f.squares[0], MarkKind.DANGER, pulse = true)
            } else if (humanToMove) {
                marks += SquareMark(f.squares[0], MarkKind.CHANCE)
            }
        }

        // 提示
        var hint: HintView? = null
        if (hintOn && humanToMove) {
            val plan = hintPlan(g)
            hint = when {
                plan != null -> {
                    runCatching { Move.parseUci(plan.bestUci) }.getOrNull()?.let {
                        arrows += BoardArrow(it.from.name, it.to.name, MarkKind.HINT)
                    }
                    HintView(hintHead, pending = false, why = plan.reason)
                }
                severe -> HintView(TOO_HOT, pending = false)
                else -> HintView(STILL_THINKING, pending = true)
            }
        }

        var overlay = BoardOverlay(arrows = arrows, marks = marks)
        if (g.config.assist == AssistLevel.MODERATE) {
            overlay = BoardOverlay(
                arrows = arrows.filter { it.kind == MarkKind.THREAT || it.kind == MarkKind.HINT },
                marks = marks.filter { it.kind == MarkKind.DANGER || it.kind == MarkKind.HINT },
            )
            if (bubble?.tone != BubbleTone.WARN) bubble = null
        }

        _state.value = CoachUiState(
            enabled = true,
            opening = opening,
            openingBranches = if (opening?.inBook == true && humanToMove) branchesView else emptyList(),
            eval = eval,
            verdicts = LinkedHashMap(verdicts),
            bubble = bubble,
            overlay = overlay,
            hint = hint,
            why = whyView,
            ruleCard = ruleCardView,
            analyzing = analyzeJob?.isActive == true,
        )
    }

    private fun evalView(g: GameUiState, human: Color): EvalView? {
        if (keys.isEmpty()) return null
        // 当前局面还没算出来（刚走完、或这次分析失败）时沿用最近一个算过的局面，局势条不闪灰。
        val idx = (keys.lastIndex downTo maxOf(0, keys.lastIndex - 4))
            .firstOrNull { winHumanAt(it, human) != null } ?: return null
        val w = winHumanAt(idx, human)!!
        val line = analysisOf(keys[idx])?.lines?.firstOrNull()
        return EvalView(
            winChance = w.toFloat(),
            words = EvalWords.describe(w),
            numberText = if (prefs.showNumbers) numberText(line, fens[idx], human) else null,
        )
    }

    private fun numberText(line: SfLine?, fen: String, human: Color): String? {
        line ?: return null
        val stm = fenStm(fen)
        line.mateIn?.let {
            val m = if (stm == human) it else -it
            return if (m > 0) "M$m" else "-M${-m}"
        }
        val cp = line.scoreCp ?: return null
        val v = if (stm == human) cp else -cp
        return String.format(Locale.US, "%+.1f", v / 100.0)
    }

    private companion object {
        /** 温控 SEVERE（或还没有任何分析结果）时第 1 级提示的通用提问。 */
        private const val FRIENDLY_MAX_DROP = 0.03
        private const val FRIENDLY_MIN_PROB = 0.10f
        private const val FRIENDLY_RATIO = 3f
        const val TOO_HOT = "手机有点烫，教练先歇一会儿，这步自己想想。"
        const val STILL_THINKING = "教练还在想，稍等……"
        val BAD_VERDICTS = setOf(MoveVerdict.INACCURACY, MoveVerdict.MISTAKE, MoveVerdict.BLUNDER)
    }
}
