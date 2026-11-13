package app.chessy.coach

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.PieceType
import app.chessy.core.Position
import app.chessy.core.Square

/*
 * 提示的"为什么"：在棋盘上一页一页讲。
 *   ① 这一步：箭头 + 被吃的子标出来；
 *   ② 你的目标：按阶段（开局 / 中局 / 残局）每个目标一页，棋盘上点亮相关的子和格；
 *   ③ 接下来：引擎主线一步一步摆到棋盘上。
 * 文字不用着法记号（SAN），一律说成"马 f3→d4，吃兵"，新手对着棋盘就能看懂。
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

/** 一步棋的大白话："马 f3→d4，吃兵"、"王车易位（王去 g1，车去 f1）"、"兵 e7→e8，升变成后，将军"。 */
internal fun moveWords(pos: Position, move: Move): String {
    val piece = pos.pieceAt(move.from) ?: return "${move.from.name}→${move.to.name}"
    if (pos.isCastle(move)) {
        val rookTo = if (move.to.file == 6) "f" else "d"
        val rank = move.to.rank + 1
        return "王车易位（王去 ${move.to.name}，车去 $rookTo$rank）"
    }
    val sb = StringBuilder("${zhName(piece.type)} ${move.from.name}→${move.to.name}")
    val captured = if (pos.isEnPassant(move)) PieceType.PAWN else pos.pieceAt(move.to)?.type
    if (captured != null) sb.append("，吃${zhName(captured)}")
    move.promotion?.let { sb.append("，升变成${zhName(it)}") }
    val after = pos.play(move)
    if (after.isCheckmate()) sb.append("，将杀") else if (after.isCheck()) sb.append("，将军")
    return sb.toString()
}

private val MOVE_NO = Regex("""(?<![a-h\d])\d+\s*\.(\s*\.\.)?\s*""")
private val PIECE_SAN = Regex("""([KQRBN])([a-h]?[1-8]?)x?([a-h][1-8])[+#]?""")
private val PAWN_CAP = Regex("""\b([a-h])x([a-h][1-8])[+#]?""")
private val PIECE_ZH = mapOf('K' to "王", 'Q' to "后", 'R' to "车", 'B' to "象", 'N' to "马")

/** 开局思路卡这类现成文字里的着法记号换成中文："2...d6" → "d6"，"Bc4" → "象到 c4"，"O-O" → "王车易位"。 */
internal fun plainify(text: String): String = text
    .replace("O-O-O", "长易位").replace("O-O", "王车易位").replace("0-0", "王车易位")
    .replace(MOVE_NO, "")
    .replace(PIECE_SAN) { "${PIECE_ZH[it.groupValues[1][0]]}到 ${it.groupValues[3]}" }
    .replace(PAWN_CAP) { "兵吃到 ${it.groupValues[2]}" }

private val SQUARE = Regex("""(?<![a-zA-Z])[a-h][1-8](?![0-9])""")

private data class Goal(val text: String, val marks: List<WalkMark> = emptyList())

private fun marks(kind: WalkMarkKind, vararg squares: String) = squares.map { WalkMark(it, kind) }

internal fun hintWalk(
    fen: String,
    line: List<String>,
    win: Double,
    mateIn: Int?,
    openingName: String?,
    openingIdeas: List<String>,
): HintWalk {
    val start = Position.fromFen(fen)
    val me = start.sideToMove
    val phase = phaseOf(start, openingName != null && openingIdeas.isNotEmpty())
    val facts = runCatching { Facts.of(fen) }.getOrDefault(emptyList())
    val legalLine = ArrayList<Move>(6)
    run {
        var p = start
        for (u in line.take(6)) {
            val m = runCatching { Move.parseUci(u) }.getOrNull() ?: break
            if (!p.isLegal(m)) break
            legalLine += m
            p = p.play(m)
        }
    }
    val best = legalLine.firstOrNull() ?: error("没有合法着法")
    val steps = ArrayList<WalkStep>(10)

    // ① 这一步
    var body = specific(start, phase, facts, legalLine, Hints.plan(fen, best.uci()).reason)
    if (mateIn != null && mateIn > 1) body += "照着走下去 $mateIn 步之内能将死。"
    val capturedSq = if (start.isEnPassant(best)) Square(best.to.index + if (me == Color.WHITE) -8 else 8).name
    else best.to.name.takeIf { start.pieceAt(best.to) != null }
    // "马 f3→d4，吃兵" + "吃掉没有保护的兵" 合成一句，不说两遍
    val words = moveWords(start, best)
    val firstText = if (body.startsWith("吃掉") && "，吃" in words) "${words.substringBefore("，吃")}，$body" else "$words。$body"
    steps += WalkStep(
        title = "这一步",
        text = firstText,
        fen = fen, lastMove = null,
        arrows = listOf(WalkArrow(best.from.name, best.to.name, mine = true)),
        marks = listOfNotNull(capturedSq?.let { WalkMark(it, WalkMarkKind.BAD) }),
    )

    // ② 目标
    val goals = ArrayList<Goal>(5)
    when {
        mateIn != null && mateIn > 0 -> Unit
        win >= 0.90 -> goals += Goal("你已经大优：别贪，走稳的，能换子就换，把优势带进简单的残局。")
        win <= 0.12 -> goals += Goal("形势很差：别急着认输，守住要害，换掉它的进攻子力，多设陷阱等它犯错。")
    }
    when (phase) {
        GamePhase.OPENING -> openingGoals(start, me, facts, openingName, openingIdeas, goals)
        GamePhase.MIDDLEGAME -> middleGoals(start, me, facts, goals)
        GamePhase.ENDGAME -> endGoals(start, me, facts, goals)
    }
    if (goals.isEmpty()) goals += Goal("局面平稳：找出你位置最差的那个子，把它调到更好的格子。")
    val phaseName = when (phase) {
        GamePhase.OPENING -> "开局"
        GamePhase.MIDDLEGAME -> "中局"
        GamePhase.ENDGAME -> "残局"
    }
    val shown = goals.take(3)
    shown.forEachIndexed { i, g ->
        steps += WalkStep(
            title = if (shown.size > 1) "${phaseName}目标 ${i + 1}/${shown.size}" else "${phaseName}目标",
            text = plainify(g.text),
            fen = fen, lastMove = null, arrows = emptyList(),
            // 没指定要亮哪些格时，把文字里提到的格子亮出来（例如开局思路里的 d6、e5）
            marks = g.marks.ifEmpty { SQUARE.findAll(g.text).map { WalkMark(it.value, WalkMarkKind.FOCUS) }.distinct().toList() },
        )
    }

    // ③ 接下来：从第 2 个半回合起一步步摆
    var pos = start.play(best)
    var last = best.uci()
    for (k in 1 until minOf(legalLine.size, 5)) {
        val m = legalLine[k]
        val mine = pos.sideToMove == me
        val words = moveWords(pos, m)
        val text = if (mine) {
            val r = runCatching { Hints.plan(pos.fen(), m.uci()).reason }.getOrNull()
            val why = r?.substringAfter("：", "")?.let(::plainify)?.takeIf { it.isNotBlank() && "调整" !in it }
            "你再走：$words。${why ?: ""}"
        } else {
            val why = runCatching { Explain.opponentMove(pos.fen(), m.uci(), me, 1).firstOrNull() }.getOrNull()
                ?.let(::plainify)?.takeIf { "走到了" !in it }
            "它多半会：$words。${why ?: ""}"
        }
        steps += WalkStep(
            title = "接下来 第 $k 步",
            text = text,
            fen = pos.fen(), lastMove = last,
            arrows = listOf(WalkArrow(m.from.name, m.to.name, mine)),
            marks = emptyList(),
        )
        last = m.uci()
        pos = pos.play(m)
    }
    if (steps.last().title.startsWith("接下来")) {
        steps += WalkStep(
            title = "几步之后",
            text = "照这样走下去就是这个局面。点 × 回到现在的棋盘，自己走一遍。",
            fen = pos.fen(), lastMove = last, arrows = emptyList(), marks = emptyList(),
        )
    }
    return HintWalk(phase, steps)
}

private fun openingGoals(pos: Position, me: Color, facts: List<Fact>, name: String?, ideas: List<String>, out: MutableList<Goal>) {
    ideas.firstOrNull()?.let { out += Goal("${name?.let { n -> "现在是$n，" } ?: ""}这个开局的思路：${it.trimEnd('。')}。") }
    val home = if (me == Color.WHITE) listOf("b1", "c1", "f1", "g1") else listOf("b8", "c8", "f8", "g8")
    val left = home.filter { sq ->
        val p = pos.pieceAt(Square.parse(sq))
        p != null && p.color == me && (p.type == PieceType.KNIGHT || p.type == PieceType.BISHOP)
    }
    val king = facts.firstOrNull { it.kind == FactKind.KING_SAFETY && it.side == me }?.detail
    if (left.isNotEmpty()) {
        val names = left.joinToString("、") { "$it 的${zhName(pos.pieceAt(Square.parse(it))!!.type)}" }
        out += Goal("先出子：$names 还没出动（棋盘上亮着的），开局要尽快把马和象调出来。", marks(WalkMarkKind.FOCUS, *left.toTypedArray()))
    }
    if (king == "can_castle" || king == "center_open") {
        val k = pos.kingSquare(me).name
        val g = if (me == Color.WHITE) "g1" else "g8"
        out += Goal("尽快王车易位：王从 $k 躲到 $g 那边，车也顺便出来。中间的王最容易挨打。",
            marks(WalkMarkKind.FOCUS, k) + marks(WalkMarkKind.GOOD, g))
    }
    val center = facts.firstOrNull { it.kind == FactKind.CENTER && it.side == me }?.value ?: 0
    val oppCenter = facts.firstOrNull { it.kind == FactKind.CENTER && it.side == me.opposite }?.value ?: 0
    if (center < oppCenter) {
        out += Goal("多抢中心：亮着的这四格是棋盘最重要的地方，用兵和子盯住它们。",
            marks(WalkMarkKind.GOOD, "d4", "e4", "d5", "e5"))
    }
    val queenHome = if (me == Color.WHITE) "d1" else "d8"
    val queen = pos.pieces(me).entries.firstOrNull { it.value.type == PieceType.QUEEN }?.key?.name
    if (left.size >= 2 && queen != null && queen != queenHome) {
        out += Goal("后别太早出来乱跑：它出子的时候顺便赶你的后，你就白丢步数。", marks(WalkMarkKind.BAD, queen))
    }
    if (left.isEmpty() && king == "castled") {
        out += Goal("子出得差不多了，王也安全：准备进中局，把车连起来，放到要打开的线上。")
    }
}

private fun middleGoals(pos: Position, me: Color, facts: List<Fact>, out: MutableList<Goal>) {
    val opp = me.opposite
    val mat = facts.firstOrNull { it.kind == FactKind.MATERIAL }
    if (mat != null && mat.value >= 2) {
        out += Goal(
            if (mat.side == me) "你多 ${mat.value} 分子力：多换子（尤其换后），局面越简单越好赢。"
            else "你少 ${mat.value} 分子力：别换子，让局面复杂，找它的王和弱兵制造机会。",
        )
    }
    val myKing = facts.firstOrNull { it.kind == FactKind.KING_SAFETY && it.side == me }?.detail
    val oppKing = facts.firstOrNull { it.kind == FactKind.KING_SAFETY && it.side == opp }?.detail
    if (myKing == "center_open") {
        out += Goal("你的王还在中间、中线开着：先易位或把王挪安全。", marks(WalkMarkKind.BAD, pos.kingSquare(me).name))
    }
    if (oppKing == "center_open") {
        out += Goal("它的王还困在中间：打开中线，用车和后去攻它的王。", marks(WalkMarkKind.FOCUS, pos.kingSquare(opp).name))
    } else if (oppKing == "can_castle" && myKing == "castled") {
        out += Goal("它还没易位：抓紧出子，在中线上施压，别让它舒服地易位。", marks(WalkMarkKind.FOCUS, pos.kingSquare(opp).name))
    }
    openFile(pos, me)?.let { f ->
        val col = (1..8).map { "$f$it" }
        out += Goal("$f 线上一个兵都没有（亮着的这一列）：把车放上去，以后沿线打进它的阵地。", marks(WalkMarkKind.GOOD, *col.toTypedArray()))
    }
    facts.firstOrNull { it.kind == FactKind.PAWN_STRUCTURE && it.side == opp && it.detail.startsWith("isolated") }?.let {
        val sq = it.squares.first()
        out += Goal("它 $sq 的兵是孤兵：两边没有兵保护它，用子盯住慢慢吃。", marks(WalkMarkKind.FOCUS, sq))
    }
    facts.firstOrNull { it.kind == FactKind.PAWN_STRUCTURE && it.side == me && it.detail.startsWith("passed") }?.let {
        val sq = it.squares.first()
        out += Goal("你 $sq 的兵是通路兵（前面没有它的兵挡）：先护好，换子以后它就是赢棋的本钱。", marks(WalkMarkKind.GOOD, sq))
    }
    if (out.size < 2) {
        out += Goal("中局的套路：先保证自己没有挂着的子，再找它最弱的地方（没保护的子、弱兵、不安全的王）集中兵力。")
    }
}

private fun endGoals(pos: Position, me: Color, facts: List<Fact>, out: MutableList<Goal>) {
    val opp = me.opposite
    val myKing = pos.kingSquare(me)
    val central = myKing.file in 2..5 && myKing.rank in 2..5
    if (!central) {
        out += Goal("残局里王是战斗力：把王走向中心（亮着的格子）、靠近兵，去帮忙推兵或吃兵。",
            marks(WalkMarkKind.FOCUS, myKing.name) + marks(WalkMarkKind.GOOD, "d4", "e4", "d5", "e5"))
    }
    val myPassed = facts.filter { it.kind == FactKind.PAWN_STRUCTURE && it.side == me && it.detail.startsWith("passed") }
    val oppPassed = facts.filter { it.kind == FactKind.PAWN_STRUCTURE && it.side == opp && it.detail.startsWith("passed") }
    myPassed.firstOrNull()?.let {
        val sq = Square.parse(it.squares.first())
        val queening = "${'a' + sq.file}${if (me == Color.WHITE) 8 else 1}"
        out += Goal("你 ${sq.name} 的兵是通路兵：一路推到 $queening 就能升变成后，用王和其他子护送。",
            marks(WalkMarkKind.FOCUS, sq.name) + marks(WalkMarkKind.GOOD, queening))
    }
    oppPassed.firstOrNull()?.let {
        val sq = Square.parse(it.squares.first())
        val front = Square(sq.index + if (opp == Color.WHITE) 8 else -8).name
        out += Goal("它 ${sq.name} 的兵是通路兵：先拦住它，最好用王挡在兵的正前方（$front）。",
            marks(WalkMarkKind.BAD, sq.name) + marks(WalkMarkKind.GOOD, front))
    }
    val myRooks = pos.pieces(me).filter { it.value.type == PieceType.ROOK }.keys.map { it.name }
    if (myRooks.isNotEmpty() && (myPassed.isNotEmpty() || oppPassed.isNotEmpty())) {
        out += Goal("车要放在通路兵的后面（不管是谁的兵）：车在后面，兵越往前走，车管的路越长。",
            marks(WalkMarkKind.FOCUS, *myRooks.toTypedArray()))
    }
    val mat = facts.firstOrNull { it.kind == FactKind.MATERIAL }
    if (mat != null && mat.value >= 2) {
        out += Goal(
            if (mat.side == me) "你多子：换子不换兵，把剩下的子换光，多出来的兵就能升变。"
            else "你少子：多换兵，兵越少越容易和棋；守和的关键是别让它的兵过来。",
        )
    }
    if (npm(pos, me) == 0 && npm(pos, opp) == 0) {
        out += Goal("纯兵残局看对王：两个王隔一格正对着时，不用走的一方占便宜，王要抢在兵前面的关键格。",
            marks(WalkMarkKind.FOCUS, myKing.name, pos.kingSquare(opp).name))
    }
}

/** 模板里最笼统的两种说法（"推兵，多占一点空间""调整 X 的位置"）换成具体的：通路兵、残局的王、为下一步做准备。返回不带着法的那半句。 */
private fun specific(pos: Position, phase: GamePhase, facts: List<Fact>, line: List<Move>, reason: String): String {
    val body = plainify(reason.substringAfter("：", reason))
    val generic = reason.endsWith("推兵，多占一点空间。") || reason.contains("：调整") ||
        (phase == GamePhase.ENDGAME && reason.contains("把王挪进角落"))
    if (!generic) return body
    val m = line.first()
    val piece = pos.pieceAt(m.from) ?: return body
    val me = pos.sideToMove
    if (piece.type == PieceType.PAWN && facts.any {
            it.kind == FactKind.PAWN_STRUCTURE && it.side == me && it.detail.startsWith("passed") && m.from.name in it.squares
        }) return "推通路兵，离升变又近一步。"
    if (phase == GamePhase.ENDGAME && piece.type == PieceType.KING) {
        val forward = if (me == Color.WHITE) m.to.rank > m.from.rank else m.to.rank < m.from.rank
        return if (forward) "残局王要主动，把王顶上去，给兵开路、去吃它的兵。" else "把王挪到更好的格子，守住要害。"
    }
    if (line.size >= 3) {
        val p2 = pos.play(m).play(line[1])
        return "先走这步，为下一步（${moveWords(p2, line[2])}）做准备。"
    }
    return body
}

/** 有一列上双方都没有兵、而且我方的车还没在那一列。 */
private fun openFile(pos: Position, me: Color): String? {
    if (count(pos, me, PieceType.ROOK) == 0) return null
    val all = pos.pieces(Color.WHITE) + pos.pieces(Color.BLACK)
    val pawnFiles = all.filter { it.value.type == PieceType.PAWN }.keys.map { it.file }.toSet()
    val rookFiles = pos.pieces(me).filter { it.value.type == PieceType.ROOK }.keys.map { it.file }.toSet()
    for (f in listOf(3, 4, 2, 5, 1, 6, 0, 7)) {
        if (f !in pawnFiles && f !in rookFiles) return "${'a' + f}"
    }
    return null
}
