package app.chessy.ui.board

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking

/**
 * 测试点格子用的几何必须和组件一致：可见头顶高度用生产同一个 [loadSkinMetrics] 算，
 * 外框按“显示坐标 0.32 / 隐藏 0.12 + 上右 0.10”来，行高按 skin.json 的 rowScale 压扁。换 35° 原型素材后测试的点击位置
 * 自动跟上，不再各写一份公式。
 */
internal object TestBoardMetrics {

    private val metricsCache = HashMap<BoardSkin, Pair<Float, Float>>()

    fun geometry(
        componentPx: Int,
        flipped: Boolean = false,
        showCoordinates: Boolean = true,
        skin: BoardSkin = BoardSkin.WOOD,
    ): BoardGeometry {
        val frameSide = if (showCoordinates) {
            BoardGeometry.FRAME_LEFT
        } else {
            BoardGeometry.FRAME_NO_COORDS
        }
        return BoardGeometry(
            componentPx = componentPx,
            flipped = flipped,
            headroomSquares = metrics(skin).first,
            frameLeftSquares = frameSide,
            frameBottomSquares = frameSide,
            frameTopSquares = BoardGeometry.FRAME_TOP,
            frameRightSquares = BoardGeometry.FRAME_RIGHT,
            rowScale = metrics(skin).second,
        )
    }

    /** (可见头顶高度, 行压扁比例)，都和组件用同一个 [loadSkinMetrics]。 */
    private fun metrics(skin: BoardSkin): Pair<Float, Float> = metricsCache.getOrPut(skin) {
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val m = runBlocking { loadSkinMetrics(context, skin) }
            m.visibleHeadroomSquares to m.rowScale
        } catch (t: Throwable) {
            BoardGeometry.DEFAULT_HEADROOM_SQUARES to BoardGeometry.DEFAULT_ROW_SCALE
        }
    }
}
