package app.chessy.sf

import kotlin.math.exp

/**
 * 把 Stockfish 的分数换成 0..1 的胜率。
 *
 * 公式取自 Lichess（`winrate = 50 + 50 * (2 / (1 + exp(-0.00368208 * cp)) - 1)`，
 * 结果是百分比，这里除 100 换成 0..1）。
 */
object WinChance {

    private const val K = 0.00368208

    /** 厘兵分数（轮走方视角）→ 胜率，0..1。 */
    fun fromCp(cp: Int): Double = 1.0 / (1.0 + exp(-K * cp))

    /**
     * 一条线 → 胜率。
     *
     * 有将杀分数时直接取 1.0 / 0.0（"mate 时取 ±1 附近"）；没有分数时按均势 0.5。
     * 注意线的分数本来就是轮走方视角，所以"我方被杀"就对应 0。
     */
    fun fromLine(line: SfLine): Double {
        line.mateIn?.let { return if (it > 0) 1.0 else 0.0 }
        line.scoreCp?.let { return fromCp(it) }
        return 0.5
    }
}
