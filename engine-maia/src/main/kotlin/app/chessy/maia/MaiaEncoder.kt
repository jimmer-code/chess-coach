package app.chessy.maia

import kotlin.math.abs

/**
 * Maia-3 输入编码 / 输出解码，逐行移植自官方实现
 * （CSSLab/maia3 的 maia3/dataset.py、maia3/utils.py、maia3/uci.py）。纯函数，不依赖安卓。
 *
 * 结论摘要：
 * - 每个局面编码为 64×12 的 one-hot：64 个格子（a1=0 … h8=63）× 12 个棋子通道。
 *   通道 0..5 = 轮走方的 P N B R Q K，通道 6..11 = 对方的 P N B R Q K。
 *   黑方轮走时先把棋盘按官方 board.mirror() 处理（竖直翻转 + 双方颜色互换，
 *   格子 s 读原盘 s xor 56），因此永远以「轮走方 = 白方」的视角编码。
 * - 模型输入 history 张量形状 (64, 96) = 8 个历史局面 × 12 通道，从最旧到最新排列，
 *   最后一帧是当前局面；不足 8 帧时在最前面重复最旧的一帧补齐（与官方
 *   get_historical_tokens 的推理路径一致）。
 * - policy 输出 4352 维：前 4096 维 = 起点格×64 + 终点格（模型视角的 UCI），
 *   后 256 维 = 升变：起点文件×32 + 终点文件×4 + 棋子（q=0,r=1,b=2,n=3），
 *   模型视角下升变永远写作 7 排到 8 排。
 * - 黑方轮走时，模型输出的 UCI 要做 mirrorMove（竖直翻转 rank 字符、文件不变、
 *   升变字符不变）还原成真实 UCI；合法着法 mask 时同样先把真实 UCI 镜像进模型空间。
 * - value 输出 3 维，顺序为 [loss, draw, win]（轮走方视角）。
 */
object MaiaEncoder {

    const val HISTORY_LEN = 8
    const val TOKEN_DIM = 12
    const val BOARD_TOKENS = 64 * TOKEN_DIM            // 768
    const val HISTORY_TOKENS = BOARD_TOKENS * HISTORY_LEN // 6144
    const val MOVE_VOCAB = 4352
    const val MOVE_VOCAB_PLAIN = 4096

    private val PROMO_PIECES = charArrayOf('q', 'r', 'b', 'n')

    /** 单个局面 → 768 维（64×12）编码，行优先（square 主序、channel 次序）。 */
    fun tokenize(fen: String): FloatArray = tokenize(MaiaFen.parse(fen))

    internal fun tokenize(board: MaiaFen): FloatArray {
        val out = FloatArray(BOARD_TOKENS)
        for (square in 0 until 64) {
            // 黑方轮走：模型视角的格子 s 对应原盘 s xor 56（竖直翻转），且颜色互换。
            val src = if (board.whiteToMove) square else (square xor 56)
            val p = board.pieces[src]
            if (p == 0) continue
            // 轮走方的子进通道 0..5，对方进 6..11（黑方视角下 src 已竖直翻转）
            val channel = abs(p) - 1 + if ((p > 0) == board.whiteToMove) 0 else 6
            out[square * TOKEN_DIM + channel] = 1f
        }
        return out
    }

    /**
     * 历史局面 → 6144 维（64×96）编码。`history` 从旧到新，最后一个必须是当前局面。
     * 取最后 8 帧；不足时在最前面重复最旧一帧补齐（官方推理行为）。
     */
    fun encodeHistory(history: List<String>): FloatArray {
        require(history.isNotEmpty()) { "history 不能为空" }
        val recent = if (history.size > HISTORY_LEN) history.subList(history.size - HISTORY_LEN, history.size) else history
        val frames = recent.map { tokenize(it) }
        val out = FloatArray(HISTORY_TOKENS)
        for (frame in 0 until HISTORY_LEN) {
            val src = if (frame < HISTORY_LEN - frames.size) frames[0] else frames[frame - (HISTORY_LEN - frames.size)]
            for (square in 0 until 64) {
                System.arraycopy(src, square * TOKEN_DIM, out, square * (HISTORY_LEN * TOKEN_DIM) + frame * TOKEN_DIM, TOKEN_DIM)
            }
        }
        return out
    }

    /** 真实 UCI → 模型词表下标。`whiteToMove` 是当前局面（history 最后一帧）的轮走方。 */
    fun moveIndex(uci: String, whiteToMove: Boolean): Int {
        var m = uci.lowercase()
        if (!whiteToMove) m = mirrorMove(m)
        return modelIndex(m)
    }

    /** 模型词表下标 → 真实 UCI。 */
    fun indexToMove(index: Int, whiteToMove: Boolean): String {
        var m = modelMove(index)
        if (!whiteToMove) m = mirrorMove(m)
        return m
    }

    /** 模型空间 UCI → 词表下标（与官方 all_moves_dict 一致）。 */
    internal fun modelIndex(modelUci: String): Int {
        val from = squareIndex(modelUci.substring(0, 2))
        val to = squareIndex(modelUci.substring(2, 4))
        if (modelUci.length == 4) return from * 64 + to
        // 升变：from 是第 7 排、to 是第 8 排；文件取格子低 3 位
        val promoIndex = PROMO_PIECES.indexOf(modelUci[4])
        require(promoIndex >= 0) { "非法升变棋子: $modelUci" }
        return MOVE_VOCAB_PLAIN + (from and 7) * 32 + (to and 7) * 4 + promoIndex
    }

    /** 词表下标 → 模型空间 UCI。 */
    internal fun modelMove(index: Int): String {
        require(index in 0 until MOVE_VOCAB) { "词表下标越界: $index" }
        if (index < MOVE_VOCAB_PLAIN) return squareName(index / 64) + squareName(index % 64)
        val k = index - MOVE_VOCAB_PLAIN
        return "${'a' + k / 32}7${'a' + (k / 4) % 8}8${PROMO_PIECES[k % 4]}"
    }

    /** 与官方 mirror_move 一致：rank 字符 r → 9-r，文件和升变字符不变。 */
    fun mirrorMove(uci: String): String {
        val sb = StringBuilder(uci)
        sb.setCharAt(1, ('9'.code - sb[1].code + '0'.code).toChar())
        sb.setCharAt(3, ('9'.code - sb[3].code + '0'.code).toChar())
        return sb.toString()
    }

    private fun squareIndex(name: String): Int {
        val file = name[0] - 'a'
        val rank = name[1] - '1'
        require(file in 0..7 && rank in 0..7) { "非法格子: $name" }
        return rank * 8 + file
    }

    private fun squareName(index: Int): String = "${'a' + index % 8}${'1' + index / 8}"
}
