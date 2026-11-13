package app.chessy.coach

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.core.Square

/*
 * 模板层：事实 → 中文句子；三级提示；对手/自己走棋的教练讲解；factsJson。
 * 语气：教练对初学者说话，短、口语、具体到格子和棋子。称呼"你 / 它"。
 */

internal fun zhName(t: PieceType): String = when (t) {
    PieceType.KING -> "王"; PieceType.QUEEN -> "后"; PieceType.ROOK -> "车"
    PieceType.BISHOP -> "象"; PieceType.KNIGHT -> "马"; PieceType.PAWN -> "兵"
}

private fun who(side: Color, viewer: Color) = if (side == viewer) "你" else "它"

private fun nameAt(pos: Position, sq: String): String =
    pos.pieceAt(Square.parse(sq))?.type?.let(::zhName) ?: "子"

/** 按事实涉及的格子做确定性散列，在几种说法里挑一种（同一事实永远同一句）。 */
private fun pickVariant(fact: Fact, n: Int): Int =
    (fact.squares.joinToString(",").hashCode() and Int.MAX_VALUE) % n

/** 最佳着法分类（决定提示语和原因的措辞）。 */
internal enum class BestKind {
    MATE, RESCUE, DEFEND, CAPTURE_HANGING, FORK, DEVELOP, CASTLE,
    CHECK, CAPTURE, PROMOTE, CENTER, OTHER,
}

internal fun categorize(fa: FullAnalysis): BestKind {
    val mf = fa.moveFacts
    val me = mf.mover
    val opp = me.opposite
    return when {
        mf.isMate -> BestKind.MATE
        mf.rescues.isNotEmpty() -> BestKind.RESCUE
        fa.factsBefore.any { it.kind == FactKind.MATE_THREAT && it.side == opp } &&
                fa.factsAfter.none { it.kind == FactKind.MATE_THREAT && it.side == opp } -> BestKind.DEFEND
        mf.captured != null && fa.factsBefore.any {
            it.kind == FactKind.HANGING && it.side == me && it.squares[0] == fa.move.to.name
        } -> BestKind.CAPTURE_HANGING
        mf.newThreats.any { it.kind == FactKind.FORK } -> BestKind.FORK
        mf.develops -> BestKind.DEVELOP
        mf.isCastle -> BestKind.CASTLE
        mf.isCheck -> BestKind.CHECK
        mf.captured != null -> BestKind.CAPTURE
        mf.isPromotion -> BestKind.PROMOTE
        fa.move.to.index in CENTER_SQUARES -> BestKind.CENTER
        else -> BestKind.OTHER
    }
}

/** 被救格子的"走前位置"和棋子（被走的子看起点；易位的车看原格）。 */
private fun rescueSource(fa: FullAnalysis, postSq: String): Pair<String, PieceType?> {
    val pre = when {
        postSq == fa.move.to.name -> fa.move.from.name
        fa.moveFacts.isCastle -> CASTLE_ROOK_SRC[postSq] ?: postSq
        else -> postSq
    }
    return pre to fa.before.pieceAt(Square.parse(pre))?.type
}

private val CASTLE_ROOK_SRC = mapOf("f1" to "h1", "d1" to "a1", "f8" to "h8", "d8" to "a8")

/** 一句"这步做成了什么"，必须带 SAN。 */
internal fun reasonText(fa: FullAnalysis): String {
    val san = fa.moveFacts.san
    return when (categorize(fa)) {
        BestKind.MATE -> "$san：一步将杀！"
        BestKind.RESCUE -> {
            val (pre, type) = rescueSource(fa, fa.moveFacts.rescues[0])
            val name = type?.let(::zhName) ?: "子"
            val captured = fa.moveFacts.captured
            when {
                // 吃掉攻击者（或别的子）顺手解围
                captured != null -> "$san：吃掉它的${zhName(captured)}，顺便保住你 $pre 的$name。"
                // 被攻击的子自己走开
                pre == fa.move.from.name -> "$san：你 $pre 的${name}正被攻击，把它撤到安全的格子。"
                else -> "$san：保住你 $pre 的$name（它正被攻击，保护不够）。"
            }
        }
        BestKind.DEFEND -> "$san：防住它的杀棋。"
        BestKind.CAPTURE_HANGING -> "$san：吃掉没有保护的${zhName(fa.moveFacts.captured!!)}。"
        BestKind.FORK -> {
            val fk = fa.moveFacts.newThreats.firstOrNull { it.kind == FactKind.FORK }
            val ts = fk?.squares?.drop(1)
                ?.joinToString("和") { "$it 的${nameAt(fa.after, it)}" }
            if (ts.isNullOrEmpty()) "$san：同时攻击它两个子。" else "$san：同时攻击它$ts。"
        }
        BestKind.DEVELOP -> "$san：把${zhName(fa.moveFacts.piece)}出动。"
        BestKind.CASTLE -> "$san：王车易位，王更安全。"
        BestKind.CHECK -> "$san：将军，逼着它应。"
        BestKind.CAPTURE -> "$san：吃掉它的${zhName(fa.moveFacts.captured!!)}。"
        BestKind.PROMOTE -> "$san：兵升变，子力大赚。"
        BestKind.CENTER -> "$san：抢占中心。"
        BestKind.OTHER -> {
            val target = fa.moveFacts.newThreats.firstOrNull { it.kind == FactKind.HANGING }?.squares?.firstOrNull()
            when {
                target != null -> "$san：去攻击它 $target 的${nameAt(fa.after, target)}。"
                fa.moveFacts.piece == PieceType.PAWN -> "$san：推兵，多占一点空间。"
                fa.moveFacts.piece == PieceType.ROOK && fa.move.from.file != fa.move.to.file &&
                    fa.after.pieces(fa.moveFacts.mover).none { (sq, p) -> p.type == PieceType.PAWN && sq.file == fa.move.to.file } ->
                    "$san：把车放到 ${'a' + fa.move.to.file} 线，这条线上没有你的兵挡着，车能沿线施压。"
                fa.moveFacts.piece == PieceType.KING && fa.move.to.file in listOf(0, 1, 6, 7) &&
                    (fa.move.to.rank == 0 || fa.move.to.rank == 7) ->
                    "$san：把王挪进角落，躲开以后可能的将军。"
                else -> "$san：调整${zhName(fa.moveFacts.piece)}的位置。"
            }
        }
    }
}

internal fun hintPlan(fen: String, bestUci: String, alternatives: List<String>): HintPlan {
    val pos = Position.fromFen(fen)
    val best = Move.parseUci(bestUci)
    require(pos.isLegal(best)) { "最佳着法不合法: $bestUci" }
    val alts = alternatives.map {
        Move.parseUci(it).also { m -> require(pos.isLegal(m)) { "备选着法不合法: $it" } }
    }
    val fa = analyzeFull(pos, best, pos.play(best))
    val question = when (categorize(fa)) {
        BestKind.MATE -> "这里有一步能直接将杀，找找看！"
        BestKind.RESCUE -> {
            val (pre, type) = rescueSource(fa, fa.moveFacts.rescues[0])
            "注意，你 $pre 上的${type?.let(::zhName) ?: "子"}正被攻击，而且没有保护。"
        }
        BestKind.DEFEND -> "小心，对方下一步有杀棋。"
        BestKind.CAPTURE_HANGING -> "对方有个子没保护好，你看得到吗？"
        BestKind.FORK -> "有没有一步能同时攻击两个子？"
        BestKind.DEVELOP -> "还有没出动的子吗？"
        BestKind.CASTLE -> "你的王安全吗？"
        else -> "想想看：对方下一步最想走什么？"
    }
    val focus = LinkedHashSet<String>(4)
    focus += best.from.name
    for (a in alts) {
        if (focus.size >= 3) break
        focus += a.from.name
    }
    if (focus.size < 3) {
        // 相关的本方棋子：同样打着最佳着法落点的（帮凶候选）
        attackersTo(Board.of(pos), 0L, best.to.index, pos.sideToMove)
            .map(::sqName).sorted()
            .forEach { if (focus.size < 3) focus += it }
    }
    if (focus.size < 2) {
        pos.pieces(pos.sideToMove).keys.map { it.name }.sorted()
            .forEach { if (focus.size < 2) focus += it }
    }
    return HintPlan(question, focus.toList().sorted(), bestUci, reasonText(fa))
}

private val THREAT_PRIORITY = listOf(
    FactKind.MATE_THREAT, FactKind.CHECK, FactKind.FORK, FactKind.HANGING,
    FactKind.PIN, FactKind.SKEWER, FactKind.TRAPPED,
)

/** Explain.opponentMove 的实现。 */
internal fun opponentMoveText(fenBefore: String, uci: String, viewer: Color, max: Int): List<String> {
    val before = Position.fromFen(fenBefore)
    val fa = analyzeFull(before, uci)
    val mf = fa.moveFacts
    val out = ArrayList<String>(max)

    // ① 这步新产生的威胁，按优先级挑一句
    var covered: Fact? = null
    for (k in THREAT_PRIORITY) {
        val f = mf.newThreats.firstOrNull { it.kind == k } ?: continue
        out += if (k == FactKind.CHECK && f.squares.size > 1 && fa.move.to.name !in f.squares.drop(1)) {
            // 闪将：将军的不是刚走的那个子
            val checker = fa.after.pieceAt(Square.parse(f.squares[1]))?.type?.let(::zhName) ?: "子"
            "它的${zhName(mf.piece)}一跳开，后面的${checker}就将军了！"
        } else factSentence(f, fa.after, viewer)
        covered = f
        break
    }
    val used = HashSet(covered?.squares ?: emptyList())
    // ② viewer 现在挂着的子（不论是不是这步造成的）；目标格和前面句子重复就跳过
    if (out.size < max) {
        val hang = fa.factsAfter.filter {
            it.kind == FactKind.HANGING && it.side == mf.mover && it != covered &&
                    it.squares[0] !in used &&
                    fa.after.pieceAt(Square.parse(it.squares[0]))?.color == viewer
        }.maxByOrNull { it.value }
        if (hang != null) {
            out += factSentence(hang, fa.after, viewer)
            used += hang.squares
        }
    }
    // ③ 这步本身的意图：吃子 / 出子 / 易位 / 抢中心 / 升变；落点格重复就跳过
    if (out.size < max && fa.move.to.name !in used) {
        val s = when {
            mf.captured != null -> "它吃掉了你 ${fa.move.to.name} 的${zhName(mf.captured)}。"
            mf.develops -> "它把${zhName(mf.piece)}出到 ${fa.move.to.name}。"
            mf.isCastle -> "它易位了，王躲到安全的地方。"
            fa.move.to.index in CENTER_SQUARES -> "它把${zhName(mf.piece)}压到中心 ${fa.move.to.name}。"
            mf.isPromotion -> "它升变了${zhName(fa.move.promotion!!)}！"
            else -> null
        }
        if (s != null) out += s
    }
    if (out.isEmpty()) out += "它的${zhName(mf.piece)}走到了 ${fa.move.to.name}。"
    return out.take(max)
}

/** Explain.ownMove 的实现。 */
internal fun ownMoveText(fenBefore: String, uci: String, verdict: Verdict?, bestUci: String?, max: Int): List<String> {
    val before = Position.fromFen(fenBefore)
    val fa = analyzeFull(before, uci)
    val out = ArrayList<String>(max)
    if (verdict == null || verdict == Verdict.BEST || verdict == Verdict.GOOD) {
        val first = reasonText(fa)
        out += first
        // 走完后新盯上的对方子（第一句没提到过的）
        fa.moveFacts.newThreats.firstOrNull { it.kind == FactKind.HANGING && it.squares[0] !in first }?.let {
            val sq = it.squares[0]
            out += "现在它 $sq 的${nameAt(fa.after, sq)}被你盯上了，没人保护。"
        }
        when {
            verdict == Verdict.BEST -> out += "这正是最好的一步。"
            verdict == Verdict.GOOD && bestUci != null && bestUci != uci -> {
                val bf = analyzeFull(before, bestUci)
                out += "也可以考虑 ${bf.moveFacts.san}：${reasonText(bf).substringAfter('：')}"
            }
        }
        val opp = fa.moveFacts.mover.opposite
        if (verdict != null && fa.factsAfter.none { it.kind == FactKind.HANGING && it.side == opp }) {
            out += "走完你没有子挂着，很稳。"
        }
    } else {
        // 先说问题
        val problem = when {
            fa.moveFacts.leavesHanging.isNotEmpty() -> {
                val f = fa.moveFacts.leavesHanging[0]
                val p = fa.after.pieceAt(Square.parse(f.squares[0]))
                "这步让你 ${f.squares[0]} 的${p?.let { zhName(it.type) } ?: "子"}没人保护了。"
            }
            fa.factsAfter.any { it.kind == FactKind.MATE_THREAT && it.side == fa.moveFacts.mover.opposite } ->
                "这步让它有了一步杀。"
            else -> when (verdict) {
                Verdict.BLUNDER -> "这步是大错，局面一下子变差了很多。"
                Verdict.MISTAKE -> "这步走得不好，局面明显变差了。"
                else -> "这步有点松，局面变差了一些。"
            }
        }
        out += problem
        // 再说更好的着法
        if (bestUci != null && bestUci != uci && out.size < max) {
            val bf = analyzeFull(before, bestUci)
            out += "更好的是 ${bf.moveFacts.san}：${reasonText(bf).substringAfter('：')}"
        }
    }
    return out.take(max)
}

/** MATE_THREAT 对应杀着的 SAN（轮走方直接算，不轮走方按"空着"算）。 */
private fun mateSan(fact: Fact, pos: Position): String {
    val p = if (pos.sideToMove == fact.side) pos else passPosition(pos) ?: return ""
    return mateIn1(p)?.let { p.san(it) } ?: ""
}

/** MATE_THREAT 里瞄着落点格的棋子名（按子力从大到小去重，如"后和象"）。 */
private fun matePieces(fact: Fact, pos: Position): String {
    val to = fact.squares.getOrNull(1) ?: return ""
    val b = Board.of(pos)
    return attackersTo(b, 0L, Square.parse(to).index, fact.side)
        .map { b.cell[it]!!.type }
        .sortedByDescending(::pieceValue)
        .map(::zhName)
        .distinct()
        .joinToString("和")
}

/** 把一条事实翻成一句中文（viewer 视角决定"你 / 它"）。 */
internal fun factSentence(fact: Fact, pos: Position, viewer: Color): String {
    val me = fact.side == viewer
    fun p(sq: String) = sq.takeIf { it.length == 2 }?.let { pos.pieceAt(Square.parse(it))?.type?.let(::zhName) } ?: "子"
    fun isKing(sq: String) = sq.length == 2 && pos.pieceAt(Square.parse(sq))?.type == PieceType.KING
    return when (fact.kind) {
        FactKind.CHECK -> {
            val csq = fact.squares.getOrNull(1) ?: ""
            if (csq.isEmpty()) {
                if (me) "你在将军！" else "它在将军！"
            } else if (me) {
                if (pickVariant(fact, 2) == 0) "你的${p(csq)}在将军！"
                else "你在将军：${p(csq)}盯着它的王。"
            } else {
                if (pickVariant(fact, 2) == 0) "它的${p(csq)}在将军！"
                else "小心，它的${p(csq)}在 $csq 将军你。"
            }
        }
        FactKind.MATE_THREAT -> {
            val to = fact.squares.getOrNull(1) ?: ""
            if (me) {
                if (pickVariant(fact, 2) == 0) "你有一步杀：看看 $to。"
                else "你下一步有杀棋，盯紧 $to。"
            } else {
                val san = mateSan(fact, pos)
                if (san.isEmpty()) "危险：它已经有了一步杀。"
                else if (pickVariant(fact, 2) == 0)
                    "小心！它的${matePieces(fact, pos)}都瞄着 $to，下一步 $san 就将杀你。"
                else "危险：它下一步 $san 就是杀棋，$to 要守住。"
            }
        }
        FactKind.HANGING -> if (me) {
            if (pickVariant(fact, 2) == 0) "它 ${fact.squares[0]} 的${p(fact.squares[0])}没人保护，你能白吃。"
            else "它 ${fact.squares[0]} 的${p(fact.squares[0])}挂着呢。"
        } else {
            if (pickVariant(fact, 2) == 0) "你 ${fact.squares[0]} 的${p(fact.squares[0])}正被攻击，而且没有保护。"
            else "小心：你 ${fact.squares[0]} 的${p(fact.squares[0])}会被白吃。"
        }
        FactKind.FORK -> {
            val a = p(fact.squares[0])
            val t1 = fact.squares.getOrNull(1) ?: ""
            val t2 = fact.squares.getOrNull(2) ?: ""
            if (me) {
                if (pickVariant(fact, 2) == 0) "你的${a}同时捉它 $t1 的${p(t1)}和 $t2 的${p(t2)}！"
                else "你的${a}双击：$t1 的${p(t1)}和 $t2 的${p(t2)}都有危险。"
            } else {
                if (pickVariant(fact, 2) == 0) "小心：它的${a}同时捉你 $t1 的${p(t1)}和 $t2 的${p(t2)}！"
                else "它的${a}一子捉双：$t1 的${p(t1)}和 $t2 的${p(t2)}都被盯上。"
            }
        }
        FactKind.PIN -> {
            val pin = p(fact.squares[0]); val a = fact.squares.getOrNull(1) ?: ""
            val bsq = fact.squares.getOrNull(2) ?: ""
            if (me) {
                if (pickVariant(fact, 2) == 0) "你的${pin}牵制住它 $a 的${p(a)}：" +
                    (if (isKing(bsq)) "后面是王，这个${p(a)}不能走。" else "${p(a)}一走，后面的${p(bsq)}就丢了。")
                else "它 $a 的${p(a)}被你的${pin}钉住了。"
            } else {
                if (pickVariant(fact, 2) == 0) "它的${pin}牵制住你 $a 的${p(a)}：" +
                    (if (isKing(bsq)) "后面是王，这个${p(a)}不能走。" else "${p(a)}一走，后面的${p(bsq)}就丢了。")
                else "小心：你 $a 的${p(a)}被它的${pin}牵制住了，后面是${p(bsq)}。"
            }
        }
        FactKind.SKEWER -> {
            val pin = p(fact.squares[0]); val a = fact.squares.getOrNull(1) ?: ""
            val bsq = fact.squares.getOrNull(2) ?: ""
            if (me) {
                if (pickVariant(fact, 2) == 0) "你的${pin}串击它 $a 的${p(a)}，后面还有${p(bsq)}。"
                else "它 $a 的${p(a)}一闪开，你就能吃后面的${p(bsq)}。"
            } else {
                if (pickVariant(fact, 2) == 0) "它的${pin}在串击你 $a 的${p(a)}，它一让开后面的${p(bsq)}就丢。"
                else "小心串击：你 $a 的${p(a)}后面是${p(bsq)}，挡的是它的${pin}。"
            }
        }
        FactKind.TRAPPED -> if (me) {
            if (pickVariant(fact, 2) == 0) "它 ${fact.squares[0]} 的${p(fact.squares[0])}被困住了，跑不掉。"
            else "它 ${fact.squares[0]} 的${p(fact.squares[0])}无路可走。"
        } else {
            if (pickVariant(fact, 2) == 0) "你 ${fact.squares[0]} 的${p(fact.squares[0])}被困住了。"
            else "你 ${fact.squares[0]} 的${p(fact.squares[0])}怎么走都要丢。"
        }
        FactKind.MATERIAL -> when {
            fact.value == 0 -> "双方子力相等。"
            me -> "你多${fact.value}分。"
            else -> "它多${fact.value}分。"
        }
        FactKind.DEVELOPMENT -> "${who(fact.side, viewer)}还有${fact.value}个马或象没出动。"
        FactKind.KING_SAFETY -> when (fact.detail) {
            "castled" -> if (me) "你的王已经躲好了。" else "它的王已经易位，躲得不错。"
            "can_castle" -> if (me) "你还可以王车易位。" else "它还能易位。"
            else -> if (me) "你的王还在中路，中心的线开着，要小心。" else "它的王在中路，中心线还开着。"
        }
        FactKind.CENTER -> "${who(fact.side, viewer)}控制着中心${fact.value}格。"
        FactKind.PAWN_STRUCTURE -> {
            val parts = fact.detail.split(':')
            val sq = fact.squares.firstOrNull() ?: ""
            when (parts.getOrNull(0)) {
                "doubled" -> "${who(fact.side, viewer)}在${parts.getOrNull(1)}列有叠兵。"
                "isolated" -> "${who(fact.side, viewer)}在${parts.getOrNull(1)}列的兵是孤兵。"
                else -> "${who(fact.side, viewer)}在 $sq 的兵是通路兵。"
            }
        }
    }
}

private fun jsonStr(s: String) = buildString {
    append('"')
    for (c in s) when (c) {
        '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n")
        '\r' -> append("\\r"); '\t' -> append("\\t")
        else -> append(c)
    }
    append('"')
}

/** Explain.factsJson 的实现：紧凑、字段顺序固定。 */
internal fun factsJsonText(fen: String, facts: List<Fact>, move: MoveFacts?): String {
    val pos = Position.fromFen(fen)
    val sb = StringBuilder(256)
    sb.append("{\"fen\":").append(jsonStr(fen))
    sb.append(",\"turn\":\"").append(if (pos.sideToMove == Color.WHITE) 'w' else 'b').append('"')
    sb.append(",\"facts\":[")
    facts.forEachIndexed { i, f ->
        if (i > 0) sb.append(',')
        sb.append("{\"kind\":\"").append(f.kind.name).append('"')
        sb.append(",\"side\":\"").append(f.side.name).append('"')
        sb.append(",\"squares\":[").append(f.squares.joinToString(",") { jsonStr(it) }).append(']')
        sb.append(",\"value\":").append(f.value)
        sb.append(",\"detail\":").append(jsonStr(f.detail))
        sb.append('}')
    }
    sb.append(']')
    if (move != null) {
        sb.append(",\"move\":{")
        sb.append("\"uci\":").append(jsonStr(move.uci))
        sb.append(",\"san\":").append(jsonStr(move.san))
        sb.append(",\"mover\":\"").append(move.mover.name).append('"')
        sb.append(",\"piece\":\"").append(move.piece.name).append('"')
        sb.append(",\"captured\":").append(move.captured?.let { "\"${it.name}\"" } ?: "null")
        sb.append(",\"check\":").append(move.isCheck)
        sb.append(",\"mate\":").append(move.isMate)
        sb.append(",\"castle\":").append(move.isCastle)
        sb.append(",\"promotion\":").append(move.isPromotion)
        sb.append(",\"enPassant\":").append(move.isEnPassant)
        sb.append(",\"develops\":").append(move.develops)
        sb.append(",\"leavesHanging\":[")
            .append(move.leavesHanging.joinToString(",") { jsonStr(it.squares[0]) }).append(']')
        sb.append(",\"rescues\":[")
            .append(move.rescues.joinToString(",") { jsonStr(it) }).append(']')
        sb.append('}')
    }
    sb.append('}')
    return sb.toString()
}
