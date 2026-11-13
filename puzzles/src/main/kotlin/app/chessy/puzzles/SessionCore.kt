package app.chessy.puzzles

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.Position
import java.util.Collections
import java.util.WeakHashMap

/*
 * PuzzleSession 的实现。契约文件 PuzzlesApi.kt 里不能加字段，
 * 所以会话状态挂在 SessionCore 上，用弱键的表按会话对象存取（会话回收时状态一起释放）。
 * 和契约一样：线程不安全，由调用方在同一线程上用。
 */
private val cores = Collections.synchronizedMap(WeakHashMap<PuzzleSession, SessionCore>())

internal fun PuzzleSession.core(): SessionCore =
    cores.getOrPut(this) { SessionCore(puzzle) }

/**
 * 一道题的判题状态机。
 *
 * positions[i] = 走完 puzzle.moves[0..i-1] 后的局面；positions[cursor] 是当前题面局面，
 * 也就是说 cursor 永远指向下一步该走的着法下标（人方的着法在奇数下标上）。
 * 人方偏离剧本走的那步（走错的，或最后一步走了别的但同样好的）不进 positions，
 * 作为 [offScript]/[offScriptUci] 叠层存在，retry() 或 solution() 时丢弃。
 */
internal class SessionCore(val puzzle: Puzzle) {
    private val positions = ArrayList<Position>(puzzle.moves.size + 1)
    private var cursor = 0
    private var offScript: Position? = null
    private var offScriptUci: String? = null
    private var hintCount = 0
    private var pending: Submit.NeedsJudge? = null

    var status = SessionStatus.YOUR_TURN
        private set
    var failed = false
        private set

    val solver: Color get() = positions[1].sideToMove
    val startFen: String get() = positions[1].fen()
    val fen: String get() = (offScript ?: positions[cursor]).fen()
    val lastMove: String? get() = offScriptUci ?: puzzle.moves.getOrNull(cursor - 1)
    val solvedClean: Boolean get() = status == SessionStatus.FINISHED && !failed

    init {
        require(puzzle.moves.isNotEmpty() && puzzle.moves.size % 2 == 0) {
            "着法表应为偶数步（对方起手、人方收尾），实际 ${puzzle.moves.size} 步"
        }
        var pos = Position.fromFen(puzzle.fen)
        positions.add(pos)
        pos = pos.play(Move.parseUci(puzzle.moves[0]))
        positions.add(pos)
        cursor = 1
    }

    fun submit(uci: String): Submit {
        if (status != SessionStatus.YOUR_TURN) return Submit.Illegal
        val move = try {
            Move.parseUci(uci)
        } catch (e: RuntimeException) {
            return Submit.Illegal
        }
        val pos = positions[cursor]
        if (!pos.isLegal(move)) return Submit.Illegal
        val answer = puzzle.moves[cursor]
        if (uci == answer || pos.play(move).isCheckmate()) return accept(pos, move)
        return Submit.NeedsJudge(pos.fen(), uci, answer).also { pending = it }
    }

    /** 人方走对了（答案或直接将死）：走进局面；还有后续时自动走对方的应着。 */
    private fun accept(pos: Position, move: Move): Submit {
        pending = null
        val next = pos.play(move)
        if (move.uci() != puzzle.moves[cursor]) {
            // 不是答案但直接将死（能进 accept 的非答案着法必是将死）：解完
            offScript = next
            offScriptUci = move.uci()
            status = SessionStatus.FINISHED
            return Submit.Correct(null, true)
        }
        positions.add(next)
        cursor++
        if (cursor >= puzzle.moves.size || next.isCheckmate() || next.isStalemate()) {
            status = SessionStatus.FINISHED
            return Submit.Correct(null, true)
        }
        val reply = puzzle.moves[cursor]
        positions.add(next.play(Move.parseUci(reply)))
        cursor++
        return Submit.Correct(reply, false)
    }

    fun resolve(judged: Submit.NeedsJudge, answer: MoveJudgement, played: MoveJudgement): Judged {
        check(judged == pending) { "resolve 的 pending 不是当前局面发出的（已过期）" }
        pending = null
        val pos = positions[cursor]
        if (Judging.alternativeOk(answer, played)) {
            if (cursor == puzzle.moves.lastIndex) {
                // 最后一步走了别的但同样好：局面停在你走的那步之后
                offScript = pos.play(Move.parseUci(judged.played))
                offScriptUci = judged.played
                status = SessionStatus.FINISHED
                return Judged.AlternativeSolved(judged.answer)
            }
            return Judged.AlsoGoodTryAgain
        }
        offScript = pos.play(Move.parseUci(judged.played))
        offScriptUci = judged.played
        status = SessionStatus.WRONG
        failed = true
        return Judged.Wrong(played.bestReply)
    }

    fun retry() {
        if (status != SessionStatus.WRONG) return
        offScript = null
        offScriptUci = null
        status = SessionStatus.YOUR_TURN
    }

    fun hint(): PuzzleHint? {
        if (status != SessionStatus.YOUR_TURN) return null
        failed = true
        val answer = puzzle.moves[cursor]
        return if (hintCount++ == 0) {
            PuzzleHint.Piece(answer.substring(0, 2))
        } else {
            PuzzleHint.Arrow(answer.substring(0, 2), answer.substring(2, 4))
        }
    }

    fun solution(): List<String> {
        if (status == SessionStatus.FINISHED) return emptyList()
        offScript = null
        offScriptUci = null
        pending = null
        failed = true
        val rest = ArrayList<String>(puzzle.moves.size - cursor)
        while (cursor < puzzle.moves.size) {
            val uci = puzzle.moves[cursor]
            positions.add(positions[cursor].play(Move.parseUci(uci)))
            rest.add(uci)
            cursor++
        }
        status = SessionStatus.FINISHED
        return rest
    }
}
