package app.chessy.engine

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.core.Square
import app.chessy.maia.MaiaMove
import app.chessy.maia.MaiaResult
import app.chessy.maia.MaiaSampling
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 电脑选着法（纯 Kotlin，可 JVM 单测）。
 *
 * 输入：Maia 结果、当前局面、性格、电脑已走步数、本局着法、最近几局电脑开局记录、随机数源。
 * 输出：着法 + 模拟思考时间（毫秒，含推理已花掉的时间，由调用方扣掉实测耗时）。
 *
 * 性格加权：在 Maia 概率上乘系数再归一化，每步总系数夹在 [MIN_COEF]～[MAX_COEF]，
 * 不把 Maia 的分布改得面目全非（PLAN 3.2：小幅重新加权，不改变"像人"的本质）。
 */
class OpponentBrain(private val rng: Random = Random.Default) {

    data class Choice(val uci: String, val thinkMs: Long)

    /**
     * 选一步。
     *
     * @param result Maia 结果（合法着法上归一化、降序；WDL 为轮走方 = 电脑视角）
     * @param position 当前局面（轮走方是电脑）
     * @param computerMoveCount 电脑本局已走步数（第 1 步前为 0）
     * @param gameUcis 本局全部着法（UCI，按顺序）
     * @param recentOpenings 最近 5 局电脑在前 4 步走过的（局面键 → 着法列表）
     * @param opponentElo 电脑的等级分（思考时间的等级分系数用）
     */
    fun choose(
        result: MaiaResult,
        position: Position,
        personality: Personality,
        computerMoveCount: Int,
        gameUcis: List<String>,
        recentOpenings: Map<String, List<String>>,
        opponentElo: Int,
    ): Choice {
        val adjusted = reweight(result, position, personality, computerMoveCount, gameUcis, recentOpenings)
        val uci = MaiaSampling.sample(adjusted, TEMPERATURE, TOP_P, rng)
        val thinkMs = (thinkSeconds(result, result.moves.size, computerMoveCount, opponentElo) * 1000).roundToLong()
        return Choice(uci, thinkMs)
    }

    // ---------- 加权 ----------

    /**
     * 单个着法的总系数（已夹 [MIN_COEF]～[MAX_COEF]，未含防重复系数；
     * 防重复的 ×0.75 在 [moveCoefficient] 里一起算）。
     */
    internal fun moveCoefficient(
        move: Move,
        position: Position,
        personality: Personality,
        computerMoveCount: Int,
        gameUcis: List<String>,
        recentOpenings: Map<String, List<String>>,
    ): Double {
        var c = 1.0
        when (personality) {
            Personality.AGGRESSIVE -> {
                if (position.givesCheck(move)) c *= AGG_CHECK
                if (position.isCapture(move)) c *= AGG_CAPTURE
                if (nearEnemyKing(position, move)) c *= AGG_NEAR_KING
                c *= openingBoost(personality, position, computerMoveCount, gameUcis, move)
            }
            Personality.SOLID -> {
                if (position.isCastle(move)) c *= SOLID_CASTLE
                if (retreatsOrProtects(position, move)) c *= SOLID_RETREAT
                if (position.givesCheck(move)) c *= SOLID_CHECK
                if (castledWingPawnPush(position, move)) c *= SOLID_WING_PAWN
                c *= openingBoost(personality, position, computerMoveCount, gameUcis, move)
            }
            Personality.BALANCED -> Unit
        }
        // 防重复：同一局面最近几局走过，概率 ×0.75
        if (recentOpenings[position.positionKey()]?.contains(move.uci()) == true) c *= ANTI_REPEAT
        return c.coerceIn(MIN_COEF, MAX_COEF)
    }

    private fun reweight(
        result: MaiaResult,
        position: Position,
        personality: Personality,
        computerMoveCount: Int,
        gameUcis: List<String>,
        recentOpenings: Map<String, List<String>>,
    ): MaiaResult {
        val legal = position.legalMoves().map { it.uci() }.toSet()
        val weighted = result.moves.mapNotNull { m ->
            if (m.uci !in legal) return@mapNotNull null
            val mv = runCatching { Move.parseUci(m.uci) }.getOrNull() ?: return@mapNotNull null
            val c = moveCoefficient(mv, position, personality, computerMoveCount, gameUcis, recentOpenings)
            MaiaMove(m.uci, (m.prob * c).toFloat())
        }
        val sum = weighted.sumOf { it.prob.toDouble() }
        if (weighted.isEmpty() || sum <= 0.0) return result
        return result.copy(
            moves = weighted.map { MaiaMove(it.uci, (it.prob / sum).toFloat()) }.sortedByDescending { it.prob },
        )
    }

    /** 走到对方王周围两格内（切比雪夫距离 ≤ 2，含贴着王）。 */
    private fun nearEnemyKing(position: Position, move: Move): Boolean {
        val ek = position.kingSquare(position.sideToMove.opposite)
        return chebyshev(move.to, ek) <= 2
    }

    private fun chebyshev(a: Square, b: Square): Int =
        maxOf(abs(a.file - b.file), abs(a.rank - b.rank))

    /**
     * "把受攻击的子退回或保护"：走的这个子之前被对方攻击，
     * 走完后它落到不被攻击的格子，或虽仍被攻击但已有己方保护。
     */
    private fun retreatsOrProtects(position: Position, move: Move): Boolean {
        val enemy = position.sideToMove.opposite
        if (!position.isAttacked(move.from, enemy)) return false
        val next = position.play(move)
        return !next.isAttacked(move.to, enemy) ||
                next.attackers(move.to, position.sideToMove).isNotEmpty()
    }

    /**
     * "挺己方已易位那侧的王前兵"：己方王已在王翼（王在 f/g/h 列）时挺 f/g/h 列的兵，
     * 或王已在后翼（王在 a/b/c 列）时挺 a/b/c 列的兵；王还在中路（d/e 列）不惩罚。
     */
    private fun castledWingPawnPush(position: Position, move: Move): Boolean {
        if (position.pieceAt(move.from)?.type != PieceType.PAWN) return false
        val kingFile = position.kingSquare(position.sideToMove).file
        val wing = when {
            kingFile >= 5 -> 5..7
            kingFile <= 2 -> 0..2
            else -> return false
        }
        return move.from.file in wing
    }

    /**
     * 开局偏好（电脑前 4 步内有效，返回乘系数）。
     * 进攻型（执白）：第一步 e2e4 ×1.6；1.e4 e5 后 f2f4（王翼弃兵）×1.4、f1c4（意大利）×1.3。
     * 稳健型（执白）：第一步 d2d4 ×1.6；前 4 步内 c1f4（伦敦体系出象）×1.3。
     * 稳健型（执黑）：应 1.e4 时 c7c6（卡罗-康）×1.4。
     */
    private fun openingBoost(
        personality: Personality,
        position: Position,
        computerMoveCount: Int,
        gameUcis: List<String>,
        move: Move,
    ): Double {
        if (computerMoveCount >= 4) return 1.0
        val uci = move.uci()
        val isWhite = position.sideToMove == Color.WHITE
        return when (personality) {
            Personality.AGGRESSIVE -> when {
                !isWhite -> 1.0
                gameUcis.isEmpty() && uci == "e2e4" -> AGG_OPEN_E4
                gameUcis == E4_E5 && uci == "f2f4" -> AGG_OPEN_F4
                gameUcis == E4_E5 && uci == "f1c4" -> AGG_OPEN_BC4
                else -> 1.0
            }
            Personality.SOLID -> when {
                isWhite && gameUcis.isEmpty() && uci == "d2d4" -> SOLID_OPEN_D4
                isWhite && uci == "c1f4" -> SOLID_OPEN_BF4
                !isWhite && gameUcis == E4_ONLY && uci == "c7c6" -> SOLID_OPEN_C6
                else -> 1.0
            }
            Personality.BALANCED -> 1.0
        }
    }

    // ---------- 思考时间 ----------

    /**
     * 模拟思考时间（秒，含推理已经花掉的时间；PLAN 3.2 的区间）。
     *
     * @param result Maia 结果；只有一个合法着法时可传 null（不推理也要走）
     */
    fun thinkSeconds(
        result: MaiaResult?,
        legalMoveCount: Int,
        computerMoveCount: Int,
        opponentElo: Int,
    ): Double {
        val seconds = when {
            legalMoveCount <= 1 -> uniform(THINK_ONLY_MIN, THINK_ONLY_MAX)
            computerMoveCount < 3 -> uniform(THINK_OPENING_MIN, THINK_OPENING_MAX)
            (result?.moves?.firstOrNull()?.prob ?: 0f) >= THINK_OBVIOUS_PROB ->
                uniform(THINK_OBVIOUS_MIN, THINK_OBVIOUS_MAX)
            else -> {
                val entropy = MaiaSampling.entropy(result!!)
                val base = (THINK_BASE + THINK_ENTROPY_COEF * entropy).coerceIn(THINK_MIN, THINK_MAX)
                (base * eloFactor(opponentElo) * lognormalJitter()).coerceIn(THINK_FINAL_MIN, THINK_MAX)
            }
        }
        return seconds
    }

    /** 等级分系数：800 分 0.85，线性到 2200 分 1.15（区间外取端点）。 */
    private fun eloFactor(elo: Int): Double {
        val t = ((elo - ELO_FLOOR).toDouble() / (ELO_CEIL - ELO_FLOOR)).coerceIn(0.0, 1.0)
        return ELO_FACTOR_MIN + t * (ELO_FACTOR_MAX - ELO_FACTOR_MIN)
    }

    private fun uniform(a: Double, b: Double): Double = a + (b - a) * rng.nextDouble()

    /** 对数正态抖动 exp(N(0, σ))，σ≈0.25，Box-Muller 造高斯。 */
    private fun lognormalJitter(): Double {
        val u1 = rng.nextDouble().coerceAtLeast(1e-12)
        val u2 = rng.nextDouble()
        val z = sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
        return exp(z * JITTER_SIGMA)
    }

    // ---------- 提和 ----------

    /**
     * 是否接受提和。
     *
     * @param expectedScore 电脑的期望得分 E = 胜 + 0.5 × 和（电脑视角，0~1）
     * @param halfmoves 本局已走半回合数
     * @param sinceLastOffer 距上次提和的半回合数，本局首次提和传 null
     */
    fun shouldAcceptDraw(expectedScore: Double, halfmoves: Int, sinceLastOffer: Int?): Boolean {
        // 同一局里 10 个半回合内第二次提和直接拒绝
        if (sinceLastOffer != null && sinceLastOffer < DRAW_COOLDOWN) return false
        if (expectedScore < DRAW_ACCEPT_E) return true
        return halfmoves >= DRAW_LATE_HALFMOVE && expectedScore < DRAW_ACCEPT_LATE_E
    }

    companion object {
        // 抽样（PLAN 3.2：Temperature≈1.0、TopP≈0.95）
        const val TEMPERATURE = 1.0f
        const val TOP_P = 0.95f

        // 每步总系数夹取范围（任务单规定）
        const val MIN_COEF = 0.7
        const val MAX_COEF = 1.6

        // 性格系数（任务单规定）
        const val AGG_CHECK = 1.4
        const val AGG_CAPTURE = 1.25
        const val AGG_NEAR_KING = 1.15
        const val AGG_OPEN_E4 = 1.6
        const val AGG_OPEN_F4 = 1.4
        const val AGG_OPEN_BC4 = 1.3
        const val SOLID_CASTLE = 1.4
        const val SOLID_RETREAT = 1.15
        const val SOLID_CHECK = 0.9
        const val SOLID_WING_PAWN = 0.75
        const val SOLID_OPEN_D4 = 1.6
        const val SOLID_OPEN_BF4 = 1.3
        const val SOLID_OPEN_C6 = 1.4
        const val ANTI_REPEAT = 0.75

        // 思考时间（秒；PLAN 3.2："明显的一步 0.5~1.5 秒；复杂局面 2~6 秒，加上随机抖动"）
        const val THINK_ONLY_MIN = 0.3
        const val THINK_ONLY_MAX = 0.6
        const val THINK_OPENING_MIN = 0.5
        const val THINK_OPENING_MAX = 1.2
        const val THINK_OBVIOUS_PROB = 0.85f
        const val THINK_OBVIOUS_MIN = 0.5
        const val THINK_OBVIOUS_MAX = 1.5
        const val THINK_BASE = 1.0
        const val THINK_ENTROPY_COEF = 1.6
        const val THINK_MIN = 1.2
        const val THINK_MAX = 6.0
        const val THINK_FINAL_MIN = 0.4
        const val JITTER_SIGMA = 0.25
        const val ELO_FLOOR = 800
        const val ELO_CEIL = 2200
        const val ELO_FACTOR_MIN = 0.85
        const val ELO_FACTOR_MAX = 1.15

        // 提和（任务单规定）
        const val DRAW_ACCEPT_E = 0.40
        const val DRAW_LATE_HALFMOVE = 80
        const val DRAW_ACCEPT_LATE_E = 0.55
        const val DRAW_COOLDOWN = 10

        private val E4_E5 = listOf("e2e4", "e7e5")
        private val E4_ONLY = listOf("e2e4")
    }
}
