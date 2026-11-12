package app.chessy.ui.board

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 按皮肤画一个棋子（不画阴影），等比缩放进给定尺寸，素材还没加载好时画 Unicode 字形。
 *
 * 给吃子托盘、升变选择器、着法列表用。透明边距保留（素材四周本来就有），
 * 需要更满的构图就由调用方给大一点的尺寸。
 *
 * ```
 * PieceIcon('N', BoardSkin.WOOD, Modifier.size(28.dp))   // 白马
 * PieceIcon('q', skin, Modifier.size(28.dp))             // 黑后
 * ```
 */
@Composable
fun PieceIcon(piece: Char, skin: BoardSkin, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val boxW = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            with(density) { 24.dp.roundToPx() }
        }
        val boxH = if (constraints.hasBoundedHeight) {
            constraints.maxHeight
        } else {
            with(density) { 24.dp.roundToPx() }
        }
        val iconState = produceState<androidx.compose.ui.graphics.ImageBitmap?>(
            initialValue = PieceIconCache.peek(skin, piece, boxW, boxH),
            skin,
            piece,
            boxW,
            boxH,
        ) {
            value = PieceIconCache.peek(skin, piece, boxW, boxH)
                ?: loadPieceIcon(context, skin, piece, boxW, boxH)
        }
        val icon = iconState.value
        if (icon != null) {
            Canvas(Modifier.size(with(density) { boxW.toDp() }, with(density) { boxH.toDp() })) {
                val left = ((size.width - icon.width) / 2f).roundToInt()
                val top = ((size.height - icon.height) / 2f).roundToInt()
                drawImage(
                    icon,
                    dstOffset = IntOffset(left, top),
                    dstSize = IntSize(icon.width, icon.height),
                    filterQuality = FilterQuality.Medium,
                )
            }
        } else {
            val edge = min(boxW, boxH)
            Text(
                text = glyph(piece),
                style = TextStyle(
                    fontSize = with(density) { (edge * 0.62f).toSp() },
                    fontWeight = FontWeight.Normal,
                    color = if (piece.isUpperCase()) Color(0xFFEDE7DC) else Color(0xFF1B1B1B),
                    shadow = Shadow(Color(0x77000000), blurRadius = edge * 0.02f),
                ),
            )
        }
    }
}
