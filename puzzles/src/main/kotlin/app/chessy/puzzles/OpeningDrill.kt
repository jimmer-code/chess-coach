package app.chessy.puzzles

import app.chessy.core.Color
import app.chessy.openings.OpeningLine
import app.chessy.openings.OpeningSubtree
import app.chessy.openings.OpeningTree
import kotlin.random.Random

/** 开局路线训练的回合。 */
enum class OpeningDrillTurn { OPPONENT, YOU, FINISHED }

/** 状态机当前状态，局面用开局树的 position key 表示。 */
data class OpeningDrillState(
    val positionKey: String,
    val turn: OpeningDrillTurn,
    val routeIndex: Int,
    val extensionMoves: Int,
    val wrongMoves: Int,
    val failed: Boolean,
    val playedOutsideMove: String? = null,
)

data class OpeningCandidate(val uci: String, val weight: Double = 1.0)

sealed interface OpeningSubmit {
    data object Illegal : OpeningSubmit
    data class Correct(val finished: Boolean) : OpeningSubmit
    data class NeedsJudge(val positionKey: String, val played: String, val answer: String) : OpeningSubmit
}

sealed interface OpeningJudged {
    data object SoftMiss : OpeningJudged
    data class Wrong(val penaltyMove: String? = null) : OpeningJudged
}

/**
 * P2 的纯逻辑状态机。它不解析 FEN，也不调用引擎，调用方负责把当前 key 映射到棋盘并在
 * [OpeningSubmit.NeedsJudge] 后传入胜率结论。
 */
class OpeningDrill(
    val line: OpeningLine,
    private val tree: OpeningTree,
    private val maxExtensionMoves: Int = 4,
) {
    private val subtree: OpeningSubtree = tree.subtree(line)
    private var key: String = tree.rootKey
    private var routeIndex = 0
    private var extensionMoves = 0
    private var wrongMoves = 0
    private var failed = false
    private var pending: OpeningSubmit.NeedsJudge? = null
    private var pendingKey: String? = null
    private var playedOutside: String? = null
    private val missedKeys = HashSet<String>()

    val state: OpeningDrillState
        get() = OpeningDrillState(
            positionKey = key,
            turn = turn(),
            routeIndex = routeIndex,
            extensionMoves = extensionMoves,
            wrongMoves = wrongMoves,
            failed = failed,
            playedOutsideMove = playedOutside,
        )

    /** 当前轮到谁。路线阶段由着法下标决定，目标局面后按局面键的 side-to-move 判断。 */
    fun turn(): OpeningDrillTurn {
        if (routeIndex >= line.moves.size && extensionMoves >= maxExtensionMoves) return OpeningDrillTurn.FINISHED
        if (routeIndex < line.moves.size) {
            val color = if (routeIndex % 2 == 0) Color.WHITE else Color.BLACK
            return if (color == line.side) OpeningDrillTurn.YOU else OpeningDrillTurn.OPPONENT
        }
        if (subtree.children[key].orEmpty().isEmpty()) return OpeningDrillTurn.FINISHED
        val side = key.split(' ').getOrNull(1)
        return if (side == null) OpeningDrillTurn.FINISHED
        else if ((side == "w") == (line.side == Color.WHITE)) OpeningDrillTurn.YOU else OpeningDrillTurn.OPPONENT
    }

    /** 第一段和第二段都只允许库中的电脑着法。返回空列表表示提前结束。 */
    fun opponentCandidates(): List<OpeningCandidate> {
        if (turn() != OpeningDrillTurn.OPPONENT) return emptyList()
        val source = if (routeIndex < line.moves.size) {
            listOf(line.moves[routeIndex])
        } else {
            subtree.children[key].orEmpty().keys.toList()
        }
        return source.map { OpeningCandidate(it) }
    }

    /** 按给定权重取电脑着法，权重全为零时按第一个。随机源由调用方传入以便可复现测试。 */
    fun chooseOpponent(candidates: List<OpeningCandidate> = opponentCandidates(), random: Random = Random.Default): String? {
        if (candidates.isEmpty()) return null
        val total = candidates.sumOf { it.weight.coerceAtLeast(0.0) }
        if (total <= 0.0) return candidates.first().uci
        var needle = random.nextDouble() * total
        for (candidate in candidates) {
            needle -= candidate.weight.coerceAtLeast(0.0)
            if (needle <= 0.0) return candidate.uci
        }
        return candidates.last().uci
    }

    /** 推进电脑一步。路线阶段必须是路线原着法，延伸阶段必须来自 subtree。 */
    fun opponentMove(uci: String): Boolean {
        if (turn() != OpeningDrillTurn.OPPONENT || pending != null) return false
        val next = if (routeIndex < line.moves.size) {
            if (uci != line.moves[routeIndex]) return false
            tree.child(key, uci)
        } else subtree.children[key]?.get(uci)
        if (next == null) return false
        key = next
        if (routeIndex < line.moves.size) routeIndex++
        return true
    }

    /** 玩家走一步。库内着法算对，库外着法交由 [resolve] 判定。 */
    fun play(uci: String): OpeningSubmit {
        if (turn() != OpeningDrillTurn.YOU || pending != null) return OpeningSubmit.Illegal
        val next = if (routeIndex < line.moves.size) {
            if (uci != line.moves[routeIndex]) {
                val answer = line.moves[routeIndex]
                return OpeningSubmit.NeedsJudge(key, uci, answer).also { pending = it; pendingKey = key; playedOutside = uci }
            }
            tree.child(key, uci)
        } else subtree.children[key]?.get(uci)
        if (next == null) {
            val answer = bestMove()
            if (answer == null) return OpeningSubmit.Correct(finishNow())
            return OpeningSubmit.NeedsJudge(key, uci, answer).also { pending = it; pendingKey = key; playedOutside = uci }
        }
        key = next
        if (routeIndex < line.moves.size) routeIndex++ else extensionMoves++
        val finished = finishNow()
        return OpeningSubmit.Correct(finished)
    }

    /** 以胜率差判定库外着法。差值不超过 5% 时 SoftMiss，否则计错。 */
    fun resolve(pending: OpeningSubmit.NeedsJudge, winDifference: Double, penaltyMove: String? = null): OpeningJudged {
        if (this.pending !== pending) return OpeningJudged.Wrong(penaltyMove)
        this.pending = null
        val result = if (winDifference <= 0.05 + 1e-9) {
            OpeningJudged.SoftMiss
        } else {
            failed = true
            wrongMoves++
            OpeningJudged.Wrong(penaltyMove)
        }
        return result
    }

    /** 退回库外着法前的局面，SoftMiss 和 Wrong 都使用。 */
    fun retry() {
        if (pending == null && playedOutside == null) return
        key = pendingKey ?: key
        pending = null
        playedOutside = null
        pendingKey = null
    }

    /** 这一步该走的库内着法（路线上的那步，延伸段是最常见的那步）。不计错，给"跟着走"用。 */
    fun expectedMove(): String? {
        if (turn() != OpeningDrillTurn.YOU || pending != null) return null
        return if (routeIndex < line.moves.size) line.moves[routeIndex] else bestMove()
    }

    /** 这步在不在库里（路线段只认路线那步，延伸段认子树里的任何一步）。不改状态。 */
    fun isBookMove(uci: String): Boolean {
        if (turn() != OpeningDrillTurn.YOU || pending != null) return false
        return if (routeIndex < line.moves.size) uci == line.moves[routeIndex]
        else subtree.children[key]?.containsKey(uci) == true
    }

    /** 提示库内最常见着法，并记一次错（同一局面多次提示 / 走错只算一次）。 */
    fun hint(): String? {
        val move = expectedMove() ?: return null
        markMiss()
        return move
    }

    /**
     * 走了路线 / 库外的着法：记一次错（同一局面只算一次），局面不动，返回该走的那步。
     * 不经过 [play] / [resolve]，调用方直接把棋子弹回去。
     */
    fun miss(): String? {
        val move = expectedMove() ?: return null
        markMiss()
        return move
    }

    private fun markMiss() {
        if (missedKeys.add(key)) {
            failed = true
            wrongMoves++
        }
    }

    /** 你这一方在路线段一共要走几步、已经走了几步。 */
    fun yourRouteMoves(): Int = line.moves.indices.count { colorAt(it) == line.side }

    fun yourRouteMovesDone(): Int = (0 until routeIndex.coerceAtMost(line.moves.size)).count { colorAt(it) == line.side }

    private fun colorAt(index: Int): Color = if (index % 2 == 0) Color.WHITE else Color.BLACK

    val maxExtension: Int get() = maxExtensionMoves

    fun isFinished(): Boolean = turn() == OpeningDrillTurn.FINISHED

    private fun bestMove(): String? = subtree.children[key]?.keys?.firstOrNull()

    private fun finishNow(): Boolean {
        if (routeIndex < line.moves.size) return false
        if (extensionMoves >= maxExtensionMoves) return true
        if (subtree.children[key].orEmpty().isEmpty()) return true
        return false
    }

    companion object {
        const val SOFT_MISS_TOLERANCE = 0.05
    }
}
