package app.chessy.ui.board

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.ceil

/**
 * 截图测试：只在 `adb shell am instrument ... -e boardshots true` 时运行，默认跳过。
 * 用 captureToImage 存 PNG（模拟器是无窗口镜像，adb screencap 是黑的），
 * 输出到 app 的 external files dir：/sdcard/Android/data/app.chessy/files/T-8-shots/。
 */
@RunWith(AndroidJUnit4::class)
class BoardScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val italian = "r1bqk2r/pppp1ppp/2n2n2/2b1p3/2B1P3/3P1N2/PPP2PPP/RNBQK2R w KQkq - 1 5"
    private val checkFen = "r1bqk2r/pppp2pp/2n2n2/2b1p2Q/2B1P3/3P1N2/PPP2PPP/RNB1K2R b KQkq - 0 6"
    private val promotionFen = "4k3/P7/8/8/8/8/8/4K3 w - - 0 1"

    private val italianOverlay = BoardOverlay(
        arrows = listOf(
            BoardArrow("c5", "f2", MarkKind.THREAT),
            BoardArrow("f3", "g5", MarkKind.HINT),
        ),
        marks = listOf(SquareMark("e4", MarkKind.DANGER, pulse = true)),
        ghosts = listOf(GhostPiece("g5", 'N')),
    )
    private val knightMoves = mapOf(
        "f3" to listOf("f3e5", "f3d4", "f3d2", "f3g5", "f3h4", "f3g1"),
    )

    private data class Shot(
        val name: String,
        val sizePx: Int,
        val skin: BoardSkin,
        val flipped: Boolean,
        val fen: String,
        val lastMove: String? = null,
        val checkSquare: String? = null,
        val overlay: BoardOverlay = BoardOverlay.NONE,
        val legalMoves: Map<String, List<String>> = emptyMap(),
        val showCoordinates: Boolean = true,
        val select: String? = null,
        val promotion: Pair<String, String>? = null,
        val drag: Pair<String, String>? = null,
    )

    private fun shots(): List<Shot> {
        val out = ArrayList<Shot>()
        for (size in listOf(1168, 1600)) {
            for (skin in listOf(BoardSkin.WOOD, BoardSkin.DARK)) {
                for (flipped in listOf(false, true)) {
                    val dir = if (flipped) "black" else "white"
                    out += Shot(
                        name = "board-$size-${skin.assetDir}-$dir",
                        sizePx = size,
                        skin = skin,
                        flipped = flipped,
                        fen = italian,
                        lastMove = "d2d3",
                        overlay = italianOverlay,
                        legalMoves = knightMoves,
                        select = "f3",
                    )
                }
            }
        }
        out += Shot(
            name = "board-1168-wood-check",
            sizePx = 1168,
            skin = BoardSkin.WOOD,
            flipped = false,
            fen = checkFen,
            lastMove = "d1h5",
            checkSquare = "e8",
        )
        out += Shot(
            name = "board-1168-wood-promotion",
            sizePx = 1168,
            skin = BoardSkin.WOOD,
            flipped = false,
            fen = promotionFen,
            legalMoves = mapOf("a7" to listOf("a7a8q", "a7a8r", "a7a8b", "a7a8n")),
            promotion = "a7" to "a8",
        )
        out += Shot(
            name = "board-1168-wood-nocoords",
            sizePx = 1168,
            skin = BoardSkin.WOOD,
            flipped = false,
            fen = italian,
            lastMove = "d2d3",
            showCoordinates = false,
        )
        out += Shot(
            name = "board-1168-wood-drag",
            sizePx = 1168,
            skin = BoardSkin.WOOD,
            flipped = false,
            fen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
            legalMoves = mapOf("e2" to listOf("e2e3", "e2e4")),
            drag = "e2" to "e4",
        )
        return out
    }

    private val SHOT_TOP_PADDING_PX = 6

    @Test(timeout = 120_000)
    fun renderBoards() {
        val enabled = InstrumentationRegistry.getArguments().getString("boardshots") == "true"
        assumeTrue("只有传 -e boardshots true 时才跑截图", enabled)

        compose.mainClock.autoAdvance = false
        val configs = shots()
        val state = mutableStateOf(configs.first())
        compose.setContent {
            val shot = state.value
            val density = LocalDensity.current
            val geometry = TestBoardMetrics.geometry(
                componentPx = shot.sizePx,
                flipped = shot.flipped,
                showCoordinates = shot.showCoordinates,
                skin = shot.skin,
            )
            // 头顶实际贴着组件上界；截图再留 6px，确保十字/马鬃顶端不顶到图片边。
            val overflow = ceil(geometry.topOverflowPx).toInt() + SHOT_TOP_PADDING_PX
            val side = with(density) { shot.sizePx.toDp() }
            val shotHeight = with(density) { (shot.sizePx + overflow).toDp() }
            Box(
                Modifier
                    .size(side, shotHeight)
                    .background(BoardColors.fallback(shot.skin).background)
                    .testTag("boardShot"),
                contentAlignment = Alignment.BottomCenter,
            ) {
                ChessBoard(
                    fen = shot.fen,
                    skin = shot.skin,
                    flipped = shot.flipped,
                    lastMove = shot.lastMove,
                    checkSquare = shot.checkSquare,
                    legalMoves = shot.legalMoves,
                    overlay = shot.overlay,
                    showCoordinates = shot.showCoordinates,
                    onMove = {},
                    modifier = Modifier.size(side).testTag("board"),
                )
            }
        }

        for (shot in configs) {
            state.value = shot
            settle(500)
            val geometry = boardGeometry(shot)
            val overflow = ceil(geometry.topOverflowPx).toInt() + SHOT_TOP_PADDING_PX
            if (shot.drag != null) {
                // 保持按住不放，截下拖动中的状态（目标格提示 + 格子名标签）。
                compose.onNodeWithTag("board").performTouchInput {
                    down(geometry.squareCenter(shot.drag.first))
                    moveTo(geometry.squareCenter(shot.drag.second))
                }
                settle(400)
                compose.mainClock.advanceTimeBy(300)
                capture(shot.name, shot.sizePx, shot.sizePx + overflow)
                compose.onNodeWithTag("board").performTouchInput { up() }
                settle(200)
                continue
            }
            if (shot.select != null) {
                compose.onNodeWithTag("board").performTouchInput {
                    click(geometry.squareCenter(shot.select))
                }
                settle(400)
            }
            if (shot.promotion != null) {
                compose.onNodeWithTag("board").performTouchInput {
                    click(geometry.squareCenter(shot.promotion.first))
                }
                settle(200)
                compose.onNodeWithTag("board").performTouchInput {
                    click(geometry.squareCenter(shot.promotion.second))
                }
                // 升变选择器里的 PieceIcon 也是异步解码的。
                settle(900)
            }
            // 脉动标记停在固定的相位，截图可复现。
            compose.mainClock.advanceTimeBy(300)
            capture(shot.name, shot.sizePx, shot.sizePx + overflow)
        }
    }

    private fun boardGeometry(shot: Shot): BoardGeometry = TestBoardMetrics.geometry(
        componentPx = shot.sizePx,
        flipped = shot.flipped,
        showCoordinates = shot.showCoordinates,
        skin = shot.skin,
    )

    /** autoAdvance 关掉了，靠手动推帧；再给 IO 解码一点真实时间。 */
    private fun settle(timeMs: Long) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(250)
        compose.mainClock.advanceTimeBy(timeMs)
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun capture(name: String, expectedWidth: Int, expectedHeight: Int) {
        compose.mainClock.advanceTimeByFrame()
        val bitmap = compose.onNodeWithTag("boardShot").captureToImage().asAndroidBitmap()
        check(bitmap.width == expectedWidth && bitmap.height == expectedHeight) {
            "截图 ${bitmap.width}x${bitmap.height}，期望 ${expectedWidth}x$expectedHeight：" +
                "先把模拟器 wm size 调到至少 ${expectedWidth + 200}x${expectedHeight + 200}"
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.getExternalFilesDir(null), "T-8-shots").apply { mkdirs() }
        val file = File(dir, "$name.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i("BoardScreenshot", "saved ${file.absolutePath} ${bitmap.width}x${bitmap.height}")
    }
}
