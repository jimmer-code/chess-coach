package app.chessy.openings

import java.util.concurrent.atomic.AtomicReference

/**
 * 一个已命名开局的静态信息。
 *
 * [positionKey] 是局面键（FEN 前四段，吃过路兵格只在合法时才写），与 `:core-chess` 的约定一致。
 * [variationZh] 只在有变例时非空，例如 "双马防御，炸肝攻击"；大类本身为 null。
 */
data class OpeningInfo(
    val eco: String,
    val nameEn: String,
    val nameZh: String,
    val familyZh: String,
    val variationZh: String?,
    val positionKey: String,
    val hasIdeaCard: Boolean,
)

/** 开局思路卡。内容由 `tools/openings/build.py` 生成并校验过着法合法性。 */
data class IdeaCard(
    val summary: String,
    val ideas: List<String>,
    val traps: List<String>,
    val sources: List<String>,
)

/**
 * 开局库：按局面键查名字，按走过的局面序列识别当前开局。
 *
 * 数据来自 Lichess chess-openings（CC0），生成脚本见 `tools/openings/build.py`。
 * 识别完全按局面，所以移形换位（transposition）也能认出来。
 */
object OpeningBook {

    private val state = AtomicReference<State?>(null)

    /** 从 classpath 资源懒加载；线程安全，重复调用不会重复解析。 */
    fun load() {
        if (state.get() != null) return
        synchronized(this) {
            if (state.get() != null) return
            state.set(parse())
        }
    }

    /** 按局面键查开局；不在开局库里返回 null。 */
    fun lookup(positionKey: String): OpeningInfo? {
        load()
        return state.get()!!.entries[positionKey]
    }

    /**
     * 给一局棋从开始到现在每一步的局面键，返回最深的已命名局面以及它的步数。
     *
     * 约定：序列第 0 项是起始局面（通常是初始局面）。返回值是匹配局面在序列里的下标，
     * 也就是从起始局面起已经走过的半回合数（ply）；界面显示回合数时除以 2 即可。
     * 一个都没匹配上返回 null。
     */
    fun identify(positionKeys: List<String>): Pair<OpeningInfo, Int>? {
        load()
        val entries = state.get()!!.entries
        for (index in positionKeys.indices.reversed()) {
            val info = entries[positionKeys[index]] ?: continue
            return info to index
        }
        return null
    }

    /**
     * 取思路卡：先找这个局面自己的卡；没有就退回同一大类的卡（优先大类本身的卡）；
     * 大类也没有卡时返回 null。
     */
    fun ideaCard(info: OpeningInfo): IdeaCard? {
        load()
        val snapshot = state.get()!!
        snapshot.cards[info.positionKey]?.let { return it }
        val familyId = snapshot.familyOf[info.positionKey] ?: return null
        val fallbackKey = snapshot.familyCards[familyId] ?: return null
        return snapshot.cards[fallbackKey]
    }

    /** 仅供单元测试：清掉已加载的数据，便于测冷启动耗时。 */
    internal fun resetForTests() {
        state.set(null)
    }

    private class State(
        val entries: Map<String, OpeningInfo>,
        /** 局面键 -> 大类 id，用于思路卡回退。 */
        val familyOf: Map<String, String>,
        val cards: Map<String, IdeaCard>,
        /** 大类 id -> 该大类回退用的思路卡局面键。 */
        val familyCards: Map<String, String>,
    )

    private fun parse(): State {
        val openings = Json.parse(readResource(OPENINGS_RESOURCE)) as Map<*, *>
        val families = (openings["families"] as List<*>).associate { raw ->
            val family = raw as Map<*, *>
            family["id"] as String to family["zh"] as String
        }
        val names = (openings["names"] as List<*>).map { it as Map<*, *> }
        val positions = openings["positions"] as List<*>

        val ideas = Json.parse(readResource(IDEAS_RESOURCE)) as Map<*, *>
        val cards = LinkedHashMap<String, IdeaCard>()
        for (raw in ideas["cards"] as List<*>) {
            val card = raw as Map<*, *>
            cards[card["key"] as String] = IdeaCard(
                summary = card["summary"] as String,
                ideas = (card["ideas"] as List<*>).map { (it as Map<*, *>)["text"] as String },
                traps = (card["traps"] as List<*>).map { (it as Map<*, *>)["text"] as String },
                sources = (card["sources"] as List<*>).map { it as String },
            )
        }
        val familyCards = LinkedHashMap<String, String>()
        for ((familyId, key) in (ideas["familyCards"] as Map<*, *>)) {
            familyCards[familyId as String] = key as String
        }

        val entries = LinkedHashMap<String, OpeningInfo>(positions.size * 2)
        val familyOf = LinkedHashMap<String, String>(positions.size * 2)
        for (raw in positions) {
            val position = raw as List<*>
            val key = position[0] as String
            val name = names[(position[1] as Number).toInt()]
            val familyId = name["fam"] as String
            entries[key] = OpeningInfo(
                eco = name["eco"] as String,
                nameEn = name["en"] as String,
                nameZh = name["zh"] as String,
                familyZh = families[familyId] ?: (name["en"] as String),
                variationZh = name["var"] as String?,
                positionKey = key,
                hasIdeaCard = cards.containsKey(key),
            )
            familyOf[key] = familyId
        }
        return State(entries, familyOf, cards, familyCards)
    }

    private fun readResource(path: String): String {
        val stream = OpeningBook::class.java.getResourceAsStream(path)
            ?: error("找不到开局资源 $path（检查 openings/src/main/resources 是否打包）")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private const val OPENINGS_RESOURCE = "/openings/openings.json"
    private const val IDEAS_RESOURCE = "/openings/ideas.json"

    /**
     * 按开局大类的英文名（如 "Italian Game"）查中文名；查不到返回 null。
     * 局面表里大多数大类有"大类本身"的条目可直接命中；没有的（如某些拒绝弃兵的应着）
     * 回到 openings.json 的 families 表再查一次。
     */
    fun familyZh(enName: String): String? {
        load()
        // Lichess 的 OpeningTags 去掉了撇号等符号（"Queens Pawn Game"），只比字母和数字。
        val want = normName(enName)
        for (info in state.get()!!.entries.values) {
            if (info.variationZh == null && normName(info.nameEn) == want) return info.familyZh
        }
        val openings = Json.parse(readResource(OPENINGS_RESOURCE)) as Map<*, *>
        for (raw in openings["families"] as List<*>) {
            val family = raw as Map<*, *>
            if (normName(family["en"] as String) == want) return family["zh"] as String
        }
        return null
    }

    private fun normName(s: String): String = s.filter { it.isLetterOrDigit() }.lowercase()
}
