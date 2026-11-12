package app.chessy.ui.board

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 棋盘组件内的像素几何（纯计算，JVM 可测）。
 *
 * 0.4.0 起整盘是 **45° 正交**视角：棋盘平面竖向压扁 [rowScale]（= sin 45° ≈ 0.707，
 * 来自 skin.json），一格在屏幕上宽 [cellPx]、高 [rowPx]。棋子贴图用同一台正交相机渲染，
 * 底座中心落在压扁后的格子中心，所以棋盘、棋子、箭头、高亮是同一个投影。
 * 所有"画在棋盘面上"的东西（染色、落点、箭头）按**平面坐标**（方格，[planeTopLeft]）画，
 * 外面套一层 `scale(1, rowScale, pivot = (0, boardTop))`，圆点自然变成透视椭圆。
 *
 * 组件宽 [componentPx]、高 [maxHeightPx]（高度不受限时由调用方取 [contentHeightPx]）。外框是不对称的：
 * - 左、下：放坐标的宽带（显示坐标 0.32 格，隐藏坐标 0.12 格）；
 * - 上、右：一条细边（0.10 格）；上下两条带跟棋盘面一起压扁（压一半，坐标字放得下）；
 * - 下面再露一条棋盘的正面厚度（[edgePx]），立体感从这里来。
 *
 * 先让"棋盘 + 左/右外框"占满组件宽度（左右外框离组件边最多 [MAX_SIDE_INSET_PX]），
 * 高度不够时允许后排棋子的头伸出组件上边界最多 [MAX_TOP_OVERFLOW_SQUARES] 格
 * （[topOverflowPx]），再不够才按高度缩。高度有富余时组件按 [verticalBias] 放
 * （1 = 贴底，0.5 = 居中）。
 *
 * [headroomSquares] 是**可见**棋子头顶高出棋盘上沿多少格（单位是格宽，由 [SkinMetrics]
 * 从素材 alpha 包围盒算），不是整张图的透明边。
 *
 * 组件只画外框、棋盘、棋子和坐标；外框之外保持透明，由页面自己的底色透出来。
 */
class BoardGeometry(
    val componentPx: Int,
    val flipped: Boolean = false,
    val headroomSquares: Float = DEFAULT_HEADROOM_SQUARES,
    val frameLeftSquares: Float = FRAME_LEFT,
    val frameBottomSquares: Float = FRAME_BOTTOM,
    val frameTopSquares: Float = FRAME_TOP,
    val frameRightSquares: Float = FRAME_RIGHT,
    val rowScale: Float = 1f,
    val maxHeightPx: Int = componentPx,
    val verticalBias: Float = 1f,
) {
    /** 上下外框带的压扁比例：按物理应该和棋盘一样压，但那样坐标字放不下，取一半。 */
    private val bandScale = if (rowScale >= 1f) 1f else (1f + rowScale) / 2f

    /** 棋盘正面厚度（格宽）：0.12 格厚的木板，45° 下露出 0.12 × cos45°。 */
    private val edgeSquares = if (rowScale >= 1f) 0f else EDGE_SQUARES * sqrt(1f - rowScale * rowScale)

    private val belowBoardSquares = frameBottomSquares * bandScale + edgeSquares

    /** 从可见头顶到组件底的总高（格宽）。 */
    private val contentSquares = headroomSquares + 8f * rowScale + belowBoardSquares

    private val widthDenominator = 8f + frameLeftSquares + frameRightSquares
    private val heightDenominator = 8f * rowScale + belowBoardSquares +
        (headroomSquares - MAX_TOP_OVERFLOW_SQUARES).coerceAtLeast(0f)

    private val widthCell = floor(componentPx / widthDenominator).toInt().coerceAtLeast(1)
    private val heightCell = floor(maxHeightPx / heightDenominator).toInt().coerceAtLeast(1)
    private val minSideCell = ceil(
        (componentPx - 2f * MAX_SIDE_INSET_PX) / widthDenominator,
    ).toInt().coerceAtLeast(1)

    /**
     * 优先满足"左右外框离组件边 ≤ 16px"，允许头顶多伸出一点点（≤ 0.05 格）；
     * 如果高棋子需要缩很多，就退回按高度算，宁可左右留白也不让头伸出太多。
     */
    val cellPx: Int = run {
        val preferred = min(widthCell, max(heightCell, minSideCell)).coerceAtLeast(1)
        val overflowSquares = (contentSquares * preferred - maxHeightPx) / preferred
        if (overflowSquares <= MAX_TOP_OVERFLOW_SQUARES + 0.05f) {
            preferred
        } else {
            min(widthCell, heightCell).coerceAtLeast(1)
        }
    }

    val boardSizePx: Int = cellPx * 8
    val cell = cellPx.toFloat()

    /** 一行在屏幕上的高度（格宽 × [rowScale]）。 */
    val rowPx: Float = cell * rowScale

    /** 棋盘面在屏幕上的高度。 */
    val boardHeightPx: Float = rowPx * 8f

    /** 从可见头顶到正面厚度下沿的高度（像素）。 */
    val contentHeightPx: Float = contentSquares * cell

    /** 左右外框带外侧离组件边的距离（目标 ≤ [MAX_SIDE_INSET_PX]）。 */
    val sideInset: Float = (componentPx - widthDenominator * cellPx) / 2f

    val frameLeftPx: Float = frameLeftSquares * cell
    val frameBottomPx: Float = frameBottomSquares * cell * bandScale
    val frameTopPx: Float = frameTopSquares * cell * bandScale
    val frameRightPx: Float = frameRightSquares * cell

    /** 棋盘正面厚度（像素），画在下框带下面。 */
    val edgePx: Float = edgeSquares * cell

    /** 内容（头顶到正面厚度）比组件矮时，按 [verticalBias] 分到上下的空白。 */
    private val bottomGap: Float =
        ((maxHeightPx - contentSquares * cell) * (1f - verticalBias)).coerceAtLeast(0f)

    /** 棋盘下沿。 */
    val boardBottom: Float = maxHeightPx - bottomGap - edgePx - frameBottomPx

    val boardTop: Float = boardBottom - boardHeightPx

    /** 棋盘左沿（左边是坐标带）。 */
    val boardLeft: Float = sideInset + frameLeftPx

    val boardRight: Float get() = boardLeft + boardSizePx

    val boardRect: Rect get() = Rect(boardLeft, boardTop, boardRight, boardBottom)

    /** 外框带的外沿（不含正面厚度）。 */
    val frameOuterLeft: Float get() = sideInset
    val frameOuterTop: Float get() = boardTop - frameTopPx
    val frameOuterRight: Float get() = componentPx - sideInset
    val frameOuterBottom: Float get() = boardBottom + frameBottomPx

    /** 正面厚度的下沿。 */
    val edgeBottom: Float get() = frameOuterBottom + edgePx

    /** 可见棋子头顶的 y；小于 0 表示伸出组件上边界。 */
    val headTopY: Float get() = boardTop - headroomSquares * cell

    /** 头顶伸出组件上边界的像素（0 表示完全在组件内）。 */
    val topOverflowPx: Float get() = (-headTopY).coerceAtLeast(0f)

    /** 左边坐标带中心 x（带从外框外沿到棋盘左沿）。 */
    val leftBandCenterX: Float get() = sideInset + frameLeftPx / 2f

    /** 下边坐标带中心 y。 */
    val bottomBandCenterY: Float get() = boardBottom + frameBottomPx / 2f

    fun columnOf(file: Int): Int = if (flipped) 7 - file else file

    fun rowOf(rank: Int): Int = if (flipped) rank else 7 - rank

    fun screenColumn(square: String): Int = columnOf(fileOf(square))

    fun screenRow(square: String): Int = rowOf(rankOf(square))

    fun squareTopLeft(square: String): Offset {
        val i = squareIndex(square)
        if (i < 0) return Offset(boardLeft, boardTop)
        return Offset(
            boardLeft + screenColumn(square) * cell,
            boardTop + screenRow(square) * rowPx,
        )
    }

    /** 屏幕上的格子中心（= 棋子底座中心）。 */
    fun squareCenter(square: String): Offset = squareTopLeft(square) + Offset(cell / 2f, rowPx / 2f)

    /** 平面坐标（方格，未压扁）里的格子左上角；配合 [planeTransform] 画在棋盘面上。 */
    fun planeTopLeft(square: String): Offset {
        val i = squareIndex(square)
        if (i < 0) return Offset(boardLeft, boardTop)
        return Offset(
            boardLeft + screenColumn(square) * cell,
            boardTop + screenRow(square) * cell,
        )
    }

    fun planeCenter(square: String): Offset = planeTopLeft(square) + Offset(cell / 2f, cell / 2f)

    /** 平面坐标 → 屏幕：竖向以 boardTop 为轴压 [rowScale]。 */
    val planePivot: Offset get() = Offset(0f, boardTop)

    /** 棋盘外的点（外框带、顶部预留区）返回 null。 */
    fun squareAt(position: Offset): String? {
        if (position.x < boardLeft || position.x >= boardLeft + boardSizePx) return null
        if (position.y < boardTop || position.y >= boardBottom) return null
        val col = ((position.x - boardLeft) / cell).toInt().coerceIn(0, 7)
        val row = ((position.y - boardTop) / rowPx).toInt().coerceIn(0, 7)
        val file = if (flipped) 7 - col else col
        val rank = if (flipped) row else 7 - row
        return squareName(file, rank)
    }

    /**
     * 点中了哪个棋子的**轮廓**：立体棋子会盖住后面一格，点在棋子身上就算点这个子。
     * 从近到远（屏幕下方先）找，[heightOf] 返回该格棋子的可见高度（格宽），
     * 不参与判断的格子返回 null。轮廓近似成以底座为下端、宽 0.72 格的竖条。
     */
    fun pieceAt(position: Offset, heightOf: (String) -> Float?): String? {
        for (row in 7 downTo 0) {
            for (col in 0..7) {
                val file = if (flipped) 7 - col else col
                val rank = if (flipped) row else 7 - row
                val square = squareName(file, rank)
                val height = heightOf(square) ?: continue
                val cx = boardLeft + (col + 0.5f) * cell
                val cy = boardTop + (row + 0.5f) * rowPx
                if (abs(position.x - cx) > cell * 0.36f) continue
                val bottom = cy + rowPx * 0.45f
                val top = cy + cell * 0.20f - height * cell
                if (position.y in top..bottom) return square
            }
        }
        return null
    }

    companion object {
        /** skin.json / 可见头高算出来之前的占位值（旧 60.5° 素材）。 */
        const val DEFAULT_HEADROOM_SQUARES = 0.3434f

        /** skin.json 解析出来之前的压扁比例（当前素材 45° 正交 = sin45°）。 */
        const val DEFAULT_ROW_SCALE = 0.7071f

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

        /** 棋盘木板的厚度（格宽）；按 cos(仰角) 露出正面。 */
        const val EDGE_SQUARES = 0.14f

        /** 头顶允许伸出组件上边界的最大格数。 */
        const val MAX_TOP_OVERFLOW_SQUARES = 0.5f
    }
}
