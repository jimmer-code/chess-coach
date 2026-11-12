package app.chessy.ui.board

import kotlin.math.abs

/*
 * 棋盘的纯逻辑：FEN 解析、着法结果、从前后两个 FEN 推断走子动画、马的 L 形箭头路径。
 * 不依赖 Android 和绘制，JVM 单测直接测这里。
 *
 * 格子编号沿用 core-chess 的 a1 = 0、h8 = 63；对外仍用 "e4" 这样的格子名和 UCI。
 */

/** 从 FEN 的棋子布局解析出的局面。squares 是 64 个字符，索引 0 = a1，'.' 表示空格。 */
class BoardPosition private constructor(val squares: String) {

    init {
        require(squares.length == 64) { "board must have 64 squares" }
    }

    /** 格子名（"e4"）上的棋子；名字不合法时返回 '.'。 */
    fun pieceAt(square: String): Char {
        val i = squareIndex(square)
        return if (i < 0) '.' else squares[i]
    }

    /** rank 0 = 第 1 横线；file 0 = a 列。 */
    fun pieceAt(file: Int, rank: Int): Char {
        if (file !in 0..7 || rank !in 0..7) return '.'
        return squares[rank * 8 + file]
    }

    fun isEmpty(square: String): Boolean = pieceAt(square) == '.'

    override fun equals(other: Any?): Boolean = other is BoardPosition && other.squares == squares

    override fun hashCode(): Int = squares.hashCode()

    override fun toString(): String = squares

    companion object {
        val EMPTY: BoardPosition = BoardPosition(".".repeat(64))

        /** 内部用：已经校验过的 64 字符串。 */
        internal fun fromRaw(squares: String): BoardPosition = BoardPosition(squares)

        /** 只解析 FEN 的第一个字段；格式不对时返回 [EMPTY]，不抛异常（界面不能因为坏数据崩）。 */
        fun parse(fen: String): BoardPosition {
            val placement = fen.trim().substringBefore(' ')
            val rows = placement.split('/')
            if (rows.size != 8) return EMPTY
            val out = CharArray(64) { '.' }
            rows.forEachIndexed { row, text ->
                if (row > 7) return EMPTY
                val rank = 7 - row
                var file = 0
                for (ch in text) {
                    when {
                        ch in '1'..'8' -> file += ch - '0'
                        ch in "pnbrqkPNBRQK" -> {
                            if (file > 7) return EMPTY
                            out[rank * 8 + file] = ch
                            file++
                        }
                        else -> return EMPTY
                    }
                }
                if (file != 8) return EMPTY
            }
            return BoardPosition(String(out))
        }
    }
}

/** "e4" -> 28；不合法返回 -1。 */
fun squareIndex(square: String): Int {
    if (square.length != 2) return -1
    val file = square[0] - 'a'
    val rank = square[1] - '1'
    if (file !in 0..7 || rank !in 0..7) return -1
    return rank * 8 + file
}

/** 0 = a 列。 */
fun fileOf(square: String): Int = square[0] - 'a'

/** 0 = 第 1 横线。 */
fun rankOf(square: String): Int = square[1] - '1'

fun squareName(file: Int, rank: Int): String = "${'a' + file}${'1' + rank}"

/**
 * 一步棋的结果：走完后的局面，以及动画需要知道的吃子 / 易位 / 升变信息。
 * [capturedSquare] 和 [to] 不同就是吃过路兵。
 */
data class MoveOutcome(
    val uci: String,
    val from: String,
    val to: String,
    val piece: Char,
    val position: BoardPosition,
    val captured: Char? = null,
    val capturedSquare: String? = null,
    val rookFrom: String? = null,
    val rookTo: String? = null,
    /** 小写升变字母（q / r / b / n），普通着法为 null。 */
    val promotion: Char? = null,
)

/**
 * 在 [position] 上执行 UCI 着法。规则合法性由控制器保证，这里只处理棋盘变化；
 * 明显不成立的输入（起点没有子、目标被己方占、兵升变字母不对）返回 null。
 */
fun applyUci(position: BoardPosition, uci: String): MoveOutcome? {
    if (uci.length !in 4..5) return null
    val move = uci.lowercase()
    val from = move.substring(0, 2)
    val to = move.substring(2, 4)
    val fromIdx = squareIndex(from)
    val toIdx = squareIndex(to)
    if (fromIdx < 0 || toIdx < 0) return null

    val moving = position.squares[fromIdx]
    if (moving == '.') return null
    val white = moving.isUpperCase()
    val target = position.squares[toIdx]
    if (target != '.' && target.isUpperCase() == white) return null
    val isPawn = moving.lowercaseChar() == 'p'

    val squares = position.squares.toCharArray()
    squares[fromIdx] = '.'

    var captured: Char? = null
    var capturedSquare: String? = null
    // 吃过路兵：兵斜走到空格，被吃的兵在旁边那条横线上。
    if (isPawn && fileOf(from) != fileOf(to) && target == '.') {
        val capIdx = if (white) toIdx - 8 else toIdx + 8
        if (capIdx in 0..63) {
            val cap = squares[capIdx]
            if (cap != '.' && cap.isUpperCase() != white && cap.lowercaseChar() == 'p') {
                captured = cap
                capturedSquare = squareName(capIdx % 8, capIdx / 8)
                squares[capIdx] = '.'
            }
        }
    }
    if (target != '.') {
        captured = target
        capturedSquare = to
    }

    var rookFrom: String? = null
    var rookTo: String? = null
    if (moving.lowercaseChar() == 'k' && rankOf(from) == rankOf(to) && abs(fileOf(to) - fileOf(from)) == 2) {
        val rank = rankOf(from)
        val rookFile = if (fileOf(to) > fileOf(from)) 7 else 0
        val rookTarget = if (fileOf(to) > fileOf(from)) fileOf(to) - 1 else fileOf(to) + 1
        val rookIdx = rank * 8 + rookFile
        val rook = squares[rookIdx]
        if (rook.lowercaseChar() == 'r' && rook.isUpperCase() == white) {
            val targetIdx = rank * 8 + rookTarget
            squares[rookIdx] = '.'
            squares[targetIdx] = rook
            rookFrom = squareName(rookFile, rank)
            rookTo = squareName(rookTarget, rank)
        }
    }

    var promotion: Char? = null
    if (isPawn && (rankOf(to) == 0 || rankOf(to) == 7)) {
        val letter = if (move.length == 5) move[4] else 'q'
        if (letter !in "qrbn") return null
        promotion = letter
        squares[toIdx] = if (white) letter.uppercaseChar() else letter
    } else {
        squares[toIdx] = moving
    }

    return MoveOutcome(
        uci = move,
        from = from,
        to = to,
        piece = moving,
        position = BoardPosition.fromRaw(String(squares)),
        captured = captured,
        capturedSquare = capturedSquare,
        rookFrom = rookFrom,
        rookTo = rookTo,
        promotion = promotion,
    )
}

/**
 * 从（旧 FEN、新 FEN、lastMove）推断这一步的动画。新局面对不上 lastMove 时返回 null，
 * 调用方做整体淡入（悔棋、开新局、恢复存档都走这条路）。
 */
fun inferMove(oldFen: String, newFen: String, lastMove: String?): MoveOutcome? {
    if (lastMove == null || lastMove.length !in 4..5) return null
    val old = BoardPosition.parse(oldFen)
    val new = BoardPosition.parse(newFen)
    if (old == new) return null
    val outcome = applyUci(old, lastMove) ?: return null
    return if (outcome.position == new) outcome else null
}

/**
 * 马的箭头要走的格子：先走两格、再拐一格。例如 f3 -> g5 得到 [f3, f5, g5]。
 * 非马着法返回 [from, to]。
 */
fun knightPathSquares(from: String, to: String): List<String> {
    val fromFile = fileOf(from)
    val fromRank = rankOf(from)
    val df = fileOf(to) - fromFile
    val dr = rankOf(to) - fromRank
    return when {
        abs(df) == 2 && abs(dr) == 1 -> listOf(from, squareName(fromFile + df, fromRank), to)
        abs(dr) == 2 && abs(df) == 1 -> listOf(from, squareName(fromFile, fromRank + dr), to)
        else -> listOf(from, to)
    }
}

/** from -> to 是不是马步（箭头画 L 形用）。 */
fun isKnightMove(from: String, to: String): Boolean {
    val df = abs(fileOf(to) - fileOf(from))
    val dr = abs(rankOf(to) - rankOf(from))
    return (df == 1 && dr == 2) || (df == 2 && dr == 1)
}
