package app.chessy.practice

import app.chessy.game.BubbleTone
import app.chessy.game.WalkView
import app.chessy.puzzles.PuzzlePhase
import app.chessy.ui.board.BoardOverlay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * 练习模式（PLAN ⑧）的约定（Claude 维护，只读）：界面和练习逻辑之间唯一的接口。
 * 界面只通过 AppGraph.practiceController(context) 拿到它，只读 [home] / [state] / [events]、只调下面这些方法。
 * 所有方法在主线程调用，立即返回；耗时的事（查题库、Stockfish 判题）在控制器里异步做，结果写进 state。
 */
interface PracticeController {
    /** 练习页的数据。 */
    val home: StateFlow<PracticeHome>

    /** 做题页的数据。 */
    val state: StateFlow<PuzzleUiState>

    /** 音效 / 触感用的一次性事件。 */
    val events: SharedFlow<PracticeEvent>

    /** 进入练习页时调用，重新统计分数、到期错题、各分类做了多少。 */
    fun refreshHome()

    /** 开始一组练习，出第一道题（status 先 LOADING，再 INTRO）。 */
    fun start(mode: PracticeMode)

    /** 人方走一步（UCI）。只在 YOUR_TURN 时有效，否则发 [PracticeEvent.Illegal]。 */
    fun play(uci: String)

    /** 提示：第一次标出该动的子，第二次画箭头。走对后会标记为“用了提示”，不会判为错题。 */
    fun hint()

    /** 走错以后"再试一次"：退回出错前（WRONG → YOUR_TURN）。 */
    fun retry()

    /** 看答案：一步步演示剩下的着法（status = SOLUTION，演示完 FINISHED）。 */
    fun showSolution()

    /** 下一题（FINISHED 后有效）。一组做完时 status = EMPTY。 */
    fun next()

    /** 解完以后的"为什么"：棋盘演示，结果写进 state.walk。 */
    fun askWhy()

    fun dismissWhy()

    /** 离开做题页：停掉动画和判题。做到一半的题不计分也不进错题本。 */
    fun leave()
}

/** 一组练习从哪儿出题。 */
sealed interface PracticeMode {
    /** 一个分类（[app.chessy.puzzles.PuzzleCategory.key]，如 "mid-fork"、"end-mix"），按题目分出题，不重复。 */
    data class Category(val key: String) : PracticeMode

    /** 开局大类（OpeningTags 第一个，如 "Italian_Game"）里的题。 */
    data class Opening(val family: String) : PracticeMode

    /** 每日 10 题：三个阶段混合（开局 2、中局 5、残局 3），当天固定，做完就是做完。 */
    data object Daily : PracticeMode

    /** 错题本里到期的题，按到期时间先后，不计分。 */
    data object Review : PracticeMode
}

data class PracticeHome(
    val loading: Boolean = true,
    /** 题目分。 */
    val rating: Int = 800,
    /** 已计分的题数；< 20 时界面在分数旁写"定级中"。 */
    val ratedCount: Int = 0,
    val solvedToday: Int = 0,
    val attemptedToday: Int = 0,
    /** 每日 10 题今天做了几道（0..[dailyTotal]）。 */
    val dailyDone: Int = 0,
    val dailyTotal: Int = 10,
    /** 错题本里现在到期的题数。 */
    val dueReviews: Int = 0,
    /** 错题本总题数（含没到期的）。 */
    val reviewTotal: Int = 0,
    /** P2 开局路线训练统计。 */
    val openingDue: Int = 0,
    val openingTrained: Int = 0,
    /** 开局、中局、残局三节，顺序固定。 */
    val sections: List<PracticeSection> = emptyList(),
)

data class PracticeSection(
    val phase: PuzzlePhase,
    /** "开局" / "中局" / "残局"。 */
    val title: String,
    /** 一句说明，如"开局阶段的陷阱和战术"。 */
    val subtitle: String,
    /** 第一项是这个阶段的"混合"。开局节后面是开局大类（按题量从多到少）。 */
    val entries: List<PracticeEntry>,
)

data class PracticeEntry(
    val mode: PracticeMode,
    /** "双击"、"意大利开局"、"混合"。 */
    val title: String,
    /** "fork" 这类英文，没有时为 null。 */
    val subtitle: String?,
    /** 题库里这一类的题数。 */
    val total: Int,
    /** 你做对过的题数。 */
    val solved: Int,
)

enum class PuzzleStatus {
    /** 查题库中。 */
    LOADING,
    /** 正在播放对方的第一步（约 600ms），棋盘不能动。 */
    INTRO,
    YOUR_TURN,
    /** 对方应着动画中，或 Stockfish 判题中（棋盘不能动）。 */
    THINKING,
    /** 走错了：棋盘显示你这步 + 对方惩罚的红箭头；界面给"再试一次""看答案"。 */
    WRONG,
    /** 看答案的演示中。 */
    SOLUTION,
    /** 这道题结束（解出或看了答案）：界面给"下一题""为什么"，显示 [PuzzleUiState.result]。 */
    FINISHED,
    /** 这一组没有题了（分类做完、每日 10 题做完、错题本没有到期的）。 */
    EMPTY,
}

data class PuzzleUiState(
    val mode: PracticeMode? = null,
    val status: PuzzleStatus = PuzzleStatus.LOADING,
    val puzzleId: String? = null,
    /** 当前局面，直接传给 ChessBoard(fen = ...)。 */
    val fen: String = "8/8/8/8/8/8/8/8 w - - 0 1",
    val lastMove: String? = null,
    val checkSquare: String? = null,
    /** 解题方是黑方时为 true（黑方在下）。 */
    val flipped: Boolean = false,
    /** 只在 YOUR_TURN 时非空，直接传给 ChessBoard(legalMoves = ...)。 */
    val legalMoves: Map<String, List<String>> = emptyMap(),
    /** 提示、惩罚箭头、看答案的箭头。 */
    val overlay: BoardOverlay = BoardOverlay.NONE,
    /** 顶部任务："黑先 · 找出将杀"。 */
    val prompt: String = "",
    /** 教练气泡："不对，它会 Rb1 捉死你的后"、"这样也行，答案是 Qh7#"。 */
    val bubble: PracticeBubble? = null,
    /** YOUR_TURN 时可点提示。 */
    val canHint: Boolean = false,
    /** 当前题目分（实时，FINISHED 后已含这题的变化）。 */
    val rating: Int = 800,
    /** 每日 10 题 / 错题本时的进度（第几道 / 共几道）；分类练习时为 null。 */
    val progress: SessionProgress? = null,
    /** FINISHED 时非空。 */
    val result: PuzzleResult? = null,
    /** "为什么"的棋盘演示；非空时棋盘显示演示页的局面（同教练的 WalkView）。 */
    val walk: WalkView? = null,
)

data class PracticeBubble(val text: String, val tone: BubbleTone)

data class SessionProgress(val index: Int, val total: Int)

data class PuzzleResult(
    /** 题目走法完成且没有走错或看答案。使用提示时也为 true，但 [usedHint] 为 true。 */
    val solved: Boolean,
    val puzzleRating: Int,
    /** 这道题是否计分（错题本复习、做过的题不计分）。 */
    val rated: Boolean,
    val ratingBefore: Int,
    val ratingAfter: Int,
    /** "双击 fork"、"底线杀 back rank mate"，解完才给。 */
    val themes: List<String>,
    /** 错题本说明："已加入错题本，明天再练"、"错题本：7 天后再出"、"这道题从错题本毕业了"；无关时为 null。 */
    val reviewNote: String?,
    /** 是否使用过提示。 */
    val usedHint: Boolean = false,
)

sealed interface PracticeEvent {
    /** 棋盘上走了一步（对方第一步、你的一步、对方应着、答案演示都发）。 */
    data class Moved(val capture: Boolean, val check: Boolean, val castle: Boolean, val promotion: Boolean) : PracticeEvent
    data object Correct : PracticeEvent
    data object Wrong : PracticeEvent
    data object Solved : PracticeEvent
    data object Illegal : PracticeEvent
    data class Error(val message: String) : PracticeEvent
}
