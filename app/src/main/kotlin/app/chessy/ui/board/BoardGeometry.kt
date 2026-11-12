package app.chessy.ui.board

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 棋盘组件内的像素几何（纯计算，JVM 可测）。
 *
 * 棋盘、外框、棋子都放在同一台"相机"下：仰角 [elevationDeg]，到棋盘中心的距离
 * [distanceSquares] 格（0 = 正交，没有近大远小）。参数来自 skin.json，和渲染棋子的
 * 相机一致。
 *
 * 坐标系：
 * - **平面坐标**：棋盘面上的方格坐标，单位是像素（一格 [cellPx]），原点在棋盘左上角
 *   （屏幕上最远那一行的左边），不压扁。染色、落点、箭头、外框、棋盘图都按平面坐标画，
 *   外面套 [planeMatrix]（正交时是竖向压缩，透视时是梯形的单应变换）。
 * - **屏幕坐标**：组件里的像素。[squareCenter] 是格子中心（= 棋子底座中心）在屏幕上的位置，
 *   [scaleAt] 是那一行相对棋盘中心的近大远小比例（正交时恒为 1），棋子贴图按它缩放。
 *
 * 组件宽 [componentPx]、高 [maxHeightPx]。整块内容（外框、正面厚度、后排棋子头顶）
 * 等比缩到放得下，横向居中，竖向按 [verticalBias] 放（1 = 贴底，0.5 = 居中）。
 *
 * [headroomSquares] 是**正交下**可见棋子头顶高出格子上沿多少格（由 [SkinMetrics] 从素材
 * alpha 包围盒算），透视时按最后一行的比例缩。
 */
class BoardGeometry(
    val componentPx: Int,
    val flipped: Boolean = false,
    val headroomSquares: Float = DEFAULT_HEADROOM_SQUARES,
    val frameLeftSquares: Float = FRAME_LEFT,
    val frameBottomSquares: Float = FRAME_BOTTOM,
    val frameTopSquares: Float = FRAME_TOP,
    val frameRightSquares: Float = FRAME_RIGHT,
    val elevationDeg: Float = 90f,
    val distanceSquares: Float = 0f,
    val maxHeightPx: Int = componentPx,
    val verticalBias: Float = 1f,
) {
    private val e = Math.toRadians(elevationDeg.toDouble())
    private val sn = sin(e)
    private val cs = cos(e).coerceAtLeast(0.0)
    private val dist = if (distanceSquares > 0f) distanceSquares.toDouble() else ORTHO_DISTANCE

    /** 屏幕上一行（棋盘中心处）的高度和格宽之比 = sin(仰角)。 */
    val rowScale: Float = sn.toFloat()

    /** 俯视（平面棋盘）。 */
    val flat: Boolean get() = rowScale > 0.999f

    /** 棋盘木板正面露出的厚度（格）；俯视时看不到。 */
    private val edgeSquares = if (elevationDeg >= 89.9f) 0.0 else EDGE_SQUARES.toDouble()

    /** 后排棋子头顶到底座中心的屏幕高度（格宽，正交下）。 */
    private val headAboveAnchor = headroomSquares + 0.5 * sn

    // ---- 单位投影：棋盘中心为原点，一格（棋盘中心处）= 1，y 向下 ----

    private fun scaleUnit(u: Double, v: Double, h: Double): Double {
        val y = 4.0 - v
        return dist / (dist + y * cs - h * sn)
    }

    private fun unitX(u: Double, v: Double, h: Double): Double = (u - 4.0) * scaleUnit(u, v, h)

    private fun unitY(u: Double, v: Double, h: Double): Double {
        val y = 4.0 - v
        return -(y * sn + h * cs) * scaleUnit(u, v, h)
    }

    private val bounds: DoubleArray = run {
        var minX = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        fun add(x: Double, y: Double) {
            minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
        }
        val u0 = -frameLeftSquares.toDouble()
        val u1 = 8.0 + frameRightSquares
        val v0 = -frameTopSquares.toDouble()
        val v1 = 8.0 + frameBottomSquares
        for (u in doubleArrayOf(u0, u1)) {
            for (v in doubleArrayOf(v0, v1)) add(unitX(u, v, 0.0), unitY(u, v, 0.0))
            add(unitX(u, v1, -edgeSquares), unitY(u, v1, -edgeSquares))
        }
        // 后排棋子头顶
        for (c in 0..7) {
            val u = c + 0.5
            val s = scaleUnit(u, 0.5, 0.0)
            add(unitX(u, 0.5, 0.0), unitY(u, 0.5, 0.0) - headAboveAnchor * s)
        }
        doubleArrayOf(minX, maxX, minY, maxY)
    }

    private val contentW = bounds[1] - bounds[0]
    private val contentH = bounds[3] - bounds[2]

    /** 棋盘中心处一格的像素宽。 */
    val cellPx: Int = floor(min(componentPx / contentW, maxHeightPx / contentH)).toInt().coerceAtLeast(1)
    val cell = cellPx.toFloat()

    /** 棋盘中心处一行在屏幕上的高度。 */
    val rowPx: Float = cell * rowScale

    /** 内容（头顶到正面厚度下沿）的像素高。 */
    val contentHeightPx: Float = (contentH * cellPx).toFloat()

    private val centerX: Double = (componentPx - contentW * cellPx) / 2.0 - bounds[0] * cellPx
    private val centerY: Double =
        (maxHeightPx - contentH * cellPx) * verticalBias.coerceIn(0f, 1f) - bounds[2] * cellPx

    /** 可见棋子头顶的 y（内容总在组件内，所以 ≥ 0）。 */
    val headTopY: Float get() = (centerY + bounds[2] * cellPx).toFloat()

    /** 头顶伸出组件上边界的像素（现在的布局不让伸出，恒为 0）。 */
    val topOverflowPx: Float get() = (-headTopY).coerceAtLeast(0f)

    /** 正面厚度下沿（屏幕最低点）。 */
    val edgeBottom: Float get() = (centerY + bounds[3] * cellPx).toFloat()

    // ---- 平面坐标 ↔ 屏幕 ----

    /** 平面格坐标 (u, v)（单位格，可以超出 0..8 到外框上）+ 离棋盘面的高度 h → 屏幕。 */
    fun project(u: Float, v: Float, h: Float = 0f): Offset = Offset(
        (centerX + unitX(u.toDouble(), v.toDouble(), h.toDouble()) * cellPx).toFloat(),
        (centerY + unitY(u.toDouble(), v.toDouble(), h.toDouble()) * cellPx).toFloat(),
    )

    /** 平面坐标第 v 格（屏幕行，可以带小数）处相对棋盘中心的近大远小比例。 */
    fun scaleAt(v: Float): Float = scaleUnit(0.0, v.toDouble(), 0.0).toFloat()

    /** 某格棋子的缩放（格子中心那一行）。 */
    fun scaleAt(square: String): Float = scaleAt(screenRow(square) + 0.5f)

    /**
     * 平面像素坐标 → 屏幕的 3×3 矩阵（行优先，可直接给 android.graphics.Matrix.setValues）。
     * 正交时是仿射（竖向压 sin 仰角），透视时最后一行不为 (0, 0, 1)。
     */
    val planeMatrix: FloatArray = run {
        val b = cs / dist
        val a = 1.0 + 4.0 * cs / dist
        val c = cellPx.toDouble()
        val m = doubleArrayOf(
            1.0, -centerX * b / c, centerX * a - 4.0 * c,
            0.0, sn - centerY * b / c, centerY * a - 4.0 * c * sn,
            0.0, -b / c, a,
        )
        FloatArray(9) { (m[it] / a).toFloat() }
    }

    private val inverse: DoubleArray = invert3(DoubleArray(9) { planeMatrix[it].toDouble() })

    /** 屏幕 → 平面像素坐标。 */
    fun toPlane(position: Offset): Offset {
        val x = position.x.toDouble()
        val y = position.y.toDouble()
        val w = inverse[6] * x + inverse[7] * y + inverse[8]
        return Offset(
            ((inverse[0] * x + inverse[1] * y + inverse[2]) / w).toFloat(),
            ((inverse[3] * x + inverse[4] * y + inverse[5]) / w).toFloat(),
        )
    }

    fun columnOf(file: Int): Int = if (flipped) 7 - file else file

    fun rowOf(rank: Int): Int = if (flipped) rank else 7 - rank

    fun screenColumn(square: String): Int = columnOf(fileOf(square))

    fun screenRow(square: String): Int = rowOf(rankOf(square))

    /** 屏幕上格子左上角（平面角点的投影）。 */
    fun squareTopLeft(square: String): Offset {
        if (squareIndex(square) < 0) return project(0f, 0f)
        return project(screenColumn(square).toFloat(), screenRow(square).toFloat())
    }

    /** 屏幕上的格子中心（= 棋子底座中心）。 */
    fun squareCenter(square: String): Offset {
        if (squareIndex(square) < 0) return project(0.5f, 0.5f)
        return project(screenColumn(square) + 0.5f, screenRow(square) + 0.5f)
    }

    /** 平面像素坐标里的格子左上角；配合 [planeMatrix] 画在棋盘面上。 */
    fun planeTopLeft(square: String): Offset {
        if (squareIndex(square) < 0) return Offset.Zero
        return Offset(screenColumn(square) * cell, screenRow(square) * cell)
    }

    fun planeCenter(square: String): Offset = planeTopLeft(square) + Offset(cell / 2f, cell / 2f)

    /** 棋盘外的点（外框带、顶部预留区）返回 null。 */
    fun squareAt(position: Offset): String? {
        val p = toPlane(position)
        val u = p.x / cell
        val v = p.y / cell
        if (u < 0f || u >= 8f || v < 0f || v >= 8f) return null
        val col = u.toInt().coerceIn(0, 7)
        val row = v.toInt().coerceIn(0, 7)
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
        if (flat) return null   // 俯视平面棋子不会盖住别的格子
        for (row in 7 downTo 0) {
            for (col in 0..7) {
                val file = if (flipped) 7 - col else col
                val rank = if (flipped) row else 7 - row
                val square = squareName(file, rank)
                val height = heightOf(square) ?: continue
                val c = project(col + 0.5f, row + 0.5f)
                val k = cell * scaleAt(row + 0.5f)
                if (abs(position.x - c.x) > k * 0.36f) continue
                val bottom = c.y + k * rowScale * 0.45f
                val top = c.y + k * 0.20f - height * k
                if (position.y in top..bottom) return square
            }
        }
        return null
    }

    companion object {
        /** skin.json / 可见头高算出来之前的占位值。 */
        const val DEFAULT_HEADROOM_SQUARES = 0.75f

        /** 旧名字，外部还引用着。 */
        const val HEADROOM_SQUARES = DEFAULT_HEADROOM_SQUARES

        /** skin.json 解析出来之前的视角（当前素材）。 */
        const val DEFAULT_ELEVATION_DEG = 55f
        const val DEFAULT_DISTANCE_SQUARES = 0f

        /** 左/下坐标带宽度（格）：显示坐标时。下带斜着看会变扁，比左带宽一点，坐标字才放得下。 */
        const val FRAME_LEFT = 0.32f
        const val FRAME_BOTTOM = 0.40f

        /** 上/右细边宽度（格）。 */
        const val FRAME_TOP = 0.10f
        const val FRAME_RIGHT = 0.10f

        /** 不显示坐标时左/下带缩到多宽。 */
        const val FRAME_NO_COORDS = 0.12f

        /** 棋盘木板的厚度（格），斜着看时露出正面。 */
        const val EDGE_SQUARES = 0.14f

        /** 正交用一个很远的距离代替（误差 < 0.01%），公式不用分两套。 */
        private const val ORTHO_DISTANCE = 1.0e6

        private fun invert3(m: DoubleArray): DoubleArray {
            val a = m[0]; val b = m[1]; val c = m[2]
            val d = m[3]; val e = m[4]; val f = m[5]
            val g = m[6]; val h = m[7]; val i = m[8]
            val A = e * i - f * h
            val B = -(d * i - f * g)
            val C = d * h - e * g
            val det = a * A + b * B + c * C
            return doubleArrayOf(
                A / det, -(b * i - c * h) / det, (b * f - c * e) / det,
                B / det, (a * i - c * g) / det, -(a * f - c * d) / det,
                C / det, -(a * h - b * g) / det, (a * e - b * d) / det,
            )
        }
    }
}
