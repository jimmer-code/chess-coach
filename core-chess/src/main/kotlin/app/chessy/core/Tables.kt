package app.chessy.core

/** 预计算攻击表。格子编号 a1=0 … h8=63。 */
internal object Tables {
    /** knight[sq]：马在 sq 的攻击格集合。 */
    val knight = LongArray(64)

    /** king[sq]：王在 sq 的攻击格集合。 */
    val king = LongArray(64)

    /** pawn[color][sq]：该色兵在 sq 的攻击格集合（仅斜向吃子格）。 */
    val pawn = arrayOf(LongArray(64), LongArray(64))

    /** rays[sq][dir]：从 sq 沿 dir 方向到棋盘边依次排列的格子（不含自身）。
     *  dir 0-3 为横竖方向，4-7 为斜线方向。 */
    val rays = Array(64) { Array(8) { IntArray(0) } }

    private val DX = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
    private val DY = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)

    private val KNIGHT_JUMPS = arrayOf(
        1 to 2, 2 to 1, 2 to -1, 1 to -2, -1 to -2, -2 to -1, -2 to 1, -1 to 2
    )

    init {
        for (sq in 0..63) {
            val f = sq and 7
            val r = sq shr 3
            var kb = 0L
            var nb = 0L
            for (d in 0..7) {
                val nf = f + DX[d]
                val nr = r + DY[d]
                if (nf in 0..7 && nr in 0..7) kb = kb or (1L shl (nr * 8 + nf))
                val ray = ArrayList<Int>(7)
                var cf = f + DX[d]
                var cr = r + DY[d]
                while (cf in 0..7 && cr in 0..7) {
                    ray.add(cr * 8 + cf)
                    cf += DX[d]
                    cr += DY[d]
                }
                rays[sq][d] = ray.toIntArray()
            }
            king[sq] = kb
            for ((df, dr) in KNIGHT_JUMPS) {
                val nf = f + df
                val nr = r + dr
                if (nf in 0..7 && nr in 0..7) nb = nb or (1L shl (nr * 8 + nf))
            }
            knight[sq] = nb
            for (c in 0..1) {
                val dr = if (c == 0) 1 else -1
                var pb = 0L
                for (df in intArrayOf(-1, 1)) {
                    val nf = f + df
                    val nr = r + dr
                    if (nf in 0..7 && nr in 0..7) pb = pb or (1L shl (nr * 8 + nf))
                }
                pawn[c][sq] = pb
            }
        }
    }
}

internal val ORTHOGONAL = intArrayOf(0, 1, 2, 3)
internal val DIAGONAL = intArrayOf(4, 5, 6, 7)
internal val ALL_DIRS = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7)

/** 计算 from 格上的滑动子（按 dirs 方向集）在占用为 occ 时的攻击格集合。
 *  攻击格包含第一个阻挡格本身（即可吃该子）。 */
internal fun rayAttacks(from: Int, occ: Long, dirs: IntArray): Long {
    var att = 0L
    for (d in dirs) {
        for (s in Tables.rays[from][d]) {
            val bit = 1L shl s
            att = att or bit
            if (occ and bit != 0L) break
        }
    }
    return att
}
