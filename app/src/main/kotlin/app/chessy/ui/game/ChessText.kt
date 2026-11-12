package app.chessy.ui.game

import app.chessy.core.Color
import app.chessy.core.EndReason
import app.chessy.core.GameResult
import app.chessy.game.eloLevelName

/**
 * 把 SAN 翻成初学者能读的中文：王后车象马兵、吃、将军、易位、升变。
 * 例：Nf3 → "马走到 f3"；Bxc6+ → "象吃掉 c6，将军"；O-O → "短易位"；e8=Q → "兵升变为后"。
 */
fun translateSan(san: String): String {
    val raw = san.trim()
    if (raw.isEmpty()) return raw
    val suffix = when {
        raw.endsWith("#") -> "，将杀"
        raw.endsWith("+") -> "，将军"
        raw.endsWith("++") -> "，将军"
        else -> ""
    }
    var body = raw.trimEnd('+', '#', '!', '?')
    if (body.startsWith("O-O-O")) return "长易位$suffix"
    if (body.startsWith("O-O")) return "短易位$suffix"

    val promotion = if (body.contains('=')) body.substringAfter('=').firstOrNull() else null
    if (promotion != null) body = body.substringBefore('=')
    val piece = when (body.firstOrNull()) {
        'K' -> "王"
        'Q' -> "后"
        'R' -> "车"
        'B' -> "象"
        'N' -> "马"
        else -> "兵"
    }
    val capture = body.contains('x')
    // 目的格是最后两个"看起来像格子"的字符（前面的字母是棋子 / 消歧义 / 吃子标记）
    val destination = destinationSquare(body)
    val promoText = promotion?.let { "，升变为${pieceName(it)}" } ?: ""
    val verb = if (capture) "吃掉" else "走到"
    return if (destination != null) "$piece$verb $destination$promoText$suffix" else "$raw$suffix"
}

private fun destinationSquare(body: String): String? {
    if (body.length < 2) return null
    val rank = body.last()
    val file = body[body.length - 2]
    if (file !in 'a'..'h' || rank !in '1'..'8') return null
    return "$file$rank"
}

private fun pieceName(letter: Char): String = when (letter) {
    'K' -> "王"
    'Q' -> "后"
    'R' -> "车"
    'B' -> "象"
    'N' -> "马"
    else -> "兵"
}

/** 结果标题（从人这一侧看）。 */
fun resultTitle(result: GameResult, humanColor: Color, opponentName: String): String = when (result) {
    GameResult.ONGOING -> ""
    GameResult.DRAW -> "和棋"
    GameResult.WHITE_WINS -> if (humanColor == Color.WHITE) "你赢了！" else "${opponentName}赢了"
    GameResult.BLACK_WINS -> if (humanColor == Color.BLACK) "你赢了！" else "${opponentName}赢了"
}

/** 结束原因的中文。 */
fun endReasonText(reason: EndReason): String = when (reason) {
    EndReason.NONE -> ""
    EndReason.CHECKMATE -> "将杀"
    EndReason.STALEMATE -> "逼和"
    EndReason.INSUFFICIENT_MATERIAL -> "子力不足"
    EndReason.FIFTY_MOVES -> "50 步规则"
    EndReason.THREEFOLD_REPETITION -> "三次重复"
    EndReason.RESIGNATION -> "认输"
    EndReason.DRAW_AGREED -> "协议和棋"
    EndReason.TIMEOUT -> "超时"
}

/** 8 个难度档位对应的起始分数。 */
val EloLevels: List<Int> = listOf(800, 1000, 1200, 1400, 1600, 1800, 2000, 2200)

/** 档位名字直接用约定里的 [eloLevelName]，这里只补一句初学者能懂的描述。 */
fun eloDescription(elo: Int): String = when (elo) {
    800 -> "刚学会走子"
    1000 -> "会基本战术"
    1200 -> "俱乐部新手"
    1400 -> "常下，有套路"
    1600 -> "俱乐部中坚"
    1800 -> "强手，很少失误"
    2000 -> "准大师"
    else -> "比赛级"
}

fun eloTitle(elo: Int): String = "$elo 分 · ${eloLevelName(elo)}"

/** 自适应对手分：玩家分 + 100，四舍五入到 50，夹在 800～2200。 */
fun adaptiveElo(rating: Int): Int = (((rating + 100 + 25) / 50) * 50).coerceIn(800, 2200)
