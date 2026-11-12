package app.chessy.core

/** perft：统计从 position 出发 depth 层内的叶子节点数。内部走打包 int 走法，避免逐节点分配。 */
fun perft(position: Position, depth: Int): Long {
    require(depth >= 0) { "depth 必须非负" }
    if (depth == 0) return 1L
    val buf = IntArray(256)
    val n = position.genPseudoLegal(buf)
    val us = position.sideToMove
    var nodes = 0L
    for (i in 0 until n) {
        val next = position.playUnchecked(buf[i])
        if (next.isAttackedIndex(next.kingSq(us), next.sideToMove)) continue
        nodes += if (depth == 1) 1L else perft(next, depth - 1)
    }
    return nodes
}
