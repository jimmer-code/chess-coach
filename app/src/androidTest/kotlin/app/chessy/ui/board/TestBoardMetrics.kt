package app.chessy.ui.board

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject

/**
 * 测试点格子用的几何必须和组件一致：顶部预留从 skin.json 算，外框宽按是否显示坐标。
 * 生产代码用 `SkinSpec.headroomSquares`，这里用 org.json 单独读一遍，避免 androidTest
 * 依赖内部的序列化类；换 35° 原型素材后测试的点击位置也会自动跟上。
 */
internal object TestBoardMetrics {

    private val headroomCache = HashMap<BoardSkin, Float>()

    fun geometry(
        componentPx: Int,
        flipped: Boolean = false,
        showCoordinates: Boolean = true,
        skin: BoardSkin = BoardSkin.WOOD,
    ): BoardGeometry = BoardGeometry(
        componentPx = componentPx,
        flipped = flipped,
        headroomSquares = headroom(skin),
        frameSquares = if (showCoordinates) {
            BoardGeometry.FRAME_SQUARES
        } else {
            BoardGeometry.FRAME_SQUARES_NO_COORDS
        },
    )

    private fun headroom(skin: BoardSkin): Float = headroomCache.getOrPut(skin) {
        try {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val text = context.assets.open("art/${skin.assetDir}/skin.json")
                .bufferedReader().use { it.readText() }
            val json = JSONObject(text)
            val sprite = json.getJSONObject("sprite")
            val width = sprite.getInt("width")
            val height = sprite.getInt("height")
            val spriteHeightSquares = sprite.getDouble("widthSquares").toFloat() * height / width
            val anchorYInSquare = sprite.getDouble("anchorYInSquare").toFloat()
            val pieces = json.getJSONObject("pieces")
            var max = 0f
            val keys = pieces.keys()
            while (keys.hasNext()) {
                val piece = pieces.getJSONObject(keys.next())
                val head = piece.getDouble("anchorY").toFloat() / height * spriteHeightSquares - anchorYInSquare
                if (head > max) max = head
            }
            max.coerceAtLeast(0f)
        } catch (t: Throwable) {
            BoardGeometry.DEFAULT_HEADROOM_SQUARES
        }
    }
}
