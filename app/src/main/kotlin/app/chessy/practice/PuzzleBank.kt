package app.chessy.practice

import app.chessy.puzzles.Puzzle
import app.chessy.puzzles.PuzzlePhase

/**
 * 选题过滤器（表结构见 tools/puzzles/README.md）：
 * - [family] 非空 = 开局大类题，必须 `family = ? AND phase = 0`
 *   （中局、残局题也带 OpeningTags，不限制阶段会混进来）；
 * - 否则 [themes] 为空集 = 该阶段全部题（混合），非空 = puzzle_themes 命中任一主题且阶段相符。
 */
data class PickFilter(
    val phase: PuzzlePhase,
    val themes: Set<String> = emptySet(),
    val family: String? = null,
)

/**
 * 题库的读取抽象（生产 = [SqlitePuzzleBank] 读 assets 里的只读 SQLite；测试 = 内存假实现）。
 * 所有方法都是 suspend，实现方自己切到 IO 线程。
 */
interface PuzzleBank {
    /** 符合过滤条件的题数（首页"共 N 题"；静态值，调用方缓存）。 */
    suspend fun count(filter: PickFilter): Int

    /** 开局阶段（phase = 0）题数前 [limit] 的大类：family → 题数，从多到少。 */
    suspend fun topOpeningFamilies(limit: Int): List<Pair<String, Int>>

    /** 题目分在 [ratingLo]..[ratingHi] 内、符合过滤条件且不在 [excludeIds] 里的题随机抽一道；没有返回 null。 */
    suspend fun pick(filter: PickFilter, ratingLo: Int, ratingHi: Int, excludeIds: Set<String>): Puzzle?

    /** 按 id 取题（每日 10 题）；错题本的题存在存档里，不走这里。 */
    suspend fun byId(id: String): Puzzle?

    /** 某阶段、分数带内的全部 id（按 id 排序；每日 10 题做日期种子抽样用）。 */
    suspend fun candidateIds(phase: PuzzlePhase, ratingLo: Int, ratingHi: Int): List<String>
}
