package app.chessy.maia

/**
 * 最小棋盘表示，只解析 FEN 前两个字段（棋子分布、轮走方）。
 * Maia-3 的输入编码只用这两项（易位权、吃过路兵、回合计数都不进模型）。
 *
 * 格子编号：a1 = 0，b1 = 1，…，h8 = 63（与 python-chess 的 square(file, rank) 一致）。
 * 棋子值：+1..+6 = 白 P N B R Q K，-1..-6 = 黑 P N B R Q K，0 = 空。
 */
internal class MaiaFen private constructor(
    val pieces: IntArray,
    val whiteToMove: Boolean,
) {
    companion object {
        private val PIECE_VALUES = mapOf(
            'P' to 1, 'N' to 2, 'B' to 3, 'R' to 4, 'Q' to 5, 'K' to 6,
            'p' to -1, 'n' to -2, 'b' to -3, 'r' to -4, 'q' to -5, 'k' to -6,
        )

        fun parse(fen: String): MaiaFen {
            val fields = fen.trim().split(Regex("\\s+"))
            require(fields.size >= 2) { "FEN 至少需要棋子分布和轮走方两个字段: $fen" }
            val pieces = IntArray(64)
            val rows = fields[0].split('/')
            require(rows.size == 8) { "FEN 棋子分布应有 8 行: $fen" }
            for ((rowIndex, row) in rows.withIndex()) {
                val rank = 7 - rowIndex // FEN 第一行是第 8 横排
                var file = 0
                for (c in row) {
                    when {
                        c in '1'..'8' -> file += c - '0'
                        else -> {
                            val v = PIECE_VALUES[c]
                                ?: throw IllegalArgumentException("FEN 非法棋子字符 '$c': $fen")
                            require(file < 8) { "FEN 行超出 8 列: $fen" }
                            pieces[rank * 8 + file] = v
                            file++
                        }
                    }
                }
                require(file == 8) { "FEN 行棋子数不对: $fen" }
            }
            val whiteToMove = when (fields[1]) {
                "w" -> true
                "b" -> false
                else -> throw IllegalArgumentException("FEN 轮走方应为 w 或 b: $fen")
            }
            return MaiaFen(pieces, whiteToMove)
        }
    }
}
