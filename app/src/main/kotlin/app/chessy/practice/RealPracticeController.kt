package app.chessy.practice

import app.chessy.coach.Explain
import app.chessy.coach.Insights
import app.chessy.coach.WalkMarkKind
import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.Position
import app.chessy.data.DailySet
import app.chessy.data.PracticeStore
import app.chessy.data.PuzzleAttempt
import app.chessy.data.PuzzleStats
import app.chessy.data.ReviewItem
import app.chessy.game.BubbleTone
import app.chessy.game.WalkPage
import app.chessy.game.WalkView
import app.chessy.puzzles.Judged
import app.chessy.puzzles.MoveJudgement
import app.chessy.puzzles.Puzzle
import app.chessy.puzzles.PuzzleHint
import app.chessy.puzzles.PuzzlePhase
import app.chessy.puzzles.PuzzleRating
import app.chessy.puzzles.PuzzleSession
import app.chessy.puzzles.ReviewSchedule
import app.chessy.puzzles.ReviewStep
import app.chessy.puzzles.Submit
import app.chessy.puzzles.Themes
import app.chessy.sf.WinChance
import app.chessy.ui.board.BoardArrow
import app.chessy.ui.board.BoardOverlay
import app.chessy.ui.board.MarkKind
import app.chessy.ui.board.SquareMark
import java.time.LocalDate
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

/**
 * 真实练习控制器（T-17，PLAN ⑧）：题库 [bank]、存档 [store]、Stockfish 判题 [judger]。
 *
 * 线程约定：全部可变状态只在 [scope]（生产 = 主线程）读写；题库/存档/引擎调用切
 * [ioDispatcher]。一条序列（开题动画、对方应着、判题、答案演示）挂在 [job] 上，
 * [leave] / 下一题会取消它。
 *
 * 引擎只在这两处跑（PLAN 9 / ⑧）：走了不是答案的着法判题（[Submit.NeedsJudge]）、
 * 解完点"为什么"（[askWhy]）。
 */
class RealPracticeController(
    private val bank: PuzzleBank,
    private val store: PracticeStore,
    private val judger: PuzzleJudger,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** 本地日期（yyyy-MM-dd）；测试注入固定值。 */
    private val day: () -> String = { LocalDate.now().toString() },
    private val introMs: Long = 600,
    private val replyMs: Long = 400,
    private val solutionMs: Long = 700,
    /** 进出做题页时调用（AppGraph 接到 EngineHub.setPracticeActive：在做题时教练暂停后台分析）。 */
    private val onActive: (Boolean) -> Unit = {},
) : PracticeController {

    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)

    private val _home = MutableStateFlow(PracticeHome())
    override val home: StateFlow<PracticeHome> = _home
    private val _state = MutableStateFlow(PuzzleUiState())
    override val state: StateFlow<PuzzleUiState> = _state
    private val _events = MutableSharedFlow<PracticeEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<PracticeEvent> = _events

    private var job: Job? = null

    // ---- 当前题 ----
    private var mode: PracticeMode = PracticeMode.Category("mid-mix")
    private var puzzle: Puzzle? = null
    private var session: PuzzleSession? = null
    /** 错题本模式当前这道题（推进/毕业用）。 */
    private var currentReview: ReviewItem? = null
    private var pending: Submit.NeedsJudge? = null
    /** 棋盘上显示的局面和最后一步（可能领先/偏离 session，比如判题中先显示你这步）。 */
    private var pos: Position = Position.START
    private var shownLastMove: String? = null

    // ---- 存档快照（start/refresh/finish 时更新） ----
    private var skill = PuzzleStats(800, 0)
    private var attempts = ArrayList<PuzzleAttempt>()
    private val attemptedIds = HashSet<String>()
    private var reviews = ArrayList<ReviewItem>()

    // ---- 选题游标 ----
    /** 本轮（分类/开局）已出过的题，不重复出。 */
    private val served = HashSet<String>()
    private var reviewQueue = ArrayList<ReviewItem>()
    private var reviewIndex = 0
    private var daily: DailySet? = null

    // ---- 首页静态题数缓存（total 只算一次，solved 每次算） ----
    private var totals: Map<String, Int>? = null
    private var families: List<Pair<String, Int>>? = null

    // ---------- PracticeController ----------

    override fun refreshHome() {
        scope.launch {
            loadProfile()
            _home.value = buildHome()
        }
    }

    override fun start(mode: PracticeMode) {
        onActive(true)
        this.mode = mode
        served.clear()
        pending = null
        currentReview = null
        job?.cancel()
        job = scope.launch {
            loadProfile()
            when (mode) {
                PracticeMode.Review -> {
                    reviewIndex = 0
                    val now = nowMs()
                    reviewQueue = ArrayList(reviews.filter { it.dueAt <= now }.sortedBy { it.dueAt })
                }
                PracticeMode.Daily -> daily = withContext(ioDispatcher) { ensureDaily() }
                else -> Unit
            }
            loadNext()
        }
    }

    override fun play(uci: String) {
        val s = session
        if (s == null || _state.value.status != PuzzleStatus.YOUR_TURN) {
            _events.tryEmit(PracticeEvent.Illegal)
            return
        }
        when (val r = s.submit(uci)) {
            Submit.Illegal -> _events.tryEmit(PracticeEvent.Illegal)
            is Submit.Correct -> {
                applyMove(uci)
                if (r.solved) {
                    // 先冻结棋盘再结算：finish() 在协程里跑，窗口期不能还停在 YOUR_TURN
                    _state.value = _state.value.copy(
                        status = PuzzleStatus.THINKING, legalMoves = emptyMap(), canHint = false,
                    )
                    job = scope.launch { finish() }
                } else {
                    _events.tryEmit(PracticeEvent.Correct)
                    _state.value = _state.value.copy(
                        status = PuzzleStatus.THINKING, legalMoves = emptyMap(), canHint = false,
                        bubble = PracticeBubble("对了，继续", BubbleTone.PRAISE),
                    )
                    job = scope.launch {
                        delay(replyMs)
                        applyMove(r.reply!!)
                        publishTurn()
                    }
                }
            }
            is Submit.NeedsJudge -> {
                pending = r
                applyMove(uci)   // 判题期间先把你这步摆出来
                _state.value = _state.value.copy(
                    status = PuzzleStatus.THINKING, legalMoves = emptyMap(), canHint = false,
                )
                job = scope.launch {
                    val pair = withContext(ioDispatcher) { judger.judge(r.fen, r.answer, r.played) }
                    onJudged(r, pair)
                }
            }
        }
    }

    override fun hint() {
        val s = session ?: return
        if (_state.value.status != PuzzleStatus.YOUR_TURN) return
        when (val h = s.hint() ?: return) {
            is PuzzleHint.Piece -> _state.value = _state.value.copy(
                overlay = BoardOverlay(marks = listOf(SquareMark(h.square, MarkKind.HINT, pulse = true))),
                bubble = PracticeBubble("动这个子", BubbleTone.INFO),
            )
            is PuzzleHint.Arrow -> _state.value = _state.value.copy(
                overlay = BoardOverlay(arrows = listOf(BoardArrow(h.from, h.to, MarkKind.HINT))),
                bubble = PracticeBubble("走这一步", BubbleTone.INFO),
            )
        }
    }

    override fun retry() {
        val s = session ?: return
        if (_state.value.status != PuzzleStatus.WRONG) return
        s.retry()
        syncBoard()
        publishTurn(PracticeBubble("再想想", BubbleTone.INFO))
    }

    override fun showSolution() {
        val s = session ?: return
        val st = _state.value.status
        if (st != PuzzleStatus.YOUR_TURN && st != PuzzleStatus.WRONG) return
        if (st == PuzzleStatus.WRONG) s.retry()   // 先退回出错前，从正确局面开始放
        s.solution()   // 记为没做对，局面到解完
        syncBoard()
        _state.value = _state.value.copy(
            status = PuzzleStatus.THINKING, legalMoves = emptyMap(), canHint = false, overlay = BoardOverlay.NONE,
        )
        // 看答案 = 结算 + 直接打开一步一页的讲解（Jimmy：自己用大按钮一步步翻，不自动连播）
        job = scope.launch {
            finish()
            val p = puzzle ?: return@launch
            runCatching { answerWalk(p, s.solver) }.getOrNull()?.let { _state.value = _state.value.copy(walk = it) }
        }
    }

    override fun next() {
        if (_state.value.status != PuzzleStatus.FINISHED) return
        if (mode == PracticeMode.Review) reviewIndex++
        job = scope.launch { loadNext() }
    }

    /**
     * 答案讲解：一步一页，每页一句大白话（"后 d5→f7，吃兵，将杀"），最后一页点出主题。
     * 直接用题目自带的答案，不跑引擎（Jimmy 2026-11-13：原来的对局式讲解太啰嗦）。
     */
    override fun askWhy() {
        val s = session ?: return
        val p = puzzle ?: return
        if (_state.value.status != PuzzleStatus.FINISHED) return
        val walk = runCatching { answerWalk(p, s.solver) }.getOrNull() ?: return
        _state.value = _state.value.copy(walk = walk)
    }

    private fun answerWalk(p: Puzzle, solver: Color): WalkView {
        val pages = ArrayList<WalkPage>()
        var pos = Position.fromFen(p.fen)
        val intro = Insights.moveWords(pos.fen(), p.moves[0]).trimEnd('。')
        pos = pos.play(Move.parseUci(p.moves[0]))
        pages += WalkPage(
            title = "题目",
            text = "对方刚走：$intro。轮到你。",
            fen = pos.fen(),
            lastMove = p.moves[0],
            overlay = arrowOverlay(p.moves[0], MarkKind.NEUTRAL),
        )
        var mine = 0
        for (i in 1 until p.moves.size) {
            val uci = p.moves[i]
            val byMe = pos.sideToMove == solver
            val words = Insights.moveWords(pos.fen(), uci).trimEnd('。')
            pos = pos.play(Move.parseUci(uci))
            if (byMe) mine++
            pages += WalkPage(
                title = if (byMe) "第 $mine 步 · 你" else "对方的最好应着",
                text = "$words。",
                fen = pos.fen(),
                lastMove = uci,
                overlay = arrowOverlay(uci, if (byMe) MarkKind.HINT else MarkKind.THREAT),
            )
        }
        val theme = Themes.shown(p).firstOrNull { !it.key.startsWith("mate") }
            ?: Themes.shown(p).firstOrNull()
        if (theme != null) {
            val last = pages.last()
            pages[pages.lastIndex] = last.copy(text = last.text + "这就是「${theme.zh}」。")
        }
        return WalkView(pages)
    }

    override fun dismissWhy() {
        _state.value = _state.value.copy(walk = null)
    }

    override fun leave() {
        onActive(false)
        job?.cancel()
        job = null
        pending = null
        // 没做完的题不记录：只有 finish() 才写档
    }

    // ---------- 出题 ----------

    private suspend fun loadNext() {
        _state.value = _state.value.copy(
            mode = mode, status = PuzzleStatus.LOADING, puzzleId = null, result = null, walk = null,
            overlay = BoardOverlay.NONE, bubble = null, legalMoves = emptyMap(), canHint = false,
            checkSquare = null, lastMove = null, rating = skill.rating,
        )
        val next = withContext(ioDispatcher) { pickNext() }
        if (next == null) {
            session = null
            _state.value = _state.value.copy(status = PuzzleStatus.EMPTY, prompt = "")
            return
        }
        begin(next)
    }

    private suspend fun pickNext(): Puzzle? = when (val m = mode) {
        is PracticeMode.Category -> {
            val cat = Themes.category(m.key) ?: return null
            pickWindow(PickFilter(cat.phase, cat.themes))
        }
        is PracticeMode.Opening -> pickWindow(PickFilter(PuzzlePhase.OPENING, family = m.family))
        PracticeMode.Daily -> {
            val d = daily ?: return null
            val id = d.ids.getOrNull(d.doneCount) ?: return null
            bank.byId(id)
        }
        PracticeMode.Review -> {
            val item = reviewQueue.getOrNull(reviewIndex) ?: return null
            currentReview = item
            item.puzzle
        }
    }

    /** 分数窗口 ±150 起放宽到 ±300、±600；排除做过的和本轮出过的。 */
    private suspend fun pickWindow(filter: PickFilter): Puzzle? {
        val excl = attemptedIds + served
        for (w in WINDOWS) {
            bank.pick(filter, skill.rating - w, skill.rating + w, excl)?.let { return it }
        }
        return null
    }

    /** 出一道题：INTRO 显示出题前局面，introMs 后走 moves[0] 再轮到你。 */
    private suspend fun begin(p: Puzzle) {
        val s = try {
            PuzzleSession(p)
        } catch (e: Exception) {
            // 数据异常的题跳过（不重复出不死循环：记进 served 后取下一道）
            served += p.id
            loadNext()
            return
        }
        session = s
        puzzle = p
        served += p.id
        pending = null
        pos = Position.fromFen(p.fen)
        shownLastMove = null
        _state.value = _state.value.copy(
            status = PuzzleStatus.INTRO,
            puzzleId = p.id,
            fen = p.fen,
            lastMove = null,
            checkSquare = null,
            flipped = s.solver == Color.BLACK,
            prompt = Themes.goal(p),
            rating = skill.rating,
            progress = progressOf(),
        )
        delay(introMs)
        applyMove(p.moves[0])
        publishTurn()
    }

    private fun progressOf(): SessionProgress? = when (mode) {
        PracticeMode.Daily -> daily?.let { SessionProgress(it.doneCount + 1, it.ids.size) }
        PracticeMode.Review -> SessionProgress(reviewIndex + 1, reviewQueue.size)
        else -> null
    }

    // ---------- 判题 ----------

    private fun onJudged(req: Submit.NeedsJudge, pair: Pair<MoveJudgement, MoveJudgement>?) {
        if (pending !== req) return   // 过期结果（leave 后、或换了题）
        pending = null
        val s = session ?: return
        // 引擎没算出来（温控 SEVERE / 被抢占 / 失败）：不能冤枉人——不算错，退回去让他再找
        if (pair == null) {
            syncBoard()
            publishTurn(PracticeBubble("这步不是答案，再想想", BubbleTone.INFO))
            return
        }
        val judged = runCatching { s.resolve(req, pair.first, pair.second) }.getOrNull() ?: return
        when (judged) {
            is Judged.AlternativeSolved -> {
                val san = sanOf(req.fen, judged.answer) ?: judged.answer
                job = scope.launch { finish(PracticeBubble("这样也行，答案是 $san", BubbleTone.PRAISE)) }
            }
            Judged.AlsoGoodTryAgain -> {
                syncBoard()
                publishTurn(PracticeBubble("这步也不错，但还有更狠的一步，再找找", BubbleTone.INFO))
            }
            is Judged.Wrong -> {
                _events.tryEmit(PracticeEvent.Wrong)
                _state.value = _state.value.copy(
                    status = PuzzleStatus.WRONG,
                    overlay = arrowOverlay(judged.refutation, MarkKind.THREAT),
                    bubble = PracticeBubble(wrongText(s.fen, judged.refutation, s.puzzle.themes), BubbleTone.WARN),
                )
            }
        }
    }

    /**
     * 走错后的一句话：杀题先说"这里有杀"，再用大白话说对方怎么惩罚（"对方会：马 e7→d5，吃后。"）。
     * 不用 Explain.opponentMove：它讲的是对方这步之后的新威胁，不是这步本身吃了什么。
     */
    private fun wrongText(wrongFen: String, refutation: String?, themes: Set<String>): String {
        val head = when {
            "mateIn1" in themes -> "不对，这里一步就能将杀。"
            themes.any { it == "mate" || it.startsWith("mateIn") } -> "不对，这里有杀棋。"
            else -> "不对。"
        }
        refutation ?: return head
        val words = runCatching { Insights.moveWords(wrongFen, refutation) }.getOrNull()?.trimEnd('。')
            ?: sanOf(wrongFen, refutation)
            ?: return head
        return "${head}对方会：$words。"
    }

    private fun arrowOverlay(uci: String?, kind: MarkKind): BoardOverlay {
        val m = uci?.let { runCatching { Move.parseUci(it) }.getOrNull() } ?: return BoardOverlay.NONE
        return BoardOverlay(arrows = listOf(BoardArrow(m.from.name, m.to.name, kind)))
    }

    private fun sanOf(fen: String, uci: String): String? = runCatching {
        Position.fromFen(fen).san(Move.parseUci(uci))
    }.getOrNull()

    // ---------- 结算 ----------

    private suspend fun finish(forcedBubble: PracticeBubble? = null) {
        val s = session ?: return
        val p = puzzle ?: return
        val solved = !s.failed
        val usedHint = s.usedHint
        val isReview = mode == PracticeMode.Review
        // 看过提示但独立走对时不奖不罚，实际走错或看答案仍按原规则计分。
        val rated = p.id !in attemptedIds && !isReview && (!usedHint || s.failed)
        val before = skill.rating
        val attempt = PuzzleAttempt(
            p.id, p.phase, p.themes, p.openingTags.firstOrNull(), solved, rated, nowMs(), day(),
        )
        // 写档不可取消：一套记录要么全写要么不写
        val (after, note) = withContext(NonCancellable + ioDispatcher) {
            var a = before
            var n: String? = null
            if (rated) {
                a = PuzzleRating.apply(before, p.rating, solved, skill.ratedCount)
                skill = PuzzleStats(a, skill.ratedCount + 1)
                store.saveSkill(skill)
            }
            store.recordAttempt(attempt)
            if (isReview) {
                currentReview?.let { item ->
                    val next = ReviewSchedule.afterReview(ReviewStep(item.stage, item.dueAt), solved, nowMs())
                    if (next == null) {
                        store.deleteReview(p.id)
                        reviews.removeAll { it.puzzle.id == p.id }
                        n = "这道题从错题本毕业了"
                    } else {
                        val up = item.copy(stage = next.stage, dueAt = next.dueAtMs)
                        store.upsertReview(up)
                        reviews.removeAll { it.puzzle.id == p.id }
                        reviews += up
                        n = reviewNote(next)
                    }
                }
            } else if (!solved) {
                val existing = reviews.firstOrNull { it.puzzle.id == p.id }
                val step = existing
                    ?.let { ReviewSchedule.afterReview(ReviewStep(it.stage, it.dueAt), false, nowMs())!! }
                    ?: ReviewSchedule.firstFail(nowMs())
                val item = ReviewItem(p, step.stage, step.dueAtMs)
                store.upsertReview(item)
                reviews.removeAll { it.puzzle.id == p.id }
                reviews += item
                n = if (existing == null) "已加入错题本，明天再练" else reviewNote(step)
            }
            if (mode == PracticeMode.Daily) {
                daily?.let {
                    val d = it.copy(doneCount = it.doneCount + 1)
                    daily = d
                    store.saveDailySet(d)
                }
            }
            a to n
        }
        attemptedIds += p.id
        attempts += attempt
        _events.tryEmit(PracticeEvent.Solved)
        _state.value = _state.value.copy(
            status = PuzzleStatus.FINISHED,
            legalMoves = emptyMap(),
            canHint = false,
            rating = after,
            result = PuzzleResult(
                solved = solved,
                puzzleRating = p.rating,
                rated = rated,
                ratingBefore = before,
                ratingAfter = after,
                themes = Themes.shown(p).map { "${it.zh} ${it.en}" },
                reviewNote = note,
                usedHint = usedHint,
            ),
            bubble = forcedBubble ?: if (solved && usedHint) {
                PracticeBubble("走对了，下次试试自己找出来", BubbleTone.PRAISE)
            } else if (solved) {
                PracticeBubble("漂亮，一次做对", BubbleTone.PRAISE)
            } else {
                PracticeBubble("记住这个手法，明天再来一次", BubbleTone.INFO)
            },
        )
    }

    private fun reviewNote(step: ReviewStep): String {
        val days = ReviewSchedule.INTERVAL_DAYS[step.stage]
        return if (days == 1) "错题本：明天再出" else "错题本：$days 天后再出"
    }

    // ---------- 每日 10 题 ----------

    /** 当天的每日 10 题：没有就按日期做种子随机在题目分附近抽 2 开局 + 5 中局 + 3 残局。 */
    private suspend fun ensureDaily(): DailySet {
        store.dailySet(day())?.let { return it }
        val rng = java.util.Random(runCatching { LocalDate.parse(day()).toEpochDay() }.getOrDefault(0L))
        val ids = ArrayList<String>()
        for ((phase, need) in DAILY_MIX) {
            var pool = emptyList<String>()
            for (w in WINDOWS) {
                pool = bank.candidateIds(phase, skill.rating - w, skill.rating + w)
                    .filter { it !in attemptedIds && it !in ids }
                if (pool.size >= need) break
            }
            val p = pool.toMutableList()
            var took = 0
            while (took < need && p.isNotEmpty()) {
                ids += p.removeAt(rng.nextInt(p.size))
                took++
            }
        }
        return DailySet(day(), ids, 0).also { store.saveDailySet(it) }
    }

    // ---------- 存档快照 / 首页 ----------

    private suspend fun loadProfile() {
        val t = totals ?: computeTotals().also { totals = it }
        val f = families ?: withContext(ioDispatcher) { bank.topOpeningFamilies(12) }.also { families = it }
        val p = withContext(ioDispatcher) {
            Profile(store.skill(), store.attempts(), store.reviews(), store.dailySet(day()), t, f)
        }
        skill = p.skill
        attempts = ArrayList(p.attempts)
        attemptedIds.clear()
        attemptedIds += p.attempts.map { it.puzzleId }
        reviews = ArrayList(p.reviews)
        daily = p.daily
    }

    private data class Profile(
        val skill: PuzzleStats,
        val attempts: List<PuzzleAttempt>,
        val reviews: List<ReviewItem>,
        val daily: DailySet?,
        val totals: Map<String, Int>,
        val families: List<Pair<String, Int>>,
    )

    private suspend fun computeTotals(): Map<String, Int> = withContext(ioDispatcher) {
        val m = LinkedHashMap<String, Int>()
        m["open-mix"] = bank.count(PickFilter(PuzzlePhase.OPENING))
        for (c in Themes.categories(PuzzlePhase.MIDDLEGAME)) {
            m[c.key] = bank.count(PickFilter(PuzzlePhase.MIDDLEGAME, c.themes))
        }
        for (c in Themes.categories(PuzzlePhase.ENDGAME)) {
            m[c.key] = bank.count(PickFilter(PuzzlePhase.ENDGAME, c.themes))
        }
        m
    }

    private fun solvedIn(phase: PuzzlePhase, themes: Set<String>): Int =
        attempts.count { it.solved && it.phase == phase && (themes.isEmpty() || it.themes.any { t -> t in themes }) }

    private fun solvedInFamily(family: String): Int =
        attempts.count { it.solved && it.phase == PuzzlePhase.OPENING && it.family == family }

    private fun buildHome(): PracticeHome {
        val today = day()
        val now = nowMs()
        val opening = mutableListOf(
            PracticeEntry(
                PracticeMode.Category("open-mix"), "混合", null,
                totals?.get("open-mix") ?: 0, solvedIn(PuzzlePhase.OPENING, emptySet()),
            )
        )
        for ((fam, count) in families.orEmpty()) {
            opening += PracticeEntry(
                PracticeMode.Opening(fam), Themes.openingFamilyZh(fam), fam.replace('_', ' '),
                count, solvedInFamily(fam),
            )
        }
        val mid = Themes.categories(PuzzlePhase.MIDDLEGAME).map { c ->
            PracticeEntry(
                PracticeMode.Category(c.key), c.zh, c.en.takeIf { c.themes.isNotEmpty() },
                totals?.get(c.key) ?: 0, solvedIn(PuzzlePhase.MIDDLEGAME, c.themes),
            )
        }
        val end = Themes.categories(PuzzlePhase.ENDGAME).map { c ->
            PracticeEntry(
                PracticeMode.Category(c.key), c.zh, c.en.takeIf { c.themes.isNotEmpty() },
                totals?.get(c.key) ?: 0, solvedIn(PuzzlePhase.ENDGAME, c.themes),
            )
        }
        return PracticeHome(
            loading = false,
            rating = skill.rating,
            ratedCount = skill.ratedCount,
            solvedToday = attempts.count { it.day == today && it.solved },
            attemptedToday = attempts.count { it.day == today },
            dailyDone = daily?.doneCount ?: 0,
            dailyTotal = daily?.ids?.size ?: 10,
            dueReviews = reviews.count { it.dueAt <= now },
            reviewTotal = reviews.size,
            sections = listOf(
                PracticeSection(PuzzlePhase.OPENING, "开局", "开局阶段的陷阱和战术", opening),
                PracticeSection(PuzzlePhase.MIDDLEGAME, "中局", "双击、牵制、杀王这些战术", mid),
                PracticeSection(PuzzlePhase.ENDGAME, "残局", "子少了以后怎么赢、怎么守", end),
            ),
        )
    }

    // ---------- 棋盘 ----------

    private fun applyMove(uci: String) {
        val m = Move.parseUci(uci)
        val capture = pos.isCapture(m)
        val castle = pos.isCastle(m)
        pos = pos.play(m)
        shownLastMove = uci
        _state.value = _state.value.copy(fen = pos.fen(), lastMove = uci, checkSquare = checkSquare())
        _events.tryEmit(PracticeEvent.Moved(capture, pos.isCheck(), castle, m.promotion != null))
    }

    /** 判题退回来（AlsoGood）、retry、看答案前：棋盘回到 session 当前局面。 */
    private fun syncBoard() {
        val s = session ?: return
        pos = Position.fromFen(s.fen)
        shownLastMove = s.lastMove
        _state.value = _state.value.copy(
            fen = pos.fen(), lastMove = shownLastMove, checkSquare = checkSquare(),
            overlay = BoardOverlay.NONE,
        )
    }

    private fun checkSquare(): String? = if (pos.isCheck()) pos.kingSquare(pos.sideToMove).name else null

    private fun publishTurn(bubble: PracticeBubble? = null) {
        _state.value = _state.value.copy(
            status = PuzzleStatus.YOUR_TURN,
            fen = pos.fen(), lastMove = shownLastMove, checkSquare = checkSquare(),
            legalMoves = pos.legalMoves().groupBy({ it.from.name }, { it.uci() }),
            canHint = true,
            overlay = BoardOverlay.NONE,
            bubble = bubble,
            rating = skill.rating,
        )
    }

    companion object {
        /** 选题分数窗口：你的分数 ±150，放宽到 ±300、±600。 */
        private val WINDOWS = intArrayOf(150, 300, 600)
        /** 每日 10 题的阶段配比。 */
        private val DAILY_MIX = listOf(PuzzlePhase.OPENING to 2, PuzzlePhase.MIDDLEGAME to 5, PuzzlePhase.ENDGAME to 3)
    }
}
