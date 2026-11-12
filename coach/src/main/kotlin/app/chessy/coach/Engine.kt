package app.chessy.coach

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.Piece
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.core.Square

/*
 * 事实识别引擎（internal）。只依赖 :core-chess 的公开 API。
 * 攻击关系（含 X 光）、绝对牵制、SEE 都在本文件的棋盘快照上自行计算——
 * 公开 API 的 attackers() 不含 X 光，也无法表达"交换过程中某个子被移除"。
 */

private val VALUE = intArrayOf(1, 3, 3, 5, 9, 100)   // 兵 马 象 车 后 王(视为无穷大)
internal fun pieceValue(t: PieceType): Int = VALUE[t.ordinal]

internal fun sqName(sq: Int): String = "${'a' + (sq and 7)}${'1' + (sq shr 3)}"

private val KNIGHT_DF = intArrayOf(1, 2, 2, 1, -1, -2, -2, -1)
private val KNIGHT_DR = intArrayOf(2, 1, -1, -2, -2, -1, 1, 2)
private val ADJ_DF = intArrayOf(1, 1, 1, 0, 0, -1, -1, -1)
private val ADJ_DR = intArrayOf(1, 0, -1, 1, -1, 1, 0, -1)
private val DIAG_DF = intArrayOf(1, 1, -1, -1)
private val DIAG_DR = intArrayOf(1, -1, 1, -1)
private val ORTHO_DF = intArrayOf(1, -1, 0, 0)
private val ORTHO_DR = intArrayOf(0, 0, 1, -1)

internal val CENTER_SQUARES = intArrayOf(27, 28, 35, 36)   // d4 e4 d5 e5

private fun hasBit(set: Long, sq: Int): Boolean = (set ushr sq) and 1L != 0L

/** 棋盘快照：64 格棋子 + 双方王的位置。 */
internal class Board private constructor(
    val cell: Array<Piece?>,
    val kingSq: IntArray,
) {
    companion object {
        fun of(pos: Position): Board {
            val cell = arrayOfNulls<Piece>(64)
            val kingSq = intArrayOf(-1, -1)
            for (c in Color.entries) {
                for ((sq, p) in pos.pieces(c)) {
                    cell[sq.index] = p
                    if (p.type == PieceType.KING) kingSq[c.ordinal] = sq.index
                }
            }
            return Board(cell, kingSq)
        }
    }
}

/** 从 target 沿 (df,dr) 向外找第一个未被移除的棋子，返回格号或 -1。被移除的格视为空（X 光）。 */
private fun firstOnRay(cell: Array<Piece?>, removed: Long, target: Int, df: Int, dr: Int): Int {
    var f = (target and 7) + df
    var r = (target shr 3) + dr
    while (f in 0..7 && r in 0..7) {
        val s = r * 8 + f
        if (!hasBit(removed, s) && cell[s] != null) return s
        f += df; r += dr
    }
    return -1
}

private fun addIf(cell: Array<Piece?>, removed: Long, s: Int, side: Color, type: PieceType, out: MutableList<Int>) {
    if (!hasBit(removed, s) && cell[s]?.let { it.color == side && it.type == type } == true) out.add(s)
}

/**
 * side 方攻击 target 的所有子的格子（含 X 光：removed 中的子视为不存在）。
 * 含被牵制的子和王，只看攻击关系不查合法性。
 */
internal fun attackersTo(b: Board, removed: Long, target: Int, side: Color): List<Int> {
    val cell = b.cell
    val out = ArrayList<Int>(8)
    val tf = target and 7
    val tr = target shr 3
    // 兵
    val pr = tr + if (side == Color.WHITE) -1 else 1
    if (pr in 0..7) {
        if (tf > 0) addIf(cell, removed, pr * 8 + tf - 1, side, PieceType.PAWN, out)
        if (tf < 7) addIf(cell, removed, pr * 8 + tf + 1, side, PieceType.PAWN, out)
    }
    // 马
    for (i in 0..7) {
        val f = tf + KNIGHT_DF[i]; val r = tr + KNIGHT_DR[i]
        if (f in 0..7 && r in 0..7) addIf(cell, removed, r * 8 + f, side, PieceType.KNIGHT, out)
    }
    // 王
    for (i in 0..7) {
        val f = tf + ADJ_DF[i]; val r = tr + ADJ_DR[i]
        if (f in 0..7 && r in 0..7) addIf(cell, removed, r * 8 + f, side, PieceType.KING, out)
    }
    // 斜线：象/后；横竖：车/后（firstOnRay 已处理 X 光）
    for (i in 0..3) {
        val s = firstOnRay(cell, removed, target, DIAG_DF[i], DIAG_DR[i])
        if (s >= 0) {
            val p = cell[s]!!
            if (p.color == side && (p.type == PieceType.BISHOP || p.type == PieceType.QUEEN)) out.add(s)
        }
        val s2 = firstOnRay(cell, removed, target, ORTHO_DF[i], ORTHO_DR[i])
        if (s2 >= 0) {
            val p = cell[s2]!!
            if (p.color == side && (p.type == PieceType.ROOK || p.type == PieceType.QUEEN)) out.add(s2)
        }
    }
    return out
}

/** sq 上的子是否被绝对牵制（钉在自己的王前面）。removed 中的子视为不存在。 */
internal fun isPinned(b: Board, removed: Long, sq: Int, side: Color): Boolean {
    val k = b.kingSq[side.ordinal]
    if (k < 0 || k == sq) return false
    val kf = k and 7; val kr = k shr 3
    val sf = sq and 7; val sr = sq shr 3
    val dff = sf - kf; val drr = sr - kr
    val df: Int; val dr: Int; val diag: Boolean
    when {
        dff == 0 && drr != 0 -> { df = 0; dr = Integer.signum(drr); diag = false }
        drr == 0 && dff != 0 -> { df = Integer.signum(dff); dr = 0; diag = false }
        dff == drr || dff == -drr -> { df = Integer.signum(dff); dr = Integer.signum(drr); diag = true }
        else -> return false
    }
    // 王到 sq 之间不能有别的子
    var f = kf + df; var r = kr + dr
    while (r * 8 + f != sq) {
        if (!hasBit(removed, r * 8 + f) && b.cell[r * 8 + f] != null) return false
        f += df; r += dr
        if (f !in 0..7 || r !in 0..7) return false
    }
    // sq 后方第一个子是对方的相应滑子才算牵制
    val behind = firstOnRay(b.cell, removed, sq, df, dr)
    if (behind < 0) return false
    val p = b.cell[behind]!!
    if (p.color == side) return false
    return if (diag) p.type == PieceType.BISHOP || p.type == PieceType.QUEEN
    else p.type == PieceType.ROOK || p.type == PieceType.QUEEN
}

/** 能真正参与吃子的攻击者：排除被绝对牵制的子（王不算牵制）。 */
internal fun effectiveAttackers(b: Board, removed: Long, target: Int, side: Color): List<Int> =
    attackersTo(b, removed, target, side).filter { s ->
        b.cell[s]!!.type == PieceType.KING || !isPinned(b, removed, s, side)
    }

/**
 * 静态交换评估：side 先动手吃 target 上的子，双方轮流用最便宜的子吃回，
 * 任何一方可随时停手；被绝对牵制的子不能参与；王只在吃完后那格不再被攻击时才参与。
 * 返回 side 的净得子力（可以为 0——不划算就没人动手）。
 */
internal fun see(b: Board, target: Int, side: Color): Int {
    val victim = b.cell[target] ?: return 0
    if (victim.color == side) return 0
    return seeRec(b, target, pieceValue(victim.type), side, 0L)
}

private fun seeRec(b: Board, target: Int, victimValue: Int, side: Color, removed: Long): Int {
    val att = cheapestAttacker(b, removed, target, side)
    if (att < 0) return 0
    val gain = victimValue - seeRec(
        b, target, pieceValue(b.cell[att]!!.type), side.opposite, removed or (1L shl att)
    )
    return if (gain > 0) gain else 0
}

private fun cheapestAttacker(b: Board, removed: Long, target: Int, side: Color): Int {
    var best = -1
    var bestV = Int.MAX_VALUE
    for (s in attackersTo(b, removed, target, side)) {
        val p = b.cell[s]!!
        if (p.type == PieceType.KING) {
            // 王吃完（王离开原格也算移除）后 target 不能再被对方攻击
            val rem2 = removed or (1L shl s)
            if (attackersTo(b, rem2, target, side.opposite).isNotEmpty()) continue
        } else if (isPinned(b, removed, s, side)) continue
        val v = pieceValue(p.type)
        if (v < bestV || (v == bestV && sqName(s) < sqName(best))) {
            best = s; bestV = v
        }
    }
    return best
}

/** 某个子的攻击格集合（滑子到第一个阻挡格为止，含阻挡格）。 */
private fun attackSquares(b: Board, sq: Int): List<Int> {
    val p = b.cell[sq] ?: return emptyList()
    val out = ArrayList<Int>(8)
    val f = sq and 7; val r = sq shr 3
    when (p.type) {
        PieceType.PAWN -> {
            val tr = r + if (p.color == Color.WHITE) 1 else -1
            if (tr in 0..7) {
                if (f > 0) out.add(tr * 8 + f - 1)
                if (f < 7) out.add(tr * 8 + f + 1)
            }
        }
        PieceType.KNIGHT -> for (i in 0..7) {
            val nf = f + KNIGHT_DF[i]; val nr = r + KNIGHT_DR[i]
            if (nf in 0..7 && nr in 0..7) out.add(nr * 8 + nf)
        }
        PieceType.KING -> for (i in 0..7) {
            val nf = f + ADJ_DF[i]; val nr = r + ADJ_DR[i]
            if (nf in 0..7 && nr in 0..7) out.add(nr * 8 + nf)
        }
        else -> {
            val n = if (p.type == PieceType.QUEEN) 8 else 4
            val dfs = if (p.type == PieceType.ROOK) ORTHO_DF else if (p.type == PieceType.BISHOP) DIAG_DF else ADJ_DF
            val drs = if (p.type == PieceType.ROOK) ORTHO_DR else if (p.type == PieceType.BISHOP) DIAG_DR else ADJ_DR
            for (d in 0 until n) {
                var nf = f + dfs[d]; var nr = r + drs[d]
                while (nf in 0..7 && nr in 0..7) {
                    val s = nr * 8 + nf
                    out.add(s)
                    if (b.cell[s] != null) break
                    nf += dfs[d]; nr += drs[d]
                }
            }
        }
    }
    return out
}

/** 轮走方"空着"（让对方走一步）：清空吃过路兵格并换边。轮走方被将军时不能空着，返回 null。 */
internal fun passPosition(pos: Position): Position? {
    if (pos.isCheck()) return null
    val f = pos.fen().split(' ').toMutableList()
    f[1] = if (f[1] == "w") "b" else "w"
    f[3] = "-"
    return Position.fromFen(f.joinToString(" "))
}

/** 轮走方有没有一步将杀；有多个时取 (from,to) 最小的一个，保证可复现。 */
internal fun mateIn1(pos: Position): Move? {
    var best: Move? = null
    for (m in pos.legalMoves()) {
        // 防御非法输入（非走方被将时引擎会生成"吃王"着法）
        if (pos.pieceAt(m.to)?.type == PieceType.KING) continue
        if (pos.play(m).isCheckmate() &&
            (best == null || m.from.index < best.from.index ||
                    (m.from.index == best.from.index && m.to.index < best.to.index))
        ) best = m
    }
    return best
}

private fun pawnShield(b: Board, side: Color, k: Int): Int {
    val fr = (k shr 3) + if (side == Color.WHITE) 1 else -1
    if (fr !in 0..7) return 0
    var n = 0
    val kf = k and 7
    for (df in -1..1) {
        val f = kf + df
        if (f !in 0..7) continue
        val p = b.cell[fr * 8 + f]
        if (p != null && p.color == side && p.type == PieceType.PAWN) n++
    }
    return n
}

/** 计算一个局面的全部静态事实（未排序），调用方负责最后的统一排序。 */
internal fun computeFacts(pos: Position): List<Fact> {
    val b = Board.of(pos)
    val facts = ArrayList<Fact>(24)
    val stm = pos.sideToMove

    // CHECK：被将的是轮走方的王，将军的是对方（被牵制的子给不出将军）
    if (pos.isCheck()) {
        val ksq = b.kingSq[stm.ordinal]
        val checkers = attackersTo(b, 0L, ksq, stm.opposite)
            .filter { c -> b.cell[c]!!.type == PieceType.KING || !isPinned(b, 0L, c, stm.opposite) }
            .map(::sqName).sorted()
        facts += Fact(FactKind.CHECK, stm.opposite, listOf(sqName(ksq)) + checkers)
    }

    // MATE_THREAT：轮走方直接看有没有一步杀；不轮走方用"空着"（轮走方被将时跳过）
    for (s in Color.entries) {
        val pS = if (s == stm) pos else passPosition(pos) ?: continue
        val mate = mateIn1(pS)
        if (mate != null) facts += Fact(FactKind.MATE_THREAT, s, listOf(sqName(mate.from.index), sqName(mate.to.index)))
    }

    // HANGING：对方的非王子被 side 先吃有净得
    for (s in Color.entries) {
        val e = s.opposite
        for (t in 0..63) {
            val p = b.cell[t] ?: continue
            if (p.color != e || p.type == PieceType.KING) continue
            val gain = see(b, t, s)
            if (gain <= 0) continue
            val atts = attackersTo(b, 0L, t, s).filter { a ->
                val pa = b.cell[a]!!
                if (pa.type == PieceType.KING) {
                    // 王列进攻击者名单的条件同 SEE：吃完后 target 不再被对方攻击
                    attackersTo(b, (1L shl a) or (1L shl t), t, e).isEmpty()
                } else !isPinned(b, 0L, a, s)
            }.sortedWith(compareBy({ pieceValue(b.cell[it]!!.type) }, ::sqName))
            facts += Fact(FactKind.HANGING, s, listOf(sqName(t)) + atts.map(::sqName), gain)
        }
    }

    // FORK：一个子同时攻击对方 ≥2 个有效目标（王 / 更贵的子 / 没保护的子）
    for (s in Color.entries) {
        val e = s.opposite
        for (a in 0..63) {
            val pa = b.cell[a] ?: continue
            if (pa.color != s || isPinned(b, 0L, a, s)) continue
            val vA = pieceValue(pa.type)
            val targets = attackSquares(b, a).filter { t ->
                val pt = b.cell[t]
                pt != null && pt.color == e &&
                        (pt.type == PieceType.KING || pieceValue(pt.type) > vA ||
                                effectiveAttackers(b, 0L, t, e).isEmpty())
            }.sortedBy(::sqName)
            if (targets.size < 2) continue
            // 攻击者本身会被白吃（更便宜的子在打它，或它没保护而被攻击）时，只有带将才算
            val eAtt = effectiveAttackers(b, 0L, a, e)
            val freeMeal = eAtt.any { pieceValue(b.cell[it]!!.type) < vA } ||
                    (eAtt.isNotEmpty() && effectiveAttackers(b, 0L, a, s).isEmpty())
            if (freeMeal && targets.none { b.cell[it]!!.type == PieceType.KING }) continue
            facts += Fact(FactKind.FORK, s, listOf(sqName(a)) + targets.map(::sqName))
        }
    }

    // PIN / SKEWER：滑子射线上 第一子 = A、第二子 = B，都必须是对方的
    for (s in Color.entries) {
        val e = s.opposite
        for (pSq in 0..63) {
            val pp = b.cell[pSq] ?: continue
            if (pp.color != s) continue
            val vP = pieceValue(pp.type)
            when (pp.type) {
                PieceType.BISHOP -> for (d in 0..3) pinSkewerRay(b, s, e, pSq, vP, DIAG_DF[d], DIAG_DR[d], facts)
                PieceType.ROOK -> for (d in 0..3) pinSkewerRay(b, s, e, pSq, vP, ORTHO_DF[d], ORTHO_DR[d], facts)
                PieceType.QUEEN -> for (d in 0..7) pinSkewerRay(b, s, e, pSq, vP, ADJ_DF[d], ADJ_DR[d], facts)
                else -> {}
            }
        }
    }

    // TRAPPED：对方马/象/车/后被攻击、原地会亏，且所有走法（含吃子）落点仍然亏
    for (s in Color.entries) {
        val e = s.opposite
        val posE = if (e == stm) pos else passPosition(pos) ?: continue
        for (t in 0..63) {
            val p = b.cell[t] ?: continue
            if (p.color != e || p.type == PieceType.KING || p.type == PieceType.PAWN) continue
            if (see(b, t, s) <= 0) continue
            val doomed = posE.legalMovesFrom(Square(t)).all { m ->
                val pos2 = posE.play(m)
                val capV = b.cell[m.to.index]?.let { if (it.color == s) pieceValue(it.type) else 0 } ?: 0
                see(Board.of(pos2), m.to.index, s) > capV
            }
            if (doomed) facts += Fact(FactKind.TRAPPED, s, listOf(sqName(t)))
        }
    }

    // MATERIAL
    var wm = 0; var bm = 0
    for (t in 0..63) {
        val p = b.cell[t] ?: continue
        if (p.type == PieceType.KING) continue
        if (p.color == Color.WHITE) wm += pieceValue(p.type) else bm += pieceValue(p.type)
    }
    facts += Fact(FactKind.MATERIAL, if (wm >= bm) Color.WHITE else Color.BLACK, emptyList(), kotlin.math.abs(wm - bm))

    // DEVELOPMENT：只在开局阶段（fullmove ≤ 15）统计
    if (pos.fullmoveNumber <= 15) {
        for (s in Color.entries) {
            val homes = if (s == Color.WHITE) intArrayOf(1, 2, 5, 6) else intArrayOf(57, 58, 61, 62)
            val occ = homes.filter { t ->
                b.cell[t]?.let { it.color == s && (it.type == PieceType.KNIGHT || it.type == PieceType.BISHOP) } == true
            }
            if (occ.isNotEmpty()) facts += Fact(FactKind.DEVELOPMENT, s, occ.map(::sqName), occ.size)
        }
    }

    // KING_SAFETY：每方最多一条
    val cr = pos.fen().split(' ')[2]
    for (s in Color.entries) {
        val k = b.kingSq[s.ordinal]
        val onCastledSq = (s == Color.WHITE && (k == 6 || k == 2)) || (s == Color.BLACK && (k == 62 || k == 58))
        if (onCastledSq && pawnShield(b, s, k) >= 2) {
            facts += Fact(FactKind.KING_SAFETY, s, listOf(sqName(k)), detail = "castled")
            continue
        }
        val hasRights = if (s == Color.WHITE) cr.any { it == 'K' || it == 'Q' } else cr.any { it == 'k' || it == 'q' }
        if (hasRights) {
            facts += Fact(FactKind.KING_SAFETY, s, listOf(sqName(k)), detail = "can_castle")
            continue
        }
        val kf = k and 7
        if (kf == 3 || kf == 4) {
            val openFile = (3..4).any { f ->
                (0..7).none { r -> b.cell[r * 8 + f]?.let { it.color == s && it.type == PieceType.PAWN } == true }
            }
            if (openFile) facts += Fact(FactKind.KING_SAFETY, s, listOf(sqName(k)), detail = "center_open")
        }
    }

    // CENTER
    for (s in Color.entries) {
        var n = 0
        for (t in CENTER_SQUARES) if (attackersTo(b, 0L, t, s).isNotEmpty()) n++
        facts += Fact(FactKind.CENTER, s, emptyList(), n)
    }

    // PAWN_STRUCTURE：叠兵 / 孤兵 / 通路兵
    for (s in Color.entries) {
        val e = s.opposite
        val own = Array(8) { mutableListOf<Int>() }
        val opp = Array(8) { mutableListOf<Int>() }
        for (t in 0..63) {
            val p = b.cell[t] ?: continue
            if (p.type != PieceType.PAWN) continue
            (if (p.color == s) own else opp)[t and 7].add(t)
        }
        for (f in 0..7) {
            if (own[f].size >= 2) {
                facts += Fact(FactKind.PAWN_STRUCTURE, s, own[f].map(::sqName).sorted(),
                    detail = "doubled:${'a' + f}")
            }
            if (own[f].isNotEmpty() &&
                (f == 0 || own[f - 1].isEmpty()) && (f == 7 || own[f + 1].isEmpty())
            ) {
                facts += Fact(FactKind.PAWN_STRUCTURE, s, own[f].map(::sqName).sorted(),
                    detail = "isolated:${'a' + f}")
            }
        }
        for (f in 0..7) for (t in own[f]) {
            val r = t shr 3
            val passed = (-1..1).all { df ->
                val nf = f + df
                nf !in 0..7 || opp[nf].none { ep -> if (s == Color.WHITE) (ep shr 3) > r else (ep shr 3) < r }
            }
            if (passed) facts += Fact(FactKind.PAWN_STRUCTURE, s, listOf(sqName(t)), detail = "passed:${sqName(t)}")
        }
    }

    facts.sortWith(compareBy({ it.kind.ordinal }, { it.side.ordinal }, { it.squares.joinToString(" ") }))
    return facts
}

private fun pinSkewerRay(
    b: Board, s: Color, e: Color, pSq: Int, vP: Int, df: Int, dr: Int, out: MutableList<Fact>,
) {
    val aSq = firstOnRay(b.cell, 0L, pSq, df, dr)
    if (aSq < 0) return
    val pa = b.cell[aSq]!!
    if (pa.color != e) return
    val bSq = firstOnRay(b.cell, 0L, aSq, df, dr)
    if (bSq < 0) return
    val pb = b.cell[bSq]!!
    if (pb.color != e) return
    // 吃 B 划算：B 比牵制者贵，或 A 让开后 B 没有保护
    val profitable = pieceValue(pb.type) > vP || effectiveAttackers(b, 1L shl aSq, bSq, e).isEmpty()
    val names = listOf(sqName(pSq), sqName(aSq), sqName(bSq))
    if (pa.type == PieceType.KING) {
        if (pb.type != PieceType.KING && profitable) out += Fact(FactKind.SKEWER, s, names)
        return
    }
    if (pb.type == PieceType.KING) {
        out += Fact(FactKind.PIN, s, names, detail = "absolute")
        return
    }
    val vA = pieceValue(pa.type)
    val vB = pieceValue(pb.type)
    if (vA < vB && profitable) out += Fact(FactKind.PIN, s, names, detail = "relative")
    else if (vA > vB && profitable) out += Fact(FactKind.SKEWER, s, names)
}

private val THREAT_KINDS = setOf(
    FactKind.CHECK, FactKind.MATE_THREAT, FactKind.HANGING, FactKind.FORK,
    FactKind.PIN, FactKind.SKEWER, FactKind.TRAPPED,
)

internal fun threatFacts(facts: List<Fact>, side: Color): List<Fact> =
    facts.filter { it.side == side && it.kind in THREAT_KINDS }

internal fun newThreatsOf(fBefore: List<Fact>, fAfter: List<Fact>, mover: Color): List<Fact> {
    val before = threatFacts(fBefore, mover).mapTo(HashSet()) { Triple(it.kind, it.side, it.squares) }
    return threatFacts(fAfter, mover).filter { Triple(it.kind, it.side, it.squares) !in before }
}

/** analyze 的内部返回：带前后局面和两边的事实清单，供 Hints/Explain 复用免得重复算。 */
internal class FullAnalysis(
    val moveFacts: MoveFacts,
    val before: Position,
    val move: Move,
    val after: Position,
    val factsBefore: List<Fact>,
    val factsAfter: List<Fact>,
)

/** 易位时王的目标格 → (车的起点, 车的落点)。 */
private val CASTLE_ROOK = mapOf(
    "g1" to ("h1" to "f1"), "c1" to ("a1" to "d1"),
    "g8" to ("h8" to "f8"), "c8" to ("a8" to "d8"),
)

internal fun analyzeFull(before: Position, uci: String): FullAnalysis {
    val move = Move.parseUci(uci)
    val after = before.play(move)   // 不合法抛 IllegalArgumentException
    return analyzeFull(before, move, after)
}

internal fun analyzeFull(before: Position, move: Move, after: Position): FullAnalysis {
    val mover = before.sideToMove
    val piece = before.pieceAt(move.from)
        ?: throw IllegalArgumentException("from 格没有棋子: ${move.from}")
    val isEp = before.isEnPassant(move)
    val captured = if (isEp) PieceType.PAWN else before.pieceAt(move.to)?.type
    val fBefore = computeFacts(before)
    val fAfter = computeFacts(after)
    val hangBefore = fBefore.filter { it.kind == FactKind.HANGING && it.side == mover.opposite }
        .map { it.squares[0] }.toSet()
    val hangAfter = fAfter.filter { it.kind == FactKind.HANGING && it.side == mover.opposite }
    val hangAfterTargets = hangAfter.mapTo(HashSet()) { it.squares[0] }
    val leavesHanging = hangAfter.filter { it.squares[0] !in hangBefore }

    // 走前挂着的目标格 → 走后该子的格子（被走的子、易位的车换格，其余不动）
    val squareMap = HashMap<String, String>(2)
    squareMap[move.from.name] = move.to.name
    if (before.isCastle(move)) {
        CASTLE_ROOK[move.to.name]?.let { (rookFrom, rookTo) -> squareMap[rookFrom] = rookTo }
    }
    val rescues = hangBefore.mapNotNull { t ->
        val post = squareMap[t] ?: t
        if (post in hangAfterTargets) null else post
    }.sorted()

    val develops = when {
        piece.type == PieceType.KNIGHT -> move.from.index in if (mover == Color.WHITE) intArrayOf(1, 6) else intArrayOf(57, 62)
        piece.type == PieceType.BISHOP -> move.from.index in if (mover == Color.WHITE) intArrayOf(2, 5) else intArrayOf(58, 61)
        else -> false
    }
    val mf = MoveFacts(
        uci = move.uci(),
        san = before.san(move),
        mover = mover,
        piece = piece.type,
        captured = captured,
        isCheck = after.isCheck(),
        isMate = after.isCheckmate(),
        isCastle = before.isCastle(move),
        isPromotion = move.promotion != null,
        isEnPassant = isEp,
        develops = develops,
        newThreats = newThreatsOf(fBefore, fAfter, mover),
        leavesHanging = leavesHanging,
        rescues = rescues,
    )
    return FullAnalysis(mf, before, move, after, fBefore, fAfter)
}

/** Facts.of / Facts.newThreats 的实现。 */
internal object FactsEngine {
    fun of(fen: String): List<Fact> = computeFacts(Position.fromFen(fen))

    fun newThreats(fenBefore: String, uci: String): List<Fact> {
        val before = Position.fromFen(fenBefore)
        val after = before.play(Move.parseUci(uci))
        return newThreatsOf(computeFacts(before), computeFacts(after), before.sideToMove)
    }
}
