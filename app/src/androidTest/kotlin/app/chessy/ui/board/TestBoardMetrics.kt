package app.chessy.ui.board

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking

/**
 * 测试点格子用的几何必须和组件一致：可见头顶高度用生产同一个 [loadSkinMetrics] 算，
 * 外框按“显示坐标 0.32 / 隐藏 0.12 + 上右 0.10”来。换 35° 原型素材后测试的点击位置
 * 自动跟上，不再各写一份公式。
 */
internal object TestBoardMetrics {

    private val headroomCache = HashMap<BoardSkin, Float>()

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
            headroomSquares = headroom(skin),
            frameLeftSquares = frameSide,
            frameBottomSquares = frameSide,
            frameTopSquares = BoardGeometry.FRAME_TOP,
            frameRightSquares = BoardGeometry.FRAME_RIGHT,
        )
    }

    private fun headroom(skin: BoardSkin): Float = headroomCache.getOrPut(skin) {
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            runBlocking { loadSkinMetrics(context, skin).visibleHeadroomSquares }
        } catch (t: Throwable) {
            BoardGeometry.DEFAULT_HEADROOM_SQUARES
        }
    }
}
