package app.chessy.ui.board

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.floor

/**
 * 棋盘组件内的像素几何（纯计算，JVM 可测）。
 *
 * 组件是正方形。棋盘是 8×8 的正方形，外面一圈 [frameSquares] 宽的外框带；
 * 棋盘上方再留 [headroomSquares] 格，给后排（rank 8）高棋子的头。
 * 外框带在左、右、下三边到棋盘的距离都是 [frameSquares]（坐标写在左/下两条带上），
 * 棋盘水平居中，所以左右还会各多出一条 `headroom / 2` 的背景边——顶部预留只在竖直方向。
 *
 * [headroomSquares] 由 skin.json 算（见 [SkinSpec.headroomSquares]），切换 35° / 60.5°
 * 素材时自动跟着变；[DEFAULT_HEADROOM_SQUARES] 只在 skin.json 还没解析出来时兜底。
 *
 * `showCoordinates = false` 时外框带缩到 [FRAME_SQUARES_NO_COORDS]，棋盘相应变大。
 */
class BoardGeometry(
    val componentPx: Int,
    val flipped: Boolean = false,
    val headroomSquares: Float = DEFAULT_HEADROOM_SQUARES,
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

    /** 棋盘下方边。 */
    val boardBottom: Float get() = boardTop + boardSizePx

    val boardRight: Float get() = boardLeft + boardSizePx

    /** 外框带上沿（左/右/下三条带都到组件边，上沿在棋盘上方 [framePx] 处）。 */
    val frameTop: Float get() = boardTop - framePx

    /** 左边坐标带的中心 x（带从棋盘左沿向左 [framePx]）。 */
    val leftBandCenterX: Float get() = boardLeft - framePx / 2f

    /** 下边坐标带的中心 y。 */
    val bottomBandCenterY: Float get() = boardBottom + framePx / 2f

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

    /** 棋盘外的点（外框带、顶部预留区）返回 null。 */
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

    companion object {
        /**
         * 当前 T-6 素材的顶部预留（304.18 / 384 × 1.2162 − 0.62）。
         * 只是 skin.json 解析出来之前的占位值，实际几何用 [SkinSpec.headroomSquares]。
         */
        const val DEFAULT_HEADROOM_SQUARES = 0.3434f

        /** 旧名字，测试和外部还引用着。 */
        const val HEADROOM_SQUARES = DEFAULT_HEADROOM_SQUARES

        /** 外框带宽度（格）：显示坐标时。 */
        const val FRAME_SQUARES = 0.32f

        /** 外框带宽度（格）：不显示坐标时，棋盘更大。 */
        const val FRAME_SQUARES_NO_COORDS = 0.12f
    }
}
