package app.chessy.game

import kotlin.math.pow
import kotlin.math.roundToInt

/** 玩家等级分估计（任务单第 3 节）。 */
object Rating {
    const val INITIAL = 800
    const val FLOOR = 400
    const val K_FIRST_GAMES = 40       // 前 10 局
    const val K_REGULAR = 24           // 之后
    const val PROVISIONAL_GAMES = 10

    /** 期望得分 E = 1 / (1 + 10^((对手分 − R)/400))。 */
    fun expectedScore(player: Int, opponent: Int): Double =
        1.0 / (1.0 + 10.0.pow((opponent - player) / 400.0))

    fun kFactor(gamesPlayed: Int): Int = if (gamesPlayed < PROVISIONAL_GAMES) K_FIRST_GAMES else K_REGULAR

    /**
     * 一局结束后的新分数。score 为玩家视角的实际得分（胜 1、和 0.5、负 0）。
     * 返回 (新分数, 实际增量)；实际增量考虑了下限裁剪，退分时用它。
     */
    fun applyGame(player: Int, opponent: Int, score: Double, gamesPlayed: Int): Pair<Int, Int> {
        val delta = (kFactor(gamesPlayed) * (score - expectedScore(player, opponent))).roundToInt()
        val next = maxOf(FLOOR, player + delta)
        return next to (next - player)
    }

    /** 自适应对手分 = R + 100，四舍五入到 50，夹在 800～2200。 */
    fun adaptiveOpponentElo(player: Int): Int =
        ((player + 100 + 25) / 50 * 50).coerceIn(800, 2200)
}
