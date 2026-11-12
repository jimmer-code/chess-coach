package app.chessy.core

// 走法整数编码：bit0-5 from，bit6-11 to，bit12-14 升变类型 ordinal+1（0=无），
// bit15 王车易位，bit16 吃过路兵，bit17 兵双步进。
private const val FLAG_CASTLE = 1
private const val FLAG_EP = 2
private const val FLAG_DOUBLE_PUSH = 4

private fun packMove(from: Int, to: Int, promo: Int = 0, flags: Int = 0): Int =
    from or (to shl 6) or (promo shl 12) or (flags shl 15)

private fun mvFrom(m: Int) = m and 63
private fun mvTo(m: Int) = (m shr 6) and 63
private fun mvPromo(m: Int) = (m shr 12) and 7
private fun mvFlags(m: Int) = (m shr 15) and 7

/** 某格上的子离开/被吃时需要清除的易位权位。bit0=K bit1=Q bit2=k bit3=q。 */
private val CASTLING_MASK = IntArray(64) { 0xF }.also { mask ->
    mask[4] = 0xC    // e1：白王动过
    mask[7] = 0xE    // h1
    mask[0] = 0xD    // a1
    mask[60] = 0x3   // e8：黑王动过
    mask[63] = 0xB   // h8
    mask[56] = 0x7   // a8
}

private val PROMO_ORDER = arrayOf(PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT)

/** 不可变局面。所有字段都是值，内部 bitboard 数组构造后不再修改、不外泄，线程安全。 */
class Position private constructor(
    private val bb: LongArray,          // 长度 12：color.ordinal*6 + type.ordinal
    private val occW: Long,
    private val occB: Long,
    val sideToMove: Color,
    private val castlingRights: Int,    // bit0 K、bit1 Q、bit2 k、bit3 q
    internal val epSquare: Int,         // FEN 吃过路兵格，-1 表示无
    val halfmoveClock: Int,
    val fullmoveNumber: Int
) {
    companion object {
        val START: Position = fromFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")

        fun fromFen(fen: String): Position {
            val fields = fen.trim().split(Regex("\\s+"))
            require(fields.size in 4..6) { "FEN 应有 4~6 个字段，实际 ${fields.size} 个: $fen" }

            val nb = LongArray(12)
            val rows = fields[0].split('/')
            require(rows.size == 8) { "棋子字段应有 8 行，实际 ${rows.size} 行" }
            var wk = 0
            var bk = 0
            for ((ri, row) in rows.withIndex()) {
                val rank = 7 - ri
                var f = 0
                var prevDigit = false
                for (c in row) {
                    if (c in '1'..'8') {
                        require(!prevDigit) { "棋子字段第 ${ri + 1} 行存在连续数字" }
                        f += c - '0'
                        prevDigit = true
                    } else {
                        prevDigit = false
                        val p = Piece.fromFenChar(c)
                            ?: throw IllegalArgumentException("无效棋子字符: '$c'")
                        require(f < 8) { "棋子字段第 ${ri + 1} 行越界" }
                        if (p.type == PieceType.PAWN) {
                            require(rank in 1..6) { "兵不能位于第 1/8 横排: $fen" }
                        }
                        if (p == Piece(PieceType.KING, Color.WHITE)) wk++
                        if (p == Piece(PieceType.KING, Color.BLACK)) bk++
                        nb[p.color.ordinal * 6 + p.type.ordinal] =
                            nb[p.color.ordinal * 6 + p.type.ordinal] or (1L shl (rank * 8 + f))
                        f++
                    }
                }
                require(f == 8) { "棋子字段第 ${ri + 1} 行应有 8 格，实际 $f 格" }
            }
            require(wk == 1 && bk == 1) { "双方必须各有一个王（白 $wk 个、黑 $bk 个）" }

            val side = when (fields[1]) {
                "w" -> Color.WHITE
                "b" -> Color.BLACK
                else -> throw IllegalArgumentException("轮走方应为 w 或 b: ${fields[1]}")
            }

            var cr = 0
            val cf = fields[2]
            if (cf != "-") {
                require(cf.matches(Regex("[KQkq]+")) && cf.toSet().size == cf.length) {
                    "无效易位权字段: $cf"
                }
                for (c in cf) when (c) {
                    'K' -> cr = cr or 1
                    'Q' -> cr = cr or 2
                    'k' -> cr = cr or 4
                    'q' -> cr = cr or 8
                }
                fun requireAt(bit: Int, kingIdx: Int, rookSq: Int) {
                    if (cr and bit != 0) {
                        val base = if (bit <= 2) 0 else 6
                        require(nb[base + PieceType.KING.ordinal] and (1L shl kingIdx) != 0L &&
                                nb[base + PieceType.ROOK.ordinal] and (1L shl rookSq) != 0L) {
                            "声明了易位权但王或车不在原位: $cf"
                        }
                    }
                }
                requireAt(1, 4, 7)
                requireAt(2, 4, 0)
                requireAt(4, 60, 63)
                requireAt(8, 60, 56)
            }

            val w = nb[0] or nb[1] or nb[2] or nb[3] or nb[4] or nb[5]
            val b = nb[6] or nb[7] or nb[8] or nb[9] or nb[10] or nb[11]
            val all = w or b

            // 两王不能相邻（相邻是非法局面）
            val wkSq = nb[5].countTrailingZeroBits()
            val bkSq = nb[11].countTrailingZeroBits()
            require(Tables.king[wkSq] and (1L shl bkSq) == 0L) { "两王相邻，非法局面" }

            val ep = when (val e = fields[3]) {
                "-" -> -1
                else -> {
                    require(e.length == 2 && e[0] in 'a'..'h' && e[1] in '1'..'8') {
                        "无效吃过路兵格: $e"
                    }
                    val s = Square.parse(e).index
                    val expectRank = if (side == Color.WHITE) 5 else 2
                    require(s shr 3 == expectRank) { "吃过路兵格与轮走方不符: $e" }
                    require(all and (1L shl s) == 0L) { "吃过路兵格非空: $e" }
                    val pawnSq = if (side == Color.WHITE) s - 8 else s + 8
                    val fromSq = if (side == Color.WHITE) s + 8 else s - 8
                    val pawnBb = if (side == Color.WHITE) nb[6] else nb[0]
                    require(pawnBb and (1L shl pawnSq) != 0L) {
                        "吃过路兵格 $e 旁没有被吃的兵"
                    }
                    require(all and (1L shl fromSq) == 0L) {
                        "吃过路兵格 $e 对应的兵出发点非空"
                    }
                    s
                }
            }

            val half = if (fields.size >= 5)
                fields[4].toIntOrNull()?.takeIf { it >= 0 }
                    ?: throw IllegalArgumentException("半回合数无效: ${fields[4]}")
            else 0
            val full = if (fields.size >= 6)
                fields[5].toIntOrNull()?.takeIf { it >= 1 }
                    ?: throw IllegalArgumentException("回合数无效: ${fields[5]}")
            else 1

            return Position(nb, w, b, side, cr, ep, half, full)
        }
    }

    private val occAll: Long get() = occW or occB
    private fun occOf(c: Color): Long = if (c == Color.WHITE) occW else occB

    internal fun kingSq(color: Color): Int {
        val k = bb[color.ordinal * 6 + PieceType.KING.ordinal]
        require(k != 0L) { "局面缺少 ${color} 的王" }
        return k.countTrailingZeroBits()
    }

    fun kingSquare(color: Color): Square = Square(kingSq(color))

    fun pieceAt(sq: Square): Piece? {
        val bit = 1L shl sq.index
        for (i in 0..11) {
            if (bb[i] and bit != 0L) {
                return Piece(PieceType.entries[i % 6], Color.entries[i / 6])
            }
        }
        return null
    }

    private fun pieceAtIndex(idx: Int): Piece? {
        val bit = 1L shl idx
        for (i in 0..11) {
            if (bb[i] and bit != 0L) {
                return Piece(PieceType.entries[i % 6], Color.entries[i / 6])
            }
        }
        return null
    }

    fun pieces(color: Color): Map<Square, Piece> {
        val out = LinkedHashMap<Square, Piece>()
        val base = color.ordinal * 6
        for (t in 0..5) {
            var b = bb[base + t]
            while (b != 0L) {
                val s = b.countTrailingZeroBits()
                b = b and (b - 1)
                out[Square(s)] = Piece(PieceType.entries[t], color)
            }
        }
        return out
    }

    // ---------- 攻击查询 ----------

    internal fun isAttackedIndex(sq: Int, by: Color): Boolean {
        val b = by.ordinal * 6
        val all = occAll
        return (Tables.pawn[by.opposite.ordinal][sq] and bb[b] != 0L) ||
                (Tables.knight[sq] and bb[b + 1] != 0L) ||
                (Tables.king[sq] and bb[b + 5] != 0L) ||
                (rayAttacks(sq, all, DIAGONAL) and (bb[b + 2] or bb[b + 4]) != 0L) ||
                (rayAttacks(sq, all, ORTHOGONAL) and (bb[b + 3] or bb[b + 4]) != 0L)
    }

    fun isAttacked(sq: Square, by: Color): Boolean = isAttackedIndex(sq.index, by)

    /** 返回 by 方所有攻击 sq 的子的格子（含被牵制的子，只看攻击不查合法性），升序。 */
    fun attackers(sq: Square, by: Color): List<Square> {
        val b = by.ordinal * 6
        val all = occAll
        val s = sq.index
        var bits = (Tables.pawn[by.opposite.ordinal][s] and bb[b]) or
                (Tables.knight[s] and bb[b + 1]) or
                (Tables.king[s] and bb[b + 5]) or
                (rayAttacks(s, all, DIAGONAL) and (bb[b + 2] or bb[b + 4])) or
                (rayAttacks(s, all, ORTHOGONAL) and (bb[b + 3] or bb[b + 4]))
        val out = ArrayList<Square>(bits.countOneBits())
        while (bits != 0L) {
            out.add(Square(bits.countTrailingZeroBits()))
            bits = bits and (bits - 1)
        }
        return out
    }

    // ---------- 走法生成 ----------

    internal fun genPseudoLegal(buf: IntArray): Int {
        var n = 0
        val us = sideToMove
        val them = us.opposite
        val own = occOf(us)
        val opp = occOf(them)
        val all = own or opp
        val base = us.ordinal * 6
        val fwd = if (us == Color.WHITE) 8 else -8
        val startRank = if (us == Color.WHITE) 1 else 6
        val lastRank = if (us == Color.WHITE) 7 else 0

        // 兵
        var pawns = bb[base]
        while (pawns != 0L) {
            val s = pawns.countTrailingZeroBits()
            pawns = pawns and (pawns - 1)
            val f = s and 7
            val r = s shr 3
            val one = s + fwd
            if (all and (1L shl one) == 0L) {
                if ((one shr 3) == lastRank) {
                    for (t in PROMO_ORDER) buf[n++] = packMove(s, one, t.ordinal + 1)
                } else {
                    buf[n++] = packMove(s, one)
                    val two = s + 2 * fwd
                    if (r == startRank && all and (1L shl two) == 0L) {
                        buf[n++] = packMove(s, two, 0, FLAG_DOUBLE_PUSH)
                    }
                }
            }
            for (df in -1..1 step 2) {
                if (f + df !in 0..7) continue
                val t = one + df
                val tBit = 1L shl t
                if (opp and tBit != 0L) {
                    if ((t shr 3) == lastRank) {
                        for (pt in PROMO_ORDER) buf[n++] = packMove(s, t, pt.ordinal + 1)
                    } else {
                        buf[n++] = packMove(s, t)
                    }
                } else if (t == epSquare) {
                    buf[n++] = packMove(s, t, 0, FLAG_EP)
                }
            }
        }

        // 马
        var knights = bb[base + 1]
        while (knights != 0L) {
            val s = knights.countTrailingZeroBits()
            knights = knights and (knights - 1)
            var att = Tables.knight[s] and own.inv()
            while (att != 0L) {
                buf[n++] = packMove(s, att.countTrailingZeroBits())
                att = att and (att - 1)
            }
        }

        // 象、车、后
        for (e in 0..2) {
            val dirs = when (e) {
                0 -> DIAGONAL
                1 -> ORTHOGONAL
                else -> ALL_DIRS
            }
            var pcs = bb[base + 2 + e]
            while (pcs != 0L) {
                val s = pcs.countTrailingZeroBits()
                pcs = pcs and (pcs - 1)
                for (d in dirs) {
                    for (t in Tables.rays[s][d]) {
                        val bit = 1L shl t
                        if (own and bit != 0L) break
                        buf[n++] = packMove(s, t)
                        if (opp and bit != 0L) break
                    }
                }
            }
        }

        // 王
        run {
            val s = kingSq(us)
            var att = Tables.king[s] and own.inv()
            while (att != 0L) {
                buf[n++] = packMove(s, att.countTrailingZeroBits())
                att = att and (att - 1)
            }
        }

        // 王车易位：要求王/车在位、中间格为空、王经过的格不被攻击
        if (us == Color.WHITE) {
            if (castlingRights and 1 != 0 && all and 0x60L == 0L &&
                bb[3] and (1L shl 7) != 0L &&
                !isAttackedIndex(4, them) && !isAttackedIndex(5, them) && !isAttackedIndex(6, them)
            ) buf[n++] = packMove(4, 6, 0, FLAG_CASTLE)
            if (castlingRights and 2 != 0 && all and 0x0EL == 0L &&
                bb[3] and 1L != 0L &&
                !isAttackedIndex(4, them) && !isAttackedIndex(3, them) && !isAttackedIndex(2, them)
            ) buf[n++] = packMove(4, 2, 0, FLAG_CASTLE)
        } else {
            if (castlingRights and 4 != 0 && all and (0x60L shl 56) == 0L &&
                bb[9] and (1L shl 63) != 0L &&
                !isAttackedIndex(60, them) && !isAttackedIndex(61, them) && !isAttackedIndex(62, them)
            ) buf[n++] = packMove(60, 62, 0, FLAG_CASTLE)
            if (castlingRights and 8 != 0 && all and (0x0EL shl 56) == 0L &&
                bb[9] and (1L shl 56) != 0L &&
                !isAttackedIndex(60, them) && !isAttackedIndex(59, them) && !isAttackedIndex(58, them)
            ) buf[n++] = packMove(60, 58, 0, FLAG_CASTLE)
        }
        return n
    }

    /** 执行编码走法（不查合法性）。要求 from 格确有轮走方的子。 */
    internal fun playUnchecked(m: Int): Position {
        val us = sideToMove
        val them = us.opposite
        val from = mvFrom(m)
        val to = mvTo(m)
        val promo = mvPromo(m)
        val flags = mvFlags(m)
        val fromBit = 1L shl from
        val toBit = 1L shl to
        val nb = bb.clone()
        val base = us.ordinal * 6
        val obase = them.ordinal * 6

        var pi = -1
        for (i in 0..5) {
            if (nb[base + i] and fromBit != 0L) {
                pi = base + i
                break
            }
        }
        require(pi >= 0) { "from 格 $from 上没有轮走方的子" }
        nb[pi] = nb[pi] and fromBit.inv()

        var captured = false
        if (flags and FLAG_EP != 0) {
            val capSq = if (us == Color.WHITE) to - 8 else to + 8
            nb[obase] = nb[obase] and (1L shl capSq).inv()
            captured = true
        } else {
            for (i in 0..5) {
                if (nb[obase + i] and toBit != 0L) {
                    nb[obase + i] = nb[obase + i] and toBit.inv()
                    captured = true
                    break
                }
            }
        }

        if (promo != 0) {
            nb[base + promo - 1] = nb[base + promo - 1] or toBit
        } else {
            nb[pi] = nb[pi] or toBit
        }

        if (flags and FLAG_CASTLE != 0) {
            val rf: Int
            val rt: Int
            when (to) {
                6 -> { rf = 7; rt = 5 }
                2 -> { rf = 0; rt = 3 }
                62 -> { rf = 63; rt = 61 }
                58 -> { rf = 56; rt = 59 }
                else -> throw IllegalStateException("易位目标格异常: $to")
            }
            nb[base + 3] = (nb[base + 3] and (1L shl rf).inv()) or (1L shl rt)
        }

        val cr = castlingRights and CASTLING_MASK[from] and CASTLING_MASK[to]
        val w = nb[0] or nb[1] or nb[2] or nb[3] or nb[4] or nb[5]
        val b2 = nb[6] or nb[7] or nb[8] or nb[9] or nb[10] or nb[11]
        return Position(
            nb, w, b2, them, cr,
            if (flags and FLAG_DOUBLE_PUSH != 0) (from + to) / 2 else -1,
            if (pi == base || captured) 0 else halfmoveClock + 1,
            fullmoveNumber + if (us == Color.BLACK) 1 else 0
        )
    }

    /** 走完该编码走法后，行棋方的王是否仍安全（即该伪合法走法是否真合法）。 */
    internal fun isLegalAfter(m: Int): Boolean {
        val next = playUnchecked(m)
        return !next.isAttackedIndex(next.kingSq(sideToMove), next.sideToMove)
    }

    internal fun hasLegalMove(): Boolean {
        val buf = IntArray(256)
        val n = genPseudoLegal(buf)
        for (i in 0 until n) if (isLegalAfter(buf[i])) return true
        return false
    }

    fun legalMoves(): List<Move> {
        val buf = IntArray(256)
        val n = genPseudoLegal(buf)
        val out = ArrayList<Move>(n)
        for (i in 0 until n) {
            if (isLegalAfter(buf[i])) out.add(unpackMove(buf[i]))
        }
        return out
    }

    fun legalMovesFrom(sq: Square): List<Move> = legalMoves().filter { it.from == sq }

    private fun unpackMove(m: Int): Move = Move(
        Square(mvFrom(m)), Square(mvTo(m)),
        if (mvPromo(m) != 0) PieceType.entries[mvPromo(m) - 1] else null
    )

    fun isLegal(move: Move): Boolean {
        val buf = IntArray(256)
        val n = genPseudoLegal(buf)
        val wantPromo = (move.promotion?.ordinal ?: -1) + 1
        for (i in 0 until n) {
            val pm = buf[i]
            if (mvFrom(pm) == move.from.index && mvTo(pm) == move.to.index &&
                mvPromo(pm) == wantPromo && isLegalAfter(pm)
            ) return true
        }
        return false
    }

    fun play(move: Move): Position {
        val buf = IntArray(256)
        val n = genPseudoLegal(buf)
        val wantPromo = (move.promotion?.ordinal ?: -1) + 1
        for (i in 0 until n) {
            val pm = buf[i]
            if (mvFrom(pm) == move.from.index && mvTo(pm) == move.to.index &&
                mvPromo(pm) == wantPromo && isLegalAfter(pm)
            ) return playUnchecked(pm)
        }
        throw IllegalArgumentException("非法着法: ${move.uci()} (FEN: ${fen()})")
    }

    // ---------- 终局与着法性质 ----------

    fun isCheck(): Boolean = isAttackedIndex(kingSq(sideToMove), sideToMove.opposite)

    fun isCheckmate(): Boolean = isCheck() && !hasLegalMove()

    fun isStalemate(): Boolean = !isCheck() && !hasLegalMove()

    /** 子力不足：没有兵/车/后，且（双方轻子合计 ≤1，或恰有两个同色格的象）。 */
    fun isInsufficientMaterial(): Boolean {
        if (bb[0] or bb[6] != 0L) return false                       // 兵
        if (bb[3] or bb[9] or bb[4] or bb[10] != 0L) return false   // 车、后
        val minors = bb[1] or bb[2] or bb[7] or bb[8]               // 马、象
        val count = minors.countOneBits()
        if (count <= 1) return true
        if (count == 2) {
            val bishops = bb[2] or bb[8]
            if (bishops.countOneBits() == 2) {
                val s1 = bishops.countTrailingZeroBits()
                val s2 = (bishops and (bishops - 1)).countTrailingZeroBits()
                return ((s1 and 7) + (s1 shr 3)) % 2 == ((s2 and 7) + (s2 shr 3)) % 2
            }
        }
        return false
    }

    fun isCapture(move: Move): Boolean {
        val target = pieceAt(move.to)
        if (target != null) return target.color != sideToMove
        return isEnPassant(move)
    }

    fun isCastle(move: Move): Boolean {
        val p = pieceAt(move.from)
        return p != null && p.type == PieceType.KING &&
                kotlin.math.abs(move.to.file - move.from.file) == 2
    }

    fun isEnPassant(move: Move): Boolean {
        val p = pieceAt(move.from)
        return p != null && p.type == PieceType.PAWN && epSquare >= 0 &&
                move.to.index == epSquare && move.to.file != move.from.file &&
                pieceAt(move.to) == null
    }

    fun givesCheck(move: Move): Boolean = play(move).isCheck()

    // ---------- SAN ----------

    fun san(move: Move): String {
        val piece = pieceAt(move.from)
        require(piece != null && piece.color == sideToMove) { "from 格没有轮走方的子: $move" }
        val next = play(move)   // 顺带校验合法性
        val capture = isCapture(move)
        val sb = StringBuilder()
        if (isCastle(move)) {
            sb.append(if (move.to.file == 6) "O-O" else "O-O-O")
        } else if (piece.type == PieceType.PAWN) {
            if (capture) sb.append('a' + move.from.file).append('x')
            sb.append(move.to.name)
            if (move.promotion != null) sb.append('=').append(move.promotion.sanLetter)
        } else {
            sb.append(piece.type.sanLetter)
            sb.append(disambiguation(move, piece.type))
            if (capture) sb.append('x')
            sb.append(move.to.name)
        }
        sb.append(if (next.isCheckmate()) "#" else if (next.isCheck()) "+" else "")
        return sb.toString()
    }

    /** SAN 歧义消除：有其他同型子也能合法走到 to 时，先取文件、同文件取行号、再不行取两者。 */
    private fun disambiguation(move: Move, type: PieceType): String {
        val from = move.from.index
        val to = move.to.index
        val toBit = 1L shl to
        var rivals = bb[sideToMove.ordinal * 6 + type.ordinal] and (1L shl from).inv()
        var any = false
        var sameFile = false
        var sameRank = false
        while (rivals != 0L) {
            val s = rivals.countTrailingZeroBits()
            rivals = rivals and (rivals - 1)
            if (!pieceAttacks(s, type, toBit)) continue
            if (!isLegalAfter(packMove(s, to))) continue
            any = true
            if ((s and 7) == (from and 7)) sameFile = true
            if ((s shr 3) == (from shr 3)) sameRank = true
        }
        if (!any) return ""
        return when {
            !sameFile -> "" + ('a' + (from and 7))
            !sameRank -> "" + ('1' + (from shr 3))
            else -> "${'a' + (from and 7)}${'1' + (from shr 3)}"
        }
    }

    private fun pieceAttacks(s: Int, type: PieceType, toBit: Long): Boolean = when (type) {
        PieceType.KNIGHT -> Tables.knight[s] and toBit != 0L
        PieceType.BISHOP -> rayAttacks(s, occAll, DIAGONAL) and toBit != 0L
        PieceType.ROOK -> rayAttacks(s, occAll, ORTHOGONAL) and toBit != 0L
        PieceType.QUEEN -> rayAttacks(s, occAll, ALL_DIRS) and toBit != 0L
        PieceType.KING -> Tables.king[s] and toBit != 0L
        PieceType.PAWN -> false
    }

    fun parseSan(san: String): Move {
        val target = normalizeSan(san)
        require(target.isNotEmpty()) { "空 SAN 着法" }
        for (m in legalMoves()) {
            if (normalizeSan(san(m)) == target) return m
        }
        throw IllegalArgumentException("无法解析 SAN 着法: $san (FEN: ${fen()})")
    }

    /** 宽容归一化：去掉 x、=、+、-、#、!、?、. 和空白、结尾 e.p.，0/o 统一为 O。 */
    private fun normalizeSan(s: String): String {
        val noEp = s.trim().replace(Regex("(?i)\\s*e\\.?p\\.?\\s*$"), "")
        val sb = StringBuilder(noEp.length)
        for (c in noEp) {
            if (c.isWhitespace() || c == 'x' || c == 'X' || c == '=' || c == '+' || c == '-' ||
                c == '#' || c == '!' || c == '?' || c == '.'
            ) continue
            sb.append(if (c == '0' || c == 'o') 'O' else c)
        }
        return sb.toString()
    }

    // ---------- FEN / positionKey ----------

    fun fen(): String {
        val sb = StringBuilder()
        appendPlacement(sb)
        sb.append(' ').append(if (sideToMove == Color.WHITE) 'w' else 'b')
        sb.append(' ').append(castlingString())
        sb.append(' ').append(if (epSquare >= 0) Square(epSquare).name else "-")
        sb.append(' ').append(halfmoveClock).append(' ').append(fullmoveNumber)
        return sb.toString()
    }

    private fun castlingString(): String {
        val s = buildString {
            if (castlingRights and 1 != 0) append('K')
            if (castlingRights and 2 != 0) append('Q')
            if (castlingRights and 4 != 0) append('k')
            if (castlingRights and 8 != 0) append('q')
        }
        return s.ifEmpty { "-" }
    }

    private fun appendPlacement(sb: StringBuilder) {
        for (r in 7 downTo 0) {
            var empty = 0
            for (f in 0..7) {
                val p = pieceAtIndex(r * 8 + f)
                if (p == null) {
                    empty++
                } else {
                    if (empty > 0) { sb.append('0' + empty); empty = 0 }
                    sb.append(p.fenChar)
                }
            }
            if (empty > 0) sb.append('0' + empty)
            if (r > 0) sb.append('/')
        }
    }

    /** 局面键 = FEN 前 4 个字段；吃过路兵格只在确有合法吃过路兵着法时写出。 */
    fun positionKey(): String {
        val sb = StringBuilder()
        appendPlacement(sb)
        sb.append(' ').append(if (sideToMove == Color.WHITE) 'w' else 'b')
        sb.append(' ').append(castlingString())
        sb.append(' ').append(if (epSquare >= 0 && hasLegalEpCapture()) Square(epSquare).name else "-")
        return sb.toString()
    }

    private fun hasLegalEpCapture(): Boolean {
        if (epSquare < 0) return false
        val buf = IntArray(256)
        val n = genPseudoLegal(buf)
        for (i in 0 until n) {
            if (mvFlags(buf[i]) and FLAG_EP != 0 && isLegalAfter(buf[i])) return true
        }
        return false
    }

    override fun toString(): String = fen()
}
