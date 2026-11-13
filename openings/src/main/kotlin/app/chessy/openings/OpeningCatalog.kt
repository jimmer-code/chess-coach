package app.chessy.openings

/**
 * 路线训练的排列：按"业余棋手里有多常见、新手好不好上手"排大类，大类内短的（更基础的）在前。
 *
 * 顺序参考 Lichess 1200～1800 分段的开局使用频率，再按新手价值手调（2026-11-13，Jimmy：
 * "热门的、适合新手的、重点的普遍的放在前面"）。几个同源大类合成一组（王翼弃兵 / 接受 / 拒绝）。
 */
object OpeningCatalog {

    data class Group(
        val id: String,
        val titleZh: String,
        /** 一句话说明这组开局是什么，给新手看。 */
        val blurb: String,
        val families: List<String>,
    )

    val GROUPS: List<Group> = listOf(
        Group("italian", "意大利开局", "1.e4 e5 2.Nf3 Nc6 3.Bc4，象瞄 f7，新手第一课", listOf("italian-game")),
        Group("london", "伦敦体系", "1.d4 配 Bf4，几乎不管对方怎么走都一个摆法", listOf("london-system")),
        Group("sicilian", "西西里防御", "1.e4 c5，执黑最流行的反击", listOf("sicilian-defense")),
        Group("queens-gambit", "后翼弃兵", "1.d4 d5 2.c4，争中心的经典", listOf("queen-s-gambit", "queen-s-gambit-declined", "queen-s-gambit-accepted")),
        Group("french", "法兰西防御", "1.e4 e6，稳固的兵链", listOf("french-defense")),
        Group("caro-kann", "卡罗-康防御", "1.e4 c6，执黑最稳的选择之一", listOf("caro-kann-defense")),
        Group("ruy-lopez", "西班牙开局", "1.e4 e5 2.Nf3 Nc6 3.Bb5，大师最爱", listOf("ruy-lopez")),
        Group("scandinavian", "斯堪的纳维亚防御", "1.e4 d5，马上换掉中心兵，好记", listOf("scandinavian-defense")),
        Group("kings-pawn", "早出后攻击", "1.e4 e5 2.Qh5，新手局里天天见，练完知道它想干什么", listOf("king-s-pawn-game")),
        Group("scotch", "苏格兰开局", "1.e4 e5 2.Nf3 Nc6 3.d4，直接打开中心", listOf("scotch-game")),
        Group("vienna", "维也纳开局", "1.e4 e5 2.Nc3，可以接 f4 进攻", listOf("vienna-game")),
        Group("four-knights", "四马开局", "双方四个马先出，规规矩矩", listOf("four-knights-game")),
        Group("petrov", "俄罗斯防御", "1.e4 e5 2.Nf3 Nf6，对称反击", listOf("petrov-s-defense")),
        Group("bishops", "象开局", "1.e4 e5 2.Bc4", listOf("bishop-s-opening")),
        Group("slav", "斯拉夫防御", "后翼弃兵里用 c6 撑住 d5", listOf("slav-defense", "semi-slav-defense")),
        Group("kings-indian", "古印度防御", "让白方占中心，再从王翼反扑", listOf("king-s-indian-defense")),
        Group("english", "英国式开局", "1.c4，从侧翼控中心", listOf("english-opening")),
        Group("kings-gambit", "王翼弃兵", "1.e4 e5 2.f4，弃兵抢攻", listOf("king-s-gambit", "king-s-gambit-accepted", "king-s-gambit-declined")),
        Group("philidor", "菲利多尔防御", "1.e4 e5 2.Nf3 d6，用兵护 e5", listOf("philidor-defense")),
        Group("pirc", "皮尔茨防御", "1.e4 d6，后发制人", listOf("pirc-defense")),
        Group("modern", "现代防御", "1.e4 g6，先堡垒再反击", listOf("modern-defense")),
        Group("alekhine", "阿廖欣防御", "1.e4 Nf6，引诱白兵前进", listOf("alekhine-defense")),
        Group("nimzo", "尼姆佐-印度防御", "Bb4 牵制 c3 马", listOf("nimzo-indian-defense")),
        Group("catalan", "加泰罗尼亚开局", "d4 + c4 + g3，象在长斜线", listOf("catalan-opening")),
        Group("reti", "列蒂开局", "1.Nf3，灵活的侧翼开局", listOf("reti-opening")),
        Group("grunfeld", "格林菲尔德防御", "让白方建中心，再用子力攻击它", listOf("grunfeld-defense")),
        Group("dutch", "荷兰防御", "1.d4 f5，抢 e4 格", listOf("dutch-defense")),
        Group("benoni", "别诺尼防御", "1.d4 Nf6 2.c4 c5，不平衡的兵形", listOf("benoni-defense")),
        Group("englund", "恩格伦德弃兵", "1.d4 e5，有陷阱的冷门弃兵", listOf("englund-gambit")),
    )

    /**
     * 新手先练：白方三个最常见的开局 + 黑方对 1.e4 / 1.d4 的稳妥应法 + 西西里。
     * 用英文名定位（ideas.json 的局面键太长，英文名不会变）。
     */
    val BEGINNER_PICKS: List<String> = listOf(
        "Italian Game",
        "London System",
        "Italian Game: Giuoco Piano",
        "Queen's Gambit",
        "Caro-Kann Defense",
        "Queen's Gambit Declined",
        "Sicilian Defense",
        "Scandinavian Defense",
    )

    private val groupRank: Map<String, Int> = GROUPS.withIndex()
        .flatMap { (i, g) -> g.families.map { it to i } }.toMap()

    fun groupOf(line: OpeningLine): Group? = groupRank[line.familyId]?.let { GROUPS[it] }

    /** 按组的顺序 → 同组内大类顺序 → 着法数 → ideas.json 顺序。没登记的大类排最后。 */
    fun sort(lines: List<OpeningLine>): List<OpeningLine> {
        val familyRank: Map<String, Int> = GROUPS.flatMap { it.families }.withIndex().associate { (i, f) -> f to i }
        return lines.sortedWith(
            compareBy<OpeningLine> { groupRank[it.familyId] ?: Int.MAX_VALUE }
                .thenBy { familyRank[it.familyId] ?: Int.MAX_VALUE }
                .thenBy { it.moves.size }
                .thenBy { it.cardOrder },
        )
    }

    /** 列表里的短名：组内主线叫"主线"；同组里别的大类（如王翼弃兵接受）用全名。 */
    fun displayName(line: OpeningLine): String {
        val group = groupOf(line) ?: return line.nameZh
        return if (group.families.firstOrNull() == line.familyId) line.shortZh else line.nameZh
    }

    fun isBeginnerPick(line: OpeningLine): Boolean = line.nameEn in BEGINNER_PICKS

    fun beginnerRank(line: OpeningLine): Int = BEGINNER_PICKS.indexOf(line.nameEn).let { if (it < 0) Int.MAX_VALUE else it }
}
