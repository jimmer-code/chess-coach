package app.chessy.llm

/**
 * 着法记号的中文文本识别（[SanGuard] 的实现）。
 *
 * 识别范围严格按 [SanGuard] 的 KDoc：
 * - 棋子着法：`Nf3`、`Nbd7`、`R1e2`、`Qh4xe1`；
 * - 吃子：`exd5`、`Bxf7+`；
 * - 易位：`O-O`、`O-O-O`，也接受数字写法 `0-0`、`0-0-0`；
 * - 升变：`e8=Q`、`exd8=N+`；
 * - 带将军/将杀的兵步：`d5+`、`d5#`（单独的 `e4` 只是格子名，由 [squareTokens] 处理）；
 * - 后缀 `+`、`#`、`!`、`?` 跟着记号一起返回。
 *
 * 前后紧挨 ASCII 字母或数字的不算记号（"ANf3x" 里没有着法）；中文字符不算"紧挨"。
 */
internal object SanGrammar {

    /**
     * 一个着法记号。
     * 交替分支的顺序有讲究：`O-O-O` 必须在 `O-O` 之前，否则会被截断。
     */
    private val MOVE = Regex(
        "(?<![A-Za-z0-9])(?:" +
            "O-O-O|O-O|0-0-0|0-0" +
            "|[KQRBN][a-h]?[1-8]?x?[a-h][1-8](?:=[QRBN])?" +
            "|[a-h]x[a-h][1-8](?:=[QRBN])?" +
            "|[a-h][1-8]=[QRBN]" +
            "|[a-h][1-8](?=[+#])" +
            ")" +
            "(?:[+#])?(?:[!?]+)?(?![A-Za-z0-9])",
    )

    private val SQUARE = Regex("(?<![A-Za-z0-9])[a-h][1-8](?![A-Za-z0-9])")

    /** 去掉 `+`、`#`、`!`、`?`，并把易位的数字写法 `0` 统一成字母 `O`，用于比较。 */
    fun normalize(token: String): String =
        token.trim().replace('0', 'O').trimEnd('+', '#', '!', '?')

    private fun moveMatches(text: String): List<MatchResult> = MOVE.findAll(text).toList()

    fun sanTokens(text: String): List<String> = moveMatches(text).map { it.value }

    fun squareTokens(text: String): List<String> {
        val moves = moveMatches(text)
        return SQUARE.findAll(text)
            .filter { square -> moves.none { it.range.first <= square.range.first && square.range.last <= it.range.last } }
            .map { it.value }
            .toList()
    }

    fun isClean(text: String, allowedSan: Set<String>, allowedSquares: Set<String>): Boolean {
        val allowedMoves = allowedSan.mapTo(HashSet()) { normalize(it) }
        if (sanTokens(text).any { normalize(it) !in allowedMoves }) return false
        return squareTokens(text).all { it in allowedSquares }
    }
}

/** FEN / 事实 JSON 里的格子集合。 */
internal object SquareSet {

    private val ANY_SQUARE = Regex("[a-h][1-8]")

    /** 文本里出现的所有 a1～h8 记号（不检查边界，用于 factsJson / 引擎变化这种机器生成的文本）。 */
    fun fromText(text: String): Set<String> = ANY_SQUARE.findAll(text).mapTo(HashSet()) { it.value }

    /** FEN 棋盘段里有子的格子。 */
    fun fromFen(fen: String): Set<String> {
        val board = fen.trim().substringBefore(' ')
        val out = HashSet<String>()
        var rank = 8
        var file = 0
        for (ch in board) {
            when {
                ch == '/' -> {
                    rank--
                    file = 0
                }
                ch in '1'..'8' -> file += ch - '0'
                else -> {
                    if (file in 0..7 && rank in 1..8) out += "${'a' + file}$rank"
                    file++
                }
            }
        }
        return out
    }
}
