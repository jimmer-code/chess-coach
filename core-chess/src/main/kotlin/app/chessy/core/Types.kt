package app.chessy.core

enum class Color {
    WHITE, BLACK;
    val opposite: Color get() = if (this == WHITE) BLACK else WHITE
}

enum class PieceType {
    PAWN, KNIGHT, BISHOP, ROOK, QUEEN, KING;

    /** SAN 中的棋子字母（兵不用）。 */
    internal val sanLetter: Char
        get() = when (this) {
            PAWN -> ' '; KNIGHT -> 'N'; BISHOP -> 'B'
            ROOK -> 'R'; QUEEN -> 'Q'; KING -> 'K'
        }

    /** UCI 中的升变字母（小写）。 */
    internal val promoLetter: Char
        get() = when (this) {
            KNIGHT -> 'n'; BISHOP -> 'b'; ROOK -> 'r'; QUEEN -> 'q'
            else -> throw IllegalArgumentException("不能升变为 $this")
        }
}

data class Piece(val type: PieceType, val color: Color) {
    internal val fenChar: Char
        get() {
            val c = when (type) {
                PieceType.PAWN -> 'P'; PieceType.KNIGHT -> 'N'; PieceType.BISHOP -> 'B'
                PieceType.ROOK -> 'R'; PieceType.QUEEN -> 'Q'; PieceType.KING -> 'K'
            }
            return if (color == Color.WHITE) c else c.lowercaseChar()
        }

    internal companion object {
        fun fromFenChar(c: Char): Piece? = when (c) {
            'P' -> Piece(PieceType.PAWN, Color.WHITE)
            'N' -> Piece(PieceType.KNIGHT, Color.WHITE)
            'B' -> Piece(PieceType.BISHOP, Color.WHITE)
            'R' -> Piece(PieceType.ROOK, Color.WHITE)
            'Q' -> Piece(PieceType.QUEEN, Color.WHITE)
            'K' -> Piece(PieceType.KING, Color.WHITE)
            'p' -> Piece(PieceType.PAWN, Color.BLACK)
            'n' -> Piece(PieceType.KNIGHT, Color.BLACK)
            'b' -> Piece(PieceType.BISHOP, Color.BLACK)
            'r' -> Piece(PieceType.ROOK, Color.BLACK)
            'q' -> Piece(PieceType.QUEEN, Color.BLACK)
            'k' -> Piece(PieceType.KING, Color.BLACK)
            else -> null
        }
    }
}

@JvmInline
value class Square(val index: Int) {
    init { require(index in 0..63) { "格子编号越界: $index" } }

    val file: Int get() = index and 7          // 0=a … 7=h
    val rank: Int get() = index shr 3          // 0=第1横排 … 7=第8横排
    val name: String get() = "${'a' + file}${'1' + rank}"

    override fun toString(): String = name

    companion object {
        fun of(file: Int, rank: Int): Square {
            require(file in 0..7 && rank in 0..7) { "无效行列: file=$file rank=$rank" }
            return Square(rank * 8 + file)
        }

        fun parse(name: String): Square {
            require(name.length == 2 && name[0] in 'a'..'h' && name[1] in '1'..'8') {
                "无效格子名: $name"
            }
            return Square((name[1] - '1') * 8 + (name[0] - 'a'))
        }
    }
}

data class Move(val from: Square, val to: Square, val promotion: PieceType? = null) {
    init {
        require(promotion == null || (promotion != PieceType.PAWN && promotion != PieceType.KING)) {
            "无效的升变类型: $promotion"
        }
    }

    fun uci(): String = from.name + to.name + (promotion?.promoLetter?.toString() ?: "")

    override fun toString(): String = uci()

    companion object {
        fun parseUci(uci: String): Move {
            require(uci.length == 4 || uci.length == 5) { "无效 UCI 着法: $uci" }
            val promo = if (uci.length == 5) when (uci[4]) {
                'n' -> PieceType.KNIGHT; 'b' -> PieceType.BISHOP
                'r' -> PieceType.ROOK; 'q' -> PieceType.QUEEN
                else -> throw IllegalArgumentException("无效升变标记: $uci")
            } else null
            return Move(Square.parse(uci.substring(0, 2)), Square.parse(uci.substring(2, 4)), promo)
        }
    }
}
