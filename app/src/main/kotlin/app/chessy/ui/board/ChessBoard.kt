package app.chessy.ui.board

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp

/**
 * 临时棋盘（Claude 写的占位实现）：纯色格子 + Unicode 棋子，只支持点选走子，升变默认升后。
 * 写实棋盘任务（T-8）会整个替换本文件，签名保持不变（见 BoardContract.kt）。
 */
@Composable
fun ChessBoard(
    fen: String,
    modifier: Modifier = Modifier,
    skin: BoardSkin = BoardSkin.WOOD,
    flipped: Boolean = false,
    lastMove: String? = null,
    checkSquare: String? = null,
    legalMoves: Map<String, List<String>> = emptyMap(),
    overlay: BoardOverlay = BoardOverlay.NONE,
    showCoordinates: Boolean = true,
    onMove: (uci: String) -> Unit = {},
    onIllegalDrop: () -> Unit = {},
    onPieceLifted: (square: String) -> Unit = {},
) {
    val pieces = remember(fen) { parseBoard(fen) }
    var selected by remember(fen) { mutableStateOf<String?>(null) }
    val measurer = rememberTextMeasurer()
    val light = if (skin == BoardSkin.WOOD) Color(0xFFE9D3AE) else Color(0xFF6B6157)
    val dark = if (skin == BoardSkin.WOOD) Color(0xFFA9774D) else Color(0xFF3A332D)

    BoxWithConstraints(modifier) {
        val side = min(maxWidth, maxHeight)
        Canvas(
            Modifier.size(side).pointerInput(fen, flipped, legalMoves) {
                detectTapGestures { pos ->
                    val sq = squareAt(pos, size.width.toFloat(), flipped)
                    val sel = selected
                    val target = sel?.let { from -> legalMoves[from]?.firstOrNull { it.substring(2, 4) == sq } }
                    when {
                        target != null -> {
                            val uci = if (target.length == 5) target.substring(0, 4) + "q" else target
                            selected = null; onMove(uci)
                        }
                        legalMoves.containsKey(sq) -> { selected = sq; onPieceLifted(sq) }
                        sel != null -> { selected = null; onIllegalDrop() }
                    }
                }
            },
        ) {
            val cell = size.width / 8f
            for (rank in 0..7) for (file in 0..7) {
                val name = "${'a' + file}${'1' + rank}"
                val tl = topLeft(file, rank, cell, flipped)
                var c = if ((file + rank) % 2 == 0) dark else light
                if (lastMove != null && (lastMove.startsWith(name) || lastMove.substring(2, 4) == name)) c = Color(0xFFD9C35A)
                if (name == checkSquare) c = Color(0xFFD9534F)
                if (name == selected) c = Color(0xFF7FB77E)
                drawRect(c, tl, Size(cell, cell))
                pieces[name]?.let { p ->
                    drawText(measurer, glyph(p), tl + Offset(cell * 0.12f, -cell * 0.05f),
                        TextStyle(fontSize = (cell * 0.62f / density).sp, color = Color.Black))
                }
            }
            selected?.let { from ->
                legalMoves[from]?.forEach { uci ->
                    val to = uci.substring(2, 4)
                    val tl = topLeft(to[0] - 'a', to[1] - '1', cell, flipped)
                    drawCircle(Color(0x66000000), cell * 0.15f, tl + Offset(cell / 2, cell / 2))
                }
            }
        }
    }
}

private fun topLeft(file: Int, rank: Int, cell: Float, flipped: Boolean): Offset {
    val col = if (flipped) 7 - file else file
    val row = if (flipped) rank else 7 - rank
    return Offset(col * cell, row * cell)
}

private fun squareAt(p: Offset, width: Float, flipped: Boolean): String {
    val cell = width / 8f
    val col = (p.x / cell).toInt().coerceIn(0, 7)
    val row = (p.y / cell).toInt().coerceIn(0, 7)
    val file = if (flipped) 7 - col else col
    val rank = if (flipped) row else 7 - row
    return "${'a' + file}${'1' + rank}"
}

private fun parseBoard(fen: String): Map<String, Char> {
    val out = HashMap<String, Char>()
    fen.substringBefore(' ').split('/').forEachIndexed { i, row ->
        var file = 0
        for (ch in row) {
            if (ch.isDigit()) file += ch - '0' else { out["${'a' + file}${'8' - i}"] = ch; file++ }
        }
    }
    return out
}

private fun glyph(p: Char): String = when (p) {
    'K' -> "♔"; 'Q' -> "♕"; 'R' -> "♖"; 'B' -> "♗"; 'N' -> "♘"; 'P' -> "♙"
    'k' -> "♚"; 'q' -> "♛"; 'r' -> "♜"; 'b' -> "♝"; 'n' -> "♞"; else -> "♟"
}
