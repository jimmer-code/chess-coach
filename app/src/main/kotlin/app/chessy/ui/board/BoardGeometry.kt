package app.chessy.ui.board

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.floor

/**
 * 棋盘组件内的像素几何（纯计算，JVM 可测）。
 *
 * 组件是正方形。棋盘是 8×8 的正方形，底部贴住组件底部留一个细边框；
 * 棋盘上方留 [headroomSquares] 格，给后排（rank 8）高棋子的头，不能在组件里被裁掉。
 * 左右剩下的空间用来居中棋盘（顶部预留导致高度比宽度多）。
 *
 * [headroomSquares] 由 skin.json 算出：
 * `anchorY / sprite.width * sprite.widthSquares - anchorYInSquare`
 * = 304.18 / 384 × 1.2162 − 0.62 ≈ 0.3434；wood 和 dark 相同。
 */
class BoardGeometry(
    val componentPx: Int,
    val flipped: Boolean = false,
    val headroomSquares: Float = HEADROOM_SQUARES,
    val frameSquares: Float = FRAME_SQUARES,
) {
    /**
     * 一格多少像素。向下取整，保证 8 格 + 顶部预留 + 两条边框一定塞得进组件
     * （向上取整在 300px 这种小尺寸会把后排棋子的头挤出组件外）。
     */
    val cellPx: Int = floor(componentPx / (8f + headroomSquares + 2f * frameSquares)).toInt().coerceAtLeast(1)

    val boardSizePx: Int = cellPx * 8
    val boardLeft: Float = (componentPx - boardSizePx) / 2f
    val boardTop: Float = componentPx - frameSquares * cellPx - boardSizePx
    val framePx: Float = frameSquares * cellPx

    val boardRect: Rect get() = Rect(boardLeft, boardTop, boardLeft + boardSizePx, boardTop + boardSizePx)

    fun columnOf(file: Int): Int = if (flipped) 7 - file else file

    fun rowOf(rank: Int): Int = if (flipped) rank else 7 - rank

    fun screenColumn(square: String): Int = columnOf(fileOf(square))

    fun screenRow(square: String): Int = rowOf(rankOf(square))

    fun squareTopLeft(square: String): Offset {
        val i = squareIndex(square)
        if (i < 0) return Offset(boardLeft, boardTop)
        return Offset(
            boardLeft + screenColumn(square) * cellPx.toFloat(),
            boardTop + screenRow(square) * cellPx.toFloat(),
        )
    }

    fun squareCenter(square: String): Offset {
        val cell = cellPx.toFloat()
        return squareTopLeft(square) + Offset(cell / 2f, cell / 2f)
    }

    /** 棋盘外的点（顶部预留区、边框）返回 null。 */
    fun squareAt(position: Offset): String? {
        if (position.x < boardLeft || position.x >= boardLeft + boardSizePx) return null
        if (position.y < boardTop || position.y >= boardTop + boardSizePx) return null
        val cell = cellPx.toFloat()
        val col = ((position.x - boardLeft) / cell).toInt().coerceIn(0, 7)
        val row = ((position.y - boardTop) / cell).toInt().coerceIn(0, 7)
        val file = if (flipped) 7 - col else col
        val rank = if (flipped) row else 7 - row
        return squareName(file, rank)
    }

    /** 棋盘下方边（动画落点等用不到，留着方便画框）。 */
    val boardBottom: Float get() = boardTop + boardSizePx

    val boardRight: Float get() = boardLeft + boardSizePx

    companion object {
        /** skin.json：王图顶部在棋盘上沿上方约 0.3434 格。 */
        const val HEADROOM_SQUARES = 0.3434f

        /** 细边框宽度（格）。 */
        const val FRAME_SQUARES = 0.05f
    }
}
