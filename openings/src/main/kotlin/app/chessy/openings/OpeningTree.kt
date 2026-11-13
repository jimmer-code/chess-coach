package app.chessy.openings

import app.chessy.core.Color
import app.chessy.core.Move
import app.chessy.core.Position
import java.util.concurrent.atomic.AtomicReference

/** 一条可练习的开局路线。id 使用目标局面键，因而对移形换位保持稳定。 */
data class OpeningLine(
    val id: String,
    val nameZh: String,
    val eco: String,
    val familyZh: String,
    val moves: List<String>,
    val side: Color,
    val card: IdeaCard,
    /** Lichess 开局大类 id（如 italian-game），用来分组和排序。 */
    val familyId: String = "",
    val nameEn: String = "",
    /** 去掉大类前缀的短名：大类主线是"主线"，变例是"平静着法"这类。 */
    val shortZh: String = nameZh,
    /** 在 ideas.json 里的顺序（同一大类内主线在前）。 */
    val cardOrder: Int = 0,
)

/** 开局树的一个局面节点。子节点按 UCI 着法索引。 */
data class OpeningNode(
    val positionKey: String,
    val children: Map<String, String>,
)

/** 目标路线之后的局面子树。keys 包含目标局面本身。 */
data class OpeningSubtree(
    val keys: Set<String>,
    val children: Map<String, Map<String, String>>,
)

/**
 * 从 openings.json 的完整着法列表构造的前缀树。
 * 资源解析只发生一次，所有公开查询都是只读的，因此可在控制器和 JVM 测试中共享。
 */
class OpeningTree private constructor(state: State) {
    private val nodes: Map<String, OpeningNode> = state.nodes
    private val lines: List<OpeningLine> = state.lines
    private val subtrees: Map<String, OpeningSubtree> = state.subtrees

    constructor() : this(loadState())

    fun node(positionKey: String): OpeningNode? = nodes[positionKey]

    fun children(positionKey: String): Map<String, String> = nodes[positionKey]?.children.orEmpty()

    fun child(positionKey: String, uci: String): String? = nodes[positionKey]?.children?.get(uci)

    fun lines(): List<OpeningLine> = lines

    fun line(id: String): OpeningLine? = lines.firstOrNull { it.id == id }

    fun subtree(line: OpeningLine): OpeningSubtree = subtrees[line.id] ?: OpeningSubtree(emptySet(), emptyMap())

    fun subtree(id: String): OpeningSubtree = subtrees[id] ?: OpeningSubtree(emptySet(), emptyMap())

    /** 根节点的标准局面键。 */
    val rootKey: String = key(Position.START)

    companion object {
        private val cached = AtomicReference<OpeningTree?>(null)

        fun load(): OpeningTree {
            cached.get()?.let { return it }
            synchronized(this) {
                cached.get()?.let { return it }
                return OpeningTree().also { cached.set(it) }
            }
        }

        internal fun resetForTests() {
            cached.set(null)
        }

        private data class State(
            val nodes: Map<String, OpeningNode>,
            val lines: List<OpeningLine>,
            val subtrees: Map<String, OpeningSubtree>,
        )

        private fun loadState(): State {
            val raw = Json.parse(readResource("/openings/openings.json")) as Map<*, *>
            val names = raw["names"] as List<*>
            val positions = raw["positions"] as List<*>
            val families = (raw["families"] as List<*>).associate { item ->
                val f = item as Map<*, *>
                f["id"] as String to (f["zh"] as String)
            }
            val ideasRaw = Json.parse(readResource("/openings/ideas.json")) as Map<*, *>
            val cards = (ideasRaw["cards"] as List<*>).associate { item ->
                val c = item as Map<*, *>
                c["key"] as String to IdeaCard(
                    summary = c["summary"] as String,
                    ideas = (c["ideas"] as List<*>).map { (it as Map<*, *>) ["text"] as String },
                    traps = (c["traps"] as List<*>).map { (it as Map<*, *>) ["text"] as String },
                    sources = (c["sources"] as List<*>).map { it as String },
                )
            }

            val edges = LinkedHashMap<String, LinkedHashMap<String, String>>()
            val paths = LinkedHashMap<String, List<String>>()
            // 每条线的局面键只算一次（原来每条路线都把 3865 条线重算一遍，手机冷启动要好几秒）
            val allPaths = ArrayList<Pair<List<String>, List<String>>>()
            val prefixKeys = HashMap<String, Pair<Position, String>>()
            val positionById = HashMap<String, List<*>>()
            for (rawPosition in positions) {
                val p = rawPosition as List<*>
                positionById.putIfAbsent(p[0] as String, p)
                val moves = (p[2] as String).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                val keys = pathKeys(moves, prefixKeys) ?: continue
                paths.putIfAbsent(p[0] as String, moves)
                allPaths += moves to keys
                for (i in moves.indices) {
                    edges.getOrPut(keys[i]) { LinkedHashMap() }[moves[i]] = keys[i + 1]
                }
                edges.getOrPut(keys.last()) { LinkedHashMap() }
            }
            val nodes = edges.mapValues { (k, v) -> OpeningNode(k, v.toMap()) }

            val lines = cards.entries.mapIndexedNotNull { index, (key, card) ->
                val moves = paths[key] ?: return@mapIndexedNotNull null
                val pos = positionById[key] ?: return@mapIndexedNotNull null
                val name = names[(pos[1] as Number).toInt()] as Map<*, *>
                val family = name["fam"] as String
                val nameZh = name["zh"] as String
                OpeningLine(
                    id = key,
                    nameZh = name["zh"] as String,
                    eco = name["eco"] as String,
                    familyZh = families[family] ?: name["zh"] as String,
                    moves = moves,
                    side = if (moves.size % 2 == 1) Color.WHITE else Color.BLACK,
                    card = card,
                    familyId = family,
                    nameEn = name["en"] as? String ?: "",
                    shortZh = shortName(nameZh),
                    cardOrder = index,
                )
            }.let(OpeningCatalog::sort)

            val lineIds = lines.mapTo(HashSet()) { it.id }
            val subKeys = HashMap<String, LinkedHashSet<String>>()
            val subChildren = HashMap<String, LinkedHashMap<String, LinkedHashMap<String, String>>>()
            for ((moves, path) in allPaths) {
                for ((start, k) in path.withIndex()) {
                    if (k !in lineIds) continue
                    val keys = subKeys.getOrPut(k) { LinkedHashSet() }
                    val childMap = subChildren.getOrPut(k) { LinkedHashMap() }
                    for (i in start until path.lastIndex) {
                        keys += path[i]
                        childMap.getOrPut(path[i]) { LinkedHashMap() }[moves[i]] = path[i + 1]
                    }
                    keys += path.last()
                }
            }
            val subtrees = lines.associate { line ->
                line.id to OpeningSubtree(
                    subKeys[line.id].orEmpty(),
                    subChildren[line.id].orEmpty().mapValues { it.value.toMap() },
                )
            }
            return State(nodes, lines, subtrees)
        }

        /** "意大利开局：双马防御，炸肝攻击" → "双马防御，炸肝攻击"；没有冒号的是大类主线。 */
        private fun shortName(nameZh: String): String {
            val i = nameZh.indexOf('：')
            return if (i < 0) "主线" else nameZh.substring(i + 1).trim()
        }

        private fun pathKeys(moves: List<String>, cache: MutableMap<String, Pair<Position, String>>): List<String>? {
            val result = ArrayList<String>(moves.size + 1)
            var pos = Position.START
            result += cache.getOrPut("") { pos to key(pos) }.second
            val prefix = StringBuilder()
            return try {
                for (uci in moves) {
                    if (prefix.isNotEmpty()) prefix.append(' ')
                    prefix.append(uci)
                    val hit = cache.getOrPut(prefix.toString()) {
                        val next = pos.play(Move.parseUci(uci))
                        next to key(next)
                    }
                    pos = hit.first
                    result += hit.second
                }
                result
            } catch (_: Exception) {
                null
            }
        }

        private fun key(position: Position): String = position.fen().split(' ').take(4).joinToString(" ")

        private fun readResource(path: String): String {
            val stream = OpeningTree::class.java.getResourceAsStream(path)
                ?: error("找不到开局资源 $path")
            return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
    }
}
