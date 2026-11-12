package app.chessy.ui.board

import androidx.compose.runtime.Immutable

/*
 * 棋盘组件的约定（Claude 维护）。ui.board 包由棋盘任务实现，其他界面只通过 ChessBoard(...) 使用它。
 * 已有签名和字段含义不能改；需要加参数时加在末尾并给默认值。
 */

/** 皮肤。素材在 assets/art/<assetDir>/（见 art/README.md 的"App 素材约定"）。 */
enum class BoardSkin(val assetDir: String, val flat: Boolean = false) {
    WOOD("wood"),
    DARK("dark"),

    /** 平面：俯视棋盘 + 2D 棋子（设置里"棋盘样式：平面"），棋盘图和配色沿用对应的立体皮肤。 */
    WOOD_FLAT("wood-flat", flat = true),
    DARK_FLAT("dark-flat", flat = true),
}

/** 教学标记的颜色语义（M2 的教练层会大量使用）。具体色值由棋盘实现按皮肤决定。 */
enum class MarkKind {
    THREAT,     // 红：对方的威胁
    DANGER,     // 红色脉动：你没保护、会被白吃的子
    CHANCE,     // 金：对方送上门的子 / 机会
    HINT,       // 蓝绿：提示 / 建议的着法
    GHOST,      // 半透明：幻影预演
    NEUTRAL,    // 灰：一般说明
}

@Immutable
data class BoardArrow(val from: String, val to: String, val kind: MarkKind)

@Immutable
data class SquareMark(val square: String, val kind: MarkKind, val pulse: Boolean = false)

/** 幻影棋子：在 square 上画一个半透明的 piece（FEN 字母，如 'N'、'q'）。 */
@Immutable
data class GhostPiece(val square: String, val piece: Char)

@Immutable
data class BoardOverlay(
    val arrows: List<BoardArrow> = emptyList(),
    val marks: List<SquareMark> = emptyList(),
    val ghosts: List<GhostPiece> = emptyList(),
) {
    companion object { val NONE = BoardOverlay() }
}

/**
 * 棋盘组件签名（实现见 ChessBoard.kt）：
 *
 * ```
 * @Composable
 * fun ChessBoard(
 *     fen: String,
 *     modifier: Modifier = Modifier,
 *     skin: BoardSkin = BoardSkin.WOOD,
 *     flipped: Boolean = false,                       // true = 黑方在下
 *     lastMove: String? = null,                       // UCI
 *     checkSquare: String? = null,
 *     legalMoves: Map<String, List<String>> = emptyMap(), // 起点格 -> UCI 列表；空表示不允许走子
 *     overlay: BoardOverlay = BoardOverlay.NONE,
 *     showCoordinates: Boolean = true,
 *     onMove: (uci: String) -> Unit = {},             // 升变时组件自己弹选择，回调带升变字母
 *     onIllegalDrop: () -> Unit = {},
 *     onPieceLifted: (square: String) -> Unit = {},   // 拿起棋子（触感、音效用）
 * )
 * ```
 * 组件内部负责：按 fen 变化做走子动画、拿起 / 落下动效、点选和拖拽两种走法、合法落点提示、
 * 升变选择。棋盘始终是正方形，占满给定约束里较短的一边。
 */
internal object BoardContractDoc
