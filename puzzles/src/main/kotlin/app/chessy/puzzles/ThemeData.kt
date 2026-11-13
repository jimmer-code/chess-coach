package app.chessy.puzzles

import app.chessy.core.Color
import app.chessy.core.Position
import app.chessy.openings.OpeningBook
import java.util.Collections

/** Themes 的实现：主题表（classpath puzzles/themes.tsv）、任务文字、分类表。 */
internal object ThemeData {

    /** themes.tsv 的内容，懒加载（by lazy 默认是线程安全的 SYNCHRONIZED 模式）。 */
    private val table: Map<String, ThemeInfo> by lazy { loadTable() }

    /** openingFamilyZh 的结果缓存；OpeningBook.familyZh 查不到时缓存回退的英文名。 */
    private val familyZhCache = Collections.synchronizedMap(mutableMapOf<String, String>())

    /** Lichess 大类名和开局库对不上的（开局库里叫 Petrov's Defense）。 */
    private val FAMILY_ALIASES = mapOf("Russian_Game" to "俄罗斯防御（彼得罗夫防御）")

    /** 解完后不显示的元标签（长度、来源、胜负结果、阶段）。 */
    private val META = setOf(
        "short", "long", "veryLong", "oneMove", "master", "masterVsMaster", "superGM",
        "crushing", "advantage", "equality", "opening", "middlegame", "endgame",
    )

    /** 界面分类表（T-16 任务给定；每个阶段第一项是混合，themes 为空集）。 */
    private val CATEGORIES = listOf(
        PuzzleCategory("open-mix", PuzzlePhase.OPENING, "混合", "mix", emptySet()),
        PuzzleCategory("mid-mix", PuzzlePhase.MIDDLEGAME, "混合", "mix", emptySet()),
        PuzzleCategory("mid-mate", PuzzlePhase.MIDDLEGAME, "杀王", "checkmate",
            setOf("mate", "mateIn1", "mateIn2", "mateIn3", "mateIn4", "mateIn5")),
        PuzzleCategory("mid-mate1", PuzzlePhase.MIDDLEGAME, "一步杀", "mate in 1",
            setOf("mateIn1")),
        PuzzleCategory("mid-mate2", PuzzlePhase.MIDDLEGAME, "两步杀", "mate in 2",
            setOf("mateIn2")),
        PuzzleCategory("mid-backrank", PuzzlePhase.MIDDLEGAME, "底线杀", "back rank mate",
            setOf("backRankMate")),
        PuzzleCategory("mid-fork", PuzzlePhase.MIDDLEGAME, "双击", "fork", setOf("fork")),
        PuzzleCategory("mid-pin", PuzzlePhase.MIDDLEGAME, "牵制", "pin", setOf("pin")),
        PuzzleCategory("mid-skewer", PuzzlePhase.MIDDLEGAME, "串击", "skewer", setOf("skewer")),
        PuzzleCategory("mid-discovered", PuzzlePhase.MIDDLEGAME, "闪击和双将", "discovered attack",
            setOf("discoveredAttack", "discoveredCheck", "doubleCheck")),
        PuzzleCategory("mid-sacrifice", PuzzlePhase.MIDDLEGAME, "弃子", "sacrifice",
            setOf("sacrifice")),
        PuzzleCategory("mid-deflection", PuzzlePhase.MIDDLEGAME, "引离和引入", "deflection",
            setOf("deflection", "attraction", "capturingDefender", "clearance", "interference")),
        PuzzleCategory("mid-hanging", PuzzlePhase.MIDDLEGAME, "白送和被困的子", "hanging piece",
            setOf("hangingPiece", "trappedPiece")),
        PuzzleCategory("mid-quiet", PuzzlePhase.MIDDLEGAME, "安静的一步", "quiet move",
            setOf("quietMove", "intermezzo", "xRayAttack")),
        PuzzleCategory("mid-defense", PuzzlePhase.MIDDLEGAME, "防守", "defense",
            setOf("defensiveMove", "equality")),
        PuzzleCategory("end-mix", PuzzlePhase.ENDGAME, "混合", "mix", emptySet()),
        PuzzleCategory("end-pawn", PuzzlePhase.ENDGAME, "兵残局", "pawn endgame",
            setOf("pawnEndgame")),
        PuzzleCategory("end-rook", PuzzlePhase.ENDGAME, "车残局", "rook endgame",
            setOf("rookEndgame")),
        PuzzleCategory("end-queen", PuzzlePhase.ENDGAME, "后残局", "queen endgame",
            setOf("queenEndgame", "queenRookEndgame")),
        PuzzleCategory("end-minor", PuzzlePhase.ENDGAME, "象和马残局", "minor piece endgame",
            setOf("bishopEndgame", "knightEndgame")),
        PuzzleCategory("end-promotion", PuzzlePhase.ENDGAME, "升变", "promotion",
            setOf("promotion", "advancedPawn", "underPromotion")),
        PuzzleCategory("end-mate", PuzzlePhase.ENDGAME, "残局杀王", "endgame mate",
            setOf("mate")),
        PuzzleCategory("end-zugzwang", PuzzlePhase.ENDGAME, "逼着", "zugzwang",
            setOf("zugzwang")),
    )

    private fun loadTable(): Map<String, ThemeInfo> {
        val stream = ThemeData::class.java.getResourceAsStream("/puzzles/themes.tsv")
            ?: error("找不到主题表资源 /puzzles/themes.tsv")
        val map = LinkedHashMap<String, ThemeInfo>()
        stream.bufferedReader(Charsets.UTF_8).use { reader ->
            var headerSeen = false
            for (line in reader.lineSequence()) {
                if (line.isBlank() || line.startsWith("#")) continue
                if (!headerSeen) {
                    headerSeen = true
                    continue
                }
                val cols = line.split('\t')
                if (cols.size < 3) continue
                map[cols[0]] = ThemeInfo(cols[0], cols[1], cols[2])
            }
        }
        return map
    }

    fun info(key: String): ThemeInfo? = table[key]

    fun shown(puzzle: Puzzle): List<ThemeInfo> =
        puzzle.themes.asSequence().filter { it !in META }.mapNotNull { info(it) }.toList()

    fun goal(puzzle: Puzzle): String {
        // 解题方 = fen 轮走方的对面（fen 是对方走 moves[0] 之前的局面）
        val solver = Position.fromFen(puzzle.fen).sideToMove.opposite
        val who = if (solver == Color.WHITE) "白先" else "黑先"
        val t = puzzle.themes
        val task = when {
            "mateIn1" in t -> "找出一步杀"
            "mateIn2" in t -> "找出两步杀"
            "mateIn3" in t -> "找出三步杀"
            "mate" in t || "mateIn4" in t || "mateIn5" in t -> "找出将杀"
            "crushing" in t || "advantage" in t -> "找出赢的走法"
            "equality" in t -> "找出保住局面的走法"
            else -> "找出最好的一步"
        }
        return "$who · $task"
    }

    fun categories(phase: PuzzlePhase): List<PuzzleCategory> =
        CATEGORIES.filter { it.phase == phase }

    fun category(key: String): PuzzleCategory? = CATEGORIES.firstOrNull { it.key == key }

    /** tag 形如 "Italian_Game"；查不到时返回下划线换成空格的英文。 */
    fun openingFamilyZh(tag: String): String {
        val en = tag.replace('_', ' ')
        return familyZhCache.getOrPut(en) { OpeningBook.familyZh(en) ?: FAMILY_ALIASES[tag] ?: en }
    }
}
