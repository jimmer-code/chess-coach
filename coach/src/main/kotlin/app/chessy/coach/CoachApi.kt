package app.chessy.coach

import app.chessy.core.Color
import app.chessy.core.PieceType
import app.chessy.core.Position

/*
 * :coach 的公开接口（Claude 维护，签名和字段含义不能改；需要更多参数时加在末尾并给默认值）。
 * 纯 JVM、纯函数、离线可用。局面用 FEN，着法用 UCI，格子用 "e4" 这样的字符串。
 *
 * 子力价值统一用：兵 1、马 3、象 3、车 5、后 9；王在"吃子划不划算"里视为无穷大（永远不能被交换掉）。
 * 中文措辞：棋子叫 王 后 车 象 马 兵；格子小写（"f7"）；着法写 SAN（"Nxe5"、"O-O"），不写 UCI。
 */

/** 事实类型。每种的 [Fact.side]、[Fact.squares] 含义见各项注释。 */
enum class FactKind {
    /** 正在将军。side = 将军的一方；squares = [被将的王, 将军的子...]。 */
    CHECK,

    /** 杀棋威胁：如果 side 现在能走（对方"空着"），一步就能将死。squares = [from, to]（任取一种杀法）。 */
    MATE_THREAT,

    /**
     * 挂着的子：对方的子（王除外）被 side 攻击，并且 side 先吃它的静态交换（SEE）净得 > 0。
     * SEE 要按真实规则：双方每次都用最便宜的子吃回，可以随时停手；王只在吃完后那一格不再被攻击时才能参与吃子
     * （所以"只有王保护、但那一格还被别的子盯着"的子算挂着）；被绝对牵制的子不能参与；车、象、后后面排队的子（X 光）要算上。
     * side = 能吃到便宜的一方；squares = [目标格, 攻击者格...（按价值从低到高，同价按格子字典序）]；value = SEE 净得子力，> 0。
     */
    HANGING,

    /**
     * 双击 / 捉双：side 的一个子同时攻击对方 ≥2 个"有效目标"——王，或比攻击者贵的子，或没保护的子（兵也算）。
     * 攻击者本身如果会被白吃（攻击它的子更便宜，或它没保护而被攻击），只有目标里有王时才算。
     * squares = [攻击者格, 目标格...]。
     */
    FORK,

    /**
     * 牵制：side 的车/象/后，沿线依次是对方的子 A、再后面是对方更贵的子 B（或王）。
     * squares = [牵制者, A, B]；detail = "absolute"（B 是王，A 依规则不能动）或 "relative"。
     * A 比 B 贵或等价时不算（那叫串击）。relative 只在"A 走开后吃 B 划算"时才算：B 比牵制者贵，或 B 没有保护
     * （例如开局 Bc4 对着 f7 兵和 g8 马，马有车保护、和象等价，不算牵制）。
     */
    PIN,

    /**
     * 串击：side 的车/象/后直接攻击对方的贵子 A（或将军），A 让开后能吃到线后面的子 B；
     * A 比 B 贵（或是王），且吃 B 是划算的（B 没保护，或 B 比牵制者贵）。squares = [攻击者, A, B]。
     */
    SKEWER,

    /**
     * 被困的子：对方的马/象/车/后正被 side 攻击，而且它所有的走法（含原地不动）都会被白吃或亏子。
     * squares = [该子所在格]。
     */
    TRAPPED,

    /** 子力：side = 子力多的一方（相等时 WHITE）；value = 多出的分数（≥0）。squares 为空。 */
    MATERIAL,

    /**
     * 出子：side = 被描述的一方；value = 还停在初始格的马和象的个数（b1 c1 f1 g1 / b8 c8 f8 g8 上的本方马象）。
     * 只在开局阶段（全盘 fullmove ≤ 15）输出，value = 0 时不输出。
     */
    DEVELOPMENT,

    /**
     * 王的安全：side = 被描述的一方。detail 取值：
     * "castled"（王在 g/c 列且已易位位置，前方至少 2 个兵）、"can_castle"（还有易位权）、
     * "center_open"（王还在 e/d 列、失去易位权或还没易位，并且 d/e 列有一条对它半开放或全开放）。每方最多一条。
     */
    KING_SAFETY,

    /** 中心：side = 被描述的一方；value = side 攻击到的 d4 e4 d5 e5 格数（0～4，含被己方占据的格）。每方一条。 */
    CENTER,

    /**
     * 兵形：side = 被描述的一方；每个问题一条。detail 为 "doubled:<列>"、"isolated:<列>"、"passed:<格>"（通路兵）。
     * squares = 涉及的兵所在格。
     */
    PAWN_STRUCTURE,
}

data class Fact(
    val kind: FactKind,
    val side: Color,
    val squares: List<String>,
    val value: Int = 0,
    val detail: String = "",
)

/** 一步棋本身做了什么（给讲解和提示用）。 */
data class MoveFacts(
    val uci: String,
    val san: String,
    val mover: Color,
    val piece: PieceType,
    /** 吃掉的子（吃过路兵是 PAWN）；没吃子为 null。 */
    val captured: PieceType?,
    val isCheck: Boolean,
    val isMate: Boolean,
    val isCastle: Boolean,
    val isPromotion: Boolean,
    val isEnPassant: Boolean,
    /** 马或象第一次离开初始格。 */
    val develops: Boolean,
    /** 走完以后 mover 新产生的威胁 = [Facts.newThreats]。 */
    val newThreats: List<Fact>,
    /** 走完以后 mover 自己挂着、而走之前没挂着的子（HANGING，side = 对方）。 */
    val leavesHanging: List<Fact>,
    /** 走之前 mover 挂着、走完以后不再挂着的子（走完以后的格子，含被走的子本身）。 */
    val rescues: List<String>,
)

object Facts {
    /**
     * 一个局面的全部静态事实（双方都算）。
     * 排序：先按 kind 在 [FactKind] 里的声明顺序，同 kind 内先 WHITE 后 BLACK，再按 squares 字典序。
     * 局面必须合法；非法 FEN 抛 IllegalArgumentException。
     */
    fun of(fen: String): List<Fact> = FactsEngine.of(fen)

    /**
     * 一步棋新产生的威胁：走完 [uci] 以后，Facts.of(新局面) 里 side == 走棋方、kind 属于
     * CHECK / MATE_THREAT / HANGING / FORK / PIN / SKEWER / TRAPPED 的事实，
     * 减去走之前（Facts.of(fenBefore)）已经存在的同一条事实（kind + side + squares 全等算同一条；
     * 被走的子换了格子，自然算新的）。顺序同 [of]。
     */
    fun newThreats(fenBefore: String, uci: String): List<Fact> = FactsEngine.newThreats(fenBefore, uci)
}

object MoveAnalyzer {
    /** [uci] 必须是 [fenBefore] 里的合法着法，否则抛 IllegalArgumentException。 */
    fun analyze(fenBefore: String, uci: String): MoveFacts =
        analyzeFull(Position.fromFen(fenBefore), uci).moveFacts
}

/** 每步判语。 */
enum class Verdict(val zh: String) {
    BEST("最佳"),
    GOOD("好棋"),
    INACCURACY("不精确"),
    MISTAKE("错误"),
    BLUNDER("严重错误"),
}

object Verdicts {
    /**
     * 按走棋方胜率下降量判定（胜率 0..1，Lichess 公式，由 App 用 Stockfish 分数算好传进来）：
     * playedBest → BEST；否则 下降 ≥ 0.15 → BLUNDER，≥ 0.10 → MISTAKE，≥ 0.05 → INACCURACY，其余 GOOD。
     * 例外：走之前胜率 ≥ 0.97 且走完仍 ≥ 0.90（大优之下随便走），最多判 INACCURACY；
     * 走之前胜率 ≤ 0.03（已经输定），最多判 INACCURACY。
     */
    fun classify(winBefore: Double, winAfter: Double, playedBest: Boolean): Verdict {
        if (playedBest) return Verdict.BEST
        // 加一点点 epsilon 抵消 0.6-0.45 = 0.149999… 这类浮点误差，保证 ≥ 边界按字面生效
        val drop = winBefore - winAfter + 1e-9
        var v = when {
            drop >= 0.15 -> Verdict.BLUNDER
            drop >= 0.10 -> Verdict.MISTAKE
            drop >= 0.05 -> Verdict.INACCURACY
            else -> Verdict.GOOD
        }
        if ((winBefore >= 0.97 && winAfter >= 0.90) || winBefore <= 0.03) {
            if (v == Verdict.BLUNDER || v == Verdict.MISTAKE) v = Verdict.INACCURACY
        }
        return v
    }
}

object EvalWords {
    /**
     * 局势条旁边的一句话（viewer 视角胜率 0..1）：
     * ≥0.90 "你大优"，≥0.70 "你占优"，≥0.57 "你稍好"，>0.43 "势均力敌"，>0.30 "对方稍好"，>0.10 "对方占优"，其余 "对方大优"。
     */
    fun describe(winForViewer: Double): String = when {
        winForViewer >= 0.90 -> "你大优"
        winForViewer >= 0.70 -> "你占优"
        winForViewer >= 0.57 -> "你稍好"
        winForViewer > 0.43 -> "势均力敌"
        winForViewer > 0.30 -> "对方稍好"
        winForViewer > 0.10 -> "对方占优"
        else -> "对方大优"
    }
}

/** 三级提示的内容。三级依次给出，界面每点一次往下走一级。 */
data class HintPlan(
    /** 第 1 级：一句提问 / 提醒，不说出答案，不出现最佳着法的 SAN 和目标格。 */
    val question: String,
    /** 第 2 级：2～3 个值得考虑的本方棋子所在格，一定包含最佳着法的起点格；不按"答案在第一个"的顺序（按格子字典序）。 */
    val focusSquares: List<String>,
    /** 第 3 级：最佳着法（UCI），界面画箭头。 */
    val bestUci: String,
    /** 第 3 级：一句原因，必须提到最佳着法的 SAN。 */
    val reason: String,
)

object Hints {
    /**
     * [bestUci] 是 Stockfish 的最佳着法；[alternatives] 是 MultiPV 的第 2、3 条线的第一步（可空）。
     * 必须合法，否则抛 IllegalArgumentException。
     */
    fun plan(fen: String, bestUci: String, alternatives: List<String> = emptyList()): HintPlan =
        hintPlan(fen, bestUci, alternatives)
}

object Explain {
    /**
     * 对手刚走的一步，教练气泡里的话。[viewer] 是人方（看的人）。
     * 按固定顺序挑：① 这步新产生的威胁（MATE_THREAT > CHECK > FORK > HANGING > PIN > SKEWER > TRAPPED）
     * → ② 你现在挂着的子（不论是不是这步造成的）→ ③ 这步本身的意图（吃子 / 出子 / 易位 / 抢中心 / 升变）。
     * 每类最多一句，总共最多 [max] 句；什么都没有时返回一句中性描述（"它的马走到了 f6。"）。
     * 例："它的象正瞄着你 f7 那个兵。"、"小心：它的马同时在捉你的车和后。"
     */
    fun opponentMove(fenBefore: String, uci: String, viewer: Color, max: Int = 2): List<String> =
        opponentMoveText(fenBefore, uci, viewer, max)

    /**
     * 人方自己刚走的一步：结合判语说一到两句。[bestUci] 是走之前 Stockfish 的最佳着法（可空）。
     * 好棋/最佳：说这步做成了什么；不精确/错误/严重错误：先说问题（例如"这步让你 e5 的马没人保护了"），
     * 再说更好的着法（"更好的是 Nf3：先把王翼的马出动。"）。最多 [max] 句。
     */
    fun ownMove(fenBefore: String, uci: String, verdict: Verdict?, bestUci: String?, max: Int = 2): List<String> =
        ownMoveText(fenBefore, uci, verdict, bestUci, max)

    /** 一条事实的中文句子。[viewer] 决定用"你 / 它"称呼（side == viewer 时用"你"）。 */
    fun fact(fact: Fact, fen: String, viewer: Color): String =
        factSentence(fact, Position.fromFen(fen), viewer)

    /**
     * 给 LLM 的事实 JSON（紧凑、稳定字段顺序），内容：fen、轮走方、[facts]（kind/side/squares/value/detail）、
     * 可选的 move（MoveFacts 的主要字段，SAN 形式）。用 kotlinx 以外的手写序列化也可以，但输出必须是合法 JSON。
     */
    fun factsJson(fen: String, facts: List<Fact>, move: MoveFacts? = null): String =
        factsJsonText(fen, facts, move)
}

enum class GamePhase { OPENING, MIDDLEGAME, ENDGAME }

enum class WalkMarkKind { FOCUS, GOOD, BAD }

data class WalkArrow(val from: String, val to: String, val mine: Boolean)

data class WalkMark(val square: String, val kind: WalkMarkKind)

/** 讲解的一页：棋盘显示 [fen]（[lastMove] 是上一步，UCI），画 [arrows]、点亮 [marks]，下面一两句 [text]（不含着法记号）。 */
data class WalkStep(
    val title: String,
    val text: String,
    val fen: String,
    val lastMove: String?,
    val arrows: List<WalkArrow>,
    val marks: List<WalkMark>,
)

/** 提示的"为什么"：这一步 → 这个阶段的目标（每个一页）→ 接下来几步摆在棋盘上。 */
data class HintWalk(val phase: GamePhase, val steps: List<WalkStep>)

object Insights {
    /**
     * [line] 是引擎主线（UCI，第一步就是提示的那步）；[win] 是走这步后轮走方的胜率（0..1）；
     * [openingName]、[openingIdeas] 来自开局库（还在开局库里时给）。
     */
    fun walkthrough(
        fen: String,
        line: List<String>,
        win: Double,
        mateIn: Int? = null,
        openingName: String? = null,
        openingIdeas: List<String> = emptyList(),
    ): HintWalk = hintWalk(fen, line, win, mateIn, openingName, openingIdeas)

    /** 一步棋的大白话（"马 f3→d4，吃兵"），不用着法记号。 */
    fun moveWords(fen: String, uci: String): String =
        app.chessy.coach.moveWords(app.chessy.core.Position.fromFen(fen), app.chessy.core.Move.parseUci(uci))

    fun phase(fen: String, inBook: Boolean = false): GamePhase = phaseOf(app.chessy.core.Position.fromFen(fen), inBook)
}
