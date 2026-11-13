package app.chessy.coach

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.core.Square

/*
 * 提示的"为什么"：这一步 + 现在是哪个阶段、你的目标 + 接下来怎么走。离线模板，联网时交给 DeepSeek 润色。
 * 目标按阶段讲：开局（出子、易位、中心、开局思路）、中局（子力、王的安全、开放线、弱兵）、
 * 残局（王要出来、通路兵、车的位置、换子还是换兵）；大优 / 大劣时换成"怎么收官 / 怎么守"。
 */

private fun npm(pos: Position, c: Color): Int = pos.pieces(c).values.sumOf {
    when (it.type) {
        PieceType.KNIGHT, PieceType.BISHOP -> 3
        PieceType.ROOK -> 5
        PieceType.QUEEN -> 9
        else -> 0
    }
}

private fun count(pos: Position, c: Color, t: PieceType) = pos.pieces(c).values.count { it.type == t }

internal fun phaseOf(pos: Position, inBook: Boolean): GamePhase {
    val w = npm(pos, Color.WHITE)
    val b = npm(pos, Color.BLACK)
    val queens = count(pos, Color.WHITE, PieceType.QUEEN) + count(pos, Color.BLACK, PieceType.QUEEN)
    if (w + b <= 20 || (queens == 0 && w + b <= 26)) return GamePhase.ENDGAME
    if (inBook || pos.fullmoveNumber <= 10) return GamePhase.OPENING
    if (pos.fullmoveNumber <= 15) {
        val facts = runCatching { Facts.of(pos.fen()) }.getOrDefault(emptyList())
        val undeveloped = facts.any { it.kind == FactKind.DEVELOPMENT && it.side == pos.sideToMove && it.value >= 2 }
        if (undeveloped) return GamePhase.OPENING
    }
    return GamePhase.MIDDLEGAME
}

internal fun hintInsight(
    fen: String,
    line: List<String>,
    win: Double,
    mateIn: Int?,
    openingName: String?,
    openingIdeas: List<String>,
): HintInsight {
    val pos = Position.fromFen(fen)
    val me = pos.sideToMove
    val phase = phaseOf(pos, openingName != null && openingIdeas.isNotEmpty())
    val facts = runCatching { Facts.of(fen) }.getOrDefault(emptyList())
    val best = line.firstOrNull() ?: error("没有着法")
    var thisMove = specific(pos, phase, facts, line, Hints.plan(fen, best).reason)
    if (mateIn != null && mateIn > 1) thisMove += "照着走下去 $mateIn 步之内能将死。"

    val goals = ArrayList<String>(4)
    // 局势先说一句：大优 / 大劣时的思路和平常不一样
    val standing = when {
        mateIn != null && mateIn > 0 -> null
        win >= 0.90 -> "你已经大优：别贪，走稳的，能换子就换，把优势带进简单的残局。"
        win <= 0.12 -> "形势很差：别急着认输，守住要害，换掉它的进攻子力，多设陷阱等它犯错。"
        else -> null
    }
    standing?.let { goals += it }
    when (phase) {
        GamePhase.OPENING -> openingGoals(pos, me, facts, openingIdeas, goals)
        GamePhase.MIDDLEGAME -> middleGoals(pos, me, facts, goals)
        GamePhase.ENDGAME -> endGoals(pos, me, facts, goals)
    }
    if (goals.isEmpty()) goals += "局面平稳：找出你位置最差的那个子，把它调到更好的格子。"

    val title = when (phase) {
        GamePhase.OPENING -> if (openingName != null) "开局 · $openingName" else "开局"
        GamePhase.MIDDLEGAME -> "中局"
        GamePhase.ENDGAME -> "残局"
    }
    val sections = ArrayList<WhySection>(3)
    sections += WhySection("这一步", thisMove)
    sections += WhySection("$title：你的目标", goals.take(3).joinToString("\n") { "· $it" })
    nextText(pos, line)?.let { sections += WhySection("接下来", it) }
    return HintInsight(phase, sections)
}

private fun openingGoals(pos: Position, me: Color, facts: List<Fact>, ideas: List<String>, out: MutableList<String>) {
    ideas.firstOrNull()?.let { out += "这个开局的思路：${it.trimEnd('。')}。" }
    val home = if (me == Color.WHITE) listOf("b1", "c1", "f1", "g1") else listOf("b8", "c8", "f8", "g8")
    val left = home.mapNotNull { sq ->
        val p = pos.pieceAt(Square.parse(sq)) ?: return@mapNotNull null
        if (p.color == me && (p.type == PieceType.KNIGHT || p.type == PieceType.BISHOP)) "$sq 的${zhName(p.type)}" else null
    }
    val king = facts.firstOrNull { it.kind == FactKind.KING_SAFETY && it.side == me }?.detail
    val todo = ArrayList<String>(3)
    if (left.isNotEmpty()) todo += "把 ${left.joinToString("、")}出动"
    if (king == "can_castle" || king == "center_open") todo += "王车易位"
    val center = facts.firstOrNull { it.kind == FactKind.CENTER && it.side == me }?.value ?: 0
    val oppCenter = facts.firstOrNull { it.kind == FactKind.CENTER && it.side == me.opposite }?.value ?: 0
    if (center < oppCenter) todo += "多抢中心（d4、e4、d5、e5 这几格）"
    if (todo.isNotEmpty()) {
        out += "开局三件事还差：${todo.joinToString("，")}。"
    } else {
        out += "子出得差不多了，王也安全：准备进中局，把车连起来，放到要开放的线上。"
    }
    if (left.size >= 2 && pos.pieces(me).any { (sq, p) -> p.type == PieceType.QUEEN && sq.name != (if (me == Color.WHITE) "d1" else "d8") }) {
        out += "后别太早出来乱跑：对方出子顺便赶你的后，你就白丢步数。"
    }
    if (king == "center_open") out += "你的王还在中间而且中线开了，先把王藏好再说别的。"
}

private fun middleGoals(pos: Position, me: Color, facts: List<Fact>, out: MutableList<String>) {
    val opp = me.opposite
    val mat = facts.firstOrNull { it.kind == FactKind.MATERIAL }
    if (mat != null && mat.value >= 2) {
        out += if (mat.side == me) "你多 ${mat.value} 分子力：多换子（尤其换后），局面越简单越好赢。"
        else "你少 ${mat.value} 分子力：别换子，让局面复杂，找它的王和弱兵制造机会。"
    }
    val myKing = facts.firstOrNull { it.kind == FactKind.KING_SAFETY && it.side == me }?.detail
    val oppKing = facts.firstOrNull { it.kind == FactKind.KING_SAFETY && it.side == opp }?.detail
    if (myKing == "center_open") out += "你的王还在中间、中线开着：先易位或把王挪安全。"
    if (oppKing == "center_open") out += "它的王还困在中间：打开中线，用车和后去攻它的王。"
    else if (oppKing == "can_castle" && myKing == "castled") out += "它还没易位：抓紧出子，在中线上施压，别让它舒服地易位。"
    openFile(pos, me)?.let { f -> out += "$f 线是开放线：把车放上去，以后沿线打进它的阵地。" }
    facts.firstOrNull { it.kind == FactKind.PAWN_STRUCTURE && it.side == opp && it.detail.startsWith("isolated") }?.let {
        out += "它 ${it.squares.first()} 是孤兵：没有兵保护，用子盯住它慢慢吃。"
    }
    facts.firstOrNull { it.kind == FactKind.PAWN_STRUCTURE && it.side == me && it.detail.startsWith("passed") }?.let {
        out += "你 ${it.squares.first()} 有通路兵：现在先护好它，换子以后它就是赢棋的本钱。"
    }
    if (out.size < 2) out += "中局的套路：先保证自己没有挂着的子，再找对方最弱的地方（没保护的子、弱兵、不安全的王）集中兵力。"
}

private fun endGoals(pos: Position, me: Color, facts: List<Fact>, out: MutableList<String>) {
    val opp = me.opposite
    val myKing = pos.kingSquare(me)
    val central = myKing.file in 2..5 && myKing.rank in 2..5
    val onlyPawns = npm(pos, me) == 0 && npm(pos, opp) == 0
    if (!central) out += "残局里王是战斗力：把王走向中心、靠近兵，去帮忙推兵或吃兵。"
    val myPassed = facts.filter { it.kind == FactKind.PAWN_STRUCTURE && it.side == me && it.detail.startsWith("passed") }
    val oppPassed = facts.filter { it.kind == FactKind.PAWN_STRUCTURE && it.side == opp && it.detail.startsWith("passed") }
    myPassed.firstOrNull()?.let { out += "你 ${it.squares.first()} 是通路兵：一路推向升变，用王和其他子护送。" }
    oppPassed.firstOrNull()?.let { out += "它 ${it.squares.first()} 是通路兵：先拦住它，最好用王挡在兵的前面。" }
    val rooks = count(pos, me, PieceType.ROOK) > 0
    if (rooks && (myPassed.isNotEmpty() || oppPassed.isNotEmpty())) out += "车要放在通路兵的后面（不管是谁的兵），这样车越推越活。"
    val mat = facts.firstOrNull { it.kind == FactKind.MATERIAL }
    if (mat != null && mat.value >= 2) {
        out += if (mat.side == me) "你多子：换子不换兵，把剩下的子换光，多出来的兵就能升变。"
        else "你少子：多换兵，兵越少越容易和棋；子力少一方守和的关键是别让它的兵过来。"
    }
    if (onlyPawns) out += "纯兵残局看对王：两个王隔一格正对着时，不用走的一方占便宜，王要抢关键格。"
}

/** 模板里最笼统的两种说法（"推兵，多占一点空间""调整 X 的位置"）换成具体的：通路兵、残局的王、为下一步做准备。 */
private fun specific(pos: Position, phase: GamePhase, facts: List<Fact>, line: List<String>, reason: String): String {
    val generic = reason.endsWith("推兵，多占一点空间。") || reason.contains("：调整") ||
        (phase == GamePhase.ENDGAME && reason.contains("把王挪进角落"))
    if (!generic) return reason
    val san = reason.substringBefore("：")
    val m = runCatching { Move.parseUci(line[0]) }.getOrNull() ?: return reason
    val piece = pos.pieceAt(m.from) ?: return reason
    val me = pos.sideToMove
    if (piece.type == PieceType.PAWN && facts.any {
            it.kind == FactKind.PAWN_STRUCTURE && it.side == me && it.detail.startsWith("passed") && m.from.name in it.squares
        }) return "$san：推通路兵，离升变又近一步。"
    if (phase == GamePhase.ENDGAME && piece.type == PieceType.KING) {
        val forward = if (me == Color.WHITE) m.to.rank > m.from.rank else m.to.rank < m.from.rank
        return if (forward) "$san：残局王要主动，把王顶上去，给兵开路、去吃它的兵。" else "$san：把王挪到更好的格子，守住要害。"
    }
    // 为下一步做准备：主线里我方的下一步
    val next = line.getOrNull(2)?.let { runCatching { Move.parseUci(it) }.getOrNull() }
    if (next != null && line.size >= 3) {
        val p1 = pos.play(m)
        val reply = runCatching { Move.parseUci(line[1]) }.getOrNull()
        if (reply != null && p1.isLegal(reply)) {
            val p2 = p1.play(reply)
            if (p2.isLegal(next)) {
                val nextSan = p2.san(next)
                return "$san：先走这步，为下一步 $nextSan 做准备。"
            }
        }
    }
    return reason
}

/** 有一列上双方都没有兵、而且我方的车还没在那一列。 */
private fun openFile(pos: Position, me: Color): String? {
    val all = pos.pieces(Color.WHITE) + pos.pieces(Color.BLACK)
    if (count(pos, me, PieceType.ROOK) == 0) return null
    val pawnFiles = all.filter { it.value.type == PieceType.PAWN }.keys.map { it.file }.toSet()
    val rookFiles = pos.pieces(me).filter { it.value.type == PieceType.ROOK }.keys.map { it.file }.toSet()
    // 中间的列更有用，先看 d、e、c、f
    for (f in listOf(3, 4, 2, 5, 1, 6, 0, 7)) {
        if (f !in pawnFiles && f !in rookFiles) return "${'a' + f}"
    }
    return null
}

/** 引擎主线前 5 个半回合说成一句话。 */
private fun nextText(start: Position, line: List<String>): String? {
    if (line.size < 2) return null
    var pos = start
    val me = start.sideToMove
    val parts = ArrayList<String>(5)
    for ((i, uci) in line.take(5).withIndex()) {
        val m = runCatching { Move.parseUci(uci) }.getOrNull() ?: break
        if (!pos.isLegal(m)) break
        val san = pos.san(m)
        parts += when {
            i == 0 -> "你 $san"
            pos.sideToMove != me -> "它多半应 $san"
            else -> "你再 $san"
        }
        pos = pos.play(m)
    }
    if (parts.size < 2) return null
    return parts.joinToString("，") + "。"
}
