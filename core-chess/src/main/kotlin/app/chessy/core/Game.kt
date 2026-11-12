package app.chessy.core

import java.util.Collections

enum class GameResult { ONGOING, WHITE_WINS, BLACK_WINS, DRAW }

enum class EndReason {
    NONE, CHECKMATE, STALEMATE, INSUFFICIENT_MATERIAL,
    FIFTY_MOVES, THREEFOLD_REPETITION, RESIGNATION, DRAW_AGREED, TIMEOUT
}

/** 一局棋：起始局面 + 着法序列。positions/moves 只读暴露。 */
class Game(start: Position = Position.START) {
    private val startPosition = start
    private val _positions = arrayListOf(start)
    private val _moves = arrayListOf<Move>()

    val positions: List<Position> = Collections.unmodifiableList(_positions)
    val moves: List<Move> = Collections.unmodifiableList(_moves)
    val current: Position get() = _positions.last()

    private var autoResult = GameResult.ONGOING
    private var autoReason = EndReason.NONE
    private var manualResult = GameResult.ONGOING
    private var manualReason = EndReason.NONE

    val result: GameResult
        get() = if (manualResult != GameResult.ONGOING) manualResult else autoResult
    val endReason: EndReason
        get() = if (manualResult != GameResult.ONGOING) manualReason else autoReason

    init {
        updateAuto()
    }

    fun play(move: Move) {
        check(result == GameResult.ONGOING) { "对局已结束，不能继续走子" }
        _positions.add(current.play(move))
        _moves.add(move)
        updateAuto()
    }

    /** 悔一步。认输 / 议和这类人工终局也一并撤销（悔棋就是"回到刚才"）。 */
    fun undo(): Move? {
        manualResult = GameResult.ONGOING
        manualReason = EndReason.NONE
        if (_moves.isEmpty()) return null
        val m = _moves.removeAt(_moves.lastIndex)
        _positions.removeAt(_positions.lastIndex)
        updateAuto()
        return m
    }

    /** 当前局面（按 positionKey）在整局中出现的次数，含当前这一次。 */
    fun repetitionCount(): Int {
        val key = current.positionKey()
        return _positions.count { it.positionKey() == key }
    }

    fun resign(loser: Color) {
        manualResult = if (loser == Color.WHITE) GameResult.BLACK_WINS else GameResult.WHITE_WINS
        manualReason = EndReason.RESIGNATION
    }

    fun agreeDraw() {
        manualResult = GameResult.DRAW
        manualReason = EndReason.DRAW_AGREED
    }

    /** 规则自动终局：将杀 > 逼和 > 子力不足 > 50 回合 > 三次重复。 */
    private fun updateAuto() {
        val p = current
        when {
            p.isCheckmate() -> {
                autoResult = if (p.sideToMove == Color.WHITE) GameResult.BLACK_WINS
                else GameResult.WHITE_WINS
                autoReason = EndReason.CHECKMATE
            }
            p.isStalemate() -> { autoResult = GameResult.DRAW; autoReason = EndReason.STALEMATE }
            p.isInsufficientMaterial() -> {
                autoResult = GameResult.DRAW
                autoReason = EndReason.INSUFFICIENT_MATERIAL
            }
            p.halfmoveClock >= 100 -> {
                autoResult = GameResult.DRAW
                autoReason = EndReason.FIFTY_MOVES
            }
            repetitionCount() >= 3 -> {
                autoResult = GameResult.DRAW
                autoReason = EndReason.THREEFOLD_REPETITION
            }
            else -> { autoResult = GameResult.ONGOING; autoReason = EndReason.NONE }
        }
    }

    private fun resultToken(): String = when (result) {
        GameResult.WHITE_WINS -> "1-0"
        GameResult.BLACK_WINS -> "0-1"
        GameResult.DRAW -> "1/2-1/2"
        GameResult.ONGOING -> "*"
    }

    fun toPgn(headers: Map<String, String> = emptyMap()): String {
        val sb = StringBuilder()
        val tags = LinkedHashMap(headers)
        if (startPosition != Position.START) {
            tags.putIfAbsent("SetUp", "1")
            tags.putIfAbsent("FEN", startPosition.fen())
        }
        tags["Result"] = resultToken()
        for ((k, v) in tags) sb.append("[$k \"$v\"]\n")
        if (tags.isNotEmpty()) sb.append('\n')

        val tokens = ArrayList<String>()
        for (i in _moves.indices) {
            val p = _positions[i]
            if (p.sideToMove == Color.WHITE) tokens.add("${p.fullmoveNumber}.")
            else if (i == 0) tokens.add("${p.fullmoveNumber}...")
            tokens.add(p.san(_moves[i]))
        }
        tokens.add(resultToken())
        sb.append(tokens.joinToString(" "))
        return sb.toString()
    }

    companion object {
        private val TAG_RE = Regex("\\[\\s*([A-Za-z0-9_]+)\\s*\"([^\"]*)\"\\s*\\]")
        private val RESULT_TOKENS = setOf("1-0", "0-1", "1/2-1/2", "*")

        /** 解析 PGN：支持标签、{…} 注释、;行尾注释、变着 (…)（嵌套）、NAG $n、结果标记。 */
        fun fromPgn(pgn: String): Game {
            val tags = LinkedHashMap<String, String>()
            for (m in TAG_RE.findAll(pgn)) tags[m.groupValues[1]] = m.groupValues[2]
            val body = TAG_RE.replace(pgn, " ")

            // 字符级扫描：去掉注释和变着
            val sb = StringBuilder(body.length)
            var depth = 0
            var inComment = false
            var inLineComment = false
            for (c in body) {
                if (inComment) { if (c == '}') inComment = false; continue }
                if (inLineComment) { if (c == '\n') inLineComment = false; continue }
                if (c == '{') { inComment = true; continue }
                if (c == ';') { inLineComment = true; continue }
                if (depth > 0) {
                    if (c == '(') depth++
                    else if (c == ')') depth--
                    continue
                }
                if (c == '(') { depth = 1; continue }
                sb.append(c)
            }

            val start = tags["FEN"]?.let { Position.fromFen(it) } ?: Position.START
            val game = Game(start)
            var seenResult = false
            for (raw in sb.toString().split(Regex("\\s+"))) {
                var tok = raw.trim()
                if (tok.isEmpty()) continue
                if (tok.startsWith("$")) continue                    // NAG
                if (tok in RESULT_TOKENS) { seenResult = true; continue }
                tok = tok.replaceFirst(Regex("^\\d+\\.*"), "")       // 回合数前缀
                if (tok.isEmpty() || tok.all { it == '.' }) continue // 纯省略号
                val move = try {
                    game.current.parseSan(tok)
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException("PGN 解析失败于着法 '$tok': ${e.message}")
                }
                game.play(move)
            }

            // 棋局未按规则结束、但 PGN 标了结果时按标记处理
            if (seenResult && game.result == GameResult.ONGOING) {
                when (tags["Result"] ?: lastResultToken(sb.toString())) {
                    "1-0" -> game.resign(Color.BLACK)
                    "0-1" -> game.resign(Color.WHITE)
                    "1/2-1/2" -> game.agreeDraw()
                    else -> {}
                }
            }
            return game
        }

        private fun lastResultToken(body: String): String? =
            body.trim().split(Regex("\\s+")).lastOrNull { it in RESULT_TOKENS }
    }
}
