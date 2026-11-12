package app.chessy.ui.board

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * `PieceIcon` 的小截图：12 个棋子各画在 48dp 的框里，白子一行、黑子一行，
 * 输出 pieceicons-wood.png / pieceicons-dark.png。和棋盘截图一样，只在
 * `-e boardshots true` 时运行，默认跳过。
 *
 * 白子放在深色格、黑子放在浅色格，方便看裁切后的轮廓和居中是否对。
 */
@RunWith(AndroidJUnit4::class)
class PieceIconScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val whitePieces = "KQRBNP"
    private val blackPieces = "kqrbnp"

    @Test(timeout = 120_000)
    fun renderPieceIcons() {
        assumeTrue(
            "只有传 -e boardshots true 时才跑截图",
            InstrumentationRegistry.getArguments().getString("boardshots") == "true",
        )
        compose.mainClock.autoAdvance = false
        val skin = mutableStateOf(BoardSkin.WOOD)
        compose.setContent {
            val current = skin.value
            val sheet = if (current == BoardSkin.WOOD) Color(0xFFF4EFE6) else Color(0xFF141518)
            Column(
                Modifier
                    .testTag("pieceicons")
                    .background(sheet)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PieceRow(whitePieces, current, darkCell = true)
                PieceRow(blackPieces, current, darkCell = false)
            }
        }

        for (current in listOf(BoardSkin.WOOD, BoardSkin.DARK)) {
            skin.value = current
            // 12 张图第一次要各扫一遍 alpha 包围盒，给足真实时间。
            settle()
            capture("pieceicons-${current.assetDir}")
        }
    }

    @androidx.compose.runtime.Composable
    private fun PieceRow(pieces: String, skin: BoardSkin, darkCell: Boolean) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (piece in pieces) {
                Box(
                    Modifier
                        .size(48.dp)
                        .background(if (darkCell) Color(0xFF5F584E) else Color(0xFFE9E2D7))
                        .border(
                            width = 1.dp,
                            color = if (darkCell) Color(0x556F6759) else Color(0x559A9184),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    PieceIcon(piece, skin, Modifier.fillMaxSize().padding(2.dp))
                }
            }
        }
    }

    /** autoAdvance 关掉了，靠手动推帧；再给 IO 解码和 alpha 包围盒计算一点真实时间。 */
    private fun settle() {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(3000)
        compose.mainClock.advanceTimeBy(1500)
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun capture(name: String) {
        compose.mainClock.advanceTimeByFrame()
        val bitmap = compose.onNodeWithTag("pieceicons").captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.getExternalFilesDir(null), "T-8-shots").apply { mkdirs() }
        val file = File(dir, "$name.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i("PieceIconScreenshot", "saved ${file.absolutePath} ${bitmap.width}x${bitmap.height}")
    }
}
