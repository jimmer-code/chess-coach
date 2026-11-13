package app.chessy.puzzles

import app.chessy.core.Color

/*
 * :puzzles 的公开接口（Claude 维护，签名和字段含义不能改；需要更多参数时加在末尾并给默认值）。
 * 练习模式（PLAN ⑧）的纯逻辑：题目模型、判题状态机、题目分、错题间隔重复、主题中文名。
 * 纯 JVM、无协程、无 IO（主题表从 classpath 资源读）。局面用 FEN，着法用 UCI。
 * 引擎判断（Stockfish）由 :app 算好传进来，这里不依赖引擎。
 */

enum class PuzzlePhase { OPENING, MIDDLEGAME, ENDGAME }

/** 一道题，字段和 Lichess 谜题库一致（题库表结构见 tools/puzzles/README.md）。 */
data class Puzzle(
    /** Lichess PuzzleId，例如 "00sHx"；⑥ 复盘题用 "g:<gameId>:<ply>"。 */
    val id: String,
    /** 对方第一步**之前**的局面（Lichess 原样）。 */
    val fen: String,
    /** UCI。moves[0] 是对方的一步，之后人方、对方交替；最后一步一定是人方的。 */
    val moves: List<String>,
    /** 题目难度分。 */
    val rating: Int,
    val phase: PuzzlePhase,
    /** Lichess 主题键，例如 "fork"、"mateIn2"、"rookEndgame"。 */
    val themes: Set<String>,
    /** Lichess OpeningTags 拆开，第一个是大类（"Italian_Game"）；不是开局题时为空。 */
    val openingTags: List<String> = emptyList(),
)

/** 引擎对"在某局面走某步"的结论，由 :app 用 Stockfish 算。 */
data class MoveJudgement(
    /** 走完这步后，**走这步的一方**的胜率 0..1（Lichess 公式）。 */
    val win: Double,
    /** 对方的最佳应对（UCI）；走完已经将死或无子可动时为 null。 */
    val bestReply: String?,
    /** 走这步的一方在这步之后几步将死对方（这步本身将死时为 0）；没有杀时为 null。 */
    val mateIn: Int? = null,
)

/** 提示：第一次只标出该动的子，第二次画箭头（PLAN ⑧）。 */
sealed interface PuzzleHint {
    data class Piece(val square: String) : PuzzleHint
    data class Arrow(val from: String, val to: String) : PuzzleHint
}

/** [PuzzleSession.submit] 的结果。 */
sealed interface Submit {
    /** 不合法（或现在不该人方走）；状态不变。 */
    data object Illegal : Submit

    /**
     * 走对了（是答案，或这一步直接将死）。[reply] 是对方接着走的一步，已经走进 [PuzzleSession.fen]；
     * [solved] = true 时题解完了，reply 为 null。
     */
    data class Correct(val reply: String?, val solved: Boolean) : Submit

    /**
     * 不是答案、也没有将死：需要引擎判断。状态不变；:app 算出两个 [MoveJudgement] 后调 [PuzzleSession.resolve]。
     * [answer] 是这一步的答案（同一局面）。
     */
    data class NeedsJudge(val fen: String, val played: String, val answer: String) : Submit
}

/** [PuzzleSession.resolve] 的结果。 */
sealed interface Judged {
    /** 最后一步走了别的但同样赢：算解出。"这样也行，答案是 [answer]"。 */
    data class AlternativeSolved(val answer: String) : Judged

    /** 中间某步走了同样好的别的着法：不算错，状态不变，让人再找（"这步也不错，但还有更狠的一步"）。 */
    data object AlsoGoodTryAgain : Judged

    /**
     * 走错：着法已走进 [PuzzleSession.fen]（棋盘显示你这步），[refutation] 是对方的惩罚（UCI，画红箭头）。
     * 这道题从此记为没做对；调 [PuzzleSession.retry] 退回出错前。
     */
    data class Wrong(val refutation: String?) : Judged
}

enum class SessionStatus {
    /** 人方该走。 */
    YOUR_TURN,
    /** 刚走错，等 retry() 或 solution()。 */
    WRONG,
    /** 解完了（自己解出，或看了答案）。 */
    FINISHED,
}

/**
 * 一道题的判题状态机。构造时已经走完 moves[0]（对方的一步），[fen] 是出题局面。
 * 线程不安全，由调用方在同一线程上用。
 */
class PuzzleSession(val puzzle: Puzzle) {
    private val core = SessionCore(puzzle)

    /** 解题方（moves[0] 之后轮到走的一方）。 */
    val solver: Color get() = core.solver

    /** 出题局面（走完 moves[0]）。 */
    val startFen: String get() = core.startFen

    /** 当前局面。 */
    val fen: String get() = core.fen

    /** 当前局面的上一步（UCI），用于高亮；出题局面时是 moves[0]。 */
    val lastMove: String? get() = core.lastMove

    val status: SessionStatus get() = core.status

    /** 是否已记为没做对：走错过或看过答案（任一次即为 true，retry 不清除）。 */
    val failed: Boolean get() = core.failed

    /** 是否使用过提示。使用提示不会把正确走法记为失败。 */
    val usedHint: Boolean get() = core.usedHint

    /** 是否一次做对（FINISHED 且没有走错、没有看答案、没有使用提示）。 */
    val solvedClean: Boolean get() = core.solvedClean

    /** 人方走一步。只在 YOUR_TURN 时有效，否则返回 Illegal。 */
    fun submit(uci: String): Submit = core.submit(uci)

    /**
     * 引擎判断后的结论。[answer] = 答案那步的判断，[played] = 人方这步的判断（同一局面）。
     * 规则见 [Judging.alternativeOk]；最后一步同样好 → AlternativeSolved（FINISHED）；中间步同样好 → AlsoGoodTryAgain；否则 Wrong。
     */
    fun resolve(pending: Submit.NeedsJudge, answer: MoveJudgement, played: MoveJudgement): Judged =
        core.resolve(pending, answer, played)

    /** 走错后退回出错前的局面（YOUR_TURN）。其他状态无效果。 */
    fun retry(): Unit = core.retry()

    /** 提示：第一次 Piece，之后都是 Arrow。不会把正确走法记为失败。非 YOUR_TURN 返回 null。 */
    fun hint(): PuzzleHint? = core.hint()

    /**
     * 看答案：从当前局面（WRONG 时先退回出错前）到解完的剩余着法（人方、对方交替，UCI）。
     * 调用后 status = FINISHED、failed = true、[fen] 是解完后的局面。
     */
    fun solution(): List<String> = core.solution()
}

/** "走了别的但同样好"的判定（PLAN ⑧）。 */
object Judging {
    /** 胜率最多比答案差多少还算同样好。 */
    const val WIN_TOLERANCE = 0.03

    /** 大优：答案和你这步都 ≥ 这个胜率时算同样好。 */
    const val DECISIVE = 0.90

    /**
     * - 答案有杀（mateIn != null）：你这步也要有杀，且不慢于答案。
     * - 否则：played.win ≥ answer.win − [WIN_TOLERANCE]，或两者都 ≥ [DECISIVE]。
     */
    fun alternativeOk(answer: MoveJudgement, played: MoveJudgement): Boolean {
        if (answer.mateIn != null) {
            return played.mateIn != null && played.mateIn <= answer.mateIn
        }
        return played.win >= answer.win - WIN_TOLERANCE ||
                (answer.win >= DECISIVE && played.win >= DECISIVE)
    }
}

/** 题目分（和对局分分开，PLAN ⑧）。只有一道题第一次做时计分；错题本复习、重做不计分。 */
object PuzzleRating {
    const val FLOOR = 400
    const val K_EARLY = 40
    const val K_REGULAR = 16
    const val EARLY_COUNT = 20
    /** 选题范围：你的分数 ± 这个值。 */
    const val WINDOW = 150

    fun expectedScore(player: Int, puzzle: Int): Double =
        1.0 / (1.0 + Math.pow(10.0, (puzzle - player) / 400.0))

    /** 一道计分题之后的新分数。[ratedCount] = 这之前已计分的题数（决定 K）。不低于 [FLOOR]。 */
    fun apply(player: Int, puzzle: Int, solved: Boolean, ratedCount: Int): Int {
        val k = if (ratedCount < EARLY_COUNT) K_EARLY else K_REGULAR
        val score = if (solved) 1.0 else 0.0
        val next = Math.round(player + k * (score - expectedScore(player, puzzle))).toInt()
        return if (next < FLOOR) FLOOR else next
    }

    fun window(player: Int): IntRange = (player - WINDOW)..(player + WINDOW)
}

/** 错题本一项的复习进度。 */
data class ReviewStep(
    /** 0..3，对应 [ReviewSchedule.INTERVAL_DAYS] 的下标。 */
    val stage: Int,
    /** 到期时间（epoch 毫秒）。 */
    val dueAtMs: Long,
)

/** 错题间隔重复：1、3、7、21 天（PLAN ⑥ ⑧）。 */
object ReviewSchedule {
    val INTERVAL_DAYS: List<Int> = listOf(1, 3, 7, 21)

    /** 第一次做错（或复盘题第一次进错题本）：第 0 档，1 天后到期。 */
    fun firstFail(nowMs: Long): ReviewStep =
        ReviewStep(0, nowMs + INTERVAL_DAYS[0] * 86_400_000L)

    /**
     * 到期复习之后：做对 → 下一档（第 3 档做对 = 毕业，返回 null）；做错 → 回到第 0 档。
     * 到期时间都从 [nowMs] 起算。
     */
    fun afterReview(current: ReviewStep, solved: Boolean, nowMs: Long): ReviewStep? {
        if (!solved) return ReviewStep(0, nowMs + INTERVAL_DAYS[0] * 86_400_000L)
        val next = current.stage + 1
        if (next >= INTERVAL_DAYS.size) return null
        return ReviewStep(next, nowMs + INTERVAL_DAYS[next] * 86_400_000L)
    }
}

data class ThemeInfo(
    val key: String,
    /** "双击"。 */
    val zh: String,
    /** "fork"（英文小写，界面上写成"双击 fork"）。 */
    val en: String,
)

/** 练习页上的一个分类（"中局 · 双击"）。 */
data class PuzzleCategory(
    /** 唯一键，例如 "mid-fork"、"end-rook"、"open-mix"。 */
    val key: String,
    val phase: PuzzlePhase,
    val zh: String,
    val en: String,
    /** 命中其中任一主题的题属于这个分类；空集 = 这个阶段的混合。 */
    val themes: Set<String>,
)

object Themes {
    /** 主题键 → 中文名；资源 puzzles/themes.tsv。未知键返回 null。 */
    fun info(key: String): ThemeInfo? = ThemeData.info(key)

    /**
     * 解完以后显示的主题（去掉 short/long/veryLong/oneMove/master/masterVsMaster/superGM/
     * crushing/advantage/equality/opening/middlegame/endgame 这类元标签），按题库顺序。
     */
    fun shown(puzzle: Puzzle): List<ThemeInfo> = ThemeData.shown(puzzle)

    /**
     * 顶部任务文字，例如 "黑先 · 找出将杀"（PLAN ⑧）：mate/mateInN → 找出将杀（mateIn2 起写"两步杀"这类）；
     * crushing/advantage → 找出赢的走法；equality → 找出保住局面的走法；其他 → 找出最好的一步。
     */
    fun goal(puzzle: Puzzle): String = ThemeData.goal(puzzle)

    /** 某阶段的分类，第一项是"混合"。开局阶段只有"混合"，按开局大类分的入口由 :app 从题库查。 */
    fun categories(phase: PuzzlePhase): List<PuzzleCategory> = ThemeData.categories(phase)

    fun category(key: String): PuzzleCategory? = ThemeData.category(key)

    /** OpeningTags 大类（"Italian_Game"）的中文名，查 :openings；查不到时把下划线换成空格返回英文。 */
    fun openingFamilyZh(tag: String): String = ThemeData.openingFamilyZh(tag)
}
