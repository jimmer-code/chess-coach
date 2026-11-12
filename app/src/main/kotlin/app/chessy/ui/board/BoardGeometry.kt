package app.chessy.ui.board

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 棋盘组件内的像素几何（纯计算，JVM 可测）。
 *
 * 组件是正方形。外框是**不对称**的：
 * - 左、下：放坐标的宽带（显示坐标 0.32 格，隐藏坐标 0.12 格）；
 * - 上、右：一条细边（0.10 格）。
 *
 * 先让“棋盘 + 左/右外框”占满组件宽度（左右外框离组件边最多 [MAX_SIDE_INSET_PX]），
 * 高度不够时允许后排棋子的头伸出组件上边界最多 [MAX_TOP_OVERFLOW_SQUARES] 格
 * （[topOverflowPx]），再不够才按高度缩。这样外屏 1168px 宽时棋盘能接近原型。
 *
 * [headroomSquares] 是**可见**棋子头顶高出棋盘上沿多少格（由 [SkinMetrics] 从素材
 * alpha 包围盒算），不是整张图的透明边。它和 skin.json 的 `anchorYInSquare` 等联动，
 * 换 35°/60.5° 素材时自动变。
 *
 * 组件只画外框、棋盘、棋子和坐标；外框之外保持透明（不画 skin.background），
 * 由页面自己的底色透出来。
 */
class BoardGeometry(
    val componentPx: Int,
    val flipped: Boolean = false,
    val headroomSquares: Float = DEFAULT_HEADROOM_SQUARES,
    val frameLeftSquares: Float = FRAME_LEFT,
    val frameBottomSquares: Float = FRAME_BOTTOM,
    val frameTopSquares: Float = FRAME_TOP,
    val frameRightSquares: Float = FRAME_RIGHT,
) {
    private val widthDenominator = 8f + frameLeftSquares + frameRightSquares
    private val heightDenominator = 8f + frameBottomSquares +
        (headroomSquares - MAX_TOP_OVERFLOW_SQUARES).coerceAtLeast(0f)

    private val widthCell = floor(componentPx / widthDenominator).toInt().coerceAtLeast(1)
    private val heightCell = floor(componentPx / heightDenominator).toInt().coerceAtLeast(1)
    private val minSideCell = ceil(
        (componentPx - 2f * MAX_SIDE_INSET_PX) / widthDenominator,
    ).toInt().coerceAtLeast(1)

    /**
     * 优先满足“左右外框离组件边 ≤ 16px”，允许头顶多伸出一点点（≤ 0.05 格）；
     * 如果高棋子需要缩很多，就退回按高度算，宁可左右留白也不让头伸出太多。
     */
    val cellPx: Int = run {
        val preferred = min(widthCell, max(heightCell, minSideCell)).coerceAtLeast(1)
        val overflowSquares =
            ((8f + frameBottomSquares + headroomSquares) * preferred - componentPx) / preferred
        if (overflowSquares <= MAX_TOP_OVERFLOW_SQUARES + 0.05f) {
            preferred
        } else {
            min(widthCell, heightCell).coerceAtLeast(1)
        }
    }

    val boardSizePx: Int = cellPx * 8
    val cell = cellPx.toFloat()

    /** 左右外框带外侧离组件边的距离（目标 ≤ [MAX_SIDE_INSET_PX]）。 */
    val sideInset: Float = (componentPx - widthDenominator * cellPx) / 2f

    val frameLeftPx: Float = frameLeftSquares * cell
    val frameBottomPx: Float = frameBottomSquares * cell
    val frameTopPx: Float = frameTopSquares * cell
    val frameRightPx: Float = frameRightSquares * cell

    /** 棋盘靠下：下边留坐标带。 */
    val boardTop: Float = componentPx - frameBottomPx - boardSizePx

    /** 棋盘左沿（左边是坐标带）。 */
    val boardLeft: Float = sideInset + frameLeftPx

    val boardRight: Float get() = boardLeft + boardSizePx
    val boardBottom: Float get() = boardTop + boardSizePx

    val boardRect: Rect get() = Rect(boardLeft, boardTop, boardRight, boardBottom)

    /** 外框带的外沿。 */
    val frameOuterLeft: Float get() = sideInset
    val frameOuterTop: Float get() = boardTop - frameTopPx
    val frameOuterRight: Float get() = componentPx - sideInset
    val frameOuterBottom: Float get() = componentPx.toFloat()

    /** 可见棋子头顶的 y；小于 0 表示伸出组件上边界。 */
    val headTopY: Float get() = boardTop - headroomSquares * cell

    /** 头顶伸出组件上边界的像素（0 表示完全在组件内）。 */
    val topOverflowPx: Float get() = (-headTopY).coerceAtLeast(0f)

    /** 左边坐标带中心 x（带从外框外沿到棋盘左沿）。 */
    val leftBandCenterX: Float get() = sideInset + frameLeftPx / 2f

    /** 下边坐标带中心 y。 */
    val bottomBandCenterY: Float get() = componentPx - frameBottomPx / 2f

    fun columnOf(file: Int): Int = if (flipped) 7 - file else file

    fun rowOf(rank: Int): Int = if (flipped) rank else 7 - rank

    fun screenColumn(square: String): Int = columnOf(fileOf(square))

    fun screenRow(square: String): Int = rowOf(rankOf(square))

    fun squareTopLeft(square: String): Offset {
        val i = squareIndex(square)
        if (i < 0) return Offset(boardLeft, boardTop)
        return Offset(
            boardLeft + screenColumn(square) * cell,
            boardTop + screenRow(square) * cell,
        )
    }

    fun squareCenter(square: String): Offset = squareTopLeft(square) + Offset(cell / 2f, cell / 2f)

    /** 棋盘外的点（外框带、顶部预留区）返回 null。 */
    fun squareAt(position: Offset): String? {
        if (position.x < boardLeft || position.x >= boardLeft + boardSizePx) return null
        if (position.y < boardTop || position.y >= boardTop + boardSizePx) return null
        val col = ((position.x - boardLeft) / cell).toInt().coerceIn(0, 7)
        val row = ((position.y - boardTop) / cell).toInt().coerceIn(0, 7)
        val file = if (flipped) 7 - col else col
        val rank = if (flipped) row else 7 - row
        return squareName(file, rank)
    }

    companion object {
        /** skin.json / 可见头高算出来之前的占位值（旧 60.5° 素材）。 */
        const val DEFAULT_HEADROOM_SQUARES = 0.3434f

        /** 旧名字，外部还引用着。 */
        const val HEADROOM_SQUARES = DEFAULT_HEADROOM_SQUARES

        /** 左/下坐标带宽度（格）：显示坐标时。 */
        const val FRAME_LEFT = 0.32f
        const val FRAME_BOTTOM = 0.32f

        /** 上/右细边宽度（格）。 */
        const val FRAME_TOP = 0.10f
        const val FRAME_RIGHT = 0.10f

        /** 不显示坐标时左/下带缩到多宽。 */
        const val FRAME_NO_COORDS = 0.12f

        /** 左右外框外沿离组件边的目标最大距离（px）。 */
        const val MAX_SIDE_INSET_PX = 16f

        /** 头顶允许伸出组件上边界的最大格数。 */
        const val MAX_TOP_OVERFLOW_SQUARES = 0.5f
    }
}
