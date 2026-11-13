package app.chessy.game

import app.chessy.ui.board.BoardOverlay
import kotlinx.coroutines.flow.StateFlow

/*
 * M2 教练层的约定（Claude 维护，只读）：界面和教练逻辑之间唯一的接口。
 * 界面只通过 AppGraph.coachController(context) 拿到它，只读 [CoachController.state]、只调下面这些方法。
 * 教练控制器自己订阅 GameController 的状态，界面不用把局面传给它。
 *
 * 辅助档位（NewGameConfig.assist）的过滤在控制器里做，界面照 state 画就行：
 * - FULL：全部内容。
 * - MODERATE：只在有危险时提醒——overlay 只含 THREAT / DANGER，bubble 只在 tone = WARN 时给；开局条、局势条、判语、提示照常。
 * - OFF：enabled = false，除 opening 外全部为空；界面隐藏提示按钮、局势条、判语和"为什么？"。
 */
interface CoachController {
    val state: StateFlow<CoachUiState>

    /**
     * 提示：第一次直接给出当前最好的一步（棋盘上画 HINT 箭头 + 一句原因）；提示还开着时再点，
     * 在几步差不多好的走法之间轮换（只有一步好棋时会说明）。轮到对手、对局结束、OFF 档时无效果。
     */
    fun requestHint()

    /** 收起提示（人方走子后控制器也会自动收起）。 */
    fun dismissHint()

    /** "为什么？"：讲解第 [ply] 个半回合（0 起，对应 GameUiState.moves 下标）。结果写进 state.why。 */
    fun askWhy(ply: Int)

    /**
     * 提示卡上的"为什么"：在棋盘上一页一页讲这一步、这个阶段的目标、接下来几步。结果写进 state.walk；没有提示时无效果。
     * 人方走子、局面变了或 [dismissWalk] 时收起。
     */
    fun askHintWhy() {}

    fun dismissWalk() {}

    fun dismissWhy()

    fun dismissRuleCard()

    /** 设置页的两个开关，App 启动和设置变化时由界面调用。 */
    fun setPreferences(prefs: CoachPrefs)
}

data class CoachPrefs(
    /** 局势条旁边显示 "+1.3" 这类数字。默认关（新手只看文字）。 */
    val showNumbers: Boolean = false,
    /** 允许联网讲解（DeepSeek）。关掉或断网时"为什么？"用离线模板。 */
    val allowOnline: Boolean = true,
)

data class CoachUiState(
    /** assist != OFF 且有进行中的对局。 */
    val enabled: Boolean = false,
    /** ① 开局条。没有对局时为 null。 */
    val opening: OpeningLine? = null,
    /** ① 开局树：当前局面下一步的常见走法（Maia 在人方等级分下的概率，从高到低，最多 5 条）；离开开局库后为空。 */
    val openingBranches: List<OpeningBranch> = emptyList(),
    /** 局势条（人方视角）；还没算出来时为 null。 */
    val eval: EvalView? = null,
    /** 人方每步的判语：ply（GameUiState.moves 下标）→ 判语。只含人方着法，分析完一步加一步。 */
    val verdicts: Map<Int, MoveVerdict> = emptyMap(),
    /** 教练气泡：当前最该说的一句话。 */
    val bubble: CoachBubble? = null,
    /** 棋盘教学标记，直接传给 ChessBoard(overlay = ...)。 */
    val overlay: BoardOverlay = BoardOverlay.NONE,
    /** ③ 当前提示（点一次就给答案）；没在提示时为 null。 */
    val hint: HintView? = null,
    /** "为什么？"的讲解；没在看时为 null。 */
    val why: WhyView? = null,
    /** 提示的"为什么"讲解（非空时棋盘显示讲解里的局面，下面是翻页卡片）。 */
    val walk: WalkView? = null,
    /** 第一次遇到易位 / 吃过路兵 / 升变时的规则卡（每种一生只弹一次）。 */
    val ruleCard: RuleCard? = null,
    /** Stockfish 正在算（界面可以显示一个很小的进度点，不要显眼）。 */
    val analyzing: Boolean = false,
)

data class OpeningLine(
    /** 顶部一行的文字，例如 "意大利开局 · 双马防御"；离开开局库后为 "已离开开局库（第 7 步）"。 */
    val title: String,
    /** ECO 编号，例如 "C55"；离开开局库后为最后一个已知开局的编号。 */
    val eco: String?,
    val inBook: Boolean,
    /** 当前（或最后一个已知）开局的思路卡；没有时为 null。 */
    val idea: IdeaCardView?,
)

data class IdeaCardView(
    val summary: String,
    val ideas: List<String>,
    val traps: List<String>,
)

data class OpeningBranch(
    val san: String,
    val uci: String,
    /** 0～100 的整数百分比。 */
    val percent: Int,
    /** 走这步以后到达的已命名开局的中文名（"意大利开局"）；不是命名局面时为 null。 */
    val nameZh: String?,
    val hasIdeaCard: Boolean,
)

data class EvalView(
    /** 人方胜率 0..1。 */
    val winChance: Float,
    /** "势均力敌"、"你稍好" 等。 */
    val words: String,
    /** CoachPrefs.showNumbers 时为 "+1.3" / "-0.4" / "M3" / "-M2"（人方视角）；否则 null。 */
    val numberText: String?,
)

enum class MoveVerdict(val zh: String) {
    BEST("最佳"),
    GOOD("好棋"),
    INACCURACY("不精确"),
    MISTAKE("错误"),
    BLUNDER("严重错误"),
}

enum class BubbleTone { INFO, WARN, PRAISE }

data class CoachBubble(
    val text: String,
    val tone: BubbleTone,
    /** 这句话说的是哪一步（GameUiState.moves 下标）；界面可以据此给"为什么？"按钮。 */
    val ply: Int?,
)

data class HintView(
    /** 提示的这一步（"走 Nc3"，轮换时带"备选 2/3："）；还没算好时是"教练还在想"。 */
    val text: String,
    /** 还在算，算好后同一个提示会更新成答案。 */
    val pending: Boolean,
    /** 这一步的一句原因；非空时提示卡上有"为什么"按钮，点了走 [CoachController.askHintWhy]。 */
    val why: String? = null,
)

enum class WhySource { ONLINE, OFFLINE }

data class WhyView(
    val ply: Int,
    /** 问题，例如 "为什么 h3 不好？"。 */
    val question: String,
    val loading: Boolean,
    /** loading 时为 null。 */
    val text: String?,
    /** ONLINE = DeepSeek 讲解（已过校验）；OFFLINE = 离线模板（断网、关闭联网或校验不过）。 */
    val source: WhySource,
)

enum class RuleKind { CASTLING, EN_PASSANT, PROMOTION }

data class RuleCard(
    val kind: RuleKind,
    val title: String,
    val body: String,
)

/** 提示的"为什么"：一页一页在棋盘上讲。 */
data class WalkView(val steps: List<WalkPage>)

/** 一页：棋盘显示 [fen]，[lastMove]（UCI）高亮，叠加 [overlay]；下面写 [title] 和 [text]。 */
data class WalkPage(
    val title: String,
    val text: String,
    val fen: String,
    val lastMove: String?,
    val overlay: BoardOverlay,
)
