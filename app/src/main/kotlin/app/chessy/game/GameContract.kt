package app.chessy.game

import app.chessy.core.Color
import app.chessy.core.EndReason
import app.chessy.core.GameResult
import app.chessy.core.PieceType
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * 界面层（ui 包）和对局逻辑（game、data、engine 包）之间的唯一约定。
 * 由 Claude 维护：实现方和使用方都不能改已有签名和字段含义，需要加东西先在报告里提。
 * 局面用 FEN，着法用 UCI，格子用 "e4" 这样的名字（与 _common.md 一致）。
 */

/*
 * 电脑性格（PLAN 3.2 / ⑦）由实现每局随机决定，对界面完全不可见（Jimmy 2026-11-12：不要让我知道对方的性格）。
 * 所以这里没有 Personality：界面拿不到、也不能显示性格；对手名字从和性格无关的名字池里随机取。
 */

/** 玩家等级分估计（自适应难度用）。初始 800 分、0 局。 */
data class PlayerRating(val rating: Int = 800, val games: Int = 0)

/** 执子方选择。 */
enum class SideChoice { WHITE, BLACK, RANDOM }

/** 教学辅助档位（PLAN 5 ②）。M1 只保存，不生效；M2 的教练层用它。 */
enum class AssistLevel { FULL, MODERATE, OFF }

data class NewGameConfig(
    /** 800..2200，步长 100（难度档位见 [eloLevelName]）。adaptive=true 时忽略，由实现按用户等级分估计决定。 */
    val opponentElo: Int = 1000,
    val adaptive: Boolean = false,
    val side: SideChoice = SideChoice.WHITE,
    val assist: AssistLevel = AssistLevel.FULL,
)

/** 等级分对应的难度档位名（新对局页、对手副标题共用）。 */
fun eloLevelName(elo: Int): String = when {
    elo < 900 -> "入门"
    elo < 1100 -> "新手"
    elo < 1300 -> "初级"
    elo < 1500 -> "中级"
    elo < 1700 -> "中高级"
    elo < 1900 -> "高级"
    elo < 2100 -> "专家"
    else -> "大师"
}

/**
 * 对手资料。name 从和性格无关的名字池随机取（例如 "老周"），subtitle 例如 "1200 分 · 初级"，
 * 自适应时 "1200 分 · 自适应"。不得包含任何性格信息。avatar 是 assets 里的图片键，可为空。
 */
data class OpponentProfile(
    val name: String,
    val elo: Int,
    val subtitle: String,
    val avatar: String? = null,
)

data class MoveRecord(
    val uci: String,
    val san: String,
    val fenAfter: String,
    val byHuman: Boolean,
    /** 电脑这一步的"思考时间"（含模拟的停顿），人类走的为 0。 */
    val thinkMs: Long = 0,
)

enum class Phase {
    /** 新对局 / 恢复对局时引擎还没准备好。棋盘可以显示，但不能走。 */
    LOADING,
    HUMAN_TO_MOVE,
    OPPONENT_THINKING,
    GAME_OVER,
}

data class GameUiState(
    val gameId: Long,
    val fen: String,
    val humanColor: Color,
    val sideToMove: Color,
    val phase: Phase,
    val moves: List<MoveRecord>,
    /** 上一步（UCI），用于高亮起止格；对局开始时为 null。 */
    val lastMove: String?,
    /** 被将军的王所在格，例如 "e1"；没有将军时为 null。 */
    val checkSquare: String?,
    /** 只在 HUMAN_TO_MOVE 时非空：起点格 -> 该子全部合法着法（UCI，升变着法四种都列出）。 */
    val legalMoves: Map<String, List<String>>,
    val opponent: OpponentProfile,
    val result: GameResult,
    val endReason: EndReason,
    /** 白方吃掉的黑子 / 黑方吃掉的白子，按被吃顺序。 */
    val capturedByWhite: List<PieceType>,
    val capturedByBlack: List<PieceType>,
    /** 子力差（白减黑，兵 1、马象 3、车 5、后 9）。 */
    val materialDiff: Int,
    val canUndo: Boolean,
    val config: NewGameConfig,
)

/** 一次性事件，界面用来播音效、触感、弹提示。 */
sealed interface GameEvent {
    data class MovePlayed(
        val uci: String,
        val san: String,
        val byHuman: Boolean,
        val capture: Boolean,
        val castle: Boolean,
        val promotion: Boolean,
        val check: Boolean,
        val mate: Boolean,
    ) : GameEvent
    data object IllegalMove : GameEvent
    data class GameEnded(val result: GameResult, val reason: EndReason) : GameEvent
    data class DrawOfferAnswered(val accepted: Boolean) : GameEvent
    /** 引擎出错等，message 是给用户看的中文。 */
    data class Error(val message: String) : GameEvent
}

/** 对局控制器。实现必须是主线程安全的：所有方法都可以在主线程直接调用，耗时工作自己切线程。 */
interface GameController {
    /** 没有进行中的对局时为 null。 */
    val state: StateFlow<GameUiState?>
    val events: SharedFlow<GameEvent>

    /** 玩家当前的等级分估计（新对局页显示"自适应：对手约 xxx 分"用）。 */
    suspend fun playerRating(): PlayerRating

    /** 有未结束的存档时返回它的摘要（给首页"继续对局"按钮用），否则 null。 */
    suspend fun savedGameSummary(): SavedGameSummary?

    fun newGame(config: NewGameConfig)
    /** 恢复最近一局未结束的对局；没有时返回 false。 */
    suspend fun resumeLast(): Boolean

    /** 人走一步（UCI）。不是人走或着法非法时不改状态，并发出 [GameEvent.IllegalMove]。 */
    fun play(uci: String)
    /**
     * 悔棋：回到上一个"轮到人走"的局面。电脑正在思考时取消思考、撤回人的那一步；
     * 电脑已经应着时撤两步；对局已结束（含认输）也可以悔。
     */
    fun undo()
    fun resign()
    /** 提和，电脑按局面决定是否接受，结果通过 [GameEvent.DrawOfferAnswered] 返回。 */
    fun offerDraw()
    /** 当前对局的 PGN（含 Event/Date/White/Black/Result 头）。 */
    fun exportPgn(): String

    /**
     * App 进入后台 / 回到前台，用于暂停电脑思考、释放引擎（PLAN 9）。
     * 由 ChessyApp 通过 ProcessLifecycleOwner 统一调用，界面不要再调。
     */
    fun onAppBackground()
    fun onAppForeground()
}

data class SavedGameSummary(
    val gameId: Long,
    val opponent: OpponentProfile,
    val moveCount: Int,
    val humanColor: Color,
    val updatedAtMillis: Long,
)
