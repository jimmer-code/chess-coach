package app.chessy.sf

/** PV 被搜索窗口截断时，Stockfish 给出的分数是下界还是上界。 */
enum class Bound { LOWER, UPPER }

/**
 * 一条主要变化（MultiPV 里的一条线）。
 *
 * 分数都是**轮走方视角**：正数对我方有利。
 */
data class SfLine(
    /** UCI 着法序列，例如 ["e2e4", "e7e5"]。 */
    val moves: List<String>,
    /** 厘兵分数；有将杀分数时为 null。 */
    val scoreCp: Int?,
    /** 将杀步数；正数=我方 N 步杀，负数=被杀。没有将杀分数时为 null。 */
    val mateIn: Int?,
    val depth: Int,
    /** 非 null 表示这个分数是上/下界（不精确）。 */
    val bound: Bound? = null,
)

data class SfResult(
    val bestMove: String,
    val lines: List<SfLine>,
    val nodes: Long,
    val timeMs: Long,
)

/** 单条 `info` 行解析出来的原始字段。 */
internal data class UciInfo(
    val multipv: Int = 1,
    val depth: Int = 0,
    val scoreCp: Int? = null,
    val mateIn: Int? = null,
    val bound: Bound? = null,
    val nodes: Long = 0,
    val timeMs: Long = 0,
    val pv: List<String> = emptyList(),
) {
    /** 完整的一条线：有深度、有分数、有 PV。只有这样的 info 才会被当作结果。 */
    val isComplete: Boolean
        get() = depth > 0 && pv.isNotEmpty() && (scoreCp != null || mateIn != null)

    fun toLine() = SfLine(moves = pv, scoreCp = scoreCp, mateIn = mateIn, depth = depth, bound = bound)
}

/**
 * 按 multipv 累积 `info` 行：每个 multipv 只保留**最后一条完整**的线，
 * 中途的 `currmove`、没有 PV 的行、`info string` 都不会覆盖已经拿到的结果。
 */
internal class InfoAccumulator {

    private val lineByMultiPv = LinkedHashMap<Int, SfLine>()

    /** 最近一次 info 里的节点数；`go nodes` 结束后就是实际搜到的节点数。 */
    var nodes: Long = 0
        private set

    fun clear() {
        lineByMultiPv.clear()
        nodes = 0
    }

    /** 喂一条已经解析好的 info；不完整的行只更新节点数。 */
    fun accept(info: UciInfo) {
        if (info.nodes > 0) nodes = info.nodes
        if (info.isComplete) lineByMultiPv[info.multipv] = info.toLine()
    }

    /** 按 multipv 顺序取出最多的 [multiPv] 条线。 */
    fun lines(multiPv: Int): List<SfLine> =
        lineByMultiPv.entries.sortedBy { it.key }.map { it.value }.take(multiPv)

    val size: Int get() = lineByMultiPv.size
}

/**
 * Stockfish UCI 输出的解析。只做纯文本处理，方便在 JVM 上单测。
 *
 * 未知的行、未知的字段一律忽略（Stockfish 会在 info 里加 `string`、`currmove`、
 * `hashfull` 等非标准字段，版本之间也可能变）。
 */
internal object UciParser {

    /**
     * 解析一行 `info`。不是 info 行、或者是 `info string ...` 这类没有数值的说明时返回 null。
     */
    fun parseInfo(raw: String): UciInfo? {
        val tokens = raw.trim().split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens[0] != "info") return null

        var multipv = 1
        var depth = 0
        var scoreCp: Int? = null
        var mateIn: Int? = null
        var bound: Bound? = null
        var nodes = 0L
        var timeMs = 0L
        var pv: List<String> = emptyList()
        var sawField = false

        var i = 1
        while (i < tokens.size) {
            when (val key = tokens[i]) {
                "string" -> return null // 说明文字，没有可用的数值
                "pv" -> {
                    pv = tokens.subList(i + 1, tokens.size)
                    sawField = true
                    break
                }
                "multipv" -> {
                    multipv = tokens.getOrNull(++i)?.toIntOrNull() ?: multipv
                    sawField = true
                }
                "depth" -> {
                    depth = tokens.getOrNull(++i)?.toIntOrNull() ?: depth
                    sawField = true
                }
                "seldepth", "currmovenumber", "hashfull", "tbhits", "nps", "currmove" -> i++
                "nodes" -> {
                    nodes = tokens.getOrNull(++i)?.toLongOrNull() ?: nodes
                    sawField = true
                }
                "time" -> {
                    timeMs = tokens.getOrNull(++i)?.toLongOrNull() ?: timeMs
                    sawField = true
                }
                "score" -> {
                    when (val kind = tokens.getOrNull(++i)) {
                        "cp" -> scoreCp = tokens.getOrNull(++i)?.toIntOrNull()
                        "mate" -> mateIn = tokens.getOrNull(++i)?.toIntOrNull()
                        else -> return null // 不认识的分数类型（比如老版本的 "score lowerbound"）
                    }
                    if (scoreCp == null && mateIn == null) return null
                    sawField = true
                    // 分数后面可能跟 lowerbound / upperbound
                    when (tokens.getOrNull(i + 1)) {
                        "lowerbound" -> {
                            bound = Bound.LOWER
                            i++
                        }
                        "upperbound" -> {
                            bound = Bound.UPPER
                            i++
                        }
                    }
                }
                else -> ignoreUnknownToken(key)
            }
            i++
        }

        return if (sawField) UciInfo(multipv, depth, scoreCp, mateIn, bound, nodes, timeMs, pv) else null
    }

    /** 解析 `bestmove` 行，返回着法；`(none)`（无合法着法）返回空串。 */
    fun parseBestMove(raw: String): String {
        val tokens = raw.trim().split(' ').filter { it.isNotEmpty() }
        val move = tokens.getOrNull(1) ?: return ""
        return if (move == "(none)") "" else move
    }

    private fun ignoreUnknownToken(@Suppress("UNUSED_PARAMETER") token: String) {
        // 未知字段：忽略
    }
}
