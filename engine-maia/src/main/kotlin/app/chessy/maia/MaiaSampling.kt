package app.chessy.maia

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/**
 * 走法抽样，语义与官方 sample_from_logits（maia3/uci.py）一致：
 * temperature=0 取最大；否则按 p^(1/T) 归一化后抽；top-p 截断为
 * 「按概率降序保留累计概率 ≤ topP 的着法（至少留 top-1）再归一」。
 */
object MaiaSampling {

    /** 按温度和 top-p 抽一步。temperature=0 取最大值。 */
    fun sample(result: MaiaResult, temperature: Float, topP: Float, rng: Random): String {
        val moves = result.moves
        require(moves.isNotEmpty()) { "没有可抽样的着法" }
        if (temperature <= 0f) return moves.maxBy { it.prob }.uci

        // p^(1/T) 归一化，等价于官方 softmax(logits / T)
        val weights = DoubleArray(moves.size) { moves[it].prob.toDouble().pow(1.0 / temperature) }
        var order = moves.indices.sortedByDescending { weights[it] }
        if (topP < 1f) {
            // 官方：keep = cumsum <= top_p，且 top-1 永远保留（含它之后仍 ≤ topP 才留）
            var cumulative = 0.0
            var kept = 0
            while (kept < order.size && (kept == 0 || cumulative + weights[order[kept]] <= topP)) {
                cumulative += weights[order[kept]]
                kept++
            }
            order = order.subList(0, kept)
        }
        val sum = order.sumOf { weights[it] }
        var dart = rng.nextDouble() * sum
        for (i in order) {
            dart -= weights[i]
            if (dart <= 0.0) return moves[i].uci
        }
        return moves[order.last()].uci
    }

    /** 走法分布的熵（nats），用来决定"思考时间"。 */
    fun entropy(result: MaiaResult): Float {
        var h = 0.0
        for (m in result.moves) if (m.prob > 0f) h -= m.prob * ln(m.prob.toDouble())
        return h.toFloat()
    }
}
