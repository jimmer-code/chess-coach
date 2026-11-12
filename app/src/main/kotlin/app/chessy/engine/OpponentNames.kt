package app.chessy.engine

import kotlin.random.Random

/**
 * 对手名字池：和性格无关的中性名字，每局随机取一个，且不和上一局同名
 *（需求：性格对玩家保密，名字不能透露性格，也不能重名让人联想）。
 */
object OpponentNames {

    val pool: List<String> = listOf(
        "老周", "小林", "阿杰", "安娜", "明哥", "小雨", "老陈", "Leo",
        "阿峰", "晓晴", "大伟", "Mia", "老王", "Ken", "阿亮", "小彤",
        "阿珍", "志强", "芳姐", "Simon",
    )

    /** 随机取一个名字；[exclude] 不为空时避开它（通常是上一局的名字）。 */
    fun pick(rng: Random, exclude: String? = null): String {
        val candidates = if (exclude == null) pool else pool.filter { it != exclude }
        return candidates[rng.nextInt(candidates.size)]
    }
}
